package com.ergo.connect.masterdata.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.masterdata.lookup.MasterDataService;

import jakarta.persistence.EntityManager;

/**
 * The dev profile (local runs and the demo) re-resolves its demo companies at every start. V48 renames their codes, so
 * a second start on such a database must still find them rather than fail. The seeder is built by hand in the shared
 * test context and everything is rolled back: a second application context would take over AccessPolicy's static
 * instance and break later tests.
 */
@IntegrationTest
@Transactional
class DevDataSeederAfterRenumberingTest {

	private static final List<String[]> DEMO = List.of(new String[] { "ERGO", "ERGO", "ERGO" },
			new String[] { "ACME-AUTO", "Acme Automotive", "CUSTOMER" },
			new String[] { "BHARAT-MOTORS", "Bharat Motors", "CUSTOMER" },
			new String[] { "PRECISION-CAST", "Precision Castings", "SUPPLIER" },
			new String[] { "SHAKTI-FORGE", "Shakti Forgings", "SUPPLIER" });

	@Autowired
	CompanyRepository companies;

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder encoder;

	@Autowired
	MasterDataService masterData;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	EntityManager entityManager;

	DevDataSeeder seeder;

	/** A dev database as it was before V48: the demo companies under their typed codes, seeded once. */
	@BeforeEach
	void seededBeforeRenumbering() throws Exception {
		for (String[] company : DEMO) {
			jdbc.update("""
					INSERT INTO companies (company_code, company_name, company_type, status) VALUES (?, ?, ?, 'ACTIVE')
					ON CONFLICT (company_code) DO NOTHING""", (Object[]) company);
		}
		seeder = new DevDataSeeder(companies, users, encoder, masterData);
		start();
	}

	@Test
	void theDevSeederRunsAgainOnADatabaseWhoseCompaniesWereRenumbered() throws Exception {
		renumber();
		long before = count("companies");
		long people = count("users");

		start();

		assertThat(count("companies")).isEqualTo(before);
		assertThat(count("users")).isEqualTo(people);
	}

	@Test
	void anAdminHavingChangedADemoUsersEmailDoesNotStopTheStartEither() throws Exception {
		renumber();
		jdbc.update("UPDATE users SET email = 'moved@client.example' WHERE email = 'buyer@acme.dev'");
		long before = count("companies");

		start();

		assertThat(count("companies")).isEqualTo(before);
		// the demo login is put back, on the same company as before
		assertThat(jdbc.queryForObject("""
				SELECT c.company_name FROM users u JOIN companies c ON c.company_id = u.company_id
				WHERE u.email = 'buyer@acme.dev'""", String.class)).isEqualTo("Acme Automotive");
	}

	@Test
	void aRealCompanyOfTheSameNameNeverGetsADemoLogin() throws Exception {
		renumber();
		jdbc.update("UPDATE users SET email = 'moved@client.example' WHERE email = 'buyer@acme.dev'");
		// registered through the application, so it has a creator; first in any name search
		long creator = jdbc.queryForObject("SELECT user_id FROM users WHERE email = 'admin@ergo.dev'", Long.class);
		jdbc.update("UPDATE companies SET company_name = 'Was Acme' WHERE company_name = 'Acme Automotive'");
		long real = jdbc.queryForObject("""
				INSERT INTO companies (company_code, company_name, company_type, status, created_by_user_id)
				VALUES ('CUS-77777', 'Acme Automotive', 'CUSTOMER', 'ACTIVE', ?) RETURNING company_id""", Long.class, creator);

		org.assertj.core.api.Assertions.assertThatThrownBy(this::start).hasMessageContaining("ACME-AUTO");

		assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE company_id = ?", Long.class, real)).isZero();
	}

	private void start() throws Exception {
		entityManager.flush();
		entityManager.clear();
		seeder.run(new DefaultApplicationArguments());
		entityManager.flush();
	}

	/** What V48 does to the demo customers and suppliers of an existing dev database. */
	private void renumber() {
		jdbc.update("""
				UPDATE companies SET company_code = CASE company_type WHEN 'CUSTOMER' THEN 'CUS-9' ELSE 'SUP-9' END
				       || lpad(company_id::text, 6, '0')
				WHERE company_code IN ('ACME-AUTO', 'BHARAT-MOTORS', 'PRECISION-CAST', 'SHAKTI-FORGE')""");
	}

	private long count(String table) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
	}

}
