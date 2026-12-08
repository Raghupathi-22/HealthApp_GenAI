"""Medication agent: identifies medications and checks for known interactions."""

from __future__ import annotations

import re
from typing import Any

from langchain_core.messages import BaseMessage

from app.agents.base import AgentResult, BaseAgent
from app.agents.prompts import MEDICATION_AGENT_PROMPT
from app.agents.tools import check_drug_interactions, extract_medications

MISSED_DOSE_TIP = (
    "Missed dose (general rule): take it when you remember unless it is almost time for the next dose; "
    "never take a double dose. Check your leaflet or ask your pharmacist."
)


def _context_medications(context: dict[str, Any]) -> list[str]:
    """Read medication names from ``context['medications']`` (strings or ``{name: ...}`` dicts)."""
    names = []
    for item in context.get("medications", []) or []:
        if isinstance(item, str):
            names.append(item)
        elif isinstance(item, dict) and item.get("name"):
            names.append(str(item["name"]))
    return names


class MedicationAgent(BaseAgent):
    """Explains medication questions and flags drug-drug interactions."""

    name = "medication_agent"
    system_prompt = MEDICATION_AGENT_PROMPT

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Extract medications from the message/context and check interactions."""
        context = context or {}
        medications = extract_medications(message)
        for name in _context_medications(context):
            if name.lower() not in medications:
                medications.append(name.lower())
        result = check_drug_interactions.invoke({"medications": medications})

        facts: list[str] = []
        if result["medications"]:
            facts.append(f"Medications identified: {', '.join(result['medications'])}")
        else:
            facts.append("No specific medication names were identified in your message.")
        for item in result["interactions"]:
            first, second = item["drugs"]
            facts.append(f"{item['severity']} interaction between {first} and {second}: {item['description']}")
        if len(result["medications"]) >= 2 and not result["interactions"]:
            facts.append("No interactions found in our (non-exhaustive) reference table for these medications.")
        if re.search(r"\b(missed|forgot|skip(ped)?)\b", message, re.IGNORECASE):
            facts.append(MISSED_DOSE_TIP)
        reply = self.compose(message, facts, history)
        return AgentResult(reply=reply, data=result)
