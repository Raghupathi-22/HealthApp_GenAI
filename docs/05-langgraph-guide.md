# 05 — LangGraph Guide: the HealthAI Supervisor Graph

> **Scope.** LangGraph concepts (StateGraph, typed state & reducers, nodes, edges, conditional routing,
> compilation, checkpointers, `thread_id`, interrupts / human-in-the-loop, streaming) mapped to the real code in
> `backend-ai/app/agents/graph.py`, `state.py`, `router.py`, `safety.py` and `base.py`, plus how the Java
> `ChatServiceImpl` drives one chat turn, and how to scale the checkpointer to Postgres/Redis.

---

## Table of contents

1. [Why LangGraph (vs a plain LCEL chain)](#1-why-langgraph-vs-a-plain-lcel-chain)
2. [Core concepts](#2-core-concepts)
3. [The real graph](#3-the-real-graph)
4. [State: `state.py`](#4-state-statepy)
5. [Nodes: `graph.py`](#5-nodes-graphpy)
6. [Edges & conditional routing](#6-edges--conditional-routing)
7. [The supervisor/router: `router.py`](#7-the-supervisorrouter-routerpy)
8. [Compilation, checkpointer & `thread_id`](#8-compilation-checkpointer--thread_id)
9. [`HealthAgentGraph.invoke` step by step](#9-healthagentgraphinvoke-step-by-step)
10. [`run_agent` — direct agent invocation](#10-run_agent--direct-agent-invocation)
11. [Sequence diagram of a chat turn](#11-sequence-diagram-of-a-chat-turn)
12. [Memory semantics: Java history vs LangGraph checkpoints](#12-memory-semantics-java-history-vs-langgraph-checkpoints)
13. [Interrupts & human-in-the-loop](#13-interrupts--human-in-the-loop)
14. [Streaming](#14-streaming)
15. [Scaling the checkpointer (Postgres / Redis)](#15-scaling-the-checkpointer-postgres--redis)
16. [Testing the graph](#16-testing-the-graph)
17. [Security](#17-security)
18. [Deployment notes](#18-deployment-notes)
19. [Study notes](#19-study-notes)
20. [Interview questions & answers](#20-interview-questions--answers)
21. [Practical exercises](#21-practical-exercises)

---

## 1. Why LangGraph (vs a plain LCEL chain)

An LCEL chain is a **DAG executed once, left to right**. A health assistant needs:

| Requirement | LangGraph feature |
|---|---|
| Branching: emergency → skip everything; otherwise route to 1 of 5 agents | Conditional edges |
| Shared, typed data flowing between steps (intent, agent, sources, flags) | `StateGraph` with a `TypedDict` state |
| Conversation memory per chat session | Checkpointer + `thread_id` |
| Appending messages instead of overwriting | Reducers (`add_messages`) |
| Future: pause for user confirmation before booking | Interrupts |
| Future: loops (re-plan, reflect, tool loops) | Cycles in the graph |
| Inspectability | `graph.get_graph().draw_mermaid()`, `get_state`, state history |

---

## 2. Core concepts

| Concept | Meaning | HealthAI |
|---|---|---|
| **State** | Shared dict (schema = `TypedDict`/Pydantic) passed to every node | `AgentState` |
| **Reducer** | Function deciding how a node's update merges into a key (default: overwrite) | `messages: Annotated[list[BaseMessage], add_messages]` |
| **Node** | Function `state -> partial update dict` | `guard`, `router`, 5 agents, `finalize` |
| **Edge** | Fixed transition | `START→guard`, `agent→finalize`, `finalize→END` |
| **Conditional edge** | Function `state -> key`, mapped to the next node | after `guard` and after `router` |
| **`START` / `END`** | Virtual entry/exit nodes | used |
| **Compile** | Validates the graph, attaches checkpointer/interrupts → `CompiledStateGraph` (a Runnable) | `self._build().compile(checkpointer=self.checkpointer)` |
| **Checkpointer** | Persists state after each super-step, keyed by `thread_id` | `MemorySaver` |
| **Thread** | One conversation's checkpoint history | `"<user_id>:<session_id>"` |
| **Super-step** | One "tick": all scheduled nodes run, updates applied via reducers, checkpoint saved | linear here (one node per step) |
| **Interrupt** | Pause before/after a node or via `interrupt()` and resume with `Command(resume=...)` | not used yet (§13) |

---

## 3. The real graph

From the module docstring and `_build()`:

```mermaid
flowchart TD
    START((START)) --> guard
    guard{{"guard<br/>detect_emergency (regex, no LLM)"}}
    guard -- "is_emergency = True" --> finalize
    guard -- "is_emergency = False" --> router
    router{{"router<br/>IntentRouter.route<br/>(LLM structured output → keyword fallback)"}}
    router -- "agent = symptom_agent" --> symptom_agent
    router -- "agent = report_agent" --> report_agent
    router -- "agent = medication_agent" --> medication_agent
    router -- "agent = appointment_agent" --> appointment_agent
    router -- "agent = health_coach_agent" --> health_coach_agent
    symptom_agent --> finalize
    report_agent --> finalize
    medication_agent --> finalize
    appointment_agent --> finalize
    health_coach_agent --> finalize
    finalize["finalize<br/>append_disclaimer + store AIMessage"] --> END((END))
```

The builder code (verbatim):

```python
def _build(self) -> StateGraph:
    builder = StateGraph(AgentState)
    builder.add_node("guard", self._guard_node)
    builder.add_node("router", self._router_node)
    for name, agent in self.agents.items():
        builder.add_node(name, self._make_agent_node(agent))
    builder.add_node("finalize", self._finalize_node)

    builder.add_edge(START, "guard")
    builder.add_conditional_edges(
        "guard",
        lambda s: "finalize" if s.get("is_emergency") else "router",
        {"finalize": "finalize", "router": "router"},
    )
    builder.add_conditional_edges("router", lambda s: s["agent"], {name: name for name in AGENT_NAMES})
    for name in AGENT_NAMES:
        builder.add_edge(name, "finalize")
    builder.add_edge("finalize", END)
    return builder
```

You can regenerate the diagram from code:

```python
from app.agents.graph import HealthAgentGraph
from app.llm.mock import MockChatModel
print(HealthAgentGraph(MockChatModel()).graph.get_graph().draw_mermaid())
```

Properties: **acyclic**, at most **4 node executions** per turn (`guard → router → agent → finalize`) and at most
**2 LLM calls** (router + agent; the report agent adds one embedding call). The emergency path makes **zero** LLM
calls.

---

## 4. State: `state.py`

```python
AgentName = Literal["symptom_agent", "report_agent", "medication_agent", "appointment_agent", "health_coach_agent"]
AGENT_NAMES: tuple[str, ...] = ("symptom_agent", "report_agent", "medication_agent",
                                "appointment_agent", "health_coach_agent")
Intent = Literal["symptom", "report", "medication", "appointment", "health_coach"]

def intent_to_agent(intent: str) -> str:
    return f"{intent}_agent"

class AgentState(TypedDict, total=False):
    messages: Annotated[list[BaseMessage], add_messages]
    user_id: str
    session_id: str
    input: str
    context: dict[str, Any]
    intent: str
    agent: str
    route_method: str
    is_emergency: bool
    red_flags: list[str]
    reply: str
    sources: list[dict[str, Any]]
    data: dict[str, Any]
    disclaimer: str
```

| Key | Written by | Read by | Meaning |
|---|---|---|---|
| `messages` | `invoke` (input), `finalize` | agent nodes (history) | Conversation; **accumulates** via `add_messages` |
| `user_id`, `session_id` | `invoke` | agent nodes | Identity & session (server-side, from the authenticated request) |
| `input` | `invoke` | guard, router, agents | Current user message |
| `context` | `invoke` | agents | Optional structured data (`top_k`, `document_id`, `medications`, `weight_kg`, ...) |
| `intent` | router / guard (`"emergency"`) | API response | Classified intent |
| `agent` | router / guard (`"safety_guard"`) | conditional edge, finalize | Node chosen |
| `route_method` | router | logs | `"llm"` or `"keyword"` |
| `is_emergency`, `red_flags` | guard | conditional edge | Safety screen result |
| `reply` | agent / guard, then finalize | API | Final text (with disclaimer after finalize) |
| `sources` | agent | API | RAG citations |
| `data` | agent / guard | `/agents/{agent}/invoke` | Tool outputs (triage, interactions, BMI, slots...) |
| `disclaimer` | finalize | API | `MEDICAL_DISCLAIMER` |

### Reducers

* `add_messages` (LangGraph built-in) **appends** new messages, assigns ids, and replaces a message if an update
  carries the same id. So `finalize` returning `{"messages": [AIMessage(...)]}` appends one message.
* All other keys use the default "last write wins" reducer. With a checkpointer, those keys would otherwise
  **persist into the next turn** (e.g. `sources` or `data` from a previous report answer would be returned with an
emergency reply, which never writes them). That is why `invoke()` resets
  every scalar key in the input (`"is_emergency": False, "reply": "", ...`). `tests/test_graph.py::
  test_emergency_flag_resets_on_next_turn` guards this.
* `total=False` — nodes may return partial dicts; reading uses `state.get(...)`.

`intent_to_agent` and `AgentName`/`Intent` literals document the naming convention; `RouteDecision.agent` performs
the same mapping in the router.

---

## 5. Nodes: `graph.py`

### Module-level helpers

* `SAFETY_AGENT = "safety_guard"` — agent label for emergency replies.
* `build_agents(llm, retriever) -> dict[str, BaseAgent]` — instantiates `SymptomAgent`, `ReportAgent`,
  `MedicationAgent`, `AppointmentAgent`, `HealthCoachAgent` (all share the same LLM and retriever) keyed by
  `agent.name`.
* `history_to_messages(history)` — contract `{role, content}` → `AIMessage`/`SystemMessage`/`HumanMessage`,
  skipping empty content.

### `class HealthAgentGraph`

```python
def __init__(self, llm, retriever=None, checkpointer: BaseCheckpointSaver | None = None):
    self.llm = llm
    self.agents = build_agents(llm, retriever)
    self.router = IntentRouter(llm)
    self.checkpointer = checkpointer or MemorySaver()
    self.graph = self._build().compile(checkpointer=self.checkpointer)
```

`checkpointer` is **injectable** — the seam for Postgres/Redis (§15).

#### `_guard_node(state)`

```python
check = detect_emergency(state.get("input", ""))
if not check.is_emergency:
    return {"is_emergency": False, "red_flags": []}
logger.warning("Emergency red flags detected", extra={"red_flags": check.red_flags})
return {"is_emergency": True, "red_flags": check.red_flags, "intent": "emergency",
        "agent": SAFETY_AGENT, "reply": emergency_reply(check),
        "data": {"emergency": True, "red_flags": check.red_flags}}
```

Runs **first**, before any LLM call. `detect_emergency` (in `safety.py`) applies 11 conservative regex patterns
(chest pain, heart attack, stroke signs, breathing difficulty, unconsciousness, severe bleeding, seizure,
anaphylaxis, overdose/poisoning, self-harm, worst headache). `emergency_reply` uses `CRISIS_MESSAGE` (988 lifeline)
for self-harm, else `EMERGENCY_MESSAGE`, plus "Detected warning signs: ...". Logs only labels, not text.

#### `_router_node(state)`

Calls `self.router.route(input)` and returns `{"intent", "agent", "route_method"}`; logs intent, method and
confidence.

#### `_make_agent_node(agent)` — node factory

```python
def node(state: AgentState) -> dict[str, Any]:
    history = list(state.get("messages", []))[:-1]  # exclude the current human turn
    result = agent.run(message=state.get("input", ""), user_id=state.get("user_id", ""),
                       history=history, context=state.get("context") or {})
    return {"reply": result.reply, "data": result.data, "sources": result.sources}
node.__name__ = f"{agent.name}_node"
```

* Adapter between LangGraph's `state → update` contract and the agents' `run(...) -> AgentResult` API — agents
  don't know LangGraph exists (testable in isolation).
* `[:-1]` drops the current `HumanMessage` (which `invoke` already appended) because `BaseAgent` re-adds the
  message inside the structured `USER MESSAGE:` section.
* `user_id` comes from **state**, set by the API layer after authentication.

#### `_finalize_node(state)` *(staticmethod)*

```python
reply = append_disclaimer(state.get("reply", ""))
return {"reply": reply, "disclaimer": MEDICAL_DISCLAIMER,
        "messages": [AIMessage(content=reply, name=state.get("agent") or "assistant")]}
```

Single exit point → **every** path (emergency included) gets the disclaimer exactly once
(`append_disclaimer` is idempotent) and the assistant message is stored in memory with the agent name.

---

## 6. Edges & conditional routing

```python
builder.add_conditional_edges("guard",
    lambda s: "finalize" if s.get("is_emergency") else "router",
    {"finalize": "finalize", "router": "router"})
builder.add_conditional_edges("router", lambda s: s["agent"], {name: name for name in AGENT_NAMES})
```

* The routing function reads state and returns a key; the **path map** translates keys to node names and lets
  LangGraph validate/draw all possible targets at compile time.
* The router can only produce one of five agent names because `RouteDecision.intent` is a `Literal` — an
  impossible key would raise rather than silently mis-route.
* Pattern: **"router node decides, edge function reads"** — the decision is recorded in state (`agent`,
  `intent`, `route_method`) and therefore visible in the checkpoint and the API response. (Alternative: compute
  the route inside the edge function — less observable.)
* Newer LangGraph alternative: nodes return `Command(goto="report_agent", update={...})` to combine update and
  routing.

---

## 7. The supervisor/router: `router.py`

| Symbol | Role |
|---|---|
| `IntentLiteral` | `Literal["symptom","report","medication","appointment","health_coach"]` |
| `INTENT_KEYWORDS` | Weighted keyword table per intent (e.g. `"test result": 3`, `"interaction": 3`, `"bmi": 3`). Matched with `\b<keyword>` (prefix match, so `"sneez"` matches sneezing). |
| `INTENT_PRIORITY` | Tie-break order: medication, report, appointment, symptom, health_coach (more specific first). |
| `DEFAULT_INTENT = "health_coach"` | When nothing matches. |
| `RouteDecision` | `intent`, `confidence` (0–1), `reasoning`, `method` (`llm`/`keyword`); property `agent`. |
| `_LLMRoute` | Schema the LLM fills (structured output). |
| `keyword_scores(message)` | Sum of weights per intent + **2.5 × number of recognised drug names** (via `tools.extract_medications`) for medication. |
| `keyword_classify(message)` | Best intent by (score, priority); confidence `min(0.95, 0.5 + 0.1 × top)`, ×0.75 if tied with runner-up; reasoning lists scores. Score 0 → health_coach @ 0.3. |
| `parse_route_json(text)` | JSON-mode parser; strips `_agent` suffix. |
| `IntentRouter` | LLM-first (structured output or JSON), keyword fallback; `route()` never raises. |
| `classify_intent(message, llm=None)` | Functional helper. |

Example: "Is it safe to take aspirin with warfarin?" → keywords: none from the medication table except via drugs:
2 drugs × 2.5 = 5.0 → medication (confidence 0.95 after cap: 0.5+0.5=1.0→0.95).

The router is the **supervisor** in the supervisor pattern, but a *single-hop* one: it dispatches once and the
specialist's answer goes straight to `finalize` (no return to the supervisor). See doc 06 for multi-hop variants.

---

## 8. Compilation, checkpointer & `thread_id`

```python
self.graph = self._build().compile(checkpointer=self.checkpointer)

@staticmethod
def thread_id(user_id: str, session_id: str) -> str:
    return f"{user_id}:{session_id}"
```

* **`MemorySaver`** (alias of `InMemorySaver`) keeps checkpoints in a Python dict inside the process. After every
  super-step it stores the full state snapshot for the `thread_id` (plus metadata: step, source, writes, parent
  checkpoint id).
* `config = {"configurable": {"thread_id": ...}}` selects the thread. Each invocation **resumes** from the latest
  checkpoint of that thread and merges the new input through the reducers.
* **User-namespaced thread ids**: the Java `session_id` alone would be unique, but prefixing with `user_id` ensures
  a forged/guessed session id from another user can never load someone else's memory
  (`ensure_user_scope` already ties `user_id` to the caller).
* `get_state(config)` returns a `StateSnapshot` (`values`, `next`, `config`, `metadata`, `created_at`, `tasks`).
  `get_state_history(config)` lists past checkpoints (time travel/debugging).

What is in a HealthAI checkpoint? All `AgentState` keys: the accumulated `messages`, plus the last turn's `reply`,
`sources`, `data` etc. **This is PHI** — treat the checkpointer store as a PHI datastore.

---

## 9. `HealthAgentGraph.invoke` step by step

```python
def invoke(self, *, user_id, session_id, message, history=None, context=None) -> AgentState:
    config = {"configurable": {"thread_id": self.thread_id(user_id, session_id)}}
    existing = self.graph.get_state(config).values.get("messages") if self.checkpointer else None
    messages: list[BaseMessage] = [] if existing else history_to_messages(history)
    messages.append(HumanMessage(content=message))
    initial: AgentState = {
        "messages": messages, "user_id": user_id, "session_id": session_id, "input": message,
        "context": context or {}, "intent": "", "agent": "", "route_method": "",
        "is_emergency": False, "red_flags": [], "reply": "", "sources": [], "data": {}, "disclaimer": "",
    }
    return self.graph.invoke(initial, config=config)
```

1. Build the thread config.
2. Ask the checkpointer whether this thread already has messages.
3. **First turn for this thread** (or after a restart wiped memory): seed with the `history` Java sent
   (Java sends the last 20 persisted messages). **Subsequent turns**: ignore `history` — the checkpoint already
   has it; re-adding would duplicate messages.
4. Append the new `HumanMessage`.
5. Reset all per-turn scalar keys (see §4 reducers).
6. `graph.invoke` runs guard → (router → agent) → finalize and returns the **final state values** dict.

`chat` route (`app/api/routes/chat.py`) maps the final state to the contract:

```python
return ChatResponse(reply=state["reply"], agent=state.get("agent", ""), intent=state.get("intent", ""),
                    sources=state.get("sources", []), disclaimer=state.get("disclaimer", ""))
```

`tests/test_graph.py::test_memory_is_kept_per_session` asserts: 2 seeded history messages + 2 turns × (human + ai)
= 6 messages; a different session starts with 2.

---

## 10. `run_agent` — direct agent invocation

Used by `POST /ai/v1/agents/{agent}/invoke` (`app/api/routes/agents.py`, `AgentKey.node_name` → `symptom_agent`...).

```python
def run_agent(self, agent_name, *, user_id, message, context=None) -> tuple[str, AgentResult]:
    check = detect_emergency(message)
    if check.is_emergency:
        result = AgentResult(reply=emergency_reply(check), data={"emergency": True, "red_flags": check.red_flags})
    else:
        result = self.agents[agent_name].run(message=message, user_id=user_id, history=[], context=context or {})
    result.reply = append_disclaimer(result.reply)
    return agent_name, result
```

* **Bypasses the compiled graph** (no routing, no checkpointer, no memory) but **re-implements the two safety
  invariants**: emergency guard first and disclaimer last.
* Stateless — `history=[]`.
* The route merges `result.sources` into `data["sources"]`.

Design note: an alternative would be a second compiled graph `START → guard → <agent> → finalize` to avoid
duplicating the invariants; the current approach is simpler and covered by
`test_run_agent_directly_applies_guard_and_disclaimer`.

---

## 11. Sequence diagram of a chat turn

```mermaid
sequenceDiagram
    autonumber
    participant UI as React
    participant J as ChatServiceImpl (Java)
    participant DB as PostgreSQL
    participant C as AiServiceClient
    participant API as FastAPI /ai/v1/chat
    participant HG as HealthAgentGraph.invoke
    participant CP as MemorySaver (thread "user:session")
    participant GD as guard node
    participant RT as router node
    participant AG as agent node (e.g. medication_agent)
    participant FN as finalize node
    participant LLM as Claude (Bedrock)

    UI->>J: POST /chat/sessions/{sid}/messages {content}
    J->>DB: tx1: load session (owner check), last 20 msgs, save USER msg
    J->>C: chat(userId, sid, text, history[≤20])
    C->>API: JSON {user_id, session_id, message, history}
    API->>API: require_auth, ensure_user_scope
    API->>HG: invoke(...)
    HG->>CP: get_state(thread)
    CP-->>HG: existing messages? (seed history only if none)
    HG->>GD: initial state (per-turn keys reset)
    GD->>GD: detect_emergency(input)
    alt emergency
        GD-->>FN: is_emergency=True, agent=safety_guard, reply=urgent message
    else normal
        GD->>RT: is_emergency=False
        RT->>LLM: ROUTER_PROMPT (structured output)
        LLM-->>RT: {intent, confidence, reasoning}
        RT->>AG: intent, agent, route_method
        AG->>AG: tools → FACTS (+ retrieval for report_agent)
        AG->>LLM: agent prompt + history[-6:] + FACTS
        LLM-->>AG: reply text
        AG->>FN: reply, data, sources
    end
    FN->>FN: append_disclaimer; messages += AIMessage(name=agent)
    FN-->>CP: checkpoint saved after each super-step
    HG-->>API: final state
    API-->>C: {reply, agent, intent, sources, disclaimer}
    C-->>J: AiChatResponse (or fallback on error/timeout)
    J->>DB: tx2: save ASSISTANT msg (agent, sources jsonb)
    J-->>UI: ChatMessageDto
```

---

## 12. Memory semantics: Java history vs LangGraph checkpoints

There are **two memories**:

| | Java (Postgres `chat_messages`) | Python (LangGraph checkpointer) |
|---|---|---|
| Durability | Durable, source of truth, shown in UI | In-process (`MemorySaver`), lost on restart |
| Scope | Per session, owner-checked | Per `thread_id = user:session` |
| Sent | Last 20 messages on every call | Used if thread exists and is in sync |
| Size | Unbounded (DB) | Unbounded in RAM (grows per active thread) |

Behaviour that results from `invoke()`:

* Normal operation: Python's checkpoint is used; Java's `history` only serves as a consistency check.
* After a pod restart, or when a turn lands on another uvicorn worker / replica that has no checkpoint for the
  thread: Python reseeds from Java's `history` → conversation continues seamlessly (self-healing).
* When the process has a checkpoint but it is **stale** (another worker/replica served later turns), the last
  message in Java's `history` differs from the checkpoint's last message. `invoke()` then sends
  `RemoveMessage(id=REMOVE_ALL_MESSAGES)` followed by the history, which makes the `add_messages` reducer replace
  the thread with Java's version (Java is the source of truth). Covered by
  `test_stale_checkpoint_is_replaced_by_java_history` and `test_in_sync_history_does_not_reset_checkpoint`.
  Together these make multiple workers and replicas work without sticky sessions.
* Agents only look at the last `max_history=6` messages, so prompt size is bounded even if the checkpoint grows.

Known gaps (good interview discussion points):

* Deleting a chat session in Java does **not** delete the Python thread (no endpoint) — memory lingers until
  restart. With a persistent checkpointer you'd add a delete endpoint or TTL.
* `MemorySaver` grows without bound for long-lived pods. Options: TTL/eviction, trimming messages in `finalize`
  (`RemoveMessage`), or a persistent store with retention.
* Two concurrent requests on the same thread can race (both read the same checkpoint). Java calls are
  sequential per user action, but a double-click could interleave; serialise per thread if needed.

---

## 13. Interrupts & human-in-the-loop

Not used in the current graph, but the checkpointer makes them possible. Natural use case: **appointment
booking confirmation** (today the appointment agent only *suggests* slots and the user books in the UI).

### Static interrupt

```python
graph = builder.compile(checkpointer=saver, interrupt_before=["book_appointment"])
state = graph.invoke(inputs, config)          # pauses before the node; state.next == ("book_appointment",)
# UI asks user "Book Dr. X at 10:30?"; on approval:
graph.invoke(None, config)                    # resumes from the checkpoint
```

### Dynamic interrupt (`interrupt()` + `Command`)

```python
from langgraph.types import interrupt, Command

def confirm_booking(state):
    slot = state["data"]["suggested_slots"]["slots"][0]
    answer = interrupt({"question": f"Book {slot['start_time']}?", "slot": slot})  # pauses, returns payload to caller
    return {"data": {**state["data"], "confirmed": answer == "yes"}}

graph.invoke(Command(resume="yes"), config)   # resume with the user's answer
```

Requirements: a checkpointer (state must survive between HTTP requests), a stable `thread_id`, and — in a
multi-replica deployment — a **shared** checkpointer, because the resume request may hit another pod. Booking
itself should still be executed by the Java API (`POST /api/v1/appointments`), which owns availability and
authorisation.

Other HITL uses: clinician review of HIGH-risk report analyses before showing them; approval before sending
medication reminders.

---

## 14. Streaming

The API returns one JSON body today. LangGraph offers:

* `graph.stream(inputs, config, stream_mode="updates")` — per-node updates (e.g. show "Routing… → medication
  agent").
* `stream_mode="values"` — full state after each step.
* `stream_mode="messages"` — LLM token chunks from inside nodes (LCEL chains propagate callbacks).
* `astream_events` — fine-grained events.

To expose it: FastAPI `StreamingResponse` (SSE) → Java `SseEmitter`/WebFlux → React `EventSource`. Persisting
the final message in Java must happen when the stream completes.

---

## 15. Scaling the checkpointer (Postgres / Redis)

The Dockerfile runs `UVICORN_WORKERS=2` and prod runs 2 `backend-ai` replicas, each with its own in-memory
`MemorySaver`. That already works: Java sends the history on every request, so a process without a checkpoint
for the thread seeds one and a process with a stale checkpoint resyncs from it (§12), and the FAISS store is
multi-process safe (doc 03 §15). A shared checkpointer is an **optimization** — durable memory across restarts,
no reseeding, and full history beyond Java's 20-message window — and a prerequisite for
interrupts/HITL across pods.

### Options

| Option | Package | Pros | Cons |
|---|---|---|---|
| `MemorySaver` (current) | built-in | Zero setup, fast; continuity via Java-sent history | Per-process, lost on restart, unbounded |
| Sticky sessions | ingress/session affinity on `X-User-Id` | No code change | Uneven load; still lost on restart (Java history reseeds) |
| **PostgresSaver** | `langgraph-checkpoint-postgres` | Durable, transactional, reuse existing RDS, SQL retention jobs | Write per super-step adds latency (~ms); schema migration (`setup()`) |
| **RedisSaver** | `langgraph-checkpoint-redis` | Very fast, TTL support | Needs Redis (ElastiCache), persistence/encryption config |
| SQLite | `langgraph-checkpoint-sqlite` | Single-node durability | Not multi-pod |

### Wiring Postgres (example — not in the repo)

```python
# app/services/container.py (sketch)
from psycopg_pool import ConnectionPool
from langgraph.checkpoint.postgres import PostgresSaver

pool = ConnectionPool(conninfo=settings.checkpoint_db_url, max_size=10,
                      kwargs={"autocommit": True, "prepare_threshold": 0})
saver = PostgresSaver(pool)
saver.setup()                                    # creates checkpoint tables once
agent_graph = HealthAgentGraph(llm, retriever, checkpointer=saver)
```

`HealthAgentGraph.__init__` already accepts `checkpointer`, so only the container changes.

Operational notes:

* Use a **separate schema/database** (`langgraph`) from the Flyway-managed `healthai` schema, or a dedicated user,
  so Java migrations and LangGraph tables don't collide.
* Encrypt at rest (RDS KMS), restrict access to the AI service role, define retention (e.g. delete threads idle
  > 30 days; delete when Java deletes the session).
* Async FastAPI handlers would pair with `AsyncPostgresSaver` / `AsyncRedisSaver` and `graph.ainvoke`.
* With Redis, set a TTL per thread to bound memory.
* The FAISS side already tolerates several replicas on one node (file lock + reload, doc 03 §15); spreading
  replicas across nodes additionally needs an RWX volume (EFS) or a shared vector store.

```mermaid
flowchart LR
    J[backend-java] --> LB[K8s Service backend-ai]
    LB --> P1[pod 1<br/>HealthAgentGraph]
    LB --> P2[pod 2<br/>HealthAgentGraph]
    P1 & P2 --> PG[(PostgresSaver<br/>checkpoints by thread_id)]
    P1 & P2 --> VDB[(shared vector store<br/>or S3-hydrated FAISS)]
```

---

## 16. Testing the graph

`backend-ai/tests/test_graph.py` (runs fully offline with `MockChatModel`):

| Test | Verifies |
|---|---|
| `test_graph_routes_to_expected_agent` (parametrised ×5) | Routing per intent, non-empty reply, disclaimer present, `disclaimer` field set |
| `test_agent_specific_data` | Medication `has_major` for aspirin+warfarin; report sources point to the ingested doc; BMI 27.8 for 85 kg/175 cm |
| `test_emergency_guard_short_circuits` | Chest pain / can't breathe / self-harm → `safety_guard`, intent `emergency`, urgent text or 988 |
| `test_emergency_flag_resets_on_next_turn` | Scalar keys reset between turns in the same thread |
| `test_memory_is_kept_per_session` | History seeded once; 6 messages after 2 turns; separate sessions isolated |
| `test_run_agent_directly_applies_guard_and_disclaimer` | Direct invocation keeps the safety invariants |

Also `tests/test_router.py` (keyword classifier & JSON parsing) and `tests/test_chat_api.py` (HTTP level).

Run: `cd backend-ai; python -m pytest tests/test_graph.py -q`.

---

## 17. Security

* **User isolation**: `thread_id = user_id:session_id`; `user_id` comes from the authenticated principal
  (`ensure_user_scope` on the route), never from the model; retrieval tools receive `user_id` from state.
* **Safety invariants by construction**: guard is the only edge from `START`; `finalize` is the only edge to
  `END` — every path is screened and disclaimed. Add a test whenever you add a node.
* **Prompt injection cannot change routing targets** beyond the five enum values, and cannot skip the guard
  (which runs before the router) or the disclaimer.
* **PHI in checkpoints**: memory contains full conversations; persistent checkpointers must be encrypted,
  access-controlled and have retention/deletion aligned with Java.
* **Logging**: nodes log intents, methods, red-flag labels — not message content.

---

## 18. Deployment notes

* The graph is compiled once per process at startup (`ServiceContainer.build`) — compilation is cheap but not free;
  never compile per request.
* Uvicorn runs the sync `chat` endpoint in a thread pool; `MemorySaver` is thread-safe for distinct threads.
* `deploy/k8s/base/backend-ai.yaml`: `replicas: 1` in base (prod overlay: 2, HPA up to 4), RWO FAISS PVC with pod
  affinity so all replicas share one node's volume. Multiple workers/replicas are supported: the vector store
  locks and reloads across processes, and chat continuity comes from the history Java sends. A shared checkpointer
  is an optimization; spreading across nodes needs EFS (RWX) or a shared vector store.
* Java `AI_READ_TIMEOUT` (60s) bounds a whole graph run; with two LLM calls each ~2–8s, typical turns finish in
  well under that.
* Recursion limit (default 25 steps) is irrelevant for this acyclic 4-step graph but matters if you add loops.

---

## 19. Study notes

* `StateGraph(AgentState)` → `add_node` → `add_edge` / `add_conditional_edges` → `compile(checkpointer=...)`.
* State = `TypedDict(total=False)`; `messages` uses `add_messages` (append), others overwrite.
* With a checkpointer, overwrite-keys leak across turns → reset them in each invocation input.
* Nodes return **partial updates**; the agent node is an adapter around `BaseAgent.run`.
* Conditional edge = routing function + path map.
* Graph: `START → guard → (finalize | router → {5 agents} → finalize) → END`.
* Checkpointer `MemorySaver`; `thread_id = "<user_id>:<session_id>"`; `get_state` used to decide whether to seed
  history from Java.
* `run_agent` bypasses the graph but re-applies guard + disclaimer.
* Interrupts need a checkpointer; resume with `invoke(None)` or `Command(resume=...)`.
* Scale: PostgresSaver/RedisSaver via the `checkpointer` constructor parameter.

---

## 20. Interview questions & answers

**Q1. Why is the safety guard a graph node rather than part of the router?**
A. Separation of concerns and guarantees: it's deterministic, runs before any LLM call (no latency, no model
failure modes), and its conditional edge can short-circuit to `finalize`. Making it the only successor of
`START` guarantees every message is screened.

**Q2. What does `add_messages` do and why only on `messages`?**
A. It's a reducer that appends (and de-duplicates by id) instead of overwriting, so conversation history
accumulates across turns in the checkpoint. Other keys are per-turn outputs and should be overwritten.

**Q3. What bug would appear if `invoke` didn't reset the per-turn keys?**
A. With a checkpointer, every overwrite-key survives into the next turn unless some node writes it again. The guard
always rewrites `is_emergency`, but the emergency path never writes `sources` or `route_method`, and a normal path
never writes `red_flags` beyond the guard — so stale citations, data or flags from the previous turn could be
returned. Resetting all per-turn keys in the input makes each turn's output depend only on that turn.
`test_emergency_flag_resets_on_next_turn` covers the emergency → normal transition.

**Q4. Why prefix `thread_id` with `user_id`?**
A. Namespacing: even if a session id is guessed or reused, a different user can't load that memory; it also
makes per-user deletion/retention queries easy.

**Q5. How does the service survive a restart without losing conversation context?**
A. Java persists all messages and sends the last 20 as `history`; if the checkpointer has no messages for the
thread, `invoke` seeds them. Afterwards LangGraph memory takes over.

**Q6. What changes to run 3 replicas?**
A. On one node, nothing: prod already runs 2 replicas × 2 uvicorn workers — the FAISS store serialises writes
with a per-user `flock` and reloads on change, and each process reseeds chat memory from Java's `history`. To
spread across nodes, replace the RWO EBS volume (EFS/RWX, S3 hydration, or a shared vector DB) and drop the
pod-affinity rule; add a shared checkpointer (PostgresSaver/RedisSaver via the constructor) for durable memory
and cross-pod interrupts.

**Q7. How would you add human approval before booking an appointment?**
A. Add a `book_appointment` node after `appointment_agent`, compile with `interrupt_before=["book_appointment"]`
(or call `interrupt()` inside it), return the pending proposal to the UI, and resume with
`Command(resume=user_choice)` on the same `thread_id`. The node would call the Java booking API with the user's
token/identity.

**Q8. Conditional edges vs `Command(goto=...)`?**
A. Conditional edges declare routing statically (good for visualisation/validation); `Command` lets a node return
both an update and the next node dynamically. HealthAI uses conditional edges with the decision stored in state.

**Q9. How many LLM calls per turn and how to reduce them?**
A. Two (router + agent), zero on emergencies. Reduce by using the keyword router when confidence is high, a smaller
model for routing, or a single call where the agent prompt also classifies (less modular).

**Q10. How do you visualise and debug the graph?**
A. `graph.get_graph().draw_mermaid()` for structure; `get_state`/`get_state_history` for checkpoints; LangSmith or
callbacks for node-level traces; structured logs with `request_id`, intent and method.

**Q11. Is this a multi-agent system or a router?**
A. It's a supervisor (router) pattern with single-hop delegation: one supervisor picks one specialist; specialists
don't talk to each other. Multi-hop (supervisor loops until done) or hierarchical teams are possible extensions.

**Q12. Why is `run_agent` implemented outside the graph?**
A. Direct invocation needs no routing or memory; running the specialist directly is simpler. The trade-off is
duplicating the guard/disclaimer invariants, mitigated by a test.

---

## 21. Practical exercises

1. **Draw it.** Print `draw_mermaid()` for the compiled graph and compare with §3.
2. **Inspect checkpoints.** Invoke twice on the same thread; print `graph.get_state(config).values["messages"]`
   and iterate `graph.graph.get_state_history(config)`; identify one checkpoint per super-step.
3. **Message trimming.** Modify `_finalize_node` (in a branch) to keep only the last 20 messages using
   `RemoveMessage`; write a test proving the checkpoint never exceeds 20.
4. **Postgres checkpointer.** Run Postgres via docker-compose, wire `PostgresSaver` through the constructor, restart
   the service between two turns and verify memory persists.
5. **Streaming endpoint.** Add `POST /ai/v1/chat/stream` that yields `graph.stream(..., stream_mode="updates")`
   as SSE; show node names in the console.
6. **Interrupt.** Add a `confirm_booking` node using `interrupt()` after `appointment_agent` for messages
   containing "book"; resume with `Command(resume="yes")` in a test.
7. **Reflection loop.** Add a `safety_review` node after agents that checks the reply for dosing instructions
   (regex) and loops back to the agent once with a corrective instruction; enforce a max of one retry via a state
   counter.
8. **Delete thread.** Add `DELETE /ai/v1/chat/sessions/{session_id}?user_id=` that removes the thread from the
   checkpointer, and call it from Java `ChatServiceImpl.deleteSession`.
