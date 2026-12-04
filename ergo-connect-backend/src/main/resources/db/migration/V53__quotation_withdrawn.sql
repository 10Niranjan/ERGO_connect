-- Registration slice 6 (client question 18, decisions D5 and D6, ARCHITECTURE.md §8 2026-12-03): a suspension stops the
-- quotation that waits for the customer's answer. It is WITHDRAWN: no longer open, so ERGO can issue a revised one, and
-- nobody answers it any more. The existing guard trigger already lets only the response status of an open quotation
-- change, so it needs no change here.
ALTER TABLE customer_quote_submissions DROP CONSTRAINT customer_quote_submissions_response_status_check;
ALTER TABLE customer_quote_submissions ADD CONSTRAINT customer_quote_submissions_response_status_check
    CHECK (response_status IN ('WAITING', 'ON_HOLD', 'APPROVED', 'REVISION_REQUESTED', 'DECLINED', 'WITHDRAWN'));
