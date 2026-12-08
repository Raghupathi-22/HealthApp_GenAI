"""FastAPI dependencies shared by routers."""

from __future__ import annotations

from fastapi import Request

from app.services.container import ServiceContainer


def get_container(request: Request) -> ServiceContainer:
    """Return the application's :class:`ServiceContainer` (built in ``create_app``)."""
    return request.app.state.container
