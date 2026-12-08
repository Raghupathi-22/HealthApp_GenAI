#!/usr/bin/env bash
# HealthAI Platform - end-to-end smoke test against a running stack.
#   ./scripts/smoke-test.sh
#   FRONTEND_URL=https://dev.healthai.example.com API_URL=https://dev.healthai.example.com AI_URL= ./scripts/smoke-test.sh
# AI_URL is optional (backend-ai is not exposed publicly in Kubernetes - leave empty to skip).
set -uo pipefail

FRONTEND_URL="${FRONTEND_URL:-http://localhost:3000}"
API_URL="${API_URL:-http://localhost:8080}"
AI_URL="${AI_URL-http://localhost:8000}"
EMAIL="${SMOKE_EMAIL:-demo@healthai.com}"
PASSWORD="${SMOKE_PASSWORD:-Password@123}"

PASS=0; FAILED=0
pass() { printf '  \033[32mPASS\033[0m %s\n' "$*"; PASS=$((PASS+1)); }
fail() { printf '  \033[31mFAIL\033[0m %s\n' "$*"; FAILED=$((FAILED+1)); }

check_get() { # check_get <name> <url> [expected-substring]
  local name="$1" url="$2" expect="${3:-}" body
  if body="$(curl -fsS --max-time 10 "$url" 2>&1)"; then
    if [ -z "$expect" ] || grep -q "$expect" <<<"$body"; then pass "$name ($url)"; else fail "$name: unexpected body: ${body:0:200}"; fi
  else
    fail "$name ($url): $body"
  fi
}

json_field() { # json_field <field> - reads JSON on stdin
  python3 -c "import sys,json; print(json.load(sys.stdin).get('$1',''))" 2>/dev/null ||
    sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p"
}

echo "== Health checks"
check_get "frontend"            "$FRONTEND_URL/"
check_get "backend-java health" "$API_URL/actuator/health" '"UP"'
[ -n "$AI_URL" ] && check_get "backend-ai health" "$AI_URL/health" '"ok"'

echo "== Authentication ($EMAIL)"
LOGIN="$(curl -sS --max-time 15 -X POST "$API_URL/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")"
TOKEN="$(json_field accessToken <<<"$LOGIN")"
if [ -n "$TOKEN" ]; then pass "login returned accessToken"; else fail "login failed: ${LOGIN:0:300}"; fi

if [ -n "$TOKEN" ]; then
  echo "== Authenticated API"
  for path in /api/v1/users/me /api/v1/dashboard/summary /api/v1/doctors /api/v1/medications?active=true; do
    code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 -H "Authorization: Bearer $TOKEN" "$API_URL$path")"
    [ "$code" = "200" ] && pass "GET $path -> 200" || fail "GET $path -> $code"
  done

  echo "== Frontend nginx /api proxy"
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 -H "Authorization: Bearer $TOKEN" "$FRONTEND_URL/api/v1/users/me")"
  [ "$code" = "200" ] && pass "proxy $FRONTEND_URL/api/v1/users/me -> 200" || fail "proxy /api/v1/users/me -> $code"
fi

echo "== Negative check"
code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$API_URL/api/v1/users/me")"
[ "$code" = "401" ] || [ "$code" = "403" ] && pass "unauthenticated /users/me -> $code" || fail "unauthenticated /users/me -> $code (expected 401)"

echo
echo "Result: $PASS passed, $FAILED failed"
[ "$FAILED" -eq 0 ]
