"""Common base class for the specialist agents.

Each agent follows the same recipe:
1. run deterministic tools (triage, interactions, retrieval...) to gather FACTS;
2. ask the LLM, via an LCEL chain ``prompt | llm | StrOutputParser``, to turn the
   facts into a friendly answer, using the agent's system prompt and recent history.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import BaseMessage
from langchain_core.output_parsers import StrOutputParser
from langchain_core.prompts import ChatPromptTemplate, MessagesPlaceholder

from app.core.logging import get_logger
from app.rag.retriever import Retriever

logger = get_logger(__name__)


@dataclass
class AgentResult:
    """Output of an agent run."""

    reply: str
    data: dict[str, Any] = field(default_factory=dict)
    sources: list[dict[str, Any]] = field(default_factory=list)


class BaseAgent:
    """Shared plumbing: prompt construction, LLM call and graceful degradation."""

    name: str = "base_agent"
    system_prompt: str = ""

    def __init__(self, llm: BaseChatModel, retriever: Retriever | None = None, max_history: int = 6) -> None:
        self.llm = llm
        self.retriever = retriever
        self.max_history = max_history
        prompt = ChatPromptTemplate.from_messages(
            [("system", "{system_prompt}"), MessagesPlaceholder("history"), ("human", "{input}")]
        )
        self.chain = prompt | llm | StrOutputParser()

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Handle one user message. Subclasses implement the tool logic."""
        raise NotImplementedError

    @staticmethod
    def build_input(message: str, facts: list[str], document_context: str = "") -> str:
        """Assemble the human turn with ``USER MESSAGE`` / ``FACTS`` / ``DOCUMENT CONTEXT`` sections."""
        parts = [f"USER MESSAGE:\n{message}"]
        if facts:
            parts.append("FACTS:\n" + "\n".join(f"- {f}" for f in facts))
        if document_context:
            parts.append(f"DOCUMENT CONTEXT:\n{document_context}")
        return "\n\n".join(parts)

    def compose(
        self,
        message: str,
        facts: list[str],
        history: list[BaseMessage] | None = None,
        document_context: str = "",
    ) -> str:
        """Generate the final answer; falls back to the raw facts if the LLM fails."""
        try:
            reply = self.chain.invoke(
                {
                    "system_prompt": self.system_prompt,
                    "history": (history or [])[-self.max_history :],
                    "input": self.build_input(message, facts, document_context),
                }
            )
            if reply and reply.strip():
                return reply.strip()
        except Exception:  # noqa: BLE001 - degrade gracefully instead of failing the chat
            logger.exception("Agent LLM call failed", extra={"agent": self.name})
        return "Here is what I can tell you:\n" + "\n".join(f"- {f}" for f in facts)
