package com.ergo.connect.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.TestRfq;
import com.ergo.connect.TestUsers;
import com.ergo.connect.TestUsers.Login;
import com.ergo.connect.common.security.AccessPolicy;
import com.jayway.jsonpath.JsonPath;

/**
 * Registration slice 6 (client question 18a-c, decisions D1, D5, D6): what a suspension does to running RFQs and
 * quotations. A customer's unfinished RFQs end (cancelled, or approved when a part is), a quotation waiting for an answer
 * is withdrawn; a supplier's undecided quotes are taken back and a quotation carrying one is withdrawn. Decided parts
 * stay, everything happens in one transaction, and lifting the suspension brings nothing back.
 */
@IntegrationTest
class SuspensionEffectsTests {

	private static final String REASON = "{\"reason\": \"Quality escapes on three lots\"}";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	AccessPolicy policy;

	@Autowired
	DataSource dataSource;

	TestUsers users;

	long customer;

	long supplier;

	long otherSupplier;

	long inr;

	Login management;

	Login ergoRfq;

	Login ergoAdmin;

	Login kam;

	Login buyer;

	Login seller;

	Login otherSeller;

	@BeforeEach
	void setUp() throws Exception {
		users = new TestUsers(jdbc, mvc);
		long ergo = users.company("ERGO");
		customer = users.company("CUSTOMER");
		supplier = users.company("SUPPLIER");
		otherSupplier = users.company("SUPPLIER");
		inr = users.currency("INR");
		management = users.login(ergo, "ERGO_MANAGEMENT");
		ergoRfq = users.login(ergo, "ERGO_RFQ");
		ergoAdmin = users.login(ergo, "ERGO_ADMIN");
		kam = users.login(ergo, "ERGO_KAM");
		users.assignAccounts(kam.userId(), customer);
		buyer = users.login(customer, "CUSTOMER_RFQ");
		seller = users.login(supplier, "SUPPLIER_RFQ");
		otherSeller = users.login(otherSupplier, "SUPPLIER_RFQ");
	}

	// ---------------------------------------------------------------- a customer (18a, 18c, D6)

	@Test
	void aSuspendedCustomersUnfinishedRfqsEndAndItsWaitingQuotationsAreWithdrawn() throws Exception {
		Map<String, Long> ends = new LinkedHashMap<>(); // RFQ status before -> RFQ, every one of them cancelled
		ends.put("DRAFT", draft("C-DRAFT"));
		ends.put("SUBMITTED", submitted("C-SUB"));
		ends.put("UNDER_REVIEW", reviewed("C-REV"));
		long clarification = reviewed("C-CLAR");
		expect(post("/api/rfqs/{id}/request-clarification", clarification), ergoRfq, "{\"comment\": \"Which grade?\"}", 200);
		ends.put("CLARIFICATION_REQUIRED", clarification);
		long sent = reviewed("C-SENT");
		send(sent, supplier, items(sent));
		ends.put("SENT_TO_SUPPLIERS", sent);
		long partial = reviewed("C-P1", "C-P2");
		send(partial, supplier, items(partial));
		submit(seller, quote(seller, partial, "C-P1"));
		ends.put("QUOTES_PARTIAL", partial);
		long complete = reviewed("C-COMP");
		quoted(complete, "C-COMP");
		ends.put("QUOTES_COMPLETE", complete);
		long waiting = reviewed("C-WAIT");
		long waitingQuote = quoted(complete(waiting, "C-WAIT"));
		long waitingQuotation = quotation(waiting, waitingQuote);
		ends.put("SENT_TO_CUSTOMER", waiting);
		long held = reviewed("C-HOLD");
		long heldQuote = quoted(complete(held, "C-HOLD"));
		long heldQuotation = quotation(held, heldQuote);
		answer(heldQuotation, "ON_HOLD");
		ends.put("CUSTOMER_ON_HOLD", held);
		long corrected = reviewed("C-CORR");
		long correctedQuote = quoted(complete(corrected, "C-CORR"));
		answer(quotation(corrected, correctedQuote), "REVISION_REQUESTED");
		ends.put("CUSTOMER_REVISION_REQUESTED", corrected);

		Map<String, Long> finished = new LinkedHashMap<>(); // status -> RFQ, none of them touched
		long approved = reviewed("C-APP");
		TestRfq.approveWhole(mvc, buyer, ergoRfq, seller, supplier, inr, approved, "90");
		finished.put("CUSTOMER_APPROVED", approved);
		long declined = reviewed("C-DEC");
		answer(quotation(declined, quoted(complete(declined, "C-DEC"))), "DECLINED");
		finished.put("CUSTOMER_DECLINED", declined);
		long closed = reviewed("C-CLOSED");
		quoted(closed, "C-CLOSED");
		expect(post("/api/rfqs/{id}/close", closed), ergoRfq, "{\"comment\": \"No longer needed\"}", 200);
		finished.put("CLOSED", closed);
		long cancelled = draft("C-CANC");
		expect(post("/api/rfqs/{id}/cancel", cancelled), buyer, "{\"comment\": \"Typed twice\"}", 200);
		finished.put("CANCELLED", cancelled);

		// D6: one part approved, the other waiting in a second quotation, with another supplier still on it
		long mixed = reviewed("C-MIX-A", "C-MIX-B");
		send(mixed, supplier, items(mixed));
		send(mixed, otherSupplier, List.of(items(mixed).get(1)));
		long mixedA = quote(seller, mixed, "C-MIX-A");
		long mixedB = quote(seller, mixed, "C-MIX-B");
		long mixedOtherB = quote(otherSeller, mixed, "C-MIX-B");
		submit(seller, mixedA);
		submit(seller, mixedB);
		accept(mixedA);
		answer(quotation(mixed, mixedA), "APPROVED");
		accept(mixedB);
		long mixedQuotation = quotation(mixed, mixedB);

		for (var rfq : ends.entrySet()) {
			assertThat(rfqStatus(rfq.getValue())).as("set up").isEqualTo(rfq.getKey());
		}
		for (var rfq : finished.entrySet()) {
			assertThat(rfqStatus(rfq.getValue())).as("set up").isEqualTo(rfq.getKey());
		}
		assertThat(rfqStatus(mixed)).isEqualTo("SENT_TO_CUSTOMER");

		// Management sees what it stops before deciding; nothing changes by looking
		assertThat(impact(customer)).containsExactly(10, 1, 3, 0);
		assertThat(rfqStatus(waiting)).isEqualTo("SENT_TO_CUSTOMER");

		expect(post("/api/companies/{id}/suspend", customer), management, REASON, 200);

		for (var rfq : ends.entrySet()) {
			assertThat(rfqStatus(rfq.getValue())).as("was " + rfq.getKey()).isEqualTo("CANCELLED");
		}
		for (var rfq : finished.entrySet()) {
			assertThat(rfqStatus(rfq.getValue())).as("finished, untouched").isEqualTo(rfq.getKey());
		}
		assertThat(rfqStatus(mixed)).as("D6: ends as approved").isEqualTo("CUSTOMER_APPROVED");
		assertThat(quoteStatus(mixedA)).isEqualTo("CUSTOMER_APPROVED");
		assertThat(quoteStatus(mixedB)).as("withdrawn: selected again").isEqualTo("ACCEPTED");
		assertThat(quoteStatus(mixedOtherB)).as("the undecided part closes").isEqualTo("CLOSED");
		assertThat(quotationStatus(mixedQuotation)).isEqualTo("WITHDRAWN");
		assertThat(quotationStatus(waitingQuotation)).isEqualTo("WITHDRAWN");
		assertThat(quotationStatus(heldQuotation)).isEqualTo("WITHDRAWN");
		assertThat(quoteStatus(waitingQuote)).isEqualTo("ACCEPTED");
		assertThat(quoteStatus(heldQuote)).isEqualTo("ACCEPTED");
		assertThat(quoteStatus(correctedQuote)).as("its quotation was answered already").isEqualTo("CUSTOMER_CORRECTION");

		// the customer sees the quotation withdrawn and can no longer answer it
		String own = text(get("/api/rfqs/{id}/customer-quotes", waiting), buyer);
		assertThat(JsonPath.<String>read(own, "$.quotations[0].status")).isEqualTo("WITHDRAWN");
		assertThat(JsonPath.<List<String>>read(own, "$.quotations[0].actions")).isEmpty();
		assertThat(code(post("/api/customer-quotes/{id}/respond", waitingQuotation), buyer,
				"{\"response\": \"APPROVED\", \"comment\": \"ok\"}")).isEqualTo(409);

		// the RFQs' own trail carries a fixed reason; Management's words stay with the company
		assertThat(lastStatusReason("Rfq", ends.get("DRAFT"))).isEqualTo("The customer was suspended");
		assertThat(lastStatusReason("Company", customer)).isEqualTo("Quality escapes on three lots");

		// ERGO hears about each RFQ (the KAM about its account's); the customer and the suppliers hear nothing of it
		assertThat(notifications(ergoRfq, "RFQ_CHANGED_BY_SUSPENSION")).hasSize(11);
		assertThat(notifications(kam, "RFQ_CHANGED_BY_SUSPENSION")).hasSize(11);
		assertThat(notifications(ergoRfq, "COMPANY_SUSPENDED")).singleElement().asString()
			.contains("10 RFQs cancelled, 1 RFQ ended as approved, 3 quotations withdrawn");
		for (Login outside : List.of(buyer, seller, otherSeller)) {
			assertThat(notifications(outside, "RFQ_CHANGED_BY_SUSPENSION", "CUSTOMER_QUOTE_WITHDRAWN", "COMPANY_SUSPENDED"))
				.isEmpty();
		}

		// lifting brings nothing back (D1); new work can start, a cancelled RFQ can be cloned
		expect(post("/api/companies/{id}/lift-suspension", customer), management, "{\"reason\": \"Settled\"}", 200);
		assertThat(rfqStatus(ends.get("DRAFT"))).isEqualTo("CANCELLED");
		assertThat(quotationStatus(waitingQuotation)).isEqualTo("WITHDRAWN");
		assertThat(notifications(ergoRfq, "COMPANY_SUSPENSION_LIFTED")).hasSize(1);
		assertThat(code(post("/api/rfqs/{id}/clone", ends.get("DRAFT")), buyer, null)).isBetween(200, 201);
		assertThat(code(post("/api/rfqs"), buyer, TestRfq.form(inr, "C-NEW"))).isEqualTo(201);
	}

	// ---------------------------------------------------------------- a supplier (18b, D5)

	@Test
	void aSuspendedSuppliersUndecidedQuotesAreTakenBackAndAQuotationCarryingOneIsWithdrawn() throws Exception {
		Map<String, Long> takenBack = new LinkedHashMap<>(); // quote status before -> quote
		long a = reviewed("S-A1", "S-A2", "S-A3", "S-A4", "S-A5", "S-A6");
		send(a, supplier, items(a));
		takenBack.put("NOT_STARTED", quote(seller, a, "S-A1"));
		long draftSaved = quote(seller, a, "S-A2");
		expect(put("/api/quotes/{id}", draftSaved), seller, TestRfq.supplierQuote(inr, "90"), 200);
		takenBack.put("DRAFT_SAVED", draftSaved);
		long submitted = quote(seller, a, "S-A3");
		submit(seller, submitted);
		takenBack.put("SUBMITTED", submitted);
		long revision = quote(seller, a, "S-A4");
		submit(seller, revision);
		expect(post("/api/quotes/{id}/revision", revision), ergoRfq, "{\"comment\": \"Check the tooling\"}", 200);
		takenBack.put("REVISION_REQUIRED", revision);
		long resubmitted = quote(seller, a, "S-A5");
		submit(seller, resubmitted);
		expect(post("/api/quotes/{id}/revision", resubmitted), ergoRfq, "{\"comment\": \"Check the tooling\"}", 200);
		expect(post("/api/quotes/{id}/submit", resubmitted), seller, null, 200);
		takenBack.put("RESUBMITTED", resubmitted);
		long accepted = quote(seller, a, "S-A6");
		submit(seller, accepted);
		accept(accepted);
		takenBack.put("ACCEPTED", accepted);

		// D5: its part and another supplier's in one quotation waiting for the customer
		long b = reviewed("S-B1", "S-B2");
		send(b, supplier, List.of(items(b).get(0)));
		send(b, otherSupplier, List.of(items(b).get(1)));
		long withCustomer = quote(seller, b, "S-B1");
		long othersInIt = quote(otherSeller, b, "S-B2");
		submit(seller, withCustomer);
		submit(otherSeller, othersInIt);
		accept(withCustomer);
		accept(othersInIt);
		long quotationB = quotation(b, withCustomer, othersInIt);
		takenBack.put("WITH_CUSTOMER", withCustomer);
		long c = reviewed("S-C1");
		long onHold = quoted(complete(c, "S-C1"));
		long quotationC = quotation(c, onHold);
		answer(quotationC, "ON_HOLD");
		takenBack.put("CUSTOMER_ON_HOLD", onHold);
		long d = reviewed("S-D1");
		long correction = quoted(complete(d, "S-D1"));
		long quotationD = quotation(d, correction);
		answer(quotationD, "REVISION_REQUESTED");
		takenBack.put("CUSTOMER_CORRECTION", correction);
		// a quotation waiting for the customer without its quote in it is left alone
		long g = reviewed("S-G1", "S-G2");
		send(g, supplier, List.of(items(g).get(0)));
		send(g, otherSupplier, List.of(items(g).get(1)));
		takenBack.put("NOT_STARTED beside a waiting quotation", quote(seller, g, "S-G1"));
		long othersWaiting = quote(otherSeller, g, "S-G2");
		submit(otherSeller, othersWaiting);
		accept(othersWaiting);
		long quotationG = quotation(g, othersWaiting);

		// decided parts, a part it lost to another supplier, a recalled one, and one on a finished RFQ stay as they are
		Map<String, Long> kept = new LinkedHashMap<>();
		long e = reviewed("S-E1", "S-E2", "S-E3", "S-E4", "S-E5");
		List<Long> eParts = items(e);
		send(e, supplier, List.of(eParts.get(0), eParts.get(1), eParts.get(2), eParts.get(4)));
		send(e, otherSupplier, List.of(eParts.get(2), eParts.get(3)));
		long approvedQuote = quote(seller, e, "S-E1");
		long rejectedQuote = quote(seller, e, "S-E2");
		long lostQuote = quote(seller, e, "S-E3");
		long winner = quote(otherSeller, e, "S-E3");
		submit(seller, approvedQuote);
		submit(seller, rejectedQuote);
		submit(otherSeller, winner);
		accept(approvedQuote);
		accept(winner);
		answer(quotation(e, approvedQuote, winner), "APPROVED");
		accept(rejectedQuote);
		answer(quotation(e, rejectedQuote), "DECLINED");
		long recalled = quote(seller, e, "S-E5");
		expect(post("/api/quotes/{id}/recall", recalled), ergoRfq, "{\"comment\": \"Sent to the wrong supplier\"}", 200);
		kept.put("CUSTOMER_APPROVED", approvedQuote);
		kept.put("CUSTOMER_REJECTED", rejectedQuote);
		kept.put("CLOSED", lostQuote);
		kept.put("RECALLED", recalled);
		long f = reviewed("S-F1");
		send(f, supplier, items(f));
		long onCancelledRfq = quote(seller, f, "S-F1");
		expect(post("/api/rfqs/{id}/cancel", f), ergoRfq, "{\"comment\": \"Customer withdrew\"}", 200);
		kept.put("NOT_STARTED", onCancelledRfq);

		for (var q : takenBack.entrySet()) {
			assertThat(quoteStatus(q.getValue())).as("set up").isEqualTo(q.getKey().split(" ")[0]);
		}
		for (var q : kept.entrySet()) {
			assertThat(quoteStatus(q.getValue())).as("set up").isEqualTo(q.getKey());
		}
		assertThat(rfqStatus(e)).as("still out: S-E4 is with the other supplier").isEqualTo("QUOTES_PARTIAL");

		assertThat(impact(supplier)).containsExactly(0, 0, 2, 10);
		expect(post("/api/companies/{id}/suspend", supplier), management, REASON, 200);

		for (var q : takenBack.entrySet()) {
			assertThat(quoteStatus(q.getValue())).as("was " + q.getKey()).isEqualTo("RECALLED");
		}
		for (var q : kept.entrySet()) {
			assertThat(quoteStatus(q.getValue())).as("kept").isEqualTo(q.getKey());
		}
		assertThat(quotationStatus(quotationB)).isEqualTo("WITHDRAWN");
		assertThat(quotationStatus(quotationC)).isEqualTo("WITHDRAWN");
		assertThat(quotationStatus(quotationD)).as("answered already").isEqualTo("REVISION_REQUESTED");
		assertThat(quotationStatus(quotationG)).as("does not carry its quote").isEqualTo("WAITING");
		assertThat(quoteStatus(othersWaiting)).isEqualTo("WITH_CUSTOMER");
		assertThat(rfqStatus(g)).isEqualTo("SENT_TO_CUSTOMER");
		assertThat(quoteStatus(othersInIt)).as("selected again, for ERGO to reissue").isEqualTo("ACCEPTED");
		// each RFQ's status follows its parts again; finished ones stay
		assertThat(rfqStatus(a)).isEqualTo("SENT_TO_SUPPLIERS");
		assertThat(rfqStatus(b)).isEqualTo("QUOTES_PARTIAL");
		assertThat(rfqStatus(c)).isEqualTo("SENT_TO_SUPPLIERS");
		assertThat(rfqStatus(f)).isEqualTo("CANCELLED");
		assertThat(lastStatusReason("Invitation", submitted)).isEqualTo("The supplier was suspended");

		// the customer is told a revised quotation follows, never which supplier or why
		String supplierName = jdbc.queryForObject("SELECT company_name FROM companies WHERE company_id = ?", String.class,
				supplier);
		List<String> told = notifications(buyer, "CUSTOMER_QUOTE_WITHDRAWN");
		assertThat(told).hasSize(2);
		assertThat(String.join(" ", told)).contains("revised quotation will follow")
			.doesNotContain(supplierName, "suspend", "Suspend", "Quality escapes");
		assertThat(text(get("/api/rfqs/{id}/customer-quotes", b), buyer)).contains("WITHDRAWN")
			.doesNotContain(supplierName, "suspend", "Quality escapes");
		// the supplier is told nothing; what was taken back leaves its list, what it keeps stays
		assertThat(notifications(seller, "RFQ_CHANGED_BY_SUSPENSION", "CUSTOMER_QUOTE_WITHDRAWN", "COMPANY_SUSPENDED")).isEmpty();
		List<Number> listed = JsonPath.read(text(get("/api/quotes?size=100"), seller), "$.items[*].id");
		assertThat(listed.stream().map(Number::longValue).toList())
			.containsExactlyInAnyOrder(approvedQuote, rejectedQuote, lostQuote, onCancelledRfq);
		assertThat(code(get("/api/quotes/{id}", submitted), seller, null)).isEqualTo(404);
		// ERGO hears about every RFQ changed
		assertThat(notifications(ergoRfq, "RFQ_CHANGED_BY_SUSPENSION")).hasSize(5);
		assertThat(notifications(ergoRfq, "COMPANY_SUSPENDED")).singleElement().asString()
			.contains("2 quotations withdrawn, 10 supplier quotes taken back");

		// ERGO reissues: the other supplier's part goes out again, the taken-back part to another supplier
		assertThat(code(post("/api/rfqs/{id}/customer-quotes", b), ergoRfq, quotationBody(othersInIt))).isEqualTo(200);
		assertThat(code(post("/api/rfqs/{id}/quotes", c), ergoRfq, TestRfq.distribution(otherSupplier, items(c))))
			.isEqualTo(200);

		// lifting brings nothing back; the supplier can be sent parts again
		expect(post("/api/companies/{id}/lift-suspension", supplier), management, "{\"reason\": \"Settled\"}", 200);
		assertThat(quoteStatus(submitted)).isEqualTo("RECALLED");
		assertThat(code(post("/api/rfqs/{id}/quotes", a), ergoRfq, TestRfq.distribution(supplier, items(a))))
			.isEqualTo(200);
	}

	// ---------------------------------------------------------------- all or nothing

	@Test
	void aFailureAnywhereLeavesTheCompanyAndEveryRecordAsTheyWere() throws Exception {
		long first = reviewed("R-1");
		long firstQuote = quoted(complete(first, "R-1"));
		long firstQuotation = quotation(first, firstQuote);
		long second = reviewed("R-2");
		jdbc.execute("""
				CREATE FUNCTION test_refuse_cancel() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'refused by the test'; END $$""");
		jdbc.execute("CREATE TRIGGER trg_test_refuse_cancel BEFORE UPDATE ON rfqs FOR EACH ROW WHEN (NEW.rfq_id = " + second
				+ " AND NEW.status = 'CANCELLED') EXECUTE FUNCTION test_refuse_cancel()");
		try {
			int status;
			try {
				status = code(post("/api/companies/{id}/suspend", customer), management, REASON);
			}
			catch (Exception e) { // MockMvc hands an unmapped database error back as an exception; a server answers 500
				status = 500;
			}
			assertThat(status).isGreaterThanOrEqualTo(400);
		}
		finally {
			jdbc.execute("DROP TRIGGER trg_test_refuse_cancel ON rfqs");
			jdbc.execute("DROP FUNCTION test_refuse_cancel()");
		}
		assertThat(companyStatus(customer)).isEqualTo("ACTIVE");
		assertThat(rfqStatus(first)).as("the RFQ handled before the failure").isEqualTo("SENT_TO_CUSTOMER");
		assertThat(quotationStatus(firstQuotation)).isEqualTo("WAITING");
		assertThat(quoteStatus(firstQuote)).isEqualTo("WITH_CUSTOMER");
		assertThat(rfqStatus(second)).isEqualTo("UNDER_REVIEW");
		assertThat(notifications(ergoRfq, "RFQ_CHANGED_BY_SUSPENSION", "COMPANY_SUSPENDED")).isEmpty();
		expect(post("/api/companies/{id}/suspend", customer), management, REASON, 200); // and it works once possible
		assertThat(rfqStatus(second)).isEqualTo("CANCELLED");
	}

	/** ERGO accepting the supplier's quote at that very moment: the suspension waits for it and takes back the result. */
	@Test
	void aQuoteChangeInFlightIsWaitedForNotFailedOver() throws Exception {
		long rfq = reviewed("RACE-1");
		long quote = complete(rfq, "RACE-1");
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			// what QuoteService.accept holds until it commits: the RFQ row, and the quote changed
			held.createStatement().execute("SELECT 1 FROM rfqs WHERE rfq_id = " + rfq + " FOR UPDATE");
			held.createStatement().executeUpdate("UPDATE rfq_supplier_assignments SET status = 'ACCEPTED', "
					+ "row_version = row_version + 1 WHERE assignment_id = " + quote);
			Future<Integer> suspending = pool.submit(() -> code(post("/api/companies/{id}/suspend", supplier), management, REASON));
			int waiting = 0;
			for (int i = 0; i < 100 && waiting < 1; i++) {
				Thread.sleep(100);
				waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
			}
			held.commit();
			assertThat(waiting).as("the suspension waited for the change").isEqualTo(1);
			assertThat(suspending.get(60, TimeUnit.SECONDS)).isEqualTo(200);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(quoteStatus(quote)).isEqualTo("RECALLED");
	}

	/**
	 * The customer approving while the suspension is withdrawing that quotation: the answer waits for the RFQ before it
	 * touches the quotation (the suspension's order), so neither is aborted as a deadlock; the answer is then refused.
	 */
	@Test
	void aCustomerAnsweringMeanwhileWaitsAndIsRefusedWithoutADeadlock() throws Exception {
		long rfq = reviewed("RACE-2");
		long quotation = quotation(rfq, quoted(rfq, "RACE-2"));
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection held = dataSource.getConnection()) {
			held.setAutoCommit(false);
			// what the suspension holds: the RFQ row first, then the quotation it withdraws
			held.createStatement().execute("SELECT 1 FROM rfqs WHERE rfq_id = " + rfq + " FOR UPDATE");
			Future<Integer> answering = pool.submit(() -> code(post("/api/customer-quotes/{id}/respond", quotation), buyer,
					"{\"response\": \"APPROVED\", \"comment\": \"Our answer\"}"));
			int waiting = 0;
			for (int i = 0; i < 100 && waiting < 1; i++) {
				Thread.sleep(100);
				waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
			}
			assertThat(waiting).as("the answer waits for the RFQ").isEqualTo(1);
			held.createStatement().execute("SET LOCAL lock_timeout = '5s'"); // a lock the answer took first fails here, not hangs
			int withdrawn = held.createStatement().executeUpdate("UPDATE customer_quote_submissions SET response_status = "
					+ "'WITHDRAWN', response_at = now(), row_version = row_version + 1 WHERE customer_quote_submission_id = " + quotation);
			held.commit();
			assertThat(withdrawn).isEqualTo(1);
			assertThat(answering.get(60, TimeUnit.SECONDS)).isEqualTo(409);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(quotationStatus(quotation)).isEqualTo("WITHDRAWN");
	}

	@Test
	void refusedOutrightWhileTheRfqOrQuotationModuleIsReadOnlyOrHidden() throws Exception {
		long rfq = reviewed("M-1");
		try {
			for (String[] cap : new String[][] { { "QUOTATION", "V" }, { "QUOTATION", "NV" }, { "RFQ", "V" }, { "RFQ", "NV" } }) {
				switchModule(cap[0], cap[1]);
				assertThat(code(get("/api/companies/{id}/suspension-impact", customer), management, null)).as(String.join("=", cap))
					.isEqualTo(409);
				assertThat(code(post("/api/companies/{id}/suspend", customer), management, REASON)).as(String.join("=", cap))
					.isEqualTo(409);
				assertThat(code(post("/api/companies/{id}/suspend", supplier), management, REASON)).as(String.join("=", cap))
					.isEqualTo(409);
				switchModule(cap[0], "O");
			}
		}
		finally {
			switchModule("QUOTATION", "O");
			switchModule("RFQ", "O");
		}
		assertThat(companyStatus(customer)).isEqualTo("ACTIVE");
		assertThat(companyStatus(supplier)).isEqualTo("ACTIVE");
		assertThat(rfqStatus(rfq)).isEqualTo("UNDER_REVIEW");
	}

	@Test
	void onlyManagementSeesWhatASuspensionWouldStop() throws Exception {
		for (Login other : List.of(ergoAdmin, ergoRfq, kam, buyer, seller)) {
			assertThat(code(get("/api/companies/{id}/suspension-impact", customer), other, null)).as("another role")
				.isIn(403, 404);
		}
		long ergo = jdbc.queryForObject("SELECT company_id FROM users WHERE user_id = ?", Long.class, management.userId());
		assertThat(code(get("/api/companies/{id}/suspension-impact", ergo), management, null)).isEqualTo(403);
		String shadow = JsonPath.read(text(post("/api/users/{id}/login-as", management.userId())
			.contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"Support case 21\"}"), ergoAdmin), "$.accessToken");
		Login asManagement = new Login(management.userId(), ergo, "Bearer " + shadow);
		assertThat(code(get("/api/companies/{id}/suspension-impact", customer), asManagement, null))
			.as("a Super Admin logged in as Management").isEqualTo(403);
		expect(post("/api/companies/{id}/suspend", customer), management, REASON, 200);
		assertThat(code(get("/api/companies/{id}/suspension-impact", customer), management, null)).as("already suspended")
			.isEqualTo(409);
	}

	// ---------------------------------------------------------------- helpers

	private long draft(String... parts) throws Exception {
		return TestRfq.create(mvc, buyer, TestRfq.form(inr, parts));
	}

	private long submitted(String... parts) throws Exception {
		long id = draft(parts);
		expect(post("/api/rfqs/{id}/submit", id), buyer, "{}", 200);
		return id;
	}

	private long reviewed(String... parts) throws Exception {
		long id = submitted(parts);
		expect(post("/api/rfqs/{id}/start-review", id), ergoRfq, null, 200);
		return id;
	}

	private List<Long> items(long rfq) throws Exception {
		return TestRfq.itemIds(mvc, ergoRfq, rfq);
	}

	private void send(long rfq, long supplierId, List<Long> parts) throws Exception {
		expect(post("/api/rfqs/{id}/quotes", rfq), ergoRfq, TestRfq.distribution(supplierId, parts), 200);
	}

	private long quote(Login who, long rfq, String part) throws Exception {
		return TestRfq.quoteOf(mvc, who, TestRfq.supplierRefOf(mvc, ergoRfq, rfq), part);
	}

	private void submit(Login who, long quote) throws Exception {
		expect(put("/api/quotes/{id}", quote), who, TestRfq.supplierQuote(inr, "90"), 200);
		expect(post("/api/quotes/{id}/submit", quote), who, null, 200);
	}

	private void accept(long quote) throws Exception {
		expect(post("/api/quotes/{id}/accept", quote), ergoRfq, null, 200);
	}

	/** The one-part RFQ sent to the supplier, which quotes it: its quote. */
	private long complete(long rfq, String part) throws Exception {
		send(rfq, supplier, items(rfq));
		long quote = quote(seller, rfq, part);
		submit(seller, quote);
		return quote;
	}

	/** Sent, quoted by the supplier and accepted by ERGO. */
	private long quoted(long rfq, String part) throws Exception {
		return quoted(complete(rfq, part));
	}

	private long quoted(long quote) throws Exception {
		accept(quote);
		return quote;
	}

	/** ERGO's quotation of these accepted quotes to the customer: its id. */
	private long quotation(long rfq, long... quotes) throws Exception {
		expect(post("/api/rfqs/{id}/customer-quotes", rfq), ergoRfq, quotationBody(quotes), 200);
		return JsonPath.<Number>read(text(get("/api/rfqs/{id}/customer-quotes", rfq), ergoRfq), "$.quotations[0].id").longValue();
	}

	private String quotationBody(long... quotes) {
		List<String> lines = new ArrayList<>();
		for (long quote : quotes) {
			lines.add("""
					{"quoteId": %d, "ergoQuote": {"currencyId": %d, "productionPiecePrice": 120, "validityDate": "%s"}}"""
				.formatted(quote, inr, LocalDate.now().plusDays(30)));
		}
		return "{\"remarks\": \"r\", \"lines\": [" + String.join(", ", lines) + "]}";
	}

	private void answer(long quotation, String response) throws Exception {
		expect(post("/api/customer-quotes/{id}/respond", quotation), buyer,
				"{\"response\": \"%s\", \"comment\": \"Our answer\"}".formatted(response), 200);
	}

	private List<Integer> impact(long company) throws Exception {
		String json = text(get("/api/companies/{id}/suspension-impact", company), management);
		return List.of(JsonPath.read(json, "$.rfqsCancelled"), JsonPath.read(json, "$.rfqsEndedApproved"),
				JsonPath.read(json, "$.quotationsWithdrawn"), JsonPath.read(json, "$.supplierQuotesTakenBack"));
	}

	private void switchModule(String module, String cap) {
		jdbc.update("UPDATE app_modules SET access_cap = ? WHERE module_code = ?", cap, module);
		jdbc.update("UPDATE access_config SET version = version + 1");
		policy.refresh();
	}

	private List<String> notifications(Login who, String... kinds) {
		return jdbc.queryForList("SELECT title || ' | ' || message FROM notifications WHERE recipient_user_id = ? "
				+ "AND event_kind = ANY (?) ORDER BY notification_id", String.class, who.userId(), kinds);
	}

	private String lastStatusReason(String entity, long id) {
		return jdbc.queryForObject("""
				SELECT action_reason FROM audit_logs WHERE entity_name = ? AND record_id = ? AND field_name = 'status'
				ORDER BY audit_log_id DESC LIMIT 1""", String.class, entity, id);
	}

	private String companyStatus(long company) {
		return jdbc.queryForObject("SELECT status FROM companies WHERE company_id = ?", String.class, company);
	}

	private String rfqStatus(long rfq) {
		return jdbc.queryForObject("SELECT status FROM rfqs WHERE rfq_id = ?", String.class, rfq);
	}

	private String quoteStatus(long quote) {
		return jdbc.queryForObject("SELECT status FROM rfq_supplier_assignments WHERE assignment_id = ?", String.class, quote);
	}

	private String quotationStatus(long quotation) {
		return jdbc.queryForObject("SELECT response_status FROM customer_quote_submissions WHERE customer_quote_submission_id = ?",
				String.class, quotation);
	}

	private int code(MockHttpServletRequestBuilder request, Login who, String body) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, who.bearer());
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		return mvc.perform(request).andReturn().getResponse().getStatus();
	}

	private void expect(MockHttpServletRequestBuilder request, Login who, String body, int expected) throws Exception {
		assertThat(code(request, who, body)).as(request.toString()).isEqualTo(expected);
	}

	private String text(MockHttpServletRequestBuilder request, Login who) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, who.bearer());
		return mvc.perform(request).andReturn().getResponse().getContentAsString();
	}

}
