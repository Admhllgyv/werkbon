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
- `d23592b`: APK team calendar, BE/NL informational holiday markers, admin-only linked employee leave and submitted receipt history. Check run 47551085619 for actual test results.
- Current follow-up fixes a release-critical defect: Node's build script copied legacy Python UI over the newer staff portal. Node now preserves its own app/index/styles, checks required assets and tests served 2.4 screens. Adds versionName 2.4, versionCode 26 and a standalone Hostinger test ZIP artifact after server tests. Verify this commit's CI before any installation.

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
