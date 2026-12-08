"""Schemas for ``POST /ai/v1/rag/query``."""

from __future__ import annotations

from pydantic import Field

from app.schemas.common import ApiModel, Source


class RAGQueryRequest(ApiModel):
    """Question over the user's own documents."""

    user_id: str = Field(min_length=1, max_length=128)
    question: str = Field(min_length=1, max_length=2000)
    top_k: int | None = Field(default=None, ge=1, le=20)


class RAGQueryResponse(ApiModel):
    """Grounded answer and its sources."""

    answer: str
    sources: list[Source] = Field(default_factory=list)
