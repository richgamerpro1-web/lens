"""64-bit perceptual hash (DCT based) and an in-memory Hamming-distance index."""

from __future__ import annotations

import threading
from dataclasses import dataclass

import numpy as np
from PIL import Image

HASH_BITS = 64
_SIZE = 32
_LOW = 8

# Below this grayscale standard deviation an image is practically a flat colour. Its DCT is
# dominated by noise, so its pHash would "match" any other flat image.
_MIN_CONTRAST = 4.0


def _dct_matrix(n: int) -> np.ndarray:
    k = np.arange(n)[:, None]
    x = np.arange(n)[None, :]
    matrix = np.cos(np.pi * (2 * x + 1) * k / (2 * n)) * np.sqrt(2 / n)
    matrix[0] /= np.sqrt(2)
    return matrix


_DCT = _dct_matrix(_SIZE)


def compute_phash(image: Image.Image) -> int | None:
    """Return the pHash as an unsigned 64-bit int, or None when the image has too little detail."""
    # Reducing first keeps LANCZOS cheap on large inputs without changing the low frequencies.
    gray = image.convert("L").resize((_SIZE, _SIZE), Image.Resampling.LANCZOS, reducing_gap=3.0)
    pixels = np.asarray(gray, dtype=np.float64)
    if pixels.std() < _MIN_CONTRAST:
        return None
    low = (_DCT @ pixels @ _DCT.T)[:_LOW, :_LOW].flatten()
    # The DC term only encodes brightness, so it is left out of the median.
    bits = low > np.median(low[1:])
    bits[0] = False
    return int.from_bytes(np.packbits(bits).tobytes(), "big")


def hamming(a: int, b: int) -> int:
    return (a ^ b).bit_count()


def phash_similarity(distance: int) -> float:
    return 1.0 - distance / HASH_BITS


@dataclass(frozen=True)
class HashHit:
    image_id: str
    distance: int


class PHashIndex:
    """Vectorised linear scan. One million hashes occupy 8 MB and scan in milliseconds."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._ids: list[str] = []
        self._position: dict[str, int] = {}
        self._hashes = np.zeros(1024, dtype=np.uint64)

    def __len__(self) -> int:
        return len(self._ids)

    def add(self, image_id: str, value: int) -> None:
        with self._lock:
            position = self._position.get(image_id)
            if position is None:
                position = len(self._ids)
                if position == len(self._hashes):
                    self._hashes = np.concatenate([self._hashes, np.zeros_like(self._hashes)])
                self._ids.append(image_id)
                self._position[image_id] = position
            self._hashes[position] = np.uint64(value)

    def remove(self, image_id: str) -> None:
        with self._lock:
            position = self._position.pop(image_id, None)
            if position is None:
                return
            last_id = self._ids.pop()
            if last_id != image_id:  # Move the last entry into the gap.
                self._hashes[position] = self._hashes[len(self._ids)]
                self._ids[position] = last_id
                self._position[last_id] = position

    def search(self, value: int, max_distance: int) -> list[HashHit]:
        with self._lock:
            count = len(self._ids)
            distances = np.bitwise_count(self._hashes[:count] ^ np.uint64(value))
            matches = np.flatnonzero(distances <= max_distance)
            hits = [HashHit(self._ids[i], int(distances[i])) for i in matches]
        return sorted(hits, key=lambda hit: hit.distance)
