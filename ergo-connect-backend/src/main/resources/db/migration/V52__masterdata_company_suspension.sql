-- Registration slice 5, suspension (client question 18, decisions D7 and D8, ARCHITECTURE.md §8 2026-12-02): ERGO
-- Management suspends an approved company with a reason and lifts the suspension with one. Its users still sign in and
-- what is running goes on; nothing new starts with it. The reason is ERGO-internal and cleared when it is lifted; both
-- reasons stay in the audit trail with the status change.
ALTER TABLE companies DROP CONSTRAINT companies_status_check;
ALTER TABLE companies ADD CONSTRAINT companies_status_check
    CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'INFO_REQUESTED', 'ACTIVE', 'INACTIVE', 'REJECTED', 'SUSPENDED'));
ALTER TABLE companies ADD COLUMN suspension_reason VARCHAR(1000);
ALTER TABLE companies ADD CONSTRAINT ck_companies_suspension_reason
    CHECK ((status = 'SUSPENDED') = (suspension_reason IS NOT NULL));
