"""Schemas for ``GET /health``."""

from __future__ import annotations

from app.schemas.common import ApiModel


class HealthResponse(ApiModel):
    """Liveness/readiness payload."""

    status: str = "ok"
    provider: str
    index_documents: int
