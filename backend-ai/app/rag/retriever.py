"""Semantic retrieval on top of the vector store plus prompt-context formatting."""

from __future__ import annotations

from dataclasses import dataclass

from app.rag.vector_store import FaissVectorStore


@dataclass(frozen=True)
class RetrievedChunk:
    """A retrieved chunk with its citation metadata and similarity score."""

    document_id: str
    title: str
    page: int | None
    text: str
    score: float

    @property
    def snippet(self) -> str:
        """Short single-line preview used in API ``sources``."""
        flat = " ".join(self.text.split())
        return flat if len(flat) <= 240 else flat[:237] + "..."

    def to_source(self) -> dict:
        """Serialise to the contract's ``source`` shape (snake_case)."""
        return {
            "document_id": self.document_id,
            "title": self.title,
            "page": self.page,
            "snippet": self.snippet,
            "score": round(self.score, 4),
        }


class Retriever:
    """Runs user-scoped semantic search and formats results for LLM prompts."""

    def __init__(self, vector_store: FaissVectorStore, top_k: int = 4, min_score: float = 0.01) -> None:
        self.vector_store = vector_store
        self.top_k = top_k
        self.min_score = min_score

    def retrieve(
        self,
        user_id: str,
        query: str,
        top_k: int | None = None,
        document_id: str | None = None,
    ) -> list[RetrievedChunk]:
        """Return the ``top_k`` most similar chunks owned by ``user_id``."""
        hits = self.vector_store.search(
            user_id, query, k=top_k or self.top_k, document_id=document_id, min_score=self.min_score
        )
        return [
            RetrievedChunk(
                document_id=str(doc.metadata.get("document_id", "")),
                title=str(doc.metadata.get("title", "")),
                page=doc.metadata.get("page"),
                text=doc.page_content,
                score=score,
            )
            for doc, score in hits
        ]

    @staticmethod
    def format_context(chunks: list[RetrievedChunk]) -> str:
        """Number chunks ``[1]..[n]`` so the LLM can cite them."""
        blocks = []
        for i, chunk in enumerate(chunks, start=1):
            page = f", page {chunk.page}" if chunk.page else ""
            blocks.append(f"[{i}] {chunk.title or chunk.document_id}{page}\n{chunk.text.strip()}")
        return "\n\n".join(blocks)

    @staticmethod
    def to_sources(chunks: list[RetrievedChunk]) -> list[dict]:
        """Convert chunks to contract ``sources`` dictionaries."""
        return [c.to_source() for c in chunks]
