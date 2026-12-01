package com.ergo.connect.masterdata.access;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ergo.connect.common.audit.AuditLogService;
import com.ergo.connect.common.exception.ApiException;
import com.ergo.connect.common.security.CompanyType;
import com.ergo.connect.common.security.CurrentUser;
import com.ergo.connect.common.security.Role;
import com.ergo.connect.common.validation.Blank;
import com.ergo.connect.documents.api.DocumentStore;
import com.ergo.connect.documents.api.DocumentStore.DocumentInfo;
import com.ergo.connect.documents.api.DocumentStore.Visibility;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.BusinessModel;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.Details;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialFileInfo;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialFileKind;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialFileView;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialRequest;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialView;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.MainCustomer;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.Turnover;
import com.ergo.connect.masterdata.lookup.MasterDataService;
import com.ergo.connect.masterdata.lookup.MasterList;

import tools.jackson.databind.json.JsonMapper;

/**
 * The Financial tab of a company's registration (client items 14-21). Seen by ERGO Management and the person who
 * registered the company only (confirmation C1), never in a "Login as" session; changed by the registrant, or by
 * Management when there is no registrant (any more) - and then not decided on by the same person. Files are stored under
 * {@link #DOCUMENT_MODULE}, which the Document Library does not know, so they are reachable only through this service.
 * Plain JDBC, so every change is audited here; no screen shows a company's history, and one added later must keep these
 * rows from everybody else.
 */
@Service
@Transactional
public class CompanyFinancialService {

	/** documents.linked_module of these files; linked_record_id is the company id. */
	static final String DOCUMENT_MODULE = "company_financial";

	private final CompanyService companies;

	private final UserRepository users;

	private final MasterDataService masterData;

	private final DocumentStore documents;

	private final AuditLogService audit;

	private final JdbcTemplate jdbc;

	private final JsonMapper json;

	CompanyFinancialService(CompanyService companies, UserRepository users, MasterDataService masterData,
			DocumentStore documents, AuditLogService audit, JdbcTemplate jdbc, JsonMapper json) {
		this.companies = companies;
		this.users = users;
		this.masterData = masterData;
		this.documents = documents;
		this.audit = audit;
		this.jdbc = jdbc;
		this.json = json;
	}

	public record Download(DocumentInfo info, byte[] content) {
	}

	@Transactional(readOnly = true)
	public FinancialView get(long companyId) {
		CurrentUser me = CurrentUser.get();
		return view(me, viewable(me, companyId));
	}

	/** Replaces everything on the tab except the files. */
	public FinancialView save(long companyId, FinancialRequest request) {
		CurrentUser me = CurrentUser.get();
		Company company = editable(me, companyId);
		if (!request.version().equals(company.rowVersion)) {
			throw ApiException.conflict("Someone else changed this company in the meantime. Reload it and try again.");
		}
		Details before = read(companyId);
		Details after = normalised(request.details(), company.type == CompanyType.SUPPLIER);
		if (after.equals(before)) {
			return view(me, company);
		}
		check(before, after);
		changed(me, company); // first: two saves at the same moment queue here and the second is refused
		write(companyId, after);
		audit.record(Company.class, companyId, "FINANCIAL_UPDATED", "financial", json.writeValueAsString(before),
				json.writeValueAsString(after));
		return view(me, company);
	}

	// ---------------------------------------------------------------- files

	public FinancialFileView addFile(long companyId, FinancialFileInfo info, String fileName, byte[] content) {
		CurrentUser me = CurrentUser.get();
		Company company = editable(me, companyId);
		DocumentInfo document = documents.store(DOCUMENT_MODULE, companyId, fileName, content, Visibility.INTERNAL);
		Long id = jdbc.queryForObject("""
				INSERT INTO company_financial_files (company_id, kind, document_id, created_by_user_id)
				VALUES (?, ?, ?, ?) RETURNING company_financial_file_id""", Long.class, companyId, info.kind().name(),
				document.id(), me.userId());
		FinancialFileView added = file(companyId, id);
		audit.record(Company.class, companyId, "FINANCIAL_FILE_ADDED", "file", null, json.writeValueAsString(added));
		changed(me, company);
		return added;
	}

	/** Hides the file and keeps the record: who removed it and when, and the file itself. */
	public void removeFile(long companyId, long fileId) {
		CurrentUser me = CurrentUser.get();
		Company company = editable(me, companyId);
		FinancialFileView file = file(companyId, fileId);
		changed(me, company);
		jdbc.update("""
				UPDATE company_financial_files SET removed_at = now(), removed_by_user_id = ?
				WHERE company_financial_file_id = ? AND company_id = ?""", me.userId(), fileId, companyId);
		audit.record(Company.class, companyId, "FINANCIAL_FILE_REMOVED", "file", json.writeValueAsString(file), null);
	}

	@Transactional(readOnly = true)
	public Download download(long companyId, long fileId) {
		viewable(CurrentUser.get(), companyId);
		file(companyId, fileId);
		Long documentId = jdbc.queryForObject(
				"SELECT document_id FROM company_financial_files WHERE company_financial_file_id = ?", Long.class, fileId);
		DocumentInfo info = documents.find(DOCUMENT_MODULE, companyId, documentId).orElseThrow(() -> ApiException.notFound("File"));
		return new Download(info, documents.content(info));
	}

	private FinancialFileView file(long companyId, long fileId) {
		return files(companyId).stream()
			.filter(f -> f.id() == fileId)
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("File"));
	}

	private List<FinancialFileView> files(long companyId) {
		return jdbc.query("""
				SELECT f.company_financial_file_id, f.kind, d.file_name, d.file_size, u.first_name || ' ' || u.last_name, f.created_at
				FROM company_financial_files f JOIN documents d ON d.document_id = f.document_id
				JOIN users u ON u.user_id = f.created_by_user_id
				WHERE f.company_id = ? AND f.removed_at IS NULL ORDER BY f.company_financial_file_id""",
				(rs, n) -> new FinancialFileView(rs.getLong(1), FinancialFileKind.valueOf(rs.getString(2)), rs.getString(3),
						rs.getLong(4), rs.getString(5), rs.getObject(6, OffsetDateTime.class).toInstant()),
				companyId);
	}

	// ---------------------------------------------------------------- access

	/** 404 for everybody else, as if the company had no financial information. */
	private Company viewable(CurrentUser me, long companyId) {
		Company company = companies.scoped(me, companyId);
		if (!CompanyService.canViewFinancial(me, company)) {
			throw ApiException.notFound("Company");
		}
		return company;
	}

	private Company editable(CurrentUser me, long companyId) {
		Company company = viewable(me, companyId);
		if (!mayEdit(me, company)) {
			throw ApiException.forbidden("The person who registered the company maintains its financial information");
		}
		if (company.status == CompanyStatus.PENDING_APPROVAL) {
			throw ApiException.conflict("The company is waiting for ERGO Management's decision and cannot be changed now");
		}
		return company;
	}

	private boolean mayEdit(CurrentUser me, Company company) {
		return me.role() == Role.ERGO_MANAGEMENT ? registrantGone(company) : companies.mayEdit(me, company);
	}

	/**
	 * Nobody registered it (a company from before), or that person can no longer reach it: inactive, deleted, without a
	 * role that registers companies, or a KAM only and not (any more) this customer's.
	 */
	private boolean registrantGone(Company company) {
		return company.registeredByUserId == null || users.findById(company.registeredByUserId)
			.filter(u -> u.active && u.deletedAt == null)
			.filter(u -> u.roles.contains(Role.ERGO_ADMIN) || u.roles.contains(Role.ERGO_RFQ)
					|| u.roles.contains(Role.ERGO_KAM) && u.accountIds.contains(company.id))
			.isEmpty();
	}

	/** Moves the company's version, and remembers who entered something: they do not decide on this company. */
	private void changed(CurrentUser me, Company company) {
		companies.touch(company);
		jdbc.update("INSERT INTO company_financial_editors (company_id, user_id) VALUES (?, ?) ON CONFLICT DO NOTHING", company.id,
				me.userId());
	}

	private FinancialView view(CurrentUser me, Company company) {
		Details d = read(company.id);
		Set<Long> used = new HashSet<>(d.turnover().stream().map(Turnover::currencyId).toList());
		used.add(d.creditCurrencyId());
		used.add(d.insuranceCurrencyId());
		used.remove(null);
		Map<Long, String> currencies = new TreeMap<>();
		masterData.describe(MasterList.CURRENCIES, used).forEach((id, option) -> currencies.put(id, option.code()));
		String term = d.paymentTermId() == null ? null
				: masterData.describe(MasterList.PAYMENT_TERMS, List.of(d.paymentTermId())).get(d.paymentTermId()).name();
		boolean editable = mayEdit(me, company) && company.status != CompanyStatus.PENDING_APPROVAL;
		return new FinancialView(company.rowVersion, editable, d, currencies, term, files(company.id));
	}

	// ---------------------------------------------------------------- details: check, normalise, read, write

	private void check(Details before, Details d) {
		int year = today().getYear();
		if (d.turnover().stream().map(Turnover::year).distinct().count() < d.turnover().size()
				|| d.turnover().stream().anyMatch(t -> t.year() > year || t.year() < year - 5)) {
			throw ApiException.unprocessable("Give the turnover of different years, none in the future or more than five years ago");
		}
		if (d.creditLimit() != null && d.creditCurrencyId() == null || d.insuranceCover() != null && d.insuranceCurrencyId() == null) {
			throw ApiException.unprocessable("Every amount needs its currency");
		}
		if (d.mainCustomers().stream().map(MainCustomer::sharePercent).reduce(BigDecimal.ZERO, BigDecimal::add)
			.compareTo(BigDecimal.valueOf(100)) > 0) {
			throw ApiException.unprocessable("The main customers' shares add up to more than 100 %");
		}
		LocalDate until = d.insuranceValidUntil();
		if (until != null && (until.getYear() < 2000 || until.isAfter(today().plusYears(50)))) {
			throw ApiException.unprocessable("Check the insurance's valid-until date");
		}
		Set<Long> known = new HashSet<>(before.turnover().stream().map(Turnover::currencyId).toList());
		known.add(before.creditCurrencyId());
		known.add(before.insuranceCurrencyId());
		d.turnover().forEach(t -> requireActive(MasterList.CURRENCIES, t.currencyId(), known));
		requireActive(MasterList.CURRENCIES, d.creditCurrencyId(), known);
		requireActive(MasterList.CURRENCIES, d.insuranceCurrencyId(), known);
		requireActive(MasterList.PAYMENT_TERMS, d.paymentTermId(),
				before.paymentTermId() == null ? Set.of() : Set.of(before.paymentTermId()));
	}

	/** Newly chosen entries must be active; ones that were already set may since have been retired. */
	private void requireActive(MasterList list, Long chosen, Collection<Long> before) {
		if (chosen != null && !before.contains(chosen) && !masterData.isActive(list, chosen)) {
			throw ApiException.unprocessable("Choose active entries of " + list.title());
		}
	}

	/** As it is stored: texts cleaned, amounts with two decimals, and only what applies to the company's type. */
	private static Details normalised(Details d, boolean supplier) {
		List<Turnover> turnover = d.turnover()
			.stream()
			.map(t -> new Turnover(t.year(), t.amount().setScale(2), t.currencyId()))
			.sorted(Comparator.comparing(Turnover::year))
			.toList();
		BigDecimal limit = supplier ? null : money(d.creditLimit());
		boolean insured = supplier && Boolean.TRUE.equals(d.insured());
		BigDecimal cover = insured ? money(d.insuranceCover()) : null;
		return new Details(turnover, d.paymentTermId(), limit, limit == null ? null : d.creditCurrencyId(),
				supplier ? null : d.creditDays(), supplier ? null : d.businessModel(),
				supplier ? d.mainCustomers()
					.stream()
					.map(c -> new MainCustomer(Blank.clean(c.name()), c.sharePercent().setScale(2)))
					.toList() : List.of(),
				supplier ? d.insured() : null, insured ? Blank.clean(d.insurer()) : null, cover,
				cover == null ? null : d.insuranceCurrencyId(), insured ? d.insuranceValidUntil() : null);
	}

	private static BigDecimal money(BigDecimal amount) {
		return amount == null ? null : amount.setScale(2);
	}

	/** ERGO's day. The servers run in UTC, where the date is still yesterday until 05:30 in India. */
	private static LocalDate today() {
		return LocalDate.now(ZoneId.of("Asia/Kolkata"));
	}

	private Details read(long companyId) {
		List<Turnover> turnover = jdbc.query("SELECT year, amount, currency_id FROM company_turnover WHERE company_id = ? ORDER BY year",
				(rs, n) -> new Turnover(rs.getInt(1), rs.getBigDecimal(2), rs.getLong(3)), companyId);
		List<MainCustomer> customers = jdbc.query(
				"SELECT customer_name, share_percent FROM company_main_customers WHERE company_id = ? ORDER BY line_no",
				(rs, n) -> new MainCustomer(rs.getString(1), rs.getBigDecimal(2)), companyId);
		return jdbc.query("SELECT * FROM company_financials WHERE company_id = ?", (rs, n) -> {
			String model = rs.getString("business_model");
			return new Details(turnover, rs.getObject("payment_term_id", Long.class), rs.getBigDecimal("credit_limit"),
					rs.getObject("credit_currency_id", Long.class), rs.getObject("credit_days", Integer.class),
					model == null ? null : BusinessModel.valueOf(model), customers, rs.getObject("insured", Boolean.class),
					rs.getString("insurer"), rs.getBigDecimal("insurance_cover"), rs.getObject("insurance_currency_id", Long.class),
					rs.getObject("insurance_valid_until", LocalDate.class));
		}, companyId)
			.stream()
			.findFirst()
			.orElseGet(() -> new Details(turnover, null, null, null, null, null, customers, null, null, null, null, null));
	}

	private void write(long companyId, Details d) {
		for (String table : List.of("company_turnover", "company_main_customers", "company_financials")) {
			jdbc.update("DELETE FROM " + table + " WHERE company_id = ?", companyId);
		}
		jdbc.update("""
				INSERT INTO company_financials (company_id, payment_term_id, credit_limit, credit_currency_id, credit_days,
				  business_model, insured, insurer, insurance_cover, insurance_currency_id, insurance_valid_until)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", companyId, d.paymentTermId(), d.creditLimit(), d.creditCurrencyId(),
				d.creditDays(), d.businessModel() == null ? null : d.businessModel().name(), d.insured(), d.insurer(),
				d.insuranceCover(), d.insuranceCurrencyId(), d.insuranceValidUntil());
		d.turnover().forEach(t -> jdbc.update("INSERT INTO company_turnover (company_id, year, amount, currency_id) VALUES (?, ?, ?, ?)",
				companyId, t.year(), t.amount(), t.currencyId()));
		int line = 0;
		for (MainCustomer c : d.mainCustomers()) {
			jdbc.update("INSERT INTO company_main_customers (company_id, line_no, customer_name, share_percent) VALUES (?, ?, ?, ?)",
					companyId, ++line, c.name(), c.sharePercent());
		}
	}

}
