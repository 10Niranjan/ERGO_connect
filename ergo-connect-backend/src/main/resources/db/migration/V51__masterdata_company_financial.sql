-- Registration slice 4 (client follow-up answers 2026-12-01, items 14-21; question 7, confirmation C1, decision D10;
-- ARCHITECTURE.md §8): the Financial tab. For ERGO Management and the person who registered the company only, so its
-- tables and files are kept apart from every other registration table. No bank details (question 26).

-- Who registered the company. Companies already approved have nobody (C1: only Management sees their financial
-- information); one still being registered keeps the person doing it, or nobody could complete it.
ALTER TABLE companies ADD COLUMN registered_by_user_id BIGINT REFERENCES users;
UPDATE companies SET registered_by_user_id = created_by_user_id
WHERE company_type <> 'ERGO' AND status IN ('DRAFT', 'PENDING_APPROVAL', 'INFO_REQUESTED', 'REJECTED');

-- Every amount has its currency next to it.
CREATE TABLE company_financials (
    company_id            BIGINT PRIMARY KEY REFERENCES companies,
    payment_term_id       BIGINT REFERENCES payment_terms,
    credit_limit          NUMERIC(17, 2) CHECK (credit_limit >= 0), -- recorded only: orders are not checked against it
    credit_currency_id    BIGINT REFERENCES currencies,
    credit_days           INTEGER CHECK (credit_days BETWEEN 1 AND 365),
    business_model        VARCHAR(20) CHECK (business_model IN ('BUY_AND_RESELL', 'COMMISSION', 'SERVICE_FEE', 'MIX')),
    insured               BOOLEAN,
    insurer               VARCHAR(200),
    insurance_cover       NUMERIC(17, 2) CHECK (insurance_cover > 0),
    insurance_currency_id BIGINT REFERENCES currencies,
    insurance_valid_until DATE,
    CONSTRAINT ck_financials_credit_currency CHECK ((credit_limit IS NULL) = (credit_currency_id IS NULL)),
    CONSTRAINT ck_financials_cover_currency CHECK ((insurance_cover IS NULL) = (insurance_currency_id IS NULL))
);

CREATE TABLE company_turnover (
    company_id  BIGINT         NOT NULL REFERENCES companies,
    year        INTEGER        NOT NULL,
    amount      NUMERIC(17, 2) NOT NULL CHECK (amount >= 0),
    currency_id BIGINT         NOT NULL REFERENCES currencies,
    PRIMARY KEY (company_id, year)
);

CREATE TABLE company_main_customers (
    company_id    BIGINT        NOT NULL REFERENCES companies,
    line_no       INTEGER       NOT NULL,
    customer_name VARCHAR(200)  NOT NULL,
    share_percent NUMERIC(5, 2) NOT NULL CHECK (share_percent > 0 AND share_percent <= 100),
    PRIMARY KEY (company_id, line_no)
);

-- A removed file is only marked, like the compliance files (V50).
CREATE TABLE company_financial_files (
    company_financial_file_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id                BIGINT      NOT NULL REFERENCES companies,
    kind                      VARCHAR(30) NOT NULL CHECK (kind IN ('FINANCIAL_STATEMENT', 'CREDIT_REPORT')),
    document_id               BIGINT      NOT NULL REFERENCES documents,
    created_by_user_id        BIGINT      NOT NULL REFERENCES users,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    removed_at                TIMESTAMPTZ,
    removed_by_user_id        BIGINT      REFERENCES users,
    CONSTRAINT ck_financial_files_removed CHECK ((removed_at IS NULL) = (removed_by_user_id IS NULL))
);
CREATE INDEX ix_company_financial_files_company ON company_financial_files (company_id) WHERE removed_at IS NULL;

-- Everybody who ever entered financial information of a company. Management may step in when the registrant is gone;
-- whoever did does not decide on that company (approval separate from edit, SRS §8.1 / §11.3).
CREATE TABLE company_financial_editors (
    company_id BIGINT NOT NULL REFERENCES companies,
    user_id    BIGINT NOT NULL REFERENCES users,
    PRIMARY KEY (company_id, user_id)
);

COMMENT ON TABLE company_financials IS 'ERGO Management and the registrant only (confirmation C1)';
COMMENT ON TABLE company_turnover IS 'ERGO Management and the registrant only (confirmation C1)';
COMMENT ON TABLE company_main_customers IS 'ERGO Management and the registrant only (confirmation C1)';
COMMENT ON TABLE company_financial_files IS 'ERGO Management and the registrant only (confirmation C1)';
