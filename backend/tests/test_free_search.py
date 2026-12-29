"""Free live search through the official APIs of Bluesky, Mastodon and Threads.

Bluesky and Mastodon are simulated with the structure of real answers recorded in December 2026;
Threads from its documentation. Names, ids and texts are made up.
"""

import httpx
import pytest
from conftest import encode, photo, search

BSKY_ID = "3n5fpwmk63c2{}"


def bsky_post(letter, embed, handle="kucing.bsky.social", labels=(), author_labels=()):
    return {
        "uri": f"at://did:plc:abc/app.bsky.feed.post/{BSKY_ID.format(letter)}",
        "author": {"did": "did:plc:abc", "handle": handle,
                   "labels": [{"val": v} for v in author_labels]},
        "record": {"text": f"kiriman {letter}", "createdAt": "2001-01-01T00:00:00Z"},
        "indexedAt": "2026-12-24T09:02:59.742Z",
        "embed": embed,
        "labels": [{"val": v} for v in labels],
    }


def bsky_images(*names):
    return {"images": [{"thumb": f"https://cdn.bsky.app/img/thumb/{n}",
                        "fullsize": f"https://cdn.bsky.app/img/full/{n}"} for n in names]}


def toot(number, name, kind="image", sensitive=False):
    media = f"https://files.mastodon.social/cache/{{}}/{name}"
    return {
        "id": str(number), "created_at": "2026-12-27T06:40:04.000Z", "sensitive": sensitive,
        "content": '<p>Kucing &amp; kopi<br/>pagi</p><p><a href="https://x.example">#<span>cat'
                   "</span></a></p>",
        "account": {"acct": "ani@server.example"},
        "media_attachments": [{"type": kind, "url": media.format("original"),
                               "preview_url": media.format("small")}],
    }


class Internet:
    def __init__(self):
        self.requests = []
        self.bluesky = [
            bsky_post("a", bsky_images("coffee", "chelsea")),
            bsky_post("b", {"thumbnail": "https://video.bsky.app/watch/rocket"}),
            bsky_post("c", {"external": {"thumb": "https://cdn.bsky.app/img/thumb/coffee"}},
                      handle="handle.invalid"),
            bsky_post("d", {"media": bsky_images("rocket"), "record": {}}),
            bsky_post("e", None),
            bsky_post("f", bsky_images("rocket"), author_labels=["!no-unauthenticated"]),
            bsky_post("g", bsky_images("rocket"), labels=["porn"]),
            {"rusak": True},
        ]
        self.mastodon = [
            toot(117866993343378217, "rocket"), toot(117866993343378218, "coffee", "video"),
            toot(117866993343378219, "rocket", sensitive=True),
        ]
        self.redirect = "https://video.cdn.bsky.app/hls/rocket"
        self.words = None  # When set, only these searches have results.

    def __call__(self, request):
        url = request.url
        self.requests.append(request)
        assert "authorization" not in request.headers
        if url.path.endswith("searchPosts"):
            return self.answer(url.params["q"], {"posts": self.bluesky}, {"posts": []})
        if url.path.startswith("/api/v1/timelines/tag/"):
            assert url.params["only_media"] == "true"
            return self.answer(url.path.rsplit("/", 1)[1], self.mastodon, [])
        if url.path.endswith("resolveHandle"):
            return httpx.Response(200, json={"did": "did:plc:abc"})
        if url.path.endswith("getPosts"):
            assert url.params["uris"] == f"at://did:plc:abc/app.bsky.feed.post/{BSKY_ID.format('a')}"
            return httpx.Response(200, json={"posts": self.bluesky[:1]})
        if url.path.startswith("/api/v1/statuses/"):
            return httpx.Response(200, json=self.mastodon[0])
        if url.host == "video.bsky.app":
            return httpx.Response(302, headers={"location": self.redirect})
        assert url.host in (
            "cdn.bsky.app", "video.cdn.bsky.app", "files.mastodon.social"), url.host
        return httpx.Response(200, content=encode(photo(url.path.rsplit("/", 1)[1])))

    def answer(self, words, full, empty):
        if isinstance(full, httpx.Response):
            return full
        return httpx.Response(200, json=full if self.words in (None, words) else empty)

    def searched(self):
        return [r.url.params.get("q") or r.url.path.rsplit("/", 1)[1] for r in self.requests
                if "searchPosts" in r.url.path or "/tag/" in r.url.path]


@pytest.fixture
def internet():
    return Internet()


@pytest.fixture
def client(make_client, internet):
    return make_client(internet)


def by_url(body):
    return {item["image"]["source_url"]: item for item in body["items"]}


def test_searches_without_any_key_and_shows_who_posted_when(client):
    body = search(client, encode(photo("chelsea")), keywords="kucing").json()
    first = body["items"][0]
    assert first["match_type"] == "exact"
    assert first["image"]["author"] == "kucing.bsky.social"
    # The time Bluesky received it; createdAt is set by the author's own device.
    assert first["image"]["posted_at"] == "2026-12-24T09:02:59.742Z"
    toot = by_url(body)["https://mastodon.social/@ani@server.example/117866993343378217"]["image"]
    assert toot["author"] == "ani@server.example"
    assert toot["posted_at"] == "2026-12-27T06:40:04.000Z"
    assert toot["caption"] == "Kucing & kopi pagi #cat"
    csv = client.get("/export/csv", params={"search_id": body["search_id"]}).text
    assert "ani@server.example" in csv


def test_platforms_without_a_free_search_are_reported_as_such(client):
    live = client.post("/search", data={"keywords": "kucing"}).json()["live"]
    assert [(e["platform"], e["available"], e["found"]) for e in live] == [
        ("threads", False, 0), ("x", False, 0), ("tiktok", False, 0),
        ("bluesky", True, 4), ("mastodon", True, 2)]


def test_hidden_and_sensitive_posts_are_left_out(client):
    urls = " ".join(by_url(client.post("/search", data={"keywords": "kucing"}).json()))
    assert BSKY_ID.format("d") in urls and "/profile/did:plc:abc/post/" in urls
    for hidden in (BSKY_ID.format("f"), BSKY_ID.format("g"), "117866993343378219"):
        assert hidden not in urls


def test_a_phrase_with_few_results_is_broadened(client, internet):
    internet.words = "kucing"
    live = client.post("/search", data={"keywords": "kartu kucing"}).json()["live"]
    assert sorted(internet.searched()) == sorted(
        ["kartu kucing", "kartu", "kucing", "kartukucing", "kartu", "kucing"])
    assert live[3]["found"] == 4 and live[3]["broadened_to"] == "kartu, kucing"


def test_words_that_add_nothing_are_not_mentioned(client, internet):
    internet.words = "tidak ada"
    live = client.post("/search", data={"keywords": "kartu kucing"}).json()["live"]
    assert (live[3]["found"], live[3]["broadened_to"]) == (0, None)


@pytest.mark.parametrize("status", [403, 429, 500])
def test_a_refusal_is_reported_and_not_retried(client, internet, status):
    internet.bluesky = httpx.Response(status, json={})
    internet.answer = lambda words, full, empty: (
        full if isinstance(full, httpx.Response)
        else httpx.Response(status, json={}) if isinstance(full, dict)
        else httpx.Response(200, json=full))
    body = client.post("/search", data={"keywords": "kartu kucing"}).json()
    assert body["live"][3]["error"] and "token" not in body["live"][3]["error"]
    assert body["live"][4]["found"] == 2
    assert internet.searched().count("kartu kucing") == 1


def test_redirects_may_not_leave_the_media_hosts(client, internet):
    internet.redirect = "https://169.254.169.254/latest"
    body = client.post("/search", data={"keywords": "kucing"}).json()
    assert body["live"][3]["found"] == 3
    assert all(r.url.host != "169.254.169.254" for r in internet.requests)


@pytest.mark.parametrize(("link", "images", "posted_at"), [
    (f"https://bsky.app/profile/kucing.bsky.social/post/{BSKY_ID.format('a')}", 2,
     "2026-12-24T09:02:59.742Z"),
    ("https://mastodon.social/@ani@server.example/117866993343378217", 1,
     "2026-12-27T06:40:04.000Z"),
])
def test_posts_can_be_imported_without_a_token(client, link, images, posted_at):
    data = {"source_url": link, "store_consent": "true"}
    body = client.post("/images/index", data=data).json()
    assert body["created"] == images
    assert body["items"][0]["posted_at"] == posted_at
    assert client.post("/search", data={"post_url": link}).json()["counts"]["exact"] >= 1


def test_threads_joins_in_with_a_token(make_client, internet):
    def handler(request):
        if request.url.host == "graph.threads.com":
            assert request.url.path == "/v1.0/keyword_search"
            assert request.url.params["access_token"] == "token-threads"
            picture = {"media_type": "IMAGE", "media_url": "https://a.cdninstagram.com/chelsea"}
            return httpx.Response(200, json={"data": [{
                "permalink": "https://www.threads.net/@ani/post/CuXFPIeLLod", "text": "halo",
                "timestamp": "2026-12-01T10:00:00+0000", "media_type": "CAROUSEL_ALBUM",
                "children": {"data": [picture]}}]})
        if request.url.host == "a.cdninstagram.com":
            return httpx.Response(200, content=encode(photo("chelsea")))
        return internet(request)

    client = make_client(handler, threads_access_token="token-threads")
    body = search(client, encode(photo("chelsea")), keywords="kucing").json()
    threads = by_url(body)["https://www.threads.com/@ani/post/CuXFPIeLLod"]
    assert threads["match_type"] == "exact"
    assert threads["image"]["author"] == "ani"
    assert threads["image"]["posted_at"] == "2026-12-01T10:00:00.000Z"
    assert client.get("/health").json()["live_platforms"] == ["threads", "bluesky", "mastodon"]
