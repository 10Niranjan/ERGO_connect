package com.ergo.connect.common.event;

import com.ergo.connect.common.security.CompanyType;

/**
 * What suspending a company does to running RFQs and quotations (client question 18, decisions D5 and D6), carried out
 * by the quotation module. Master data calls it inside the suspension's own transaction, so a failure anywhere leaves the
 * company and every record as they were; it never depends on the modules that do the work.
 */
public interface SuspensionEffects {

	/**
	 * {@code rfqsCancelled} and {@code rfqsEndedApproved}: a suspended customer's unfinished RFQs (one with an approved
	 * part ends as approved, D6); {@code quotationsWithdrawn}: quotations waiting for a customer's answer;
	 * {@code supplierQuotesTakenBack}: a suspended supplier's undecided quotes.
	 */
	record Impact(int rfqsCancelled, int rfqsEndedApproved, int quotationsWithdrawn, int supplierQuotesTakenBack) {
	}

	/** What {@link #apply} would do now, changing nothing; 409 when the RFQ or Quotation module is read-only or hidden. */
	Impact preview(long companyId, CompanyType type);

	/** Does it; refused (409) outright when the RFQ or Quotation module is read-only or hidden. */
	Impact apply(long companyId, CompanyType type);

}
