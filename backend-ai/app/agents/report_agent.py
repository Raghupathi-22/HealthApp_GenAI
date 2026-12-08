"""Report agent: answers questions about the user's own uploaded reports via RAG."""

from __future__ import annotations

from typing import Any

from langchain_core.messages import BaseMessage

from app.agents.base import AgentResult, BaseAgent
from app.agents.prompts import REPORT_AGENT_PROMPT
from app.agents.tools import make_retrieve_medical_context_tool
from app.services.report_analyzer import heuristic_analysis


class ReportAgent(BaseAgent):
    """Retrieves relevant report excerpts (user-scoped) and explains them with citations."""

    name = "report_agent"
    system_prompt = REPORT_AGENT_PROMPT

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Retrieve context for ``message`` from ``user_id``'s documents and explain it."""
        context = context or {}
        if self.retriever is None:
            return AgentResult(reply="Document search is not available right now.", data={"sources_found": 0})
        retrieve = make_retrieve_medical_context_tool(self.retriever)
        result = retrieve.invoke(
            {
                "query": message,
                "user_id": user_id,
                "top_k": int(context.get("top_k", self.retriever.top_k)),
                "document_id": context.get("document_id"),
            }
        )
        sources = result["sources"]
        if not sources:
            facts = [
                "No matching content was found in your uploaded reports.",
                "Upload a lab or imaging report (PDF or text) from the Reports page to get explanations.",
            ]
            return AgentResult(reply=self.compose(message, facts, history), data={"sources_found": 0})

        analysis = heuristic_analysis(result["context"])
        facts = [f"Found {len(sources)} relevant excerpt(s) in your documents."]
        for value in analysis.abnormal_values[:6]:
            facts.append(
                f"{value.name}: {value.value} (reference {value.reference_range}) - "
                f"outside range, severity {value.severity}"
            )
        reply = self.compose(message, facts, history, document_context=result["context"])
        data = {
            "sources_found": len(sources),
            "abnormal_values": [v.model_dump() for v in analysis.abnormal_values],
        }
        return AgentResult(reply=reply, data=data, sources=sources)
