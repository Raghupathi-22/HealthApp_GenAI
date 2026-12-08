"""``POST /ai/v1/chat`` - multi-agent assistant turn (LangGraph)."""

from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.deps import get_container
from app.core.security import Principal, ensure_user_scope, require_auth
from app.schemas.chat import ChatRequest, ChatResponse
from app.services.container import ServiceContainer

router = APIRouter(prefix="/ai/v1", tags=["chat"])


@router.post("/chat", response_model=ChatResponse)
def chat(
    body: ChatRequest,
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> ChatResponse:
    """Run the guard -> router -> agent -> finalize graph for one message."""
    ensure_user_scope(principal, body.user_id)
    state = container.agent_graph.invoke(
        user_id=body.user_id,
        session_id=body.session_id,
        message=body.message,
        history=[m.model_dump() for m in body.history],
    )
    return ChatResponse(
        reply=state["reply"],
        agent=state.get("agent", ""),
        intent=state.get("intent", ""),
        sources=state.get("sources", []),
        disclaimer=state.get("disclaimer", ""),
    )
