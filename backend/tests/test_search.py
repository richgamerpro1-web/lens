"""Exact and similar matching, filters, sorting and paging, with the real CLIP model."""

import pytest
from conftest import LINKS, encode, index, photo, search
from PIL import Image, ImageOps


def matches(response) -> dict[str, dict]:
    assert response.status_code == 200, response.text
    return {item["image"]["id"]: item for item in response.json()["items"]}


@pytest.mark.parametrize(
    "edit",
    [
        pytest.param(lambda im: encode(im), id="identical"),
        pytest.param(lambda im: encode(im.resize((im.width // 3, im.height // 3))), id="smaller"),
        pytest.param(lambda im: encode(im.resize((im.width * 2, im.height * 2))), id="larger"),
        pytest.param(lambda im: encode(im, quality=20), id="jpeg-quality-20"),
        pytest.param(lambda im: encode(im, "WEBP", quality=40), id="webp-quality-40"),
        pytest.param(lambda im: encode(im, "PNG"), id="png"),
        pytest.param(lambda im: encode(im.point(lambda v: min(255, int(v * 1.2)))), id="brighter"),
    ],
)
def test_exact_match_survives_light_edits(filled, edit):
    found = matches(search(filled, edit(photo("chelsea"))))
    hit = found[filled.ids["chelsea"]]
    assert hit["match_type"] == "exact"
    assert hit["score_kind"] == "phash_similarity"
    assert hit["score"] >= 1 - 10 / 64
    assert filled.ids["coffee"] not in found
    assert filled.ids["rocket"] not in found


def test_similar_match_finds_a_visually_related_image(filled):
    """A mirrored crop defeats the pHash, so only CLIP can connect it to the original."""
    query = ImageOps.mirror(photo("chelsea")).crop((40, 30, 420, 280))
    found = matches(search(filled, encode(query)))
    hit = found[filled.ids["chelsea"]]
    assert hit["match_type"] == "similar"
    assert hit["score_kind"] == "cosine_similarity"
    assert 0.65 <= hit["score"] <= 1
    assert set(found) == {filled.ids["chelsea"]}


def test_unrelated_image_returns_nothing(filled):
    body = search(filled, encode(photo("astronaut"))).json()
    assert body["items"] == []
    assert body["total"] == 0


def test_empty_index_reports_status_instead_of_fake_results(client):
    body = search(client, encode(photo("chelsea"))).json()
    assert body["items"] == []
    assert len(body["platforms"]) == 5
    for status in body["platforms"][:3]:
        assert status["automatic_search_available"] is False
        assert "belum tersedia" in status["automatic_search_message"]
    assert "bukan probabilitas" in body["score_note"]


def test_threshold_controls_similar_matches(filled):
    data = encode(photo("astronaut"))
    everything = search(filled, data, similar_threshold="0").json()
    assert everything["counts"]["similar"] == 3
    scores = [item["score"] for item in everything["items"]]
    assert scores == sorted(scores, reverse=True)
    assert search(filled, data, similar_threshold="0.99").json()["total"] == 0


def test_exact_distance_controls_exact_matches(filled):
    query = encode(photo("chelsea").resize((90, 60)), quality=10)
    loose = matches(search(filled, query, exact_max_distance="16"))
    assert loose[filled.ids["chelsea"]]["match_type"] == "exact"


def test_flat_images_do_not_match_each_other_by_hash(client):
    index(client, encode(Image.new("RGB", (300, 300), "navy")))
    body = search(client, encode(Image.new("RGB", (300, 300), "gold"))).json()
    assert body["counts"]["exact"] == 0


def test_filters_sorting_and_counts(filled):
    first = search(filled, encode(photo("chelsea")), similar_threshold="0").json()
    url = f"/search/{first['search_id']}"
    assert first["counts"] == {
        "all": 3, "threads": 1, "x": 1, "tiktok": 1, "bluesky": 0, "mastodon": 0,
        "exact": 1, "similar": 2, "topic": 0,
    }
    for platform in ("threads", "x", "tiktok"):
        items = filled.get(url, params={"platform": platform}).json()["items"]
        assert [i["image"]["platform"] for i in items] == [platform]
    exact = filled.get(url, params={"match": "exact"}).json()
    assert [i["match_type"] for i in exact["items"]] == ["exact"]
    assert exact["counts"]["threads"] == 0  # Counts respect the active match filter.
    similar = filled.get(url, params={"match": "similar", "platform": "x"}).json()
    assert similar["items"] == [] and similar["total"] == 0

    best_first = [i["image"]["id"] for i in filled.get(url).json()["items"]]
    worst_first = filled.get(url, params={"sort": "similarity_asc"}).json()["items"]
    assert best_first[0] == filled.ids["chelsea"]
    assert [i["image"]["id"] for i in worst_first] == best_first[::-1]


def test_pagination_covers_every_result_once(filled):
    first = search(filled, encode(photo("chelsea")), similar_threshold="0", page_size="2").json()
    assert (len(first["items"]), first["total"]) == (2, 3)
    second = filled.get(
        f"/search/{first['search_id']}", params={"page": 2, "page_size": 2}
    ).json()
    ids = [i["image"]["id"] for i in first["items"] + second["items"]]
    assert len(set(ids)) == 3


def test_search_by_link_of_an_indexed_post(filled):
    """Needs no platform API: the post is already in the collection. Tracking text is ignored."""
    response = filled.post("/search", data={"post_url": LINKS["x"] + "?s=20&t=abc"})
    body = response.json()
    assert body["query_kind"] == "post_url"
    assert matches(response)[filled.ids["chelsea"]]["score"] == 1


def test_search_by_unknown_link_explains_that_import_is_unavailable(filled):
    response = filled.post("/search", data={"post_url": "https://x.com/nasa/status/12345"})
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "import_unavailable"


def test_search_needs_exactly_one_query(client):
    assert client.post("/search").status_code == 422
    both = search(client, encode(photo("rocket")), post_url=LINKS["x"])
    assert both.json()["error"]["code"] == "validation_error"
