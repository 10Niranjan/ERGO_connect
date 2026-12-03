package com.ergo.connect.masterdata.access;

/**
 * DRAFT → PENDING_APPROVAL (sent for approval by an ERGO editor once the minimum information is in);
 * PENDING_APPROVAL → ACTIVE, REJECTED or INFO_REQUESTED (ERGO Management only); INFO_REQUESTED and REJECTED →
 * PENDING_APPROVAL (sent again); ACTIVE ↔ INACTIVE (ERGO Admin); ACTIVE ↔ SUSPENDED (ERGO Management, with a reason).
 * Users sign in to ACTIVE and SUSPENDED companies; new users and new work only with ACTIVE ones (decision D7).
 */
public enum CompanyStatus {
	DRAFT, PENDING_APPROVAL, INFO_REQUESTED, ACTIVE, INACTIVE, REJECTED, SUSPENDED;

	/** Its users may sign in and keep working: what is running goes on while it is suspended (decision D8). */
	public boolean signsIn() {
		return this == ACTIVE || this == SUSPENDED;
	}
}
