#!/usr/bin/env bash
# HealthAI Platform - local setup (Linux / macOS / WSL / Git Bash)
#   ./scripts/setup-local.sh            # build + start the stack
#   ./scripts/setup-local.sh --tools    # also start pgAdmin (http://localhost:5050)
#   ./scripts/setup-local.sh --bedrock  # use AWS Bedrock instead of the mock AI provider
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PROFILE_ARGS=()
BEDROCK=false
for arg in "$@"; do
  case "$arg" in
    --tools) PROFILE_ARGS+=(--profile tools) ;;
    --bedrock) BEDROCK=true ;;
    -h|--help) sed -n '2,6p' "$0"; exit 0 ;;
    *) echo "Unknown option: $arg" >&2; exit 1 ;;
  esac
done

info() { printf '\033[1;34m[info]\033[0m %s\n' "$*"; }
ok()   { printf '\033[1;32m[ ok ]\033[0m %s\n' "$*"; }
fail() { printf '\033[1;31m[fail]\033[0m %s\n' "$*" >&2; exit 1; }

info "Checking prerequisites..."
command -v docker >/dev/null 2>&1 || fail "Docker is not installed (https://docs.docker.com/get-docker/)"
docker info >/dev/null 2>&1 || fail "Docker daemon is not running"
docker compose version >/dev/null 2>&1 || fail "Docker Compose v2 plugin is required ('docker compose')"
ok "Docker $(docker version --format '{{.Server.Version}}'), $(docker compose version --short)"
for tool in curl git; do
  command -v "$tool" >/dev/null 2>&1 && ok "$tool found" || info "$tool not found (optional)"
done
for svc in frontend backend-java backend-ai; do
  [ -f "$svc/Dockerfile" ] || fail "$svc/Dockerfile not found"
done

if [ ! -f .env ]; then
  if [ -f .env.example ]; then
    cp .env.example .env
    ok "Created .env from .env.example"
  else
    info "No .env.example found - using defaults baked into docker-compose.yml"
  fi
else
  info ".env already exists - leaving it untouched"
fi

if $BEDROCK; then
  if [ ! -f docker-compose.override.yml ]; then
    cp docker-compose.override.example.yml docker-compose.override.yml
    ok "Enabled Bedrock mode (docker-compose.override.yml)"
  fi
fi

info "Building and starting containers (first build can take several minutes)..."
docker compose ${PROFILE_ARGS[@]+"${PROFILE_ARGS[@]}"} up -d --build

info "Waiting for backend-java to become healthy..."
for i in $(seq 1 60); do
  status="$(docker inspect -f '{{.State.Health.Status}}' healthai-backend-java 2>/dev/null || echo starting)"
  [ "$status" = "healthy" ] && break
  sleep 5
done
[ "${status:-}" = "healthy" ] && ok "backend-java is healthy" || info "backend-java not healthy yet - check: docker compose logs -f backend-java"

docker compose ps
cat <<EOF

  Frontend     http://localhost:${FRONTEND_PORT:-3000}
  Java API     http://localhost:${API_PORT:-8080}/swagger-ui.html
  AI service   http://localhost:${AI_PORT:-8000}/health
  pgAdmin      http://localhost:${PGADMIN_PORT:-5050}  (with --tools)
  Demo login   demo@healthai.com / Password@123

  Smoke test:  ./scripts/smoke-test.sh
EOF
