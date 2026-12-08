# 11 — API Documentation: HealthAI Platform

> Complete reference for the **Java REST API** (`backend-java`, base path `/api/v1`) and the **Python AI API**
> (`backend-ai`, base path `/ai/v1`). Every endpoint below was taken from the controllers/routers, DTO records and
> Pydantic schemas in this repository.

---

## Table of Contents

1. [Overview](#1-overview)
2. [Conventions](#2-conventions)
3. [Authentication Flow](#3-authentication-flow)
4. [Error Format (ProblemDetail)](#4-error-format-problemdetail)
5. [Pagination](#5-pagination)
6. [Java API Reference](#6-java-api-reference)
   * [6.1 Auth](#61-auth--apiv1auth)
   * [6.2 Users](#62-users--apiv1users)
   * [6.3 Dashboard](#63-dashboard--apiv1dashboard)
   * [6.4 Medical Reports](#64-medical-reports--apiv1reports)
   * [6.5 Doctors](#65-doctors--apiv1doctors)
   * [6.6 Appointments](#66-appointments--apiv1appointments)
   * [6.7 Medications](#67-medications--apiv1medications)
   * [6.8 Health Metrics](#68-health-metrics--apiv1health-metrics)
   * [6.9 Analytics](#69-analytics--apiv1analytics)
   * [6.10 AI Chat](#610-ai-chat--apiv1chatsessions)
   * [6.11 Admin](#611-admin--apiv1admin)
   * [6.12 Operational endpoints](#612-operational-endpoints)
7. [Python AI API Reference](#7-python-ai-api-reference)
8. [Enumerations](#8-enumerations)
9. [Sequence Diagrams for Key APIs](#9-sequence-diagrams-for-key-apis)
10. [Swagger / OpenAPI Usage](#10-swagger--openapi-usage)
11. [Postman Tips](#11-postman-tips)
12. [Endpoint Summary Tables](#12-endpoint-summary-tables)
13. [Study Notes](#13-study-notes)
14. [Interview Questions (with Answers)](#14-interview-questions-with-answers)
15. [Practical Exercises](#15-practical-exercises)

---

## 1. Overview

| API | Base URL (local) | Through nginx (Docker / K8s) | Consumers | Auth |
|---|---|---|---|---|
| Java REST API | `http://localhost:8080/api/v1` | `http://localhost:3000/api/v1` (compose) / `https://<host>/api/v1` (ALB) | React SPA, Postman, scripts | `Authorization: Bearer <accessToken>` |
| Python AI API | `http://localhost:8000` (`/health`, `/ai/v1/...`) | **Not exposed publicly** (K8s NetworkPolicy allows only `backend-java`) | `backend-java` (`AiServiceClient`) | `X-Internal-Api-Key` (+ `X-User-Id`) or Bearer JWT |

```mermaid
flowchart LR
    client["Browser / Postman"] -->|"/api/v1/* Bearer JWT"| java["backend-java :8080"]
    java -->|"/ai/v1/* X-Internal-Api-Key, X-User-Id"| ai["backend-ai :8000"]
    ops["Kubelet / Prometheus"] -->|"/actuator/health, /actuator/prometheus"| java
    ops -->|"/health"| ai
```

---

## 2. Conventions

| Topic | Java API | Python AI API |
|---|---|---|
| JSON naming | **camelCase** | **snake_case** (Java maps via `@JsonNaming(SnakeCaseStrategy)` records in `client/dto`) |
| IDs | UUID strings | strings (UUIDs supplied by Java), 1–128 chars |
| Timestamps | ISO-8601 UTC `Instant`, e.g. `2026-12-10T09:30:00Z`. Input is lenient: `2026-12-10T09:30:00`, `2026-12-10T15:00:00+05:30` also accepted (no offset ⇒ UTC) | n/a |
| Dates | `yyyy-MM-dd` | n/a |
| Null fields | Included (`default-property-inclusion: always`) | Included per Pydantic model |
| Errors | RFC 7807 `application/problem+json` | `{"detail": ..., "request_id": "..."}` |
| Request ID | `X-Request-Id` allowed/exposed by CORS | `X-Request-Id` read or generated, echoed in response header |
| Content type | `application/json`; `multipart/form-data` for uploads | same |
| Max upload | 10 MB (`max-file-size: 10MB`, `max-request-size: 11MB`) | `MAX_UPLOAD_MB` (default 10) |
| CORS | `CORS_ALLOWED_ORIGINS` (default `http://localhost:3000,http://localhost:5173`), methods GET/POST/PUT/PATCH/DELETE/OPTIONS | `CORS_ALLOWED_ORIGINS` (default adds `http://localhost:8080`) |

### Shell setup used in the curl examples

```bash
# bash / Git Bash / WSL
export API=http://localhost:8080/api/v1
export AI=http://localhost:8000
TOKEN=$(curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"demo@healthai.com","password":"Password@123"}' | jq -r .accessToken)
```

```powershell
# PowerShell
$API = "http://localhost:8080/api/v1"
$login = Invoke-RestMethod -Method Post -Uri "$API/auth/login" -ContentType 'application/json' `
  -Body '{"email":"demo@healthai.com","password":"Password@123"}'
$TOKEN = $login.accessToken
$H = @{ Authorization = "Bearer $TOKEN" }
Invoke-RestMethod -Uri "$API/users/me" -Headers $H
```

Seeded identifiers you can use (from `db/sample-data/V3__sample_data.sql` — local, Docker Compose and the dev
overlay only; prod runs schema-only migrations, so these users don't exist there):

| Entity | ID | Notes |
|---|---|---|
| Admin user | `a0000000-0000-0000-0000-000000000001` | `admin@healthai.com` |
| Demo patient | `a0000000-0000-0000-0000-000000000002` | `demo@healthai.com` |
| Dr. Sarah Johnson (Cardiology) | doctor `d0000000-0000-0000-0000-000000000001` | user `b0000000-…-0001` |
| Dr. Michael Chen (Endocrinology) | `d0000000-0000-0000-0000-000000000002` | |
| Dr. Priya Sharma (General Medicine) | `d0000000-0000-0000-0000-000000000003` | |
| Dr. James Wilson (Dermatology) | `d0000000-0000-0000-0000-000000000004` | |
| Dr. Emily Rodriguez (Neurology) | `d0000000-0000-0000-0000-000000000005` | |

All seeded users share the password `Password@123`. Doctors are available Mon–Fri 09:00–17:00 (clinic time zone
`CLINIC_TIMEZONE`, default `UTC`).

---

## 3. Authentication Flow

### 3.1 Tokens

| Token | Lifetime | Claims | Stored server-side? | Used for |
|---|---|---|---|---|
| Access | `JWT_ACCESS_TTL_MINUTES` (15) | `sub`, `email`, `role`, `type=access`, `iss=healthai-platform`, `jti`, `iat`, `exp` | No | `Authorization: Bearer` on every protected call |
| Refresh | `JWT_REFRESH_TTL_DAYS` (7) | same with `type=refresh` | SHA-256 hash in `refresh_tokens` | `POST /auth/refresh`, `POST /auth/logout` |

Example decoded access token payload:

```json
{
  "jti": "5b8f0b8e-3c4f-4a53-9b8e-7f1b0f1a2c3d",
  "iss": "healthai-platform",
  "sub": "a0000000-0000-0000-0000-000000000002",
  "email": "demo@healthai.com",
  "role": "PATIENT",
  "type": "access",
  "iat": 1796479000,
  "exp": 1796479900
}
```

### 3.2 Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Anonymous
    Anonymous --> Authenticated: POST /auth/login or /auth/register (201/200 token pair)
    Authenticated --> Authenticated: call API with Bearer access token
    Authenticated --> Refreshing: 401 (access token expired)
    Refreshing --> Authenticated: POST /auth/refresh 200 (new pair, old refresh revoked)
    Refreshing --> Anonymous: 401 (expired / revoked / reused refresh token)
    Authenticated --> Anonymous: POST /auth/logout 204
```

### 3.3 Rules

1. Public paths: `/api/v1/auth/**`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`, `/actuator/health/**`,
   `/actuator/prometheus`, `/error`, and all `OPTIONS` pre-flight requests.
2. `/api/v1/admin/**` requires role `ADMIN` (URL rule **and** `@PreAuthorize`).
3. Everything else requires a valid **access** token. Refresh tokens are rejected as access tokens
   (`"Token type is not 'access'"`).
4. Presenting an already-revoked refresh token revokes **all** of the user's refresh tokens (reuse detection).
5. The SPA (`frontend/src/api/axiosClient.js`) refreshes transparently on 401 and queues concurrent requests.

---

## 4. Error Format (ProblemDetail)

### 4.1 Java (RFC 7807)

Every error from `GlobalExceptionHandler` or `RestAuthenticationEntryPoint` has media type
`application/problem+json`:

```json
{
  "type": "https://api.healthai.com/problems/resource-not-found",
  "title": "Resource Not Found",
  "status": 404,
  "detail": "Report not found: 3f1c2b9e-0000-0000-0000-000000000000",
  "instance": "/api/v1/reports/3f1c2b9e-0000-0000-0000-000000000000"
}
```

Validation failures add an `errors` map (field → message):

```json
{
  "type": "https://api.healthai.com/problems/validation-failed",
  "title": "Validation Failed",
  "status": 400,
  "detail": "Request body is invalid",
  "instance": "/api/v1/auth/register",
  "errors": {
    "email": "must be a well-formed email address",
    "password": "must contain at least one letter and one digit"
  }
}
```

### 4.2 Error catalogue

| HTTP | `title` | Raised by | Typical cause |
|---|---|---|---|
| 400 | `Validation Failed` | `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException` | `@NotBlank`, `@Email`, `@Future`, `@Min/@Max` on `days`… |
| 400 | `Bad Request` | `BadRequestException` | Slot not aligned / outside availability, BP without diastolic, `endDate < startDate`, bad `from`/`to` |
| 400 | `Invalid File` | `InvalidFileException` | Empty file, > 10 MB, wrong MIME, magic bytes mismatch |
| 400 | (Spring default title) | Malformed JSON, type mismatch (e.g. `?type=FOO`), missing required param | |
| 401 | `Unauthorized` | `RestAuthenticationEntryPoint` | Missing/invalid/expired access token (detail = token error), header `WWW-Authenticate: Bearer` |
| 401 | `Authentication Failed` | `BadCredentialsException` / `DisabledException` | Wrong email/password, disabled account |
| 401 | `Invalid Token` | `InvalidTokenException` | Refresh token unknown/expired/revoked/wrong type |
| 403 | `Forbidden` | Access denied | Non-admin calling `/admin/**` |
| 404 | `Resource Not Found` | `ResourceNotFoundException` | Unknown id **or not owned by caller** (no existence leak) |
| 409 | `Conflict` | `ConflictException`, `DataIntegrityViolationException` | Duplicate email, slot taken, double booking, report still processing, cancel non-scheduled |
| 413 | (Spring default) | `MaxUploadSizeExceededException` | Multipart > 10 MB at servlet level |
| 500 | `File Storage Error` | `FileStorageException` | Disk/S3 failure |
| 500 | `Internal Server Error` | any other exception | Generic message, no stack trace |
| 503 | `AI Service Unavailable` | `AiServiceUnavailableException` | AI service down during `analyze` |

### 4.3 Python AI errors

```json
{ "detail": "Document 9a1... is not indexed for this user", "request_id": "4c0e8f5e2b1d4c7a9f1e0b2a3c4d5e6f" }
```

| HTTP | Exception | Cause |
|---|---|---|
| 401 | `HTTPException` (`WWW-Authenticate: Bearer`) | `Missing credentials`, `Invalid internal API key`, `Invalid or expired token`, `Access token required`, `JWT authentication is not configured` |
| 403 | `HTTPException` | `user_id does not match caller` |
| 404 | `DocumentNotFoundError` | Analyze a document not indexed for that user |
| 415 | `UnsupportedFileTypeError` | Unsupported file / binary type |
| 422 | `DocumentProcessingError` / `RequestValidationError` | Empty file, no extractable text, file too large, schema validation (list of errors) |
| 502 | `AIProviderError` | Embedding/LLM failure during ingest or RAG query |
| 500 | unhandled | `"Internal server error"` |

Validation error example (422):

```json
{
  "detail": [
    { "type": "string_too_short", "loc": ["body", "message"], "msg": "String should have at least 1 character" }
  ],
  "request_id": "b3c1..."
}
```

---

## 5. Pagination

Only the admin audit-log endpoint is paginated. It returns a stable envelope (`PageResponse<T>`) instead of
serialising Spring's `Page`:

```json
{
  "content": [ { "...": "..." } ],
  "page": 0,
  "size": 20,
  "totalElements": 137,
  "totalPages": 7
}
```

| Param | Default | Rules |
|---|---|---|
| `page` | `0` | zero-based, negative values clamped to 0 |
| `size` | `20` | clamped to `1..100` |
| sort | fixed | `createdAt DESC` |

Other list endpoints return plain JSON arrays and are bounded by design (owner-scoped, time windows such as
`from/to` defaulting to the last 30 days, `days` ≤ 365).

---

## 6. Java API Reference

Legend: 🔓 public · 🔒 authenticated (any role) · 🛡️ ADMIN only.

### 6.1 Auth — `/api/v1/auth`

#### `POST /auth/register` 🔓

Creates a **PATIENT** account (plus an empty `patient_profiles` row) and returns a token pair.

| Field | Type | Rules |
|---|---|---|
| `fullName` | string | required, 2–150 |
| `email` | string | required, valid e-mail, ≤ 255, stored lower-case |
| `password` | string | required, 8–100, at least one letter and one digit |

```bash
curl -s -X POST $API/auth/register -H 'Content-Type: application/json' \
  -d '{"fullName":"Jane Doe","email":"jane@example.com","password":"Password@123"}'
```

**201 Created**

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "refreshToken": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": {
    "id": "7c2a3a52-1f0e-4f3e-9d3b-2c6b0b7c9a11",
    "email": "jane@example.com",
    "fullName": "Jane Doe",
    "role": "PATIENT",
    "phone": null,
    "dateOfBirth": null,
    "gender": null,
    "createdAt": "2026-12-05T13:57:03Z"
  }
}
```

Errors: `400 Validation Failed`, `409 Conflict` ("An account with this email already exists").
Audit: `USER_REGISTERED`.

#### `POST /auth/login` 🔓

| Field | Type | Rules |
|---|---|---|
| `email` | string | required, e-mail (case-insensitive) |
| `password` | string | required |

```bash
curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"demo@healthai.com","password":"Password@123"}'
```

**200 OK** — `AuthResponse` (same shape as register).

Errors: `400`, `401 Authentication Failed` (`Invalid email or password` / `Account is disabled`).
Audit: `LOGIN_SUCCESS` / `LOGIN_FAILED` (with email and reason).

#### `POST /auth/refresh` 🔓

```bash
curl -s -X POST $API/auth/refresh -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$REFRESH\"}"
```

**200 OK** — new `AuthResponse`; the presented refresh token is revoked (rotation).

| Error | detail |
|---|---|
| 400 | `refreshToken` blank |
| 401 `Invalid Token` | `Token is invalid or expired`, `Token type is not 'refresh'`, `Refresh token is not recognised`, `Refresh token has expired`, `Account is disabled` |
| 401 `Invalid Token` | `Refresh token has been revoked` → **all** user tokens revoked, audit `TOKEN_REUSE_DETECTED` |

#### `POST /auth/logout` 🔓

Revokes the given refresh token (idempotent; unknown tokens are ignored).

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST $API/auth/logout \
  -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REFRESH\"}"
# 204
```

**204 No Content**. Audit: `LOGOUT`. The access token stays valid until it expires (≤ 15 min) — clients must discard it.

---

### 6.2 Users — `/api/v1/users`

#### `GET /users/me` 🔒

```bash
curl -s $API/users/me -H "Authorization: Bearer $TOKEN"
```

**200 OK**

```json
{
  "id": "a0000000-0000-0000-0000-000000000002",
  "email": "demo@healthai.com",
  "fullName": "Alex Morgan",
  "role": "PATIENT",
  "phone": "+1-555-0142",
  "dateOfBirth": "1988-07-24",
  "gender": "MALE",
  "createdAt": "2026-12-01T10:00:00Z"
}
```

*(Values depend on seed data.)* Errors: `401`, `404` (user deleted).

#### `PUT /users/me` 🔒

| Field | Type | Rules |
|---|---|---|
| `fullName` | string | required, 2–150 |
| `phone` | string | ≤ 30, pattern `^[+0-9()\-\s]*$` |
| `dateOfBirth` | date | must be in the past |
| `gender` | string | ≤ 20 |

```bash
curl -s -X PUT $API/users/me -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"fullName":"Alex Morgan","phone":"+1-555-0142","dateOfBirth":"1988-07-24","gender":"MALE"}'
```

**200 OK** — updated `UserDto`. Blank optional strings are stored as `null`. Errors: `400`, `401`.

---

### 6.3 Dashboard — `/api/v1/dashboard`

#### `GET /dashboard/summary` 🔒

```bash
curl -s $API/dashboard/summary -H "Authorization: Bearer $TOKEN"
```

**200 OK**

```json
{
  "upcomingAppointments": 2,
  "activeMedications": 3,
  "reportsCount": 2,
  "adherenceRate": 86.7,
  "nextAppointment": {
    "id": "2d0b8c1e-6a51-4c2f-9d63-8b3c1a2e4f50",
    "doctorId": "d0000000-0000-0000-0000-000000000001",
    "doctorName": "Dr. Sarah Johnson",
    "specialty": "Cardiology",
    "startTime": "2026-12-08T10:00:00Z",
    "endTime": "2026-12-08T10:30:00Z",
    "status": "SCHEDULED",
    "type": "IN_PERSON",
    "reason": "Blood pressure follow-up",
    "notes": null,
    "createdAt": "2026-12-01T10:00:00Z"
  },
  "latestMetrics": [
    {
      "id": "0e7c...",
      "metricType": "BLOOD_PRESSURE",
      "value": 128.0,
      "secondaryValue": 82.0,
      "unit": "mmHg",
      "recordedAt": "2026-12-05T07:30:00Z",
      "notes": null,
      "createdAt": "2026-12-05T07:30:00Z"
    }
  ],
  "recentReports": [
    {
      "id": "f0000000-0000-0000-0000-000000000001",
      "title": "Complete Blood Count & Lipid Panel",
      "reportType": "LAB",
      "fileName": "cbc-lipid-panel.pdf",
      "contentType": "application/pdf",
      "fileSize": 184320,
      "status": "INDEXED",
      "reportDate": "2026-11-20",
      "uploadedAt": "2026-11-21T09:00:00Z"
    }
  ]
}
```

`recentReports` holds at most 5 items; `adherenceRate` covers the last 30 days; `nextAppointment` may be `null`.

---

### 6.4 Medical Reports — `/api/v1/reports`

`MedicalReportDto`:

| Field | Type | Notes |
|---|---|---|
| `id` | uuid | |
| `title` | string | defaults to sanitised file name |
| `reportType` | `LAB`·`IMAGING`·`PRESCRIPTION`·`DISCHARGE`·`OTHER` | default `OTHER` |
| `fileName` | string | sanitised (`[A-Za-z0-9._-]`, ≤ 120 chars) |
| `contentType` | `application/pdf`·`image/png`·`image/jpeg` | `image/jpg`/`image/pjpeg` normalised |
| `fileSize` | long (bytes) | |
| `status` | `UPLOADED`·`PROCESSING`·`INDEXED`·`FAILED` | |
| `reportDate` | date \| null | |
| `uploadedAt` | instant | |

```mermaid
stateDiagram-v2
    [*] --> UPLOADED: POST /reports (201)
    UPLOADED --> PROCESSING: async ingestion after commit
    PROCESSING --> INDEXED: AI ingest OK
    PROCESSING --> FAILED: AI unavailable / error
    FAILED --> PROCESSING: POST /reports/:id/analyze (sync re-ingest)
    UPLOADED --> PROCESSING: POST /reports/:id/analyze (sync ingest)
    INDEXED --> [*]
```

#### `POST /reports` 🔒 (multipart/form-data)

| Part / param | Type | Required | Notes |
|---|---|---|---|
| `file` | file | yes | PDF/PNG/JPG, ≤ 10 MB, signature must match MIME |
| `title` | string | no | |
| `reportType` | enum | no | default `OTHER` |
| `reportDate` | `yyyy-MM-dd` | no | |

```bash
curl -s -X POST $API/reports -H "Authorization: Bearer $TOKEN" \
  -F "file=@./cbc.pdf;type=application/pdf" \
  -F "title=Complete Blood Count" -F "reportType=LAB" -F "reportDate=2026-11-20"
```

**201 Created**

```json
{
  "id": "6f8e3d2c-4b1a-4f0e-8d7c-1a2b3c4d5e6f",
  "title": "Complete Blood Count",
  "reportType": "LAB",
  "fileName": "cbc.pdf",
  "contentType": "application/pdf",
  "fileSize": 48213,
  "status": "UPLOADED",
  "reportDate": "2026-11-20",
  "uploadedAt": "2026-12-05T13:57:03Z"
}
```

| Error | detail |
|---|---|
| 400 `Invalid File` | `File is required and must not be empty` |
| 400 `Invalid File` | `File exceeds the maximum size of 10 MB` |
| 400 `Invalid File` | `Unsupported file type. Allowed: PDF, PNG, JPG` |
| 400 `Invalid File` | `File content does not match its declared type` |
| 413 | multipart larger than servlet limit |
| 500 `File Storage Error` | storage backend failed |

Ingestion into the AI service happens **asynchronously** after the transaction commits; poll `GET /reports/{id}`
to watch `status`. Audit: `REPORT_UPLOADED`.

> Note: images are accepted by the Java API, but the AI loader only extracts text from PDFs and text; an image (or a
> scanned PDF) without extractable text ends up `FAILED` (no OCR yet).

#### `GET /reports` 🔒

```bash
curl -s $API/reports -H "Authorization: Bearer $TOKEN"
```

**200 OK** — `MedicalReportDto[]`, newest first.

#### `GET /reports/{id}` 🔒

**200 OK** — `MedicalReportDto`. **404** if not found or not owned.

#### `DELETE /reports/{id}` 🔒

Deletes the analysis, the DB row, the stored file (best effort) and the AI vectors (best effort).

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X DELETE $API/reports/$REPORT_ID -H "Authorization: Bearer $TOKEN"
# 204
```

**204 No Content**; **404**. Audit: `REPORT_DELETED`.

#### `POST /reports/{id}/analyze` 🔒

Runs AI analysis and upserts the result (one analysis per report). If the report is not `INDEXED` it is first
ingested synchronously.

```bash
curl -s -X POST $API/reports/$REPORT_ID/analyze -H "Authorization: Bearer $TOKEN"
```

**200 OK** — `ReportAnalysisDto`

```json
{
  "id": "1b2c3d4e-5f60-7182-93a4-b5c6d7e8f901",
  "reportId": "6f8e3d2c-4b1a-4f0e-8d7c-1a2b3c4d5e6f",
  "summary": "Complete blood count with mildly low hemoglobin and elevated LDL cholesterol.",
  "findings": [
    "Hemoglobin slightly below the reference range",
    "White blood cell count within normal limits"
  ],
  "abnormalValues": [
    { "name": "Hemoglobin", "value": "11.2 g/dL", "referenceRange": "13.5 - 17.5", "severity": "MEDIUM" },
    { "name": "LDL Cholesterol", "value": "165 mg/dL", "referenceRange": "0 - 100", "severity": "HIGH" }
  ],
  "recommendations": [
    "Discuss iron studies with your doctor",
    "Review diet and lipid-lowering options with your physician"
  ],
  "riskLevel": "MEDIUM",
  "createdAt": "2026-12-05T14:01:10Z"
}
```

| Error | Cause |
|---|---|
| 404 | report not found / not owned |
| 409 `Conflict` | `Report is still being processed. Please try again shortly.` |
| 409 `Conflict` | `Report could not be indexed by the AI service. Please try again later.` |
| 503 `AI Service Unavailable` | `Report analysis is temporarily unavailable. Please try again later.` |

Unknown `risk_level` strings from the AI map to `MEDIUM`; missing → `LOW`. Audit: `REPORT_ANALYZED`.

#### `GET /reports/{id}/analysis` 🔒

**200 OK** — stored `ReportAnalysisDto`. **404** `No analysis exists yet for report {id}` or report not owned.

---

### 6.5 Doctors — `/api/v1/doctors`

`DoctorDto`: `{id, fullName, specialty, qualification, yearsExperience, consultationFee, rating, bio}`.

#### `GET /doctors?specialty=` 🔒

`specialty` is optional; exact match, case-insensitive. Sorted by doctor name.

```bash
curl -s "$API/doctors?specialty=cardiology" -H "Authorization: Bearer $TOKEN"
```

```json
[
  {
    "id": "d0000000-0000-0000-0000-000000000001",
    "fullName": "Dr. Sarah Johnson",
    "specialty": "Cardiology",
    "qualification": "MD, FACC",
    "yearsExperience": 18,
    "consultationFee": 150.00,
    "rating": 4.9,
    "bio": "Board-certified cardiologist focused on preventive cardiology and hypertension management."
  }
]
```

#### `GET /doctors/{id}` 🔒

**200 OK** `DoctorDto`; **404** `Doctor not found: {id}`.

#### `GET /doctors/{id}/slots?date=yyyy-MM-dd` 🔒

30-minute slots generated from the doctor's weekly availability (in `CLINIC_TIMEZONE`). `available=false` when the slot
is in the past or overlaps a `SCHEDULED` appointment. Days without availability return `[]`.

```bash
curl -s "$API/doctors/d0000000-0000-0000-0000-000000000001/slots?date=2026-12-10" -H "Authorization: Bearer $TOKEN"
```

```json
[
  { "startTime": "2026-12-10T09:00:00Z", "endTime": "2026-12-10T09:30:00Z", "available": true },
  { "startTime": "2026-12-10T09:30:00Z", "endTime": "2026-12-10T10:00:00Z", "available": false },
  { "startTime": "2026-12-10T10:00:00Z", "endTime": "2026-12-10T10:30:00Z", "available": true }
]
```

Errors: `400` (missing/invalid `date`), `404` (doctor).

---

### 6.6 Appointments — `/api/v1/appointments`

`AppointmentDto`: `{id, doctorId, doctorName, specialty, startTime, endTime, status, type, reason, notes, createdAt}`.

#### `GET /appointments?status=` 🔒

Patients get their own bookings; users with role `DOCTOR` get their schedule. `status` optional
(`SCHEDULED|COMPLETED|CANCELLED|NO_SHOW`).

```bash
curl -s "$API/appointments?status=SCHEDULED" -H "Authorization: Bearer $TOKEN"
```

**200 OK** — `AppointmentDto[]`.

#### `POST /appointments` 🔒

| Field | Type | Rules |
|---|---|---|
| `doctorId` | uuid | required |
| `startTime` | instant | required, `@Future`, aligned to :00/:30 in clinic TZ, inside availability window |
| `reason` | string | ≤ 500 |
| `type` | `IN_PERSON`·`VIDEO` | default `IN_PERSON` |

End time is always `startTime + 30 min`.

```bash
curl -s -X POST $API/appointments -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"doctorId":"d0000000-0000-0000-0000-000000000001","startTime":"2026-12-10T10:00:00Z","reason":"BP follow-up","type":"VIDEO"}'
```

**201 Created**

```json
{
  "id": "9e1d4c3b-2a10-4f9e-8d7c-6b5a4c3d2e1f",
  "doctorId": "d0000000-0000-0000-0000-000000000001",
  "doctorName": "Dr. Sarah Johnson",
  "specialty": "Cardiology",
  "startTime": "2026-12-10T10:00:00Z",
  "endTime": "2026-12-10T10:30:00Z",
  "status": "SCHEDULED",
  "type": "VIDEO",
  "reason": "BP follow-up",
  "notes": null,
  "createdAt": "2026-12-05T14:05:00Z"
}
```

| Error | detail |
|---|---|
| 400 `Validation Failed` | `startTime`: must be a future date |
| 400 `Bad Request` | `Appointment time must be in the future` |
| 400 `Bad Request` | `Appointment time must align to a 30-minute slot (e.g. 10:00 or 10:30)` |
| 400 `Bad Request` | `Selected time is outside the doctor's availability` |
| 400 `Bad Request` | `Doctors cannot book appointments with themselves` |
| 404 | `Doctor not found: …` |
| 409 `Conflict` | `This time slot is already booked` (also on DB unique-index race) |
| 409 `Conflict` | `You already have another appointment at this time` |

Audit: `APPOINTMENT_BOOKED`.

#### `PATCH /appointments/{id}/cancel` 🔒

Allowed for the patient, the appointment's doctor, or an admin. Only `SCHEDULED` can be cancelled.

```bash
curl -s -X PATCH $API/appointments/$APPT_ID/cancel -H "Authorization: Bearer $TOKEN"
```

**200 OK** — `AppointmentDto` with `"status": "CANCELLED"`. Errors: `404`, `409 Only scheduled appointments can be
cancelled`. Audit: `APPOINTMENT_CANCELLED`.

#### `PATCH /appointments/{id}/reschedule` 🔒

```json
{ "startTime": "2026-12-11T14:30:00Z" }
```

```bash
curl -s -X PATCH $API/appointments/$APPT_ID/reschedule -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"startTime":"2026-12-11T14:30:00Z"}'
```

**200 OK** — updated `AppointmentDto`. Same validation/conflict rules as booking (the appointment itself is excluded
from conflict checks). `409 Only scheduled appointments can be rescheduled`. Audit: `APPOINTMENT_RESCHEDULED`
(`from`/`to` in details).

---

### 6.7 Medications — `/api/v1/medications`

`MedicationDto`: `{id, name, dosage, frequency, timesOfDay[], startDate, endDate, instructions, prescribedBy, active, createdAt}`.

`MedicationRequest` (create & update):

| Field | Type | Rules |
|---|---|---|
| `name` | string | required, ≤ 150 |
| `dosage` | string | required, ≤ 100 |
| `frequency` | `ONCE_DAILY`·`TWICE_DAILY`·`THRICE_DAILY`·`WEEKLY`·`AS_NEEDED` | required |
| `timesOfDay` | string[] | ≤ 6 items, each `HH:mm` |
| `startDate` | date | default today |
| `endDate` | date | must not be before `startDate` |
| `instructions` | string | ≤ 1000 |
| `prescribedBy` | string | ≤ 150 |
| `active` | boolean | default `true` |

#### `GET /medications?active=` 🔒

```bash
curl -s "$API/medications?active=true" -H "Authorization: Bearer $TOKEN"
```

**200 OK** — `MedicationDto[]` newest first; omit `active` for all.

#### `POST /medications` 🔒

```bash
curl -s -X POST $API/medications -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{
  "name": "Metformin", "dosage": "500 mg", "frequency": "TWICE_DAILY",
  "timesOfDay": ["08:00", "20:00"], "startDate": "2026-12-01",
  "instructions": "Take with meals", "prescribedBy": "Dr. Michael Chen"
}'
```

**201 Created**

```json
{
  "id": "e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b",
  "name": "Metformin",
  "dosage": "500 mg",
  "frequency": "TWICE_DAILY",
  "timesOfDay": ["08:00", "20:00"],
  "startDate": "2026-12-01",
  "endDate": null,
  "instructions": "Take with meals",
  "prescribedBy": "Dr. Michael Chen",
  "active": true,
  "createdAt": "2026-12-05T14:10:00Z"
}
```

Errors: `400` (validation, `endDate must not be before startDate`). Audit: `MEDICATION_CREATED`.

#### `PUT /medications/{id}` 🔒

Full replacement with `MedicationRequest`. **200 OK** `MedicationDto`; `400`, `404`. Audit: `MEDICATION_UPDATED`.

#### `DELETE /medications/{id}` 🔒

Deletes the medication and its intake history. **204**; `404`. Audit: `MEDICATION_DELETED`.

#### `POST /medications/{id}/intakes` 🔒

| Field | Type | Rules |
|---|---|---|
| `scheduledAt` | instant | required |
| `takenAt` | instant \| null | for `TAKEN` defaults to now; forced `null` for `MISSED`/`SKIPPED` |
| `status` | `TAKEN`·`MISSED`·`SKIPPED` | required |

```bash
curl -s -X POST $API/medications/$MED_ID/intakes -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"scheduledAt":"2026-12-05T08:00:00Z","takenAt":"2026-12-05T08:05:00Z","status":"TAKEN"}'
```

**201 Created** — `IntakeDto`

```json
{
  "id": "aa11bb22-cc33-4d44-8e55-ff6677889900",
  "medicationId": "e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b",
  "medicationName": "Metformin",
  "scheduledAt": "2026-12-05T08:00:00Z",
  "takenAt": "2026-12-05T08:05:00Z",
  "status": "TAKEN",
  "createdAt": "2026-12-05T08:05:01Z"
}
```

#### `GET /medications/{id}/intakes?from=&to=` 🔒

`from`/`to` accept `yyyy-MM-dd` (start/end of day UTC) or ISO date-time; default = last 30 days. Sorted by
`scheduledAt` descending. **200** `IntakeDto[]`; `400` (`'from' must be before 'to'`, invalid format), `404`.

#### `GET /medications/adherence?days=30` 🔒

`days` 1–365 (default 30). Adherence = `TAKEN / (TAKEN + MISSED + SKIPPED) × 100`, one decimal; days with no logged
doses have `rate: null`.

```bash
curl -s "$API/medications/adherence?days=7" -H "Authorization: Bearer $TOKEN"
```

```json
{
  "adherenceRate": 85.7,
  "taken": 12,
  "missed": 1,
  "skipped": 1,
  "daily": [
    { "date": "2026-11-29", "rate": 100.0 },
    { "date": "2026-11-30", "rate": 50.0 },
    { "date": "2026-12-01", "rate": null }
  ]
}
```

Errors: `400 Validation Failed` (`days` outside 1–365).

---

### 6.8 Health Metrics — `/api/v1/health-metrics`

`HealthMetricDto`: `{id, metricType, value, secondaryValue, unit, recordedAt, notes, createdAt}`.

#### `GET /health-metrics?type=&from=&to=` 🔒

All params optional; default window = last 30 days; newest first.

```bash
curl -s "$API/health-metrics?type=HEART_RATE&from=2026-11-01&to=2026-12-05" -H "Authorization: Bearer $TOKEN"
```

#### `POST /health-metrics` 🔒

| Field | Type | Rules |
|---|---|---|
| `metricType` | enum | required (see §8) |
| `value` | number | required, ≥ 0, ≤ 1 000 000 (systolic for BP) |
| `secondaryValue` | number | ≥ 0, ≤ 1 000; **required for `BLOOD_PRESSURE`** (diastolic) |
| `unit` | string | ≤ 20; defaults per type (bpm, mmHg, mg/dL, kg, hours, steps, %, °C) |
| `recordedAt` | instant | past or present; default now |
| `notes` | string | ≤ 1000 |

```bash
curl -s -X POST $API/health-metrics -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"metricType":"BLOOD_PRESSURE","value":128,"secondaryValue":82,"recordedAt":"2026-12-05T07:30:00Z","notes":"morning"}'
```

**201 Created**

```json
{
  "id": "0e7c5d4b-3a2f-4e1d-9c8b-7a6f5e4d3c2b",
  "metricType": "BLOOD_PRESSURE",
  "value": 128.0,
  "secondaryValue": 82.0,
  "unit": "mmHg",
  "recordedAt": "2026-12-05T07:30:00Z",
  "notes": "morning",
  "createdAt": "2026-12-05T14:12:00Z"
}
```

Errors: `400` (`Blood pressure requires secondaryValue (diastolic)`, validation).

---

### 6.9 Analytics — `/api/v1/analytics`

#### `GET /analytics/trends?type=&days=30` 🔒

`type` **required**; `days` 1–365 (default 30). Readings are averaged per UTC day. Trend compares the mean of the first
half vs. the second half: > +3 % ⇒ `UP`, < −3 % ⇒ `DOWN`, else `STABLE`.

```bash
curl -s "$API/analytics/trends?type=BLOOD_GLUCOSE&days=14" -H "Authorization: Bearer $TOKEN"
```

```json
{
  "metricType": "BLOOD_GLUCOSE",
  "unit": "mg/dL",
  "points": [
    { "date": "2026-11-22", "value": 112.0, "secondaryValue": null },
    { "date": "2026-11-23", "value": 118.5, "secondaryValue": null }
  ],
  "average": 115.25,
  "min": 112.0,
  "max": 118.5,
  "trend": "UP"
}
```

With no data: `points: []`, `average/min/max: null`, `trend: "STABLE"`.

#### `GET /analytics/overview` 🔒

Latest value, 7-day average and clinical status per metric type; 30-day adherence; non-cancelled appointments per
month for the last 6 months.

```json
{
  "metrics": [
    { "metricType": "HEART_RATE", "latest": 72.0, "average7d": 74.3, "unit": "bpm", "status": "NORMAL" },
    { "metricType": "BLOOD_PRESSURE", "latest": 142.0, "average7d": 134.1, "unit": "mmHg", "status": "WARNING" }
  ],
  "adherenceRate": 86.7,
  "appointmentsByMonth": [
    { "month": "2026-07", "count": 0 },
    { "month": "2026-12", "count": 2 }
  ]
}
```

Status thresholds (`MetricType` enum: normal band / warning band, otherwise CRITICAL):

| Metric | Unit | NORMAL | WARNING |
|---|---|---|---|
| HEART_RATE | bpm | 60–100 | 45–120 |
| BLOOD_PRESSURE (systolic) | mmHg | 90–129 | 80–159 |
| BLOOD_PRESSURE (diastolic) | mmHg | 60–84 | 50–99 |
| BLOOD_GLUCOSE | mg/dL | 70–140 | 54–200 |
| SLEEP_HOURS | hours | 7–9 | 5–11 |
| STEPS | steps | ≥ 5000 | ≥ 2000 |
| SPO2 | % | 95–100 | 90–100 |
| TEMPERATURE | °C | 36.1–37.5 | 35.0–38.9 |
| WEIGHT | kg | any | — |

Blood pressure status = worse of systolic and diastolic.

---

### 6.10 AI Chat — `/api/v1/chat/sessions`

`ChatSessionDto`: `{id, title, createdAt, updatedAt}`.
`ChatMessageDto`: `{id, role: USER|ASSISTANT, content, agent, sources[{documentId,title,page,snippet,score}], createdAt}`.

#### `POST /chat/sessions` 🔒

Body optional: `{"title": "..."}` (≤ 200). Default title `New conversation`, auto-replaced by the first message
(≤ 60 chars).

```bash
curl -s -X POST $API/chat/sessions -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}'
```

**201 Created**

```json
{ "id": "5a4b3c2d-1e0f-4a9b-8c7d-6e5f4a3b2c1d", "title": "New conversation",
  "createdAt": "2026-12-05T14:15:00Z", "updatedAt": "2026-12-05T14:15:00Z" }
```

#### `GET /chat/sessions` 🔒

**200** `ChatSessionDto[]`, most recently updated first.

#### `DELETE /chat/sessions/{id}` 🔒

**204**; deletes the session and its messages. **404** if not owned.

#### `GET /chat/sessions/{id}/messages` 🔒

**200** `ChatMessageDto[]` oldest first; **404**.

#### `POST /chat/sessions/{id}/messages` 🔒

| Field | Type | Rules |
|---|---|---|
| `content` | string | required, not blank, ≤ 4000 |

The user message is stored, the last 20 messages are sent as history to the AI service, and the assistant reply is
stored and returned.

```bash
curl -s -X POST $API/chat/sessions/$SESSION_ID/messages -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"content":"What does my hemoglobin result mean?"}'
```

**200 OK** (assistant message)

```json
{
  "id": "77aa88bb-99cc-4ddd-8eee-ff0011223344",
  "role": "ASSISTANT",
  "content": "Your report shows hemoglobin of 11.2 g/dL, slightly below the reference range 13.5 - 17.5 [1]. ...\n\n_This information is for educational purposes only and is not a substitute for professional medical advice, diagnosis or treatment. Always consult a qualified healthcare provider._",
  "agent": "report_agent",
  "sources": [
    {
      "documentId": "6f8e3d2c-4b1a-4f0e-8d7c-1a2b3c4d5e6f",
      "title": "Complete Blood Count",
      "page": 1,
      "snippet": "Hemoglobin: 11.2 g/dL (13.5 - 17.5) LOW",
      "score": 0.83
    }
  ],
  "createdAt": "2026-12-05T14:16:02Z"
}
```

Possible `agent` values: `symptom_agent`, `report_agent`, `medication_agent`, `appointment_agent`,
`health_coach_agent`, `safety_guard` (emergency detected), `fallback` (AI service unavailable — the reply is still
**200**, never an error).

Errors: `400` (blank/too long), `404` (session not owned).

---

### 6.11 Admin — `/api/v1/admin`

#### `GET /admin/audit-logs?userId=&action=&page=0&size=20` 🛡️

| Param | Type | Notes |
|---|---|---|
| `userId` | uuid | optional |
| `action` | string | optional, case-insensitive (upper-cased), e.g. `LOGIN_FAILED` |
| `page` | int | default 0 |
| `size` | int | default 20, max 100 |

```bash
ADMIN_TOKEN=$(curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"admin@healthai.com","password":"Password@123"}' | jq -r .accessToken)
curl -s "$API/admin/audit-logs?action=login_success&size=2" -H "Authorization: Bearer $ADMIN_TOKEN"
```

**200 OK**

```json
{
  "content": [
    {
      "id": "f0e1d2c3-b4a5-4968-8776-655443322110",
      "userId": "a0000000-0000-0000-0000-000000000002",
      "action": "LOGIN_SUCCESS",
      "entityType": "user",
      "entityId": "a0000000-0000-0000-0000-000000000002",
      "details": null,
      "ipAddress": "172.18.0.1",
      "userAgent": "curl/8.5.0",
      "createdAt": "2026-12-05T13:57:03Z"
    }
  ],
  "page": 0,
  "size": 2,
  "totalElements": 14,
  "totalPages": 7
}
```

Errors: `401`, `403 Forbidden` for non-admins. `ipAddress` uses the first `X-Forwarded-For` value when present.

Audit actions: `USER_REGISTERED, LOGIN_SUCCESS, LOGIN_FAILED, TOKEN_REFRESHED, TOKEN_REUSE_DETECTED, LOGOUT,
PROFILE_UPDATED, REPORT_UPLOADED, REPORT_DELETED, REPORT_ANALYZED, APPOINTMENT_BOOKED, APPOINTMENT_CANCELLED,
APPOINTMENT_RESCHEDULED, MEDICATION_CREATED, MEDICATION_UPDATED, MEDICATION_DELETED`.

---

### 6.12 Operational endpoints

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/actuator/health` | 🔓 | `{"status":"UP"}` (details hidden) |
| GET | `/actuator/health/liveness`, `/actuator/health/readiness` | 🔓 | K8s probes |
| GET | `/actuator/prometheus` | 🔓 | Prometheus metrics (restrict at network level; NetworkPolicy allows `monitoring` namespace) |
| GET | `/actuator/info`, `/actuator/metrics` | 🔒 | exposed but require a token |
| GET | `/v3/api-docs` | 🔓 | OpenAPI 3 JSON |
| GET | `/swagger-ui.html` | 🔓 | Swagger UI |

---

## 7. Python AI API Reference

**Base:** `http://localhost:8000` (compose service `backend-ai:8000`). All endpoints except `/health` require one of:

| Credential | Headers | Principal |
|---|---|---|
| Internal key (used by Java) | `X-Internal-Api-Key: <INTERNAL_API_KEY>` and optional `X-User-Id: <uuid>` | `auth_type=internal`, `user_id = X-User-Id` |
| User JWT | `Authorization: Bearer <access token>` signed with `JWT_SECRET` | `auth_type=jwt`, `user_id = sub`, `role` |

`ensure_user_scope`: if the principal has a `user_id` and is not ADMIN, it must equal the `user_id` in the request,
otherwise **403**. An invalid internal key is rejected even if a valid JWT is present.

```bash
export AIH='X-Internal-Api-Key: dev-internal-key'
export UID=a0000000-0000-0000-0000-000000000002
```

### 7.1 `GET /health` 🔓

```bash
curl -s $AI/health
```

```json
{ "status": "ok", "provider": "mock", "index_documents": 3 }
```

### 7.2 `POST /ai/v1/chat`

| Field | Type | Rules |
|---|---|---|
| `user_id` | string | 1–128 |
| `session_id` | string | 1–128 |
| `message` | string | 1–4000 |
| `history` | `[{role, content}]` | ≤ 100; role `user`/`assistant`/`system` (also `USER`, `ai`, `human`) |

```bash
curl -s -X POST $AI/ai/v1/chat -H "$AIH" -H "X-User-Id: $UID" -H 'Content-Type: application/json' -d '{
  "user_id": "'$UID'", "session_id": "s-1",
  "message": "Can I take ibuprofen with warfarin?",
  "history": [{"role": "user", "content": "Hi"}, {"role": "assistant", "content": "Hello! How can I help?"}]
}'
```

**200 OK**

```json
{
  "reply": "Combining warfarin and ibuprofen is a MAJOR interaction: NSAIDs increase bleeding risk and can raise INR with warfarin. ...\n\n_This information is for educational purposes only and is not a substitute for professional medical advice, diagnosis or treatment. Always consult a qualified healthcare provider._",
  "agent": "medication_agent",
  "intent": "medication",
  "sources": [],
  "disclaimer": "This information is for educational purposes only and is not a substitute for professional medical advice, diagnosis or treatment. Always consult a qualified healthcare provider."
}
```

Emergency example — `"message": "I have crushing chest pain"` returns `agent: "safety_guard"`,
`intent: "emergency"` and an urgent-care message listing the detected warning signs; no LLM call is made.

Conversation memory: the graph checkpointer keys threads by `"<user_id>:<session_id>"`. `history` is used only to
seed a thread the process (uvicorn worker / pod) has not seen before — which is what lets any worker or replica
continue a conversation without sticky sessions.

Errors: `401`, `403`, `422`.

### 7.3 `POST /ai/v1/documents/ingest` (multipart)

| Form field | Type | Rules |
|---|---|---|
| `file` | file | PDF / text (images accepted only if text is extractable); ≤ `MAX_UPLOAD_MB` |
| `user_id` | string | 1–128 |
| `document_id` | string | 1–128 (Java sends the report UUID) |
| `title` | string | ≤ 255, optional (defaults to filename) |

```bash
curl -s -X POST $AI/ai/v1/documents/ingest -H "$AIH" -H "X-User-Id: $UID" \
  -F "file=@backend-ai/sample_data/sample_lab_report.txt;type=text/plain" \
  -F "user_id=$UID" -F "document_id=doc-001" -F "title=Sample Lab Report"
```

**200 OK**

```json
{ "document_id": "doc-001", "chunks": 3, "pages": 1, "status": "INDEXED" }
```

Re-ingesting the same `document_id` replaces the previous chunks.

| Error | Cause |
|---|---|
| 415 | `Unsupported file type: …`, `Binary file is not supported` |
| 422 | `Uploaded file is empty`, `No extractable text found (scanned PDFs need OCR)`, `Could not read PDF: …`, `Document produced no text chunks`, `File exceeds 10 MB limit` |
| 502 | `Failed to embed and index the document` |

### 7.4 `DELETE /ai/v1/documents/{document_id}?user_id=`

Idempotent — returns **204** even if the document was never indexed.

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X DELETE "$AI/ai/v1/documents/doc-001?user_id=$UID" -H "$AIH" -H "X-User-Id: $UID"
```

### 7.5 `POST /ai/v1/documents/{document_id}/analyze`

```bash
curl -s -X POST $AI/ai/v1/documents/doc-001/analyze -H "$AIH" -H "X-User-Id: $UID" \
  -H 'Content-Type: application/json' -d '{"user_id":"'$UID'"}'
```

**200 OK**

```json
{
  "summary": "Lab report with 2 values outside the reference range.",
  "findings": ["Hemoglobin is low", "LDL cholesterol is high"],
  "abnormal_values": [
    { "name": "Hemoglobin", "value": "11.2 g/dL", "reference_range": "13.5 - 17.5", "severity": "MEDIUM" },
    { "name": "LDL Cholesterol", "value": "165 mg/dL", "reference_range": "0 - 100", "severity": "HIGH" }
  ],
  "recommendations": ["Discuss these results with your doctor."],
  "risk_level": "MEDIUM"
}
```

The analyzer asks the LLM for strict JSON; on failure it uses `heuristic_analysis` (parses lines like
`Hemoglobin: 11.2 g/dL (13.5 - 17.5)`; deviation ≥ 25 % ⇒ HIGH, ≥ 10 % ⇒ MEDIUM, else LOW). Severity words such as
`MODERATE`, `SEVERE`, `CRITICAL` are normalised to `LOW|MEDIUM|HIGH`.

Errors: `404 Document … is not indexed for this user`, `401`, `403`, `422`.

### 7.6 `POST /ai/v1/rag/query`

| Field | Type | Rules |
|---|---|---|
| `user_id` | string | 1–128 |
| `question` | string | 1–2000 |
| `top_k` | int \| null | 1–20, default `RAG_TOP_K` (4) |

```bash
curl -s -X POST $AI/ai/v1/rag/query -H "$AIH" -H "X-User-Id: $UID" -H 'Content-Type: application/json' \
  -d '{"user_id":"'$UID'","question":"What was my LDL cholesterol?","top_k":3}'
```

```json
{
  "answer": "Your LDL cholesterol was 165 mg/dL, above the reference range of 0 - 100 [1].",
  "sources": [
    { "document_id": "doc-001", "title": "Sample Lab Report", "page": 1,
      "snippet": "LDL Cholesterol: 165 mg/dL (0 - 100) HIGH", "score": 0.79 }
  ]
}
```

Errors: `401`, `403`, `422`, `502 The AI model failed to generate an answer`.

> This endpoint is not called by the Java API today; it is useful for testing RAG directly.

### 7.7 `POST /ai/v1/agents/{agent}/invoke`

`agent` ∈ `symptom | report | medication | appointment | health_coach` (anything else → 422). Bypasses the router but
**not** the safety guard; the disclaimer is appended.

| Field | Type | Rules |
|---|---|---|
| `user_id` | string | 1–128 |
| `message` | string | 1–4000 |
| `context` | object | optional, agent-specific (e.g. `weight_kg`/`height_cm`, `document_id`, `top_k`, `reason`, `preferred_date`) |

```bash
curl -s -X POST $AI/ai/v1/agents/symptom/invoke -H "$AIH" -H "X-User-Id: $UID" -H 'Content-Type: application/json' \
  -d '{"user_id":"'$UID'","message":"I have had a sore throat and mild fever for two days","context":{}}'
```

```json
{
  "agent": "symptom",
  "reply": "Based on what you describe ... \n\n_This information is for educational purposes only ..._",
  "data": {
    "triage": { "urgency": "ROUTINE", "...": "..." },
    "specialty": { "specialty": "General Medicine", "reason": "..." }
  }
}
```

`data` by agent:

| Agent | `data` keys |
|---|---|
| `symptom` | `triage` (EMERGENCY/URGENT/ROUTINE/SELF_CARE), `specialty` |
| `report` | `sources_found`, `abnormal_values` (when analysed), `sources` (added by the route if present) |
| `medication` | `check_drug_interactions` result: `medications`, `interactions` (with severity), `has_major` |
| `appointment` | `action` (e.g. book/reschedule), `specialty`, `suggested_slots` (placeholder tool) |
| `health_coach` | tips; `bmi` (`bmi`, `category`, `weight_kg`, `height_cm`) when weight/height are supplied |
| any (emergency) | `emergency: true`, `red_flags: [...]` |

---

## 8. Enumerations

| Enum | Values |
|---|---|
| `Role` | `PATIENT`, `DOCTOR`, `ADMIN` |
| `ReportType` | `LAB`, `IMAGING`, `PRESCRIPTION`, `DISCHARGE`, `OTHER` |
| `ReportStatus` | `UPLOADED`, `PROCESSING`, `INDEXED`, `FAILED` |
| `RiskLevel` | `LOW`, `MEDIUM`, `HIGH` |
| `AppointmentStatus` | `SCHEDULED`, `COMPLETED`, `CANCELLED`, `NO_SHOW` |
| `AppointmentType` | `IN_PERSON`, `VIDEO` |
| `MedicationFrequency` | `ONCE_DAILY`, `TWICE_DAILY`, `THRICE_DAILY`, `WEEKLY`, `AS_NEEDED` |
| `IntakeStatus` | `TAKEN`, `MISSED`, `SKIPPED` |
| `MetricType` | `HEART_RATE`, `BLOOD_PRESSURE`, `BLOOD_GLUCOSE`, `WEIGHT`, `SLEEP_HOURS`, `STEPS`, `SPO2`, `TEMPERATURE` |
| `MetricStatus` | `NORMAL`, `WARNING`, `CRITICAL` |
| `Trend` | `UP`, `DOWN`, `STABLE` |
| `ChatRole` | `USER`, `ASSISTANT` |
| AI `AgentKey` | `symptom`, `report`, `medication`, `appointment`, `health_coach` |

---

## 9. Sequence Diagrams for Key APIs

### 9.1 Register → call protected API

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant A as AuthController
    participant U as UserController
    C->>A: POST /api/v1/auth/register
    A-->>C: 201 {accessToken, refreshToken, user}
    C->>F: GET /api/v1/users/me (Bearer accessToken)
    F->>F: parseAccessToken - signature, iss, exp, type=access
    F->>U: SecurityContext = UserPrincipal(id, email, role)
    U-->>C: 200 UserDto
    C->>F: GET /api/v1/admin/audit-logs
    F-->>C: 403 ProblemDetail Forbidden (role PATIENT)
```

### 9.2 Report upload + polling + analyze (client view)

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant J as Java API
    participant P as Python AI
    C->>J: POST /reports (multipart)
    J-->>C: 201 {status: UPLOADED}
    J->>P: (async) POST /ai/v1/documents/ingest
    loop every 2-3 s until INDEXED or FAILED
        C->>J: GET /reports/{id}
        J-->>C: {status: PROCESSING}
    end
    P-->>J: {status: INDEXED}
    C->>J: GET /reports/{id}
    J-->>C: {status: INDEXED}
    C->>J: POST /reports/{id}/analyze
    J->>P: POST /ai/v1/documents/{id}/analyze
    P-->>J: analysis (snake_case)
    J-->>C: 200 ReportAnalysisDto (camelCase)
```

### 9.3 Chat message

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant J as ChatServiceImpl
    participant DB as PostgreSQL
    participant P as /ai/v1/chat
    C->>J: POST /chat/sessions/{id}/messages {content}
    J->>DB: save USER message, read last 20
    J->>P: {user_id, session_id, message, history}
    alt AI OK
        P-->>J: {reply, agent, intent, sources, disclaimer}
    else AI down / timeout
        J->>J: fallback reply, agent = fallback
    end
    J->>DB: save ASSISTANT message (sources JSONB)
    J-->>C: 200 ChatMessageDto
```

### 9.4 Booking with conflict

```mermaid
sequenceDiagram
    autonumber
    participant A as Patient A
    participant B as Patient B
    participant J as AppointmentServiceImpl
    participant DB as PostgreSQL
    A->>J: POST /appointments 10:00
    B->>J: POST /appointments 10:00
    J->>DB: A - conflict check passes, INSERT
    J->>DB: B - conflict check passes (A not committed yet), INSERT
    DB-->>J: B - unique violation uk_appointments_doctor_slot_active
    J-->>A: 201 Created
    J-->>B: 409 This time slot is already booked
```

### 9.5 Token refresh with reuse detection

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant X as Attacker
    participant J as AuthServiceImpl
    participant DB as refresh_tokens
    C->>J: POST /auth/refresh (R1)
    J->>DB: R1 revoked, insert R2
    J-->>C: 200 (A2, R2)
    X->>J: POST /auth/refresh (stolen R1)
    J->>DB: R1 is revoked - revoke ALL tokens of user
    J-->>X: 401 Refresh token has been revoked
    C->>J: POST /auth/refresh (R2)
    J-->>C: 401 (R2 was revoked too) - user must log in again
```

---

## 10. Swagger / OpenAPI Usage

### Java

| URL | Content |
|---|---|
| `http://localhost:8080/swagger-ui.html` | Swagger UI (operations sorted by method, tags alphabetically) |
| `http://localhost:8080/v3/api-docs` | OpenAPI 3 JSON (title "HealthAI Platform API", version v1) |

Steps:

1. Open Swagger UI → **Authentication → POST /api/v1/auth/login** → *Try it out* with the demo credentials.
2. Copy `accessToken` → click **Authorize** (scheme `bearerAuth`, HTTP bearer JWT) → paste the token (without the
   `Bearer ` prefix).
3. Call any secured endpoint. Auth endpoints are annotated with `@SecurityRequirements` (no lock icon).

Generate a client:

```bash
curl -s http://localhost:8080/v3/api-docs -o openapi.json
npx @openapitools/openapi-generator-cli generate -i openapi.json -g typescript-axios -o ./generated-client
```

### Python (FastAPI)

| URL | Content |
|---|---|
| `http://localhost:8000/docs` | Swagger UI ("HealthAI Platform - AI Service") |
| `http://localhost:8000/redoc` | ReDoc |
| `http://localhost:8000/openapi.json` | OpenAPI JSON |

FastAPI's UI does not have an "Authorize" scheme for the custom header; add `X-Internal-Api-Key` via the
`x-internal-api-key` header parameter shown on each operation.

---

## 11. Postman Tips

1. **Environment variables**: `baseUrl = http://localhost:8080/api/v1`, `aiUrl = http://localhost:8000`,
   `internalKey = dev-internal-key`, `accessToken`, `refreshToken`.
2. **Import OpenAPI**: *Import → Link →* `http://localhost:8080/v3/api-docs` creates a collection with every endpoint.
3. **Auto-capture tokens** — Tests tab of the Login request:

   ```javascript
   const body = pm.response.json();
   pm.environment.set("accessToken", body.accessToken);
   pm.environment.set("refreshToken", body.refreshToken);
   pm.environment.set("userId", body.user.id);
   ```

4. **Collection-level auth**: *Authorization → Bearer Token →* `{{accessToken}}`; set Login/Register/Refresh to
   *No Auth*.
5. **Auto refresh** — collection pre-request script:

   ```javascript
   const exp = pm.environment.get("accessTokenExp");
   if (!exp || Date.now() > Number(exp) - 30000) {
     pm.sendRequest({
       url: pm.environment.get("baseUrl") + "/auth/refresh",
       method: "POST",
       header: { "Content-Type": "application/json" },
       body: { mode: "raw", raw: JSON.stringify({ refreshToken: pm.environment.get("refreshToken") }) }
     }, (err, res) => {
       if (!err && res.code === 200) {
         const b = res.json();
         pm.environment.set("accessToken", b.accessToken);
         pm.environment.set("refreshToken", b.refreshToken);
         pm.environment.set("accessTokenExp", Date.now() + b.expiresIn * 1000);
       }
     });
   }
   ```

   (Remember: refresh tokens rotate — always store the new one.)
6. **Multipart upload**: Body → *form-data*; key `file` type *File*; add `title`, `reportType`, `reportDate` as text.
7. **AI service requests**: add headers `X-Internal-Api-Key: {{internalKey}}` and `X-User-Id: {{userId}}`.
8. **Assertions**: `pm.expect(pm.response.headers.get("Content-Type")).to.include("application/problem+json")` for
   error tests.
9. **Runner / Newman**: `newman run healthai.postman_collection.json -e local.postman_environment.json` in CI.

---

## 12. Endpoint Summary Tables

### 12.1 Java (`/api/v1`)

| # | Method | Path | Auth | Success | Controller |
|---|---|---|---|---|---|
| 1 | POST | `/auth/register` | 🔓 | 201 AuthResponse | AuthController |
| 2 | POST | `/auth/login` | 🔓 | 200 AuthResponse | AuthController |
| 3 | POST | `/auth/refresh` | 🔓 | 200 AuthResponse | AuthController |
| 4 | POST | `/auth/logout` | 🔓 | 204 | AuthController |
| 5 | GET | `/users/me` | 🔒 | 200 UserDto | UserController |
| 6 | PUT | `/users/me` | 🔒 | 200 UserDto | UserController |
| 7 | GET | `/dashboard/summary` | 🔒 | 200 DashboardSummaryDto | DashboardController |
| 8 | POST | `/reports` | 🔒 | 201 MedicalReportDto | ReportController |
| 9 | GET | `/reports` | 🔒 | 200 MedicalReportDto[] | ReportController |
| 10 | GET | `/reports/{id}` | 🔒 | 200 MedicalReportDto | ReportController |
| 11 | DELETE | `/reports/{id}` | 🔒 | 204 | ReportController |
| 12 | POST | `/reports/{id}/analyze` | 🔒 | 200 ReportAnalysisDto | ReportController |
| 13 | GET | `/reports/{id}/analysis` | 🔒 | 200 ReportAnalysisDto | ReportController |
| 14 | GET | `/doctors` | 🔒 | 200 DoctorDto[] | DoctorController |
| 15 | GET | `/doctors/{id}` | 🔒 | 200 DoctorDto | DoctorController |
| 16 | GET | `/doctors/{id}/slots` | 🔒 | 200 SlotDto[] | DoctorController |
| 17 | GET | `/appointments` | 🔒 | 200 AppointmentDto[] | AppointmentController |
| 18 | POST | `/appointments` | 🔒 | 201 AppointmentDto | AppointmentController |
| 19 | PATCH | `/appointments/{id}/cancel` | 🔒 | 200 AppointmentDto | AppointmentController |
| 20 | PATCH | `/appointments/{id}/reschedule` | 🔒 | 200 AppointmentDto | AppointmentController |
| 21 | GET | `/medications` | 🔒 | 200 MedicationDto[] | MedicationController |
| 22 | POST | `/medications` | 🔒 | 201 MedicationDto | MedicationController |
| 23 | PUT | `/medications/{id}` | 🔒 | 200 MedicationDto | MedicationController |
| 24 | DELETE | `/medications/{id}` | 🔒 | 204 | MedicationController |
| 25 | POST | `/medications/{id}/intakes` | 🔒 | 201 IntakeDto | MedicationController |
| 26 | GET | `/medications/{id}/intakes` | 🔒 | 200 IntakeDto[] | MedicationController |
| 27 | GET | `/medications/adherence` | 🔒 | 200 AdherenceDto | MedicationController |
| 28 | GET | `/health-metrics` | 🔒 | 200 HealthMetricDto[] | HealthMetricController |
| 29 | POST | `/health-metrics` | 🔒 | 201 HealthMetricDto | HealthMetricController |
| 30 | GET | `/analytics/trends` | 🔒 | 200 TrendDto | AnalyticsController |
| 31 | GET | `/analytics/overview` | 🔒 | 200 AnalyticsOverviewDto | AnalyticsController |
| 32 | POST | `/chat/sessions` | 🔒 | 201 ChatSessionDto | ChatController |
| 33 | GET | `/chat/sessions` | 🔒 | 200 ChatSessionDto[] | ChatController |
| 34 | DELETE | `/chat/sessions/{id}` | 🔒 | 204 | ChatController |
| 35 | GET | `/chat/sessions/{id}/messages` | 🔒 | 200 ChatMessageDto[] | ChatController |
| 36 | POST | `/chat/sessions/{id}/messages` | 🔒 | 200 ChatMessageDto | ChatController |
| 37 | GET | `/admin/audit-logs` | 🛡️ | 200 PageResponse&lt;AuditLogDto&gt; | AdminController |

### 12.2 Python

| # | Method | Path | Auth | Success | Router |
|---|---|---|---|---|---|
| 1 | GET | `/health` | 🔓 | 200 HealthResponse | health.py |
| 2 | POST | `/ai/v1/chat` | key/JWT | 200 ChatResponse | chat.py |
| 3 | POST | `/ai/v1/documents/ingest` | key/JWT | 200 IngestResponse | documents.py |
| 4 | DELETE | `/ai/v1/documents/{document_id}` | key/JWT | 204 | documents.py |
| 5 | POST | `/ai/v1/documents/{document_id}/analyze` | key/JWT | 200 ReportAnalysis | documents.py |
| 6 | POST | `/ai/v1/rag/query` | key/JWT | 200 RAGQueryResponse | rag.py |
| 7 | POST | `/ai/v1/agents/{agent}/invoke` | key/JWT | 200 AgentInvokeResponse | agents.py |

### 12.3 Java → Python call mapping

| Java caller | Python endpoint | Failure handling in Java |
|---|---|---|
| `AiServiceClient.chat` | `POST /ai/v1/chat` | fallback reply (never throws) |
| `AiServiceClient.ingestDocument` | `POST /ai/v1/documents/ingest` | `Optional.empty()` → report `FAILED` |
| `AiServiceClient.deleteDocument` | `DELETE /ai/v1/documents/{id}?user_id=` | logged only |
| `AiServiceClient.analyzeDocument` | `POST /ai/v1/documents/{id}/analyze` | 503 `AiServiceUnavailableException` |

Timeouts: connect `AI_CONNECT_TIMEOUT` (5 s), read `AI_READ_TIMEOUT` (60 s); HTTP/1.1 forced (uvicorn has no h2c).

---

## 13. Study Notes

* **Resource-oriented design** — nouns in paths (`/reports/{id}`), verbs as HTTP methods; *actions* that do not fit
  CRUD are sub-resources (`/reports/{id}/analyze`, `/appointments/{id}/cancel` with `PATCH`).
* **Status codes carry meaning** — 201 for creation, 204 for deletes without body, 409 for state conflicts, 503 for
  dependency outages; the chat endpoint deliberately returns 200 with a fallback reply to keep the conversation
  usable.
* **RFC 7807** gives clients a stable `type` URI to branch on and a human `detail`; validation maps fields to messages.
* **404 vs 403** — for owner-scoped resources, 404 hides existence; 403 is used for role violations.
* **DTO records** — immutable, validated, never leak entity internals; separate wire DTOs for internal APIs with a
  different naming strategy.
* **Idempotency** — `DELETE` and logout are idempotent; `POST /appointments` is not (a retried request may 409) —
  consider an `Idempotency-Key` header for payment-like operations.
* **Time handling** — store and return UTC instants; slot generation uses the clinic time zone; inputs without offset
  are interpreted as UTC.
* **Contract testing** — `AiServiceClientTest` in Java and API tests in `backend-ai/tests` keep both sides honest.

---

## 14. Interview Questions (with Answers)

**Q1. Why does `POST /reports/{id}/analyze` use POST and not GET?**
A. It has side effects (may re-ingest, calls an LLM, persists/overwrites an analysis, writes an audit record) and is not
safe/idempotent in the HTTP sense. `GET /reports/{id}/analysis` is the safe read.

**Q2. Why return 404 instead of 403 when a patient requests another patient's report?**
A. 403 confirms the resource exists, enabling ID enumeration. 404 reveals nothing. Ownership is enforced in the query
(`findByIdAndUserId`).

**Q3. How do you version this API?**
A. URI versioning (`/api/v1`, `/ai/v1`). Additive changes (new optional fields) are backward compatible since the AI
schemas ignore unknown fields (`extra="ignore"`). Breaking changes would go to `/v2` while `/v1` is supported in
parallel.

**Q4. Why is pagination only on audit logs?**
A. It is the only unbounded, admin-wide collection. Patient collections are owner-scoped and small or time-bounded by
default windows. As data grows, reports/messages could adopt the same `PageResponse` envelope or cursor pagination.

**Q5. Cursor vs. offset pagination?**
A. Offset (`page/size`) is simple and supports jumping to pages but becomes slow and inconsistent with inserts.
Cursor (keyset on `created_at, id`) is stable and efficient for infinite scroll; it fits audit logs and chat history.

**Q6. How does the SPA handle an expired access token during several parallel requests?**
A. The axios response interceptor sets `isRefreshing`, queues the other 401 requests in `pendingQueue`, performs a
single refresh with a bare client (to avoid recursion), then replays queued requests with the new token or rejects
them all and logs out.

**Q7. How is the camelCase/snake_case mismatch handled?**
A. Java client records in `client/dto` use `@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)`; service
code maps them to camelCase public DTOs (e.g. `AiAbnormalValue.referenceRange` → `AbnormalValueDto.referenceRange`).

**Q8. What would you change to support streaming chat responses?**
A. Add `GET/POST .../messages:stream` returning `text/event-stream`, stream from FastAPI using LangGraph
`astream_events`, proxy through Spring with `SseEmitter`/WebFlux, disable nginx buffering for that location, and save
the final message at the end.

**Q9. How would you protect the API from abuse?**
A. Rate limiting per IP/user (e.g. Bucket4j in Spring, AWS WAF rate rules on ALB), login throttling/lockout using the
`LOGIN_FAILED` audit stream, request size limits (already in place), and CAPTCHA on register.

**Q10. What does `expiresIn` represent and why include it?**
A. The access token lifetime in seconds (900 by default) so clients can refresh proactively without decoding the JWT.

**Q11. Why does the AI service accept both an internal key and a JWT?**
A. The internal key is for trusted service-to-service calls from Java; JWT support allows direct, user-scoped calls
(e.g. tools, future clients) with `ensure_user_scope` enforcement.

**Q12. How would you make `POST /appointments` idempotent?**
A. Accept an `Idempotency-Key` header, store `(key, user, response hash)` with a TTL, and return the stored response
for duplicates; the DB unique index already prevents duplicate bookings for the same slot.

---

## 15. Practical Exercises

1. **Full happy path with curl**: register a new user, upload `backend-ai/sample_data/sample_lab_report.txt`… then
   notice it is rejected by Java (`text/plain` is not allowed). Convert it to PDF and retry; poll until `INDEXED`,
   analyze, and ask the chat "What was my hemoglobin?" — verify `sources` reference your report.
2. **Error catalogue**: trigger each status code of §4.2 at least once (hint: 413 needs an 11 MB file; 503 needs the AI
   container stopped).
3. **Swagger client**: generate a TypeScript client from `/v3/api-docs` and compare with `frontend/src/api/*`.
4. **Postman collection**: build a collection with token auto-capture and auto-refresh; export and run it with Newman.
5. **Direct AI testing**: using only `curl` against port 8000, ingest a text document for two different `user_id`s and
   show that RAG answers never cite the other user's document. Then try sending `X-User-Id` = user A with
   `user_id` = user B in the body and confirm 403.
6. **Add an endpoint**: implement `GET /api/v1/reports?status=FAILED` filtering (controller param → service →
   repository) and document it here, including an example and errors.
7. **Pagination upgrade**: change `GET /chat/sessions/{id}/messages` to keyset pagination (`before` cursor) and update
   the frontend chat to load older messages on scroll.
8. **Contract test**: write a test that serialises `AiChatRequest` and asserts snake_case keys (`user_id`,
   `session_id`), mirroring the Python `ChatRequest` schema.
