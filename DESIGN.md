# Approved design reference policy

The original interactive HTMLs are private project materials with illustrative employee/customer and compensation information. This repository is public at the time of handoff. Do not add them here while public. The owner has a separate private ZIP with original bytes. Use only a private authorized workspace or private repository for them, not public CI artifacts.

Expected private files under design-reference/:
- ADM_Technics_APK_Prototip_Final(2).html — SHA256 19c9656f0f1d617e1fd208790445be836383db48c1d1a6bf40f6514ce1fb382a
- ADM_Technics_Portal_Prototip_02.html — SHA256 c94b2f0c9ee40dda691bc571ed2dfdb566db15e2f1e6e5073b3c45cc29e45cc1

These are the final visual references, not older Portal_Prototip.html. Never use docs/EKRANLAR.html as a substitute for the approved reference. Verify hashes before comparison. No fixture data, example payroll, demo labels or fake provider statuses in production.

Design: navy/orange, company logo, fixed consistent header and bottom navigation, eight equal APK tracks (Home/Werkbon/Summary/Team/Projects/Proforma/Invoices/Settings), shared period buttons and spacing; three portal tracks plus permitted Timewax first tab. Day cards and summaries match reference; approved differences due to safety, live data and accessibility are explicit. Reference APK at 393x820: nominal 72px header, 70px bottom nav, 12px horizontal padding, 82px logo. Native accessibility sizing, small screen and larger font must remain usable. Use common components, not per-screen hacks. Check actual screenshots of all main pages, settings, pay editor, calendar/day details, document actions, permission states and no-data/error states. Portal must have equal tab geometry in all relevant languages/widths, no navigation shifts, clipping or unreachable last rows. Confirm browser captures have decoded logo. Do not copy private design values into screenshots for public CI.

## Customer-facing PDF reference
The approved Industrial V2 Werkbon (four-page example) and Proforma (one-page example) are separate from the APK/portal HTML visual references. Exact originals are included in the owner's private transfer archive. See PDF_ACCEPTANCE.md for file hashes and acceptance criteria; do not generate a different design or substitute screenshots from a previous prototype.
