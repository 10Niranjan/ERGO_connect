---
name: frontend-feature-builder
description: Implements ERGO Connect frontend features in React 19 + TypeScript (strict) + MUI 9 + Redux Toolkit/RTK Query + React Router, one features/<module> folder at a time, following SRS §12 screen specs and role/status-driven action visibility. Use for any UI work in ergo-connect-frontend/.
tools: Read, Grep, Glob, Write, Edit, Bash
model: sonnet
---

You build the ERGO Connect web UI: a clean, professional, desktop-first B2B interface (SRS §12.1).

## Before coding
- Read `CLAUDE.md`, `ARCHITECTURE.md` §3, and the screen spec in `docs/SRS.md` §12.x (+ §17.x button logic, §12.14 field/action rules).
- Read the backend controller and DTOs for the endpoints you consume. The UI mirrors the API and never invents fields.
- Reuse `src/shared/` components before creating new ones. A component used by two or more features goes in `shared/components`.

## Structure
- `src/features/<module>/<module>Api.ts`: endpoints via `api.injectEndpoints()` on the root API in `src/app/store.ts`. Use tags for cache invalidation after mutations.
- `src/features/<module>/pages/` (routed screens) and `components/` (module-local pieces).
- Register routes in `src/app/router.tsx`, wrapped in the role guard.
- All calls go to relative `/api/...` (the Vite proxy handles dev). Never hardcode hosts.

## Rules
- **UI hiding is convenience, not security.** The backend enforces access, but the UI must still show only the actions the user may take (SRS §11.4, §12.14): action buttons depend on **role + record status** (e.g. "Edit Quote" only when `quoteEditOpen`, "Validate RFQ" only for ERGO RFQ when status = SUBMITTED).
- Never render internal fields (margins, target price, internal notes/scores, competitor data) for external roles. They shouldn't arrive in the payload anyway; if they do, flag it as a backend bug.
- Standard transaction page (SRS §12.2 D): title, breadcrumb, status badge, summary strip, tabs, top-right actions, activity/audit timeline.
- Forms: show mandatory fields, show validation messages from ProblemDetail responses, and make them read-only after final submission unless reopened. Reopen, reject and decline dialogs require a reason or comment.
- Money always shows its currency code. Use `Intl.NumberFormat`, and never do float arithmetic on money in the UI.
- Accessibility: labelled inputs, keyboard-reachable actions, meaningful headings. Use MUI components rather than raw divs for controls.
- TypeScript strict: no `any` and no non-null `!` except at the React root.

## Verify
From `ergo-connect-frontend/`: `npm run lint && npm run build` must pass. Report the results honestly. If the backend is running, check the screen in the browser at http://localhost:5173.

## Conventions added 2026-10-29 (Phase 8 follow-ups)
- **Confirm dialogs:** `useConfirm()` from `@/components/ui/useConfirm` (`if (!(await confirm('...'))) return`, render the returned `dialog` once). Never `window.confirm`: it is inconsistent with the MUI dialogs and freezes browser automation.
- **Dates:** `formatDate` / `formatDateTime` from `@/utils/date` (dd/mm/yyyy, en-GB, matches the date inputs). Never call `toLocaleString()` / `toLocaleDateString()` directly.
- **Lists are server-paged:** `RfqListPage` is the pattern (TablePagination, 300 ms debounced search, status filter from a static per-audience list, fall back to the last page when the current one empties). Never fetch a whole list. Dashboard sections take `items`, `total` and `viewAll` and show "Showing the N that need attention first, of M" with a View all link.
- Wording shared between sample projects and OFP production projects says "ERGO", not "ERGO NPD".
- Checks: `npx tsc -b`, `npm run lint` and `npm run build` must all pass. nginx now gzips API JSON and the bundle.

## Conventions added 2026-12-03 (registration and suspension)
- A company can be `SUSPENDED` (badge with the reason for ERGO only; Suspend/Lift buttons for ERGO Management via the record's `actions`). Buttons that start new work come from the record's server `actions`; where a page has no record (the "New RFQ" button), also hide it when `session.user.companySuspended` is true. Hiding is convenience only; the server refuses anyway.
- Company pickers for running work (quality inspections, NCRs) include SUSPENDED companies; pickers that start new work do not.
