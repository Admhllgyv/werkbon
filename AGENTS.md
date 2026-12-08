# ADM Technics — persistent agent instructions

## Start here, every task
Read CODEX_HANDOFF.md, REQUIREMENTS.md, DESIGN.md and TESTS.md; then read the latest relevant entries in PROJECT_STATE.md and docs/ADM_QUALITY_GATE.md. Check current branch HEAD and CI, not a stale chat summary. Work from this branch or a focused child branch. Do not restart or redesign the application. The last known successful source baseline is a594ee4f245fa7b11591d6728430556b0f819df0; later commits may supersede it.

## Latest owner review — mandatory
Read OWNER_ACCEPTANCE_2026-12-08.md first. This is the latest device feedback and takes precedence over conflicting older formulas, picker designs, PDF fields, staff management workflows and delivery priorities. Preserve approved screens; fix every reported core defect and report each as verified, failed or blocked. Do not ask the owner to repeat the list. Never publish real staff names, salaries or credentials. Do not claim a green CI result is a working installed app.

## Immediate delivery instruction (overrides older task order)
Read the current release-priority section at the top of CODEX_HANDOFF.md and open issue #4 first. APK is the independent primary management system. Fix the confirmed direct Werkbon edit/delete blocker before optional feature development. Finish a small, tested matched candidate and hand it over for device testing. Avoid repeated general audits, redundant builds and CI polling; record pending CI links and return control to the owner. Never skip failing checks or claim production readiness without evidence.

## Work rules
- Native Android Kotlin/Compose and existing Node/MySQL portal are the production implementations. HTML is an approved design fixture, not a replacement backend. Keep the existing app ID, signing compatibility and data.
- Prefer small, working commits; after each coherent change record the exact commit/test evidence, known limitations, and next task in CODEX_HANDOFF.md or PROJECT_STATE.md. Push through the authorized Git workflow or prepare a reviewable PR. Do not rely on an uncommitted workspace surviving a new task. Never claim a push succeeded without evidence.
- Fix actual defects, add meaningful regression tests, preserve assertions, no mocked success or demo values in production. Do not spend repeated tasks re-auditing the entire tree: use the acceptance matrix, tackle the next missing gate, and record results.
- Visual accuracy: match the approved APK and portal references; consistent heights, alignment, typography, scroll, spacing, navigation and brand. No new design unless explicitly requested.
- Treat fixtures and production differently. Never put customer/employee personal data, wage values, tokens, cookies, passwords, private backups, signing keys or actual provider credentials in this public repository, CI logs or test fixtures. Private original references are supplied separately; see DESIGN.md. Do not upload them to a public repo. Use synthetic fixtures.
- Do not deploy to production, migrate the live DB, uninstall the existing APK, send real invoices or messages, change external accounts or request Timewax API credentials without explicit authorization. Read-only provider access must be authorized. Preserve backups and immutable history.
- User-facing status reports in Turkish: short, factual, what changed, what passed, what remains, evidence links. Never call CI-only results live verification.
- Acceptance: matching APK/server package from same commit, all 5 CI jobs passed, visual review of actual screenshots, physical phone upgrade/data acceptance, authorized integration pilots, backup/rollback plan. See TESTS.md. If blocked by access or a real device, state the precise blocker, continue independent work and request only the necessary step.

## Approved document outputs — mandatory
Read PDF_ACCEPTANCE.md before touching Werkbon, Proforma, invoice or document-generation code. The private original PDF references are part of the design contract, not optional illustrations. Preserve the existing Billit invoice format. Do not copy fixture names, amounts, receipts or contact details into public source, logs or releases.
