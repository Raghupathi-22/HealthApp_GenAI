"""Turn uploaded bytes (PDF, text, image) into a list of page texts.

* PDF  -> ``pypdf`` text extraction, one entry per page.
* Text -> UTF-8 decode (``.txt``, ``.csv``, ``.md``, ``text/*``), single page.
* Image (PNG/JPG) -> no OCR in this service; a short descriptive placeholder page
  is produced so the document is still registered. (Production option: Amazon
  Textract or Claude 3 vision via Bedrock.)
"""

from __future__ import annotations

import io
import logging
from dataclasses import dataclass, field

from pypdf import PdfReader
from pypdf.errors import PdfReadError

from app.core.errors import DocumentProcessingError, UnsupportedFileTypeError

PDF_TYPES = {"application/pdf", "application/x-pdf"}
IMAGE_TYPES = {"image/png", "image/jpeg", "image/jpg"}
TEXT_EXTENSIONS = (".txt", ".md", ".csv", ".json")
IMAGE_EXTENSIONS = (".png", ".jpg", ".jpeg")

logging.getLogger("pypdf").setLevel(logging.ERROR)


@dataclass
class LoadedDocument:
    """Extracted text of a document: ``pages[i]`` is the text of page ``i + 1``."""

    filename: str
    content_type: str
    pages: list[str] = field(default_factory=list)
    kind: str = "text"

    @property
    def page_count(self) -> int:
        """Number of pages (1 for text / image files)."""
        return len(self.pages)

    @property
    def has_text(self) -> bool:
        """True when at least one page contains non-whitespace text."""
        return any(p.strip() for p in self.pages)


def detect_kind(filename: str, content_type: str | None, data: bytes) -> str:
    """Classify the upload as ``pdf``, ``image`` or ``text`` (magic bytes win)."""
    name = (filename or "").lower()
    ctype = (content_type or "").lower().split(";")[0].strip()
    if data[:5] == b"%PDF-" or ctype in PDF_TYPES or name.endswith(".pdf"):
        return "pdf"
    if data[:8] == b"\x89PNG\r\n\x1a\n" or data[:3] == b"\xff\xd8\xff":
        return "image"
    if ctype in IMAGE_TYPES or name.endswith(IMAGE_EXTENSIONS):
        return "image"
    if ctype.startswith("text/") or name.endswith(TEXT_EXTENSIONS) or ctype in {"", "application/octet-stream"}:
        return "text"
    raise UnsupportedFileTypeError(f"Unsupported file type: {ctype or name}")


def extract_pdf_pages(data: bytes) -> list[str]:
    """Extract text from every page of a PDF."""
    try:
        reader = PdfReader(io.BytesIO(data))
        if reader.is_encrypted:
            reader.decrypt("")
        return [(page.extract_text() or "").strip() for page in reader.pages]
    except (PdfReadError, ValueError, KeyError, TypeError) as exc:
        raise DocumentProcessingError(f"Could not read PDF: {exc}") from exc


def load_document(data: bytes, filename: str, content_type: str | None = None) -> LoadedDocument:
    """Load an upload into a :class:`LoadedDocument` (raises on empty/unsupported input)."""
    if not data:
        raise DocumentProcessingError("Uploaded file is empty")
    kind = detect_kind(filename, content_type, data)
    ctype = content_type or "application/octet-stream"

    if kind == "pdf":
        pages = extract_pdf_pages(data)
    elif kind == "image":
        pages = [
            f"Image report '{filename}' was uploaded. Automatic text extraction (OCR) is not "
            "enabled for images, so its contents are not searchable. Ask your doctor to review it."
        ]
    else:
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError:
            text = data.decode("latin-1")
        if "\x00" in text:
            raise UnsupportedFileTypeError("Binary file is not supported")
        pages = [text.strip()]

    doc = LoadedDocument(filename=filename, content_type=ctype, pages=pages, kind=kind)
    if not doc.has_text:
        raise DocumentProcessingError("No extractable text found (scanned PDFs need OCR)")
    return doc
