# 04 — LangChain Guide (as used in HealthAI `backend-ai`)

> **Scope.** The LangChain concepts you need — chat models, messages, prompts, LCEL runnables, output parsers,
> structured output, tools, documents, text splitters, embeddings, vector stores, retrievers, callbacks — each
> mapped to the **exact code** in `backend-ai/app`. Where the project deliberately does *not* use a LangChain
> abstraction (e.g. the vector store), the reason is explained.
>
> Package versions (from `backend-ai/requirements.txt`): `langchain-core`, `langchain`, `langchain-community`,
> `langchain-aws`, `langchain-text-splitters`, `langgraph`. Imports in the code come almost exclusively from
> **`langchain_core`** (stable interfaces) plus `langchain_aws` and `langchain_text_splitters`.

---

## Table of contents

1. [LangChain in one picture](#1-langchain-in-one-picture)
2. [Where LangChain is used — file map](#2-where-langchain-is-used--file-map)
3. [Chat models (`BaseChatModel`)](#3-chat-models-basechatmodel)
4. [Messages](#4-messages)
5. [Prompt templates](#5-prompt-templates)
6. [LCEL & Runnables](#6-lcel--runnables)
7. [Output parsers](#7-output-parsers)
8. [Structured output](#8-structured-output)
9. [Tools](#9-tools)
10. [Documents & text splitters](#10-documents--text-splitters)
11. [Embeddings](#11-embeddings)
12. [Vector stores & retrievers](#12-vector-stores--retrievers)
13. [Callbacks & observability](#13-callbacks--observability)
14. [Error handling patterns](#14-error-handling-patterns)
15. [Sequence diagrams](#15-sequence-diagrams)
16. [Design patterns summary](#16-design-patterns-summary)
17. [Security considerations](#17-security-considerations)
18. [Deployment notes](#18-deployment-notes)
19. [Study notes](#19-study-notes)
20. [Interview questions & answers](#20-interview-questions--answers)
21. [Practical exercises](#21-practical-exercises)

---

## 1. LangChain in one picture

```mermaid
flowchart LR
    subgraph Core["langchain_core (interfaces)"]
        R[Runnable protocol<br/>invoke / batch / stream / ainvoke]
        PT[ChatPromptTemplate<br/>MessagesPlaceholder]
        CM[BaseChatModel]
        OP[StrOutputParser]
        MSG[SystemMessage / HumanMessage / AIMessage]
        T["@tool / BaseTool"]
        D[Document]
        E[Embeddings]
        CB[Callbacks]
    end
    subgraph Integrations
        CBC[langchain_aws.ChatBedrockConverse]
        BE[langchain_aws.BedrockEmbeddings]
        TS[langchain_text_splitters.RecursiveCharacterTextSplitter]
    end
    subgraph HealthAI["HealthAI code"]
        MOCK[MockChatModel]
        HASH[HashEmbeddings]
        FV[FaissVectorStore (custom)]
        RET[Retriever (custom)]
    end
    CBC -. implements .-> CM
    MOCK -. implements .-> CM
    BE -. implements .-> E
    HASH -. implements .-> E
    PT --> CM --> OP
    R -. all are .-> PT
    R -. all are .-> CM
    R -. all are .-> OP
    R -. all are .-> T
    TS --> D --> FV
    E --> FV --> RET
```

LangChain is three things: **standard interfaces** (models, messages, embeddings, tools), **composition**
(LCEL `|` pipes of Runnables) and **integrations** (Bedrock, splitters...). HealthAI uses the interfaces and
composition heavily and keeps orchestration in **LangGraph** (doc 05).

---

## 2. Where LangChain is used — file map

| File | LangChain symbols |
|---|---|
| `app/llm/providers.py` | `BaseChatModel`, `Embeddings`, `ChatBedrockConverse`, `BedrockEmbeddings` |
| `app/llm/mock.py` | `BaseChatModel` (subclass), `Embeddings` (subclass), `AIMessage`, `HumanMessage`, `SystemMessage`, `BaseMessage`, `ChatGeneration`, `ChatResult`, `CallbackManagerForLLMRun` |
| `app/agents/base.py` | `ChatPromptTemplate`, `MessagesPlaceholder`, `StrOutputParser`, LCEL pipe, `BaseMessage` |
| `app/rag/pipeline.py` | `ChatPromptTemplate`, `StrOutputParser`, LCEL pipe |
| `app/agents/router.py` | `with_structured_output`, `SystemMessage`, `HumanMessage`, Pydantic schemas |
| `app/services/report_analyzer.py` | `llm.invoke([SystemMessage, HumanMessage])`, custom JSON parsing |
| `app/agents/tools.py` | `@tool`, `BaseTool`, `tool.invoke({...})`, closure-built tool |
| `app/rag/chunker.py` | `Document`, `RecursiveCharacterTextSplitter` |
| `app/rag/vector_store.py` | `Document`, `Embeddings` |
| `app/agents/graph.py` | message classes, `add_messages` reducer (LangGraph) |

---

## 3. Chat models (`BaseChatModel`)

**Concept.** A chat model takes a list of messages and returns an `AIMessage`. All chat models implement the
Runnable interface: `invoke`, `batch`, `stream`, `ainvoke`, plus `bind_tools` and `with_structured_output` where
supported. Code written against `BaseChatModel` is provider-agnostic.

**In HealthAI** the provider factory returns one of two implementations:

```python
# app/llm/providers.py
def get_chat_model(settings: Settings) -> BaseChatModel:
    if settings.ai_provider == "bedrock":
        from botocore.config import Config
        from langchain_aws import ChatBedrockConverse
        return ChatBedrockConverse(
            model=settings.bedrock_chat_model_id,          # anthropic.claude-3-sonnet-20240229-v1:0
            region_name=settings.aws_region,
            temperature=settings.llm_temperature,          # 0.2
            max_tokens=settings.llm_max_tokens,            # 1024
            config=Config(retries={"max_attempts": settings.bedrock_max_retries + 1, "mode": "adaptive"}),
        )
    return MockChatModel()
```

### Writing a custom chat model — `MockChatModel`

```python
# app/llm/mock.py
class MockChatModel(BaseChatModel):
    model_name: str = "healthai-mock-chat"

    @property
    def _llm_type(self) -> str:
        return "healthai-mock"

    @property
    def _identifying_params(self) -> dict[str, Any]:
        return {"model_name": self.model_name}

    def _generate(self, messages, stop=None, run_manager: CallbackManagerForLLMRun | None = None, **kwargs) -> ChatResult:
        text = self.respond(messages)
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])
```

The minimum to subclass `BaseChatModel` is `_generate` + `_llm_type`. LangChain supplies `invoke`, `batch`,
`stream` (falls back to one chunk), callbacks, tracing and LCEL compatibility for free. `_identifying_params`
appears in traces and cache keys. `respond()` dispatches on the `Agent: <name>` line of the system prompt (see
doc 02 §9).

### How the model is invoked in the code

| Style | Where |
|---|---|
| `llm.invoke([SystemMessage(...), HumanMessage(...)])` | `ReportAnalyzer.analyze_text`, `IntentRouter.route` (JSON mode) |
| inside an LCEL chain | `BaseAgent.chain`, `RAGPipeline.chain` |
| `llm.with_structured_output(Schema).invoke(...)` | `IntentRouter.route` (structured mode) |

---

## 4. Messages

| Class | Role | Used in |
|---|---|---|
| `SystemMessage` | Instructions | Router & analyzer calls; prompt templates create them from `("system", ...)` tuples. |
| `HumanMessage` | User turn | Graph input (`HealthAgentGraph.invoke` appends `HumanMessage(content=message)`); analyzer `REPORT TEXT`. |
| `AIMessage` | Model turn | Returned by models; `_finalize_node` stores `AIMessage(content=reply, name=agent)` in graph memory. |
| `BaseMessage` | Base type | Type hints for history lists. |

Conversion from the HTTP contract (`history: [{role, content}]`) to messages:

```python
# app/agents/graph.py
def history_to_messages(history):
    for item in history or []:
        role = str(item.get("role", "user")).lower()
        content = str(item.get("content", ""))
        if not content: continue
        if role in {"assistant", "ai"}: messages.append(AIMessage(content=content))
        elif role == "system":        messages.append(SystemMessage(content=content))
        else:                         messages.append(HumanMessage(content=content))
```

`HistoryMessage` in `app/schemas/chat.py` already normalises `USER/ASSISTANT/ai/human` to `user/assistant`.

**Note on Bedrock:** Converse requires conversations to start with a user turn and alternate roles; system
messages are moved to the top-level `system` field by `ChatBedrockConverse`. Agents pass only the last
`max_history=6` messages to keep prompts short.

---

## 5. Prompt templates

### `ChatPromptTemplate.from_messages`

A template is a Runnable that maps a dict of variables to a list of messages (`ChatPromptValue`).

**Agents (`app/agents/base.py`):**

```python
prompt = ChatPromptTemplate.from_messages(
    [("system", "{system_prompt}"), MessagesPlaceholder("history"), ("human", "{input}")]
)
self.chain = prompt | llm | StrOutputParser()
```

* `{system_prompt}` — one generic template for all five agents; each subclass sets `system_prompt` (e.g.
  `SYMPTOM_AGENT_PROMPT`) and passes it at invoke time. One template, many agents (Template Method pattern).
* `MessagesPlaceholder("history")` — splices a list of `BaseMessage` (recent conversation) between system and
  human.
* `{input}` — the structured human turn produced by `BaseAgent.build_input`:

```text
USER MESSAGE:
Can I take aspirin with warfarin?

FACTS:
- Medications identified: aspirin, warfarin
- MAJOR interaction between aspirin and warfarin: Greatly increased risk of serious bleeding.

DOCUMENT CONTEXT:
[1] Labs, page 1
...
```

**RAG (`app/rag/pipeline.py`):**

```python
self.prompt = ChatPromptTemplate.from_messages(
    [("system", RAG_PROMPT), ("human", "CONTEXT:\n{context}\n\nQUESTION: {question}")]
)
```

### Prompt text lives in one module

`app/agents/prompts.py` defines `SAFETY_RULES`, `ROUTER_PROMPT`, `RAG_PROMPT`, `REPORT_ANALYZER_PROMPT`, five
agent prompts and the `AGENT_PROMPTS` dict. The f-string prompts embed `SAFETY_RULES` at import time.

> ⚠️ **Template-escaping gotcha.** `ROUTER_PROMPT` and `REPORT_ANALYZER_PROMPT` contain literal `{ ... }` JSON.
> They are therefore **never** put into a `ChatPromptTemplate` as the template string (which would treat `{intent}`
> as a variable) — they are passed as `SystemMessage(content=...)` directly. The agent prompts are passed as the
> *value* of `{system_prompt}`, and values are not re-parsed, so braces there would also be safe. If you move
> `REPORT_ANALYZER_PROMPT` into a template, escape braces as `{{ }}`.

---

## 6. LCEL & Runnables

**LCEL (LangChain Expression Language)** composes Runnables with `|`. `a | b` creates a `RunnableSequence` whose
output of `a` is the input of `b`. Every element supports `invoke`, `batch`, `stream`, async variants and a
`config` (callbacks, tags, metadata, `max_concurrency`).

The two chains in the codebase:

```python
# BaseAgent
chain = ChatPromptTemplate([...]) | llm | StrOutputParser()
reply: str = chain.invoke({"system_prompt": ..., "history": [...], "input": ...})

# RAGPipeline
chain = ChatPromptTemplate([...]) | llm | StrOutputParser()
answer: str = chain.invoke({"context": ..., "question": ...})
```

Type flow:

```
dict ──ChatPromptTemplate──▶ ChatPromptValue ──BaseChatModel──▶ AIMessage ──StrOutputParser──▶ str
```

Why LCEL here rather than calling `llm.invoke` manually:

* Same chain works for Bedrock and the mock (provider-agnostic).
* Free `batch`/`stream`/`ainvoke` if the API later needs streaming.
* Tracing: each step appears as a child run in LangSmith or a callback handler.
* Chains are built **once** in `__init__` (cheap to reuse, thread-safe since they're stateless).

Other Runnable primitives worth knowing (not used, but natural extensions): `RunnableLambda` (wrap a function),
`RunnableParallel` (fan out — e.g. retrieve context and classify intent concurrently), `RunnablePassthrough.assign`
(add keys), `.with_retry(stop_after_attempt=3)`, `.with_fallbacks([cheaper_llm])`, `.with_config(tags=[...])`.

Example: a fallback model in one line —

```python
llm = get_chat_model(settings).with_fallbacks([MockChatModel()])   # degrade to deterministic replies
```

---

## 7. Output parsers

| Parser | Used? | Where / alternative |
|---|---|---|
| `StrOutputParser` | ✅ | End of both LCEL chains: `AIMessage` → `str` (concatenates text content blocks). |
| `JsonOutputParser` / `PydanticOutputParser` | ❌ | Replaced by **custom robust parsing**: `report_analyzer.extract_json_object` + `ReportAnalysis.model_validate`, and `router.parse_route_json`. |

Why custom parsing for JSON? LLMs sometimes wrap JSON in ```` ```json ```` fences, add prose, or leave trailing
commas. `extract_json_object` strips fences, scans for the first balanced `{...}` while respecting string
escapes, tries `json.loads`, then retries after removing trailing commas. Pydantic validators then normalise
values (`normalise_level` maps "Moderate" → `MEDIUM`). If everything fails, the deterministic
`heuristic_analysis` takes over — a parser can't do that on its own.

Router JSON mode (used when the model has no tool calling, e.g. the mock):

```python
def parse_route_json(text: str) -> RouteDecision | None:
    match = re.search(r"\{.*\}", text, flags=re.DOTALL)
    if not match: return None
    data = json.loads(match.group(0))
    data["intent"] = str(data.get("intent", "")).lower().removesuffix("_agent")   # tolerate "symptom_agent"
    return RouteDecision(intent=data["intent"], confidence=float(data.get("confidence", 0.6)),
                         reasoning=str(data.get("reasoning", "")), method="llm")
```

---

## 8. Structured output

`BaseChatModel.with_structured_output(schema)` returns a Runnable that outputs an instance of `schema`. For
tool-calling models (Claude via Converse) LangChain converts the Pydantic model into a tool definition, forces the
model to call it, and parses the arguments.

```python
# app/agents/router.py
class _LLMRoute(BaseModel):
    intent: IntentLiteral = Field(description="One of symptom, report, medication, appointment, health_coach")
    confidence: float = Field(ge=0.0, le=1.0, description="Confidence between 0 and 1")
    reasoning: str = Field(description="One short sentence explaining the choice")

class IntentRouter:
    def __init__(self, llm=None):
        self.llm = llm
        self._structured = None
        if llm is not None:
            try:
                self._structured = llm.with_structured_output(_LLMRoute)
            except (NotImplementedError, AttributeError, ValueError):
                self._structured = None  # model has no tool-calling -> JSON prompt mode

    def route(self, message):
        if self.llm is None:
            return keyword_classify(message)
        messages = [SystemMessage(content=ROUTER_PROMPT), HumanMessage(content=f"MESSAGE:\n{message}")]
        try:
            if self._structured is not None:
                result = self._structured.invoke(messages)
                if isinstance(result, _LLMRoute):
                    return RouteDecision(**result.model_dump(), method="llm")
            else:
                decision = parse_route_json(str(self.llm.invoke(messages).content))
                if decision is not None:
                    return decision
        except Exception:
            logger.warning("LLM routing failed; using keyword fallback", exc_info=True)
        return keyword_classify(message)
```

Key points:

* `IntentLiteral = Literal["symptom", ...]` → the tool schema contains an **enum**, so Claude cannot invent an
  intent; Pydantic rejects anything else.
* **Field descriptions** become part of the tool schema — they are prompt engineering.
* Two separate models: `_LLMRoute` (what the LLM fills) vs `RouteDecision` (internal, adds `method` and the
  `agent` property). Never let the LLM set fields such as `method`.
* `MockChatModel` doesn't implement `bind_tools`, so `with_structured_output` raises at construction and the
  router uses JSON mode. Both paths end in the same `RouteDecision`.
* Ultimate fallback: deterministic `keyword_classify` — routing never raises.

`ReportAnalysis` could also use `with_structured_output(ReportAnalysis)`; the project uses a JSON prompt +
parsing so the heuristic fallback and mock fenced-JSON path are exercised. Trade-off: tool-based structured output
is more reliable on Claude; JSON prompting works on every model.

---

## 9. Tools

**Concept.** A tool is a function with a name, description and argument schema, so an LLM can decide to call it
(`llm.bind_tools([...])`), or code can call it directly. `@tool` builds a `StructuredTool` from the function's type
hints and docstring.

All tools are in `app/agents/tools.py`:

| Tool | Args | Returns |
|---|---|---|
| `check_drug_interactions` | `medications: list[str]` | `{medications (canonical, sorted), interactions:[{drugs, severity, description}], has_major}` |
| `calculate_bmi` | `weight_kg: float, height_cm: float` | `{bmi (1 dp), category (WHO), weight_kg, height_cm}`; raises `ValueError` for ≤0 |
| `triage_symptoms` | `symptoms: str` | `{urgency: EMERGENCY/URGENT/ROUTINE/SELF_CARE, red_flags, matched_symptoms, advice}` |
| `suggest_specialty` | `symptoms: str` | `{specialty, reason}` (default General Medicine) |
| `find_appointment_slots` | `specialty: str, preferred_date: str|None` | `{specialty, date, slots:[{start_time,end_time}] ×4, note}` (placeholder; real slots in Java) |
| `retrieve_medical_context` | `query, user_id, top_k=4, document_id=None` | `{context, sources}` — built per retriever by `make_retrieve_medical_context_tool(retriever)` |

`STATIC_TOOLS = [check_drug_interactions, calculate_bmi, triage_symptoms, suggest_specialty, find_appointment_slots]`.

### How tools are called here: deterministic invocation

```python
# app/agents/symptom_agent.py
triage = triage_symptoms.invoke({"symptoms": message})
specialty = suggest_specialty.invoke({"symptoms": message})
```

The module docstring explains the choice: tools are `@tool`-decorated so they *can* be bound to a tool-calling
LLM, but agents call them directly, which "keeps behaviour predictable and works with any chat model, including
the offline mock". In a medical context, deterministic tool selection means the triage step **always** runs; the
LLM only phrases the result.

### Factory/closure tool

```python
def make_retrieve_medical_context_tool(retriever: Retriever) -> BaseTool:
    @tool
    def retrieve_medical_context(query: str, user_id: str, top_k: int = 4, document_id: str | None = None) -> dict:
        """Search the user's own uploaded medical documents and return numbered context + sources."""
        chunks = retriever.retrieve(user_id, query, top_k, document_id)
        return {"context": Retriever.format_context(chunks), "sources": Retriever.to_sources(chunks)}
    return retrieve_medical_context
```

The retriever dependency is captured by closure, so the tool's schema only exposes query-level arguments.

> ⚠️ If you ever `bind_tools` this tool to an LLM, **do not expose `user_id` as an LLM-controlled argument** — a
> prompt injection could request another user's data. Use `InjectedToolArg` / bind `user_id` server-side
> (`functools.partial` or a per-request closure).

### What LLM-driven tool use would look like

```python
llm_with_tools = llm.bind_tools(STATIC_TOOLS)
ai = llm_with_tools.invoke([SystemMessage(SYMPTOM_AGENT_PROMPT), HumanMessage("fever for five days")])
for call in ai.tool_calls:                    # [{'name': 'triage_symptoms', 'args': {...}, 'id': ...}]
    result = {t.name: t for t in STATIC_TOOLS}[call["name"]].invoke(call["args"])
```

(See doc 06 for ReAct trade-offs.)

---

## 10. Documents & text splitters

`langchain_core.documents.Document(page_content: str, metadata: dict)` is the unit passed between loaders,
splitters, vector stores and retrievers.

```python
# app/rag/chunker.py
splitter = RecursiveCharacterTextSplitter(
    chunk_size=chunk_size, chunk_overlap=chunk_overlap,
    separators=["\n\n", "\n", ". ", " ", ""], add_start_index=True,
)
for page_number, text in enumerate(pages, start=1):
    for piece in splitter.split_documents([Document(page_content=text)]):
        piece.metadata = {"user_id": ..., "document_id": ..., "title": ..., "page": page_number,
                          "chunk_index": len(chunks), "start_index": piece.metadata.get("start_index", 0),
                          "source": source or title}
```

* The project **does not use LangChain document loaders** (`PyPDFLoader`) — `app/rag/loader.py` calls `pypdf`
  directly to control magic-byte detection, error mapping (415/422) and in-memory bytes (no temp files).
* `split_documents` preserves and extends metadata; `add_start_index` adds `start_index`.
* `Document` objects are also returned by `FaissVectorStore.search` as `(Document, score)` tuples — the same
  shape as LangChain's `similarity_search_with_score`.

---

## 11. Embeddings

Interface `langchain_core.embeddings.Embeddings`: `embed_documents(list[str]) -> list[list[float]]` and
`embed_query(str) -> list[float]` (+ async variants). Two methods because some models embed queries and passages
differently.

* Bedrock: `BedrockEmbeddings(model_id="amazon.titan-embed-text-v2:0", region_name=...)`.
* Offline: `HashEmbeddings(dimension=1024)`:

```python
class HashEmbeddings(Embeddings):
    def _embed(self, text):
        vector = [0.0] * self.dimension
        tokens = tokenize(text)
        features = [(t, 1.0) for t in tokens] + [(f"{a}_{b}", 0.5) for a, b in zip(tokens, tokens[1:])]
        for feature, weight in features:
            digest = hashlib.md5(feature.encode("utf-8"), usedforsecurity=False).digest()
            vector[int.from_bytes(digest[:4], "little") % self.dimension] += weight
        ...  # L2 normalise
    def embed_documents(self, texts): return [self._embed(t) for t in texts]
    def embed_query(self, text):      return self._embed(text)
```

Consumers: only `FaissVectorStore` (`_embed_documents`, `_embed_query`). Caching option: wrap with
`langchain.embeddings.CacheBackedEmbeddings` to avoid re-embedding identical chunks (e.g. index rebuilds).

---

## 12. Vector stores & retrievers

**LangChain concepts.** `VectorStore` (`add_documents`, `similarity_search`, `delete`, `as_retriever`) and
`BaseRetriever` (a Runnable: `query -> list[Document]`).

**HealthAI's choice.** It implements its own `FaissVectorStore` and `Retriever` *without* subclassing those
interfaces:

| Need | LangChain FAISS wrapper | HealthAI custom store |
|---|---|---|
| Per-user isolation | Single index; filter by metadata | Separate index dir per user **and** metadata filter |
| Safe persistence | Pickled docstore (`allow_dangerous_deserialization`) | JSON metadata + FAISS binary |
| Delete whole document | By ids you must track | `delete_document(user_id, document_id)` |
| Full text for analysis | Not stored | Registry keeps `pages` |
| S3 snapshots | No | `_upload_snapshot` / `_download_snapshot` |
| Thread safety | Not guaranteed | Registry lock + per-user `RLock` |

`Retriever` returns `RetrievedChunk` dataclasses (with `snippet` and `to_source()`) plus static
`format_context`/`to_sources` helpers.

If you want LCEL compatibility (e.g. `retriever | format_docs | prompt | llm`), wrap it:

```python
from langchain_core.retrievers import BaseRetriever
from langchain_core.documents import Document

class UserScopedRetriever(BaseRetriever):
    store: Any
    user_id: str
    k: int = 4
    def _get_relevant_documents(self, query: str, *, run_manager=None) -> list[Document]:
        return [doc for doc, _ in self.store.search(self.user_id, query, k=self.k, min_score=0.01)]
```

Create it **per request** with the authenticated `user_id` — never a global retriever.

---

## 13. Callbacks & observability

LangChain emits events (`on_chat_model_start`, `on_llm_end`, `on_tool_start`, `on_chain_error`, ...) to callback
handlers passed via `config={"callbacks": [...]}` or attached with `.with_config`. `MockChatModel._generate`
receives a `CallbackManagerForLLMRun` — the hook through which tokens/events are reported.

Current observability in HealthAI is **structured JSON logging** (`app/core/logging.py`) with a `request_id`
context variable set by middleware in `app/main.py`; LangChain callbacks are not customised. A safe cost/latency
handler (logs metadata only, never PHI):

```python
import time
from langchain_core.callbacks import BaseCallbackHandler

class UsageLogger(BaseCallbackHandler):
    def on_chat_model_start(self, serialized, messages, *, run_id, **kw):
        self._t = time.perf_counter()
    def on_llm_end(self, response, *, run_id, **kw):
        msg = response.generations[0][0].message
        usage = getattr(msg, "usage_metadata", None) or {}
        logger.info("llm_call", extra={"duration_ms": round((time.perf_counter() - self._t) * 1000),
                                       "input_tokens": usage.get("input_tokens"),
                                       "output_tokens": usage.get("output_tokens")})

chain.invoke(inputs, config={"callbacks": [UsageLogger()], "tags": ["symptom_agent"]})
```

LangSmith tracing is enabled by env vars (`LANGSMITH_TRACING=true`, `LANGSMITH_API_KEY`) — **do not enable for
PHI** unless you have a self-hosted deployment or contractual coverage; traces contain full prompts.

---

## 14. Error handling patterns

| Location | Exception policy |
|---|---|
| `BaseAgent.compose` | `except Exception` → log → return "Here is what I can tell you:" + FACTS bullets. Also falls back if the reply is empty. |
| `IntentRouter.route` | `except Exception` → keyword classifier. |
| `ReportAnalyzer.analyze_text` | `except Exception` or unparseable → `heuristic_analysis`. |
| `RAGPipeline.query` | `except Exception` → `AIProviderError` (HTTP 502) — no meaningful deterministic answer. |
| `RAGPipeline.ingest` | Re-raise `DocumentProcessingError`; other errors → `AIProviderError`. |

Principle: **a failing LLM should degrade quality, not availability**, except where there is no safe fallback.

---

## 15. Sequence diagrams

### 15.1 Agent LCEL chain (`BaseAgent.compose`)

```mermaid
sequenceDiagram
    participant Ag as SymptomAgent.run
    participant T as @tool triage_symptoms / suggest_specialty
    participant P as ChatPromptTemplate
    participant M as BaseChatModel
    participant O as StrOutputParser
    Ag->>T: invoke({"symptoms": message})
    T-->>Ag: dicts (urgency, specialty...)
    Ag->>Ag: facts = [...]; build_input(message, facts)
    Ag->>P: {"system_prompt", "history"[-6:], "input"}
    P->>M: [SystemMessage, *history, HumanMessage]
    M-->>O: AIMessage
    O-->>Ag: str reply
    alt exception or empty
        Ag->>Ag: fallback "Here is what I can tell you:" + facts
    end
```

### 15.2 Structured-output routing

```mermaid
sequenceDiagram
    participant R as IntentRouter
    participant S as llm.with_structured_output(_LLMRoute)
    participant B as Bedrock Converse
    participant K as keyword_classify
    R->>S: invoke([System ROUTER_PROMPT, Human "MESSAGE:\n..."])
    S->>B: converse(toolConfig={_LLMRoute schema}, toolChoice=forced)
    B-->>S: toolUse input {"intent":"medication","confidence":0.92,"reasoning":"..."}
    S-->>R: _LLMRoute instance
    R-->>R: RouteDecision(method="llm")
    Note over R,K: on any exception / invalid output
    R->>K: keyword_classify(message)
    K-->>R: RouteDecision(method="keyword")
```

### 15.3 RAG chain

```mermaid
sequenceDiagram
    participant PL as RAGPipeline.query
    participant RT as Retriever
    participant CH as prompt | llm | StrOutputParser
    PL->>RT: retrieve(user_id, question, k)
    RT-->>PL: chunks
    PL->>PL: Retriever.format_context(chunks)
    PL->>CH: invoke({"context", "question"})
    CH-->>PL: answer str with [n]
    PL-->>PL: RAGAnswer(answer, Retriever.to_sources(chunks))
```

---

## 16. Design patterns summary

| Pattern | LangChain mechanism | HealthAI example |
|---|---|---|
| Strategy / adapter | `BaseChatModel`, `Embeddings` interfaces | Bedrock vs mock implementations |
| Pipes & filters | LCEL `|` | `prompt | llm | StrOutputParser()` |
| Template method | Shared template with `{system_prompt}` | `BaseAgent` + subclasses' `system_prompt` |
| Schema-first output | `with_structured_output(Pydantic)` | `_LLMRoute` |
| Tool / command | `@tool` | five static tools + retrieval tool factory |
| Fallback chain | try LLM → parse → deterministic | router, analyzer, agents |
| Closure-based DI | Factory function returns tool | `make_retrieve_medical_context_tool(retriever)` |

---

## 17. Security considerations

* **Prompt injection** — user text and document text enter prompts. Mitigations in code: sectioned prompts
  (`USER MESSAGE:` / `FACTS:` / `DOCUMENT CONTEXT:`), safety rules in every system prompt, deterministic tools that
  decide medical facts, and server-side `user_id` passed to retrieval.
* **Template injection** — never format user input into a template *string*; pass it as a variable value
  (LangChain does not re-interpret variable values). Prompts with literal braces aren't used as templates.
* **Tool argument trust** — tools receive arguments from code, not from the LLM. If you switch to `bind_tools`,
  validate arguments and inject identity server-side.
* **Data exposure via tracing/callbacks** — don't send PHI to third-party tracing; log only metadata.
* **Deserialization** — avoid `langchain_community` `FAISS.load_local(..., allow_dangerous_deserialization=True)`
  and `langchain.load` of untrusted objects.

---

## 18. Deployment notes

* Pin versions (`requirements.txt` pins every LangChain package); LangChain evolves quickly — run the test suite
  on upgrades (`pytest` in `backend-ai/tests`).
* Chains and the graph are built once in `ServiceContainer.build` at app start; they are stateless and safe to
  share across uvicorn's thread pool.
* `langchain_aws` and `boto3` are imported lazily, so mock deployments don't need AWS libraries initialised.
* Keep LangChain logs quiet in prod (`configure_logging` sets `botocore`, `urllib3`, `httpx`, `faiss` to WARNING).

---

## 19. Study notes

* Everything is a **Runnable**: prompts, models, parsers, tools, retrievers, chains.
* `ChatPromptTemplate.from_messages([("system", ...), MessagesPlaceholder("history"), ("human", "{input}")])`.
* LCEL: `prompt | llm | StrOutputParser()` → `dict → messages → AIMessage → str`.
* Custom chat model = subclass `BaseChatModel`, implement `_generate` + `_llm_type`.
* Custom embeddings = subclass `Embeddings`, implement `embed_documents` + `embed_query`.
* `with_structured_output(PydanticModel)` uses tool calling; use `Literal` for enums; catch construction
  errors for non-tool models.
* `@tool` builds schema from type hints + docstring; `tool.invoke({...})` for deterministic calls.
* `Document(page_content, metadata)` + `RecursiveCharacterTextSplitter.split_documents`.
* HealthAI uses a custom vector store/retriever for isolation, no-pickle persistence and deletion.
* Callbacks for metrics/tracing; never log PHI.
* Fallback ladder: structured output → JSON parsing → deterministic heuristics.

---

## 20. Interview questions & answers

**Q1. What is LCEL and why use it?**
A. LangChain Expression Language composes Runnables with `|`. Each component shares `invoke/batch/stream/async`,
config propagation and tracing, so `prompt | llm | parser` gets streaming, batching and callbacks for free and is
provider-agnostic.

**Q2. What does `MessagesPlaceholder("history")` do?**
A. It inserts a variable-length list of messages at that position in the prompt. `BaseAgent` passes the last six
messages from LangGraph memory there.

**Q3. How would you implement a custom LLM wrapper?**
A. Subclass `BaseChatModel`, implement `_generate(messages, stop, run_manager, **kwargs) -> ChatResult` and
`_llm_type`; optionally `_stream`, `bind_tools`. `MockChatModel` is a real example.

**Q4. `with_structured_output` vs `PydanticOutputParser`?**
A. `with_structured_output` uses the provider's native tool/JSON mode, so the model is constrained to the schema;
`PydanticOutputParser` adds format instructions to the prompt and parses free text — works on any model but is
less reliable. The router uses the former with a JSON-text fallback.

**Q5. Why does the router keep a keyword fallback?**
A. Routing must never fail a chat. If Bedrock is throttled, the output is invalid, or the model lacks tool calling,
`keyword_classify` gives a deterministic, explainable decision.

**Q6. Why are tools called directly instead of via `bind_tools`?**
A. Determinism and safety: triage and interaction checks always run, behaviour is testable and identical with the
mock; the LLM's role is limited to explanation. It also saves a model round-trip.

**Q7. How does `@tool` derive the schema?**
A. From the function name (tool name), docstring (description) and type hints (JSON schema of arguments via
Pydantic).

**Q8. Why not use LangChain's FAISS vector store?**
A. Pickle-based persistence is unsafe; no per-user isolation, document-level delete, full-text registry or S3
snapshots. The custom store gives those and still returns `Document` objects.

**Q9. How would you stream the agent reply?**
A. Replace `chain.invoke` with `chain.stream` (or `astream`) — LCEL streams through `StrOutputParser` — and expose
SSE; in LangGraph use `graph.stream(..., stream_mode="messages")`.

**Q10. How do you avoid prompt-template injection?**
A. Keep user content in variable values, never concatenated into template strings; escape literal braces in
templates; keep JSON-schema prompts out of templates (as done with `ROUTER_PROMPT`).

**Q11. What is the role of `StrOutputParser`?**
A. Converts an `AIMessage` (possibly with content blocks) into a plain string so agents and the RAG pipeline return
`str`.

**Q12. How would you add retries/fallbacks in LangChain?**
A. `.with_retry(stop_after_attempt=3)` and `.with_fallbacks([other_runnable])`; HealthAI relies on botocore
adaptive retries plus explicit try/except fallbacks.

---

## 21. Practical exercises

1. **Inspect a prompt.** In a Python shell, build `BaseAgent`'s template and call
   `prompt.invoke({...}).to_messages()` to see the exact messages sent for a medication question.
2. **Streaming.** Add a method `BaseAgent.stream_compose` using `self.chain.stream(...)` and print chunks with the
   mock model (one chunk) and Bedrock (many chunks).
3. **Structured analyzer.** Implement `ReportAnalyzer.analyze_text_structured` using
   `llm.with_structured_output(ReportAnalysis)` with the existing heuristic fallback; compare reliability on 10
   reports with Bedrock.
4. **`RunnableParallel`.** Build a chain that, in parallel, retrieves context and classifies intent, then merges
   both into one prompt; measure latency vs sequential.
5. **Callback handler.** Implement `UsageLogger` from §13 and attach it to the agent chains via
   `.with_config(callbacks=[...])` in `BaseAgent.__init__`; verify no message content is logged.
6. **BaseRetriever wrapper.** Implement `UserScopedRetriever` (§12) and rewrite `RAGPipeline.query` as one LCEL
   chain: `{"context": retriever | format, "question": RunnablePassthrough()} | prompt | llm | StrOutputParser()`.
7. **Tool calling.** With Bedrock, `llm.bind_tools(STATIC_TOOLS)` and let Claude choose tools for "I weigh 90 kg
   and am 180 cm, and I take warfarin and ibuprofen"; compare with the deterministic agents.
8. **Mock test.** Write a unit test asserting that `MockChatModel().invoke([SystemMessage("Agent: rag_qa"),
   HumanMessage("CONTEXT:\n[1] Labs\nHbA1c 6.6\n\nQUESTION: HbA1c?")]).content` contains `[1]`.
