package com.ergo.connect.masterdata.access;

import static com.ergo.connect.common.security.CompanyType.ERGO;
import static com.ergo.connect.common.security.CompanyType.SUPPLIER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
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
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.common.security.Role;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Registration slice 3 (client items 22-40, decision D3): the Process, Quality and Compliance tabs and their files.
 * ERGO-internal: a customer or supplier reaches none of it, by any route.
 */
@IntegrationTest
class CompanyRegistrationTests {

	private static final AtomicInteger SEQ = new AtomicInteger();

	private static final String URL = "/api/companies/{id}/registration";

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

	String asRfq;

	String asManagement;

	String asQuality;

	long process;

	long subprocess;

	long material;

	long coating;

	long iso9001;

	@BeforeEach
	void setUp() throws Exception {
		accounts = new Accounts(companies, users, encoder, mvc, otpCodes);
		ergo = accounts.company(ERGO);
		asRfq = accounts.bearer(accounts.user(ergo, Role.ERGO_RFQ));
		asManagement = accounts.bearer(accounts.user(ergo, Role.ERGO_MANAGEMENT));
		asQuality = accounts.bearer(accounts.user(ergo, Role.ERGO_QUALITY));
		process = master("processes", "process", ", process_type", ", 'INHOUSE'");
		subprocess = master("processes", "process", ", process_type", ", 'OUTSOURCED'");
		material = master("materials", "material", "", "");
		coating = master("coatings", "coating", "", "");
		iso9001 = jdbc.queryForObject("SELECT certificate_type_id FROM certificate_types WHERE certificate_type_code = 'ISO9001'",
				Long.class);
	}

	// ---------------------------------------------------------------- what is stored

	@Test
	void theClientsEightCertificatesAreAMasterListTheAdminMaintains() throws Exception {
		mvc.perform(get("/api/master-data/certificate-types/options").header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(jsonPath("$[*].name", org.hamcrest.Matchers.hasItems("ISO 9001", "IATF 16949", "ISO 14001", "ISO 45001",
					"ISO 13485", "AS9100", "NADCAP", "ISO 50001")));
		String entry = "{\"code\": \"CT%d\", \"name\": \"Other certificate\"}".formatted(SEQ.incrementAndGet());
		send(post("/api/master-data/certificate-types"), entry, asRfq).andExpect(status().isForbidden());
		send(post("/api/master-data/certificate-types"), entry, accounts.bearer(accounts.user(ergo, Role.ERGO_ADMIN)))
			.andExpect(status().isCreated());
	}

	@Test
	void everythingASupplierRegistersComesBack() throws Exception {
		long supplier = create("SUPPLIER");
		save(supplier, full(), asRfq).andExpect(status().isOk());

		view(supplier, asRfq).andExpect(status().isOk())
			.andExpect(jsonPath("$.editable").value(true))
			.andExpect(jsonPath("$.details.processIds", contains((int) process)))
			.andExpect(jsonPath("$.details.subcontractedProcessIds", contains((int) subprocess)))
			.andExpect(jsonPath("$.details.materialIds", contains((int) material)))
			.andExpect(jsonPath("$.details.coatings[0].coatingId").value((int) coating))
			.andExpect(jsonPath("$.details.coatings[0].outsourced").value(true))
			.andExpect(jsonPath("$.details.factories[*].city", contains("Pune", "Nashik")))
			.andExpect(jsonPath("$.details.machines[0].machine").value("VMC"))
			.andExpect(jsonPath("$.details.machines[0].quantity").value(3))
			.andExpect(jsonPath("$.details.shiftsPerDay").value(2))
			.andExpect(jsonPath("$.details.spareCapacity").value("30 %"))
			.andExpect(jsonPath("$.details.inspectionEquipment").value("CMM\nProfile projector"))
			.andExpect(jsonPath("$.details.ppapLevels", contains(1, 3)))
			.andExpect(jsonPath("$.details.rejectionPpm").value(120))
			.andExpect(jsonPath("$.details.onTimePercent").value(97.5))
			.andExpect(jsonPath("$.details.msme").value(true))
			.andExpect(jsonPath("$.details.msmeNumber").value("UDYAM-1"))
			.andExpect(jsonPath("$.details.iecCode").value("IEC-1"))
			.andExpect(jsonPath("$.names.processes." + process).exists())
			.andExpect(jsonPath("$.names.materials." + material).exists())
			.andExpect(jsonPath("$.names.coatings." + coating).exists());

		// the save replaces: what is not listed any more is gone
		Map<String, Object> less = full();
		less.put("factories", List.of());
		less.put("coatings", List.of());
		save(supplier, less, asRfq).andExpect(jsonPath("$.details.factories", empty()))
			.andExpect(jsonPath("$.details.coatings", empty()));
	}

	@Test
	void aCustomerKeepsOnlyWhatAppliesToIt() throws Exception {
		long customer = create("CUSTOMER");
		Map<String, Object> body = full();
		body.put("productsBought", "Brackets\nHousings");
		body.put("yearlyVolume", "200 000 pieces");
		save(customer, body, asRfq).andExpect(status().isOk())
			.andExpect(jsonPath("$.details.productsBought").value("Brackets\nHousings"))
			.andExpect(jsonPath("$.details.yearlyVolume").value("200 000 pieces"))
			.andExpect(jsonPath("$.details.iecCode").value("IEC-1"))
			.andExpect(jsonPath("$.details.processIds", empty()))
			.andExpect(jsonPath("$.details.machines", empty()))
			.andExpect(jsonPath("$.details.ppapLevels", empty()))
			.andExpect(jsonPath("$.details.shiftsPerDay").doesNotExist());
		long supplier = create("SUPPLIER");
		save(supplier, body, asRfq).andExpect(jsonPath("$.details.productsBought").doesNotExist());
	}

	@Test
	void aRetiredMasterEntryStaysWhereItWasButIsNotChosenAnew() throws Exception {
		long supplier = create("SUPPLIER");
		save(supplier, full(), asRfq).andExpect(status().isOk());
		jdbc.update("UPDATE processes SET active = false WHERE process_id = ?", process);
		jdbc.update("UPDATE materials SET active = false WHERE material_id = ?", material);
		save(supplier, full(), asRfq).andExpect(status().isOk());
		save(create("SUPPLIER"), full(), asRfq).andExpect(status().isUnprocessableContent());
		Map<String, Object> unknown = full();
		unknown.put("processIds", List.of(999999999));
		save(supplier, unknown, asRfq).andExpect(status().isUnprocessableContent());
		view(supplier, asRfq).andExpect(jsonPath("$.details.processIds", contains((int) process)));
	}

	@Test
	void badInputIsRefusedAndNothingIsStored() throws Exception {
		long supplier = create("SUPPLIER");
		Map<String, Object> bad = new LinkedHashMap<>();
		bad.put("shiftsPerDay", 5);
		bad.put("rejectionPpm", 1_000_001);
		bad.put("onTimePercent", 100.5);
		bad.put("ppapLevels", List.of(6));
		bad.put("processIds", null);
		bad.put("machines", List.of(Map.of("machine", "​", "quantity", 1)));
		bad.put("factories", List.of(Map.of("address", "x", "city", " ", "country", "India")));
		bad.put("noPpap", null);
		for (var one : bad.entrySet()) {
			Map<String, Object> body = full();
			body.put(one.getKey(), one.getValue());
			save(supplier, body, asRfq).andExpect(status().isBadRequest());
		}
		Map<String, Object> negative = full();
		negative.put("machines", List.of(Map.of("machine", "VMC", "quantity", 0)));
		save(supplier, negative, asRfq).andExpect(status().isBadRequest());
		Map<String, Object> twice = full();
		twice.put("processIds", List.of(process, process));
		save(supplier, twice, asRfq).andExpect(status().isOk()).andExpect(jsonPath("$.details.processIds", hasSize(1)));
		Map<String, Object> unversioned = full();
		send(put(URL, supplier), json.writeValueAsString(Map.of("details", unversioned)), asRfq).andExpect(status().isBadRequest());
		Map<String, Object> nul = full();
		nul.put("spareCapacity", "30\u0000 %");
		save(supplier, nul, asRfq).andExpect(status().isOk()).andExpect(jsonPath("$.details.spareCapacity").value("30 %"));
	}

	// ---------------------------------------------------------------- the required list (D3)

	@Test
	void aSuppliersMissingItemsAreNamedAndEachOneAloneBlocksSending() throws Exception {
		long supplier = ready("SUPPLIER");
		RegistrationFixture.clear(jdbc, supplier);
		view(supplier, asRfq); // an untouched company reads as empty, not as an error
		company(supplier).andExpect(jsonPath("$.missing", contains("processes", "materials", "factory addresses",
				"machines (a list or an uploaded file)", "capacity (shifts, spare capacity, part size, part weight)",
				"subcontracted processes (or none)", "certificates (or none)", "PPAP capability (or none)",
				"quality figures (or none)", "signed NDA")));

		upload(supplier, file("NDA", Map.of("signedOn", "2026-10-01")), asRfq).andExpect(status().isCreated());
		upload(supplier, certificate(), asRfq).andExpect(status().isCreated());
		save(supplier, full(), asRfq);
		company(supplier).andExpect(jsonPath("$.missing", empty()));

		Map<String, List<String>> gaps = new LinkedHashMap<>();
		gaps.put("processes", List.of("processIds"));
		gaps.put("materials", List.of("materialIds"));
		gaps.put("factory addresses", List.of("factories"));
		gaps.put("machines (a list or an uploaded file)", List.of("machines"));
		gaps.put("subcontracted processes (or none)", List.of("subcontractedProcessIds"));
		gaps.put("PPAP capability (or none)", List.of("ppapLevels"));
		for (var gap : gaps.entrySet()) {
			Map<String, Object> body = full();
			gap.getValue().forEach(field -> body.put(field, List.of()));
			onlyMissing(supplier, body, gap.getKey());
		}
		for (String field : List.of("shiftsPerDay", "spareCapacity", "partSizeRange", "partWeightRange")) {
			Map<String, Object> body = full();
			body.put(field, null);
			onlyMissing(supplier, body, "capacity (shifts, spare capacity, part size, part weight)");
		}
		for (String field : List.of("rejectionPpm", "onTimePercent")) {
			Map<String, Object> body = full();
			body.put(field, null);
			onlyMissing(supplier, body, "quality figures (or none)");
		}
		save(supplier, full(), asRfq);
		send(post("/api/companies/{id}/send-for-approval", supplier), "", asRfq).andExpect(status().isOk());

		// at approval too
		jdbc.update("DELETE FROM company_factories WHERE company_id = ?", supplier);
		send(post("/api/companies/{id}/approve", supplier), "{}", asManagement).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("factory addresses")));
	}

	@Test
	void noneIsAnAnswerAndZeroDefectsToo() throws Exception {
		long supplier = ready("SUPPLIER");
		RegistrationFixture.clear(jdbc, supplier);
		upload(supplier, file("NDA", Map.of("signedOn", "2026-10-01")), asRfq).andExpect(status().isCreated());
		Map<String, Object> body = full();
		body.put("subcontractedProcessIds", List.of());
		body.put("noSubcontracting", true);
		body.put("noCertificates", true);
		body.put("ppapLevels", List.of());
		body.put("noPpap", true);
		body.put("rejectionPpm", null);
		body.put("onTimePercent", null);
		body.put("noQualityFigures", true);
		save(supplier, body, asRfq).andExpect(status().isOk());
		company(supplier).andExpect(jsonPath("$.missing", empty()));

		body.put("noQualityFigures", false);
		body.put("rejectionPpm", 0);
		body.put("onTimePercent", 0);
		save(supplier, body, asRfq);
		company(supplier).andExpect(jsonPath("$.missing", empty()));
		// an uploaded list does instead of machine rows
		body.put("machines", List.of());
		save(supplier, body, asRfq);
		company(supplier).andExpect(jsonPath("$.missing", contains("machines (a list or an uploaded file)")));
		upload(supplier, file("MACHINE_LIST", Map.of()), asRfq).andExpect(status().isCreated());
		company(supplier).andExpect(jsonPath("$.missing", empty()));
	}

	@Test
	void noneMustNotContradictWhatIsFilledIn() throws Exception {
		long supplier = create("SUPPLIER");
		for (String none : List.of("noSubcontracting", "noPpap", "noQualityFigures")) {
			Map<String, Object> body = full();
			body.put(none, true);
			save(supplier, body, asRfq).andExpect(status().isUnprocessableContent());
		}
		upload(supplier, certificate(), asRfq).andExpect(status().isCreated());
		Map<String, Object> body = full();
		body.put("noCertificates", true);
		save(supplier, body, asRfq).andExpect(status().isUnprocessableContent());
		// and the other way round
		long other = create("SUPPLIER");
		save(other, body, asRfq).andExpect(status().isOk());
		upload(other, certificate(), asRfq).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString("no certificates")));
	}

	@Test
	void aCustomerNeedsCertificatesOrNoneAndTheSignedNda() throws Exception {
		long customer = ready("CUSTOMER");
		RegistrationFixture.clear(jdbc, customer);
		company(customer).andExpect(jsonPath("$.missing", contains("certificates (or none)", "signed NDA")));
		upload(customer, file("NDA", Map.of("signedOn", "2026-10-01")), asRfq).andExpect(status().isCreated());
		Map<String, Object> body = full();
		body.put("noCertificates", true);
		save(customer, body, asRfq);
		company(customer).andExpect(jsonPath("$.missing", empty()));
	}

	@Test
	void anExpiredCertificateIsMarkedAndStillCounts() throws Exception {
		long supplier = create("SUPPLIER");
		Map<String, Object> expired = new LinkedHashMap<>(certificate());
		expired.put("validUntil", LocalDate.now().minusDays(1).toString());
		upload(supplier, expired, asRfq).andExpect(status().isCreated());
		Map<String, Object> today = new LinkedHashMap<>(certificate());
		today.put("validUntil", LocalDate.now().toString());
		upload(supplier, today, asRfq).andExpect(status().isCreated());
		view(supplier, asRfq).andExpect(jsonPath("$.files[?(@.validUntil == '%s')].expired".formatted(expired.get("validUntil")), contains(true)))
			.andExpect(jsonPath("$.files[?(@.validUntil == '%s')].expired".formatted(today.get("validUntil")), contains(false)));
		company(supplier).andExpect(jsonPath("$.missing", not(hasItem("certificates (or none)"))));
	}

	// ---------------------------------------------------------------- files

	@Test
	void aCertificateNeedsAllItsDetailsAndAnNdaItsDate() throws Exception {
		long supplier = create("SUPPLIER");
		for (String field : List.of("certificateTypeId", "certificateNo", "issuedBy", "validUntil")) {
			Map<String, Object> info = new LinkedHashMap<>(certificate());
			info.remove(field);
			upload(supplier, info, asRfq).andExpect(status().isUnprocessableContent());
		}
		Map<String, Object> invisible = new LinkedHashMap<>(certificate());
		invisible.put("certificateNo", "​");
		upload(supplier, invisible, asRfq).andExpect(status().isUnprocessableContent());
		Map<String, Object> retired = new LinkedHashMap<>(certificate());
		retired.put("certificateTypeId", retiredCertificateType());
		upload(supplier, retired, asRfq).andExpect(status().isUnprocessableContent());

		upload(supplier, file("NDA", Map.of()), asRfq).andExpect(status().isUnprocessableContent());
		upload(supplier, file("NDA", Map.of("signedOn", LocalDate.now().plusDays(1).toString())), asRfq)
			.andExpect(status().isUnprocessableContent());
		upload(supplier, file("PASSPORT", Map.of()), asRfq).andExpect(status().isBadRequest());
		mvc.perform(multipart(URL + "/files", supplier).file(info(certificate())).header(HttpHeaders.AUTHORIZATION, asRfq))
			.andExpect(status().is4xxClientError()); // no file
		mvc.perform(multipart(URL + "/files", supplier).file(info(certificate()))
			.file(new MockMultipartFile("file", "run.exe", "application/octet-stream", new byte[] { 1 }))
			.header(HttpHeaders.AUTHORIZATION, asRfq)).andExpect(status().isUnprocessableContent());
		// supplier-only files are not taken for a customer
		long customer = create("CUSTOMER");
		for (String kind : List.of("MACHINE_LIST", "ENVIRONMENTAL_DECLARATION", "CODE_OF_CONDUCT")) {
			upload(customer, file(kind, Map.of()), asRfq).andExpect(status().isUnprocessableContent());
		}
		assertThat(count("company_files", supplier) + count("company_files", customer)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE linked_module = 'company_registration' AND linked_record_id IN (?, ?)",
				Long.class, supplier, customer)).isZero();
		for (String kind : List.of("QUALITY_MANUAL", "REGISTRATION_CERTIFICATE")) {
			upload(customer, file(kind, Map.of()), asRfq).andExpect(status().isCreated());
		}
	}

	@Test
	void removingAFileHidesItButKeepsTheRecord() throws Exception {
		long supplier = ready("SUPPLIER");
		RegistrationFixture.clear(jdbc, supplier);
		save(supplier, full(), asRfq);
		upload(supplier, certificate(), asRfq);
		long nda = idOf(upload(supplier, file("NDA", Map.of("signedOn", "2026-10-01")), asRfq));
		company(supplier).andExpect(jsonPath("$.missing", empty()));

		remove(supplier, nda, asRfq).andExpect(status().isNoContent());
		view(supplier, asRfq).andExpect(jsonPath("$.files[*].kind", contains("CERTIFICATE")));
		content(supplier, nda, asRfq).andExpect(status().isNotFound());
		remove(supplier, nda, asRfq).andExpect(status().isNotFound());
		company(supplier).andExpect(jsonPath("$.missing", contains("signed NDA")));
		// the compliance record stays: the row says who removed it, the bytes are kept
		Map<String, Object> row = jdbc.queryForMap("SELECT removed_at, removed_by_user_id, document_id FROM company_files WHERE company_file_id = ?", nda);
		assertThat(row.get("removed_at")).isNotNull();
		assertThat(row.get("removed_by_user_id")).isNotNull();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM document_contents WHERE document_id = ?", Long.class, row.get("document_id"))).isEqualTo(1);
	}

	@Test
	void everyChangeIsAudited() throws Exception {
		long supplier = create("SUPPLIER");
		RegistrationFixture.clear(jdbc, supplier);
		save(supplier, full(), asRfq);
		Map<String, Object> changed = full();
		changed.put("spareCapacity", "55 %");
		save(supplier, changed, asRfq);
		save(supplier, changed, asRfq); // unchanged: nothing recorded
		long file = idOf(upload(supplier, certificate(), asRfq));
		remove(supplier, file, asRfq);

		List<Map<String, Object>> rows = jdbc.queryForList("""
				SELECT event_type, old_value, new_value, changed_by_role_code FROM audit_logs
				WHERE entity_name = 'Company' AND record_id = ?
				AND event_type IN ('REGISTRATION_UPDATED', 'REGISTRATION_FILE_ADDED', 'REGISTRATION_FILE_REMOVED') ORDER BY audit_log_id""", supplier);
		assertThat(rows).extracting(r -> r.get("event_type")).containsExactly("REGISTRATION_UPDATED", "REGISTRATION_UPDATED",
				"REGISTRATION_FILE_ADDED", "REGISTRATION_FILE_REMOVED");
		assertThat((String) rows.get(1).get("old_value")).contains("30 %").doesNotContain("55 %");
		assertThat((String) rows.get(1).get("new_value")).contains("55 %");
		assertThat(rows).allMatch(r -> "ERGO_RFQ".equals(r.get("changed_by_role_code")));
	}

	@Test
	void datesThatCannotBeRealAreRefused() throws Exception {
		long supplier = create("SUPPLIER");
		for (String date : List.of("-999999999-01-01", "0001-01-01", "1999-12-31", "9999-12-31", "+999999999-12-31")) {
			Map<String, Object> info = new LinkedHashMap<>(certificate());
			info.put("validUntil", date);
			upload(supplier, info, asRfq).andExpect(status().is4xxClientError());
		}
		for (String date : List.of("-999999999-01-01", "0001-01-01", "1989-12-31")) {
			upload(supplier, file("NDA", Map.of("signedOn", date)), asRfq).andExpect(status().is4xxClientError());
		}
		assertThat(count("company_files", supplier)).isZero();
		// "today" is ERGO's day: between midnight and 05:30 in India the server's own (UTC) date is still yesterday
		upload(supplier, file("NDA", Map.of("signedOn", LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString())), asRfq)
			.andExpect(status().isCreated());
	}

	@Test
	void theListSaysTheSameIsMissingAsEachCompanyDoesAndQualityIsToldAboutSuppliersOnly() throws Exception {
		long bare = create("SUPPLIER");
		long customer = create("CUSTOMER");
		long done = ready("SUPPLIER");
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id IN (?, ?)", bare, customer);
		String list = mvc.perform(get("/api/companies").header(HttpHeaders.AUTHORIZATION, asRfq)).andReturn().getResponse().getContentAsString();
		for (long id : new long[] { bare, customer, done }) {
			String one = company(id).andReturn().getResponse().getContentAsString();
			assertThat(JsonPath.<List<List<String>>>read(list, "$[?(@.id == %d)].missing".formatted(id)))
				.containsExactly(JsonPath.<List<String>>read(one, "$.missing"));
		}
		assertThat(JsonPath.<List<List<String>>>read(list, "$[?(@.id == %d)].missing".formatted(done)).get(0)).isEmpty();

		mvc.perform(get("/api/companies/{id}", bare).header(HttpHeaders.AUTHORIZATION, asQuality))
			.andExpect(jsonPath("$.missing", hasItem("signed NDA")));
		mvc.perform(get("/api/companies/{id}", customer).header(HttpHeaders.AUTHORIZATION, asQuality))
			.andExpect(status().isOk()).andExpect(jsonPath("$.missing", empty()));
	}

	// ---------------------------------------------------------------- who may see and change it

	@Test
	void nobodyOutsideErgoReachesAnyOfItByAnyRoute() throws Exception {
		long supplier = create("SUPPLIER");
		long customer = create("CUSTOMER");
		save(supplier, full(), asRfq);
		long file = idOf(upload(supplier, certificate(), asRfq));
		long customerFile = idOf(upload(customer, file("QUALITY_MANUAL", Map.of()), asRfq));
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id IN (?, ?)", supplier, customer);
		long document = documentOf(file);

		for (Role role : Arrays.stream(Role.values()).filter(r -> r.companyType() != ERGO && r != Role.CUSTOMER_MANAGEMENT).toList()) {
			boolean own = role.companyType() == SUPPLIER;
			Company company = companies.findById(own ? supplier : customer).orElseThrow();
			String token = accounts.bearer(accounts.user(company, role));
			long fileOfOwn = own ? file : customerFile;
			for (long target : new long[] { supplier, customer }) {
				refused(view(target, token));
				refused(save(target, full(), token));
				refused(upload(target, certificate(), token));
				refused(content(target, fileOfOwn, token));
				refused(remove(target, fileOfOwn, token));
			}
			refused(mvc.perform(get("/api/documents/{id}/content", document).header(HttpHeaders.AUTHORIZATION, token)));
			String company1 = mvc.perform(get("/api/companies/{id}", company.id).header(HttpHeaders.AUTHORIZATION, token))
				.andReturn().getResponse().getContentAsString();
			assertThat(company1).doesNotContain("missing", "registration", "factories", "ppap");
			assertThat(mvc.perform(get("/api/documents").header(HttpHeaders.AUTHORIZATION, token)).andReturn().getResponse()
				.getContentAsString()).doesNotContain("certificate.pdf", "company_registration");
		}
		mvc.perform(get(URL, supplier)).andExpect(status().isUnauthorized());
		assertThat(count("company_files", supplier)).isEqualTo(1);
	}

	@Test
	void insideErgoItFollowsTheCompanysScopeAndOnlyEditorsChangeIt() throws Exception {
		long supplier = create("SUPPLIER");
		long customer = create("CUSTOMER");
		save(supplier, full(), asRfq);
		long file = idOf(upload(supplier, certificate(), asRfq));
		long customerFile = idOf(upload(customer, file("QUALITY_MANUAL", Map.of()), asRfq));

		// Management and (suppliers only) Quality read, never write
		for (String reader : new String[] { asManagement, asQuality }) {
			view(supplier, reader).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(false));
			content(supplier, file, reader).andExpect(status().isOk());
			refused(save(supplier, full(), reader));
			refused(upload(supplier, certificate(), reader));
			refused(remove(supplier, file, reader));
		}
		refused(view(customer, asQuality));
		refused(content(customer, customerFile, asQuality));
		jdbc.update("UPDATE companies SET status = 'ACTIVE' WHERE company_id = ?", customer);
		refused(view(customer, asQuality)); // Quality's part is suppliers, also once the customer is approved
		// a KAM: own customers only
		User kam = accounts.user(ergo, Role.ERGO_KAM);
		String asKam = accounts.bearer(kam);
		for (long company : new long[] { supplier, customer }) {
			refused(view(company, asKam));
			refused(save(company, full(), asKam));
		}
		jdbc.update("INSERT INTO user_account_assignments (user_id, customer_company_id) VALUES (?, ?)", kam.id, customer);
		view(customer, asKam).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(true));
		save(customer, full(), asKam).andExpect(status().isOk());
		// roles with no company list
		for (Role role : new Role[] { Role.ERGO_NPD, Role.ERGO_OFP }) {
			String token = accounts.bearer(accounts.user(ergo, role));
			refused(view(supplier, token));
			refused(content(supplier, file, token));
			refused(save(supplier, full(), token));
		}
		// a file is reached only through its own company, and never through the document library
		content(customer, file, asRfq).andExpect(status().isNotFound());
		remove(customer, file, asRfq).andExpect(status().isNotFound());
		long document = documentOf(file);
		for (String token : new String[] { asRfq, asManagement, asQuality, accounts.bearer(accounts.user(ergo, Role.ERGO_ADMIN)) }) {
			mvc.perform(get("/api/documents/{id}/content", document).header(HttpHeaders.AUTHORIZATION, token))
				.andExpect(status().isNotFound());
			assertThat(mvc.perform(get("/api/documents").header(HttpHeaders.AUTHORIZATION, token)).andReturn().getResponse()
				.getContentAsString()).doesNotContain("company_registration");
		}
		// ERGO's own company has no registration
		refused(view(ergo.id, asRfq));
		refused(save(ergo.id, full(), asRfq));
	}

	@Test
	void itIsLockedWhileManagementDecides() throws Exception {
		long supplier = ready("SUPPLIER");
		long file = idOf(upload(supplier, file("QUALITY_MANUAL", Map.of()), asRfq));
		send(post("/api/companies/{id}/send-for-approval", supplier), "", asRfq).andExpect(status().isOk());
		view(supplier, asRfq).andExpect(jsonPath("$.editable").value(false));
		save(supplier, full(), asRfq).andExpect(status().isConflict());
		upload(supplier, certificate(), asRfq).andExpect(status().isConflict());
		remove(supplier, file, asRfq).andExpect(status().isConflict());
		content(supplier, file, asManagement).andExpect(status().isOk());
	}

	// ---------------------------------------------------------------- at the same moment

	@Test
	void aSaveOnAnOlderStateIsRefused() throws Exception {
		long supplier = create("SUPPLIER");
		long seen = version(supplier);
		save(supplier, full(), asRfq).andExpect(status().isOk());
		send(put(URL, supplier), json.writeValueAsString(Map.of("version", seen, "details", full())), asRfq)
			.andExpect(status().isConflict());
		// a file change moves the version too
		long beforeUpload = version(supplier);
		upload(supplier, certificate(), asRfq);
		assertThat(version(supplier)).isGreaterThan(beforeUpload);
	}

	@Test
	void ofTwoSavesAtTheSameMomentOneWins() throws Exception {
		long supplier = create("SUPPLIER");
		String body = json.writeValueAsString(Map.of("version", version(supplier), "details", full()));
		Callable<Integer> call = () -> send(put(URL, supplier), body, asRfq).andReturn().getResponse().getStatus();
		assertThat(together(supplier, call, call)).containsExactlyInAnyOrder(200, 409);
		assertThat(count("company_factories", supplier)).isEqualTo(2);
	}

	@Test
	void theNdaCannotBeRemovedWhileTheCompanyIsBeingSent() throws Exception {
		long supplier = ready("SUPPLIER");
		RegistrationFixture.clear(jdbc, supplier);
		save(supplier, full(), asRfq);
		upload(supplier, certificate(), asRfq);
		long nda = idOf(upload(supplier, file("NDA", Map.of("signedOn", "2026-10-01")), asRfq));
		List<Integer> statuses = together(supplier,
				() -> remove(supplier, nda, asRfq).andReturn().getResponse().getStatus(),
				() -> send(post("/api/companies/{id}/send-for-approval", supplier), "", asRfq).andReturn().getResponse().getStatus());
		assertThat(statuses).as("exactly one of the two goes through").filteredOn(s -> s < 300).hasSize(1);
		assertThat(statuses).allMatch(s -> s < 500);
		boolean pending = "PENDING_APPROVAL".equals(jdbc.queryForObject("SELECT status FROM companies WHERE company_id = ?", String.class, supplier));
		boolean kept = jdbc.queryForObject("SELECT removed_at IS NULL FROM company_files WHERE company_file_id = ?", Boolean.class, nda);
		assertThat(kept).isEqualTo(pending);
	}

	// ---------------------------------------------------------------- helpers

	private Map<String, Object> full() {
		Map<String, Object> d = new LinkedHashMap<>();
		d.put("processIds", List.of(process));
		d.put("subcontractedProcessIds", List.of(subprocess));
		d.put("noSubcontracting", false);
		d.put("materialIds", List.of(material));
		d.put("coatings", List.of(Map.of("coatingId", coating, "outsourced", true)));
		d.put("factories", List.of(Map.of("name", "Plant 1", "address", "Gat 12", "city", "Pune", "country", "India"),
				Map.of("address", "Gat 14", "city", "Nashik", "country", "India")));
		d.put("machines", List.of(Map.of("machine", "VMC", "make", "BFW", "capacity", "800x500", "quantity", 3)));
		d.put("shiftsPerDay", 2);
		d.put("spareCapacity", "30 %");
		d.put("partSizeRange", "10-400 mm");
		d.put("partWeightRange", "0.1-20 kg");
		d.put("productsBought", null);
		d.put("yearlyVolume", null);
		d.put("noCertificates", false);
		d.put("inspectionEquipment", "CMM\nProfile projector");
		d.put("ppapLevels", List.of(1, 3));
		d.put("noPpap", false);
		d.put("rejectionPpm", 120);
		d.put("onTimePercent", 97.5);
		d.put("noQualityFigures", false);
		d.put("msme", true);
		d.put("msmeNumber", "UDYAM-1");
		d.put("iecCode", "IEC-1");
		return d;
	}

	private Map<String, Object> certificate() {
		return file("CERTIFICATE", Map.of("certificateTypeId", iso9001, "certificateNo", "QMS-1", "issuedBy", "TUV",
				"validUntil", LocalDate.now().plusYears(1).toString()));
	}

	private static Map<String, Object> file(String kind, Map<String, Object> more) {
		Map<String, Object> info = new LinkedHashMap<>(more);
		info.put("kind", kind);
		return info;
	}

	private MockMultipartFile info(Map<String, Object> info) {
		return new MockMultipartFile("info", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(info));
	}

	private ResultActions upload(long company, Map<String, Object> info, String token) throws Exception {
		return mvc.perform(multipart(URL + "/files", company).file(info(info))
			.file(new MockMultipartFile("file", "certificate.pdf", "application/pdf", "%PDF-1.4 x".getBytes(StandardCharsets.UTF_8)))
			.header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions content(long company, long file, String token) throws Exception {
		return mvc.perform(get(URL + "/files/{file}/content", company, file).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions remove(long company, long file, String token) throws Exception {
		return mvc.perform(delete(URL + "/files/{file}", company, file).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions view(long company, String token) throws Exception {
		return mvc.perform(get(URL, company).header(HttpHeaders.AUTHORIZATION, token));
	}

	private ResultActions company(long company) throws Exception {
		return mvc.perform(get("/api/companies/{id}", company).header(HttpHeaders.AUTHORIZATION, asRfq));
	}

	private ResultActions save(long company, Map<String, Object> details, String token) throws Exception {
		return send(put(URL, company), json.writeValueAsString(Map.of("version", version(company), "details", details)), token);
	}

	private void onlyMissing(long company, Map<String, Object> body, String item) throws Exception {
		save(company, body, asRfq).andExpect(status().isOk());
		company(company).andExpect(jsonPath("$.missing", contains(item)));
		send(post("/api/companies/{id}/send-for-approval", company), "", asRfq).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value(containsString(item)));
	}

	private static void refused(ResultActions result) throws Exception {
		assertThat(result.andReturn().getResponse().getStatus()).isIn(403, 404);
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String body, String token) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private static long idOf(ResultActions created) throws Exception {
		return JsonPath.<Number>read(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id")
			.longValue();
	}

	private long create(String type) throws Exception {
		return idOf(send(post("/api/companies"), """
				{"type": "%s", "profile": {"name": "Registered %d", "businessType": "MANUFACTURER", "addressLine1": "Plot 4",
				 "city": "Pune", "state": "Maharashtra", "postalCode": "411019", "country": "India", "taxId": "T1",
				 "primaryContactName": "Asha Rao", "primaryContactJobTitle": "Director",
				 "primaryContactEmail": "asha@example.dev", "primaryContactPhone": "+91 1"}}"""
			.formatted(type, SEQ.incrementAndGet()), asRfq));
	}

	/** A company with everything the earlier slices require (contacts, audit report) and this slice's items. */
	private long ready(String type) throws Exception {
		long company = create(type);
		Contacts.allToMain(mvc, asRfq, company);
		RegistrationFixture.fill(jdbc, company);
		if (type.equals("SUPPLIER")) {
			Audits.supplierAudit(mvc, asQuality, company);
		}
		return company;
	}

	private long master(String table, String prefix, String extra, String value) {
		return jdbc.queryForObject("INSERT INTO %s (%s_code, %s_name%s) VALUES (?, ?%s) RETURNING %s_id".formatted(table, prefix,
				prefix, extra, value, prefix), Long.class, "RG" + SEQ.incrementAndGet(), "Registered " + prefix);
	}

	private long retiredCertificateType() {
		return jdbc.queryForObject("""
				INSERT INTO certificate_types (certificate_type_code, certificate_type_name, active) VALUES (?, 'Retired', false)
				RETURNING certificate_type_id""", Long.class, "RG" + SEQ.incrementAndGet());
	}

	private long documentOf(long file) {
		return jdbc.queryForObject("SELECT document_id FROM company_files WHERE company_file_id = ?", Long.class, file);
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
