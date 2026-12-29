"""Free search through a third party. Monid and the media hosts are simulated with the structure of real answers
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


def provider_item(url, name, text):
    return {"id": url.rsplit("/", 1)[1], "url": url, "text": text, "likes": 1,
            "author": {"handle": "orang", "displayName": "Orang"},
            "postedAt": "2026-12-24T01:03:55.000Z", "thumbnailUrl": name}


def tiktok_item(number, picture):
    return provider_item(f"https://www.tiktok.com/@orang/video/{number}",
                         f"{CDN['tiktok']}{picture}.jpeg?x-expires=1", f"video {number}")


def x_item(number, picture):
    return provider_item(f"https://x.com/orang/status/{number}",
                         picture and f"{CDN['x']}{picture}.jpg", f"cuitan {number}")


def threads_page(code, *pictures, reply=None):
    """The images of a post's page: the author's profile, the post, then other people's replies."""
    links = [f"{CDN['threads']}v/t51.2885-19/profil_n.jpg?stp=dst-jpg_s150x150"]
    for name in pictures:
        links += [f"{CDN['threads']}v/t51.82787-15/{name}.jpg?stp={size}"
                  for size in ("e35", "p1080x1080", "p640x640", "p240x240")]
    if reply:
        links += [f"{CDN['threads']}v/t51.2885-19/orang_lain_n.jpg?stp=dst-jpg_s150x150",
                  f"{CDN['threads']}v/t51.82787-15/{reply}.jpg?stp=e35"]
    return {"url": f"https://www.threads.com/@orang/post/{code}", "description": f"utas {code}",
            "published_date": "2026-12-26T06:45:39.000Z", "image_links": links}


class FakeMonid:
    def __init__(self):
        self.runs = []
        self.cost = 0
        self.free = []
        self.media = []
        self.answers = {
            "/free/tiktok/search": {"videos": [
                tiktok_item(6718335390845095173, "kopi"),
                tiktok_item(6718335390845095174, "kucing")]},
            "/free/x/search": {"posts": [x_item(21, "roket"), x_item(22, None), {"rusak": True}]},
            "/free/search": {"results": [
                {"url": "https://threads.com/@orang/post/DhZvXvtjolk/judul-panjang?hl=en"},
                {"url": "https://www.threads.com/@orang/post/DhIjAygCn2l"},
                {"url": "https://threads.com/@orang"}, {"url": None}]},
            "/free/fetch": {"results": [
                threads_page("DhZvXvtjolk", "kopi", "mirip", reply="roket"),
                threads_page("DhIjAygCn2l", reply="kucing")]},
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
            if endpoint == "/free/search":
                run_id = endpoint.replace("/", "_")
                return httpx.Response(202, json={"runId": run_id, "status": "RUNNING"})
            return self.run(endpoint)
        if host == "sfs.monid.ai":
            assert "authorization" not in request.headers
            return httpx.Response(200, json=self.answers["/free/tiktok/search"])
        self.media.append(str(request.url))
        name = path.rsplit("/", 1)[1].split(".")[0]
        return httpx.Response(200, content=PICTURES[name]())

    def run(self, endpoint):
        data = self.answers[endpoint]
        if endpoint == "/free/tiktok/search":  # Large answers arrive as a link.
            data = {"download_link": "https://sfs.monid.ai/x", "content_type": "application/json"}
        return httpx.Response(200, json={
            "runId": "1", "status": "COMPLETED", "outcome": "SUCCEEDED",
            "cost": {"value": self.cost, "currency": "USD"}, "output": {"data": data}})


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
        ("exact", "https://www.tiktok.com/@orang/video/6718335390845095174"),
        # The matching picture is the second one of the post.
        ("similar", "https://www.threads.com/@orang/post/DhZvXvtjolk"),
    ]
    assert {kind for kind, _ in found[2:]} == {"topic"}
    assert body["counts"] == {
        "all": 4, "threads": 1, "x": 1, "tiktok": 2, "bluesky": 0, "mastodon": 0,
        "exact": 1, "similar": 1, "topic": 2}
    assert {entry["platform"]: entry["found"] for entry in body["live"]} == {
        "threads": 1, "x": 1, "tiktok": 2, "bluesky": 0, "mastodon": 0}
    assert all(entry["available"] and entry["error"] is None for entry in body["live"])
    first = body["items"][0]["image"]
    assert first["origin"] == "live_search" and first["author"] == "orang"
    assert first["posted_at"] == "2026-12-24T01:03:55.000Z"


def test_only_the_keywords_leave_the_server_and_only_free_endpoints_are_used(live, monid):
    search(live, encode(photo("chelsea")), keywords="kucing")
    assert all(run["endpoint"].startswith("/free/") for run in monid.runs)
    sent = sorted(str(run["input"]) for run in monid.runs if run["endpoint"] != "/free/fetch")
    assert sent == [
        "{'body': {'query': 'kucing', 'limit': 10}}",
        "{'body': {'query': 'kucing', 'limit': 20}}",
        "{'queryParams': {'query': 'site:threads.com \"/post/\" kucing', 'language': 'id'}}",
        "{'queryParams': {'query': 'site:threads.com kucing photo', 'language': 'id'}}"]


def test_pictures_in_replies_are_not_taken_for_the_post(live, monid):
    body = live.post("/search", data={"keywords": "kucing"}).json()
    urls = [i["image"]["source_url"] for i in body["items"] if i["image"]["platform"] == "threads"]
    assert urls == ["https://www.threads.com/@orang/post/DhZvXvtjolk"]
    fetched = [url for url in monid.media if "/t51." in url]
    assert fetched and all("640x640" in url for url in fetched)
    assert not any("roket" in url or "-19/" in url for url in fetched)


def test_an_image_without_keywords_searches_nothing_outside(live, monid):
    body = search(live, encode(photo("chelsea"))).json()
    assert monid.runs == [] and body["live"] == []


def test_keywords_without_an_image_have_no_score(live):
    body = live.post("/search", data={"keywords": "kartu kucing"}).json()
    assert body["query_kind"] == "keywords"
    assert body["counts"]["topic"] == body["total"] == 4
    assert all(i["score"] is None and i["score_kind"] is None for i in body["items"])


def not_found(status):
    return httpx.Response(200, json={
        "runId": "1", "status": "COMPLETED", "outcome": "FAILED",
        "providerResponse": {"httpStatus": status}})


def only(client, platform):
    adapters = client.app.state.service.platforms
    adapters.adapters = {platform: adapters.adapters[platform]}


def test_a_phrase_without_results_falls_back_to_its_words(live, monid):
    only(live, "x")
    asked = []

    class Failures(dict):
        def get(self, endpoint):
            asked.append(monid.runs[-1]["input"]["body"]["query"])
            return None if asked[-1] == "kucing" else not_found(404)

    monid.failures = Failures()
    body = search(live, encode(photo("chelsea")), keywords="kartu kucing").json()
    assert asked == ["kartu kucing", "kartu", "kucing"]
    assert body["live"] == [{"platform": "x", "available": True, "found": 1, "error": None,
                             "broadened_to": "kucing"}]


def test_a_slow_provider_is_not_asked_again(live, monid, monkeypatch):
    only(live, "x")
    monkeypatch.setattr("app.service.PROVIDER_SECONDS", -1)
    monid.failures["/free/x/search"] = not_found(404)
    body = live.post("/search", data={"keywords": "kartu kucing"}).json()
    assert len(monid.runs) == 1
    assert (body["live"][0]["found"], body["live"][0]["error"]) == (0, None)


@pytest.mark.parametrize("answer", [not_found(429), httpx.Response(429, json={})])
def test_a_used_up_quota_is_reported_and_does_not_hide_the_others(live, monid, answer):
    monid.failures["/free/x/search"] = answer
    body = search(live, encode(photo("chelsea")), keywords="kucing").json()
    status = {entry["platform"]: entry for entry in body["live"]}
    assert "Kuota gratis" in status["x"]["error"]
    assert body["counts"]["tiktok"] == 2 and body["counts"]["threads"] == 1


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


def test_everything_stops_when_an_endpoint_starts_to_charge(live, monid):
    only(live, "x")
    monid.cost = 0.002
    assert live.post("/search", data={"keywords": "kucing"}).json()["live"][0]["found"] == 1
    body = live.post("/search", data={"keywords": "kucing"}).json()
    assert "tidak lagi gratis" in body["live"][0]["error"]
    assert len(monid.runs) == 1


def test_with_a_key_the_status_names_the_third_party(live):
    assert len(live.get("/health").json()["live_platforms"]) == 5
    for status in live.get("/platforms").json()[:3]:
        assert status["automatic_search_available"] is True
        assert "pihak ketiga (Monid), bukan API resminya" in status["automatic_search_message"]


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
