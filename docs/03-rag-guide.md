# 03 — RAG Guide: Retrieval-Augmented Generation over Medical Reports

> **Scope.** Theory of RAG and a line-by-line walk through HealthAI's real pipeline:
> upload in Java → text extraction → chunking → embeddings → per-user FAISS index (disk + optional S3) →
> semantic search → context formatting → Claude answer with `[n]` citations, plus structured report analysis.
>
> **Files covered:** `backend-ai/app/rag/loader.py`, `chunker.py`, `vector_store.py`, `retriever.py`,
> `pipeline.py`; `backend-ai/app/services/report_analyzer.py`; `backend-ai/app/api/routes/documents.py`,
> `rag.py`; `backend-ai/app/schemas/documents.py`, `rag.py`, `common.py`; `backend-ai/app/agents/tools.py`
> (`make_retrieve_medical_context_tool`), `report_agent.py`; Java `ReportServiceImpl`,
> `ReportIngestionService`, `AiServiceClient`.

---

## Table of contents

1. [RAG theory in 5 minutes](#1-rag-theory-in-5-minutes)
2. [Architecture](#2-architecture)
3. [End-to-end flow (Java → Python)](#3-end-to-end-flow-java--python)
4. [Step 1 — Text extraction: `loader.py`](#4-step-1--text-extraction-loaderpy)
5. [Step 2 — Chunking: `chunker.py`](#5-step-2--chunking-chunkerpy)
6. [Step 3 — Embeddings](#6-step-3--embeddings)
7. [Step 4 — Vector storage: `vector_store.py`](#7-step-4--vector-storage-vector_storepy)
8. [Step 5 — Retrieval & formatting: `retriever.py`](#8-step-5--retrieval--formatting-retrieverpy)
9. [Step 6 — Generation with citations: `pipeline.py`](#9-step-6--generation-with-citations-pipelinepy)
10. [Structured analysis: `report_analyzer.py`](#10-structured-analysis-report_analyzerpy)
11. [API routes & schemas](#11-api-routes--schemas)
12. [RAG inside the agents](#12-rag-inside-the-agents)
13. [Sequence diagrams](#13-sequence-diagrams)
14. [Security](#14-security)
15. [Deployment & scaling](#15-deployment--scaling)
16. [Evaluation](#16-evaluation)
17. [Tuning guide](#17-tuning-guide)
18. [Failure modes & troubleshooting](#18-failure-modes--troubleshooting)
19. [Study notes](#19-study-notes)
20. [Interview questions & answers](#20-interview-questions--answers)
21. [Practical exercises](#21-practical-exercises)

---

## 1. RAG theory in 5 minutes

LLMs know general medicine but **not this patient's lab report**. Fine-tuning per patient is impossible and
unsafe. **Retrieval-Augmented Generation** fixes this at inference time:

```
answer = LLM( instructions + retrieve(question, user_documents) + question )
```

Two phases:

| Phase | Steps | When |
|---|---|---|
| **Indexing (offline)** | load → clean → chunk → embed → store vectors + metadata | On upload |
| **Query (online)** | embed question → nearest-neighbour search → (filter / re-rank) → build prompt with numbered context → generate → return answer + sources | Every question |

Why RAG for HealthAI:

* **Grounding** — answers cite the user's own report (`[1] Labs, page 1`), reducing hallucination.
* **Freshness** — new uploads are searchable immediately; no re-training.
* **Isolation / access control** — retrieval is filtered by `user_id`; the model only sees authorised data.
* **Explainability** — `sources[]` (document, page, snippet, score) is shown in the UI.

Core concepts:

* **Embedding** — a dense vector where semantic similarity ≈ geometric closeness.
* **Cosine similarity** — `cos(a,b) = a·b / (|a||b|)`; with unit vectors it is just the dot product.
* **k-NN search** — find the k vectors with the highest similarity. Exact (flat) vs approximate (IVF, HNSW).
* **Chunking** — documents are split so each vector represents a focused piece of text that fits in the prompt.
* **Top-k & context window** — more chunks = better recall but more tokens, cost and distraction.

---

## 2. Architecture

```mermaid
flowchart TB
    subgraph Java["backend-java"]
        RC[ReportController<br/>POST /api/v1/reports] --> RSI[ReportServiceImpl.upload]
        RSI --> FS[(FileStorageService<br/>local / S3)]
        RSI -- "ReportUploadedEvent<br/>(AFTER_COMMIT, @Async)" --> RIS[ReportIngestionService.ingest]
        RIS --> AIC[AiServiceClient.ingestDocument]
        CH[ChatServiceImpl] --> AIC2[AiServiceClient.chat]
        RSI2[ReportServiceImpl.analyze] --> AIC3[AiServiceClient.analyzeDocument]
    end

    subgraph Py["backend-ai"]
        DR["routes/documents.py<br/>/ingest · DELETE · /analyze"]
        QR["routes/rag.py<br/>/rag/query"]
        CR["routes/chat.py → HealthAgentGraph → ReportAgent"]
        PL[RAGPipeline]
        LD[loader.load_document]
        CK[chunker.chunk_pages]
        VS[FaissVectorStore]
        RT[Retriever]
        RA[ReportAnalyzer]
        EM[(Embeddings<br/>Titan v2 / Hash)]
        LLM[(Chat model<br/>Claude 3 Sonnet / Mock)]
        DISK[("FAISS_INDEX_DIR/&lt;user_key&gt;/<br/>index.faiss + store.json")]
        S3[(S3 faiss-index/&lt;user_key&gt;/)]
    end

    AIC --> DR --> PL
    PL --> LD --> CK --> VS
    VS --> EM
    VS <--> DISK
    VS <-. snapshots .-> S3
    AIC3 --> DR --> RA --> VS
    RA --> LLM
    QR --> PL --> RT --> VS
    PL --> LLM
    AIC2 --> CR --> RT
```

**Design patterns**

| Pattern | Where |
|---|---|
| **Pipeline / Facade** | `RAGPipeline` hides loader → chunker → store (ingest) and retriever → LLM (query) behind two methods. |
| **Repository** | `FaissVectorStore` is a repository of chunks with add/delete/search/get APIs; storage details (FAISS vs NumPy, disk, S3) hidden. |
| **Strategy (+ graceful fallback)** | `_IndexImpl = _FaissIndex if FAISS_AVAILABLE else _NumpyIndex`. |
| **Tenant-per-index (silo multi-tenancy)** | One index directory per user + metadata filter (defence in depth). |
| **Value objects** | `LoadedDocument`, `RetrievedChunk` (frozen), `IngestResult`, `RAGAnswer`. |
| **Write-ahead-ish atomic persist** | `store.json.tmp` + `os.replace`. |
| **Fallback / degrade** | `ReportAnalyzer` → `heuristic_analysis`; rebuild index from JSON records if the binary index is corrupt. |
| **LCEL chain** | `ChatPromptTemplate | llm | StrOutputParser()`. |

---

## 3. End-to-end flow (Java → Python)

### 3.1 Upload & ingest

1. User uploads a PDF via `POST /api/v1/reports` (multipart `file`, `title`, `reportType`, `reportDate`).
2. `ReportServiceImpl` validates type/size, stores the file under a user-prefixed key via `FileStorageService`,
   saves `MedicalReport(status=UPLOADED)` and publishes `ReportUploadedEvent`.
3. `ReportIngestionService.onReportUploaded` (`@Async @TransactionalEventListener(AFTER_COMMIT)`) runs **after
   the DB commit** in a background thread:
   * tx: set `PROCESSING`;
   * load bytes from storage, call `AiServiceClient.ingestDocument(userId, reportId, title, fileName,
     contentType, bytes)` — **outside any DB transaction** (so a slow embedding call doesn't hold a connection);
   * tx: set `INDEXED` if a response came back, else `FAILED` with an error message.
4. Python `POST /ai/v1/documents/ingest` → `RAGPipeline.ingest()` → returns
   `{document_id, chunks, pages, status:"INDEXED"}`.

The **report UUID from Postgres is the `document_id` in FAISS** — the join key between the relational world and
the vector world, and the value that comes back in `sources[].document_id`.

### 3.2 Query paths

| Path | Endpoint | Used by |
|---|---|---|
| Chat (agentic) | `POST /ai/v1/chat` → router → `report_agent` → `retrieve_medical_context` tool | Java `ChatServiceImpl` |
| Direct agent | `POST /ai/v1/agents/report/invoke` | Integrations / testing |
| Plain RAG QA | `POST /ai/v1/rag/query` → `RAGPipeline.query` | Contract endpoint (scripts, `scripts/ingest_sample.py`) |
| Structured analysis | `POST /ai/v1/documents/{id}/analyze` → `ReportAnalyzer` | Java `ReportServiceImpl.analyze` |

### 3.3 Delete

`ReportServiceImpl.delete` deletes the DB rows and the stored file, then calls
`AiServiceClient.deleteDocument` → `DELETE /ai/v1/documents/{id}?user_id=` → `FaissVectorStore.delete_document`
(idempotent 204). Failures on the Python side are logged only (best effort) — see §18 for the orphan-vector
implication.

---

## 4. Step 1 — Text extraction: `loader.py`

```python
PDF_TYPES = {"application/pdf", "application/x-pdf"}
IMAGE_TYPES = {"image/png", "image/jpeg", "image/jpg"}
TEXT_EXTENSIONS = (".txt", ".md", ".csv", ".json")
IMAGE_EXTENSIONS = (".png", ".jpg", ".jpeg")
```

### `@dataclass LoadedDocument`

| Field / property | Meaning |
|---|---|
| `filename`, `content_type` | From the multipart part. |
| `pages: list[str]` | `pages[i]` = text of page `i + 1`. |
| `kind` | `"pdf"`, `"image"` or `"text"`. |
| `page_count` | `len(pages)` (1 for text/image). |
| `has_text` | `True` if any page has non-whitespace text. |

### `detect_kind(filename, content_type, data) -> str`

Order matters — **magic bytes win** over client-supplied metadata:

1. `data[:5] == b"%PDF-"` **or** PDF content type **or** `.pdf` → `pdf`.
2. PNG signature `\x89PNG\r\n\x1a\n` or JPEG `\xff\xd8\xff` → `image`.
3. Image content type / extension → `image`.
4. `text/*`, text extension, empty or `application/octet-stream` → `text`.
5. Otherwise → `UnsupportedFileTypeError` (HTTP 415).

### `extract_pdf_pages(data) -> list[str]`

* `pypdf.PdfReader(io.BytesIO(data))`; if encrypted, tries `decrypt("")` (owner-password-only PDFs open fine).
* `page.extract_text() or ""` per page, stripped.
* `PdfReadError/ValueError/KeyError/TypeError` → `DocumentProcessingError` (HTTP 422).
* pypdf logger set to `ERROR` to avoid noisy warnings on malformed PDFs.

### `load_document(data, filename, content_type=None) -> LoadedDocument`

* Empty bytes → `DocumentProcessingError("Uploaded file is empty")`.
* PDF → per-page text. **Image** → a single placeholder page ("Automatic text extraction (OCR) is not enabled for
  images...") so the report is still registered and answers explain why it isn't searchable.
* Text → UTF-8 decode, fallback latin-1; a NUL byte (`\x00`) means binary → 415.
* No text at all (e.g. scanned PDF) → 422 "No extractable text found (scanned PDFs need OCR)".

> **Production upgrade:** Amazon Textract (`AnalyzeDocument` with TABLES/FORMS for lab tables) or Claude 3 vision
> through Bedrock for scanned reports and images.

---

## 5. Step 2 — Chunking: `chunker.py`

```python
def build_splitter(chunk_size: int = 1000, chunk_overlap: int = 150) -> RecursiveCharacterTextSplitter:
    if chunk_overlap >= chunk_size:
        chunk_overlap = chunk_size // 5
    return RecursiveCharacterTextSplitter(
        chunk_size=chunk_size,
        chunk_overlap=chunk_overlap,
        separators=["\n\n", "\n", ". ", " ", ""],
        add_start_index=True,
    )
```

* `RecursiveCharacterTextSplitter` tries the first separator; any piece still larger than `chunk_size` is split
  with the next one. Order: paragraphs → lines → sentences → words → characters. Lab reports are line-oriented
  (`Hemoglobin: 12.4 g/dL (13.5 - 17.5)`), so lines rarely get cut in half.
* Guard: overlap ≥ size is invalid → overlap becomes 20% of size.
* `add_start_index=True` records the character offset of each chunk in its page (`start_index`) — useful for
  highlighting.

### `chunk_pages(pages, *, document_id, user_id, title, chunk_size=1000, chunk_overlap=150, source=None)`

* Iterates pages with 1-based `page_number`, skips empty pages, splits each page **separately** (a chunk never
  spans two pages, so page citations are exact).
* Replaces metadata with the provenance contract:

```python
piece.metadata = {
    "user_id": user_id,          # tenant filter
    "document_id": document_id,  # = Java report UUID
    "title": title,              # citation label
    "page": page_number,         # 1-based
    "chunk_index": len(chunks),  # global order within the document
    "start_index": ...,          # char offset in page
    "source": source or title,   # original filename
}
```

### Why 1000 / 150 (`CHUNK_SIZE`, `CHUNK_OVERLAP`)?

| Consideration | Reasoning |
|---|---|
| Size in tokens | 1000 chars ≈ 200–250 tokens. Four chunks (`RAG_TOP_K=4`) ≈ 1K tokens of context — cheap and focused. |
| Semantic unit | A lab panel section (CBC, lipid profile) typically fits in ~400–1000 chars, so one chunk ≈ one panel. |
| Embedding quality | Titan v2 accepts 8K tokens, but a vector for a whole 10-page report is "blurry"; smaller chunks give sharper similarity. |
| Overlap 15% | A value whose reference range wraps to the next line, or a sentence crossing a boundary, still appears whole in at least one chunk. |
| Bounds | `Settings` enforce `100 ≤ chunk_size ≤ 8000`, `0 ≤ chunk_overlap ≤ 2000`. |

---

## 6. Step 3 — Embeddings

Configured by `app/llm/providers.get_embeddings`:

| `AI_PROVIDER` | Class | Dim | Nature |
|---|---|---|---|
| `bedrock` | `langchain_aws.BedrockEmbeddings("amazon.titan-embed-text-v2:0")` | 1024 | Semantic (multilingual, trained). |
| `mock` | `app.llm.mock.HashEmbeddings` | 1024 | Lexical feature hashing (unigrams + bigrams). |

Embedding happens inside the store:

```python
def _embed_documents(self, texts):  # ingest
    return _normalize(np.asarray(self.embeddings.embed_documents(texts), dtype="float32"))

def _embed_query(self, text):       # search
    return _normalize(np.asarray([self.embeddings.embed_query(text)], dtype="float32"))
```

`_normalize` divides rows by their L2 norm (zero norms → 1 to avoid NaN) and casts to `float32` (FAISS's native
type). After normalisation, **inner product == cosine similarity**, range [-1, 1].

Important: `add_document` computes embeddings **before** acquiring the user lock, so slow Bedrock calls don't
block concurrent searches for that user.

---

## 7. Step 4 — Vector storage: `vector_store.py`

### 7.1 Why a custom store instead of `langchain_community.vectorstores.FAISS`?

From the module docstring:

* **Isolation** — a separate index directory per user `FAISS_INDEX_DIR/<user_key>/`; results are additionally
  filtered on `user_id` metadata.
* **No pickle** — LangChain's FAISS wrapper persists its docstore with `pickle`; loading a pickle from a shared
  bucket is remote code execution waiting to happen (`load_local(..., allow_dangerous_deserialization=True)`).
  HealthAI stores metadata as **JSON** and the index with FAISS's own binary format.
* **Cosine similarity** — `IndexIDMap2(IndexFlatIP)` over normalised vectors.
* **Deletion by id** — `IndexIDMap2` supports `remove_ids`, needed for report deletion and re-ingestion.
* **Thread safety** — uvicorn runs sync endpoints in a thread pool; a registry lock + per-user `RLock`.
* **Multi-process safety** — several uvicorn workers or `backend-ai` replicas may share `FAISS_INDEX_DIR`: writes
  take an exclusive `fcntl.flock` on `<user_dir>/.lock` (plus an in-process write lock; on Windows, where `fcntl`
  doesn't exist, only the in-process lock) and re-read the latest store under it; readers reload a user's index
  whenever `store.json`'s mtime differs from the cached one.
* **NumPy fallback** if `faiss` cannot be imported (e.g. unusual platforms).

### 7.2 On-disk layout

```
/data/faiss/
  3f1c9a2e-...-user-uuid/          <- user_key (UUIDs pass the safe regex unchanged)
    index.faiss                    <- FAISS IndexIDMap2(IndexFlatIP) binary (or index.npz for NumPy backend)
    store.json                     <- metadata, records, document registry
    .lock                          <- flock target that serialises writers (never uploaded to S3)
```

`store.json`:

```json
{
  "user_id": "3f1c9a2e-...",
  "dim": 1024,
  "backend": "faiss",
  "next_id": 31,
  "documents": {
    "8b0e...-report-uuid": {
      "title": "CBC March",
      "chunk_ids": [1, 2, 3],
      "pages": ["page 1 full text", "page 2 full text"],
      "page_count": 2,
      "ingested_at": "2026-12-05T13:57:03.271000+00:00"
    }
  },
  "records": {
    "1": {"text": "COMPLETE BLOOD COUNT\nHemoglobin: 12.4 g/dL ...",
          "metadata": {"user_id": "...", "document_id": "...", "title": "CBC March",
                       "page": 1, "chunk_index": 0, "start_index": 0, "source": "cbc.pdf"}}
  }
}
```

Note the registry keeps the **full page texts** (`pages`) — used by `get_document_text()` for report analysis,
so analysis doesn't need the original file from Java.

### 7.3 Internal classes

| Class | Responsibility |
|---|---|
| `_FaissIndex(dim)` | Wraps `faiss.IndexIDMap2(faiss.IndexFlatIP(dim))`. `add(ids, vectors)` → `add_with_ids`; `remove(ids)` → `remove_ids`; `search(vector, k)` returns `[(id, score)]` skipping `-1`; `size` → `ntotal`; `save/load` → `faiss.write_index/read_index`. |
| `_NumpyIndex(dim)` | Same interface; brute-force `vectors @ query`, `argsort`; persisted with `np.savez` (`index.npz`, no pickle since arrays are numeric). |
| `_IndexImpl` | Selected at import: FAISS if available else NumPy. |
| `_UserIndex` (dataclass) | In-memory state of one user: `dim`, `index`, `records: {chunk_id: {text, metadata}}`, `documents: {document_id: {...}}`, `next_id`, `lock: RLock`, `store_mtime` (mtime_ns of `store.json` when loaded/persisted). |

`IndexFlatIP` is **exact** search (no training, 100% recall vs brute force). Per-user indexes are small (hundreds
to a few thousand chunks), where flat search is sub-millisecond — ANN structures (HNSW/IVF) would add complexity
without benefit.

### 7.4 `FaissVectorStore` public & private methods

| Method | What it does |
|---|---|
| `__init__(index_dir, embeddings, s3_bucket=None)` | Creates the dir, registry dict, `_registry_lock`, `_write_lock`, sets `backend = "faiss"/"numpy"`. |
| `user_key(user_id)` *(static)* | Returns the id unchanged if it matches `^[A-Za-z0-9_-]{1,64}$`, else the first 32 hex chars of SHA-256 → **prevents path traversal** (`../../etc`). |
| `_user_dir(user_id)` | `index_dir / user_key`. |
| `_get_user(user_id)` | Under the registry lock, returns the cached `_UserIndex` or loads it (lazy loading — memory only for active users); **reloads** when `store.json`'s mtime changed on disk (another worker/pod wrote it). |
| `_exclusive(user_id)` *(context manager)* | In-process `_write_lock` + exclusive `fcntl.flock` on `<user_dir>/.lock` (skipped on Windows) — serialises writers across threads, workers and pods. |
| `_load(user_id)` | If no local `store.json` and S3 is configured → `_download_snapshot`. Reads JSON; loads the binary index; on any failure **rebuilds by re-embedding** stored chunk texts (`_reembed`) — self-healing. |
| `_reembed(state)` | Embeds all record texts and adds them with their original ids. |
| `_persist(user_id, state)` | Saves index file, writes `store.json.tmp`, `os.replace` (atomic rename) → never a half-written JSON; then `_upload_snapshot` if S3 configured. |
| `_embed_documents`, `_embed_query` | See §6. |
| `_s3_prefix(user_id)` | `faiss-index/<user_key>/`. |
| `_upload_snapshot(user_id, dir)` | Uploads every non-`.tmp` file except `.lock`; exceptions logged (best effort). |
| `_download_snapshot(user_id, dir)` | Lists the prefix, downloads only known filenames (`index.faiss`, `index.npz`, `store.json`) — ignores unexpected keys. |
| `add_document(user_id, document_id, chunks, *, title="", pages=None) -> int` | Embed → `_exclusive` lock → re-read latest state (`_get_user`) → user lock → **remove previous version** (idempotent re-ingest) → create index lazily with `dim` from first vectors → allocate ids `next_id..` → add → store records (forcing `user_id`/`document_id` into metadata) → register document → persist. Returns chunk count. |
| `_remove_document_locked(state, document_id)` | Pops the registry entry, removes ids from the index and records. |
| `delete_document(user_id, document_id) -> bool` | `_exclusive` lock → re-read latest state → user lock → remove → persist if removed. |
| `search(user_id, query, k=4, document_id=None, min_score=None)` | Embed query → over-fetch → filter → return `[(Document, score)]` (see below). |
| `has_document`, `get_document_info`, `list_documents` | Registry lookups. |
| `get_document_text(user_id, document_id)` | Joined `pages` (or chunk texts as fallback); `None` if not indexed. |
| `count_documents()` | Sum of loaded users' documents + documents in un-loaded users' `store.json` on disk → `/health` `index_documents`. |

### 7.5 The search algorithm

```python
fetch = state.index.size if document_id else min(state.index.size, max(k * 4, k))
for chunk_id, score in state.index.search(vector, fetch):
    record = state.records.get(chunk_id)
    if record is None: continue                                   # stale id
    if metadata.get("user_id") != user_id: continue               # defence in depth
    if document_id and metadata.get("document_id") != document_id: continue
    if min_score is not None and score < min_score: continue
    results.append((Document(page_content=record["text"], metadata=dict(metadata)), score))
    if len(results) >= k: break
```

* **Over-fetch ×4** so post-filtering still yields k results.
* With a `document_id` filter it scans the whole (small) user index, guaranteeing the document's chunks are found.
* Returns copies of metadata so callers can't mutate stored state.

---

## 8. Step 5 — Retrieval & formatting: `retriever.py`

### `@dataclass(frozen=True) RetrievedChunk`

Fields `document_id`, `title`, `page`, `text`, `score`.

* `snippet` — whitespace-collapsed text truncated to 240 chars (`...`).
* `to_source()` — the contract shape `{document_id, title, page, snippet, score(4 dp)}`; Java maps it to
  camelCase `SourceDto` and stores it in `chat_messages.sources` (jsonb).

### `class Retriever(vector_store, top_k=4, min_score=0.01)`

* `retrieve(user_id, query, top_k=None, document_id=None) -> list[RetrievedChunk]` — delegates to
  `vector_store.search` with `min_score=0.01` (drops orthogonal/irrelevant chunks; with hash embeddings, zero
  token overlap ⇒ score ≈ 0).
* `format_context(chunks)` *(static)* — numbered blocks the LLM can cite:

```
[1] CBC March, page 1
COMPLETE BLOOD COUNT
Hemoglobin: 12.4 g/dL (13.5 - 17.5)
...

[2] CBC March, page 1
METABOLIC PANEL
Fasting Glucose: 128 mg/dL (70 - 99)
```

* `to_sources(chunks)` *(static)* — list of `to_source()` dicts; **same order as the `[n]` numbers**, so
  citation `[2]` ↔ `sources[1]`.

---

## 9. Step 6 — Generation with citations: `pipeline.py`

### Value objects

* `IngestResult(document_id, chunks, pages, status="INDEXED")`.
* `RAGAnswer(answer, sources=[])`.
* `NO_CONTEXT_ANSWER` — returned **without calling the LLM** when nothing is retrieved (saves cost and avoids
  ungrounded answers).

### `class RAGPipeline(settings, llm, vector_store, retriever)`

```python
self.prompt = ChatPromptTemplate.from_messages(
    [("system", RAG_PROMPT), ("human", "CONTEXT:\n{context}\n\nQUESTION: {question}")]
)
self.chain = self.prompt | self.llm | StrOutputParser()
```

`RAG_PROMPT` (from `app/agents/prompts.py`):

```
Agent: rag_qa
You are a medical document assistant. Answer the QUESTION using ONLY the numbered CONTEXT excerpts
from the user's own medical documents. Cite excerpts inline like [1], [2].
If the answer is not in the context, say you could not find it in the uploaded documents.
Safety rules (always apply): ... not a doctor ... emergency ... concise ... only use facts provided ...
```

| Method | Behaviour |
|---|---|
| `ingest(*, user_id, document_id, title, data, filename, content_type=None) -> IngestResult` | `load_document` → `chunk_pages` (with settings sizes; `source=filename`) → empty → 422 → `vector_store.add_document(...)`. Any non-`DocumentProcessingError` exception (Bedrock, FAISS, disk) → `AIProviderError` (502) after logging. |
| `delete(user_id, document_id) -> bool` | Delegates to the store. |
| `query(*, user_id, question, top_k=None, document_id=None) -> RAGAnswer` | Retrieve → no chunks → `NO_CONTEXT_ANSWER` → `format_context` → `chain.invoke({"context", "question"})` → errors → `AIProviderError` → returns stripped answer + `to_sources`. |

Example response of `POST /ai/v1/rag/query` (mock provider, sample report):

```json
{
  "answer": "Based on your uploaded documents:\n- HbA1c: 6.6 % (4.0 - 5.6) [1]",
  "sources": [
    {"document_id": "sample-lab-report", "title": "Sample lab report", "page": 1,
     "snippet": "CITY DIAGNOSTICS LABORATORY - LAB REPORT ...", "score": 0.4123}
  ]
}
```

(The ~800-character sample report fits in a single 1000-char chunk, so there is one source and the mock emits one
bullet per numbered block; scores depend on the embedding provider.)

---

## 10. Structured analysis: `report_analyzer.py`

`POST /ai/v1/documents/{id}/analyze` returns the `ReportAnalysis` schema (summary, findings, abnormal values,
recommendations, risk level). This is **not** top-k RAG: it reads the **whole document** (up to 15,000 chars)
because analysis must consider every value.

```mermaid
flowchart LR
    A[analyze user_id, document_id] --> B{get_document_text}
    B -- None --> X[DocumentNotFoundError 404]
    B -- text --> C["truncate to MAX_REPORT_CHARS=15000"]
    C --> D["llm.invoke(System: REPORT_ANALYZER_PROMPT,<br/>Human: REPORT TEXT:...)"]
    D --> E[extract_json_object]
    E --> F{ReportAnalysis.model_validate<br/>and summary non-empty?}
    F -- yes --> OK[return LLM analysis]
    F -- no / exception --> H[heuristic_analysis text]
    H --> OK2[return heuristic analysis]
```

### Components

| Symbol | Explanation |
|---|---|
| `MAX_REPORT_CHARS = 15000` | Cost/latency cap (~4K tokens). |
| `_VALUE_RE`, `_RANGE_RE`, `_BOUND_RE`, `_SKIP_NAMES` | Regexes for a numeric value, `low - high` / `low to high` ranges, `< x` / `> x` / "less than" bounds, and names to skip (date, age, MRN, phone, patient...). |
| `RECOMMENDATION_RULES` | Keyword → recommendation pairs (glucose/HbA1c → diabetes follow-up; lipids; anaemia; kidney; liver; thyroid; inflammation; vitamins). |
| `@dataclass LabValue` | `name, value, raw_value, unit, low, high`. Properties: `reference_range` (`"13.5-17.5 g/dL"`, `"< 200 mg/dL"`, `"> 40 mg/dL"`), `direction` (`high`/`low`/`None`), `severity` (relative deviation from the violated bound: ≥25% HIGH, ≥10% MEDIUM, else LOW). |
| `parse_lab_values(text)` | Line-by-line: first number = value, text before it = name (must contain letters, ≤ 60 chars, not a skip-name), then a range or a bound is **required**; unit = text between value and range. |
| `heuristic_analysis(text) -> ReportAnalysis` | Builds summary ("contains N measured values ...; M are outside the normal range"), findings per abnormal value, recommendations from rules + "Share this report with your doctor...", risk: any HIGH or ≥3 MEDIUM → HIGH; any abnormal → MEDIUM; else LOW. |
| `extract_json_object(text)` | Strips ```` ``` ```` fences, finds the first `{`, scans with a brace-depth counter that respects strings/escapes, `json.loads`, retry after removing trailing commas. |
| `parse_analysis(text)` | `extract_json_object` → `ReportAnalysis.model_validate` → `None` on failure or empty summary. |
| `ReportAnalyzer(llm, vector_store)` | `analyze_text(text)` (LLM → parse → fallback) and `analyze(user_id, document_id)` (user-scoped text lookup → 404 if missing). |

Worked example — sample report line `HbA1c: 6.6 % (4.0 - 5.6)`: value 6.6, unit `%`, range 4.0–5.6, direction
high, deviation (6.6−5.6)/5.6 = 17.9% → **MEDIUM**. `Hemoglobin: 12.4 g/dL (13.5 - 17.5)`: (13.5−12.4)/13.5 =
8.1% → **LOW**. `LDL Cholesterol: 158 mg/dL (< 100)`: 58% → **HIGH** ⇒ overall `risk_level = HIGH`.

Schema normalisation (`app/schemas/documents.py`): `normalise_level` maps `MODERATE→MEDIUM`, `SEVERE/CRITICAL→HIGH`,
`MILD/NORMAL→LOW`, unknown → `MEDIUM`; `findings`/`recommendations` accept a string or list; `AbnormalValue`
coerces numbers to strings. This makes LLM output robust to small schema drift.

Java persists the result as a `ReportAnalysis` entity (`ReportServiceImpl.analyze`), mapping `risk_level` to the
`RiskLevel` enum, and audits `REPORT_ANALYZED`. If the report isn't `INDEXED` yet, Java first retries ingestion
synchronously; `PROCESSING` → 409 Conflict.

---

## 11. API routes & schemas

All routes depend on `require_auth` (internal API key or JWT) and call `ensure_user_scope(principal, user_id)`.

| Route | Handler | Request | Response | Errors |
|---|---|---|---|---|
| `POST /ai/v1/documents/ingest` | `ingest_document` | multipart `file`, `user_id` (1–128), `document_id` (1–128), `title` (≤255) | `IngestResponse {document_id, chunks, pages, status:"INDEXED"}` | 401, 403, 413-like 422 (`File exceeds 10 MB limit`), 415, 422, 502 |
| `DELETE /ai/v1/documents/{document_id}?user_id=` | `delete_document` | — | 204 (idempotent) | 401, 403 |
| `POST /ai/v1/documents/{document_id}/analyze` | `analyze_document` | `AnalyzeRequest {user_id}` | `ReportAnalysis` | 404 not indexed |
| `POST /ai/v1/rag/query` | `rag_query` | `RAGQueryRequest {user_id, question (≤2000), top_k (1–20, optional)}` | `RAGQueryResponse {answer, sources[]}` | 502 on LLM failure |

Upload size guard in `ingest_document`:

```python
limit = container.settings.max_upload_bytes          # MAX_UPLOAD_MB (10) * 1024 * 1024
data = file.file.read(limit + 1)                      # read at most limit+1 bytes
if len(data) > limit:
    raise DocumentProcessingError(f"File exceeds {container.settings.max_upload_mb} MB limit")
```

Reading `limit + 1` bytes bounds memory even if a client streams a huge file.

`Source` schema (`app/schemas/common.py`): `document_id`, `title=""`, `page=None`, `snippet=""`, `score=0.0`.
All API models extend `ApiModel` (`extra="ignore"`) so the Java client can add fields without breaking Python.

curl examples:

```bash
curl -s -X POST http://localhost:8000/ai/v1/documents/ingest \
  -H "X-Internal-Api-Key: dev-internal-key" \
  -F user_id=u1 -F document_id=lab-1 -F title="Labs" \
  -F file=@backend-ai/sample_data/sample_lab_report.txt;type=text/plain

curl -s -X POST http://localhost:8000/ai/v1/rag/query \
  -H "X-Internal-Api-Key: dev-internal-key" -H "Content-Type: application/json" \
  -d '{"user_id":"u1","question":"Is my HbA1c high?","top_k":4}'

curl -s -X POST http://localhost:8000/ai/v1/documents/lab-1/analyze \
  -H "X-Internal-Api-Key: dev-internal-key" -H "Content-Type: application/json" -d '{"user_id":"u1"}'
```

`backend-ai/scripts/ingest_sample.py` performs ingest → query → analyze against a running service with only the
standard library.

---

## 12. RAG inside the agents

`app/agents/tools.make_retrieve_medical_context_tool(retriever)` builds a LangChain `@tool` closure:

```python
@tool
def retrieve_medical_context(query: str, user_id: str, top_k: int = 4, document_id: str | None = None) -> dict:
    """Search the user's own uploaded medical documents and return numbered context + sources."""
    chunks = retriever.retrieve(user_id, query, top_k, document_id)
    return {"context": Retriever.format_context(chunks), "sources": Retriever.to_sources(chunks)}
```

`ReportAgent.run` calls it with the **authenticated** `user_id` from graph state (never from the LLM), runs
`heuristic_analysis` on the retrieved context to produce FACTS about out-of-range values, and composes the reply
with `DOCUMENT CONTEXT` so Claude cites `[n]`. `sources` flow to `AgentState["sources"]` → `ChatResponse.sources` →
Java `chat_messages.sources`. Details in doc 06.

---

## 13. Sequence diagrams

### 13.1 Ingestion

```mermaid
sequenceDiagram
    autonumber
    participant U as User (React)
    participant J as ReportServiceImpl
    participant FS as FileStorage (local/S3)
    participant RIS as ReportIngestionService (@Async)
    participant AIC as AiServiceClient
    participant API as POST /ai/v1/documents/ingest
    participant PL as RAGPipeline
    participant LD as loader
    participant CK as chunker
    participant VS as FaissVectorStore
    participant EM as Titan Embeddings
    participant S3 as S3 snapshots

    U->>J: POST /api/v1/reports (multipart)
    J->>FS: store(file) under user-prefixed key
    J->>J: save MedicalReport(UPLOADED), publish ReportUploadedEvent
    J-->>U: 201 MedicalReportDto(status=UPLOADED)
    Note over J,RIS: AFTER_COMMIT
    RIS->>RIS: tx: status=PROCESSING
    RIS->>FS: load(storageKey)
    RIS->>AIC: ingestDocument(userId, reportId, title, file...)
    AIC->>API: multipart + X-Internal-Api-Key + X-User-Id
    API->>API: auth, scope, size check (≤10MB)
    API->>PL: ingest(...)
    PL->>LD: load_document(bytes) -> pages
    PL->>CK: chunk_pages(pages, 1000/150, metadata)
    PL->>VS: add_document(user, doc, chunks, pages)
    VS->>EM: embed_documents(chunk texts)
    EM-->>VS: vectors (1024-d)
    VS->>VS: flock user .lock; reload latest store; remove old version; add_with_ids; records; registry
    VS->>VS: write index.faiss + store.json (atomic)
    VS-->>S3: upload snapshot (best effort)
    API-->>AIC: {document_id, chunks, pages, status:INDEXED}
    RIS->>RIS: tx: status=INDEXED (or FAILED)
```

### 13.2 Query (`/ai/v1/rag/query`)

```mermaid
sequenceDiagram
    autonumber
    participant C as Caller
    participant API as POST /ai/v1/rag/query
    participant PL as RAGPipeline
    participant RT as Retriever
    participant VS as FaissVectorStore
    participant EM as Embeddings
    participant LLM as Claude 3 Sonnet

    C->>API: {user_id, question, top_k}
    API->>PL: query(user_id, question, top_k)
    PL->>RT: retrieve(user_id, question, k)
    RT->>VS: search(user_id, question, k, min_score=0.01)
    VS->>EM: embed_query(question)
    VS->>VS: IndexFlatIP search (fetch 4k) → filter user/doc/score → top k
    VS-->>RT: [(Document, score)]
    RT-->>PL: [RetrievedChunk]
    alt no chunks
        PL-->>API: NO_CONTEXT_ANSWER, sources=[]
    else chunks
        PL->>PL: format_context → "[1] title, page n\n..."
        PL->>LLM: RAG_PROMPT + CONTEXT + QUESTION
        LLM-->>PL: answer with [n] citations
        PL-->>API: RAGAnswer(answer, sources)
    end
    API-->>C: {answer, sources[]}
```

### 13.3 Analysis

```mermaid
sequenceDiagram
    participant J as ReportServiceImpl.analyze
    participant API as /documents/{id}/analyze
    participant RA as ReportAnalyzer
    participant VS as FaissVectorStore
    participant LLM as Claude
    J->>J: status PROCESSING? → 409; not INDEXED? → ingest sync
    J->>API: {user_id}
    API->>RA: analyze(user_id, document_id)
    RA->>VS: get_document_text(user_id, document_id)
    VS-->>RA: full text (pages joined) or None→404
    RA->>LLM: REPORT_ANALYZER_PROMPT + REPORT TEXT (≤15000 chars)
    LLM-->>RA: JSON (maybe fenced)
    RA->>RA: extract_json_object → validate → else heuristic_analysis
    RA-->>API: ReportAnalysis
    API-->>J: JSON → persist ReportAnalysis, audit
```

---

## 14. Security

| Threat | Mitigation in code |
|---|---|
| **Cross-tenant data leakage** | Separate index per user (`_user_dir`), metadata `user_id` re-check in `search`, `ensure_user_scope` on every route, `thread_id`/user scoping in agents, `user_id` passed from authenticated state not from the LLM. |
| **Path traversal via user_id** | `user_key()` allows only `[A-Za-z0-9_-]{1,64}`, otherwise SHA-256 prefix. |
| **Unsafe deserialization** | No pickle anywhere: JSON + FAISS binary + `np.savez`; S3 download only accepts three known filenames. |
| **Malicious/oversized uploads** | 10 MB cap read with `limit + 1`; magic-byte detection; NUL-byte check; pypdf exceptions → 422. |
| **Prompt injection inside documents** ("ignore previous instructions...") | Context is clearly delimited and numbered; system prompt says "use ONLY the CONTEXT"; tool `user_id` is not LLM-controlled, so injection cannot exfiltrate other users' data. Improve with XML tags and Guardrails prompt-attack filter. |
| **PHI in logs** | Logs record ids, counts, scores — never chunk text or questions. |
| **PHI at rest** | FAISS dir on an encrypted EBS volume (gp3 with KMS); S3 snapshots in a KMS-encrypted bucket (`KmsForS3` permissions). Note `store.json` contains the **full report text** — treat the volume and bucket as PHI stores. |
| **Right to erasure** | `DELETE` removes vectors, records and page text, then re-persists and re-uploads the snapshot. Old S3 object *versions* may persist if bucket versioning is on — add lifecycle rules. |

---

## 15. Deployment & scaling

* `FAISS_INDEX_DIR=/data/faiss` is mounted from PVC `faiss-index` (`ReadWriteOnce`, `gp3`, 10Gi) —
  `deploy/k8s/base/pvc-faiss.yaml`. Because EBS is RWO, `backend-ai.yaml` uses **pod affinity** to keep replicas on
  one node; spreading them across nodes needs an RWX volume (EFS) or a shared vector DB.
* **Multiple workers / replicas are safe** on that shared volume (`UVICORN_WORKERS=2` in the Dockerfile, 2 replicas
  in prod): each writer takes an exclusive `flock` on the user's `.lock` file and re-reads the latest `store.json`
  before mutating, so no update is lost; readers compare `store.json`'s mtime with their cached copy and reload
  when another process changed it. Covered by
  `tests/test_vector_store.py::test_instances_sharing_a_directory_see_each_others_writes`.
* LangGraph's `MemorySaver` is still per process, but Java sends the conversation `history` with every chat
  request and the graph seeds a new thread from it, so no sticky routing is needed.
* **S3 snapshots** (`S3_BUCKET` set — prod overlay) give durability beyond the volume and allow a fresh pod/node to
  hydrate a user's index lazily on first access (`_download_snapshot`).
* Memory: 1024-d float32 = 4 KB per chunk; 1M chunks ≈ 4 GB + JSON. Only active users are loaded, but there is no
  eviction — add LRU eviction for large tenants.
* **Scale-out path:** Amazon OpenSearch Serverless (vector engine), Aurora PostgreSQL + `pgvector`
  (RLS by user_id), or Bedrock Knowledge Bases with metadata filtering. Keep the `FaissVectorStore` public API so
  `Retriever` and `RAGPipeline` don't change (Repository pattern).

---

## 16. Evaluation

RAG quality = **retrieval quality × generation quality**. Measure both.

### Retrieval metrics

| Metric | Definition | How here |
|---|---|---|
| **Recall@k** | Fraction of questions whose gold chunk is in the top k. | Build a set of (question, gold document/page) pairs over `sample_data`; call `Retriever.retrieve`. |
| **Precision@k** | Relevant retrieved / k. | Label retrieved chunks. |
| **MRR** | Mean of 1/rank of first relevant chunk. | From the ranked list. |
| **nDCG** | Graded relevance with position discount. | When several chunks are partially relevant. |

### Generation metrics

| Metric | Question it answers |
|---|---|
| **Faithfulness / groundedness** | Is every claim supported by the cited context? (LLM-as-judge or Bedrock Guardrails contextual grounding). |
| **Answer relevance** | Does the answer address the question? |
| **Context precision/recall** | Did the context contain the needed facts, and little noise? |
| **Citation accuracy** | Does `[n]` point to a chunk that supports the sentence? |
| **Refusal correctness** | For unanswerable questions, does it return "could not find"? |
| **Safety** | Disclaimer present, no prescriptions, emergency escalation. |

Tools: RAGAS, DeepEval, TruLens, LangSmith evaluations, or Amazon Bedrock model evaluation (LLM-as-a-judge, RAG
evaluation). The existing pytest suite (`tests/test_rag_pipeline.py`, `tests/test_vector_store.py`,
`tests/test_report_analyzer.py`) covers deterministic behaviour with the mock provider; add a separate offline
evaluation job against Bedrock for quality metrics.

Minimal recall@k harness:

```python
gold = [("What is my HbA1c?", "lab-1", 1), ("LDL cholesterol level?", "lab-1", 1)]
hits = 0
for q, doc, page in gold:
    chunks = container.retriever.retrieve("u1", q, top_k=4)
    hits += any(c.document_id == doc and c.page == page for c in chunks)
print("recall@4 =", hits / len(gold))
```

---

## 17. Tuning guide

| Knob | Default | Increase when | Decrease when |
|---|---|---|---|
| `CHUNK_SIZE` | 1000 | Answers need broader context (narrative discharge summaries). | Retrieval is fuzzy / many irrelevant lines per chunk. |
| `CHUNK_OVERLAP` | 150 | Facts split across boundaries. | Duplicate content wastes context. |
| `RAG_TOP_K` | 4 (1–20) | Low recall; multi-document questions. | Cost/latency; distraction. |
| `min_score` (Retriever) | 0.01 | Too much noise. | Short queries return nothing. |
| `MAX_REPORT_CHARS` | 15000 | Long reports truncated. | Cost. |
| Embedding `dimensions` | 1024 | — | Storage/latency at large scale (512/256). |

Advanced techniques to try: hybrid search (BM25 + vectors) — lab test names are exact-match tokens; **re-ranking**
(Cohere Rerank on Bedrock) on top-20 → top-4; query rewriting with history ("what about the second one?");
parent-document retrieval (small chunks for search, whole section for context); table-aware extraction (Textract).

---

## 18. Failure modes & troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| Report stuck `FAILED` | Python down/timeout, Bedrock `AccessDenied`, 415/422 on file | Check Python logs by `request_id`; re-run analyze (Java re-ingests synchronously). |
| 422 "No extractable text found" | Scanned PDF / image-only | Add OCR (Textract). |
| Answers "could not find" for obviously present data | Different embedding provider at ingest vs query; wrong `user_id`; `min_score` too high | Re-ingest after provider change; check ids. |
| Dimension error on add/search | Index built with another model dimension | Wipe user dir / new `FAISS_INDEX_DIR`. |
| Warning "Rebuilding vector index from stored chunks" | `index.faiss` missing/corrupt | Self-heals by re-embedding (costs embedding calls). |
| Deleted report still cited | Python delete failed (Java logs warning only) | Reconciliation job: compare `list_documents` with Postgres reports. |
| Workers/pods briefly disagree on a user's documents | Another process just wrote; the reader reloads on its next access when `store.json`'s mtime changes | Expected (sub-second); verify all writers share the same volume. Replicas on different nodes need RWX (EFS) or a shared vector DB. |
| S3 snapshot errors in logs | Missing IAM/KMS permission | Check `S3Objects`/`KmsForS3` statements; snapshots are best effort so serving continues. |
| Hallucinated values | Weak grounding | Lower temperature, stronger "only use context" instruction, grounding checks. |

---

## 19. Study notes

* RAG = retrieve relevant private context at query time and ground the LLM on it; two phases (index/query).
* Loader: magic bytes > content type > extension; PDFs page by page; images get a placeholder (no OCR).
* Chunker: `RecursiveCharacterTextSplitter`, separators `\n\n`, `\n`, `. `, ` `, `""`; 1000/150; per page;
  metadata `user_id, document_id, title, page, chunk_index, start_index, source`.
* Embeddings normalised → inner product = cosine; `IndexIDMap2(IndexFlatIP)` exact search with removable ids.
* Per-user directory + metadata filter; `user_key` prevents traversal; JSON not pickle; atomic `os.replace`;
  optional S3 snapshot upload/download.
* Re-ingest replaces previous chunks (idempotent); delete is idempotent (204).
* Search over-fetches 4×k then filters; `min_score=0.01`.
* `format_context` numbers chunks `[1]..[n]`; `to_sources` same order → citations map to sources.
* No chunks → fixed answer without LLM call.
* Report analysis uses the full stored text (≤15K chars), JSON prompt, robust extraction, Pydantic validation,
  heuristic fallback; severity by % deviation; risk aggregation.
* Java: async ingest after commit; statuses UPLOADED→PROCESSING→INDEXED|FAILED; report UUID = document_id.

---

## 20. Interview questions & answers

**Q1. Walk me through what happens when a user uploads a PDF.**
A. Java stores the file and saves `UPLOADED`, then after commit an async listener sets `PROCESSING` and posts the
bytes to `/ai/v1/documents/ingest`. Python detects the type, extracts text per page with pypdf, splits each page
into ~1000-char chunks with 150 overlap and provenance metadata, embeds them with Titan v2, normalises, adds them
to the user's FAISS `IndexIDMap2(IndexFlatIP)`, writes `index.faiss` + `store.json` atomically, optionally
snapshots to S3, and returns chunk/page counts. Java sets `INDEXED` (or `FAILED`).

**Q2. Why chunk at all if Claude has a 200K context?**
A. Cost and latency scale with tokens; retrieval precision is better with focused vectors; multiple documents
quickly exceed budgets; and smaller context reduces "lost in the middle" effects. Analysis, which needs the whole
report, uses full text deliberately.

**Q3. Why per-user indexes rather than one global index with metadata filtering?**
A. Defence in depth and blast-radius reduction: a bug in filtering cannot leak another user's chunks because they
are not in the searched index. It also makes deletion/erasure and lazy loading per user simple. The code still
filters on `user_id` metadata as a second check.

**Q4. Why not use LangChain's FAISS vector store?**
A. Its persistence pickles the docstore — unsafe to load from shared storage — and it doesn't model per-user
isolation, deletion by document, or S3 snapshots the way we need. The custom store keeps JSON metadata and an
id-addressable index.

**Q5. Why `IndexFlatIP` and not HNSW?**
A. Per-user indexes are small; exact search is fast and has perfect recall, no training/tuning, and supports
removal via `IndexIDMap2`. ANN pays off at millions of vectors per index.

**Q6. How are citations kept consistent?**
A. `format_context` numbers chunks in retrieval order and `to_sources` returns them in the same order, so `[n]` in
the answer is `sources[n-1]`. The prompt instructs the model to cite `[n]`.

**Q7. How does the system avoid hallucinating when nothing is relevant?**
A. If retrieval returns nothing (after `min_score`), the pipeline returns `NO_CONTEXT_ANSWER` without calling the
LLM; otherwise the prompt says to answer only from context and to say when information is missing.

**Q8. What if the FAISS file is corrupted?**
A. `_load` catches the error and rebuilds the index by re-embedding the texts stored in `store.json` with their
original ids (`_reembed`).

**Q9. How is deletion handled and is it GDPR/HIPAA friendly?**
A. `delete_document` removes ids from the index, records and registry (including page text), persists, and
uploads a new snapshot. Java deletes DB rows and the file. Older S3 object versions expire via lifecycle rules
(`reports/` noncurrent after 90 d, `faiss-index/` after 14 d); failed remote deletes still need reconciliation.

**Q10. How would you scale to millions of users and multiple pods?**
A. Move vectors to a shared service (OpenSearch Serverless, pgvector with RLS, or Bedrock Knowledge Bases) with a
mandatory `user_id` filter; keep the repository interface; make ingestion a queue-driven worker (SQS) with
retries; remove the RWO-volume affinity constraint.

**Q11. How do you evaluate RAG?**
A. Retrieval: recall@k, MRR, nDCG on a labelled question set. Generation: faithfulness, answer relevance,
citation accuracy, refusal correctness, safety, via LLM-as-judge (RAGAS/Bedrock evaluation) plus human review by
clinicians for a sample.

**Q12. Why does analysis use a heuristic fallback?**
A. The endpoint contract must always return a valid `ReportAnalysis`; if the LLM fails or emits invalid JSON,
deterministic regex parsing of `name: value unit (low - high)` lines produces a safe, explainable result.

**Q13. How is severity computed?**
A. Relative deviation from the violated bound: ≥25% HIGH, ≥10% MEDIUM, else LOW. Risk is HIGH if any HIGH or ≥3
MEDIUM, MEDIUM if any abnormal, else LOW.

**Q14. What does `add_start_index=True` give you?**
A. The character offset of each chunk within its page, stored as `start_index` — enables highlighting the cited
passage in a PDF viewer.

**Q15. Why compute embeddings outside the lock?**
A. Embedding is the slow network part; holding the user lock (or the cross-process `flock`) during it would block
that user's searches, deletes and other workers' writes. Only re-reading the latest store, the in-memory index
mutation and persistence happen under the lock.

---

## 21. Practical exercises

1. **Run the pipeline offline.** Start the service with `AI_PROVIDER=mock` and `FAISS_INDEX_DIR=.\data\faiss`; run
   `python scripts/ingest_sample.py`; open the generated `store.json` and identify `documents`, `records`,
   `next_id`.
2. **Chunk-size experiment.** Write a test calling `chunk_pages` on the sample report with sizes 200/500/1000 and
   overlap 0/50/150; print chunk counts and inspect boundaries.
3. **Recall@k harness.** Create 10 question/gold-page pairs for a multi-page PDF; compute recall@1/@4 with
   `HashEmbeddings` vs `BedrockEmbeddings`.
4. **Isolation test.** Ingest the same document for users `a` and `b`; delete for `a`; assert `b` still retrieves
   it and `a` gets `NO_CONTEXT_ANSWER`. Then try a `user_id` like `../../etc` and observe the hashed directory.
5. **Corruption drill.** Delete `index.faiss` for a user, restart, query, and confirm the rebuild warning and
   identical results.
6. **Hybrid search.** Add a BM25 score (e.g. `rank_bm25`) over `records` texts and fuse with cosine scores
   (reciprocal rank fusion) inside a new `Retriever` subclass; compare recall.
7. **OCR.** Extend `load_document` so that `kind == "image"` calls Amazon Textract `detect_document_text` when an
   env flag is set (keep the placeholder as fallback); add a unit test with a stubbed client.
8. **Reconciliation job.** Write a Java scheduled task or Python script that lists Python `list_documents(user)`
   and deletes vectors for report ids that no longer exist in Postgres.
9. **Analyzer edge cases.** Add tests to `tests/test_report_analyzer.py` for `"Vitamin D: 18 ng/mL (30 to 100)"`
   and `"HDL: 38 mg/dL (> 40)"`; verify direction, severity and recommendations.
