package com.ergo.connect.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.TestNpd;
import com.ergo.connect.TestRfq;
import com.ergo.connect.TestUsers;
import com.ergo.connect.TestUsers.Login;
import com.jayway.jsonpath.JsonPath;

/**
 * Registration slice 5, suspension core (client question 18, decisions D7 and D8): ERGO Management suspends a company
 * with a reason; its users still sign in; nothing new starts with it; what is already running continues; Management
 * lifts it with a reason. What a suspension does to running RFQs and quotations (slice 6) is in SuspensionEffectsTests.
 */
@IntegrationTest
class SuspensionTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	DataSource dataSource;

	TestUsers users;

	long ergo;

	long customer;

	long supplier;

	long otherSupplier;

	long inr;

	Login ergoRfq;

	Login ergoOfp;

	Login ergoQuality;

	Login ergoManagement;

	Login ergoAdmin;

	Login kam;

	Login buyer;

	Login customerNpd;

	Login customerOfp;

	Login seller;

	Login otherSeller;

	Login supplierQuality;

	TestNpd.Team team;

	@BeforeEach
	void setUp() throws Exception {
		users = new TestUsers(jdbc, mvc);
		ergo = users.company("ERGO");
		customer = users.company("CUSTOMER");
		supplier = users.company("SUPPLIER");
		otherSupplier = users.company("SUPPLIER");
		inr = users.currency("INR");
		ergoRfq = users.login(ergo, "ERGO_RFQ");
		ergoOfp = users.login(ergo, "ERGO_OFP");
		ergoQuality = users.login(ergo, "ERGO_QUALITY");
		ergoManagement = users.login(ergo, "ERGO_MANAGEMENT");
		ergoAdmin = users.login(ergo, "ERGO_ADMIN");
		kam = users.login(ergo, "ERGO_KAM");
		users.assignAccounts(kam.userId(), customer);
		buyer = users.login(customer, "CUSTOMER_RFQ");
		customerNpd = users.login(customer, "CUSTOMER_NPD");
		customerOfp = users.login(customer, "CUSTOMER_OFP");
		seller = users.login(supplier, "SUPPLIER_RFQ");
		otherSeller = users.login(otherSupplier, "SUPPLIER_RFQ");
		supplierQuality = users.login(supplier, "SUPPLIER_QUALITY");
		team = new TestNpd.Team(customerNpd, users.login(customer, "CUSTOMER_QUALITY"), customerOfp, kam, users.login(ergo, "ERGO_NPD"),
				ergoOfp, ergoQuality, ergoManagement, users.login(supplier, "SUPPLIER_NPD"), supplierQuality,
				users.login(supplier, "SUPPLIER_QUALITY"), users.login(supplier, "SUPPLIER_OFP"), supplier);
	}

	// ---------------------------------------------------------------- suspending and lifting

	@Test
	void onlyManagementSuspendsAndLiftsAlwaysWithAReason() throws Exception {
		for (Login other : List.of(ergoAdmin, ergoRfq, kam, ergoQuality, buyer, seller)) {
			assertThat(code(post("/api/companies/{id}/suspend", supplier), other, reason())).as("suspend by another role").isIn(403, 404);
		}
		for (String blank : new String[] { "{}", "{\"reason\": \" \"}", "{\"reason\": \"\\u200b\"}" }) {
			assertThat(code(post("/api/companies/{id}/suspend", supplier), ergoManagement, blank)).isBetween(400, 422);
		}
		assertThat(companyStatus(supplier)).isEqualTo("ACTIVE");
		assertThat(actions(supplier, ergoManagement)).contains("SUSPEND").doesNotContain("LIFT_SUSPENSION");
		assertThat(actions(supplier, ergoAdmin)).doesNotContain("SUSPEND");

		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 200);
		assertThat(companyStatus(supplier)).isEqualTo("SUSPENDED");
		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 409); // already
		assertThat(actions(supplier, ergoManagement)).contains("LIFT_SUSPENSION").doesNotContain("SUSPEND", "DEACTIVATE");
		for (Login other : List.of(ergoAdmin, ergoRfq, seller)) {
			assertThat(code(post("/api/companies/{id}/lift-suspension", supplier), other, reason())).isIn(403, 404);
		}
		assertThat(code(post("/api/companies/{id}/lift-suspension", supplier), ergoManagement, "{}")).isBetween(400, 422);
		expect(post("/api/companies/{id}/lift-suspension", supplier), ergoManagement, "{\"reason\": \"Audit findings closed\"}", 200);
		assertThat(companyStatus(supplier)).isEqualTo("ACTIVE");
		expect(post("/api/companies/{id}/lift-suspension", supplier), ergoManagement, reason(), 409);

		// both decisions are in the audit trail with their reasons and who made them
		assertThat(jdbc.queryForList("""
				SELECT old_value || '>' || new_value || ' ' || action_reason || ' ' || changed_by_role_code FROM audit_logs
				WHERE entity_name = 'Company' AND record_id = ? AND field_name = 'status' ORDER BY audit_log_id""", String.class, supplier))
			.containsExactly("ACTIVE>SUSPENDED Quality escapes on three lots ERGO_MANAGEMENT",
					"SUSPENDED>ACTIVE Audit findings closed ERGO_MANAGEMENT");
	}

	@Test
	void onlyAnApprovedCompanyIsSuspendedAndNeverErgoItself() throws Exception {
		jdbc.update("UPDATE companies SET status = 'INACTIVE' WHERE company_id = ?", otherSupplier);
		expect(post("/api/companies/{id}/suspend", otherSupplier), ergoManagement, reason(), 409);
		assertThat(code(post("/api/companies/{id}/suspend", ergo), ergoManagement, reason())).isBetween(400, 422);
		assertThat(companyStatus(ergo)).isEqualTo("ACTIVE");
	}

	@Test
	void theReasonIsForErgoOnlyAndASuperAdminLoggedInAsManagementCannotDecide() throws Exception {
		expect(post("/api/companies/{id}/suspend", customer), ergoManagement, reason(), 200);
		assertThat(text(get("/api/companies/{id}", customer), ergoRfq)).contains("Quality escapes on three lots");
		String own = text(get("/api/companies/{id}", customer), buyer);
		assertThat(own).contains("SUSPENDED").doesNotContain("Quality escapes", "suspensionReason");

		MvcResult shadow = call(post("/api/users/{id}/login-as", ergoManagement.userId()), ergoAdmin, "{\"reason\": \"Support case 12\"}")
			.andExpect(status().isOk()).andReturn();
		Login asManagement = new Login(ergoManagement.userId(), ergo, "Bearer " + JsonPath.read(shadow.getResponse().getContentAsString(), "$.accessToken"));
		expect(post("/api/companies/{id}/lift-suspension", customer), asManagement, reason(), 403);
		expect(post("/api/companies/{id}/suspend", supplier), asManagement, reason(), 403);
		assertThat(companyStatus(customer)).isEqualTo("SUSPENDED");
	}

	@Test
	void theUsersOfASuspendedCompanyStillSignIn() throws Exception {
		expect(post("/api/companies/{id}/suspend", customer), ergoManagement, reason(), 200);
		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 200);
		Login again = users.login(customer, "CUSTOMER_RFQ"); // fails the test if sign-in is refused
		assertThat(code(get("/api/rfqs"), again, null)).isEqualTo(200);
		assertThat(code(get("/api/quotes"), users.login(supplier, "SUPPLIER_RFQ"), null)).isEqualTo(200);
		// the session says so, so the app can hide "New RFQ"; it is false for everyone else
		String suspendedSession = text(post("/api/users/{id}/login-as", buyer.userId()), ergoAdmin, "{\"reason\": \"Support case 13\"}");
		assertThat((Boolean) JsonPath.read(suspendedSession, "$.user.companySuspended")).isTrue();
		String otherSession = text(post("/api/users/{id}/login-as", kam.userId()), ergoAdmin, "{\"reason\": \"Support case 14\"}");
		assertThat((Boolean) JsonPath.read(otherSession, "$.user.companySuspended")).isFalse();
		// but nobody new gets an account there (D7)
		assertThat(code(post("/api/users"), ergoAdmin, """
				{"companyId": %d, "firstName": "New", "lastName": "Hire", "email": "nh%d@test.dev", "roles": ["CUSTOMER_RFQ"]}"""
			.formatted(customer, System.nanoTime()))).isEqualTo(422);
	}

	// ---------------------------------------------------------------- D7: nothing new starts

	@Test
	void nothingNewStartsWithASuspendedCustomerAndAllOfItDoesOnceLifted() throws Exception {
		long draft = TestRfq.create(mvc, buyer, TestRfq.form(inr, "PN-DRAFT"));
		long reviewed = reviewed("PN-REVIEWED");
		long withQuote = reviewed("PN-QUOTED");
		long quote = quoteSubmittedAndAccepted(withQuote, "PN-QUOTED", supplier, seller);
		long approvedPart = approvedPart("PN-APPROVED");
		long sampleProject = TestNpd.approvedSample(mvc, team, approvedPart("PN-SAMPLE"));
		expect(post("/api/companies/{id}/suspend", customer), ergoManagement, reason(), 200);
		// the suspension ended these (slice 6); put them back as an RFQ it did not reach, to prove the guard alone refuses
		assertThat(List.of(rfqStatus(draft), rfqStatus(reviewed), rfqStatus(withQuote))).containsOnly("CANCELLED");
		jdbc.update("UPDATE rfqs SET status = 'DRAFT' WHERE rfq_id = ?", draft);
		jdbc.update("UPDATE rfqs SET status = 'UNDER_REVIEW' WHERE rfq_id = ?", reviewed);
		jdbc.update("UPDATE rfqs SET status = 'QUOTES_COMPLETE' WHERE rfq_id = ?", withQuote);

		Map<String, Callable<Integer>> newWork = new LinkedHashMap<>();
		newWork.put("the customer creates an RFQ", () -> code(post("/api/rfqs"), buyer, TestRfq.form(inr, "PN-NEW")));
		newWork.put("ERGO creates an RFQ for it", () -> code(post("/api/rfqs"), ergoRfq,
				TestRfq.form(inr, "PN-NEW2").replaceFirst("\\{", "{\"customerCompanyId\": " + customer + ", ")));
		newWork.put("it submits a draft", () -> code(post("/api/rfqs/{id}/submit", draft), buyer, "{}"));
		newWork.put("it clones an RFQ", () -> code(post("/api/rfqs/{id}/clone", draft), buyer, null));
		newWork.put("ERGO sends its parts to a supplier", () -> code(post("/api/rfqs/{id}/quotes", reviewed), ergoRfq,
				TestRfq.distribution(supplier, TestRfq.itemIds(mvc, ergoRfq, reviewed))));
		newWork.put("ERGO generates a quotation for it", () -> code(post("/api/rfqs/{id}/customer-quotes", withQuote), ergoRfq, quotation(quote)));
		newWork.put("it raises a Sample PO", () -> code(post("/api/npd/sample-pos"), customerNpd, TestNpd.samplePoForm(approvedPart)));
		newWork.put("it releases a production order", () -> code(post("/api/ofp/production-pos"), customerOfp, TestNpd.productionPoForm(sampleProject)));
		newWork.put("ERGO starts a manual order for it", () -> code(post("/api/ofp/orders"), ergoOfp, order(customer, otherSupplier)));
		for (var work : newWork.entrySet()) {
			assertThat(work.getValue().call()).as(work.getKey() + " while suspended").isIn(409, 422);
		}
		assertThat(count("SELECT count(*) FROM rfqs WHERE customer_company_id = ?", customer)).isEqualTo(5);
		assertThat(rfqStatus(draft)).isEqualTo("DRAFT");
		// the buttons follow the guard
		assertThat(rfqActions(draft, buyer)).doesNotContain("SUBMIT", "CLONE").contains("EDIT");
		assertThat(eligibleActions("/api/npd/sample-pos/eligible-parts", "rfqItemId", approvedPart, customerNpd)).isEmpty();
		assertThat(eligibleActions("/api/ofp/production-pos/eligible-projects", "projectId", sampleProject, customerOfp)).isEmpty();
		// ERGO Quality still works with it (D8)
		assertThat(code(get("/api/companies/{id}", customer), ergoQuality, null)).isEqualTo(200);

		expect(post("/api/companies/{id}/lift-suspension", customer), ergoManagement, reason(), 200);
		assertThat(rfqActions(draft, buyer)).contains("SUBMIT", "CLONE");
		assertThat(eligibleActions("/api/npd/sample-pos/eligible-parts", "rfqItemId", approvedPart, customerNpd)).containsExactly("RAISE");
		assertThat(eligibleActions("/api/ofp/production-pos/eligible-projects", "projectId", sampleProject, customerOfp))
			.containsExactly("RAISE");
		for (var work : newWork.entrySet()) {
			assertThat(work.getValue().call()).as(work.getKey() + " once lifted").isBetween(200, 201);
		}
	}

	@Test
	void nothingNewStartsWithASuspendedSupplierAndTheCustomerIsNotToldWhy() throws Exception {
		// what a suspension does to the supplier's quotes already out is slice 6 (SuspensionEffectsTests); here what D7 lists
		long reviewed = reviewed("PN-TO-SEND");
		long accepted = quoteSubmittedAndAccepted(reviewed("PN-ACCEPTED"), "PN-ACCEPTED", supplier, seller);
		long approvedPart = approvedPart("PN-APPROVED");
		long sampleProject = TestNpd.approvedSample(mvc, team, approvedPart("PN-SAMPLE"));
		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 200);
		// the suspension took the accepted quote back; put it back as one it did not reach, so the guard alone must refuse
		assertThat(jdbc.queryForObject("SELECT status FROM rfq_supplier_assignments WHERE assignment_id = ?", String.class,
				accepted)).isEqualTo("RECALLED");
		jdbc.update("UPDATE rfq_supplier_assignments SET status = 'ACCEPTED' WHERE assignment_id = ?", accepted);

		Map<String, Callable<Integer>> newWork = new LinkedHashMap<>();
		newWork.put("ERGO sends it parts", () -> code(post("/api/rfqs/{id}/quotes", reviewed), ergoRfq,
				TestRfq.distribution(supplier, TestRfq.itemIds(mvc, ergoRfq, reviewed))));
		newWork.put("ERGO puts its quote in a quotation", () -> code(post("/api/rfqs/{id}/customer-quotes", rfqOf(accepted)), ergoRfq,
				quotation(accepted)));
		newWork.put("ERGO starts a manual order with it", () -> code(post("/api/ofp/orders"), ergoOfp, order(customer, supplier)));
		Map<String, String> customerSide = new LinkedHashMap<>();
		customerSide.put("the customer raises a Sample PO for a part it would make", TestNpd.samplePoForm(approvedPart));
		customerSide.put("the customer releases a production order it would make", TestNpd.productionPoForm(sampleProject));
		for (var work : newWork.entrySet()) {
			assertThat(work.getValue().call()).as(work.getKey() + " while suspended").isIn(409, 422);
		}
		String supplierName = jdbc.queryForObject("SELECT company_name FROM companies WHERE company_id = ?", String.class, supplier);
		for (var work : customerSide.entrySet()) {
			boolean sample = work.getKey().contains("Sample");
			MvcResult result = call(post(sample ? "/api/npd/sample-pos" : "/api/ofp/production-pos"), sample ? customerNpd : customerOfp,
					work.getValue()).andReturn();
			assertThat(result.getResponse().getStatus()).as(work.getKey()).isIn(409, 422);
			assertThat(result.getResponse().getContentAsString()).as("the customer never learns the supplier or the reason")
				.doesNotContain(supplierName, "suspend", "Suspend", "Quality escapes");
		}
		assertThat(eligibleActions("/api/npd/sample-pos/eligible-parts", "rfqItemId", approvedPart, customerNpd)).isEmpty();
		assertThat(eligibleActions("/api/ofp/production-pos/eligible-projects", "projectId", sampleProject, customerOfp)).isEmpty();
		// another supplier is not held up
		assertThat(code(post("/api/rfqs/{id}/quotes", reviewed), ergoRfq,
				TestRfq.distribution(otherSupplier, TestRfq.itemIds(mvc, ergoRfq, reviewed)))).isEqualTo(200);

		expect(post("/api/companies/{id}/lift-suspension", supplier), ergoManagement, reason(), 200);
		for (var work : newWork.entrySet()) {
			assertThat(work.getValue().call()).as(work.getKey() + " once lifted").isBetween(200, 201);
		}
		assertThat(code(post("/api/npd/sample-pos"), customerNpd, customerSide.values().iterator().next())).isEqualTo(201);
	}

	// ---------------------------------------------------------------- D8: what is running continues

	@Test
	void whatIsAlreadyRunningContinues() throws Exception {
		long sampleProject = TestNpd.approvedSample(mvc, team, approvedPart("PN-RUN"));
		long productionPo = TestNpd.raiseProductionPo(mvc, customerOfp, sampleProject);
		long samplePo = TestNpd.raise(mvc, customerNpd, approvedPart("PN-RUN2"));
		long order = JsonPath.<Number>read(text(post("/api/ofp/orders"), ergoOfp, order(customer, supplier)), "$.id").longValue();
		expect(post("/api/companies/{id}/suspend", customer), ergoManagement, reason(), 200);
		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 200);

		// an existing PO becomes a project, quality work goes on with both, the order moves on
		assertThat(TestNpd.createOfpProject(mvc, kam, productionPo, ergoOfp, ergoQuality)).isPositive();
		assertThat(TestNpd.createProject(mvc, kam, samplePo, team.ergoNpd(), ergoQuality, "Sample build")).isPositive();
		String linked = """
				{"linkedModule": "INCOMING", "linkedRecordId": 7, "partNumber": "PN-RUN", "customerVisible": false,
				 "customerCompanyId": %d, "supplierCompanyId": %d}""".formatted(customer, supplier);
		assertThat(code(post("/api/quality/inspections"), ergoQuality, linked)).isEqualTo(201);
		assertThat(code(post("/api/quality/ncrs"), ergoQuality, """
				{"linkedModule": "INCOMING", "linkedRecordId": 7, "issueCategory": "Dimensional", "issueDescription": "out of tolerance",
				 "targetClosureDate": "%s", "customerCompanyId": %d, "supplierCompanyId": %d}"""
			.formatted(LocalDate.now().plusDays(30), customer, supplier))).isEqualTo(201);
		assertThat(code(post("/api/ofp/orders/{id}/advance", order), ergoOfp, "{\"comment\": \"moving on\"}")).isEqualTo(200);
		// a suspended supplier still sees and works on what it already has
		assertThat(code(get("/api/quality/inspections"), supplierQuality, null)).isEqualTo(200);
	}

	// ---------------------------------------------------------------- the guard and a suspension at the same moment

	@Test
	void aSuspensionDecidedWhileNewWorkStartsIsNeverPassedOver() throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			// what Management's suspension writes, not committed yet
			held.createStatement().executeUpdate(
					"UPDATE companies SET status = 'SUSPENDED', suspension_reason = 'race' WHERE company_id = " + customer);
			Future<Integer> creating = pool.submit(() -> code(post("/api/rfqs"), buyer, TestRfq.form(inr, "PN-RACE")));
			int waiting = 0;
			for (int i = 0; i < 100 && waiting < 1; i++) {
				Thread.sleep(100);
				waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
			}
			held.commit();
			assertThat(waiting).as("the new RFQ waited for the suspension being decided").isEqualTo(1);
			assertThat(creating.get(60, TimeUnit.SECONDS)).isEqualTo(409);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(count("SELECT count(*) FROM rfqs WHERE customer_company_id = ?", customer)).isZero();
	}

	/** Security review M2: the guard's share lock must not deadlock two first RFQs that both store the derived prefix. */
	@Test
	void twoFirstRfqsAtOnceForACustomerWithoutAPrefixBothGoThrough() throws Exception {
		jdbc.update("UPDATE companies SET rfq_prefix = NULL WHERE company_id = ?", customer);
		Login colleague = users.login(customer, "CUSTOMER_RFQ");
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			held.createStatement().execute("SELECT 1 FROM companies WHERE company_id = " + customer + " FOR UPDATE");
			Future<Integer> one = pool.submit(() -> code(post("/api/rfqs"), buyer, TestRfq.form(inr, "PN-ONE")));
			Future<Integer> two = pool.submit(() -> code(post("/api/rfqs"), colleague, TestRfq.form(inr, "PN-TWO")));
			int waiting = 0;
			for (int i = 0; i < 100 && waiting < 2; i++) {
				Thread.sleep(100);
				waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
			}
			held.commit();
			assertThat(waiting).as("both were waiting at the same time").isEqualTo(2);
			assertThat(List.of(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS))).containsOnly(201);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/** Security review M1: handing a finished OFP project over to an order continues the production PO (D8). */
	@Test
	void aFinishedOfpProjectIsStillHandedOverToAnOrder() throws Exception {
		long project = TestNpd.productionProject(mvc, team, TestNpd.approvedSample(mvc, team, approvedPart("PN-HAND")));
		jdbc.update("UPDATE npd_projects SET stage = 'APPROVED_FOR_PRODUCTION_HANDOVER' WHERE npd_project_id = ?", project);
		expect(post("/api/companies/{id}/suspend", customer), ergoManagement, reason(), 200);
		expect(post("/api/companies/{id}/suspend", supplier), ergoManagement, reason(), 200);
		expect(post("/api/ofp/orders/handover/{id}", project), ergoOfp, "{\"orderedQuantity\": 1000}", 201);
	}

	// ---------------------------------------------------------------- helpers

	private List<String> rfqActions(long rfq, Login who) throws Exception {
		return JsonPath.read(text(get("/api/rfqs/{id}", rfq), who), "$.actions");
	}

	private List<String> eligibleActions(String path, String idField, long id, Login who) throws Exception {
		List<List<String>> found = JsonPath.read(text(get(path), who), "$[?(@.%s == %d)].actions".formatted(idField, id));
		assertThat(found).as("listed in " + path).hasSize(1);
		return found.getFirst();
	}

	private long reviewed(String part) throws Exception {
		long id = TestRfq.create(mvc, buyer, TestRfq.form(inr, part));
		expect(post("/api/rfqs/{id}/submit", id), buyer, "{}", 200);
		expect(post("/api/rfqs/{id}/start-review", id), ergoRfq, null, 200);
		return id;
	}

	private long quoteSubmittedAndAccepted(long rfq, String part, long supplierId, Login supplierUser) throws Exception {
		call(post("/api/rfqs/{id}/quotes", rfq), ergoRfq, TestRfq.distribution(supplierId, TestRfq.itemIds(mvc, ergoRfq, rfq)))
			.andExpect(status().isOk());
		long quote = TestRfq.quoteOf(mvc, supplierUser, TestRfq.supplierRefOf(mvc, ergoRfq, rfq), part);
		call(put("/api/quotes/{id}", quote), supplierUser, TestRfq.supplierQuote(inr, "90")).andExpect(status().isOk());
		call(post("/api/quotes/{id}/submit", quote), supplierUser, null).andExpect(status().isOk());
		call(post("/api/quotes/{id}/accept", quote), ergoRfq, null).andExpect(status().isOk());
		return quote;
	}

	private long approvedPart(String part) throws Exception {
		long id = reviewed(part);
		TestRfq.approveWhole(mvc, buyer, ergoRfq, seller, supplier, inr, id, "90");
		return TestRfq.itemIds(mvc, ergoRfq, id).getFirst();
	}

	private String quotation(long quote) {
		return """
				{"remarks": "r", "lines": [{"quoteId": %d, "ergoQuote": {"currencyId": %d, "productionPiecePrice": 120, "validityDate": "%s"}}]}"""
			.formatted(quote, inr, LocalDate.now().plusDays(30));
	}

	private static String order(long customerId, long supplierId) {
		return """
				{"customerCompanyId": %d, "supplierCompanyId": %d, "partNumber": "PN-ORD", "orderedQuantity": 10, "dueDate": "%s"}"""
			.formatted(customerId, supplierId, LocalDate.now().plusDays(30));
	}

	private long rfqOf(long quote) {
		return jdbc.queryForObject("SELECT rfq_id FROM rfq_supplier_assignments WHERE assignment_id = ?", Long.class, quote);
	}

	private static String reason() {
		return "{\"reason\": \"Quality escapes on three lots\"}";
	}

	private String companyStatus(long company) {
		return jdbc.queryForObject("SELECT status FROM companies WHERE company_id = ?", String.class, company);
	}

	private String rfqStatus(long rfq) {
		return jdbc.queryForObject("SELECT status FROM rfqs WHERE rfq_id = ?", String.class, rfq);
	}

	private long count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Long.class, args);
	}

	private List<String> actions(long company, Login who) throws Exception {
		return JsonPath.read(text(get("/api/companies/{id}", company), who), "$.actions");
	}

	private org.springframework.test.web.servlet.ResultActions call(MockHttpServletRequestBuilder request, Login who, String body) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, who.bearer());
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		return mvc.perform(request);
	}

	private int code(MockHttpServletRequestBuilder request, Login who, String body) throws Exception {
		return call(request, who, body).andReturn().getResponse().getStatus();
	}

	private void expect(MockHttpServletRequestBuilder request, Login who, String body, int expected) throws Exception {
		assertThat(code(request, who, body)).as(request.toString()).isEqualTo(expected);
	}

	private String text(MockHttpServletRequestBuilder request, Login who) throws Exception {
		return call(request, who, null).andReturn().getResponse().getContentAsString();
	}

	private String text(MockHttpServletRequestBuilder request, Login who, String body) throws Exception {
		return call(request, who, body).andReturn().getResponse().getContentAsString();
	}

}
