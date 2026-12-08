"""Application settings loaded from environment variables (see CONTRACT.md / .env.example).

pydantic-settings maps each field to an upper-case env var with the same name,
e.g. ``ai_provider`` <- ``AI_PROVIDER``.
"""

from __future__ import annotations

from functools import lru_cache
from typing import Literal

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Typed runtime configuration for the AI service."""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=False,
    )

    app_name: str = "healthai-backend-ai"
    environment: str = "local"

    # LLM provider selection: "mock" runs fully offline, "bedrock" uses AWS.
    ai_provider: Literal["mock", "bedrock"] = "mock"
    aws_region: str = "us-east-1"
    bedrock_chat_model_id: str = "anthropic.claude-3-sonnet-20240229-v1:0"
    bedrock_embed_model_id: str = "amazon.titan-embed-text-v2:0"
    llm_temperature: float = Field(default=0.2, ge=0.0, le=1.0)
    llm_max_tokens: int = Field(default=1024, ge=64, le=8192)
    bedrock_max_retries: int = Field(default=3, ge=0, le=10)

    # Vector store / RAG
    faiss_index_dir: str = "/data/faiss"
    s3_bucket: str | None = None
    chunk_size: int = Field(default=1000, ge=100, le=8000)
    chunk_overlap: int = Field(default=150, ge=0, le=2000)
    rag_top_k: int = Field(default=4, ge=1, le=20)
    max_upload_mb: int = Field(default=10, ge=1, le=100)

    # Security
    internal_api_key: str = "dev-internal-key"
    jwt_secret: str | None = None

    # HTTP / ops
    cors_allowed_origins: str = "http://localhost:3000,http://localhost:5173,http://localhost:8080"
    log_level: str = "INFO"

    @field_validator("s3_bucket", "jwt_secret", mode="before")
    @classmethod
    def _blank_to_none(cls, value: object) -> object:
        """Treat empty env vars (``S3_BUCKET=``) as unset."""
        if isinstance(value, str) and not value.strip():
            return None
        return value

    @field_validator("log_level")
    @classmethod
    def _upper_log_level(cls, value: str) -> str:
        """Normalise the log level so ``info`` and ``INFO`` both work."""
        return value.upper()

    @property
    def cors_origins(self) -> list[str]:
        """CORS origins parsed from the comma-separated env var."""
        return [o.strip() for o in self.cors_allowed_origins.split(",") if o.strip()]

    @property
    def max_upload_bytes(self) -> int:
        """Maximum accepted upload size in bytes."""
        return self.max_upload_mb * 1024 * 1024


@lru_cache
def get_settings() -> Settings:
    """Return a process-wide cached Settings instance."""
    return Settings()
