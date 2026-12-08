"""Schemas for document ingestion and report analysis."""

from __future__ import annotations

from typing import Literal

from pydantic import Field, field_validator

from app.schemas.common import ApiModel

Level = Literal["LOW", "MEDIUM", "HIGH"]
_LEVEL_ALIASES = {
    "MODERATE": "MEDIUM", "MED": "MEDIUM", "MILD": "LOW", "MINOR": "LOW", "NORMAL": "LOW",
    "SEVERE": "HIGH", "CRITICAL": "HIGH", "MAJOR": "HIGH",
}


def normalise_level(value: object) -> str:
    """Map free-form severity words to ``LOW`` / ``MEDIUM`` / ``HIGH``."""
    text = str(value or "LOW").strip().upper()
    return _LEVEL_ALIASES.get(text, text if text in {"LOW", "MEDIUM", "HIGH"} else "MEDIUM")


class IngestResponse(ApiModel):
    """Result of ``POST /ai/v1/documents/ingest``."""

    document_id: str
    chunks: int
    pages: int
    status: Literal["INDEXED"] = "INDEXED"


class AnalyzeRequest(ApiModel):
    """Body of ``POST /ai/v1/documents/{document_id}/analyze``."""

    user_id: str = Field(min_length=1, max_length=128)


class AbnormalValue(ApiModel):
    """A lab value outside its reference range."""

    name: str
    value: str
    reference_range: str = ""
    severity: Level = "MEDIUM"

    @field_validator("value", "reference_range", "name", mode="before")
    @classmethod
    def _to_str(cls, value: object) -> str:
        return "" if value is None else str(value)

    @field_validator("severity", mode="before")
    @classmethod
    def _severity(cls, value: object) -> str:
        return normalise_level(value)


class ReportAnalysis(ApiModel):
    """Structured analysis of a medical report (also the LLM output schema)."""

    summary: str = ""
    findings: list[str] = Field(default_factory=list)
    abnormal_values: list[AbnormalValue] = Field(default_factory=list)
    recommendations: list[str] = Field(default_factory=list)
    risk_level: Level = "LOW"

    @field_validator("risk_level", mode="before")
    @classmethod
    def _risk(cls, value: object) -> str:
        return normalise_level(value)

    @field_validator("findings", "recommendations", mode="before")
    @classmethod
    def _str_list(cls, value: object) -> list[str]:
        if value is None:
            return []
        if isinstance(value, str):
            return [value]
        return [str(v) for v in value]  # type: ignore[union-attr]
