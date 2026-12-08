"""Tests for the unauthenticated health endpoint."""

from conftest import LAB_REPORT


def test_health_ok(client):
    response = client.get("/health")
    assert response.status_code == 200
    body = response.json()
    assert body == {"status": "ok", "provider": "mock", "index_documents": 0}
    assert response.headers.get("X-Request-Id")


def test_health_counts_indexed_documents(client, auth_headers):
    client.post(
        "/ai/v1/documents/ingest",
        headers=auth_headers,
        data={"user_id": "u1", "document_id": "d1", "title": "Labs"},
        files={"file": ("labs.txt", LAB_REPORT.encode(), "text/plain")},
    )
    assert client.get("/health").json()["index_documents"] == 1


def test_request_id_is_propagated(client):
    response = client.get("/health", headers={"X-Request-Id": "abc-123"})
    assert response.headers["X-Request-Id"] == "abc-123"
