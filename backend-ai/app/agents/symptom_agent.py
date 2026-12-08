"""Symptom agent: rule-based triage + specialty suggestion, explained by the LLM."""

from __future__ import annotations

from typing import Any

from langchain_core.messages import BaseMessage

from app.agents.base import AgentResult, BaseAgent
from app.agents.prompts import SYMPTOM_AGENT_PROMPT
from app.agents.tools import suggest_specialty, triage_symptoms


class SymptomAgent(BaseAgent):
    """Assesses described symptoms (non-diagnostic) and recommends urgency and specialist."""

    name = "symptom_agent"
    system_prompt = SYMPTOM_AGENT_PROMPT

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Triage the symptoms in ``message`` and compose guidance."""
        triage = triage_symptoms.invoke({"symptoms": message})
        specialty = suggest_specialty.invoke({"symptoms": message})
        facts = [f"Triage level: {triage['urgency']} - {triage['advice']}"]
        if triage["matched_symptoms"]:
            facts.append(f"Symptoms recognised: {', '.join(triage['matched_symptoms'])}")
        if triage["red_flags"]:
            facts.append(f"Warning signs: {', '.join(triage['red_flags'])}")
        facts.append(f"Suggested specialist: {specialty['specialty']} ({specialty['reason']})")
        reply = self.compose(message, facts, history)
        return AgentResult(reply=reply, data={"triage": triage, "specialty": specialty})
