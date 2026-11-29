# SlotWise

SlotWise is a multi-tenant resource reservation and queue management platform: organizations publish
shared resources (labs, study rooms, meeting rooms, sports facilities, equipment), users book them, and
FIFO waitlists offer a freed time to the next person in line, who then accepts or declines it.

It is built as a **modular monolith** on Java 25, Spring Boot 4.2 and PostgreSQL, with the database acting
as the final authority on booking conflicts.

> **Status: milestone 5 (analytics and reporting) complete.** On top of the reservation engine and waitlists
> (milestones 3 and 4), administrators and resource managers get tenant-isolated, read-only reports: reservation
> counts and cancellation rate, DST-correct resource utilization, waitlist conversion and maintenance impact, as JSON,
> dashboards and CSV exports, all aggregated inside PostgreSQL. External notification channels are **not implemented
> yet** (see [Roadmap](#roadmap)). Design details: [docs/architecture.md](docs/architecture.md),
> [docs/resources.md](docs/resources.md), [docs/reservations.md](docs/reservations.md),
> [docs/waitlists.md](docs/waitlists.md) and [docs/analytics.md](docs/analytics.md).

## Screenshots

Captured from the running application (demonstration data only).

<table>
  <tr>
    <td align="center" width="50%">
      <img src="report/screenshots/s18_admin_dashboard.jpg" alt="Dashboard" width="100%"><br>
      <sub><b>Dashboard</b>: organizations and shortcuts</sub>
    </td>
    <td align="center" width="50%">
      <img src="report/screenshots/s04_resources.jpg" alt="Resource browsing" width="100%"><br>
      <sub><b>Resources</b>: browse and filter shared resources</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="report/screenshots/n09_availability_book_button.jpg" alt="Availability" width="100%"><br>
      <sub><b>Availability</b>: opening hours, reserved and free times</sub>
    </td>
    <td align="center" width="50%">
      <img src="report/screenshots/s08_booking_form.jpg" alt="Reservation booking" width="100%"><br>
      <sub><b>Booking</b>: reserve a time with the booking rules shown</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="report/screenshots/s12_waitlist_waiting.jpg" alt="Waitlist" width="100%"><br>
      <sub><b>Waitlist</b>: a FIFO queue entry for a taken time</sub>
    </td>
    <td align="center" width="50%">
      <img src="report/screenshots/s20_analytics_top.jpg" alt="Analytics" width="100%"><br>
      <sub><b>Analytics</b>: utilization, cancellations and CSV exports</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="report/screenshots/s19_resource_reservations.jpg" alt="Resource management" width="100%"><br>
      <sub><b>Resource management</b>: reservations, schedule, maintenance, managers</sub>
    </td>
    <td align="center" width="50%">
      <img src="report/screenshots/n01_map_white_markers.jpg" alt="Campus map" width="100%"><br>
      <sub><b>Campus map</b>: Thapar demonstration inventory</sub>
    </td>
  </tr>
</table>

## Features

- **Accounts:** registration with server-side validation, normalized unique email, BCrypt-hashed passwords,
  account status (`ACTIVE`/`DISABLED`), creation/update timestamps.
- **Authentication:** secure server-side sessions for the web UI and the JSON API, session-id regeneration on
  login, proper logout, CSRF protection, idle timeout. No JWT.
- **Profile:** view and rename yourself, change your password (current password required), see your memberships.
- **Organizations:** create an organization (you become its first administrator, atomically), view and edit it.
- **Membership:** one membership per user and organization, roles `USER`, `RESOURCE_MANAGER`, `ADMIN` scoped to
  the organization, `ACTIVE`/`INACTIVE` status. Administrators list, add (by email of a registered user),
  re-role, deactivate/reactivate and remove members. The last active administrator cannot be removed or demoted.
- **Tenant isolation:** every organization operation is authorized on the server against the caller's current
  membership (see [Role and tenant-isolation model](#role-and-tenant-isolation-model)).
- **Errors:** one consistent strategy: RFC 9457 problem documents for the API, friendly pages for browsers.
- **Resources:** organization-owned resources (computer labs, study rooms, equipment, ...) with a free-text
  category, location, capacity, IANA time zone and status `ACTIVE`/`INACTIVE`/`UNDER_MAINTENANCE`. Deactivation is a
  soft delete. Members browse and filter; administrators create and deactivate; edits go to administrators and
  the managers assigned to the resource.
- **Resource managers:** a `RESOURCE_MANAGER` manages only the resources an administrator explicitly assigns
  (dedicated table, duplicates impossible, deactivated members lose the privilege immediately).
- **Weekly schedules:** several opening intervals per weekday, closed days, no overlaps, no overnight intervals,
  local times in the resource's own time zone with documented daylight-saving behaviour.
- **Maintenance periods:** half-open `[start, end)` closures; overlaps are rejected by the application *and* by a
  PostgreSQL exclusion constraint; cancelling keeps the history.
- **Availability:** read-only calculation of a date's operating hours minus maintenance, in local time.
- **Booking calendar** (`/resources/{id}/calendar`): an interactive weekly time grid in the resource's own time zone.
  Pick an available time, choose a duration allowed by the booking policy, review and confirm; it uses the existing
  booking endpoint and confirmation page, so the database still decides conflicts. Week navigation, jump to a date,
  DST-aware (23/25-hour days; both passes of an autumn repeated hour are selectable and book their own exact instant),
  keyboard accessible, day-by-day on phones, no dependencies. Its browser logic has dependency-free specs:
  `.\scripts\js-tests.ps1` (headless Chrome/Edge, no Node). Details and limitations: [docs/calendar.md](docs/calendar.md).
- **Reservations:** exclusive booking of a whole resource for `[start, end)` (adjacent bookings allowed), owner
  taken from the session, per-resource policies (duration, slot grid, notice, advance window, cancellation cutoff,
  active limit), **database-enforced no-overlap** (`EXCLUDE USING gist` on `tstzrange`, confirmed rows only),
  **idempotent creation** with `Idempotency-Key`, cancellation that releases the slot immediately and keeps history,
  paged history and administrator/manager views. Availability subtracts schedule, maintenance **and** reservations.
- **Waitlists:** join the waitlist for an exact occupied interval (same rules as booking; refused with guidance if
  the time is actually free). When the time frees up (a cancellation, a declined or expired offer) the **earliest
  eligible waiter** (FIFO by `created_at`, then id) is offered it: an `OFFERED` reservation **holds** the interval
  against everyone else, expires after a configurable time (default 10 minutes) and becomes `CONFIRMED` only when the
  user explicitly accepts. Declining, expiry and cancelling pass the time on; ineligible waiters are closed and never
  stall the queue. Promotion happens in the same transaction as the release, a scheduled worker expires offers and
  repairs anything missed, and the database exclusion constraint covers holds and bookings alike.
  **Confirmed reservations and temporary offers are different things**; see
  [docs/waitlists.md](docs/waitlists.md#confirmed-reservations-versus-temporary-offers).
- **Analytics:** read-only reports for organization administrators and for resource managers (only their assigned
  resources): confirmed/upcoming/cancelled reservations, **cancellation rate** (cancelled ÷ bookings), reserved hours,
  groupings by resource, category, weekday and hour, trends, peak periods; **utilization** = confirmed reserved time ÷
  (scheduled operating time − maintenance) with exact elapsed hours on DST days and each resource's own time zone;
  **waitlist conversion** and timing; maintenance impact. Period selector (today, 7/30 days, this/previous month,
  custom up to 366 days), resource/category filters, dashboards with dependency-free charts and CSV exports with
  formula-injection protection. `OFFERED` holds and unaccepted holds are never counted as reservations. No user data
  in any report. Definitions and formulas: [docs/analytics.md](docs/analytics.md).
- **Notifications:** a small in-application inbox (unread count in the navigation bar) for offers, expired offers
  and requests that can no longer be served. No email, SMS or push.
- **Web UI:** dark navy/emerald Thymeleaf pages: register, sign in, dashboard, profile, new organization,
  organization overview and member management, resource discovery, details, availability, create/edit,
  schedule, maintenance and manager assignment, booking and history, the waitlist (join, my waitlist, offer page
  with accept/decline, anonymous manager queue) and the notification inbox.

## Tech stack

| Area | Choice |
| --- | --- |
| Language / build | Java 25 (LTS), Maven (wrapper included) |
| Framework | Spring Boot 4.2.0: Web MVC, Data JPA (Hibernate), Security, Validation, Actuator |
| Database | PostgreSQL 17, schema managed by Flyway |
| Views | Thymeleaf + Bootstrap 5.3 (served from a WebJar, no CDN) |
| API docs | springdoc-openapi 3.2.1 (disabled in `prod`) |
| Tests | JUnit 5, Mockito, Spring Test, Testcontainers (PostgreSQL) |
| Local infra | Docker Compose |

## Prerequisites (Windows 11, PowerShell)

1. **JDK 25** (the Maven wrapper downloads Maven itself, so Maven is optional):

   ```powershell
   winget install EclipseAdoptium.Temurin.25.JDK
   ```

   Open a new terminal and confirm `java -version` reports `25`.

2. **Docker Desktop** (runs PostgreSQL and the Testcontainers tests):

   ```powershell
   winget install Docker.DockerDesktop
   ```

   Start Docker Desktop and wait until it reports "Engine running".

## Quick start

Run everything from the project root.

```powershell
# 1. Create your local, git-ignored environment file with a generated random database password
.\scripts\init-env.ps1            # Linux/macOS: ./scripts/init-env.sh ; never overwrites an existing .env
```

```powershell
# 2. Start PostgreSQL
docker compose up -d
docker compose ps        # wait until the postgres service is "healthy"
```

```powershell
# 3. Start the application (Flyway migrates the schema on startup)
.\mvnw.cmd spring-boot:run
```

Then open <http://localhost:8080/>, choose **Create account**, register, sign in and create an organization.

| URL | Purpose |
| --- | --- |
| <http://localhost:8080/> | Landing page |
| <http://localhost:8080/register>, `/login` | Create an account / sign in |
| <http://localhost:8080/dashboard> | Your organizations |
| <http://localhost:8080/profile> | Profile, password, memberships |
| <http://localhost:8080/organizations/new> | Create an organization |
| <http://localhost:8080/actuator/health> | Health probe (includes the database check) |
| <http://localhost:8080/swagger-ui.html> | API documentation (non-production profiles) |

Stop everything:

```powershell
# Ctrl+C stops the application; then:
docker compose down         # keeps data
docker compose down -v      # also deletes the database volume
```

### Without Docker (portable PostgreSQL, verified on Windows 11)

If Docker Desktop is not available, `scripts\local-demo.ps1` runs everything from the project folder: it uses the JDK
in `.tools\jdk-25` (or `JAVA_HOME`), downloads a portable PostgreSQL 17 once into `.tools\pg-demo` (git-ignored, random
local password), builds the jar on first use and starts the application.

```powershell
.\scripts\local-demo.ps1 Start    # database + application, waits until healthy (http://localhost:8080)
.\scripts\local-demo.ps1 Seed     # demo accounts, organization, three resources, bookings and a waitlist story
.\scripts\local-demo.ps1 Status
.\scripts\local-demo.ps1 Stop     # data is kept;  Reset  also deletes the demo database
```

Fictional, local-only demo accounts created by `Seed`: `admin@demo.test` (organization administrator), `alice@demo.test`,
`bob@demo.test`, `carol@demo.test`. **There is no built-in password:** the seed script requires one that you choose for your own
machine, supplied with `-Password` or the environment variable `SLOTWISE_DEMO_PASSWORD` (10 to 72 bytes), for example
`$env:SLOTWISE_DEMO_PASSWORD = '<your password>'; .\scripts\local-demo.ps1 Seed`. It never changes the password of an existing
account (it signs in to existing accounts with the password you supply). The seed script talks to the public
REST API only and can be run again safely. To show offers expiring quickly, start the application with
`SLOTWISE_WAITLIST_OFFERDURATION=PT1M` and `SLOTWISE_WAITLIST_WORKER_INTERVAL=PT5S` in the environment (tested: an offer
expired and the next waiter was notified without any user action).

### Thapar Institute campus demo (optional, additive)

A second, realistic demonstration organization, **Thapar Institute (TIET), Patiala Campus**, adds a campus overview, library
seat floors, an interactive campus map (21 markers, 16 hostels) and 100 resources in `Asia/Kolkata` (the 72 original resources plus 28 illustrative hostel guest rooms; two per hostel, simulated requests). It is **separate from `Seed`**: it is seeded by the
application itself, only when asked, and it never changes or deletes existing data (rerunning it changes nothing).

```powershell
$env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED = 'true'     # explicit opt-in for this start only
.\scripts\local-demo.ps1 Start                        # the application adds the organization after the schema is ready
Remove-Item Env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED   # unset = off, the default everywhere
```

Sign in as `admin@demo.test` (it is added as an administrator of the new organization; its other memberships stay as they were)
or as `student.one@thapar.demo.test`, then open *Demo organization -> Campus facilities*. Accounts, the evidence for every
facility and what is illustrative are in [docs/thapar-campus-inventory.md](docs/thapar-campus-inventory.md). Variables:
`SLOTWISE_CAMPUS_THAPAR_DEMO_PASSWORD` (**required whenever the switch is on, no default**: the start fails with a clear message if it
is missing, blank or outside 10 to 72 bytes; it is applied only to accounts the seed newly creates, never to existing ones) and the
optional `SLOTWISE_CAMPUS_THAPAR_DEMO_ADMIN_EMAIL` (default `admin@demo.test`). Without the switch the seeder does not even exist as a bean; the `prod` profile refuses to start
with it on (`ProductionSafetyCheck`). **Starting the live demo with this variable
writes to its database (additively); do it deliberately, never with `Reset`.** Test it first on a scratch database and port.

Running the Maven wrapper by hand needs `JAVA_HOME`, for example
`$env:JAVA_HOME = (Resolve-Path .tools\jdk-25).Path` before `.\mvnw.cmd clean verify`.

## Docker deployment and CI

Besides the development PostgreSQL in `docker-compose.yml` and the portable Windows demo above, the repository ships a
production-minded container setup. Full guide (reverse proxy, backup and restore, upgrades, troubleshooting):
**[docs/deployment.md](docs/deployment.md)**.

```powershell
.\scripts\init-env.ps1                                           # .env with a generated database password (Linux/macOS: ./scripts/init-env.sh)
docker compose -f docker-compose.prod.yml up -d --build           # application + PostgreSQL 17
docker compose -f docker-compose.prod.yml ps                      # wait until both services are "healthy"
# open http://localhost:8080/
docker compose -f docker-compose.prod.yml down                    # stop; the database volume is kept
```

- `Dockerfile`: multi-stage (JDK 25 builds with the Maven wrapper, a minimal Alpine JRE 25 runs), non-root user,
  layered jar, `prod` profile, health check on `/actuator/health/readiness`, graceful shutdown. No secrets in the image.
- `docker-compose.prod.yml`: PostgreSQL is **not** published; only the application port is (loopback by default); the
  database lives in a named volume that survives `down`; the app waits for a healthy database; Flyway migrates on start.
- `.github/workflows/ci.yml`: Java 25 build and the full test suite against PostgreSQL 17, a Testcontainers run, the
  headless-Chrome calendar specs, Compose validation, an image build (never pushed) and a real Compose smoke test.
- `scripts/smoke.sh`: black-box check of a running instance (health, security, end-to-end through the database).

The Windows portable demo (`scripts\local-demo.ps1`) is independent of Docker and is unchanged.

## Build and test

```powershell
.\mvnw.cmd test            # unit and web-layer tests (*Test): no Docker needed
.\mvnw.cmd verify          # everything above plus integration tests (*IT) against real PostgreSQL
.\mvnw.cmd clean verify    # full clean build (recommended before committing)
```

Integration tests start a disposable `postgres:17-alpine` container through Testcontainers, so Docker must be
running. The database is truncated before every API-level test. If Docker is unavailable, the database-backed tests
are **skipped** (with the reason shown, never reported as passed) unless you point them at a *disposable*
PostgreSQL database whose contents may be erased:

```powershell
$env:SLOTWISE_TEST_DB_URL = 'jdbc:postgresql://localhost:5432/slotwise_test'
$env:SLOTWISE_TEST_DB_USER = 'slotwise'
$env:SLOTWISE_TEST_DB_PASSWORD = '<password of a disposable database>'
```

The calendar's browser logic has 35 dependency-free specs that run in headless Chrome or Edge (no Node):
`.\scripts\js-tests.ps1` (details in [docs/calendar.md](docs/calendar.md#automated-javascript-specs)). They are separate from
`verify`; CI runs them in their own job.

What the tests cover: email normalization, password policy, registration/validation rules, password handling,
membership and last-administrator rules (unit, mocked persistence); registration, duplicate email, hashed
persistence, login/logout, session fixation, CSRF, profile, organization lifecycle, membership administration,
database constraints and a concurrent last-administrator race (integration, real PostgreSQL); and an explicit
cross-tenant suite (`TenantIsolationIT`) for user-vs-user, organization-vs-organization, resource manager vs
administrator, self-promotion, forged organization ids, anonymous access, disabled users and inactive memberships.

Milestone 5 adds unit tests for period resolution, ratio and zero-denominator rules, CSV escaping and formula
protection and every aggregation formula, and PostgreSQL integration tests that check each figure against a hand-computed
dataset (`AnalyticsCalculationIT`: counts, cancellation rate, hours, utilization with maintenance, holds and cancelled
rows excluded, waitlist cohort, empty data, date boundaries), DST and multiple time zones (`AnalyticsTimeZoneIT`),
tenant isolation and role checks for every JSON and CSV endpoint (`AnalyticsSecurityIT`), CSV format and safety
(`AnalyticsExportIT`), the dashboards, and a volume test with query plans (`AnalyticsPerformanceIT`).

Milestone 4 adds unit tests for the waitlist and hold state machines, the promotion engine's decisions (offer,
keep waiting, close), settings validation and error translation, and PostgreSQL integration tests for joining,
the offer/accept/decline/expiry lifecycle, queue policy, security and privacy (`WaitlistSecurityIT`), notifications,
the scheduled worker, the browser flows, and the concurrency suite (`WaitlistConcurrencyIT`): many workers promoting
one entry, **acceptance racing expiry**, overlapping waiters, bookings racing promotion, concurrent joins, FIFO under
concurrent joins, unrelated resources and raw SQL bypassing the application. Details:
[docs/waitlists.md](docs/waitlists.md#concurrency-test-results).

Milestone 3 adds unit tests for the booking and cancellation rules, status transitions, request fingerprints,
the order of booking checks and the translation of database errors, and PostgreSQL integration tests for booking,
policies, time zones and daylight saving, idempotency (including concurrent retries), cancellation, tenant isolation
and the seven explicit security cases, availability after booking/cancellation, the browser flows, and the
concurrency suite: **50 simultaneous requests for one interval must yield exactly one reservation and 49 conflicts**
(`ReservationConcurrencyIT`), plus 50 raw SQL inserts that bypass the service. Details:
[docs/reservations.md](docs/reservations.md#concurrency-testing-strategy).

Milestone 2 adds: schedule and maintenance validation, availability arithmetic including time zones and
daylight-saving transitions, time-zone and capacity validation, assignment rules (unit); and, against real
PostgreSQL, resource CRUD and visibility, `ResourceAuthorizationIT` (cross-organization denial, manager scoping,
inactive/demoted/suspended access loss, escalation attempts, forged ids), `ManagerAssignmentIT`, `ScheduleIT`,
`MaintenanceIT` (including database-level overlap protection and concurrent writers), `AvailabilityIT` and
`ResourceWebFlowIT`.

## Configuration

All settings come from environment variables; for local development the same names are read from `.env`
(copy of `.env.example`). Real environment variables take precedence over `.env`.

| Variable | Default | Notes |
| --- | --- | --- |
| `SLOTWISE_DB_PASSWORD` | none, **required** | Database password; the app refuses to start without it |
| `SLOTWISE_DB_URL` | `jdbc:postgresql://localhost:5432/slotwise` | JDBC URL |
| `SLOTWISE_DB_USER` | `slotwise` | Database user |
| `SLOTWISE_DB_NAME`, `SLOTWISE_DB_PORT` | `slotwise`, `5432` | Used by `docker-compose.yml` |
| `SLOTWISE_DB_POOL_SIZE` | `10` | Hikari pool size |
| `SLOTWISE_PORT` | `8080` | HTTP port |
| `SLOTWISE_COOKIE_SECURE` | `false` | Forced to `true` by the `prod` profile |
| `SPRING_PROFILES_ACTIVE` | `dev` | `dev`, `test` or `prod` (the Docker image defaults to `prod`) |
| `SLOTWISE_WAITLIST_OFFER_DURATION` | `PT10M` | Readable alias of the offer duration (see below) |
| `SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED` | `false` | Adds the Thapar campus demo organization at start-up (additive, idempotent; `prod` refuses to start with it on) |
| `SLOTWISE_HTTP_PORT`, `SLOTWISE_BIND_ADDRESS`, `SLOTWISE_VERSION`, `SLOTWISE_APP_MEMORY` | `8080`, `127.0.0.1`, `local`, `768m` | Used by `docker-compose.prod.yml` only |

The `prod` profile also refuses to start with a blank, shorter-than-12-character or well-known placeholder database
password (`ProductionSafetyCheck`), and never prints it. All variables: [docs/deployment.md](docs/deployment.md#environment-variables).

Waitlist settings (`application.yml`, overridable like any Spring property): `slotwise.waitlist.offer-duration`
(environment: `SLOTWISE_WAITLIST_OFFER_DURATION`, or the long-standing `SLOTWISE_WAITLIST_OFFERDURATION`, which is Spring's
relaxed-binding spelling and still works; default `PT10M`, valid 1 minute to 24 hours),
`slotwise.waitlist.max-active-per-user` (default 5), `slotwise.waitlist.worker.enabled` (default `true`) and
`slotwise.waitlist.worker.interval` (default `PT30S`). Invalid values stop the application at start-up.

Property `slotwise.security.bcrypt-strength` (default 12) sets the BCrypt cost; only the `test` profile lowers it.
Never commit `.env`; it is git-ignored.

## Database schema

Flyway migrations live in `src/main/resources/db/migration` and are never edited once applied.

| Migration | Content |
| --- | --- |
| `V1__enable_extensions.sql` | `btree_gist` (for the reservation exclusion constraints) |
| `V2__identity_and_organizations.sql` | `users`, `organizations`, `organization_members` |
| `V3__resources.sql` | `timerange` type, `resources`, `resource_manager_assignments`, `resource_schedules`, `resource_maintenance` |
| `V4__reservations.sql` | `reservation_policies`, `reservations` (exclusion constraint, `UNIQUE (user_id, idempotency_key)`) |
| `V5__waitlist.sql` | reservation status `OFFERED` + `offer_expires_at`, exclusion constraint extended to holds, `waitlist_entries`, `notifications` |
(Analytics needs no migration: it reads existing tables through existing indexes.)


```
users                      organizations                 organization_members
-----                      -------------                 --------------------
id uuid PK                 id uuid PK                    id uuid PK
email  UNIQUE (normalized) name                          organization_id FK -> organizations  (cascade)
password_hash              slug UNIQUE, format CHECK     user_id         FK -> users          (cascade)
full_name                  description (nullable)        role    CHECK USER|RESOURCE_MANAGER|ADMIN
status CHECK ACTIVE|       status CHECK ACTIVE|          status  CHECK ACTIVE|INACTIVE
       DISABLED                   SUSPENDED              created_at, updated_at
created_at, updated_at     created_at, updated_at        UNIQUE (organization_id, user_id)
                                                         index (user_id); partial index on active admins
```

Resource tables (details and rationale in [docs/resources.md](docs/resources.md)):

```
resources                       resource_manager_assignments        resource_schedules
---------                       ----------------------------        ------------------
id uuid PK                      id uuid PK                          id uuid PK
organization_id FK (restrict)   organization_id, resource_id,       resource_id FK (cascade)
name  UNIQUE per org,           user_id                             day_of_week 1..7 (ISO)
      case-insensitive          FK (resource_id, organization_id)   opens_at, closes_at  time
category (free text)               -> resources(id, organization_id) CHECK opens < closes <= 23:59,
location, description           FK (organization_id, user_id)              whole minutes
capacity CHECK 1..100000           -> organization_members          EXCLUDE overlapping intervals
time_zone (IANA id)             UNIQUE (resource_id, user_id)       (gist, per resource and weekday)
status CHECK ACTIVE|INACTIVE|
       UNDER_MAINTENANCE        resource_maintenance
created_at, updated_at          --------------------
                                id uuid PK, resource_id FK (restrict)
                                starts_at, ends_at timestamptz  CHECK ends_at > starts_at
                                reason, created_by FK (set null), cancelled_at
                                EXCLUDE overlapping [starts_at, ends_at) per resource
                                       while not cancelled (gist)
```

## Authentication and sessions

One mechanism: a server-side session in the `SLOTWISE_SESSION` cookie (`HttpOnly`, `SameSite=Lax`, `Secure` in
`prod`, 30 minute idle timeout). The browser uses form login (`POST /login`, `POST /logout`); API clients use the
JSON endpoints below, which create the identical session. The session id is regenerated on login. CSRF protection
is always on: forms carry the token automatically, API clients fetch it from `GET /api/v1/auth/csrf` and send it
in the returned header name (`X-CSRF-TOKEN`) on every `POST`/`PATCH`/`DELETE`.

Unauthenticated: `/api/**` answers `401`, browser routes redirect to `/login`. Disabling an account ends its
sessions on their next request.

## Role and tenant-isolation model

Roles belong to a *membership*, not to a user. Authorization is decided on the server, per request, from the
database, by `@orgAccess` (`isMember`, `isResourceManager`, `isAdmin`) in `@PreAuthorize` annotations on service
methods. Non-members, inactive members and members of suspended organizations are all denied identically (403).
Queries are organization-scoped, request bodies carry no authority, and templates merely hide controls.
Full explanation and the recipe for future modules: [docs/architecture.md](docs/architecture.md).

| Capability | USER | RESOURCE_MANAGER | ADMIN |
| --- | :-: | :-: | :-: |
| View organization | yes | yes | yes |
| Edit organization, manage members | no | no | yes |
| Browse active resources, details, schedule, availability | yes | yes | yes |
| See inactive resources | no | only assigned ones | all |
| Create resources, deactivate or reactivate them | no | no | yes |
| Edit details, set ACTIVE/UNDER_MAINTENANCE, edit schedule, manage maintenance | no | assigned resources only | all |
| View a resource's managers and maintenance list | no | assigned resources only | all |
| Assign and remove resource managers | no | no | yes |

A manager's rights come from an assignment row *and* an active `RESOURCE_MANAGER` membership; losing either
removes them at once. Creation of resources is administrator-only by design (see [docs/resources.md](docs/resources.md)).

## API

Base path `/api/v1`. JSON in and out; errors are `application/problem+json`
(`400` validation with an `errors` map, `401`, `403`, `404`, `409`, `422`, `429` for sign-in throttling, `500`). All endpoints
except `/auth/**` require a session. Interactive documentation: `/swagger-ui.html` (non-production).

**Paged lists.** Every list that can grow returns the same envelope, never a bare array:
`{"content": [...], "page": 0, "size": 20, "totalElements": 45, "totalPages": 3}`. Query parameters `page` (from 0; a negative
value means 0) and `size` (default 20, at most 100; larger values are clamped). Pages past the end return an empty `content`.

> **Breaking change (before the November 25 freeze).** `GET /organizations/{id}/members`, `GET /resources/{id}/maintenance`
> and `GET /resources/{id}/managers/eligible` used to return a JSON array and now return the envelope above (the maintenance
> list is also newest first). Replace `response[i]` with `response.content[i]`. The only consumers in this repository (the
> browser pages, which call the services directly, and the tests) were updated; no compatibility layer exists because nothing
> else consumes these endpoints. Lists that stay arrays are bounded by nature: a resource's managers, its weekly schedule and
> an organization's categories. The analytics tables list every resource in scope (bounded by the number of resources).

| Method and path | Purpose | Success |
| --- | --- | --- |
| `GET /auth/csrf` | CSRF token for API clients | 200 |
| `POST /auth/register` | `{fullName, email, password}` | 201 |
| `POST /auth/login` | `{email, password}`, starts the session; `401` for any wrong credentials, `429` + `Retry-After` when throttled (same generic message for every account) | 200 |
| `POST /auth/logout` | Ends the session | 204 |
| `GET /users/me` | Own profile | 200 |
| `PATCH /users/me` | `{fullName}` | 200 |
| `POST /users/me/change-password` | `{currentPassword, newPassword}` | 204 |
| `POST /organizations` | `{name, slug, description?}`, caller becomes ADMIN | 201 |
| `GET /organizations` | The caller's own memberships | 200 |
| `GET /organizations/{organizationId}` | Any active member | 200 |
| `PATCH /organizations/{organizationId}` | `{name?, description?}`, ADMIN | 200 |
| `GET /organizations/{organizationId}/members?page=&size=` | Paged (default 20, at most 100), ordered by join date then id, ADMIN | 200 |
| `POST /organizations/{organizationId}/members` | `{email, role}` add a registered user, ADMIN | 201 |
| `PATCH /organizations/{organizationId}/members/{userId}/role` | `{role}`, ADMIN | 200 |
| `PATCH /organizations/{organizationId}/members/{userId}/status` | `{status}`, ADMIN | 200 |
| `DELETE /organizations/{organizationId}/members/{userId}` | ADMIN | 204 |
| `GET /resources` | Browse (paged, sorted by name). Filters: `organizationId`, `category`, `location`, `minCapacity`, `status`, `manageable`, `page`, `size` | 200 |
| `GET /resources/{resourceId}` | Details; `canManage` tells the caller's rights | 200 |
| `GET /resources/{resourceId}/availability?date=YYYY-MM-DD` | Operating availability (default: today in the resource's zone) | 200 |
| `GET /resources/{resourceId}/calendar?from=YYYY-MM-DD&days=7` | Availability for 1 to 14 local dates in one call: operating, available, reserved (no user data) and maintenance segments per local day, with exact instants and wall/elapsed minutes. See [docs/calendar.md](docs/calendar.md) | 200 |
| `POST /organizations/{organizationId}/resources` | `{name, category, capacity, timeZone, location?, description?}`, ADMIN | 201 |
| `GET /organizations/{organizationId}/resource-categories` | Categories in use, any member | 200 |
| `PATCH /resources/{resourceId}` | Partial update, ADMIN or assigned manager | 200 |
| `PATCH /resources/{resourceId}/status` | `{status}`; INACTIVE and reactivation are ADMIN-only | 200 |
| `GET /resources/{resourceId}/schedule` | Weekly hours, all seven days | 200 |
| `PUT /resources/{resourceId}/schedule` | Replace the weekly schedule, ADMIN or assigned manager | 200 |
| `GET /resources/{resourceId}/maintenance?includeCancelled=&page=&size=` | Paged, newest first, managers | 200 |
| `POST /resources/{resourceId}/maintenance` | `{start, end, reason}`, managers; 409 on overlap with another period **or with reservations that have not ended** (`conflictCount`, `conflicts[]`: time ranges only) | 201 |
| `PATCH /resources/{resourceId}/maintenance/{maintenanceId}` | Partial update, managers | 200 |
| `DELETE /resources/{resourceId}/maintenance/{maintenanceId}` | Cancel (history kept), managers | 204 |
| `GET /resources/{resourceId}/managers` | ADMIN or assigned manager | 200 |
| `GET /resources/{resourceId}/managers/eligible?page=&size=` | Assignable members by name, paged, ADMIN | 200 |
| `POST /resources/{resourceId}/managers` | `{userId}`, ADMIN | 201 |
| `DELETE /resources/{resourceId}/managers/{userId}` | ADMIN | 204 |
| `GET /organizations/{organizationId}/managers/{userId}/resources` | Resources assigned to one member, ADMIN | 200 |

Reservation endpoints (details in [docs/reservations.md](docs/reservations.md#api)):

| Method and path | Purpose | Success |
| --- | --- | --- |
| `POST /reservations` | Header `Idempotency-Key`, body `{resourceId, start, end}`; owner is the caller | 201 (200 on replay) |
| `POST /reservations/{reservationId}/cancel` | Optional `{reason}`; owner (until the cutoff) or organization ADMIN | 200 |
| `GET /reservations/{reservationId}` | Owner, organization ADMIN, or the resource's managers | 200 |
| `GET /reservations/me` | Own history; `view=UPCOMING\|PAST\|CANCELLED\|ALL`, `resourceId`, `from`, `to`, paging | 200 |
| `GET /resources/{resourceId}/reservations` | ADMIN or the resource's managers | 200 |
| `GET /resources/{resourceId}/reservation-policy` | Any member | 200 |
| `PUT /resources/{resourceId}/reservation-policy` | Replace the policy, ADMIN only | 200 |

Waitlist and notification endpoints (details in [docs/waitlists.md](docs/waitlists.md#api)):

| Method and path | Purpose | Success |
| --- | --- | --- |
| `POST /resources/{resourceId}/waitlist` | Body `{start, end}`; join for an occupied exact interval; user is the caller | 201 (200 if already waiting) |
| `GET /resources/{resourceId}/waitlist` | The queue, **anonymous** (no user data); ADMIN or the resource's managers | 200 |
| `GET /waitlist/me`, `GET /waitlist/{id}` | Own entries / one own entry (owner only) | 200 |
| `POST /waitlist/{id}/accept` | Owner; turns the held time into a confirmed reservation (returned) | 200 (410 if expired) |
| `POST /waitlist/{id}/decline`, `POST /waitlist/{id}/cancel` | Owner; releases the hold / leaves the queue; idempotent | 200 |
| `GET /notifications/me`, `GET /notifications/me/unread-count`, `POST /notifications/{id}/read`, `POST /notifications/read-all` | The caller's inbox | 200 / 204 |

Analytics endpoints, all `GET` and read-only (details and every formula in [docs/analytics.md](docs/analytics.md)).
Common parameters: `period` (`TODAY`, `LAST_7_DAYS`, `LAST_30_DAYS`, `THIS_MONTH`, `PREVIOUS_MONTH`, `CUSTOM`), `from`/`to`
(custom only, at most 366 days), `zone`, `resourceId`, `category`.

| Method and path | Who | Success |
| --- | --- | --- |
| `GET /organizations/{id}/analytics/overview\|reservations\|utilization\|waitlists\|maintenance` | organization ADMIN | 200 |
| `GET /organizations/{id}/analytics/reservations.csv`, `.../utilization.csv` | organization ADMIN | 200, streamed CSV |
| `GET /organizations/{id}/analytics/managed/overview\|reservations\|utilization\|waitlists\|maintenance` | manager: assigned resources only; ADMIN: all | 200 |
| `GET /resources/{id}/analytics/overview\|reservations\|utilization\|waitlists\|maintenance`, `.csv` exports | ADMIN or the resource's manager | 200 |

Resource ids are authorized through the resource's own organization; an unknown id and a foreign one both give
`403`. Within your organization, a resource you may not see (inactive) gives `404`. Business-rule errors
(schedule overlap, end before start, ineligible manager) are `422`; maintenance overlap and duplicate names or
assignments are `409`.

Example with PowerShell (note the CSRF header and the shared session):

```powershell
$b = 'http://localhost:8080'; $ws = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$csrf = Invoke-RestMethod "$b/api/v1/auth/csrf" -WebSession $ws
$h = @{ $csrf.headerName = $csrf.token }
Invoke-RestMethod "$b/api/v1/auth/register" -Method Post -WebSession $ws -Headers $h -ContentType 'application/json' `
  -Body '{"fullName":"Ada Lovelace","email":"ada@example.com","password":"a-long-passphrase"}'
Invoke-RestMethod "$b/api/v1/auth/login" -Method Post -WebSession $ws -Headers $h -ContentType 'application/json' `
  -Body '{"email":"ada@example.com","password":"a-long-passphrase"}'
Invoke-RestMethod "$b/api/v1/organizations" -Method Post -WebSession $ws -Headers $h -ContentType 'application/json' `
  -Body '{"name":"North Labs","slug":"north-labs"}'
```

## Project structure

```
src/main/java/com/slotwise
├── identity/       User, UserService, EmailNormalizer, password policy, UserDetails, /users/me API
├── organization/   Organization, OrganizationMember, Role, OrganizationAccess (@orgAccess), services, APIs
├── security/       SecurityConfig (the only filter chain), ActiveAccountFilter, /auth API
├── web/            Thymeleaf page controllers and form beans
├── common/         ApplicationException types, REST and web exception handlers
├── resource/       Resource, assignments, schedules, maintenance, ResourceAccess (@resourceAccess),
│                   AvailabilityCalculator (pure) and AvailabilityService, services, APIs
├── reservation/    Reservation, policies, ReservationAccess (@reservationAccess), BookingTransaction (the one
│                   booking transaction), ReservationRules (pure), idempotency, services, APIs
├── waitlist/       WaitlistEntry, PromotionEngine (queue logic), WaitlistOperations (the transactions),
│                   WaitlistService, WaitlistAccess (@waitlistAccess), WaitlistWorker (scheduled sweep)
├── notification/   in-application inbox: Notification, NotificationService, API
├── analytics/      read-only reports: AnalyticsRepository (PostgreSQL aggregation), Aggregations and ReportingPeriods
│                   (pure), AnalyticsService (authorization and scope), CsvWriter, REST API
src/main/resources  application*.yml, db/migration, templates/, static/css/, static/js/
src/test/java       unit (*Test), integration (*IT), support (Testcontainers, API test base)
src/test/js         calendar.spec.html / calendar.spec.js (browser specs, run by scripts/js-tests.ps1)
Dockerfile, .dockerignore, docker-compose.yml (development PostgreSQL), docker-compose.prod.yml (app + PostgreSQL)
.github/workflows/ci.yml, .github/dependabot.yml
scripts/            local-demo.ps1, demo-seed.ps1, showcase-waitlist.ps1 (opt-in, docs/showcase-waitlist.md), hostel-rooms.ps1 (opt-in), js-tests.ps1, init-env.ps1|.sh, smoke.sh
docs/architecture.md, docs/resources.md, docs/reservations.md, docs/waitlists.md, docs/analytics.md,
docs/calendar.md, docs/deployment.md
```

## Known limitations

- **Campus demo.** There is no approval workflow: a hostel guest room is confirmed instantly and every page that shows one says
  "Simulated request". A booking must fit inside one calendar day (opening hours are per day), so overnight stays across midnight
  cannot be represented. Eligibility (for example the library's faculty room) cannot be restricted, so such spaces are not
  offered. Per-person booking limits are per resource, so one student can hold many different seats. An organization's time zone
  (`organizations.time_zone`, default `UTC`) is stored, shown, used as the default for new resources and set by the seed; the
  create-organization API does not take it yet. The campus map is a code-defined catalogue (one map, for `tiet-patiala`),
  not an editor.

- No email verification, password reset or invitations; members are added by an administrator who knows the
  registered email address. Registration reveals that an email is already taken (generic 409).
- Sign-in is throttled (5 attempts per client address and account, 30 per address, 50 per account for addresses the owner has not recently signed in from, per 15 minutes; see
  [docs/deployment.md](docs/deployment.md#sign-in-throttling)), but there is no CAPTCHA, no per-address limit on registration, and
  the counters live in memory (single-instance model, cleared by a restart).
- Sessions are in memory (lost on restart, not shared across instances). Changing a password ends the user's other
  sessions at their next request (the current one continues with a new session id); an account-disable does too.
- No UI or API for disabling accounts or suspending organizations (the states and their enforcement exist and
  are tested; administration of them is a later milestone).
- No audit log yet. A restrictive Content-Security-Policy is sent (scripts only from this origin; styles allow inline
  attributes), and HSTS is sent when a trusted TLS reverse proxy reports an HTTPS request (see docs/deployment.md). Creating maintenance over existing confirmed reservations
  is refused (the manager is told which time ranges are in the way); nothing is cancelled automatically.
- Resource categories are free text (no per-organization category table yet), and booking policies are
  per resource only (no per-role overrides); no one-off holidays or exceptions to the weekly schedule (use a
  maintenance period to close a specific date).
- Schedules have no overnight intervals and end at 23:59 at the latest; a resource open past midnight needs two
  intervals on two days.
- Resource time zones are validated against the JDK's tz database, not by PostgreSQL; no UI to move a resource
  to another organization (deliberately impossible).
- A reservation holds the whole resource exclusively (capacity is not a booking count); no recurring,
  shared-capacity or seat-level reservations, no approval workflow. Idempotency keys live as long as their
  reservation. See [docs/reservations.md](docs/reservations.md#known-limitations).
- Analytics: reservations are attributed to the day and hour they start (utilization, which measures time, is exact);
  past resource-status history is not stored, so inactive resources are left out of utilization; THIS_MONTH is month
  to date; no per-user reports (by design) and no PDF. See [docs/analytics.md](docs/analytics.md#known-limitations).
- Waitlist: offers hold exactly the requested interval (no flexible matching), there is no "offer about to expire"
  reminder and no email/SMS/push, queue position is a read-time snapshot, and maintenance/schedule/policy changes are
  picked up by the next sweep rather than instantly. See [docs/waitlists.md](docs/waitlists.md#known-limitations).
- Docker Compose and Testcontainers' own container start-up were not exercised on the development machine
  (Docker was not installed there); the integration tests were run against a locally started PostgreSQL 17.

## Roadmap

1. ~~Foundation~~, ~~Identity and organizations~~, ~~Resources~~, ~~Reservation engine~~, ~~Waitlist~~ and ~~Analytics~~ (done).
2. ~~**Resources**: categories, locations, schedules, maintenance windows.~~
3. ~~**Reservation engine**: conflict prevention by exclusion constraint, idempotency keys, cancellation, history, concurrency tests.~~
4. ~~**Waitlist**: FIFO queues, offers with temporary holds, acceptance, expiry, in-application notifications.~~
5. ~~**Analytics**: reservation, utilization, waitlist and maintenance reports, dashboards and CSV export.~~
   **Delivery channels and audit**: email and other channels through a transactional outbox with retries; audit log.
6. **Delivery**: Dockerfile, CI pipeline, production deployment guide.
