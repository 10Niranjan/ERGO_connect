# Registration tabs and company suspension: build plan

Date: 2026-12-01. Status (2026-12-04): **approved; slice 0 done except the production database (release blocker); slices 1-5 committed and pushed (f60a479, 3accc56, 8fee870, 78e0f4d, 2956744); option A (1064d9f) and the "Login as" a Manager alert (934a845) committed and pushed; slice 6 (suspension effects, V53) committed and pushed, browser check passed; full verify 971 tests, 0 failures, 1 skip. Slice 7 preparation done and pushed: seed data (suspended Deccan, named contacts, supplier audit reports), process-flow document and client guide with their PDFs, browser walk as each role (19 accounts, clean), verify 971/0/1, lint 0 errors / 27 warnings, build passes. Left in slice 7: the release itself, only on the user's explicit go and after the production database is fixed. Nothing released to production.**
Baseline before any code (commit 223c4e9): backend 861 tests, 0 failures, 1 deliberate skip; frontend lint 0 errors / 27 warnings; build passes.
Source: the client's filled "Registration Information Lists and Follow-up Questions" PDF (40 fields, 18a-f, C1-C4), plus the 19 November answers.
The client is not to be asked anything more, so every gap is decided here (section 2).

## 1. What the client decided

**Required before a company can be sent for approval** (all other fields optional, none removed):

| Tab | Required items | Applies to |
|---|---|---|
| General | legal name, business type, country, registered address, registration/tax number, RFQ prefix | both (prefix: customers) |
| Contacts | main contact (name, job title, email, phone); a responsible person per contact role | both |
| Financial | main customers and turnover share; product liability insurance | suppliers |
| Process | processes, materials, factory addresses, machines, capacity, subcontracted processes | suppliers |
| Quality | certificates | both |
| Quality | PPAP capability, quality figures | suppliers |
| Compliance | signed NDA | both |

Certificate types offered: ISO 9001, IATF 16949, ISO 14001, ISO 45001, ISO 13485, AS9100, NADCAP, ISO 50001.

**Suspension:** running RFQs are cancelled (18a). Only the suspended supplier stops (18b). All of a customer's open RFQs stop, including quotations awaiting its decision (18c). Running orders continue (18d). Its users can still sign in (18e). Management lifts it with a reason (18f).

**Confirmations:** financial data for Management and the registrant only (C1). **Renumber all existing companies** (C2). Companies may correct their own basic details (C3). "More information" goes back to the registrant (C4, already built).

## 2. Gaps, and how each is decided

| # | Gap | Decision | Reason |
|---|---|---|---|
| D1 | 18a says cancelled, 18f says on-hold RFQs resume | Cancelled stays cancelled. Lifting only allows new work. | 18f's wording belongs to the "on hold" option they did not pick. |
| D2 | "Further contacts" required, one person may hold several roles | Each of the 5 roles (commercial, quality, accounts, logistics, management) names exactly one person: the main contact or another. | Matches their note: "identify who is responsible for which role". |
| D3 | Required questions where "none" is a true answer | Subcontracting, certificates, PPAP, quality figures and insurance accept an explicit "none / not available". A blank is still missing. | Required means answered; it must not block an honest company. |
| D4 | RFQ prefix required, "number should be automatic" | Prefill the prefix from the name at creation (editable). RFQ numbers are already automatic. | Satisfies both with almost no work. |
| D5 | Supplier suspended while its price is in a quotation the customer has not answered | The quotation is withdrawn. Other suppliers' lines return to "selected" so ERGO can reissue. The customer is told a revised quotation will follow, never why. | 18b: its quotes cannot be selected. |
| D6 | Customer suspended, RFQ with some parts already approved | Not cancelled: it ends as approved, and only the undecided parts close. All other open RFQs are cancelled. | Cancelling would break the approved parts' order path, and orders continue (18d). |
| D7 | What counts as "new" while suspended | New or cloned or submitted RFQ, sending parts, new quotation, new Sample PO, new production PO, new manual order, new user. | "No new RFQs or orders can start." |
| D8 | What counts as "running" | Existing POs, project creation from an existing PO, NPD, OFP, shipments, inspections, NCR/CAPA, deviations, documents, comments. | 18d. |
| D9 | Existing companies and the new required fields | They stay active. The list is enforced on send-for-approval **and** approval. | Earlier answer Q19. |
| D10 | Who fills financial data for existing companies (no registrant) | ERGO Management, only for those companies (they never pass approval again, so no self-approval). | C1. |

D1, D5 and D6 change business behaviour, so tell the client about them in the release note (a statement, not a question).

## 3. Things in today's code that would go wrong if not handled

1. **Sign-in refuses anything but ACTIVE** (`AuthService`, several places; also password reset). A new SUSPENDED status must be allowed to sign in (18e).
2. **`CompanyRef.active()` is used for both new and running work.** OFP, inspections and NCRs check it, so suspension would block running orders. Split it into "open for new business" (ACTIVE) and "operating" (ACTIVE or SUSPENDED), and review every caller.
3. **A customer creating its own RFQ is not checked at all** (`RfqService.customerFor`); only ERGO-created ones are.
4. **Financial values go into the audit trail.** Corrected 2026-12-01: no screen or endpoint shows company audit history today (only RFQ, NPD, PO, order, quality and permission history exist), so nothing leaks now. Any company history view added later must hide financial entries from everyone C1 excludes.
5. **The existing cancel action stops at "sent to suppliers"** and cannot do 18c. Suspension needs its own system transition in the RFQ workflow service.
6. **Suspend racing a new RFQ or distribution:** one shared guard locks the company row, so one of the two always loses cleanly.
7. **Renumbering can collide** with numbers V46 already issued, and cannot be undone.
8. **Suppliers must never learn the customer or the reason**, and the reverse. Suspension reasons are ERGO-only.

## 4. Build order

Each slice is: migration, backend with tests, frontend, security review.

### Slice 0: preconditions
- Production database back up and a fresh backup taken (separate outage item).
- Log section 1 and D1-D10 in `ARCHITECTURE.md` §8.

### Slice 1: RFQ prefix and renumbering (small)
- Prefill the prefix on create; add it to the customer's missing list.
- Migration: every non-ERGO company not already `CUS-`/`SUP-` gets the next free number (including inactive ones); one audit row per change, old to new.
- **Done when:** a test over mixed old and new codes shows no duplicates; RFQ numbers are unchanged; seed scripts still run.
- Also needed (found while building): the dev seeder and demo seed script looked companies up by code and would have failed after renumbering.
- Left for slice 2: approval does not yet check the missing list (security review, low).

### Slice 2: General and Contacts
- Business type, short name, year, employees, industries; job title for the main contact.
- Extra contacts, plus one role table keyed (company, role), so the database allows only one responsible person per role.
- Company users may edit these (C3) but cannot blank a required field.
- **Done when:** send and approve both refuse each missing item by name; a role cannot have two people.
- Also built: a company page with these tabs (Management had no way to see what it approves).
- Decided while building: "registered address" means street, city, state **and** postal code; a country without states or postal codes enters "-".
- For slice 3 onwards: the older companies in the system show a long "Still needed" list until completed (D9).

### Slice 3: Process, Quality, Compliance
- Links to the existing process, material and coating lists; factory addresses; machines (rows or an uploaded list); capacity; subcontracting.
- Certificates (type, number, issuer, valid until, file; red when expired). Certificate types become a master list seeded with the 8.
- Inspection equipment, PPAP levels, PPM and on-time %, quality manual.
- Registration certificates, MSME, IEC, NDA with date, environmental declarations, code of conduct.
- Files go through the documents module, kept out of the document Library (as audit reports are).
- Visibility: ERGO only, Quality for suppliers only. Edited by whoever may edit the company; locked while pending.
- **Done when:** a customer or supplier gets 404 or no field on every new endpoint, including file download by id.

### Slice 4: Financial
- Separate table, DTO and endpoint. Turnover (3 years, with currency), statements, credit report, payment terms, credit limit and period (customers), business model (customers), main customers and insurance (suppliers). No bank details.
- Access: Management and the registrant (new column, empty for existing companies). No company history view is added (section 3, item 4).
- **Done when:** a test per role shows only those two see data, including through file download and "Login as".

### Slice 5: Suspension core
- SUSPENDED status; Suspend and Lift for ERGO Management only, reason required, audited, refused in "Login as" like other decisions.
- Sign-in allowed; the "new" list (D7) blocked through one guard; the "running" list (D8) still works.
- **Done when:** a table-driven test covers every D7 action (refused) and D8 action (allowed), for a customer and a supplier.

### Slice 6: Suspension effects on RFQs and quotations
- Master data publishes a "company suspended" event; RFQ and quotation handle it in the same transaction (module boundaries kept). As built: a `SuspensionEffects` interface instead of an event, so the confirm screen can show the counts first (ARCHITECTURE.md §8, 2026-12-03).
- Refused outright if the RFQ or Quotation module is read-only or hidden.
- Customer: 18c and D6. Supplier: its undecided quotes are taken back (existing recall), plus D5. Approved parts are untouched.
- New "withdrawn" state for a customer quotation.
- Notify the ERGO people on those records on suspend and lift.
- Screen: before confirming, show how many RFQs will be cancelled and quotations withdrawn, and that it cannot be undone.
- **Done when:** a test per RFQ status and per supplier quote status; any failure rolls back everything; lifting restores nothing but allows new work.

### Slice 7: close out and release
- Update seed data, the process-flow document and the client guide. **Done 2026-12-04.**
- Full verify, frontend lint and build, browser walk as each role. **Done 2026-12-04.**
- Release only on your explicit go: back up, deploy, click through production.
- **After releasing:** tell ERGO users to reload the app. A tab still running the old screens would save a company without the new fields and clear them.
- **Before releasing V48:** list the production company codes (a supplier holding a `CUS-` shaped code would free it for reuse). V48 cannot be undone: rolling back means restoring the database backup, on the demo as well as production.

## 5. The check-and-fix loop

Applied to every change and every bug, one at a time:

1. Write or find the test that fails because of it, and see it fail.
2. Make the smallest fix at the root (check all callers).
3. Rerun that test at once. Still failing: fix and rerun. Do not start anything else.
4. Run the module's tests. Anything newly broken goes back to step 2.
5. Only then move to the next item.
6. If three different attempts fail, stop and report it. Never skip, disable or weaken a test.

At the end of each slice: security review, fix each finding through steps 1-4, review the fixes, then `./mvnw verify`, `npm run lint`, `npm run build` and a browser check. A slice with anything red is not finished. Commit and push only when you say so.

## 6. Not in this work
Scored audit checklist, yearly re-review, certificate reminders, suppliers answering findings, supplier suggestions by process, bank details.

## 7. Known limits
- A part a customer approved from a supplier suspended before the Sample PO was raised waits until the suspension is lifted, or ERGO starts a new RFQ.
- Cancelled RFQs do not come back; the customer can clone one after the suspension is lifted.
- The new required list makes registration much longer, mainly for suppliers. If it proves too heavy, items can move to optional without a data change.
