# Werkbon 2.4 development checkpoint

Development branch: `werkbon-2.4-calendar-weekly-signatures`.
The main branch and current Hostinger deployment have not been released from this branch.

## Saved and verified development milestones
- Staff calendar, manual leave/absence requests, BE/NL holiday markers, four staff tabs, weekly/monthly reports, individual profile language and per-project touchscreen signatures.
- Default staff hours: 07:00–15:45, 45-minute break; latest project selected first.
- APK team panel: revision-checked explicit approval/rejection of leave, hours and receipts, import and sync.
- Signed PDF: admin-only project/week signature bundle, exact local worker/project/date/start/end/break multiset and image SHA-256 validation; unsigned PDF remains available.
- `1f64aca`: dedicated Ekip tab, weekly/monthly unified Özet, per-worker hours and estimated earnings, phone and consent visibility, worker management. All jobs succeeded in GitHub Actions run 47549871924.
- `705d241`: signed WhatsApp inbound text pilot, unique opted-in employee, configured single pilot phone, seven languages, rule-based text/date extraction, project clarification, one-time confirmation, existing validated hours writer and leave queue, dedupe, bounded reply queue, safe backup restore. Hostinger-node and team-service jobs succeeded in run 47550193740, including end-to-end WhatsApp and restore tests. No real employee data or Meta network calls in tests.
- `f0691d7`: employee-language-specific reminders and explicit approved-template configuration, missing translations block sending. All jobs succeeded in run 47550785923.
- `d23592b`: APK team calendar, BE/NL informational holiday markers, admin-only linked employee leave and submitted receipt history. Initial Android build failed on Maven dependency HTTP 429; later run verified the Android compilation and tests.
- `279ad49`: preserves current portal assets in Node build, sets APK versionName 2.4/versionCode 26, creates standalone Hostinger ZIP after server tests.
- `12bcc06`: restores employee receipt access within four-tab portal, seven-language forms, start-only save does not auto-complete a shift, rejected hours excluded from earnings. ALL THREE jobs succeeded in run 47551621185. This is the last fully verified build at time of writing, before the next fix.
- `8fdf918`: adds full-shift text parsing, explicit project resolution, read-only WhatsApp diagnostics in Ekip. Server run 47551894457 detected a real parser issue: clock ranges incorrectly treated as dates. Android job succeeded.
- `f4628c3`: fixed clock range parsing. Run 47552118562 hostinger-node succeeded: 305 server tests and 6 formatting tests passed, zero failures or skips. Verified deployment ZIP artifact 15945649411 contains current portal, assistant and parser; no live deployment. The APK job was still in progress at the time of this checkpoint.
- Current follow-up corrects the clipped two-row totals card in Ekip found during actual rendered screenshot inspection. Keeps the shared Home/Werkbon fixed band height unchanged, makes Ekip height grow with content, and checks both normal and 360dp large-text layouts. Server runtime files unchanged. Verify Android build and screenshots before installing.

## Actual Meta and Hostinger status
- User screenshots confirmed sending a test message to a verified recipient, receiving a real reply in Meta test panel, callback verification and a successful dashboard sample webhook to Hostinger. This does NOT establish real inbound delivery to the new assistant code.
- User configured WHATSAPP_PHONE_ID, WHATSAPP_GRAPH_VERSION, WHATSAPP_APP_SECRET, WHATSAPP_VERIFY_TOKEN and a temporary WHATSAPP_TOKEN in hPanel. Never copy secrets or actual phone numbers into GitHub.
- The old token appeared partly in screenshots. Revoke/expire it and use a fresh test token; do not assume generating another revoked the old one.
- Live app unpublished; Meta's dashboard warned only sample callbacks are sent until eligible app publication. Check actual app requirements before any publish action.
- Both outbound reminder switch and assistant pilot switch remain OFF by default. Need separate tested deployment, correct phone/consent for one employee, current access token, actual message delivery test and backup before activation. Do not register/migrate the existing business number or enable paid sending during pilot.

## Next steps and open items
1. Check latest CI, fix any failures; no device or live-server test yet.
2. Build/download APK and stage portal against a separate test database. Preserve existing database and phone data; backup first. Verify Ekip navigation, wage calculations, employee phone edit, summary filters, imported hours, signatures and PDF rendering on device.
3. For staging only, configure WHATSAPP_PILOT_PHONE in international format and ADM_WHATSAPP_ASSISTANT_ENABLED=1 after employee consent and Meta test recipient setup. Keep ADM_OUTBOUND_ENABLED=0. Test real reply, start/end confirmation, changed project, leave, opt-out, invalid input, unauthorized number and duplicate callbacks. Confirm pending rows appear in APK.
4. For eventual reminders, configure each approved locale template (WHATSAPP_REMINDER_TEMPLATE_<LANG> and WHATSAPP_REMINDER_LANGUAGE_<LANG>), verify exact approved contents in Meta, check cron timing and approved templates. No guessed or unapproved language fallback.
5. Remaining UI translations, legacy unattributed local expenses, full natural-language understanding beyond the current rule-based pilot, WhatsApp media intake/OCR, broader multi-employee rollout, customer email/proforma/approval automation and production release remain separate work. Do not claim these are finished.
6. No live release or database migration until tests and backup are verified.

## Handoff
Read this checkpoint, inspect latest branch head and workflow runs. Record tested milestones and unresolved work here. No credentials, real phone numbers, customer information or employee data in source.

## 2.4.1 APK-only hotfix
- User confirmed 2.4 installed and portal redeployed after SQL backup. Portal displays all four new tabs and preserved prior work. Actual server sync and WhatsApp pilot not yet verified.
- Observed: existing account choices disappear after leaving Ekip / Hesaplar. Root cause in APK: selections held only in Compose state until entire catalog sync succeeds; errors displayed below a long screen. Actual reason for failed/interrupted upload is still unknown.
- Fix: separate durable draft and confirmed mappings, only explicit successful sync promotes drafts; auto sync skips pending choices, manual/auto uploads use one mutex, inline error and success message. No server runtime changes. Separate hotfix branch avoids auto redeploying live portal. Version 2.4.1/code 27 with unchanged app ID and signing config. Verify CI before updating APK; preserve backups.

## 2.4.2 project identity correction
- User installed 2.4.1; draft account choices persist. CI run 47557600343 succeeded. Actual sync stops locally with repeated code/customer error, so the failed attempt did not change the server catalog.
- 2.4.2 reads authoritative project bindings, keeps exact existing keys, and distinguishes different names sharing a customer reference. Local hours retain their original code/name labels. Server strict mode rejects historical key reassignment and duplicate bindings transactionally. Signature lookup and import use the same project identity. No local work, invoice or project files are rewritten. Identical code/name labels are still blocked for review; a rename without an exact existing identity may create a separate portal project rather than reassign historical records.
- Requires matched 2.4.2 APK and Node server (new admin project bindings endpoint). Changes are on werkbon-2.4.1-sync-fix, not the live deployment branch. Check CI before deploying; backup first. WhatsApp pilot remains disabled. Real-device sync not yet verified.

## 2.4.2 compact portal refinement
- Previous project identity fix CI run 47558889011: all jobs passed. User requested actual code, not further concept images. Shared staff header, fixed equal-width four-tab navigation, common heading/period/summary slots, compact calendar and work/project cards; scroll confined to content. All existing data flows retained. Short screens may still require scrolling; browser geometry tests required before release. No live deployment.

- Layout run 47560684441 failed before opening a browser: Ubuntu 26.04 is unsupported by pinned Playwright 1.58.2. Browser job now pins Ubuntu 24.04; test uses a six-row month, realistic approved records, seven languages, 320–1280px widths, exact tab/icon/label and action geometry, calendar fit and receipts access. Compact viewport CSS refined; no production DB or environment changes. Do not describe the new design as verified until actual browser job succeeds.

- Actual browser run 47560872377 exposed 2.9px vertical drift on the monthly screen at 320x640. Cause: inherited auto vertical margins on the grid's scrollable main element. Fixed with explicit zero block margins, stretch and full height; shorter screens use consistent compact title/period/stat slots and 36px calendar cells while main buttons remain 44px. Local Chromium using downloaded d0f9d01 portal assets, the replacement CSS and mock API data tested the same 12 viewport/language combinations: no geometry differences, no action differences, no JS errors, receipt navigation working, all six-row calendars fit (including 320x640). GitHub CI still must verify this exact commit with its real browser setup; live Hostinger unchanged.

## Meta privacy and deletion notice (2.4.2 server-only)
- User installed 2.4.2, deployed portal and enabled isolated WhatsApp pilot with one consenting Turkish test employee. Reminders stay disabled. Sample signed webhook succeeded, but actual messages were not recorded. WABA GET initially showed only WA DevX; POST subscribed_apps succeeded and GET confirmed Adm Technics Assistent now listed. App remains unpublished; publish page requires privacy policy URL.
- Added public /privacy.html and /data-deletion.html, in Dutch, English and Turkish, based on existing features and user-provided business identity/contact. Added safe asset allowlist, build checks, public HTTP tests and links before login and WhatsApp consent. No APK, database migration or WhatsApp switches changed. Existing portal geometry preserved. No automated erasure endpoint; deletion requests are handled by email. Before publication controller must review legal name/address, legal bases, sensitive leave data handling, provider agreements/transfer mechanisms, retention, actual cleanup scheduling, backup/deletion procedures and language coverage. No guarantee of GDPR compliance or Meta approval. Reference: https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng/ and https://www.gegevensbeschermingsautoriteit.be/. Verify live public URLs before entering Meta settings.


## Adm Apk 3 — new development branch (2026-12-06)
Base: werkbon-2.4.2-whatsapp-diagnostics / 8c04e3876b3eb96a33130f9598fc89b85fb06792. Continue on werkbon-2.5-adm-apk-3; no production deployment or version release implied.

Recovered final requirements from Adm Apk 2:
- WhatsApp worker flow: remove manually typed confirmation codes from worker-facing UI, use Onayla / Düzenle / İptal actions. Worker supplies city, company, start, end and break. Manager resolves project identity; do not guess an ambiguous match. Preserve per-worker language, manual portal input, consent and duplicate prevention.
- Standard reminders: 06:30 start, 07:00 retry, 09:05 call or manager alert; 15:15 end/break, 15:45 retry, 16:15 call or manager alert. Defaults and individual schedules must ultimately be editable in APK. Call automation is not yet verified; use manager alert, never silently initiate a call.
- Ekip retains approvals and records. Pending records: approve, cancel, return for employee correction, fully edit, resolve overlapping entries. No hours enter local Werkbon until explicit approval; import must be idempotent.
- Move account, worker management and sync settings out of Ekip into Ayarlar. Order: Firma Bilgilerim, Çalışanlar (individual profile, wage, WhatsApp, sync and add/delete/edit), Müşteri Firmalar (rates/contracts), Gider Kategorileri, Tema Ayarları; preserve existing last three settings items. Verify add/delete/edit across relevant screens and keep existing compact shared layout geometry.
- Cleanup test proformas and invoices only after distinguishing them from real records; do not delete real financial data.
- Keep existing functional features, backups, user data and successful tests. The conversation retrieval did not expose a complete verbatim transcript; do not invent additional decisions.

First implementation: canonical six-time reminder model and validator, planner/API/portal integration, exact boundary and retry regression tests. No DB schema change, no live messages or calls, no deployment. Custom schedule validation is groundwork only: persistent per-worker and standard settings plus APK editor still to implement. Remaining WhatsApp interactive flow and manager review/settings work also outstanding. Verify CI for this branch before installing or deploying.

### 2.5 schedule persistence
Implemented server-backed default/individual reminder schedules, revision conflicts, effective next local day, strict validation, authorized API and synchronized APK-work suppression. Schema 4 adds reminder_schedules without modifying existing rows; v3 archive reads remain supported and new settings are included in encrypted backup. New integration/API/backup tests added. Schedule updates do not activate outbound or assistant switches. Android editor and per-worker settings integration remain separate. CI and device tests pending; never deploy without backup.

### 2.5 APK settings and employee account editor
Moved local worker management, web accounts/sync, WhatsApp schedule editor and diagnostics to Ayarlar → Çalışanlar. Ekip retains read-only workforce figures, approvals, leave and calendar. Settings first five entries now company/worker/customer/expense/theme; backup, Billit and app info unchanged. Customer list shows hourly rate and existing edit/proforma controls; contract storage not yet implemented. Schedule editor uses same six-clock constraints as Node and native clock picker, displays today vs scheduled changes, updates via revision-checked admin API. Account editor can change phone, language, work days and deactivate/reactivate without deleting historical records; consent stays employee-controlled. Server checks duplicate phones and clears pending WhatsApp sessions on language change. UI/server regression tests added. Requires matched APK/server build; live service unchanged. CI/device validation pending. Pending: manager entry edit/cancel/correction workflow, interactive WhatsApp, project assignment review, contract storage, safe test-data cleanup.

### 2.5 pending work review and cancellation
Manager can revise date, project, start, end, break and note without approving, send back with reason, or cancel with reason. Cancellation is a terminal status with retained entry/audit/receipt photos, releases receipt associations, and is excluded from overlap, reminder and weekly signature eligibility. Database schema 5 replaces only old status check; v3/v4 backups still accepted. Approval and saves check both site and synced APK work; Android checks unsynced local hours before approval where worker/project resolves, then imports only approved rows with existing idempotent logic. Added history and revision-aware APK editor, project/customer labels and tests. Fixed a legacy duplicate-phone test to seed pre-existing duplicate directly, without weakening API guard. Actual CI and device tests pending; no deployment. Worker identity is immutable during review to preserve ownership and attached receipts. No automatic WhatsApp correction notification yet; reason visible in staff portal.
