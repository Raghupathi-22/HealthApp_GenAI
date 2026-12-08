"""Appointment agent: picks a specialty and proposes slots; booking happens in the Java API."""

from __future__ import annotations

import re
from typing import Any

from langchain_core.messages import BaseMessage

from app.agents.base import AgentResult, BaseAgent
from app.agents.prompts import APPOINTMENT_AGENT_PROMPT
from app.agents.tools import find_appointment_slots, suggest_specialty

_DATE_RE = re.compile(r"\b(\d{4}-\d{2}-\d{2})\b")


def detect_action(message: str) -> str:
    """Classify the appointment request as ``book``, ``reschedule`` or ``cancel``."""
    text = message.lower()
    if "reschedul" in text or "move my appointment" in text or "change my appointment" in text:
        return "reschedule"
    if "cancel" in text:
        return "cancel"
    return "book"


class AppointmentAgent(BaseAgent):
    """Helps users find the right doctor/specialty and a suitable time."""

    name = "appointment_agent"
    system_prompt = APPOINTMENT_AGENT_PROMPT

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Suggest a specialty and candidate slots, or explain how to change a booking."""
        context = context or {}
        action = detect_action(message)
        specialty = context.get("specialty") or suggest_specialty.invoke(
            {"symptoms": f"{message} {context.get('reason', '')}"}
        )["specialty"]
        date_match = _DATE_RE.search(message)
        preferred = context.get("preferred_date") or (date_match.group(1) if date_match else None)
        slots = find_appointment_slots.invoke({"specialty": specialty, "preferred_date": preferred})

        facts = [f"Requested action: {action}", f"Recommended specialty: {specialty}"]
        if action == "book":
            times = ", ".join(s["start_time"][11:16] for s in slots["slots"])
            facts.append(f"Suggested times on {slots['date']}: {times} (subject to doctor availability)")
            facts.append("Open Appointments > Book, choose a doctor and confirm a slot.")
        elif action == "reschedule":
            facts.append("Open Appointments, select the visit and choose 'Reschedule' to pick a new time.")
        else:
            facts.append("Open Appointments, select the visit and choose 'Cancel'. Please cancel at least 24h ahead.")
        reply = self.compose(message, facts, history)
        return AgentResult(
            reply=reply, data={"action": action, "specialty": specialty, "suggested_slots": slots}
        )
