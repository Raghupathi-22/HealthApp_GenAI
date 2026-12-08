"""Dependency container: builds every long-lived component once per application."""

from __future__ import annotations

from dataclasses import dataclass

from langchain_core.embeddings import Embeddings
from langchain_core.language_models.chat_models import BaseChatModel

from app.agents.graph import HealthAgentGraph
from app.core.config import Settings
from app.llm.providers import get_chat_model, get_embeddings
from app.rag.pipeline import RAGPipeline
from app.rag.retriever import Retriever
from app.rag.vector_store import FaissVectorStore
from app.services.report_analyzer import ReportAnalyzer


@dataclass
class ServiceContainer:
    """Holds the singletons used by the API routes (stored on ``app.state.container``)."""

    settings: Settings
    llm: BaseChatModel
    embeddings: Embeddings
    vector_store: FaissVectorStore
    retriever: Retriever
    pipeline: RAGPipeline
    analyzer: ReportAnalyzer
    agent_graph: HealthAgentGraph

    @classmethod
    def build(cls, settings: Settings) -> ServiceContainer:
        """Wire LLM -> vector store -> retriever -> pipeline/analyzer/graph."""
        llm = get_chat_model(settings)
        embeddings = get_embeddings(settings)
        vector_store = FaissVectorStore(settings.faiss_index_dir, embeddings, settings.s3_bucket)
        retriever = Retriever(vector_store, top_k=settings.rag_top_k)
        return cls(
            settings=settings,
            llm=llm,
            embeddings=embeddings,
            vector_store=vector_store,
            retriever=retriever,
            pipeline=RAGPipeline(settings, llm, vector_store, retriever),
            analyzer=ReportAnalyzer(llm, vector_store),
            agent_graph=HealthAgentGraph(llm, retriever),
        )
