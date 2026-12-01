package com.ergo.connect.masterdata.access;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ergo.connect.common.audit.AuditLogService;
import com.ergo.connect.common.exception.ApiException;
import com.ergo.connect.common.security.CompanyType;
import com.ergo.connect.common.security.CurrentUser;
import com.ergo.connect.common.validation.Blank;
import com.ergo.connect.documents.api.DocumentStore;
import com.ergo.connect.documents.api.DocumentStore.DocumentInfo;
import com.ergo.connect.documents.api.DocumentStore.Visibility;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.Coating;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.Details;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.Factory;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.FileInfo;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.FileKind;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.FileView;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.Machine;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.Names;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.RegistrationRequest;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.RegistrationView;
import com.ergo.connect.masterdata.lookup.MasterDataService;
import com.ergo.connect.masterdata.lookup.MasterList;

import tools.jackson.databind.json.JsonMapper;

/**
 * The Process, Quality and Compliance tabs of a company's registration (client items 22-40). ERGO-internal (question
 * 9): layer 1 is the controller's role list, layer 2 is here - whoever may see the company's audit reports sees them,
 * whoever in ERGO may edit the company changes them, and nothing changes while Management decides. Plain JDBC, so every
 * change is audited here. Files are stored under {@link #DOCUMENT_MODULE}, which the Document Library does not know and
 * therefore never lists, so they are reachable only through this service.
 */
@Service
@Transactional
public class CompanyRegistrationService {

	/** documents.linked_module of these files; linked_record_id is the company id. */
	static final String DOCUMENT_MODULE = "company_registration";

	private final CompanyService companies;

	private final UserRepository users;

	private final MasterDataService masterData;

	private final DocumentStore documents;

	private final AuditLogService audit;

	private final JdbcTemplate jdbc;

	private final JsonMapper json;

	CompanyRegistrationService(CompanyService companies, UserRepository users, MasterDataService masterData,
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
	public RegistrationView get(long companyId) {
		CurrentUser me = CurrentUser.get();
		return view(me, viewable(me, companyId));
	}

	/** Replaces everything on the three tabs except the files. */
	public RegistrationView save(long companyId, RegistrationRequest request) {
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
		companies.touch(company); // first: two saves at the same moment queue here and the second is refused
		check(companyId, before, after);
		write(companyId, after);
		audit.record(Company.class, companyId, "REGISTRATION_UPDATED", "registration", json.writeValueAsString(before),
				json.writeValueAsString(after));
		return view(me, company);
	}

	// ---------------------------------------------------------------- files

	public FileView addFile(long companyId, FileInfo info, String fileName, byte[] content) {
		CurrentUser me = CurrentUser.get();
		Company company = editable(me, companyId);
		if (info.kind().supplierOnly && company.type != CompanyType.SUPPLIER) {
			throw ApiException.unprocessable("This file applies to suppliers only");
		}
		boolean certificate = info.kind() == FileKind.CERTIFICATE;
		boolean nda = info.kind() == FileKind.NDA;
		String number = Blank.clean(info.certificateNo());
		String issuer = Blank.clean(info.issuedBy());
		if (certificate) {
			if (info.certificateTypeId() == null || number == null || issuer == null || info.validUntil() == null) {
				throw ApiException.unprocessable("A certificate needs its type, number, issuer and valid-until date");
			}
			if (!masterData.isActive(MasterList.CERTIFICATE_TYPES, info.certificateTypeId())) {
				throw ApiException.unprocessable("Choose an active certificate type");
			}
			if (Boolean.TRUE.equals(read(companyId).noCertificates())) {
				throw ApiException.unprocessable("The company is marked as having no certificates; change that first");
			}
		}
		if (certificate && (info.validUntil().getYear() < 2000 || info.validUntil().isAfter(today().plusYears(50)))) {
			throw ApiException.unprocessable("Check the certificate's valid-until date");
		}
		if (nda && (info.signedOn() == null || info.signedOn().getYear() < 1990 || info.signedOn().isAfter(today()))) {
			throw ApiException.unprocessable("Give the date the NDA was signed; it cannot be in the future");
		}
		DocumentInfo document = documents.store(DOCUMENT_MODULE, companyId, fileName, content, Visibility.INTERNAL);
		Long id = jdbc.queryForObject("""
				INSERT INTO company_files (company_id, kind, certificate_type_id, certificate_no, issued_by, valid_until,
				                           signed_on, document_id, created_by_user_id, acting_admin_user_id)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING company_file_id""", Long.class, companyId, info.kind().name(),
				certificate ? info.certificateTypeId() : null, certificate ? number : null, certificate ? issuer : null,
				certificate ? info.validUntil() : null, nda ? info.signedOn() : null, document.id(), me.userId(),
				me.impersonatorId());
		FileView added = files(companyId).stream().filter(f -> f.id() == id).findFirst().orElseThrow();
		audit.record(Company.class, companyId, "REGISTRATION_FILE_ADDED", "file", null, json.writeValueAsString(added));
		companies.touch(company);
		return added;
	}

	/** Hides the file from the registration and keeps the record: who removed it and when, and the file itself. */
	public void removeFile(long companyId, long fileId) {
		CurrentUser me = CurrentUser.get();
		Company company = editable(me, companyId);
		FileView file = file(companyId, fileId);
		companies.touch(company);
		jdbc.update("UPDATE company_files SET removed_at = now(), removed_by_user_id = ? WHERE company_file_id = ? AND company_id = ?",
				me.userId(), fileId, companyId);
		audit.record(Company.class, companyId, "REGISTRATION_FILE_REMOVED", "file", json.writeValueAsString(file), null);
	}

	@Transactional(readOnly = true)
	public Download download(long companyId, long fileId) {
		viewable(CurrentUser.get(), companyId);
		file(companyId, fileId);
		Long documentId = jdbc.queryForObject("SELECT document_id FROM company_files WHERE company_file_id = ?", Long.class, fileId);
		DocumentInfo info = documents.find(DOCUMENT_MODULE, companyId, documentId).orElseThrow(() -> ApiException.notFound("File"));
		return new Download(info, documents.content(info));
	}

	/** ERGO's day. The servers run in UTC, where the date is still yesterday until 05:30 in India. */
	private static LocalDate today() {
		return LocalDate.now(ZoneId.of("Asia/Kolkata"));
	}

	private FileView file(long companyId, long fileId) {
		return files(companyId).stream()
			.filter(f -> f.id() == fileId)
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("File"));
	}

	private List<FileView> files(long companyId) {
		return jdbc.query("""
				SELECT f.company_file_id, f.kind, d.file_name, d.file_size, t.certificate_type_name, f.certificate_no, f.issued_by,
				       f.valid_until, f.signed_on, f.created_by_user_id, f.acting_admin_user_id, f.created_at
				FROM company_files f JOIN documents d ON d.document_id = f.document_id
				LEFT JOIN certificate_types t ON t.certificate_type_id = f.certificate_type_id
				WHERE f.company_id = ? AND f.removed_at IS NULL ORDER BY f.company_file_id""", (rs, n) -> {
			LocalDate validUntil = rs.getObject("valid_until", LocalDate.class);
			String by = name(rs.getLong("created_by_user_id"));
			Long admin = rs.getObject("acting_admin_user_id", Long.class);
			if (admin != null) { // added during Login as: name the Super Admin too, as the audit trail does
				by = by + " (by Super Admin " + name(admin) + ")";
			}
			return new FileView(rs.getLong("company_file_id"), FileKind.valueOf(rs.getString("kind")), rs.getString("file_name"),
					rs.getLong("file_size"), rs.getString("certificate_type_name"), rs.getString("certificate_no"),
					rs.getString("issued_by"), validUntil, validUntil != null && validUntil.isBefore(today()),
					rs.getObject("signed_on", LocalDate.class), by, rs.getObject("created_at", OffsetDateTime.class).toInstant());
		}, companyId);
	}

	private String name(long userId) {
		return users.findById(userId).map(u -> u.firstName + " " + u.lastName).orElse(null);
	}

	// ---------------------------------------------------------------- access

	/** Record scope first (404 when out of scope), then: ERGO only, and ERGO Quality only for suppliers. */
	private Company viewable(CurrentUser me, long companyId) {
		Company company = companies.scoped(me, companyId);
		if (!CompanyService.canViewAssessments(me, company)) {
			throw ApiException.notFound("Company");
		}
		return company;
	}

	private Company editable(CurrentUser me, long companyId) {
		Company company = viewable(me, companyId);
		companies.requireEditable(me, company);
		return company;
	}

	private RegistrationView view(CurrentUser me, Company company) {
		Details d = read(company.id);
		Set<Long> processes = new HashSet<>(d.processIds());
		processes.addAll(d.subcontractedProcessIds());
		Names names = new Names(names(MasterList.PROCESSES, processes), names(MasterList.MATERIALS, d.materialIds()),
				names(MasterList.COATINGS, d.coatings().stream().map(Coating::coatingId).toList()));
		return new RegistrationView(company.rowVersion, companies.editableNow(me, company), d, names, files(company.id));
	}

	private Map<Long, String> names(MasterList list, Collection<Long> ids) {
		Map<Long, String> names = new TreeMap<>();
		masterData.describe(list, ids).forEach((id, option) -> names.put(id, option.name()));
		return names;
	}

	// ---------------------------------------------------------------- details: check, normalise, read, write

	private void check(long companyId, Details before, Details d) {
		if (d.noSubcontracting() && !d.subcontractedProcessIds().isEmpty()) {
			throw ApiException.unprocessable("Processes are listed as subcontracted: untick \"nothing subcontracted\" or remove them");
		}
		if (d.noPpap() && !d.ppapLevels().isEmpty()) {
			throw ApiException.unprocessable("PPAP levels are chosen: untick \"no PPAP\" or clear them");
		}
		if (d.noQualityFigures() && (d.rejectionPpm() != null || d.onTimePercent() != null)) {
			throw ApiException.unprocessable("Quality figures are filled in: untick \"not available\" or clear them");
		}
		if (d.noCertificates() && files(companyId).stream().anyMatch(f -> f.kind() == FileKind.CERTIFICATE)) {
			throw ApiException.unprocessable("Certificates are on file: untick \"no certificates\" or remove them");
		}
		Set<Long> known = new HashSet<>(before.processIds());
		known.addAll(before.subcontractedProcessIds());
		requireActive(MasterList.PROCESSES, d.processIds(), known);
		requireActive(MasterList.PROCESSES, d.subcontractedProcessIds(), known);
		requireActive(MasterList.MATERIALS, d.materialIds(), before.materialIds());
		requireActive(MasterList.COATINGS, d.coatings().stream().map(Coating::coatingId).toList(),
				before.coatings().stream().map(Coating::coatingId).toList());
	}

	/** Newly chosen entries must be active; ones that were already set may since have been retired. */
	private void requireActive(MasterList list, Collection<Long> chosen, Collection<Long> before) {
		for (Long id : chosen) {
			if (!before.contains(id) && !masterData.isActive(list, id)) {
				throw ApiException.unprocessable("Choose active entries of " + list.title());
			}
		}
	}

	/** As it is stored: texts cleaned, lists without duplicates in a fixed order, and only what applies to the type. */
	private static Details normalised(Details d, boolean supplier) {
		if (!supplier) {
			return new Details(List.of(), List.of(), false, List.of(), List.of(), List.of(), List.of(), null, null, null, null,
					Blank.cleanLines(d.productsBought()), Blank.clean(d.yearlyVolume()), d.noCertificates(), null, List.of(), false,
					null, null, false, d.msme(), msmeNumber(d), Blank.clean(d.iecCode()));
		}
		Map<Long, Coating> coatings = new TreeMap<>();
		d.coatings().forEach(c -> coatings.put(c.coatingId(), c));
		return new Details(List.copyOf(new TreeSet<>(d.processIds())), List.copyOf(new TreeSet<>(d.subcontractedProcessIds())),
				d.noSubcontracting(), List.copyOf(new TreeSet<>(d.materialIds())), List.copyOf(coatings.values()),
				d.factories()
					.stream()
					.map(f -> new Factory(Blank.clean(f.name()), Blank.clean(f.address()), Blank.clean(f.city()), Blank.clean(f.country())))
					.toList(),
				d.machines()
					.stream()
					.map(m -> new Machine(Blank.clean(m.machine()), Blank.clean(m.make()), Blank.clean(m.capacity()), m.quantity()))
					.toList(),
				d.shiftsPerDay(), Blank.clean(d.spareCapacity()), Blank.clean(d.partSizeRange()), Blank.clean(d.partWeightRange()),
				null, null, d.noCertificates(), Blank.cleanLines(d.inspectionEquipment()),
				List.copyOf(new TreeSet<>(d.ppapLevels())), d.noPpap(), d.rejectionPpm(),
				d.onTimePercent() == null ? null : d.onTimePercent().setScale(2), d.noQualityFigures(), d.msme(), msmeNumber(d),
				Blank.clean(d.iecCode()));
	}

	private static String msmeNumber(Details d) {
		return Boolean.TRUE.equals(d.msme()) ? Blank.clean(d.msmeNumber()) : null;
	}

	private Details read(long companyId) {
		List<Long> own = new ArrayList<>();
		List<Long> subcontracted = new ArrayList<>();
		jdbc.query("SELECT process_id, subcontracted FROM company_processes WHERE company_id = ? ORDER BY process_id", rs -> {
			(rs.getBoolean(2) ? subcontracted : own).add(rs.getLong(1));
		}, companyId);
		List<Long> materials = jdbc.queryForList("SELECT material_id FROM company_materials WHERE company_id = ? ORDER BY material_id",
				Long.class, companyId);
		List<Coating> coatings = jdbc.query("SELECT coating_id, outsourced FROM company_coatings WHERE company_id = ? ORDER BY coating_id",
				(rs, n) -> new Coating(rs.getLong(1), rs.getBoolean(2)), companyId);
		List<Factory> factories = jdbc.query(
				"SELECT factory_name, address, city, country FROM company_factories WHERE company_id = ? ORDER BY line_no",
				(rs, n) -> new Factory(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)), companyId);
		List<Machine> machines = jdbc.query(
				"SELECT machine, make, capacity, quantity FROM company_machines WHERE company_id = ? ORDER BY line_no",
				(rs, n) -> new Machine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)), companyId);
		return jdbc.query("SELECT * FROM company_registration WHERE company_id = ?", (rs, n) -> {
			String levels = rs.getString("ppap_levels");
			return new Details(own, subcontracted, rs.getBoolean("no_subcontracting"), materials, coatings, factories, machines,
					rs.getObject("shifts_per_day", Integer.class), rs.getString("spare_capacity"), rs.getString("part_size_range"),
					rs.getString("part_weight_range"), rs.getString("products_bought"), rs.getString("yearly_volume"),
					rs.getBoolean("no_certificates"), rs.getString("inspection_equipment"),
					levels == null ? List.of() : Arrays.stream(levels.split(",")).map(Integer::valueOf).toList(),
					rs.getBoolean("no_ppap"), rs.getObject("rejection_ppm", Integer.class), rs.getBigDecimal("on_time_percent"),
					rs.getBoolean("no_quality_figures"), rs.getObject("msme", Boolean.class), rs.getString("msme_number"),
					rs.getString("iec_code"));
		}, companyId)
			.stream()
			.findFirst()
			.orElseGet(() -> new Details(own, subcontracted, false, materials, coatings, factories, machines, null, null, null, null,
					null, null, false, null, List.of(), false, null, null, false, null, null, null));
	}

	private void write(long companyId, Details d) {
		for (String table : List.of("company_processes", "company_materials", "company_coatings", "company_factories",
				"company_machines", "company_registration")) {
			jdbc.update("DELETE FROM " + table + " WHERE company_id = ?", companyId);
		}
		jdbc.update("""
				INSERT INTO company_registration (company_id, shifts_per_day, spare_capacity, part_size_range, part_weight_range,
				  no_subcontracting, products_bought, yearly_volume, no_certificates, inspection_equipment, ppap_levels, no_ppap,
				  rejection_ppm, on_time_percent, no_quality_figures, msme, msme_number, iec_code)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", companyId, d.shiftsPerDay(), d.spareCapacity(),
				d.partSizeRange(), d.partWeightRange(), d.noSubcontracting(), d.productsBought(), d.yearlyVolume(), d.noCertificates(),
				d.inspectionEquipment(),
				d.ppapLevels().isEmpty() ? null : String.join(",", d.ppapLevels().stream().map(Objects::toString).toList()), d.noPpap(),
				d.rejectionPpm(), d.onTimePercent(), d.noQualityFigures(), d.msme(), d.msmeNumber(), d.iecCode());
		d.processIds().forEach(id -> jdbc.update("INSERT INTO company_processes VALUES (?, ?, false)", companyId, id));
		d.subcontractedProcessIds().forEach(id -> jdbc.update("INSERT INTO company_processes VALUES (?, ?, true)", companyId, id));
		d.materialIds().forEach(id -> jdbc.update("INSERT INTO company_materials VALUES (?, ?)", companyId, id));
		d.coatings().forEach(c -> jdbc.update("INSERT INTO company_coatings VALUES (?, ?, ?)", companyId, c.coatingId(), c.outsourced()));
		int line = 0;
		for (Factory f : d.factories()) {
			jdbc.update("INSERT INTO company_factories (company_id, line_no, factory_name, address, city, country) VALUES (?, ?, ?, ?, ?, ?)",
					companyId, ++line, f.name(), f.address(), f.city(), f.country());
		}
		line = 0;
		for (Machine m : d.machines()) {
			jdbc.update("INSERT INTO company_machines (company_id, line_no, machine, make, capacity, quantity) VALUES (?, ?, ?, ?, ?, ?)",
					companyId, ++line, m.machine(), m.make(), m.capacity(), m.quantity());
		}
	}

}
