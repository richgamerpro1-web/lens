"""Settings, read once from environment variables. Secrets never reach logs or API responses."""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

from .ai import AiProvider, providers_from_env

ROOT = Path(__file__).resolve().parents[1]


def _secret(name: str) -> str | None:
    return os.environ.get(name, "").strip() or None


@dataclass(frozen=True)
class Settings:
    data_dir: Path = ROOT / "data"
    model_path: Path = ROOT / "models" / "vision_model_quantized.onnx"
    api_key: str | None = field(default=None, repr=False)

    max_upload_bytes: int = 10 * 1024 * 1024
    max_pixels: int = 50_000_000

    # Defaults measured with scripts/calibrate.py; see docs/TEST_REPORT.md.
    exact_max_distance: int = 10
    similar_threshold: float = 0.65

    # Empty = embedded Qdrant inside data_dir. Set a URL to use a Qdrant server at scale.
    qdrant_url: str | None = None
    qdrant_api_key: str | None = field(default=None, repr=False)

    x_bearer_token: str | None = field(default=None, repr=False)
    threads_access_token: str | None = field(default=None, repr=False)
    tiktok_access_token: str | None = field(default=None, repr=False)

    # Optional paid provider for platforms without a free search. Never used without this key.
    monid_api_key: str | None = field(default=None, repr=False)
    live_daily_limit: int = 50

    # Vision AIs that suggest keywords. Used only for searches that ask for it (ai_assist).
    ai_providers: tuple[AiProvider, ...] = ()

    @classmethod
    def from_env(cls) -> Settings:
        env = os.environ
        return cls(
            data_dir=Path(env.get("SOCIAL_LENS_DATA_DIR") or cls.data_dir),
            model_path=Path(env.get("SOCIAL_LENS_MODEL_PATH") or cls.model_path),
            api_key=_secret("SOCIAL_LENS_API_KEY"),
            max_upload_bytes=int(float(env.get("SOCIAL_LENS_MAX_UPLOAD_MB") or 10) * 1024 * 1024),
            exact_max_distance=int(
                env.get("SOCIAL_LENS_EXACT_MAX_DISTANCE") or cls.exact_max_distance
            ),
            similar_threshold=float(
                env.get("SOCIAL_LENS_SIMILAR_THRESHOLD") or cls.similar_threshold
            ),
            qdrant_url=env.get("QDRANT_URL") or None,
            qdrant_api_key=_secret("QDRANT_API_KEY"),
            x_bearer_token=_secret("X_BEARER_TOKEN"),
            threads_access_token=_secret("THREADS_ACCESS_TOKEN"),
            tiktok_access_token=_secret("TIKTOK_ACCESS_TOKEN"),
            monid_api_key=_secret("MONID_API_KEY"),
            live_daily_limit=int(
                env.get("SOCIAL_LENS_LIVE_DAILY_LIMIT") or cls.live_daily_limit
            ),
            ai_providers=providers_from_env(env),
        )
