# 13 — Interview Questions & Answers (HealthAI Platform)

> **172 questions** with concise answers, grouped by topic. Where possible, answers point to the concrete
> implementation in this repository so you can say *"in my project, I did X because Y"*. File paths are relative
> to the repo root. Practise answering aloud in 60–90 seconds, then open the referenced file to check yourself.

## Contents

| # | Section | Questions |
|---|---|---|
| 1 | [System design](#1-system-design) | Q1–Q12 |
| 2 | [Java & Spring Boot](#2-java--spring-boot) | Q13–Q24 |
| 3 | [Spring Security & JWT](#3-spring-security--jwt) | Q25–Q34 |
| 4 | [JPA & PostgreSQL](#4-jpa--postgresql) | Q35–Q44 |
| 5 | [React](#5-react) | Q45–Q54 |
| 6 | [REST / API design](#6-rest--api-design) | Q55–Q62 |
| 7 | [Docker & Kubernetes](#7-docker--kubernetes) | Q63–Q74 |
| 8 | [Terraform & AWS](#8-terraform--aws) | Q75–Q84 |
| 9 | [CI/CD](#9-cicd) | Q85–Q92 |
| 10 | [GenAI fundamentals](#10-genai-fundamentals) | Q93–Q102 |
| 11 | [Amazon Bedrock](#11-amazon-bedrock) | Q103–Q110 |
| 12 | [RAG](#12-rag) | Q111–Q120 |
| 13 | [LangChain](#13-langchain) | Q121–Q128 |
| 14 | [LangGraph](#14-langgraph) | Q129–Q136 |
| 15 | [Agentic AI](#15-agentic-ai) | Q137–Q144 |
| 16 | [Healthcare compliance & security](#16-healthcare-compliance--security) | Q145–Q154 |
| 17 | [Behavioral & scenario (tied to this project)](#17-behavioral--scenario-tied-to-this-project) | Q155–Q164 |
| 18 | [Coding / whiteboard](#18-coding--whiteboard) | Q165–Q172 |

---

## 1. System design

**Q1. Describe the HealthAI architecture in one minute.**
A React SPA served by nginx talks only to a Spring Boot API (`/api/v1`). The API owns auth, PostgreSQL data
(Flyway), file storage (local or S3) and calls a Python FastAPI AI service internally with an
`X-Internal-Api-Key`. The AI service runs a LangGraph multi-agent workflow with RAG over per-user FAISS indexes,
using Amazon Bedrock (Claude 3 Sonnet + Titan embeddings) or a deterministic mock. On AWS it runs on EKS behind an
ALB, with RDS, S3, Secrets Manager, KMS and CloudWatch, provisioned by Terraform and deployed by GitHub Actions.

**Q2. Why split Java and Python services instead of one monolith?**
Each language plays to its ecosystem: Spring for transactional business logic, security and persistence; Python
for LangChain/LangGraph/FAISS. They scale differently (AI is CPU/memory and latency heavy), fail independently
(Java degrades gracefully when AI is down) and can be deployed separately. Cost: a network hop and a contract to
maintain (`CONTRACT.md`, snake_case ↔ camelCase mapping in `client/dto`).

**Q3. Why doesn't the browser call the AI service directly?**
Single entry point for authN/authZ, auditing and persistence of chat history; the AI service stays private
(ClusterIP + NetworkPolicy allowing only `backend-java`); internal API key never leaves the cluster; the Java layer
can apply fallbacks and rate limits.

**Q4. How does report upload → AI indexing work, and why asynchronously?**
`ReportServiceImpl` validates type, size and magic bytes, stores the file, saves `UPLOADED`, and publishes
`ReportUploadedEvent`. `ReportIngestionService` handles it `@Async` on `@TransactionalEventListener(AFTER_COMMIT)`,
sets `PROCESSING`, calls `/ai/v1/documents/ingest` outside any DB transaction, then sets `INDEXED` or `FAILED`.
The UI polls every 5 s while pending. Async keeps upload latency low and avoids holding DB connections during
slow embedding calls.

**Q5. How would you scale the AI service beyond one node?**
Today FAISS lives on an RWO EBS volume, so replicas are pinned to one node (podAffinity). On that node several
replicas and uvicorn workers already share the index safely (per-user `flock` for writes, reload when
`store.json` changes; chat memory reseeds from the history Java sends). Beyond one node: EFS (RWX);
hydrate per-replica indexes from the S3 snapshots already written by `vector_store.py`; move vectors to a shared
store (pgvector on RDS, OpenSearch Serverless, Bedrock Knowledge Bases); shard by user id with consistent hashing.

**Q6. What are the main failure modes and how does the system degrade?**
AI down → Java returns a friendly fallback chat reply (`AiServiceClient.chat`), ingestion marks reports `FAILED`,
analysis returns 503. LLM routing failure → keyword router. Invalid JSON from LLM → heuristic report analyzer.
DB down → readiness fails, pod removed from ALB. Token expiry → transparent refresh.

**Q7. How do you prevent double-booking a doctor's slot?**
Two layers: `AppointmentServiceImpl.ensureNoConflicts` checks overlaps in a transaction, and the DB enforces a
**partial unique index** `uk_appointments_doctor_slot_active ON appointments(doctor_id, start_time) WHERE
status='SCHEDULED'`. A race that passes the app check hits the constraint; the `DataIntegrityViolationException`
is translated to 409.

**Q8. How is multi-tenancy / user isolation enforced?**
Every Java query is scoped by the authenticated principal id; the AI service receives `user_id` and checks it
against `X-User-Id`/JWT (`ensure_user_scope`); FAISS keeps a **separate index directory per user** and also
filters results by `user_id` metadata; LangGraph memory threads are `"<user_id>:<session_id>"`.

**Q9. Where is state kept and what is ephemeral?**
Durable: PostgreSQL (all domain data, chat history, audit logs), S3/local disk (report files), FAISS on PVC +
S3 snapshots. Ephemeral: LangGraph `MemorySaver` (in-process; rebuilt from the history Java sends), React Query
cache, JWT access tokens.

**Q10. What would you change for 100× traffic?**
Horizontal scale of Java (HPA already), connection pooling sizing / RDS Proxy, read replicas for analytics,
shared vector store, Bedrock provisioned throughput or cross-region inference, response streaming, caching
(doctor lists, slots), queue-based ingestion (SQS) instead of in-process `@Async`, Karpenter for nodes, CDN
(CloudFront) for static assets.

**Q11. Why REST between Java and Python and not gRPC or a queue?**
REST/JSON is simple, debuggable and matches FastAPI/Spring tooling; request/response chat needs synchronous
semantics. A queue would suit ingestion (retry, back-pressure) and is a good next step; gRPC would help only with
high call volume or streaming contracts.

**Q12. How are cross-cutting concerns handled?**
Errors: RFC 7807 `ProblemDetail` (`GlobalExceptionHandler`) and a uniform `{detail, request_id}` body in Python.
Observability: MDC `userId` in Java logs, `X-Request-Id` propagation in Python, Actuator/Prometheus, Container
Insights. Audit: `AuditService` writes `audit_logs` (login, token reuse, etc.). Security headers at nginx and
Spring.

---

## 2. Java & Spring Boot

**Q13. Explain the layering used in `backend-java`.**
`controller` (HTTP, validation) → `service` interfaces + `service/impl` (business rules, transactions) →
`repository` (Spring Data JPA) → `domain/entity`. `dto` records and `mapper` classes keep entities out of the API.
`client` for outbound HTTP, `storage` for files, `security`, `config`, `exception`, `audit`.

**Q14. Why Java records for DTOs?**
Immutable, concise, auto `equals/hashCode/toString`, great with Jackson and Bean Validation; they make the API
contract explicit and prevent leaking JPA lazy proxies.

**Q15. Why inject `java.time.Clock` into services?**
Deterministic tests (fixed clock for "upcoming" logic, token expiry, slot generation) and a single source of time
(UTC); `AppointmentServiceImpl`, `AuthServiceImpl`, `JwtService` all use it.

**Q16. What does `@TransactionalEventListener(phase = AFTER_COMMIT)` give you over `@EventListener`?**
The listener runs only if the publishing transaction commits — so ingestion never starts for a report row that was
rolled back, and the async thread can read the committed row.

**Q17. Pitfalls of `@Async`?**
Self-invocation bypasses the proxy; exceptions are lost unless handled (`AsyncUncaughtExceptionHandler` in
`AsyncConfig`); unbounded pools (here core 2, max 8, queue 100); no transaction propagation to the async thread
(hence `TransactionTemplate` in `ReportIngestionService`); work is lost on crash (a queue would be durable).

**Q18. How does `@ConditionalOnProperty` select storage?**
`S3FileStorageService` is active when `app.storage.type=s3`; the local implementation otherwise. Both implement
`FileStorageService` — the Strategy pattern selected by configuration, no `if` statements in business code.

**Q19. What is `spring.jpa.open-in-view: false` and why set it?**
Disables keeping the Hibernate session open during view rendering/serialization. Prevents hidden lazy-loading
queries in controllers and long-held DB connections; forces DTO mapping inside transactional services.

**Q20. How are errors returned?**
`GlobalExceptionHandler` maps `ApiException` subclasses (404, 409, 400…), validation errors (with `errors[]`),
auth exceptions and `DataIntegrityViolationException` to `ProblemDetail`; `server.error.include-message: never`
avoids leaking internals.

**Q21. How does the Java service call the AI service and handle timeouts?**
`RestClient` bean (`RestClientConfig`) with base URL, connect timeout (5 s) and read timeout (60 s) and a default
`X-Internal-Api-Key` header. `AiServiceClient` catches `RestClientException` and returns fallbacks / throws
`AiServiceUnavailableException` (503) depending on the operation.

**Q22. How does graceful shutdown work on Kubernetes?**
`server.shutdown: graceful` stops accepting new requests and waits for in-flight ones; the pod's `preStop: sleep 10`
gives the ALB and endpoints time to deregister; `terminationGracePeriodSeconds: 45`; `AsyncConfig` waits up to
30 s for queued tasks.

**Q23. What do liveness and readiness groups in Actuator do?**
`/actuator/health/liveness` reports if the app is alive (restart if not); `/actuator/health/readiness` reports if it
can serve traffic (removed from Service/ALB if not). Enabled via `management.endpoint.health.probes.enabled`.

**Q24. How do you test Spring code at different levels here?**
Pure unit tests with Mockito (`AppointmentServiceTest`, `MedicationServiceTest`, `AnalyticsServiceTest`), web-layer
tests (`AuthControllerTest`), HTTP client tests (`AiServiceClientTest`), and a full context test
(`HealthAiApplicationTests`) with a test profile (`application-test.yml`).

---

## 3. Spring Security & JWT

**Q25. Walk through the security filter chain.**
CSRF disabled, CORS from `CORS_ALLOWED_ORIGINS`, `STATELESS` sessions, form/basic/logout disabled; `OPTIONS` and
public paths (`/api/v1/auth/**`, Swagger, health, prometheus) permitted; `/api/v1/admin/**` needs `ROLE_ADMIN`;
everything else authenticated. `JwtAuthenticationFilter` runs before `UsernamePasswordAuthenticationFilter`;
`RestAuthenticationEntryPoint` returns 401/403 ProblemDetails.

**Q26. Why is CSRF disabled and is that safe?**
Tokens are sent in the `Authorization` header, not cookies, so a cross-site request can't attach them
automatically. If refresh tokens moved to cookies, CSRF protection (SameSite + token/header check) would be needed
for that endpoint.

**Q27. What claims are in the tokens and why `type`?**
`sub` (user UUID), `email`, `role`, `type` (`access`|`refresh`), `iss=healthai-platform`, `iat`, `exp`, `jti`.
`type` prevents using a long-lived refresh token as an access token (`JwtService.parse` checks it; Python also
requires `type=access`).

**Q28. Explain refresh token rotation and reuse detection.**
Refresh tokens are JWTs whose SHA-256 hash is stored in `refresh_tokens`. Each `/auth/refresh` revokes the
presented token and issues a new pair. If a revoked token is presented again, it's likely stolen — the service
revokes **all** of the user's tokens and audits `TOKEN_REUSE_DETECTED`.

**Q29. Why hash refresh tokens in the DB?**
A DB leak wouldn't yield usable tokens (like passwords). SHA-256 is sufficient because tokens are high-entropy
random JWTs (no need for slow hashing).

**Q30. HS256 vs RS256 — why HS256 here and when would you switch?**
HS256 with a shared secret is simple and both Java and Python verify tokens. Downside: every verifier can also
mint tokens. With more services or third parties, use RS256/ES256 with a JWKS endpoint so verifiers only hold
public keys.

**Q31. How is the JWT key validated?**
`JwtService` base64-decodes `JWT_SECRET` and refuses to start if < 32 bytes (256 bits). Terraform generates 48
random bytes. Python derives the same key (`jwt_signing_key`).

**Q32. How does logout work with stateless JWTs?**
`/auth/logout` revokes the refresh token; the access token remains valid until expiry (15 min). For immediate
revocation you'd add a denylist (by `jti`) or very short access TTLs.

**Q33. How are passwords stored?**
BCrypt with strength 10 (`BCryptPasswordEncoder(10)`), via `DaoAuthenticationProvider` + `CustomUserDetailsService`.
Emails are normalised to lowercase.

**Q34. How does the frontend avoid a refresh storm?**
`axiosClient.js` single-flight: first 401 refreshes; concurrent 401s queue and replay with the new token. This is
essential with reuse detection — parallel refreshes would look like theft and log the user out.

---

## 4. JPA & PostgreSQL

**Q35. Why UUID primary keys?**
Globally unique without coordination, safe to expose in URLs (not guessable sequences), easy merging across
environments. Cost: larger indexes and random insertion order (UUIDv7 would improve locality).
`BaseEntity` uses `GenerationType.UUID`; SQL defaults use `gen_random_uuid()` (pgcrypto).

**Q36. Why `timestamptz` and UTC everywhere?**
Unambiguous instants; Hibernate `jdbc.time_zone: UTC`, Jackson UTC. The frontend formats in local time.

**Q37. Explain the `equals/hashCode` in `BaseEntity`.**
Equality by id, using `Hibernate.getClass` to handle proxies; `hashCode` is class-based so it stays stable before
and after the id is assigned (safe in `HashSet`s).

**Q38. Give an example of an index designed for a query.**
`idx_health_metrics_user_type_recorded (user_id, metric_type, recorded_at DESC)` serves "latest readings of type X
for user Y" and trend queries — equality columns first, then the range/sort column.

**Q39. What is a partial index and where is it used?**
An index with a `WHERE` predicate. `uk_appointments_doctor_slot_active` enforces uniqueness only for
`SCHEDULED` appointments, so cancelled slots can be rebooked.

**Q40. How do Flyway migrations work and what are the rules?**
Versioned scripts `V1__…`, `V2__…` (schema, `db/migration`) and `V3__…` (demo data, `db/sample-data`) applied in
order and recorded with checksums in `flyway_schema_history`. The demo-data location is only included locally/in
dev — the `aws` profile and prod overlay (`FLYWAY_LOCATIONS=classpath:db/migration`) run schema only. Never edit
an applied migration — add a new one. Hibernate `ddl-auto: none` (Flyway owns
the schema).

**Q41. Why store chat `sources` as JSONB?**
Variable-shaped citation lists that are read with the message and rarely queried relationally. JSONB is
compact, indexable (GIN) if needed, and avoids a join table.

**Q42. What is the N+1 problem and how do you avoid it?**
Loading a list then lazily loading an association per row. Fix with fetch joins / `@EntityGraph`, batch fetching,
or DTO projections; `open-in-view: false` makes such issues visible.

**Q43. How would you find a slow query in production here?**
RDS parameter `log_min_duration_statement=1000` logs > 1 s queries to CloudWatch; `pg_stat_statements` is
preloaded; Performance Insights shows top SQL; then `EXPLAIN (ANALYZE, BUFFERS)`.

**Q44. How is connection pooling configured?**
HikariCP `maximum-pool-size` 10 (`DB_POOL_SIZE`, 20 in the `aws` profile), `minimum-idle` 2, 10 s connection
timeout. Size pools so `replicas × pool ≤ max_connections` (alarm at 150 connections on RDS).

---

## 5. React

**Q45. How is the React app structured?**
`api/` (axios + per-resource modules), `context/` (Auth, ColorMode), `hooks/` (queryKeys, useNotify, useDebounce,
useDocumentTitle), `components/` by feature, `pages/` (lazy-loaded), `theme/`, `utils/`, `test/`.

**Q46. Why React Query and not Redux?**
Almost all state is server state; React Query handles caching, dedupe, retries, polling, invalidation. The only
global client state (auth, theme) lives in Context.

**Q47. How does `ProtectedRoute` work?**
Reads `isAuthenticated`/`role` from `useAuth`; redirects to `/login` with `state.from` or to `/` if the role isn't
allowed; renders `children` or `<Outlet/>`. It's UX only — the API enforces security.

**Q48. How are query keys organised and why?**
`hooks/queryKeys.js` factory with hierarchical arrays (`['analytics','trends',type,days]`) so
`invalidateQueries({queryKey:['analytics']})` refreshes all analytics data after logging a metric.

**Q49. How does the Reports page know when indexing completes?**
`refetchInterval` callback returns 5000 ms while any report is `UPLOADED`/`PROCESSING`, otherwise `false`.

**Q50. How does chat show the user's message immediately?**
Optimistic `setQueryData` appends a temporary `USER` message before calling the API; on success the reply is
appended and the query invalidated to sync with the server.

**Q51. How are forms validated?**
react-hook-form + zod (`zodResolver`) for complex forms (cross-field `.refine` for password confirmation,
conditional diastolic for BP, end ≥ start date, `useFieldArray` for dose times); simple controlled state for tiny
dialogs. Server ProblemDetail errors shown via `getErrorMessage`.

**Q52. How do you render LLM markdown safely?**
`MarkdownText.jsx` parses a small markdown subset into React elements — no `dangerouslySetInnerHTML` — so injected
HTML/script renders as text.

**Q53. How is responsiveness handled?**
MUI breakpoints: permanent drawer on `md+`, temporary drawer below; chat sessions inline vs drawer; full-screen
dialogs on `xs`; responsive `Grid`/`sx` values; `responsiveFontSizes`.

**Q54. How do you test components that use MUI media queries and recharts in jsdom?**
`setupTests.js` polyfills `matchMedia`, `ResizeObserver` and `scrollIntoView`; individual tests override
`matchMedia` (ChatPage forces desktop). `renderWithProviders` injects a mock `AuthContext`, QueryClient
(`retry:false`), theme, snackbar and `MemoryRouter`.

---

## 6. REST / API design

**Q55. How are resources and verbs designed?**
Nouns (`/reports`, `/appointments`, `/medications/{id}/intakes`), `POST` create (201), `GET` read, `PUT` full update,
`DELETE` (204), and `PATCH` for state transitions (`/appointments/{id}/cancel`, `/reschedule`). Versioned base
path `/api/v1`.

**Q56. Why model cancel/reschedule as sub-resource actions?**
They're domain transitions with rules (only `SCHEDULED` future appointments) and side effects, not arbitrary field
edits; explicit endpoints make intent and authorization clear.

**Q57. What's RFC 7807 and why use it?**
Standard `application/problem+json` body `{type,title,status,detail,instance}` plus extension `errors[]`. Clients
(see `getErrorMessage`) handle all errors uniformly.

**Q58. How are long-running operations exposed?**
Upload returns 201 immediately with `status: UPLOADED`; clients poll `GET /reports` (status machine
`UPLOADED→PROCESSING→INDEXED|FAILED`). Analysis is synchronous with a 120 s client timeout. Alternatives: 202 +
`Location` of a job resource, webhooks, SSE.

**Q59. How is pagination specified?**
`?page=0&size=20` returning `{content[], page, size, totalElements, totalPages}` (`PageResponse` DTO).

**Q60. How do you handle casing differences between services?**
Public API camelCase; Python snake_case; Java client DTOs (`client/dto/Ai*`) map snake_case on the wire.

**Q61. How would you make booking idempotent?**
Accept an `Idempotency-Key` header, store key → response for a TTL; replays return the stored result. The DB unique
index already prevents double-booking at the data level.

**Q62. How is the API documented?**
springdoc OpenAPI: `/v3/api-docs` and `/swagger-ui.html` (`OpenApiConfig`); FastAPI auto-docs on the AI service.

---

## 7. Docker & Kubernetes

**Q63. What makes the Dockerfiles production-grade?**
Multi-stage builds (small runtime images), non-root users (nginx uid 101, apps uid 10001), `.dockerignore`,
`HEALTHCHECK`, deterministic installs (`npm ci` when a lockfile exists).

**Q64. How does the nginx image use environment variables?**
`nginx.conf` is copied to `/etc/nginx/templates/default.conf.template`; the official entrypoint runs `envsubst`
for `${NGINX_PORT}` and `${BACKEND_URL}` at startup.

**Q65. Why does nginx listen on 8080 in Kubernetes?**
The container runs as non-root with all capabilities dropped, so it can't bind ports < 1024; the Service maps
80 → 8080.

**Q66. Explain the three probes on backend-java.**
Startup (`/actuator/health/liveness`, up to 3 min for Flyway/JVM) gates the others; liveness restarts a hung JVM;
readiness (`/actuator/health/readiness`) controls traffic.

**Q67. Why `maxUnavailable: 0` and `maxSurge: 1`?**
Rolling updates never reduce capacity below desired; one extra pod at a time.

**Q68. What does the HPA scale on, and what's required?**
CPU 70 %/memory 80 % for Java, CPU 65 % for AI, with stabilization windows to avoid flapping. Requires
metrics-server, which `scripts/deploy-aws.sh` installs via Helm (nodes themselves don't autoscale — no Cluster
Autoscaler/Karpenter yet).

**Q69. What do the NetworkPolicies enforce?**
Default deny all; DNS allowed; ALB/VPC → frontend and backend-java; frontend → java; java → ai, RDS (5432), 443;
ai → 443. Enforced by the VPC CNI network-policy feature.

**Q70. Why a PodDisruptionBudget?**
Keeps a minimum number of pods available during voluntary disruptions (node drains/upgrades). Prod
`backend-java` keeps ≥ 2.

**Q71. Kustomize base vs overlay vs component?**
Base: shared manifests. Overlays: environment-specific patches (dev/prod). Component: optional reusable feature
(External Secrets) that adds resources and deletes the template Secret, included only by prod.

**Q72. Why `configMapGenerator`?**
Hash-suffixed names → config change triggers a rollout; old ReplicaSets keep old config for clean rollbacks.

**Q73. Which pod security settings are applied?**
`runAsNonRoot`, fixed UID/GID, `readOnlyRootFilesystem`, `allowPrivilegeEscalation: false`, drop ALL caps, seccomp
`RuntimeDefault`, no SA token for frontend; namespace PSA `enforce: baseline`, `warn/audit: restricted`.

**Q74. Why does `backend-ai` use pod affinity to itself?**
Its FAISS PVC is ReadWriteOnce EBS; all replicas must run on the node that mounts it. They can share it safely
because `vector_store.py` serialises writes with a per-user `flock` and reloads indexes changed by other processes.

---

## 8. Terraform & AWS

**Q75. How is the Terraform code organised?**
Root module wiring eight modules (vpc, eks, rds, s3, ecr, secrets, iam, observability), per-env `tfvars`,
`default_tags` including `DataClass=PHI`, optional S3+DynamoDB remote state.

**Q76. Explain the VPC design.**
Per AZ: /20 private (nodes/pods), /24 public (ALB/NAT), /24 database (isolated). Single NAT in dev, per-AZ in prod.
S3 gateway endpoint. Flow logs to CloudWatch. Subnet tags for LB Controller discovery.

**Q77. What is IRSA and how is it configured here?**
IAM Roles for Service Accounts: EKS OIDC provider + role trust on `system:serviceaccount:healthai:<sa>` and
`aud=sts.amazonaws.com`; SA annotated with the role ARN. Roles: backend-ai (Bedrock + S3), backend-java (S3 +
secrets), external-secrets (secrets read).

**Q78. Why `manage_master_user_password = true` for RDS?**
RDS generates and rotates the password in Secrets Manager (KMS-encrypted); it never appears in Terraform state or
code. ESO syncs it to the pod.

**Q79. How is data encrypted at rest?**
Dedicated KMS CMKs with rotation for RDS (storage, Performance Insights, master secret), S3 (default SSE-KMS with
bucket keys — report objects and FAISS snapshots inherit it; the app sets no per-object encryption) and Secrets
Manager; encrypted gp3 EBS; ECR KMS; EKS secrets envelope encryption.

**Q80. What does the S3 bucket policy enforce?**
Deny any request without TLS (`aws:SecureTransport=false`) and with TLS < 1.2; plus public access block,
ownership enforced, versioning, lifecycle tiering (`reports/` → IA/Glacier IR, noncurrent-version expiry for
`reports/` and `faiss-index/`).

**Q81. Why immutable ECR tags?**
A tag (git SHA) always refers to the same image → reproducible deploys and trustworthy rollbacks; CI checks
existence and skips rebuilds.

**Q82. How are EKS permissions granted to CI?**
EKS Access Entries (`aws_eks_access_entry` + `AmazonEKSClusterAdminPolicy` association) for the GitHub Actions role,
instead of editing `aws-auth`.

**Q83. Why IMDSv2 with hop limit 1 on nodes?**
Prevents pods from reaching instance metadata (and the node role), forcing least-privilege IRSA.

**Q84. What does the observability module create?**
App and audit log groups (audit ≥ 365 days), SNS topic (+ email), four RDS alarms (CPU, free storage, memory,
connections) and a dashboard combining RDS, Container Insights metrics and a Logs Insights error query.

---

## 9. CI/CD

**Q85. What does CI run?**
Java `mvnw verify`, Python ruff + pytest with coverage (mock provider), frontend lint/test/build, Terraform
fmt/validate, kustomize + kubeconform for every overlay, Docker builds for all services, compose config check.

**Q86. How does CD authenticate to AWS without secrets?**
GitHub OIDC (`id-token: write`) + `configure-aws-credentials` assuming a role whose trust policy restricts `sub`
to this repo's `main`, `v*` tags or GitHub environments.

**Q87. Describe the CD flow.**
Per-service matrix: check if the SHA tag exists → build → Trivy SARIF → Trivy CRITICAL gate → push. Then reusable
`deploy-env.yml` for dev; prod only on `v*` tags or manual dispatch, gated by the `prod` environment's required
reviewers.

**Q88. What happens inside `deploy-env.yml`?**
OIDC → kubeconfig → `render-k8s.sh` (placeholders + image tags) → `kubectl apply --dry-run=server` → apply →
rollout status → rollback on failure → in-cluster smoke test → upload rendered manifests.

**Q89. How do rollbacks work?**
Automatic `kubectl rollout undo` on failed rollouts; manual redeploy of an earlier SHA/tag (images immutable and
present); Flyway roll-forward for schema.

**Q90. Why scan images before pushing?**
Vulnerable images never land in the registry; SARIF goes to GitHub code scanning for triage; `ignore-unfixed`
avoids blocking on issues without patches.

**Q91. What other security automation exists?**
CodeQL (Java, Python, JS/TS, Actions) with `security-extended`, Checkov for Terraform/Kubernetes, Dependabot for
Maven, pip, npm, Docker, Actions and Terraform with grouped updates.

**Q92. How would you add a staging environment?**
`environment` validation already allows `staging`: add `envs/staging.tfvars`, `overlays/staging`, a GitHub
`staging` environment with variables, and a `deploy-staging` job between dev and prod.

---

## 10. GenAI fundamentals

**Q93. What is a token and why does it matter?**
The unit of text a model processes (~¾ of an English word). It determines cost, latency and whether content fits
the context window.

**Q94. What are embeddings?**
Dense vectors representing semantic meaning; similar texts have high cosine similarity. Used here for retrieval
(Titan Embeddings V2; hash embeddings in mock mode).

**Q95. Temperature and why 0.2 here?**
Controls sampling randomness. Low temperature (`llm_temperature=0.2`) favours consistent, factual medical
answers and reliable JSON.

**Q96. What is hallucination and how does this project reduce it?**
Confident but unsupported output. Mitigations: RAG with numbered sources and a "not found" answer when no context;
deterministic tools provide FACTS to the LLM; structured-output validation with heuristic fallback; disclaimers.

**Q97. Prompt engineering techniques used?**
Role/system prompts per agent, explicit sections (`USER MESSAGE`, `FACTS`, `DOCUMENT CONTEXT`), JSON-only
instructions with schemas, few constraints like "cite [n]", low temperature.

**Q98. Structured output — how is it obtained?**
`llm.with_structured_output(_LLMRoute)` (tool-calling) for routing; fallback JSON parsing (`parse_route_json`,
`extract_json_object`) and Pydantic validation.

**Q99. Fine-tuning vs RAG vs prompting?**
Prompting: cheapest, behaviour shaping. RAG: inject fresh/private knowledge with citations — right choice for
per-user reports. Fine-tuning: style/format or domain adaptation, costly, doesn't solve private per-user data.

**Q100. What is a context window and how do you manage it?**
Max tokens per request. Managed by `RAG_TOP_K=4`, chunk size 1000, `MAX_REPORT_CHARS=15000` for analysis, and a
bounded history (`max_history=6` messages in agents).

**Q101. How do you evaluate an LLM feature?**
Golden datasets (routing accuracy, retrieval hit@k, faithfulness to sources), human review for safety, automated
checks (JSON validity, disclaimer present), online metrics (latency, fallback rate, thumbs up/down).

**Q102. Why provide a mock LLM?**
Deterministic offline tests and CI without AWS credentials or cost; local development; reproducible demos.

---

## 11. Amazon Bedrock

**Q103. What is Amazon Bedrock?**
A managed service offering foundation models (Anthropic, Amazon Titan, Meta, etc.) via a unified API, with data
not used to train base models, VPC/IAM integration and features like Guardrails and Knowledge Bases.

**Q104. Which models and APIs does this project use?**
Claude 3 Sonnet (`anthropic.claude-3-sonnet-20240229-v1:0`) via LangChain `ChatBedrockConverse` (Converse API) and
Titan Text Embeddings V2 (`amazon.titan-embed-text-v2:0`) via `BedrockEmbeddings`. `bedrock_client.py` shows raw
`invoke_model` with the Anthropic Messages body.

**Q105. `InvokeModel` vs `Converse`?**
`InvokeModel` takes a model-specific JSON body; `Converse` is a unified message API across models (tools, system
prompts) — easier model swapping.

**Q106. How are throttling and transient errors handled?**
`bedrock_client.py`: retry `ThrottlingException`, `ServiceUnavailableException`, `ModelTimeoutException`, etc. with
jittered exponential backoff; LangChain path uses botocore `adaptive` retry mode.

**Q107. How is Bedrock access secured?**
IRSA role for the `backend-ai` SA only, `bedrock:InvokeModel*` restricted to the two model ARNs; model access
enabled per account/region; NetworkPolicy egress 443.

**Q108. How would you control Bedrock cost?**
Smaller model for routing (Haiku), cap `max_tokens`, trim context, cache embeddings (index once), monitor
`AWS/Bedrock` token metrics, budgets/alerts, provisioned throughput only for steady high volume.

**Q109. What are Bedrock Guardrails and where would they fit?**
Configurable filters for harmful content, denied topics, PII redaction and grounding checks, applied to
input/output. They'd complement the regex safety guard and disclaimers.

**Q110. Bedrock Knowledge Bases vs this custom RAG?**
KB is managed ingestion/chunking/vector store/retrieval. Custom gives control over per-user isolation, chunk
metadata, offline mocks and cost; KB reduces operational burden. A capstone compares both.

---

## 12. RAG

**Q111. Walk through ingestion.**
`loader.py` extracts per-page text → `chunker.py` (`RecursiveCharacterTextSplitter` 1000/150, metadata user,
document, title, page, chunk index) → embeddings → `FaissVectorStore.add_document` (replace previous version,
persist JSON + index under a per-user `flock`, optional S3 snapshot).

**Q112. Walk through query.**
`Retriever.retrieve(user_id, question, k)` → cosine search in the user's index, filter by user/document and
`min_score` → numbered context `[1] Title, page N` → LCEL prompt | LLM | parser → answer + `sources`
(document_id, title, page, snippet, score).

**Q113. Why cosine similarity with `IndexFlatIP`?**
Vectors are L2-normalised, so inner product = cosine; exact search is fine for per-user small indexes;
`IndexIDMap2` allows deletion by id.

**Q114. Why not LangChain's FAISS wrapper?**
It pickles the docstore — unsafe to load from shared storage (arbitrary code execution); custom store uses JSON
metadata, per-user directories and locks.

**Q115. Chunk size and overlap trade-offs?**
Large chunks: more context, less precision, more tokens. Small: precise but fragmented. Overlap preserves
continuity across boundaries (150 chars here).

**Q116. How are citations produced and shown?**
Context blocks are numbered; the prompt asks the model to cite `[n]`; `sources` are returned and persisted in
JSONB; the UI shows them under "Show N sources" with % match.

**Q117. What if nothing relevant is retrieved?**
The pipeline returns `NO_CONTEXT_ANSWER` instead of calling the LLM — avoids ungrounded answers.

**Q118. How would you improve retrieval quality?**
Hybrid BM25 + vector, re-ranking (cross-encoder or Bedrock rerank), query rewriting, metadata filters (report type,
date), semantic chunking, evaluation-driven tuning of k and thresholds.

**Q119. How is a deleted report removed from RAG?**
Java calls `DELETE /ai/v1/documents/{id}?user_id=`; the store removes chunk ids from the index and records, then
persists — "right to delete" for PHI.

**Q120. How do you test RAG deterministically?**
Mock hash embeddings + mock LLM; tests for chunk metadata (`test_chunker.py`), add/search/delete/isolation
(`test_vector_store.py`), pipeline answers/sources (`test_rag_pipeline.py`).

---

## 13. LangChain

**Q121. What is LCEL?**
LangChain Expression Language: compose runnables with `|` (`prompt | llm | StrOutputParser()`), giving
invoke/batch/stream/async uniformly.

**Q122. Which LangChain components are used?**
`ChatPromptTemplate`, `MessagesPlaceholder`, `StrOutputParser`, message classes, `Document`, text splitters,
`@tool`, `BaseChatModel`/`Embeddings` abstractions, `langchain_aws` integrations.

**Q123. How does `MessagesPlaceholder` help?**
Injects prior conversation turns into the prompt (`history`) between the system message and the current input.

**Q124. Why define tools with `@tool` if agents call them directly?**
They're typed, documented and ready for `llm.bind_tools(...)`, but calling them deterministically keeps behaviour
predictable and works with the mock model.

**Q125. How does `with_structured_output` work?**
Binds a Pydantic schema as a tool/function; the model returns arguments that are parsed into the schema. Fallback
to JSON prompting if unsupported.

**Q126. How do you swap providers without touching business code?**
`providers.py` is the single factory returning `BaseChatModel`/`Embeddings` for `mock` or `bedrock`; everything
else depends on the abstractions.

**Q127. How do you handle LLM exceptions in chains?**
Wrap invocation, log, and raise domain errors (`AIProviderError`) mapped to HTTP codes, or fall back (router
keywords, heuristic analysis).

**Q128. LangChain vs calling the SDK directly?**
LangChain adds abstractions, integrations and composition; raw SDK (`bedrock_client.py`) gives full control and
fewer dependencies. This project uses both to teach the difference.

---

## 14. LangGraph

**Q129. What is LangGraph?**
A library for building stateful, multi-step LLM workflows as graphs (nodes, edges, conditional routing) with
persistence/checkpointing and human-in-the-loop.

**Q130. Describe this project's graph.**
`START → guard → (emergency ? finalize : router) → one of five agents → finalize → END`. Compiled with
`MemorySaver`.

**Q131. What's in the state and what's a reducer?**
`AgentState` TypedDict: `messages` (with `add_messages` reducer that appends), `user_id`, `session_id`, `input`,
`intent`, `agent`, `route_method`, `is_emergency`, `red_flags`, `reply`, `sources`, `data`, `disclaimer`. Reducers
define how node outputs merge into state.

**Q132. How do conditional edges work here?**
`add_conditional_edges("guard", lambda s: "finalize" if s["is_emergency"] else "router")` and from `router` by
`s["agent"]` to the matching node.

**Q133. What does the checkpointer do?**
Persists state per `thread_id` (`"<user>:<session>"`), so messages accumulate across turns. `MemorySaver` is
in-memory: lost on restart and not shared between workers/replicas — Java sends history with every request, and a
process with no checkpoint for the thread seeds it from that (and a stale checkpoint is replaced via
`RemoveMessage(REMOVE_ALL_MESSAGES)`), so any replica can continue the conversation.

**Q134. How would you make memory durable?**
Use a Postgres/Redis checkpointer, keyed by the same thread id, with retention policies for PHI.

**Q135. Why put the safety guard as a graph node?**
It runs before any LLM call, deterministically, can short-circuit the graph, and is easy to test independently.

**Q136. How would you add human-in-the-loop?**
Use LangGraph interrupts before a sensitive node (e.g. booking), persist state, surface a confirmation to the
user/clinician, then resume with the approval.

---

## 15. Agentic AI

**Q137. What is an "agent" in this codebase?**
A specialist class (`BaseAgent` subclass) that gathers facts with deterministic tools and retrieval, then asks the
LLM to compose a friendly answer from those facts.

**Q138. Supervisor vs swarm vs single agent?**
Supervisor (used here): a router picks one specialist — predictable and testable. Swarm/hand-offs: agents pass
control — flexible but harder to bound. Single agent with many tools: simpler, but prompt/tool selection degrades
as scope grows.

**Q139. How does routing work?**
`IntentRouter`: LLM structured output (`intent`, `confidence`, `reasoning`); on failure, a weighted keyword
classifier with tie-break priority; default `health_coach`.

**Q140. What tools exist?**
`check_drug_interactions` (curated table), `calculate_bmi`, `triage_symptoms` (EMERGENCY/URGENT/ROUTINE/SELF_CARE),
`suggest_specialty`, `find_appointment_slots` (suggestions only), `retrieve_medical_context` (user-scoped RAG).

**Q141. How do you keep agents safe in healthcare?**
Emergency/crisis regex guard before LLM; curated deterministic facts; no autonomous actions with side effects
(booking is confirmed in the UI); mandatory disclaimer; user-scoped data access.

**Q142. What is prompt injection and how is it mitigated here?**
Malicious instructions in user input or documents hijack the model. Mitigations: tools aren't LLM-selected, no
side-effecting tools, user-scoped retrieval, output rendered safely (no HTML), system prompts restating rules.
Further: Bedrock Guardrails, input/output classifiers.

**Q143. How would you let agents take real actions (e.g., book)?**
Expose a narrowly-scoped tool calling the Java API with the user's identity, require explicit user confirmation
(interrupt), idempotency keys, audit logging, and rate limits.

**Q144. How do you evaluate an agent system?**
Per-node tests (router accuracy, tool outputs), end-to-end scenario tests (`test_graph.py`, `test_chat_api.py`),
golden datasets, trace inspection, safety red-teaming (emergency phrases, jailbreaks).

---

## 16. Healthcare compliance & security

**Q145. What is PHI and where does it live in this system?**
Protected Health Information: reports, metrics, medications, appointments, chat content. It lives in RDS, S3,
FAISS indexes/S3 snapshots, logs (must be minimised) and Bedrock requests in transit.

**Q146. What does HIPAA require technically (high level)?**
Access controls, audit controls, integrity, transmission security, encryption, minimum necessary access, BAAs with
vendors (AWS offers a BAA for eligible services), breach notification processes.

**Q147. How does the platform support audit requirements?**
`audit_logs` table via `AuditService` (logins, failures, token reuse, refresh, logout…), 365-day audit log group,
EKS audit logs, RDS connection logs, VPC flow logs, rendered manifests per deployment.

**Q148. How is data encrypted in transit?**
TLS at ALB (TLS 1.3/1.2 policy), HSTS, `rds.force_ssl` + `sslmode=require`, S3 TLS-only policy, HTTPS to AWS APIs.
Internal pod-to-pod is plain HTTP inside the VPC — a service mesh with mTLS would close that gap.

**Q149. How do you avoid PHI in logs?**
Log ids not content (Java logs report ids; MDC holds `userId`), `include-message: never` for errors, no request
bodies in access logs, DEBUG only in dev. Review log statements in code review.

**Q150. Why the medical disclaimer and emergency guard?**
Patient safety and liability: the assistant must never be mistaken for diagnosis; emergencies need immediate
human care (911/112/108, 988 for crisis).

**Q151. How is uploaded file content validated?**
Size ≤ 10 MB, MIME allow-list (PDF/PNG/JPEG) and **magic-byte signature** checks (`signatureMatches`) to reject
renamed executables; user-prefixed storage keys (`reports/<userId>/<uuid>-<fileName>`).

**Q152. What OWASP risks did you consider?**
Broken access control (scoped queries, user-scoped AI), injection (JPA parameters), XSS (safe markdown, CSP),
security misconfiguration (headers, non-root containers), vulnerable components (Dependabot, Trivy, CodeQL),
identification failures (BCrypt, JWT rotation), SSRF (fixed AI base URL).

**Q153. How do you handle the "right to delete"?**
Deleting a report removes the DB row, the stored file and the vectors; chat sessions can be deleted. Full account
deletion would also purge S3 versions, FAISS snapshots and backups per retention policy.

**Q154. Sending PHI to an LLM — what must be true?**
Provider covered by a BAA (Bedrock is HIPAA-eligible), data not used for training, encryption in transit, least
privilege access, logging minimised, and ideally PII redaction where not needed.

---

## 17. Behavioral & scenario (tied to this project)

**Q155. Tell me about a trade-off you made.**
Tokens in `localStorage` vs httpOnly cookies: chose simplicity and documented the risk, mitigated with strict CSP,
safe rendering, 15-min access tokens and refresh rotation with reuse detection; planned cookie-based refresh as a
follow-up.

**Q156. Describe a bug you'd expect and how you'd debug it: users randomly logged out.**
Hypothesis: parallel refresh calls triggering reuse detection. Evidence: audit `TOKEN_REUSE_DETECTED`, network trace
with multiple `/auth/refresh`. Fix: single-flight queue in `axiosClient.js` and a test proving one refresh.

**Q157. The AI service is slow and chat times out — what do you do?**
Check Bedrock throttling/latency metrics and logs with request ids; verify timeouts align (frontend 120 s, nginx
120 s, ALB idle 120 s, Java read 60 s — Java times out first and returns the fallback); reduce tokens/top-k, use a
smaller router model, add streaming, scale/quotas.

**Q158. A report is stuck in PROCESSING. How do you investigate?**
Java logs for `Report … ingestion finished`, async executor saturation, AI logs for the document id, AI pod
restarts (crash mid-ingest leaves PROCESSING). Fix: retry endpoint/job that re-ingests stale PROCESSING reports;
move to a durable queue.

**Q159. How did you ensure the project works without cloud credentials?**
Mock LLM/embeddings, local storage, in-compose Postgres, dev overlay with mock provider; CI runs everything
offline; Bedrock is opt-in via override file.

**Q160. A security reviewer says `backend-ai` egress to `0.0.0.0/0:443` is too broad. Response?**
Agree; add VPC interface endpoints (Bedrock runtime, STS, S3 gateway exists), then restrict egress to VPC CIDR or
use an egress firewall with FQDN allow-lists.

**Q161. Production deploy failed halfway. What happens and what do you do?**
`rollout status` fails → workflow runs `rollout undo` for all deployments; smoke test indicates health; inspect
rendered manifests artifact and events; fix forward with a new commit or redeploy last good tag.

**Q162. How would you onboard a new engineer to this repo?**
Phase 0 of `docs/12-learning-roadmap.md`: compose up, smoke test, trace a chat request, read system design; pair on a
small ticket touching one layer with tests.

**Q163. Stakeholders want the assistant to give diagnoses. How do you respond?**
Explain regulatory (medical device software), safety and liability concerns; propose clinician-in-the-loop
features, triage guidance with clear escalation, and evaluation/validation before any clinical claims.

**Q164. What would you do differently if starting again?**
pgvector instead of FAISS-on-EBS (simpler scaling/backups), durable queue for ingestion, httpOnly refresh cookie,
OpenTelemetry tracing across Java/Python, durable LangGraph checkpointer, aligned S3 prefixes/encryption from day
one.

---

## 18. Coding / whiteboard

**Q165. Implement single-flight token refresh (JavaScript).**

```js
let refreshing = null;                       // shared promise
async function getFreshToken() {
  if (!refreshing) {
    refreshing = refreshClient.post('/auth/refresh', { refreshToken: store.refresh() })
      .then(({ data }) => { store.save(data); return data.accessToken; })
      .finally(() => { refreshing = null; });
  }
  return refreshing;                         // concurrent callers await the same promise
}
```
Compare with the queue in `frontend/src/api/axiosClient.js` — same idea, explicit resolver list.

**Q166. Write the SQL to prevent double-booking active slots.**

```sql
CREATE UNIQUE INDEX uk_appointments_doctor_slot_active
    ON appointments (doctor_id, start_time)
    WHERE status = 'SCHEDULED';
```
Follow-ups: overlapping durations need an exclusion constraint
(`EXCLUDE USING gist (doctor_id WITH =, tstzrange(start_time, end_time) WITH &&) WHERE (status='SCHEDULED')`
with `btree_gist`).

**Q167. Compute a trend (UP/DOWN/STABLE) like `AnalyticsServiceImpl`.**

```java
static Trend trend(List<Double> values) {
    if (values.size() < 2) return Trend.STABLE;
    int half = values.size() / 2;            // odd sizes: the middle value is ignored
    double first = values.subList(0, half).stream().mapToDouble(d -> d).average().orElse(0);
    double second = values.subList(values.size() - half, values.size()).stream().mapToDouble(d -> d).average().orElse(0);
    if (first == 0) return second > 0 ? Trend.UP : Trend.STABLE;
    double change = (second - first) / Math.abs(first) * 100.0;
    return change > 3.0 ? Trend.UP : change < -3.0 ? Trend.DOWN : Trend.STABLE;
}
```

**Q168. Write a cosine top-k search over normalised vectors (Python/NumPy).**

```python
def top_k(matrix: np.ndarray, query: np.ndarray, k: int) -> list[tuple[int, float]]:
    q = query / (np.linalg.norm(query) or 1.0)
    scores = matrix @ q                      # rows already L2-normalised
    idx = np.argsort(-scores)[:k]
    return [(int(i), float(scores[i])) for i in idx]
```
Same logic as `_NumpyIndex.search` in `backend-ai/app/rag/vector_store.py`.

**Q169. Implement a keyword intent classifier with weights and tie-break priority.**

```python
def classify(text: str, keywords: dict[str, dict[str, float]], priority: tuple[str, ...], default="health_coach"):
    t = text.lower()
    scores = {i: sum(w for kw, w in kws.items() if re.search(rf"\b{re.escape(kw)}", t)) for i, kws in keywords.items()}
    best = max(priority, key=lambda i: (scores[i], -priority.index(i)))
    return best if scores[best] > 0 else default
```
See `keyword_classify` in `backend-ai/app/agents/router.py`.

**Q170. Validate a file by magic bytes (Java).**

```java
static boolean signatureMatches(String type, byte[] c) {
    return switch (type) {
        case "application/pdf" -> startsWith(c, new byte[]{'%', 'P', 'D', 'F'});
        case "image/png" -> startsWith(c, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        case "image/jpeg" -> startsWith(c, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
        default -> false;
    };
}
```
Cf. `ReportServiceImpl.signatureMatches`.

**Q171. Build today's medication dose schedule (JavaScript).**

```js
function todaySchedule(meds, intakesByMed, now = dayjs()) {
  return meds.filter(m => m.active && m.frequency !== 'AS_NEEDED')
    .flatMap(m => m.timesOfDay.map(t => {
      const [h, mm] = t.split(':').map(Number);
      const at = now.hour(h).minute(mm).second(0).millisecond(0);
      const intake = (intakesByMed[m.id] || []).find(i => dayjs(i.scheduledAt).format('HH:mm') === at.format('HH:mm'));
      return { med: m, at, intake };
    }))
    .sort((a, b) => a.at - b.at);
}
```
Matches `buildTodaySchedule` in `frontend/src/pages/MedicationsPage.jsx`; discuss time-zone and DST edge cases.

**Q172. Write a LangGraph with a guard that short-circuits emergencies.**

```python
builder = StateGraph(AgentState)
builder.add_node("guard", guard_node)          # sets is_emergency + reply
builder.add_node("router", router_node)        # sets agent
for name in AGENTS:
    builder.add_node(name, make_agent_node(name))
    builder.add_edge(name, "finalize")
builder.add_node("finalize", finalize_node)    # appends disclaimer
builder.add_edge(START, "guard")
builder.add_conditional_edges("guard", lambda s: "finalize" if s["is_emergency"] else "router")
builder.add_conditional_edges("router", lambda s: s["agent"], {n: n for n in AGENTS})
builder.add_edge("finalize", END)
graph = builder.compile(checkpointer=MemorySaver())
```
Compare with `HealthAgentGraph._build` in `backend-ai/app/agents/graph.py`.

---

### How to practise

1. Pick one section per day; answer aloud; time yourself (≤ 90 s).
2. Open the referenced file and correct your answer.
3. For coding questions, write the code without looking, then run the related test suite
   (`make test-java`, `make test-ai`, `make test-frontend`).
4. For scenario questions, use STAR (Situation, Task, Action, Result) and mention metrics or evidence.
