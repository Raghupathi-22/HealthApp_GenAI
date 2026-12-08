"""Provider factory - the ONLY place that decides which LLM / embeddings are used.

``AI_PROVIDER=bedrock`` -> Amazon Bedrock (Claude 3 Sonnet via the Converse API,
Titan text embeddings). ``AI_PROVIDER=mock`` (default) -> deterministic offline
models so the service and its tests run without AWS credentials.
"""

from __future__ import annotations

from langchain_core.embeddings import Embeddings
from langchain_core.language_models.chat_models import BaseChatModel

from app.core.config import Settings
from app.core.logging import get_logger
from app.llm.mock import HashEmbeddings, MockChatModel

logger = get_logger(__name__)


def get_chat_model(settings: Settings) -> BaseChatModel:
    """Return a LangChain chat model for the configured provider."""
    if settings.ai_provider == "bedrock":
        from botocore.config import Config
        from langchain_aws import ChatBedrockConverse

        logger.info("Using Bedrock chat model", extra={"model_id": settings.bedrock_chat_model_id})
        return ChatBedrockConverse(
            model=settings.bedrock_chat_model_id,
            region_name=settings.aws_region,
            temperature=settings.llm_temperature,
            max_tokens=settings.llm_max_tokens,
            config=Config(retries={"max_attempts": settings.bedrock_max_retries + 1, "mode": "adaptive"}),
        )
    logger.info("Using offline mock chat model")
    return MockChatModel()


def get_embeddings(settings: Settings) -> Embeddings:
    """Return a LangChain embeddings model for the configured provider."""
    if settings.ai_provider == "bedrock":
        from langchain_aws import BedrockEmbeddings

        logger.info("Using Bedrock embeddings", extra={"model_id": settings.bedrock_embed_model_id})
        return BedrockEmbeddings(model_id=settings.bedrock_embed_model_id, region_name=settings.aws_region)
    logger.info("Using offline hash embeddings")
    return HashEmbeddings()
