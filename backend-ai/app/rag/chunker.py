"""Split page texts into overlapping chunks with provenance metadata.

Each chunk is a LangChain ``Document`` whose metadata carries ``user_id``,
``document_id``, ``title``, ``page`` (1-based) and ``chunk_index`` so answers
can cite their sources and retrieval can be filtered per user.
"""

from __future__ import annotations

from langchain_core.documents import Document
from langchain_text_splitters import RecursiveCharacterTextSplitter


def build_splitter(chunk_size: int = 1000, chunk_overlap: int = 150) -> RecursiveCharacterTextSplitter:
    """Create a splitter that prefers paragraph, then line, then sentence boundaries."""
    if chunk_overlap >= chunk_size:
        chunk_overlap = chunk_size // 5
    return RecursiveCharacterTextSplitter(
        chunk_size=chunk_size,
        chunk_overlap=chunk_overlap,
        separators=["\n\n", "\n", ". ", " ", ""],
        add_start_index=True,
    )


def chunk_pages(
    pages: list[str],
    *,
    document_id: str,
    user_id: str,
    title: str,
    chunk_size: int = 1000,
    chunk_overlap: int = 150,
    source: str | None = None,
) -> list[Document]:
    """Chunk every page and attach metadata; empty pages are skipped."""
    splitter = build_splitter(chunk_size, chunk_overlap)
    chunks: list[Document] = []
    for page_number, text in enumerate(pages, start=1):
        if not text or not text.strip():
            continue
        for piece in splitter.split_documents([Document(page_content=text)]):
            piece.metadata = {
                "user_id": user_id,
                "document_id": document_id,
                "title": title,
                "page": page_number,
                "chunk_index": len(chunks),
                "start_index": piece.metadata.get("start_index", 0),
                "source": source or title,
            }
            chunks.append(piece)
    return chunks
