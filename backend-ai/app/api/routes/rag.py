"""``POST /ai/v1/rag/query`` - question answering over the user's documents."""

from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.deps import get_container
from app.core.security import Principal, ensure_user_scope, require_auth
from app.schemas.rag import RAGQueryRequest, RAGQueryResponse
from app.services.container import ServiceContainer

router = APIRouter(prefix="/ai/v1/rag", tags=["rag"])


@router.post("/query", response_model=RAGQueryResponse)
def rag_query(
    body: RAGQueryRequest,
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> RAGQueryResponse:
    """Retrieve the user's most relevant chunks and generate a cited answer."""
    ensure_user_scope(principal, body.user_id)
    result = container.pipeline.query(user_id=body.user_id, question=body.question, top_k=body.top_k)
    return RAGQueryResponse(answer=result.answer, sources=result.sources)
