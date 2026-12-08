"""LangGraph workflow for the HealthAI assistant.

::

    START -> guard --(emergency)--> finalize -> END
               |
               +--> router --(intent)--> symptom_agent | report_agent | medication_agent
                                         | appointment_agent | health_coach_agent --> finalize

* ``guard``    - regex emergency screen, runs before any LLM call.
* ``router``   - supervisor that classifies intent (LLM structured output + keyword fallback).
* agents       - specialist nodes (tools + LLM).
* ``finalize`` - appends the medical disclaimer and records the AI message.

The graph is compiled with a ``MemorySaver`` checkpointer; ``thread_id`` is
``<user_id>:<session_id>`` so each chat session keeps its own memory.
"""

from __future__ import annotations

from typing import Any

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import AIMessage, BaseMessage, HumanMessage, RemoveMessage, SystemMessage
from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.checkpoint.memory import MemorySaver
from langgraph.graph import END, START, StateGraph
from langgraph.graph.message import REMOVE_ALL_MESSAGES

from app.agents.appointment_agent import AppointmentAgent
from app.agents.base import AgentResult, BaseAgent
from app.agents.health_coach_agent import HealthCoachAgent
from app.agents.medication_agent import MedicationAgent
from app.agents.report_agent import ReportAgent
from app.agents.router import IntentRouter
from app.agents.safety import MEDICAL_DISCLAIMER, append_disclaimer, detect_emergency, emergency_reply
from app.agents.state import AGENT_NAMES, AgentState
from app.agents.symptom_agent import SymptomAgent
from app.core.logging import get_logger
from app.rag.retriever import Retriever

logger = get_logger(__name__)

SAFETY_AGENT = "safety_guard"


def build_agents(llm: BaseChatModel, retriever: Retriever | None) -> dict[str, BaseAgent]:
    """Instantiate the five specialist agents keyed by node name."""
    agents: list[BaseAgent] = [
        SymptomAgent(llm, retriever),
        ReportAgent(llm, retriever),
        MedicationAgent(llm, retriever),
        AppointmentAgent(llm, retriever),
        HealthCoachAgent(llm, retriever),
    ]
    return {agent.name: agent for agent in agents}


def history_to_messages(history: list[dict[str, str]] | None) -> list[BaseMessage]:
    """Convert contract ``history`` items (``{role, content}``) to LangChain messages."""
    messages: list[BaseMessage] = []
    for item in history or []:
        role = str(item.get("role", "user")).lower()
        content = str(item.get("content", ""))
        if not content:
            continue
        if role in {"assistant", "ai"}:
            messages.append(AIMessage(content=content))
        elif role == "system":
            messages.append(SystemMessage(content=content))
        else:
            messages.append(HumanMessage(content=content))
    return messages


class HealthAgentGraph:
    """Builds, compiles and runs the multi-agent LangGraph."""

    def __init__(
        self,
        llm: BaseChatModel,
        retriever: Retriever | None = None,
        checkpointer: BaseCheckpointSaver | None = None,
    ) -> None:
        self.llm = llm
        self.agents = build_agents(llm, retriever)
        self.router = IntentRouter(llm)
        self.checkpointer = checkpointer or MemorySaver()
        self.graph = self._build().compile(checkpointer=self.checkpointer)

    # ------------------------------------------------------------------ nodes
    def _guard_node(self, state: AgentState) -> dict[str, Any]:
        """Short-circuit to an urgent-care message when red flags are present."""
        check = detect_emergency(state.get("input", ""))
        if not check.is_emergency:
            return {"is_emergency": False, "red_flags": []}
        logger.warning("Emergency red flags detected", extra={"red_flags": check.red_flags})
        return {
            "is_emergency": True,
            "red_flags": check.red_flags,
            "intent": "emergency",
            "agent": SAFETY_AGENT,
            "reply": emergency_reply(check),
            "data": {"emergency": True, "red_flags": check.red_flags},
        }

    def _router_node(self, state: AgentState) -> dict[str, Any]:
        """Classify intent and choose the specialist agent."""
        decision = self.router.route(state.get("input", ""))
        logger.info(
            "Routed message",
            extra={"intent": decision.intent, "method": decision.method, "confidence": decision.confidence},
        )
        return {"intent": decision.intent, "agent": decision.agent, "route_method": decision.method}

    def _make_agent_node(self, agent: BaseAgent):
        """Wrap a specialist agent as a graph node."""

        def node(state: AgentState) -> dict[str, Any]:
            history = list(state.get("messages", []))[:-1]  # exclude the current human turn
            result = agent.run(
                message=state.get("input", ""),
                user_id=state.get("user_id", ""),
                history=history,
                context=state.get("context") or {},
            )
            return {"reply": result.reply, "data": result.data, "sources": result.sources}

        node.__name__ = f"{agent.name}_node"
        return node

    @staticmethod
    def _finalize_node(state: AgentState) -> dict[str, Any]:
        """Append the disclaimer and store the assistant reply in the conversation memory."""
        reply = append_disclaimer(state.get("reply", ""))
        return {
            "reply": reply,
            "disclaimer": MEDICAL_DISCLAIMER,
            "messages": [AIMessage(content=reply, name=state.get("agent") or "assistant")],
        }

    # ------------------------------------------------------------------ graph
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

    # ------------------------------------------------------------------ API
    @staticmethod
    def thread_id(user_id: str, session_id: str) -> str:
        """Checkpointer thread key (user-namespaced so sessions never leak across users)."""
        return f"{user_id}:{session_id}"

    def invoke(
        self,
        *,
        user_id: str,
        session_id: str,
        message: str,
        history: list[dict[str, str]] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentState:
        """Run one chat turn through the graph and return the final state."""
        config = {"configurable": {"thread_id": self.thread_id(user_id, session_id)}}
        existing = self.graph.get_state(config).values.get("messages") if self.checkpointer else None
        seeded = history_to_messages(history)
        messages: list[BaseMessage] = []
        if not existing:
            messages = seeded
        elif seeded and str(existing[-1].content).strip() != str(seeded[-1].content).strip():
            # This process's checkpoint is behind (another worker/replica served later turns).
            # Java's persisted history is the source of truth, so replace the stale thread.
            messages = [RemoveMessage(id=REMOVE_ALL_MESSAGES), *seeded]
        messages.append(HumanMessage(content=message))
        initial: AgentState = {
            "messages": messages,
            "user_id": user_id,
            "session_id": session_id,
            "input": message,
            "context": context or {},
            "intent": "",
            "agent": "",
            "route_method": "",
            "is_emergency": False,
            "red_flags": [],
            "reply": "",
            "sources": [],
            "data": {},
            "disclaimer": "",
        }
        return self.graph.invoke(initial, config=config)

    def run_agent(
        self, agent_name: str, *, user_id: str, message: str, context: dict[str, Any] | None = None
    ) -> tuple[str, AgentResult]:
        """Invoke one specialist directly (still behind the safety guard).

        Returns ``(agent_name_used, result)`` with the disclaimer appended.
        """
        check = detect_emergency(message)
        if check.is_emergency:
            result = AgentResult(
                reply=emergency_reply(check), data={"emergency": True, "red_flags": check.red_flags}
            )
        else:
            result = self.agents[agent_name].run(message=message, user_id=user_id, history=[], context=context or {})
        result.reply = append_disclaimer(result.reply)
        return agent_name, result
