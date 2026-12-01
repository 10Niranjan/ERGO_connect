package com.ergo.connect.masterdata.access;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.ergo.connect.common.security.CompanyType;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactRole;

/**
 * Which required items kept outside the company row a company lacks: contact roles, the Financial, Process, Quality and
 * Compliance items (client items 13 and 20-40, D2, D3) and a supplier's audit report (question 14). One query however many
 * companies, because the company list shows them for every row. Apart from CompanyRegistrationService, which depends on
 * CompanyService, which asks this.
 */
@Component
class CompanyRegistrationGaps {

	private static final String MAIN_CUSTOMERS = "main customers and their share of turnover";

	private static final String INSURANCE = "product liability insurance (or none)";

	private final JdbcTemplate jdbc;

	CompanyRegistrationGaps(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** By company id, in the order they are shown; every given company has an entry. */
	Map<Long, List<String>> of(Collection<Company> companies) {
		Map<Long, List<String>> all = new HashMap<>();
		jdbc.query("""
				SELECT c.company_id, c.company_type,
				       (SELECT string_agg(r.contact_role, ',') FROM company_contact_roles r WHERE r.company_id = c.company_id) AS roles,
				       EXISTS (SELECT 1 FROM company_assessments a WHERE a.company_id = c.company_id
				               AND a.kind = 'SUPPLIER_AUDIT') AS audit,
				       EXISTS (SELECT 1 FROM company_processes p WHERE p.company_id = c.company_id AND NOT p.subcontracted) AS processes,
				       EXISTS (SELECT 1 FROM company_materials m WHERE m.company_id = c.company_id) AS materials,
				       EXISTS (SELECT 1 FROM company_factories f WHERE f.company_id = c.company_id) AS factories,
				       EXISTS (SELECT 1 FROM company_machines m WHERE m.company_id = c.company_id)
				         OR EXISTS (SELECT 1 FROM company_files f WHERE f.company_id = c.company_id AND f.kind = 'MACHINE_LIST'
				                    AND f.removed_at IS NULL) AS machines,
				       EXISTS (SELECT 1 FROM company_main_customers m WHERE m.company_id = c.company_id) AS customers,
				       EXISTS (SELECT 1 FROM company_financials f WHERE f.company_id = c.company_id AND (NOT f.insured
				               OR (f.insurer IS NOT NULL AND f.insurance_cover IS NOT NULL AND f.insurance_valid_until IS NOT NULL)))
				         AS insurance,
				       COALESCE(r.shifts_per_day IS NOT NULL AND r.spare_capacity IS NOT NULL AND r.part_size_range IS NOT NULL
				                AND r.part_weight_range IS NOT NULL, false) AS capacity,
				       COALESCE(r.no_subcontracting, false)
				         OR EXISTS (SELECT 1 FROM company_processes p WHERE p.company_id = c.company_id AND p.subcontracted) AS subcontracting,
				       COALESCE(r.no_certificates, false)
				         OR EXISTS (SELECT 1 FROM company_files f WHERE f.company_id = c.company_id AND f.kind = 'CERTIFICATE'
				                    AND f.removed_at IS NULL) AS certificates,
				       COALESCE(r.no_ppap OR r.ppap_levels IS NOT NULL, false) AS ppap,
				       COALESCE(r.no_quality_figures OR (r.rejection_ppm IS NOT NULL AND r.on_time_percent IS NOT NULL), false) AS figures,
				       EXISTS (SELECT 1 FROM company_files f WHERE f.company_id = c.company_id AND f.kind = 'NDA'
				               AND f.removed_at IS NULL) AS nda
				FROM companies c LEFT JOIN company_registration r ON r.company_id = c.company_id
				WHERE c.company_id = ANY (?)""", rs -> {
			boolean supplier = CompanyType.SUPPLIER.name().equals(rs.getString("company_type"));
			List<String> gaps = new ArrayList<>();
			Set<ContactRole> unassigned = EnumSet.allOf(ContactRole.class);
			String roles = rs.getString("roles");
			if (roles != null) {
				Arrays.stream(roles.split(",")).map(ContactRole::valueOf).forEach(unassigned::remove);
			}
			add(gaps, unassigned.isEmpty(), "contact roles (" + CompanyContactService.names(unassigned) + ")");
			if (supplier) {
				add(gaps, rs.getBoolean("customers"), MAIN_CUSTOMERS);
				add(gaps, rs.getBoolean("insurance"), INSURANCE);
				add(gaps, rs.getBoolean("processes"), "processes");
				add(gaps, rs.getBoolean("materials"), "materials");
				add(gaps, rs.getBoolean("factories"), "factory addresses");
				add(gaps, rs.getBoolean("machines"), "machines (a list or an uploaded file)");
				add(gaps, rs.getBoolean("capacity"), "capacity (shifts, spare capacity, part size, part weight)");
				add(gaps, rs.getBoolean("subcontracting"), "subcontracted processes (or none)");
			}
			add(gaps, rs.getBoolean("certificates"), "certificates (or none)");
			if (supplier) {
				add(gaps, rs.getBoolean("ppap"), "PPAP capability (or none)");
				add(gaps, rs.getBoolean("figures"), "quality figures (or none)");
			}
			add(gaps, rs.getBoolean("nda"), "signed NDA");
			add(gaps, !supplier || rs.getBoolean("audit"), "audit report");
			all.put(rs.getLong("company_id"), gaps);
		}, (Object) companies.stream().map(c -> c.id).toArray(Long[]::new));
		return all;
	}

	/**
	 * For somebody who may not see the financial information (confirmation C1): that something of it is still needed, so
	 * they know whom to ask, not what.
	 */
	static List<String> withoutFinancialDetail(List<String> missing) {
		return missing.stream()
			.map(item -> item.equals(MAIN_CUSTOMERS) || item.equals(INSURANCE)
					? "financial information (entered by who registered the company)" : item)
			.distinct()
			.toList();
	}

	private static void add(List<String> gaps, boolean filled, String item) {
		if (!filled) {
			gaps.add(item);
		}
	}

}
