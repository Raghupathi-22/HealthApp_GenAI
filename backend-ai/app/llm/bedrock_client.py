"""Low-level Bedrock helper using boto3 ``invoke_model`` (Anthropic Messages API).

The rest of the service uses LangChain's ``ChatBedrockConverse``; this module
shows what happens underneath (it mirrors the course sample ``bedrock.py``) and is
handy for scripts or for features LangChain does not expose yet.
"""

from __future__ import annotations

import json
import random
import time
from typing import Any

from app.core.errors import AIProviderError
from app.core.logging import get_logger

logger = get_logger(__name__)

ANTHROPIC_VERSION = "bedrock-2023-05-31"
_RETRYABLE = {
    "ThrottlingException",
    "ServiceUnavailableException",
    "ModelTimeoutException",
    "InternalServerException",
    "ModelNotReadyException",
}


class BedrockClient:
    """Thin wrapper around ``bedrock-runtime`` with exponential-backoff retries."""

    def __init__(
        self,
        model_id: str = "anthropic.claude-3-sonnet-20240229-v1:0",
        region_name: str = "us-east-1",
        max_retries: int = 3,
        base_delay: float = 0.5,
        client: Any | None = None,
    ) -> None:
        self.model_id = model_id
        self.region_name = region_name
        self.max_retries = max_retries
        self.base_delay = base_delay
        self._client = client

    @property
    def client(self) -> Any:
        """Lazily create the boto3 client (so importing this module never needs AWS)."""
        if self._client is None:
            import boto3
            from botocore.config import Config

            self._client = boto3.client(
                "bedrock-runtime",
                region_name=self.region_name,
                config=Config(retries={"max_attempts": 1}, read_timeout=120),
            )
        return self._client

    @staticmethod
    def build_body(
        messages: list[dict[str, Any]],
        system: str | None = None,
        max_tokens: int = 1024,
        temperature: float = 0.2,
    ) -> str:
        """Build the JSON request body for Claude's Messages API on Bedrock."""
        body: dict[str, Any] = {
            "anthropic_version": ANTHROPIC_VERSION,
            "max_tokens": max_tokens,
            "temperature": temperature,
            "messages": messages,
        }
        if system:
            body["system"] = system
        return json.dumps(body)

    def invoke_claude(
        self,
        prompt: str | list[dict[str, Any]],
        system: str | None = None,
        max_tokens: int = 1024,
        temperature: float = 0.2,
    ) -> str:
        """Invoke Claude and return the concatenated text of the response.

        ``prompt`` may be a plain string or a full ``messages`` list.
        Retries throttling / transient errors with jittered exponential backoff.
        """
        from botocore.exceptions import BotoCoreError, ClientError

        messages = [{"role": "user", "content": prompt}] if isinstance(prompt, str) else prompt
        body = self.build_body(messages, system, max_tokens, temperature)

        for attempt in range(self.max_retries + 1):
            try:
                response = self.client.invoke_model(
                    modelId=self.model_id,
                    contentType="application/json",
                    accept="application/json",
                    body=body,
                )
                result = json.loads(response["body"].read())
                return "".join(part.get("text", "") for part in result.get("content", []))
            except ClientError as exc:
                code = exc.response.get("Error", {}).get("Code", "")
                if code not in _RETRYABLE or attempt >= self.max_retries:
                    raise AIProviderError(f"Bedrock invoke_model failed: {code}") from exc
                delay = self.base_delay * (2**attempt) + random.uniform(0, self.base_delay)
                logger.warning("Bedrock retry", extra={"attempt": attempt + 1, "code": code, "delay": delay})
                time.sleep(delay)
            except BotoCoreError as exc:
                raise AIProviderError(f"Bedrock connection error: {exc}") from exc
        raise AIProviderError("Bedrock invoke_model failed after retries")  # pragma: no cover
