"""CLIP ViT-B/32 image embeddings through ONNX Runtime. Runs locally; no image leaves the server."""

from __future__ import annotations

from pathlib import Path
from typing import Protocol

import numpy as np
from PIL import Image

EMBEDDING_SIZE = 512
_INPUT = 224
_MEAN = np.array([0.48145466, 0.4578275, 0.40821073], dtype=np.float32)
_STD = np.array([0.26862954, 0.26130258, 0.27577711], dtype=np.float32)


class Embedder(Protocol):
    name: str

    def embed(self, image: Image.Image) -> np.ndarray: ...


def preprocess(image: Image.Image) -> np.ndarray:
    """Official CLIP preprocessing: bicubic resize of the short edge, centre crop, normalise."""
    image = image.convert("RGB")
    width, height = image.size
    scale = _INPUT / min(width, height)
    size = (max(_INPUT, int(width * scale)), max(_INPUT, int(height * scale)))
    image = image.resize(size, Image.Resampling.BICUBIC)
    left, top = (size[0] - _INPUT) // 2, (size[1] - _INPUT) // 2
    image = image.crop((left, top, left + _INPUT, top + _INPUT))
    pixels = (np.asarray(image, dtype=np.float32) / 255.0 - _MEAN) / _STD
    return pixels.transpose(2, 0, 1)[None]


class ClipEmbedder:
    def __init__(self, model_path: Path, threads: int = 0) -> None:
        import onnxruntime as ort

        if not model_path.is_file():
            raise FileNotFoundError(
                f"CLIP model not found at {model_path}. Run: python scripts/download_model.py"
            )
        options = ort.SessionOptions()
        options.intra_op_num_threads = threads
        self.name = model_path.stem
        self._session = ort.InferenceSession(
            str(model_path), options, providers=["CPUExecutionProvider"]
        )

    def embed(self, image: Image.Image) -> np.ndarray:
        # InferenceSession.run is thread-safe, so concurrent requests can share the session.
        (output, *_) = self._session.run(["image_embeds"], {"pixel_values": preprocess(image)})
        vector = output[0].astype(np.float32)
        return vector / np.linalg.norm(vector)
