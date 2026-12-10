# Current checkpoint — 10 December 2026, bank receipt recognition

- RC8 checkpoint ad033b465cf4e94a2c4e00bc2f4e2c30b13e172f passed all five CI jobs [48489213168](https://github.com/Admhllgyv/werkbon/actions/runs/48489213168). Owner supplied bank screen comparisons. Pending layout uses BETALING DEBIT MASTERCARD; booked layout uses DEBITMASTERCARD-BETALING (optional wallet wording) and repeats the amount before EUR KAART in transaction details. Previous bank parser rejected the second wording and the repeated amount.
- Recognize both debit-card formats in Android, Node and Python; accept unsigned repeated detail only after the bank detail heading, with explicit booked debit purchase wording and a matching full EUR outflow amount. No broad relaxation for arbitrary numbers, missing sign, different amounts, incomplete cents, refund/incoming/transfer/foreign-currency evidence. Continue displaying the bank header date, don't infer transaction date from partial reference dates or auto-confirm a bank receipt. Added synthetic regression cases for both layouts, wrapped detail and rejection cases. No actual receipt, personal identifiers, account or card numbers copied into repository. No existing ledger edited. New CI result pending.
- Same-value pending and booked screenshots may describe one transaction; owner should review before saving both. No automatic duplicate deletion from amount alone.

# Current checkpoint — 10 December 2026, RC8 owner work mirror

- Local-authority checkpoint 402962bd passed all five CI jobs [48483727374](https://github.com/Admhllgyv/werkbon/actions/runs/48483727374). RC8 candidate code 37, schema 31 unchanged. Added versioned authenticated exact-source and independently scoped verified-account work mirrors. Old portal protocol is disabled on activation; source changes and cancellations audit preserved. Employee calendar/report reads reflected values. Missing account or project defers only the relevant projection; no local changes depend on portal response. No live deployment. New integration test covers exact-source adjustment/cancellation, authorization, idempotency, unrelated account and pending submissions. CI pending. Further local incoming review flow still needs work; do not claim all portal dependency removed.

# Current checkpoint — 10 December 2026, APK owner authority

- RC7 [48478698825](https://github.com/Admhllgyv/werkbon/actions/runs/48478698825) succeeded at 6a486630451b0dd5b50d487804ba4e10729af154. Owner phone evidence: a locally applied correction was held by missing portal worker mapping; second edit blocked and approved list stale. APK is sole work ledger; portal/WhatsApp submit information and mirror local result, never veto normal work CRUD or invoice eligibility.
- Introduced durable local work decision markers (backup included); write marker before changing exact local source. Presence in WeekStore, not portal ACK, determines the actual row. Imported work edit/delete no longer calls the remote correction protocol; repeated edits, offline/deleted sources, financial gate and old import replay have targeted regressions. On upgrade archive complete old correction journal and preserve current local result, not remote request. Never re-import an owner-decided source. Local invoice integrity and overlap checks retained. Ekip approved list displays actual local imported work independently of portal, removes stale duplicate remote rows. Old protocol kept for compatibility tests; no live data or deployment.
- Next: use a versioned authoritative partial portal snapshot so verified linked workers mirror independently; explicitly propagate deleted sources and changed hours, preserve employee-submission history. Current server has not changed yet; do not claim mirroring solved. Receipt-specific legacy correction protocol is separate and not modified in this work checkpoint.

# Current checkpoint — 9 December 2026, RC7 telephone owner review

- Second RC7 CI [48424522645](https://github.com/Admhllgyv/werkbon/actions/runs/48424522645): Android assembleDebug and unit-test Kotlin compilation succeeded; 297 tests executed, 296 passed, one failed. Portal layout, Node and team service passed. Bundle skipped as intended. Only failure: `workAndReceiptFormsUseRecentProjectsAndKeepTheDaysReceiptDefault` line 322 matched the same project in two UI nodes (day card and receipt picker). Added stable work/receipt picker tags and scoped assertions to these fields; menu options are matched by RadioButton role, actual vertical ordering is asserted for both menus, and the draft/no-ledger-write assertions remain. No test disabled, no application behavior or version/schema changed. New CI must verify all tests and artifact before offering RC7.

- First RC7 CI [48423647292](https://github.com/Admhllgyv/werkbon/actions/runs/48423647292): portal-layout, team-service and hostinger-node passed; Android production Kotlin compilation reached unit-test compilation, which failed on `WorkerPayTest.kt:37` because the synthetic Customer lacked required `btw`. Matched bundle skipped. Corrected the synthetic fixture with `btw=""`; no production code or assertions changed. New push CI required; no RC7 artifact or successful unit-test result claimed yet.

- Owner requested core fixes before sleeping, no new optional integrations. APK candidate version 2.5.1-rc7 / code 36; schema 31 and reader 0.6.0 unchanged. RC6 source 72679716 remains last fully verified old package until new CI succeeds. Same package ID and signing config. No live deployment, device install, real data change or external service call.
- Werkbon keeps the week picker and weekly total. Replaces ambiguous inner/outer 24h hour hit-testing with an explicit half-day analog dial (00–11 / 12–23), labelled hour choices, five-minute dial with exact minute +/- adjustment. A first-open 15:45 -> 17:45 UI regression and other clock tests cover saved values; no actual physical device proof yet.
- Recent project order from 9b5c46b retained in work and receipts. Daily receipt controls are collapsed under a daily receipt button; a weekly intake/list shows date, project, amount and photo. New clear OCR values autofill untouched drafts only; save remains explicit, weekly date required, exact date routes to correct ISO week/day. Existing daily receipts retain allocation unless explicitly moved; weekly edited dates route to the selected date. Original and destination invoice guards, exact record ID, and imported receipt journal/photo protection remain. Test cross-week routing, draft non-persistence and OCR ambiguity.
- Summary current selector and active employee/pay cards use the settings roster. Historical work remains in company totals and project history. Removed duplicate work-record button; project row opens its own details. Weekly/monthly and Team use the existing periodFinance fixed salary value for the owner, not a zero hourly rate; office pay excluded. No second salary deduction, no private rates or hardcoded identities. The same period fixed amount may include qualifying company workdays when the owner has no recorded hours that day.
- Team tile renamed Onaylı, counts approved and imported. Exact already-local imported work/receipt records open the existing Werkbon manager editors directly, keeping revision/recovery/invoice checks; unmatched source records keep the prior review path. Official issued history cannot be blindly deleted. Test physical edit/cancel against separate portal and device backup; issue #4 remains open.
- Added/updated synthetic UI and unit regressions; full push CI must verify compilation and all five jobs before offering RC7. A new APK is not claimed to exist until the artifact is confirmed. Timewax staging flag remains unverified, further integration work frozen.

## Previous checkpoint — 9 December 2026, telephone continuation

- Read [ADM_SABAH_DEVIR_2026-12-10.md](ADM_SABAH_DEVIR_2026-12-10.md) and [OWNER_ACCEPTANCE_2026-12-08.md](OWNER_ACCEPTANCE_2026-12-08.md). Timewax feature work remains frozen. Last fully verified matched package remains RC6 / code 35 / schema 31, source 72679716d4b7eb671b4c97c25db7a3f6f05869f5, [five successful jobs](https://github.com/Admhllgyv/werkbon/actions/runs/48408414058). No production or staging settings changed; staging flag state remains unverified.
- Issue #4 remains open for physical acceptance. Current source already routes imported Save/Delete directly from Werkbon and has recoverable local-first handling of unavailable portal reads; ordinary local saves are independent of portal submissions. Existing regression tests exercise local Sunday CRUD and imported edit/cancel/retry. Do not duplicate those fixes or remove ledger safeguards; no installed-phone proof yet.
- Confirmed source defect: Werkbon and receipt project options used alphabetical ordering despite persisted ProjectActivity ranking. Both now share active recent-project ordering, refreshed from saved work/receipt changes, with legacy date fallback. Receipt defaults to a project actually worked on that day when possible; its options keep the shared ranking. Archived projects excluded from new choices; existing historical selection preserved. No ledger, schema, finance, signing, or integration changes.
- Added synthetic ranking/legacy-date and real Compose form regression tests. New source has not yet been compiled/tested in this phone session; check push CI before offering any build. The existing RC6 artifact remains distinct from this source change (version label not bumped). No device install requested. Next: verify CI, then confirm the installed APK build and safe issue #4 pilot; check first-open 17:45 clock behavior and remaining 8 December defects without reopening Timewax.

## Historical checkpoint — 8 December 2026

## RC3 — focused owner fixes

- Source changes: [verified account recovery](https://github.com/Admhllgyv/werkbon/commit/5dfe69a2bd057ff1e797a79cb34a061a2b24c284), [employee form and historical costs](https://github.com/Admhllgyv/werkbon/commit/210d6a173f9e70d4a7f2934a7fa6373273f2cbe5), [current staff and Timewax lists](https://github.com/Admhllgyv/werkbon/commit/c779fd80c77c9e0cd178d868755531db1dc212e4). Exact confirmed portal identity is persisted without repeated manual matching; unresolved conflicting legacy links still require deliberate recovery. New employee form saves phone and current pay and can create a login in the same workflow using the existing authenticated idempotent API. Local registration is independent of portal availability. No stored passwords. Removed the redundant general account creation and listing UI, keeping legacy single-account recovery. Current Timewax list filters exact active employee links and keeps historical work separate.
- Contribution uses the first already-applied owner term for legacy dates without earlier terms, excludes office-designated workers from contribution, and cancels speculative future terms when the manager saves current remuneration. Existing historical terms and original documents retained. No automatic live data cleanup or hardcoded private names/rates. Current-day pay entry and older actual pay history remain.
- Candidate version 2.5.1-rc3 / code 32 / unchanged schema 27. Added focused identity, roster, historical pay and employee phone UI tests; CI for the exact RC3 source has not yet been verified. No physical phone acceptance or production deployment. RC2 direct work edits/cancel, circular clock, hours-only PDF and draft actions retained. Live Timewax data source, authorized mailbox and provider tests, imported receipt reconciliation and actual private roster acceptance remain open. No claim that all owner-reported problems are solved.

## Owner review follow-up — 2.5.1-rc2

- **Werkbon / issue #4:** direct manager edit and cancellation retain the exact source identity. The APK writes a recoverable local request before contacting the portal, verifies the original row and binds the request to the server revision before preparing the correction. An unsent request can be discarded. The existing journal handles acknowledgement and retries. Local hours remain available. Comparable server-side correction of imported receipts remains open. Device acceptance, backed-up APK upgrade and approved-record edit/cancel against a separate portal remain open.
- **Home / Summary / Projects:** actual net minutes and date-effective settings determine revenue and labor costs. Excluded office-role work contributes neither revenue nor pay to ADM contribution. Owner monthly components are multiplied by 12 and divided by 261, once per date with qualifying work across the company. Dates without qualifying work incur no charge. Project contribution is shown before the company fixed cost, with no arbitrary allocation. Existing hours, documents and past terms remain in place.
- **Werkbon PDF:** retains receipt evidence and branding, uses the customer name and shows hours without labor rates or cost totals. Proforma pricing and Billit layout use their existing paths. PDF originals are immutable. Final comparison against every private reference and real receipt capture still need device acceptance.
- **Local documents:** proforma edit regenerates the active PDF and keeps earlier copies. Unapproved, unlinked drafts can be deleted from the active list. Files exported through Proforma and project history are protected. New invoice drafts are saved separately from issued Billit records. Sending still uses the existing invoice validation and journal.
- **Employees:** APK settings show active employees. Phone inputs support international formats or local Belgian/Dutch numbers based on company country. The employee card can create the exact portal login, and deleting a verified linked employee revokes the login. Work history stays readable. Unused local employees can be removed entirely. Future scheduling controls were removed. Renaming a historical employee, removing every legacy account-link screen and reconciling the exact private roster still need acceptance. No automatic changes were applied to live data.
- **Timewax:** the full active employee row is selectable, with stored grant selection even when the source has not yet been configured. Planning stays denied until the exact authorized read-only source is approved. A reachable authorized Timewax calendar export is still needed for a real planning test. No Timewax credentials were requested.
- **External services:** WhatsApp reminder scheduling and access rules are covered with isolated fixtures and no outbound sends. Bestelling parser, attachment matching and mailbox access rules are covered with isolated fixtures. A real authorized mailbox sync remains to be verified. No Billit invoice was issued, no real WhatsApp message was sent and no Hostinger production data or deployment was changed.
- **Local verification:** the APK build and 30 focused Android tests passed, including circular inputs, queued local corrections, employee add/delete and phone persistence, and proforma and invoice draft actions. 416 Node/MariaDB tests, 17 Chromium scenarios, 91 team-service tests and 6 formatting tests passed. Compared rendered Werkbon and Proforma first pages with the private Industrial references. Android tests cover the rendered PDF page plans separately from the native PDF writer, which still needs a device run.
- **Delivery:** matching APK 2.5.1-rc2, versionCode 31, existing test signing configuration, Hostinger schema 27. The CI candidate must pass the Android, Node/MySQL, portal layout, team service and matching bundle jobs before being accepted as the fully tested release. The local APK and portal ZIP were verified against source candidate `5fccff8a4bfdc8ce0c5474fd02c0a1ab619d77eb`; archive checks and signing comparison passed. The full [GitHub Actions run 48184642989](https://github.com/Admhllgyv/werkbon/actions/runs/48184642989) was in progress at handoff. Use the included pilot guide.

## Latest owner acceptance review — 8 December 2026

- **Read [OWNER_ACCEPTANCE_2026-12-08.md](./OWNER_ACCEPTANCE_2026-12-08.md) now.** The owner reviewed the APK and supplied a complete eight-section correction list. It overrides older conflicting checkpoints. All reported defects remain open for device acceptance; previous issue #4 automated fixes do not close the reported problem. Preserve approved layouts, fix the shared contribution calculation, circular picker, hours-only Werkbon, local document CRUD, employee CRUD/account/phone and Timewax permission selection. Verify Bestelling and Timewax honestly. See the document for precise cases.
- Last verified build 571b8b13: [run 48145001236](https://github.com/Admhllgyv/werkbon/actions/runs/48145001236) all five jobs passed, but not physical acceptance. This documentation update is not a new tested APK. Keep changes on this branch, no production deployment or real data cleanup. Private roster/pay values are in the owner's private task message, not GitHub. Deliver one tested candidate and Turkish per-section status.

## Current release priority — owner-confirmed, 8 December 2026

- **Release blocker: [issue #4](https://github.com/Admhllgyv/werkbon/issues/4).** The installed manager APK shows the imported-work guard when saving already approved portal hours in Werkbon. The owner requires direct edit and delete in the same Werkbon screen, regardless of record origin; the separate Ekip menu is not an acceptable replacement. The identical guard predates Codex (source `8608c68a`). The installed build is not yet identified. This is a confirmed usability problem, not a completed fix.
- APK is the primary manager system. Portal and WhatsApp are optional input channels; Timewax is read-only planning. Ordinary local work/receipt input must remain available without a configured or reachable portal or new employee submissions. Preserve manager authority over records from all sources. For approved/imported records, route existing edit/save/delete actions through safe existing correction, revision and retry mechanisms, with clear pending/conflict status, no duplicate imports, no silent overwrites, and no new employee submission requirement. Preserve original evidence, signed and invoiced-record protections and audit history. Do not remove source identifiers or bypass transaction protections. Apply equivalent manager access to receipts where applicable; keep leave/project management accessible from APK. Confirm by real UI and persistence tests, not just rendering or code inspection. See issue #4 for acceptance cases.
- **Deliver a usable test candidate next, not another open-ended development cycle.** Begin with issue #4, then only essential functional/visual defects that block the first physical-device pilot. Reuse existing code and previously established test evidence; run focused regression tests and one full CI on the final candidate. Do not repeatedly poll CI or rebuild unchanged code; if CI is pending, record the run link and hand back a checkpoint rather than consuming the quota with polling. A failed gate must be corrected and retested, not skipped. Stop expanding optional features before the first device pilot.
- Provide one matching APK + Hostinger test bundle from the same verified source commit, signing compatibility and verified backup/rollback instructions, and a short Turkish handover containing download link, version, completed functionality, remaining known defects, real-device/external-service test steps, and precise user actions. Mark actual blockers explicitly. Do not claim production-ready before real acceptance. No automatic deployment, live migrations, live invoices/messages or destructive device actions. If the owner needs to act, give one clear next step.
- Last source before this documentation-only checkpoint: `9a9e2e9c3f397c5b1aff23762a53e0905f0a0933`; [CI run 48107435168](https://github.com/Admhllgyv/werkbon/actions/runs/48107435168) succeeded. Its success is not evidence that issue #4 is fixed. Continue from branch HEAD and record the next actual code change and test outcome.

## Issue #4 device pilot candidate

- Werkbon Save and Delete now open the existing journaled correction path directly for approved or imported entries. The app preserves the source ID, employee identity, earlier evidence, and revision protection. The exact saved correction can resume in Werkbon and on foreground reconnect. A portal connection is needed to change records held by both systems.
- Ordinary local work remains editable without a portal or while publication is paused. An unrelated pending correction allows non-conflicting local work and unrelated Werkbon PDFs. Invoice protection and checks for overlapping hours, stale UI rows and competing transactions remain. A collapsed Sunday entry point allows work on a fresh Sunday.
- Receipt management keeps its existing local actions. Saving or deleting now checks for changes since opening and protects invoiced totals. Deleting an imported copy retains the original photo. Direct cross-device editing and cancellation of imported receipts remains open.
- Focused Android tests open the real Werkbon buttons and read back disk, with a simulated connection failure for imported work. Local MariaDB checks cover manager-only exact lookup, approved/imported edits, retries, cancellation and the employee-facing result. Schema 27 remains unchanged. Await physical installation and the separate pilot for Billit, WhatsApp, Bestelling and Timewax.
- Candidate source `571b8b130de0b05a931ec58dda22d5d2c42e62b6` passed 41 focused Android checks and three isolated MariaDB checks. The APK certificate matches the previous test APK. The complete portal ZIP was compared byte for byte with the source, and both files passed archive integrity and SHA-256 checks. The full [GitHub Actions run 48145001236](https://github.com/Admhllgyv/werkbon/actions/runs/48145001236) was in progress at verification. Use its result for the full automation gate.

## Manager summaries and Timewax day details

- The APK has independent, initially disabled daily and weekly manager summaries. The private handoff's 19:00 and Friday defaults apply. Clock or weekday changes take effect the next local date. Switching a summary off cancels its pending messages immediately.
- Approved pilot templates send the date range and a link. The paired manager APK reads the current totals for that exact date range. Overlapping copies of imported work are counted once. Employee details and financial amounts are absent from the message.
- Schema 27 adds the two schedule records and extends the notification journal. Focused API and backup checks passed for timing, independent settings, stale revisions, duplicate prevention, private totals and compatibility with schema 26. An isolated in-place upgrade from the actual schema 26 source and a separate backup rollback both passed.
- Timewax day details use the approved read-only cards and fixed close button. Planned times appear only for timed items returned by the permitted source. The live read-only source still requires authorization and verification.

## Work entry, time controls and signature range

- The APK hour and break sheets match the approved hour/minute selectors and six shortcuts. Exact minutes are still available without a keyboard. Choosing a time updates the edit form, and only saving that form changes the work record.
- Portal work forms show their day in the sheet header. The correction and removal sheets use fixed actions, and the signature range sheet previews its selected work and total before requesting the authoritative signer preview.
- An employee can withdraw their own current pending submission. The cancelled record remains visible in history, linked receipts and original images are preserved, and queued submission alerts are cancelled. Existing approval and import revision checks prevent a withdrawn or stale record from being processed.
- Android compile/render tests and an isolated real Chromium and MariaDB start-only, finish, withdraw, replace, approve and import-acknowledgement flow passed. See the latest GitHub Actions run for this source before distributing a matched package. Continue with the remaining manager notification events and visual pairs.
- All five jobs passed in [GitHub Actions 48105396946](https://github.com/Admhllgyv/werkbon/actions/runs/48105396946). [Matched artifact 16187597546](https://github.com/Admhllgyv/werkbon/actions/runs/48105396946/artifacts/16187597546) was produced from `d3f0acd0624037c0991cc6e89af90f3e36a9b55e` with schema 26. Local checks passed 224 Android, 411 Node/MariaDB and 16 browser tests.

## Latest verified test package

- `f4c66c7953d6c83c694feb5480ccdf1dfa4824d4` is the matched APK 2.5.1-rc1, versionCode 30 and Hostinger schema 26 source on `werkbon-2.5.1-codex`. [GitHub Actions 48100382888](https://github.com/Admhllgyv/werkbon/actions/runs/48100382888) passed all five jobs and published [matched artifact 16186503603](https://github.com/Admhllgyv/werkbon/actions/runs/48100382888/artifacts/16186503603).
- Local checks passed 224 Android, 410 Node/MariaDB and 16 Chromium scenarios. The local APK certificate matched the previous test APK. The extracted portal package passed real local OCR, a confirmed receipt revision, manager approval, import acknowledgement and original-image verification. Migration and backup rollback were rehearsed from the actual schema 25 source.
- Remaining acceptance includes the physical Android upgrade and data comparison, final visual review of remaining sub-screen pairs, and authorized Billit sandbox, Meta, read-only Bestelling mail and Timewax source pilots. Manager summary and external-service notification cases still need completion. Production Hostinger, existing user data and actual provider sends were untouched.

## Receipt edit photo and evidence

- The employee receipt editor now opens its real photo on demand and keeps earlier confirmed fields distinct from OCR suggestions. A local browser and isolated MariaDB confirmed OCR, edit revision, approval, import and intact original bytes.

## Manager alert after a missing shift

- The existing due and unresolved missing-shift alert can reach the nominated, consenting pilot manager. Target data and phone number remain behind the manager APK credential. The APK can resolve that actual alert, and recording the missing work or revoking consent suppresses a pending send. The verified schema 25 bundle is [Actions 48098330235](https://github.com/Admhllgyv/werkbon/actions/runs/48098330235). The new event is on schema 26.

## Home portal and approval shortcuts

- The home portal opens the approved connection sheet and has a real route to portal setup or the verified URL. Home approval shortcuts open the distinct signature and correction screens. All 223 Android checks passed. The isolated browser receipt smoke used real OCR and MariaDB, with approval, import acknowledgement and original-file integrity verified.

## Manager new-work alerts

- An opted-in manager can receive one generic notice after an employee really submits a portal work record, also when a draft is submitted with a signature. The shortcut opens the paired APK’s existing exact review. Current revision, permissions and company preference are checked before sending. Schema 25 preserves earlier data and supports disabling all event switches.

## Expense category editor

- The category editor follows the approved title and field styling, presents duplicate errors inline, and preserves historical receipts. Added actual connection settings screenshots for portal, Timewax and WhatsApp review. Use the private reference screen pair when adjusting the home portal entry.

## Manager customer-signature alerts

- A portal signature can queue one generic manager notice for its latest saved revision. The exact image and time range stay behind the existing manager credential. APK shows the exact evidence and its current status only after matching the saved portal. Schema 24 preserves earlier queues. Actual schema 23 upgrade and rollback passed locally. Continue with remaining notification cases, screen comparisons and authorized external acceptance.

## Receipt date evidence

- The calendar day still pre-fills the receipt date when OCR finds none. The portal now identifies that case as requiring confirmation. All 16 browser tests passed.

## Bestelling local PDF selection

- The shared Bestelling panel has a real local PDF pick action in both Proforma and Faturalar. Both use the same existing picker, parser and invoice review. Email tracking can stay off. The rendered Android check verifies the shared action and navigation.

## Manager correction and cancellation alerts

- First correction or cancellation requests for a locked hour or receipt can reach a nominated, consenting pilot administrator. Protected APK navigation opens only the exact pending request on the saved portal. Public links carry no employee data, and stale or closed work stops queued sends. Existing leave links still pass their tests.
- Schema 23 preserves workflow history and schedule data. Actual schema 22 upgrade and restored rollback passed locally. Continue with required manager events, remaining screen pairs and the physical device/provider pilots.

## Employee portal receipts

- The per-day receipt list now uses the approved card layout and a clear return to that day. Original photo preview stays authenticated. Edit and deletion respect the existing receipt status and revision rules. Real upload and OCR remain in the validated flow. Chromium passed all 16 cases and the focused employee UI test passed.

## Weekly WhatsApp missing-work reminder

- The APK administrator can select the weekday and local time. Company-window, worker consent and event preferences are checked before the reminder. Work, confirmed or pending leave, public holidays and non-working days come from the existing reminder rules. Pending sends recheck missing dates and the queue allows one notice per pilot worker and week. Real provider sending remains disabled by default.
- Schema 22 adds the schedule and preserves the earlier journal. Verified actual schema 21 upgrade and rollback in isolated MariaDB. The previous matched schema 21 package is [GitHub run 48090884826](https://github.com/Admhllgyv/werkbon/actions/runs/48090884826). Continue with pending manager event cases, remaining screen pairs and authorized device/provider acceptance.

## Employee WhatsApp acknowledgement of portal work

- A committed employee portal submission can queue one opt-in acknowledgement. Pending edits refresh its revision. Drafts, administrator-entered work, already-reviewed entries and ordinary WhatsApp replies do not produce another delivered acknowledgement. Only the date and portal link enter the approved template. Each user, company and customer preference is applied, and the feature is off by default.
- Schema 21 preserves earlier history. Isolated migration from actual schema 20 and rollback using its verified backup passed. Continue with the remaining weekly and manager notification cases, screen comparisons and authorized external acceptance.

## APK project details and work history

- The project detail follows the approved worker, daily history, receipts and documents order. A worker opens their project-specific hours, and a work row opens the recorded times, break, hours, revenue and worker pay. Existing date-effective calculations and document actions are reused. Android tests passed 217/217, including a real seeded record and its unchanged stored values after viewing.

## Portal leave forms

- The new and edit forms have distinct headings, the selected day in the header, the optional note label and the approved save and back presentation. Confirmed cancellation and revision checks remain in place. Chromium passed all 16 scenarios and captured both forms at 320 and 393 px.

## Employee portal profile

- Matched the profile’s default shift, break, customer-access summary and Timewax indicator to the approved layout using the signed-in employee’s own data. Keep language and WhatsApp consent controls. Browser tests cover all seven languages, narrow screens and Timewax revocation. Continue with the remaining Android and portal sub-screen pairs.

## Direct APK navigation for manager leave alerts

- An optional per-request HTTPS link opens the exact pending item in an APK paired with that portal. The public page never reads a record. The API requires an APK manager credential, and opening the link leaves the request awaiting an explicit decision. Existing installations retain the generic portal address by default. Schema 20 is unchanged.
- The direct link is separately enabled after the approved Meta template format and Android/WhatsApp pilot have been verified. Tests cover no disclosure from the public landing page, credential boundaries, closed requests, malformed links and the saved portal origin.

## Administrator WhatsApp alerts for new leave requests

- Portal submissions and confirmed WhatsApp leave requests can now queue a generic manager alert. The manager is selected by an explicit account setting, must be active, consenting and uniquely linked to a pilot phone, and needs a dedicated approved language template. The alerts are off by default. Names, dates, types and leave notes stay in the app.
- A pending edit updates the queued revision without adding a second alert. Closed or outdated requests and lost permissions are checked again before sending. Company opt-out cancels queued alerts. The message points to the authenticated Werkbon Ekip → İzin talepleri screen by name. Schema 20 expands the queue event constraint while retaining prior notifications and backups. Six focused MariaDB tests passed, including portal and confirmed-chat paths and the existing schema 19 constraint migration.
- Local verification passed 214 Android checks and 400 Node/MariaDB checks on the feature stage and the specific reopened-review regression on final source. An isolated real browser/Node/MariaDB submission reached exactly one synthetic manager delivery. An in-place upgrade from the actual schema 19 source preserved prior notifications and the verified pre-upgrade backup restored separately. The APK signature matches the previous test APK. The production installation was not compared.
- [GitHub Actions 48084599147](https://github.com/Admhllgyv/werkbon/actions/runs/48084599147) passed all five jobs and published [matched artifact 16177309117](https://github.com/Admhllgyv/werkbon/actions/runs/48084599147/artifacts/16177309117) for `e2b47a4a809fbbbe0abd756750f9be634b9f3aea`, schema 20. This verification commit updates Markdown only. Resume with remaining notification events, screen pairs, and physical-device/provider acceptance.

## Employee portal leave decision details

- The employee day sheet now shows the current approval, pending request or decline with an explicitly labeled private manager note when available. Deliberately show declined leave without blocking work or applying the approved-leave calendar mark. The day and calendar use the same own-account date scope. Editable and cancelable requests retain their existing controls.
- Verified against synthetic browser fixtures and a separately seeded real Node/MariaDB plus browser test. Two employees received different decisions and each could only read and display their own. An in-place isolated migration from the actual schema 18 build preserved the original journal and rollback from the pre-upgrade backup passed.
- [GitHub Actions 48059245103](https://github.com/Admhllgyv/werkbon/actions/runs/48059245103) passed all five jobs and published [matched artifact 16167491124](https://github.com/Admhllgyv/werkbon/actions/runs/48059245103/artifacts/16167491124) for source `a172164ba6681ea6cf6ba413e40282fd7172dede`, schema 19. Local checks passed 214 Android, 397 Node/MariaDB and 16 browser tests. Resume with new administrator-facing leave and other notification events, remaining screen pairs and isolated device/provider acceptance. The verification commit updates Markdown only.

## Employee WhatsApp leave decisions

- An approved or declined current leave revision can now enqueue a separate employee notification. Delivery still requires an explicitly enabled provider feature, exact approved language template, pilot inclusion, unique consenting employee phone and both event preference scopes. The message carries the dates, generic decision and portal link. Leave type and notes stay in the portal.
- Reuses the existing outbox, claim, company sending window, delivery evidence and uncertain-restore queue rules. New template drafts and the company/employee switches are visible in the APK. Schema 19 expands the outbox event constraint, preserving earlier entries. Seven focused MariaDB tests passed, including upgrade/restart, opt-out, stale decisions, no duplicates, and protected backup/restore. Provider responses were simulated.

## Employee portal day details

- Aligned the day detail to its private HTML reference. Work and leave row actions use equal-width controls. The receipt summary appears before the full-width work and leave actions and opens the existing upload/gallery sheet. Both receipt screens use the same own-account and selected-date filter. Future dates retain the existing safe work restrictions.
- The browser regression checks same-row 44 px controls and receipt privacy at the rendered day. The isolated browser/MariaDB smoke confirmed real work submission, a single import and linked correction. The actual prior schema 17 upgrade and rollback rehearsal also passed for schema 18.
- Source `b4a879e418646009fc57416001542e273d9edc05` is the matched 2.5.1-rc1 candidate on `werkbon-2.5.1-codex`. Local tests passed Android 214/214, Node/MariaDB 394/394 and Chromium 16/16. Package integrity and matching the previous test APK certificate passed. Physical compatibility is still unverified.
- [GitHub Actions 48056490106](https://github.com/Admhllgyv/werkbon/actions/runs/48056490106) passed all five jobs and published [matched artifact 16165609810](https://github.com/Admhllgyv/werkbon/actions/runs/48056490106/artifacts/16165609810). The verification checkpoint changes project records only. Resume with new notification events, remaining screen pairs and isolated device/provider acceptance.

## Non-shift WhatsApp controls

- APK Connections → WhatsApp now offers individual company switches for work approved/imported, returned, cancelled, missing signature and new order-document alerts. A linked employee's reminder screen also permits personal opt-outs for the first four groups. Company opt-outs take priority. Existing defaults and provider/consent gates are preserved.
- Preference changes immediately cancel pending or setup-blocked messages within the affected scope. Existing claims are left for the delivery journal to reconcile. Reopening order alerts processes only newly received emails and does not poll while paused. Schema 18 backs up the switches and reopening cutoff, and supports schema 17 archives. Targeted isolated MariaDB tests passed authorization, concurrency protection by revision, scope, work/signature/order queue cancellation and encrypted restore.
- The personal workflow option is shown only for links to employee-role accounts, matching the API and recipient eligibility. Company settings remain available in Connections even when the owner also has a linked work record.

## Individual shift message controls

- The relative reminder editor now controls each of the six employee messages separately. The two optional advance notices retain their offsets, and the two questions and two missing-record retries have separate switches. Company defaults still apply for workers using the standard schedule. Saved fixed-clock schedules retain their clocks and can opt into relative timing. The revisioned choices apply the following local day.
- Turning off a later message cannot make an earlier advance or question eligible past its stage deadline. Saves from an earlier matched APK without the new field preserve known message choices. Schema 17 records the settings contract without changing the table structure. See the latest Actions run for the matched release.
- In isolated MariaDB, upgrading actual schema 16 source preserved an existing account and template draft, accepted a new personal preference, and rejected opening the schema 17 database from the older app. Restoring the verified pre-upgrade backup on a separate schema 16 database passed. The Chrome portal also submitted work and a correction through the new footer, with exactly one import through the simulated APK path.
- Release source is `52a5ccbfa9749828eb99313e87dac684ea497f38` on `werkbon-2.5.1-codex`. Local checks passed 214 Android and 390 Node/MariaDB tests with no failures or skips. The local APK and same-source Hostinger ZIP passed checksums and archive-integrity tests. The APK signing certificate matches the previous test package. The installed physical phone has not been compared.
- All five jobs passed in [GitHub Actions 48052030342](https://github.com/Admhllgyv/werkbon/actions/runs/48052030342) after retrying a Maven Central HTTP 429. Use [matched artifact 16163577166](https://github.com/Admhllgyv/werkbon/actions/runs/48052030342/artifacts/16163577166). The evidence checkpoint touches only Markdown. Resume with remaining non-shift WhatsApp controls, screen-specific visual comparison and physical/provider acceptance.

## Company WhatsApp sending window

- APK Settings → Connections → WhatsApp now edits the company interval. The default is 06:00–21:00, same-day with an exclusive end in Europe/Amsterdam. Changes are revision-checked, go live the next local day and separately display today's interval and the planned interval. An interval doesn't enable WhatsApp or grant consent.
- The window applies to automatic shift messages, work status, missing signatures and order alerts. Shift previews use the applicable interval. Incoming assistant replies retain the existing conversational rules. Schema 16 includes the preference in encrypted backups, with defaults on older archives. Local permission, next-day, boundary and restore tests passed. Verify the newest CI and matching bundle.

## Portal sheet controls

- The private reference keeps the action footer outside the scrollable form. The production portal now follows that layout in employee work, receipt, leave, correction, signature and confirmation sheets. Submit buttons remain associated with their original form, so existing validation and explicit start-only versus complete work actions remain in use.
- Chromium passed all 16 viewport/language/access scenarios including fixed footer geometry, equal-width initial actions, 44 px minimum targets and an independently scrolling work form. A separate local Chromium plus MariaDB run confirmed work submission, import without duplicates and the correction request flow with the new footer.

## WhatsApp template library

- APK Settings → Connections → WhatsApp now opens an administrator-only template library for six shift messages, three work-status messages, missing signatures and new order documents. Drafts are separated by language and event, support a sample-only preview and can be marked for preparation for Meta review. The screen reports the configured template separately. Drafts never become dispatch payloads and this change adds no external send or approval request.
- Schema 15 adds the draft table with revision protection. The encrypted backup includes it and can still restore schema 14. This stage passed the targeted permission, revision/concurrency and v15/v14 backup tests against isolated MariaDB. Physical/provider acceptance remains separate. Continue with event-level settings and individual visual matching where the references have equivalent states.

## Codex final development, tested release candidate

- Branch `werkbon-2.5.1-codex`; release source `2d94cfe3c39793056a5419243666901bdf3604cb`. APK 2.5.1-rc1, versionCode 30, application ID `com.admtechnics.werkbon`, Node/MySQL schema 14. The pilot checklist is packaged with the matching APK and portal.
- All five jobs passed in [GitHub Actions 48042561284](https://github.com/Admhllgyv/werkbon/actions/runs/48042561284). [Matching release artifact 16158283875](https://github.com/Admhllgyv/werkbon/actions/runs/48042561284/artifacts/16158283875) was published for that exact source. This evidence checkpoint changes only project state and handoff Markdown.
- Saved stages: `f6a412a` shift reminders and shared visual fixes, `4514bc1` employee receipt drafts, `9f2903b` locked-record correction requests, `1e65ad5` operator instructions, `2d94cfe` isolated pilot and rollback instructions.
- Local acceptance passed 214 Android checks, 383 Node/MariaDB tests, 91 Python tests and 16 Chromium scenarios. A separate real Node/MariaDB and Chromium smoke test simulated the APK API boundary and verified work publication, portal submission, import without duplication, and review of a correction request for the linked source. Package structure, APK signature verification and file checksums passed. No device upgrade was attempted.
- Resume with individual visual comparisons of the remaining paired APK/portal screens and the broader WhatsApp event/template controls. Physical Android upgrade and PDF sharing, isolated Hostinger pilot and authorized Billit, WhatsApp, Bestelling and Timewax provider checks remain open. See PROJECT_STATE.md for inputs and test boundaries. No production operations were performed.

## Codex final development, staff correction review

- Staff portal accepts a correction or cancellation request on their own approved/imported portal work and receipts. The saved request is revision-bound and lists the manager's decision on the employee's copy. Retrying the same request is idempotent.
- APK managers open these through Ekip → İade / iptal and can review, decline or open the exact associated record in the existing protected review flow. The request itself and the review decision preserve the hours, receipts, signatures and financial ledger. Existing rights and financial correction locks still apply when an administrator opens the source record.
- Node/MySQL schema 14 adds a dedicated request table. The test package and deploy checklist now use schema 14. Encrypted backups preserve requests and decisions, and schema 13 archives remain readable. Preserve a verified pre-upgrade backup and stage the same-commit APK/server package. Earlier sections refer to their historical source state.
- The remaining local acceptance includes individual visual matching of the remaining sub-screens and the broader WhatsApp notification/template settings. Physical and provider acceptance remain separate and unauthorized for production.

## Codex final development, receipt draft follow-up

- Staff can discard an unsubmitted, unlinked receipt draft through its day sheet after confirmation. The server requires the current revision and exact receipt owner, and removes only that draft and its two image representations within the audited transaction. Submitted, approved and imported receipt evidence stays protected.
- The standalone staff UI test now exercises the day renderer with the sheet navigation dependency present. This corrects the isolated test failure from the preceding source commit. Reproduce with `node --test tests/staff-ui.test.mjs`, the targeted API receipt test and the unchanged full CI workflow.

## Codex final development, second increment

- Parent `b70b1e5`; continue on `werkbon-2.5.1-codex`. The two-hour reminder timing and shared sub-screen changes are in this increment. See PROJECT_STATE.md for local evidence and check Actions for the matched artifact on the code commit.
- New default reminder timing uses the personal shift published from APK or the standard 07:00–15:45 shift. Start/end questions run at those times, with a default 120-minute unanswered retry. Morning/evening advance notices and a manager dashboard alert are opt-in. The existing sending window and Europe/Amsterdam clock apply. Saved six-clock schedules keep their former behavior until explicitly changed. Relative preferences are revision-checked, effective the next local day and stored alongside compatible historical records. An older Node build cannot read relative settings saved with this build, so keep a verified pre-upgrade backup for rollback.
- Review included 42 APK and 14 portal reference routes rendered at 393 and 320 px. Shared APK bottom-sheet chrome and portal employee dialogs were adjusted. The browser regression captures day, work, receipt, signature, profile and delete confirmation with synthetic data. Coverage is shared geometry and tested flows; individually matched screenshots for every reference screen remain open.
- This increment identified locked-record correction requests, broader WhatsApp event/template management and individual sub-screen comparisons. The correction request stage above closes the first item. The other items still need acceptance. Timewax needs an authorized read-only source or permitted fallback. See the integration requirements in PROJECT_STATE.md.

## Codex final development, first increment

- Work from `werkbon-2.5.1-codex`. The transferred baseline was `b46c393df6778bc105ba9473c4d5735981777037`; its GitHub Actions run 48021983213 passed all five jobs. The changes in this checkpoint are newer.
- Tested source `fbec4c6a1e0ce0d596fd2187194ee67d17d7adfa` passed all five jobs in [run 48036226401](https://github.com/Admhllgyv/werkbon/actions/runs/48036226401). The matched APK and Hostinger ZIP are in [artifact 16156564343](https://github.com/Admhllgyv/werkbon/actions/runs/48036226401/artifacts/16156564343). This evidence checkpoint only changes Markdown.
- The private ZIP and each reference hash were verified. The eight APK reference tabs, three portal staff tabs, authorized Timewax tab and five Industrial PDF pages were rendered privately. Continue using the same original files outside the repository. Public tests use synthetic data.
- Portal staff shell now matches the approved header, logo, page title, period panel, totals and fixed navigation positions at 320, 360 and 393 CSS px. Period arrows retain 44 px touch targets. The browser suite covers all seven languages, calendar scroll, receipt intake, signing and Timewax access revocation.
- APK header and bottom navigation follow the reference's shared positions at 393 × 820 with the standard font. The normal navigation remains eight equal tracks. Fresh installations start without example staff, customers or projects. Saved app catalogs are loaded as before.
- Proforma project and table bands match the approved first-page vertical offsets; receipt appendix rendering covers both image-present and missing-image cases. The logo accents follow the dynamic visible-logo rule in PDF_ACCEPTANCE.md. Stored originals and Billit layout use the previous paths.
- Automatic catalog publication now rejects a missing active portal project. The APK checks known bindings and the Node transaction catches omissions among all active portal projects. An incoming policy snapshot updates the named policies and preserves omitted ones on the automatic path. Explicit archive still works. Use the matched APK and Node package. This covers omission in the project catalog, not general stale-work detection across multiple manager APKs.
- Local reproduction commands: `bash gradlew testDebugUnitTest assembleDebug --no-daemon`, `npm run build`, `npm run check`, `ADM_TEST_DB_URL=<isolated MariaDB> npm test`, `ADM_TEST_CHROMIUM=/usr/bin/chromium node scripts/test-layout.mjs`, and `python -m unittest discover -s tests -v` in the respective projects. See PROJECT_STATE.md for results, including the browser + real MariaDB sync smoke test.
- Next: finish visual review of APK and portal sub-screens, validate final PDFs on a phone, then run the physical upgrade and isolated two-way sync/data pilot. Timewax still needs a verified authorized read-only source or manual fallback. Billit sandbox, permitted Bestellung mailbox and WhatsApp template/delivery pilots need authorized test connections. Update the existing WhatsApp scheduler to the latest optional 30-minute advance notice and two-hour unanswered retry, preserving saved personal schedules and consent. The repository still uses the previous fixed default stages. Provider activation or production deployment requires explicit approval.

The sections below describe the transferred baseline. Use the first-increment checkpoint above and the current branch's Actions run for newer changes.

## Verified baseline
- Branch before handoff: werkbon-2.5.1-settings-fix, source commit a594ee4f245fa7b11591d6728430556b0f819df0.
- Last successful run: https://github.com/Admhllgyv/werkbon/actions/runs/48001409539 (8 December 2026 07:24 Brussels time). All five jobs succeeded: build, hostinger-node, team-service, portal-layout, tested-bundle.
- Tested bundle artifact ID 16141038286; APK 16141860917; portal ZIP 16141825870; portal screenshots 16141307205; Android test results 16142135250. Use the matched bundle, not mixed versions. Artifacts expire; use current CI for a replacement.
- Version 2.5.1-rc1, versionCode 30, applicationId com.admtechnics.werkbon, Node/MySQL schema 13 (verify manifests when building). Main and live Hostinger not changed by this handoff.
- Prior run 48000056240 had 208 Android tests passing and all 5 jobs green. Do not confuse the previous count with the latest run. Prior failing run 47997934043 was 204/205: ambiguous salary save button in UI test. Subsequent commits renamed controls and added actual save/reload verification. Latest CI green.

## Recent completed changes (source evidence)
- ecdd4c5d: same-date salary corrections, future terms, independent worker settings routes.
- a80caf1e: restore barrier for automatic portal snapshot publication, settings navigation and sync safety.
- 0d3d1f99: dedicated reachable read-only Timewax view, unambiguous salary save.
- 4a4c153e: exact identity checks for legacy imports, restore pause.
- a594ee4f: separate Werkbon day cards, chart scale/guides, team metric color, visible Bestelling row even when tracking disabled, logo dimensions, all-eight-screen chrome tests.
- Earlier pilot commits implement staff identity, dated pay, worker preferences, portal week/day navigation, schema 13 packaging, Billit reconciliation/explicit delivery gates, and safe matching of mixed order mail. Read the corresponding PROJECT_STATE.md entries when touching those areas.
- Prior side-by-side APK audit at 393x820: eight pages, header starts at y=73 vs HTML y=72 (separator), navigation y=750. Main layout close, not pixel identical. Latest source fixes differences, fresh rendered visual acceptance remains open.
- Portal: approved calendar/weekly/monthly layout, conditional first Timewax tab, day/week navigation and real permission checks. Browser tests green; exact comparison with private original and actual device acceptance not yet completed.

## Next tasks, in order (do not repeat completed work)
1. Finish visual acceptance: supply exact original HTMLs privately per DESIGN.md. Render references and latest APK/portal screenshots at identical sizes; compare every primary page and important sub-screen. Fix only remaining differences, preserve actual data and safety. Save non-sensitive screenshots and exact pass/fail evidence. If references not accessible, explicitly block this gate, do not invent them; proceed with unrelated tests.
2. Functional completion: verify acceptance rows in REQUIREMENTS.md and docs/ADM_QUALITY_GATE.md. Close missing real-data paths (project daily history, dated pay, approvals, worker permissions, receipts, signable PDFs, correction and sync). Reproduce defects first. Do not rewrite working modules. Make testable commits.
3. Timewax: current Google calendar adapter is NOT a verified source. Previous Google connection did not expose data. User rejected requesting API access. See private handoff for authorized read-only browser proof and limitations. Implement only a permitted read-only pilot or explicit manual fallback, scoped to approved resources. Never derive actual hours or invoices from planning.
4. Integration acceptance: separate staged DB + physical APK upgrade; verify live provider read-only connections and controlled sandbox tests, then explicitly authorized single-provider pilots. No live sends or production changes by agent.
5. Produce one matched release-candidate package, verification evidence and rollback checklist. User signs off on real-device and provider gates before production.

## Checkpoint contract
After each task append date, branch/commit, changed files, real commands and outcome, remaining blockers, exact next task. Distinguish CODED, CI PASS, DEVICE PASS, PROVIDER PASS, BLOCKED. Keep history and do not mark unchecked gates complete. This handoff is not a claim that the APK/portal is finished.

## Additional verified PDF checkpoint (8 December 2026)
The approved Industrial V2 document output is already implemented in the source baseline, according to PROJECT_STATE.md (section 'ADM APK 6 - approved Industrial PDF output'). First Industrial PDF CI run 47924415054 passed all five jobs; the latest baseline run 48001409539 also passed. Keep the existing renderer and regression tests (AdmPdfStyle.kt, AdmPdfGeometryTest.kt, AdmPdfRenderTest.kt). Original customer-facing Werkbon and Proforma PDF reference files recovered privately; see PDF_ACCEPTANCE.md. Compare actual generated files against the reference and complete real-device acceptance; do not redesign, restart or alter Billit template. This additional documentation is not a new binary release or proof of final PDF parity.
