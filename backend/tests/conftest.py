import io
import os
from dataclasses import replace
from pathlib import Path

import httpx
import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app.clip import ClipEmbedder
from app.config import Settings
from app.main import create_app

PHOTOS = Path(__file__).parent / "photos"
LINKS = {
    "x": "https://x.com/jack/status/20",
    "threads": "https://www.threads.com/@zuck/post/CuXFPIeLLod",
    "tiktok": "https://www.tiktok.com/@scout2015/video/6718335390845095173",
}


@pytest.fixture(scope="session")
def embedder():
    """The real CLIP model. Run scripts/download_model.py first."""
    return ClipEmbedder(Settings().model_path)


def no_network(request: httpx.Request) -> httpx.Response:
    raise AssertionError(f"unexpected external request to {request.url.host}")


@pytest.fixture
def make_client(tmp_path, embedder):
    clients = []

    def make(handler=no_network, **overrides) -> TestClient:
        settings = replace(
            Settings(data_dir=tmp_path / "data", qdrant_url=os.environ.get("TEST_QDRANT_URL")),
            **overrides,
        )
        http = httpx.Client(transport=httpx.MockTransport(handler))
        client = TestClient(create_app(settings, embedder, http), raise_server_exceptions=False)
        client.__enter__()
        if settings.qdrant_url:  # A shared server keeps points between tests.
            store = client.app.state.service.vectors
            store._client.delete_collection(store._collection)
            store.__init__(embedder.name, settings.data_dir / "vectors", settings.qdrant_url)
        clients.append(client)
        return client

    yield make
    for client in clients:
        client.__exit__(None, None, None)


@pytest.fixture
def client(make_client):
    return make_client()


def photo(name: str) -> Image.Image:
    return Image.open(PHOTOS / f"{name}.jpg").convert("RGB")


def encode(image: Image.Image, fmt: str = "JPEG", **options) -> bytes:
    buffer = io.BytesIO()
    image.save(buffer, fmt, **options)
    return buffer.getvalue()


def index(client, data: bytes, link: str = LINKS["x"], **fields):
    return client.post(
        "/images/index",
        data={"source_url": link, "store_consent": "true", **fields},
        files={"file": ("image.bin", data)},
    )


def search(client, data: bytes, **fields):
    return client.post("/search", data=fields, files={"file": ("image.bin", data)})


@pytest.fixture
def filled(client):
    """Three photos on three platforms."""
    ids = {}
    for name, platform in (("chelsea", "x"), ("coffee", "threads"), ("rocket", "tiktok")):
        response = index(client, encode(photo(name)), LINKS[platform])
        assert response.status_code == 200, response.text
        ids[name] = response.json()["items"][0]["id"]
    client.ids = ids
    return client
