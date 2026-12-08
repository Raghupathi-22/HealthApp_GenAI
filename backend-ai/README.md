# HealthAI Platform – `backend-ai` (Python AI service)

FastAPI service that powers the AI features of HealthAI: a **LangGraph multi-agent assistant**,
**RAG over the user's own medical reports** (FAISS), **structured report analysis**, and
**Amazon Bedrock** integration (Claude 3 Sonnet + Titan embeddings). It is called by
`backend-java` (service-to-service, `X-Internal-Api-Key`) and implements the
"Python AI API" section of the shared `CONTRACT.md`.

> Runs **fully offline** by default (`AI_PROVIDER=mock`): a deterministic rule-based chat
> model and hash embeddings replace Bedrock, so you can develop and test without AWS.

## Architecture

```
            backend-java  ──X-Internal-Api-Key / X-User-Id──►  FastAPI (app/main.py)
                                                                │  request-id middleware, CORS,
                                                                │  JSON logs, exception handlers
      ┌─────────────────────────┬───────────────────────────────┼─────────────────────────┐
  /ai/v1/chat           /ai/v1/agents/{a}/invoke       /ai/v1/documents/*           /ai/v1/rag/query
      │                         │                        │ ingest / delete / analyze     │
      ▼                         ▼                        ▼                               ▼
 LangGraph StateGraph (agents/graph.py)          RAGPipeline (rag/pipeline.py)    ReportAnalyzer
 guard ─► router ─► {symptom|report|medication|   loader → chunker → FaissVectorStore  (services/)
   │       appointment|health_coach}_agent ─►     retriever → prompt | llm | parser
   └──────(emergency)────────────────────► finalize (disclaimer, memory via MemorySaver)
                                  │
                       llm/providers.py: get_chat_model() / get_embeddings()
                       ├─ bedrock → ChatBedrockConverse (Claude 3 Sonnet) + BedrockEmbeddings (Titan v2)
                       └─ mock    → MockChatModel + HashEmbeddings (offline, deterministic)
```

### Package layout

| Module | Purpose |
|---|---|
| `app/main.py` | App factory `create_app()`, lifespan, CORS, request-id middleware, error handlers, routers |
| `app/core/config.py` | `Settings` (pydantic-settings) – all env vars |
| `app/core/security.py` | `require_auth` (internal API key **or** HS256 Bearer JWT), `ensure_user_scope` |
| `app/core/logging.py` | One-line JSON logs with `request_id` (CloudWatch-friendly) |
| `app/core/errors.py` | Domain exceptions → HTTP status codes |
| `app/llm/providers.py` | Provider factory (Bedrock vs mock) |
| `app/llm/mock.py` | `MockChatModel` (LangChain `BaseChatModel`) and `HashEmbeddings` |
| `app/llm/bedrock_client.py` | Raw boto3 `invoke_model` helper (Claude Messages API) with retries |
| `app/rag/loader.py` | PDF (pypdf) / text / image-placeholder extraction |
| `app/rag/chunker.py` | `RecursiveCharacterTextSplitter` + metadata (`user_id`, `document_id`, `title`, `page`) |
| `app/rag/vector_store.py` | `FaissVectorStore`: per-user FAISS index, JSON metadata, delete-by-document, S3 snapshots, NumPy fallback, multi-process-safe writes (`flock`) + reload on change |
| `app/rag/retriever.py` | User-scoped semantic search, context formatting, `sources` |
| `app/rag/pipeline.py` | `RAGPipeline.ingest()` / `.query()` (LCEL with citations) |
| `app/agents/state.py` | `AgentState` TypedDict |
| `app/agents/prompts.py` | System prompts for router, RAG, analyzer and each agent |
| `app/agents/tools.py` | `@tool`s: `retrieve_medical_context`, `check_drug_interactions`, `calculate_bmi`, `triage_symptoms`, `suggest_specialty`, `find_appointment_slots` |
| `app/agents/router.py` | `IntentRouter`: LLM structured output → keyword fallback |
| `app/agents/*_agent.py` | Five specialist agents (tools + LLM composition) |
| `app/agents/safety.py` | Emergency red-flag detection, crisis message, disclaimer |
| `app/agents/graph.py` | `HealthAgentGraph` – LangGraph `StateGraph` compiled with `MemorySaver` |
| `app/services/report_analyzer.py` | JSON report analysis (robust parsing + heuristic lab parser fallback) |
| `app/services/container.py` | `ServiceContainer` – wires all singletons |
| `app/api/routes/*.py` | `health`, `chat`, `documents`, `rag`, `agents` routers |
| `app/schemas/*.py` | Pydantic v2 request/response models (snake_case) |

## API (base `/ai/v1`, snake_case)

All endpoints except `GET /health` need `X-Internal-Api-Key: <INTERNAL_API_KEY>` (optionally with
`X-User-Id`) **or** `Authorization: Bearer <access JWT>` signed with `JWT_SECRET`. When a user identity
is present it must match the `user_id` in the request (else 403).

| Method & path | Body | Response |
|---|---|---|
| `GET /health` | – | `{status, provider, index_documents}` |
| `POST /ai/v1/chat` | `{user_id, session_id, message, history:[{role,content}]}` | `{reply, agent, intent, sources[], disclaimer}` |
| `POST /ai/v1/documents/ingest` | multipart `file`, `user_id`, `document_id`, `title` | `{document_id, chunks, pages, status:"INDEXED"}` |
| `DELETE /ai/v1/documents/{document_id}?user_id=` | – | 204 |
| `POST /ai/v1/documents/{document_id}/analyze` | `{user_id}` | `{summary, findings[], abnormal_values[{name,value,reference_range,severity}], recommendations[], risk_level}` |
| `POST /ai/v1/rag/query` | `{user_id, question, top_k}` | `{answer, sources[]}` |
| `POST /ai/v1/agents/{agent}/invoke` | `{user_id, message, context:{}}` | `{agent, reply, data:{}}` |

`agent` ∈ `symptom | report | medication | appointment | health_coach`. `source` =
`{document_id, title, page, snippet, score}`. Errors: `{"detail": ..., "request_id": ...}`.
Interactive docs: `http://localhost:8000/docs`.

Chat `agent` is the graph node (`symptom_agent`, …, or `safety_guard` for emergencies) and
`intent` is the short intent (`symptom`, …, or `emergency`). The disclaimer is appended to `reply`
(so Java persists it) **and** returned separately in `disclaimer`.

## Environment variables

| Variable | Default | Notes |
|---|---|---|
| `AI_PROVIDER` | `mock` | `mock` or `bedrock` |
| `AWS_REGION` | `us-east-1` | Bedrock / S3 region |
| `BEDROCK_CHAT_MODEL_ID` | `anthropic.claude-3-sonnet-20240229-v1:0` | |
| `BEDROCK_EMBED_MODEL_ID` | `amazon.titan-embed-text-v2:0` | |
| `FAISS_INDEX_DIR` | `/data/faiss` | per-user sub-directories |
| `S3_BUCKET` | *(empty)* | optional FAISS snapshot bucket (`faiss-index/<user>/`) |
| `INTERNAL_API_KEY` | `dev-internal-key` | shared with backend-java |
| `JWT_SECRET` | *(empty)* | same base64 secret as Java; enables direct Bearer calls |
| `CHUNK_SIZE` / `CHUNK_OVERLAP` | `1000` / `150` | splitter settings |
| `RAG_TOP_K` | `4` | default retrieval depth |
| `LOG_LEVEL` | `INFO` | |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173,http://localhost:8080` | comma-separated |
| `MAX_UPLOAD_MB` | `10` | ingest size limit |
| `LLM_TEMPERATURE` / `LLM_MAX_TOKENS` / `BEDROCK_MAX_RETRIES` | `0.2` / `1024` / `3` | model tuning |
| `UVICORN_WORKERS`, `PORT` | `2`, `8000` | Docker only |

Values can also be placed in a local `.env` file (read automatically).

## Run locally

```powershell
cd backend-ai
py -3.12 -m venv .venv ; .\.venv\Scripts\Activate.ps1      # Linux/macOS: python3.12 -m venv .venv && source .venv/bin/activate
pip install -r requirements-dev.txt
$env:FAISS_INDEX_DIR = "./data/faiss"                       # export FAISS_INDEX_DIR=./data/faiss
uvicorn app.main:app --reload --port 8000
python scripts/ingest_sample.py                              # ingest + query + analyze the sample report
```

## Test & lint

```bash
pytest -q          # 93 tests, fully offline (mock provider, tmp FAISS dirs)
ruff check app tests
```

## Docker

```bash
docker build -t healthai/backend-ai .
docker run -p 8000:8000 -v faiss-data:/data/faiss -e UVICORN_WORKERS=2 healthai/backend-ai
```

Multi-stage `python:3.12-slim`, runs as non-root UID 10001, `HEALTHCHECK` on `/health`.

## Enabling Amazon Bedrock

1. In the AWS console → Bedrock → *Model access*, enable **Claude 3 Sonnet** and **Titan Text Embeddings V2** in your region.
2. Provide credentials via the default AWS chain (`aws configure`, env vars, or IRSA on EKS) with
   `bedrock:InvokeModel` (and `s3:GetObject/PutObject/ListBucket` if `S3_BUCKET` is set).
3. Set `AI_PROVIDER=bedrock` (and optionally the model ids / region) and restart.

Notes: switching embedding provider changes vector dimensions, so re-ingest documents (or use a fresh
`FAISS_INDEX_DIR`). `app/llm/bedrock_client.py` shows the raw `invoke_model` call used underneath.

## Design notes / production considerations

- **Safety first**: the emergency guard runs before any LLM call; every reply carries a disclaimer;
  self-harm messages get crisis-line guidance.
- **Isolation**: one FAISS index per user + metadata filter; user ids are sanitised for paths.
- **No pickle**: vector metadata is JSON, so S3 snapshots cannot inject code on load.
- **Multi-process safe index**: several uvicorn workers / replicas may share `FAISS_INDEX_DIR`. Writes
  (`add_document`/`delete_document`) take an exclusive `fcntl.flock` on `<user_dir>/.lock` (plus an in-process
  lock; on Windows only the in-process lock) and re-read the latest store under the lock; reads reload a user's
  index when `store.json`'s mtime changes. On EKS the PVC is ReadWriteOnce, so replicas are co-located on one
  node (EFS/RWX is needed to spread them).
- **Memory**: `MemorySaver` is in-process and per worker, but Java sends the conversation `history` with every
  `/ai/v1/chat` request; the graph seeds a new thread from it when no checkpoint exists and replaces a stale
  checkpoint (last message differs from Java's), so continuity works across workers/replicas without sticky
  sessions. A shared checkpointer (e.g. Postgres/Redis) is an optimization.
- **Images**: no OCR – images are registered with a placeholder chunk (Textract / Claude vision is the upgrade path).
- **PHI**: request bodies are never logged.
