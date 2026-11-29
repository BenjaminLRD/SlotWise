# SlotWise: 5-minute presentation, teleprompter script

**Project:** SlotWise: Smart Resource Reservation & Queue Management Platform  
**Presenters:** Rohandeep Singh (1024170087), Gulnaz Singh (1024170109), Lalramdina Zadeng (1024170084)  
**Submitted to:** Nardeep Singh, Thapar Institute of Engineering & Technology, Patiala  
**Pace used for timing:** 145 words per minute (calm, natural delivery). Read it aloud once with a timer before the evaluation.

---

## Slide 1: SlotWise

**Presenter:** Rohandeep Singh  
**Estimated speaking time:** 0:22 (52 words)

> Good morning, everyone. We are Rohandeep, Gulnaz and Lalramdina, and this is SlotWise: a platform that lets universities share labs, rooms and equipment without clashes or chaos. In the next five minutes we will show the problem, how SlotWise solves it, and what makes it reliable underneath. So, what goes wrong today?

*Transition into the next slide (already included above):* "So, what goes wrong today?"

*Speaker reminder (do not read out):* Supervisor: Nardeep Singh. Course UCS553 Enterprise Web Application, Thapar Institute of Engineering & Technology, Patiala.

---

## Slide 2: The Problem → Our Solution

**Presenter:** Rohandeep Singh  
**Estimated speaking time:** 0:31 (76 words)

> Today, booking a shared room often means a paper register, a spreadsheet or a chat group. Requests are scattered. Two people can be promised the same slot. A cancelled slot is noticed late, and nobody can see what is really free. SlotWise replaces all of that with one shared calendar: bookings that cannot clash, a fair waiting list, and availability you can see at a glance. Let us see what that looks like for a user.

*Transition into the next slide (already included above):* "Let us see what that looks like for a user."

*Speaker reminder (do not read out):* Left panel: the four pains. Right panel: the matching SlotWise answer. No production claims.

---

## Slide 3: How SlotWise Works

**Presenter:** Rohandeep Singh  
**Estimated speaking time:** 0:29 (69 words)

> A member browses the resources of their organization, checks the calendar, picks a time, and gets an instant confirmation. If that time is already taken, they can join a waitlist for exactly that slot. When someone cancels, SlotWise automatically offers the freed slot to the first person in line, who has ten minutes to accept. No phone calls, no chasing. Over to Gulnaz, to show what makes this dependable.

*Transition into the next slide (already included above):* "Over to Gulnaz, to show what makes this dependable."

*Speaker reminder (do not read out):* All screens are real screenshots from a scratch run of the release-candidate build (24 Nov 2026). The ten-minute offer window is the default and is configurable.

---

## Slide 4: System Architecture

**Presenter:** Gulnaz Singh  
**Estimated speaking time:** 0:33 (80 words)

> SlotWise is a modular monolith: one Spring Boot application written in Java, not a set of microservices. The browser gets pages rendered by Thymeleaf. Spring Security checks who you are and your role in each organization. Business rules sit in services, JPA and Hibernate talk to PostgreSQL, and the schema is versioned with Flyway. Because it is one application, a booking and a waitlist update can happen in a single transaction. That brings us to the hardest problem: double bookings.

*Transition into the next slide (already included above):* "That brings us to the hardest problem: double bookings."

*Speaker reminder (do not read out):* Diagram is Figure 2.1 of the report. Java 25, Spring Boot 4.2.0, PostgreSQL 17. Sessions are server-side and held in memory, so the application is designed to run as a single instance; multi-instance operation was not verified.

---

## Slide 5: The Engineering Highlight

**Presenter:** Gulnaz Singh  
**Estimated speaking time:** 0:41 (100 words)

> Imagine Alice and Bob press book for the same room at the same moment. First, SlotWise locks that resource in the database, so their requests are handled one after the other. Then the booking runs as one transaction. And finally, PostgreSQL itself has an exclusion constraint on time ranges: it refuses any two active reservations that overlap, even if our own code had a bug. So Alice gets the slot, and Bob is told it is taken and can join the waitlist. When Alice cancels, the first person in the queue gets the offer automatically. Lalramdina will show this running.

*Transition into the next slide (already included above):* "Lalramdina will show this running."

*Speaker reminder (do not read out):* Constraint: ex_reservations_no_overlap (btree_gist, tstzrange, half-open interval). Tested earlier with 50 simultaneous requests against real PostgreSQL (recorded result, not re-run). Retries are made safe with idempotency keys.

---

## Slide 6: See It in Action

**Presenter:** Lalramdina Zadeng  
**Estimated speaking time:** 0:28 (68 words)

> Here it is in the application. The calendar shows free, booked and maintenance time in the resource's own time zone. When Bob asks for Alice's slot, he gets a clear message instead of a double booking. And administrators see analytics, such as utilization and waitlist conversion, with a CSV export that contains no personal data. To make this realistic, we also built a demo for our own campus.

*Transition into the next slide (already included above):* "To make this realistic, we also built a demo for our own campus."

*Speaker reminder (do not read out):* Analytics figures on screen are from demonstration data on the scratch installation, not a real organization.

---

## Slide 7: Thapar University Demonstration

**Presenter:** Lalramdina Zadeng  
**Estimated speaking time:** 0:47 (114 words)

> To make this realistic, we built a demonstration organization for Thapar Institute, with an interactive campus map. It has twenty-one markers, all in one clear white style, and sixteen of them are hostels. Each hostel opens two illustrative guest rooms. These rooms are demonstration inventory, not real hostel data. A guest-room request is only a simulation: it is saved by the ordinary reservation engine, but every page labels it as simulated, and no hostel office is contacted. The API says the same with a simulated flag and a display status, while the real status stays confirmed. Library rooms and lab names come from public pages; many counts are illustrative. So, what did we achieve?

*Transition into the next slide (already included above):* "So, what did we achieve?"

*Speaker reminder (do not read out):* 100 seeded resources (72 original + 28 added illustrative hostel guest rooms; Hostels I and N already had two each). 16 hostels: B, C, D, E, F, G, H, I, J, K, L, M, N, O, FRA, FRG. Hostel guest-room requests use the ordinary reservation engine and are stored as CONFIRMED; simulated and displayStatus are server-derived presentation/API metadata, not a separate status; a client that ignores them still sees CONFIRMED. No hostel-office approval integration exists. Public pages state 13 library discussion rooms and a seminar hall; the floor allocation and seminar-hall capacity are not independently verified. CSED public pages list 33 laboratories while only 5 programming labs are seeded. The seed is opt-in and off by default; the production profile forces it off.

---

## Slide 8: Results, Impact & Thank You

**Presenter:** Lalramdina Zadeng  
**Estimated speaking time:** 0:33 (79 words)

> In short: reservations are protected by the database itself, the waitlist runs automatically, each organization's data stays separate by role, and administrators get real usage analytics. On testing, we ran three hundred and ten unit tests and five hundred and forty-nine integration tests, with no failures and none skipped, under both Asia Kolkata and America New York time zones, plus one hundred and twelve browser checks at desktop and phone widths. Docker, Testcontainers and GitHub Actions were not run.

**Presenter:** Gulnaz Singh  
**Estimated speaking time:** 0:10 (25 words)

> We have not deployed to production; this is a verified prototype. SlotWise: smarter access to shared resources. Thank you, we are happy to take questions.

*End of presentation: stay on this slide for questions.*

*Speaker reminder (do not read out):* Counts executed on 25 November 2026 on a copy of the final source: Maven 310 unit + 549 integration tests, 0 failures, 0 skipped, in each of Asia/Kolkata and America/New_York (integration tests ran against a disposable database in the local PostgreSQL 17, not Testcontainers); JavaScript 112/112 (calendar 37 and campus map 19 at each of two widths). Do not add the categories together. The production smoke script (25/25) is an earlier recorded result and was not re-run. Docker/Testcontainers and GitHub Actions were not run in this environment; the application is not deployed to production and multi-instance operation was not verified.

---

## Timing summary

| Slide | Presenter | Speaking time |
|---|---|---|
| 1 | Rohandeep Singh | 0:22 |
| 2 | Rohandeep Singh | 0:31 |
| 3 | Rohandeep Singh | 0:29 |
| 4 | Gulnaz Singh | 0:33 |
| 5 | Gulnaz Singh | 0:41 |
| 6 | Lalramdina Zadeng | 0:28 |
| 7 | Lalramdina Zadeng | 0:47 |
| 8 | Lalramdina Zadeng (results) and Gulnaz Singh (closing) | 0:43 |

**Total speaking time:** 4:34  
**With 3 seconds for each of the 7 slide changes:** 4:55  
**Limit:** 5:00. Margin: about 0:05.

### Speaking share

| Presenter | Slides | Speaking time |
|---|---|---|
| Rohandeep Singh | 1, 2, 3 (introduction, problem, user journey) | 1:22 |
| Gulnaz Singh | 4, 5 and the closing words of 8 (architecture, engineering highlight, close) | 1:25 |
| Lalramdina Zadeng | 6, 7 and the results part of 8 (demo, Thapar campus, results) | 1:48 |

Each person speaks one coherent block; the only mid-slide hand-over is on the final slide, from the results to the closing words.

## Honesty checklist (what we do and do not claim)

- SlotWise is a **modular monolith**, not microservices; it is **not deployed to production**.
- Test figures are **separate categories** and are never added together: **310 unit and 549 integration tests, 0 failures and 0 skipped, in each of Asia/Kolkata and America/New_York** (executed 25 November 2026 against a disposable local PostgreSQL database, not Testcontainers), and **112/112 browser JavaScript checks** (calendar 37 and campus map 19, at each of two widths). The production-profile smoke test (25/25) is an earlier recorded result and was not re-run for the final release.
- If asked about deployments: each release was rehearsed on a scratch restore of a fresh cold backup, then the live database was compared row by row (0 differences); live checks were read-only.
- Docker/Testcontainers and GitHub Actions were **not run** in our environment; multi-instance operation was **not verified**.
- The Thapar organization is a **demonstration**, not an official university system. Public pages confirm 13 library discussion rooms, a seminar hall and named CSED labs; library seats, ELC rooms and the **32 hostel guest rooms (two in each of 16 hostels) are illustrative**. A guest-room request is a **simulation**: it uses the ordinary reservation engine (stored as CONFIRMED), the interface and API label it simulated, and no hostel office is contacted or approves anything.

## Likely questions (short answers)

- **Why a monolith?** Booking and waitlist changes must succeed or fail together; one process and one database transaction makes that simple and reliable.
- **What if two people click at the same millisecond?** The resource row is locked, and PostgreSQL's exclusion constraint refuses any overlap; only one booking is saved.
- **Does the waitlist survive a restart?** Yes. The queue is stored in the database and a background sweep releases expired offers.
- **Is the Thapar data real?** Only what public pages confirm; the rest is clearly marked illustrative.
- **Can a student really book a hostel guest room?** No. The 32 guest rooms are illustrative demo inventory. A request is a simulation: it is saved by the ordinary reservation engine as CONFIRMED so that conflict protection can be shown, but every page and the API (simulated, displayStatus) say it is simulated, and no hostel office is contacted.
- **Why does the API still say CONFIRMED?** The stored status drives conflict protection and is unchanged; simulated and displayStatus are extra, server-derived fields. A client that ignores them still sees CONFIRMED.
