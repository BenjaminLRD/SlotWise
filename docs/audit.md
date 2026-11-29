# Pre-freeze engineering audit

What was inspected, what was found, what was changed, and what is deliberately left. Classification: **High** (strongly
recommended before freeze), **Medium** (useful), **Low** (safe to defer). No finding was Critical.

## Fixed, with regression tests

| # | Severity | Finding | Fix | Test |
|---|---|---|---|---|
| 1 | High | PostgreSQL error text quotes the offending values (`Detail: Key (email)=(alice@example.com) already exists`). Hibernate logged it, so personal data reached the log. Reproduced before fixing. | Hibernate's failed-statement loggers are switched off; our handlers log SQLSTATE and constraint name only (`DatabaseErrors`), never the message, and no stack trace for database failures | `LogPrivacyIT`, `DatabaseErrorsTest` |
| 2 | High | The overlap check and the calendar's reserved-interval query used `starts_at < :end AND ends_at > :start`, which cannot use the exclusion constraint's GiST index and read a resource's entire history. Measured with 30,000 past reservations on one resource: 40-300 ms, inside the booking transaction while the resource row is locked. | Native queries with the range operator `&&` and the same status predicate as the constraint: under 1 ms. Same semantics, no schema change | `ReservationOverlapQueryIT` (semantics and a plan check that the exclusion index is usable) |
| 3 | Medium | Changing a password did not end the user's other sessions | A session carries a fingerprint of the password hash it was created with; a mismatch ends it at the next request. The session that changed the password is re-bound and gets a new id | `SessionRevocationIT` (5 tests) |
| 4 | Medium | No Content-Security-Policy, Referrer-Policy or Permissions-Policy | Strict CSP (`script-src 'self'`, no inline script, no external hosts), plus the two other headers | `SecurityHeadersIT`, `TemplateCspCompatibilityTest` |
| 5 | Medium | `error.html` used a `javascript:` link that the new CSP would block | Link with a real `href` plus `data-history-back` handled by `slotwise.js` | `TemplateCspCompatibilityTest` found it |
| 6 | Medium | The analytics page overflowed horizontally by 3 px at 375 px (three tables outside `.table-responsive`) | Wrapped | `TemplateResponsiveTablesTest` |
| 7 | Low | Two services used the system clock instead of the injected one (`LocalDate.now(zone)`, `Instant.now()`) | Inject/use the `Clock` | existing tests |
| 8 | Low | Error page said "That did not work" for 403 and 404 | Status-specific title and heading | crawl |
| 9 | Low | A 50-thread stress test shared the production pool of 10 connections and timed out once under load | Test profile: pool 60, `minimum-idle` 2 (a larger pool alone exhausted PostgreSQL's 100 connections across cached contexts) | full suite |

Earlier in the same milestone (deployment): the readiness probe did not include the database, so a database-less instance
reported ready; `application-prod` now refuses weak placeholder passwords; jars are reproducible.

## Reviewed and found sound (no change)

- **Authorization**: every service entry point is guarded by `@PreAuthorize` through the `@orgAccess`, `@resourceAccess`,
  `@reservationAccess` or `@waitlistAccess` oracles, which read current database state; scoped queries cover the rest
  (my reservations, my notifications). Notifications: foreign ids are 404. Page sizes are clamped everywhere.
- **Sessions/CSRF**: session id rotated on login, logout invalidates and deletes the cookie, CSRF on every state change
  (only `/error` is exempt), cookie `HttpOnly`/`SameSite=Lax`/`Secure` in production, 30 minute timeout, delegating BCrypt.
- **Output safety**: no `th:utext`, redirects only use constants and UUID path variables, CSV formula protection, streamed CSV.
- **Concurrency**: booking, maintenance and schedule changes all take the resource row lock first (one lock order);
  `ex_reservations_no_overlap` is the final defence. New test: bookings racing a new maintenance period or a status change
  produce no 5xx and no deadlock (`MaintenanceBookingRaceIT`).
- **Time**: no `systemDefault()`; the suite was run a second time with the JVM default zone set to America/New_York and
  passed unchanged. *Correction (Nov 23):* this missed `#temporals.format(instant, ...)` in templates, which implicitly uses the
  default zone and was combined with a literal "UTC" label on five pages (waitlist entry, my waitlist, resource waitlist,
  notifications, cancelled-at on a reservation) plus an unlabelled organization date. Fixed with `TimeDisplay`; guarded by
  `TemplateUtcLabelsTest`, `TimeDisplayTest` and `TimeDisplayWebIT` (Asia/Kolkata, America/New_York, UTC).
- **Indexes**: the waitlist worker's scan reads 15 buffers in 0.2 ms with 400,000 closed rows (partial indexes), so no new index.

## Final hardening iteration (before the freeze)

| Item | What was missing | What it does now | Tests |
|---|---|---|---|
| Maintenance versus reservations | A maintenance period could be created or moved over confirmed reservations without any warning | Refused with `409`, the count and the time ranges in the way (no booker identity, no reservation id), on create and on update; only conflicts a change would add are counted on update; ended and cancelled reservations never block; holds count; same resource-row lock as booking | `MaintenanceConflictIT` (13), `MaintenanceBookingRaceIT` (6 rounds, 0 inconsistent outcomes) |
| Login throttling | Unlimited password guessing on both entry points | Three windows (address+account 5, address 30, account 50 per 15 min), attempts counted before the password check, one shared allowance, generic 429 / redirect, bounded memory, no secrets in logs | `LoginThrottleTest` (9), `LoginThrottleIT` (14) |
| Unbounded lists | Members, maintenance history and eligible managers were returned whole; the resource overview listed all non-cancelled maintenance as "upcoming" | Paged in the query (`page`, `size` capped at 100, unique tie-breaker ordering), pager and filter links on the pages, upcoming limited to five | `AdminListPaginationIT` (10) |

API change to note: `GET /organizations/{id}/members`, `GET /resources/{id}/maintenance` and `GET /resources/{id}/managers/eligible` now return the
same `PageResponse` envelope as every other list (`content`, `page`, `size`, `totalElements`, `totalPages`) instead of a bare array;
the maintenance list is newest first.

## Release-candidate review

The three hardening items were reviewed together, against the deployment topology. One material defect and two policy weaknesses
were found and fixed; everything else held.

| # | Severity | Finding | Fix | Verified by |
|---|---|---|---|---|
| 1 | High | **The sign-in throttle was wrong behind the documented reverse proxy.** `getRemoteAddr()` is the proxy for every client, and nothing configured a trusted proxy, so all users shared one address-wide allowance (30 failed attempts by anyone would refuse sign-in for everyone) and the owner shared the 5-attempt pair allowance with an attacker. The docs even called forwarded headers optional. | The `prod` profile processes `X-Forwarded-For` / `-Proto` with Tomcat's `RemoteIpValve`, only for trusted TCP peers (`SLOTWISE_TRUSTED_PROXIES`: loopback by default, loopback plus the Docker bridge gateway `172.16-31.x.1` in Compose). Untrusted peers keep their own address; a client's left-hand header entries are ignored. As a side effect HSTS is sent when a trusted proxy reports HTTPS. | `LoginThrottleDirectAccessIT`, `LoginThrottleTrustedProxyIT`, `LoginThrottleUntrustedPeerIT` (real HTTP, 9 tests), `ProxyTrustConfigurationTest` (pins the production and Compose defaults), and a live check on the `prod` profile |
| 2 | Medium | **A 50-attempt account ceiling is a cheap way to keep an account's owner out** (about 10 addresses are enough, repeated every window). | The ceiling applies only to addresses the account has not signed in from during the last 14 days; a recognized address is exempt from the ceiling but not from its own pair and address limits, and only a correct password makes an address recognized. The owner's success no longer resets the guesses others made. Trade-off: the owner on a brand-new address waits out the window (at most 15 minutes); nothing is permanent. | `LoginThrottlePolicyTest` (12), `LoginThrottleIT` |
| 3 | Medium | **Capacity pressure was plain LRU**: a flood of invented keys could push out an exhausted (blocked) entry. | Eviction is by policy: ended windows first, then the least recently used entry that is not exhausted, only then an exhausted one; a new key is always admitted (never fails closed); work per insertion is bounded. Cost to make the throttle forget one low-count key: at least 10,000 requests. | `LoginThrottlePolicyTest` (flood, full-store, expiry, 16-thread concurrency, strict exact allowance under parallel attempts) |
| 4 | Low | The conflict message did not mention held waitlist offers (they count and end by themselves). | Wording only. A new test pins the interaction: maintenance stays refused while the queue passes a hold along, and a waiter whose time is later in maintenance is closed as ineligible. | `MaintenanceWaitlistInteractionIT` |
| 5 | Low | The members endpoint had no OpenAPI summary stating it returns a page envelope. | Added; the README labels the array-to-envelope change as breaking and shows the new shape. | generated `/v3/api-docs` inspected |

**Checked, no change needed.** Generated OpenAPI matches the controllers for the three paged endpoints (`PageResponse*` schemas, `page`
default 0, `size` default 20). Nothing else consumes the changed endpoints (no static script, the seed script only POSTs members; the
browser pages call the services). Pages past the end return an empty `content`. Paged queries filter tenant and role in the query and order
with a unique tie-breaker. Measured on a scratch database: the maintenance page reads 20 rows in 0.1 ms (60,000 periods; a page 40,000 rows
deep takes 10 ms) and the members page takes 51 ms with 60,000 members in a single organization, so no index was added. Analytics tables
list every resource in scope: bounded by the number of resources and not paged, because a paged dashboard would split a chart's data.
Maintenance conflicts take the same resource-row lock as booking, cancellation and waitlist promotion (race tested over six rounds with no
inconsistent outcome); a reason-only maintenance edit never fails; session revocation, CSP, DST labels and log privacy were re-checked.

## What is verified, and what is not

| Verified (executed) | Not verified |
|---|---|
| Java unit and integration suites against portable PostgreSQL 17, under the normal JVM zone and under `America/New_York`; the calendar browser specs; the production smoke test and a live proxy-header check on the `prod` profile with a scratch database; the demo's read-only data integrity; desktop and 375 px browser checks; a log scan (no email, password or client address) | The Docker image build, the Compose stack and its health checks, graceful shutdown in a container, the Testcontainers path, the GitHub Actions workflow (static validation only: YAML, expressions, permissions, ignore rules), the Linux/PowerShell 7 path of the spec runner, and a real TLS reverse proxy in front of the application |

## Left deliberately (Low or Medium, documented)

- No audit log. Sign-in is throttled but there is no CAPTCHA and no registration limit; the counters are in memory.
- The analytics tables list every resource of the organization in scope (bounded by the number of resources, which is paged elsewhere).
- CSV export holds a database connection while the client downloads.
- Sessions are in memory: restarts sign everyone out and the app must run as a single instance.
- HSTS is sent only when a trusted reverse proxy reports an HTTPS request (`X-Forwarded-Proto: https`); verified with real HTTP against the embedded server, not through a real TLS proxy.
- The Docker image, Compose stack and CI workflow have been validated statically only (no Docker on the development machine,
  no remote repository). See [deployment.md](deployment.md#what-has-been-verified-and-how).
