"""Tests for the per-user FAISS store: ingest, isolation, deletion and persistence."""

from langchain_core.documents import Document

from app.llm.mock import HashEmbeddings
from app.rag import vector_store as vs_module
from app.rag.vector_store import FaissVectorStore


def _docs(user_id: str, document_id: str, texts: list[str]) -> list[Document]:
    metadata = {"user_id": user_id, "document_id": document_id, "title": document_id, "page": 1}
    return [Document(page_content=t, metadata=dict(metadata)) for t in texts]


def test_add_and_search_returns_relevant_chunk(vector_store):
    vector_store.add_document(
        "alice", "lipids", _docs("alice", "lipids", ["LDL cholesterol 162 mg/dL high", "Vitamin D normal"])
    )
    hits = vector_store.search("alice", "What is my LDL cholesterol?", k=1)
    assert hits and "LDL" in hits[0][0].page_content
    assert 0 < hits[0][1] <= 1.0


def test_user_isolation(vector_store):
    vector_store.add_document("alice", "a1", _docs("alice", "a1", ["Alice hemoglobin 10.1 g/dL"]))
    vector_store.add_document("bob", "b1", _docs("bob", "b1", ["Bob hemoglobin 14.2 g/dL"]))

    alice_hits = vector_store.search("alice", "hemoglobin", k=10)
    bob_hits = vector_store.search("bob", "hemoglobin", k=10)
    assert {d.metadata["user_id"] for d, _ in alice_hits} == {"alice"}
    assert {d.metadata["user_id"] for d, _ in bob_hits} == {"bob"}
    assert vector_store.search("carol", "hemoglobin") == []


def test_delete_by_document(vector_store):
    vector_store.add_document("alice", "a1", _docs("alice", "a1", ["glucose 145 mg/dL"]))
    vector_store.add_document("alice", "a2", _docs("alice", "a2", ["glucose fasting test repeat"]))

    assert vector_store.delete_document("alice", "a1") is True
    assert vector_store.delete_document("alice", "a1") is False
    assert {d.metadata["document_id"] for d, _ in vector_store.search("alice", "glucose", k=10)} == {"a2"}
    assert vector_store.list_documents("alice") == ["a2"]


def test_instances_sharing_a_directory_see_each_others_writes(tmp_path):
    """Simulates two replicas/workers mounting the same FAISS volume."""
    pod_a = FaissVectorStore(tmp_path, HashEmbeddings())
    pod_b = FaissVectorStore(tmp_path, HashEmbeddings())
    assert pod_b.list_documents("alice") == []  # pod B caches the empty state first

    pod_a.add_document("alice", "a1", _docs("alice", "a1", ["ferritin 8 ng/mL low"]))
    assert pod_b.list_documents("alice") == ["a1"]

    pod_b.add_document("alice", "a2", _docs("alice", "a2", ["TSH 2.1 normal"]))
    assert sorted(pod_a.list_documents("alice")) == ["a1", "a2"]  # no lost update

    assert pod_a.delete_document("alice", "a2") is True
    assert {d.metadata["document_id"] for d, _ in pod_b.search("alice", "TSH ferritin", k=10)} == {"a1"}


def test_reingest_replaces_chunks(vector_store):
    vector_store.add_document("alice", "a1", _docs("alice", "a1", ["old text one", "old text two"]))
    vector_store.add_document("alice", "a1", _docs("alice", "a1", ["new text"]))
    hits = vector_store.search("alice", "text", k=10)
    assert [d.page_content for d, _ in hits] == ["new text"]


def test_document_filter(vector_store):
    vector_store.add_document("alice", "a1", _docs("alice", "a1", ["thyroid TSH normal"]))
    vector_store.add_document("alice", "a2", _docs("alice", "a2", ["thyroid ultrasound nodule"]))
    hits = vector_store.search("alice", "thyroid", k=10, document_id="a2")
    assert {d.metadata["document_id"] for d, _ in hits} == {"a2"}


def test_persistence_across_instances(tmp_path):
    store = FaissVectorStore(tmp_path / "idx", HashEmbeddings())
    store.add_document("alice", "a1", _docs("alice", "a1", ["persisted creatinine value"]), pages=["full text"])

    reopened = FaissVectorStore(tmp_path / "idx", HashEmbeddings())
    assert reopened.count_documents() == 1
    assert reopened.search("alice", "creatinine", k=1)[0][0].metadata["document_id"] == "a1"
    assert reopened.get_document_text("alice", "a1") == "full text"


def test_unsafe_user_id_is_hashed(tmp_path):
    store = FaissVectorStore(tmp_path / "idx", HashEmbeddings())
    store.add_document("../../etc", "d", _docs("../../etc", "d", ["text"]))
    created = [p.name for p in (tmp_path / "idx").iterdir()]
    assert len(created) == 1 and ".." not in created[0]


def test_numpy_fallback_backend(tmp_path, monkeypatch):
    monkeypatch.setattr(vs_module, "_IndexImpl", vs_module._NumpyIndex)
    store = FaissVectorStore(tmp_path / "np", HashEmbeddings())
    store.add_document("alice", "a1", _docs("alice", "a1", ["ferritin low iron"]))
    store.add_document("alice", "a2", _docs("alice", "a2", ["ferritin repeat test"]))
    store.delete_document("alice", "a1")

    reopened = FaissVectorStore(tmp_path / "np", HashEmbeddings())
    hits = reopened.search("alice", "ferritin", k=5)
    assert [d.metadata["document_id"] for d, _ in hits] == ["a2"]
