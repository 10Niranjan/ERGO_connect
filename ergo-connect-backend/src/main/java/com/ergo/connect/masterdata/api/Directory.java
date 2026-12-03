package com.ergo.connect.masterdata.api;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.ergo.connect.common.security.CompanyType;

/**
 * What other modules may ask about companies and users. Implemented inside masterdata (whose repositories are
 * package-private). Callers apply their own record scope before showing anything.
 */
public interface Directory {

	/** {@code active}: approved and open for new work; {@code suspended}: approved, running work only (D7, D8). */
	record CompanyRef(long id, String code, String name, CompanyType type, boolean active, boolean suspended) {

		/** Approved and not deactivated: what is already running with it goes on (decision D8). */
		public boolean operating() {
			return active || suspended;
		}

	}

	record UserRef(long id, String name, long companyId) {
	}

	Optional<CompanyRef> company(long id);

	/**
	 * Decision D7, the one guard every start of new work passes (a new, cloned or submitted RFQ, parts sent to a supplier,
	 * a customer quotation, a Sample PO, a production order, a manual order): 409 when one of these companies is
	 * suspended. The rows stay share-locked until the caller's transaction ends, so a suspension decided meanwhile waits
	 * for it. Only ERGO is told which company; a customer is never told about a supplier. Unknown ids and nulls are
	 * ignored (the caller checks existence). Needs the caller's transaction.
	 */
	void requireOpenForNewWork(Collection<Long> companyIds);

	/**
	 * Ids of the companies whose name contains {@code fragment} (case-insensitive, wildcards literal), for another module's
	 * search box. It does not apply the caller's company scope: use it only to NARROW a set that module has already scoped.
	 */
	Set<Long> companyIdsByName(String fragment);

	Map<Long, CompanyRef> companies(Collection<Long> ids);

	/**
	 * The prefix of this customer's RFQ numbers (IC in IC-2026-001): the one ERGO set, else initials of its name.
	 * Always 2-6 letters or digits.
	 */
	String rfqPrefix(long companyId);

	Map<Long, UserRef> users(Collection<Long> ids);

	/** Customer accounts assigned to an ERGO Key Account Manager (SRS §13.2.5). */
	Set<Long> accountsOf(long userId);

	/** The active users of one company, by name (communication's mention picker; the caller applies its own scope). */
	java.util.List<UserRef> activeUsersOf(long companyId);

	/** Active users of every company of one type (ERGO staff, for addressing them by role), in one query. */
	java.util.List<UserRef> activeUsersOfType(CompanyType type);

	/** Those of {@code ids} that are active users; inactive or unknown ids are left out. */
	Map<Long, UserRef> activeUsers(Collection<Long> ids);

	/** Every role mapped to each user (a person works in one at a time but may hold several), in one query. */
	Map<Long, Set<com.ergo.connect.common.security.Role>> rolesOf(Collection<Long> userIds);

	/** Whether the current caller may see this company (the company list's own record scope); false if unknown. */
	boolean companyVisibleToCaller(long id);

	/** ERGO Management's "Pending approvals" dashboard widget (SRS §12.5.1): companies awaiting onboarding review.
	 * 0 for any caller who is not ERGO Admin/Management (ARCHITECTURE.md §8, 2026-10-05 Phase 7c). */
	int pendingCompanyApprovalsCount();

}
