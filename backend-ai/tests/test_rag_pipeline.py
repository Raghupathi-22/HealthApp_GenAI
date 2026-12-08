"""Tests for the RAG pipeline (ingest + cited query) using offline models."""

from conftest import LAB_REPORT

from app.rag.pipeline import NO_CONTEXT_ANSWER


def _ingest(pipeline, user_id="u1", document_id="lab-1"):
    return pipeline.ingest(
        user_id=user_id, document_id=document_id, title="November labs", data=LAB_REPORT.encode(), filename="labs.txt"
    )


def test_ingest_reports_chunks_and_pages(pipeline):
    result = _ingest(pipeline)
    assert result.document_id == "lab-1"
    assert result.pages == 1
    assert result.chunks >= 2
    assert result.status == "INDEXED"


def test_query_returns_cited_answer(pipeline):
    _ingest(pipeline)
    answer = pipeline.query(user_id="u1", question="What is my HbA1c level?")
    assert "[1]" in answer.answer
    assert answer.sources
    assert answer.sources[0]["document_id"] == "lab-1"
    assert answer.sources[0]["title"] == "November labs"
    assert "HbA1c" in " ".join(s["snippet"] for s in answer.sources)


def test_query_without_documents(pipeline):
    answer = pipeline.query(user_id="nobody", question="What is my cholesterol?")
    assert answer.answer == NO_CONTEXT_ANSWER
    assert answer.sources == []


def test_query_is_user_scoped(pipeline):
    _ingest(pipeline, user_id="u1")
    assert pipeline.query(user_id="u2", question="HbA1c").sources == []


def test_delete_removes_from_queries(pipeline):
    _ingest(pipeline)
    assert pipeline.delete("u1", "lab-1") is True
    assert pipeline.query(user_id="u1", question="HbA1c").sources == []
