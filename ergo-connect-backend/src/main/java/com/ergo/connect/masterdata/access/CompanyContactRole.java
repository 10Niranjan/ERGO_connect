package com.ergo.connect.masterdata.access;

import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactRole;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The one person responsible for a role at a company; {@code contactId} null means its main contact. */
@Entity
@Table(name = "company_contact_roles")
class CompanyContactRole {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "contact_role_id")
	Long id;

	@Column(updatable = false)
	Long companyId;

	@Enumerated(EnumType.STRING)
	@Column(name = "contact_role", updatable = false)
	ContactRole role;

	Long contactId;

}
