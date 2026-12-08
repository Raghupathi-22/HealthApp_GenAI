"""RAG pipeline: ingest documents into the vector store and answer questions with citations.

``query()`` is a classic LCEL chain::

    ChatPromptTemplate | chat_model | StrOutputParser
"""

from __future__ import annotations

from dataclasses import dataclass, field

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.output_parsers import StrOutputParser
from langchain_core.prompts import ChatPromptTemplate

from app.agents.prompts import RAG_PROMPT
from app.core.config import Settings
from app.core.errors import AIProviderError, DocumentProcessingError
from app.core.logging import get_logger
from app.rag.chunker import chunk_pages
from app.rag.loader import load_document
from app.rag.retriever import Retriever
from app.rag.vector_store import FaissVectorStore

logger = get_logger(__name__)

NO_CONTEXT_ANSWER = (
    "I could not find relevant information in your uploaded documents. "
    "Try uploading the related report or rephrasing your question."
)


@dataclass
class IngestResult:
    """Outcome of indexing one document."""

    document_id: str
    chunks: int
    pages: int
    status: str = "INDEXED"


@dataclass
class RAGAnswer:
    """Answer text plus the sources it was grounded on."""

    answer: str
    sources: list[dict] = field(default_factory=list)


class RAGPipeline:
    """Coordinates loader -> chunker -> vector store (ingest) and retriever -> LLM (query)."""

    def __init__(self, settings: Settings, llm: BaseChatModel, vector_store: FaissVectorStore, retriever: Retriever):
        self.settings = settings
        self.llm = llm
        self.vector_store = vector_store
        self.retriever = retriever
        self.prompt = ChatPromptTemplate.from_messages(
            [("system", RAG_PROMPT), ("human", "CONTEXT:\n{context}\n\nQUESTION: {question}")]
        )
        self.chain = self.prompt | self.llm | StrOutputParser()

    def ingest(
        self,
        *,
        user_id: str,
        document_id: str,
        title: str,
        data: bytes,
        filename: str,
        content_type: str | None = None,
    ) -> IngestResult:
        """Extract, chunk, embed and index a document for ``user_id``."""
        loaded = load_document(data, filename, content_type)
        chunks = chunk_pages(
            loaded.pages,
            document_id=document_id,
            user_id=user_id,
            title=title or filename,
            chunk_size=self.settings.chunk_size,
            chunk_overlap=self.settings.chunk_overlap,
            source=filename,
        )
        if not chunks:
            raise DocumentProcessingError("Document produced no text chunks")
        try:
            count = self.vector_store.add_document(
                user_id, document_id, chunks, title=title or filename, pages=loaded.pages
            )
        except DocumentProcessingError:
            raise
        except Exception as exc:
            logger.exception("Embedding/indexing failed")
            raise AIProviderError("Failed to embed and index the document") from exc
        return IngestResult(document_id=document_id, chunks=count, pages=loaded.page_count)

    def delete(self, user_id: str, document_id: str) -> bool:
        """Remove a document from the user's index."""
        return self.vector_store.delete_document(user_id, document_id)

    def query(
        self, *, user_id: str, question: str, top_k: int | None = None, document_id: str | None = None
    ) -> RAGAnswer:
        """Retrieve the user's most relevant chunks and generate a cited answer."""
        chunks = self.retriever.retrieve(user_id, question, top_k or self.settings.rag_top_k, document_id)
        if not chunks:
            return RAGAnswer(answer=NO_CONTEXT_ANSWER, sources=[])
        context = Retriever.format_context(chunks)
        try:
            answer = self.chain.invoke({"context": context, "question": question})
        except Exception as exc:
            logger.exception("RAG generation failed")
            raise AIProviderError("The AI model failed to generate an answer") from exc
        return RAGAnswer(answer=answer.strip(), sources=Retriever.to_sources(chunks))
