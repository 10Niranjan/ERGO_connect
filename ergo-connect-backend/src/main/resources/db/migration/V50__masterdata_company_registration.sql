-- Registration slice 3 (client follow-up answers 2026-12-01, items 22-40; decision D3; ARCHITECTURE.md §8): the Process,
-- Quality and Compliance tabs. ERGO-internal: never joined into a customer or supplier DTO (client question 9).
-- Nothing here is required by the database: companies already in the system stay active and are completed over time;
-- CompanyService enforces the required items at send-for-approval and at approval.

-- The client's eight certificates; ERGO Admin maintains the list with the other master data (question 24).
CREATE TABLE certificate_types (
    certificate_type_id   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    certificate_type_code VARCHAR(30)  NOT NULL UNIQUE,
    certificate_type_name VARCHAR(200) NOT NULL,
    active                BOOLEAN      NOT NULL DEFAULT true
);
INSERT INTO certificate_types (certificate_type_code, certificate_type_name) VALUES
    ('ISO9001', 'ISO 9001'),
    ('IATF16949', 'IATF 16949'),
    ('ISO14001', 'ISO 14001'),
    ('ISO45001', 'ISO 45001'),
    ('ISO13485', 'ISO 13485'),
    ('AS9100', 'AS9100'),
    ('NADCAP', 'NADCAP'),
    ('ISO50001', 'ISO 50001');

-- The single-value items. no_* is the explicit "none / not available" answer (decision D3).
CREATE TABLE company_registration (
    company_id           BIGINT PRIMARY KEY REFERENCES companies,
    shifts_per_day       SMALLINT CHECK (shifts_per_day BETWEEN 1 AND 4),
    spare_capacity       VARCHAR(200),
    part_size_range      VARCHAR(200),
    part_weight_range    VARCHAR(200),
    no_subcontracting    BOOLEAN NOT NULL DEFAULT false,
    products_bought      VARCHAR(1000),
    yearly_volume        VARCHAR(200),
    no_certificates      BOOLEAN NOT NULL DEFAULT false,
    inspection_equipment VARCHAR(2000),
    ppap_levels          VARCHAR(9) CHECK (ppap_levels ~ '^[1-5](,[1-5])*$'), -- "1,3"
    no_ppap              BOOLEAN NOT NULL DEFAULT false,
    rejection_ppm        INTEGER CHECK (rejection_ppm BETWEEN 0 AND 1000000),
    on_time_percent      NUMERIC(5, 2) CHECK (on_time_percent BETWEEN 0 AND 100),
    no_quality_figures   BOOLEAN NOT NULL DEFAULT false,
    msme                 BOOLEAN,
    msme_number          VARCHAR(50),
    iec_code             VARCHAR(50)
);

-- A process the supplier does itself, or one it gives to other companies. The same process may be both.
CREATE TABLE company_processes (
    company_id    BIGINT  NOT NULL REFERENCES companies,
    process_id    BIGINT  NOT NULL REFERENCES processes,
    subcontracted BOOLEAN NOT NULL,
    PRIMARY KEY (company_id, process_id, subcontracted)
);

CREATE TABLE company_materials (
    company_id  BIGINT NOT NULL REFERENCES companies,
    material_id BIGINT NOT NULL REFERENCES materials,
    PRIMARY KEY (company_id, material_id)
);

CREATE TABLE company_coatings (
    company_id BIGINT  NOT NULL REFERENCES companies,
    coating_id BIGINT  NOT NULL REFERENCES coatings,
    outsourced BOOLEAN NOT NULL,
    PRIMARY KEY (company_id, coating_id)
);

CREATE TABLE company_factories (
    company_id   BIGINT       NOT NULL REFERENCES companies,
    line_no      INTEGER      NOT NULL,
    factory_name VARCHAR(200),
    address      VARCHAR(500) NOT NULL,
    city         VARCHAR(100) NOT NULL,
    country      VARCHAR(100) NOT NULL,
    PRIMARY KEY (company_id, line_no)
);

CREATE TABLE company_machines (
    company_id BIGINT       NOT NULL REFERENCES companies,
    line_no    INTEGER      NOT NULL,
    machine    VARCHAR(200) NOT NULL,
    make       VARCHAR(200),
    capacity   VARCHAR(200),
    quantity   INTEGER      NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (company_id, line_no)
);

-- Certificates and compliance files. A removed one is only marked: compliance records are kept with who removed them.
CREATE TABLE company_files (
    company_file_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id           BIGINT      NOT NULL REFERENCES companies,
    kind                 VARCHAR(30) NOT NULL CHECK (kind IN ('CERTIFICATE', 'MACHINE_LIST', 'QUALITY_MANUAL',
                                     'REGISTRATION_CERTIFICATE', 'NDA', 'ENVIRONMENTAL_DECLARATION', 'CODE_OF_CONDUCT')),
    certificate_type_id  BIGINT REFERENCES certificate_types,
    certificate_no       VARCHAR(100),
    issued_by            VARCHAR(200),
    valid_until          DATE,
    signed_on            DATE,
    document_id          BIGINT      NOT NULL REFERENCES documents,
    created_by_user_id   BIGINT      NOT NULL REFERENCES users,
    acting_admin_user_id BIGINT      REFERENCES users,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    removed_at           TIMESTAMPTZ,
    removed_by_user_id   BIGINT      REFERENCES users,
    CONSTRAINT ck_company_files_shape CHECK (
        (kind = 'CERTIFICATE' AND certificate_type_id IS NOT NULL AND certificate_no IS NOT NULL AND issued_by IS NOT NULL
            AND valid_until IS NOT NULL AND signed_on IS NULL)
        OR (kind <> 'CERTIFICATE' AND certificate_type_id IS NULL AND certificate_no IS NULL AND issued_by IS NULL
            AND valid_until IS NULL AND (kind = 'NDA') = (signed_on IS NOT NULL))),
    CONSTRAINT ck_company_files_removed CHECK ((removed_at IS NULL) = (removed_by_user_id IS NULL))
);
CREATE INDEX ix_company_files_company ON company_files (company_id, kind) WHERE removed_at IS NULL;

COMMENT ON TABLE company_registration IS 'ERGO-internal: never joined into a customer or supplier DTO (client question 9)';
COMMENT ON TABLE company_files IS 'ERGO-internal: never joined into a customer or supplier DTO (client question 9)';
