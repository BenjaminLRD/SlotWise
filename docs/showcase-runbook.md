# SlotWise: showcase runbook (November 28, 2026)

A speaker's guide for the live demonstration: a timed script, exact navigation, safe actions, a pre-show checklist,
recovery steps, evaluator answers and a 3-minute fallback. It changes nothing in the product. You do not need to have
followed the development to use it.

Final rehearsal iteration prepared on **November 23, 2026** (code freeze November 25, showcase November 28).

---

## 0. Read this first

### The five rules

1. **Never run `.\scripts\local-demo.ps1 Reset`.** It deletes the demo database.
2. **Never run the seed script against the live demo** (`.\scripts\demo-seed.ps1`, or `.\scripts\local-demo.ps1 Seed`).
   Decision taken on November 23: the demo database holds old test data (cancelled reservations, a second organization).
   It is **preserved on purpose**. The show creates only the one booking it needs and cancels it again (section 5).
   The optional **Thapar campus add-on** (section 10) is a *different*, additive seed that the application runs itself at
   start-up when `SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED=true`; it is **off by default everywhere** (the property `slotwise.campus.thapar-demo.enabled` is absent or false; without it the seeder does not exist) and off on the live demo unless you deliberately enable it, and it is
   not the old seed script.
3. **Do not touch `.tools\`** (portable PostgreSQL, JDK, logs) and do not run SQL against the demo.
4. **Do not repair anything mid-show.** If a step misbehaves, use its fallback or the 3-minute version (section 7).
5. **Sign-in typos matter.** Five wrong passwords for one account from one address in 15 minutes lock that pair out
   (a restart clears it). Type the demo password carefully (it is the one stored locally for these fictional accounts; see "Accounts" below).

### What each status word means

| Word | Meaning |
|---|---|
| **Opened** | I opened it in a browser on the real demo (`http://localhost:8080`), read-only: no data was written. |
| **Rehearsed on scratch** | I did the data-changing steps in a browser against a throw-away second instance (port 8081, its own database, same code). It was dropped afterwards. I never performed a data-changing step on the demo database. |
| **Inspected** | Read from code or documentation only; not clicked through. |
| **Modelled** | A time computed from measured page times plus assumed speech and hand speeds. **Not** a stopwatch run with a person. |

Full evidence is in [section 9](#9-evidence-what-was-opened-rehearsed-inspected-or-modelled).

---

## 1. State of the demo data (checked November 23, re-checked at the end of the session)

Do not assume earlier reports are still true. The demo database contains:

| Item | Finding |
|---|---|
| Organization | **Demo University**, id `b567ea6c-63fd-4fb1-a95c-6282effd8456`, 4 members (admin plus alice, bob, carol, all `USER`). The admin also belongs to a second organization, *Engineering Faculty* (presumably from earlier testing; do not open it). |
| Resources | Computer Lab 1 (`057b2d5e-7114-4f94-90b3-df80dcc2353d`, Europe/Berlin, 30 seats), Meeting Room 3 (`3c8fc462-ada3-46c0-81b2-5d7f6e683ad4`, America/New_York, 12), Study Room A (`42268431-3fb4-4b93-9091-265262c5090c`, UTC, 6). All open 08:00-20:00, seven days. |
| Confirmed reservations | Four, all **between Nov 24 and Nov 27**: Alice, Study Room A, Tue 24 09-11 UTC; Bob, Study Room A, Wed 25 14:00-15:30 UTC; Carol, Meeting Room 3, Thu 26 10-11 New York; Bob, Meeting Room 3, Fri 27 13-14 New York. |
| Computer Lab 1 | **No active reservation, hold, waiting entry or maintenance.** History only (cancelled bookings on Nov 23 and Nov 28). |
| Waitlist | Nobody is waiting anywhere. History: 2 entries, 1 booked, 1 expired offer. |
| Resource managers | None assigned; nobody has the `RESOURCE_MANAGER` role. |
| Offer hold | 10 minutes (the default; unchanged). |

### 1a. Timeline check for the demonstration slot (Sunday Nov 29, 10:00-11:00 Berlin)

| Question | Answer | How I know |
|---|---|---|
| Still in the future on Nov 28? | Yes. 10:00 Berlin is 09:00 UTC on Nov 29. It stays bookable until 15 minutes before it starts (Nov 29 09:45 Berlin). | Booking rule shown on the Book page; computed. |
| Within the 30-day booking window? | Yes (1 day ahead on Nov 28; the window runs to Dec 28). | Rule on the Book page. |
| Does the schedule allow it? | Yes. Sunday is open 08:00-20:00. On the real demo the lab's Book page for Nov 29 lists free times **08:00 - 20:00** (nothing reserved, held or in maintenance). | **Opened** (read-only). |
| Do the other booking rules allow it? | Yes: 60 min is inside 30-240 min in 30-min steps; starts on a 30-min boundary; cancellation allowed until 60 min before the start; Alice and Bob have no active booking on the lab (limit 3). | Rules on the Book page; demo reservations list. |
| Does any existing demo booking conflict? | No. The only confirmed demo bookings are Nov 24-27 on Study Room A and Meeting Room 3. Nothing exists on the lab for Nov 29. | **Opened** (reservations of all three users read over the API; lab waitlist, maintenance and reservations pages). |
| Can the waitlist and maintenance demonstrations use that exact slot? | Yes on scratch: booked, refused, queued, cancelled, offered, accepted, cancelled again, and a maintenance period 09:00-13:00 refused for that slot, **twice** on Nov 29 10:00-11:00 Berlin. | **Rehearsed on scratch.** The live slot was never reserved. |

### 1b. Demo-data problems that matter for the show

1. **The seeded bookings expire before the show.** By Saturday Nov 28 all four are in the past, so "My reservations ->
   Upcoming" is empty and no existing booking is left to conflict with. The script is therefore **self-contained**: it
   creates its own booking, uses it, and cancels it again.
2. **Default analytics are meaningless: 0.0 % utilization** ("Last 30 days" counts only bookings that already started and
   there are none in it). The wider custom range Nov 22-30 mixes in test cancellations (55.6 %). Use the specific range in
   step 7 and read the honest explanation there. Do not manipulate the data to improve it.
3. **No manager exists**, so the Managers page says "No eligible members". Correct behaviour, visually empty.
4. **The DST repeated hour cannot appear as two lanes**: resources open 08:00-20:00, the repeated hour is 02:00-03:00.
   Only the DST banner and the "25 h day" badge show.
5. **Times that say "UTC" are real UTC again (fixed Nov 23, verified), but only on a demo restarted onto the fixed
   build.** Before the fix the waitlist and notification pages printed the server's local clock under a "UTC" label. See
   [the display convention](#time-display-convention) and the checklist item "the fix is live".
6. **Do not run the seed script again** (rule 2).

---

## 2. Setup for the room

### Accounts

These are fictional, local-only demo accounts: `admin@demo.test` (ADMIN), `alice@demo.test`, `bob@demo.test`,
`carol@demo.test` (USER). Carol is only a spare. **The password is not written in this document.** It is the one supplied when the
accounts were seeded on this machine (`-Password` / `SLOTWISE_DEMO_PASSWORD` for `scripts\demo-seed.ps1`); retrieve it from wherever you stored
it locally (for example your password manager or a restricted file under `.tools\secrets\`, which is never committed). Do not paste it into
slides, screenshots, chat or the repository.

### Three sessions at once: choose one option

Each person needs their own cookie jar. Sign them in **before** the show.

**Option A: one browser, three tabs, three host names (rehearsed on scratch; recommended).** Cookies are stored per host
name, so the same server under three names gives three independent sessions:

| Tab (Ctrl+1/2/3) | Address starts with | Account |
|---|---|---|
| 1 | `http://localhost:8080` | **Alice** |
| 2 | `http://127.0.0.1:8080` | **Bob** |
| 3 | `http://[::1]:8080` | **Admin** |

I rehearsed this on scratch at port 8081 with all three signed in and active simultaneously: nothing signed anyone out and
each tab kept its own account throughout. On the real demo I checked only that all three names answer (health 200 on each);
I did not sign three accounts in on the demo itself. The address bar will show different names; say so if asked
("one server, three users").
**Option B: three windows.** Chrome normal = Alice; Chrome Incognito = Bob; a second browser (Edge) = admin. Two incognito
windows of one browser share cookies, so use only one. This is the pre-rehearsal setup; the sessions work the same.

### Account-switching sequence (who is on screen)

| Step | On screen | Switch to |
|---|---|---|
| 1 Intro | Alice (signs in live, or already signed in) | stay |
| 2 Resources / calendar | Alice | stay |
| 3 DST week | Alice | stay |
| 4 Book + refusal | **Alice** books, then **Bob** (tab 2) tries to overlap | Ctrl+2, then back to Ctrl+1 |
| 5 Waitlist | **Bob** joins; **Alice** cancels; **Bob** reloads and accepts | Ctrl+2, Ctrl+1, Ctrl+2 |
| 6 Management | **Admin** (tab 3): schedule, maintenance, managers | Ctrl+3 |
| 7 Analytics | Admin | stay |
| 8 Engineering | stay on analytics | stay |
| 9 Restore | **Bob** cancels his booking | Ctrl+2 |

Never sign out and in again during the show (it costs about 15 seconds each time). After a restart everyone is signed out
(sessions are in memory), so re-sign-in all three.

### Display

* Window at least **1280 CSS pixels wide, ideally 1366-1536**. At 1366x768 the calendar shows seven day columns beside the
  booking panel. Under 768 px the phone layout appears (fine, but not for a projector). Zoom 100 % on a 1366x768
  projector; 125 % on a 1920x1080 laptop. Full screen (F11), bookmarks bar hidden.
* Silence system notifications and stop the laptop from sleeping or locking (set this yourself; I changed no system setting).

### Tabs to prepare (in this order)

Tab 1, Alice (`localhost`):
1. `http://localhost:8080/login` (signed out, for the opening) or the dashboard if already signed in.
2. `http://localhost:8080/organizations/b567ea6c-63fd-4fb1-a95c-6282effd8456/resources`
3. `http://localhost:8080/resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/calendar`
4. `http://localhost:8080/resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/calendar?date=2026-10-25` (DST week)

Tab 2, Bob (`127.0.0.1`): `http://127.0.0.1:8080/resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/book?date=2026-11-29`
(**the `?date=` part pre-fills the date; tested**, it saves typing).

Tab 3, Admin (`[::1]`): `http://[::1]:8080/resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/schedule`,
`.../maintenance`, `.../managers`, and the analytics link from step 7.
(Option B: use `localhost` for all three; the address is the same.)

---

## 3. Pre-show checklist (do it the day before and 30 minutes before)

### Start, check and stop the local demo (no database reset)

The demo runs from the project folder with the project-local JDK 25 and a portable PostgreSQL 17 on port **54330**; the
application is on **8080**. Open PowerShell:

```powershell
cd "E:\apps\Java project"
```

Check whether it is running (database 54330, application 8080):

```powershell
.\scripts\local-demo.ps1 Status
```

Start it (starts PostgreSQL if needed, then the application, and waits until healthy; keeps all data; does **not** seed):

```powershell
.\scripts\local-demo.ps1 Start
```

Stop it (application first, then the database; the data is kept):

```powershell
.\scripts\local-demo.ps1 Stop
```

Readiness from the command line (expect `{"status":"UP"}` among the output):

```powershell
(Invoke-WebRequest http://localhost:8080/actuator/health/readiness -UseBasicParsing).Content
```

Logs if something is wrong: `E:\apps\Java project\.tools\pg-demo\app.log`, `app.log.err` (application) and `pg.log`
(database). Read them; do not edit anything under `.tools\`.

### Checklist

- [ ] `Status` shows both `up`; the readiness check returns `UP`.
- [ ] Sign in once as each of admin, alice, bob (and carol) and confirm the dashboard greets each by name.
- [ ] The three tabs/windows of section 2 are signed in and parked on their first page.
- [ ] **The fix is live (time labels).** The demo must have been restarted onto the build that contains the UTC fix; a
      demo started before Nov 23 still shows the server's local clock under "UTC". Check in 20 seconds: in Alice's tab open
      `http://localhost:8080/notifications` (or any waitlist entry page) after any waitlist action, and compare the
      "UTC" time with the real UTC time from PowerShell: `[DateTime]::UtcNow.ToString('yyyy-MM-dd HH:mm')`. They must
      match to the minute. If they differ by hours, the old build is running: restart with `.\scripts\local-demo.ps1 Stop` then
      `Start` (data is kept) after the jar in `target\` has been rebuilt, or do not read clock times aloud.
- [ ] **The slot is still free.** In Alice's tab open `http://localhost:8080/resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/book?date=2026-11-29`.
      "Free times" must read **08:00 - 20:00** with nothing under "Already reserved". Also glance at the lab's Reservations
      ("Upcoming"), Waitlist ("Active") and Maintenance pages: all empty. If not, see "Unexpected data" below.
- [ ] The lab calendar header reads `Europe/Berlin · UTC+01:00` (the resource's clock, not the laptop's).
- [ ] **The calendar's default week shows Sunday 29.** On Nov 28 the default week is Mon 23 - Sun 29, so no "Next" click
      is needed (rehearsed: the week shown was 23-29 Nov).
- [ ] Optional time-saver, **not rehearsed**: in Admin's maintenance tab type `2026-11-29 09:00`, `2026-11-29 13:00` and
      `Projector replacement` into the form and leave it unsubmitted; step 6 then needs only the *Add* button. If the tab
      is reloaded the values are lost; retype them.
- [ ] Network: everything is on `localhost`; no template references an external script, stylesheet or image (inspected;
      not tested offline). Close any VPN or proxy that might change `localhost` routing.
- [ ] Browser: do not clear cookies (they are the sign-ins); disable extensions that inject into pages.
- [ ] Optional: `http://localhost:8080/swagger-ui/index.html` (dev profile only).
- [ ] Do one **stopwatch run with a human presenter** if you can. The times below are modelled (section 9).

### If the application stops

1. `.\scripts\local-demo.ps1 Status`. If the application is `down` and the database `up`: `.\scripts\local-demo.ps1 Start`
   (about 15-25 s). If both are down, the same command starts both.
2. **A restart signs everybody out.** Sign in again in each tab (about 30 s). Reservations, waitlist entries and offers
   are in PostgreSQL and survive.
3. If `Start` says port 8080 is in use: `Get-NetTCPConnection -LocalPort 8080` finds the process; close it, or ask the
   room for two minutes.
4. If a page looks stale after a restart, hard-reload (Ctrl+F5). Do not rebuild during the show.

### Unexpected data

* **Lab calendar not empty** (a stray booking or maintenance period): use another empty day, or switch the whole sequence to
  **Study Room A** (UTC, same schedule; its id is in section 1).
* **A waitlist entry already exists for your slot:** you would queue behind it and the offer would go to them first. Use
  another day or resource.
* **Alice or Bob already has 3 active bookings on that resource:** cancel one of their own (My reservations -> Cancel)
  or use another resource.
* **An offer is left open after an aborted run:** it lapses by itself after 10 minutes (worker every 30 s), or the holder
  presses *Decline* on `/waitlist`.
* **Do not repair anything with SQL or by seeding.**

### What to cut if time runs short (in this order)

1. The optional Carol promotion (not in the main script anyway).
2. The analytics discussion (keep one sentence, or skip the page entirely: see step 7).
3. The maintenance conflict (keep the schedule page).
4. The DST week.
5. The waitlist *accept* (stop at "Bob is offered the slot" and say what happens next).
6. The spoken engineering list, shortened to three points.
7. If very short on time, jump to the **3-minute fallback** (section 7).

---

## 4. The 8-minute demonstration

Budgets add up to **8:40**. Times are cumulative targets. **"WRITES"** marks a step that changes the demo database; every
write is undone by section 5.

### Known awkward moments

Found while rehearsing. Brief the presenter on each:

1. **The calendar's default duration is 30 minutes.** After clicking Sunday 10:00 the panel says "Ends 10:30". You must
   pick **1 h** in the Duration box. **If you forget, Bob's 10:30-11:30 attempt does not overlap and succeeds.** Read the
   panel ("Ends 11:00") before pressing *Confirm booking*. If it happens anyway: cancel Bob's booking and Alice's, and
   restart step 4.
2. **Bob's page does not refresh itself.** After Alice cancels, Bob's tab still says WAITING until he reloads (F5); then it
   says OFFERED. Say so ("notifications are in-app; the page shows it when it is opened") rather than waiting in silence.
   About 5 seconds.
3. **One page can show two clocks, both correct.** The requested slot is in the **resource's zone** ("2026-11-29 10:00
   (Europe/Berlin)"), while "when it happened" and offer deadlines are in **UTC** ("Joined 2026-11-23 15:46 UTC"). An offer
   notification's sentence uses the resource's zone ("until 16:56 (Europe/Berlin)") while the entry page says "Accept before
   15:56 UTC": the same instant, one hour apart in winter. Say so if asked. (Before the Nov 23 fix the "UTC" values were the
   server's local clock, 5 h 30 min off on this laptop; see the display convention below.)
4. **Declined offers show the status `CANCELLED`**, with the text "you declined the offer". There is no `DECLINED` label.
5. **Bob must type the From and Until times** (the date is prefilled). The waitlist link carries the date only.
6. **The maintenance form needs typing** (start, end, reason) unless prefilled (section 3).
7. **Login is not instant after Return:** wait for the dashboard before navigating, otherwise the sign-in is abandoned.
8. **The analytics page is long.** At 1366x768 only the first row of tiles is above the fold; scroll once.

### Time display convention

Verified Nov 23 on a scratch copy running in the laptop's own zone (IST) and by automated tests under `Asia/Kolkata`,
`America/New_York` and `UTC`:

| Kind of time | Shown as | Where |
|---|---|---|
| A slot that belongs to a resource (requested start/end, reservations, maintenance, calendar) | local date-time in **the resource's zone**, with the zone name | reservation, waitlist entry, my waitlist, resource queue |
| A moment something happened or must happen (joined, offer deadline, offer expires, ended, notification time, "Cancelled ... (UTC)") | **UTC**, labelled `UTC` | waitlist entry, my waitlist, resource queue, notifications, reservation |
| Sentence inside an offer notification | the resource's zone, with its name | notifications |
| Organization "Created" | the **UTC date**, not labelled | organization page |

Limitations: the app never shows times in the viewer's own zone (only the resource's zone or UTC); the organization date has
no label; one page can show two zones, each labelled except that date. Server-wide: the pages no longer consult the JVM
default zone (an explicit UTC formatter, `TimeDisplay`, is used), so the laptop's own time zone does not matter.

### Step 1 (0:00-0:50) Product introduction
* **Window / account:** Alice (tab 1), signed out on `/login`, then signed in.
* **Navigation:** `http://localhost:8080/login`, sign in as `alice@demo.test`.
* **Audience sees:** the sign-in page with the product statement ("Shared resources, booked without conflict") and three
  claims, then Alice's dashboard with her organization.
* **Say:** "Labs, rooms and equipment are shared, and the usual failure is two people holding the same slot, or a freed
  slot going to whoever refreshes fastest. SlotWise is a multi-tenant reservation platform: the database itself refuses a
  double booking, and a freed slot is offered to the next person in line."
* **Expected outcome:** "Welcome, Alice Demo", organization *Demo University*, role USER.
* **WRITES?** No (a session in memory).
* **Tested:** the sign-in and dashboard on scratch (**rehearsed**) and on the demo (**opened**); the dashboard loaded in
  0.66 s on the first, cold sign-in.
* **Fallback:** if sign-in is refused, use a tab that is already signed in; the introduction does not depend on who.

### Step 2 (0:50-1:35) Browse resources, read availability
* **Window / account:** Alice.
* **Navigation:** Resources link (or `.../organizations/<org>/resources`) -> *Computer Lab 1* -> *Calendar*.
* **Audience sees:** three resource cards, then the weekly calendar: green available cells, grey hatched "not bookable
  (past or too soon)" on today, the legend, and "Europe/Berlin · UTC+01:00 *the resource's own clock, not your device's*".
* **Say:** "Each resource has its own time zone and opening hours. A lab in Berlin is shown on Berlin's clock whatever the
  viewer's laptop says. Green is bookable; shading is past, too soon or closed."
* **Expected outcome:** the week 23-29 Nov, all days free; the side panel says to select an available time.
* **WRITES?** No. **Tested:** rehearsed on scratch (twice); **opened** on the demo.
* **Fallback:** if the calendar errors, use `.../book` ("Free times" list); if both fail, go to section 7.

### Step 3 (1:35-2:10) Time zone and daylight saving (read-only)
* **Window / account:** Alice, the prepared tab `.../calendar?date=2026-10-25`.
* **Audience sees:** the banner "Clocks go back on Sunday 25 October 2026: that day has 25 hours and 02:00-03:00 happens
  twice, first at UTC+02:00 (left), then at UTC+01:00 (right)", and a "25 h day" badge on Sunday.
* **Say:** "Times are stored as exact instants. On a 25-hour day the repeated hour exists twice, and each occurrence is
  bookable separately. This week is in the past so nothing can be booked, but the model is right."
* **Expected outcome:** banner and badge. **Do not promise two lanes**: they appear only if a resource is open at
  02:00-03:00, and none is. If asked, say "this demo's opening hours avoid the repeated hour".
* **WRITES?** No. **Tested:** banner and badge confirmed on scratch and the demo (**opened**).
* **Fallback:** skip it (cut list item 4).

### Step 4 (2:10-3:30) Book a slot; conflict prevention; idempotency
* **Window / account:** Alice, then Bob.
* **Navigation (Alice):** the lab calendar (default week, which includes Sunday 29). Click **10:00** in the Sunday column.
  Choose **1 h** in the Duration box. **Check the panel says "Ends 11:00".** Press **Confirm booking**.
* **Audience sees (Alice):** the cell turns orange ("Your selection"); the panel lists Resource, Date, Starts 10:00, Ends
  11:00, Time zone; then "Your reservation is confirmed", status CONFIRMED, a Reference id.
* **Say:** "That insert is guarded by a PostgreSQL exclusion constraint on the time range, so even two requests in the same
  millisecond cannot both succeed, and the form carries an idempotency key, so a double click or retry returns the same
  reservation instead of creating a second."
* **Then Bob (tab 2):** the prepared `.../book?date=2026-11-29` page. Type From **10:30**, Until **11:30**, press
  *Confirm reservation*.
* **Audience sees (Bob):** a red banner **"That time is no longer available; it overlaps an existing reservation."**, the
  form kept, "Already reserved 10:00 - 11:00", and a link "Time taken? Join the waitlist".
* **Say:** "Bob is told politely. The database enforced it; the application only wrote the message."
* **Expected outcome:** one CONFIRMED reservation (Alice, Nov 29 10:00-11:00 Berlin); Bob refused, nothing written for him.
* **WRITES?** **Yes**: one reservation row. It is cancelled in step 5. The refused attempt writes nothing.
* **Tested:** Alice's booking in the browser on scratch three times (confirm 57-67 ms) and Bob's refusal twice (51-81 ms). The same user overlapping
  herself (Alice 10:30-11:30 against her own 10:00-11:00) was also rehearsed: the identical banner appears and the form
  is kept.
* **Fallback:** if Alice's confirm shows a conflict, the slot was not empty: pick the next free hour. If Alice is at 3
  active bookings on the lab, cancel one of hers first.

### Step 5 (3:30-5:00) Waitlist: join, offer, accept
* **Window / account:** Bob, Alice, Bob.
* **Navigation:** Bob clicks "Time taken? Join the waitlist" (the date is carried), types From **10:00**, Until **11:00**,
  *Join the waitlist*. Alice opens the reservation (*My reservations -> Details*) and presses **Cancel reservation**.
  Bob presses **F5** on his entry page, then **Accept and confirm reservation**.
* **Audience sees:** Bob: status **WAITING**, "Position 1 among people waiting for overlapping times". Alice: CANCELLED,
  "The reservation was cancelled and the time is available again." Bob (after F5): **OFFERED**, "This time is being held for
  you ... (about 9 minutes left)", with *Accept* and *Decline*. After accept: "Offer accepted: your reservation is
  confirmed", CONFIRMED, "Booked by Bob Demo".
* **Say:** "Bob is not booked automatically. If the slot frees up and he is first in line it is *held* for him for ten
  minutes and he must accept. Cancelling and offering happen in one database transaction, so a crash cannot free the slot
  without telling the queue. If he ignores it, a worker releases the hold and offers it to the next person."
* **Expected outcome:** Bob lands on a CONFIRMED reservation for Computer Lab 1, Nov 29 10:00-11:00 (Europe/Berlin).
* **WRITES?** **Yes**: Alice's reservation -> CANCELLED; a waitlist entry WAITING -> OFFERED -> BOOKED; a new CONFIRMED
  reservation for Bob; notifications. Restored in step 9.
* **Tested:** rehearsed on scratch twice (join 63-96 ms, cancel 67-91 ms, reload 39-41 ms, accept 59-69 ms). The "Accept before ... UTC"
  time is correct on the fixed build (known awkward moment 3); "(about 9 minutes left)" is the easiest thing to say.
* **If someone asks "what if Bob says no or does not answer?"** (rehearsed on scratch with a 1-minute hold, never on the
  demo):
  * *Decline:* Bob's entry shows CANCELLED, "Ended ... you declined the offer", and the next waiter was offered the slot
    in the same click (checked on that person's own window).
  * *No answer:* after the hold the entry shows EXPIRED, "the offer was not accepted in time"; the person is told ("Your
    offer expired ... released"); the offer passes to the next waiter. With three people queued I watched the chain
    **Bob offered -> expired; Carol offered -> expired; admin offered -> accepted -> CONFIRMED**, each release within
    about 30 seconds of its hold ending. With nobody behind, the slot simply became free (Book page: 08:00 - 20:00).
* **Fallback:** if Bob does not see OFFERED, reload. If the 10 minutes have run out, the page says expired and the next
  person is offered; start again on another slot, or stop at "he is offered the slot" and describe acceptance. Do not accept
  more than 10 minutes after cancelling.

### Step 6 (5:00-6:30) Resource management: schedule, maintenance, managers
* **Window / account:** Admin (tab 3). Leave Bob's confirmed booking in place for this step.
* **Navigation:** `.../resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/schedule`, then `.../maintenance`, then `.../managers`.
* **Audience sees:** weekly opening hours per day; the maintenance form; the managers page.
* **Maintenance conflict:** enter Start **2026-11-29 09:00**, End **2026-11-29 13:00**, Reason "Projector replacement",
  press **Add**. The audience sees **"The maintenance period was not scheduled: it overlaps existing reservations."** and a
  panel "1 reservation is in the way / 2026-11-29 10:00-11:00 / Times are in Europe/Berlin", with the form kept.
* **Say:** "Maintenance never silently cancels someone's booking, and it takes the same row lock as booking, so a
  maintenance period and a reservation can never both claim the hour. The administrator is told exactly which times are in
  the way."
* **Managers:** show "Only active members with the RESOURCE_MANAGER role can be assigned" and "Administrators can always
  manage this resource."
* **Say:** "Roles are organization-wide (user, resource manager, admin); a manager is then assigned per resource and can
  manage only those. Anyone else gets a 403, enforced in the service layer as well as in the UI."
* **Expected outcome:** the refusal and the conflict panel; no maintenance row is written.
* **WRITES?** **No** (the refused request writes nothing).
* **Tested:** the refusal rehearsed on scratch twice in this iteration (52-58 ms), plus once earlier. **Opened** on the demo (schedule, maintenance and managers
  pages, read-only).
* **Optional, not in the main script: promote Carol (writes; fully rehearsed on scratch including the restore).**
  1. Admin, `Members` page: set Carol to `RESOURCE_MANAGER` ("Role updated."). 2. `.../managers`: choose Carol, *Assign*.
  3. As Carol, the lab's schedule, maintenance and managers pages open; Meeting Room 3's maintenance and managers return 403;
  its schedule is read-only. 4. **Restore:** *Remove* beside Carol ("Manager removed."), then on `Members` set Carol back to
  `USER` ("Role updated."). Measured status codes (a plain USER, Alice, gives the baseline):

  | State | Lab schedule | Lab maintenance | Lab managers | Room 3 schedule | Room 3 maint. / managers |
  |---|---|---|---|---|---|
  | Baseline, Alice (USER) | 200, read-only | 403 | 403 | 200, read-only | 403 / 403 |
  | Carol: role set, **not assigned** | 200, read-only | 403 | 403 | 200, read-only | 403 / 403 |
  | Carol: role set **and assigned** | **200, with save form** | **200** | **200** | 200, read-only | 403 / 403 |
  | Carol: assignment removed (role still manager) | 200, read-only | 403 | 403 | 200, read-only | 403 / 403 |
  | Carol: role back to USER | 200, read-only | 403 | 403 | 200, read-only | 403 / 403 |

  Her access changed on her very next request each time, without signing in again, and the final state is identical to the
  baseline, and the lab's Managers page went back to "No managers assigned". Skip it unless time is plentiful.
* **Fallback:** if the refusal does not appear (Bob's booking is gone), say what would happen and show the empty form.
  Do not create a maintenance period "to have something to show".

### Step 7 (6:30-7:10) Analytics: the reporting capability (skippable)
* **Window / account:** Admin.
* **Navigation (copy exactly):**
  `http://localhost:8080/organizations/b567ea6c-63fd-4fb1-a95c-6282effd8456/analytics?period=CUSTOM&from=2026-11-24&to=2026-11-27`
  (Option A: use the `[::1]` address in the admin tab.)
* **Audience sees (verified on the demo, November 23, in the browser):** "2026-11-24 to 2026-11-27 · 4 days · 3 resources
  in scope"; **Utilization 3.8 %** (5.5 of 144.0 usable h); **Confirmed 4**; **Cancellation rate 0.0 %** (0 of 4 bookings);
  Cancelled 0; Reserved hours 5.5 h; Resources 3 (2 with reservations); Operating time 144.0 h; Waitlist conversion n/a.
  Below the fold: bookings per day, utilization by resource (Study Room A 7.3 %, Meeting Room 3 4.2 %, Computer Lab 1 0.0 %),
  peak start hours, a weekday/time-of-day grid, waitlist funnel (all zero in this window), maintenance impact (none), and CSV
  download buttons (skip them live).
* **The figures above moved during the evening of Nov 23:** someone created one more booking on the demo (admin, Computer Lab 1,
  Tue Nov 24 15:00-18:00 IST, created 22:28 IST; not part of this runbook and not made by the rehearsal tooling, which only
  read the demo). With it the Nov 24-27 window reads **5 confirmed, 8.5 of 144.0 usable h = 5.9 %, 0 cancelled**; Nov 22-30 reads
  2.6 % and 5 of 10 cancelled. It is a normal booking, so it was left in place; if it was not intended, its owner can cancel
  it from *My reservations*. **Read the tiles again before the show and say what the screen says**, not the numbers in this file.
* **Why this range:** it contains only the sample bookings the demo was set up with, and no test cancellations. The
  default "Last 30 days" shows 0.0 % and a 100 % cancellation rate on two old test bookings, and the wider range Nov 22-30
  shows 55.6 % cancellation (5 of 9) and 1.7 % utilization because earlier testing created and cancelled bookings. Those
  figures are not shown because they would need explaining and say nothing about a real service.
* **Say, honestly:** "This page is a demonstration of the reporting capability. The data is sample activity from setting up
  this demo (four example bookings across three rooms), not real institutional usage. Utilization is reserved time divided by
  scheduled opening time, so a handful of bookings in a week gives a very low figure, and with no cancellations the
  cancellation rate is zero. What matters is *what* it measures: utilization per resource and per hour of day, peak times,
  and how often waitlist offers convert."
* **If asked about cancellation rate or low utilization:** "It is low because the data set is tiny and artificial; I am not
  claiming it represents real usage. In a real deployment this page would show real bookings, and the same calculation
  applies." If someone opens a wider range and sees 55.6 %: "Those are cancellations from my own testing of the cancel
  flow, which is exactly what this metric counts."
* **Do not claim** that the figures represent real utilization, performance, demand or savings.
* **Skip rule:** if the audience is still engaged with booking or concurrency, show only the first row of tiles for 15
  seconds or skip to step 8. The booking and waitlist story is stronger than the dashboard.
* **Expected outcome:** the values above. After the show's own Nov 29 booking the window is unchanged: that booking starts
  after Nov 27 and the page counts waitlist entries by creation date (Nov 28). This was reasoned from the page's own labels
  and **not tested on the demo** (testing it would write to the demo). The "Upcoming" tile reads 4 on Nov 23 and should read
  0 on Nov 28 when all four have ended (**not verified**); if it shows something else, do not comment on it.
* **WRITES?** No. **Tested:** the page opened in the browser on the demo with exactly this range; the values were also
  read over HTTP for ten ranges (section 9).
* **Fallback:** if it shows zeros the period was mistyped: re-enter From 24-Nov-2026 and To 27-Nov-2026, press *Apply*.
  Or skip step 7.

### Step 8 (7:10-8:20) Engineering highlights (spoken)
* **Window:** stay on analytics (or open Swagger UI for a visual: `http://localhost:8080/swagger-ui/index.html`).
* **Say (about 70 seconds, five points):**
  1. "No double booking: a PostgreSQL **exclusion constraint** on (resource, time range) for confirmed and offered holds. It
     is the last line of defence, independent of the application."
  2. "Concurrency: every booking, cancellation, promotion and maintenance change first takes a **row lock on the resource**,
     so those operations are serialised per resource and errors are predictable."
  3. "**Tenant isolation**: every query is scoped by organization and checked in the service layer; forged ids from another
     organization are refused (404/403)."
  4. "**Time-zone aware**: instants in UTC, each resource on its own IANA zone, the DST gap and repeated hour modelled."
  5. "**Tested**: 298 unit and 491 integration tests against real PostgreSQL 17, plus 35 browser specs for the calendar; all
     passing on my last full run (November 23, 2026, after the UTC display fix, also under America/New_York)."
* **WRITES?** No. **Fallback:** spoken, no state needed.

### Step 9 (8:20-8:40) Restore the demo state, then close
* **Window / account:** Bob (tab 2).
* **Navigation:** *My reservations -> Details* for the Nov 29 10:00 booking -> **Cancel reservation** (no reason needed).
* **Expected outcome:** CANCELLED, "The reservation was cancelled and the time is available again." The lab again has nothing
  active.
* **Say:** "Everything I did is an ordinary user action; the demo data is back to empty."
* **WRITES?** Yes (cancel; the only way to remove a booking, which keeps a CANCELLED history row).
* **Tested:** Bob's final cancel rehearsed on scratch twice (69 ms, 72 ms), and the lab then showed only CANCELLED rows.
* **If you skipped this step,** do it straight after the show (section 5).

---

## 5. Data changes and how the intended state is restored

No step needs a reset, SQL or the seed script. The writes are ordinary user actions, reversed by ordinary user actions.

| # | Action | Record | Changes data? | Restore |
|---|---|---|---|---|
| 4 | Alice books | one reservation, Lab, Sun Nov 29 10:00-11:00 Berlin | **yes** | cancelled in step 5 |
| 4 | Bob's overlapping attempt | none (refused) | no | nothing |
| 5 | Bob joins the waitlist | one waitlist entry, same slot | **yes** | becomes BOOKED when Bob accepts |
| 5 | Alice cancels | her reservation -> CANCELLED | **yes** | intended |
| 5 | Offer; Bob accepts | Bob's reservation CONFIRMED; notifications | **yes** | step 9 |
| 6 | Maintenance conflict try | none (refused) | no | nothing |
| 7 | Analytics | none | no | nothing |
| 9 | Bob cancels | Bob's reservation -> CANCELLED | **yes** | final state |
| opt | Carol promoted and assigned | membership role, one manager assignment | **yes** | *Remove*, then set role back to USER (rehearsed) |
| opt | Valid maintenance 13:00-15:00 | one maintenance period | **yes** | *Cancel* on that row (a "Cancelled" row stays as history) |

**Net effect of the main sequence:** zero active reservations, zero waiting entries, zero maintenance. History grows by two
CANCELLED reservations, one BOOKED waitlist entry and a few notifications. **No window used in step 7 includes these**, so
the analytics figures shown at the show do not change. History does change the wider ranges (more cancelled bookings, a
waitlist conversion of 2 of 3): another reason not to use them.

**After an interrupted run:** sign in as the owner of each leftover record and cancel it (reservations: *My reservations ->
Cancel*; waitlist: *My waitlist -> Leave*). An unaccepted offer lapses by itself in 10 minutes.

**About refreshing the seed data.** The existing seed script writes to the demo database and was ruled out (rule 2); the
runbook no longer depends on it. The consequence is that no future booking exists on the day, which is why the script
creates its own.

---

## 6. Evaluator questions and answers

Distinction used throughout: **implemented** (exists and is tested), **planned** (not built), **unverified** (built but
never run in its target environment).

**1. Why Java and Spring Boot?**
Strong typing and mature transactions, security and data-access libraries suit a system whose core is correctness under
concurrency; Spring Security provides method-level authorization, CSRF and session management; Spring Data JPA with Flyway
keeps the schema versioned. It is also what I can test thoroughly: integration tests against real PostgreSQL are
first-class. (Java 25, Spring Boot 4.2.)

**2. Why a modular monolith rather than microservices?**
One deployable and one database transaction are exactly what the problem needs: a booking, its cancellation, the waitlist
promotion and the notification must commit together. Splitting them would mean distributed transactions and eventual
consistency for no benefit at this scale. The modules (identity, organization, resource, reservation, waitlist, analytics,
notification) have explicit boundaries (for example the reservation module depends on a small `WaitlistHook` interface),
so extraction is possible later. Implemented: the boundaries; not implemented: any extraction.

**3. How do you prevent double booking?**
At the database. A PostgreSQL **exclusion constraint** (`ex_reservations_no_overlap`, GiST on resource id and time range)
rejects any two `CONFIRMED` or `OFFERED` reservations that overlap on the same resource. The application checks first to
give good messages, but correctness does not depend on that check.

**4. What happens if two users book the same slot simultaneously?**
Booking takes a `SELECT ... FOR UPDATE` lock on the resource row first, so requests for one resource are serialised; the
first commits, the second fails the overlap check (or, if it somehow passes, the constraint) and gets a 409 and the polite
message. Tested with concurrent threads in the integration suite (no overbooking observed). Different resources do not
block each other. *In the live demo I show the refusal sequentially, not a true simultaneous click.*

**5. Why use PostgreSQL exclusion constraints?**
They express "no overlap" declaratively over ranges, are enforced atomically and cannot be bypassed by a bug, a second
client or a raw SQL script. Check-then-insert in the application is a race by construction. Cost: PostgreSQL-specific
(`btree_gist`), and constraint errors must be translated into friendly responses.

**6. How does idempotency work?**
The client sends an `Idempotency-Key` header (the web form includes a hidden key). The key is stored on the reservation row
with a fingerprint of the request, unique per user. Same key and same request returns the original reservation
(`Idempotency-Replayed: true`); the same key with a *different* request is rejected, not silently reused. A race between two
identical requests is resolved by the unique constraint and a re-read. Implemented and tested.

**7. How does waitlist promotion work?**
Joining requires the time to be actually taken. When a reservation is cancelled (or an offer declined or expired), the same
transaction picks the earliest waiting entry that still fits, turns it into a held `OFFERED` reservation for ten minutes
(configurable) and notifies the user; accept confirms it, decline or expiry moves on to the next. A scheduled worker (every
30 s) and any touch of the resource release expired offers, and a restart loses nothing because all state is in PostgreSQL.
Implemented and tested; the offer is a hold, not an auto-booking. *I watched decline and expiry in a browser on a scratch
copy with a 1-minute hold: a declined offer went straight to the next waiter; with Bob, Carol and an admin queued, two
holds in a row expired and the third person accepted successfully.*

**8. How do you handle daylight-saving transitions?**
Storage is UTC instants; each resource has an IANA zone and its schedule is wall-clock in that zone. The calendar models the
*gap* (a skipped hour cannot be booked) and the *overlap* (the repeated hour is listed twice with its two UTC offsets, each
bookable). Implemented and covered by unit tests and the browser specs; in this demo only the DST banner is visible,
because no demo resource is open at 02:00-03:00.

**9. How do you enforce organization-level tenant isolation?**
Every resource, reservation and membership belongs to an organization, and every query and service call is scoped by it.
Authorization is by SpEL oracles on service methods (`@orgAccess`, `@resourceAccess`, `@reservationAccess`,
`@waitlistAccess`) that check membership and role in the *owning* organization. A forged id from another tenant yields
403/404. Integration tests try cross-tenant access in every area. PostgreSQL row-level security is **not** used (planned).

**10. How are roles and permissions enforced?**
Three roles per organization: `USER`, `RESOURCE_MANAGER`, `ADMIN`; a manager is also assigned to specific resources.
Enforced server-side by method security, not only by hiding buttons; the UI mirrors it. The last active administrator cannot
be removed or demoted. In a browser on scratch, a promoted-and-assigned manager opened the lab's maintenance and managers
pages and was refused (403) on another room's; removing the assignment and the role returned her to exactly a plain
user's access on her next request.

**11. Why server-side sessions rather than JWT?**
This is a server-rendered web application with a single instance. Server-side sessions can be revoked immediately
(a password change invalidates other sessions via a credential stamp; deactivation applies on the next request), keep no
token in JavaScript, and pair with CSRF protection. JWT would add key management and a revocation problem without a benefit
here. The price: sessions live in memory (question 13), and several instances would need a shared session store (planned).

**12. How does the login throttle work behind a reverse proxy?**
In-memory counters: 5 attempts per account+address, 30 per address, 50 per account, per 15 minutes; an over-limit attempt
gets 429 (API) or a "throttled" message (form), checked *before* the password is verified. A person's usual addresses
(signed in correctly in the last 14 days) are exempt from the 50-per-account ceiling so an attacker cannot lock the owner out.
Behind a proxy every connection comes from the proxy, so the production profile trusts `X-Forwarded-For` only from
configured addresses (`SLOTWISE_TRUSTED_PROXIES`; loopback by default) and ignores it from anyone else. Tested over real HTTP
and checked live on the production profile. **Unverified:** behaviour behind a real TLS proxy (nginx, Caddy). Limits: counters
are in memory (reset on restart; per instance); no CAPTCHA, no registration rate limit.

**13. What happens if the application restarts?**
Data is safe (PostgreSQL). In-memory state is lost: every user is signed out and throttle counters reset (I saw the
sign-out each time I restarted the scratch copy). Waiting entries, offers and reservations persist; an offer that expired
while the app was down is released on the worker's first run. Shutdown is graceful (30 s). This is why several instances
would need a shared session and throttle store.

**14. What is currently unverified about Docker and deployment?**
Be explicit: I wrote the `Dockerfile`, `docker-compose.prod.yml`, `.dockerignore`, a GitHub Actions workflow and a
deployment guide and validated them **statically** (syntax, structure, ignore rules, config). **I have not built the image,
started the Compose stack, run health checks or graceful shutdown in a container, run the Testcontainers path (local tests
used the portable PostgreSQL), run the GitHub Actions workflow, or tried a real TLS reverse proxy.** The production smoke
test and a prod-profile run were executed on this machine, without a container. The first CI run or a real Docker run will be
the first execution of those pieces. Today's demo is not in Docker.

**15. What would you improve next for a production service?**
Not built, in my order: (1) run and fix the container path and CI; (2) shared state for several instances (session store,
throttle, a distributed worker lock); (3) PostgreSQL row-level security as a second tenant-isolation layer; (4) CAPTCHA or
rate limiting on registration, and a password-reset flow (only change-password exists today); (5) email/SMS delivery of
offers (notifications are in-app only; the README says no email, SMS or push); (6) paging on the analytics tables and
caching; (7) metrics and tracing beyond health checks; (8) recurring bookings; (9) showing "when it happened" times in the viewer's own zone (today they are UTC, labelled). These are planned, not claims of current capability.

**16. Are those analytics real?**
No. They are sample data from setting up the demo (four example bookings), so I use them to show *what* the dashboard
measures: utilization per resource and hour, peak times, cancellation rate and waitlist conversion. The low utilization
reflects the tiny data set; I make no claim about real usage. Implemented: the calculations (tested, with scale checks on tens
of thousands of rows); not claimed: any operational result.

**17. What if the offered person is not there?** See question 7: they can decline (the next person is offered
immediately) or do nothing (the hold lapses within about 30 seconds of its end and the next person is offered). Both were
exercised in a browser on a scratch copy; the demo's hold stays at 10 minutes.

**Likely follow-ups:** "Is the demo data real?" No: seeded demo users and a handful of example bookings. "Is it multi-tenant
at scale?" Single instance; indexes and query plans measured at tens of thousands of rows, not load-tested. "Why
PostgreSQL 17?" Exclusion constraints on ranges and mature range types.

---

## 7. Three-minute fallback

Self-contained: use it when you have 3 minutes, or when the waitlist sequence fails. **One browser window (Alice), one
admin window for analytics, one write, one restore.** Nothing in it depends on sections 4-6.

| Time | Step | Navigation | Writes? |
|---|---|---|---|
| 0:00-0:25 | Problem and product | `http://localhost:8080/login`, sign in as `alice@demo.test`; read the three claims. *Say:* "Shared resources are booked by many people; the failure is two people holding the same slot. SlotWise makes the database refuse that." | no |
| 0:25-1:00 | Calendar and time zone | `.../resources/057b2d5e-7114-4f94-90b3-df80dcc2353d/calendar` (default week, which includes Sunday Nov 29); point at the resource's own clock; then `.../calendar?date=2026-10-25` for the DST banner | no |
| 1:00-1:50 | Book, then refuse | Click Sunday **10:00**, choose **1 h**, check "Ends 11:00", **Confirm booking**. Then `.../book?date=2026-11-29`, From **10:30**, Until **11:30**, submit: "That time is no longer available; it overlaps an existing reservation." | **one reservation** |
| 1:50-2:20 | Analytics | the step 7 link (Nov 24-27); *say* "sample data; this shows the reporting capability, not real usage" | no |
| 2:20-3:00 | Engineering close and restore | speak: exclusion constraint, row lock, tenant isolation, tested on real PostgreSQL. Then *Details -> Cancel reservation* | cancel = restore |

* The "refuse" step works with **one** account: Alice overlapping her own booking gives the identical message and keeps the
  form (rehearsed on scratch, so a second account is not required). A second window (Bob) is more convincing, not necessary.
* Not timed (the row times are targets); the longest action is the booking, so rehearse it once.
* **Strictly read-only 3 minutes (no booking):** login claims -> calendar (resource clock, shading) -> DST banner ->
  analytics (sample data) -> engineering points. Without a booking you cannot show a conflict: say so and describe it.
* If even sign-in fails: show Swagger UI (`/swagger-ui/index.html`) and talk through the exclusion constraint and the
  waitlist promotion; say plainly that the live demo is unavailable.

---

## 8. One-page cheat sheet

```text
Accounts (password: your locally stored demo password, not written here):
  admin@demo.test  alice@demo.test  bob@demo.test  carol@demo.test
Windows (Option A): localhost:8080 = Alice | 127.0.0.1:8080 = Bob | [::1]:8080 = Admin
Org:  b567ea6c-63fd-4fb1-a95c-6282effd8456
Lab:  057b2d5e-7114-4f94-90b3-df80dcc2353d   (Europe/Berlin)
Room: 3c8fc462-ada3-46c0-81b2-5d7f6e683ad4   (America/New_York)
Study:42268431-3fb4-4b93-9091-265262c5090c   (UTC)
Slot: Sun Nov 29, 10:00-11:00 Berlin (Lab).  Duration box defaults to 30 min -> pick 1 h; panel must say "Ends 11:00".
Bob's tab: .../resources/<lab>/book?date=2026-11-29   (type From 10:30 Until 11:30; later waitlist 10:00-11:00)
Analytics: .../organizations/<org>/analytics?period=CUSTOM&from=2026-11-24&to=2026-11-27
           -> 3.8 %, 4 confirmed, 0.0 % cancellation. SAMPLE DATA, say so. Skippable.
DST week:  .../resources/<lab>/calendar?date=2026-10-25
Status:  .\scripts\local-demo.ps1 Status      Start:  .\scripts\local-demo.ps1 Start
NEVER:   .\scripts\local-demo.ps1 Reset   (deletes the DB)   |   never the seed script on the live demo
Order: Alice books -> Bob refused -> Bob joins -> Alice cancels -> Bob F5, accepts
       -> Admin maintenance refusal -> analytics -> Bob cancels (restore)
Offer holds 10 minutes. "UTC" times are real UTC on the fixed build (check the item "the fix is live" first).
Budgets: 0:50 | 0:45 | 0:35 | 1:20 | 1:30 | 1:30 | 0:40 | 1:10 | 0:20  = 8:40
```

---

## 9. Evidence: what was opened, rehearsed, inspected or modelled

Prepared and checked November 23, 2026 (the final iteration on top of an earlier rehearsal the same day).

### 9a. Opened in a browser on the real demo (`localhost:8080`), read-only

Login page; dashboards of Admin and Alice; resources list; Computer Lab 1 calendar and its waitlist, reservations and
maintenance pages (empty); the lab's Book page for **Nov 29** (free 08:00 - 20:00); Study Room A calendar as Alice, its
managers and schedule pages; members page; Alice's reservations and waitlist; the DST week (Oct 25); analytics with the default
period and with custom periods, including the recommended **Nov 24-27** page (screenshot and full text read). Over HTTP:
`/actuator/health` is public (200 on `localhost`, `127.0.0.1` and `[::1]`), `/actuator/env` redirects to sign-in, Swagger UI
and `/v3/api-docs` answer 200. All reservations of Alice, Bob and Carol were read over the API; their lists are unchanged
after the rehearsals. Signing in as admin on the demo to open these pages created only an in-memory session.

Analytics ranges read-only on the demo (identical before and after the rehearsals):

| Range | Utilization | Confirmed | Cancellation rate | Waitlist conversion |
|---|---|---|---|---|
| **Nov 24-27 (chosen)** | **3.8 %** (5.5 of 144.0 h) | **4** | **0.0 %** (0 of 4) | n/a |
| Nov 24-26 | 4.2 % | 3 | 0.0 % | n/a |
| Nov 24-28 | 3.1 % | 4 | 33.3 % (2 of 6) | n/a |
| Nov 22-30 | 1.7 % (5.5 of 324.0 h) | 4 | 55.6 % (5 of 9) | 50 % (1 of 2) |
| Nov 1-30 | 0.5 % | 4 | 55.6 % | 50 % |
| Last 7 / 30 days | 0.0 % | 0 | 100 % (2 of 2) | 50 % |

### 9b. Rehearsed in a browser on a scratch copy (port 8081, own database, dropped afterwards)

Three tabs in one browser as Alice (`localhost`), Bob (`127.0.0.1`) and admin (`[::1]`), signed in and active at the same time.

| Flow | Actual outcome |
|---|---|
| Two/three windows open simultaneously | Works. Sessions stayed independent; an action in one tab (Alice cancels) was visible in another only after that tab reloaded. One early sign-in attempt on `[::1]` did not complete because I navigated away right after pressing Return; a clean attempt worked. |
| The same user overlapping herself | Alice booked 10:00-11:00 then tried 10:30-11:30: banner "That time is no longer available; it overlaps an existing reservation.", form kept, "Already reserved 10:00 - 11:00", join link shown. Identical to the two-account case. |
| Bob cancelling his final reservation | Done twice: CANCELLED, banner "The reservation was cancelled and the time is available again." (69 ms, 72 ms). Lab showed only cancelled rows. |
| Declining an offer | Bob pressed Decline: entry **CANCELLED**, "Ended ... you declined the offer." The next waiter (admin) was OFFERED at once, and had the notification "A time is offered to you". |
| Letting an offer expire (1-minute hold on scratch only) | Entry **EXPIRED**, "the offer was not accepted in time"; notification "Your offer expired ... released". Slot free afterwards (08:00 - 20:00). |
| Next eligible waiter after an expiry | Queue Bob, Carol, admin, Alice cancelled at 19:15:21: Bob OFFERED -> **EXPIRED** by 19:16:53, Carol OFFERED; Carol **EXPIRED** by 19:18:19, admin OFFERED; admin pressed Accept in the browser: **CONFIRMED**. Each handover was seen within one 30-second worker cycle. |
| Carol's promotion, assignment, restore | Role set ("Role updated."), assigned, removed ("Manager removed."), role set back ("Role updated."). Status codes in the step 6 table; final access identical to a plain USER, each change effective on her next request without sign-in. |
| Full 8-minute sequence, **twice** | Rehearsal 1 executed steps 1-7 and 9 end to end. Rehearsal 2 repeated steps 2 and 4-7 and 9 (it skipped the sign-in and the DST week, which are read-only and had just run). Both on Nov 29 10:00-11:00 Berlin; all outcomes as written. Step 8 is spoken. The waitlist, decline and expiry flows were also run separately (rows above). |

All of the above, including expiry, used scratch data and (for expiry) a 1-minute hold set only on the scratch process
(`SLOTWISE_WAITLIST_OFFER_DURATION=PT1M`). The live demo's hold and configuration were never changed.

### 9c. Presentation timing (measured plus modelled)

* **Measured in the browser** (navigation timing of each page, including the redirect after a form): every page after the
  first sign-in took 39-123 ms. Total system time: **1.7 s in rehearsal 1 (all steps) and 0.7 s in rehearsal 2** (the steps
  it repeated). The application is never the bottleneck. Slowest single view: the first dashboard after sign-in, 657 ms.
* **Modelled** (assumptions: speech 130 words per minute from the script's "Say" text; 3 s per click or window switch; 3 s per
  typed field; 4 s for the audience to read each new screen): **7:24** for each rehearsal (the two differ only by
  fractions of a second of system time; for the two steps rehearsal 2 skipped I reused rehearsal 1's page times). **With 30 % extra speech for ad-libbing: 8:36.** Both are inside 9 minutes, so I did
  not shorten the script; I re-budgeted it. **A stopwatch run with a human has not been done; do one.**

| Step | Old budget | Modelled (script words) | Modelled (+30 % speech) | New budget | Longer than expected because |
|---|---|---|---|---|---|
| 1 Intro | 0:50 | 0:44 | 0:52 | 0:50 | typing the password |
| 2 Resources, calendar | 1:10 | 0:33 | 0:38 | 0:45 | nothing: it was too generous |
| 3 DST week | 0:40 | 0:29 | 0:35 | 0:35 | |
| 4 Book + refuse | 1:10 | 1:10 | 1:18 | **1:20** | duration box, window switch, typing Bob's two times |
| 5 Waitlist | 1:30 | 1:18 | 1:28 | 1:30 | four screens, three window switches, F5 |
| 6 Management | 1:00 | 1:17 | 1:27 | **1:30** | typing the maintenance form (prefill saves about 9 s) |
| 7 Analytics | 1:00 | 0:31 | 0:35 | 0:40 | nothing; shortened because it is skippable |
| 8 Engineering | 1:00 | 1:04 | 1:23 | **1:10** | speech only; trim to three points if needed |
| 9 Restore | 0:20 | 0:18 | 0:20 | 0:20 | |
| **Total** | **8:40** | **7:24** | **8:36** | **8:40** | |

Awkward waiting, unneeded loads and confusing transitions are listed under "Known awkward moments" (section 4). The
presenter must explain verbally: that the cancel and the offer are one transaction (the screen does not show it); that a
refusal means the database enforced the rule; that the offer page does not refresh itself; and that the analytics
numbers are sample data.

### 9d. Defects and weaknesses found

| # | Finding | Effect on the show | Status |
|---|---|---|---|
| 1 | Waitlist, notification, cancelled-reservation and organization pages formatted instants in the server's default zone (this laptop is UTC+05:30) and labelled them UTC | Wrong clock times on those pages | **Fixed Nov 23** (explicit UTC formatter); verified by tests in three zones and in the browser on scratch; the demo was restarted onto the fixed build |
| 2 | The calendar's default duration is 30 minutes | Forgetting to pick 1 h turns the refusal into a second successful booking | Documented; check "Ends 11:00" |
| 3 | Declined offers display `CANCELLED` | Slightly confusing label | Documented |
| 4 | Seeded bookings lapse by Nov 28; default analytics meaningless | Script is self-contained; specific analytics range chosen | Handled |
| 5 | The calendar link and join link do not prefill times | Typing during the show | Documented; `?date=` prefill on Bob's tab |

### 9d-2. The UTC display fix (November 23)

Cause: the pages used Thymeleaf's `#temporals.format(instant, pattern)`, which converts an `Instant` in the JVM default zone,
and then appended a literal "UTC". Every affected value is an `Instant`; no value was already a local date-time. Fixed with an
explicit-UTC formatter used by the templates. Verified: new unit tests (15) and page tests (3 zones) pass, and the page test
fails under Kolkata and New York when one old expression is put back; the full suites pass under IST and under
`America/New_York`; JS specs 35/35 at both widths; production smoke 25/25; and in the browser on scratch the entry page, my
waitlist, the resource queue, notifications, the cancelled reservation and the organization page all showed UTC matching the
real UTC time. The demo was restarted onto the fixed build on Nov 23 (data kept; pages, reservations and all analytics figures identical afterwards). The UTC labels themselves were **not** looked at on the live demo, because that needs a waitlist action, which would write to it; use the "fix is live" checklist item on the day.

### 9e. Still not tested

A stopwatch run with a person; three accounts signed in on the demo itself (rehearsed on scratch only); the show's own Nov 29
booking on the demo (deliberately never made); the "Upcoming" tile after Nov 27; behaviour with the network unplugged
(nothing external is referenced; inspected); the optional prefilled maintenance form; CSV downloads; Swagger UI rendering;
the New York DST week; Meeting Room 3 pages on the demo; Docker, Compose, Testcontainers, GitHub Actions and a TLS proxy
(see question 14).

### 9f. Cleanup and integrity

The scratch application (port 8081) was stopped and its database `slotwise_rehearsal` dropped (verified: no listener on 8081,
only the original databases remain). The demo application and database stayed up on 8080 / 54330 throughout: health UP, the
reservations of Alice, Bob and Carol and all analytics figures above identical before and after the rehearsals. The later UTC fix changed the source (one new
class `TimeDisplay`, ten template expressions, tests) but no migration, configuration, CSS, JavaScript or `.tools\`. I did not run `Reset` or the seed script on the demo; I
did not create a Git repository, commit or push, and I installed nothing.

---

## 10. Optional add-on: the Thapar Institute campus demo

**Status on the live demo: not enabled.** It exists in the code and was rehearsed only on scratch copies (own database, port
8081). The live demo database has no Thapar data and does not yet run the build that contains it. Nothing in sections 1-9
depends on it. Details, sources and what is illustrative: [thapar-campus-inventory.md](thapar-campus-inventory.md).

### Turning it on is a decision, not a step in the show

It needs the new build **and** a restart, and the new build applies one additive schema change (`V6`: a `time_zone` column on
organizations, default `UTC`) to the live database at start-up. The seed then adds one organization, 8 accounts and 72
resources and changes nothing else. If you decide to do it, in advance (not on Nov 28):

```powershell
cd "E:\apps\Java project"
.\scripts\local-demo.ps1 Stop
# put the new fat jar in target\ (rebuild it in a COPY of the project, never in this folder while the demo runs)
$env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED = 'true'
.\scripts\local-demo.ps1 Start
Remove-Item Env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED
```

Then check, before relying on it: the old organization is unchanged (4 members, 3 resources, the same analytics figures
as in section 9a), the new one lists 72 resources, and `Status` is healthy. Never use `Reset`. Rerunning the start-up seed
changes nothing (tested). If you do not enable it, simply skip this section.

### 90-second tour (if enabled)

| Step | Account | Where | Say | Writes? |
|---|---|---|---|---|
| 1 | `student.one@thapar.demo.test` | dashboard -> Thapar -> **Campus facilities** | "A second campus on the same engine: facilities by type, all times in Asia/Kolkata." | no |
| 2 | same | **Open the campus map** | "The real campus map; only buildings with bookable spaces have a marker." | no |
| 3 | same | choose the library marker | "A building with many spaces lists them, not one resource." | no |
| 4 | same | back, **Library** floor chips, choose *Second floor* | "One seat is one resource: reserving F2-04 does not take the floor." | no |
| 5 | same | open `Seat F2-04` calendar, book tomorrow 10:00-11:00 (not a Sunday) | "Indian time, correct on any server clock." | **yes: one reservation** |
| 6 | `student.two@...` (second window) | same seat, overlapping time | refused: "That time is no longer available" | no |
| 7 | student.one | cancel the seat booking | restore | cancel = restore |
| 8 | any | open an *Ira Hall guest room* | read the blue notice: "Simulated request; the real facility needs approval" | no |

Library seats close on Sundays (demo schedule), and a booking must start at least 15 minutes ahead and at most 7 days ahead.
Step 5 uses the ordinary calendar; its duration box defaults to 30 minutes, so choose 1 h as in step 4 of section 4.

### Honest statements for the room

* The facility names come from public TIET pages; **the counts, seat inventory, capacities, schedules and booking rules are
  demonstration configuration, not TIET data or policy.** The seminar hall's 80 seats and the five CSED Programming Labs
  (rooms and computer counts) are the verified exceptions.
* **Guest rooms are a simulation**: the real facility is approval-based and meant for medical or emergency needs; SlotWise
  confirms instantly. Official pages disagree on who may use it.
* Library seats are **illustrative** (10 per floor, ground to third; the building itself has five storeys); TIET does not publish a seat inventory. The 13 GD rooms are a stated count, but the floor of 2 of them is unconfirmed and the other floors come from a document supplied to the project.
* LP-110 and LP-111 are known only from the supplied map; no meaning of "LP" is claimed.
* A guest-room booking is one same-day block (4-23 h); overnight stays across midnight cannot be booked.
* There is no connection to any TIET system, no real student data and no TIET logo.

### Tested and not tested

**Clicked through in a browser on scratch:** the seed on a database that already held the old demo (start-up seed run twice: the
second run changed nothing; the old organization untouched), the campus overview and floor selector, the map at desktop width
and at 375 px (mouse click, the place list, real Enter and Escape key presses), the guest-room notice, and the Asia/Kolkata
calendar data of a seat. **Covered by automated integration tests only, not clicked in a browser:** steps 5-7 of the tour
(seat booking, overlap refusal, cancel), GD room and seminar rules, roles and tenant isolation, and the Indian-time display
under JVM zones `Asia/Kolkata`, `America/New_York` and `UTC`. **Not tested:** a person timing the tour; a real phone or
tablet; screen readers; the add-on on the live demo.
