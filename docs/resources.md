# Resource management (milestone 2)

This document describes the resource module: what is stored, who may do what, how weekly schedules and time
zones work, how maintenance is protected against overlaps, how availability is computed, and how the future
reservation module attaches to all of it. General tenant-isolation rules are in
[architecture.md](architecture.md); this document only adds what is specific to resources.

## Data model

All four tables are created by `V3__resources.sql`. Every row ultimately belongs to exactly one organization.

| Table | Purpose | Key constraints |
| --- | --- | --- |
| `resources` | A reservable facility | `organization_id` FK `ON DELETE RESTRICT`; unique `(organization_id, lower(name))`; `capacity` 1..100000; `status` check; `UNIQUE (id, organization_id)` for composite foreign keys |
| `resource_manager_assignments` | "member X manages resource Y" | `UNIQUE (resource_id, user_id)`; composite FKs to `resources(id, organization_id)` and `organization_members(organization_id, user_id)` |
| `resource_schedules` | Weekly opening intervals | `opens_at < closes_at <= 23:59`, whole minutes, day 1..7, `EXCLUDE` overlapping intervals per resource and weekday |
| `resource_maintenance` | Closure periods | `ends_at > starts_at`, `EXCLUDE` overlapping `[starts_at, ends_at)` per resource while `cancelled_at IS NULL` |

### Resource fields

`id` (UUID), `organizationId`, `name` (unique within the organization, case-insensitively), `description`,
`category`, `location` (room or building, optional), `capacity`, `timeZone`, `status`, `createdAt`, `updatedAt`.

* **Organization is immutable.** The column is mapped `updatable = false`, no update request has an
  organization field, and even a forged `organizationId` in a JSON body is ignored (tests cover it).
* **Status.** `ACTIVE`, `INACTIVE` (soft delete: hidden from ordinary members, kept for history) and
  `UNDER_MAINTENANCE` (visible, flagged, no availability). Physical deletion is not offered and the foreign keys
  point the other way (`RESTRICT`), so a reservation module can always rely on the row existing.
* **Categories are free text**, normalized (trimmed, inner whitespace collapsed, matched case-insensitively) and
  at most 50 characters. A closed enum would force a code change per organization; a per-organization category
  table adds a join and an admin screen for little gain today. The `resource-categories` endpoint lists the
  categories already in use so forms can suggest them. If organizations later need curated categories, add a
  `resource_categories` table and migrate the `category` column to a foreign key: no API change is required.
* **Validation.** Name 1..120 non-blank characters, description <= 1000, category 1..50, location <= 120,
  capacity 1..100000, time zone a real IANA region id. Bean Validation guards the API and the forms; database
  check constraints guard the same rules.

## Roles and permissions

Organization roles come from milestone 1; resource assignments are new and separate. A resource manager is
someone who has **both** an active `RESOURCE_MANAGER` membership and an assignment row for that resource.

| Action | USER | RESOURCE_MANAGER | ADMIN |
| --- | :-: | :-: | :-: |
| Browse resources (not inactive ones), details, weekly hours, availability | yes | yes | yes |
| See an inactive resource | no (404) | assigned ones | all |
| Create a resource | no | no | yes |
| Deactivate / reactivate a resource | no | no | yes |
| Edit details, switch ACTIVE/UNDER_MAINTENANCE | no | assigned only | all |
| Replace the weekly schedule | no | assigned only | all |
| List / create / edit / cancel maintenance | no | assigned only | all |
| View a resource's managers | no | assigned only | all |
| Assign / remove managers | no | no | yes |

Decisions worth knowing:

* **Managers do not create resources.** The brief lists creation both for managers and as an administrator
  capability and says managers manage resources "assigned to them"; a manager cannot be assigned to something that
  does not exist, and self-service creation would let a manager mint resources without an administrator's
  decision. Creation is therefore administrator-only; administrators then assign managers.
* **Managers cannot widen their own reach.** Assignment endpoints require an administrator. A manager calling
  them gets 403 whether they target themselves or someone else; they equally cannot change membership roles.
* **Eligibility.** Only an *active* member whose role is exactly `RESOURCE_MANAGER` can be assigned (422
  otherwise). Administrators already manage everything and plain users must first be given the role.
* **Effective assignments.** The row survives deactivation or demotion of the member, but every authorization
  check requires the member to be an active `RESOURCE_MANAGER` of an active organization, so privileges vanish
  immediately and return if the membership is reactivated. The manager list shows `effective: false` for such
  rows. Removing the member from the organization deletes their assignments (cascade).
* **Cross-organization integrity in the database.** The composite foreign keys make it impossible to store an
  assignment whose resource or user is outside the stated organization, even if application code were wrong.

### How resource ids are authorized

`@resourceAccess` (`ResourceAccess`) derives the organization **from the resource row**, never from the request,
then asks `@orgAccess` for the caller's current role there. Used as
`@PreAuthorize("@resourceAccess.canManage(#resourceId)")` or `isMemberOfOwner` / `isAdminOfOwner`.

* Unknown resource, foreign organization, inactive member and suspended organization all produce the same 403,
  so ids cannot be probed. Inside the caller's own organization, an inactive resource they may not manage is 404.
* Child records (maintenance) are always looked up by *both* their own id and the resource id, so an id from
  another resource is simply not found.
* List queries (`GET /resources`) are built server-side from the caller's memberships: they only ever select
  organizations where the caller is an active member, and the filters only narrow the result.

## Weekly operating schedules

A schedule is a set of local-time intervals per ISO weekday, stored one row per interval in `resource_schedules`.

* Several intervals per day; the day is closed when it has none. The API **always returns all seven days**, each
  with `closed` and `intervals`, so a closed day is explicit. A new resource has no rows, i.e. it is closed every
  day until a schedule is set.
* `PUT /resources/{id}/schedule` replaces the whole schedule atomically (validate, lock the resource row, delete,
  insert). Days not listed become closed. The request is validated by `ScheduleValidator`:
  each day at most once, closed days carry no intervals, open days at least one, whole minutes,
  `opensAt < closesAt`, `closesAt <= 23:59`, no overlap within a day. Adjacent intervals
  (`09:00-12:00` and `12:00-18:00`) are allowed. Violations are 422 with a message naming the day.
* **No overnight intervals** (decision): they complicate overlap rules and daylight-saving handling. A resource that
  is open late uses `..-23:59` on one day and `00:00-..` on the next. Exactly 24:00 is not representable.
* The database repeats the rules: check constraints plus an exclusion constraint
  `EXCLUDE USING gist (resource_id WITH =, day_of_week WITH =, timerange(opens_at, closes_at, '[)') WITH &&)`
  using a small `timerange` range type and `btree_gist`.
* Example: Monday to Friday 09:00-18:00, Saturday 10:00-14:00, Sunday closed:

```json
{ "days": [
  {"dayOfWeek":"MONDAY","closed":false,"intervals":[{"opensAt":"09:00","closesAt":"18:00"}]},
  {"dayOfWeek":"SATURDAY","closed":false,"intervals":[{"opensAt":"10:00","closesAt":"14:00"}]},
  {"dayOfWeek":"SUNDAY","closed":true,"intervals":[]}
] }
```

The web form takes one line per weekday, e.g. `09:00-12:00, 13:00-18:00`; an empty line means closed.

## Time zones and daylight saving

* Every resource stores an **IANA region id** (`Europe/Berlin`, `America/New_York`, `UTC`). It is **required** when
  creating a resource: nothing falls back to the server's zone (the web form pre-fills `UTC` as a visible,
  editable default). Fixed offsets (`+02:00`) and legacy abbreviations (`CET`, `EST`) are rejected because they
  have no daylight-saving rules. The set of valid ids is the JDK's tz database; PostgreSQL does not re-check it.
* Weekly hours are **local wall-clock times** of the resource. Changing a resource's zone keeps the local hours as
  they are (09:00 stays 09:00) and moves the real instants; maintenance periods are absolute instants and do not
  move. The same is true when the tz database changes the rules of a zone.
* The database connection does not apply any session time zone to `time` columns
  (`hibernate.jdbc.time_zone` is deliberately unset, see `application.yml`); `timestamptz` values are exact
  instants.
* **Converting a recurring local time to an instant for a date** (`AvailabilityCalculator.resolve`):
  * normal time: the unique instant;
  * *spring-forward gap* (the local time does not exist, e.g. 02:30 on 2026-03-29 in Berlin): moved forward by the
    length of the gap, 03:30 CEST;
  * *autumn overlap* (the local time occurs twice, e.g. 02:30 on 2026-10-25 in Berlin): the **first** occurrence;
  * an interval whose ends collapse to nothing after conversion is dropped.
  A consequence is that operating time follows real time: the same `01:00-04:00` interval is 2 real hours on the
  spring change and 4 on the autumn change. Output intervals carry both local times and exact instants, so
  clients never have to guess.
* Maintenance input: `start` and `end` with an offset or `Z` are exact instants. Without an offset they are local
  to the resource's zone; a local time that does not exist is rejected (422) and an ambiguous one means its first
  occurrence (send an offset to select the second). Responses return the instants in UTC and the same moments as
  local date-times of the resource.
* The calendar day used for availability is the resource's local day, from local midnight to local midnight (23,
  24 or 25 real hours on daylight-saving days). When `date` is omitted, "today" is computed **in the resource's
  zone**.

## Maintenance model

`resource_maintenance` rows: `id`, `resource_id`, `starts_at`, `ends_at`, `reason`, `created_by`, `cancelled_at`,
`created_at`, `updated_at`.

* Half-open `[start, end)` everywhere: adjacent periods are fine, `end` must be after `start`.
* **Overlap protection has two layers.** (1) `MaintenanceService` takes a pessimistic row lock on the resource
  (`SELECT ... FOR UPDATE`), checks for overlapping active periods and answers 409 with a clear message.
  (2) PostgreSQL enforces
  `EXCLUDE USING gist (resource_id WITH =, tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (cancelled_at IS NULL)`,
  which holds even for writers that skip the application entirely. If a race ever got past layer 1, the
  resulting constraint violation is translated into the same 409. Tests cover eight concurrent overlapping
  writers through the API (exactly one wins) and eight concurrent raw SQL inserts (exactly one wins).
* **Maintenance never cancels reservations: it is refused when reservations are in the way.** Creating a period, or
  changing the start or end of one, is rejected with `409` if it would overlap a reservation (or a waitlist offer on
  hold) that has not ended yet. The response names how many (`conflictCount`) and lists up to five of them as bare time
  ranges (`conflicts[].startsAt/endsAt` and, in the message, the same ranges in the resource's own time zone): never who
  booked them and never a reservation id, and the same for administrators and managers. The check runs inside the same
  resource-row lock as booking, cancellation and waitlist promotion, so a booking cannot slip in between the check and
  the commit: whichever transaction gets the lock first wins, and the other sees the result (a booking after the
  maintenance is refused by the booking rules; a maintenance after the booking is refused here). Touching ends are fine
  (`[10:00, 11:00)` and a period starting at 11:00). Reservations that have already ended, and cancelled ones, never block.
  Editing an existing period only counts conflicts the change would *add*: a reason-only edit never fails, and shrinking
  a period that already overlapped (legacy data) is allowed. To move forward the administrator asks the bookers to cancel
  (or picks another time); there is deliberately no override, so nothing is ever cancelled by surprise. The maintenance
  page lists the ranges in the way and keeps what was typed.
* **Lists are paged.** `GET .../maintenance` returns a `PageResponse` (`page`, `size` default 20 and at most 100),
  newest first with the id as tie-breaker, so a long history is never loaded at once; the resource overview shows only
  the next five upcoming periods.
* **Cancel is a soft delete.** `DELETE` sets `cancelled_at`; the row stays for history and no longer blocks the
  time (the exclusion constraint ignores cancelled rows). Cancelled periods cannot be edited and are listed only
  with `?includeCancelled=true`.
* Authorized managers (administrators and assigned managers) create, edit and cancel. Resources cannot be
  deleted while maintenance history exists (`ON DELETE RESTRICT`).
* Everyone with access to the resource can see *that* it is unavailable (`maintenance` list in the availability
  response); only managers see the reason.

## Availability calculation

`GET /api/v1/resources/{id}/availability?date=2026-06-10` (also the availability web page).

```
weekly intervals of that weekday ──(date + resource time zone)──> instants
        minus  active maintenance periods intersecting the local day
        =      available intervals
```

Response fields: `resourceId`, `resourceName`, `resourceStatus`, `timeZone`, `date`, `dayOfWeek`,
`operatingHours`, `maintenance`, `available` and `unavailableReason`. Intervals have local `start`/`end`
(`HH:mm:ss`) plus `startInstant`/`endInstant`. Example: hours 09:00-18:00 and maintenance 12:00-13:30 give
`available = [09:00-12:00, 13:30-18:00]`.

`unavailableReason` (null when something is available): `CLOSED` (no hours that weekday),
`RESOURCE_UNDER_MAINTENANCE` (status; takes precedence), `MAINTENANCE_PERIOD` (periods cover all operating time).

Rules: the date is validated (ISO format, 2000-01-01 to 2100-12-31, otherwise 400); inactive resources are 404 to
members who cannot manage them and 422 to managers; maintenance spanning midnight affects both days; reservations
are **not** considered.

The arithmetic lives in the pure class `AvailabilityCalculator` (no Spring, no database): `operatingIntervals`,
`subtract` and `dayWindow`, on a small `TimeInterval` record (`[start, end)` of instants).
`AvailabilityService` only loads data and shapes the response.

## How the reservation module connects (implemented in milestone 3)

> This section was written as a plan in milestone 2; the implementation is described in
> [reservations.md](reservations.md). The only differences: reservations plug in through the small
> `BlockedIntervalSource` interface (the resource module never imports reservation types), and
> `AvailabilityService.checkSlot` offers the schedule-and-maintenance check used before booking.

The reservation module depends on this module, never the other way round.

1. **Reference.** A reservation stores `resource_id` (FK to `resources`, which can never be deleted, only
   deactivated) and its own absolute `[starts_at, ends_at)` as `tstzrange`/`timestamptz` in the same half-open
   convention. `btree_gist` is already enabled (V1) for the planned exclusion constraint on
   `(resource_id, tstzrange(...))`.
2. **Availability.** Reservations are one more source of blocked `TimeInterval`s: load the resource's active
   reservations that intersect `AvailabilityCalculator.dayWindow(date, zone)` and pass them to
   `AvailabilityCalculator.subtract` together with the maintenance intervals. The schedule and maintenance code
   does not change.
3. **Validation of a new booking.** Check that the requested `[start, end)` lies inside one operating interval
   (use `operatingIntervals`) and does not intersect maintenance, using the same calculator, and rely on the
   database exclusion constraint for the final word on conflicts.
4. **Authorization.** Booking endpoints take `resourceId`, authorize with `@resourceAccess.isMemberOfOwner`, and
   inherit the 403/404 behaviour above; managers' and administrators' booking-management rights reuse
   `@resourceAccess.canManage`.
5. **Status.** Only `ACTIVE` resources accept bookings (`UNDER_MAINTENANCE` and `INACTIVE` do not).

## Local setup and tests

```powershell
Copy-Item .env.example .env       # then set SLOTWISE_DB_PASSWORD in .env
docker compose up -d              # PostgreSQL
.\mvnw.cmd spring-boot:run        # Flyway applies V1..V3 at start-up
.\mvnw.cmd clean verify           # all tests
```

Without Docker, point the integration tests at a *disposable* PostgreSQL (see the README) with
`SLOTWISE_TEST_DB_URL`, `SLOTWISE_TEST_DB_USER` and `SLOTWISE_TEST_DB_PASSWORD`; without either, database tests are
skipped and reported as skipped.
