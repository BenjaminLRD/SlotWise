# SlotWise architecture: identity, organizations and tenant isolation

SlotWise is a modular monolith. Each module owns its entities, repositories, services, DTOs and (where it has
one) its REST controller. Modules talk to each other only through public services and DTOs.

```
web  ──►  identity ◄── organization
 │            ▲              │
 └────────────┴── security ──┘   (security depends on identity; organization depends on identity)
common (exceptions, error handling) is used by everyone and depends on no functional module
```

| Module | Responsibility |
| --- | --- |
| `identity` | Accounts: registration, password hashing, profile, `UserDetails` for Spring Security |
| `organization` | Tenants, memberships, organization-specific roles, **the authorization oracle `@orgAccess`** |
| `security` | The single `SecurityFilterChain`, CSRF, session policy, JSON login endpoint, active-account filter |
| `resource` | Resources, manager assignments, weekly schedules, maintenance, availability, **the authorization oracle `@resourceAccess`**. Depends on `organization` and `identity`; nothing depends on it yet. See [resources.md](resources.md) |
| `reservation` | Reservations, policies, the single booking transaction, idempotency, **the authorization oracle `@reservationAccess`**. Depends on `resource`, `organization`, `identity`; feeds the resource module's availability through the `BlockedIntervalSource` SPI. See [reservations.md](reservations.md) |
| `waitlist` | Waitlist entries, the promotion engine, the offer lifecycle, the scheduled sweep, **the authorization oracle `@waitlistAccess`**. Depends on `reservation` (through the public `ReservationHolds` API), `resource`, `organization`, `notification`; the reservation module reaches it only through the `WaitlistHook` interface. See [waitlists.md](waitlists.md) |
| `notification` | In-application inbox (persistent, per user). Depends only on `organization` for the caller's identity. |
| `analytics` | Read-only reports (reservations, utilization, waitlists, maintenance) and CSV export. Reads the other modules' tables with PostgreSQL aggregation; depends on `organization` (`@orgAccess`), `resource` (`@resourceAccess`, manager assignments) and nothing depends on it. See [analytics.md](analytics.md) |
| `web` | Thymeleaf pages. A composition layer over the services; never touches repositories |
| `common` | `ApplicationException` hierarchy and the REST/web exception handlers |

## Identity module

- `User` (table `users`): normalized email (unique), BCrypt hash, full name, `status` (`ACTIVE`/`DISABLED`),
  `created_at`/`updated_at`. Users have **no global roles**.
- `EmailNormalizer` is the only definition of "same email": Unicode NFKC, trimmed, lower-cased. Registration,
  login and member lookup all use it, and the database stores only the normalized form (unique constraint).
- Passwords: `DelegatingPasswordEncoder` with BCrypt (cost 12; 4 in tests). Hashes carry a `{bcrypt}` id so the
  algorithm can be upgraded without a flag day. Policy (`@ValidPassword`): at least 10 characters and at most
  72 UTF-8 bytes, because BCrypt ignores everything beyond 72 bytes. Plaintext passwords are never stored,
  logged or returned; `UserResponse` has no password field.
- Only `GET/PATCH /api/v1/users/me` exist. There is intentionally **no endpoint addressing another user by id**,
  so private profile data cannot be reached by guessing identifiers. Only `fullName` is editable.

## Organization module

- `Organization` (table `organizations`): name, immutable unique slug (`^[a-z0-9]+(-[a-z0-9]+)*$`, enforced in
  Bean Validation *and* a database check), optional description, `status` (`ACTIVE`/`SUSPENDED`).
- Creating an organization and the creator's `ADMIN` membership happen in one transaction.
- Adding members is by the email of an already registered user, performed by an administrator. This is not an
  invitation flow (no email is sent, no acceptance step).

## Membership model

`organization_members` has one row per `(organization_id, user_id)` (unique constraint) with:

- `role`: `USER` < `RESOURCE_MANAGER` < `ADMIN`, validated by a database check and the `Role` enum.
- `status`: `ACTIVE` or `INACTIVE`. An inactive member keeps the row but has **no privileges at all** in that
  organization (not even read access).
- Rows cascade-delete with their user or organization.

**Last-administrator rule.** Demoting, deactivating or removing a member who is an *active admin* is refused (422)
unless another active admin exists. Inactive admins do not count. Mutations first take a row lock on the
organization (`SELECT ... FOR UPDATE`), so two administrators demoting each other concurrently are serialized and
the organization can never end up without an administrator (covered by a concurrency test).

## Role model

Roles are organization-specific: the same user may be `ADMIN` in one organization and `USER` in another.
Authorities in the session are intentionally empty. A role is resolved **per request from the database**, so
demotions, deactivations and suspensions take effect on the next request without a re-login.

| Action | USER | RESOURCE_MANAGER | ADMIN |
| --- | :-: | :-: | :-: |
| View the organization | yes | yes | yes |
| Edit organization details | no | no | yes |
| List / add / change / deactivate / remove members | no | no | yes |

`RESOURCE_MANAGER` is defined and enforceable (`orgAccess.isResourceManager`) but gets its extra powers when the
resource module arrives; it already never inherits administrator permissions.

## Tenant isolation strategy

Three layers, none of which trusts the client:

1. **Identity comes from the session.** Services receive the caller's id from `@AuthenticationPrincipal`; no
   request carries a user id, role or organization id that is used for authority. Extra JSON fields are ignored
   (request records only declare permitted fields), which prevents mass assignment.
2. **Every organization-owned service method is guarded by method security:**
   `@PreAuthorize("@orgAccess.isAdmin(#organizationId)")` (or `isMember`, `isResourceManager`,
   `hasRoleAtLeast(id, role)`). `OrganizationAccess` looks up the caller's role in an *active* membership of an
   *active* organization in the database. Non-members, inactive members, members of suspended organizations and
   nonexistent organizations all get the same `403`, so organization ids cannot be probed.
3. **Queries are scoped.** Member lookups are `... where organization_id = :org and user_id = :user`. A user id
   from another organization is simply "not found" (404) within the caller's organization.

URL rules in `SecurityConfig` only separate public from authenticated; they never decide tenant access.
Hiding links in templates is cosmetic. Every page action re-checks authorization in the service.

**How a future module (resources, reservations, waitlists) must follow this:**

```java
@PreAuthorize("@orgAccess.isResourceManager(#organizationId)")
@Transactional
public ResourceResponse create(UUID organizationId, CreateResourceRequest request) { ... }
```

- Take `organizationId` as a method parameter literally named `organizationId` (or reference a differently named
  one with `#name`). For objects addressed by their own id, load them *scoped by organization* and verify the
  organization through `@orgAccess`; never fetch by id alone and then trust the result.
- Store `organization_id` on every tenant-owned table and include it in every query.
- Add a cross-tenant test (user of organization A against organization B) for each new endpoint.

**Resource-owned data (milestone 2)** is addressed by *resource id* rather than organization id. The resource
module therefore adds `@resourceAccess`, which derives the organization from the resource row and delegates the
role decision to `@orgAccess`:

```java
@PreAuthorize("@resourceAccess.canManage(#resourceId)")   // admin, or RESOURCE_MANAGER assigned to this resource
@PreAuthorize("@resourceAccess.isMemberOfOwner(#resourceId)")
@PreAuthorize("@resourceAccess.isAdminOfOwner(#resourceId)")
```

Resource-level manager rights are an *assignment* (table `resource_manager_assignments`) on top of the
organization role, and only count while the member is an active `RESOURCE_MANAGER`. Details, including how
reservations will plug into availability, are in [resources.md](resources.md).

## Authentication flow

One mechanism: a server-side HTTP session (cookie `SLOTWISE_SESSION`, `HttpOnly`, `SameSite=Lax`, `Secure` in
`prod`, 30 minute idle timeout). No JWT: the browser UI and the API are served by one application on one origin,
so sessions are simpler, revocable and safer.

- **Browser:** `POST /login` (form login, fields `email` and `password`) is handled by Spring Security;
  success redirects to `/dashboard`, any failure to `/login?error` with one generic message. `POST /logout`
  invalidates the session and deletes the cookie.
- **API:** `POST /api/v1/auth/login` (JSON) authenticates through the same `AuthenticationManager`, creates the
  same session and returns the profile. `POST /api/v1/auth/logout` is handled by the same logout filter (204).
- Both paths change the session id on authentication (session-fixation protection).
- Unknown user, wrong password and disabled account produce the same response, and `DaoAuthenticationProvider`
  equalizes timing for unknown users.
- `ActiveAccountFilter` checks, on every authenticated request, that the account is still `ACTIVE`; otherwise the
  session is invalidated, so disabling an account ends its sessions at once.
- **CSRF** is on for everything. Thymeleaf forms get the token automatically. API clients call
  `GET /api/v1/auth/csrf` and send the returned token in the returned header on every non-GET request.

## Authorization flow

```
request ─► SecurityContextHolderFilter ─► ActiveAccountFilter ─► CsrfFilter ─► URL rules (public / authenticated)
        ─► controller (thin, binds + validates DTO)
        ─► service method: @PreAuthorize("@orgAccess...") ─► role read from DB
        ─► business rules (e.g. last administrator), scoped queries
```

- Not authenticated: `/api/**` gets `401` (problem+json); browser routes are redirected to `/login`.
- Authenticated but not allowed: `403` (problem+json for the API; the error page for browsers).
- Error mapping: validation `400`, uniqueness/state conflict `409`, business rule `422`, missing entity `404`,
  anything unexpected `500` with a generic body (details are only logged).

## Important security decisions

- Registration necessarily reveals that an email is taken (409). Preventing enumeration properly requires email
  verification, which is out of scope; the message is generic and never echoes the address. Login does not
  reveal account existence.
- Adding a member by email tells an *administrator* whether an email is registered (404 vs 201). This is limited
  to administrators and will be replaced by invitations.
- Roles are not cached in the session; the cost is one small indexed query per authorization check.
- There is no rate limiting or account lockout yet (see limitations in the README).
- `/error` is exempt from CSRF so that a rejected request can render its error page.
