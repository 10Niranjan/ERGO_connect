package com.ergo.connect.masterdata.access;

import java.time.Instant;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.ergo.connect.common.audit.AuditExclude;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A company's contact besides its main one. Changed only through CompanyContactService. */
@Entity
@Table(name = "company_contacts")
class CompanyContact {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "contact_id")
	Long id;

	@Column(updatable = false)
	Long companyId;

	@Column(name = "contact_name")
	String name;

	String jobTitle;

	String email;

	String phone;

	@CreationTimestamp
	@Column(updatable = false)
	Instant createdAt;

	@UpdateTimestamp
	@AuditExclude
	Instant updatedAt;

}
