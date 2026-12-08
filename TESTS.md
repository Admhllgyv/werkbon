# Release acceptance and evidence

Baseline: https://github.com/Admhllgyv/werkbon/actions/runs/48001409539 — five jobs success, commit a594ee4f245fa7b11591d6728430556b0f819df0. This is evidence of automated tests and packaging only. Prior run 48000056240: 208 Android tests passed; not the latest count.

| Gate | State at handoff | Evidence / next action |
|---|---|---|
| Android compile/unit/render | CI PASS | Latest build job succeeded; rerun for changed source. |
| Hostinger Node/MySQL | CI PASS | API, restore, reminders/OCR, format checks. |
| Team service | CI PASS | Existing service and OCR tests. |
| Portal geometry/browser | CI PASS | Playwright layout, controls, permissions and screenshots. |
| Matched package | CI PASS | Same-commit tested bundle and provenance. |
| APK exact final HTML comparison | OPEN | Prior comparison and fixes recorded; fresh final render review, all screens. |
| Portal exact final HTML comparison | OPEN | Private final reference and actual latest screenshots. |
| Physical phone upgrade / backup | OPEN | Existing install not removed, signing match, backup/restore verified, old records and PDFs preserved. |
| Staged server upgrade/sync | OPEN | Separate test DB, schema 20, authentication, scopes, import retries, correction requests, signatures, restore pause. |
| Real payroll / project history | OPEN | Owner compares actual counts, dated terms, zero/disabled terms, contribution and project/day detail. |
| Billit | OPEN | Real sandbox/reconciliation, live GET only until explicit authorized creation and delivery. |
| Bestelling mail | OPEN | Authorized mailbox/read-only PDF, ambiguous matching, no duplicate, controlled notifications. |
| WhatsApp | OPEN | Verified pilot, consent/template, webhook, retry/cron and delivery, opt-out. |
| Timewax | BLOCKED | No verified continuous authorized source; Google adapter unproven, no API request. |
| Production rollout | NOT AUTHORIZED | Backup and rollback, all gates, separate user approval. |

Run existing GitHub Actions .github/workflows/build.yml; Android gradle testDebugUnitTest assembleDebug --no-daemon; Node team-node npm ci, npm run build, npm run check, npm test with isolated DB; portal-layout Playwright script; team-service existing checks. Use CI for missing local dependencies and report inability instead of skipping. Keep source/CI/artifact SHA aligned, inspect actual logs and rendered screenshots. Add meaningful regression tests for each fix. No destructive tests against real data, no production secrets, no synthetic success claims. Update checkpoint with exact workflow ID and commit.

## Additional document acceptance gate
Industrial PDF implementation and automated CI: existing source and green runs verified. Exact approved-reference visual parity of the final generated PDF files and physical-device PDF generation/sharing: OPEN. Apply PDF_ACCEPTANCE.md including receipt appendices, missing/partial signatures, pagination, preservation of stored originals and customer-specific workflow. Billit invoice template unchanged. Never use private reference data in public test fixtures.

## Release blocker #4 — OPEN, must pass before test-candidate handover
Verify actual Werkbon create/edit/delete of ordinary local records without portal input, and directly edit/delete approved/imported non-invoiced records via the existing manager screen. Check restart persistence, mixed imported/local data, disconnect/reconnect, revision conflicts, signatures, invoices, and no duplicate import. Check analogous receipt correction. Maintain genuine protections and provide clear recovery. Report evidence by exact source and test. Then produce one matched APK/server artifact, backup/rollback and device pilot checklist. Prior green CI does not close this gate.
