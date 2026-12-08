# 12 — Learning Roadmap: Full-Stack + Cloud + GenAI with HealthAI Platform

> A structured, ~16-week plan that uses **this repository** as the textbook. Every phase points to real files
> you can read, run, break and extend. Budget ≈ 10–12 hours/week (2 h on weekdays + a longer weekend lab).
> Faster? Merge adjacent weeks. Slower? Each phase is self-contained — stretch it.

---

## Table of contents

1. [How to use this roadmap](#1-how-to-use-this-roadmap)
2. [Timeline at a glance](#2-timeline-at-a-glance)
3. [Phase 0 — Orientation & local setup (week 0)](#phase-0--orientation--local-setup-week-0)
4. [Phase 1 — Java 21 & Spring Boot (weeks 1–2)](#phase-1--java-21--spring-boot-weeks-12)
5. [Phase 2 — Spring Security & JWT (week 3)](#phase-2--spring-security--jwt-week-3)
6. [Phase 3 — PostgreSQL, JPA & Flyway (week 4)](#phase-3--postgresql-jpa--flyway-week-4)
7. [Phase 4 — React (weeks 5–6)](#phase-4--react-weeks-56)
8. [Phase 5 — Docker & Kubernetes (weeks 7–8)](#phase-5--docker--kubernetes-weeks-78)
9. [Phase 6 — AWS & Terraform (weeks 9–10)](#phase-6--aws--terraform-weeks-910)
10. [Phase 7 — GenAI fundamentals & Amazon Bedrock (week 11)](#phase-7--genai-fundamentals--amazon-bedrock-week-11)
11. [Phase 8 — LangChain & RAG (week 12)](#phase-8--langchain--rag-week-12)
12. [Phase 9 — LangGraph & agentic AI (week 13)](#phase-9--langgraph--agentic-ai-week-13)
13. [Phase 10 — MLOps / LLMOps (week 14)](#phase-10--mlops--llmops-week-14)
14. [Phase 11 — Capstone (weeks 15–16)](#phase-11--capstone-weeks-1516)
15. [Weekly rhythm & tracking template](#weekly-rhythm--tracking-template)
16. [Resource index (official docs)](#resource-index-official-docs)

---

## 1. How to use this roadmap

```mermaid
flowchart LR
    R[Read the files listed] --> Run[Run it locally / tests]
    Run --> B[Break it on purpose<br/>and observe]
    B --> E[Do the exercises]
    E --> C{Checkpoint<br/>passed?}
    C -- no --> R
    C -- yes --> N[Next phase]
```

* **Read → Run → Break → Build.** Never just read; every phase has a "break it" task because debugging teaches
  more than happy paths.
* **Use the companion docs** in `docs/` (system design, Bedrock, RAG, LangChain, Java, React, PostgreSQL, AWS,
  interview questions) as deeper references for each phase.
* **Keep a learning journal** (`notes/` folder in your fork, not committed to the main repo): what you learned,
  commands, mistakes, open questions.
* **Checkpoints are binary.** If you can't do every item without notes, repeat the exercises.
* **Branch per phase** in your fork (`learn/phase-3-postgres`) so you can compare your changes with the original.

Prerequisites: basic programming in any language, Git, a terminal (PowerShell or Bash), Docker Desktop.
AWS phases need an AWS account with budget alerts (see Phase 6 cost notes).

---

## 2. Timeline at a glance

```mermaid
gantt
    title HealthAI learning roadmap (~16 weeks)
    dateFormat  YYYY-MM-DD
    axisFormat  W%W
    section Foundations
    Phase 0 Orientation          :p0, 2027-01-04, 5d
    Phase 1 Java & Spring Boot   :p1, after p0, 14d
    Phase 2 Security & JWT       :p2, after p1, 7d
    Phase 3 PostgreSQL & JPA     :p3, after p2, 7d
    section Frontend
    Phase 4 React                :p4, after p3, 14d
    section Platform
    Phase 5 Docker & Kubernetes  :p5, after p4, 14d
    Phase 6 AWS & Terraform      :p6, after p5, 14d
    section GenAI
    Phase 7 GenAI & Bedrock      :p7, after p6, 7d
    Phase 8 LangChain & RAG      :p8, after p7, 7d
    Phase 9 LangGraph & Agents   :p9, after p8, 7d
    Phase 10 MLOps / LLMOps      :p10, after p9, 7d
    section Capstone
    Phase 11 Capstone            :p11, after p10, 14d
```

| Phase | Weeks | Primary folders | Outcome |
|---|---|---|---|
| 0 | 0 | root, `docker-compose.yml`, `Makefile`, `scripts/` | Whole stack running locally |
| 1 | 1–2 | `backend-java/` | Explain and extend a layered Spring Boot API |
| 2 | 3 | `backend-java/.../security` | Stateless JWT auth with refresh rotation |
| 3 | 4 | `backend-java/src/main/resources/db/migration`, `db/sample-data`, `repository/` | Schema design, indexes, migrations, queries |
| 4 | 5–6 | `frontend/` | SPA with server-state caching, auth, forms, tests |
| 5 | 7–8 | `*/Dockerfile`, `docker-compose.yml`, `deploy/k8s` | Secure images, kustomize, probes, policies |
| 6 | 9–10 | `deploy/terraform`, `.github/workflows`, `scripts/deploy-aws.sh` | IaC + CI/CD to EKS |
| 7 | 11 | `backend-ai/app/llm` | Bedrock invocation, prompting, cost/latency |
| 8 | 12 | `backend-ai/app/rag` | Ingest → chunk → embed → retrieve → cite |
| 9 | 13 | `backend-ai/app/agents` | Supervisor graph, tools, safety guard |
| 10 | 14 | tests, CI, observability | Evaluate, monitor and ship LLM features safely |
| 11 | 15–16 | everything | A shipped feature with design doc and demo |

---

## Phase 0 — Orientation & local setup (week 0)

**Objectives**

* Run the complete stack and trace one request end-to-end.
* Understand the three-service architecture and the integration contract.

**Study**

| File | Why |
|---|---|
| `README.md` (root) | Overview and quick start |
| `docs/01-system-design.md` | Architecture, data flow, trade-offs |
| `docker-compose.yml`, `docker-compose.override.example.yml`, `.env.example` | Services, ports, env vars, mock vs Bedrock mode |
| `Makefile` | `make up`, `make logs`, `make test`, `make smoke`, `make psql` |
| `scripts/setup-local.ps1` / `.sh`, `scripts/smoke-test.ps1` / `.sh` | Bootstrapping and verification |

**Hands-on**

```powershell
# Windows PowerShell
Copy-Item .env.example .env
docker compose up -d --build
docker compose ps
.\scripts\smoke-test.ps1
# Open http://localhost:3000  -> demo@healthai.com / Password@123
# Swagger:  http://localhost:8080/swagger-ui.html
# AI health: http://localhost:8000/health
```

1. Log in, upload `backend-ai/sample_data/sample_lab_report.txt` content saved as a PDF/PNG (or any small
   PDF), wait for `INDEXED`, click **Analyze**, then ask the chat "Summarize my latest lab report".
2. Follow the logs while doing it: `docker compose logs -f backend-java backend-ai`.
3. Draw (on paper) the path of a chat message: browser → nginx → Java → Python → LangGraph → mock LLM → back.

**Checkpoint**

- [ ] Stack runs; smoke test passes.
- [ ] You can name the port and responsibility of each of the 4 containers.
- [ ] You can explain why the browser never calls the AI service directly.

---

## Phase 1 — Java 21 & Spring Boot (weeks 1–2)

**Objectives**

* Layered architecture: controller → service → repository → entity, with DTOs and mappers.
* Configuration (`application*.yml`, `@ConfigurationProperties`), validation, error handling (RFC 7807).
* HTTP clients, async processing, transactions, testing.

**Study (in this order)**

| File | Concept |
|---|---|
| `backend-java/pom.xml` | Spring Boot 3.3 starters, Java 21, test deps |
| `HealthAiApplication.java`, `config/AppProperties.java`, `application.yml`, `application-docker.yml`, `application-aws.yml` | Boot, typed config, profiles, env-var defaults |
| `controller/AppointmentController.java`, `controller/MedicationController.java` | REST mapping, status codes, `@Valid` |
| `dto/*` (records), `mapper/*` | Immutable DTOs, entity ↔ DTO mapping |
| `service/AppointmentService.java` + `service/impl/AppointmentServiceImpl.java` | Business rules, `@Transactional`, injected `Clock`, conflict checks |
| `exception/GlobalExceptionHandler.java`, `exception/ApiException.java` | `ProblemDetail` error contract |
| `client/AiServiceClient.java`, `config/RestClientConfig.java` | `RestClient`, timeouts, graceful degradation |
| `service/impl/ReportServiceImpl.java`, `service/impl/ReportIngestionService.java`, `config/AsyncConfig.java` | File validation by magic bytes, `@TransactionalEventListener(AFTER_COMMIT)` + `@Async` |
| `storage/FileStorageService.java`, `LocalFileStorageService.java`, `S3FileStorageService.java` | Strategy pattern + `@ConditionalOnProperty` |
| `audit/AuditService.java` | Cross-cutting audit logging |
| `src/test/java/...` (`AppointmentServiceTest`, `MedicationServiceTest`, `AnalyticsServiceTest`, `AiServiceClientTest`, `AuthControllerTest`, `HealthAiApplicationTests`) | Unit vs slice vs integration tests |
| `docs/07-java-springboot-guide.md` | Deep dive |

**Hands-on**

1. `cd backend-java; .\mvnw.cmd -B verify` (or `make test-java`). Read one failing assertion by changing a rule.
2. **Trace** `POST /api/v1/appointments` from controller to the partial unique index in `V2__indexes.sql`.
3. **Add an endpoint** `GET /api/v1/appointments/upcoming/count` with a service method, repository query and a
   unit test using a fixed `Clock`.
4. **Break it:** stop the AI container (`docker compose stop backend-ai`) and send a chat message — observe the
   fallback reply from `AiServiceClient.chat`. Then try **Analyze** — observe the 503 ProblemDetail.
5. Add a Bean Validation constraint (e.g. max length on `reason`) and confirm the `errors[]` array in the
   response.

**Checkpoint**

- [ ] Explain why the AI ingest call happens *after commit* and *outside* a DB transaction.
- [ ] Explain why services take a `Clock` instead of calling `Instant.now()`.
- [ ] Write a service unit test with Mockito from scratch.
- [ ] Describe what `spring.jpa.open-in-view: false` prevents.

**Resources:** Spring Boot reference, Spring Framework reference (transactions, `RestClient`), Bean Validation
spec, JUnit 5 user guide, Mockito docs.

---

## Phase 2 — Spring Security & JWT (week 3)

**Objectives**

* Stateless authentication with a custom filter; method/URL authorization; CORS.
* Access + refresh tokens, rotation, reuse detection, logout.

**Study**

| File | Concept |
|---|---|
| `security/SecurityConfig.java` | Filter chain, `STATELESS`, CORS, headers (CSP/HSTS), BCrypt(10), public paths |
| `security/JwtService.java` | HS256 signing, issuer, `type` claim, `jti`, key length check |
| `security/JwtAuthenticationFilter.java` | `OncePerRequestFilter`, MDC `userId` |
| `security/RestAuthenticationEntryPoint.java` | 401/403 as ProblemDetail |
| `service/impl/AuthServiceImpl.java` | Register/login/refresh/logout; SHA-256 hashed refresh tokens; reuse → revoke all |
| `controller/AdminController.java` | Role-protected endpoints |
| `src/test/.../JwtServiceTest.java`, `AuthServiceTest.java`, `AuthControllerTest.java` | Security testing |
| `backend-ai/app/core/security.py` | Same JWT verified in Python; constant-time internal key comparison |

**Hands-on**

1. Use Swagger or `curl` to log in, then call `/users/me` with and without the token. Decode the JWT at
   <https://jwt.io> (dev tokens only!) and identify `sub`, `role`, `type`, `iss`, `exp`, `jti`.
2. Call `/auth/refresh` twice with the **same** refresh token — the second call must fail and revoke all
   sessions. Find the `TOKEN_REUSE_DETECTED` row in `audit_logs` (`make psql`).
3. Set `JWT_ACCESS_TTL_MINUTES=1`, restart Java, and watch the frontend's single `/auth/refresh` in DevTools.
4. Add `@PreAuthorize("hasRole('DOCTOR')")` to a new endpoint and test it with the doctor seed user.

**Checkpoint**

- [ ] Explain why CSRF protection is disabled and why that is safe here (bearer header, no cookies).
- [ ] Explain token rotation + reuse detection and what attack it mitigates.
- [ ] List three places JWT validation could go wrong (alg confusion, missing `type` check, weak key).

**Resources:** Spring Security reference (servlet architecture, CORS, method security), RFC 7519 (JWT),
RFC 7807/9457 (Problem Details), OWASP JWT cheat sheet.

---

## Phase 3 — PostgreSQL, JPA & Flyway (week 4)

**Objectives**

* Relational modelling with UUID keys, constraints and `timestamptz`.
* Index design for real queries; partial unique indexes; JSONB.
* Migrations as code; repositories and query methods.

**Study**

| File | Concept |
|---|---|
| `db/migration/V1__init_schema.sql` | 15 tables, PK/FK, CHECK constraints, `pgcrypto`, JSONB `chat_messages.sources` |
| `db/migration/V2__indexes.sql` | Composite indexes matching access patterns; `uk_appointments_doctor_slot_active … WHERE status = 'SCHEDULED'` |
| `db/sample-data/V3__sample_data.sql` | Seed data (demo users, doctors, availability) in a separate Flyway location — loaded locally/in dev, skipped by the `aws` profile and prod (`FLYWAY_LOCATIONS`) |
| `domain/entity/BaseEntity.java` + entities | UUID generation, audit timestamps, Hibernate-safe `equals/hashCode` |
| `repository/*.java` | Derived queries, `@Query`, `@Modifying` |
| `service/impl/AnalyticsServiceImpl.java` | Aggregations, trend = first-half vs second-half > 3 % |
| `docs/09-postgresql-guide.md` | Deep dive |

**Hands-on**

1. `make psql` then `\dt`, `\d appointments`, `\di`. Run `EXPLAIN ANALYZE` for "upcoming appointments of a
   patient" and confirm `idx_appointments_patient_start` is used.
2. Try to insert two `SCHEDULED` appointments for the same doctor/time with SQL — see the unique violation.
   Then cancel one and insert again (partial index allows it).
3. Write `V4__add_allergy_severity.sql` (new column + CHECK) and run the app; observe `flyway_schema_history`.
4. **Break it:** edit an already-applied migration and restart — read Flyway's checksum error. Revert.
5. Enable `JPA_DDL_AUTO=validate` and see what happens if an entity field doesn't match the schema.

**Checkpoint**

- [ ] Explain why concurrency safety for bookings needs both an application check and a DB constraint.
- [ ] Choose column order for a composite index given a query's WHERE/ORDER BY.
- [ ] Explain N+1 queries and two ways to fix them in JPA.

**Resources:** PostgreSQL 16 docs (indexes, partial indexes, JSONB, EXPLAIN), Hibernate ORM user guide,
Spring Data JPA reference, Flyway docs.

---

## Phase 4 — React (weeks 5–6)

**Objectives**

* Component architecture, routing, context, hooks.
* Server state with React Query; auth with interceptors; forms with RHF + zod; charts; a11y; testing.

**Study** (see `docs/08-react-guide.md` for the full walkthrough)

| Week | Files |
|---|---|
| 5 | `src/main.jsx`, `src/App.jsx`, `components/common/ProtectedRoute.jsx`, `context/AuthContext.jsx`, `utils/tokenStorage.js`, `api/axiosClient.js`, `hooks/queryKeys.js`, `pages/DashboardPage.jsx`, `pages/ReportsPage.jsx` |
| 6 | `pages/ChatPage.jsx`, `components/chat/*`, `pages/AppointmentsPage.jsx`, `components/appointments/*`, `pages/MedicationsPage.jsx`, `components/medications/MedicationDialog.jsx`, `theme/theme.js`, `components/layout/AppLayout.jsx`, `src/test/*` |

**Hands-on**

```powershell
cd frontend
npm install
npm run dev        # http://localhost:5173 (Java must allow this origin - it does by default)
$env:CI="true"; npm test
npm run lint; npm run build
```

1. In DevTools → Network, watch React Query dedupe and the 5-second polling on the Reports page while a report
   is `PROCESSING`.
2. Add a **"Recent chats"** card to the dashboard using `chatApi.listSessions` and `queryKeys.chatSessions`.
3. Implement **optimistic rollback** in `ChatPage` (`onMutate` snapshot, `onError` restore).
4. Write a test for `BookingDialog` (reason validation) with Testing Library + `userEvent`.
5. **Break it:** remove `isAuthEndpoint` from the interceptor and log in with a wrong password — explain the
   behaviour; restore it.

**Checkpoint**

- [ ] Draw the 401 → refresh → queue → replay sequence from memory.
- [ ] Explain `staleTime`, invalidation by key prefix, and when to use `setQueryData`.
- [ ] Explain why `MarkdownText` exists instead of a raw-HTML markdown renderer.
- [ ] Explain build-time `VITE_*` variables and how the Docker image avoids per-environment builds.

**Resources:** react.dev (Learn + Reference), React Router docs, TanStack Query docs, MUI docs,
React Hook Form docs, zod docs, Vitest docs, Testing Library docs, WAI-ARIA Authoring Practices.

---

## Phase 5 — Docker & Kubernetes (weeks 7–8)

**Objectives**

* Multi-stage, non-root, minimal images; compose networking and health checks.
* Kubernetes primitives, kustomize overlays/components, probes, HPA, PDB, NetworkPolicies, PSA.

**Study**

| Week | Files |
|---|---|
| 7 (Docker) | `frontend/Dockerfile`, `frontend/nginx.conf`, `frontend/security-headers.conf`, `backend-java/Dockerfile`, `backend-ai/Dockerfile`, `*/.dockerignore`, `docker-compose.yml` |
| 8 (K8s) | `deploy/k8s/base/*`, `deploy/k8s/base/external-secrets/*`, `deploy/k8s/overlays/dev/*`, `deploy/k8s/overlays/prod/*`, `docs/10-aws-deployment-guide.md` §7 |

**Hands-on**

1. `docker image ls` → compare image sizes; `docker run --rm healthai/backend-java:local id` → confirm non-root.
2. `docker compose config` and explain each `depends_on: condition: service_healthy`.
3. Local cluster with **kind** or **minikube**:
   ```bash
   kind create cluster --name healthai
   kind load docker-image healthai/frontend:local healthai/backend-java:local healthai/backend-ai:local --name healthai
   kubectl kustomize deploy/k8s/overlays/dev > rendered-dev.yaml   # inspect, don't commit
   ```
   Create a small local overlay (`overlays/local`) that reuses `dev`, swaps images to the `:local` tags, uses the
   default StorageClass and removes the Ingress; apply it and port-forward the frontend.
4. `make k8s-validate` (kubeconform) on both overlays; read every diff between dev and prod renderings.
5. **Break it:** delete the `allow-dns-egress` policy (on a CNI that enforces policies, e.g. Calico in kind) and
   watch name resolution fail; restore.
6. Change a ConfigMap literal and observe a new hash-suffixed ConfigMap + rolling restart.

**Checkpoint**

- [ ] Explain startup vs liveness vs readiness probes using backend-java's values.
- [ ] Explain why `backend-ai` replicas are co-located, how they share the FAISS volume safely (`flock` + reload),
      and two ways to remove the co-location constraint.
- [ ] Explain the purpose of the Kustomize *Component* for External Secrets.
- [ ] Write a NetworkPolicy from scratch allowing only one pod to reach another on one port.

**Resources:** Docker docs (multi-stage builds, best practices), Compose spec, Kubernetes docs (workloads,
probes, HPA, PDB, NetworkPolicy, Pod Security Standards), Kustomize reference, kind docs.

---

## Phase 6 — AWS & Terraform (weeks 9–10)

**Objectives**

* VPC design, EKS, RDS, S3, ECR, Secrets Manager, KMS, CloudWatch, IAM/IRSA.
* Terraform modules, variables, outputs, state; CI/CD with GitHub OIDC.

**Study**

| Week | Files |
|---|---|
| 9 | `deploy/terraform/main.tf`, `variables.tf`, `outputs.tf`, `providers.tf`, `backend.tf`, `modules/vpc`, `modules/eks`, `modules/rds`, `modules/s3`, `envs/*.tfvars` |
| 10 | `modules/ecr`, `modules/secrets`, `modules/iam`, `modules/observability`, `.github/workflows/ci.yml`, `cd.yml`, `deploy-env.yml`, `codeql.yml`, `.github/dependabot.yml`, `scripts/deploy-aws.sh`, `scripts/render-k8s.sh` |

**Hands-on**

1. Without an AWS account: `make tf-init`, `make tf-validate`, `terraform -chdir=deploy/terraform fmt -check -recursive`.
   Read `terraform plan` output conceptually by running it against a sandbox later.
2. With a sandbox account (set an **AWS Budget alert** first — dev costs roughly $8–10/day while running):
   follow `docs/10-aws-deployment-guide.md` §6 for `dev`, then **tear down the same day** (§13).
3. Inspect IRSA: `kubectl -n healthai exec deploy/backend-ai -- env | grep AWS_` and
   `aws sts get-caller-identity` from inside a pod with that SA.
4. Configure a fork's GitHub variables and run the CD workflow to dev; read the rendered manifest artifact.
5. **Break it:** change the IRSA trust `sub` to a wrong SA name and observe `AccessDenied` from Bedrock/S3.

**Checkpoint**

- [ ] Explain IRSA and GitHub OIDC trust conditions line by line.
- [ ] Explain why RDS uses `manage_master_user_password` and how the password reaches the pod.
- [ ] Explain every job in `cd.yml` and how prod approval works.
- [ ] List five cost drivers of this architecture and one optimization for each.

**Resources:** AWS VPC/EKS/RDS/S3/IAM user guides, EKS Best Practices Guide, Terraform docs + AWS provider
registry, terraform-aws-modules (vpc, eks, iam), GitHub Actions OIDC docs, External Secrets Operator docs,
AWS Load Balancer Controller docs.

---

## Phase 7 — GenAI fundamentals & Amazon Bedrock (week 11)

**Objectives**

* Tokens, context windows, temperature, embeddings, structured output, hallucination.
* Calling Bedrock directly (Messages API) and through LangChain; retries; provider abstraction.

**Study**

| File | Concept |
|---|---|
| `backend-ai/app/llm/bedrock_client.py` | Raw `invoke_model`, Anthropic Messages body, jittered exponential backoff on throttling |
| `backend-ai/app/llm/providers.py` | Single switch `AI_PROVIDER=mock|bedrock`; `ChatBedrockConverse` (adaptive retries) + `BedrockEmbeddings` |
| `backend-ai/app/llm/mock.py` | Deterministic offline LLM + hash embeddings for tests |
| `backend-ai/app/core/config.py` | Temperature 0.2, max tokens 1024, model ids |
| `backend-ai/app/agents/prompts.py` | System prompts, JSON-only prompts |
| `docs/02-bedrock-guide.md` | Deep dive |

**Hands-on**

1. Enable model access (Claude 3 Sonnet, Titan Embed v2) and run:
   ```powershell
   Copy-Item docker-compose.override.example.yml docker-compose.override.yml   # Bedrock mode
   docker compose up -d --build backend-ai
   ```
2. In a Python REPL inside `backend-ai`: call `BedrockClient().invoke_claude("Explain HbA1c in 2 sentences")`
   with temperature 0 vs 1; compare.
3. Measure token usage and latency for 10 prompts (Bedrock CloudWatch metrics); estimate monthly cost.
4. Compare cosine similarity of `embed_query` vectors for "high blood sugar" vs "hyperglycemia" vs "knee pain".

**Checkpoint**

- [ ] Explain why `AI_PROVIDER=mock` is the default and what it enables in CI.
- [ ] Explain retryable vs non-retryable Bedrock errors.
- [ ] Explain temperature, top-p, max tokens and how they affect a medical assistant.

**Resources:** Amazon Bedrock User Guide (model access, Converse API, inference parameters, pricing),
Anthropic Claude docs (prompt engineering), Amazon Titan Embeddings docs.

---

## Phase 8 — LangChain & RAG (week 12)

**Objectives**

* LCEL chains, prompt templates, output parsers.
* Full RAG: load → chunk → embed → index → retrieve (user-scoped) → prompt with numbered context → cite.

**Study**

| File | Concept |
|---|---|
| `backend-ai/app/rag/loader.py` | PDF/image/text loading per page |
| `backend-ai/app/rag/chunker.py` | `RecursiveCharacterTextSplitter`, 1000/150, provenance metadata |
| `backend-ai/app/rag/vector_store.py` | Per-user FAISS (`IndexIDMap2(IndexFlatIP)`), cosine via L2-normalisation, JSON (no pickle), thread locks + cross-process `flock` with mtime-based reload, S3 snapshots, NumPy fallback |
| `backend-ai/app/rag/retriever.py` | `format_context` numbering `[1]..[n]`, `to_sources` |
| `backend-ai/app/rag/pipeline.py` | LCEL `prompt | llm | StrOutputParser`, no-context answer |
| `backend-ai/app/services/report_analyzer.py` | JSON extraction + Pydantic validation + heuristic fallback |
| `backend-ai/tests/test_chunker.py`, `test_vector_store.py`, `test_rag_pipeline.py`, `test_report_analyzer.py` | How to test RAG deterministically |
| `docs/03-rag-guide.md`, `docs/04-langchain-guide.md` | Deep dives |

**Hands-on**

```powershell
cd backend-ai
python -m venv .venv; .\.venv\Scripts\Activate.ps1
pip install -r requirements.txt -r requirements-dev.txt
$env:AI_PROVIDER="mock"; python -m pytest -q
python scripts/ingest_sample.py      # posts the sample lab report to a running backend-ai (see --help)
```

1. Change `CHUNK_SIZE` to 300 and 3000; re-ingest and compare retrieved snippets for the same question.
2. Build a tiny **evaluation set** (10 questions + expected source page) for the sample report and compute
   hit@k for k = 1, 2, 4.
3. Add a `min_score` threshold and show how it reduces irrelevant context.
4. **Break it:** remove the `user_id` metadata filter in `search` (in a branch) and write a test that proves
   cross-user leakage would occur — then restore it. (This is why isolation is enforced twice.)

**Checkpoint**

- [ ] Explain why the store avoids LangChain's pickled FAISS docstore.
- [ ] Explain chunk size/overlap trade-offs and how citations are produced.
- [ ] Explain the fallback strategy when the LLM returns invalid JSON.

**Resources:** LangChain Python docs (LCEL, text splitters, retrievers), FAISS wiki, Pydantic docs,
FastAPI docs.

---

## Phase 9 — LangGraph & agentic AI (week 13)

**Objectives**

* State graphs, conditional edges, reducers, checkpointers/threads.
* Supervisor routing (LLM structured output + keyword fallback), tool use, safety guard, disclaimers.

**Study**

| File | Concept |
|---|---|
| `backend-ai/app/agents/state.py` | `AgentState` TypedDict, `add_messages` reducer |
| `backend-ai/app/agents/graph.py` | `START → guard → (finalize | router) → agent → finalize → END`, `MemorySaver`, `thread_id = user:session` |
| `backend-ai/app/agents/router.py` | `with_structured_output`, JSON fallback, weighted keyword classifier |
| `backend-ai/app/agents/safety.py` | Regex emergency/crisis detection before any LLM call; idempotent disclaimer |
| `backend-ai/app/agents/tools.py` | `@tool` functions: drug interactions, BMI, triage, specialty, slots, user-scoped retrieval |
| `backend-ai/app/agents/base.py` + `*_agent.py` | "Facts first, then LLM" agent recipe |
| `backend-ai/tests/test_graph.py`, `test_router.py`, `test_chat_api.py` | Testing graphs |

```mermaid
flowchart LR
    S((START)) --> G[guard]
    G -- emergency --> F[finalize]
    G -- safe --> R[router]
    R --> A1[symptom_agent] & A2[report_agent] & A3[medication_agent] & A4[appointment_agent] & A5[health_coach_agent]
    A1 & A2 & A3 & A4 & A5 --> F
    F --> E((END))
```

**Hands-on**

1. Render the graph (`graph.get_graph().draw_mermaid()`) and compare it to the diagram above.
2. Send 20 varied messages through `POST /ai/v1/chat` (with `X-Internal-Api-Key: dev-internal-key`) and tabulate
   `intent`, `agent`, `route_method`.
3. Add a **sixth agent** (e.g. `nutrition_agent`) — state literal, router keywords/prompt, node, tests.
4. Add a **human-in-the-loop** interrupt before `appointment_agent` returns suggested slots.
5. **Break it:** make the router LLM raise; confirm the keyword fallback still routes and the chat never 500s.

**Checkpoint**

- [ ] Explain why the safety guard is a regex node *before* the router instead of an LLM instruction.
- [ ] Explain how conversation memory is scoped, why `MemorySaver` doesn't survive restarts or span replicas, and
      why chat still works across workers/replicas (Java-sent `history` reseeds the thread).
- [ ] Compare "tools called deterministically by code" vs "tools chosen by the LLM" for this domain.

**Resources:** LangGraph docs (concepts, persistence, human-in-the-loop, multi-agent), LangChain tools docs,
OWASP Top 10 for LLM Applications.

---

## Phase 10 — MLOps / LLMOps (week 14)

**Objectives**

* Treat prompts, models and retrieval settings as versioned, tested, monitored artefacts.
* Offline evaluation, online monitoring, guardrails, cost control, safe rollout.

**Study**

| Area | Where in repo |
|---|---|
| Deterministic tests with mock provider | `backend-ai/tests/conftest.py`, CI job `backend-ai` (`AI_PROVIDER=mock`) |
| Config-driven models/params | ConfigMap (`BEDROCK_*_MODEL_ID`, `CHUNK_*`, `RAG_TOP_K`), Terraform `bedrock_*_model_id` |
| Structured logging + request ids | `backend-ai/app/core/logging.py`, `app/main.py` middleware |
| Fallbacks | Router keyword fallback, analyzer heuristic fallback, Java chat fallback reply |
| Supply chain & scanning | `cd.yml` Trivy, `codeql.yml`, Dependabot |
| Infra observability | `modules/observability`, Container Insights |

**Hands-on**

1. **Golden dataset:** create `backend-ai/tests/eval/` with 30 labelled chat inputs (expected intent, must-contain
   phrases, emergency yes/no). Write a pytest that reports routing accuracy and fails below a threshold.
2. **Prompt versioning:** add a `PROMPT_VERSION` setting, log it with every reply, and A/B two router prompts
   offline against the golden set.
3. **Cost telemetry:** log input/output token counts (from Bedrock response metadata) per agent; add a CloudWatch
   metric filter and a dashboard widget.
4. **Guardrails:** evaluate Amazon Bedrock Guardrails (PII masking, denied topics) in front of the chat model.
5. **Canary:** design (on paper) a canary deployment of a new model id for 10 % of `backend-ai` traffic.

**Checkpoint**

- [ ] Describe an offline + online evaluation loop for this assistant.
- [ ] Name four LLM-specific production metrics (latency p95, tokens/turn, fallback rate, emergency-trigger rate…).
- [ ] Explain how you would roll back a bad prompt in < 5 minutes.

**Resources:** Bedrock model evaluation & Guardrails docs, LangSmith docs (tracing/eval — optional, external
SaaS: never send real PHI), OpenTelemetry docs, Google "Rules of ML" / MLOps maturity references, OWASP LLM Top 10.

---

## Phase 11 — Capstone (weeks 15–16)

Pick **one** extension, write a one-page design doc (problem, options, decision, risks), implement it across
layers with tests, deploy to your sandbox (or kind), and record a 5-minute demo.

| Capstone | Layers touched | Key learning |
|---|---|---|
| **Streaming chat (SSE)** | FastAPI `StreamingResponse` / LangGraph streaming → Spring `SseEmitter` or WebFlux → React `ReadableStream` | Back-pressure, timeouts (ALB 120 s idle), partial markdown rendering |
| **pgvector instead of FAISS** | Flyway migration with `vector` extension, Python store implementation, Terraform RDS parameter | Removes RWO volume constraint; SQL + vector hybrid search |
| **Doctor portal** | `ROLE_DOCTOR` endpoints, patient consent table, React routes with `ProtectedRoute roles` | RBAC + data-sharing consent (HIPAA minimum necessary) |
| **Medication reminders** | Scheduled job (Spring `@Scheduled` or EventBridge + Lambda), SNS/SES, user preferences | Event-driven architecture, idempotency |
| **Persistent agent memory** | LangGraph Postgres checkpointer, migration, retention policy | Stateful agents across replicas/restarts |
| **Evaluation pipeline in CI** | Golden set + GitHub Actions job + report artifact; Bedrock eval in a nightly job | LLMOps gates |
| **Multi-region DR** | Terraform for `us-west-2`, RDS cross-region backups, S3 CRR, Route 53 failover | RPO/RTO engineering |
| **FHIR import** | Parse FHIR `Observation` bundles into `health_metrics` | Healthcare interoperability |
| **httpOnly refresh cookie** | Java `Set-Cookie`, CSRF defense for `/auth/refresh`, React in-memory access token | Browser security trade-offs |
| **Bedrock Knowledge Bases comparison** | Managed RAG vs custom FAISS pipeline; measure quality/cost | Build vs buy |

**Capstone checklist**

- [ ] Design doc with a mermaid diagram and trade-off table.
- [ ] Tests at each layer (unit + one integration path).
- [ ] CI green (`ci.yml`), manifests validate (`make k8s-validate`).
- [ ] Security review: authz, input validation, PHI in logs, IAM least privilege.
- [ ] Observability: at least one new metric/log and an alarm or dashboard widget.
- [ ] Demo + retrospective (what you'd do differently).

---

## Weekly rhythm & tracking template

| Day | Activity (≈ 2 h) |
|---|---|
| Mon | Read the phase's files + companion doc section |
| Tue | Run, trace with logs/debugger, annotate in journal |
| Wed | Exercise 1–2 |
| Thu | "Break it" task + fix |
| Fri | Interview questions for the phase (`docs/13-interview-questions.md`) — answer aloud |
| Weekend | Longer lab (3–4 h) + checkpoint self-assessment |

Track progress in a table in your journal:

| Phase | Started | Checkpoint passed | Hardest concept | Follow-up |
|---|---|---|---|---|
| 0 | | ☐ | | |
| 1 | | ☐ | | |
| … | | | | |

---

## Resource index (official docs)

| Topic | Resource |
|---|---|
| Java | Java 21 docs — <https://docs.oracle.com/en/java/javase/21/> |
| Spring Boot | <https://docs.spring.io/spring-boot/index.html> |
| Spring Security | <https://docs.spring.io/spring-security/reference/index.html> |
| Spring Data JPA | <https://docs.spring.io/spring-data/jpa/reference/> |
| Hibernate ORM | <https://hibernate.org/orm/documentation/> |
| Flyway | <https://documentation.red-gate.com/flyway> |
| PostgreSQL 16 | <https://www.postgresql.org/docs/16/> |
| JUnit 5 / Mockito | <https://junit.org/junit5/docs/current/user-guide/> · <https://site.mockito.org/> |
| React | <https://react.dev/learn> |
| React Router | <https://reactrouter.com/> |
| TanStack Query | <https://tanstack.com/query/latest/docs/framework/react/overview> |
| MUI | <https://mui.com/material-ui/getting-started/> |
| React Hook Form / zod | <https://react-hook-form.com/> · <https://zod.dev/> |
| Vite / Vitest | <https://vite.dev/guide/> · <https://vitest.dev/guide/> |
| Testing Library | <https://testing-library.com/docs/react-testing-library/intro/> |
| WAI-ARIA APG | <https://www.w3.org/WAI/ARIA/apg/> |
| Docker | <https://docs.docker.com/build/building/multi-stage/> · <https://docs.docker.com/compose/> |
| Kubernetes | <https://kubernetes.io/docs/home/> |
| Kustomize | <https://kubectl.docs.kubernetes.io/references/kustomize/> |
| kind | <https://kind.sigs.k8s.io/> |
| Terraform | <https://developer.hashicorp.com/terraform/docs> · AWS provider <https://registry.terraform.io/providers/hashicorp/aws/latest/docs> |
| Amazon EKS | <https://docs.aws.amazon.com/eks/latest/userguide/> · Best practices <https://docs.aws.amazon.com/eks/latest/best-practices/> |
| IRSA | <https://docs.aws.amazon.com/eks/latest/userguide/iam-roles-for-service-accounts.html> |
| AWS LB Controller | <https://kubernetes-sigs.github.io/aws-load-balancer-controller/> |
| External Secrets Operator | <https://external-secrets.io/> |
| Amazon RDS / S3 / KMS | <https://docs.aws.amazon.com/rds/> · <https://docs.aws.amazon.com/s3/> · <https://docs.aws.amazon.com/kms/> |
| GitHub Actions OIDC | <https://docs.github.com/en/actions/security-for-github-actions/security-hardening-your-deployments/about-security-hardening-with-openid-connect> |
| Amazon Bedrock | <https://docs.aws.amazon.com/bedrock/latest/userguide/> |
| Anthropic prompt engineering | <https://docs.anthropic.com/en/docs/build-with-claude/prompt-engineering/overview> |
| LangChain (Python) | <https://python.langchain.com/docs/introduction/> |
| LangGraph | <https://langchain-ai.github.io/langgraph/> |
| FAISS | <https://github.com/facebookresearch/faiss/wiki> |
| FastAPI / Pydantic | <https://fastapi.tiangolo.com/> · <https://docs.pydantic.dev/> |
| OWASP Top 10 for LLM Apps | <https://owasp.org/www-project-top-10-for-large-language-model-applications/> |
| HIPAA on AWS | <https://aws.amazon.com/compliance/hipaa-compliance/> |
| OpenTelemetry | <https://opentelemetry.io/docs/> |
