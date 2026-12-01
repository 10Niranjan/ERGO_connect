package com.ergo.connect.masterdata.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.ergo.connect.TestcontainersConfiguration;

/**
 * The dev profile (local runs and the demo) re-resolves its demo companies at every start. V48 renames their codes, so
 * a second start on such a database must still find them rather than fail.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@DirtiesContext
class DevDataSeederAfterRenumberingTest {

	@Autowired
	DevDataSeeder seeder;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void theDevSeederRunsAgainOnADatabaseWhoseCompaniesWereRenumbered() throws Exception {
		renumber();
		long companies = count("companies");
		long users = count("users");

		seeder.run(new DefaultApplicationArguments());

		assertThat(count("companies")).isEqualTo(companies);
		assertThat(count("users")).isEqualTo(users);
	}

	@Test
	void anAdminHavingChangedADemoUsersEmailDoesNotStopTheStartEither() throws Exception {
		renumber();
		jdbc.update("UPDATE users SET email = 'moved@client.example' WHERE email = 'buyer@acme.dev'");
		long companies = count("companies");

		seeder.run(new DefaultApplicationArguments());

		assertThat(count("companies")).isEqualTo(companies);
		// the demo login is put back, on the same company as before
		assertThat(jdbc.queryForObject("""
				SELECT c.company_name FROM users u JOIN companies c ON c.company_id = u.company_id
				WHERE u.email = 'buyer@acme.dev'""", String.class)).isEqualTo("Acme Automotive");
	}

	/** What V48 does to the demo customers and suppliers of an existing dev database. */
	private void renumber() {
		jdbc.update("""
				UPDATE companies SET company_code = CASE company_type WHEN 'CUSTOMER' THEN 'CUS-' ELSE 'SUP-' END
				       || lpad(company_id::text, 5, '0')
				WHERE company_type IN ('CUSTOMER', 'SUPPLIER')""");
	}

	private long count(String table) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
	}

}
