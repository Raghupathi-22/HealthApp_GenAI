# HealthAI Platform — Frontend

React 18 + Vite single-page app for the HealthAI Platform: dashboard, medical report upload & AI
analysis, AI chat assistant (RAG + multi-agent), appointments, medications/adherence and health analytics.
It talks **only** to the Java API (`/api/v1`), which in turn calls the Python AI service.

## Tech stack

| Concern | Library |
|---|---|
| Build / dev server | Vite 5 (port **5173**) |
| UI | Material UI v5 (+ icons, Emotion), responsive Drawer layout, light/dark theme |
| Routing | react-router-dom v6 (lazy-loaded pages, `ProtectedRoute`) |
| Server state | @tanstack/react-query v5 |
| HTTP | axios with JWT interceptors (auto-refresh + request queue) |
| Forms | react-hook-form + zod |
| Charts | recharts |
| Toasts | notistack |
| Tests | vitest + @testing-library/react + jsdom + user-event |
| Lint | ESLint 9 flat config (react, react-hooks, react-refresh) |

## Getting started

```bash
cd frontend
npm install
# optional: point to a different API (default http://localhost:8080/api/v1)
echo VITE_API_BASE_URL=http://localhost:8080/api/v1 > .env.local
npm run dev            # http://localhost:5173
```

Demo login (seeded by Flyway from `db/sample-data` in local/Docker/dev only — not in prod): `demo@healthai.com` / `Password@123`.

| Script | Purpose |
|---|---|
| `npm run dev` | Vite dev server on :5173 |
| `npm run build` | Production build to `dist/` |
| `npm run preview` | Serve the production build locally |
| `npm run lint` | ESLint |
| `npm run test` | Vitest (watch); `npm run test -- --run` for CI |

### Configuration

| Variable | Default | Notes |
|---|---|---|
| `VITE_API_BASE_URL` | `http://localhost:8080/api/v1` | Baked in at build time. Docker build uses `/api/v1` (nginx proxies `/api/`). |

The Java API must allow the dev origin via `CORS_ALLOWED_ORIGINS` (defaults include `http://localhost:5173`).

## Project structure

```
src/
  api/          axiosClient (Bearer token, 401 -> /auth/refresh with queue, logout on failure)
                + one module per resource: authApi, dashboardApi, reportsApi, appointmentsApi,
                  doctorsApi, medicationsApi, metricsApi, analyticsApi, chatApi
  context/      AuthContext (login/register/logout, token storage), ColorModeContext (light/dark)
  hooks/        useNotify, useDebounce, useDocumentTitle, queryKeys (React Query cache keys)
  components/
    layout/     AppLayout (AppBar + responsive Drawer + user menu + theme toggle), AuthLayout
    common/     ProtectedRoute, LoadingState, EmptyState, ErrorState, ErrorBoundary, StatCard,
                ConfirmDialog, PageHeader
    charts/     MiniAreaChart
    reports/    UploadReportCard (drag & drop + progress), ReportAnalysisDialog
    chat/       ChatMessage (agent badge, sources), MarkdownText (safe renderer), TypingIndicator
    appointments/ SlotGrid, BookingDialog, RescheduleDialog
    medications/  MedicationDialog
    analytics/    LogMetricDialog
  pages/        Login, Register, Dashboard, Reports, Chat, Appointments, Medications,
                Analytics, Profile, NotFound
  theme/        healthcare palette, typography, component overrides
  utils/        constants (enums from the API contract), formatters, tokenStorage
  test/         vitest specs + render helper
```

## Authentication flow

1. `POST /auth/login` / `/auth/register` return `{accessToken, refreshToken, user}`; tokens are kept in
   `localStorage` (`tokenStorage.js`).
2. `axiosClient` adds `Authorization: Bearer <accessToken>` to every request.
3. On a `401`, the first failing request calls `POST /auth/refresh {refreshToken}`; concurrent 401s wait
   in a queue and are replayed with the new token.
4. If refresh fails, tokens are cleared and `AuthContext` flips to signed-out → `ProtectedRoute`
   redirects to `/login` (remembering the original page).

## Docker

```bash
docker build -t healthai-frontend --build-arg VITE_API_BASE_URL=/api/v1 .
docker run -p 3000:80 healthai-frontend   # needs a reachable backend-java:8080 (e.g. docker compose)
```

* Multi-stage: `node:20-alpine` build → `nginx:1.27-alpine` runtime running as the unprivileged `nginx` user.
* `nginx.conf` (rendered as a template): SPA fallback, gzip, security headers (`security-headers.conf`),
  1-year caching for hashed `/assets`, `/healthz` probe, and `/api/` proxied to `${BACKEND_URL}`
  (default `http://backend-java:8080`). `NGINX_PORT` (default 80) can be changed; the Kubernetes manifest
  (`deploy/k8s/base/frontend.yaml`) sets `NGINX_PORT=8080` so nginx runs as uid/gid 101 with **all**
  capabilities dropped and a read-only root filesystem (emptyDirs for `/var/cache/nginx`, `/etc/nginx/conf.d`
  and `/tmp`); the Service still exposes port 80 → `targetPort` 8080.

## Notes / assumptions about the API

* Intake queries (`GET /medications/{id}/intakes?from&to`) send ISO-8601 instants (UTC) for `from`/`to`.
* All date-times sent to the API (`scheduledAt`, `takenAt`, `recordedAt`) are ISO-8601 UTC strings;
  `startTime` for bookings is echoed back exactly as returned by the slots endpoint.
* `analytics/overview.metrics[].latest` is treated as a number (an object `{value, secondaryValue}` is also handled).
