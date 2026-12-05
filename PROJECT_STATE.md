# Werkbon 2.4 development checkpoint

Branch: `werkbon-2.4-calendar-weekly-signatures`.
Base checkpoint: `884bbe3e5d073d433203eafa6fc65ab6e06fd4b8`.

## Saved implementation
- Staff calendar, manual leave/absence requests, BE/NL holiday markers, four staff tabs, weekly/monthly reports, individual profile language and per-project weekly touchscreen signatures.
- Default staff hours: 07:00–15:45, break 45 minutes; recent project selected and promoted in selector.
- APK team panel: review pending leave requests with revision-checked explicit approve/reject.
- Signed PDF: admin-only project/week signature bundle, compare the exact local worker/project/date/start/end/break multiset and image SHA-256, then render labelled signature pages; explicitly unsigned PDF remains available.
- Signature digest now survives an unchanged site-to-APK import; older hashes are accepted only when still matching. An invalid signature requires re-signing.

## Not yet verified or finished
- Check GitHub Actions for the commit that contains this checkpoint. Do not equate APK build success with device or live-server testing.
- Run end-to-end staff leave, signature, approval, sync, local edit invalidation, PDF rendering and unsigned/offline regression tests on a test deployment.
- WhatsApp inbound text, conversation state, localized outbound prompts, intent extraction, clarification/confirmation and submission to the existing leave/time approval queues remain to be implemented. Do not enable live sending before credentials, consent, template approvals and sandbox tests.
- Finish remaining hard-coded UI translations and verify BE/NL holiday presentation and project selector edge cases.
- Existing production deployment and main branch must remain unchanged until explicitly released.

## Handoff
Read this file and inspect the latest branch head and workflow runs before continuing in a new chat. Record each tested milestone and pending work here; do not put credentials, employee data, or private customer information in this repository.
