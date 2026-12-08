"""FastAPI application factory.

Run locally::

    uvicorn app.main:app --reload --port 8000
"""

from __future__ import annotations

import time
import uuid
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.encoders import jsonable_encoder
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from app import __version__
from app.api.routes import agents, chat, documents, health, rag
from app.core.config import Settings, get_settings
from app.core.errors import HealthAIError
from app.core.logging import configure_logging, get_logger, request_id_ctx
from app.services.container import ServiceContainer

logger = get_logger("app")


def _error(status_code: int, detail: object, headers: dict[str, str] | None = None) -> JSONResponse:
    """Uniform error body: ``{"detail": ..., "request_id": ...}``."""
    return JSONResponse(
        status_code=status_code,
        content={"detail": jsonable_encoder(detail), "request_id": request_id_ctx.get()},
        headers=headers,
    )


def register_exception_handlers(app: FastAPI) -> None:
    """Map domain, HTTP, validation and unexpected errors to JSON responses."""

    @app.exception_handler(HealthAIError)
    async def _domain_error(_: Request, exc: HealthAIError) -> JSONResponse:
        return _error(exc.status_code, exc.message)

    @app.exception_handler(StarletteHTTPException)
    async def _http_error(_: Request, exc: StarletteHTTPException) -> JSONResponse:
        return _error(exc.status_code, exc.detail, getattr(exc, "headers", None))

    @app.exception_handler(RequestValidationError)
    async def _validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        errors = [{k: v for k, v in err.items() if k not in {"input", "ctx", "url"}} for err in exc.errors()]
        return _error(422, errors)

    @app.exception_handler(Exception)
    async def _unhandled(_: Request, exc: Exception) -> JSONResponse:
        logger.exception("Unhandled error", exc_info=exc)
        return _error(500, "Internal server error")


def create_app(settings: Settings | None = None) -> FastAPI:
    """Build the FastAPI app with middleware, routers and the service container."""
    settings = settings or get_settings()
    configure_logging(settings.log_level)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        logger.info(
            "Starting AI service",
            extra={
                "provider": settings.ai_provider,
                "faiss_index_dir": settings.faiss_index_dir,
                "vector_backend": app.state.container.vector_store.backend,
            },
        )
        yield
        logger.info("Stopping AI service")

    app = FastAPI(
        title="HealthAI Platform - AI Service",
        version=__version__,
        description="LangChain/LangGraph agents, RAG over medical reports and Bedrock integration.",
        lifespan=lifespan,
    )
    app.state.settings = settings
    app.state.container = ServiceContainer.build(settings)
    app.dependency_overrides[get_settings] = lambda: settings

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
        expose_headers=["X-Request-Id"],
    )

    @app.middleware("http")
    async def request_context(request: Request, call_next):
        """Attach/propagate ``X-Request-Id`` and emit one access-log line per request."""
        request_id = request.headers.get("X-Request-Id") or uuid.uuid4().hex
        token = request_id_ctx.set(request_id)
        started = time.perf_counter()
        try:
            response = await call_next(request)
            response.headers["X-Request-Id"] = request_id
            if request.url.path != "/health":
                logger.info(
                    "request",
                    extra={
                        "method": request.method,
                        "path": request.url.path,
                        "status": response.status_code,
                        "duration_ms": round((time.perf_counter() - started) * 1000, 2),
                    },
                )
            return response
        finally:
            request_id_ctx.reset(token)

    register_exception_handlers(app)
    for module in (health, chat, documents, rag, agents):
        app.include_router(module.router)
    return app


_default_app: FastAPI | None = None


def __getattr__(name: str) -> FastAPI:
    """Lazily create ``app`` on first access (``uvicorn app.main:app``).

    Keeping creation lazy means importing ``create_app`` in tests does not build a
    second app with production settings (e.g. ``/data/faiss``).
    """
    global _default_app
    if name == "app":
        if _default_app is None:
            _default_app = create_app()
        return _default_app
    raise AttributeError(name)
