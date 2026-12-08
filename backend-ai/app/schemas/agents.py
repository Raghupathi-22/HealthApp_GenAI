"""Schemas for ``POST /ai/v1/agents/{agent}/invoke``."""

from __future__ import annotations

from enum import StrEnum
from typing import Any

from pydantic import Field

from app.schemas.common import ApiModel


class AgentKey(StrEnum):
    """Agents that can be invoked directly (path parameter)."""

    symptom = "symptom"
    report = "report"
    medication = "medication"
    appointment = "appointment"
    health_coach = "health_coach"

    @property
    def node_name(self) -> str:
        """Graph node name, e.g. ``symptom_agent``."""
        return f"{self.value}_agent"


class AgentInvokeRequest(ApiModel):
    """Direct agent invocation payload; ``context`` carries optional structured data."""

    user_id: str = Field(min_length=1, max_length=128)
    message: str = Field(min_length=1, max_length=4000)
    context: dict[str, Any] = Field(default_factory=dict)


class AgentInvokeResponse(ApiModel):
    """Agent reply plus structured tool data (triage, interactions, BMI, slots...)."""

    agent: str
    reply: str
    data: dict[str, Any] = Field(default_factory=dict)
