"""Per-user FAISS vector store with JSON metadata, deletion and optional S3 snapshots.

Design (why not ``langchain_community.vectorstores.FAISS``?):

* **Isolation** - every user has a separate index directory
  ``FAISS_INDEX_DIR/<user_key>/`` so one user's search can never touch another
  user's vectors; results are *additionally* filtered on ``user_id`` metadata.
* **No pickle** - metadata is stored as JSON (LangChain's FAISS wrapper pickles
  its docstore, which is unsafe to load from a shared bucket).
* **Cosine similarity** - vectors are L2-normalised and stored in an
  ``IndexIDMap2(IndexFlatIP)`` so scores are cosine similarities in [-1, 1] and
  chunks can be removed by id.
* **Thread-safe** - a lock per user plus a registry lock (uvicorn runs sync
  endpoints in a thread pool).
* **Multi-process safe** - several workers/replicas may share ``FAISS_INDEX_DIR``:
  writes take an exclusive ``flock`` on the user's directory and re-read the
  latest store first, and readers reload when ``store.json`` changed on disk.
* If ``faiss`` cannot be imported, a NumPy brute-force index with the same
  interface is used automatically.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import threading
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass, field
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import numpy as np
from langchain_core.documents import Document
from langchain_core.embeddings import Embeddings

from app.core.logging import get_logger

try:  # pragma: no cover - exercised implicitly depending on the platform
    import faiss

    FAISS_AVAILABLE = True
except ImportError:  # pragma: no cover
    faiss = None
    FAISS_AVAILABLE = False

try:  # POSIX only (containers); on Windows dev machines an in-process lock is used instead.
    import fcntl
except ImportError:  # pragma: no cover
    fcntl = None

logger = get_logger(__name__)

INDEX_FILE = "index.faiss"
NUMPY_FILE = "index.npz"
STORE_FILE = "store.json"
LOCK_FILE = ".lock"
_SAFE_USER_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")


def _normalize(vectors: np.ndarray) -> np.ndarray:
    """L2-normalise rows so inner product == cosine similarity."""
    norms = np.linalg.norm(vectors, axis=1, keepdims=True)
    norms[norms == 0] = 1.0
    return (vectors / norms).astype("float32")


class _FaissIndex:
    """FAISS exact inner-product index addressable by int64 ids."""

    def __init__(self, dim: int) -> None:
        self.dim = dim
        self.index = faiss.IndexIDMap2(faiss.IndexFlatIP(dim))

    def add(self, ids: list[int], vectors: np.ndarray) -> None:
        self.index.add_with_ids(vectors, np.asarray(ids, dtype="int64"))

    def remove(self, ids: list[int]) -> None:
        if ids:
            self.index.remove_ids(np.asarray(ids, dtype="int64"))

    def search(self, vector: np.ndarray, k: int) -> list[tuple[int, float]]:
        if self.index.ntotal == 0:
            return []
        scores, ids = self.index.search(vector, min(k, self.index.ntotal))
        return [(int(i), float(s)) for i, s in zip(ids[0], scores[0], strict=False) if i != -1]

    @property
    def size(self) -> int:
        return int(self.index.ntotal)

    def save(self, directory: Path) -> None:
        faiss.write_index(self.index, str(directory / INDEX_FILE))

    @classmethod
    def load(cls, directory: Path, dim: int) -> _FaissIndex:
        obj = cls(dim)
        obj.index = faiss.read_index(str(directory / INDEX_FILE))
        return obj


class _NumpyIndex:
    """Brute-force cosine index used only when faiss is unavailable."""

    def __init__(self, dim: int) -> None:
        self.dim = dim
        self.ids = np.zeros((0,), dtype="int64")
        self.vectors = np.zeros((0, dim), dtype="float32")

    def add(self, ids: list[int], vectors: np.ndarray) -> None:
        self.ids = np.concatenate([self.ids, np.asarray(ids, dtype="int64")])
        self.vectors = np.vstack([self.vectors, vectors])

    def remove(self, ids: list[int]) -> None:
        keep = ~np.isin(self.ids, np.asarray(ids, dtype="int64"))
        self.ids, self.vectors = self.ids[keep], self.vectors[keep]

    def search(self, vector: np.ndarray, k: int) -> list[tuple[int, float]]:
        if len(self.ids) == 0:
            return []
        scores = self.vectors @ vector[0]
        order = np.argsort(-scores)[:k]
        return [(int(self.ids[i]), float(scores[i])) for i in order]

    @property
    def size(self) -> int:
        return len(self.ids)

    def save(self, directory: Path) -> None:
        np.savez(directory / NUMPY_FILE, ids=self.ids, vectors=self.vectors)

    @classmethod
    def load(cls, directory: Path, dim: int) -> _NumpyIndex:
        obj = cls(dim)
        data = np.load(directory / NUMPY_FILE)
        obj.ids, obj.vectors = data["ids"], data["vectors"]
        return obj


_IndexImpl = _FaissIndex if FAISS_AVAILABLE else _NumpyIndex


@dataclass
class _UserIndex:
    """In-memory state of one user's index: vectors + chunk records + document registry."""

    dim: int | None = None
    index: Any = None
    records: dict[int, dict[str, Any]] = field(default_factory=dict)
    documents: dict[str, dict[str, Any]] = field(default_factory=dict)
    next_id: int = 1
    lock: threading.RLock = field(default_factory=threading.RLock)
    # mtime_ns of store.json when this state was loaded/persisted (None = nothing on disk).
    store_mtime: int | None = None


class FaissVectorStore:
    """Thread-safe manager of per-user vector indexes persisted to disk (and optionally S3)."""

    def __init__(self, index_dir: str | Path, embeddings: Embeddings, s3_bucket: str | None = None) -> None:
        self.index_dir = Path(index_dir)
        self.index_dir.mkdir(parents=True, exist_ok=True)
        self.embeddings = embeddings
        self.s3_bucket = s3_bucket
        self._users: dict[str, _UserIndex] = {}
        self._registry_lock = threading.Lock()
        self._write_lock = threading.Lock()
        self.backend = "faiss" if FAISS_AVAILABLE else "numpy"

    # ------------------------------------------------------------------ helpers
    @staticmethod
    def user_key(user_id: str) -> str:
        """Filesystem-safe directory name for a user (prevents path traversal)."""
        if _SAFE_USER_RE.match(user_id):
            return user_id
        return hashlib.sha256(user_id.encode("utf-8")).hexdigest()[:32]

    def _user_dir(self, user_id: str) -> Path:
        return self.index_dir / self.user_key(user_id)

    def _store_mtime(self, user_id: str) -> int | None:
        try:
            return (self._user_dir(user_id) / STORE_FILE).stat().st_mtime_ns
        except OSError:
            return None

    def _get_user(self, user_id: str) -> _UserIndex:
        """Return the cached user index, (re)loading it when missing or changed on disk by another process."""
        with self._registry_lock:
            state = self._users.get(user_id)
            if state is None or state.store_mtime != self._store_mtime(user_id):
                state = self._load(user_id)
                self._users[user_id] = state
            return state

    @contextmanager
    def _exclusive(self, user_id: str) -> Iterator[None]:
        """Serialise writers for one user across threads, workers and pods sharing the index volume."""
        directory = self._user_dir(user_id)
        directory.mkdir(parents=True, exist_ok=True)
        with self._write_lock, open(directory / LOCK_FILE, "a+") as handle:
            if fcntl is not None:
                fcntl.flock(handle, fcntl.LOCK_EX)
            try:
                yield
            finally:
                if fcntl is not None:
                    fcntl.flock(handle, fcntl.LOCK_UN)

    def _load(self, user_id: str) -> _UserIndex:
        directory = self._user_dir(user_id)
        if not (directory / STORE_FILE).exists() and self.s3_bucket:
            self._download_snapshot(user_id, directory)
        store_path = directory / STORE_FILE
        if not store_path.exists():
            return _UserIndex()
        mtime = store_path.stat().st_mtime_ns
        meta = json.loads(store_path.read_text(encoding="utf-8"))
        state = _UserIndex(
            dim=meta.get("dim"),
            records={int(k): v for k, v in meta.get("records", {}).items()},
            documents=meta.get("documents", {}),
            next_id=int(meta.get("next_id", 1)),
            store_mtime=mtime,
        )
        if state.dim:
            try:
                state.index = _IndexImpl.load(directory, state.dim)
            except Exception:  # noqa: BLE001 - corrupted/missing index -> rebuild from records
                logger.warning("Rebuilding vector index from stored chunks", extra={"user_key": directory.name})
                state.index = _IndexImpl(state.dim)
                self._reembed(state)
        return state

    def _reembed(self, state: _UserIndex) -> None:
        if not state.records:
            return
        ids = list(state.records)
        vectors = self._embed_documents([state.records[i]["text"] for i in ids])
        state.index.add(ids, vectors)

    def _persist(self, user_id: str, state: _UserIndex) -> None:
        """Atomically write index + metadata; push an S3 snapshot when configured."""
        directory = self._user_dir(user_id)
        directory.mkdir(parents=True, exist_ok=True)
        if state.index is not None:
            state.index.save(directory)
        payload = {
            "user_id": user_id,
            "dim": state.dim,
            "backend": self.backend,
            "next_id": state.next_id,
            "documents": state.documents,
            "records": {str(k): v for k, v in state.records.items()},
        }
        tmp = directory / (STORE_FILE + ".tmp")
        tmp.write_text(json.dumps(payload), encoding="utf-8")
        os.replace(tmp, directory / STORE_FILE)
        state.store_mtime = self._store_mtime(user_id)
        if self.s3_bucket:
            self._upload_snapshot(user_id, directory)

    def _embed_documents(self, texts: list[str]) -> np.ndarray:
        return _normalize(np.asarray(self.embeddings.embed_documents(texts), dtype="float32"))

    def _embed_query(self, text: str) -> np.ndarray:
        return _normalize(np.asarray([self.embeddings.embed_query(text)], dtype="float32"))

    # ------------------------------------------------------------------ S3
    def _s3_prefix(self, user_id: str) -> str:
        return f"faiss-index/{self.user_key(user_id)}/"

    def _upload_snapshot(self, user_id: str, directory: Path) -> None:
        try:
            import boto3

            s3 = boto3.client("s3")
            for file in directory.iterdir():
                if file.is_file() and not file.name.endswith(".tmp") and file.name != LOCK_FILE:
                    s3.upload_file(str(file), self.s3_bucket, self._s3_prefix(user_id) + file.name)
        except Exception:  # noqa: BLE001 - snapshots are best-effort
            logger.exception("S3 snapshot upload failed")

    def _download_snapshot(self, user_id: str, directory: Path) -> None:
        try:
            import boto3

            s3 = boto3.client("s3")
            listing = s3.list_objects_v2(Bucket=self.s3_bucket, Prefix=self._s3_prefix(user_id))
            contents = listing.get("Contents", [])
            if contents:
                directory.mkdir(parents=True, exist_ok=True)
            for obj in contents:
                name = obj["Key"].rsplit("/", 1)[-1]
                if name in {INDEX_FILE, NUMPY_FILE, STORE_FILE}:
                    s3.download_file(self.s3_bucket, obj["Key"], str(directory / name))
        except Exception:  # noqa: BLE001
            logger.exception("S3 snapshot download failed")

    # ------------------------------------------------------------------ public API
    def add_document(
        self,
        user_id: str,
        document_id: str,
        chunks: list[Document],
        *,
        title: str = "",
        pages: list[str] | None = None,
    ) -> int:
        """Index the chunks of a document (replacing any previous version). Returns chunk count."""
        if not chunks:
            return 0
        vectors = self._embed_documents([c.page_content for c in chunks])
        # Re-read the latest on-disk state under the exclusive lock so concurrent writers never lose updates.
        with self._exclusive(user_id):
            state = self._get_user(user_id)
            with state.lock:
                self._remove_document_locked(state, document_id)
                if state.index is None:
                    state.dim = int(vectors.shape[1])
                    state.index = _IndexImpl(state.dim)
                ids = list(range(state.next_id, state.next_id + len(chunks)))
                state.next_id += len(chunks)
                state.index.add(ids, vectors)
                for chunk_id, chunk in zip(ids, chunks, strict=True):
                    metadata = {**chunk.metadata, "user_id": user_id, "document_id": document_id}
                    state.records[chunk_id] = {"text": chunk.page_content, "metadata": metadata}
                state.documents[document_id] = {
                    "title": title,
                    "chunk_ids": ids,
                    "pages": pages or [],
                    "page_count": len(pages or []),
                    "ingested_at": datetime.now(UTC).isoformat(),
                }
                self._persist(user_id, state)
        logger.info("Indexed document", extra={"document_id": document_id, "chunks": len(chunks)})
        return len(chunks)

    def _remove_document_locked(self, state: _UserIndex, document_id: str) -> bool:
        info = state.documents.pop(document_id, None)
        if info is None:
            return False
        chunk_ids = [int(i) for i in info.get("chunk_ids", [])]
        if state.index is not None:
            state.index.remove(chunk_ids)
        for chunk_id in chunk_ids:
            state.records.pop(chunk_id, None)
        return True

    def delete_document(self, user_id: str, document_id: str) -> bool:
        """Remove every chunk of a document. Returns False if it was not indexed."""
        with self._exclusive(user_id):
            state = self._get_user(user_id)
            with state.lock:
                removed = self._remove_document_locked(state, document_id)
                if removed:
                    self._persist(user_id, state)
        return removed

    def search(
        self,
        user_id: str,
        query: str,
        k: int = 4,
        document_id: str | None = None,
        min_score: float | None = None,
    ) -> list[tuple[Document, float]]:
        """Cosine-similarity search restricted to ``user_id`` (and optionally one document)."""
        state = self._get_user(user_id)
        with state.lock:
            if state.index is None or state.index.size == 0:
                return []
            vector = self._embed_query(query)
            fetch = state.index.size if document_id else min(state.index.size, max(k * 4, k))
            results: list[tuple[Document, float]] = []
            for chunk_id, score in state.index.search(vector, fetch):
                record = state.records.get(chunk_id)
                if record is None:
                    continue
                metadata = record["metadata"]
                if metadata.get("user_id") != user_id:
                    continue
                if document_id and metadata.get("document_id") != document_id:
                    continue
                if min_score is not None and score < min_score:
                    continue
                results.append((Document(page_content=record["text"], metadata=dict(metadata)), score))
                if len(results) >= k:
                    break
            return results

    def has_document(self, user_id: str, document_id: str) -> bool:
        """True if the document is indexed for this user."""
        return document_id in self._get_user(user_id).documents

    def get_document_info(self, user_id: str, document_id: str) -> dict[str, Any] | None:
        """Registry entry (title, pages, chunk ids...) or ``None``."""
        info = self._get_user(user_id).documents.get(document_id)
        return dict(info) if info else None

    def get_document_text(self, user_id: str, document_id: str) -> str | None:
        """Full extracted text of a document (pages joined), used for report analysis."""
        info = self.get_document_info(user_id, document_id)
        if info is None:
            return None
        if info.get("pages"):
            return "\n\n".join(info["pages"])
        state = self._get_user(user_id)
        return "\n".join(state.records[i]["text"] for i in info.get("chunk_ids", []) if i in state.records)

    def list_documents(self, user_id: str) -> list[str]:
        """Document ids indexed for a user."""
        return list(self._get_user(user_id).documents)

    def count_documents(self) -> int:
        """Total number of indexed documents across all users (memory + disk)."""
        with self._registry_lock:
            loaded = {self.user_key(u): len(s.documents) for u, s in self._users.items()}
        total = sum(loaded.values())
        if self.index_dir.exists():
            for store in self.index_dir.glob(f"*/{STORE_FILE}"):
                if store.parent.name in loaded:
                    continue
                try:
                    total += len(json.loads(store.read_text(encoding="utf-8")).get("documents", {}))
                except (OSError, ValueError):
                    continue
        return total
