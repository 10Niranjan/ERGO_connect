package com.ergo.connect.masterdata.access;

import java.util.List;

import org.springframework.data.repository.Repository;

/** Package-private, method by method, like CompanyRepository: record scope is applied by the services. */
interface CompanyContactRoleRepository extends Repository<CompanyContactRole, Long> {

	CompanyContactRole save(CompanyContactRole role);

	void delete(CompanyContactRole role);

	List<CompanyContactRole> findByCompanyId(Long companyId);

}
