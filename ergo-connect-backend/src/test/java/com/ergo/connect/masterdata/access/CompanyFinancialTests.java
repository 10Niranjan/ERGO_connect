package com.ergo.connect.masterdata.access;

import static com.ergo.connect.common.security.CompanyType.CUSTOMER;
import static com.ergo.connect.common.security.CompanyType.ERGO;
import static com.ergo.connect.common.security.CompanyType.SUPPLIER;
import static com.ergo.connect.masterdata.access.Accounts.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.common.security.Role;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Registration slice 4 (client items 14-21, question 7, confirmation C1, decision D10): financial information is for
 * ERGO Management and the person who registered the company, nobody else, by any route - not another ERGO user, not an
 * ERGO Admin, not an ERGO Admin logged in as one of the two.
 */
@IntegrationTest
class CompanyFinancialTests {

	private static final AtomicInteger SEQ = new AtomicInteger();

	private static final String URL = "/api/companies/{id}/financial";

	/** Planted in every financial text: if it turns up anywhere it should not, it leaked. */
	private static final String SECRET = "Zyxwv Secret Customer";

	@Autowired
	MockMvc mvc;

	@Autowired
	CompanyRepository companies;

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder encoder;

	@Autowired
	OtpCodeStore otpCodes;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	DataSource dataSource;

	@Autowired
	JsonMapper json;

	Accounts accounts;

	Company ergo;

	User registrant;

	String asRegistrant;

	String asManagement;

	long inr;

	long terms;

	@BeforeEach
	void setUp() throws Exception {
		accounts = new Accounts(companies, users, encoder, mvc, otpCodes);
		ergo = accounts.company(ERGO);
		registrant = accounts.user(ergo, Role.ERGO_RFQ);
		asRegistrant = accounts.bearer(registrant);
		asManagement = accounts.bearer(accounts.user(ergo, Role.ERGO_MANAGEMENT));
		inr = jdbc.queryForObject("SELECT currency_id FROM currencies WHERE currency_code = 'INR'", Long.class);
		terms = jdbc.queryForObject("INSERT INTO payment_terms (payment_term_code, payment_term_name) VALUES (?, 'Net 45') RETURNING payment_term_id",
				Long.class, "FT" + SEQ.incrementAndGet());
	}

	// ---------------------------------------------------------------- who may see it

	@Test
	void onlyManagementAndWhoRegisteredTheCompanySeeItByAnyRoute() throws Exception {
		for (String type : new String[] { "SUPPLIER", "CUSTOMER" }) {
			long company = create(type, asRegistrant);
			save(company, full(), asRegistrant).andExpect(status().isOk());
			long file = idOf(upload(company, "CREDIT_REPORT", asRegistrant));
			jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id = ?", company);
			Company itself = companies.findById(company).orElseThrow();

			for (String allowed : new String[] { asRegistrant, asManagement }) {
				view(company, allowed).andExpect(status().isOk()).andExpect(content(containing(SECRET)));
				download(company, file, allowed).andExpect(status().isOk());
				companyView(company, allowed).andExpect(jsonPath("$.actions", hasItem("VIEW_FINANCIAL")));
			}
			Map<String, String> refused = new LinkedHashMap<>();
			for (Role role : Arrays.stream(Role.values()).filter(r -> r != Role.CUSTOMER_MANAGEMENT).toList()) {
				if (role.companyType() == ERGO && role != Role.ERGO_MANAGEMENT) {
					User other = accounts.user(ergo, role);
					if (role == Role.ERGO_KAM && itself.type == CUSTOMER) {
						jdbc.update("INSERT INTO user_account_assignments (user_id, customer_company_id) VALUES (?, ?)", other.id, company);
					}
					refused.put("another " + role, accounts.bearer(other));
				}
				if (role.companyType() == itself.type) {
					refused.put("the company's own " + role, accounts.bearer(accounts.user(itself, role)));
				}
			}
			refused.put("a stranger", accounts.bearer(accounts.user(accounts.company(itself.type), itself.type == SUPPLIER ? Role.SUPPLIER_RFQ : Role.CUSTOMER_RFQ)));
			long document = jdbc.queryForObject("SELECT document_id FROM company_financial_files WHERE company_financial_file_id = ?", Long.class, file);
			for (var who : refused.entrySet()) {
				String token = who.getValue();
				for (ResultActions attempt : List.of(view(company, token), save(company, full(), token), upload(company, "CREDIT_REPORT", token),
						download(company, file, token), remove(company, file, token),
						mvc.perform(get("/api/documents/{id}/content", document).header(HttpHeaders.AUTHORIZATION, token)),
						mvc.perform(get("/api/documents/{id}", document).header(HttpHeaders.AUTHORIZATION, token)),
						mvc.perform(get("/api/companies/{id}/registration/files/{f}/content", company, file).header(HttpHeaders.AUTHORIZATION, token)))) {
					assertThat(attempt.andReturn().getResponse().getStatus()).as(type + " / " + who.getKey()).isIn(403, 404);
				}
				for (String url : new String[] { "/api/companies", "/api/companies/" + company, "/api/companies/" + company + "/contacts",
						"/api/companies/" + company + "/registration", "/api/companies/" + company + "/assessments", "/api/documents",
						"/api/notifications", "/api/dashboard" }) {
					assertThat(body(get(url), token)).as(who.getKey() + " " + url)
						.doesNotContain(SECRET, "financial.pdf", "VIEW_FINANCIAL", "creditLimit", "company_financial");
				}
			}
			// nor through the document module for the two who may: one door only
			for (String token : new String[] { asRegistrant, asManagement }) {
				mvc.perform(get("/api/documents/{id}/content", document).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNotFound());
			}
			mvc.perform(get(URL, company)).andExpect(status().isUnauthorized());
			assertThat(count("company_financial_files", company)).isEqualTo(1);
		}
	}

	@Test
	void aSuperAdminLoggedInAsOneOfTheTwoDoesNotSeeIt() throws Exception {
		long company = create("SUPPLIER", asRegistrant);
		save(company, full(), asRegistrant).andExpect(status().isOk());
		long file = idOf(upload(company, "CREDIT_REPORT", asRegistrant));
		User management = accounts.user(ergo, Role.ERGO_MANAGEMENT);
		String admin = accounts.bearer(accounts.user(ergo, Role.ERGO_ADMIN));
		for (User target : new User[] { registrant, management }) {
			MvcResult started = send(post("/api/users/{id}/login-as", target.id), "{\"reason\": \"Looking at a support case\"}", admin)
				.andExpect(status().isOk()).andReturn();
			String shadow = bearer(started);
			companyView(company, shadow).andExpect(status().isOk()).andExpect(jsonPath("$.actions", not(hasItem("VIEW_FINANCIAL"))));
			for (ResultActions attempt : List.of(view(company, shadow), save(company, full(), shadow), upload(company, "CREDIT_REPORT", shadow),
					download(company, file, shadow), remove(company, file, shadow))) {
				assertThat(attempt.andReturn().getResponse().getStatus()).isIn(403, 404);
			}
		}
	}

	@Test
	void theRegistrantSeesItOnlyInARoleThatRegistersCompanies() throws Exception {
		User both = accounts.user(ergo, Role.ERGO_RFQ, Role.ERGO_QUALITY);
		MvcResult login = accounts.login(both);
		long company = create("SUPPLIER", bearer(login));
		save(company, full(), bearer(login)).andExpect(status().isOk());
		String asQuality = "Bearer " + JsonPath.read(send(post("/api/auth/switch-role"), "{\"role\": \"ERGO_QUALITY\"}", bearer(login))
			.andReturn().getResponse().getContentAsString(), "$.accessToken");
		assertThat(view(company, asQuality).andReturn().getResponse().getStatus()).isIn(403, 404);
		companyView(company, asQuality).andExpect(jsonPath("$.actions", not(hasItem("VIEW_FINANCIAL"))));
	}

	@Test
	void aKamWhoLosesTheCustomerLosesItsFinancialInformationToo() throws Exception {
		User kam = accounts.user(ergo, Role.ERGO_KAM);
		String asKam = accounts.bearer(kam);
		long customer = create("CUSTOMER", asKam);
		save(customer, full(), asKam).andExpect(status().isOk());
		jdbc.update("DELETE FROM user_account_assignments WHERE user_id = ?", kam.id);
		view(customer, asKam).andExpect(status().isNotFound());
	}

	// ---------------------------------------------------------------- who may change it

	@Test
	void managementOnlyReadsWhileTheRegistrantIsThere() throws Exception {
		long company = create("SUPPLIER", asRegistrant);
		save(company, full(), asRegistrant).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(true));
		long file = idOf(upload(company, "CREDIT_REPORT", asRegistrant));
		view(company, asManagement).andExpect(jsonPath("$.editable").value(false));
		save(company, full(), asManagement).andExpect(status().isForbidden());
		upload(company, "CREDIT_REPORT", asManagement).andExpect(status().isForbidden());
		remove(company, file, asManagement).andExpect(status().isForbidden());
	}

	@Test
	void anExistingCompanyHasNoRegistrantSoManagementEntersIt() throws Exception {
		Company old = accounts.company(SUPPLIER);
		jdbc.update("UPDATE companies SET created_by_user_id = ? WHERE company_id = ?", registrant.id, old.id); // created, not registered
		assertThat(view(old.id, asRegistrant).andReturn().getResponse().getStatus()).isIn(403, 404);
		view(old.id, asManagement).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(true));
		save(old.id, full(), asManagement).andExpect(status().isOk());
		long file = idOf(upload(old.id, "FINANCIAL_STATEMENT", asManagement));
		remove(old.id, file, asManagement).andExpect(status().isNoContent());
	}

	@Test
	void whenTheRegistrantIsGoneManagementStepsInButDoesNotApproveItsOwnEntries() throws Exception {
		String[] leaving = { "UPDATE users SET active = false WHERE user_id = ?", "UPDATE users SET deleted_at = now(), deleted_by_user_id = (SELECT min(user_id) FROM users), active = false WHERE user_id = ?",
				"DELETE FROM user_role_mappings WHERE user_id = ?" };
		for (String leaves : leaving) {
			User gone = accounts.user(ergo, Role.ERGO_RFQ);
			long company = ready("SUPPLIER", accounts.bearer(gone));
			jdbc.update("DELETE FROM company_financials WHERE company_id = ?", company);
			jdbc.update("DELETE FROM company_main_customers WHERE company_id = ?", company);
			save(company, full(), asManagement).andExpect(status().isForbidden()); // not yet
			if (leaves.startsWith("DELETE")) {
				jdbc.update("UPDATE users SET default_role_code = 'ERGO_QUALITY' WHERE user_id = ?", gone.id);
			}
			jdbc.update(leaves, gone.id);

			User first = accounts.user(ergo, Role.ERGO_MANAGEMENT);
			String asFirst = accounts.bearer(first);
			save(company, full(), asFirst).andExpect(status().isOk());
			// another colleague (the first registrant is gone) sends it
			send(post("/api/companies/{id}/send-for-approval", company), "", accounts.bearer(accounts.user(ergo, Role.ERGO_RFQ))).andExpect(status().isOk());
			companyView(company, asFirst).andExpect(jsonPath("$.actions", not(hasItem("APPROVE")))).andExpect(jsonPath("$.actions", not(hasItem("REJECT"))));
			for (String decision : new String[] { "approve", "reject", "request-info" }) {
				send(post("/api/companies/{id}/" + decision, company), "{\"comment\": \"mine\"}", asFirst).andExpect(status().isUnprocessableContent());
			}
			assertThat(companies.countReviewable(first.id)).isLessThan(companies.countReviewable(accounts.user(ergo, Role.ERGO_MANAGEMENT).id));
			// also when somebody else in Management changed it afterwards: whoever entered any of it stays out
			companyView(company, asManagement).andExpect(jsonPath("$.actions", hasItem("APPROVE")));
			send(post("/api/companies/{id}/approve", company), "{}", asManagement).andExpect(status().isOk());
		}
	}

	@Test
	void aFileAloneAlsoCountsAsHavingEnteredIt() throws Exception {
		User gone = accounts.user(ergo, Role.ERGO_RFQ);
		long company = ready("CUSTOMER", accounts.bearer(gone));
		jdbc.update("UPDATE users SET active = false WHERE user_id = ?", gone.id);
		User first = accounts.user(ergo, Role.ERGO_MANAGEMENT);
		String asFirst = accounts.bearer(first);
		long file = idOf(upload(company, "CREDIT_REPORT", asFirst));
		remove(company, file, asFirst).andExpect(status().isNoContent());
		send(post("/api/companies/{id}/send-for-approval", company), "", accounts.bearer(accounts.user(ergo, Role.ERGO_RFQ))).andExpect(status().isOk());
		send(post("/api/companies/{id}/approve", company), "{}", asFirst).andExpect(status().isUnprocessableContent());
		send(post("/api/companies/{id}/approve", company), "{}", asManagement).andExpect(status().isOk());
	}

	@Test
	void itIsLockedWhileManagementDecides() throws Exception {
		long company = ready("SUPPLIER", asRegistrant);
		long file = idOf(upload(company, "CREDIT_REPORT", asRegistrant));
		send(post("/api/companies/{id}/send-for-approval", company), "", asRegistrant).andExpect(status().isOk());
		view(company, asRegistrant).andExpect(jsonPath("$.editable").value(false));
		save(company, full(), asRegistrant).andExpect(status().isConflict());
		upload(company, "CREDIT_REPORT", asRegistrant).andExpect(status().isConflict());
		remove(company, file, asRegistrant).andExpect(status().isConflict());
		view(company, asManagement).andExpect(status().isOk());
	}

	// ---------------------------------------------------------------- what is stored

	@Test
	void everythingComesBackAndOnlyWhatAppliesToTheType() throws Exception {
		long supplier = create("SUPPLIER", asRegistrant);
		save(supplier, full(), asRegistrant).andExpect(status().isOk())
			.andExpect(jsonPath("$.details.turnover[*].year", contains(Year.now().getValue() - 2, Year.now().getValue() - 1)))
			.andExpect(jsonPath("$.details.turnover[0].amount").value(1250000.5))
			.andExpect(jsonPath("$.details.turnover[0].currencyId").value((int) inr))
			.andExpect(jsonPath("$.details.paymentTermId").value((int) terms))
			.andExpect(jsonPath("$.paymentTermName").value("Net 45"))
			.andExpect(jsonPath("$.details.mainCustomers[0].name").value(SECRET))
			.andExpect(jsonPath("$.details.mainCustomers[0].sharePercent").value(40))
			.andExpect(jsonPath("$.details.insured").value(true))
			.andExpect(jsonPath("$.details.insurer").value("New India"))
			.andExpect(jsonPath("$.details.insuranceCover").value(5000000))
			.andExpect(jsonPath("$.details.insuranceValidUntil").value("2028-03-31"))
			.andExpect(jsonPath("$.details.creditLimit").doesNotExist())
			.andExpect(jsonPath("$.details.businessModel").doesNotExist());
		long customer = create("CUSTOMER", asRegistrant);
		save(customer, full(), asRegistrant).andExpect(status().isOk())
			.andExpect(jsonPath("$.details.creditLimit").value(900000))
			.andExpect(jsonPath("$.details.creditCurrencyId").value((int) inr))
			.andExpect(jsonPath("$.details.creditDays").value(60))
			.andExpect(jsonPath("$.details.businessModel").value("COMMISSION"))
			.andExpect(jsonPath("$.details.mainCustomers", empty()))
			.andExpect(jsonPath("$.details.insured").doesNotExist());
		// not insured: the rest of the insurance is not kept
		Map<String, Object> none = full();
		none.put("insured", false);
		save(supplier, none, asRegistrant).andExpect(jsonPath("$.details.insured").value(false))
			.andExpect(jsonPath("$.details.insurer").doesNotExist());
	}

	@Test
	void everyAmountHasItsCurrencyAndBadInputIsRefused() throws Exception {
		long supplier = create("SUPPLIER", asRegistrant);
		long customer = create("CUSTOMER", asRegistrant);
		int year = Year.now().getValue();
		Map<String, Object> bad = new LinkedHashMap<>();
		bad.put("turnover", List.of(Map.of("year", year - 1, "amount", 5)));
		bad.put("paymentTermId", 999999999);
		bad.put("mainCustomers", List.of(Map.of("name", "​", "sharePercent", 5)));
		bad.put("insuranceCurrencyId", null);
		bad.put("insuranceCover", -1);
		bad.put("insuranceValidUntil", "0001-01-01");
		bad.put("insurer", "x".repeat(201));
		for (var one : bad.entrySet()) {
			Map<String, Object> body = full();
			body.put(one.getKey(), one.getValue());
			assertThat(save(supplier, body, asRegistrant).andReturn().getResponse().getStatus()).as(one.getKey()).isIn(400, 422);
		}
		List<Object> lists = List.of(
				Map.of("turnover", List.of(row(year, 5), row(year, 6))), // a year twice
				Map.of("turnover", List.of(row(year + 1, 5))), Map.of("turnover", List.of(row(year - 9, 5))),
				Map.of("turnover", List.of(row(year - 1, -5))), Map.of("turnover", List.of(Map.of("year", year - 1, "amount", 5, "currencyId", 999999999))),
				Map.of("turnover", List.of(Map.of("year", year - 1, "amount", 1e13, "currencyId", inr))),
				Map.of("mainCustomers", List.of(Map.of("name", "A", "sharePercent", 60), Map.of("name", "B", "sharePercent", 50))),
				Map.of("mainCustomers", List.of(Map.of("name", "A", "sharePercent", 0))),
				Map.of("mainCustomers", List.of(Map.of("name", "A"))));
		for (Object change : lists) {
			Map<String, Object> body = full();
			((Map<?, ?>) change).forEach((k, v) -> body.put((String) k, v));
			assertThat(save(supplier, body, asRegistrant).andReturn().getResponse().getStatus()).as(change.toString()).isIn(400, 422);
		}
		for (String field : List.of("creditCurrencyId")) {
			Map<String, Object> body = full();
			body.put(field, null);
			save(customer, body, asRegistrant).andExpect(status().isUnprocessableContent());
		}
		for (Map<String, Object> change : List.of(Map.<String, Object>of("creditDays", 0), Map.<String, Object>of("creditDays", 400),
				Map.<String, Object>of("creditLimit", -1), Map.<String, Object>of("businessModel", "BARTER"))) {
			Map<String, Object> body = full();
			body.putAll(change);
			assertThat(save(customer, body, asRegistrant).andReturn().getResponse().getStatus()).as(change.toString()).isIn(400, 422);
		}
		assertThat(count("company_financials", supplier) + count("company_financials", customer)).isZero();
		assertThat(upload(supplier, "PASSPORT", asRegistrant).andReturn().getResponse().getStatus()).isEqualTo(400);
		// a retired currency or payment term stays where it was and is not chosen anew
		save(supplier, full(), asRegistrant).andExpect(status().isOk());
		jdbc.update("UPDATE payment_terms SET active = false WHERE payment_term_id = ?", terms);
		save(supplier, full(), asRegistrant).andExpect(status().isOk());
		save(customer, full(), asRegistrant).andExpect(status().isUnprocessableContent());
	}

	@Test
	void mainCustomersAndInsuranceAreRequiredOfASupplierOnly() throws Exception {
		long supplier = ready("SUPPLIER", asRegistrant);
		jdbc.update("DELETE FROM company_financials WHERE company_id = ?", supplier);
		jdbc.update("DELETE FROM company_main_customers WHERE company_id = ?", supplier);
		companyView(supplier, asRegistrant).andExpect(jsonPath("$.missing",
				contains("main customers and their share of turnover", "product liability insurance (or none)")));
		send(post("/api/companies/{id}/send-for-approval", supplier), "", asRegistrant).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("product liability insurance")));
		Map<String, Object> body = full();
		body.put("insured", null);
		save(supplier, body, asRegistrant);
		companyView(supplier, asRegistrant).andExpect(jsonPath("$.missing", contains("product liability insurance (or none)")));
		for (String part : List.of("insurer", "insuranceCover", "insuranceValidUntil")) { // "yes" needs all of it
			Map<String, Object> partial = full();
			partial.put(part, null);
			save(supplier, partial, asRegistrant).andExpect(status().isOk());
			companyView(supplier, asRegistrant).andExpect(jsonPath("$.missing", contains("product liability insurance (or none)")));
		}
		body.put("insured", false);
		save(supplier, body, asRegistrant);
		companyView(supplier, asRegistrant).andExpect(jsonPath("$.missing", empty()));
		body.put("mainCustomers", List.of());
		save(supplier, body, asRegistrant);
		companyView(supplier, asRegistrant).andExpect(jsonPath("$.missing", contains("main customers and their share of turnover")));
		long customer = ready("CUSTOMER", asRegistrant);
		jdbc.update("DELETE FROM company_financials WHERE company_id = ?", customer);
		companyView(customer, asRegistrant).andExpect(jsonPath("$.missing", empty()));
		// at approval too
		save(supplier, full(), asRegistrant);
		send(post("/api/companies/{id}/send-for-approval", supplier), "", asRegistrant).andExpect(status().isOk());
		jdbc.update("DELETE FROM company_main_customers WHERE company_id = ?", supplier);
		send(post("/api/companies/{id}/approve", supplier), "{}", asManagement).andExpect(status().isUnprocessableContent());
	}

	@Test
	void othersAreNotToldWhichFinancialItemsAreFilledIn() throws Exception {
		long supplier = ready("SUPPLIER", asRegistrant);
		jdbc.update("DELETE FROM company_financials WHERE company_id = ?", supplier);
		String asOther = accounts.bearer(accounts.user(ergo, Role.ERGO_RFQ));
		String asAdmin = accounts.bearer(accounts.user(ergo, Role.ERGO_ADMIN));
		String asQuality = accounts.bearer(accounts.user(ergo, Role.ERGO_QUALITY));
		String generic = "financial information (entered by who registered the company)";
		for (String only : new String[] { "company_main_customers", "" }) {
			if (!only.isEmpty()) {
				for (String token : new String[] { asOther, asAdmin, asQuality }) {
					companyView(supplier, token).andExpect(jsonPath("$.missing", contains(generic)));
				}
				jdbc.update("DELETE FROM " + only + " WHERE company_id = ?", supplier);
			}
			for (String token : new String[] { asOther, asAdmin }) {
				companyView(supplier, token).andExpect(jsonPath("$.missing", contains(generic)));
				assertThat(send(post("/api/companies/{id}/send-for-approval", supplier), "", token).andExpect(status().isUnprocessableContent())
					.andReturn().getResponse().getContentAsString()).contains(generic).doesNotContain("main customers", "insurance");
				assertThat(body(get("/api/companies"), token)).doesNotContain("main customers and", "product liability");
			}
		}
		for (String token : new String[] { asRegistrant, asManagement }) {
			companyView(supplier, token).andExpect(jsonPath("$.missing",
					contains("main customers and their share of turnover", "product liability insurance (or none)")));
		}
	}

	@Test
	void aKamRegistrantWithoutTheCustomerCountsAsGone() throws Exception {
		User kam = accounts.user(ergo, Role.ERGO_KAM);
		String asKam = accounts.bearer(kam);
		long customer = create("CUSTOMER", asKam);
		save(customer, full(), asManagement).andExpect(status().isForbidden());
		jdbc.update("DELETE FROM user_account_assignments WHERE user_id = ?", kam.id);
		view(customer, asManagement).andExpect(jsonPath("$.editable").value(true));
		save(customer, full(), asManagement).andExpect(status().isOk());
		jdbc.update("INSERT INTO user_account_assignments (user_id, customer_company_id) VALUES (?, ?)", kam.id, customer);
		view(customer, asManagement).andExpect(jsonPath("$.editable").value(false));
		view(customer, asKam).andExpect(jsonPath("$.editable").value(true));
	}

	@Test
	void numbersWithAbsurdExponentsAreRefusedNotAnError() throws Exception {
		long supplier = create("SUPPLIER", asRegistrant);
		long customer = create("CUSTOMER", asRegistrant);
		for (String number : List.of("1E+2147483647", "1E+2147483640", "1E+100000", "1E-2147483647", "-1E+2147483647", "1E+13")) {
			for (String field : List.of("creditLimit", "insuranceCover", "turnover", "share")) {
				Map<String, Object> body = full();
				String marker = "\"@@\"";
				switch (field) {
					case "turnover" -> body.put("turnover", List.of(Map.of("year", Year.now().getValue() - 1, "amount", "@@", "currencyId", inr)));
					case "share" -> body.put("mainCustomers", List.of(Map.of("name", "A", "sharePercent", "@@")));
					default -> body.put(field, "@@");
				}
				long company = field.equals("creditLimit") ? customer : supplier;
				String text = json.writeValueAsString(Map.of("version", version(company), "details", body)).replace(marker, number);
				assertThat(send(put(URL, company), text, asRegistrant).andReturn().getResponse().getStatus()).as(field + " " + number).isIn(400, 422);
			}
		}
	}

	@Test
	void everyChangeIsAuditedAndARemovedFileIsKept() throws Exception {
		long supplier = create("SUPPLIER", asRegistrant);
		save(supplier, full(), asRegistrant);
		save(supplier, full(), asRegistrant); // unchanged: nothing recorded
		long file = idOf(upload(supplier, "FINANCIAL_STATEMENT", asRegistrant));
		remove(supplier, file, asRegistrant).andExpect(status().isNoContent());
		download(supplier, file, asRegistrant).andExpect(status().isNotFound());
		remove(supplier, file, asRegistrant).andExpect(status().isNotFound());
		assertThat(jdbc.queryForList("""
				SELECT event_type FROM audit_logs WHERE entity_name = 'Company' AND record_id = ? AND event_type LIKE 'FINANCIAL%'
				ORDER BY audit_log_id""", String.class, supplier))
			.containsExactly("FINANCIAL_UPDATED", "FINANCIAL_FILE_ADDED", "FINANCIAL_FILE_REMOVED");
		Map<String, Object> row = jdbc.queryForMap("SELECT removed_at, removed_by_user_id, document_id FROM company_financial_files WHERE company_financial_file_id = ?", file);
		assertThat(row.get("removed_at")).isNotNull();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM document_contents WHERE document_id = ?", Long.class, row.get("document_id"))).isEqualTo(1);
	}

	@Test
	void aFileIsReachedOnlyThroughItsOwnCompany() throws Exception {
		long one = create("SUPPLIER", asRegistrant);
		long two = create("SUPPLIER", asRegistrant);
		long file = idOf(upload(one, "CREDIT_REPORT", asRegistrant));
		download(two, file, asRegistrant).andExpect(status().isNotFound());
		remove(two, file, asRegistrant).andExpect(status().isNotFound());
		view(two, asRegistrant).andExpect(jsonPath("$.files", empty()));
	}

	// ---------------------------------------------------------------- at the same moment

	@Test
	void staleSavesAreRefusedAndOfTwoAtTheSameMomentOneWins() throws Exception {
		long supplier = create("SUPPLIER", asRegistrant);
		String body = json.writeValueAsString(Map.of("version", version(supplier), "details", full()));
		Callable<Integer> call = () -> send(put(URL, supplier), body, asRegistrant).andReturn().getResponse().getStatus();
		assertThat(together(supplier, call, call)).containsExactlyInAnyOrder(200, 409);
		Map<String, Object> changed = full();
		changed.put("insurer", "Other");
		send(put(URL, supplier), json.writeValueAsString(Map.of("version", 0, "details", changed)), asRegistrant).andExpect(status().isConflict());
		send(put(URL, supplier), json.writeValueAsString(Map.of("details", changed)), asRegistrant).andExpect(status().isBadRequest());
	}

	@Test
	void aRequiredItemCannotBeEmptiedWhileTheCompanyIsBeingSent() throws Exception {
		long supplier = ready("SUPPLIER", asRegistrant);
		Map<String, Object> emptied = full();
		emptied.put("mainCustomers", List.of());
		String body = json.writeValueAsString(Map.of("version", version(supplier), "details", emptied));
		List<Integer> statuses = together(supplier,
				() -> send(put(URL, supplier), body, asRegistrant).andReturn().getResponse().getStatus(),
				() -> send(post("/api/companies/{id}/send-for-approval", supplier), "", asRegistrant).andReturn().getResponse().getStatus());
		assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s < 500);
		boolean pending = "PENDING_APPROVAL".equals(jdbc.queryForObject("SELECT status FROM companies WHERE company_id = ?", String.class, supplier));
		assertThat(count("company_main_customers", supplier) > 0).isEqualTo(pending);
	}

	// ---------------------------------------------------------------- helpers

	private Map<String, Object> full() {
		int year = Year.now().getValue();
		Map<String, Object> d = new LinkedHashMap<>();
		d.put("turnover", List.of(row(year - 2, 1250000.5), row(year - 1, 1500000)));
		d.put("paymentTermId", terms);
		d.put("creditLimit", 900000);
		d.put("creditCurrencyId", inr);
		d.put("creditDays", 60);
		d.put("businessModel", "COMMISSION");
		d.put("mainCustomers", List.of(Map.of("name", SECRET, "sharePercent", 40), Map.of("name", "Second", "sharePercent", 60)));
		d.put("insured", true);
		d.put("insurer", "New India");
		d.put("insuranceCover", 5000000);
		d.put("insuranceCurrencyId", inr);
		d.put("insuranceValidUntil", "2028-03-31");
		return d;
	}

	private Map<String, Object> row(int year, Number amount) {
		return Map.of("year", year, "amount", amount, "currencyId", inr);
	}

	private static org.hamcrest.Matcher<String> containing(String text) {
		// a customer has no main customers: any financial value will do there
		return org.hamcrest.Matchers.either(containsString(text)).or(containsString("\"creditDays\":60"));
	}

	private static org.springframework.test.web.servlet.ResultMatcher content(org.hamcrest.Matcher<String> matcher) {
		return org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(matcher);
	}

	private String body(MockHttpServletRequestBuilder request, String token) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)).andReturn().getResponse().getContentAsString();
	}

	private ResultActions view(long company, String token) throws Exception {
		return mvc.perform(get(URL, company).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions companyView(long company, String token) throws Exception {
		return mvc.perform(get("/api/companies/{id}", company).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions save(long company, Map<String, Object> details, String token) throws Exception {
		return send(put(URL, company), json.writeValueAsString(Map.of("version", version(company), "details", details)), token);
	}

	private ResultActions upload(long company, String kind, String token) throws Exception {
		return mvc.perform(multipart(URL + "/files", company)
			.file(new MockMultipartFile("info", "", MediaType.APPLICATION_JSON_VALUE, "{\"kind\": \"%s\"}".formatted(kind).getBytes(StandardCharsets.UTF_8)))
			.file(new MockMultipartFile("file", "financial.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
			.header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions download(long company, long file, String token) throws Exception {
		return mvc.perform(get(URL + "/files/{file}/content", company, file).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions remove(long company, long file, String token) throws Exception {
		return mvc.perform(delete(URL + "/files/{file}", company, file).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String body, String token) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private static long idOf(ResultActions created) throws Exception {
		return JsonPath.<Number>read(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id").longValue();
	}

	private long create(String type, String token) throws Exception {
		return idOf(send(post("/api/companies"), """
				{"type": "%s", "profile": {"name": "Financed %d", "businessType": "MANUFACTURER", "addressLine1": "Plot 4",
				 "city": "Pune", "state": "Maharashtra", "postalCode": "411019", "country": "India", "taxId": "T1",
				 "primaryContactName": "Asha Rao", "primaryContactJobTitle": "Director",
				 "primaryContactEmail": "asha@example.dev", "primaryContactPhone": "+91 1"}}"""
			.formatted(type, SEQ.incrementAndGet()), token));
	}

	private long ready(String type, String token) throws Exception {
		long company = create(type, token);
		Contacts.allToMain(mvc, token, company);
		RegistrationFixture.fill(jdbc, company);
		if (type.equals("SUPPLIER")) {
			Audits.supplierAudit(mvc, accounts.bearer(accounts.user(ergo, Role.ERGO_QUALITY)), company);
		}
		return company;
	}

	private long count(String table, long company) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE company_id = ?", Long.class, company);
	}

	private long version(long company) {
		return jdbc.queryForObject("SELECT row_version FROM companies WHERE company_id = ?", Long.class, company);
	}

	/** Holds the company row until every call waits behind it, then lets them go together. */
	@SafeVarargs
	private List<Integer> together(long company, Callable<Integer>... calls) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(calls.length);
		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			held.createStatement().execute("SELECT 1 FROM companies WHERE company_id = " + company + " FOR UPDATE");
			List<Future<Integer>> futures = new ArrayList<>();
			for (Callable<Integer> call : calls) {
				futures.add(pool.submit(call));
			}
			int waiting = 0;
			for (int i = 0; i < 100 && waiting < calls.length; i++) {
				Thread.sleep(100);
				waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
			}
			held.commit();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> future : futures) {
				statuses.add(future.get(60, TimeUnit.SECONDS));
			}
			assertThat(waiting).as("every call really was waiting at the same time").isEqualTo(calls.length);
			return statuses;
		}
		finally {
			pool.shutdownNow();
		}
	}

}
