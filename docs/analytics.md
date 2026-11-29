# Analytics and reporting

A read-only module (`com.slotwise.analytics`) that answers: *how are our shared resources being used?* It reports
reservations, utilization, waitlist conversion and maintenance impact to organization administrators and to the
managers of individual resources. **PostgreSQL does all the aggregation**; the application receives already
aggregated rows (per resource, per day, per hour), never reservations, and nothing in the module writes.

## Who sees what

| Audience | Endpoints | Scope (derived from database records, never from the request) |
| --- | --- | --- |
| Organization administrator | `/organizations/{id}/analytics/{overview,reservations,utilization,waitlists,maintenance}` and `.csv` exports | the whole organization |
| Resource manager (or administrator) | `/organizations/{id}/analytics/managed/...` | a manager: only resources they are **currently, effectively assigned to** (active membership, still a `RESOURCE_MANAGER`, active organization). An administrator: the organization |
| Administrator or the resource's manager | `/resources/{id}/analytics/{overview,reservations,utilization,waitlists,maintenance}` and `.csv` | that resource; its organization comes from the resource row |

* Ordinary members, outsiders and anonymous users get `403` / `401` everywhere. A manager gets `403` on every
  organization-wide endpoint, including exports. Unknown and foreign organization or resource ids are both `403`.
* `resourceId` and `category` are **filters inside the authorized scope**. A `resourceId` outside the scope is `404`
  (so a foreign id and an unknown id look alike and never return data). Extra parameters such as `organizationId` are
  ignored.
* Demoting or deactivating a manager, or removing the assignment, takes effect on the next request.
* **Privacy.** Reports are aggregates over resources, categories, days and hours. No report or CSV contains a user id,
  name or email, and nothing is ever grouped by person, so small groups cannot expose an individual's booking
  behavior. (A resource used by one person still shows that the resource is used, but not by whom.)

## Reporting period and time zones

Parameters (all optional): `period`, `from`, `to`, `zone`, `resourceId`, `category`.

| `period` | Meaning (inclusive calendar dates) |
| --- | --- |
| `TODAY` | the reference date |
| `LAST_7_DAYS` | reference date minus 6 days, through the reference date |
| `LAST_30_DAYS` (default) | reference date minus 29 days, through the reference date |
| `THIS_MONTH` | the 1st of the reference month through the reference date (month to date) |
| `PREVIOUS_MONTH` | the whole previous calendar month |
| `CUSTOM` | `from` and `to`, both inclusive, at most **366 days**, between 2000-01-01 and 2100-12-31 |

`from`/`to` without a period mean `CUSTOM`; with any other period they are rejected (`400`) rather than ignored.
Invalid combinations, reversed ranges, unknown zones, a too-long category and a range over 366 days are all `400`
with a clear message. The cap bounds every report and every export.

**The convention.** The organization has no time zone of its own, so:

1. A period is a range of *calendar dates*. **Each resource reads those dates on its own IANA clock**: its window is
   `[from 00:00, to+1 00:00)` in the resource's zone, converted to exact instants by PostgreSQL
   (`timestamp AT TIME ZONE zone`). The 10th for a Tokyo room and the 10th for a New York room are different absolute
   intervals, and each contributes its own.
2. Reservation counts, hours, trends, weekday and hour buckets use the reservation's **start instant in the resource's
   local zone**. "09:00" in a histogram is 09:00 on the wall clock of whichever resource it belongs to.
3. Only the *relative* periods need "today": it is the date in the **reference zone** (`zone`; UTC by default for
   organization reports, the resource's own zone for resource reports).
4. All interval arithmetic uses exact instants. The JVM's default zone is never consulted.

## Metric definitions

### Reservations (`reservations`, and the cards of `overview`)

A *booking* is a reservation that is `CONFIRMED`, or `CANCELLED` after having been a booking. **Excluded**: `OFFERED`
holds, and `CANCELLED` waitlist holds that were never accepted (declined or expired offers; recognised by the reserved
`waitlist:` idempotency key with no waitlist entry that became `BOOKED` through them). An accepted offer is an
ordinary confirmed reservation; if it is later cancelled it counts as a cancelled booking.

| Metric | Definition |
| --- | --- |
| Confirmed | `CONFIRMED` reservations **starting** in the period |
| Cancelled | cancelled bookings (above) starting in the period |
| Upcoming | `CONFIRMED` reservations that have not ended yet (`ends_at > now`); **not** limited to the period |
| Cancellation rate | `cancelled / (confirmed + cancelled) × 100`; numerator: cancelled bookings; denominator: all bookings starting in the period. Unavailable (`null`) when the denominator is 0 |
| Confirmed hours | sum of the full durations of the confirmed reservations starting in the period |
| Average duration | confirmed hours in minutes ÷ confirmed count; `null` when none |
| By resource / category | the same counts and hours per resource, and per category (case-insensitive) |
| By weekday / hour / part of day | confirmed reservations by the local weekday and local start hour; parts: night 00-06, morning 06-12, afternoon 12-18, evening 18-24. A reservation is counted in the hour it **starts** |
| Trend | per local day (every day of the period, zeros included) and per month, confirmed and cancelled |
| Peaks | the three busiest start hours and weekdays |

### Utilization (`utilization`)

```
utilization % = confirmed reserved time ÷ usable operating time × 100
usable operating time = scheduled operating time − maintenance within it
reserved time        = confirmed reservation time inside operating hours and outside maintenance
```

* **Scheduled operating time**: for every local day of the period, the resource's weekly schedule intervals for that
  weekday, converted to instants. A DST day has its true elapsed length: a New York day scheduled `00:00-06:00` is
  **5 elapsed hours** on the spring-forward Sunday and **7** on the fall-back Sunday (both tested). Time outside the
  weekly schedule never counts, so a reservation partly outside opening hours contributes only the part inside.
* **Maintenance** (non-cancelled periods) reduces the denominator by the part that overlaps operating hours, and any
  reservation time that falls inside a maintenance period is removed from the numerator, so utilization never exceeds
  100 % because of overlapping rows. Maintenance outside operating hours costs nothing.
* `OFFERED` holds and `CANCELLED` reservations never count as occupied time.
* **No operating time means no figure**: a resource with no schedule (or only maintenance) in the period has
  utilization `null` ("not available"), never `0 %`. Category and organization utilization are recomputed from the
  summed hours, never averaged from percentages. Daily utilization has one point per day, `null` on days without
  usable time.
* Included: resources that are `ACTIVE` or `UNDER_MAINTENANCE`; excluded: `INACTIVE`. *Total active resources* counts
  `ACTIVE` only. A resource-level `UNDER_MAINTENANCE` status is a current flag with no history, so it does not reduce
  usable time (only maintenance *periods* do); this is stated in the report's notes.
* *Most used* / *least used*: the five highest / lowest utilization among resources that have a figure (ties by name).

### Waitlists (`waitlists`)

The **cohort** is the entries *created* in the period (in the resource's zone).

| Metric | Definition |
| --- | --- |
| Entries | cohort size |
| Offers created | cohort entries that were ever offered (`offered_at` set): statuses `OFFERED`, `BOOKED`, and entries closed after an offer |
| Accepted | status `BOOKED` |
| Declined | `CANCELLED` with reason `DECLINED` |
| Offers expired | `EXPIRED` with reason `OFFER_EXPIRED` |
| Ineligible | status `INELIGIBLE` (with or without an earlier offer) |
| Cancelled by user / request ended | `CANCELLED_BY_USER` (includes a withdrawn offer) / `EXPIRED` with `START_PASSED` |
| Still waiting, open offers | cohort entries currently `WAITING` / `OFFERED` |
| Currently waiting | live count of `WAITING` entries in scope, **not** limited to the period |
| **Conversion rate** | `accepted / entries × 100` |
| Offer acceptance rate | `accepted / offers created × 100` |
| Average time to offer | mean of `offered_at − created_at` over offered entries, in seconds |
| Average time to accept | mean of `closed_at − offered_at` over `BOOKED` entries, in seconds |

Every ratio and average is `null` ("not available") when its denominator is zero.

### Maintenance (`maintenance`)

Non-cancelled periods overlapping the period, **clipped to the period** per resource zone. `totalHours` is wall-clock
time (24-hour days). `hoursWithinOperatingTime` is the part inside scheduled operating hours, i.e. the capacity that
was actually lost, and `percentOfOperatingTimeLost` is that over scheduled operating time. These are never mixed with
reserved time. By resource, by category, by month (a period is placed in the local month in which it starts, or in
which the period begins if it started earlier), and the five resources with the most maintenance.

## Query and indexing strategy

* **One scoped CTE per query** selects the organization's resources (optionally an id list, one resource, one
  category) and computes each resource's window as instants. It is the tenant boundary of every query, and no query
  touches reservations without joining it.
* **Conditional aggregation** (`count(*) FILTER (WHERE ...)`) produces confirmed, cancelled, offered and outcome
  counts in one pass per resource. Per-day, per-hour and per-month series are `GROUP BY` queries returning at most a
  few hundred rows.
* **Utilization** is a set-based query: `generate_series` of dates × schedule rows → operating interval per resource
  and day (`tstzrange`), then three `LEFT JOIN LATERAL` lookups (maintenance overlap, reservation overlap,
  reservation∩maintenance) using range intersection `*`. Within one resource, schedule intervals, maintenance periods
  and confirmed reservations never overlap each other (they are protected by exclusion constraints), so the sums do
  not double count.
* **No new indexes and no migration.** The existing ones serve every query: `ix_reservations_resource_start`
  (per-resource date window), the GiST exclusion indexes `ex_reservations_no_overlap` and
  `ex_resource_maintenance_no_overlap` (overlap lookups), `ix_waitlist_resource`, `ix_resources_org_status`. A report
  adds no write cost.
* No Redis, Kafka or materialized views: direct queries are fast enough (below).
* Strictly read-only: every service method is `@Transactional(readOnly = true)`, and a test checks that generating
  every report and export leaves row counts unchanged.

**Measured** (PostgreSQL 17.12 on the development machine, 50 resources in three time zones, 150 000 reservations,
10 000 waitlist entries, a full year, including HTTP and JSON): reservations about 0.7 s, utilization about 0.8 s,
waitlists about 0.04 s, maintenance about 0.8 s, overview about 1.5 s. `EXPLAIN (ANALYZE, BUFFERS)` shows: the
reservation statistics use `Index Scan using ix_reservations_resource_start` (86 ms execution); the daily utilization
query uses `Bitmap Index Scan on ex_reservations_no_overlap` and `Index Scan using ex_resource_maintenance_no_overlap`
for its 18 250 resource-days, with no sequential scan of `reservations` (589 ms execution). The only sequential scans
are of the small `resources` and `resource_schedules` tables. (`AnalyticsPerformanceIT` prints these on every run.)

## CSV export

`GET .../analytics/reservations.csv` and `.../analytics/utilization.csv` (organization and resource level, administrators
and the resource's managers; **there is no export of the managed-resources view**).

* **Authorization, scope and filters are identical to the JSON reports** (same service method, same period, `resourceId`
  and `category` parameters). Authorization and validation run *before* any byte is written, so a refused or invalid
  request is an ordinary problem document with no `Content-Disposition`, never a half-written file.
* **Streaming**: rows are read through a database cursor (fetch size 500) and written straight to the response; the
  result is never held in memory. The 366-day cap bounds the size (a test streams 5 000 rows).
* `reservations.csv`: `reservation_id, resource, category, status, starts_local, ends_local, time_zone, duration_minutes`
  (bookings only: confirmed and cancelled, ordered by start time; no user data). `utilization.csv`: one row per resource and
  operating day: `resource, category, time_zone, date, operating_hours, maintenance_hours, usable_hours, reserved_hours,
  utilization_percent` (the percentage cell is empty when nothing was usable).
* **Escaping**: RFC 4180 (comma, quote, CR/LF quoted, quotes doubled, CRLF line ends, UTF-8). **Formula injection**: any
  *text* cell starting with `=`, `+`, `-`, `@`, tab or CR is prefixed with `'` so spreadsheets show it as text (resource
  names and categories are user-controlled). Numbers are never altered.
* File name: `slotwise-<reservations|utilization>-<organization slug | resource-<8 hex>>-<from>_to_<to>.csv`, built only
  from a validated slug, a UUID prefix and dates. `Cache-Control: no-store`.

## Dashboards

* Organization (`/organizations/{id}/analytics`, administrators), managed resources
  (`/organizations/{id}/analytics/managed`, managers; administrators see everything) and resource
  (`/resources/{id}/analytics`, with an "Analytics" tab).
* Period selector, custom dates, resource and category filters; plain `GET`, so every view has a shareable URL. An
  invalid filter shows a message above the default report.
* Summary cards; reservations-per-day bars (confirmed and cancelled), utilization by resource (bars plus a table with
  hours), most and least used, daily utilization, peak start hours, weekday and part-of-day tables, category and resource
  tables, waitlist metrics, maintenance impact. Charts are dependency-free CSS bars with labels, units, `role="img"` and
  hover text; every chart has a table or text alternative and an **empty state**; "n/a" is shown where a figure is
  not available. No personal data appears.
* A manager without assignments sees an explanation, never the organization's data.

## Known limitations

* A reservation is attributed to the day and hour it **starts**; a booking spanning midnight or several hours is not
  split in the count/hour/weekday statistics (utilization, which measures time, *is* exact).
* A schedule interval that begins inside a DST gap (for example 02:30 on the spring-forward day) is converted by
  PostgreSQL, which moves it forward by the gap; the Java availability code may treat that edge differently. Schedules
  that start or end on a normal time (the usual case) are exact.
* A resource's status history is not stored, so utilization uses the *current* status filter (inactive resources are
  left out even for periods when they were active) and cannot subtract past "under maintenance" status time; use
  maintenance periods for that.
* "Upcoming" and "currently waiting" are live figures, not period-bound. THIS_MONTH is month to date.
* Percentages are rounded to two decimals; hours to two decimals; seconds to whole numbers.
* Aggregation scans each resource's index range per report; at much larger scale a periodically refreshed summary table
  would be the next step. Not needed, and not added, at the measured volumes.
* No PDF reports, forecasts or recommendations; no export of the manager view; no per-user breakdown (by design).
