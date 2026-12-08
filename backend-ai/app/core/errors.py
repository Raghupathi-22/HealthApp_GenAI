"""Domain exceptions translated to HTTP responses by handlers in ``app.main``."""

from __future__ import annotations


class HealthAIError(Exception):
    """Base class for expected, user-facing service errors."""

    status_code: int = 400

    def __init__(self, message: str) -> None:
        super().__init__(message)
        self.message = message


class DocumentNotFoundError(HealthAIError):
    """The requested document is not indexed for this user."""

    status_code = 404


class DocumentProcessingError(HealthAIError):
    """The uploaded file could not be parsed or contained no usable text."""

    status_code = 422


class UnsupportedFileTypeError(HealthAIError):
    """The uploaded file type is not accepted."""

    status_code = 415


class AIProviderError(HealthAIError):
    """The upstream LLM / embedding provider failed."""

    status_code = 502
