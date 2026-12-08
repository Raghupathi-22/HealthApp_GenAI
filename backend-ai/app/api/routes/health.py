"""``GET /health`` - unauthenticated liveness/readiness probe (used by Docker/K8s)."""

from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.deps import get_container
from app.schemas.health import HealthResponse
from app.services.container import ServiceContainer

router = APIRouter(tags=["health"])


@router.get("/health", response_model=HealthResponse)
def health(container: ServiceContainer = Depends(get_container)) -> HealthResponse:
    """Report service status, active AI provider and number of indexed documents."""
    return HealthResponse(
        status="ok",
        provider=container.settings.ai_provider,
        index_documents=container.vector_store.count_documents(),
    )
