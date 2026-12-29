"""The optional paid search. Monid and the media hosts are simulated with the structure of real answers
recorded in December 2026; names, ids and texts are made up."""

import json

import httpx
import pytest
from conftest import LINKS, encode, index, photo, search
from PIL import ImageOps

KEY = {"monid_api_key": "kunci-monid"}
CDN = {
    "x": "https://pbs.twimg.com/media/",
    "threads": "https://scontent-iad3-1.cdninstagram.com/",
    "tiktok": "https://p16-common-sign.tiktokcdn-us.com/",
}


def mirrored_cat():
    return ImageOps.mirror(photo("chelsea")).crop((40, 30, 420, 280))


PICTURES = {
    "kucing": lambda: encode(photo("chelsea").resize((300, 200)), "WEBP", quality=60),
    "mirip": lambda: encode(mirrored_cat()),
    "kopi": lambda: encode(photo("coffee")),
    "roket": lambda: encode(photo("rocket")),
}


def tiktok_item(number, *pictures, carousel=False):
    cover = [f"{CDN['tiktok']}{pictures[0]}.heic?a=1", f"{CDN['tiktok']}{pictures[0]}.jpeg?a=1"]
    return {
        "id": str(number),
        "desc": f"video {number}",
        "video": {"cover": {"url_list": cover}},
        "images": [f"{CDN['tiktok']}{p}.webp?a=1" for p in pictures] if carousel else None,
        "create_time": "2026-12-24T01:03:55.000Z",
        "url": f"https://www.tiktok.com/@orang/{'photo' if carousel else 'video'}/{number}",
    }


def threads_item(code, *pictures):
    def media(picture):
        widths = (1080, 640, 240)
        return {"image_versions2": {"candidates": [
            {"width": w, "url": f"{CDN['threads']}{picture}.jpg?w={w}"} for w in widths]}}

    base = {"code": code, "user": {"username": "orang"}, "caption": {"text": f"utas {code}"},
            "taken_at": 1795231771, "carousel_media": None}
    if not pictures:
        return base | {"image_versions2": {"candidates": []}, "caption": None}
    if len(pictures) == 1:
        return base | media(pictures[0])
    return base | {"carousel_media": [media(p) for p in pictures]}


def x_item(number, *pictures):
    return {"id": str(number), "url": f"https://x.com/orang/status/{number}",
            "text": f"cuitan {number}", "createdUtc": 1798506679,
            "media": [{"url": f"{CDN['x']}{p}.jpg", "type": "photo"} for p in pictures]}


class FakeMonid:
    def __init__(self):
        self.runs = []
        self.free = []
        self.media = []
        self.answers = {
            "/tiktok/search-top": {"items": [
                tiktok_item(6718335390845095173, "kopi"),
                tiktok_item(6718335390845095174, "roket", "kucing", carousel=True)]},
            "/threads/search": {"posts": [
                threads_item("AAAAA"), {"rusak": True}, threads_item("BBBBB", "kopi", "mirip")]},
            "/twitter.search": {"items": [x_item(21, "roket")]},
        }
        self.failures = {}

    def __call__(self, request: httpx.Request) -> httpx.Response:
        host, path = request.url.host, request.url.path
        if host == "api.bsky.app":  # The free platforms are tested in test_free_search.py.
            self.free.append(request.url.params["q"])
            return httpx.Response(200, json={"posts": []})
        if host == "mastodon.social":
            self.free.append(path.rsplit("/", 1)[1])
            return httpx.Response(200, json=[])
        if host == "api.monid.ai":
            assert request.headers["authorization"] == "Bearer kunci-monid"
            if request.method == "GET":  # Polling a run that was still going.
                return self.run(path.rsplit("/", 1)[1].replace("_", "/"))
            assert request.headers["idempotency-key"]
            body = json.loads(request.content)
            self.runs.append(body)
            endpoint = body["endpoint"]
            if failure := self.failures.get(endpoint):
                return failure
            if endpoint == "/threads/search":
                run_id = endpoint.replace("/", "_")
                return httpx.Response(202, json={"runId": run_id, "status": "RUNNING"})
            return self.run(endpoint)
        if host == "sfs.monid.ai":
            assert "authorization" not in request.headers
            return httpx.Response(200, json=self.answers["/tiktok/search-top"])
        self.media.append(str(request.url))
        assert ".heic" not in path
        name = path.rsplit("/", 1)[1].split(".")[0]
        return httpx.Response(200, content=PICTURES[name]())

    def run(self, endpoint):
        data = self.answers[endpoint]
        if endpoint == "/tiktok/search-top":  # Large answers arrive as a link.
            data = {"download_link": "https://sfs.monid.ai/x", "content_type": "application/json"}
        return httpx.Response(200, json={
            "runId": "1", "status": "COMPLETED", "outcome": "SUCCEEDED", "output": {"data": data}})


@pytest.fixture
def monid(monkeypatch):
    monkeypatch.setattr("app.live.time.sleep", lambda _: None)
    return FakeMonid()


@pytest.fixture
def live(make_client, monid):
    return make_client(monid, **KEY)


def stored(client):
    return list((client.app.state.service.settings.data_dir / "images").iterdir())


def test_image_and_keywords_rank_live_posts_by_similarity(live, monid):
    body = search(live, encode(photo("chelsea")), keywords=" kucing ").json()
    found = [(i["match_type"], i["image"]["source_url"]) for i in body["items"]]
    assert found[:2] == [
        # The matching picture is the second one of a carousel.
        ("exact", "https://www.tiktok.com/@orang/photo/6718335390845095174"),
        ("similar", "https://www.threads.com/@orang/post/BBBBB"),
    ]
    assert {kind for kind, _ in found[2:]} == {"topic"}
    assert body["counts"] == {
        "all": 4, "threads": 1, "x": 1, "tiktok": 2, "bluesky": 0, "mastodon": 0,
        "exact": 1, "similar": 1, "topic": 2}
    assert {entry["platform"]: entry["found"] for entry in body["live"]} == {
        "threads": 1, "x": 1, "tiktok": 2, "bluesky": 0, "mastodon": 0}
    assert all(entry["available"] and entry["error"] is None for entry in body["live"])
    first = body["items"][0]["image"]
    assert first["origin"] == "live_search" and first["posted_at"] == "2026-12-24T01:03:55.000Z"


def test_only_the_keywords_leave_the_server(live, monid):
    search(live, encode(photo("chelsea")), keywords="kucing")
    sent = [run["input"] for run in monid.runs]
    assert sorted(str(i.get("queryParams") or i.get("body")) for i in sent) == [
        "{'query': 'kucing', 'queryType': 'Photos', 'pages': 1, 'max_cost_usd': 0.003}",
        "{'query': 'kucing', 'trim': True}",
        "{'query': 'kucing'}"]


def test_an_image_without_keywords_makes_no_paid_call(live, monid):
    body = search(live, encode(photo("chelsea"))).json()
    assert monid.runs == [] and body["live"] == []


def test_keywords_without_an_image_have_no_score(live):
    body = live.post("/search", data={"keywords": "kartu kucing"}).json()
    assert body["query_kind"] == "keywords"
    assert body["counts"]["topic"] == body["total"] == 4
    assert all(i["score"] is None and i["score_kind"] is None for i in body["items"])


def test_a_phrase_without_results_is_broadened_to_its_words(live, monid):
    everything = monid.answers["/threads/search"]
    asked = []

    def answer(endpoint, original=monid.run):
        asked.append(monid.runs[-1]["input"].get("queryParams", {}).get("query"))
        monid.answers["/threads/search"] = (
            everything if asked[-1] == "kucing" else {"success": True}
        )
        return original(endpoint)

    monid.run = answer
    service = live.app.state.service
    service.platforms.adapters = {"threads": service.platforms.adapters["threads"]}
    body = search(live, encode(photo("chelsea")), keywords="kartu kucing").json()
    assert asked == ["kartu kucing", "kartu", "kucing"]
    assert body["live"] == [{"platform": "threads", "available": True, "found": 1, "error": None,
                             "broadened_to": "kartu, kucing"}]


def test_one_failing_platform_does_not_hide_the_others(live, monid):
    monid.failures["/twitter.search"] = httpx.Response(402, json={})
    monid.answers["/threads/search"] = {"posts": None}
    body = search(live, encode(photo("chelsea")), keywords="kucing").json()
    status = {entry["platform"]: entry for entry in body["live"]}
    assert "Saldo Monid" in status["x"]["error"]
    assert (status["threads"]["found"], status["threads"]["error"]) == (0, None)
    assert body["counts"]["tiktok"] == 2


@pytest.mark.parametrize("answer", [
    httpx.Response(500, text="oops"),
    httpx.Response(200, json={"runId": "1", "status": "FAILED"}),
    httpx.Response(200, json={"runId": "1", "status": "COMPLETED", "outcome": "SUCCEEDED",
                              "output": {"data": {"download_link": "https://evil.com/x"}}}),
])
def test_provider_problems_become_a_clear_message(live, monid, answer):
    monid.failures = dict.fromkeys(monid.answers, answer)
    response = live.post("/search", data={"keywords": "kucing"})
    assert response.json()["total"] == 0
    assert all("gagal" in entry["error"] for entry in response.json()["live"][:3])
    assert "kunci-monid" not in response.text


def test_with_a_key_the_status_names_the_paid_third_party(live):
    assert len(live.get("/health").json()["live_platforms"]) == 5
    for status in live.get("/platforms").json()[:3]:
        assert status["automatic_search_available"] is True
        assert "pihak ketiga yang berbayar" in status["automatic_search_message"]


def test_daily_limit_protects_the_balance(make_client, monid):
    client = make_client(monid, live_daily_limit=1, **KEY)
    client.post("/search", data={"keywords": "kucing"})
    client.delete("/history")  # Deleting history must not reset the limit.
    body = client.post("/search", data={"keywords": "kucing"}).json()
    assert len(monid.runs) == 3
    assert all("Batas" in entry["error"] for entry in body["live"][:3])
    assert all(entry["error"] is None for entry in body["live"][3:]), "free search goes on"


def test_a_broken_image_costs_nothing(live, monid):
    assert search(live, b"bukan gambar", keywords="kucing").status_code == 415
    assert monid.runs == []


def test_live_results_stay_out_of_the_collection_and_die_with_the_search(live):
    index(live, encode(photo("rocket")), LINKS["x"])
    body = search(live, encode(photo("chelsea")), keywords="kucing").json()
    assert live.get("/images").json()["total"] == live.get("/stats").json()["indexed_images"] == 1
    thumbnail = body["items"][0]["image"]["thumbnail_path"]
    assert live.get(thumbnail).status_code == 200
    assert len(stored(live)) == 2 + 4  # Two files for the collection, one per live result.

    again = search(live, encode(photo("chelsea"))).json()
    assert again["total"] == 0, "live results are not matched by later searches"

    live.delete(f"/history/{body['search_id']}")
    assert live.get(thumbnail).status_code == 404
    assert len(stored(live)) == 2


def test_files_left_behind_by_a_crash_are_removed_at_start(live):
    index(live, encode(photo("rocket")), LINKS["x"])
    service = live.app.state.service
    service.files.save("00000000-0000-4000-8000-000000000000", photo("coffee"))
    assert len(stored(live)) == 4
    service._restore_indexes()
    assert len(stored(live)) == 2


def test_csv_contains_live_results(live):
    body = live.post("/search", data={"keywords": "kucing"}).json()
    text = live.get("/export/csv", params={"search_id": body["search_id"]}).text
    assert text.count("live_search") == 4 and "2026-12-24T01:03:55" in text
