# Booking calendar

An interactive weekly time grid for one resource, at `/resources/{id}/calendar` (the **Calendar** tab on every
resource page). It reuses the existing availability, policy and booking code; the only new server code is a
date-range read endpoint and a page shell.

## Pieces

| Piece | Where | Role |
|---|---|---|
| `GET /api/v1/resources/{id}/calendar?from=&days=` | `ResourceController`, `AvailabilityService.calendar` | One call for up to 14 local dates (default 7, starting today in the resource's zone) |
| `CalendarBuilder` | `resource` module, pure | Builds each local day from the weekly schedule, maintenance and reserved intervals using `AvailabilityCalculator` |
| `GET /resources/{id}/calendar` (page) | `CalendarPageController`, `resource-calendar.html` | Renders the shell, header and the data attributes the script needs |
| `static/js/calendar.js` | browser | Grid, navigation, slot selection, duration, booking, conflict handling. No library, no external request |
| `GET /api/v1/resources/{id}/reservation-policy` | existing | Duration limits, slot step, notice and advance window |
| `POST /api/v1/reservations` | existing | The only way a booking is created (with an `Idempotency-Key`) |

No database change: V1 to V5 are untouched, and the exclusion constraint remains the authority on double booking.

## How availability is read

`AvailabilityService.calendar` runs three reads for the whole range (weekly schedule, maintenance intersecting the
range, reserved intervals from every `BlockedIntervalSource`), not three per day, and nothing is loaded per
reservation. `CalendarBuilder` then builds every day with the same `AvailabilityCalculator` the single-date endpoint
uses (`dayWindow`, `operatingIntervals`, `subtract`); a test asserts that the calendar and the single-date
availability agree for every day of a week.

Each day carries `operating`, `available`, `reserved` and `maintenance` segments. A segment has exact instants
(`startsAt`/`endsAt`), wall-clock minutes (`startMinute`/`endMinute`, for drawing and labels) and elapsed minutes
(`startOffset`/`endOffset`, for arithmetic). `reserved` segments are bare intervals: **no user name, e-mail or
reservation id** is ever returned. Maintenance `reason` is returned only to people who manage the resource.

Resource status: `UNDER_MAINTENANCE` and `INACTIVE` resources return no available segments. Ordinary members get 404
for an inactive resource; people outside the organization get 403 (the same `@resourceAccess` checks as everywhere).

## Time zones and daylight saving

* Every label and position comes from the resource's IANA zone, shown with its UTC offset(s); the browser's zone and
  clock are never used. With no `date`, the page asks the server for "today" (a one-day call) and then loads the week
  that contains it.
* A day is a real local day, so it can be 23 or 25 hours. `Day.lengthMinutes`, `startOffset`/`endOffset` and
  `dstChange{type, atOffset, shiftMinutes}` describe it. The existing server rules are unchanged: a nonexistent local
  time moves forward by the gap, and an ambiguous one written without an offset takes the first occurrence.
* **Spring forward (`GAP`)**: the missing hour is shaded and labelled; no start time inside it is offered.
* **Autumn (`OVERLAP`)**: the repeated wall hour (e.g. 02:00-03:00 in Berlin on 2026-10-25) happens twice and **both
  passes are selectable**. The grid draws them side by side in that hour, the first pass on the left, the second on the
  right, each time labelled with its offset (`02:30 +02:00` and `02:30 +01:00` on the slot, `02:30 UTC+02:00` and
  `02:30 UTC+01:00` in the tooltip, the accessible name and the review panel). A reservation, maintenance period or
  selection that spans the change is split into the two lanes.
* Identity: a start time is identified by its **elapsed minute** in the local day, never by its wall label, so the two
  `02:30`s are different slots. The booking sends `Instant = day.startsAt + elapsed minutes` (as an ISO-8601 `Z`
  string); no local date-time string is ever parsed by the browser. Example (Berlin, 2026-10-25, day starts
  `2026-10-24T22:00Z`): first `02:30` is `2026-10-25T00:30:00Z`, second `02:30` is `2026-10-25T01:30:00Z`. A booking from the first
  `02:30` lasting one hour ends at `01:30Z`, which the panel shows as `02:30 UTC+01:00`.
* Ordinary days are drawn as before: plain `HH:mm` labels, no lanes and no offsets on the slots.
* Tests: `CalendarBuilderTest` and `ResourceCalendarIT` (spring and autumn weeks in Berlin and New York, with a
  reservation in each pass of the repeated hour); `calendar.spec.js` (below) tests the browser logic for both passes,
  instant ordering and the exact booking payload.

## Selecting and booking

1. Click an available time (a real button; arrow keys move between times). Times in the past, closer than the policy's
   minimum notice, or beyond its advance window are not buttons: each run of them is one muted band labelled *Past*,
   *Too soon* or *Not open yet*.
2. Choose a duration. Only multiples of the policy slot between the minimum and maximum duration that fit inside the
   free segment are offered.
3. Review resource, date, start, end and time zone, then **Confirm booking**. The script posts to
   `POST /api/v1/reservations` with a fresh `Idempotency-Key` (a new one whenever the selection changes, the same one
   when the same request is retried) and goes to the existing reservation page (`?booked=1` shows the success banner).
4. `409` (taken in the meantime) shows a warning, clears the selection and reloads the calendar. `400`/`422` show the
   server's message and reload too, since the rules or schedule may have changed. A network failure keeps the
   selection; pressing Confirm again is safe because of the idempotency key.

Stale data is harmless: the calendar is a view, and the booking endpoint re-checks everything.

## States and accessibility

* Available (outlined button with its time), booked (solid, labelled), maintenance (hatched, labelled; the reason only
  if the server sent it, i.e. for managers), closed (diagonal hatch plus a *Closed* label), not bookable (dashed band
  plus a reason), selection (amber with a white frame and its own label) and daylight-saving changes are
  distinguishable without colour. A day with hours but no free time says why (*Fully booked*, *Maintenance*,
  *Unavailable*, *No free time*) and never shows invented availability. A legend is always shown.
* Loading (spinner), error (`role=alert`, **Try again**, the stale week is hidden), an empty week ("No opening hours
  this week" with a *Next week* shortcut), "Nothing can be booked this week", and maintenance/inactive banners.
* The time zone is one compact line (zone and offsets) with a short note; daylight-saving days add a banner that
  explains the change.
* Desktop shows the whole week; below 992 px a day strip shows one day at a time (all seven days fit at 375 px) and the
  page never scrolls horizontally. On phones start times are at least 44 px tall and the navigation controls are 44 px.

### Keyboard and screen readers

* Every control is a native button, input or select. Exactly one start time is in the tab order (roving tabindex);
  Tab moves on to the booking panel.
* Up/Down: previous/next time in chronological order within the day. Left/Right: previous/next day at the nearest time,
  or, in a repeated hour, the other pass of the same wall time. Home/End: first/last time of the week. Enter/Space
  selects; Escape clears the selection. On phones a neighbouring day is revealed before it is focused.
* Each day column is a group named with its date and the number of bookable times; booked, maintenance, closed and
  daylight-saving information is available as text (with offsets on daylight-saving days) inside the group.
* A polite live region announces the loaded week, a selected time (with its offset and end), duration changes, day
  changes and cleared selections. After a failed booking the message is focused. Visible focus ring, reduced motion respected.
* Without JavaScript the page shows a link to the classic booking form.

## Automated JavaScript specs

The project has no Node, so the specs run in a real browser engine: `src/test/js/calendar.spec.html` mounts the widget
against a stubbed `fetch` using fixtures that follow the real API contract, and `scripts/js-tests.ps1` runs it in
headless Chrome or Edge at a desktop width and at a narrow width and fails on any failing spec. They cover: both passes
of the autumn hour (instants, ordering, offsets, lanes), the exact booking payload for each pass, spring forward, the
unchanged ordinary day, maintenance/closed/empty/under-maintenance presentation, manager-only reason display (only what
the server sends), keyboard navigation, selection and announcements, conflict handling, idempotency keys and the
responsive layout. `?preview=autumn|spring|plain|mixed` on the spec page shows a fixture week for visual checks.
These specs are **not** part of `mvnw verify`; the Java side covers the page contract
(`ResourceCalendarWebIT.everyHookTheScriptUsesExistsInTheRenderedPage`).

## Known limitations

* Headless Chrome cannot be sized below about 500 px, so the automated narrow run is at 504 px (still the phone layout);
  375 px was checked by hand in the in-app browser.
* The side-by-side lanes make the repeated hour narrow on a desktop-width column; the slot shows a compact offset and the
  full "UTC+hh:mm" is in the tooltip and accessible name.
* Times are offered on a grid of at least 15 minutes (the policy slot when it is larger).
* The calendar reads the policy and the week when it loads; a policy change afterwards is only noticed when the server
  rejects a booking (and then the calendar reloads).
* The range endpoint serves at most 14 days per call.
