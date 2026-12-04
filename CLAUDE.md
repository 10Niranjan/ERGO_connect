# ERGO Connect — Claude Code standing context

> **START HERE (active work, 2026-12-04): `docs/REGISTRATION_AND_SUSPENSION_PLAN.md`** (client registration tabs + company suspension; decisions D1-D10 settled in the plan, never send the client more questions). Slices 0-6 are done, committed and pushed: automatic RFQ prefix (V48), General/Contacts (V49), Process/Quality/Compliance (V50), Financial (V51), suspension core (V52: SUSPENDED status, Management-only suspend/lift with reason, `Directory.requireOpenForNewWork` guards every start of new work, the session's `companySuspended` hides "New RFQ"), suspension effects (V53: a customer's open RFQs cancelled or ended as approved, a supplier's undecided quotes taken back, a quotation waiting for the customer WITHDRAWN, ERGO notified; `common.event.SuspensionEffects`, the dialog previews the counts via `GET /api/companies/{id}/suspension-impact`). Slice 7 preparation (seed, process-flow document, client guide, role walk, verify) is done and pushed; **next: the slice 7 release**, only on the user's explicit go and after the production database is fixed. The client flow alignment (`docs/FLOW_ALIGNMENT.md`, slices 1-6) is done and still overrides the older SRS where they differ.

> **DEPLOYMENT TARGET (2026-11-05): production is one Oracle Cloud VM, NOT Azure** (`deploy/docker-compose.oracle.yml`, runbook "Production on Oracle" in `deploy/README.md`, ARCHITECTURE.md §8 2026-11-05). Malware scanning is off by client decision. The Azure `infra/` + `deploy.yml` path below is kept but unused.

> **CURRENT STATE (2026-12-04), read before starting:** branch `sprint-5-demo` with slice 6 on top, pushed to both remotes (`origin` = varadyadav02, `mine` = 10Niranjan; push to both). Full `./mvnw verify` green: **971 tests, 0 failures, 1 skip** (needs ~4.5 GB free RAM; with less, Claude Code's low-memory guard stops the background run). Also done 2026-12-01..03: Management is alerted (in-app + email) when an ERGO Admin changes a Management account or uses "Login as" on a Manager (`ManagementAlerts`); decimals with absurd exponents are refused with 400 for every request (`common/config/JsonNumbersConfig`; before, 1E+2147483647 was stored silently as 0). **Production** (Oracle Micro VM + Neon) runs an older build (cd5137c) and was DOWN on the last check (30 Nov) because the Neon free quota ran out; the fix is still the user's choice. Nothing since cd5137c is released; V48 renumbers company codes and cannot be undone, so check the plan's release notes before deploying. Phase 8: 8a-8o and 8p fixes done; 8q (final sign-off) open.

Production B2B platform for ERGO: RFQ → Quotation → NPD → OFP → Quality → Delivery → Closure, shared by three org types (ERGO, Customers, Suppliers) and 18 roles. It handles financial, quality and compliance data. **Correctness and access control come before speed.**

## Sources of truth (read before building anything)

| What | Where | Owns |
|---|---|---|
| Structure, security, conventions | `ARCHITECTURE.md` (§8 = decisions log) | how we build |
| Business rules, fields, permissions, workflows | `docs/SRS.md` (converted from the .docx) | what we build |
| Permissions, module switches, dynamic sidebar (as built) | `docs/PERMISSIONS.md` | read before touching roles, access levels or the sidebar |
| Signed-off original | `ERGO CONNECT – SOFTWARE REQUIREMENTS DOCUMENT (V1).docx` | tie-breaker |

`docs/SRS.md` section map: §4–6 confirmed business rules · §8 access philosophy · §9 role definitions · **§10.x permission matrix per module** · §11 exceptions · §12 screens · §13 DB tables · **§14 workflow states** · §15 audit · §16 MVP scope · §17 page-level logic · §18 API. The appendix at the end is an older draft: use it for context only; it never overrides §1–21.

## Build order (do not skip ahead)

Phase 0 foundation ✅ → 1a access model (login, roles, company scope, audit) ✅ → 1b master data + customer/supplier management ✅ → 2 RFQ + Quotation (2a RFQ core ✅, 2b supplier float + quotes ✅, 2c comparison + customer decision ✅) → 3 NPD (3a ERGO-only conversion + workflow ✅, 3b supplier/customer participation ✅) → 4 OFP (4a order core + production tracking ✅, 4b supplier participation + packaging/dispatch ✅, 4c shipments + customer read access + closure ✅, 4d frontend ✅, 4e NPD handover ✅) → 5 Quality (5a inspections ✅, 5b NCR/CAPA ✅, 5c deviations ✅, 5d OFP/NPD quality-gate integration ✅, 5e quality dashboard — held until Phase 6 is done, see ARCHITECTURE.md §8 2026-10-02) → 6 Documents + Communication (6a documents backend ✅, 6b documents frontend ✅, 6c communication backend ✅, 6d communication frontend ✅, 6e notifications backend ✅, 6f notifications frontend ✅) → 7 Dashboards + audit refinement (7a audit trail backend ✅, 7b audit trail frontend ✅, 7c dashboard backend ✅, 7d dashboard frontend ✅, 7e permission mapping screen ✅) → **8 Hardening & Deployment**, split into 17 one-sitting chunks (ARCHITECTURE.md §8, 2026-10-07): 8a Dependency-Check CVE gate in CI ✅ → 8b secrets/config audit ✅ → 8c transport hardening (HSTS, cookie flags) ✅ → 8d Redis login rate limiter ✅ → 8d-bis change-password + upload rate limiting ✅ → 8e first-admin bootstrap outside dev ✅ → 8f forgot-password email ✅ → 8g optional 2FA ✅ → 8h real Azure Blob Storage ✅ → 8i upload virus/malware scanning ✅ → 8j Dockerfile + container build ✅ → 8k Azure infra provisioning (Bicep authored in `infra/`, not yet deployed) ✅ → 8l GitHub Actions deploy pipeline (`.github/workflows/deploy.yml`, manual, not yet run) ✅ → 8m Application Insights/Monitor wiring ✅ → 8n backup & recovery plan (runbook + local restore drill, authored, no Azure restore run yet) ✅ → 8o load testing (k6 scripts + local run done; staging run and the dashboard/list fix open, see docs/LOAD_TESTING.md) ✅ → 8p security/pen-test pass → 8q final SRS §21 readiness sign-off. Before starting a module, check that its prerequisites exist. For example, RFQ needs companies, users, roles, currencies and payment terms.

## Non-negotiables (every change)

- **Two-layer access control, enforced server-side.** Role check (SRS §10) + record scope (own company / assigned records, SRS §8.2). Hiding things in the UI is never the protection.
- **Never expose to external roles:** competitor quotes, target prices, ERGO margins (`*_hidden` fields), internal notes, internal ranking/scores. Enforce with separate DTOs per audience, not by nulling fields.
- **Approval rights are separate from edit rights** (SRS §8.1, §11.3).
- **Status changes go only through the module's workflow service** (SRS §14). Reopen, reject and send-back require a reason.
- **Every write is audited** (SRS §15) and critical records are versioned (§15.4). `audit_logs` is append-only (DB trigger).
- **RFQ → NPD is manual.** Approval only puts the RFQ in the "ready for conversion" queue.
- **Currency is tagged on every money row** (INR/USD/EUR/RMB).
- **Module switches bind everything** (`docs/PERMISSIONS.md` §9): a module at V refuses every change and at NV shows nothing, from any path - other modules' facades, comments, documents, notifications, scheduled jobs. Use `ModuleSwitch` (`requireWritable` before the first write, `readable` for reads); a new `<module>.api` method must be classified in `ModuleSwitchFacadeTests`.
- **No unbounded lists.** A work list returns a page (`items`, `total`, `page`, `size`) filtered and searched in the query, a dashboard section is capped with a true total (`RfqPage` / `AttentionOrder` are the patterns). Every work list is now paged: RFQs, supplier `/api/quotes`, OFP orders, NPD projects, Sample and production POs, NCRs, deviations and inspections (`SupplierPage`, `OrderPage`, `NpdPage` etc.; search across modules via `RfqApi.matchingItems`). Still unbounded: the `/mine` NPD list (small per company). The dashboard widgets read slim rows for everything in scope (the KPI counts need them) and `DashboardService` caps the response; the supplier quote widget now uses `QuoteService.dashboardRows` + `RfqApi.supplierItemRefs` instead of building full list rows (`docs/LOAD_TESTING.md`).
- **Every start of new work with a company passes `Directory.requireOpenForNewWork`** (a suspended company keeps running work but starts nothing new, plan D7/D8), and any button that starts new work follows the same check.
- **Every `BigDecimal` a client can send carries `@Digits`** sized to its column (`RequestNumbersAreBoundedTest` fails the build otherwise); absurd exponents are already refused globally by `JsonNumbersConfig`.
- Modules talk only via `<module>.api`. `ModuleBoundaryTest` fails the build otherwise.
- Record responses list the caller's allowed actions (see `CompanyDtos.CompanyAction`), computed by the same checks that enforce them. The UI renders only those buttons.
- Flyway migrations are immutable once committed. Add a new `V<n>__<module>_<change>.sql` instead.
- No secrets in the repo. Prod config reads env vars only.

## Commands

The backend needs **JDK 21**. If `JAVA_HOME` points to 17, prefix commands with `JAVA_HOME="C:/Program Files/Java/jdk-21.0.10"`.

```bash
# backend (from ergo-connect-backend/) — tests need Docker running (Testcontainers)
./mvnw verify                                             # all tests
docker compose -f docker/docker-compose.local.yml up -d   # local Postgres + Redis + ClamAV
./mvnw spring-boot:run                                    # http://localhost:8080 (swagger: /swagger-ui.html)
# dev profile seeds demo users, all with password ErgoDev#2026: admin@ergo.dev, management@ergo.dev,
# rfq@ergo.dev (2 roles), kam@ergo.dev (KAM for Acme only), buyer@acme.dev, buyer@bharat.dev,
# sales@precision.dev, sales@shakti.dev, plus sample materials, processes, coatings and payment terms

# frontend (from ergo-connect-frontend/)
npm run dev      # http://localhost:5173, proxies /api → :8080
npm run lint && npm run build
```

Ops and test tooling (all authored locally; none has run against Azure): `infra/staging.bicepparam` + `infra/main.bicep` (deploy; secrets from env vars), `infra/ops/restore-drill.sh` (restore drill, encrypted `DUMP_OUT`), `infra/ops/prune-orphan-blobs.sh` (after a DB restore), `loadtest/seed.js` + `loadtest/hot-paths.js` (k6, run from the pinned container, see `docs/LOAD_TESTING.md`), `docs/BACKUP_AND_RECOVERY.md` (runbook). Write one-off scripts with the Write tool, not shell heredocs (quoting breaks).

## Agents (`.claude/agents/`)

| Agent | Use it to |
|---|---|
| `srs-analyst` | extract the exact spec for a module/feature (fields, §10 permissions, §14 states, §15 audit, screens) and list ambiguities *before* coding |
| `db-migration-author` | write/review Flyway migrations for a module |
| `backend-module-builder` | implement a backend module slice (entity → repo → service/workflow → api → tests) |
| `frontend-feature-builder` | implement `features/<module>` (RTK Query, pages, role-aware UI) |
| `security-reviewer` | review any diff for access control, data leakage, audit and versioning gaps. **Run before every commit that touches a module.** |

Typical module loop: `srs-analyst` → `db-migration-author` → `backend-module-builder` → `frontend-feature-builder` → `security-reviewer` → `./mvnw verify` + `npm run build` green → commit to the current branch (`sprint-5-demo`) and push to `origin` and `mine` when the user asks.

## Working agreements

- Ask the user when the SRS is ambiguous or contradicts itself. Do not guess on permissions or business rules. Log answers in ARCHITECTURE.md §8.
- One phase/module per session, and finish with passing tests plus a commit.
- `ergo-connect-mvp/` is the old UI demo. Leave it untouched and never build on it.
