"""Intent router (supervisor): decides which specialist agent handles a message.

Strategy:
1. Ask the LLM for a structured ``RouteDecision`` (``with_structured_output``; for
   models without tool calling, a JSON-only prompt is parsed instead).
2. If the LLM fails or returns something invalid, fall back to a transparent
   weighted keyword classifier (also used directly in tests and by the mock LLM).
"""

from __future__ import annotations

import json
import re
from typing import Literal

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import HumanMessage, SystemMessage
from pydantic import BaseModel, Field, ValidationError

from app.agents.prompts import ROUTER_PROMPT
from app.agents.tools import extract_medications
from app.core.logging import get_logger

logger = get_logger(__name__)

IntentLiteral = Literal["symptom", "report", "medication", "appointment", "health_coach"]

INTENT_KEYWORDS: dict[str, dict[str, float]] = {
    "symptom": {
        "symptom": 2, "pain": 1.5, "ache": 1.5, "hurt": 1.5, "fever": 2, "cough": 2, "headache": 2,
        "sore": 1.5, "nausea": 2, "vomit": 2, "dizzy": 2, "rash": 1.5, "sick": 1.5, "flu": 1.5,
        "cold": 1, "itch": 1.5, "swelling": 1.5, "swollen": 1.5, "fatigue": 1.5, "diarrhea": 2,
        "sneez": 1.5, "chills": 1.5, "feel unwell": 2, "feeling": 0.5, "what could be wrong": 2,
        "migraine": 2, "throat": 1, "stomach": 1, "infection": 1,
    },
    "report": {
        "report": 2.5, "lab": 2, "test result": 3, "results": 1.5, "blood test": 3, "blood work": 3,
        "cbc": 2.5, "hemoglobin": 2, "haemoglobin": 2, "hba1c": 2, "cholesterol": 1.5, "ldl": 2,
        "x-ray": 2, "xray": 2, "mri": 2, "ct scan": 2, "scan": 1, "document": 2, "uploaded": 2,
        "reference range": 3, "levels": 1, "value": 1, "abnormal": 1.5, "tsh": 2, "creatinine": 2,
        "glucose": 1, "platelet": 2, "my results": 3,
    },
    "medication": {
        "medication": 3, "medicine": 3, "drug": 2, "pill": 2, "tablet": 2, "dose": 2.5, "dosage": 2.5,
        "mg": 1.5, "side effect": 3, "interaction": 3, "interact": 3, "prescription": 2.5,
        "refill": 2.5, "reminder": 1.5, "together with": 1, "missed a dose": 3, "antibiotic": 2,
    },
    "appointment": {
        "appointment": 3, "book": 2.5, "schedule": 2, "reschedule": 3, "cancel": 2, "slot": 2.5,
        "available": 1, "consultation": 2, "see a doctor": 2, "visit": 1, "specialist": 2,
        "doctor": 1, "dermatologist": 1.5, "cardiologist": 1.5, "neurologist": 1.5, "checkup": 1.5,
        "check-up": 1.5, "next week": 1, "tomorrow": 1,
    },
    "health_coach": {
        "diet": 2.5, "exercise": 2.5, "workout": 2.5, "sleep": 2, "weight": 2, "bmi": 3,
        "calorie": 2, "nutrition": 2.5, "healthy": 1.5, "lifestyle": 2.5, "stress": 1.5,
        "steps": 1.5, "water": 1, "fitness": 2.5, "lose weight": 3, "meal": 2, "yoga": 2,
        "habit": 2, "protein": 1.5, "wellness": 2, "run": 1, "walking": 1.5, "motivation": 1.5,
    },
}
# Tie-break order (more specific intents first).
INTENT_PRIORITY: tuple[str, ...] = ("medication", "report", "appointment", "symptom", "health_coach")
DEFAULT_INTENT = "health_coach"


class RouteDecision(BaseModel):
    """Routing decision returned by the router."""

    intent: IntentLiteral
    confidence: float = Field(default=0.5, ge=0.0, le=1.0)
    reasoning: str = ""
    method: Literal["llm", "keyword"] = "keyword"

    @property
    def agent(self) -> str:
        """Graph node name for this intent, e.g. ``symptom_agent``."""
        return f"{self.intent}_agent"


class _LLMRoute(BaseModel):
    """Schema the LLM must fill (structured output)."""

    intent: IntentLiteral = Field(description="One of symptom, report, medication, appointment, health_coach")
    confidence: float = Field(ge=0.0, le=1.0, description="Confidence between 0 and 1")
    reasoning: str = Field(description="One short sentence explaining the choice")


def keyword_scores(message: str) -> dict[str, float]:
    """Weighted keyword scores per intent (deterministic, explainable)."""
    text = message.lower()
    scores = {intent: 0.0 for intent in INTENT_KEYWORDS}
    for intent, keywords in INTENT_KEYWORDS.items():
        for keyword, weight in keywords.items():
            if re.search(rf"\b{re.escape(keyword)}", text):
                scores[intent] += weight
    scores["medication"] += 2.5 * len(extract_medications(message))
    return scores


def keyword_classify(message: str) -> RouteDecision:
    """Classify intent using keyword scores; defaults to the health coach."""
    scores = keyword_scores(message)
    best = max(INTENT_PRIORITY, key=lambda i: (scores[i], -INTENT_PRIORITY.index(i)))
    top = scores[best]
    if top <= 0:
        return RouteDecision(
            intent=DEFAULT_INTENT, confidence=0.3, reasoning="No specific keywords; general wellness", method="keyword"
        )
    runner_up = max(v for k, v in scores.items() if k != best)
    confidence = min(0.95, 0.5 + 0.1 * top) * (0.75 if runner_up == top else 1.0)
    matched = ", ".join(f"{k}={v:g}" for k, v in scores.items() if v > 0)
    return RouteDecision(
        intent=best, confidence=round(confidence, 2), reasoning=f"Keyword scores: {matched}", method="keyword"
    )


def parse_route_json(text: str) -> RouteDecision | None:
    """Extract a RouteDecision from free-form LLM text containing JSON."""
    match = re.search(r"\{.*\}", text, flags=re.DOTALL)
    if not match:
        return None
    try:
        data = json.loads(match.group(0))
        data["intent"] = str(data.get("intent", "")).lower().removesuffix("_agent")
        return RouteDecision(
            intent=data["intent"],
            confidence=float(data.get("confidence", 0.6)),
            reasoning=str(data.get("reasoning", "")),
            method="llm",
        )
    except (ValueError, KeyError, ValidationError):
        return None


class IntentRouter:
    """LLM-first intent classifier with keyword fallback."""

    def __init__(self, llm: BaseChatModel | None = None) -> None:
        self.llm = llm
        self._structured = None
        if llm is not None:
            try:
                self._structured = llm.with_structured_output(_LLMRoute)
            except (NotImplementedError, AttributeError, ValueError):
                self._structured = None  # model has no tool-calling -> JSON prompt mode

    def route(self, message: str) -> RouteDecision:
        """Return the routing decision for ``message`` (never raises)."""
        if self.llm is None:
            return keyword_classify(message)
        messages = [SystemMessage(content=ROUTER_PROMPT), HumanMessage(content=f"MESSAGE:\n{message}")]
        try:
            if self._structured is not None:
                result = self._structured.invoke(messages)
                if isinstance(result, _LLMRoute):
                    return RouteDecision(**result.model_dump(), method="llm")
            else:
                decision = parse_route_json(str(self.llm.invoke(messages).content))
                if decision is not None:
                    return decision
        except Exception:  # noqa: BLE001 - routing must never break the chat
            logger.warning("LLM routing failed; using keyword fallback", exc_info=True)
        return keyword_classify(message)


def classify_intent(message: str, llm: BaseChatModel | None = None) -> RouteDecision:
    """Functional helper: classify ``message`` with an optional LLM."""
    return IntentRouter(llm).route(message)
