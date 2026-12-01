-- Registration slice 2 (client follow-up answers 2026-12-01, items 1-13; decision D2; ARCHITECTURE.md §8).
-- General tab: business type and the optional details. Main contact: the job title it was missing. Every column is
-- nullable: companies already in the system stay active and are completed over time (client question 19).
ALTER TABLE companies
    ADD COLUMN business_type VARCHAR(30)
        CHECK (business_type IN ('MANUFACTURER', 'TRADER_DISTRIBUTOR', 'OEM', 'SERVICE_PROVIDER')),
    ADD COLUMN short_name VARCHAR(100),
    ADD COLUMN year_established INTEGER CHECK (year_established BETWEEN 1800 AND 2100),
    ADD COLUMN employee_count INTEGER CHECK (employee_count > 0),
    ADD COLUMN industries VARCHAR(500),
    ADD COLUMN primary_contact_job_title VARCHAR(100);

-- Contacts besides the main one (item 13), who stays on the companies row.
CREATE TABLE company_contacts (
    contact_id   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id   BIGINT       NOT NULL REFERENCES companies,
    contact_name VARCHAR(200) NOT NULL,
    job_title    VARCHAR(100),
    email        VARCHAR(254) NOT NULL,
    phone        VARCHAR(30),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_company_contacts_company UNIQUE (company_id, contact_id)
);

-- Who is responsible for which role: exactly one person per company and role (the client's note, decision D2); one
-- person may hold several. contact_id NULL means the main contact. The two-column foreign key means a role can only
-- point at a contact of the same company.
CREATE TABLE company_contact_roles (
    contact_role_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id      BIGINT      NOT NULL REFERENCES companies,
    contact_role    VARCHAR(20) NOT NULL
        CHECK (contact_role IN ('COMMERCIAL', 'QUALITY', 'ACCOUNTS', 'LOGISTICS', 'MANAGEMENT')),
    contact_id      BIGINT,
    CONSTRAINT uq_company_contact_roles UNIQUE (company_id, contact_role),
    CONSTRAINT fk_contact_roles_contact FOREIGN KEY (company_id, contact_id)
        REFERENCES company_contacts (company_id, contact_id)
);
