# Thapar Institute campus demo: resource inventory and sources

The demonstration organization **Thapar Institute of Engineering & Technology (TIET), Patiala Campus** (`tiet-patiala`) is
built from public information plus clearly labelled demonstration data. This document says which is which. **It is not an
official TIET inventory and SlotWise has no integration with TIET.**

* Research performed: **November 23, 2026** (official pages as they were read on that day).
* Nothing was copied from a student or staff record.

**Evidence labels used in this document** (every claim carries exactly one):

| Label | Meaning |
|---|---|
| **[R]** | Read directly from the official page by the author, on the research date or in the Nov 24 audit |
| **[S]** | An official page or PDF seen **only through a search-result summary**; not opened by the author |
| **[B]** | Supplied by the project owner in the brief (including the library floor-wise PDF, which the browser would only download and which was **not opened**); not independently re-checked |
| **[M]** | Read from the owner-supplied campus map |
| **[I]** | An inference, not stated by any source |
| **[D]** | Illustrative demonstration data, invented for the demo |
| **[?]** | Unknown / not publicly confirmed |

## 1. Research inventory

| Facility | Verified count | Source | Confidence | Demo treatment |
|---|---:|---|---|---|
| Library Group Discussion (GD) rooms | **13** stated **[R]**; floor-wise document places 11 (1 + 2 + 3 + 5) **[B]**; floors of the other 2 **[?]** | Library services page; Annexure XIV (brief) | High for the count 13; **the floor allocation is not independently verified** | 13 bookable: 11 on floors taken from the brief, 2 labelled "floor not confirmed" |
| Library seminar hall | **1, 80 seats** (hall **[R]**; "80" and "third floor" **[B]**) | Library services page; brief | High that a hall exists; the 80-seat figure and its floor come from the brief | 1 bookable, capacity 80 |
| Presentation Practice Room | 1, second floor **[B]**; student eligibility **[I]** from the library page's "special facility ... so that students can practise" **[R]** | Annexure XIV (brief); library services page | Medium | 1 bookable, capacity is a demo value **[D]** |
| Faculty Discussion Room | 1 (first floor, per brief) | Annexure XIV (per brief) | Medium | **Not offered**: faculty eligibility cannot be enforced by the booking engine |
| Library seating | "over eight hundred" seating capacity **[S]**; older pages differ **[?]** | Library profile page | Variable; **not a reservable-seat inventory** | **Illustrative [D]**: 10 seats on each of 4 floors (40). None of the 40 seat identifiers or counts is real |
| Library floors | **5-storey building** **[S]**; fourth floor holds server room, photocopy room and bound volumes **[B]**; photocopy service on the fourth floor **[R]** | Library profile page; library services page; Annexure XIV (brief) | Medium | Seats are *offered* on the ground to third floors only (**[D]**); the page says the building has five storeys, so four seating floors is **not** a claim about the building |
| CSED laboratories | **33 laboratories, 7 categories, 839 computing systems, 115 PG activity seats** on the CSED computing-facilities page **[R]**; the CSED home page says 27 UG/PG + 15 research/doctoral labs (=42) **[B]** | CSED computing facilities page; CSED home | High for each page; the two pages **disagree** (33 vs 42) and the reason is not published | **Only 5** Programming Labs (L007, L008, L010, L011, L208) are seeded; the other 28 (or 37) are **not** bookable here, and no research, security, HPC, doctoral or data-centre space is offered |
| ELC rooms | **Not published [?]**; no official room count or list exists in what was found | ECE/ME ELC pages, ELC activity page **[S]** | Unknown | 2 **illustrative [D]** project rooms; **no ELC room count is claimed**; specialist ELC labs deliberately excluded |
| Hostel guest rooms | **Not published [?]** (neither total nor per hostel) | Hostels page **[R]**; Girls Hostel page **[R]** | Unknown | 2 per hostel for the two hostels whose pages mention guest rooms, **illustrative [D]**; four is **not** a real count; every page says "Simulated request" |
| LT / LP spaces | LT101 named **[S]**; LP-101, 102, 103 named **[S]**; LP-110, 111 **[M]** only; **no official total [?]** | ELC activity page; Counselling Cell report 2024; campus map | Medium for the names, none for capacities | 6 resources with demo capacities **[D]**; no further rooms invented |

## 2. Verified facts and their sources

| # | Fact | URL |
|---|---|---|
| V1 **[R]** | The library provides "13 dedicated Group Discussion Rooms and a Seminar Hall" with LED projector, automated screen, sound system, microphones; a special facility lets students practise appearing before the public; photocopy service on the fourth floor | https://cl.thapar.edu/libservice.php |
| V2 **[S]** | The library building is five-storied; the profile mentions "over eight hundred" seating capacity | https://cl.thapar.edu/libprofile.php (via search result; seat figure not used as a count) |
| V3 **[B]** | Floor-wise GD rooms: ground 1; first 2 + Faculty Discussion Room; second 3 + Presentation Practice Room; third 5 + Seminar Room; fourth floor services | https://www.thapar.edu/upload/files/Annexure-XIV%20%28Library%29.pdf (**[B]: supplied in the brief; the PDF was not opened**) |
| V4 **[R]** | CSED computing facilities: 33 laboratories, 7 categories, 839 systems, 115 PG activity seats; named labs with rooms and system counts, e.g. Programming Lab I: room L007, Level 00, CS Block, 30 systems; II: L008, 30; III: L010, 28; IV: L011, 28; V: L208, Level 02, 30 | https://csed.thapar.edu/pages/computing-facilities |
| V5 **[B]** | CSED reports 27 UG/PG + 15 research/doctoral laboratories and a data centre (per brief) | https://csed.thapar.edu/ |
| V6 **[R]** | Hostel Guest Room Booking Facility: for female guests; allotted only on a genuine need basis, subject to availability and approval by the concerned authority; intended primarily for medical or emergency situations, not routine stays; requests go through a dedicated online portal | https://www.thapar.edu/students/pages/hostels |
| V7 **[R]** | The Girls Hostel page mentions guest rooms for visitors/parents in the entries for **Ira Hall (Hostel I, capacity 436)** ("air-conditioned guest rooms, allowing parents and guardians to stay") and **Ananta Hall (Hostel N, capacity 500)** ("Guest rooms are available for visitors"); the other girls' hostel entries on that page do not mention guest rooms; it gives **no room counts** | https://www.thapar.edu/students/pages/girls-hostel |
| V8 **[S]** | An experiential-learning activity was held in lecture room **LT101, Learning Centre** | https://www.thapar.edu/academics/departments/elc-activity4 (via search result) |
| V9 **[S]** | A first-year activity was held in **LP-101, 102 and 103** (August 2024); LP-101 is not described further | Counselling Cell annual report (TICC): https://www.thapar.edu/upload/files/TICC%20Annual%20Report%20June.pdf (via search result) |
| V10 **[S]** | The ECE department has one laboratory set up for ELC activities (PCB prototyping and related equipment); the Central Workshop supports the ELC's fabrication needs | https://eced.thapar.edu/pages/experiential-learning-centre ; https://med.thapar.edu/pages/experiential-learning-centre (via search results) |
| V11 **[M]** | The campus map labels **LT**, **LP 101-103**, **LP 110-111**, **LIBRARY**, **CS BLOCK** (department table: CSED = CS Block), **HOSTEL I IRA HALL** and **HOSTEL N ANANTA HALL** | the supplied FROSH 2024 map (project owner) |

## 3. Conflicts and how the demo treats them

* **GD rooms, 13 vs 11.** The service page says 13; the floor-wise document accounts for 11 ordinary rooms plus a faculty room
  and a practice room. The demo creates **13** and places 11 by floor; the other two are named *"GD Room 12/13 (floor not
  confirmed)"* and say so in their description. No claim is made about where they are.
* **Library seats.** Older and newer pages quote different capacities and none is a reservable-seat inventory, so the 40 seats
  are **illustrative** and every seat says so. The demo never states the real seating capacity as seats.
* **CSED labs, 33 vs 42.** Two official pages give different totals. The demo does not use either as a count of bookable rooms.
* **Guest-room policy.** The main hostels page restricts the facility to female guests and to medical or emergency need. A newer
  mirror (`updated.thapar.edu`, found by search, not opened) describes it as serving students, faculty and staff for official
  guests. The demo follows the main page's restrictive wording and tells the user the pages differ.
* **"LT" and "LP".** The official pages used here do not define either abbreviation. "LT" is read as lecture theatre **[I]**
  (LT101 is used as a lecture room); "LP" is used only as the label of rooms named LP-101 etc. **No expansion of LP is
  claimed.** LP-101 to LP-103 are named in an official report **[S]**; **LP-110 and LP-111 and the places of the "LP" blocks on
  the map are known only from the supplied map [M]**; that LT101 stands at the map's "LT" building is an inference **[I]**.

## 4. What the demo creates

Organization: `tiet-patiala`, **time zone `Asia/Kolkata`**, all 100 resources in `Asia/Kolkata` (72 original resources + 28 added illustrative hostel guest rooms; see the last section). The seeded counts are tested
against the database (category by category).

**Why 72 original resources and not 71.** 40 seats + 13 GD rooms + **1 Presentation Practice Room** + 1 seminar hall + 6 lecture spaces (LT101 and
five LP rooms) + 5 CSED labs + 2 ELC rooms + 4 guest rooms (Hostels I and N) = **72**; two illustrative guest rooms in each of 14 more hostels bring a fresh seed to **100**. A tally that leaves out the Presentation Practice Room
gives 71. By category in the database: Library seat 40, Library discussion room 14 (13 GD + the practice room), Seminar hall 1,
Lecture theatre 1, Lecture room 5, CSED lab 5, ELC space 2, Hostel guest room 32 (4 in the original 72). Also created in a fresh database: 9 accounts
(the administrator, if absent, 5 managers, 3 students), 9 memberships, 72 booking policies, 72 manager assignments and 434
weekly opening rows (6 days for most resources, 5 for the ELC rooms, 7 for the guest rooms).

| Group | Resources | Evidence | Capacity |
|---|---|---|---|
| Library seats (category `Library seat`) | 40: `Seat G-01..10`, `F1-01..10`, `F2-01..10`, `F3-01..10` | **Illustrative [D]**: not the real seat inventory; ground to third floors only, though the building has five storeys | 1 each |
| Library GD rooms (`Library discussion room`) | 13: `GD Room G-1`, `1-1`, `1-2`, `2-1..2-3`, `3-1..3-5`, plus 12 and 13 (floor not confirmed) | Count **[R]**; floors for 11 **[B]**, for 2 **[?]**; room labels **[D]** | demo value 6 **[D]** |
| Presentation Practice Room | 1 | Existence and floor **[B]**; student eligibility **[I]** | demo value 8 **[D]** |
| Library Seminar Hall (`Seminar hall`) | 1, third floor | Hall **[R]**; third floor **[B]** | **80** (**[B]**, consistent with the brief; the services page gives no number) |
| Lecture theatre | `LT101` | Name and place **[S]**; association with the map's "LT" building **[I]** | demo value 150 **[D]** |
| Lecture rooms | `LP-101`, `LP-102`, `LP-103`, `LP-110`, `LP-111` | 101-103 **[S]**; 110, 111 **[M]** only; the meaning of "LP" **[?]** | demo value 60 **[D]** |
| CSED labs (`CSED lab`) | `Programming Lab I (L007)`, `II (L008)`, `III (L010)`, `IV (L011)`, `V (L208)` | Names, rooms, system counts **[R]**. Five of 33 (or 42) labs: **the rest are not bookable here** | = system count (30, 30, 28, 28, 30) |
| ELC spaces (`ELC space`) | `ELC Project Room A`, `B` (illustrative) | **Illustrative [D]**; TIET publishes no ELC room list or count **[?]** | 12 **[D]** |
| Hostel guest rooms (`Hostel guest room`) | `Ira Hall Guest Room 1, 2`, `Ananta Hall Guest Room 1, 2` (illustrative) | Hostels' guest rooms **[R]**; **the number 2 per hostel (4 in all) is [D], not a real count** | 2 **[D]** |

**Deliberately not created:** the Faculty Discussion Room (faculty eligibility), CSED research/security/HPC/doctoral/PG
research labs and the data centre, the ECE ELC prototyping lab and the Central Workshop (specialist equipment), and any
lecture theatre or classroom beyond those named. These need an approval or eligibility model that SlotWise does not have.

### Demo configuration (assumptions, **not TIET policy**)

| Group | Open | Duration (min-max, step) | Advance / notice / cancel | Per person |
|---|---|---|---|---|
| Seats | Mon-Sat 08:00-20:00 | 60-240, 30 | 7 days / 15 min / 15 min | 1 per seat |
| GD rooms | Mon-Sat 08:00-20:00 | 30-120, 30 | 7 days / 15 min / 30 min | 2 |
| Practice room | Mon-Sat 08:00-20:00 | 30-60, 30 | 7 days / 15 min / 30 min | 1 |
| Seminar hall | Mon-Sat 09:00-18:00 | 60-240, 30 | 30 days / 24 h / 4 h | 2 |
| LT / LP | Mon-Sat 08:00-18:00 | 60-180, 60 | 14 days / 2 h / 2 h | 2 |
| CSED labs | Mon-Sat 09:00-17:30 | 60-120, 60 | 14 days / 24 h / 4 h | 1 |
| ELC spaces | Mon-Fri 09:00-17:00 | 60-180, 60 | 14 days / 4 h / 2 h | 2 |
| Guest rooms | every day 00:00-23:59 | 4-23 h, 1 h (**one calendar day: a booking cannot cross midnight**) | 14 days / 12 h / 6 h | 1 |

Library hours are not taken from TIET's published timings page (not read). The per-person limit is **per resource**; the
engine cannot cap how many different seats one student holds. Guest rooms are **instantly confirmed here**, which the real
facility is not: every page that shows a guest room (resource, availability, book, calendar, the reservation confirmation and the map panel) says **"Simulated request"** and why. The engine's opening hours are per calendar day, so an **overnight stay across midnight cannot be booked** (tested: it is refused as outside operating hours); the demo therefore models same-day blocks only.

## 5. People (local demo only)

All created by the seeder with the password **you** supply through `SLOTWISE_CAMPUS_THAPAR_DEMO_PASSWORD` (required, no default; 10 to
72 bytes; applied only to accounts the seed newly creates, so it never changes an existing account's password). The password is never
written in this repository. The accounts are fictional; no real student data is used. **Do not publish these on a
public site.**

| Account | Role in TIET demo | Manages |
|---|---|---|
| `admin@demo.test` (existing) | ADMIN | everything (added as administrator; its other memberships untouched) |
| `librarian@thapar.demo.test` | RESOURCE_MANAGER | all library seats and rooms |
| `lecture.scheduler@thapar.demo.test` | RESOURCE_MANAGER | LT101, LP rooms |
| `csed.coordinator@thapar.demo.test` | RESOURCE_MANAGER | the five Programming Labs |
| `elc.coordinator@thapar.demo.test` | RESOURCE_MANAGER | ELC project rooms |
| `hostel.office@thapar.demo.test` | RESOURCE_MANAGER | guest rooms |
| `student.one` / `.two` / `.three@thapar.demo.test` | USER | nothing (they book) |

## 6. Campus map

The supplied FROSH 2024 map (1200 x 652 px) is stored unchanged at `static/images/campus/thapar-campus-map.webp`. Markers are
`<button>`s (one white style for every marker) placed by **percentage of the original image** (x/1200, y/652), so they stay on their buildings at any size.
A hotspot appears only when the organization has at least one non-inactive resource whose location begins with its building
name. There are 21 markers: 5 non-hostel places and 16 hostels. The first seven positions below were read by eye from the image; the fourteen added hostel positions were measured from the owner's marked copy of the map (centre of each red marking, scaled from 1246 x 676 to 1200 x 652).

| Hotspot | Position (px) | Contains | Evidence for the position |
|---|---|---|---|
| Nava Nalanda Central Library | 886, 366 | seats, GD rooms, seminar hall, practice room | "LIBRARY" label on the map |
| Lecture Theatres (LT) | 836, 323 | LT101 | "LT" label |
| LP 101-103 | 829, 372 | LP-101..103 | "LP 101-103" label |
| LP 110-111 | 905, 274 | LP-110, 111 | "LP 110-111" label |
| CS Block (CSED) | 843, 268 | five Programming Labs | "CS BLOCK" label and the department table |
| Hostel I: Ira Hall | 748, 296 | 2 guest rooms | "HOSTEL I IRA HALL" |
| Hostel N: Ananta Hall | 746, 352 | 2 guest rooms | "HOSTEL N ANANTA HALL" |

The other fourteen hostels (each with exactly two illustrative guest rooms, simulated request) are, in map pixels: K 448,74; L 668,72; E 660,282; G 665,358; M 201,461; J 375,467; H 460,473; D 106,564; C 190,551; O 287,568; B 365,552; F 654,580; FRA 123,357; FRG 120,289. Hostel E, G and F carry no hall name because the map's labels for them are shared or partly covered; FRG was placed on the building marked in the FR block at the owner's direction.

**No hotspot** for the ELC (its location is not marked on the map), or for any building without bookable resources.

## 7. Unknown or unverified

Exact seat capacity and seat inventory of the library; the floors of two GD rooms; capacities of every room above except the
seminar hall and CSED labs; any official count of lecture theatres, LP rooms, ELC rooms or guest rooms; the expansion of
"LP"; the library's current timings; whether the guest-room facility serves faculty and staff.

## 8. Image and branding

The map image was supplied by the project owner (credited FROSH 2024) and is shown with that credit; no TIET logo or other
brand asset is used. If the map is published beyond a local demo its owner's permission should be confirmed.

## 9. Seeding

The seed is Java code (`ThaparDemoSeeder`), additive and idempotent, and refuses to run under the `prod` profile. It runs at
application start only when the property **`slotwise.campus.thapar-demo.enabled=true`** (environment variable
`SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED=true`) is set. Without it the seeder and its runner do not exist at all; the property is
`false` in every shipped configuration and the `prod` profile refuses to start with it on. It never updates or deletes anything.
Required with the switch: `slotwise.campus.thapar-demo.password` (the start fails safely and clearly without it); optional: `.admin-email`. See the README for the
commands and the showcase runbook for the live-demo decision.

## 10. Audit corrections (Nov 24)

A final adversarial pass changed: the seed switch (now `slotwise.campus.thapar-demo.enabled`, previously
`slotwise.demo.thapar.seed`); evidence labels added throughout this document; the GD-room, seminar-hall, practice-room, LT101,
LP and library-floor wording in the seed descriptions and the map and campus pages; the Presentation Practice Room explained as
the reason the total is 72; **guest-room durations corrected from 4-24 h to 4-23 h within one calendar day** (a stay across
midnight is impossible in the engine); the reservation confirmation page now carries the guest-room notice; marker positions
unchanged from Nov 23. No real-world figure was added or changed.

## Hostel guest rooms: two illustrative rooms in each of 16 hostels

Every hostel marked on the campus map (B, C, D, E, F, G, H, I, J, K, L, M, N, O, FRA, FRG) has exactly two illustrative guest rooms,
32 in total ("Hostel K Guest Room 1 (illustrative)", and for the two original hostels "Ira Hall Guest Room 1 (illustrative)" and
"Ananta Hall Guest Room 1 (illustrative)"). TIET does not publish guest-room counts: two per hostel is a deliberate demonstration
configuration, not real inventory, and every room keeps the "Simulated request" notice (the booking engine confirms instantly,
which the institute's approval-based allotment does not). The rooms use the ordinary booking engine and its rules (4 to 23 hours
within one day, one active booking per user and room); nothing about them changes any other resource.

New environments get them from the Thapar seeder. An existing database (one that has only Hostels I and N) is brought to 32 rooms
with the opt-in command `.\scripts\hostel-rooms.ps1 Provision` (`Inspect` is read-only): it creates only missing hostel guest
rooms, with their schedule, policy and the hostel office's manager assignment, finds the existing rooms by name and never touches
anything else. It does not book, queue or notify anything, and it is not the Seed command.
