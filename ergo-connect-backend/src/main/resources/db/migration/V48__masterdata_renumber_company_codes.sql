-- Client confirmation C2 (2026-12-01, ARCHITECTURE.md §8): every existing customer and supplier gets an automatic
-- number too (CUS-00001 / SUP-00001), overriding V46's "existing codes are kept". Companies that already have a number
-- of their own kind keep it; the ERGO company keeps its code. A number already used by any company is skipped. Each
-- change is written to the audit trail with the old code. RFQ numbers come from rfq_prefix, not the code, so they do
-- not move. NOT REVERSIBLE except from a backup or by hand from those audit rows.
DO
$$
    DECLARE
        company    RECORD;
        lead       TEXT;
        number_seq REGCLASS;
        n          BIGINT;
        fresh      TEXT;
    BEGIN
        FOR company IN
            SELECT company_id, company_code, company_type
            FROM companies
            WHERE company_type IN ('CUSTOMER', 'SUPPLIER')
              AND company_code !~ CASE company_type WHEN 'CUSTOMER' THEN '^CUS-[0-9]{5,}$' ELSE '^SUP-[0-9]{5,}$' END
            ORDER BY company_id
            LOOP
                lead := CASE company.company_type WHEN 'CUSTOMER' THEN 'CUS-' ELSE 'SUP-' END;
                number_seq := CASE company.company_type
                                  WHEN 'CUSTOMER' THEN 'company_customer_number_seq'
                                  ELSE 'company_supplier_number_seq' END;
                LOOP
                    n := nextval(number_seq);
                    fresh := lead || lpad(n::TEXT, greatest(5, length(n::TEXT)), '0'); -- lpad alone would truncate
                    EXIT WHEN NOT EXISTS (SELECT 1 FROM companies WHERE upper(company_code) = fresh);
                END LOOP;

                UPDATE companies SET company_code = fresh, updated_at = now() WHERE company_id = company.company_id;

                INSERT INTO audit_logs (module_name, entity_name, record_id, event_type, field_name, old_value, new_value,
                                        action_reason, source_channel)
                VALUES ('masterdata', 'Company', company.company_id, 'UPDATE', 'code', company.company_code, fresh,
                        'Existing companies renumbered (client confirmation C2, 2026-12-01)', 'SYSTEM');
            END LOOP;
    END
$$;
