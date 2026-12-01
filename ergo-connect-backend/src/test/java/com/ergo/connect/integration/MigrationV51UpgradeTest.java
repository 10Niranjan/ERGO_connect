package com.ergo.connect.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V51 on a database that already holds companies: an approved company has no registrant, so only Management sees its
 * financial information (confirmation C1); one still being registered keeps the person who is registering it, or nobody
 * could fill in what it needs to be approved.
 */
@Testcontainers
class MigrationV51UpgradeTest {

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));

	private Flyway flyway(String target) {
		return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
			.locations("classpath:db/migration").target(target).load();
	}

	@Test
	void onlyCompaniesStillBeingRegisteredKeepTheirRegistrant() {
		flyway("50").migrate();
		JdbcTemplate jdbc = new JdbcTemplate(
				new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
		long ergo = jdbc.queryForObject("INSERT INTO companies (company_code, company_name, company_type, status) VALUES ('E', 'E', 'ERGO', 'ACTIVE') RETURNING company_id", Long.class);
		long user = jdbc.queryForObject("""
				INSERT INTO users (company_id, first_name, last_name, email, password_hash, must_change_password, default_role_code)
				VALUES (?, 'A', 'B', 'a@example.test', '{noop}x', false, 'ERGO_RFQ') RETURNING user_id""", Long.class, ergo);
		for (String status : new String[] { "DRAFT", "PENDING_APPROVAL", "INFO_REQUESTED", "REJECTED", "ACTIVE", "INACTIVE" }) {
			jdbc.update("INSERT INTO companies (company_code, company_name, company_type, status, created_by_user_id) VALUES (?, ?, 'SUPPLIER', ?, ?)",
					status, status, status, user);
		}
		flyway("51").migrate();
		assertThat(jdbc.queryForList("SELECT company_code FROM companies WHERE registered_by_user_id = " + user + " ORDER BY company_id", String.class))
			.containsExactly("DRAFT", "PENDING_APPROVAL", "INFO_REQUESTED", "REJECTED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM companies WHERE registered_by_user_id IS NOT NULL", Integer.class)).isEqualTo(4);
	}

}
