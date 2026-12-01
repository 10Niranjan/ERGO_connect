package com.ergo.connect.masterdata.access;

import static com.ergo.connect.common.security.CompanyType.CUSTOMER;
import static com.ergo.connect.common.security.CompanyType.ERGO;
import static com.ergo.connect.common.security.CompanyType.SUPPLIER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.common.security.Role;
import com.jayway.jsonpath.JsonPath;

/**
 * Registration slice 2 (client items 1-13, decisions D2, D3, D9): the General fields, a responsible person for each of
 * the five contact roles, and the required list enforced when a company is sent for approval and when it is approved.
 */
@IntegrationTest
class CompanyContactsTests {

	private static final AtomicInteger SEQ = new AtomicInteger();

	private static final String ALL_TO_MAIN = """
			{"mainContactRoles": ["COMMERCIAL", "QUALITY", "ACCOUNTS", "LOGISTICS", "MANAGEMENT"], "contacts": []}""";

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

	Accounts accounts;

	Company ergo;

	String asRfq;

	String asManagement;

	@BeforeEach
	void setUp() throws Exception {
		accounts = new Accounts(companies, users, encoder, mvc, otpCodes);
		ergo = accounts.company(ERGO);
		asRfq = accounts.bearer(accounts.user(ergo, Role.ERGO_RFQ));
		asManagement = accounts.bearer(accounts.user(ergo, Role.ERGO_MANAGEMENT));
	}

	// ---------------------------------------------------------------- contacts and their roles

	@Test
	void eachRoleNamesOneResponsiblePersonAndOnePersonMayHoldSeveral() throws Exception {
		long company = create("CUSTOMER", complete());
		contacts(company, """
				{"mainContactRoles": ["COMMERCIAL", "MANAGEMENT"], "contacts": [
				  {"name": "Quality Lead", "jobTitle": "QA head", "email": "qa@example.dev", "phone": "+91 1",
				   "roles": ["QUALITY"]},
				  {"name": "Back Office", "email": "office@example.dev", "roles": ["ACCOUNTS", "LOGISTICS"]}]}""", asRfq)
			.andExpect(status().isOk());

		mvc.perform(get("/api/companies/{id}/contacts", company).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.editable").value(true))
			.andExpect(jsonPath("$.mainContactRoles", containsInAnyOrder("COMMERCIAL", "MANAGEMENT")))
			.andExpect(jsonPath("$.contacts[*].name", contains("Quality Lead", "Back Office")))
			.andExpect(jsonPath("$.contacts[0].jobTitle").value("QA head"))
			.andExpect(jsonPath("$.contacts[1].roles", containsInAnyOrder("ACCOUNTS", "LOGISTICS")));
	}

	@Test
	void aRoleCannotHaveTwoPeopleAndAFurtherContactNeedsARole() throws Exception {
		long company = create("CUSTOMER", complete());
		contacts(company, """
				{"mainContactRoles": ["QUALITY"], "contacts": [{"name": "A", "email": "a@example.dev", "roles": ["QUALITY"]}]}""",
				asRfq)
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("quality")));
		contacts(company, """
				{"mainContactRoles": [], "contacts": [{"name": "A", "email": "a@example.dev", "roles": ["ACCOUNTS"]},
				  {"name": "B", "email": "b@example.dev", "roles": ["ACCOUNTS"]}]}""", asRfq)
			.andExpect(status().isUnprocessableContent());
		contacts(company, """
				{"mainContactRoles": ["QUALITY", "QUALITY"], "contacts": []}""", asRfq)
			.andExpect(status().isUnprocessableContent());
		contacts(company, """
				{"mainContactRoles": [], "contacts": [{"name": "A", "email": "a@example.dev", "roles": []}]}""", asRfq)
			.andExpect(status().isUnprocessableContent());
		// nothing of a refused request is kept
		assertThat(count("company_contacts", company)).isZero();
		assertThat(count("company_contact_roles", company)).isZero();

		// the database holds the same rules for any other write path
		contacts(company, ALL_TO_MAIN, asRfq).andExpect(status().isOk());
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO company_contact_roles (company_id, contact_role) VALUES (?, 'QUALITY')", company))
			.hasMessageContaining("uq_company_contact_roles");
		long other = create("CUSTOMER", complete());
		long theirs = jdbc.queryForObject("""
				INSERT INTO company_contacts (company_id, contact_name, email) VALUES (?, 'Theirs', 't@example.dev')
				RETURNING contact_id""", Long.class, other);
		jdbc.update("DELETE FROM company_contact_roles WHERE company_id = ? AND contact_role = 'QUALITY'", company);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO company_contact_roles (company_id, contact_role, contact_id) VALUES (?, 'QUALITY', ?)", company,
				theirs))
			.hasMessageContaining("fk_contact_roles_contact");
		// and the API does not accept another company's contact id
		contacts(company, """
				{"mainContactRoles": [], "contacts": [{"id": %d, "name": "Hijack", "email": "h@example.dev",
				  "roles": ["QUALITY"]}]}""".formatted(theirs), asRfq)
			.andExpect(status().isUnprocessableContent());
		assertThat(jdbc.queryForObject("SELECT contact_name FROM company_contacts WHERE contact_id = ?", String.class,
				theirs)).isEqualTo("Theirs");
	}

	@Test
	void contactsAreKeptChangedAndRemovedAndEveryChangeIsAudited() throws Exception {
		long company = create("CUSTOMER", complete());
		String first = contacts(company, """
				{"mainContactRoles": ["COMMERCIAL"], "contacts": [
				  {"name": "Stays", "email": "stays@example.dev", "roles": ["QUALITY", "ACCOUNTS"]},
				  {"name": "Leaves", "email": "leaves@example.dev", "roles": ["LOGISTICS", "MANAGEMENT"]}]}""", asRfq)
			.andReturn().getResponse().getContentAsString();
		long stays = JsonPath.<Number>read(first, "$.contacts[0].id").longValue();
		long versionBefore = version(company);

		String second = """
				{"mainContactRoles": ["COMMERCIAL", "QUALITY"], "contacts": [
				  {"id": %d, "name": "Stays", "email": "stays@example.dev", "roles": ["ACCOUNTS"]},
				  {"name": "Joins", "email": "joins@example.dev", "roles": ["LOGISTICS", "MANAGEMENT"]}]}""".formatted(stays);
		contacts(company, second, asRfq)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.contacts[0].id").value((int) stays))
			.andExpect(jsonPath("$.contacts[*].name", contains("Stays", "Joins")))
			.andExpect(jsonPath("$.mainContactRoles", containsInAnyOrder("COMMERCIAL", "QUALITY")));
		assertThat(count("company_contacts", company)).isEqualTo(2);
		assertThat(count("company_contact_roles", company)).isEqualTo(5);
		// a concurrent send or approval must not pass over a contact change
		assertThat(version(company)).isGreaterThan(versionBefore);

		var history = jdbc.queryForList("""
				SELECT old_value, new_value, changed_by_role_code FROM audit_logs
				WHERE entity_name = 'Company' AND record_id = ? AND event_type = 'CONTACTS_UPDATED' ORDER BY audit_log_id""",
				company);
		assertThat(history).hasSize(2);
		assertThat((String) history.get(1).get("old_value")).contains("Leaves");
		assertThat((String) history.get(1).get("new_value")).contains("Joins").doesNotContain("Leaves");
		assertThat(history.get(1).get("changed_by_role_code")).isEqualTo("ERGO_RFQ");

		// saving the same again changes nothing and records nothing
		String third = contacts(company, second.replace("{\"name\": \"Joins\"", "{\"id\": %d, \"name\": \"Joins\""
			.formatted(jdbc.queryForObject(
					"SELECT contact_id FROM company_contacts WHERE company_id = ? AND contact_name = 'Joins'", Long.class,
					company))), asRfq)
			.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		assertThat(third).contains("Joins");
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_logs WHERE entity_name = 'Company' AND record_id = ?
				AND event_type = 'CONTACTS_UPDATED'""", Long.class, company)).isEqualTo(2);
	}

	// ---------------------------------------------------------------- the required list

	@Test
	void sendingNamesEachMissingItemAndSoDoesApproval() throws Exception {
		long company = create("CUSTOMER", "{\"name\": \"Bare %d Customer\"}".formatted(SEQ.incrementAndGet()));
		mvc.perform(get("/api/companies/{id}", company).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(jsonPath("$.missing", contains("business type", "country",
					"registered address (street, city, state, postal code)", "registration or tax number",
					"main contact (name, job title, email, phone)",
					"contact roles (commercial, quality, accounts, logistics, management)")));
		// with everything else in place, one gap in a group is enough to name that group and nothing else
		update(company, complete(), asRfq)
			.andExpect(jsonPath("$.missing", contains("contact roles (commercial, quality, accounts, logistics, management)")));
		contacts(company, ALL_TO_MAIN, asRfq).andExpect(status().isOk());
		Map.of("businessType", "business type", "country", "country", "addressLine1", "registered address", "city",
				"registered address", "state", "registered address", "postalCode", "registered address", "taxId",
				"registration or tax number", "primaryContactName", "main contact", "primaryContactJobTitle", "main contact",
				"primaryContactEmail", "main contact")
			.forEach((gap, name) -> refusedFor(company, gap, name));
		refusedFor(company, "primaryContactPhone", "main contact");
		update(company, complete(), asRfq).andExpect(jsonPath("$.missing", empty()));
		contacts(company, "{\"mainContactRoles\": [\"COMMERCIAL\", \"QUALITY\", \"ACCOUNTS\"], \"contacts\": []}", asRfq);
		mvc.perform(post("/api/companies/{id}/send-for-approval", company).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("contact roles (logistics, management)")));
		contacts(company, ALL_TO_MAIN, asRfq);
		mvc.perform(post("/api/companies/{id}/send-for-approval", company).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(status().isOk());

		// a company pending from before a rule existed is not approved with gaps (D9), only sent back or rejected
		jdbc.update("UPDATE companies SET business_type = NULL, state = NULL WHERE company_id = ?", company);
		mvc.perform(get("/api/companies/{id}", company).header(HttpHeaders.AUTHORIZATION, asManagement))
			.andExpect(jsonPath("$.actions", not(hasItem("APPROVE"))))
			.andExpect(jsonPath("$.actions", hasItem("REQUEST_INFO")))
			.andExpect(jsonPath("$.actions", hasItem("REJECT")));
		send(post("/api/companies/{id}/approve", company), "{}", asManagement)
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("business type")))
			.andExpect(jsonPath("$.detail").value(containsString("registered address")));
		jdbc.update("UPDATE companies SET business_type = 'OEM', state = 'Goa' WHERE company_id = ?", company);
		send(post("/api/companies/{id}/approve", company), "{}", asManagement).andExpect(status().isOk());
	}

	// ---------------------------------------------------------------- general fields

	@Test
	void theGeneralFieldsAreStoredAndChecked() throws Exception {
		long company = create("SUPPLIER", complete());
		String body = complete().replace("{\"name\"", """
				{"shortName": "Shorty", "yearEstablished": 1998, "employeeCount": 120,
				 "industries": "automotive, aerospace", "name\"""");
		update(company, body, asRfq)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.shortName").value("Shorty"))
			.andExpect(jsonPath("$.profile.businessType").value("MANUFACTURER"))
			.andExpect(jsonPath("$.profile.yearEstablished").value(1998))
			.andExpect(jsonPath("$.profile.employeeCount").value(120))
			.andExpect(jsonPath("$.profile.industries").value("automotive, aerospace"))
			.andExpect(jsonPath("$.profile.primaryContactJobTitle").value("Director"));

		update(company, body.replace("1998", String.valueOf(java.time.Year.now().getValue() + 1)), asRfq)
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("future")));
		update(company, body.replace("1998", "1700"), asRfq).andExpect(status().isBadRequest());
		update(company, body.replace("120", "0"), asRfq).andExpect(status().isBadRequest());
		update(company, body.replace("MANUFACTURER", "PIRATE"), asRfq).andExpect(status().isBadRequest());
	}

	@Test
	void badContactInputIsRefused() throws Exception {
		long company = create("SUPPLIER", complete());
		for (String contact : new String[] { "\"name\": \" \", \"email\": \"a@example.dev\", \"roles\": [\"QUALITY\"]",
				"\"name\": \"A\", \"email\": \"not-an-email\", \"roles\": [\"QUALITY\"]",
				"\"name\": \"A\", \"roles\": [\"QUALITY\"]",
				"\"name\": \"A\", \"email\": \"a@example.dev\", \"roles\": [\"CHIEF\"]",
				"\"name\": \"A\", \"email\": \"a@example.dev\", \"roles\": [null]" }) {
			contacts(company, "{\"mainContactRoles\": [], \"contacts\": [{%s}]}".formatted(contact), asRfq)
				.andExpect(status().isBadRequest());
		}
		String many = IntStream.range(0, 21)
			.mapToObj(i -> "{\"name\": \"C%d\", \"email\": \"c%d@example.dev\", \"roles\": [\"QUALITY\"]}".formatted(i, i))
			.collect(Collectors.joining(","));
		contacts(company, "{\"mainContactRoles\": [], \"contacts\": [%s]}".formatted(many), asRfq)
			.andExpect(status().isBadRequest());
		contacts(company, "{\"contacts\": []}", asRfq).andExpect(status().isBadRequest());
	}

	// ---------------------------------------------------------------- who may see and change (C3)

	@Test
	void aCompanyMaintainsItsOwnContactsAndBasicDetailsButCannotEmptyARequiredOne() throws Exception {
		long customer = create("CUSTOMER", complete());
		contacts(customer, ALL_TO_MAIN, asRfq);
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id = ?", customer);
		Company own = companies.findById(customer).orElseThrow();
		String asBuyer = accounts.bearer(accounts.user(own, Role.CUSTOMER_RFQ));

		// may change: another person takes a role
		contacts(customer, """
				{"mainContactRoles": ["COMMERCIAL", "ACCOUNTS", "LOGISTICS", "MANAGEMENT"],
				 "contacts": [{"name": "Own QA", "email": "ownqa@example.dev", "roles": ["QUALITY"]}]}""", asBuyer)
			.andExpect(status().isOk());
		update(customer, complete().replace("Pune", "Nashik"), asBuyer)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.city").value("Nashik"))
			.andExpect(jsonPath("$.missing").doesNotExist());
		// may not leave a role without anybody, or blank a required detail
		contacts(customer, "{\"mainContactRoles\": [\"COMMERCIAL\"], \"contacts\": []}", asBuyer)
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("quality")));
		for (String field : new String[] { "businessType", "state", "primaryContactPhone" }) {
			update(customer, without(complete(), field), asBuyer).andExpect(status().isUnprocessableContent());
		}
		assertThat(jdbc.queryForObject("SELECT state FROM companies WHERE company_id = ?", String.class, customer))
			.isEqualTo("Maharashtra");
		assertThat(count("company_contacts", customer)).isEqualTo(1);
		// ERGO may (the company then shows it as still needed)
		update(customer, without(complete(), "state"), asRfq)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.missing", contains("registered address (street, city, state, postal code)")));
	}

	@Test
	void contactsFollowTheCompanysOwnRecordScope() throws Exception {
		long supplier = create("SUPPLIER", complete());
		long customer = create("CUSTOMER", complete());
		contacts(supplier, ALL_TO_MAIN, asRfq);
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id IN (?, ?)", supplier, customer);
		Company supplierCompany = companies.findById(supplier).orElseThrow();
		Company customerCompany = companies.findById(customer).orElseThrow();
		Company otherSupplier = accounts.company(SUPPLIER);

		// its own people: all see, only the editing roles change
		String viewOnly = accounts.bearer(accounts.user(supplierCompany, Role.SUPPLIER_QUALITY));
		mvc.perform(get("/api/companies/{id}/contacts", supplier).header(HttpHeaders.AUTHORIZATION, viewOnly))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.editable").value(false));
		contacts(supplier, ALL_TO_MAIN, viewOnly).andExpect(status().isForbidden());

		// anybody else's company does not exist for them
		for (String outsider : new String[] { accounts.bearer(accounts.user(otherSupplier, Role.SUPPLIER_RFQ)),
				accounts.bearer(accounts.user(customerCompany, Role.CUSTOMER_RFQ)),
				accounts.bearer(accounts.user(ergo, Role.ERGO_KAM)),
				accounts.bearer(accounts.user(ergo, Role.ERGO_NPD)) }) {
			mvc.perform(get("/api/companies/{id}/contacts", supplier).header(HttpHeaders.AUTHORIZATION, outsider))
				.andExpect(status().isNotFound());
		}
		contacts(supplier, ALL_TO_MAIN, accounts.bearer(accounts.user(otherSupplier, Role.SUPPLIER_RFQ)))
			.andExpect(status().isNotFound());
		contacts(supplier, ALL_TO_MAIN, accounts.bearer(accounts.user(customerCompany, Role.CUSTOMER_RFQ)))
			.andExpect(status().isNotFound());

		// Management reads, never writes; Quality reads suppliers, and never an unapproved customer
		String quality = accounts.bearer(accounts.user(ergo, Role.ERGO_QUALITY));
		for (String reader : new String[] { asManagement, quality }) {
			mvc.perform(get("/api/companies/{id}/contacts", supplier).header(HttpHeaders.AUTHORIZATION, reader))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.editable").value(false));
			contacts(supplier, ALL_TO_MAIN, reader).andExpect(status().isForbidden());
		}
		jdbc.update("UPDATE companies SET status = 'DRAFT' WHERE company_id = ?", customer);
		mvc.perform(get("/api/companies/{id}/contacts", customer).header(HttpHeaders.AUTHORIZATION, quality))
			.andExpect(status().isNotFound());
		mvc.perform(get("/api/companies/{id}/contacts", supplier)).andExpect(status().isUnauthorized());
	}

	@Test
	void contactsAreLockedWhileManagementDecides() throws Exception {
		long customer = create("CUSTOMER", complete());
		contacts(customer, ALL_TO_MAIN, asRfq);
		mvc.perform(post("/api/companies/{id}/send-for-approval", customer).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(status().isOk());

		mvc.perform(get("/api/companies/{id}/contacts", customer).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(jsonPath("$.editable").value(false))
			.andExpect(jsonPath("$.mainContactRoles", hasSize(5)));
		contacts(customer, "{\"mainContactRoles\": [], \"contacts\": []}", asRfq).andExpect(status().isConflict());
		assertThat(count("company_contact_roles", customer)).isEqualTo(5);

		send(post("/api/companies/{id}/request-info", customer), "{\"comment\": \"Who handles quality?\"}", asManagement)
			.andExpect(status().isOk());
		contacts(customer, "{\"mainContactRoles\": [], \"contacts\": []}", asRfq)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.mainContactRoles", empty()));
	}

	@Test
	void aSupplierStillNeedsItsAuditReportAsWell() throws Exception {
		long supplier = create("SUPPLIER", complete());
		contacts(supplier, ALL_TO_MAIN, asRfq);
		mvc.perform(get("/api/companies/{id}", supplier).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(jsonPath("$.missing", contains("audit report")));
		Audits.supplierAudit(mvc, accounts.bearer(accounts.user(ergo, Role.ERGO_QUALITY)), supplier);
		mvc.perform(get("/api/companies/{id}", supplier).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(jsonPath("$.missing", empty()));
	}

	// ---------------------------------------------------------------- security review findings

	@Test
	void aCompanyCannotHandARoleFromAPersonToAMainContactWithNoNameOrEmail() throws Exception {
		long customer = create("CUSTOMER", complete());
		String withQualityPerson = """
				{"mainContactRoles": ["COMMERCIAL", "ACCOUNTS", "LOGISTICS", "MANAGEMENT"],
				 "contacts": [{"name": "Real Person", "email": "real@example.dev", "roles": ["QUALITY"]}]}""";
		contacts(customer, withQualityPerson, asRfq);
		// an older active company whose main contact was never filled in (decision D9 allows that)
		jdbc.update("UPDATE companies SET status = 'ACTIVE', primary_contact_name = NULL WHERE company_id = ?", customer);
		String asBuyer = accounts.bearer(accounts.user(companies.findById(customer).orElseThrow(), Role.CUSTOMER_RFQ));

		contacts(customer, ALL_TO_MAIN, asBuyer).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("main contact")));
		assertThat(count("company_contacts", customer)).isEqualTo(1);
		// roles the blank main contact already held may stay where they are
		contacts(customer, withQualityPerson, asBuyer).andExpect(status().isOk());
		// ERGO may, and sees the gap
		contacts(customer, ALL_TO_MAIN, asRfq).andExpect(status().isOk());
	}

	@Test
	void aSaveBasedOnAnOlderStateIsRefused() throws Exception {
		long customer = create("CUSTOMER", complete());
		String opened = mvc.perform(get("/api/companies/{id}/contacts", customer).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andReturn().getResponse().getContentAsString();
		long seen = JsonPath.<Number>read(opened, "$.version").longValue();
		// somebody else saves in between
		String saved = contacts(customer, ALL_TO_MAIN, asRfq).andReturn().getResponse().getContentAsString();
		long after = JsonPath.<Number>read(saved, "$.version").longValue();
		assertThat(after).isGreaterThan(seen).isEqualTo(version(customer));

		String mine = "{\"version\": %d, \"mainContactRoles\": [], \"contacts\": []}";
		contacts(customer, mine.formatted(seen), asRfq).andExpect(status().isConflict());
		assertThat(count("company_contact_roles", customer)).isEqualTo(5);
		contacts(customer, mine.formatted(after), asRfq).andExpect(status().isOk());
		assertThat(count("company_contact_roles", customer)).isZero();
	}

	@Test
	void theHistoryTellsEveryFieldApart() throws Exception {
		long customer = create("CUSTOMER", complete());
		String first = contacts(customer, """
				{"mainContactRoles": [], "contacts": [{"name": "A", "jobTitle": "Lead", "email": "a@example.dev",
				  "roles": ["QUALITY"]}]}""", asRfq).andReturn().getResponse().getContentAsString();
		long id = JsonPath.<Number>read(first, "$.contacts[0].id").longValue();
		// the same text moved from the job title to the phone is a change
		contacts(customer, """
				{"mainContactRoles": [], "contacts": [{"id": %d, "name": "A", "phone": "Lead", "email": "a@example.dev",
				  "roles": ["QUALITY"]}]}""".formatted(id), asRfq).andExpect(status().isOk());

		var changes = jdbc.queryForList("""
				SELECT new_value FROM audit_logs WHERE entity_name = 'Company' AND record_id = ?
				AND event_type = 'CONTACTS_UPDATED' ORDER BY audit_log_id""", String.class, customer);
		assertThat(changes).hasSize(2);
		assertThat(changes.get(0)).contains("\"jobTitle\":\"Lead\"");
		assertThat(changes.get(1)).contains("\"phone\":\"Lead\"").doesNotContain("\"jobTitle\":\"Lead\"");
	}

	@Test
	void aNameOfOnlyUnicodeSpacesIsNotAName() throws Exception {
		long customer = create("CUSTOMER", complete());
		contacts(customer, """
				{"mainContactRoles": [], "contacts": [{"name": "\\u2003\\u2003", "email": "a@example.dev",
				  "roles": ["QUALITY"]}]}""", asRfq)
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(containsString("name")));
		assertThat(count("company_contacts", customer)).isZero();
	}

	@Test
	void noInvisibleTextCountsAsAFilledField() throws Exception {
		long customer = create("CUSTOMER", complete());
		contacts(customer, ALL_TO_MAIN, asRfq).andExpect(status().isOk());
		// no-break, figure, narrow no-break, zero-width, byte order mark, control and NUL: nothing a person can see
		for (String nothing : new String[] { "\\u00a0", "\\u2007", "\\u202f", "\\u200b", "\\ufeff", "\\u0001", "\\u0000",
				"\\u00a0\\u200b \\u0001" }) {
			contacts(customer, """
					{"mainContactRoles": [], "contacts": [{"name": "%s", "email": "a@example.dev", "roles": ["QUALITY"]}]}"""
				.formatted(nothing), asRfq).andExpect(status().isBadRequest());
			for (String field : new String[] { "Asha Rao", "Director", "+91 20 5555 0100" }) {
				update(customer, complete().replace(field, nothing), asRfq).andExpect(status().isOk())
					.andExpect(jsonPath("$.missing", contains("main contact (name, job title, email, phone)")));
			}
			update(customer, complete().replace("Plot 4, MIDC", nothing), asRfq).andExpect(status().isOk())
				.andExpect(jsonPath("$.missing", contains("registered address (street, city, state, postal code)")));
			update(customer, complete().replaceAll("Contacted \\d+", java.util.regex.Matcher.quoteReplacement(nothing)), asRfq)
				.andExpect(status().isBadRequest());
		}
		assertThat(count("company_contacts", customer)).isZero();
		// a company's own user cannot empty a required detail that way either
		update(customer, complete(), asRfq).andExpect(status().isOk());
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id = ?", customer);
		String asBuyer = accounts.bearer(accounts.user(companies.findById(customer).orElseThrow(), Role.CUSTOMER_RFQ));
		update(customer, complete().replace("Asha Rao", "\\u200b"), asBuyer).andExpect(status().isUnprocessableContent());
	}

	@Test
	void controlCharactersInsideATextAreDroppedNotStored() throws Exception {
		long customer = create("CUSTOMER", complete());
		update(customer, complete().replace("Plot 4, MIDC", "Plot\\u0000 4\\u0001"), asRfq).andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.addressLine1").value("Plot 4"));
		contacts(customer, """
				{"mainContactRoles": [], "contacts": [{"name": "A\\u0000sha", "jobTitle": "\\u0000", "email": "a@example.dev",
				  "phone": "1\\u00002", "roles": ["QUALITY"]}]}""", asRfq)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.contacts[0].name").value("Asha"))
			.andExpect(jsonPath("$.contacts[0].jobTitle").doesNotExist())
			.andExpect(jsonPath("$.contacts[0].phone").value("12"));
		// a pasted line break or tab separates words, so it becomes a space
		update(customer, complete().replace("Plot 4, MIDC", "Plot 5\\r\\nSector 9\\tEast\\n"), asRfq).andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.addressLine1").value("Plot 5 Sector 9 East"));
	}

	@Test
	void aCompanyCannotGiveAnUnassignedRoleToAMainContactWithNoNameOrEmailEither() throws Exception {
		// an existing company as V49 leaves it: no roles yet, the main contact never filled in
		Company legacy = accounts.company(CUSTOMER);
		String asBuyer = accounts.bearer(accounts.user(legacy, Role.CUSTOMER_RFQ));
		contacts(legacy.id, ALL_TO_MAIN, asBuyer).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("main contact")));
		assertThat(count("company_contact_roles", legacy.id)).isZero();
		contacts(legacy.id, """
				{"mainContactRoles": [], "contacts": [{"name": "Real", "email": "r@example.dev", "roles": ["QUALITY"]}]}""", asBuyer)
			.andExpect(status().isOk());
	}

	@Test
	void aSaveMustNameTheVersionItIsBasedOn() throws Exception {
		long customer = create("CUSTOMER", complete());
		send(put("/api/companies/{id}/contacts", customer), ALL_TO_MAIN, asRfq).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value(containsString("version")));
	}

	@Test
	void ofTwoSavesAtTheSameMomentOneWinsAndTheOtherIsAConflict() throws Exception {
		long customer = create("CUSTOMER", complete());
		long person = JsonPath.<Number>read(contacts(customer, """
				{"mainContactRoles": ["COMMERCIAL"], "contacts": [{"name": "P", "email": "p@example.dev", "roles": ["QUALITY"]}]}""",
				asRfq).andReturn().getResponse().getContentAsString(), "$.contacts[0].id").longValue();
		long version = version(customer);
		String kept = "\"contacts\": [{\"id\": %d, \"name\": \"P\", \"email\": \"p@example.dev\", \"roles\": [%s]}]}";
		String one = ("{\"version\": %d, \"mainContactRoles\": [], " + kept).formatted(version, person, "\"QUALITY\", \"COMMERCIAL\"");
		String two = ("{\"version\": %d, \"mainContactRoles\": [\"COMMERCIAL\"], " + kept).formatted(version, person,
				"\"QUALITY\", \"ACCOUNTS\"");
		assertOneWinner(together(customer,
				() -> send(put("/api/companies/{id}/contacts", customer), one, asRfq).andReturn().getResponse().getStatus(),
				() -> send(put("/api/companies/{id}/contacts", customer), two, asRfq).andReturn().getResponse().getStatus()));
	}

	@Test
	void aSaveAndASendForApprovalAtTheSameMomentDoNotBothGoThrough() throws Exception {
		long customer = create("CUSTOMER", complete());
		contacts(customer, ALL_TO_MAIN, asRfq).andExpect(status().isOk());
		String emptied = "{\"version\": %d, \"mainContactRoles\": [], \"contacts\": []}".formatted(version(customer));
		assertOneWinner(together(customer,
				() -> send(put("/api/companies/{id}/contacts", customer), emptied, asRfq).andReturn().getResponse().getStatus(),
				() -> send(post("/api/companies/{id}/send-for-approval", customer), "", asRfq).andReturn().getResponse().getStatus()));
		String state = jdbc.queryForObject("SELECT status FROM companies WHERE company_id = ?", String.class, customer);
		// never pending with nobody responsible
		assertThat(count("company_contact_roles", customer)).isEqualTo(state.equals("PENDING_APPROVAL") ? 5 : 0);
	}

	private static void assertOneWinner(List<Integer> statuses) {
		assertThat(statuses).as("statuses").containsOnlyOnce(200);
		assertThat(statuses).filteredOn(s -> s != 200).allMatch(s -> s == 409 || s == 422);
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

	// ---------------------------------------------------------------- helpers

	private static String complete() {
		return """
				{"name": "Contacted %d", "businessType": "MANUFACTURER", "addressLine1": "Plot 4, MIDC", "city": "Pune",
				 "state": "Maharashtra", "postalCode": "411019", "country": "India", "taxId": "29ABCDE1234F1Z5",
				 "primaryContactName": "Asha Rao", "primaryContactJobTitle": "Director",
				 "primaryContactEmail": "asha@example.dev", "primaryContactPhone": "+91 20 5555 0100"}"""
			.formatted(SEQ.incrementAndGet());
	}

	/** Saving without {@code gap} makes sending for approval refuse, naming {@code item}. */
	private void refusedFor(long company, String gap, String item) {
		try {
			update(company, without(complete(), gap), asRfq).andExpect(status().isOk())
				.andExpect(jsonPath("$.missing", hasSize(1)));
			mvc.perform(post("/api/companies/{id}/send-for-approval", company).header(HttpHeaders.AUTHORIZATION, asRfq))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.detail").value(containsString(item)));
		}
		catch (Exception e) {
			throw new AssertionError(gap, e);
		}
	}

	/** The profile with one field left out. */
	private static String without(String profile, String field) {
		return profile.replaceAll("\"" + field + "\": \"[^\"]*\"", "\"unused\": null").replace(", \"unused\": null", "")
			.replace("\"unused\": null,", "");
	}

	private long create(String type, String profile) throws Exception {
		long id = JsonPath.<Number>read(send(post("/api/companies"),
				"{\"type\": \"%s\", \"profile\": %s}".formatted(type, profile), asRfq)
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id").longValue();
		RegistrationFixture.fill(jdbc, id);
		return id;
	}

	private ResultActions update(long company, String profile, String token) throws Exception {
		return send(put("/api/companies/{id}", company), profile, token);
	}

	/** As the screen does: based on the current version unless the body names one itself. */
	private ResultActions contacts(long company, String body, String token) throws Exception {
		String versioned = body.contains("\"version\"") ? body
				: body.replaceFirst("\\{", "{\"version\": " + version(company) + ", ");
		return send(put("/api/companies/{id}/contacts", company), versioned, token);
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String body, String token) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private long count(String table, long company) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE company_id = ?", Long.class, company);
	}

	private long version(long company) {
		return jdbc.queryForObject("SELECT row_version FROM companies WHERE company_id = ?", Long.class, company);
	}

}
