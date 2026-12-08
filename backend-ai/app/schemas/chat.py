"""Schemas for ``POST /ai/v1/chat``."""

from __future__ import annotations

from pydantic import Field, field_validator

from app.schemas.common import ApiModel, Source


class HistoryMessage(ApiModel):
    """A previous message of the conversation (roles accepted case-insensitively)."""

    role: str = Field(description="user | assistant | system (USER/ASSISTANT also accepted)")
    content: str

    @field_validator("role")
    @classmethod
    def _normalise_role(cls, value: str) -> str:
        role = value.strip().lower()
        if role not in {"user", "assistant", "system", "ai", "human"}:
            raise ValueError("role must be user, assistant or system")
        return {"ai": "assistant", "human": "user"}.get(role, role)


class ChatRequest(ApiModel):
    """Chat turn sent by the Java API."""

    user_id: str = Field(min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    message: str = Field(min_length=1, max_length=4000)
    history: list[HistoryMessage] = Field(default_factory=list, max_length=100)


class ChatResponse(ApiModel):
    """Assistant reply with routing info, citations and disclaimer."""

    reply: str
    agent: str
    intent: str
    sources: list[Source] = Field(default_factory=list)
    disclaimer: str
