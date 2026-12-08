"""Ingest the sample lab report and run a RAG query + analysis against a running AI service.

Usage (service running on localhost:8000)::

    python scripts/ingest_sample.py --base-url http://localhost:8000 --api-key dev-internal-key

Only uses the Python standard library so it runs anywhere.
"""

from __future__ import annotations

import argparse
import json
import uuid
import urllib.request
from pathlib import Path

SAMPLE = Path(__file__).resolve().parent.parent / "sample_data" / "sample_lab_report.txt"


def _request(url: str, api_key: str, data: bytes, content_type: str) -> dict:
    """POST raw bytes and decode the JSON response."""
    req = urllib.request.Request(
        url, data=data, method="POST", headers={"X-Internal-Api-Key": api_key, "Content-Type": content_type}
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        return json.loads(resp.read())


def _multipart(fields: dict[str, str], file_name: str, file_bytes: bytes) -> tuple[bytes, str]:
    """Encode a multipart/form-data body by hand (no third-party deps)."""
    boundary = uuid.uuid4().hex
    parts = []
    for key, value in fields.items():
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    parts.append(
        f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{file_name}"\r\n'
        "Content-Type: text/plain\r\n\r\n".encode()
        + file_bytes
        + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode())
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def main() -> None:
    """Ingest -> query -> analyze, printing each response."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://localhost:8000")
    parser.add_argument("--api-key", default="dev-internal-key")
    parser.add_argument("--user-id", default="00000000-0000-0000-0000-000000000001")
    parser.add_argument("--document-id", default="sample-lab-report")
    args = parser.parse_args()

    body, ctype = _multipart(
        {"user_id": args.user_id, "document_id": args.document_id, "title": "Sample lab report"},
        SAMPLE.name,
        SAMPLE.read_bytes(),
    )
    print("INGEST:", _request(f"{args.base_url}/ai/v1/documents/ingest", args.api_key, body, ctype))

    query = {"user_id": args.user_id, "question": "What are my cholesterol results?", "top_k": 3}
    print("QUERY:", json.dumps(_request(
        f"{args.base_url}/ai/v1/rag/query", args.api_key, json.dumps(query).encode(), "application/json"
    ), indent=2))

    analyze = {"user_id": args.user_id}
    print("ANALYZE:", json.dumps(_request(
        f"{args.base_url}/ai/v1/documents/{args.document_id}/analyze",
        args.api_key,
        json.dumps(analyze).encode(),
        "application/json",
    ), indent=2))


if __name__ == "__main__":
    main()
