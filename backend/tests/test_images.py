"""Upload validation, storage, deletion, privacy and access control."""

import io

import pytest
from conftest import LINKS, encode, index, photo, search
from PIL import Image


def error_code(response) -> str:
    return response.json()["error"]["code"]


def stored_files(client):
    return sorted((client.app.state.service.settings.data_dir / "images").iterdir())


@pytest.mark.parametrize("fmt", ["JPEG", "PNG", "WEBP"])
def test_accepts_supported_formats(client, fmt):
    data = encode(photo("coffee"), fmt)
    assert index(client, data).json()["created"] == 1
    assert search(client, data).json()["counts"]["exact"] == 1


@pytest.mark.parametrize("name", ["foto.jpg", "foto.jpeg", "foto.JPG"])
def test_jpg_and_jpeg_names(client, name):
    files = {"file": (name, encode(photo("coffee")), "image/jpeg")}
    assert client.post("/search", files=files).status_code == 200


@pytest.mark.parametrize("fmt", ["GIF", "BMP", "TIFF"])
def test_rejects_other_formats_even_with_a_jpg_name(client, fmt):
    files = {"file": ("foto.jpg", encode(photo("coffee"), fmt), "image/jpeg")}
    response = client.post("/search", files=files)
    assert response.status_code == 415
    assert error_code(response) == "unsupported_format"


@pytest.mark.parametrize(
    ("data", "status"), [(b"", 422), (b"<svg onload=alert(1)>", 415), (b"MZ" * 500, 415)]
)
def test_rejects_non_images(client, data, status):
    assert search(client, data).status_code == status


def test_rejects_truncated_image(client):
    response = search(client, encode(photo("coffee"))[:4000])
    assert response.status_code == 422
    assert error_code(response) == "invalid_image"


def test_rejects_file_over_the_size_limit(make_client):
    client = make_client(max_upload_bytes=30_000)
    slightly_over = encode(photo("coffee"))
    assert 30_000 < len(slightly_over) < 30_000 + 64 * 1024
    for data in (slightly_over, slightly_over + b"\0" * 500_000):
        response = search(client, data)
        assert response.status_code == 413
        assert error_code(response) == "file_too_large"
        assert index(client, data).status_code == 413
    assert stored_files(client) == []


def test_size_limit_applies_without_a_content_length(make_client):
    client = make_client(max_upload_bytes=50_000)

    def chunks():
        yield b'--b\r\nContent-Disposition: form-data; name="file"; filename="a.jpg"\r\n\r\n'
        for _ in range(100):
            yield b"\0" * 10_000

    response = client.post(
        "/search", content=chunks(), headers={"Content-Type": "multipart/form-data; boundary=b"}
    )
    assert response.status_code == 413


def test_rejects_decompression_bomb_before_decoding(client):
    bomb = io.BytesIO()
    Image.new("1", (20_000, 20_000)).save(bomb, "PNG")
    assert len(bomb.getvalue()) < 100_000
    response = search(client, bomb.getvalue())
    assert response.status_code == 413
    assert error_code(response) == "image_dimensions_too_large"


def test_transparency_and_exif_orientation(client):
    upright = photo("chelsea")
    index(client, encode(upright))
    exif = Image.Exif()
    exif[0x0112] = 6  # Rotated by the camera; viewers turn it back.
    sideways = encode(upright.rotate(90, expand=True), exif=exif)
    assert search(client, sideways).json()["counts"]["exact"] == 1

    transparent = Image.new("RGBA", (200, 200), (0, 0, 0, 0))
    assert search(client, encode(transparent, "PNG")).status_code == 200


def test_storing_needs_consent(client):
    response = client.post(
        "/images/index",
        data={"source_url": LINKS["x"]},
        files={"file": ("a.jpg", encode(photo("coffee")))},
    )
    assert error_code(response) == "consent_required"
    assert client.get("/images").json()["total"] == 0


def test_stored_copy_has_no_exif_and_no_public_name(client):
    exif = Image.Exif()
    exif[0x010F] = "SecretCameraMaker"
    item = index(client, encode(photo("coffee"), exif=exif)).json()["items"][0]
    for path in (item["image_path"], item["thumbnail_path"]):
        response = client.get(path)
        assert response.headers["content-type"] == "image/jpeg"
        assert b"SecretCameraMaker" not in response.content
        assert not Image.open(io.BytesIO(response.content)).getexif()
    assert all(path.stat().st_mode & 0o077 == 0 for path in stored_files(client))


def test_search_does_not_store_the_query_image(client):
    search(client, encode(photo("coffee")))
    assert stored_files(client) == []
    assert client.get("/images").json()["total"] == 0


def test_same_image_and_post_is_stored_once(client):
    data = encode(photo("coffee"))
    first, again = index(client, data).json(), index(client, data, LINKS["x"] + "?s=20").json()
    assert (first["created"], again["created"]) == (1, 0)
    assert first["items"][0]["id"] == again["items"][0]["id"]
    assert index(client, data, LINKS["tiktok"]).json()["created"] == 1


@pytest.mark.parametrize(
    "link", ["https://example.com/a", "javascript:alert(1)", "https://x.com/jack", "x", ""]
)
def test_rejects_links_that_are_not_posts(client, link):
    assert index(client, encode(photo("coffee")), link).status_code == 422


def test_rejects_platform_that_contradicts_the_link(client):
    response = index(client, encode(photo("coffee")), LINKS["x"], platform="tiktok")
    assert error_code(response) == "platform_mismatch"


def test_list_images_with_filter_and_pages(filled):
    assert filled.get("/images").json()["total"] == 3
    only = filled.get("/images", params={"platform": "threads"}).json()
    assert [i["id"] for i in only["items"]] == [filled.ids["coffee"]]
    pages = [filled.get("/images", params={"page": p, "page_size": 2}).json() for p in (1, 2)]
    assert [len(p["items"]) for p in pages] == [2, 1]
    assert filled.get("/images", params={"platform": "facebook"}).status_code == 422


def test_delete_removes_every_trace(filled):
    target = filled.ids["chelsea"]
    found = search(filled, encode(photo("chelsea"))).json()
    assert found["total"] == 1
    assert filled.delete(f"/images/{target}").json() == {"deleted": 1}

    assert filled.get(f"/images/{target}/file").status_code == 404
    assert not any(target.replace("-", "") in path.name for path in stored_files(filled))
    assert filled.app.state.service.vectors.get(target) is None
    assert search(filled, encode(photo("chelsea"))).json()["total"] == 0
    assert filled.get(f"/search/{found['search_id']}").json()["items"] == []
    assert filled.delete(f"/images/{target}").status_code == 404


def test_image_ids_cannot_traverse_paths(client):
    assert client.get("/images/..%2F..%2Fsocial_lens.db/file").status_code in (404, 422)
    assert client.delete("/images/not-a-uuid").status_code == 422


def test_api_key_protects_everything_but_health(make_client):
    client = make_client(api_key="rahasia")
    paths = ["/images", "/history", "/stats", "/platforms", "/export/csv"]
    for path in paths:
        assert error_code(client.get(path)) == "unauthorized"
        assert client.get(path, headers={"X-API-Key": "salah"}).status_code == 401
        assert client.get(path, headers={"X-API-Key": "rahasia"}).status_code == 200
    assert search(client, encode(photo("coffee"))).status_code == 401
    assert client.get("/health").json()["auth_required"] is True


def test_unexpected_errors_do_not_leak_details(client, caplog):
    def explode(*_):
        raise RuntimeError("isi rahasia")

    client.app.state.service.stats = explode
    response = client.get("/stats")
    assert response.status_code == 500
    assert "rahasia" not in response.text
    assert "rahasia" not in "".join(
        r.getMessage() for r in caplog.records if r.name == "social_lens"
    )
