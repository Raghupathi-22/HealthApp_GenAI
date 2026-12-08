"""Document endpoints: ingest (multipart), delete and structured analysis."""

from __future__ import annotations

from fastapi import APIRouter, Depends, File, Form, Query, Response, UploadFile, status

from app.api.deps import get_container
from app.core.errors import DocumentProcessingError
from app.core.security import Principal, ensure_user_scope, require_auth
from app.schemas.documents import AnalyzeRequest, IngestResponse, ReportAnalysis
from app.services.container import ServiceContainer

router = APIRouter(prefix="/ai/v1/documents", tags=["documents"])


@router.post("/ingest", response_model=IngestResponse)
def ingest_document(
    file: UploadFile = File(...),
    user_id: str = Form(..., min_length=1, max_length=128),
    document_id: str = Form(..., min_length=1, max_length=128),
    title: str = Form("", max_length=255),
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> IngestResponse:
    """Extract text, chunk, embed and index an uploaded PDF/text/image for a user."""
    ensure_user_scope(principal, user_id)
    limit = container.settings.max_upload_bytes
    data = file.file.read(limit + 1)
    if len(data) > limit:
        raise DocumentProcessingError(f"File exceeds {container.settings.max_upload_mb} MB limit")
    result = container.pipeline.ingest(
        user_id=user_id,
        document_id=document_id,
        title=title or file.filename or document_id,
        data=data,
        filename=file.filename or "upload",
        content_type=file.content_type,
    )
    return IngestResponse(document_id=result.document_id, chunks=result.chunks, pages=result.pages)


@router.delete("/{document_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_document(
    document_id: str,
    user_id: str = Query(..., min_length=1, max_length=128),
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> Response:
    """Remove a document's vectors (idempotent: 204 even if it was not indexed)."""
    ensure_user_scope(principal, user_id)
    container.pipeline.delete(user_id, document_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/{document_id}/analyze", response_model=ReportAnalysis)
def analyze_document(
    document_id: str,
    body: AnalyzeRequest,
    principal: Principal = Depends(require_auth),
    container: ServiceContainer = Depends(get_container),
) -> ReportAnalysis:
    """Return a structured analysis (summary, findings, abnormal values, risk level)."""
    ensure_user_scope(principal, body.user_id)
    return container.analyzer.analyze(body.user_id, document_id)
