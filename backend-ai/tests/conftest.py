"""Shared pytest fixtures: isolated settings (tmp FAISS dir), app/client, auth helpers, PDF builder."""

from __future__ import annotations

import base64
import time

import jwt
import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings
from app.llm.mock import HashEmbeddings, MockChatModel
from app.main import create_app
from app.rag.pipeline import RAGPipeline
from app.rag.retriever import Retriever
from app.rag.vector_store import FaissVectorStore

API_KEY = "test-internal-key"
JWT_SECRET = base64.b64encode(b"x" * 48).decode()

LAB_REPORT = """City Diagnostics Laboratory
Patient: Jane Doe   Date: 2026-11-20
COMPLETE BLOOD COUNT
Hemoglobin: 10.1 g/dL (12.0 - 15.5)
WBC: 7.2 x10^3/uL (4.0 - 11.0)
Platelets: 250 x10^3/uL (150 - 450)
METABOLIC PANEL
Fasting Glucose: 145 mg/dL (70 - 99)
HbA1c: 7.1 % (4.0 - 5.6)
LDL Cholesterol: 162 mg/dL (< 100)
HDL Cholesterol: 52 mg/dL (> 40)
TSH: 2.1 mIU/L (0.4 - 4.0)
Impression: Mild anemia and elevated blood sugar suggestive of diabetes. Elevated LDL cholesterol.
"""


def make_pdf(pages: list[list[str]]) -> bytes:
    """Build a minimal valid PDF (Helvetica text, one list of lines per page) without extra libraries."""
    objects: dict[int, bytes] = {}
    page_ids = [4 + 2 * i for i in range(len(pages))]
    objects[1] = b"<< /Type /Catalog /Pages 2 0 R >>"
    kids = " ".join(f"{pid} 0 R" for pid in page_ids)
    objects[2] = f"<< /Type /Pages /Kids [{kids}] /Count {len(pages)} >>".encode()
    objects[3] = b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    for pid, lines in zip(page_ids, pages, strict=True):
        ops = ["BT", "/F1 11 Tf", "14 TL", "50 750 Td"]
        for line in lines:
            escaped = line.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
            ops.append(f"({escaped}) Tj T*")
        ops.append("ET")
        stream = "\n".join(ops).encode("latin-1")
        objects[pid] = (
            f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
            f"/Resources << /Font << /F1 3 0 R >> >> /Contents {pid + 1} 0 R >>"
        ).encode()
        objects[pid + 1] = f"<< /Length {len(stream)} >>\nstream\n".encode() + stream + b"\nendstream"
    out = bytearray(b"%PDF-1.4\n")
    offsets: dict[int, int] = {}
    for oid in sorted(objects):
        offsets[oid] = len(out)
        out += f"{oid} 0 obj\n".encode() + objects[oid] + b"\nendobj\n"
    xref = len(out)
    size = max(objects) + 1
    out += f"xref\n0 {size}\n0000000000 65535 f \n".encode()
    for oid in range(1, size):
        out += f"{offsets[oid]:010d} 00000 n \n".encode()
    out += f"trailer\n<< /Size {size} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    return bytes(out)


def make_token(user_id: str, *, role: str = "PATIENT", token_type: str = "access", ttl: int = 600) -> str:
    """Create an HS256 JWT exactly like the Java API would."""
    now = int(time.time())
    claims = {
        "sub": user_id, "email": "demo@healthai.com", "role": role, "type": token_type, "iat": now, "exp": now + ttl
    }
    return jwt.encode(claims, base64.b64decode(JWT_SECRET), algorithm="HS256")


@pytest.fixture
def settings(tmp_path) -> Settings:
    """Offline settings with a temporary FAISS directory."""
    return Settings(
        ai_provider="mock",
        faiss_index_dir=str(tmp_path / "faiss"),
        internal_api_key=API_KEY,
        jwt_secret=JWT_SECRET,
        chunk_size=300,
        chunk_overlap=50,
        rag_top_k=4,
        s3_bucket=None,
        log_level="WARNING",
    )


@pytest.fixture
def app(settings):
    """A fresh FastAPI app per test."""
    return create_app(settings)


@pytest.fixture
def client(app):
    """TestClient (runs lifespan)."""
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def auth_headers() -> dict[str, str]:
    """Internal service-to-service headers."""
    return {"X-Internal-Api-Key": API_KEY}


@pytest.fixture
def vector_store(tmp_path) -> FaissVectorStore:
    """Vector store backed by deterministic hash embeddings."""
    return FaissVectorStore(tmp_path / "vs", HashEmbeddings())


@pytest.fixture
def pipeline(settings, vector_store) -> RAGPipeline:
    """RAG pipeline wired with the mock LLM."""
    return RAGPipeline(settings, MockChatModel(), vector_store, Retriever(vector_store, top_k=4))
