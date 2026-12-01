package com.ergo.connect.masterdata.access;

import org.springframework.jdbc.core.JdbcTemplate;

/** Test helper: the Financial, Process, Quality and Compliance items a company needs before it can be sent for approval. */
final class RegistrationFixture {

	private RegistrationFixture() {
	}

	static void fill(JdbcTemplate jdbc, long company) {
		long process = entry(jdbc, "processes", "process", ", process_type", ", 'INHOUSE'");
		long material = entry(jdbc, "materials", "material", "", "");
		jdbc.update("""
				INSERT INTO company_registration (company_id, shifts_per_day, spare_capacity, part_size_range, part_weight_range,
				  no_subcontracting, no_certificates, no_ppap, no_quality_figures)
				VALUES (?, 2, '20 %', '1-10 mm', '1-2 kg', true, true, true, true)""", company);
		jdbc.update("INSERT INTO company_financials (company_id, insured) VALUES (?, false)", company);
		jdbc.update("INSERT INTO company_main_customers (company_id, line_no, customer_name, share_percent) VALUES (?, 1, 'A', 10)", company);
		jdbc.update("INSERT INTO company_processes (company_id, process_id, subcontracted) VALUES (?, ?, false)", company, process);
		jdbc.update("INSERT INTO company_materials (company_id, material_id) VALUES (?, ?)", company, material);
		jdbc.update("INSERT INTO company_factories (company_id, line_no, address, city, country) VALUES (?, 1, 'A', 'B', 'C')", company);
		jdbc.update("INSERT INTO company_machines (company_id, line_no, machine, quantity) VALUES (?, 1, 'Lathe', 1)", company);
		long user = jdbc.queryForObject("SELECT min(user_id) FROM users", Long.class);
		long document = jdbc.queryForObject("""
				INSERT INTO documents (linked_module, linked_record_id, file_name, content_type, file_size, sha256, visibility,
				  uploaded_by_user_id, uploaded_by_company_id)
				SELECT 'company_registration', ?, 'nda.pdf', 'application/pdf', 1, repeat('0', 64), 'INTERNAL', user_id, company_id
				FROM users WHERE user_id = ? RETURNING document_id""", Long.class, company, user);
		jdbc.update("""
				INSERT INTO company_files (company_id, kind, signed_on, document_id, created_by_user_id)
				VALUES (?, 'NDA', DATE '2026-10-01', ?, ?)""", company, document, user);
	}

	/** Empties the Process, Quality and Compliance tabs. */
	static void clear(JdbcTemplate jdbc, long company) {
		for (String table : new String[] { "company_files", "company_machines", "company_factories", "company_coatings",
				"company_materials", "company_processes", "company_registration" }) {
			jdbc.update("DELETE FROM " + table + " WHERE company_id = ?", company);
		}
	}

	private static long entry(JdbcTemplate jdbc, String table, String prefix, String extra, String value) {
		return jdbc.queryForObject("""
				INSERT INTO %1$s (%2$s_code, %2$s_name%3$s) VALUES ('FIXTURE', 'Fixture'%4$s)
				ON CONFLICT (%2$s_code) DO UPDATE SET %2$s_name = 'Fixture' RETURNING %2$s_id"""
			.formatted(table, prefix, extra, value), Long.class);
	}

}
