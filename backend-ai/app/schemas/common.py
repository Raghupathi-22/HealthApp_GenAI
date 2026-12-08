"""Schemas shared by several endpoints."""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict


class ApiModel(BaseModel):
    """Base model: ignore unknown fields so the Java client can evolve independently."""

    model_config = ConfigDict(extra="ignore", populate_by_name=True)


class Source(ApiModel):
    """A citation pointing at a chunk of one of the user's documents."""

    document_id: str
    title: str = ""
    page: int | None = None
    snippet: str = ""
    score: float = 0.0


class ErrorResponse(ApiModel):
    """Error body returned by the exception handlers."""

    detail: str | list | dict
    request_id: str | None = None
