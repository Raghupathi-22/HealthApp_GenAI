# 08 — React Frontend Guide (HealthAI Platform)

> **Scope.** This guide explains the code that actually exists in `frontend/` — a React 18 single-page
> application built with Vite 5, Material UI v5, TanStack React Query v5, axios, react-hook-form + zod,
> recharts and notistack. Every file, component and test referenced below is real; nothing here is
> aspirational unless explicitly labelled *"Suggested improvement"*.
>
> **Authoring note.** `npm install` could **not** be run on the machine where this guide was written
> (the npm registry was blocked by network policy). The code was reviewed statically. Section
> [16. Verification checklist](#16-verification-checklist-run-this-first) lists the exact commands you
> should run to confirm lint, tests and the production build pass on your machine.

---

## Table of contents

1. [Big picture](#1-big-picture)
2. [Tech stack and why](#2-tech-stack-and-why)
3. [Folder structure](#3-folder-structure)
4. [Bootstrapping: `main.jsx` provider tree](#4-bootstrapping-mainjsx-provider-tree)
5. [Routing and `ProtectedRoute`](#5-routing-and-protectedroute)
6. [Authentication: `AuthContext`, token storage, axios refresh queue](#6-authentication-authcontext-token-storage-axios-refresh-queue)
7. [Server state with React Query](#7-server-state-with-react-query)
8. [API layer (`src/api/*`)](#8-api-layer-srcapi)
9. [Pages — purpose, state, API calls](#9-pages--purpose-state-api-calls)
10. [Components — purpose and props](#10-components--purpose-and-props)
11. [Theming and responsive design](#11-theming-and-responsive-design)
12. [Forms and validation](#12-forms-and-validation)
13. [Charts](#13-charts)
14. [Accessibility](#14-accessibility)
15. [Testing — every test file explained](#15-testing--every-test-file-explained)
16. [Verification checklist (run this first)](#16-verification-checklist-run-this-first)
17. [Lint and build configuration](#17-lint-and-build-configuration)
18. [Docker image and `nginx.conf`](#18-docker-image-and-nginxconf)
19. [Security](#19-security)
20. [Study notes](#20-study-notes)
21. [Interview Q&A](#21-interview-qa)
22. [Hands-on exercises](#22-hands-on-exercises)

---

## 1. Big picture

The browser only ever talks to the **Java API** (`/api/v1`). The Java API calls the Python AI service
internally; the frontend never sees the AI service, the internal API key or AWS credentials.

```mermaid
flowchart LR
    subgraph Browser["Browser (React SPA)"]
        direction TB
        Pages["pages/*<br/>Dashboard, Reports, Chat,<br/>Appointments, Medications,<br/>Analytics, Profile"]
        Comps["components/*<br/>layout, common, charts,<br/>chat, reports, appointments,<br/>medications, analytics"]
        RQ["React Query cache<br/>(queryKeys.js)"]
        Auth["AuthContext<br/>+ tokenStorage (localStorage)"]
        Api["api/* modules"]
        Axios["axiosClient<br/>Bearer + 401 refresh queue"]
        Pages --> Comps
        Pages --> RQ
        RQ --> Api
        Pages --> Auth
        Api --> Axios
        Axios -.reads tokens.-> Auth
    end

    subgraph Nginx["frontend container (nginx)"]
        Static["/usr/share/nginx/html<br/>(Vite dist)"]
        Proxy["location /api/ -> BACKEND_URL"]
    end

    Axios -- "HTTPS /api/v1/*" --> Proxy
    Browser -- "GET / , /assets/*" --> Static
    Proxy --> Java["backend-java :8080<br/>Spring Boot"]
    Java --> AI["backend-ai :8000<br/>FastAPI + LangGraph"]
    Java --> DB[(PostgreSQL)]
```

Key design decisions visible in the code:

| Decision | Where | Why |
|---|---|---|
| Lazy-loaded pages | `App.jsx` (`lazy(() => import(...))`) | Smaller initial bundle; each page is its own chunk |
| Vendor chunk splitting | `vite.config.js` `manualChunks` | `react`, `mui`, `charts` cached independently |
| Server state in React Query, UI state in `useState` | every page | No Redux needed; cache + invalidation handles data |
| Single axios instance with interceptors | `api/axiosClient.js` | One place for auth header + token refresh |
| Relative API base URL in Docker | `Dockerfile` `ARG VITE_API_BASE_URL=/api/v1` | Same-origin requests through nginx → no CORS in prod |
| Safe markdown renderer | `components/chat/MarkdownText.jsx` | LLM output never reaches `dangerouslySetInnerHTML` |

---

## 2. Tech stack and why

From `frontend/package.json`:

| Concern | Library (version range) | Notes |
|---|---|---|
| UI runtime | `react` / `react-dom` `^18.3.1` | `createRoot`, `StrictMode` |
| Build/dev server | `vite` `^5.4.10`, `@vitejs/plugin-react` | Dev server port **5173** (`strictPort: true`), preview **4173** |
| Component library | `@mui/material` `^5.16.7`, `@mui/icons-material`, `@emotion/*` | Theme in `src/theme/theme.js` |
| Routing | `react-router-dom` `^6.27.0` | Nested layout route + `Outlet` |
| Server state | `@tanstack/react-query` `^5.59.0` | v5 API (`isPending`, object signature) |
| HTTP | `axios` `^1.7.7` | Interceptors for JWT |
| JWT decode | `jwt-decode` `^4.0.0` | Only *decodes* (no verification) — used for `role`/`exp` |
| Forms | `react-hook-form` `^7.53.0`, `zod` `^3.23.8`, `@hookform/resolvers` | Schema validation |
| Charts | `recharts` `^2.13.0` | Area, Line, Bar charts |
| Toasts | `notistack` `^3.0.1` | Wrapped by `useNotify` |
| Dates | `dayjs` `^1.11.13` (+ `relativeTime` plugin) | Formatting & arithmetic |
| Tests | `vitest` `^2.1.3`, `@testing-library/react` `^16`, `user-event`, `jest-dom`, `jsdom` | `src/test/*` |
| Lint | `eslint` `^9.13.0` flat config + react, react-hooks, react-refresh plugins | `eslint.config.js` |

Scripts:

| Script | Command | Use |
|---|---|---|
| `npm run dev` | `vite` | Dev server on http://localhost:5173 |
| `npm run build` | `vite build` | Production bundle in `dist/` |
| `npm run preview` | `vite preview` | Serve `dist/` on :4173 |
| `npm run lint` | `eslint .` | Lint everything except `dist`, `coverage`, `node_modules` |
| `npm test` | `vitest` | Watch mode locally; single run when `CI=true` |
| `npm run test:coverage` | `vitest run --coverage` | Requires adding `@vitest/coverage-v8` (not in `devDependencies`) |

---

## 3. Folder structure

```
frontend/
├── Dockerfile               # node:20-alpine build -> nginx:1.27-alpine runtime (non-root)
├── nginx.conf               # template: ${NGINX_PORT}, ${BACKEND_URL}; SPA fallback, /api proxy, caching
├── security-headers.conf    # CSP, HSTS, X-Frame-Options, ... included in every location
├── index.html               # #root mount point, theme-color, description meta
├── vite.config.js           # React plugin, ports, manualChunks, vitest config
├── eslint.config.js         # ESLint 9 flat config
├── package.json
├── public/favicon.svg
└── src/
    ├── main.jsx             # Providers: ColorMode -> ErrorBoundary -> QueryClient -> Snackbar -> Router -> Auth
    ├── App.jsx              # Route table (lazy pages, PublicOnly, ProtectedRoute + AppLayout)
    ├── setupTests.js        # jest-dom, matchMedia/ResizeObserver/scrollIntoView polyfills
    ├── api/                 # axiosClient + one module per backend resource
    │   ├── axiosClient.js   #   Bearer header, 401 -> /auth/refresh with request queue
    │   ├── authApi.js  dashboardApi.js  reportsApi.js  chatApi.js
    │   ├── appointmentsApi.js  doctorsApi.js  medicationsApi.js
    │   └── metricsApi.js  analyticsApi.js
    ├── context/
    │   ├── AuthContext.jsx       # user/session state, login/register/logout/updateUser
    │   └── ColorModeContext.jsx  # light/dark + MUI ThemeProvider + CssBaseline
    ├── hooks/
    │   ├── queryKeys.js          # React Query key factory
    │   ├── useNotify.js          # notistack wrapper (success/info/error)
    │   ├── useDebounce.js        # debounced value (doctor search)
    │   └── useDocumentTitle.js   # "<Page> · HealthAI" tab title
    ├── components/
    │   ├── layout/   AppLayout.jsx, AuthLayout.jsx
    │   ├── common/   ProtectedRoute, LoadingState, EmptyState, ErrorState, ErrorBoundary,
    │   │             StatCard, ConfirmDialog, PageHeader
    │   ├── charts/   MiniAreaChart.jsx
    │   ├── chat/     ChatMessage.jsx (+ AgentBadge), MarkdownText.jsx, TypingIndicator.jsx
    │   ├── reports/  UploadReportCard.jsx, ReportAnalysisDialog.jsx
    │   ├── appointments/ SlotGrid.jsx, BookingDialog.jsx, RescheduleDialog.jsx
    │   ├── medications/  MedicationDialog.jsx
    │   └── analytics/    LogMetricDialog.jsx
    ├── pages/        LoginPage, RegisterPage, DashboardPage, ReportsPage, ChatPage,
    │                 AppointmentsPage, MedicationsPage, AnalyticsPage, ProfilePage, NotFoundPage
    ├── theme/theme.js        # createAppTheme(mode)
    ├── utils/
    │   ├── constants.js      # API_BASE_URL, STORAGE_KEYS, enums/labels mirrored from the API contract
    │   ├── formatters.js     # dates, sizes, currency, metric values, getErrorMessage (RFC 7807)
    │   └── tokenStorage.js   # localStorage access + decodeToken/isTokenExpired
    └── test/                 # vitest specs + renderWithProviders helper
```

**Layering rule used throughout:** `pages` → (`components`, `hooks`, `api`, `utils`); `components` →
(`api` only for self-fetching widgets like `SlotGrid`), `utils`; `api` → `axiosClient` → `utils`. No module
imports from `pages`.

---

## 4. Bootstrapping: `main.jsx` provider tree

```jsx
<React.StrictMode>
  <ColorModeProvider>            {/* MUI ThemeProvider + CssBaseline, light/dark */}
    <ErrorBoundary>              {/* last-resort render error fallback */}
      <QueryClientProvider client={queryClient}>
        <SnackbarProvider maxSnack={3} autoHideDuration={4000} ...>
          <BrowserRouter>
            <AuthProvider>       {/* needs nothing from router, but sits inside it */}
              <App />
```

Order matters:

* **Theme outermost** so even the `ErrorBoundary` fallback is themed.
* **`ErrorBoundary` above data/routers** — a crash in any provider below still shows "Something went wrong".
* **`AuthProvider` inside `BrowserRouter`** so future auth code may use router hooks; `ProtectedRoute` uses
  `useAuth()` + `useLocation()`.

The `QueryClient` defaults:

```js
queries: {
  staleTime: 30_000,              // data is "fresh" for 30 s -> no refetch on remount within 30 s
  refetchOnWindowFocus: false,    // avoid surprise refetches of PHI-heavy screens
  retry: (failureCount, error) => {
    const status = error?.response?.status;
    if (status && status < 500) return false;   // never retry 4xx (401/403/404/422)
    return failureCount < 1;                    // retry network/5xx once
  },
}
```

Why not retry 401? The axios interceptor already handles 401 by refreshing; if it still fails, the session
is over and retrying would just spam the API.

---

## 5. Routing and `ProtectedRoute`

`src/App.jsx`:

| Path | Element | Guard |
|---|---|---|
| `/login` | `LoginPage` | `PublicOnly` (signed-in users are redirected to `/`) |
| `/register` | `RegisterPage` | `PublicOnly` |
| `/` (index) | `DashboardPage` | `ProtectedRoute` + `AppLayout` |
| `/reports` | `ReportsPage` | ″ |
| `/chat`, `/chat/:sessionId` | `ChatPage` | ″ |
| `/appointments` | `AppointmentsPage` | ″ |
| `/medications` | `MedicationsPage` | ″ |
| `/analytics` | `AnalyticsPage` | ″ |
| `/profile` | `ProfilePage` | ″ |
| `*` | `NotFoundPage` | none |

All protected pages are children of a **pathless layout route**:

```jsx
<Route element={<ProtectedRoute><AppLayout /></ProtectedRoute>}>
  <Route index element={<DashboardPage />} />
  ...
</Route>
```

`AppLayout` renders `<Outlet />` inside the main content area, so the AppBar and Drawer are mounted once and
survive navigation. All pages are wrapped by one `<Suspense fallback={<LoadingState label="Loading page…" minHeight="100vh" />}>`.

### `ProtectedRoute` (`components/common/ProtectedRoute.jsx`)

```jsx
export default function ProtectedRoute({ children, roles }) {
  const { isAuthenticated, role } = useAuth();
  const location = useLocation();
  if (!isAuthenticated) return <Navigate to="/login" replace state={{ from: location }} />;
  if (roles?.length && !roles.includes(role)) return <Navigate to="/" replace />;
  return children ?? <Outlet />;
}
```

| Prop | Type | Meaning |
|---|---|---|
| `children` | node, optional | Rendered when allowed; if omitted, renders `<Outlet />` (so it can also be used as a layout route) |
| `roles` | `string[]`, optional | e.g. `['ADMIN']`; if the user's `role` is not in the list → redirect to `/` |

* `replace` avoids polluting history with the protected URL.
* `state.from` is read by `LoginPage` (`location.state?.from?.pathname || '/'`) to send the user back after login.
* **The guard is UX, not security.** Real authorization is enforced by Spring Security on every API call
  (`SecurityConfig`: `/api/v1/admin/**` requires `ROLE_ADMIN`, everything else `authenticated()`).
* No route currently passes `roles`; the capability is exercised in `ProtectedRoute.test.jsx`.

---

## 6. Authentication: `AuthContext`, token storage, axios refresh queue

### 6.1 Token storage (`utils/tokenStorage.js`)

| Key (`STORAGE_KEYS`) | Value |
|---|---|
| `healthai.accessToken` | JWT, HS256, 15-minute TTL (backend default `JWT_ACCESS_TTL_MINUTES=15`) |
| `healthai.refreshToken` | JWT `type=refresh`, 7-day TTL, **rotated** on each refresh (backend stores SHA-256 hash) |
| `healthai.user` | JSON `UserDto` (`id, email, fullName, role, ...`) |
| `healthai.themeMode` | `light` / `dark` (used by `ColorModeContext`) |

Helpers: `getAccessToken`, `getRefreshToken`, `getUser` (JSON-safe), `setTokens({accessToken, refreshToken})`,
`setUser`, `clear()`, `decodeToken(token)` (via `jwt-decode`, returns `null` on garbage) and
`isTokenExpired(token, skewSeconds = 10)`.

> `isTokenExpired` is exported but not used by the app today — the app is **reactive** (refresh on 401)
> rather than **proactive** (refresh before expiry). See exercise 3.

### 6.2 `AuthContext` (`context/AuthContext.jsx`)

State shape: `{ user, isAuthenticated }`. Initial state comes from `readInitialState()`:

* no tokens → signed out;
* **a refresh token alone is enough** to consider the user signed in — the first API call will 401, the
  interceptor will refresh, and the session continues transparently.

Exposed value (memoised with `useMemo`):

| Field | Description |
|---|---|
| `user` | `UserDto` or `null` |
| `isAuthenticated` | boolean |
| `role` | `user.role` or, as a fallback, the `role` claim decoded from the access token |
| `login(email, password)` | `authApi.login` → `persistSession` → returns user |
| `register({fullName, email, password})` | `authApi.register` → `persistSession` |
| `logout()` | best-effort `POST /auth/logout {refreshToken}` (errors ignored), then `clearSession()` |
| `updateUser(user)` | Persists and updates the user (used by `ProfilePage` after `PUT /users/me`) |

The bridge between non-React axios code and React state is `setAuthHandlers`:

```js
useEffect(() => {
  setAuthHandlers({
    onFailure: () => setState({ user: null, isAuthenticated: false }),   // refresh failed -> signed out
    onRefreshed: (data) => { if (data?.user) setState({ user: data.user, isAuthenticated: true }); },
  });
  return () => setAuthHandlers({});
}, []);
```

When `onFailure` flips `isAuthenticated` to `false`, the `ProtectedRoute` around `AppLayout` re-renders and
redirects to `/login` (remembering `from`).

### 6.3 axios interceptors (`api/axiosClient.js`)

Two instances:

| Instance | Interceptors | Timeout | Purpose |
|---|---|---|---|
| `axiosClient` (default export) | request + response | 60 s | All API modules |
| `refreshClient` | none | 15 s | Only `POST /auth/refresh` — avoids infinite 401 → refresh loops |

**Request interceptor:** adds `Authorization: Bearer <access>` unless the request already has an
`Authorization` header (which is how replayed requests carry the *new* token).

**Response interceptor** algorithm on error:

1. If status ≠ 401, or no `config`, or `config._retry` already set, or URL is an auth endpoint
   (`/auth/login|register|refresh|logout`) → reject unchanged.
2. No refresh token → `tokenStorage.clear()`, `onAuthFailure()`, reject.
3. If a refresh is already in flight (`isRefreshing`) → push `{resolve, reject}` into `pendingQueue` and
   return a promise that, once resolved with the new token, replays the original request.
4. Otherwise mark `_retry`, set `isRefreshing = true`, call `refreshClient.post('/auth/refresh', {refreshToken})`:
   * success → `setTokens(data)`, `setUser(data.user)`, `onTokenRefreshed(data)`, `flushQueue(null, accessToken)`,
     replay the original request;
   * failure → `flushQueue(error)` (all waiters reject), `clear()`, `onAuthFailure()`, reject.
5. `finally { isRefreshing = false }`.

Why a queue matters: the dashboard fires **three** queries at once (`/dashboard/summary`,
`/analytics/trends`, `/medications/adherence`). Without the queue, three expired requests would trigger
three refreshes; with **refresh-token rotation + reuse detection** on the backend
(`AuthServiceImpl.refresh` revokes *all* sessions when a revoked token is presented) the second and third
refresh would actually **log the user out everywhere**. The queue guarantees exactly one refresh.

```mermaid
sequenceDiagram
    autonumber
    participant P as DashboardPage (3 queries)
    participant AX as axiosClient
    participant RC as refreshClient
    participant API as backend-java
    participant LS as localStorage
    participant AC as AuthContext

    P->>AX: GET /dashboard/summary
    P->>AX: GET /analytics/trends
    P->>AX: GET /medications/adherence
    AX->>LS: getAccessToken()
    AX->>API: 3 requests with Bearer old-access
    API-->>AX: 401 (summary)
    Note over AX: isRefreshing=false -> become the refresher<br/>_retry=true, isRefreshing=true
    AX->>RC: POST /auth/refresh {refreshToken}
    API-->>AX: 401 (trends)
    Note over AX: isRefreshing=true -> enqueue {resolve,reject}
    API-->>AX: 401 (adherence)
    Note over AX: enqueue
    RC->>API: POST /api/v1/auth/refresh
    API-->>RC: 200 {accessToken: new, refreshToken: rotated, user}
    RC-->>AX: data
    AX->>LS: setTokens + setUser
    AX->>AC: onTokenRefreshed(data) -> setState(user)
    AX->>AX: flushQueue(null, new-access)
    par replay all three
        AX->>API: GET /dashboard/summary (Bearer new)
        AX->>API: GET /analytics/trends (Bearer new)
        AX->>API: GET /medications/adherence (Bearer new)
    end
    API-->>P: 200 x3

    alt refresh fails (expired / revoked)
        RC-->>AX: 401
        AX->>AX: flushQueue(error) -> all waiters reject
        AX->>LS: clear()
        AX->>AC: onAuthFailure() -> isAuthenticated=false
        AC-->>P: ProtectedRoute -> <Navigate to="/login" state={{from}}>
    end
```

### 6.4 Login flow end-to-end

1. `LoginPage` validates with zod, calls `useAuth().login(email, password)`.
2. `authApi.login` → `POST /auth/login` (auth endpoint, so 401s are **not** intercepted).
3. On 401 → `"Invalid email or password."`; other errors → `getErrorMessage(err, 'Login failed')`.
4. On success → `navigate(location.state?.from?.pathname || '/', { replace: true })`.

---

## 7. Server state with React Query

### 7.1 Query keys (`hooks/queryKeys.js`)

```js
me: ['me'],
dashboard: ['dashboard', 'summary'],
reports: ['reports'],
reportAnalysis: (id) => ['reports', id, 'analysis'],
doctors: (specialty) => ['doctors', specialty || 'all'],
slots: (doctorId, date) => ['doctors', doctorId, 'slots', date],
appointments: ['appointments'],
medications: ['medications'],
adherence: (days) => ['medications', 'adherence', days],
intakes: (id, from, to) => ['medications', id, 'intakes', from, to],
trends: (type, days) => ['analytics', 'trends', type, days],
overview: ['analytics', 'overview'],
metrics: (params) => ['health-metrics', params],
chatSessions: ['chat', 'sessions'],
chatMessages: (sessionId) => ['chat', 'sessions', sessionId, 'messages'],
```

The keys are **hierarchical**, which makes prefix invalidation work:

| Invalidation | Effect |
|---|---|
| `invalidateQueries({ queryKey: ['analytics'] })` | Refetches overview **and** every `trends(type, days)` |
| `invalidateQueries({ queryKey: queryKeys.medications })` (`['medications']`) | Refetches list, adherence and all intakes |
| `invalidateQueries({ queryKey: ['doctors'] })` | Refetches doctor lists and every slot grid (a booking consumes a slot) |

### 7.2 Patterns used

| Pattern | Where | Code |
|---|---|---|
| Basic query | everywhere | `useQuery({ queryKey, queryFn })` |
| Dependent query | `SlotGrid`, `ChatPage` messages | `enabled: Boolean(doctorId && date)` / `enabled: Boolean(sessionId)` |
| Conditional polling | `ReportsPage` | `refetchInterval: (query) => query.state.data?.some(r => PENDING.includes(r.status)) ? 5000 : false` |
| Parallel dynamic queries | `MedicationsPage` | `useQueries({ queries: activeMeds.map(...) })` (one intake query per active med) |
| Placeholder data | `ProfilePage` | `placeholderData: user` (render from AuthContext while `/users/me` loads) |
| Mutation + invalidate | all CRUD | `useMutation({ mutationFn, onSuccess: () => invalidateQueries(...) })` |
| Optimistic cache write | `ChatPage` send | `setQueryData(chatMessages(id), old => [...old, tmpUserMsg])` before the API call |
| Manual cache write | `ProfilePage` | `setQueryData(queryKeys.me, updated)` |
| `mutateAsync` + try/catch | `ReportsPage.handleUpload` | Returns `true/false` so `UploadReportCard` can reset its form only on success |

### 7.3 Loading / error / empty triad

Every list follows the same rendering contract using the shared components:

```jsx
{q.isLoading && <LoadingState variant="skeleton" />}
{q.isError && <ErrorState error={q.error} onRetry={q.refetch} />}
{q.isSuccess && data.length === 0 && <EmptyState title="..." />}
{data.map(...)}
```

---

## 8. API layer (`src/api/*`)

Each module returns `response.data` so callers never touch axios objects.

| Module | Function → HTTP | Notes |
|---|---|---|
| `authApi` | `login` → `POST /auth/login`; `register` → `POST /auth/register`; `refresh` → `POST /auth/refresh`; `logout` → `POST /auth/logout`; `getMe` → `GET /users/me`; `updateMe` → `PUT /users/me` | `refresh` here is unused by the app (the interceptor uses `refreshClient`) |
| `dashboardApi` | `getSummary` → `GET /dashboard/summary` | |
| `reportsApi` | `list` → `GET /reports`; `get` → `GET /reports/{id}`; `remove` → `DELETE /reports/{id}`; `upload` → `POST /reports` multipart; `analyze` → `POST /reports/{id}/analyze` (120 s); `getAnalysis` → `GET /reports/{id}/analysis` | `upload` builds `FormData` (`file`, `title`, `reportType`, optional `reportDate`), 120 s timeout and `onUploadProgress` → percent |
| `chatApi` | `listSessions`, `createSession(title)`, `deleteSession(id)`, `listMessages(sessionId)`, `sendMessage(sessionId, content)` | `sendMessage` timeout 120 s (LLM latency) |
| `doctorsApi` | `list(specialty)` → `GET /doctors?specialty=`; `getSlots(id, date)` → `GET /doctors/{id}/slots?date=` | |
| `appointmentsApi` | `list(status)`, `book(payload)`, `cancel(id)` → `PATCH .../cancel`, `reschedule(id, startTime)` → `PATCH .../reschedule` | |
| `medicationsApi` | `list(active)`, `create`, `update`, `remove`, `logIntake(id, payload)`, `listIntakes(id, from, to)`, `getAdherence(days)` | |
| `metricsApi` | `list(params)` → `GET /health-metrics`; `create(payload)` → `POST /health-metrics` | |
| `analyticsApi` | `getTrends(type, days)` → `GET /analytics/trends`; `getOverview()` → `GET /analytics/overview` | |

`API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api/v1'` (`utils/constants.js`).
Vite replaces `import.meta.env.VITE_*` **at build time** — changing the env var after the image is built has
no effect. The Docker image therefore builds with the relative `/api/v1` and relies on nginx (or the ALB) to
route `/api/*` to the Java service.

---

## 9. Pages — purpose, state, API calls

### 9.1 `LoginPage.jsx`

* **Purpose:** email/password sign-in inside `AuthLayout`.
* **Form:** `react-hook-form` + `zodResolver(loginSchema)` — email required + valid format, password required.
* **State:** `serverError`, `showPassword` (eye icon toggles `type="password"/"text"` with an accessible label).
* **API:** `useAuth().login` → `POST /auth/login`.
* **UX:** shows the demo credentials `demo@healthai.com / Password@123`, link to `/register`, redirects back
  to `state.from`.

### 9.2 `RegisterPage.jsx`

* **Schema:** `fullName` 2–100 chars; email; password ≥ 8 with uppercase, lowercase and digit; `confirmPassword`
  must match (`.refine(... path: ['confirmPassword'])`).
* **API:** `useAuth().register` → `POST /auth/register` (backend assigns role `PATIENT`), then navigate to `/`.

### 9.3 `DashboardPage.jsx`

| Query | Key | Endpoint |
|---|---|---|
| summary | `['dashboard','summary']` | `GET /dashboard/summary` |
| heart-rate trend | `['analytics','trends','HEART_RATE',14]` | `GET /analytics/trends?type=HEART_RATE&days=14` |
| adherence | `['medications','adherence',30]` | `GET /medications/adherence?days=30` |

Renders: greeting with first name, four `StatCard`s (upcoming appointments, active medications, reports,
adherence — clickable cards navigate), "Next appointment" card, adherence `LinearProgress` + `MiniAreaChart`
of `daily[].rate`, "Latest vitals" grid (uses `formatMetricValue` so BP shows `120/80`), heart-rate sparkline,
and "Recent reports" list with status chips. `adherenceColor(rate)`: ≥80 success, ≥50 warning, else error.

### 9.4 `ReportsPage.jsx`

* **Query:** `reports` with **conditional polling** every 5 s while any report is `UPLOADED` or `PROCESSING`
  (ingestion into the AI service is asynchronous on the backend — `ReportIngestionService` runs
  `@Async @TransactionalEventListener(AFTER_COMMIT)`).
* **Mutations:** upload (with `onMutate: setProgress(0)` and progress callback), delete (with `ConfirmDialog`).
* **Analysis flow (`openAnalysis(report, force)`):** try `GET /reports/{id}/analysis`; on **404** fall back to
  `POST /reports/{id}/analyze`; `force=true` (Re-analyze) skips the GET. State lives in a local
  `analysisState` object rather than React Query, because the result is shown once in a dialog.
* "Analyze" is disabled until `status === 'INDEXED'`.

### 9.5 `ChatPage.jsx` (`/chat` and `/chat/:sessionId`)

* **Queries:** `chatSessions`; `chatMessages(sessionId)` enabled only with a session id.
* **Send mutation (`sendMutation`):**
  1. If no `sessionId`, `createSession(content.slice(0, 60))` (first message becomes the title), seed the
     message cache with `[]`, and `navigate('/chat/<id>', { replace: true })`.
  2. Optimistically append `{ id: 'tmp-<ts>', role: 'USER', content }` to the cache.
  3. `sendMessage(id, content)` → assistant `ChatMessageDto`.
  4. `onSuccess`: append the reply, then invalidate messages (server copy replaces temp ids) and sessions
     (updated timestamp/order).
* **UX:** `Enter` sends, `Shift+Enter` newline; suggested prompt chips (`SUGGESTED_PROMPTS`) send immediately;
  `TypingIndicator` while pending; auto-scroll via a bottom sentinel `ref` + `scrollIntoView`; permanent
  medical disclaimer below the input; delete session via `ConfirmDialog` (navigates to `/chat` if current).
* **Responsive:** session list is an inline 280 px column on `md+`; on smaller screens it's a temporary
  `Drawer` opened by a "Show conversations" icon button.

### 9.6 `AppointmentsPage.jsx`

* **Queries:** `doctors(specialty)`; `appointments` (all statuses).
* **Client-side filtering:** doctor name search with `useDebounce(search)` (300 ms) inside `useMemo`.
* **Derived lists:** `upcoming` = `SCHEDULED` and in the future, sorted ascending; `past` = everything else,
  descending.
* **Booking flow:** pick specialty → doctor → date (min today) → `SlotGrid` slot → `BookingDialog` (visit type +
  reason) → `POST /appointments` with `startTime` **exactly as returned by the slots API** (no client
  re-formatting, avoiding time-zone drift).
* **Mutations:** book, cancel (`ConfirmDialog`), reschedule (`RescheduleDialog`); all invalidate
  `appointments`, `['doctors']` (slots) and `dashboard`.
* `AppointmentRow` only shows Reschedule/Cancel for future `SCHEDULED` appointments. Backend conflicts (409)
  surface through `notify.error(err, 'Booking failed')` — the DB also has a partial unique index
  `uk_appointments_doctor_slot_active ON appointments (doctor_id, start_time) WHERE status = 'SCHEDULED'`.

### 9.7 `MedicationsPage.jsx`

* **Queries:** `medications`, `adherence(30)`, and **one `intakes` query per active, scheduled medication** via
  `useQueries` for today's `[startOfDay, endOfDay]` (ISO instants).
* **`buildTodaySchedule(medications, intakesByMed)`:** for each active, non-`AS_NEEDED` med, expands
  `timesOfDay` into today's dose times and matches an existing intake by `HH:mm` of `scheduledAt`; sorted by time.
* **Actions:** Take (`status: TAKEN`, `takenAt: now`) / Skip (`SKIPPED`, `takenAt: null`) →
  `POST /medications/{id}/intakes`; logged doses show a status chip instead of buttons.
* **CRUD:** `MedicationDialog` for create/edit; delete with `ConfirmDialog`.
* **Charts:** 30-day adherence `BarChart` (Y domain 0–100 %).

### 9.8 `AnalyticsPage.jsx`

* **Queries:** `overview`; `trends(metricType, days)` with `RANGE_OPTIONS = [7, 30, 90]` via `ToggleButtonGroup`.
* **Overview cards:** one per metric, coloured left border by status (`NORMAL/WARNING/CRITICAL` →
  success/warning/error), clickable (and `Enter`-able) to switch the trend chart.
* `latest` is handled both as a number and as `{value, secondaryValue}` object (defensive against API shape).
* **Trend chart:** `TrendChart` → `LineChart` with Systolic/Diastolic lines for `BLOOD_PRESSURE`, otherwise an
  `AreaChart` with gradient; chips for avg/min/max and trend icon (`UP/DOWN/STABLE`).
* **Side cards:** adherence % and appointments-by-month `BarChart`.
* **Mutation:** `LogMetricDialog` → `POST /health-metrics`, invalidates `['analytics']`, `['health-metrics']`
  and `dashboard`.

### 9.9 `ProfilePage.jsx`

* `GET /users/me` with `placeholderData: user`; form fields `fullName`, `phone` (regex `^$|^\+?[0-9\s-]{7,20}$`),
  `dateOfBirth`, `gender` (`MALE|FEMALE|OTHER|PREFER_NOT_TO_SAY`). Email is read-only.
* `useEffect` → `reset(...)` when data arrives; Save/Reset disabled unless `isDirty`.
* On success: `setQueryData(me)`, `updateUser(updated)` (so the AppBar avatar initials update), toast.

### 9.10 `NotFoundPage.jsx`

Standalone 404 (outside `AppLayout`) with a "Back to dashboard" link.

---

## 10. Components — purpose and props

### 10.1 Layout

**`AppLayout`** (no props; rendered as a layout route)

* `DRAWER_WIDTH = 260`, `NAV_ITEMS` (Dashboard, AI Assistant, Medical Reports, Appointments, Medications,
  Health Analytics, Profile).
* `isDesktop = useMediaQuery(theme.breakpoints.up('md'))` (≥ 900 px):
  * desktop → `Drawer variant="permanent"`, AppBar offset by `260px`;
  * mobile/tablet → hamburger `IconButton` + `Drawer variant="temporary"` (`keepMounted` for performance),
    closes after navigation.
* AppBar: current page title (derived from `NAV_ITEMS`), theme toggle, avatar menu (name, email, role,
  Profile, Sign out → `logout()` then `navigate('/login', {replace: true})`).
* Content: `<ErrorBoundary key={location.pathname}><Outlet /></ErrorBoundary>` — the `key` **resets the
  boundary on navigation**, so a crashed page doesn't keep the whole app broken.
* Footer caption in the drawer: "For informational purposes only…".

**`AuthLayout`** — props `{ title, subtitle, children }`. Centered 440 px card on a gradient background
(different gradient in dark mode).

### 10.2 Common

| Component | Props | Notes |
|---|---|---|
| `ProtectedRoute` | `children?`, `roles?` | See §5 |
| `LoadingState` | `label='Loading…'`, `variant='spinner'|'skeleton'`, `rows=3`, `minHeight=200` | Spinner has `role="status"` + `aria-live="polite"`; skeleton stack has `aria-busy` |
| `EmptyState` | `title`, `description?`, `icon?` (component), `actionLabel?`, `onAction?`, `compact=false` | CTA only rendered when both label and handler given |
| `ErrorState` | `error`, `onRetry?`, `title?` | `Alert severity="error"` + `getErrorMessage(error)` |
| `ErrorBoundary` | `children`, `fallback?`, `onReset?` | Class component (`getDerivedStateFromError`, `componentDidCatch` logs) with "Try again" |
| `StatCard` | `title`, `value`, `subtitle?`, `icon?`, `color='primary'`, `loading=false`, `onClick?` | When clickable: `role="button"`, `tabIndex=0`, `aria-label="<title>: <value>"`; value has `data-testid="stat-value"` |
| `ConfirmDialog` | `open`, `title`, `message`, `confirmLabel`, `cancelLabel`, `confirmColor='error'`, `loading`, `onConfirm`, `onClose` | Can't be dismissed while `loading` |
| `PageHeader` | `title`, `subtitle?`, `actions?` | `h1` semantics, stacks vertically on `xs` |

> `StatCard` sets `role="button"` and `tabIndex` but has no `onKeyDown`; pressing Enter on a focused card does
> nothing. See exercise 7.

### 10.3 Charts — `MiniAreaChart`

Props: `data`, `dataKey='value'`, `color?` (defaults to `theme.palette.primary.main`), `height=80`, `ariaLabel`.
Uses `useId()` to generate a **unique SVG gradient id** (multiple sparklines on one page would otherwise share
`<linearGradient id>` and render with the wrong colour). Wrapped in `<div role="img" aria-label>`.

### 10.4 Chat

| Component | Props | Notes |
|---|---|---|
| `ChatMessage` | `message` (`ChatMessageDto`) | User bubble right (`row-reverse`, plain text with `pre-wrap`), assistant bubble left rendered with `MarkdownText`; `AgentBadge`, time, "Show N sources" toggle (`aria-expanded`) revealing title, page, `score` as `% match`, snippet. `data-testid="message-USER|ASSISTANT"` |
| `AgentBadge` (named export) | `agent` | Maps `symptom_agent` → "Symptom Checker", `report_agent` → "Report Analyst", …, `safety_guard` → "Safety Guard" (`AGENT_LABELS`) |
| `MarkdownText` | `text` | Minimal parser: `#`–`###` headings, `-`/`*`/`•` bullets, `1.`/`1)` numbered lists, paragraphs, inline `**bold**`, `*italic*`/`_italic_`, `` `code` ``. Emits **React elements only** |
| `TypingIndicator` | — | Three bouncing dots via MUI `keyframes`; `role="status"`, `aria-label="Assistant is typing"` |

### 10.5 Reports

**`UploadReportCard`** — props `{ onUpload(payload) => Promise<boolean>, uploading, progress }`.

* Drag-and-drop zone is a `Box role="button" tabIndex=0` that opens the hidden `<input type="file">` on click,
  **Enter** or **Space**.
* Client validation `validateFile`: type ∈ `ALLOWED_UPLOAD_TYPES` (`application/pdf`, `image/png`,
  `image/jpeg`) and size ≤ `MAX_UPLOAD_BYTES` (10 MB) — mirrors backend `max-file-size: 10MB`; title required.
* Auto-fills the title from the file name (minus extension).
* Determinate `LinearProgress` while uploading; resets only if `onUpload` resolves `true`.
* Error text has `role="alert"`.

**`ReportAnalysisDialog`** — props `{ open, report, analysis, loading, error, onClose, onReanalyze }`.
Full-screen on `xs` (`useMediaQuery(breakpoints.down('sm'))`). Shows risk level chip (`RISK_LEVEL_COLORS`),
summary, findings, abnormal values table (severity → chip colour via `severityColor`), recommendations, and
`MEDICAL_DISCLAIMER`.

### 10.6 Appointments

| Component | Props | Notes |
|---|---|---|
| `SlotGrid` | `doctorId`, `date`, `selected` (startTime), `onSelect(slot)` | **Fetches its own data** (`useQuery slots`). CSS grid 3/4/5 columns (`xs/sm/lg`). Disables unavailable **and past** slots. `aria-pressed` on selection, `role="group"` |
| `BookingDialog` | `open`, `doctor`, `slot`, `loading`, `onClose`, `onConfirm({type, reason})` | Controlled inputs (no RHF): radio `IN_PERSON/VIDEO`, reason ≥ 3 chars (validated on blur/submit), `maxLength 500` |
| `RescheduleDialog` | `open`, `appointment`, `loading`, `onClose`, `onConfirm(startTime)` | Date picker (min today) + `SlotGrid` for the same doctor |

### 10.7 Medications — `MedicationDialog`

Props `{ open, medication?, loading, onClose, onSubmit(payload) }`. Create vs edit decided by `medication?.id`.
Full-screen on `xs`. Uses `useFieldArray` for `timesOfDay`; changing frequency pre-fills default times from
`MEDICATION_FREQUENCIES` (e.g. `TWICE_DAILY` → `08:00, 20:00`). Converts `[{time}]` back to `["08:00", …]`
and empty strings to `null` before submit.

### 10.8 Analytics — `LogMetricDialog`

Props `{ open, defaultType, loading, onClose, onSubmit(payload) }`. Shows a second "Diastolic" field only for
`BLOOD_PRESSURE`; sends `unit` from `METRIC_TYPES`, `recordedAt` as ISO (`dayjs(local).toISOString()`).

### 10.9 Hooks

| Hook | Signature | Notes |
|---|---|---|
| `useNotify()` | `{ success(msg), info(msg), error(errOrMsg, fallback?) }` | `error` accepts axios errors and runs `getErrorMessage` |
| `useDebounce(value, delay=300)` | returns debounced value | Cleans up timeout on change |
| `useDocumentTitle(title)` | sets `document.title` to `"<title> · HealthAI"` | |

### 10.10 Utilities worth knowing

* `getErrorMessage(error, fallback)` — understands **RFC 7807 ProblemDetail**: first `errors[]` entry
  (`"field: message"`), or object-shaped `errors`, then `detail`, `title`, raw string; maps `Network Error` to
  "Unable to reach the server…".
* `formatMetricValue('BLOOD_PRESSURE', 120.4, 79.6)` → `"120/80"`; integers printed as is, decimals to 1 dp.
* `formatFileSize`, `formatCurrency` (`Intl.NumberFormat`), `formatPercent`, `humanize('BLOOD_PRESSURE')` →
  `"Blood Pressure"`, `initials('Jane Mary Doe')` → `"JM"`.

---

## 11. Theming and responsive design

### 11.1 Theme (`theme/theme.js`)

`createAppTheme(mode)`:

| Token | Light | Dark |
|---|---|---|
| `primary.main` | `#0b6e99` (calm teal-blue) | `#4fb3d9` (lighter for contrast) |
| `secondary.main` | `#14a38b` | same |
| success / warning / error / info | `#2e9e5b` / `#f2a516` / `#d64545` / `#3a86ff` | same |
| `background.default/paper` | `#f4f7fa` / `#ffffff` | `#0f1720` / `#16212c` |
| `shape.borderRadius` | 12 | 12 |

Typography: Inter/Roboto stack, bold headings, `button.textTransform: 'none'`. Component overrides: flat
buttons (`disableElevation`), bordered 16 px cards, translucent blurred `AppBar`, selected `ListItemButton`
tint, `TextField` `fullWidth` by default, rounded `LinearProgress`. `responsiveFontSizes(theme)` scales
headings by breakpoint.

### 11.2 Color mode (`context/ColorModeContext.jsx`)

Initial mode = `localStorage['healthai.themeMode']` or OS preference
(`useMediaQuery('(prefers-color-scheme: dark)', { noSsr: true })`). `toggleColorMode` persists the choice.
The theme object is memoised per mode.

### 11.3 Breakpoints and behaviour (MUI defaults: xs 0, sm 600, md 900, lg 1200, xl 1536)

| Area | xs (<600) | sm (600–899) | md (900–1199) | lg+ |
|---|---|---|---|---|
| Navigation drawer | temporary (hamburger) | temporary | **permanent 260 px** | permanent |
| Chat sessions | Drawer | Drawer | inline 280 px column | inline |
| Main padding | `p: 2` | `p: 3` | `p: 3` | `p: 3` |
| Dashboard stat cards | 1 per row | 2 per row | 2 per row | 4 per row (`lg={3}`) |
| Slot grid | 3 columns | 4 | 4 | 5 |
| Medication/Analysis dialogs | **full-screen** | dialog | dialog | dialog |
| Trend chart height | 240 px | 240 | 320 | 320 |
| PageHeader | stacked | row | row | row |

Responsive techniques used: responsive `sx` objects (`{ xs: ..., md: ... }`), `Grid item xs/sm/md/lg`,
`Stack direction={{ xs: 'column', sm: 'row' }}`, `useMediaQuery` for structural changes (drawer variant,
`fullScreen` dialogs), `minWidth: 0` on flex children to allow text truncation (`noWrap`).

---

## 12. Forms and validation

Two styles exist in the codebase, deliberately:

| Style | Used in | When it fits |
|---|---|---|
| **react-hook-form + zod** (`zodResolver`) | Login, Register, Profile, MedicationDialog, LogMetricDialog | Multi-field forms, cross-field rules, dynamic arrays |
| **Controlled `useState`** | BookingDialog, UploadReportCard, RescheduleDialog | 1–3 fields, file inputs, very simple rules |

zod features worth studying:

```js
// cross-field rule (RegisterPage)
.refine((d) => d.password === d.confirmPassword, { message: 'Passwords do not match', path: ['confirmPassword'] })

// conditional requirement (LogMetricDialog)
.refine((d) => d.metricType !== 'BLOOD_PRESSURE' || (d.secondaryValue !== '' && d.secondaryValue !== undefined),
        { message: 'Diastolic is required', path: ['secondaryValue'] })

// coercion from <input type="number"> strings
value: z.coerce.number({ invalid_type_error: 'Enter a number' }).positive('Must be greater than 0')

// date ordering (MedicationDialog)
.refine((d) => !d.endDate || !dayjs(d.endDate).isBefore(dayjs(d.startDate)), { path: ['endDate'], ... })
```

RHF integration patterns:

* `register('field')` for native MUI `TextField`s; `Controller` for MUI `select` and `Switch`.
* `useFieldArray` for `timesOfDay`.
* `formState.isSubmitting` disables the submit button during async `onSubmit` (Login/Register).
* Forms use `noValidate` so the browser's native bubbles don't compete with zod messages.
* Forms inside dialogs are linked to the action button with `id="medication-form"` + `<Button type="submit" form="medication-form">`.

Client validation is a UX convenience; the backend re-validates everything (Bean Validation → RFC 7807 with
`errors[]`), and `getErrorMessage` displays those server messages.

---

## 13. Charts

| Chart | File | Type | Data |
|---|---|---|---|
| Sparkline | `MiniAreaChart.jsx` | `AreaChart` + gradient, hidden X axis, themed tooltip | adherence `daily[].rate`, heart-rate `points[].value` |
| Metric trend | `AnalyticsPage.jsx` `TrendChart` | `LineChart` (BP: Systolic `value`, Diastolic `secondaryValue`) or `AreaChart` | `GET /analytics/trends` `points[]` |
| Appointments by month | `AnalyticsPage.jsx` | `BarChart` | `overview.appointmentsByMonth[]` |
| Adherence by day | `MedicationsPage.jsx` | `BarChart`, Y 0–100 %, custom tooltip formatter | `adherence.daily[]` |

Recharts notes:

* Always wrap in `ResponsiveContainer` **inside an element with an explicit height** (otherwise height = 0).
* Colours come from `theme.palette` so charts follow dark mode.
* jsdom has no `ResizeObserver`; `setupTests.js` provides a mock so recharts can mount in tests.
* Charts are wrapped in `role="img"` with a descriptive `aria-label`. Screen-reader users still get the
  numbers via the chips/cards around each chart (avg/min/max, %).

---

## 14. Accessibility

What the code already does:

| Technique | Examples |
|---|---|
| Semantic landmarks | `component="main"` (AuthLayout, AppLayout content, NotFound), `component="nav"` + `aria-label="Main navigation"` |
| One `h1` per page | `PageHeader` renders `Typography variant="h4" component="h1"` |
| Accessible names for icon buttons | "Open navigation menu", "Toggle color theme", "Open user menu", "Send message", "Delete conversation …", "Edit Metformin" |
| Live regions | `LoadingState` (`role="status"`, `aria-live="polite"`), chat thread `aria-live="polite"`, `TypingIndicator role="status"`, upload error `role="alert"` |
| Toggle state | `aria-pressed` on slots, `aria-expanded` on "Show sources", `aria-haspopup`/`aria-controls` on the user menu |
| Keyboard operability | Upload drop zone (Enter/Space), analytics metric cards (Enter), chat input (Enter / Shift+Enter) |
| Descriptive action labels | "Take Metformin at 20:00", "Skip …", "Analyze <title>" (tests rely on these) |
| Labelled dialogs | `aria-labelledby` on every `Dialog` |
| Charts | `role="img"` + `aria-label` |
| Decorative icons hidden | `aria-hidden="true"` on avatar/brand icons |
| `index.html` | `<html lang="en">`, `<noscript>` message |

Gaps worth fixing (good exercises): `StatCard` lacks keyboard activation; the analytics metric cards respond to
Enter but not Space; there's no "skip to content" link; colour is the primary indicator in some status chips
(text is present too, which mitigates it).

---

## 15. Testing — every test file explained

Runner: **Vitest** (`test.globals: true`, `environment: 'jsdom'`, `setupFiles: './src/setupTests.js'`,
`include: ['src/**/*.{test,spec}.{js,jsx}']`, `css: false`).

### `src/setupTests.js`

* Imports `@testing-library/jest-dom/vitest` matchers (`toBeInTheDocument`, `toHaveTextContent`, …).
* `afterEach`: `cleanup()` and **`localStorage.clear()`** (token state never leaks between tests).
* Polyfills: `window.matchMedia` (default `matches: false` → "mobile" layout), `ResizeObserver` (recharts),
  `Element.prototype.scrollIntoView` (ChatPage auto-scroll).

### `src/test/testUtils.jsx` — `renderWithProviders(ui, { route, auth, queryClient })`

Wraps `ui` in `ThemeProvider` → `QueryClientProvider` (fresh client, `retry: false`) → `SnackbarProvider` →
**`AuthContext.Provider` with a mock value** (`defaultAuth`: authenticated PATIENT "Demo Patient", stub
`login/register/logout/updateUser`) → `MemoryRouter initialEntries={[route]}`. Overriding `auth` lets tests
simulate signed-out users or different roles without touching localStorage or axios.

### Test files

| File | What it proves | Techniques |
|---|---|---|
| `axiosClient.test.js` | (1) Bearer header attached; (2) **concurrent 401s trigger exactly one refresh**, both requests are replayed with the new token, tokens rotated in storage and `onRefreshed` called once; (3) refresh failure clears tokens and calls `onFailure`; (4) auth endpoints never trigger refresh | Custom **axios adapters** (`defaults.adapter = vi.fn(...)`) instead of a mocking library; simulated `AxiosError` 401; delayed refresh adapter (`setTimeout 10ms`) to force the queue path |
| `ProtectedRoute.test.jsx` | Unauthenticated → `/login` with `state.from.pathname === '/reports'`; authenticated → children; wrong role (`PATIENT` on `roles=['ADMIN']`) → `/` | `LoginProbe` reads `useLocation().state` |
| `LoginPage.test.jsx` | zod errors ("Email is required", "Password is required", "Enter a valid email address") and `login` not called; valid submit calls `login(email, password)` and navigates to `/`; 401 shows "Invalid email or password." | `userEvent.setup()`, `findByText`, `waitFor`, injected `auth.login` mock |
| `ChatPage.test.jsx` | New conversation shows session list, "How can I help you today?", suggested prompt, disclaimer; existing session renders markdown (`Hemoglobin` is a `<strong>`), agent badge "Report Analyst", "Show 1 source" button, and `listMessages('s1')` was called | `vi.mock('../api/chatApi')`; overrides `window.matchMedia` so `min-width` queries match → **desktop** layout (sidebar inline) |
| `MedicationsPage.test.jsx` | Renders instructions, 85 % adherence, "Taken 17", 08:00 dose already `TAKEN` (no Take button), 20:00 dose has a Take button; clicking Take posts `status: 'TAKEN'`, `scheduledAt` at 20:00 local and a non-null `takenAt` | `vi.mock('../api/medicationsApi')`; builds the "taken" intake with `dayjs().hour(8)` so the test is date-independent |
| `StatCard.test.jsx` | Renders title/value/subtitle; hides value while `loading`; exposes `role="button"` named `"Reports: 9"` when clickable | Plain `render` with `ThemeProvider` |
| `formatters.test.js` | `formatFileSize`, `formatMetricValue` (BP `120/80`, rounding, null → `—`), `humanize`, `initials`, `formatPercent`, `getErrorMessage` for `detail`, field `errors[]`, and network error | Pure unit tests |

Testing philosophy visible here: test **behaviour through the DOM** (roles, labels, text) like a user would;
mock at the **module boundary** (`api/*`) for pages, and at the **transport boundary** (axios adapter) for the
interceptor.

---

## 16. Verification checklist (run this first)

Because dependencies could not be installed while authoring, verify locally:

```powershell
# Windows PowerShell, from the repo root
cd frontend
node --version            # expect v20.x (Dockerfile & CI use Node 20)
npm --version
npm install               # creates package-lock.json (none is committed yet)
npm run lint              # ESLint 9 flat config - expect 0 errors
$env:CI = "true"; npm test   # vitest single run - expect 7 test files passing
npm run build             # dist/ with react, mui, charts chunks
npm run preview           # http://localhost:4173 (needs the API at VITE_API_BASE_URL for data)
```

```bash
# macOS / Linux / Git Bash
cd frontend && npm install && npm run lint && CI=true npm test && npm run build
```

Expected outcomes and what to check if they fail:

| Step | Expected | If it fails |
|---|---|---|
| `npm install` | Lockfile created | Behind a proxy: `npm config set registry <mirror>` / `npm config set proxy …`. Commit the generated `package-lock.json` — CI uses `npm ci` with `cache-dependency-path: frontend/package-lock.json` and will fail without it |
| `npm run lint` | No errors | Unused imports/vars are errors (`no-unused-vars`); hook dependency warnings come from `react-hooks/exhaustive-deps` |
| `npm test` | 7 files, all green | Ensure Node ≥ 18; jsdom/matchMedia issues → check `setupTests.js` loaded |
| `npm run build` | `dist/index.html`, `dist/assets/*.js` | Check `chunkSizeWarningLimit` warnings (1500 kB) |
| Docker | `docker build -t healthai-frontend ./frontend` succeeds; `docker run -p 3000:80 healthai-frontend` → `curl http://localhost:3000/healthz` returns `ok` | `/api` calls need `backend-java` reachable (use `docker compose up`) |
| Manual smoke | Log in with `demo@healthai.com / Password@123`, open each nav item, upload a small PDF, send a chat message | Use browser DevTools → Network to confirm a single `/auth/refresh` when the access token expires (or shorten `JWT_ACCESS_TTL_MINUTES=1` on the backend) |

Optional coverage: `npm i -D @vitest/coverage-v8` then `npm run test:coverage`.

---

## 17. Lint and build configuration

### `eslint.config.js` (ESLint 9 flat config)

* Ignores `dist`, `coverage`, `node_modules`.
* For `**/*.{js,jsx}`: `@eslint/js` recommended + `eslint-plugin-react` recommended + `jsx-runtime` (no need to
  import React) + `react-hooks` recommended; `react/prop-types` **off** (plain JS, no PropTypes);
  `no-unused-vars` error with `_`-prefix escape hatch; `react-refresh/only-export-components` warn.
* Test files get Vitest globals (`vi`, `describe`, `it`, `expect`, …) and turn off the react-refresh rule.
* Context modules (`AuthContext.jsx`, `ColorModeContext.jsx`) disable `react-refresh/only-export-components`
  inline because they export both a provider and a hook.

### `vite.config.js`

* `server.port 5173 strictPort` (fail rather than silently pick another port — the backend CORS list
  expects 5173).
* `build.sourcemap: false` (don't ship source to production), `manualChunks` for `react`, `mui`, `charts`.
* `test` block configures Vitest (same file → one config for build and tests).

### CI (`.github/workflows/ci.yml`, job `frontend`)

`actions/setup-node@v4` (Node 20, npm cache) → `npm ci` → `npm run lint --if-present` → `npm test --if-present`
(`CI=true` on GitHub runners makes Vitest run once) → `npm run build` → upload `frontend/dist` artifact
(3-day retention). The `docker-build` job then builds the image (no push) with GitHub Actions layer cache.

---

## 18. Docker image and `nginx.conf`

### 18.1 `frontend/Dockerfile` (multi-stage)

| Stage | Base | Steps |
|---|---|---|
| `build` | `node:20-alpine` | `ARG VITE_API_BASE_URL=/api/v1` → copy `package.json` + optional lockfile → `npm ci` if lockfile else `npm install` → copy source → `npm run build` |
| `runtime` | `nginx:1.27-alpine` | `ENV NGINX_PORT=80 BACKEND_URL=http://backend-java:8080`; copy `nginx.conf` to **`/etc/nginx/templates/default.conf.template`** (the official image runs `envsubst` on templates at startup); copy `security-headers.conf` to `/etc/nginx/snippets/`; copy `dist`; move pid file to `/tmp`; remove default conf; `chown` writable dirs; **`USER nginx`** (uid 101); `HEALTHCHECK wget /healthz` |

`.dockerignore` excludes `node_modules`, `dist`, `.env*` (except `.env.example`), tests, IDE folders — smaller
context and no accidental secret leakage into the image.

Running as non-root on Kubernetes: binding port 80 would need an extra Linux capability, which the pod does not get —
`deploy/k8s/base/frontend.yaml` runs nginx with `runAsNonRoot: true`, `runAsUser: 101`, `runAsGroup: 101` and
`capabilities.drop: ["ALL"]` (nothing added back). It therefore sets `NGINX_PORT=8080` (plus
`BACKEND_URL=http://backend-java:8080`) and the container port to 8080, while the Service still exposes **80**
(`port: 80` → `targetPort: http`) so the Ingress keeps pointing at `frontend:80`; the `frontend-ingress`
NetworkPolicy allows TCP 8080. The pod runs
with `readOnlyRootFilesystem: true`, so `/var/cache/nginx`, `/etc/nginx/conf.d` (template output) and `/tmp`
are `emptyDir` mounts.

### 18.2 `nginx.conf` walkthrough

| Block | Behaviour |
|---|---|
| `listen ${NGINX_PORT}` | Templated port (80 in Docker, 8080 in k8s) |
| `server_tokens off` | Hide nginx version |
| `client_max_body_size 12m` | 10 MB reports + multipart overhead (matches Spring `max-request-size: 11MB`) |
| `gzip ...` | Level 6 for text/JS/CSS/JSON/SVG/woff2 ≥ 1 KB |
| `location = /healthz` | `200 ok` for Docker HEALTHCHECK |
| `location /api/` | `proxy_pass ${BACKEND_URL}`; forwards `Host`, `X-Real-IP`, `X-Forwarded-For`, `X-Forwarded-Proto`; **120 s** read/send timeouts for AI chat/analysis |
| `location /assets/` | Vite's content-hashed files → `Cache-Control: public, max-age=31536000, immutable`; `try_files $uri =404` (missing asset is a real 404, not index.html) |
| static images/fonts regex | 7-day cache |
| `location /` | **SPA fallback** `try_files $uri $uri/ /index.html` + `no-cache, no-store, must-revalidate` so new deployments are picked up immediately |

Why `proxy_pass ${BACKEND_URL}` without a URI path: nginx forwards the original `/api/v1/...` path unchanged
to `http://backend-java:8080/api/v1/...` — which is exactly where Spring serves it.

`add_header` inheritance gotcha: nginx **does not inherit** `add_header` directives into a `location` that
defines its own `add_header`. That's why `security-headers.conf` is `include`d at server level **and again**
inside `/assets/`, the static-file regex and `/`.

### 18.3 `security-headers.conf`

| Header | Value | Protects against |
|---|---|---|
| `X-Content-Type-Options` | `nosniff` | MIME sniffing |
| `X-Frame-Options` | `DENY` | Clickjacking (legacy browsers) |
| `Referrer-Policy` | `strict-origin-when-cross-origin` | Leaking full URLs (with IDs) to third parties |
| `Permissions-Policy` | `camera=(), microphone=(), geolocation=()` | Feature abuse |
| `Strict-Transport-Security` | `max-age=31536000; includeSubDomains` | Protocol downgrade (honoured only over HTTPS — TLS terminates at the ALB in AWS) |
| `Content-Security-Policy` | `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self' http://localhost:8080; frame-ancestors 'none'; base-uri 'self'; form-action 'self'` | XSS impact, data exfiltration, clickjacking |

CSP notes:

* `script-src 'self'` — no inline scripts or `eval`; Vite production bundles comply.
* `style-src 'unsafe-inline'` is required by Emotion (MUI's CSS-in-JS injects `<style>` tags). Hardening
  option: Emotion nonce support (`createCache({ nonce })`) with a per-response nonce.
* `connect-src` allows `http://localhost:8080` for local runs where the bundle was built with an absolute API
  URL. In production with the relative `/api/v1`, `'self'` is sufficient — consider removing the localhost
  entry for prod builds.

---

## 19. Security

### 19.1 XSS

* React escapes text by default. The only place untrusted **rich** text is rendered is AI output →
  `MarkdownText`, which **never** uses `dangerouslySetInnerHTML`; it splits text into blocks/tokens and emits
  `<strong>`, `<em>`, `<code>`, `<li>` React elements. Even if a model is prompt-injected into returning
  `<script>`, it renders as literal text.
* User messages render as plain `Typography` with `white-space: pre-wrap`.
* No `href` is built from user/model content (source citations are shown as text, not links) — avoids
  `javascript:` URL injection.
* CSP `script-src 'self'` limits the impact of any XSS that slips through.

### 19.2 Token storage trade-offs

The app stores both tokens in `localStorage` (documented in `tokenStorage.js`).

| Option | Pros | Cons |
|---|---|---|
| **localStorage (current)** | Simple; survives reloads/tabs; no CSRF (token sent via header, not cookie) | **Readable by any JS on the origin** → an XSS can steal the 7-day refresh token |
| Memory only | Not persistent → XSS can only use it while the page is open | Lost on reload → user re-logs in (or needs a cookie-based refresh) |
| **httpOnly Secure SameSite cookie for refresh token + in-memory access token** (recommended upgrade) | JS can't read the refresh token; access token short-lived | Requires backend changes (`Set-Cookie` on login/refresh, cookie-based `/auth/refresh`), CSRF protection for the refresh endpoint (SameSite=Strict + custom header), CORS `allowCredentials` already true |
| BFF (backend-for-frontend) session | Tokens never reach the browser | Extra service/state |

Mitigations already in place: short 15-minute access tokens; **refresh-token rotation with reuse detection**
(backend revokes all of a user's tokens if a revoked refresh token is replayed — a stolen-and-used token is
detected the next time the legitimate client refreshes); server-side logout revocation; strict CSP.

### 19.3 Other client-side controls

* **No secrets in the bundle** — only `VITE_API_BASE_URL`. Anything prefixed `VITE_` is public by design.
* **Authorization is server-side**; `ProtectedRoute`/`roles` only shape the UI.
* **Upload validation** (type/size) is UX; the backend validates MIME + file signature again.
* **`refetchOnWindowFocus: false`** and no caching of API responses by nginx (`/api/` isn't cached; `index.html`
  is `no-store`).
* Logout clears `localStorage` even if the API call fails.
* `jwt-decode` is used only to *read* `role`/`exp`; signature verification is the backend's job.
* PHI hygiene: React Query cache lives in memory only (no persister configured) and is dropped on reload.
  *Suggested improvement:* call `queryClient.clear()` on logout so a second user on the same tab cannot see
  cached data before refetch.

---

## 20. Study notes

* **React Query vs Redux:** server state (cache, staleness, dedupe, retries, polling) ≠ client state. Here,
  all server data lives in React Query; the only global client state is auth and colour mode (Context).
* **Key factories** (`queryKeys.js`) make invalidation predictable and typo-proof; hierarchical arrays enable
  prefix invalidation.
* **Optimistic update recipe:** write to cache → call API → on success reconcile (append reply + invalidate);
  on error a toast is shown (the temp message remains until the next refetch — see exercise 5 for a rollback).
* **Interceptor queue** = "single-flight" pattern. Same idea as request coalescing in backends.
* **Layout routes** (`<Route element={<Layout/>}>` + `<Outlet/>`) keep shell components mounted across pages.
* **`key` to reset component state** — `ErrorBoundary key={location.pathname}`.
* **`useId`** for unique DOM ids in reusable SVG/ARIA components.
* **Build-time env vars** in Vite: `import.meta.env.VITE_*` is string-replaced at build; runtime config needs
  a different approach (e.g. `/config.json` fetched at startup, or same-origin relative URLs as done here).
* **nginx SPA fallback** + **immutable hashed assets** + **no-cache index.html** = instant, safe deploys.
* **Non-root containers** need writable paths for pid/cache/rendered config; pair with `readOnlyRootFilesystem`.

---

## 21. Interview Q&A

1. **Why React Query instead of `useEffect` + `useState` for fetching?**
   It provides caching, deduplication, background refetch, stale-time control, retries, polling
   (`refetchInterval`) and invalidation. `useEffect` fetching re-implements all of that badly and causes race
   conditions.
2. **How does the app avoid multiple refresh calls when several requests get 401 at once?**
   A module-level `isRefreshing` flag and `pendingQueue`; the first 401 refreshes, the rest wait on promises
   resolved by `flushQueue(null, newToken)` and replay with the new header. With refresh-token rotation and
   reuse detection server-side this is required for correctness, not just efficiency.
3. **Why a separate `refreshClient`?** If the refresh call went through the intercepted client, a 401 from
   `/auth/refresh` would recursively trigger another refresh.
4. **What prevents an infinite retry loop on 401?** `original._retry = true` plus skipping auth endpoints.
5. **Is `ProtectedRoute` a security control?** No — it's UX. Security is enforced by Spring Security on every
   request; a user could edit JS, but the API still returns 401/403.
6. **Where are tokens stored and what's the risk?** `localStorage`; XSS could exfiltrate them. Mitigations:
   CSP, no `dangerouslySetInnerHTML`, short access TTL, refresh rotation + reuse detection. Better: httpOnly
   cookie for the refresh token.
7. **How is AI-generated markdown rendered safely?** Custom `MarkdownText` parser that maps a small grammar to
   React elements — no raw HTML.
8. **How does the Reports page know when indexing finishes?** `refetchInterval` returns 5000 while any report
   is `UPLOADED`/`PROCESSING`, `false` otherwise — polling stops automatically.
9. **Why does the Docker build use `VITE_API_BASE_URL=/api/v1`?** Vite inlines env at build time; a relative URL
   works in every environment because nginx (Docker) or the ALB (EKS) routes `/api` to the Java service on the
   same origin — no CORS, no rebuild per environment.
10. **Explain `try_files $uri $uri/ /index.html`.** Serve the file if it exists, else the directory, else
    `index.html` so client-side routes like `/chat/123` work on hard refresh.
11. **Why is `index.html` `no-store` but `/assets/*` cached for a year?** Assets have content hashes in their
    names (new deploy → new filenames); `index.html` references them and must always be fresh.
12. **Why does nginx listen on 8080 in Kubernetes?** The container runs as uid 101; binding <1024 requires a
    capability that's dropped (`capabilities.drop: ["ALL"]`). The Service maps 80 → 8080.
13. **What does `useFieldArray` solve?** Managing dynamic lists of inputs (dose times) with stable keys
    (`field.id`) and correct registration/validation.
14. **How would you test the axios interceptor without a server?** Replace `axios.defaults.adapter` with
    `vi.fn` returning resolved/rejected promises — exactly what `axiosClient.test.js` does.
15. **Why mock `window.matchMedia` in ChatPage tests?** MUI's `useMediaQuery` relies on it; jsdom lacks it.
    The test forces `min-width` queries to match so the desktop sidebar renders inline.
16. **How do you reset an error boundary after navigation?** Give it a `key` that changes (pathname) — React
    remounts it with fresh state.
17. **What is `staleTime` vs `gcTime`?** `staleTime` (30 s here): how long data is considered fresh (no
    refetch). `gcTime` (default 5 min): how long unused cache entries are kept in memory.
18. **Why `retry` false for 4xx?** Client errors won't succeed on retry; retrying 401/403 can also amplify auth
    failures.
19. **What's the CSP `'unsafe-inline'` for styles about?** Emotion injects style tags at runtime; a nonce-based
    setup would remove that allowance.
20. **How would you add role-based pages (e.g. admin)?** `<Route element={<ProtectedRoute roles={['ADMIN']} />}>`
    nesting `admin/*` routes, and keep the backend `hasRole('ADMIN')` check.

---

## 22. Hands-on exercises

1. **Run and verify** — complete §16 on your machine; commit the generated `package-lock.json`.
2. **Admin page** — add `/admin/audit` calling the backend `AdminController` endpoints, guarded by
   `ProtectedRoute roles={['ADMIN']}`; show the menu item only when `role === 'ADMIN'`. Write a test with
   `renderWithProviders(..., { auth: { role: 'ADMIN' } })`.
3. **Proactive refresh** — use `isTokenExpired(accessToken, 30)` in the request interceptor to refresh
   *before* sending; keep the 401 path as a fallback. Extend `axiosClient.test.js`.
4. **Clear cache on logout** — call `queryClient.clear()` in `logout`; add a test proving cached data from
   user A isn't rendered for user B.
5. **Chat optimistic rollback** — use `onMutate` to snapshot `chatMessages(id)` and `onError` to restore it,
   removing the temporary user message when the AI call fails.
6. **httpOnly refresh cookie** — design (and optionally implement with the Java team) cookie-based refresh;
   update `tokenStorage` to keep the access token in memory only.
7. **StatCard keyboard support** — handle `Enter`/`Space` in `onKeyDown`; extend `StatCard.test.jsx` with
   `user.keyboard('{Enter}')`.
8. **Skip link** — add a visually-hidden "Skip to main content" link in `AppLayout` that focuses `<main>`.
9. **Streaming chat** — if the backend adds Server-Sent Events, render tokens progressively using
   `fetch` + `ReadableStream`, keeping `MarkdownText` safety.
10. **Runtime config** — serve `/config.json` from nginx (rendered from env at container start) and read the
    API base URL from it, removing the need to rebuild for different backends.
11. **CSP hardening** — remove `http://localhost:8080` from `connect-src` for production builds (two header
    files, chosen by an env var in the template) and add an Emotion nonce.
12. **Bundle analysis** — add `rollup-plugin-visualizer`, measure chunk sizes, and lazy-load `recharts` only on
    pages that render charts.
