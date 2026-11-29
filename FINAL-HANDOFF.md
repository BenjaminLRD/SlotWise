# SlotWise: final handoff (25 November 2026)

SlotWise is a university resource-reservation and queue-management platform (UCS553 Enterprise Web Application mini project,
Thapar Institute of Engineering & Technology, Patiala). Students: Rohandeep Singh (1024170087), Gulnaz Singh (1024170109),
Lalramdina Zadeng (1024170084). Submitted to: Nardeep Singh. This file contains no passwords and no secret-file contents.

## 1. Summary and architecture

A **modular monolith**: one Spring Boot application (not microservices). The browser gets server-rendered Thymeleaf pages and a REST/JSON
API (`/api/v1`). Layers: Spring Security filter chain (server-side sessions, CSRF, per-organization roles) -> Spring MVC controllers ->
business services (`@PreAuthorize` authorization, transactions) -> Spring Data JPA/Hibernate repositories -> PostgreSQL 17, with the schema
versioned by Flyway (migrations V1 to V6). Modules: identity, organization, resource, reservation, waitlist, notification, analytics, campus
(Thapar demonstration), web. Details: `report\SlotWise_Project_Report.pdf` (Chapters 2 and 3).

## 2. Technology stack

Java 25, Spring Boot 4.2.0 (MVC, Data JPA, Security, Validation), Thymeleaf, Bootstrap 5, plain JavaScript (calendar and campus map, no
framework), PostgreSQL 17, Flyway, BCrypt, JUnit 5, Maven wrapper. `Dockerfile`, `docker-compose*.yml` and a GitHub Actions workflow exist in
the repository but were **not executed** (see section 6).

## 3. Major features

Organizations, memberships and roles (USER, RESOURCE_MANAGER, ADMIN); resources with weekly schedules, maintenance periods and booking policies;
transactional reservations with idempotency keys, conflict protection and cancellation; a database-backed FIFO waitlist with timed offers and
a background sweep; in-application notifications; analytics with CSV export; a weekly calendar; a shared pager (First/Previous/Next/Last);
the Thapar demonstration (21-marker campus map in one white style, 16 hostels, 100 resources in Asia/Kolkata); and an opt-in showcase
generator for illustrative waitlist queues.

## 4. Reservation concurrency and waitlist design

Every booking runs in one transaction that first takes a row lock on the resource (`SELECT ... FOR UPDATE`), applies the policy rules,
and then inserts; PostgreSQL's **exclusion constraint** over time ranges (`btree_gist`, `tstzrange`) makes overlapping CONFIRMED/OFFERED
reservations impossible even if application code were wrong. Retries are made safe by client idempotency keys. The waitlist is **not an
in-memory queue**: entries are rows of `waitlist_entries` read in the order `created_at, id` (made strictly increasing per resource); offers
are temporary holds (reservation status OFFERED) that expire after a configurable time (default 10 minutes); the lock order is resource,
then waitlist entries, then reservations, so booking, cancellation and promotion cannot disagree.

## 5. Security and tenant isolation

Server-side sessions, CSRF protection, BCrypt (10 to 72 byte password rule), a sign-in throttle (in memory), security headers and a CSP.
Roles are per organization and looked up on every request (not cached in the session). Object access is checked by the service layer
(`@PreAuthorize`); an object of another organization is reported as not found. API errors are RFC 9457 problem documents. The `prod`
profile refuses unsafe settings, including the Thapar seed switch.

## 6. Test evidence and its limits

Executed on 25 November 2026 on a copy of the final source:

| Category | Result |
|---|---|
| Java unit tests | **310 passed, 0 failed, 0 skipped**, in each of `Asia/Kolkata` and `America/New_York` |
| Java integration tests | **549 passed, 0 failed, 0 skipped**, in each of those two zones, against a disposable database in the local PostgreSQL 17 (external-database setting; **not Testcontainers**) |
| Browser JavaScript specs | **112 / 112** (calendar 37 and campus map 19, at each of 1280 px and 390 px) |

Also done: scratch-restore rehearsals of each release (state-changing workflows only there) and live **read-only** checks with row-level
database comparison (0 differences after each deployment). **Not done / unverified:** Docker image and Compose, Testcontainers, GitHub Actions,
multi-instance operation, any production or LAN/internet deployment, and the packaged jar was not itself the subject of the Maven runs (it was
built from the same source copy and verified by hash and rehearsal). The production smoke script (`scripts/smoke.sh`, 25/25) is an earlier recorded
result and was not re-run. Test counts per category are separate evidence and are not summed. The project has **no Git repository**.

## 7. Running the local demo

URL: **http://localhost:8080** (served on 127.0.0.1:8080). Run from the project folder in PowerShell:

```powershell
.\scripts\local-demo.ps1 Status    # is it running?
.\scripts\local-demo.ps1 Start     # database + application (loopback only)
.\scripts\local-demo.ps1 Stop      # application first, then database; data is kept
```

Never use `Reset` (it deletes the demo database) or `Seed` on the live demonstration. The demo account emails are in `README.md` and `docs\showcase-runbook.md` (fictional, local only). **No password is written in the repository:** the seed
script and the Thapar seeder require a password supplied locally (`SLOTWISE_DEMO_PASSWORD` / `SLOTWISE_CAMPUS_THAPAR_DEMO_PASSWORD`); the Thapar and showcase
credentials are in restricted files under `.tools\secrets\` and are intentionally not reproduced here.

## 8. Warning: loopback only

The demonstration listens on **127.0.0.1** (application port 8080, PostgreSQL port 54330 on loopback). It is **not publicly deployed**, has no
TLS proxy and must not be exposed to a LAN or the internet in this configuration.

## 9. Thapar inventory is illustrative; guest-room requests are simulated

Only some Thapar facilities are named in public pages (Appendix B of the report). The **32 hostel guest rooms (two in each of 16 hostels)** are
illustrative demonstration inventory, not real hostel data. A guest-room request runs through the ordinary reservation engine and is stored as
`CONFIRMED`, but it is labelled **simulated** throughout the web interface, and the API adds `simulated` and `displayStatus` (server-derived
presentation metadata, not a separate status; a client that ignores them still sees CONFIRMED). **No hostel office is contacted and there is no
hostel-office approval integration.**

## 10. Known limitations

Single-instance design (sessions and sign-in counters in memory); no e-mail/SMS notifications; hard process stop on Windows; Thapar figures are a
demonstration built from public pages plus clearly labelled illustrative data; the Hostel E, G and F markers carry no hall name and FRG is placed on
the building marked in the FR block of the supplied map (positions measured from the owner's marked copy); screenshots are 800 px wide.
Report Appendix C lists screens that were not captured (manager's own sign-in view, student map view, Swagger UI/409 response, 375 px calendar,
maintenance conflict, offer expiry, container/CI runs).

## 11. Deliverables (absolute paths)

* Report (editable): `E:\apps\Java project\report\SlotWise_Project_Report.docx`
* Report (PDF, 75 pages): `E:\apps\Java project\report\SlotWise_Project_Report.pdf`
* Presentation: `E:\apps\Java project\presentation\SlotWise_Presentation.pptx`
* Presentation PDF: `E:\apps\Java project\presentation\SlotWise_Presentation.pdf`
* Teleprompter script: `E:\apps\Java project\presentation\TELEPROMPTER-SCRIPT.md`
* Screenshots: `E:\apps\Java project\report\screenshots\` (files `n01` to `n10` are the 25 November 2026 live read-only captures)
* This file: `E:\apps\Java project\FINAL-HANDOFF.md`
* Engineering handoff and deployment evidence (read only): `E:\apps\Java project\.tools\release-candidate\`; backups under `E:\apps\slotwise-backups\`

## 12. Viva demonstration sequence (about 8 minutes)

1. Open http://localhost:8080, sign in as a member; browse resources and the availability page; point out the **Book a time** button and the pager.
2. Open a resource calendar; select a free time; show the booking rules panel (do not submit on the live demo; use a scratch run if a booking must be shown).
3. Explain conflict protection: lock, transaction, exclusion constraint (report Section 3.4.5, Figure 4.12 for the conflict message).
4. Explain the FIFO waitlist with timed offers (report Section 3.4.6; Figures 4.13 to 4.18).
5. Open the Thapar organization -> Campus map: 21 white markers; click Hostel K and show the two illustrative guest rooms and the simulated-request notice.
6. Open the existing guest-room reservation in *My reservations* (administrator demo account): the **SIMULATED REQUEST** badge versus an ordinary CONFIRMED reservation.
7. Show the API: `/api/v1/reservations/{id}` for the guest-room reservation (`status: CONFIRMED`, `simulated: true`, `displayStatus: SIMULATED REQUEST`) and an ordinary one (`simulated: false`).
8. Show the administrator analytics page, then state the test evidence honestly (section 6) and what was not verified.
