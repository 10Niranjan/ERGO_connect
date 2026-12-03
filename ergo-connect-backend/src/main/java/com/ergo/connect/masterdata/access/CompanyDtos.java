package com.ergo.connect.masterdata.access;

import java.util.List;
import java.util.Set;

import com.ergo.connect.common.security.CompanyType;
import com.ergo.connect.common.validation.NotInvisiblyBlank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class CompanyDtos {

	private CompanyDtos() {
	}

	/** The editable part of a company (SRS §13.2.1). Code, type and status are never edited through it. */
	public record CompanyProfile(@NotInvisiblyBlank @Size(max = 200) String name, @Size(max = 200) String addressLine1,
			@Size(max = 200) String addressLine2, @Size(max = 100) String city, @Size(max = 100) String state,
			@Size(max = 100) String country, @Size(max = 20) String postalCode, @Size(max = 50) String taxId,
			@Size(max = 200) String website, @Size(max = 200) String primaryContactName,
			@Email @Size(max = 254) String primaryContactEmail, @Size(max = 30) String primaryContactPhone,
			@Pattern(regexp = "[A-Z0-9]{2,6}") String rfqPrefix, @Size(max = 100) String shortName, BusinessType businessType,
			@Min(1800) @Max(2100) Integer yearEstablished, @Positive @Max(10_000_000) Integer employeeCount,
			@Size(max = 500) String industries, @Size(max = 100) String primaryContactJobTitle) {
	}

	/** The client's list for item 3. */
	public enum BusinessType {
		MANUFACTURER, TRADER_DISTRIBUTOR, OEM, SERVICE_PROVIDER
	}

	/** The company number is given automatically (CUS-00001 / SUP-00001, client question 27). */
	public record CompanyRequest(@NotNull CompanyType type, @NotNull @Valid CompanyProfile profile) {
	}

	/**
	 * Comment is optional to approve and required to reject or ask for more information; it is stored with the audit
	 * trail and as the company's latest review comment.
	 */
	public record ReviewRequest(@Size(max = 1000) String comment) {
	}

	/** Suspending and lifting always say why (client question 18); kept in the audit trail. */
	public record SuspensionRequest(@NotNull @NotInvisiblyBlank @Size(max = 1000) String reason) {
	}

	/** What the caller may do with this company now (by role and status), so the UI shows only valid buttons. */
	public enum CompanyAction {
		EDIT, SEND_FOR_APPROVAL, APPROVE, REJECT, REQUEST_INFO, ACTIVATE, DEACTIVATE, ADD_USER, VIEW_ASSESSMENTS, VIEW_FINANCIAL,
		SUSPEND, LIFT_SUSPENSION
	}

	/** One company, in the shape its audience may see. */
	public sealed interface CompanyView permits CompanyResponse, ErgoCompanyResponse {

		long id();

	}

	/** What a customer or supplier sees of its own company: basic details only (client question 9). */
	public record CompanyResponse(long id, String code, CompanyType type, CompanyStatus status,
			CompanyProfile profile, Set<CompanyAction> actions) implements CompanyView {
	}

	/**
	 * What ERGO sees: also Management's latest review comment and which of the information needed to send the company
	 * for approval is still missing (client questions 15 and 19). Never sent to a customer or supplier.
	 */
	public record ErgoCompanyResponse(long id, String code, CompanyType type, CompanyStatus status,
			CompanyProfile profile, Set<CompanyAction> actions, String reviewComment,
			List<String> missing, String suspensionReason) implements CompanyView {
	}

}
