"""API tests for document ingest (PDF + text), analyze and delete."""

from conftest import LAB_REPORT, make_pdf


def _ingest(client, headers, content: bytes, filename: str, ctype: str, document_id: str = "doc-1"):
    return client.post(
        "/ai/v1/documents/ingest",
        headers=headers,
        data={"user_id": "user-1", "document_id": document_id, "title": "Blood work"},
        files={"file": (filename, content, ctype)},
    )


def test_ingest_generated_pdf(client, auth_headers):
    pdf = make_pdf([LAB_REPORT.splitlines()[:6], LAB_REPORT.splitlines()[6:]])
    response = _ingest(client, auth_headers, pdf, "labs.pdf", "application/pdf")
    assert response.status_code == 200, response.text
    body = response.json()
    assert body["document_id"] == "doc-1"
    assert body["pages"] == 2
    assert body["chunks"] >= 2
    assert body["status"] == "INDEXED"

    query = client.post(
        "/ai/v1/rag/query", headers=auth_headers, json={"user_id": "user-1", "question": "HbA1c result", "top_k": 2}
    )
    assert query.status_code == 200
    sources = query.json()["sources"]
    assert sources and sources[0]["page"] == 2
    assert set(sources[0]) == {"document_id", "title", "page", "snippet", "score"}


def test_ingest_text_then_analyze_and_delete(client, auth_headers):
    assert _ingest(client, auth_headers, LAB_REPORT.encode(), "labs.txt", "text/plain").status_code == 200

    analysis = client.post("/ai/v1/documents/doc-1/analyze", headers=auth_headers, json={"user_id": "user-1"})
    assert analysis.status_code == 200
    body = analysis.json()
    assert set(body) == {"summary", "findings", "abnormal_values", "recommendations", "risk_level"}
    assert body["risk_level"] == "HIGH"
    names = {v["name"] for v in body["abnormal_values"]}
    assert {"Hemoglobin", "Fasting Glucose", "HbA1c", "LDL Cholesterol"} <= names
    assert set(body["abnormal_values"][0]) == {"name", "value", "reference_range", "severity"}

    delete = client.delete("/ai/v1/documents/doc-1", headers=auth_headers, params={"user_id": "user-1"})
    assert delete.status_code == 204
    missing = client.post("/ai/v1/documents/doc-1/analyze", headers=auth_headers, json={"user_id": "user-1"})
    assert missing.status_code == 404


def test_analyze_other_users_document_is_404(client, auth_headers):
    _ingest(client, auth_headers, LAB_REPORT.encode(), "labs.txt", "text/plain")
    response = client.post("/ai/v1/documents/doc-1/analyze", headers=auth_headers, json={"user_id": "user-2"})
    assert response.status_code == 404


def test_image_upload_is_registered_with_placeholder(client, auth_headers):
    png = b"\x89PNG\r\n\x1a\n" + b"\x00" * 32
    response = _ingest(client, auth_headers, png, "xray.png", "image/png", document_id="img-1")
    assert response.status_code == 200
    assert response.json()["chunks"] == 1


def test_empty_and_binary_uploads_rejected(client, auth_headers):
    assert _ingest(client, auth_headers, b"", "empty.txt", "text/plain").status_code == 422
    assert _ingest(client, auth_headers, b"\x00\x01\x02", "blob.bin", "application/zip").status_code == 415


def test_missing_form_fields_returns_422(client, auth_headers):
    response = client.post(
        "/ai/v1/documents/ingest", headers=auth_headers, files={"file": ("a.txt", b"hello", "text/plain")}
    )
    assert response.status_code == 422
