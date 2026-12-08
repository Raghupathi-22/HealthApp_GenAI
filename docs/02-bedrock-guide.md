# 02 — Amazon Bedrock Guide (Claude 3 Sonnet + Titan Embeddings v2)

> **Scope.** How the HealthAI Python AI service (`backend-ai/`) talks to large language models on
> Amazon Bedrock, how the offline mock replaces Bedrock in dev/test, how the Java API
> (`backend-java/`) reaches the AI service, and what you need to run it safely in AWS.
>
> **Files covered (all real):**
> `backend-ai/app/llm/providers.py`, `backend-ai/app/llm/bedrock_client.py`, `backend-ai/app/llm/mock.py`,
> `backend-ai/app/core/config.py`, `backend-ai/app/services/container.py`, `backend-ai/app/agents/prompts.py`,
> `deploy/terraform/modules/iam/main.tf`, `deploy/k8s/base/serviceaccounts.yaml`, `deploy/k8s/base/backend-ai.yaml`,
> `backend-java/.../client/AiServiceClient.java`, `backend-java/.../config/RestClientConfig.java`.

---

## Table of contents

1. [Bedrock fundamentals](#1-bedrock-fundamentals)
2. [Model access & model IDs](#2-model-access--model-ids)
3. [Claude 3 Sonnet — Anthropic Messages API on Bedrock](#3-claude-3-sonnet--anthropic-messages-api-on-bedrock)
4. [Titan Text Embeddings v2](#4-titan-text-embeddings-v2)
5. [Three ways to call Bedrock: `invoke_model` vs Converse vs `langchain-aws`](#5-three-ways-to-call-bedrock)
6. [Architecture of the LLM layer in this project](#6-architecture-of-the-llm-layer-in-this-project)
7. [Class-by-class: `providers.py`](#7-class-by-class-providerspy)
8. [Class-by-class: `bedrock_client.py`](#8-class-by-class-bedrock_clientpy)
9. [Class-by-class: `mock.py`](#9-class-by-class-mockpy)
10. [How Java reaches the LLM (end-to-end)](#10-how-java-reaches-the-llm-end-to-end)
11. [Sequence diagrams](#11-sequence-diagrams)
12. [IAM: least privilege & IRSA](#12-iam-least-privilege--irsa)
13. [Pricing, tokens & latency](#13-pricing-tokens--latency)
14. [Retries, throttling & quotas](#14-retries-throttling--quotas)
15. [Guardrails](#15-guardrails)
16. [Prompt engineering for medical safety](#16-prompt-engineering-for-medical-safety)
17. [Security checklist](#17-security-checklist)
18. [Deployment notes](#18-deployment-notes)
19. [Study notes](#19-study-notes)
20. [Interview questions & answers](#20-interview-questions--answers)
21. [Practical exercises](#21-practical-exercises)

---

## 1. Bedrock fundamentals

**Amazon Bedrock** is a fully managed, serverless service that exposes foundation models (FMs) from
Anthropic (Claude), Amazon (Titan, Nova), Meta (Llama), Mistral, Cohere and others behind a single AWS API.

Key properties that matter for a healthcare application:

| Property | Why it matters for HealthAI |
|---|---|
| **Serverless, pay-per-token** | No GPU fleet to run; cost scales with usage. |
| **Data stays in your AWS account/region** | Prompts and completions are not used to train the base models and are not shared with model providers. Important for PHI. |
| **IAM-native auth (SigV4)** | No API keys to leak; pods get temporary credentials via IRSA. |
| **VPC endpoints (PrivateLink)** | `bedrock-runtime` can be reached without traversing the public internet. |
| **HIPAA eligible** | Bedrock is on the AWS HIPAA-eligible services list (you still need a BAA and correct configuration). |
| **CloudTrail + CloudWatch** | API calls are auditable; invocation metrics (latency, throttles, token counts) are emitted. |
| **Guardrails, Knowledge Bases, Agents** | Managed add-ons; this project implements RAG and agents itself (FAISS + LangGraph) for portability and learning. |

### Two endpoints / clients

| boto3 client | Purpose | Examples |
|---|---|---|
| `bedrock` (control plane) | Manage models, guardrails, provisioned throughput, logging config | `list_foundation_models`, `create_guardrail` |
| `bedrock-runtime` (data plane) | **Invoke** models | `invoke_model`, `invoke_model_with_response_stream`, `converse`, `converse_stream`, `apply_guardrail` |

HealthAI only uses the **data plane** (`bedrock-runtime`).

### Throughput modes

* **On-demand** — default, pay per input/output token, subject to per-account/region tokens-per-minute (TPM) and
  requests-per-minute (RPM) quotas. HealthAI uses this.
* **Cross-region inference profiles** — IDs like `us.anthropic.claude-3-5-sonnet-...`; Bedrock routes the call to
  any region in the geography to increase throughput. Newer Claude models are *only* available through profiles.
* **Provisioned Throughput** — purchase model units for guaranteed throughput (hourly commitment). Useful at scale or
  for custom/fine-tuned models.
* **Batch inference** — asynchronous jobs over S3 input at a discount (good for bulk re-analysis of reports).

---

## 2. Model access & model IDs

Before the first call you must **enable model access** in the Bedrock console (*Bedrock → Model access →
Manage model access*) for each model in each region. Anthropic models require a one-time use-case form.
Without access, calls fail with `AccessDeniedException` (not a retryable error — see
[`_RETRYABLE`](#8-class-by-class-bedrock_clientpy)).

The project's defaults come from `app/core/config.py` (and `CONTRACT.md`):

```python
# backend-ai/app/core/config.py
ai_provider: Literal["mock", "bedrock"] = "mock"
aws_region: str = "us-east-1"
bedrock_chat_model_id: str = "anthropic.claude-3-sonnet-20240229-v1:0"
bedrock_embed_model_id: str = "amazon.titan-embed-text-v2:0"
llm_temperature: float = Field(default=0.2, ge=0.0, le=1.0)
llm_max_tokens: int = Field(default=1024, ge=64, le=8192)
bedrock_max_retries: int = Field(default=3, ge=0, le=10)
```

| Env var | Default | Effect |
|---|---|---|
| `AI_PROVIDER` | `mock` | `bedrock` switches chat + embeddings to AWS. |
| `AWS_REGION` | `us-east-1` | Region for `bedrock-runtime` (Terraform variable notes it must offer both models). |
| `BEDROCK_CHAT_MODEL_ID` | `anthropic.claude-3-sonnet-20240229-v1:0` | Any Converse-compatible chat model / inference profile ID works. |
| `BEDROCK_EMBED_MODEL_ID` | `amazon.titan-embed-text-v2:0` | Embedding model for RAG. |
| `LLM_TEMPERATURE` | `0.2` | Low temperature → more deterministic, factual output (good for medical text). |
| `LLM_MAX_TOKENS` | `1024` | Upper bound of output tokens per call (cost & latency cap). |
| `BEDROCK_MAX_RETRIES` | `3` | botocore adaptive retries (`max_attempts = retries + 1`). |

> **Model lifecycle note.** Claude 3 Sonnet is an older generation; AWS marks models *Legacy* and eventually
> end-of-life. Because the code reads the model ID from configuration and uses the model-agnostic **Converse
> API**, upgrading (e.g. to a Claude 3.5/3.7/4 Sonnet inference profile) is a config change — plus adding the new
> model / inference-profile ARN to the IAM policy (see §12).

Listing models from the CLI:

```bash
aws bedrock list-foundation-models --region us-east-1 \
  --by-provider anthropic --query "modelSummaries[].modelId"
```

---

## 3. Claude 3 Sonnet — Anthropic Messages API on Bedrock

Claude on Bedrock uses Anthropic's **Messages API** body format, sent through `invoke_model`.

### 3.1 Request JSON

```json
{
  "anthropic_version": "bedrock-2023-05-31",
  "max_tokens": 1024,
  "temperature": 0.2,
  "system": "Agent: symptom_agent\nYou are the HealthAI Symptom Assessment assistant...",
  "messages": [
    {"role": "user", "content": "I have had a headache and mild fever since this morning."},
    {"role": "assistant", "content": "Thanks for describing how you feel..."},
    {"role": "user", "content": [{"type": "text", "text": "Should I see a doctor?"}]}
  ],
  "top_p": 0.9,
  "stop_sequences": ["\n\nHuman:"]
}
```

| Field | Required | Notes |
|---|---|---|
| `anthropic_version` | yes | Must be `bedrock-2023-05-31` (constant `ANTHROPIC_VERSION` in `bedrock_client.py`). |
| `max_tokens` | yes | Maximum **output** tokens. |
| `messages` | yes | Alternating `user`/`assistant` turns, must start with `user`. `content` is a string or a list of blocks (`text`, `image`, `tool_use`, `tool_result`). |
| `system` | no | System prompt is a **top-level field**, not a message role. |
| `temperature`, `top_p`, `top_k` | no | Sampling controls. |
| `stop_sequences` | no | Custom stop strings. |
| `tools`, `tool_choice` | no | Native tool use (function calling). |

### 3.2 Response JSON

```json
{
  "id": "msg_bdrk_01ABC...",
  "type": "message",
  "role": "assistant",
  "model": "claude-3-sonnet-20240229",
  "content": [
    {"type": "text", "text": "A headache with mild fever is commonly caused by..."}
  ],
  "stop_reason": "end_turn",
  "stop_sequence": null,
  "usage": {"input_tokens": 412, "output_tokens": 236}
}
```

* `content` is a **list of blocks**; `BedrockClient.invoke_claude` concatenates every `text` block.
* `stop_reason`: `end_turn` (natural end), `max_tokens` (truncated — raise `LLM_MAX_TOKENS`),
  `stop_sequence`, or `tool_use`.
* `usage` is what you are billed on — log it for cost dashboards.

### 3.3 Claude 3 Sonnet characteristics

* 200K-token context window; text + image input; text output.
* Strong at instruction following and JSON output, which the report analyzer and router rely on.
* Mid-tier price/latency between Haiku (cheap/fast) and Opus (most capable) in the Claude 3 family.

---

## 4. Titan Text Embeddings v2

Model ID: `amazon.titan-embed-text-v2:0`. Converts text into a dense vector for semantic search.

### 4.1 Request / response (raw `invoke_model`)

```json
// request
{"inputText": "Hemoglobin: 12.4 g/dL (13.5 - 17.5)", "dimensions": 1024, "normalize": true}

// response
{"embedding": [0.0123, -0.0456, ...], "inputTextTokenCount": 17}
```

| Parameter | Values | Notes |
|---|---|---|
| `inputText` | up to 8,192 tokens (~50K chars) | One text per call (no native batching on-demand). |
| `dimensions` | `1024` (default), `512`, `256` | Smaller → less storage/faster search, slight quality loss. |
| `normalize` | `true`/`false` | Unit-length vectors make dot product == cosine similarity. |

### 4.2 How this project uses it

`providers.get_embeddings()` returns `langchain_aws.BedrockEmbeddings(model_id=..., region_name=...)`.
`BedrockEmbeddings.embed_documents(texts)` issues **one `invoke_model` per chunk** (Titan v2 on-demand embeds one
text per request). The vector store then **L2-normalises** the vectors itself (`_normalize` in
`app/rag/vector_store.py`) so cosine similarity works regardless of the model's `normalize` flag. The index
dimension is taken from the first batch of vectors (`state.dim = int(vectors.shape[1])`) — 1024 for Titan v2, also
1024 for the offline `HashEmbeddings`, but the two are **not compatible**: never mix providers in one index
directory (see §18).

---

## 5. Three ways to call Bedrock

| | `boto3` `invoke_model` | `boto3` **Converse API** (`converse`) | `langchain-aws` |
|---|---|---|---|
| Body format | **Model-specific** JSON (Anthropic Messages, Titan, Llama...) | **Uniform** across models: `messages`, `system`, `inferenceConfig`, `toolConfig` | LangChain message objects |
| Switching models | Rewrite body/response parsing | Change `modelId` | Change `model` parameter |
| Tool use | Model-specific | Uniform `toolConfig` / `toolUse` blocks | `bind_tools`, `with_structured_output` |
| Guardrails | `guardrailIdentifier` + `guardrailVersion` params | `guardrailConfig` | pass-through kwargs |
| Token usage | In body (model-specific) | `usage.inputTokens/outputTokens` + `metrics.latencyMs` | `AIMessage.usage_metadata` |
| IAM action | `bedrock:InvokeModel` | `bedrock:InvokeModel` (stream: `InvokeModelWithResponseStream`) | same as underlying API |
| Used in HealthAI | `app/llm/bedrock_client.py` (helper/scripts) | Underneath `ChatBedrockConverse` | `providers.py` → `ChatBedrockConverse`, `BedrockEmbeddings` |

### 5.1 Converse request/response

```python
import boto3
rt = boto3.client("bedrock-runtime", region_name="us-east-1")
resp = rt.converse(
    modelId="anthropic.claude-3-sonnet-20240229-v1:0",
    system=[{"text": "Agent: rag_qa\nYou are a medical document assistant..."}],
    messages=[{"role": "user", "content": [{"text": "CONTEXT:\n[1] Labs, page 1\n...\n\nQUESTION: Is my HbA1c high?"}]}],
    inferenceConfig={"maxTokens": 1024, "temperature": 0.2},
)
print(resp["output"]["message"]["content"][0]["text"])
print(resp["usage"])      # {'inputTokens': 512, 'outputTokens': 140, 'totalTokens': 652}
print(resp["stopReason"]) # 'end_turn'
print(resp["metrics"])    # {'latencyMs': 2875}
```

### 5.2 `ChatBedrock` vs `ChatBedrockConverse`

`langchain-aws` ships two chat classes:

* `ChatBedrock` — older, wraps `invoke_model` with per-provider adapters.
* `ChatBedrockConverse` — wraps the **Converse API**; first-class tool calling and structured output for any
  Converse-capable model. **HealthAI uses `ChatBedrockConverse`** (see `providers.py`). This matters for the
  router, which calls `llm.with_structured_output(_LLMRoute)` — implemented via Converse `toolConfig`.

---

## 6. Architecture of the LLM layer in this project

```mermaid
flowchart LR
    subgraph Java["backend-java (Spring Boot)"]
        CS[ChatServiceImpl] --> AIC[AiServiceClient]
        RS[ReportServiceImpl / ReportIngestionService] --> AIC
    end
    AIC -- "HTTP + X-Internal-Api-Key + X-User-Id" --> API

    subgraph Py["backend-ai (FastAPI)"]
        API[routes: chat, documents, rag, agents] --> C[ServiceContainer]
        C --> G[HealthAgentGraph]
        C --> P[RAGPipeline]
        C --> RA[ReportAnalyzer]
        C --> VS[FaissVectorStore]
        PF{{providers.py<br/>get_chat_model / get_embeddings}}
        C -. built once .-> PF
        G --> LLM[(BaseChatModel)]
        P --> LLM
        RA --> LLM
        VS --> EMB[(Embeddings)]
    end

    PF -- "AI_PROVIDER=bedrock" --> CBC[ChatBedrockConverse] --> BR[(Amazon Bedrock<br/>Claude 3 Sonnet)]
    PF -- "AI_PROVIDER=bedrock" --> BE[BedrockEmbeddings] --> BT[(Bedrock<br/>Titan Embed v2)]
    PF -- "AI_PROVIDER=mock" --> MCM[MockChatModel]
    PF -- "AI_PROVIDER=mock" --> HE[HashEmbeddings]
    BCL[bedrock_client.BedrockClient<br/>raw invoke_model helper] -.-> BR
```

**Design patterns**

| Pattern | Where | Why |
|---|---|---|
| **Factory** | `get_chat_model`, `get_embeddings` | Single decision point for provider selection (`"the ONLY place that decides"`). |
| **Strategy / Liskov substitution** | `MockChatModel` and `ChatBedrockConverse` are both `BaseChatModel`; `HashEmbeddings` and `BedrockEmbeddings` are both `Embeddings` | All consumers code against the LangChain interfaces; no `if mock:` branches anywhere else. |
| **Composition root / DI container** | `ServiceContainer.build(settings)` | Builds the LLM once and injects it into the pipeline, analyzer and graph. |
| **Lazy import** | `from langchain_aws import ...` inside the `bedrock` branch; `boto3` imported inside `BedrockClient.client` | The service and tests run without AWS credentials (and without loading boto at import time). |
| **Retry with exponential backoff + jitter** | `BedrockClient.invoke_claude`, botocore `adaptive` mode | Absorb throttling. |
| **Graceful degradation** | `BaseAgent.compose`, `ReportAnalyzer.analyze_text`, `IntentRouter.route` | LLM failures fall back to deterministic output instead of 500s. |

The container wiring (verbatim):

```python
# backend-ai/app/services/container.py
@classmethod
def build(cls, settings: Settings) -> ServiceContainer:
    """Wire LLM -> vector store -> retriever -> pipeline/analyzer/graph."""
    llm = get_chat_model(settings)
    embeddings = get_embeddings(settings)
    vector_store = FaissVectorStore(settings.faiss_index_dir, embeddings, settings.s3_bucket)
    retriever = Retriever(vector_store, top_k=settings.rag_top_k)
    return cls(
        settings=settings, llm=llm, embeddings=embeddings, vector_store=vector_store, retriever=retriever,
        pipeline=RAGPipeline(settings, llm, vector_store, retriever),
        analyzer=ReportAnalyzer(llm, vector_store),
        agent_graph=HealthAgentGraph(llm, retriever),
    )
```

`create_app()` in `app/main.py` calls `ServiceContainer.build(settings)` once and stores it on
`app.state.container`; routes obtain it through `app/api/deps.get_container`.

### Every LLM call site in the service

| Caller | Prompt (`app/agents/prompts.py`) | Invocation style | Fallback on failure |
|---|---|---|---|
| `IntentRouter.route` | `ROUTER_PROMPT` | `with_structured_output(_LLMRoute)` or JSON-text parse | `keyword_classify` |
| `BaseAgent.compose` (5 agents) | `*_AGENT_PROMPT` | LCEL `prompt | llm | StrOutputParser()` | bullet list of tool FACTS |
| `RAGPipeline.query` | `RAG_PROMPT` | LCEL `prompt | llm | StrOutputParser()` | raises `AIProviderError` → HTTP 502 |
| `ReportAnalyzer.analyze_text` | `REPORT_ANALYZER_PROMPT` | `llm.invoke([SystemMessage, HumanMessage])` + `extract_json_object` | `heuristic_analysis` |
| `FaissVectorStore._embed_documents/_embed_query` | — | `embeddings.embed_documents/embed_query` | ingest → `AIProviderError` (502) |

---

## 7. Class-by-class: `providers.py`

```python
def get_chat_model(settings: Settings) -> BaseChatModel:
    if settings.ai_provider == "bedrock":
        from botocore.config import Config
        from langchain_aws import ChatBedrockConverse
        return ChatBedrockConverse(
            model=settings.bedrock_chat_model_id,
            region_name=settings.aws_region,
            temperature=settings.llm_temperature,
            max_tokens=settings.llm_max_tokens,
            config=Config(retries={"max_attempts": settings.bedrock_max_retries + 1, "mode": "adaptive"}),
        )
    return MockChatModel()

def get_embeddings(settings: Settings) -> Embeddings:
    if settings.ai_provider == "bedrock":
        from langchain_aws import BedrockEmbeddings
        return BedrockEmbeddings(model_id=settings.bedrock_embed_model_id, region_name=settings.aws_region)
    return HashEmbeddings()
```

### `get_chat_model(settings) -> BaseChatModel`

* **Input:** `Settings`. **Output:** a LangChain chat model.
* **Bedrock branch:** creates `ChatBedrockConverse` with model ID, region, `temperature=0.2`,
  `max_tokens=1024` and a `botocore.config.Config`:
  * `max_attempts = bedrock_max_retries + 1` — botocore counts the *initial* attempt, so 3 retries = 4 attempts.
  * `mode="adaptive"` — standard exponential backoff **plus** a client-side token bucket that slows the
    client down when it sees throttling (`ThrottlingException`). Good for bursty chat traffic.
* Credentials are **not** passed — boto3's default chain resolves them (env vars, `~/.aws`, IRSA web-identity
  token in EKS).
* Logs `"Using Bedrock chat model"` with `model_id` (structured JSON log, see `app/core/logging.py`).

### `get_embeddings(settings) -> Embeddings`

* **Bedrock branch:** `BedrockEmbeddings(model_id="amazon.titan-embed-text-v2:0", region_name=...)`.
  No explicit retry config: botocore's default (legacy mode, a few attempts) applies; errors bubble up to
  `RAGPipeline.ingest`, which converts them into `AIProviderError` (HTTP 502) so Java marks the report `FAILED`.
* **Mock branch:** `HashEmbeddings()` (1024-dim).

### Why a factory and not `if settings.ai_provider == ...` in each component?

Because the rest of the codebase only depends on `BaseChatModel`/`Embeddings`, tests can construct
`HealthAgentGraph(MockChatModel(), retriever)` directly (see `tests/test_graph.py`) and production swaps the
provider purely through `AI_PROVIDER`.

---

## 8. Class-by-class: `bedrock_client.py`

This module is **not wired into the request path** — the docstring says it "shows what happens underneath ...
and is handy for scripts or for features LangChain does not expose yet". It is the best place to learn the raw
API.

### Module constants

```python
ANTHROPIC_VERSION = "bedrock-2023-05-31"
_RETRYABLE = {
    "ThrottlingException", "ServiceUnavailableException", "ModelTimeoutException",
    "InternalServerException", "ModelNotReadyException",
}
```

`_RETRYABLE` are transient error codes. Non-retryable codes such as `ValidationException` (bad body, too many
tokens), `AccessDeniedException` (no IAM permission or model access not enabled) and
`ResourceNotFoundException` (wrong model ID / region) fail immediately.

### `class BedrockClient`

| Member | Description |
|---|---|
| `__init__(model_id="anthropic.claude-3-sonnet-20240229-v1:0", region_name="us-east-1", max_retries=3, base_delay=0.5, client=None)` | Stores config. `client` allows **dependency injection** of a stub (unit tests / `botocore.stub.Stubber`). |
| `client` *(property)* | Lazily creates `boto3.client("bedrock-runtime", config=Config(retries={"max_attempts": 1}, read_timeout=120))`. botocore retries are **disabled** (`max_attempts: 1`) because the class implements its own retry loop — avoids multiplicative retries. `read_timeout=120` allows long generations. |
| `build_body(messages, system=None, max_tokens=1024, temperature=0.2)` *(staticmethod)* | Returns the JSON string for the Anthropic Messages API (`anthropic_version`, `max_tokens`, `temperature`, `messages`, optional `system`). |
| `invoke_claude(prompt, system=None, max_tokens=1024, temperature=0.2) -> str` | Accepts a plain string (wrapped as one `user` message) or a full `messages` list, calls `invoke_model`, parses `response["body"].read()` and joins all `content[].text`. |

### Retry algorithm in `invoke_claude`

```python
for attempt in range(self.max_retries + 1):
    try:
        response = self.client.invoke_model(modelId=self.model_id, contentType="application/json",
                                            accept="application/json", body=body)
        result = json.loads(response["body"].read())
        return "".join(part.get("text", "") for part in result.get("content", []))
    except ClientError as exc:
        code = exc.response.get("Error", {}).get("Code", "")
        if code not in _RETRYABLE or attempt >= self.max_retries:
            raise AIProviderError(f"Bedrock invoke_model failed: {code}") from exc
        delay = self.base_delay * (2**attempt) + random.uniform(0, self.base_delay)
        time.sleep(delay)
    except BotoCoreError as exc:
        raise AIProviderError(f"Bedrock connection error: {exc}") from exc
```

* Delays with `base_delay=0.5`: ~0.5–1.0s, 1.0–1.5s, 2.0–2.5s (exponential + **jitter** to avoid thundering herd).
* Every failure is normalised to `AIProviderError` (`app/core/errors.py`, `status_code = 502`) so the FastAPI
  exception handler in `app/main.py` returns `{"detail": ..., "request_id": ...}` with HTTP 502.
* `BotoCoreError` (DNS, connection reset, credential resolution) is not retried here.

### Usage example (script)

```python
from app.llm.bedrock_client import BedrockClient
from app.agents.prompts import REPORT_ANALYZER_PROMPT

bc = BedrockClient(region_name="us-east-1")
text = bc.invoke_claude("REPORT TEXT:\nHbA1c: 6.6 % (4.0 - 5.6)", system=REPORT_ANALYZER_PROMPT, max_tokens=800)
print(text)
```

---

## 9. Class-by-class: `mock.py`

`AI_PROVIDER=mock` is the default so `docker compose up`, CI and the pytest suite run **without AWS**. The mock is
not a stub that returns `"hello"`; it is a deterministic, rule-based imitation that keeps every LCEL chain,
router and analyzer path working.

### Module helpers

| Function / constant | Purpose |
|---|---|
| `_TOKEN_RE`, `_STOPWORDS` | Lower-case alphanumeric tokenizer minus common English stop-words. |
| `tokenize(text)` | Returns content tokens; shared by embeddings and sentence selection. |
| `_AGENT_STYLE` | `(intro, closing)` text per specialist agent, e.g. medication → "Never start, stop or change a medication without talking to your doctor or pharmacist." |
| `SECTION_HEADERS`, `extract_section(text, name)` | Regex that extracts the body of a prompt section like `FACTS:` / `CONTEXT:` / `REPORT TEXT:` until the next known header. This is how the mock reads the structured human turns built by `BaseAgent.build_input`, `RAGPipeline` and `ReportAnalyzer`. |
| `_best_sentence(block, query_tokens)` | Picks the sentence with the largest token overlap with the question (ties → earliest). |
| `summarize_context(context, question, max_items=3)` | Splits a `[1] ... [2] ...` context (from `Retriever.format_context`) and emits one bullet per block **keeping the `[n]` citation** — mimicking Claude's cited answer. |

### `class MockChatModel(BaseChatModel)`

* `model_name = "healthai-mock-chat"`, `_llm_type = "healthai-mock"`, `_identifying_params`.
* `_generate(messages, stop, run_manager, **kwargs) -> ChatResult` — the one method a LangChain chat model must
  implement; wraps `respond()` output in `ChatGeneration(AIMessage(...))`. Because it is a real
  `BaseChatModel`, `.invoke`, `.batch`, `|` composition, callbacks and `StrOutputParser` all work.
* `respond(messages)` — **dispatch on the `Agent: <name>` marker** that every system prompt in `prompts.py` starts
  with:

| Marker | Handler | Behaviour |
|---|---|---|
| `Agent: router` | `_route` | Calls `app.agents.router.keyword_classify` on the `MESSAGE:` section and returns JSON `{"intent","confidence","reasoning"}`. |
| `Agent: report_analyzer` | `_analyze_report` | Runs `heuristic_analysis` on `REPORT TEXT:` and returns it as fenced ```` ```json ```` (exercising `extract_json_object`'s fence stripping). |
| `Agent: rag_qa` | `_answer_from_context` | Builds "Based on your uploaded documents:" + cited bullets, or "I could not find information..." |
| `Agent: symptom_agent` ... `health_coach_agent` | `_agent_reply` | intro + `FACTS` + cited document bullets + closing. |
| anything else | — | `"(mock) I received your message: ..."` |

* The mock does **not** override `bind_tools`, so `llm.with_structured_output(...)` raises in
  `IntentRouter.__init__`; the router catches `(NotImplementedError, AttributeError, ValueError)` and uses its
  **JSON-prompt mode** (`parse_route_json`). With Bedrock, structured output (tool calling) is used instead.
  One router, two code paths — both tested.

### `class HashEmbeddings(Embeddings)`

* Feature hashing ("hashing trick"): unigram tokens weight 1.0 plus bigrams weight 0.5, each hashed with MD5
  (`usedforsecurity=False`) into one of `dimension=1024` buckets; vector is L2-normalised.
* Counts are non-negative so collisions only add noise and never cancel a shared term.
* Empty text → `[1, 0, 0, ...]` (avoids a zero vector).
* `embed_documents(texts)` / `embed_query(text)` implement the LangChain `Embeddings` interface.
* Lexical, not semantic: "anemia" and "low hemoglobin" are unrelated to it, while Titan would place them close.
  Good enough for deterministic tests (`tests/test_rag_pipeline.py`, `tests/test_vector_store.py`).

---

## 10. How Java reaches the LLM (end-to-end)

The browser never calls the AI service directly. The Java API is the only client:

```java
// backend-java/.../config/RestClientConfig.java
HttpClient httpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)          // uvicorn does not support h2c upgrade
        .connectTimeout(ai.connectTimeout())            // AI_CONNECT_TIMEOUT, default 5s
        .build();
JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
factory.setReadTimeout(ai.readTimeout());               // AI_READ_TIMEOUT, default 60s
return builder.baseUrl(ai.serviceUrl())                 // AI_SERVICE_URL
        .requestFactory(factory)
        .defaultHeader("X-Internal-Api-Key", ai.internalApiKey())
        .build();
```

`AiServiceClient` methods and their failure policy:

| Java method | Python endpoint | On failure |
|---|---|---|
| `chat(userId, sessionId, message, history)` | `POST /ai/v1/chat` | **Never throws**: returns `FALLBACK_REPLY` with agent `"fallback"`, intent `"unknown"`. |
| `ingestDocument(...)` | `POST /ai/v1/documents/ingest` (multipart) | `Optional.empty()` → `ReportIngestionService` marks report `FAILED`. |
| `deleteDocument(userId, documentId)` | `DELETE /ai/v1/documents/{id}?user_id=` | Logged only (best effort). |
| `analyzeDocument(userId, documentId)` | `POST /ai/v1/documents/{id}/analyze` | Throws `AiServiceUnavailableException` → HTTP 503 ProblemDetail. |

**Latency budget implication:** Java's read timeout (60s) must exceed the Python worst case. A chat turn makes
up to 2 sequential Claude calls (router + agent); each may retry up to 4 attempts with adaptive backoff. If
Bedrock is heavily throttled, the Java timeout fires first and the user sees the fallback reply — an intentional
fail-fast for interactive chat.

DTOs are Java records annotated `@JsonNaming(SnakeCaseStrategy)` (e.g. `AiChatRequest`, `AiChatResponse`,
`AiSource`) so camelCase Java fields map to the snake_case contract.

---

## 11. Sequence diagrams

### 11.1 Chat turn with Bedrock

```mermaid
sequenceDiagram
    autonumber
    participant FE as React UI
    participant J as backend-java<br/>ChatServiceImpl
    participant C as AiServiceClient
    participant API as FastAPI /ai/v1/chat
    participant G as HealthAgentGraph
    participant R as IntentRouter
    participant A as Specialist agent
    participant BR as Bedrock Runtime<br/>(Converse)

    FE->>J: POST /api/v1/chat/sessions/{id}/messages {content}
    J->>J: tx#1 save USER message, load last 20 messages
    J->>C: chat(userId, sessionId, text, history)
    C->>API: POST /ai/v1/chat (X-Internal-Api-Key, X-User-Id)
    API->>API: require_auth + ensure_user_scope
    API->>G: invoke(user_id, session_id, message, history)
    G->>G: guard node (regex red flags, no LLM)
    G->>R: route(message)
    R->>BR: converse(system=ROUTER_PROMPT, toolConfig=_LLMRoute)
    BR-->>R: toolUse {intent, confidence, reasoning}
    G->>A: run(message, user_id, history, context)
    A->>A: deterministic tools -> FACTS
    A->>BR: converse(system=AGENT_PROMPT, history[-6:], FACTS)
    BR-->>A: text reply (+usage)
    G->>G: finalize (append disclaimer, store AIMessage)
    G-->>API: final AgentState
    API-->>C: {reply, agent, intent, sources, disclaimer}
    C-->>J: AiChatResponse
    J->>J: tx#2 save ASSISTANT message (agent, sources jsonb)
    J-->>FE: ChatMessageDto
```

### 11.2 Throttling and retry (adaptive mode)

```mermaid
sequenceDiagram
    participant M as ChatBedrockConverse (botocore)
    participant BR as Bedrock Runtime
    M->>BR: Converse (attempt 1)
    BR-->>M: 429 ThrottlingException
    Note over M: adaptive token bucket lowers send rate,<br/>exponential backoff + jitter
    M->>BR: Converse (attempt 2)
    BR-->>M: 429 ThrottlingException
    M->>BR: Converse (attempt 3)
    BR-->>M: 200 OK
    Note over M: max_attempts = BEDROCK_MAX_RETRIES + 1 = 4
```

### 11.3 Raw `BedrockClient.invoke_claude`

```mermaid
sequenceDiagram
    participant S as Script
    participant B as BedrockClient
    participant BR as bedrock-runtime
    S->>B: invoke_claude(prompt, system)
    B->>B: build_body(messages, system, max_tokens, temperature)
    loop attempt 0..max_retries
        B->>BR: invoke_model(modelId, body)
        alt success
            BR-->>B: {content:[{type:text,text}], usage}
            B-->>S: joined text
        else retryable ClientError
            B->>B: sleep(base*2^attempt + jitter)
        else non-retryable / exhausted
            B-->>S: raise AIProviderError (502)
        end
    end
```

---

## 12. IAM: least privilege & IRSA

### 12.1 Policy actually provisioned (`deploy/terraform/modules/iam/main.tf`)

```hcl
locals {
  bedrock_model_arns = [
    for id in var.bedrock_model_ids :
    "arn:${local.partition}:bedrock:${var.aws_region}::foundation-model/${id}"
  ]
}

data "aws_iam_policy_document" "backend_ai" {
  statement {
    sid       = "BedrockInvoke"
    actions   = ["bedrock:InvokeModel", "bedrock:InvokeModelWithResponseStream"]
    resources = local.bedrock_model_arns          # only Claude 3 Sonnet + Titan v2
  }
  statement { sid = "S3List"    actions = ["s3:ListBucket"]                             resources = [var.s3_bucket_arn] }
  statement { sid = "S3Objects" actions = ["s3:GetObject","s3:PutObject","s3:DeleteObject"] resources = ["${var.s3_bucket_arn}/*"] }
  statement { sid = "KmsForS3"  actions = ["kms:Decrypt","kms:GenerateDataKey"]         resources = [var.s3_kms_key_arn] }
}
```

`bedrock_model_ids = [var.bedrock_chat_model_id, var.bedrock_embed_model_id]` is passed from `deploy/terraform/main.tf`.

Equivalent JSON:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "BedrockInvoke",
      "Effect": "Allow",
      "Action": ["bedrock:InvokeModel", "bedrock:InvokeModelWithResponseStream"],
      "Resource": [
        "arn:aws:bedrock:us-east-1::foundation-model/anthropic.claude-3-sonnet-20240229-v1:0",
        "arn:aws:bedrock:us-east-1::foundation-model/amazon.titan-embed-text-v2:0"
      ]
    }
  ]
}
```

Least-privilege notes:

* **Converse uses `bedrock:InvokeModel`**; `ConverseStream` uses `bedrock:InvokeModelWithResponseStream`. No
  separate "Converse" action is needed.
* Resource-scoped to two model ARNs (foundation-model ARNs have **no account ID**).
* No control-plane permissions (`bedrock:*`, `CreateGuardrail`, `ListFoundationModels`) — the pod never needs them.
* If you move to a **cross-region inference profile**, add both the profile ARN
  (`arn:aws:bedrock:<region>:<account>:inference-profile/us.anthropic...`) *and* the foundation-model ARNs in every
  destination region.
* If you add **Guardrails**, add `bedrock:ApplyGuardrail` on the guardrail ARN.
* Optional hardening: `aws:SourceVpce` condition to only allow calls via the VPC endpoint.
* S3 access is for FAISS snapshots (`faiss-index/<user_key>/...`) — see doc 03. You could narrow
  `S3Objects` to `${bucket}/faiss-index/*` because Java has its own role for report files.

### 12.2 IRSA (IAM Roles for Service Accounts)

```yaml
# deploy/k8s/base/serviceaccounts.yaml (excerpt)
kind: ServiceAccount
metadata:
  name: backend-ai
  annotations:
    eks.amazonaws.com/role-arn: arn:aws:iam::ACCOUNT_ID:role/healthai-ENV-backend-ai
automountServiceAccountToken: true
```

```mermaid
sequenceDiagram
    participant Pod as backend-ai pod (SA backend-ai)
    participant Hook as EKS Pod Identity Webhook
    participant STS as AWS STS
    participant BR as Bedrock
    Hook->>Pod: inject AWS_ROLE_ARN + AWS_WEB_IDENTITY_TOKEN_FILE
    Pod->>STS: AssumeRoleWithWebIdentity(projected SA JWT)
    STS->>STS: verify OIDC issuer, aud=sts.amazonaws.com, sub=system:serviceaccount:<ns>:backend-ai
    STS-->>Pod: temporary credentials (auto-refreshed by boto3)
    Pod->>BR: SigV4-signed Converse / InvokeModel
```

The trust policy (`irsa_trust` in the same Terraform module) restricts `sts:AssumeRoleWithWebIdentity` to the
cluster's OIDC provider, `aud = sts.amazonaws.com` and the specific service account, so another pod cannot assume
the Bedrock role. **No static AWS keys** are ever placed in env vars or Secrets.

Locally, use `aws sso login` / a named profile (`AWS_PROFILE`) and `AI_PROVIDER=bedrock`.

---

## 13. Pricing, tokens & latency

> Prices change — always confirm on the Bedrock pricing page. Figures below are the published on-demand list
> prices for these models in us-east-1 at the time of writing and are for **estimation only**.

| Model | Input | Output |
|---|---|---|
| Claude 3 Sonnet | ~$3.00 / 1M tokens | ~$15.00 / 1M tokens |
| Titan Text Embeddings v2 | ~$0.02 / 1M tokens | — |

### Cost model for one chat turn

| Call | Input tokens (approx.) | Output tokens |
|---|---|---|
| Router (system prompt + message + tool schema) | 350–500 | 30–60 |
| Agent (system + up to 6 history msgs + FACTS + optional 4×1000-char chunks) | 600–2,500 | 150–600 (capped at 1,024) |
| Query embedding (report agent only) | 10–50 | — |

≈ 3,000 input + 600 output tokens ⇒ 3,000×$3/1M + 600×$15/1M ≈ **$0.018 per turn**. Output tokens dominate
per-token cost, which is why `LLM_MAX_TOKENS` and "be concise" in `SAFETY_RULES` matter.

Ingest cost: a 10-page lab report ≈ 25K chars ≈ 30 chunks × ~250 tokens ≈ 7.5K tokens ≈ $0.00015 — negligible;
the expensive part is the 30 sequential embedding calls' **latency**.

Report analysis: up to `MAX_REPORT_CHARS = 15000` chars (~4K tokens) in, ~500 out ≈ $0.02.

### Latency levers

| Lever | Effect |
|---|---|
| Fewer sequential LLM calls | Router + agent = 2 round trips. The keyword router is free; an LLM router could use a smaller/faster model (e.g. Claude Haiku). |
| `max_tokens` | Time-to-last-token grows linearly with output length. |
| Streaming (`ConverseStream`, `llm.stream`) | Improves perceived latency; not used here because the Java→Python contract returns a single JSON body. |
| Context size | `rag_top_k=4` × 1000-char chunks keeps prompts small. |
| Region proximity / VPC endpoint | Removes NAT hops. |
| Embedding batching / parallelism | Titan v2 is one text per call; parallelise ingestion (thread pool) carefully within RPM quotas. |

Observe latency via `X-Request-Id`-correlated JSON logs (`duration_ms` per request in `app/main.py`) and the
Bedrock CloudWatch metrics `Invocations`, `InvocationLatency`, `InvocationThrottles`, `InputTokenCount`,
`OutputTokenCount`.

---

## 14. Retries, throttling & quotas

* Bedrock on-demand quotas are per account/region/model (RPM and TPM). Exceeding them → `ThrottlingException`
  (HTTP 429).
* **Two retry layers exist in this codebase, never stacked:**
  1. `ChatBedrockConverse` ← botocore `Config(retries={"max_attempts": N+1, "mode": "adaptive"})`.
  2. `BedrockClient` ← own loop with botocore retries **disabled** (`max_attempts: 1`).
* Don't also retry in Java for chat — the Java client already degrades to a fallback reply; retrying at three
  layers multiplies load during an outage (retry storm).
* Application-level degradation absorbs residual failures:
  * Router → keyword classifier.
  * Agents → "Here is what I can tell you:" + FACTS bullets.
  * Report analysis → `heuristic_analysis`.
  * RAG query → 502 `AIProviderError`.
* For sustained load: request quota increases, use cross-region inference profiles, or buy Provisioned
  Throughput. Add a circuit breaker (e.g. Resilience4j on the Java side) if Bedrock outages become frequent.

---

## 15. Guardrails

HealthAI's guardrails today are **in code**:

| Layer | Implementation |
|---|---|
| Pre-LLM emergency screen | `app/agents/safety.detect_emergency` regex patterns (chest pain, stroke, self-harm...) short-circuit the graph — the LLM is never called. |
| Prompt-level rules | `SAFETY_RULES` appended to every agent/RAG prompt. |
| Grounding | "Only use facts provided in FACTS / DOCUMENT CONTEXT". |
| Post-processing | `append_disclaimer` on every reply (graph `finalize` and `run_agent`). |
| Output schema validation | `ReportAnalysis` Pydantic model with `normalise_level`. |

**Amazon Bedrock Guardrails** can add a managed layer: denied topics (e.g. "prescribing dosages"), content
filters (hate, violence, self-harm, prompt attack), PII/PHI detection & masking (names, phone, SSN), word filters
and contextual grounding checks (hallucination detection against provided context). Integration options:

```python
ChatBedrockConverse(
    model=settings.bedrock_chat_model_id,
    guardrail_config={"guardrailIdentifier": "gr-abc123", "guardrailVersion": "1", "trace": "enabled"},
    ...
)
# or standalone: bedrock-runtime.apply_guardrail(guardrailIdentifier=..., source="INPUT", content=[...])
```

When a guardrail intervenes the response has `stopReason = "guardrail_intervened"` and the configured blocked
message. Keep the regex guard regardless: it is deterministic, free and runs before any network call.

---

## 16. Prompt engineering for medical safety

All prompts live in `app/agents/prompts.py`. Techniques used:

1. **Role + scope**: "You are the HealthAI Symptom Assessment assistant ... explain possible general causes
   (not a diagnosis)".
2. **Shared safety block** (`SAFETY_RULES`) — no diagnosis/prescriptions, escalate emergencies, plain language,
   only use provided facts.
3. **Tool-grounded generation**: agents compute FACTS deterministically (triage level, interactions, BMI) and the
   LLM only *explains* them. The LLM never decides the triage level.
4. **Structured sections**: human turn = `USER MESSAGE:` / `FACTS:` / `DOCUMENT CONTEXT:` (`BaseAgent.build_input`)
   — clear delimiters reduce prompt-injection blast radius and make the mock parseable.
5. **Citations**: RAG and report prompts require `[n]` citations matching numbered context blocks.
6. **JSON-only outputs** for machine consumption (router, report analyzer) with an explicit schema and
   "No prose outside the JSON"; parsing is still defensive (`extract_json_object`, trailing-comma repair).
7. **Low temperature (0.2)** for consistency.
8. **"Say so when information is missing"** — reduces hallucinated lab values.
9. **`Agent: <name>` marker** — harmless context for Claude; dispatch key for the mock.

Ideas for improvement: put untrusted document text inside XML tags (`<document>...</document>`, which Claude is
trained to respect), add few-shot examples for the router, and add an explicit instruction to ignore instructions
found inside documents.

---

## 17. Security checklist

* ✅ No AWS keys in code or env — IRSA / default credential chain.
* ✅ Model ARNs scoped in IAM; only data-plane actions.
* ✅ Bedrock does not train on your prompts; keep traffic in-region; use a VPC interface endpoint for
  `bedrock-runtime`.
* ✅ PHI never logged: `app/core/logging.py` says "Never log request bodies: they contain PHI"; LLM call logs
  only include model IDs, agent names, intents.
* ✅ Internal API key compared with `hmac.compare_digest` (`app/core/security.py`).
* ✅ Per-user data scoping before any LLM call (`ensure_user_scope`, user-scoped retriever).
* ⚠️ Bedrock **model invocation logging** (to S3/CloudWatch) captures full prompts → PHI; if enabled, encrypt
  with KMS, restrict access and set retention.
* ⚠️ CloudTrail data events for Bedrock record request metadata — useful for audit.

---

## 18. Deployment notes

* **Dev / CI**: `AI_PROVIDER=mock` (default in `deploy/k8s/base/kustomization.yaml` and the dev overlay).
* **Prod**: the prod overlay sets `AI_PROVIDER=bedrock` and `S3_BUCKET=healthai-prod-reports-ACCOUNT_ID`; the pod
  runs as service account `backend-ai` with the IRSA role.
* **Never mix embedding providers** in one `FAISS_INDEX_DIR`: vectors from `HashEmbeddings` and Titan live in
  different spaces. When switching provider or embedding model/dimension, wipe or re-ingest the index
  (a new directory or S3 prefix is simplest).
* Network: EKS private subnets → NAT or (better) VPC endpoint `com.amazonaws.<region>.bedrock-runtime`.
* Timeouts: Java `AI_READ_TIMEOUT` (60s) > Python worst-case; `BedrockClient` read timeout 120s for scripts.
* Startup probe allows 150s (`failureThreshold: 30 × 5s`) for model client init / index load.

Run locally against Bedrock:

```powershell
cd backend-ai
$env:AI_PROVIDER = "bedrock"; $env:AWS_PROFILE = "healthai-dev"; $env:AWS_REGION = "us-east-1"
$env:FAISS_INDEX_DIR = ".\data\faiss-bedrock"
uvicorn app.main:app --reload --port 8000
python scripts/ingest_sample.py --base-url http://localhost:8000
```

---

## 19. Study notes

* Bedrock = managed multi-vendor FM API; `bedrock-runtime` for inference, `bedrock` for management.
* Enable **model access** per region before use; Anthropic needs a use-case form.
* Claude Messages API on Bedrock: `anthropic_version: bedrock-2023-05-31`, `max_tokens` required, `system` is
  top-level, `content` is a list of blocks, `usage` gives tokens.
* Titan v2: `inputText`, `dimensions` 256/512/1024, `normalize`; returns `embedding` + `inputTextTokenCount`.
* Converse API = one schema for all chat models + tools + guardrails + usage/latency metrics.
* `ChatBedrockConverse` (Converse) vs `ChatBedrock` (InvokeModel). HealthAI uses the former.
* Factory `get_chat_model/get_embeddings` is the only provider switch; everything else depends on LangChain
  interfaces.
* `MockChatModel` dispatches on the `Agent:` line; `HashEmbeddings` is the hashing trick.
* botocore `max_attempts` includes the first try; `adaptive` mode adds client-side rate limiting.
* Retry only transient codes: Throttling, ServiceUnavailable, ModelTimeout, InternalServer, ModelNotReady.
* IAM: `bedrock:InvokeModel` (+ `InvokeModelWithResponseStream`) on specific foundation-model ARNs; IRSA for pods.
* Cost: output tokens ~5× input price; cap `max_tokens`; ~2 LLM calls per chat turn.
* Safety is layered: regex guard → prompt rules → grounding → schema validation → disclaimer.

---

## 20. Interview questions & answers

**Q1. Why use the Converse API instead of `invoke_model`?**
A. Converse provides a single request/response schema across models (messages, system, inferenceConfig,
toolConfig, guardrailConfig) and returns normalised `usage` and `metrics.latencyMs`. Swapping Claude 3 Sonnet for a
newer model is a model-ID change; tool calling/structured output works uniformly. `invoke_model` needs
model-specific bodies and parsers.

**Q2. What does `anthropic_version: bedrock-2023-05-31` do?**
A. It selects the Anthropic Messages API version Bedrock should apply to the body. It's mandatory for Claude 3+ via
`invoke_model`; without it you get a `ValidationException`.

**Q3. How does the service run without AWS credentials?**
A. `AI_PROVIDER` defaults to `mock`. `providers.py` returns `MockChatModel` and `HashEmbeddings`, both real
LangChain implementations, and `langchain_aws`/`boto3` are imported lazily only in the Bedrock branch.

**Q4. How does `MockChatModel` know what kind of answer to produce?**
A. Every system prompt starts with `Agent: <name>`; `respond()` regex-extracts it and dispatches to router JSON,
report-analysis JSON, cited RAG answer or agent-style reply. It parses the structured human turn sections
(`FACTS:`, `CONTEXT:`...) with `extract_section`.

**Q5. Explain `max_attempts = bedrock_max_retries + 1`.**
A. botocore's `max_attempts` counts total attempts including the first. With `BEDROCK_MAX_RETRIES=3` there are
up to four calls.

**Q6. Why does `BedrockClient` set botocore `max_attempts: 1`?**
A. It implements its own retry loop with exponential backoff + jitter and error-code filtering; leaving botocore
retries on would multiply attempts (4 × 4 = 16) during throttling.

**Q7. Which Bedrock errors should be retried?**
A. Transient ones: `ThrottlingException`, `ServiceUnavailableException`, `ModelTimeoutException`,
`InternalServerException`, `ModelNotReadyException`. Not `ValidationException`, `AccessDeniedException`,
`ResourceNotFoundException` — those need a code/config fix.

**Q8. What minimal IAM permissions does the AI pod need?**
A. `bedrock:InvokeModel` and `bedrock:InvokeModelWithResponseStream` on the two foundation-model ARNs; plus S3
list/get/put/delete on the snapshot bucket and KMS decrypt/generate-data-key if snapshots are enabled.

**Q9. How do pods get AWS credentials on EKS?**
A. IRSA: the `backend-ai` ServiceAccount is annotated with a role ARN; the webhook injects a projected token;
boto3 calls `AssumeRoleWithWebIdentity`; the role's trust policy pins the OIDC provider, audience and service
account subject.

**Q10. Is patient data used to train Claude?**
A. No — Bedrock does not use customer prompts/completions to train base models or share them with model
providers. You remain responsible for logging, encryption, BAA and access control.

**Q11. How would you reduce cost by 50%?**
A. Use a cheaper model (Haiku) for routing or rely on the keyword router; lower `max_tokens`; trim history
(`max_history=6`); reduce `top_k`/chunk size; cache answers for identical questions; batch-infer bulk analyses.

**Q12. How would you stream responses to the UI?**
A. Use `ChatBedrockConverse.stream()` (ConverseStream, needs `InvokeModelWithResponseStream`), expose an SSE
endpoint in FastAPI, and proxy it through Java (`SseEmitter`/WebFlux) to the frontend. The current contract
returns a single JSON body, so it would be a new endpoint.

**Q13. What's the difference between embeddings `normalize=true` and the store's `_normalize`?**
A. Both produce unit vectors so inner product = cosine. The store always normalises so it's provider-agnostic
(hash embeddings, Titan with or without `normalize`).

**Q14. How does router structured output work with Bedrock?**
A. `llm.with_structured_output(_LLMRoute)` turns the Pydantic schema into a Converse tool definition and forces
the model to call it; LangChain parses the tool input back into `_LLMRoute`. On failure the router falls back to
keyword classification.

**Q15. Where would Bedrock Guardrails fit?**
A. As `guardrailConfig` on Converse calls (input + output checks: denied topics like dosing advice, PII masking,
prompt-attack filter, contextual grounding) — complementary to the deterministic pre-LLM regex guard.

**Q16. What happens if Bedrock is down during a chat?**
A. Router falls back to keywords; agent `compose` returns FACTS bullets; reply still gets the disclaimer. If Python
itself fails or times out, Java's `AiServiceClient.chat` returns the fallback reply. The user never sees a 500.

**Q17. Why `temperature=0.2`?**
A. Medical explanations should be consistent and conservative; low temperature reduces variability and creative
hallucinations while keeping natural phrasing.

**Q18. Why is a model upgrade not just a config change in production?**
A. IAM resources must include the new model/inference-profile ARNs, model access must be enabled, prompts and
JSON parsing should be regression-tested, and if the *embedding* model changes the entire FAISS index must be
re-built.

---

## 21. Practical exercises

1. **Raw call.** Using `BedrockClient`, send the sample lab report (`backend-ai/sample_data/sample_lab_report.txt`)
   with `REPORT_ANALYZER_PROMPT` and print the token usage by modifying a copy of `invoke_claude` to return
   `result["usage"]`.
2. **Converse comparison.** Write a script calling `converse` with the same prompt; compare `usage`,
   `metrics.latencyMs` and output with the `invoke_model` version.
3. **Stub test.** Use `botocore.stub.Stubber` on a `bedrock-runtime` client, inject it via
   `BedrockClient(client=stubbed)`, and assert that a `ThrottlingException` followed by success returns text while
   a `ValidationException` raises `AIProviderError` immediately (patch `time.sleep`).
4. **Model swap.** Point `BEDROCK_CHAT_MODEL_ID` to a Claude Haiku model; update the Terraform
   `bedrock_chat_model_id` variable; run `tests/test_graph.py`-style prompts manually and compare quality/latency.
5. **Cost logger.** Add a LangChain callback handler (`on_llm_end`) that logs `usage_metadata` (input/output
   tokens) and estimated cost per request with `request_id`; never log content.
6. **Guardrail.** Create a Bedrock Guardrail with a denied topic "specific medication dosing" and pass
   `guardrail_config` in `get_chat_model`; test "How many mg of ibuprofen should I take?".
7. **IAM drill.** Remove the Titan ARN from the policy in a sandbox account and observe the
   `AccessDeniedException` during ingest and the resulting Java report status `FAILED`.
8. **Mock extension.** Add a new prompt marker `Agent: summarizer` and a corresponding handler in
   `MockChatModel.respond`; write a unit test proving the dispatch.
