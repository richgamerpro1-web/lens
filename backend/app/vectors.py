"""Qdrant vector store: embedded for a single process, or a Qdrant server for large collections."""

from __future__ import annotations

import threading
from collections.abc import Iterable
from contextlib import nullcontext
from pathlib import Path

import numpy as np
from qdrant_client import QdrantClient, models

from .clip import EMBEDDING_SIZE


class VectorStore:
    def __init__(
        self, model_name: str, path: Path, url: str | None = None, api_key: str | None = None
    ) -> None:
        # Vectors of different models are not comparable, so each model gets its own collection.
        self._collection = f"images_{model_name}"
        if url:
            self._client = QdrantClient(url=url, api_key=api_key, timeout=10)
            self._lock = nullcontext()
        else:
            path.mkdir(parents=True, exist_ok=True, mode=0o700)
            # Embedded mode is not thread-safe by itself; the lock makes it so.
            self._client = QdrantClient(path=str(path), force_disable_check_same_thread=True)
            self._lock = threading.Lock()
        if not self._client.collection_exists(self._collection):
            self._client.create_collection(
                self._collection,
                vectors_config=models.VectorParams(
                    size=EMBEDDING_SIZE, distance=models.Distance.COSINE
                ),
            )

    def count(self) -> int:
        with self._lock:
            return self._client.count(self._collection, exact=True).count

    def upsert(self, image_id: str, vector: np.ndarray) -> None:
        point = models.PointStruct(id=image_id, vector=vector.tolist())
        with self._lock:
            self._client.upsert(self._collection, [point], wait=True)

    def existing(self, image_ids: list[str]) -> set[str]:
        with self._lock:
            points = self._client.retrieve(self._collection, image_ids, with_payload=False)
        return {str(point.id) for point in points}

    def get(self, image_id: str) -> np.ndarray | None:
        with self._lock:
            points = self._client.retrieve(
                self._collection, [image_id], with_payload=False, with_vectors=True
            )
        return np.asarray(points[0].vector, dtype=np.float32) if points else None

    def delete(self, image_ids: Iterable[str]) -> None:
        selector = models.PointIdsList(points=list(image_ids))
        with self._lock:
            self._client.delete(self._collection, selector, wait=True)

    def search(self, vector: np.ndarray, threshold: float, limit: int) -> list[tuple[str, float]]:
        """Return (image id, cosine similarity), best first."""
        with self._lock:
            response = self._client.query_points(
                self._collection,
                query=vector.tolist(),
                limit=limit,
                score_threshold=threshold,
                with_payload=False,
            )
        return [(str(point.id), float(point.score)) for point in response.points]

    def close(self) -> None:
        self._client.close()
