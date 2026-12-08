"""Health coach agent: lifestyle guidance personalised with BMI and topic tips."""

from __future__ import annotations

import re
from typing import Any

from langchain_core.messages import BaseMessage

from app.agents.base import AgentResult, BaseAgent
from app.agents.prompts import HEALTH_COACH_AGENT_PROMPT
from app.agents.tools import calculate_bmi

_WEIGHT_RE = re.compile(r"(\d+(?:\.\d+)?)\s*(?:kg|kgs|kilograms?)\b", re.IGNORECASE)
_HEIGHT_RE = re.compile(r"(\d+(?:\.\d+)?)\s*(?:cm|centimet(?:er|re)s?)\b", re.IGNORECASE)

TOPIC_TIPS: dict[str, tuple[tuple[str, ...], str]] = {
    "sleep": (("sleep", "insomnia", "tired"), "Aim for 7-9 hours of sleep with consistent bed/wake times; avoid screens 1 hour before bed."),
    "nutrition": (("diet", "eat", "food", "meal", "nutrition", "calorie", "protein"), "Fill half your plate with vegetables, choose whole grains and lean protein, and limit sugary drinks."),
    "activity": (("exercise", "workout", "fitness", "walk", "run", "steps", "yoga", "active"), "Target 150 minutes of moderate activity per week plus 2 days of strength training."),
    "stress": (("stress", "anxious", "relax", "burnout", "mental"), "Try 5-10 minutes of daily breathing exercises or mindfulness, and take regular breaks."),
    "weight": (("weight", "bmi", "lose", "obese", "fat"), "Sustainable weight loss is about 0.5-1 kg per week through a modest calorie deficit and activity."),
    "hydration": (("water", "hydrat", "drink"), "Drink water regularly through the day; pale-yellow urine is a good hydration sign."),
}


class HealthCoachAgent(BaseAgent):
    """General wellness coaching (nutrition, activity, sleep, stress, weight)."""

    name = "health_coach_agent"
    system_prompt = HEALTH_COACH_AGENT_PROMPT

    def run(
        self,
        *,
        message: str,
        user_id: str,
        history: list[BaseMessage] | None = None,
        context: dict[str, Any] | None = None,
    ) -> AgentResult:
        """Compute BMI when possible and add tips for the topics mentioned."""
        context = context or {}
        weight = context.get("weight_kg")
        height = context.get("height_cm")
        if weight is None and (m := _WEIGHT_RE.search(message)):
            weight = float(m.group(1))
        if height is None and (m := _HEIGHT_RE.search(message)):
            height = float(m.group(1))

        facts: list[str] = []
        data: dict[str, Any] = {}
        if weight and height:
            try:
                bmi = calculate_bmi.invoke({"weight_kg": float(weight), "height_cm": float(height)})
                data["bmi"] = bmi
                facts.append(f"BMI: {bmi['bmi']} ({bmi['category']})")
            except (ValueError, TypeError):
                pass

        text = message.lower()
        topics = [name for name, (keys, _) in TOPIC_TIPS.items() if any(k in text for k in keys)]
        if not topics:
            topics = ["nutrition", "activity", "sleep"]
        facts.extend(TOPIC_TIPS[t][1] for t in topics)
        data["topics"] = topics
        reply = self.compose(message, facts, history)
        return AgentResult(reply=reply, data=data)
