"""Shared LangGraph state passed between nodes of the agent graph."""

from __future__ import annotations

from typing import Annotated, Any, Literal, TypedDict

from langchain_core.messages import BaseMessage
from langgraph.graph.message import add_messages

AgentName = Literal[
    "symptom_agent",
    "report_agent",
    "medication_agent",
    "appointment_agent",
    "health_coach_agent",
]

AGENT_NAMES: tuple[str, ...] = (
    "symptom_agent",
    "report_agent",
    "medication_agent",
    "appointment_agent",
    "health_coach_agent",
)

Intent = Literal["symptom", "report", "medication", "appointment", "health_coach"]


def intent_to_agent(intent: str) -> str:
    """Map a short intent (``symptom``) to its graph node name (``symptom_agent``)."""
    return f"{intent}_agent"


class AgentState(TypedDict, total=False):
    """State of one conversation turn.

    ``messages`` uses the ``add_messages`` reducer, so with a checkpointer it
    accumulates the whole conversation per ``thread_id`` (session). All other keys
    are overwritten each turn (the caller resets them in the input).
    """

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
