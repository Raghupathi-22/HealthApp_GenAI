"""Tests for page-aware chunking and metadata."""

from app.rag.chunker import chunk_pages


def test_chunks_carry_metadata_and_pages():
    pages = ["Page one sentence. " * 60, "", "Second page about cholesterol. " * 40]
    chunks = chunk_pages(pages, document_id="d1", user_id="u1", title="Labs", chunk_size=300, chunk_overlap=50)

    assert len(chunks) > 2
    assert {c.metadata["page"] for c in chunks} == {1, 3}  # empty page 2 skipped
    for index, chunk in enumerate(chunks):
        assert len(chunk.page_content) <= 300
        assert chunk.metadata["document_id"] == "d1"
        assert chunk.metadata["user_id"] == "u1"
        assert chunk.metadata["title"] == "Labs"
        assert chunk.metadata["chunk_index"] == index


def test_consecutive_chunks_overlap():
    text = " ".join(f"word{i}" for i in range(400))
    chunks = chunk_pages([text], document_id="d", user_id="u", title="t", chunk_size=200, chunk_overlap=60)
    first_tail = chunks[0].page_content.split()[-3:]
    assert all(word in chunks[1].page_content for word in first_tail)


def test_invalid_overlap_is_clamped():
    chunks = chunk_pages(["abc " * 200], document_id="d", user_id="u", title="t", chunk_size=100, chunk_overlap=500)
    assert chunks and all(len(c.page_content) <= 100 for c in chunks)
