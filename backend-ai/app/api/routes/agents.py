"""``POST /ai/v1/agents/{agent}/invoke`` - call one specialist agent directly."""

from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.deps import get_container
from app.core.security import Principal, ensure_user_scope, require_auth
from app.schemas.agents import AgentInvokeRequest, AgentInvokeResponse, AgentKey
from app.services.container import ServiceContainer

router = APIRouter(prefix="/ai/v1/agents", tags=["agents"])


@router.post("/{agent}/invoke", response_model=AgentInvokeResponse)
def invoke_agent(
    agent: AgentKey,
    body: AgentInvokeRequest,
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> AgentInvokeResponse:
    """Run ``symptom|report|medication|appointment|health_coach`` without routing (guard still applies)."""
    ensure_user_scope(principal, body.user_id)
    _, result = container.agent_graph.run_agent(
        agent.node_name, user_id=body.user_id, message=body.message, context=body.context
    )
    data = dict(result.data)
    if result.sources:
        data["sources"] = result.sources
    return AgentInvokeResponse(agent=agent.value, reply=result.reply, data=data)
