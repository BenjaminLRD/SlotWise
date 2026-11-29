# Waitlists and offer holds

A user who cannot book a time because it is already occupied can **join the waitlist** for that exact interval. When
the time becomes free, SlotWise **offers** it to the earliest eligible waiter: the interval is held for that person
for a short while, nobody else can book it, and the person must **explicitly accept** before the offer expires.
Joining a waitlist never books anything by itself.

The waitlist is built *on* the reservation engine, not next to it: a hold is a row of the one `reservations` table,
the single exclusion constraint guards holds and bookings alike, and the single booking transaction serves the queue
before it looks at a new booking. There is no second booking implementation. See [reservations.md](reservations.md)
for the engine and [architecture.md](architecture.md) for the module map.

## Confirmed reservations versus temporary offers

| | `CONFIRMED` reservation | `OFFERED` hold |
| --- | --- | --- |
| What it is | A firm booking | A temporary hold for one waiting user |
| Blocks the interval | yes | yes (same exclusion constraint) |
| Created by | `POST /reservations` or accepting an offer | the promotion engine, never a client |
| Expires | never | at `offer_expires_at` (default 10 minutes, never later than the start) |
| User can cancel it as a reservation | yes (policy cutoff applies) | no: accept or decline it on the waitlist entry |
| Counts toward "active reservations per user" | yes | yes (an offer keeps its place in the user's limit) |
| Shown in | upcoming/past history | `ALL` history, as "held (offer)" |

A hold is *not* a confirmed reservation with a UI label: it has its own status, its own expiry, its own legal
transitions, and the database refuses an `OFFERED` row without an expiry.

## Waitlist entry lifecycle

```
WAITING --promotion--> OFFERED --accept--> BOOKED
   |                      |
   |                      +--decline / user cancel--> CANCELLED   (close_reason DECLINED | CANCELLED_BY_USER)
   |                      +--offer runs out---------> EXPIRED     (OFFER_EXPIRED)
   |                      +--no longer valid--------> INELIGIBLE  (NO_LONGER_VALID)
   +--user cancel------------------------------> CANCELLED
   +--start too close / passed-----------------> EXPIRED         (START_PASSED)
   +--no longer valid--------------------------> INELIGIBLE      (NO_LONGER_VALID)
```

* `BOOKED`, `EXPIRED`, `CANCELLED` and `INELIGIBLE` are **terminal**. Nothing ever returns to `WAITING`, a finished
  entry is never promoted again, and a user who still wants the time joins again (a new entry).
* `WaitlistStatus.canTransitionTo` and the methods of `WaitlistEntry` enforce the table; the database re-checks the
  shape of every state (`ck_waitlist_state`): `WAITING` has no reservation and no expiry, `OFFERED` has both,
  `BOOKED` has a reservation, every terminal status has `closed_at`.
* Entries are never deleted. `close_reason` and `close_detail` keep the history of why an entry ended.

Reservation holds move `OFFERED -> CONFIRMED` (acceptance) or `OFFERED -> CANCELLED` (decline, expiry, withdrawal).
`Reservation.confirmOffer` refuses a hold that is not an offer or whose expiry has passed (`now >= offer_expires_at`).

## Queue ordering and eligibility

Waiters of one resource are served in **FIFO order: earliest `created_at`, then id** (a stable tie-breaker).
`created_at` is assigned by the application under the resource lock and forced to be strictly greater than the
previous entry's, so order is exact even when two joins read the same clock tick (tested, including an exact tie).

Each time the queue is *settled* (see below) every `WAITING` entry is judged **independently and in that order**:

| Situation | Decision |
| --- | --- |
| Its whole interval is free, and it is valid, and the user is within their limit | **Offer it** (insert an `OFFERED` hold, notify) |
| Someone else holds an overlapping interval (confirmed or offered) | **Keep waiting** (transient) |
| The user is at their active-reservation limit | **Keep waiting** (transient); it does not hold anyone else back |
| The start is closer than the policy's notice (or has passed) | **Close as `EXPIRED`** (`START_PASSED`), notify |
| Resource not `ACTIVE`; user lost access (inactive member, suspended organization); policy now forbids the interval; outside operating hours; overlaps maintenance | **Close as `INELIGIBLE`** (`NO_LONGER_VALID`) with the reason, notify |

Consequences, all covered by tests:

* An ineligible or blocked waiter **never stalls the queue**: it is closed (or skipped for now) and the next entry is
  considered in the same pass.
* Requests for **non-overlapping** times are offered independently, even if they were created in the other order.
* Of two **overlapping** requests the earlier wins; the later one sees the earlier one's hold and keeps waiting until
  it is released.
* Policy for entries that can no longer be served: they are closed explicitly and the user is told, rather than left
  `WAITING` forever. Temporary conditions (time held by someone else, user at their limit) leave the entry waiting.

**Queue position.** `queuePosition` is `1 + the number of earlier WAITING entries for overlapping times`, computed at
the moment of the read. It is a snapshot, not a promise: people ahead may leave or be skipped, and offers go to the
earliest *eligible* request. It is only shown for `WAITING` entries and is never stored.

## Offers and expiration

* **Duration**: `slotwise.waitlist.offer-duration` (ISO-8601, default `PT10M`, valid range 1 minute to 24 hours; an
  invalid value stops the application at start-up). The expiry is `min(now + duration, start of the held time)`, so
  an offer never outlives the time it holds.
* **Accepting** (`POST /waitlist/{id}/accept`) re-validates the offer (resource still `ACTIVE`, schedule and
  maintenance still allow the interval, user still has access), then confirms the hold and marks the entry `BOOKED`
  in one transaction, and returns the confirmed reservation. Accepting twice returns the same reservation
  (`Idempotency-Replayed: true`), never a second one.
* **Expired offers cannot be accepted**: the response is `410 Gone`. The same transaction releases the hold, marks the
  entry `EXPIRED` and offers the time to the next waiter; that outcome is committed *before* the error is reported.
* **Declining** (`POST /waitlist/{id}/decline`) releases the hold (`CANCELLED`, close reason `DECLINED`) and serves the
  next waiter. Repeating it is harmless. Declining a `WAITING` entry is `409` (use cancel); declining a `BOOKED` one
  is `409`.
* **Cancelling** (`POST /waitlist/{id}/cancel`) withdraws a `WAITING` request or a pending offer. Idempotent; refused
  once `BOOKED`.
* **Withdrawn offers**: if the resource became inactive, a maintenance period now covers the time, or the user lost
  access while the offer was pending, accepting fails with `422`, the entry becomes `INELIGIBLE`, the hold is
  released and the queue moves on.

### Expiry without anyone looking

Three independent mechanisms release an expired offer, so an expired hold cannot block a resource indefinitely:

1. **The scheduled worker** (`WaitlistWorker`, Spring `@Scheduled`, `slotwise.waitlist.worker.interval`, default 30 s,
   `slotwise.waitlist.worker.enabled`, default `true`) finds every resource that has a due offer or any waiting
   entry and settles it, one transaction per resource. It keeps no state: everything is read from the database each
   run, so a restart loses nothing and an offer that expired while the application was down is released on the first
   run afterwards. A failure on one resource is logged (ids only) and retried next run.
2. **On demand**: booking, cancelling, joining and accepting all settle the resource first (see below), so a due
   offer is released the moment anyone touches the resource. When a booking attempt is refused, the release it made is
   committed in a separate transaction so it is not lost with the rollback.
3. **At acceptance time**, as described above.

### Lazy expiry gives waiters priority

If an offer has expired but the worker has not run yet, a booking for that time first releases the expired hold and
**offers the time to the next waiter**; the new booking then finds it taken (`409`). This is deliberate: people who
queued come before a newcomer.

## Promotion triggers and durability

Promotion ("settling") runs **in the same transaction** as the operation that frees the time:

| Trigger | Where |
| --- | --- |
| A confirmed reservation is cancelled | `ReservationService.cancel`, after the cancellation is flushed |
| An offer is declined or withdrawn | `WaitlistOperations.decline` / `cancel` |
| An offer expires | the worker, a booking/join/accept touching the resource |
| A user joins | `WaitlistOperations.join`, before checking occupancy |

Because the release and the promotion commit (or roll back) together, a crash cannot leave the time released but the
queue unnotified. For anything that still slips through (a raw SQL cancellation, a maintenance period removed, a
policy change) **the waiting entries themselves are the durable record**: the worker re-evaluates every waiting
entry each run, so a queue can never stay stuck. This is tested by cancelling a reservation with raw SQL and letting
the worker serve the queue.

The reservation module does not depend on the waitlist: it exposes the small `WaitlistHook` interface
(`settle(resourceId)`, `settleInNewTransaction(resourceId)`) which the waitlist module implements, and a public
`ReservationHolds` API that is the only way the waitlist writes reservation rows.

## Transaction boundaries and locking

**One lock serializes everything for a resource: `SELECT ... FOR UPDATE` on the resource row.** Booking, cancelling a
reservation, joining, accepting, declining, cancelling an entry, and the worker all take it first, in the same
**global lock order**:

```
resource row  ->  waitlist entries (queue order)  ->  reservation rows
```

Entry-addressed operations (accept, decline, cancel) read the entry's resource id *without* a lock, lock that
resource, and only then lock and re-read the entry. Because every path uses the same order, they cannot deadlock
with each other, and every writer of one resource is serialized, in this or any other application instance. No
in-memory lock exists anywhere.

* `WaitlistService` (authorization, error translation) is not transactional; `WaitlistOperations` (one `@Transactional`
  method per operation) is. A database error rolls the whole transaction back first and only then reaches the service,
  which translates the few *expected* concurrency failures into `409`: a duplicate entry
  (`uq_waitlist_active_request`), a lost overlap race (`ex_reservations_no_overlap`), a deadlock victim or lock timeout
  (`PessimisticLockingFailureException`, "please retry"). Any other `DataIntegrityViolationException` propagates
  unchanged and becomes a generic `500`: unexpected failures are not disguised as conflicts, and no SQL is exposed.
* **Joining** checks "is the interval occupied?" and inserts the entry under the same lock that booking takes, so a
  booking cannot free or take the time between the check and the insert.
* **Accept racing expiry**: whichever transaction obtains the resource lock first decides. Either the entry is `BOOKED`
  and the hold `CONFIRMED`, or it is `EXPIRED` and the hold `CANCELLED`; never both, never neither (see the concurrency
  results below).
* **Two workers promoting the same entry**: serialized by the lock; the second sees the entry already `OFFERED` and
  does nothing.
* **A new booking racing with promotion**: the booking settles the queue first, so a waiting entry whose time is free
  receives its offer before the booking looks at the slot. The newcomer gets `409`.

## Database constraints (`V5__waitlist.sql`)

Additive migration; V1-V4 are untouched.

* `reservations`: new column `offer_expires_at`; `ck_reservations_status` now allows `OFFERED`;
  `ck_reservations_offer_expiry` requires an expiry for every `OFFERED` row; `ex_reservations_no_overlap` was dropped
  and re-created with the same name and `WHERE (status IN ('CONFIRMED', 'OFFERED'))`, so holds and bookings exclude
  each other and `CANCELLED` rows block nothing. The constraint remains the final authority: a raw-SQL race of mixed
  `OFFERED` and `CONFIRMED` inserts allows exactly one winner.
* `waitlist_entries`: composite foreign key `(resource_id, organization_id)` to `resources` (tenant consistency),
  `user_id` and `reservation_id` references `ON DELETE RESTRICT` (history is never deleted), `ck_waitlist_interval`,
  `ck_waitlist_status`, `ck_waitlist_state` (state shape, above).
* `uq_waitlist_active_request`: unique `(user_id, resource_id, starts_at, ends_at)` **where** status is `WAITING` or
  `OFFERED`: a user never has two active entries for the same exact interval, even under concurrent joins.
* `uq_waitlist_reservation`: a reservation belongs to at most one entry.
* Indexes: the FIFO queue (`resource_id, created_at, id` where `WAITING`), the expiry sweep (`offer_expires_at` where
  `OFFERED`), the user's list, and per-resource lists.
* `notifications`: per-user inbox (`ON DELETE CASCADE` from the user), partial index on unread rows.

## Notifications

There was no notification module, so a small in-application one was added (`com.slotwise.notification`): a persistent
per-user inbox, no email, SMS, push or external service. A notification is written **in the same transaction** as the
event it describes, so it exists if and only if the event was committed.

| Type | When |
| --- | --- |
| `WAITLIST_OFFER` | an offer was created for the user |
| `WAITLIST_OFFER_EXPIRED` | the user's offer ran out |
| `WAITLIST_INELIGIBLE` | a waiting request can no longer be served (with the reason) |
| `WAITLIST_REQUEST_EXPIRED` | a waiting request ended because its start came too close or passed |

The inbox shows in the navigation bar (unread count) and at `/notifications`. "Approaching expiry" reminders are not
implemented (see limitations); the offer notification and the entry page state the exact expiry.

## API

All under `/api/v1`, session cookie and CSRF as everywhere else. Errors are RFC 9457 problem documents.

| Method and path | Who | Success |
| --- | --- | --- |
| `POST /resources/{resourceId}/waitlist` | any active member of the resource's organization; body `{start, end}` (same conventions as booking) | 201, or 200 + `Idempotency-Replayed` when already waiting for exactly that interval |
| `GET /resources/{resourceId}/waitlist` | organization ADMIN or the resource's assigned manager; `view=ACTIVE\|HISTORY\|ALL`, paging | 200 (anonymous queue) |
| `GET /waitlist/me` | the caller; `view=ACTIVE\|HISTORY\|ALL`, paging | 200 |
| `GET /waitlist/{id}` | the entry's owner only | 200 |
| `POST /waitlist/{id}/accept` | the entry's owner only | 200 with the confirmed reservation |
| `POST /waitlist/{id}/decline` | the entry's owner only | 200 |
| `POST /waitlist/{id}/cancel` | the entry's owner only | 200 |
| `GET /notifications/me`, `GET /notifications/me/unread-count` | the caller | 200 |
| `POST /notifications/{id}/read`, `POST /notifications/read-all` | the caller | 204 |

| Status | Meaning |
| --- | --- |
| 400 | malformed input (bad date-time) |
| 401 / 403 | not signed in / not allowed (foreign and unknown ids are both 403) |
| 404 | resource hidden (inactive) from an ordinary member |
| 409 | the time is actually free (book it instead); no pending offer; already booked; lost a concurrent race, retry |
| 410 | the offer has expired |
| 422 | the interval breaks a booking rule (duration, grid, notice, advance window, hours, maintenance), per-resource entry cap, or the offer was withdrawn |

Joining applies the same rules as booking (the user's active-reservation limit is applied when an offer would be made,
not when joining), plus a cap of `slotwise.waitlist.max-active-per-user` (default 5) active entries per user and
resource. A free interval is refused with guidance rather than queued: after serving the queue, "free" means no
confirmed reservation or offer overlaps it.

**Privacy.** The manager queue identifies **nobody**: no user id, name or email, only order, requested times, state and
offer expiry. A user sees only their own entries and offers; the entry's tenant is derived from the row, never from the
request.

## Web UI

Dark navy and emerald pages: "Join the waitlist" links beside reserved windows on the availability page and on the
booking page; a join form (with a plain explanation of how offers work); **My waitlist** (`/waitlist`) with
active/history tabs, status, position, offer expiry; the **entry page** (`/waitlist/{id}`) with accept / decline /
leave buttons, visible expiry and minutes left, a link to the resulting reservation and the reason an entry ended; the
manager **queue** tab (`/resources/{id}/waitlist`); and the **notifications** inbox. Forms use the standard CSRF
token; every action re-checks authorization in the service.

## Failure and retry behaviour

* A request that loses a race gets a clean `409` and can simply be repeated; a deadlock victim gets "please retry".
* A settle that fails inside a user's transaction rolls that operation back, leaving the entry `WAITING`/`OFFERED` as
  before; the worker retries it. No state is ever half-applied.
* Repeating `accept`, `decline` or `cancel` is safe; repeating `join` returns the existing entry.
* The worker survives restarts and runs concurrently in several instances (each resource is serialized by its lock).
* After a restart, offers that expired meanwhile are released by the first sweep; no timer state is kept in memory.

## Concurrency test results

Run against PostgreSQL 17.12 with real threads and no mocks, checking the final database state
(`WaitlistConcurrencyIT`):

| Scenario | Result |
| --- | --- |
| 16 concurrent workers/settles promoting one waiting entry | exactly 1 offer, 1 hold row, 1 notification |
| Accept racing expiry, 20 rounds with both firing at the expiry instant | every round ended in one consistent state (`BOOKED`+`CONFIRMED` or `EXPIRED`+`CANCELLED`); both outcomes occurred; 0 inconsistent |
| 6 overlapping waiters competing for freed time, with workers and declines | 0 overlapping confirmed/offered pairs at every step; greedy-FIFO offers as documented |
| 6 ordinary bookings + 2 workers vs a waiting entry for a free time | 0 bookings, the waiter holds the offer, 6 conflicts |
| Cancellation racing 5 bookings with a waiter queued | 0 bookings, the waiter is offered |
| 20 concurrent joins by one user for one interval | 1 created, 19 replayed, 1 active entry |
| 8 concurrent joins by different users | 8 distinct strictly ordered `created_at`; offers follow that order |
| Two resources promoted at once | each offers its own waiter; no interference |
| 12 raw SQL inserts (mixed `OFFERED`/`CONFIRMED`) bypassing the application | exactly 1 winner |

See the README for the exact totals of the last full run.

## Known limitations

* A hold covers exactly the requested interval. There is no "any time between X and Y" or partial-fit matching.
* No reminder shortly before an offer expires, and no email, SMS or push delivery; only the in-application inbox.
* The queue position is a read-time snapshot (see above), never stored or guaranteed.
* The scheduled sweep looks at every resource with waiting entries each run; fine for this scale, and a work queue
  keyed by "resource changed" would be the next step for very large installations.
* Entries for a time whose conditions are only *temporarily* unmet (someone else's hold, the user's limit) stay
  `WAITING` until their start comes too close; they are then closed as `EXPIRED`.
* Maintenance periods, schedule changes and policy changes do not trigger promotion or ineligibility by themselves;
  the next sweep (default within 30 seconds) or the next touch of the resource does.
* One user may hold several waitlist entries for overlapping, different intervals; accepting one does not withdraw
  the others (cancel them yourself).
* No recurring waitlist requests, multi-resource requests, shared-capacity or seat-level booking.
