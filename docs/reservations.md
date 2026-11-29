# Reservation engine (milestone 3)

Users reserve whole resources for a time interval. The engineering priority is one guarantee:

> Two users can never hold overlapping confirmed reservations of the same resource, however requests interleave.

That guarantee is enforced by PostgreSQL, not by application code. Everything else in this document (locking,
availability checks, policies, idempotency) exists to give good behaviour and good error messages *around* that
constraint. Related: [resources.md](resources.md) (schedules, maintenance, time zones), [architecture.md](architecture.md).

## Lifecycle

```
          book                       cancel (owner before the cutoff, or an administrator)
 (none) ────────► CONFIRMED ─────────────────────────────────────────────► CANCELLED
```

* `CONFIRMED` reservations block the resource. `CANCELLED` ones do not, stay in the table as history, and record
  `cancelled_at`, `cancelled_by` and an optional `cancellation_reason`.
* `CONFIRMED -> CANCELLED` is the only transition and it is final (`ReservationStatus.canTransitionTo`). A database
  check ties the two columns together: a row is `CANCELLED` exactly when `cancelled_at` is set.
* Whether a confirmed reservation is "upcoming" or "past" is derived from its end time; there are no COMPLETED or
  NO_SHOW states (nothing needs them yet).
* **Capacity semantics.** A reservation reserves the *entire* resource exclusively. A resource's `capacity` says
  how many people it holds, not how many independent reservations may overlap. There are no shared-capacity or
  seat-level bookings in this version.

## Database schema (`V4__reservations.sql`)

```
reservations                                       reservation_policies
------------                                       --------------------
id uuid PK                                         resource_id uuid PK  FK -> resources (restrict)
organization_id, resource_id   composite FK        min_duration_minutes, max_duration_minutes
                               -> resources(id, organization_id)   restrict
user_id        FK -> users (restrict)              slot_minutes, max_advance_days, min_notice_minutes
starts_at, ends_at  timestamptz  CHECK ends > starts cancellation_cutoff_minutes, max_active_per_user
status  CHECK CONFIRMED|CANCELLED                  updated_by, created_at, updated_at
cancelled_at, cancelled_by, cancellation_reason    CHECKs: sensible ranges, min <= max, both multiples of slot
idempotency_key varchar(100), request_fingerprint
UNIQUE (user_id, idempotency_key)
EXCLUDE USING gist (resource_id WITH =,
        tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (status = 'CONFIRMED')
indexes: (user_id, starts_at desc), (resource_id, starts_at), (organization_id, starts_at)
```

* **History is never deleted.** Every reference is `RESTRICT` (a resource, organization or user with reservations
  cannot be physically deleted); deactivating a resource keeps all its reservations.
* **Tenant consistency.** The composite foreign key `(resource_id, organization_id)` makes it impossible to store a
  reservation whose organization differs from its resource's. Every authorization check derives the tenant from this
  row, never from the request.
* `btree_gist` was installed by V1 and is reused (no `CREATE EXTENSION` here).
* Timestamps are `timestamptz`; the application uses `java.time.Instant`. Local wall-clock times (weekly opening
  hours) live in `time` columns and are mapped without any JDBC time-zone shifting (see
  [Time zones](#time-zones)).

## The exclusion constraint

```sql
CONSTRAINT ex_reservations_no_overlap EXCLUDE USING gist (
    resource_id WITH =,
    tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (status = 'CONFIRMED')
```

* `resource_id WITH =` (via `btree_gist`) plus `&&` on the range means: for one resource, no two rows in the
  constraint may have overlapping ranges.
* `'[)'` makes ranges half-open, so 10:00-11:00 and 11:00-12:00 do not overlap and may both exist.
* `WHERE (status = 'CONFIRMED')` makes the constraint match the status model: cancelling a reservation removes its
  row from the constraint at commit, so the interval is free for the next booking immediately. The same predicate
  also means a `CANCELLED -> CONFIRMED` update would be checked again (and refused if the slot has since been taken).
* Concurrent overlapping inserts are serialized by PostgreSQL itself: the second inserter waits for the first
  transaction to finish and then fails with SQLSTATE `23P01` (`exclusion_violation`) or, if two inserters wait on
  each other, one of them is chosen as a deadlock victim (`40P01`). **In neither case does a second overlapping
  row get in.** The application maps both to HTTP 409.

### Why an application-level availability check alone cannot prevent double booking

A check followed by an insert is a *check-then-act* race:

```
 request A: SELECT overlapping reservations -> none        request B: SELECT overlapping reservations -> none
 request A: INSERT reservation 10:00-11:00                 request B: INSERT reservation 10:00-11:00
 both commit  ->  two overlapping confirmed reservations
```

Under READ COMMITTED, each transaction's `SELECT` only sees *committed* rows, and neither has committed when the
other looks. Locking the rows you read does not help when there are no rows to lock (the conflict is with a row
that does not exist yet). Pessimistic locks held by the application are also invisible to a second application
instance, a script or a manual `INSERT`. Only a constraint that the database evaluates at insert time, against
all other in-flight inserts, can close the gap; that is what `ex_reservations_no_overlap` does. The application
checks that remain (below) are for clear messages and fewer failed statements, never for correctness.

## Transaction and locking strategy

`ReservationService.book` is **not** transactional on purpose. It calls `BookingTransaction.execute`, a
`@Transactional` bean, and translates failures after that transaction has already rolled back:

```
ReservationService.book            (no transaction; @PreAuthorize membership check; key format check)
  └─ BookingTransaction.execute    (one transaction)
       1. SELECT ... FROM resources WHERE id = ? FOR UPDATE         serializes bookings of one resource
       2. look up (user, Idempotency-Key)                            replay / mismatch (see Idempotency)
       3. resource status: INACTIVE -> 404 / 422, UNDER_MAINTENANCE -> 422
       4. policy rules (ReservationRules.validateBooking)            422
       5. AvailabilityService.checkSlot: inside one operating interval, no maintenance overlap   422
       6. count overlapping CONFIRMED reservations                   409 (friendly pre-check)
       7. INSERT ... + flush                                          <- exclusion / unique constraints fire here
  catch DataIntegrityViolationException  (outside the rolled-back transaction)
       ex_reservations_no_overlap          -> 409 "no longer available"
       uq_reservations_user_idempotency    -> fresh read-only transaction: replay the winner or 409
       other                               -> rethrown (generic 409 via the global handler)
  catch PessimisticLockingFailureException (deadlock victim) -> 409 "please retry"
```

* The row lock in step 1 makes competing bookings of the same resource run one after another, so steps 2-6 see
  a consistent world and the common conflict is reported cleanly at step 6, without any failed `INSERT`.
* The constraint is still the final authority: other application instances, other resources' locks, direct SQL
  and any bug in steps 2-6 cannot produce an overlap.
* A statement that fails inside a PostgreSQL transaction aborts it. We never catch a constraint violation and
  keep using the transaction: the exception propagates through the `@Transactional` proxy (rollback), and only then
  is it translated. The idempotency-race fallback therefore reads in a **new** transaction.
* Cancellation (`ReservationService.cancel`) is one transaction that `SELECT ... FOR UPDATE`s the reservation row,
  so concurrent cancels are serialized and only the first performs the transition; the rest see `CANCELLED` and
  return the existing state.

## Idempotency

Clients send `Idempotency-Key: <8-100 visible ASCII characters>` (required). Storage is the reservation row itself:
`idempotency_key` plus `request_fingerprint`, with `UNIQUE (user_id, idempotency_key)`.

* **Fingerprint.** SHA-256 of `resourceId | start instant | end instant` (`RequestFingerprint`). Requests that
  name the same moments, written as local times or with offsets, are the same request; any change of resource or
  moment is a different one. The user is not part of the fingerprint because the key is already per user.
* **Same user, same key, same fingerprint -> the original result**: `200` with `Idempotency-Replayed: true` and the
  original reservation (first creation is `201`). No new row.
* **Same user, same key, different fingerprint -> 409** ("already used for a different request").
* **Another user, same key -> independent** (the unique constraint includes the user).
* **Concurrent identical requests**: they serialize on the resource row lock; the first creates, the others find
  its row and replay it. **Same key on different resources** (different locks) is decided by the unique constraint:
  the loser gets a violation, which is translated in a fresh transaction to a replay or a 409. Tests cover both.
* **A failed booking never consumes a key.** The key exists only on a committed reservation row; a rejected request
  rolls back and leaves nothing, so retrying with the same key after fixing the problem works.
* **After cancellation** the key stays bound to its (now cancelled) reservation: a retry returns that record and
  never silently re-books. To book again, use a new key. Keys are kept for the lifetime of the reservation row (no
  expiry job).

## Reservation policies

Per-resource rules in `reservation_policies`, applied by `ReservationRules` (a pure class: no Spring, no database,
`now` is a parameter). A resource without a row uses `ReservationPolicy.DEFAULTS`, the one place default values live.

| Rule | Default | Meaning |
| --- | --- | --- |
| `minDurationMinutes` / `maxDurationMinutes` | 30 / 240 | allowed length |
| `slotMinutes` | 30 | duration must be a multiple; start must fall on this grid of the resource's *local* clock |
| `maxAdvanceDays` | 30 | latest start is now + this many days |
| `minNoticeMinutes` | 15 | earliest start is now + this (also forbids the past) |
| `cancellationCutoffMinutes` | 60 | owners must cancel at least this long before the start |
| `maxActivePerUser` | 3 | confirmed, not yet ended reservations per user and resource |

`GET /resources/{id}/reservation-policy` is open to any member (the booking form shows it); `PUT` replaces the policy
and is **administrator-only** (resource managers can read it, not change it). The service checks the cross-field rules
(`min <= max`, both multiples of the slot); the table repeats them as check constraints.

## Cancellation rules

* **Who:** the booker, or an administrator of the reservation's organization. Resource managers can *view* the
  reservations of their resources but do not gain the right to cancel other people's bookings. Everyone needs an
  active membership of an active organization.
* **When:** owners are bound by the cancellation cutoff; administrators are not (they can cancel anything that has
  not ended). Nobody can cancel a reservation that has already ended.
* **Idempotent:** cancelling an already cancelled reservation returns it unchanged (200, no new side effects,
  original `cancelled_at`/reason kept).
* The interval is released when the cancelling transaction commits; a booking attempted right after succeeds.
* There is deliberately nothing that reacts to a cancellation (no waitlist promotion, no notification).

## Availability integration

```
weekly hours -> instants   (AvailabilityCalculator.operatingIntervals, resource zone)
   - maintenance           (AvailabilityCalculator.subtract)
   - confirmed reservations (AvailabilityCalculator.subtract)
   = available intervals
```

* The resource module must not depend on reservations, so it exposes a tiny SPI, `BlockedIntervalSource`
  (`blockedIntervals(resourceId, window)`); the reservation module registers `ReservationBlockSource`, and
  `AvailabilityService` subtracts whatever registered sources return. No interval arithmetic is duplicated.
* `AvailabilityResponse` gained `reserved` (the blocked windows, no personal data) and the reason `FULLY_BOOKED`.
* Booking validation reuses the same code through `AvailabilityService.checkSlot(resourceId, interval, zone)`: the
  requested interval must lie wholly inside one operating interval of its local day and must not overlap
  maintenance. Schedule logic is not duplicated in the reservation module.
* The reservation module reads `ResourceRepository` directly for the locked resource row (status, zone,
  organization); schedules, maintenance and their rules stay owned by the resource module.

## Time zones

* Booking input (`start`, `end`) is parsed by the resource module's `ZonedInput`: with an offset or `Z` it is an exact
  instant; without one it is local to the **resource's** IANA zone. A local time in a daylight-saving gap is rejected;
  an ambiguous autumn time means its first occurrence. Stored values are `Instant`s.
* Conflicts, maintenance and reservations are compared as exact instants.
* Operating hours convert per date with the documented gap/overlap policy (see resources.md), so a reservation
  can span a clock change and last the real time between its instants (01:00-03:30 across the spring change is 1.5 h).
* **Hibernate/JDBC audit (done in milestone 2, re-verified here).** `hibernate.jdbc.time_zone` is intentionally
  *not* set: with it, `LocalTime` opening hours were shifted by the JVM's UTC offset when written to `time` columns.
  `Instant` maps to `timestamptz` as an exact UTC instant independently of any JVM or session setting. Tests assert
  both against PostgreSQL (`ReservationAvailabilityIT.reservationsKeepExactInstantsInPostgres`, the Berlin and DST
  tests), on a machine whose JVM zone is not UTC.

## API

All under `/api/v1`, session + CSRF like the rest. Errors are problem documents (400 validation, 401, 403, 404,
409 conflict, 422 rule violation).

| Method and path | Purpose | Success |
| --- | --- | --- |
| `POST /reservations` | Header `Idempotency-Key`; body `{resourceId, start, end}`. Owner = caller. | 201 (200 + `Idempotency-Replayed` on replay) |
| `POST /reservations/{id}/cancel` | Optional body `{reason}`; owner or organization ADMIN | 200 |
| `GET /reservations/{id}` | Owner, organization ADMIN, or the resource's managers | 200 |
| `GET /reservations/me` | Own history in organizations where still an active member. `view=UPCOMING\|PAST\|CANCELLED\|ALL`, `resourceId`, `from`, `to`, `page`, `size` | 200 |
| `GET /resources/{id}/reservations` | ADMIN or the resource's managers; `view`, `from`, `to`, paging | 200 |
| `GET /resources/{id}/reservation-policy` | Any member | 200 |
| `PUT /resources/{id}/reservation-policy` | Replace; ADMIN only | 200 |
| `GET /resources/{id}/availability?date=` | Now subtracts confirmed reservations (`reserved`, `FULLY_BOOKED`) | 200 |

Status codes of note for booking: `403` not an active member (also for unknown ids, so ids cannot be probed), `404`
inactive resource seen by a non-manager, `409` overlap or key misuse, `422` outside hours, maintenance, status or
policy violation. Responses contain the booker's *display name* only, never their email.

## Web pages

`/resources/{id}/book` (free times, rules, booking form; the form carries a generated idempotency key so a
double submit is a retry), the confirmation is the reservation page itself, `/reservations` (upcoming, past,
cancelled, all), `/reservations/{id}` (detail and cancel), `/resources/{id}/reservations` (managers), and the
availability page now shows reservations. Client-side hints (`step`, required) are convenience only; the server
re-validates everything.

## Concurrency testing strategy

All run against real PostgreSQL with real threads and MockMvc sessions (no mocks, no H2):

* `ReservationConcurrencyIT`: **50 users, one interval, released together by a latch: exactly 1 created and 49
  conflicts, 1 confirmed row, no overlapping pairs**; partially overlapping intervals (1 winner); 12 adjacent
  intervals (all succeed); 10 independent resources; **50 raw SQL inserts that bypass the service entirely (1
  succeeds)**; concurrent cancellations (one transition, ten 200s); bookers racing a cancellation (never an overlap,
  never a 500).
* `ReservationIdempotencyIT`: 12 concurrent identical requests (1 created, 11 replays), same key with different
  payloads (1 winner, rest 409), same key on different resources (unique-constraint path, no 500).
* Unit tests with mocks cover the *translation* logic (constraint name to HTTP status) and the rule order, but
  nothing about concurrency correctness is claimed from mocks.
* A self-check query, `overlappingPairs()`, joins `reservations` with itself and must return 0 after every test.

## Known limitations

* One reservation holds the whole resource; no shared capacity, seats or recurring reservations.
* Statuses are only CONFIRMED and CANCELLED; no approval step, no completed/no-show tracking.
* Idempotency keys live as long as their reservation; there is no key expiry or per-key response caching beyond
  returning the current state of the original reservation.
* Cancellation does not trigger anything (no notifications, no waitlist); waitlists are milestone 4.
* A resource's policy has no per-role or per-user overrides; "days ahead" are 24-hour days.
* Deactivating a resource or suspending an organization does not cancel existing reservations; they remain
  confirmed (and visible to people who still have access) until cancelled.
* Under extreme contention PostgreSQL may abort one of several mutually waiting statements as a deadlock victim; the
  API reports that as a retryable 409.
* The 50-request test and the scratch database used to run it are a single local PostgreSQL instance; true
  multi-instance behaviour rests on the database guarantees described above, not on a multi-instance test.

## Update: offer holds (milestone 4)

Reservations gained a third status, `OFFERED`: a temporary hold created for a waitlisted user (see
[waitlists.md](waitlists.md)). It blocks its interval exactly like `CONFIRMED` because `V5__waitlist.sql` re-created
`ex_reservations_no_overlap` with `WHERE (status IN ('CONFIRMED', 'OFFERED'))`. Consequences for the engine described
above: the overlap pre-check, the per-user active limit and availability all count holds; ordinary cancellation refuses
a hold (409, use the waitlist entry); idempotency keys starting with `waitlist:` are reserved for holds; booking and
cancellation now take the resource row lock first (the global lock order) and let the waitlist serve its queue in the
same transaction (`WaitlistHook`). Every statement in this document about confirmed reservations still holds.
