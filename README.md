# 🩺 HealthAI Platform

> An end-to-end, production-style **AI-powered personal health platform**: React + MUI frontend, Spring Boot 3
> (Java 21) core API, and a FastAPI AI service with **LangChain, LangGraph multi-agents, RAG (FAISS) and Amazon
> Bedrock** — containerised with Docker, deployed to **AWS EKS** with Terraform and GitHub Actions.

[![CI](https://img.shields.io/badge/CI-GitHub%20Actions-blue)](.github/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-green)
![Python](https://img.shields.io/badge/Python-3.12-blue)
![React](https://img.shields.io/badge/React-18-61dafb)
![AWS](https://img.shields.io/badge/AWS-EKS%20%7C%20RDS%20%7C%20Bedrock-ff9900)

> ⚠️ **Medical disclaimer** — HealthAI is an educational/reference project. It does **not** provide medical advice,
> diagnosis or treatment and is not a certified medical device. See [Medical Disclaimer](#-medical-disclaimer).

---

## 📑 Contents

- [Overview](#-overview)
- [Features](#-features)
- [Architecture](#-architecture)
- [Tech Stack](#-tech-stack)
- [Repository Structure](#-repository-structure)
- [Prerequisites](#-prerequisites)
- [Quick Start (Docker Compose)](#-quick-start-docker-compose)
- [Environment Variables](#-environment-variables)
- [Running Services Locally (without Docker)](#-running-services-locally-without-docker)
- [Demo Credentials](#-demo-credentials)
- [Enabling AWS Bedrock](#-enabling-aws-bedrock)
- [Running Tests](#-running-tests)
- [Deploying to AWS](#-deploying-to-aws)
- [CI/CD](#-cicd)
- [Documentation Index](#-documentation-index)
- [Troubleshooting](#-troubleshooting)
- [Medical Disclaimer](#-medical-disclaimer)

---

## 🔭 Overview

HealthAI Platform helps patients understand and manage their health data:

* Upload lab reports and get an **AI explanation** — summary, findings, abnormal values, recommendations and a risk
  level.
* Chat with a **multi-agent AI assistant** (symptoms, reports, medications, appointments, lifestyle coaching) that
  answers **from your own documents with citations** and always screens for emergencies first.
* **Book appointments** with doctors in 30-minute slots, track **medications and adherence**, log **vitals** and
  view **trends**.

It is designed as a learning project for full-stack + GenAI + cloud engineering, with documentation, study notes and
interview questions for every layer (see [Documentation Index](#-documentation-index)).

## ✨ Features

| Area | Highlights |
|---|---|
| 🔐 Authentication | Register/login, JWT access (15 min) + rotating refresh tokens (7 d) with **reuse detection**, BCrypt, roles `PATIENT` / `DOCTOR` / `ADMIN`, silent refresh in the SPA |
| 📊 Dashboard | Upcoming appointments, active medications, report count, 30-day adherence, latest vitals, recent reports |
| 📄 Medical reports | PDF/PNG/JPG upload (≤ 10 MB, magic-byte validation), local or **S3** storage, async AI indexing (`UPLOADED → PROCESSING → INDEXED/FAILED`), AI analysis with risk level |
| 🤖 AI assistant | LangGraph **supervisor** routing to 5 specialist agents, **RAG** over the user's own reports (per-user FAISS index), emergency safety guard, medical disclaimer on every reply, graceful fallback when AI is down |
| 👩‍⚕️ Appointments | Doctor directory by specialty, 30-min slot grid, book / cancel / reschedule, double-booking protection (app checks + partial unique index) |
| 💊 Medications | CRUD, times of day, dose logging (TAKEN / MISSED / SKIPPED), adherence statistics |
| ❤️ Health metrics & analytics | Heart rate, BP, glucose, weight, sleep, steps, SpO₂, temperature; daily trends (UP/DOWN/STABLE) and NORMAL/WARNING/CRITICAL status |
| 🛡️ Admin & compliance | Audit log of security-relevant actions with paged admin API |
| ☁️ Cloud-native | Docker multi-stage non-root images, Kubernetes (kustomize dev/prod), Terraform (VPC, EKS, RDS, S3, ECR, Secrets Manager, IAM/IRSA, CloudWatch), GitHub Actions CI/CD with OIDC, Trivy, CodeQL, Checkov |
| 🧪 Offline-first | `AI_PROVIDER=mock` runs the whole AI stack **without AWS credentials** (deterministic mock LLM + hash embeddings) |

## 🏗 Architecture

```mermaid
flowchart LR
    user([User browser])

    subgraph fe["frontend (nginx :80 → host :3000)"]
        spa["React 18 + MUI SPA"]
        proxy["nginx /api/ reverse proxy"]
    end

    subgraph java["backend-java :8080 (Spring Boot 3, Java 21)"]
        api["REST /api/v1<br/>JWT security, validation"]
        svc["Services: auth, reports, chat,<br/>appointments, meds, metrics, analytics"]
        aiClient["AiServiceClient<br/>(X-Internal-Api-Key)"]
    end

    subgraph ai["backend-ai :8000 (FastAPI)"]
        lg["LangGraph: guard → router →<br/>symptom | report | medication |<br/>appointment | health_coach → finalize"]
        rag["RAG: loader → chunker →<br/>embeddings → FAISS (per user)"]
        provider["Provider factory:<br/>mock | bedrock"]
    end

    pg[("PostgreSQL 16<br/>Flyway migrations")]
    store[("Uploads volume or S3")]
    faiss[("FAISS index volume<br/>(+ optional S3 snapshots)")]
    bedrock[("Amazon Bedrock<br/>Claude 3 Sonnet + Titan Embed v2")]

    user --> spa
    spa --> proxy --> api
    api --> svc --> pg
    svc --> store
    svc --> aiClient --> lg
    aiClient --> rag
    lg --> rag --> faiss
    lg --> provider
    rag --> provider
    provider -. "AI_PROVIDER=bedrock" .-> bedrock
```

* The **frontend** never calls the AI service directly; only `backend-java` does, using a shared internal API key.
* **PostgreSQL** is owned exclusively by `backend-java` (14 tables, UUID keys, Flyway `V1..V2` schema + `V3`
  demo data that is loaded outside AWS/prod only).
* The **AI service** keeps only derived data (vector indexes), isolated per user.

Full design, sequence diagrams and ER diagram: [docs/01-system-design.md](docs/01-system-design.md).

## 🧰 Tech Stack

| Layer | Technology |
|---|---|
| Frontend | React 18, Vite, MUI v5, React Router 6, TanStack React Query 5, React Hook Form, Axios, Recharts, Day.js, notistack, Vitest + Testing Library |
| Web server | nginx (SPA hosting, gzip, security headers, `/api/` proxy) |
| Core API | Java 21, Spring Boot 3.3.5, Spring Security (stateless JWT, jjwt), Spring Data JPA / Hibernate, Bean Validation, Flyway, springdoc-openapi, Micrometer + Prometheus, AWS SDK v2 (S3), Lombok, JUnit 5 + H2 |
| AI service | Python 3.12, FastAPI, Uvicorn, Pydantic v2 / pydantic-settings, LangChain, LangGraph, langchain-aws (Bedrock Converse + Titan embeddings), FAISS (CPU), NumPy, pypdf, boto3, PyJWT, pytest, ruff |
| Database | PostgreSQL 16 (pgcrypto UUIDs, JSONB) |
| LLM / embeddings | Amazon Bedrock — `anthropic.claude-3-sonnet-20240229-v1:0`, `amazon.titan-embed-text-v2:0` (or offline mock) |
| Containers | Docker multi-stage builds, Docker Compose (+ pgAdmin profile) |
| Orchestration | Kubernetes (EKS), kustomize base + `dev`/`prod` overlays, HPA, PDB, NetworkPolicies, External Secrets Operator, AWS Load Balancer Controller |
| IaC | Terraform modules: `vpc`, `eks`, `rds`, `s3`, `ecr`, `secrets`, `iam`, `observability` |
| CI/CD & security | GitHub Actions (CI, CD, reusable deploy, CodeQL), AWS OIDC, Trivy, Checkov, Dependabot |
| Observability | Spring Actuator, Prometheus metrics, structured logs with request IDs, CloudWatch (logs, alarms, dashboard, SNS) |

## 📁 Repository Structure

```text
HealthAI-Platform/
├── frontend/                     # React 18 + Vite + MUI SPA, served by nginx
│   ├── src/api/                  # axiosClient (JWT + silent refresh) and per-resource API modules
│   ├── src/pages/                # Dashboard, Reports, Chat, Appointments, Medications, Analytics, Profile, Login...
│   ├── src/components/           # layout, common, reports, chat, appointments, medications, charts
│   ├── src/context/, hooks/, theme/, utils/, test/
│   ├── nginx.conf, security-headers.conf, Dockerfile, vite.config.js, package.json
├── backend-java/                 # Spring Boot 3 / Java 21 core API (package com.healthai.platform)
│   ├── src/main/java/.../        # controller, service(+impl,event), repository, domain(entity,enums),
│   │                             # dto, mapper, security, client(+dto), storage, audit, config, exception, util
│   ├── src/main/resources/       # application.yml (+ -docker, -aws), db/migration V1..V2, db/sample-data V3
│   ├── src/test/                 # JUnit 5 tests (H2 in PostgreSQL mode)
│   └── pom.xml, mvnw, Dockerfile
├── backend-ai/                   # FastAPI AI service (package app)
│   ├── app/api/routes/           # health, chat, documents, rag, agents
│   ├── app/agents/               # LangGraph graph, router, safety, tools, 5 specialist agents
│   ├── app/rag/                  # loader, chunker, vector_store (FAISS), retriever, pipeline
│   ├── app/llm/                  # provider factory, Bedrock client, offline mock models
│   ├── app/services/, schemas/, core/
│   ├── tests/                    # pytest suite (runs with AI_PROVIDER=mock)
│   ├── sample_data/, scripts/ingest_sample.py
│   └── requirements.txt, requirements-dev.txt, pyproject.toml, Dockerfile
├── deploy/
│   ├── k8s/base/                 # deployments, services, HPA, PDB, NetworkPolicies, Ingress (ALB), IRSA SAs, PVC
│   ├── k8s/base/external-secrets/# SecretStore + ExternalSecret (AWS Secrets Manager)
│   ├── k8s/overlays/{dev,prod}/  # environment patches
│   └── terraform/                # root module + modules/{vpc,eks,rds,s3,ecr,secrets,iam,observability}, envs/*.tfvars
├── .github/workflows/            # ci.yml, cd.yml, deploy-env.yml, codeql.yml (+ dependabot.yml)
├── scripts/                      # setup-local.(sh|ps1), smoke-test.(sh|ps1), deploy-aws.sh, render-k8s.sh
├── docs/                         # 01..13 learning & reference documentation
├── docker-compose.yml            # postgres, backend-ai, backend-java, frontend (+ pgadmin profile "tools")
├── docker-compose.override.example.yml  # switch the AI service to AWS Bedrock
├── .gitattributes                # LF line endings for scripts/Dockerfiles (CRLF for .cmd/.bat/.ps1)
└── Makefile                      # make help
```

## ✅ Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| Docker Desktop / Docker Engine + Compose v2 | recent | Quick start (only hard requirement) |
| Java (Temurin) | 21 | Running/testing `backend-java` locally (Maven wrapper included) |
| Python | 3.12 | Running/testing `backend-ai` locally |
| Node.js + npm | 20 | Running/testing `frontend` locally |
| GNU Make | any | Optional shortcuts (`make help`); on Windows use Git Bash/WSL or the `scripts/*.ps1` |
| AWS CLI v2, Terraform ≥ 1.5, kubectl, kustomize | latest | AWS deployment only |

Free ports: `3000` (frontend), `8080` (Java), `8000` (AI), `5432` (Postgres), `5050` (pgAdmin, optional).

## 🚀 Quick Start (Docker Compose)

```bash
git clone <your-fork-url> HealthAI-Platform
cd HealthAI-Platform

# Optional: create a .env file to override defaults (see "Environment Variables" below).
# Every variable has a working default, so this step can be skipped for local use.

docker compose up -d --build          # or: make up
docker compose ps                     # wait until services are "healthy"
```

Windows (PowerShell):

```powershell
.\scripts\setup-local.ps1             # builds & starts the stack, waits for health
.\scripts\setup-local.ps1 -Tools      # + pgAdmin on http://localhost:5050
.\scripts\smoke-test.ps1              # health checks + demo login
```

| URL | What |
|---|---|
| http://localhost:3000 | Web app (log in with the [demo credentials](#-demo-credentials)) |
| http://localhost:8080/swagger-ui.html | Java API – Swagger UI |
| http://localhost:8080/actuator/health | Java health |
| http://localhost:8000/docs | AI service – Swagger UI |
| http://localhost:8000/health | AI health (`provider`, `index_documents`) |
| http://localhost:5050 | pgAdmin (`docker compose --profile tools up -d`) |

Useful commands:

```bash
make logs SERVICE=backend-java    # tail logs
make smoke                        # ./scripts/smoke-test.sh
make psql                         # psql into the database
make down                         # stop
make clean                        # stop and DELETE volumes (DB, FAISS index, uploads)
```

## 🔧 Environment Variables

> ℹ️ A `.env.example` file could **not** be committed to this repository because of an organisation content policy.
> Create a `.env` file in the repository root yourself if you need to override anything — Docker Compose reads it
> automatically. All variables below have the defaults shown, which work for local development.
> **Never use the dev defaults for `JWT_SECRET`, `INTERNAL_API_KEY` or database passwords outside your machine.**

```dotenv
# ---------- PostgreSQL ----------
POSTGRES_DB=healthai
POSTGRES_USER=healthai
POSTGRES_PASSWORD=healthai
POSTGRES_PORT=5432

# ---------- Shared secrets (dev defaults – CHANGE in any shared environment) ----------
# Base64-encoded key, >= 256 bits. Generate: openssl rand -base64 64
JWT_SECRET=ZGV2LWp3dC1zZWNyZXQtY2hhbmdlLW1lLWRldi1qd3Qtc2VjcmV0LWNoYW5nZS1tZQ==
INTERNAL_API_KEY=dev-internal-key

# ---------- Java API (backend-java) ----------
API_PORT=8080
JWT_ACCESS_TTL_MINUTES=15
JWT_REFRESH_TTL_DAYS=7
STORAGE_TYPE=local                  # local | s3
S3_BUCKET=                          # required when STORAGE_TYPE=s3
AWS_REGION=us-east-1
CORS_ALLOWED_ORIGINS=http://localhost:3000,http://localhost:5173
JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75
# Also supported (application.yml): DB_URL, DB_USERNAME, DB_PASSWORD, DB_POOL_SIZE, AI_SERVICE_URL,
# AI_CONNECT_TIMEOUT (5s), AI_READ_TIMEOUT (60s), STORAGE_LOCAL_DIR, CLINIC_TIMEZONE (UTC), LOG_LEVEL, SERVER_PORT

# ---------- AI service (backend-ai) ----------
AI_PORT=8000
AI_PROVIDER=mock                    # mock | bedrock
BEDROCK_CHAT_MODEL_ID=anthropic.claude-3-sonnet-20240229-v1:0
BEDROCK_EMBED_MODEL_ID=amazon.titan-embed-text-v2:0
CHUNK_SIZE=1000
CHUNK_OVERLAP=150
RAG_TOP_K=4
LOG_LEVEL=INFO
# Only for AI_PROVIDER=bedrock (or use the override file + ~/.aws mount)
AWS_ACCESS_KEY_ID=
AWS_SECRET_ACCESS_KEY=
AWS_SESSION_TOKEN=
# Also supported: FAISS_INDEX_DIR (/data/faiss), MAX_UPLOAD_MB (10), LLM_TEMPERATURE (0.2),
# LLM_MAX_TOKENS (1024), BEDROCK_MAX_RETRIES (3), CORS_ALLOWED_ORIGINS

# ---------- Frontend ----------
FRONTEND_PORT=3000
VITE_API_BASE_URL=/api/v1           # build arg; nginx proxies /api/ to backend-java

# ---------- pgAdmin (profile "tools") ----------
PGADMIN_EMAIL=admin@healthai.com
PGADMIN_PASSWORD=admin
PGADMIN_PORT=5050
```

## 💻 Running Services Locally (without Docker)

Start only the database in Docker, then run each service from source:

```bash
docker compose up -d postgres
```

### Java API (`backend-java`)

```bash
cd backend-java
./mvnw spring-boot:run                    # Windows: .\mvnw.cmd spring-boot:run
# Defaults: DB jdbc:postgresql://localhost:5432/healthai (healthai/healthai),
#           AI_SERVICE_URL=http://localhost:8000, STORAGE_TYPE=local
```

Flyway creates the schema (`db/migration`) and seeds demo data (`db/sample-data`) on first start. API: http://localhost:8080/api/v1,
Swagger: http://localhost:8080/swagger-ui.html. Build a jar with `./mvnw -DskipTests package`.

### AI service (`backend-ai`)

```bash
cd backend-ai
python -m venv .venv
source .venv/bin/activate                 # Windows: .\.venv\Scripts\Activate.ps1
pip install -r requirements-dev.txt

export AI_PROVIDER=mock                   # Windows: $env:AI_PROVIDER = "mock"
export FAISS_INDEX_DIR=./data/faiss       # Windows: $env:FAISS_INDEX_DIR = ".\data\faiss"
uvicorn app.main:app --reload --port 8000
```

Optional: index the bundled sample report and run a RAG query + analysis with
`python scripts/ingest_sample.py --base-url http://localhost:8000 --api-key dev-internal-key`. Set
`JWT_SECRET` to the same value as Java if you want to call the AI API with user Bearer tokens.

### Frontend (`frontend`)

```bash
cd frontend
npm install                               # or: npm ci
npm run dev                               # http://localhost:5173
# Talks to http://localhost:8080/api/v1 by default; override with VITE_API_BASE_URL in frontend/.env.local
```

`npm run build` produces `dist/`; `npm run preview` serves it on port 4173.

## 🔑 Demo Credentials

Seeded by `backend-java/src/main/resources/db/sample-data/V3__sample_data.sql`, which Flyway loads only when
`classpath:db/sample-data` is in `spring.flyway.locations` (the default for local, Docker Compose and the dev
overlay). The `aws` profile and the prod overlay (`FLYWAY_LOCATIONS=classpath:db/migration`) run schema
migrations only, so these users never exist in prod:

| Role | Email | Password | Notes |
|---|---|---|---|
| Patient | `demo@healthai.com` | `Password@123` | Has sample appointments, medications, intakes, vitals, reports and a chat session |
| Admin | `admin@healthai.com` | `Password@123` | Can call `GET /api/v1/admin/audit-logs` |
| Doctors | e.g. `sarah.johnson@healthai.com` | `Password@123` | Cardiology, Endocrinology, General Medicine, Dermatology, Neurology (Mon–Fri 09:00–17:00) |

> These are public demo credentials — never seed them in a real environment.

## 🧠 Enabling AWS Bedrock

1. In the AWS console → **Amazon Bedrock → Model access**, enable **Anthropic Claude 3 Sonnet** and
   **Amazon Titan Text Embeddings V2** in your region (default `us-east-1`).
2. Make credentials available — either an AWS profile in `~/.aws` or `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY`
   (/`AWS_SESSION_TOKEN`) in `.env`. The IAM principal needs `bedrock:InvokeModel` (and streaming variant) for both
   model IDs.
3. Switch the provider:

   ```bash
   cp docker-compose.override.example.yml docker-compose.override.yml   # or: make up-bedrock
   docker compose up -d --build
   curl -s http://localhost:8000/health    # → "provider": "bedrock"
   ```

   Running from source: `AI_PROVIDER=bedrock AWS_REGION=us-east-1 uvicorn app.main:app --port 8000`.
4. **Re-ingest documents** after switching: mock hash embeddings and Titan embeddings are not compatible. Use
   `make clean` (wipes volumes) or delete and re-upload reports.

On EKS the AI pod gets Bedrock access through **IRSA** — no static keys. See
[docs/02-bedrock-guide.md](docs/02-bedrock-guide.md).

## 🧪 Running Tests

| Module | Command | Notes |
|---|---|---|
| Java | `cd backend-java && ./mvnw -B verify` (Windows `.\mvnw.cmd verify`) | Uses H2 in PostgreSQL mode (`application-test.yml`); no Docker needed |
| Python | `cd backend-ai && AI_PROVIDER=mock python -m pytest -q` | Fully offline; lint with `ruff check .` |
| Frontend | `cd frontend && npx vitest run` (or `CI=true npm test`) | jsdom + Testing Library; lint with `npm run lint` |
| All | `make test` | Runs the three suites |
| Running stack | `make smoke` / `.\scripts\smoke-test.ps1` | Health endpoints + demo login (local/dev only — prod has no demo users) |
| IaC | `make tf-validate`, `make k8s-validate` | Terraform validate, kubeconform on rendered overlays |

## ☁️ Deploying to AWS

High level (full guide: [docs/10-aws-deployment-guide.md](docs/10-aws-deployment-guide.md)):

1. **Provision infrastructure** with Terraform (`deploy/terraform`): VPC, EKS, RDS PostgreSQL 16, S3 (KMS), ECR,
   Secrets Manager (JWT secret, internal API key), IAM/IRSA roles, GitHub OIDC role, CloudWatch alarms/dashboard.

   ```bash
   make tf-plan ENV=dev && make tf-apply
   ```

2. **Install cluster add-ons**: AWS Load Balancer Controller, External Secrets Operator and metrics-server (for
   the HPAs) — all installed via Helm by `scripts/deploy-aws.sh`.
3. **Build & push images** to ECR, then **render & apply** the kustomize overlay
   (`deploy/k8s/overlays/dev|prod`) — placeholders such as `ACCOUNT_ID`, `RDS_ENDPOINT` and the certificate ARN are
   replaced from Terraform outputs.

   ```bash
   ACM_CERT_ARN=arn:aws:acm:... APP_HOST=dev.healthai.example.com ./scripts/deploy-aws.sh dev
   # options: --skip-terraform, --skip-build     (or: make deploy-aws ENV=dev)
   ```

4. Point DNS at the ALB created by the Ingress (`/api` → backend-java, `/` → frontend).

The **prod** overlay uses RDS (`sslmode=require`), `AI_PROVIDER=bedrock`, `STORAGE_TYPE=s3`, External Secrets,
`SPRING_PROFILES_ACTIVE=docker,aws`, schema-only Flyway migrations (`FLYWAY_LOCATIONS=classpath:db/migration`,
so no demo users — the smoke test's demo login only works locally and in dev), and 3/3/2 replicas
(frontend/java/ai).

## 🔄 CI/CD

| Workflow | Trigger | What it does |
|---|---|---|
| `ci.yml` | pull requests, push to `main`/`develop`, manual | Java 21 `mvn verify` (+ test reports), Python 3.12 ruff + pytest (+ coverage), Node 20 lint/test/build (+ dist artifact), Terraform fmt/validate, kubeconform on kustomize overlays, `docker compose config` validation |
| `cd.yml` | push to `main` | Per-service matrix: OIDC login to AWS, build image, **Trivy** scan (SARIF upload + fail on fixable CRITICAL), push immutable SHA tag to ECR; then deploy **dev**, then **prod** |
| `deploy-env.yml` | reusable | Render overlay with image tag, server-side dry run, `kubectl apply`, wait for rollouts, **automatic rollback on failure**, in-cluster smoke test, upload rendered manifests |
| `codeql.yml` | push/PR to `main`, weekly | CodeQL analysis + **Checkov** IaC scan |
| `dependabot.yml` | scheduled | Dependency update PRs |

Production deployment is gated by the GitHub `prod` environment (configure required reviewers). No long-lived AWS
keys are stored in GitHub — authentication uses OIDC.

## 📚 Documentation Index

| # | Document | Topic |
|---|---|---|
| 01 | [System Design](docs/01-system-design.md) | Architecture, C4 diagrams, flows, ER model, patterns, security, AWS topology |
| 02 | [Amazon Bedrock Guide](docs/02-bedrock-guide.md) | Models, Converse API, embeddings, IAM, cost |
| 03 | [RAG Guide](docs/03-rag-guide.md) | Loading, chunking, embeddings, FAISS, retrieval, citations |
| 04 | [LangChain Guide](docs/04-langchain-guide.md) | LCEL, prompts, tools, structured output |
| 05 | [LangGraph Guide](docs/05-langgraph-guide.md) | State graphs, supervisor routing, checkpointers |
| 06 | [Agentic AI Guide](docs/06-agentic-ai-guide.md) | Agents, tools, multi-agent patterns, safety guardrails |
| 07 | [Java & Spring Boot Guide](docs/07-java-springboot-guide.md) | Layers, security, JPA, Flyway, testing |
| 08 | [React Guide](docs/08-react-guide.md) | SPA structure, React Query, auth flow, MUI |
| 09 | [PostgreSQL Guide](docs/09-postgresql-guide.md) | Schema, constraints, indexes, JSONB |
| 10 | [AWS Deployment Guide](docs/10-aws-deployment-guide.md) | Terraform, EKS, kustomize, IRSA, CI/CD |
| 11 | [API Documentation](docs/11-api-documentation.md) | Every Java and AI endpoint with examples |
| 12 | [Learning Roadmap](docs/12-learning-roadmap.md) | Suggested order to study the codebase and docs |
| 13 | [Interview Questions](docs/13-interview-questions.md) | Consolidated interview preparation |

Module-level READMEs: [frontend](frontend/README.md) · [backend-java](backend-java/README.md) ·
[backend-ai](backend-ai/README.md).

## 🛠 Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| `backend-java` stays *starting/unhealthy* | Waits for healthy `postgres` and `backend-ai`; first Maven build is slow | `docker compose logs -f backend-java`; give it 1–2 min (`start_period: 60s`) |
| Port already in use (5432/8080/8000/3000) | Local Postgres or other app | Set `POSTGRES_PORT`, `API_PORT`, `AI_PORT`, `FRONTEND_PORT` in `.env` |
| `JWT_SECRET must be a base64 encoded key of at least 256 bits` | Secret too short / not base64 | `openssl rand -base64 64` and set the same value for Java and AI |
| Login works but every call returns 401 | Clock skew or different `JWT_SECRET` between restarts | Keep the secret stable; log in again |
| Browser CORS error when running `npm run dev` | Origin not allowed | Ensure `CORS_ALLOWED_ORIGINS` includes `http://localhost:5173` |
| Report stays `FAILED` | AI service down, or image/scanned PDF with no extractable text (no OCR) | Check `docker compose logs backend-ai`; upload a text-based PDF; press *Analyze* to retry ingestion |
| *Analyze* returns 409 | Report still `PROCESSING` | Wait a few seconds and retry |
| *Analyze* returns 503 | AI service unreachable | `docker compose restart backend-ai`; check `http://localhost:8000/health` |
| Chat reply says the assistant is temporarily unavailable | Java could not reach the AI service (fallback reply) | Check `AI_SERVICE_URL`, `INTERNAL_API_KEY` equal on both services |
| AI returns 401 `Invalid internal API key` | Keys differ | Set the same `INTERNAL_API_KEY` for `backend-java` and `backend-ai` |
| Bedrock `AccessDeniedException` / `ValidationException` | Model access not enabled, wrong region or model ID | Enable model access in the Bedrock console; check `AWS_REGION`, `BEDROCK_*_MODEL_ID` |
| RAG answers are poor after switching provider | Index built with mock embeddings | Wipe FAISS volume (`make clean`) and re-upload |
| Upload rejected `File content does not match its declared type` | Renamed file / wrong MIME | Upload a genuine PDF/PNG/JPG |
| `413` on upload | File > 10 MB | Compress or split the file |
| Python `faiss` import error on Windows | Wheel unavailable | The service falls back to a NumPy index automatically; or use Docker/WSL |
| Want a clean database | Old volume with previous data | `make clean` (or `docker compose down -v`) then `make up` |

## ⚕️ Medical Disclaimer

HealthAI Platform is provided **for educational and demonstration purposes only**. The information produced by this
software — including AI-generated summaries, report analyses, risk levels, symptom triage, drug-interaction checks and
chat responses — **is not medical advice** and is **not a substitute for professional medical advice, diagnosis or
treatment**. AI output can be incomplete or wrong. Always seek the advice of a qualified healthcare provider with any
questions about a medical condition, and **never disregard professional advice or delay seeking it because of
something you read in this application**.

**If you think you may have a medical emergency, call your local emergency number immediately** (e.g. 911 / 112 / 108).

This project is not certified under HIPAA, GDPR, MDR/FDA or any other regulatory framework. Do not use it to store
real patient data without a full security, privacy and compliance review.
