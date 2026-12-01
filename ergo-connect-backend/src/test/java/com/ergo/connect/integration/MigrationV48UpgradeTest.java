package com.ergo.connect.integration;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V48 on a database that already holds companies (client confirmation C2: renumber every existing company). Typed-in
 * codes are replaced by CUS- / SUP- numbers without ever colliding with one already in use; companies already numbered
 * keep theirs; each change is audited; nothing about existing RFQ numbers moves.
 */
@Testcontainers
class MigrationV48UpgradeTest {

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));

	private JdbcTemplate jdbc;

	private Flyway flyway(String target) {
		return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
			.locations("classpath:db/migration").target(target).load();
	}

	@Test
	void existingCompaniesAreRenumberedWithoutCollisionsAndEachChangeIsAudited() {
		flyway("47").migrate();
		DataSource ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
		jdbc = new JdbcTemplate(ds);

		long ergo = company("ERGO", "ERGO", "ACTIVE");
		long acme = company("ACME-AUTO", "CUSTOMER", "ACTIVE");
		// the application has already issued one customer number
		jdbc.queryForObject("SELECT nextval('company_customer_number_seq')", Long.class);
		long issued = company("CUS-00001", "CUSTOMER", "ACTIVE");
		long typedLikeANumber = company("CUS-00002", "CUSTOMER", "ACTIVE"); // the next number is already taken
		long inactive = company("OLD-INACTIVE", "CUSTOMER", "INACTIVE");
		long draft = company("old draft 7", "CUSTOMER", "DRAFT");
		long precision = company("PRECISION-CAST", "SUPPLIER", "REJECTED");
		long wrongKind = company("CUS-00099", "SUPPLIER", "PENDING_APPROVAL"); // a supplier carrying a customer's shape
		long supplierOne = company("SUP-00001", "SUPPLIER", "ACTIVE"); // the supplier sequence has not reached it yet

		jdbc.update("UPDATE companies SET rfq_prefix = 'AC' WHERE company_id = ?", acme);
		long user = jdbc.queryForObject("""
				INSERT INTO users (company_id, first_name, last_name, email, password_hash, must_change_password, default_role_code)
				VALUES (?, 'Old', 'User', 'old48@example.test', '{noop}x', false, 'CUSTOMER_RFQ') RETURNING user_id""", Long.class, acme);
		long inr = jdbc.queryForObject("SELECT currency_id FROM currencies WHERE currency_code = 'INR'", Long.class);
		jdbc.update("""
				INSERT INTO rfqs (rfq_number, source_type, customer_company_id, created_by_user_id, status, priority, currency_id)
				VALUES ('AC-2026-001', 'CUSTOMER', ?, ?, 'SUBMITTED', 'NORMAL', ?)""", acme, user, inr);

		flyway("48").migrate();

		assertThat(code(ergo)).isEqualTo("ERGO");
		assertThat(code(issued)).isEqualTo("CUS-00001");
		assertThat(code(typedLikeANumber)).isEqualTo("CUS-00002");
		assertThat(code(acme)).isEqualTo("CUS-00003");
		assertThat(code(inactive)).isEqualTo("CUS-00004");
		assertThat(code(draft)).isEqualTo("CUS-00005");
		assertThat(code(supplierOne)).isEqualTo("SUP-00001");
		assertThat(code(precision)).isEqualTo("SUP-00002");
		assertThat(code(wrongKind)).isEqualTo("SUP-00003");
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT upper(company_code)) = count(*) FROM companies", Boolean.class))
			.isTrue();

		// one audit row per changed company, in the shape the audit trail reads; none for the others
		assertThat(jdbc.queryForList("""
				SELECT record_id || ':' || old_value || '>' || new_value FROM audit_logs
				WHERE module_name = 'masterdata' AND entity_name = 'Company' AND event_type = 'UPDATE' AND field_name = 'code'
				  AND source_channel = 'SYSTEM' AND action_reason IS NOT NULL
				ORDER BY record_id""", String.class))
			.containsExactly(acme + ":ACME-AUTO>CUS-00003", inactive + ":OLD-INACTIVE>CUS-00004",
					draft + ":old draft 7>CUS-00005", precision + ":PRECISION-CAST>SUP-00002",
					wrongKind + ":CUS-00099>SUP-00003");

		// RFQ numbers and prefixes come from the prefix, not the code: nothing moved
		assertThat(jdbc.queryForObject("SELECT rfq_number FROM rfqs WHERE customer_company_id = ?", String.class, acme))
			.isEqualTo("AC-2026-001");
		assertThat(jdbc.queryForObject("SELECT rfq_prefix FROM companies WHERE company_id = ?", String.class, acme))
			.isEqualTo("AC");
		// the application's next numbers continue after the ones just used
		assertThat(jdbc.queryForObject("SELECT nextval('company_customer_number_seq')", Long.class)).isEqualTo(6);
		assertThat(jdbc.queryForObject("SELECT nextval('company_supplier_number_seq')", Long.class)).isEqualTo(4);
	}

	private long company(String code, String type, String status) {
		return jdbc.queryForObject("""
				INSERT INTO companies (company_code, company_name, company_type, status)
				VALUES (?, ?, ?, ?) RETURNING company_id""", Long.class, code, "Company " + code, type, status);
	}

	private String code(long company) {
		return jdbc.queryForObject("SELECT company_code FROM companies WHERE company_id = ?", String.class, company);
	}

}
