# 01 — System Design: HealthAI Platform

> **Audience:** engineers, architects and interview candidates who want to understand *why* the HealthAI Platform
> is built the way it is, not only *what* it contains.
> Everything in this document is derived from the code in this repository (`frontend/`, `backend-java/`,
> `backend-ai/`, `deploy/`, `.github/workflows/`). Where something is a *recommendation* rather than an existing
> feature it is explicitly marked **(future)**.

---

## Table of Contents

1. [Problem Statement & Goals](#1-problem-statement--goals)
2. [Functional Scope](#2-functional-scope)
3. [Non-Functional Requirements](#3-non-functional-requirements)
4. [C4 Level 1 — System Context](#4-c4-level-1--system-context)
5. [C4 Level 2 — Containers](#5-c4-level-2--containers)
6. [Component Breakdown per Service](#6-component-breakdown-per-service)
7. [Key Request Flows (Sequence Diagrams)](#7-key-request-flows-sequence-diagrams)
8. [Data Model (ER Diagram)](#8-data-model-er-diagram)
9. [Design Patterns Used](#9-design-patterns-used)
10. [Security Architecture](#10-security-architecture)
11. [Deployment Topology on AWS](#11-deployment-topology-on-aws)
12. [Observability](#12-observability)
13. [Scalability & Failure Modes](#13-scalability--failure-modes)
14. [Trade-offs & Future Improvements](#14-trade-offs--future-improvements)
15. [Study Notes](#15-study-notes)
16. [Interview Questions (with Answers)](#16-interview-questions-with-answers)
17. [Practical Exercises](#17-practical-exercises)

---

## 1. Problem Statement & Goals

Patients accumulate health data in many places: PDF lab reports, prescriptions, appointment confirmations,
wearable readings. They rarely understand their lab values and frequently forget doses. HealthAI Platform is a
**patient-facing health companion** that:

* stores medical reports securely and explains them with AI (summary, abnormal values, risk level);
* offers a conversational **multi-agent AI assistant** grounded in the patient's *own* documents (RAG);
* books appointments with doctors in 30-minute slots;
* tracks medications, dose intake and adherence;
* records vitals (heart rate, blood pressure, glucose, SpO₂ …) and shows trends.

### 1.1 Architectural goals

| # | Goal | How it is achieved |
|---|------|--------------------|
| G1 | **Separation of concerns** between transactional business logic and AI workloads | Two backends: Spring Boot (system of record) and FastAPI (stateless-ish AI compute) |
| G2 | **Runs anywhere without cloud credentials** | `AI_PROVIDER=mock` (deterministic offline LLM + hash embeddings), `STORAGE_TYPE=local`, Docker Compose |
| G3 | **Cloud-native production path** | EKS + RDS + S3 + Bedrock + Secrets Manager, provisioned with Terraform, deployed with kustomize via GitHub Actions OIDC |
| G4 | **Privacy by design** | Every query is owner-scoped (`findByIdAndUserId`), per-user FAISS indexes, audit log, encryption at rest (KMS) and in transit (TLS 1.3 policy on ALB) |
| G5 | **Graceful degradation** | Chat falls back to a friendly reply if the AI service is down; ingestion marks reports `FAILED` and can be retried; agents fall back to deterministic facts if the LLM fails |
| G6 | **Teachability** | Clean layering, small classes, explicit patterns, extensive tests (JUnit, pytest, vitest) |

### 1.2 Out of scope (current version)

* Real EHR/FHIR integration, e-prescriptions, payments, video consultation transport.
* Doctor-facing clinical workflows beyond listing their own appointments (`GET /appointments` as DOCTOR).
* Real OCR for scanned images (the AI loader raises *"No extractable text found (scanned PDFs need OCR)"*).

---

## 2. Functional Scope

| Module | Java controller | Main capabilities |
|---|---|---|
| Authentication | `AuthController` | register (PATIENT), login, refresh-token rotation, logout |
| Profile | `UserController` | get/update current user |
| Dashboard | `DashboardController` | counts, adherence, next appointment, latest metrics, 5 recent reports |
| Medical reports | `ReportController` | multipart upload (PDF/PNG/JPG ≤ 10 MB), list/get/delete, AI analyze, get analysis |
| Doctors | `DoctorController` | directory, filter by specialty, 30-minute slots per date |
| Appointments | `AppointmentController` | list, book, cancel, reschedule |
| Medications | `MedicationController` | CRUD, intake logging (TAKEN/MISSED/SKIPPED), adherence |
| Health metrics | `HealthMetricController` | record and list vitals |
| Analytics | `AnalyticsController` | daily trend per metric, overview with NORMAL/WARNING/CRITICAL status |
| AI chat | `ChatController` | sessions, messages, assistant reply with agent + citations |
| Admin | `AdminController` | paged audit-log search (ADMIN only) |

| Python router | Endpoints |
|---|---|
| `health.py` | `GET /health` |
| `chat.py` | `POST /ai/v1/chat` |
| `documents.py` | `POST /ai/v1/documents/ingest`, `DELETE /ai/v1/documents/{id}`, `POST /ai/v1/documents/{id}/analyze` |
| `rag.py` | `POST /ai/v1/rag/query` |
| `agents.py` | `POST /ai/v1/agents/{agent}/invoke` |

See [11-api-documentation.md](11-api-documentation.md) for the full reference.

---

## 3. Non-Functional Requirements

### 3.1 Security & privacy (HIPAA-style considerations)

> HealthAI is a learning/reference project and is **not certified** for HIPAA, GDPR or any other regulation. The
> controls below are the ones you would expect when handling Protected Health Information (PHI).

| HIPAA safeguard theme | Requirement | Implementation in this repo |
|---|---|---|
| Access control (§164.312(a)) | Unique user identification, role-based access | UUID user ids, JWT with `role` claim, `ROLE_PATIENT/DOCTOR/ADMIN`, `@PreAuthorize("hasRole('ADMIN')")` on `/api/v1/admin/**` |
| Minimum necessary | Users only see their own records | Repository methods `findByIdAndUserId`, `findByUserId…`; foreign resources return **404** (no existence leak) |
| Audit controls (§164.312(b)) | Record who did what and when | `audit_logs` table, `AuditService` (REQUIRES_NEW transaction so failed logins are still recorded), `AuditAction` enum |
| Integrity (§164.312(c)) | Prevent improper alteration | DB `CHECK` constraints, Bean Validation, file magic-byte validation, partial unique index on bookings |
| Person/entity authentication (§164.312(d)) | Strong authentication | BCrypt(10), short-lived access token (15 min), rotating refresh tokens with reuse detection |
| Transmission security (§164.312(e)) | Encrypt in transit | ALB HTTPS with `ELBSecurityPolicy-TLS13-1-2-2021-06`, HSTS header, S3 bucket policy denies non-TLS, RDS `sslmode=require` in prod |
| Encryption at rest | Encrypt stored PHI | RDS `storage_encrypted` with KMS CMK, S3 SSE-KMS default encryption, Secrets Manager with KMS CMK |
| Data retention / disposal | Delete on request | `DELETE /reports/{id}` removes DB row, file and vectors; `ON DELETE CASCADE` across user-owned tables |
| AI safety | Never present AI output as diagnosis | Emergency regex guard before any LLM call, disclaimer appended to every reply, report risk is advisory only |

### 3.2 Scalability

| Dimension | Target (reference) | Mechanism |
|---|---|---|
| Concurrent users | Thousands | Stateless JWT auth, horizontally scaled Java pods (HPA 2 → 6, prod min raised by overlay) |
| AI throughput | Bounded by Bedrock quotas | Separate `backend-ai` deployment with its own HPA (1 → 4), adaptive retries (`bedrock_max_retries`) |
| Upload size | ≤ 10 MB per file | `spring.servlet.multipart.max-file-size=10MB`, nginx `client_max_body_size 12m`, AI `MAX_UPLOAD_MB=10` |
| DB connections | Pool 10 (local) / 20 (aws profile) per pod | HikariCP; RDS alarm on `DatabaseConnections` |

### 3.3 Availability & resilience

* **Kubernetes**: multiple replicas in prod (frontend 3, backend-java 3, backend-ai 2), PodDisruptionBudgets
  (`pdb.yaml`), readiness/liveness probes (`/actuator/health/*`, `/health`, `/healthz`).
* **Database**: RDS PostgreSQL 16 with optional Multi-AZ (`db_multi_az`), automated backups (`db_backup_retention_days`),
  deletion protection.
* **Graceful shutdown**: `server.shutdown: graceful`; async executor waits up to 30 s for in-flight ingestion.
* **Deployment safety**: server-side dry-run, `kubectl rollout status`, automatic rollback on failure and in-cluster
  smoke test in `deploy-env.yml`.

### 3.4 Observability

* Structured logs with `traceId`/`userId` in the Java log pattern (`%X{userId}` is populated by `JwtAuthenticationFilter`).
* `X-Request-Id` propagated/generated by the FastAPI middleware with one access-log line per request.
* Prometheus metrics at `/actuator/prometheus` with `http.server.requests` histograms.
* CloudWatch Container Insights, log groups, RDS alarms, SNS e-mail notifications and a dashboard (Terraform
  `modules/observability`).

### 3.5 Maintainability & portability

* Java 21 records for DTOs, constructor injection, Flyway migrations, OpenAPI via springdoc.
* Python: Pydantic v2 schemas, a single provider factory (`app/llm/providers.py`), dependency container.
* Containers run as **non-root** (Java/AI uid 10001, nginx uid 101), multi-stage builds, layered Spring Boot jars.

---

## 4. C4 Level 1 — System Context

```mermaid
flowchart LR
    patient([Patient<br/>web browser])
    doctor([Doctor<br/>web browser])
    admin([Administrator<br/>web browser])

    subgraph HealthAI["HealthAI Platform (software system)"]
        sys[Web app + REST API + AI service]
    end

    bedrock[(Amazon Bedrock<br/>Claude 3 Sonnet + Titan Embeddings v2)]
    s3[(Amazon S3<br/>reports + FAISS snapshots)]
    sm[(AWS Secrets Manager)]
    cw[(Amazon CloudWatch)]
    gh[GitHub Actions<br/>CI/CD]

    patient -- "HTTPS: reports, chat, appointments, meds, vitals" --> sys
    doctor -- "HTTPS: view own schedule" --> sys
    admin -- "HTTPS: audit logs" --> sys
    sys -- "InvokeModel / Converse (IRSA)" --> bedrock
    sys -- "Put/Get objects (IRSA)" --> s3
    sys -- "secrets via External Secrets Operator" --> sm
    sys -- "logs, metrics, alarms" --> cw
    gh -- "OIDC role: push to ECR, kubectl apply" --> sys
```

**Actors**

| Actor | Role in JWT | Typical use |
|---|---|---|
| Patient | `PATIENT` | Everything in the UI; created by `POST /auth/register` |
| Doctor | `DOCTOR` | Seeded by `db/sample-data/V3__sample_data.sql` (local/dev only); `GET /appointments` returns their schedule |
| Admin | `ADMIN` | `GET /admin/audit-logs`, may act on any appointment |

---

## 5. C4 Level 2 — Containers

```mermaid
flowchart TB
    browser([Browser - React SPA])

    subgraph edge["Edge"]
        alb["AWS ALB (Ingress)<br/>/api -> backend-java, / -> frontend<br/>(docker-compose: host ports)"]
    end

    subgraph cluster["Kubernetes namespace: healthai  (or docker-compose network: healthai)"]
        fe["frontend<br/>nginx + Vite build<br/>React 18, MUI 5, React Query<br/>port 80 / pod 8080"]
        java["backend-java<br/>Spring Boot 3.3, Java 21<br/>REST /api/v1, JWT, JPA, Flyway<br/>port 8080"]
        ai["backend-ai<br/>FastAPI, LangChain, LangGraph<br/>RAG + multi-agent<br/>port 8000"]
        faiss[("FAISS per-user indexes<br/>PVC /data/faiss")]
        uploads[("Uploads volume<br/>STORAGE_TYPE=local")]
    end

    pg[("PostgreSQL 16<br/>RDS in prod / container locally")]
    s3[("S3 bucket<br/>reports + faiss-index/ snapshots")]
    bedrock[("Amazon Bedrock")]

    browser --> alb
    alb --> fe
    alb -->|/api| java
    fe -->|"nginx proxy /api/ (BFF-style)"| java
    java -->|"JDBC / Flyway"| pg
    java -->|"REST + X-Internal-Api-Key + X-User-Id"| ai
    java -->|"STORAGE_TYPE=s3"| s3
    java --> uploads
    ai --> faiss
    ai -->|"optional snapshots (S3_BUCKET)"| s3
    ai -->|"AI_PROVIDER=bedrock"| bedrock
```

| Container | Technology | Responsibility | State |
|---|---|---|---|
| `frontend` | React 18 + Vite + MUI v5, served by nginx | UI, routing, token storage, silent refresh, reverse-proxy `/api/` | Stateless |
| `backend-java` | Spring Boot 3.3.5, Java 21, Spring Security, JPA/Hibernate, Flyway, springdoc | System of record, authN/Z, business rules, orchestration of AI calls, audit | Stateless (state in Postgres/S3) |
| `backend-ai` | FastAPI, LangChain, LangGraph, FAISS, boto3 | Document ingestion, RAG, report analysis, multi-agent chat | FAISS index on disk (+S3 snapshot), LangGraph `MemorySaver` (in-process) |
| `postgres` | PostgreSQL 16 | Relational data (14 tables) | Persistent |
| S3 | Amazon S3 (KMS) | Report binaries, FAISS snapshots | Persistent |
| Bedrock | Claude 3 Sonnet (Converse), Titan Embed v2 | LLM + embeddings | Managed |

### 5.1 Why two backends?

* **Different runtimes & ecosystems** — the best AI tooling (LangChain, LangGraph, FAISS) is Python-first; the best
  enterprise transactional tooling (Spring Security, JPA, Flyway) is JVM-first.
* **Different scaling profiles** — AI calls are slow (seconds) and CPU/memory heavy; CRUD calls are fast. Separate
  deployments/HPAs avoid one starving the other.
* **Blast-radius isolation** — the AI service is *not reachable from the internet* (NetworkPolicy `backend-ai-ingress`
  only allows `backend-java`). Even if compromised, it holds no relational PHI except document chunks.
* **Single source of truth** — only Java writes to PostgreSQL; Python is called with explicit `user_id`s.

---

## 6. Component Breakdown per Service

### 6.1 Frontend (`frontend/`)

```mermaid
flowchart LR
    subgraph pages["pages/"]
        pg1[LoginPage / RegisterPage]
        pg2[DashboardPage / ProfilePage]
        pg3[ReportsPage / ChatPage]
        pg4[AppointmentsPage / MedicationsPage / AnalyticsPage]
    end
    subgraph components["components/"]
        layout[layout/AppLayout, AuthLayout]
        common[common/ProtectedRoute, ErrorBoundary, StatCard...]
        domain[reports/, chat/, appointments/, medications/, analytics/, charts/]
    end
    subgraph state["state & data"]
        auth[context/AuthContext]
        rq[React Query + hooks/queryKeys]
    end
    subgraph api["api/"]
        axios["axiosClient.js<br/>request: Bearer token<br/>response: 401 triggers refresh queue"]
        modules[authApi, reportsApi, chatApi, doctorsApi,<br/>appointmentsApi, medicationsApi, metricsApi,<br/>analyticsApi, dashboardApi]
    end
    pages --> components
    pages --> rq --> modules --> axios
    auth --> axios
```

| Concern | Implementation |
|---|---|
| Routing | `react-router-dom` v6, `ProtectedRoute`, `PublicOnly` wrappers, `NotFoundPage` |
| Server state | `@tanstack/react-query` with centralised `queryKeys.js` |
| Forms | `react-hook-form` + resolvers |
| Charts | `recharts` (`MiniAreaChart`) |
| Auth | `AuthContext` + `utils/tokenStorage.js` + `axiosClient.js` interceptors |
| Silent refresh | On 401, a single `POST /auth/refresh` is issued; concurrent failing requests are queued in `pendingQueue` and replayed |
| API base URL | `VITE_API_BASE_URL` (default `http://localhost:8080/api/v1`; Docker build uses `/api/v1` through nginx) |
| Hosting | nginx with SPA fallback, gzip, immutable caching of `/assets/`, security headers, `/healthz` |

### 6.2 Java API (`backend-java/`, package `com.healthai.platform`)

```mermaid
flowchart TB
    subgraph web["Web layer"]
        ctrl["controller/*Controller<br/>@RestController, @Valid"]
        geh["exception/GlobalExceptionHandler<br/>RFC 7807 ProblemDetail"]
    end
    subgraph sec["security/"]
        filter[JwtAuthenticationFilter]
        jwt[JwtService HS256]
        cfg[SecurityConfig]
        entry[RestAuthenticationEntryPoint]
        uds[CustomUserDetailsService]
    end
    subgraph svc["service/ + service/impl/"]
        auth[AuthServiceImpl]
        rep[ReportServiceImpl]
        ing["ReportIngestionService<br/>@Async @TransactionalEventListener"]
        chat[ChatServiceImpl]
        appt[AppointmentServiceImpl]
        med[MedicationServiceImpl]
        ana[AnalyticsServiceImpl]
        misc[DashboardService, DoctorService,<br/>HealthMetricService, UserService]
        audit[audit/AuditService]
    end
    subgraph integ["Integration"]
        client["client/AiServiceClient<br/>RestClient, fallbacks"]
        store["storage/FileStorageService<br/>Local | S3"]
    end
    subgraph data["Persistence"]
        mapper[mapper/*Mapper]
        repo["repository/* (Spring Data JPA)"]
        ent[domain/entity/*]
        fly[(Flyway V1..V2 + V3 demo data)]
    end
    ctrl --> svc
    filter --> jwt
    svc --> repo --> ent
    svc --> mapper
    rep --> store
    rep --> client
    ing --> client
    chat --> client
    svc --> audit
```

| Package | Key classes | Notes |
|---|---|---|
| `controller` | 11 controllers | Thin; resolve `@AuthenticationPrincipal UserPrincipal` and delegate |
| `dto` | Java `record`s (`AuthResponse`, `MedicalReportDto`, `PageResponse<T>` …) | Bean Validation annotations on request records |
| `client` + `client/dto` | `AiServiceClient`, `AiChatRequest` … | `@JsonNaming(SnakeCaseStrategy)` maps camelCase ⇄ snake_case |
| `config` | `AppProperties`, `AsyncConfig`, `RestClientConfig`, `OpenApiConfig`, `ApplicationConfig` | Typed config (`app.*`), injectable `Clock`, lenient `Instant` parsing |
| `security` | `SecurityConfig`, `JwtService`, `JwtAuthenticationFilter`, `UserPrincipal` | Stateless; principal is built from claims (no DB hit per request) |
| `service/impl` | business services | Transaction boundaries via `@Transactional` / `TransactionTemplate` |
| `service/event` | `ReportUploadedEvent` | Domain event for async ingestion |
| `storage` | `FileStorageService`, `LocalFileStorageService`, `S3FileStorageService` | Selected by `@ConditionalOnProperty(app.storage.type)` |
| `audit` | `AuditService`, `AuditAction` | Writes in `PROPAGATION_REQUIRES_NEW` and never throws |
| `exception` | `ApiException` hierarchy + `GlobalExceptionHandler` | 400/401/404/409/500/503 mapping |
| `util` | `TimeRange` | Lenient `from`/`to` parsing (date or ISO date-time) |

### 6.3 AI service (`backend-ai/`, package `app`)

```mermaid
flowchart TB
    subgraph api["app/api"]
        routes["routes/: health, chat, documents, rag, agents"]
        deps["deps.get_container"]
        secdep["core/security.require_auth + ensure_user_scope"]
    end
    subgraph container["services/container.ServiceContainer"]
        llm["llm/providers.get_chat_model<br/>ChatBedrockConverse | MockChatModel"]
        emb["llm/providers.get_embeddings<br/>BedrockEmbeddings | HashEmbeddings"]
        vs["rag/vector_store.FaissVectorStore<br/>per-user IndexIDMap2(IndexFlatIP)"]
        ret["rag/retriever.Retriever (top_k)"]
        pipe["rag/pipeline.RAGPipeline<br/>loader -> chunker -> embed -> index"]
        anz["services/report_analyzer.ReportAnalyzer<br/>LLM JSON + heuristic fallback"]
        lg["agents/graph.HealthAgentGraph<br/>LangGraph + MemorySaver"]
    end
    routes --> secdep
    routes --> deps --> container
    llm --> lg
    llm --> pipe
    llm --> anz
    emb --> vs --> ret --> pipe
    ret --> lg
    vs --> anz
```

**LangGraph workflow** (from `app/agents/graph.py`):

```mermaid
flowchart LR
    START((START)) --> guard
    guard -- "is_emergency" --> finalize
    guard -- "safe" --> router
    router -- "symptom" --> symptom_agent
    router -- "report" --> report_agent
    router -- "medication" --> medication_agent
    router -- "appointment" --> appointment_agent
    router -- "health_coach" --> health_coach_agent
    symptom_agent --> finalize
    report_agent --> finalize
    medication_agent --> finalize
    appointment_agent --> finalize
    health_coach_agent --> finalize
    finalize --> END((END))
```

| Node / component | Responsibility | Tools / data |
|---|---|---|
| `guard` | Regex emergency screen **before any LLM call** (chest pain, stroke signs, breathing difficulty, self-harm …) | `agents/safety.py` → `EMERGENCY_MESSAGE` or `CRISIS_MESSAGE` |
| `router` (supervisor) | Intent classification via LLM structured output (`with_structured_output(_LLMRoute)`), falling back to weighted keyword scores | `agents/router.py`, default intent `health_coach` |
| `symptom_agent` | Triage + specialty suggestion | `triage_symptoms`, `suggest_specialty` → `data: {triage, specialty}` |
| `report_agent` | RAG over user's documents + abnormal values | `Retriever`, `ReportAnalyzer` → `sources`, `data.sources_found` |
| `medication_agent` | Drug interaction check | `extract_medications`, `check_drug_interactions` (curated table) |
| `appointment_agent` | Specialty + candidate slots (placeholder tool) | `find_appointment_slots` → `data: {action, specialty, suggested_slots}` |
| `health_coach_agent` | Lifestyle tips, BMI | `calculate_bmi` |
| `finalize` | Append `MEDICAL_DISCLAIMER` (idempotent), store AI message in checkpoint memory | `thread_id = "<user_id>:<session_id>"` |

Each specialist extends `BaseAgent`: run deterministic tools to gather **FACTS**, then compose an answer with an
LCEL chain `ChatPromptTemplate | llm | StrOutputParser`. If the LLM call fails the agent returns the raw facts
("*Here is what I can tell you: …*").

**RAG pipeline**

| Stage | Module | Detail |
|---|---|---|
| Load | `rag/loader.py` | Detects `pdf`/`image`/`text` by magic bytes; PDF text via `pypdf`; empty/unsupported → 422/415 |
| Chunk | `rag/chunker.py` | `RecursiveCharacterTextSplitter(CHUNK_SIZE=1000, CHUNK_OVERLAP=150)`; metadata `document_id, title, page, chunk_index, start_index` |
| Embed | `llm/providers.py` | Titan Embed v2 (bedrock) or `HashEmbeddings` (mock) |
| Index | `rag/vector_store.py` | One directory per user under `FAISS_INDEX_DIR`; L2-normalised vectors so inner product = cosine; atomic persist; multi-process safe (per-user `flock` on writes, reload when `store.json` changes); optional S3 snapshot under `faiss-index/<user_key>/`; NumPy fallback when `faiss` is unavailable |
| Retrieve | `rag/retriever.py` | `top_k` (default `RAG_TOP_K=4`), `min_score=0.01`, numbered context `[1]..[n]` for citations |
| Generate | `rag/pipeline.py` | LLM answer with citations, `sources` returned to the caller |

---

## 7. Key Request Flows (Sequence Diagrams)

### 7.1 Login and silent token refresh

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant FE as React SPA (axiosClient)
    participant NG as nginx /api proxy
    participant AC as AuthController
    participant AS as AuthServiceImpl
    participant AM as AuthenticationManager (DaoAuthenticationProvider)
    participant JS as JwtService
    participant DB as PostgreSQL
    participant AU as AuditService

    U->>FE: email + password
    FE->>NG: POST /api/v1/auth/login
    NG->>AC: forward
    AC->>AS: login(LoginRequest)
    AS->>AM: authenticate(email lower-cased, password)
    AM->>DB: SELECT user by email (CustomUserDetailsService)
    AM-->>AS: UserPrincipal (BCrypt match)
    AS->>DB: update users.last_login_at
    AS->>JS: generateAccessToken (15 min) and generateRefreshToken (7 d, random jti)
    AS->>DB: INSERT refresh_tokens(token_hash = SHA-256(refresh))
    AS->>AU: LOGIN_SUCCESS (REQUIRES_NEW tx)
    AC-->>FE: 200 AuthResponse {accessToken, refreshToken, expiresIn: 900, user}
    FE->>FE: tokenStorage.save(...)

    Note over FE,AC: ...15 minutes later the access token expires...
    FE->>AC: GET /api/v1/dashboard/summary (expired Bearer)
    AC-->>FE: 401 ProblemDetail "Token is invalid or expired"
    FE->>FE: isRefreshing = true, queue other 401s
    FE->>AC: POST /api/v1/auth/refresh {refreshToken}
    AC->>AS: refresh(token)
    AS->>JS: parseRefreshToken (signature, issuer, exp, type=refresh)
    AS->>DB: find refresh_tokens by hash
    alt token already revoked (reuse = theft)
        AS->>DB: revokeAllForUser(userId)
        AS->>AU: TOKEN_REUSE_DETECTED
        AS-->>FE: 401 Invalid Token
        FE->>FE: logout, redirect /login
    else valid
        AS->>DB: mark presented token revoked
        AS->>DB: INSERT new refresh token hash
        AS-->>FE: 200 new token pair (rotation)
        FE->>AC: replay original + queued requests
    end
```

Key points:

* The **access token is never stored server-side**; it is validated purely by signature + claims, so every Java pod
  can validate it (horizontal scaling without sticky sessions).
* The **refresh token is a JWT whose SHA-256 hash is persisted**. Rotation + reuse detection gives a revocation
  story without a per-request DB hit.
* `AuthServiceImpl.refresh` uses `@Transactional(noRollbackFor = InvalidTokenException.class)` so that the
  "revoke everything" side-effect survives the thrown exception.

### 7.2 Report upload → asynchronous ingestion → analysis

```mermaid
sequenceDiagram
    autonumber
    actor U as Patient
    participant FE as SPA
    participant RC as ReportController
    participant RS as ReportServiceImpl
    participant FS as FileStorageService (Local or S3)
    participant DB as PostgreSQL
    participant EV as Spring events
    participant IS as ReportIngestionService (@Async)
    participant AC as AiServiceClient
    participant AI as FastAPI /ai/v1/documents
    participant VS as FaissVectorStore
    participant LLM as Bedrock / Mock

    U->>FE: choose file, title, type, date
    FE->>RC: POST /api/v1/reports (multipart)
    RC->>RS: upload(userId, file, ...)
    RS->>RS: validate non-empty, size <= 10 MB, MIME in (pdf, png, jpeg), magic bytes, sanitize file name
    RS->>FS: store(key = reports/userId/uuid-fileName)
    RS->>DB: INSERT medical_reports(status=UPLOADED)
    RS->>EV: publish ReportUploadedEvent(reportId)
    RS->>DB: audit REPORT_UPLOADED
    RS-->>FE: 201 MedicalReportDto {status: UPLOADED}
    Note over EV,IS: AFTER_COMMIT - runs on healthai-async-* thread
    EV->>IS: onReportUploaded(event)
    IS->>DB: status = PROCESSING
    IS->>FS: load(storageKey)
    IS->>AC: ingestDocument(userId, reportId, bytes)
    AC->>AI: POST /ai/v1/documents/ingest (multipart, X-Internal-Api-Key, X-User-Id)
    AI->>AI: load (pypdf) -> chunk (1000/150)
    AI->>LLM: embed chunks (Titan v2 or hash)
    AI->>VS: add_document(user_id, document_id, chunks) + persist (+ S3 snapshot)
    AI-->>AC: 200 {document_id, chunks, pages, status: INDEXED}
    alt AI success
        IS->>DB: status = INDEXED
    else AI unavailable or error
        IS->>DB: status = FAILED, error_message
    end

    U->>FE: click "Analyze"
    FE->>RC: POST /api/v1/reports/{id}/analyze
    RC->>RS: analyze(userId, id)  (NOT transactional)
    alt status == PROCESSING
        RS-->>FE: 409 "Report is still being processed"
    else status != INDEXED
        RS->>IS: ingest(reportId) synchronously (retry)
    end
    RS->>AC: analyzeDocument(userId, id)
    AC->>AI: POST /ai/v1/documents/{id}/analyze {user_id}
    AI->>VS: get_document_text(user_id, id)
    AI->>LLM: structured JSON prompt
    AI->>AI: parse_analysis or heuristic_analysis fallback
    AI-->>AC: {summary, findings, abnormal_values, recommendations, risk_level}
    RS->>DB: UPSERT report_analyses (JSONB columns)
    RS->>DB: audit REPORT_ANALYZED {riskLevel}
    RS-->>FE: 200 ReportAnalysisDto
```

Design notes:

* `@TransactionalEventListener(phase = AFTER_COMMIT)` guarantees the async worker sees the committed row — publishing
  inside the transaction and consuming before commit would race.
* The slow HTTP call to the AI service is executed **outside** any DB transaction (`TransactionTemplate` used for
  short read/write steps) so Hikari connections are not held for seconds.
* If the AI service is down at analyze time the client throws `AiServiceUnavailableException` → **503**.

### 7.3 Chat → Java → AI LangGraph → RAG → Bedrock

```mermaid
sequenceDiagram
    autonumber
    actor U as Patient
    participant FE as ChatPage
    participant CC as ChatController
    participant CS as ChatServiceImpl
    participant DB as PostgreSQL
    participant AC as AiServiceClient
    participant API as FastAPI /ai/v1/chat
    participant G as HealthAgentGraph (LangGraph)
    participant R as IntentRouter
    participant A as report_agent
    participant RT as Retriever + FAISS
    participant BR as Bedrock Claude 3 Sonnet

    U->>FE: "What does my hemoglobin result mean?"
    FE->>CC: POST /api/v1/chat/sessions/{id}/messages {content}
    CC->>CS: sendMessage(userId, sessionId, content)
    CS->>DB: tx1 - verify ownership, load last 20 msgs, INSERT USER message, auto-title session
    CS->>AC: chat(userId, sessionId, message, history)
    AC->>API: POST /ai/v1/chat {user_id, session_id, message, history}
    API->>API: require_auth (X-Internal-Api-Key), ensure_user_scope
    API->>G: invoke(thread_id = user:session)
    G->>G: guard - detect_emergency (regex)
    alt emergency red flags
        G->>G: reply = EMERGENCY_MESSAGE, agent = safety_guard
    else safe
        G->>R: route(message)
        R->>BR: structured output {intent, confidence, reasoning}
        R-->>G: intent = report (or keyword fallback)
        G->>A: run(message, user_id, history)
        A->>RT: retrieve(user_id, query, top_k=4)
        RT-->>A: chunks [1]..[n] with scores
        A->>BR: prompt (system + history + FACTS + DOCUMENT CONTEXT)
        BR-->>A: grounded answer with [n] citations
        A-->>G: reply, sources, data
    end
    G->>G: finalize - append disclaimer, save AIMessage to MemorySaver
    G-->>API: final state
    API-->>AC: {reply, agent, intent, sources[], disclaimer}
    Note over AC: on any RestClientException returns FALLBACK reply (agent = fallback)
    CS->>DB: tx2 - INSERT ASSISTANT message (agent, sources JSONB)
    CS-->>FE: 200 ChatMessageDto
```

### 7.4 Appointment booking

```mermaid
sequenceDiagram
    autonumber
    actor U as Patient
    participant FE as BookingDialog / SlotGrid
    participant DC as DoctorController
    participant AP as AppointmentController
    participant S as AppointmentServiceImpl
    participant DB as PostgreSQL

    U->>FE: pick specialty
    FE->>DC: GET /api/v1/doctors?specialty=Cardiology
    DC-->>FE: DoctorDto[]
    U->>FE: pick doctor + date
    FE->>DC: GET /api/v1/doctors/{id}/slots?date=2026-12-10
    DC->>S: getSlots(doctorId, date)
    S->>DB: doctor_availability for ISO day-of-week
    S->>DB: SCHEDULED appointments of the doctor that day
    S-->>FE: SlotDto[] (30-min, available = future and not overlapping)
    U->>FE: choose slot + reason + type
    FE->>AP: POST /api/v1/appointments {doctorId, startTime, reason, type}
    AP->>S: book(principal, request)
    S->>S: doctor != self, startTime in future, aligned to :00/:30 in clinic TZ, inside availability window
    S->>DB: doctor busy? patient busy?
    alt conflict
        S-->>FE: 409 Conflict
    else free
        S->>DB: INSERT appointments (status SCHEDULED)
        Note over S,DB: partial unique index uk_appointments_doctor_slot_active<br/>turns a race into DataIntegrityViolation -> 409
        S->>DB: audit APPOINTMENT_BOOKED
        S-->>FE: 201 AppointmentDto
    end
```

---

## 8. Data Model (ER Diagram)

All primary keys are UUID (`gen_random_uuid()` from `pgcrypto`); every table has `created_at`/`updated_at`
(`timestamptz`). Schema lives in `backend-java/src/main/resources/db/migration/V1__init_schema.sql`, indexes in
`V2__indexes.sql`, demo data in `db/sample-data/V3__sample_data.sql` (loaded locally/in dev only; prod runs
`FLYWAY_LOCATIONS=classpath:db/migration`).

```mermaid
erDiagram
    users ||--o| patient_profiles : "has"
    users ||--o| doctors : "is (role DOCTOR)"
    users ||--o{ refresh_tokens : "owns"
    users ||--o{ appointments : "books (patient_id)"
    doctors ||--o{ appointments : "attends"
    doctors ||--o{ doctor_availability : "works"
    users ||--o{ medical_reports : "uploads"
    medical_reports ||--o| report_analyses : "analysed by"
    users ||--o{ medications : "takes"
    medications ||--o{ medication_intakes : "logged as"
    users ||--o{ medication_intakes : "owns"
    users ||--o{ health_metrics : "records"
    users ||--o{ chat_sessions : "starts"
    chat_sessions ||--o{ chat_messages : "contains"
    users |o--o{ audit_logs : "actor (SET NULL)"

    users {
        uuid id PK
        varchar email UK "lower-case enforced"
        varchar password_hash "BCrypt"
        varchar full_name
        varchar role "PATIENT|DOCTOR|ADMIN"
        varchar phone
        date date_of_birth
        varchar gender
        boolean enabled
        timestamptz last_login_at
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK "SHA-256 hex"
        timestamptz expires_at
        boolean revoked
        timestamptz revoked_at
    }
    patient_profiles {
        uuid id PK
        uuid user_id FK, UK
        varchar blood_group
        numeric height_cm
        text allergies
        text chronic_conditions
        varchar emergency_contact
    }
    doctors {
        uuid id PK
        uuid user_id FK, UK
        varchar specialty
        varchar qualification
        int years_experience
        numeric consultation_fee
        numeric rating "0-5"
        text bio
    }
    doctor_availability {
        uuid id PK
        uuid doctor_id FK
        int day_of_week "1=Mon..7=Sun"
        time start_time
        time end_time
    }
    appointments {
        uuid id PK
        uuid patient_id FK
        uuid doctor_id FK
        timestamptz start_time
        timestamptz end_time
        varchar status "SCHEDULED|COMPLETED|CANCELLED|NO_SHOW"
        varchar type "IN_PERSON|VIDEO"
        varchar reason
        text notes
    }
    medical_reports {
        uuid id PK
        uuid user_id FK
        varchar title
        varchar report_type "LAB|IMAGING|PRESCRIPTION|DISCHARGE|OTHER"
        varchar file_name
        varchar content_type
        bigint file_size "<= 10485760"
        varchar storage_key
        varchar status "UPLOADED|PROCESSING|INDEXED|FAILED"
        date report_date
        timestamptz uploaded_at
        varchar error_message
    }
    report_analyses {
        uuid id PK
        uuid report_id FK, UK
        text summary
        jsonb findings
        jsonb abnormal_values
        jsonb recommendations
        varchar risk_level "LOW|MEDIUM|HIGH"
    }
    medications {
        uuid id PK
        uuid user_id FK
        varchar name
        varchar dosage
        varchar frequency
        jsonb times_of_day
        date start_date
        date end_date
        varchar instructions
        varchar prescribed_by
        boolean active
    }
    medication_intakes {
        uuid id PK
        uuid medication_id FK
        uuid user_id FK
        timestamptz scheduled_at
        timestamptz taken_at
        varchar status "TAKEN|MISSED|SKIPPED"
    }
    health_metrics {
        uuid id PK
        uuid user_id FK
        varchar metric_type
        double value
        double secondary_value "diastolic for BP"
        varchar unit
        timestamptz recorded_at
        varchar notes
    }
    chat_sessions {
        uuid id PK
        uuid user_id FK
        varchar title
    }
    chat_messages {
        uuid id PK
        uuid session_id FK
        varchar role "USER|ASSISTANT"
        text content
        varchar agent
        jsonb sources
    }
    audit_logs {
        uuid id PK
        uuid user_id FK
        varchar action
        varchar entity_type
        varchar entity_id
        jsonb details
        varchar ip_address
        varchar user_agent
    }
```

### 8.1 Notable constraints & indexes

| Object | Purpose |
|---|---|
| `ck_users_email_lower` | Forces canonical lower-case e-mail → case-insensitive uniqueness without functional index |
| `ck_medication_intakes_taken` | `status <> 'TAKEN' OR taken_at IS NOT NULL` |
| `ck_health_metrics_bp` | Blood pressure must have `secondary_value` (diastolic) |
| `ck_medical_reports_content_type`, `ck_medical_reports_size` | Defence in depth for upload validation |
| `uk_appointments_doctor_slot_active` | **Partial unique index** `(doctor_id, start_time) WHERE status='SCHEDULED'` – race-condition guard for double booking |
| `idx_health_metrics_user_type_recorded` | `(user_id, metric_type, recorded_at DESC)` for trend queries |
| `idx_audit_logs_action_created` | Admin filtering by action |
| JSONB columns | `findings`, `abnormal_values`, `recommendations`, `times_of_day`, `sources`, `details` – flexible nested data without extra tables |

### 8.2 Data owned by the AI service

The AI service has **no relational database**. Per user it stores in `FAISS_INDEX_DIR/<user_key>/`:
the FAISS index (`index.faiss`, or `index.npz` for the NumPy fallback) and a JSON store of chunk records + document
registry (title, pages, chunk ids), plus a `.lock` file used to serialise writes across processes. The chat
graph's conversation memory lives in a LangGraph `MemorySaver`
(in-process, keyed `"<user_id>:<session_id>"`); the durable chat history is the `chat_messages` table in PostgreSQL,
which Java sends as `history` on every turn (a worker without a checkpoint for the thread seeds it from that history).

---

## 9. Design Patterns Used

| Pattern | Where | Why |
|---|---|---|
| **Layered architecture** | Java: controller → service → repository → entity; Python: routes → container services → rag/agents/llm | Separation of concerns, testability |
| **Repository** | `repository/*Repository extends JpaRepository` (e.g. `findByIdAndUserId`, `findTop20BySessionIdOrderByCreatedAtDesc`) | Persistence abstraction, query derivation |
| **DTO / Mapper** | `dto/*` records + `mapper/*Mapper` `@Component`s; `client/dto/*` for AI wire format | Never expose entities (e.g. `password_hash`), decouple API from schema |
| **Strategy** | `FileStorageService` (`LocalFileStorageService` / `S3FileStorageService`), LLM provider (`ChatBedrockConverse` / `MockChatModel`), embeddings (`BedrockEmbeddings` / `HashEmbeddings`), vector index (`_FaissIndex` / `_NumpyIndex`) | Swap infrastructure by configuration |
| **Factory** | `llm/providers.get_chat_model/get_embeddings`, `ServiceContainer.build`, `AuthResponse.bearer`, `ResourceNotFoundException.of`, `build_agents` | Centralise construction decisions |
| **Dependency Injection / Container** | Spring IoC; FastAPI `Depends(get_container)` + `ServiceContainer` | Wiring, test overrides (`dependency_overrides`) |
| **Supervisor multi-agent** | `IntentRouter` + LangGraph conditional edges to 5 specialists | Specialised prompts/tools per domain, explainable routing |
| **Chain of Responsibility / Pipeline** | LangGraph `guard → router → agent → finalize`; RAG `load → chunk → embed → index`; Spring Security filter chain | Composable processing stages |
| **Template Method** | `BaseAgent.compose()` + subclass `run()` | Shared prompt/LLM/fallback plumbing |
| **Circuit-breaker-style fallback** | `AiServiceClient.chat` returns `FALLBACK_REPLY`; ingestion → `FAILED`; router → keyword classifier; agent → raw facts; analyzer → `heuristic_analysis` | Graceful degradation (a full breaker with Resilience4j is a **future** improvement) |
| **Event-driven (after-commit)** | `ReportUploadedEvent` + `@TransactionalEventListener(AFTER_COMMIT)` + `@Async` | Decouple upload latency from AI ingestion |
| **Unit of Work / programmatic transactions** | `TransactionTemplate` in `ChatServiceImpl`, `ReportServiceImpl.analyze`, `ReportIngestionService` | Keep slow remote calls outside DB transactions |
| **BFF / Gateway** | nginx `location /api/ { proxy_pass backend-java }`; ALB Ingress path routing | Same-origin API for the SPA (no CORS in prod), single public entry |
| **Guard / Safety filter** | `detect_emergency` before LLM | Deterministic safety for high-risk inputs |
| **Problem Details (RFC 7807)** | `GlobalExceptionHandler`, `RestAuthenticationEntryPoint` | Uniform machine-readable errors |
| **Idempotent delete** | `DELETE /ai/v1/documents/{id}` returns 204 even if not indexed | Safe retries |
| **Optimistic concurrency via DB constraint** | Partial unique index for bookings | Correctness under concurrency without locks |

---

## 10. Security Architecture

```mermaid
flowchart LR
    subgraph internet["Internet"]
        b[Browser]
    end
    subgraph aws["AWS VPC"]
        alb["ALB<br/>TLS 1.3 policy, HTTP->HTTPS redirect,<br/>drop invalid headers"]
        subgraph eks["EKS namespace healthai (default-deny NetworkPolicies)"]
            fe["frontend<br/>SA: no token"]
            java["backend-java<br/>SA + IRSA role (S3, Secrets)"]
            ai["backend-ai<br/>SA + IRSA role (Bedrock, S3)"]
        end
        rds[("RDS PostgreSQL<br/>KMS, private subnets,<br/>SG from EKS nodes only")]
    end
    s3[("S3 SSE-KMS<br/>public access blocked<br/>TLS-only policy")]
    sm[("Secrets Manager (KMS)<br/>jwt-secret, internal-api-key,<br/>RDS master secret")]
    br[(Bedrock)]

    b -- "HTTPS + Bearer JWT" --> alb
    alb --> fe
    alb --> java
    fe -- "/api proxy" --> java
    java -- "X-Internal-Api-Key + X-User-Id" --> ai
    java -- "5432 TLS" --> rds
    java -- "IRSA" --> s3
    ai -- "IRSA" --> br
    ai -- "IRSA" --> s3
    sm -. "External Secrets Operator" .-> java
    sm -. "External Secrets Operator" .-> ai
```

### 10.1 End-user authentication (JWT)

| Aspect | Value |
|---|---|
| Algorithm | HS256 (`Jwts.SIG.HS256`), key = base64-decoded `JWT_SECRET`, **must be ≥ 256 bits** (startup fails otherwise) |
| Claims | `sub` (user UUID), `email`, `role`, `type` (`access`/`refresh`), `iss=healthai-platform`, `jti`, `iat`, `exp` |
| Lifetimes | access 15 min (`JWT_ACCESS_TTL_MINUTES`), refresh 7 days (`JWT_REFRESH_TTL_DAYS`) |
| Validation | signature, issuer, expiry, expected `type`, required `sub`/`role` |
| Refresh storage | SHA-256 hash in `refresh_tokens`; rotation on every refresh; reuse ⇒ revoke all user tokens |
| Password hashing | BCrypt strength 10 |
| Session policy | `STATELESS`, CSRF disabled (no cookies), form login/basic disabled |
| Errors | 401 with `WWW-Authenticate: Bearer` + ProblemDetail; 403 ProblemDetail |

### 10.2 Service-to-service authentication

* Java's `RestClient` sends `X-Internal-Api-Key` on every call (configured once in `RestClientConfig`) plus
  `X-User-Id`.
* Python's `require_auth` compares the key with `hmac.compare_digest` (constant time). Alternatively a Bearer JWT
  signed with the same `JWT_SECRET` is accepted (type must be `access`).
* `ensure_user_scope` returns **403** if the authenticated user differs from the `user_id` in the payload (ADMIN JWTs
  and internal calls without `X-User-Id` are trusted).

### 10.3 Authorization

* URL rules: `/api/v1/auth/**`, Swagger, `/actuator/health/**`, `/actuator/prometheus` public; `/api/v1/admin/**`
  requires `ROLE_ADMIN`; everything else authenticated.
* Method security: `@PreAuthorize("hasRole('ADMIN')")` on `AdminController` (defence in depth).
* Object-level: services always query by `(id, userId)`; appointments allow patient, doctor of the appointment, or admin.

### 10.4 Input & file security

* Bean Validation on every request record; `HandlerMethodValidationException` handled for query params (`@Min/@Max`).
* Upload validation: size, MIME whitelist, **magic-byte signature**, filename sanitisation, user-prefixed random
  storage key, path-traversal guard in `LocalFileStorageService.resolve`.
* AI service validates sizes (`MAX_UPLOAD_MB`), lengths (`max_length` on fields), and rejects unknown binary types (415).

### 10.5 Infrastructure security

| Control | Where |
|---|---|
| **IRSA** (IAM Roles for Service Accounts) | `deploy/k8s/base/serviceaccounts.yaml` annotations + `modules/iam`; backend-ai: Bedrock InvokeModel for the two model ids + S3; backend-java: S3 + Secrets Manager; frontend: no token mounted |
| **KMS** | Separate CMKs for S3, RDS and Secrets Manager (`aws_kms_key` in modules `s3`, `rds`, `secrets`) |
| **Secrets** | Generated by Terraform (`random_bytes.jwt`, `random_password.internal_api_key`), stored in Secrets Manager, synced into K8s by External Secrets Operator (`deploy/k8s/base/external-secrets`) |
| **Network policies** | `default-deny-all` + explicit allows (DNS, ALB→frontend, frontend→java, java→ai:8000, java→RDS:5432, egress 443) |
| **Pod hardening** | Non-root images (Java/AI uid 10001, nginx uid/gid 101 on port 8080), drop ALL capabilities, read-only root FS, no privilege escalation, seccomp `RuntimeDefault`, `automountServiceAccountToken: false` for frontend |
| **S3 objects** | Reports under `reports/<userId>/…` and FAISS snapshots under `faiss-index/<user_key>/` inherit the bucket's default SSE-KMS (CMK); lifecycle rules filter on those prefixes |
| **Edge** | ALB TLS 1.3 policy, `drop_invalid_header_fields`, 120 s idle timeout for slow AI calls |
| **HTTP headers** | Java: HSTS, CSP, `X-Frame-Options: DENY`, `nosniff`, Referrer-Policy; nginx `security-headers.conf` |
| **Supply chain** | Trivy image scan with CRITICAL gate, CodeQL, Checkov IaC scan, Dependabot, immutable image tags, GitHub OIDC (no long-lived AWS keys) |

---

## 11. Deployment Topology on AWS

```mermaid
flowchart TB
    user([Users]) --> r53["DNS: healthai.example.com"]
    r53 --> alb

    subgraph vpc["VPC 10.0.0.0/16 (var.vpc_cidr), az_count AZs"]
        subgraph pub["Public subnets"]
            alb["Application Load Balancer<br/>(AWS Load Balancer Controller)"]
            nat["NAT Gateway(s)<br/>single_nat_gateway in dev"]
        end
        subgraph priv["Private subnets - EKS managed node group"]
            subgraph ns["namespace healthai"]
                fe1["frontend x3 (prod)"]
                be1["backend-java x3 (prod), HPA"]
                ai1["backend-ai x2 (prod), HPA<br/>PVC faiss-index gp3 RWO"]
                eso["External Secrets Operator"]
            end
        end
        subgraph db["Database subnets"]
            rds[("RDS PostgreSQL 16<br/>Multi-AZ optional, KMS")]
        end
    end

    s3[("S3 healthai-ENV-reports-ACCOUNT<br/>versioned, SSE-KMS")]
    ecr[("ECR: healthai/frontend,<br/>backend-java, backend-ai")]
    sm[("Secrets Manager")]
    bedrock[("Bedrock")]
    cw[("CloudWatch logs, alarms,<br/>dashboard, SNS e-mail")]
    gha["GitHub Actions (OIDC role)"]

    alb -->|"/"| fe1
    alb -->|"/api"| be1
    fe1 --> be1
    be1 --> ai1
    be1 --> rds
    be1 --> s3
    ai1 --> s3
    ai1 --> bedrock
    eso --> sm
    priv --> nat
    gha --> ecr
    gha -->|"kubectl apply -k overlays/ENV"| ns
    ns -.-> cw
    rds -.-> cw
```

| Terraform module | Creates |
|---|---|
| `vpc` | VPC, public/private/database subnets, NAT, subnet tags for the ALB controller |
| `eks` | EKS cluster, managed node group, OIDC provider (IRSA), add-ons, Container Insights |
| `rds` | PostgreSQL 16, KMS key, SG ingress only from EKS node SG, parameter group, enhanced monitoring role, Secrets-Manager-managed master password |
| `s3` | Reports bucket, KMS key, versioning, public access block, TLS-only bucket policy, lifecycle for non-current versions |
| `ecr` | 3 repositories |
| `secrets` | `jwt-secret`, `internal-api-key` (+ KMS key) |
| `iam` | IRSA roles for backend-ai and backend-java, GitHub Actions OIDC role |
| `observability` | Log groups (application, audit), RDS alarms (CPU, storage, memory, connections), SNS topic, dashboard |

Environment differences (kustomize overlays):

| Setting | `overlays/dev` | `overlays/prod` |
|---|---|---|
| Database | In-cluster `postgres.yaml` | RDS endpoint, `sslmode=require` |
| `AI_PROVIDER` | mock (base) | `bedrock` |
| `STORAGE_TYPE` | local (base) | `s3` |
| Secrets | `patch-secrets.yaml` | External Secrets from Secrets Manager |
| Replicas | small | frontend 3, backend-java 3, backend-ai 2 |

See [10 — AWS Deployment Guide](10-aws-deployment-guide.md) for the full step-by-step guide.

---

## 12. Observability

| Signal | Java | Python | Infra |
|---|---|---|---|
| Logs | Logback pattern `%5p [app,traceId,userId]` | JSON-ish structured logger, `X-Request-Id`, `duration_ms` | CloudWatch log groups, Container Insights |
| Metrics | Micrometer → `/actuator/prometheus` (`http.server.requests` histogram, `application` tag) | request duration in access logs | RDS CloudWatch metrics + alarms |
| Health | `/actuator/health`, liveness/readiness probes | `/health` → `{status, provider, index_documents}` | ALB health checks, K8s probes, nginx `/healthz` |
| Audit | `audit_logs` table, `/api/v1/admin/audit-logs` | — | dedicated CloudWatch audit log group |
| Tracing | `traceId` slot in pattern (**future**: Micrometer Tracing + OpenTelemetry → X-Ray) | **future**: OTel instrumentation for LangChain spans | |

Suggested SLOs (reference): API p95 < 300 ms for CRUD, chat p95 < 8 s, availability 99.9 %, ingestion success > 99 %.

---

## 13. Scalability & Failure Modes

### 13.1 Scaling characteristics

| Component | Scales how | Bottleneck / caveat |
|---|---|---|
| frontend | Horizontally (stateless nginx) | none |
| backend-java | HPA on CPU 70 % / memory 80 %, 2 → 6 pods | DB connections = pods × pool size; async ingestion pool (2–8 threads, queue 100) is per-pod and in-memory |
| backend-ai | HPA on CPU 65 %, 1 → 4 pods | FAISS PVC is **ReadWriteOnce (gp3)** → replicas co-located on one node (podAffinity); spreading across nodes needs EFS (RWX). Pods and uvicorn workers share the index files safely (per-user `flock` on writes, reload when `store.json` changes). LangGraph `MemorySaver` is per-process, but Java sends the history with every request so any replica can continue a conversation |
| PostgreSQL | Vertical + read replicas (**future**) | Write volume is modest; JSONB avoids joins |
| Bedrock | Service quotas (TPS/TPM) | Adaptive retries (`bedrock_max_retries`, default 3) |

### 13.2 Failure-mode analysis

| Failure | Detection | Behaviour | Recovery |
|---|---|---|---|
| AI service down during **chat** | `RestClientException` | Fallback assistant reply persisted with `agent = "fallback"`; user is told to retry, emergency advice included | Automatic once service is back |
| AI service down during **ingestion** | `Optional.empty()` | Report `FAILED` with `error_message` | `POST /reports/{id}/analyze` re-ingests synchronously |
| AI service down during **analyze** | exception | **503** `AI Service Unavailable` ProblemDetail | Client retry |
| LLM error / invalid JSON | exception in agent/analyzer/router | Facts-only reply, heuristic analysis, keyword routing | Automatic |
| Analyze while ingesting | status `PROCESSING` | **409** Conflict | Retry shortly |
| Concurrent double booking | partial unique index | `DataIntegrityViolationException` → **409** | User picks another slot |
| Refresh token stolen and reused | revoked hash presented | All user refresh tokens revoked, `TOKEN_REUSE_DETECTED` audited | User re-logs in |
| Pod crash during async ingestion | report stuck in `PROCESSING` | Analyze returns 409 | **Future**: reaper job re-queues stale `PROCESSING` rows; durable queue (SQS) |
| FAISS index corruption | load exception | Index rebuilt from stored chunk records (`Rebuilding vector index…`) | Automatic |
| AI pod rescheduled to new node | empty local dir | Downloads S3 snapshot when `S3_BUCKET` set | Automatic |
| DB unavailable | Hikari timeout (10 s) | 500 ProblemDetail, readiness probe fails | RDS Multi-AZ failover |
| Audit write fails | exception caught | Business operation continues, warning logged | Investigate logs |

### 13.3 Capacity back-of-the-envelope

* 10 000 active patients × 5 reports × ~20 chunks × 1024-dim float32 (Titan v2 default) ≈ 10 000 × 100 × 4 KB ≈
  **4 GB** of vectors — fits on the 10 Gi PVC but motivates a managed vector DB at larger scale.
* Chat: if 5 % of users chat concurrently with 1 msg/30 s ⇒ ~17 req/s to Bedrock; check account quotas.

---

## 14. Trade-offs & Future Improvements

| Decision | Benefit | Cost / risk | Possible evolution |
|---|---|---|---|
| Synchronous REST between Java and Python | Simple, debuggable | Coupled latency; chat thread blocked up to 60 s read timeout | SSE/WebSocket streaming; SQS for ingestion |
| `@Async` in-memory executor for ingestion | No extra infrastructure | Lost work on pod crash; no backpressure beyond queue 100 | Transactional outbox + SQS/EventBridge |
| FAISS on a RWO PVC | Zero cost, fast exact search; multi-process safe (file lock + mtime reload) | Single-node affinity; per-process caches reload whole user indexes after another writer's change | Amazon OpenSearch Serverless (vector), pgvector in RDS, or EFS (RWX) |
| HS256 shared secret | Simple, one secret for Java + Python | Any holder of the secret can mint tokens | RS256/ES256 with JWKS; Cognito/Keycloak |
| JWT in browser storage (`tokenStorage`) | Simple SPA flow | XSS could exfiltrate tokens | httpOnly secure cookies + CSRF token, or BFF session |
| `MemorySaver` per process | No dependency | Memory lost on restart and not shared across workers/replicas — continuity still works because Java resends the history and the graph seeds a new thread from it | Postgres/Redis LangGraph checkpointer (optimization) |
| Fallback instead of circuit breaker | Simple | Still waits for timeouts when AI is down | Resilience4j circuit breaker + bulkhead + retry |
| Regex emergency guard | Deterministic, fast | False positives/negatives | Add a safety classifier model; Bedrock Guardrails |
| JSONB for analyses/sources | Flexible schema | Harder to query/aggregate | Normalise if analytics needed |
| No multi-tenancy (clinics) | Simpler | Not SaaS-ready | `tenant_id` + row-level security |

Other roadmap items: OCR (Amazon Textract) for scanned reports, streaming chat responses, doctor portal, FHIR
import/export, notifications (SNS/SES) for medication reminders, PII redaction before LLM calls, field-level
encryption for highly sensitive columns, OpenTelemetry tracing end-to-end.

---

## 15. Study Notes

* **System of record vs. compute service** — Java owns all relational data; Python is a compute service with its own
  derived data (vectors). Derived data can be rebuilt from the source (report files) — that is why deleting a report
  also deletes its vectors and why re-ingestion is safe.
* **Transactions and remote calls do not mix** — never hold a DB transaction across an HTTP call to a slow service.
  Pattern: short tx (read/validate) → remote call → short tx (write). See `ChatServiceImpl.sendMessage`.
* **After-commit events** — publishing an event that triggers async work must happen after commit, otherwise the
  worker may not see the row (or may process a row that is later rolled back).
* **Refresh-token rotation** — each refresh token is single-use; presenting a used token is a strong theft signal.
* **Owner-scoped queries** — returning 404 (not 403) for other users' objects prevents ID enumeration.
* **RAG = retrieval + grounding + citation** — metadata filters (here: physical per-user indexes) are the privacy
  boundary; never rely on the LLM to "not mention" other users' data.
* **Supervisor pattern** — a router picks one specialist; specialists use deterministic tools first, then the LLM only
  for phrasing. This makes outputs safer and testable with a mock LLM.
* **Defence in depth** — validation in UI, DTO, service, DB constraints; auth at edge (ALB/TLS), app (JWT), service
  (internal key), network (NetworkPolicy), cloud (IRSA least privilege).
* **12-factor config** — every setting is an environment variable with a safe local default; secrets are overridden in
  real environments.

---

## 16. Interview Questions (with Answers)

**Q1. Why split the backend into a Java service and a Python service instead of one monolith?**
A. Ecosystem fit (Spring Security/JPA/Flyway vs. LangChain/LangGraph/FAISS), independent scaling (AI is slow and
CPU/memory heavy), blast-radius isolation (AI is not internet-facing), and independent deployability. The cost is
network latency, a contract to maintain (snake_case ⇄ camelCase records) and distributed failure handling.

**Q2. How does the system prevent a patient from reading another patient's report?**
A. Every repository lookup is scoped by user id (`findByIdAndUserId`), returning 404 if not owned. In the AI service
`ensure_user_scope` checks the `user_id` against the caller identity, and FAISS indexes are physically separated per
user directory, so a similarity search cannot cross users.

**Q3. Explain the refresh-token design and why it hashes tokens.**
A. Refresh tokens are JWTs with a random `jti`; only their SHA-256 hash is stored, so a DB leak does not leak usable
tokens. Each refresh revokes the presented token and issues a new pair (rotation). If a revoked token is presented
again, all the user's tokens are revoked (reuse detection), and the event is audited.

**Q4. Why is `ReportServiceImpl.analyze` not annotated with `@Transactional`?**
A. It calls the AI service, which can take tens of seconds. Holding a DB connection that long exhausts the Hikari pool
under load. It uses `TransactionTemplate` for the short read and the upsert.

**Q5. What happens if the pod dies right after a report upload?**
A. The row is committed with `UPLOADED` (or `PROCESSING` if the async worker started), but the in-memory async task is
lost. The analyze endpoint will either re-ingest synchronously (if not `INDEXED`) or return 409 if stuck in
`PROCESSING`. A production fix is a transactional outbox + durable queue or a reaper job.

**Q6. How is double booking prevented under concurrency?**
A. Application checks (`ensureNoConflicts`) handle the common case; the partial unique index
`(doctor_id, start_time) WHERE status='SCHEDULED'` guarantees correctness when two transactions race, and the
resulting `DataIntegrityViolationException` is mapped to 409.

**Q7. How does the multi-agent graph decide which agent to run?**
A. `guard` first screens for emergencies with regexes. Then `IntentRouter` asks the LLM for a structured
`{intent, confidence, reasoning}`; if the LLM errors or returns invalid output, a weighted keyword classifier with a
deterministic tie-break order is used. LangGraph conditional edges route to `<intent>_agent`, then `finalize`.

**Q8. How would you make chat responses stream token-by-token?**
A. Use Bedrock `ConverseStream` via LangChain `.stream()`/`astream_events`, expose an SSE endpoint in FastAPI, proxy it
through Spring (`SseEmitter` or WebFlux) and nginx (`proxy_buffering off`), and persist the final message when the
stream completes.

**Q9. Why HS256 and what are the risks?**
A. Simplicity: one shared secret lets Python validate Java-issued tokens. Risk: any service holding the secret can mint
tokens. RS256/ES256 with a JWKS endpoint allows verification-only keys in downstream services.

**Q10. What is IRSA and why use it?**
A. IAM Roles for Service Accounts: a pod's Kubernetes service account is federated through the cluster OIDC provider to
an IAM role, giving short-lived, pod-scoped AWS credentials. No static keys in secrets; least privilege per workload
(backend-ai can call Bedrock, backend-java cannot).

**Q11. How do NetworkPolicies reduce risk here?**
A. A default-deny policy blocks all traffic; explicit rules allow only ALB→frontend/java, frontend→java, java→ai:8000,
java→RDS:5432, DNS, and HTTPS egress. A compromised frontend pod cannot reach the AI service or the database.

**Q12. How would you scale the vector store beyond a single node?**
A. Today several replicas already share one index safely on a single node (per-user `flock` + reload on
`store.json` change), but the EBS volume is ReadWriteOnce. Beyond one node, move to a shared/managed vector DB
(pgvector on RDS, OpenSearch Serverless vector collections) or EFS (RWX) — the existing `flock` locking carries
over to NFS-backed EFS; alternatively shard users across AI pods with consistent hashing.

**Q13. What makes the AI service testable without AWS?**
A. `AI_PROVIDER=mock` swaps in `MockChatModel` and `HashEmbeddings` through a single factory; agents rely on
deterministic tools; FAISS has a NumPy fallback. pytest runs fully offline in CI.

**Q14. How are errors standardised?**
A. Java returns RFC 7807 ProblemDetail (`type, title, status, detail, instance, errors?`) from both MVC and the security
layer. Python returns `{detail, request_id}`.

**Q15. Where would you add a circuit breaker and what would it change?**
A. Around `AiServiceClient` (Resilience4j). When the AI service is failing, calls short-circuit immediately to the
fallback instead of waiting for the 5 s connect / 60 s read timeouts, protecting Java's thread pool.

---

## 17. Practical Exercises

1. **Trace a request end-to-end.** Start the stack (`docker compose up -d --build`), log in as `demo@healthai.com`,
   send a chat message and find the matching log lines in `backend-java` (userId in MDC) and `backend-ai`
   (`X-Request-Id`, `Routed message` with `intent`/`method`).
2. **Break the AI service.** `docker compose stop backend-ai`, then (a) send a chat message — observe the fallback
   reply with `agent: "fallback"`; (b) upload a report — observe `FAILED`; (c) analyze — observe 503. Restart and
   analyze again — the report is re-ingested.
3. **Prove the race guard.** Write a small script that fires two `POST /appointments` for the same slot in parallel.
   Confirm one returns 201 and the other 409.
4. **Token reuse detection.** Call `/auth/refresh` twice with the same refresh token. The second call returns 401;
   query `audit_logs` for `TOKEN_REUSE_DETECTED` and verify all tokens for the user are revoked.
5. **Add a new agent.** Create `nutrition_agent` in `backend-ai/app/agents/`, register it in `build_agents`,
   `AGENT_NAMES`, router keywords and `AgentKey`; add a pytest for routing.
6. **Swap the storage strategy.** Run Java with `STORAGE_TYPE=s3` against a real or LocalStack bucket and confirm no
   code change is needed.
7. **Design exercise.** Replace `@Async` ingestion with a transactional outbox table polled by a scheduler that
   publishes to SQS; draw the new sequence diagram and list failure modes it fixes.
8. **Security review.** Explain what an attacker gains if `INTERNAL_API_KEY` leaks, and propose mitigations (mTLS via
   a service mesh, per-request signed tokens, NetworkPolicy already limiting reachability).
9. **Capacity planning.** Using Section 13.3, estimate PVC size and Bedrock token usage for 100 000 users; propose the
   migration path.
10. **Observability.** Add Micrometer Tracing with OTLP export in Java and OpenTelemetry in FastAPI so a single trace
    spans browser → Java → Python → Bedrock.
