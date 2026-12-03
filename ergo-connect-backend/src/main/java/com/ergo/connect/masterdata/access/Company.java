package com.ergo.connect.masterdata.access;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.ergo.connect.common.audit.AuditExclude;
import com.ergo.connect.common.security.CompanyType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** ERGO, customer and supplier organisations (SRS §13.2.1). Fields are package-private: only this package edits them. */
@Entity
@Table(name = "companies")
class Company {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "company_id")
	Long id;

	@Column(name = "company_code", updatable = false)
	String code;

	@Column(name = "company_name")
	String name;

	/** Never changes: users' roles are validated against it. */
	@Enumerated(EnumType.STRING)
	@Column(name = "company_type", updatable = false)
	CompanyType type;

	@Column(name = "address_line_1")
	String addressLine1;

	@Column(name = "address_line_2")
	String addressLine2;

	String city;

	String state;

	String country;

	String postalCode;

	/** Prefix of this customer's RFQ numbers (IC-2026-001). Set by ERGO only; unique. */
	String rfqPrefix;

	String taxId;

	String website;

	String primaryContactName;

	String primaryContactEmail;

	String primaryContactPhone;

	String primaryContactJobTitle;

	String shortName;

	@Enumerated(EnumType.STRING)
	CompanyDtos.BusinessType businessType;

	Integer yearEstablished;

	Integer employeeCount;

	String industries;

	/** Changed only through CompanyService's approval and activation actions (audited with their comment). */
	@Enumerated(EnumType.STRING)
	CompanyStatus status;

	/** ERGO Management's latest review comment (its question when it asks for more information). ERGO only. */
	String reviewComment;

	/** Why ERGO Management suspended it, set exactly while it is SUSPENDED (database check). ERGO only. */
	String suspensionReason;

	/** Who last sent the company for approval; like the registrant, they may not review it. */
	Long submittedByUserId;

	@Version
	@AuditExclude
	Long rowVersion;

	@Column(updatable = false)
	Long createdByUserId;

	/** Who registered it: with Management, the only one who sees its financial information (C1). Null = from before. */
	@Column(updatable = false)
	Long registeredByUserId;

	@CreationTimestamp
	@Column(updatable = false)
	Instant createdAt;

	@UpdateTimestamp
	@AuditExclude
	Instant updatedAt;

}
