package com.ergo.connect.masterdata.access;

import java.util.List;

import org.springframework.data.repository.Repository;

/** Package-private, method by method, like CompanyRepository: record scope is applied by CompanyContactService. */
interface CompanyContactRepository extends Repository<CompanyContact, Long> {

	CompanyContact save(CompanyContact contact);

	void delete(CompanyContact contact);

	List<CompanyContact> findByCompanyIdOrderById(Long companyId);

}
