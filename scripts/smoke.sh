#!/usr/bin/env bash
# SlotWise smoke test for a RUNNING instance (the Docker Compose stack in CI, or any local run).
#
#   scripts/smoke.sh [BASE_URL] [--prod]
#
#   BASE_URL  default http://localhost:8080
#   --prod    also assert the production hardening: Swagger/OpenAPI off, Secure session cookie
#
# It checks the health probes, the public pages, that sensitive endpoints are not public, CSRF protection, and then a
# short end-to-end flow through the real database: register, sign in, create an organization, read it back.
# The flow creates one throw-away user and organization (random names); use a disposable database.
# Needs: bash, curl. Exit code 0 = all checks passed.
set -u

BASE="http://localhost:8080"
PROD=0
for arg in "$@"; do
  case "$arg" in
    --prod) PROD=1 ;;
    http*) BASE="${arg%/}" ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

FAILED=0
PASSED=0
JAR="$(mktemp)"
trap 'rm -f "$JAR"' EXIT

pass() { PASSED=$((PASSED + 1)); echo "  ok   $1"; }
fail() { FAILED=$((FAILED + 1)); echo "  FAIL $1"; }
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
expect_status() { # description expected curl-args...
  local what="$1" want="$2"; shift 2
  local got; got="$(status "$@")"
  if [ "$got" = "$want" ]; then pass "$what (HTTP $got)"; else fail "$what: expected HTTP $want, got $got"; fi
}
expect_body() { # description needle curl-args...
  local what="$1" needle="$2"; shift 2
  local body; body="$(curl -s "$@")"
  if printf '%s' "$body" | grep -q -- "$needle"; then pass "$what"; else fail "$what: response does not contain '$needle'"; fi
}
token() { curl -s -b "$JAR" -c "$JAR" "$BASE/api/v1/auth/csrf" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p'; }
json_post() { # path body csrf-token -> prints "<status> <body>"
  local out; out="$(curl -s -b "$JAR" -c "$JAR" -w '\n%{http_code}' -X POST -H 'Content-Type: application/json' \
    -H "X-CSRF-TOKEN: $3" -d "$2" "$BASE$1")"
  printf '%s %s' "$(printf '%s' "$out" | tail -n1)" "$(printf '%s' "$out" | sed '$d')"
}

echo "SlotWise smoke test against $BASE"

echo "health probes"
expect_status "liveness"  200 "$BASE/actuator/health/liveness"
expect_status "readiness (application state + database)" 200 "$BASE/actuator/health/readiness"
expect_status "aggregate health" 200 "$BASE/actuator/health"
expect_body   "readiness reports UP and leaks no component details" '"status":"UP"' "$BASE/actuator/health/readiness"
if curl -s "$BASE/actuator/health" | grep -q '"components"'; then fail "health output must not list components"; else pass "health output lists no components"; fi

echo "public pages"
expect_status "landing page" 200 "$BASE/"
expect_status "sign-in page" 200 "$BASE/login"
expect_status "stylesheet is served" 200 "$BASE/css/slotwise.css"
expect_status "Bootstrap webjar is served" 200 "$BASE/webjars/bootstrap/css/bootstrap.min.css"

echo "sensitive endpoints are not public"
for path in /actuator/env /actuator/configprops /actuator/beans /actuator/heapdump /actuator/info; do
  code="$(status "$BASE$path")"
  case "$code" in 301|302|303|307|308|401|403|404) pass "$path is not public (HTTP $code)" ;; *) fail "$path answered HTTP $code" ;; esac
done
expect_status "protected API requires sign-in" 401 "$BASE/api/v1/organizations"

echo "session cookie"
COOKIE="$(curl -s -D - -o /dev/null "$BASE/login" | grep -i '^set-cookie: SLOTWISE_SESSION' | head -n1 | tr -d '\r')"
if [ -n "$COOKIE" ]; then
  case "$COOKIE" in *HttpOnly*) pass "session cookie is HttpOnly" ;; *) fail "session cookie is not HttpOnly" ;; esac
  case "$COOKIE" in *SameSite=Lax*) pass "session cookie is SameSite=Lax" ;; *) fail "session cookie is not SameSite=Lax" ;; esac
  if [ "$PROD" = 1 ]; then case "$COOKIE" in *Secure*) pass "session cookie is Secure" ;; *) fail "session cookie is not Secure" ;; esac; fi
else
  fail "no SLOTWISE_SESSION cookie was issued by /login"
fi

if [ "$PROD" = 1 ]; then
  echo "production hardening"
  expect_status "OpenAPI document is disabled" 404 "$BASE/v3/api-docs"
  expect_status "Swagger UI is disabled" 404 "$BASE/swagger-ui.html"
fi

echo "CSRF"
expect_status "state-changing request without a CSRF token is refused" 403 -X POST -H 'Content-Type: application/json' \
  -d '{"fullName":"No Csrf","email":"nocsrf@example.test","password":"smoke-passphrase-123"}' "$BASE/api/v1/auth/register"

echo "end-to-end through the database"
RAND="$(date +%s)$RANDOM"
EMAIL="smoke-$RAND@example.test"
PASSWORD="Smk-$RAND-$(date +%N 2>/dev/null || echo x)-passphrase"
T="$(token)"
if [ -z "$T" ]; then fail "could not obtain a CSRF token"; else
  res="$(json_post /api/v1/auth/register "{\"fullName\":\"Smoke Test\",\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" "$T")"
  case "$res" in 201*|200*) pass "register a user (HTTP ${res%% *})" ;; *) fail "register: HTTP ${res%% *}" ;; esac
  T="$(token)"
  res="$(json_post /api/v1/auth/login "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" "$T")"
  case "$res" in 200*) pass "sign in (HTTP 200)" ;; *) fail "sign in: HTTP ${res%% *}" ;; esac
  T="$(token)"
  SLUG="smoke-$RAND"
  res="$(json_post /api/v1/organizations "{\"name\":\"Smoke $RAND\",\"slug\":\"$SLUG\"}" "$T")"
  case "$res" in 201*) pass "create an organization (HTTP 201)" ;; *) fail "create organization: HTTP ${res%% *}" ;; esac
  if curl -s -b "$JAR" "$BASE/api/v1/organizations" | grep -q "$SLUG"; then pass "the organization is listed (data really persisted)"; else fail "the new organization is not listed"; fi
fi

echo
echo "passed: $PASSED  failed: $FAILED"
[ "$FAILED" -eq 0 ]
