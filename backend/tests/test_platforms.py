"""Link parsing and official API adapters.

The platform APIs are simulated here from their documentation. These tests prove how the adapters
react to such responses, not that a real token works.
"""

import httpx
import pytest
from conftest import LINKS, encode, index, photo

from app.config import Settings
from app.platforms import PlatformRegistry

REGISTRY = PlatformRegistry(Settings(), httpx.Client())
TOKENS = {
    "x": {"x_bearer_token": "token-x"},
    "threads": {"threads_access_token": "token-threads"},
    "tiktok": {"tiktok_access_token": "token-tiktok"},
}


@pytest.mark.parametrize(
    ("link", "key", "url"),
    [
        ("https://x.com/jack/status/20", "x:20", "https://x.com/jack/status/20"),
        ("http://twitter.com/jack/status/20?s=21", "x:20", "https://x.com/jack/status/20"),
        ("https://x.com/jack/status/20/photo/1", "x:20", "https://x.com/jack/status/20"),
        ("https://x.com/i/web/status/20", "x:20", "https://x.com/i/web/status/20"),
        ("https://www.threads.net/@zuck/post/CuXFPIeLLod/?x=1", "threads:CuXFPIeLLod",
         "https://www.threads.com/@zuck/post/CuXFPIeLLod"),
        ("https://www.threads.com/t/CuXFPIeLLod", "threads:CuXFPIeLLod",
         "https://www.threads.com/t/CuXFPIeLLod"),
        ("https://www.tiktok.com/@a.b/video/6718335390845095173?lang=id",
         "tiktok:6718335390845095173", "https://www.tiktok.com/@a.b/video/6718335390845095173"),
        ("https://www.tiktok.com/@a/photo/6718335390845095173", "tiktok:6718335390845095173",
         "https://www.tiktok.com/@a/photo/6718335390845095173"),
        ("https://vt.tiktok.com/ZSabc123/", "tiktok:short:ZSabc123",
         "https://vt.tiktok.com/ZSabc123/"),
        ("https://www.tiktok.com/t/ZTabc123/", "tiktok:short:ZTabc123",
         "https://www.tiktok.com/t/ZTabc123/"),
        ("https://bsky.app/profile/a.bsky.social/post/3n5fpwmk63c2h?x=1", "bluesky:3n5fpwmk63c2h",
         "https://bsky.app/profile/a.bsky.social/post/3n5fpwmk63c2h"),
        ("https://mastodon.social/@a@lain.example/117866993343378217",
         "mastodon:117866993343378217",
         "https://mastodon.social/@a@lain.example/117866993343378217"),
    ],
)
def test_parses_post_links(link, key, url):
    ref = REGISTRY.parse(link)
    assert (ref.key, ref.url) == (key, url)


@pytest.mark.parametrize(
    "link",
    [
        "https://x.com.evil.com/jack/status/20",
        "https://evil.com/x.com/jack/status/20",
        "https://user@x.com/jack/status/20",
        "https://x.com:8080/jack/status/20",
        "https://x.com:bad/jack/status/20",
        "ftp://x.com/jack/status/20",
        "https://www.tiktok.com/@user",
        "https://bsky.app/profile/a.bsky.social/post/../../x",
        "https://mastodon.social/@a",
        "https://[broken/jack/status/20",
    ],
)
def test_rejects_other_links(link):
    assert REGISTRY.parse(link) is None


@pytest.mark.parametrize(
    ("link", "author", "posted_at"),
    [
        # The id and time of the example in the documentation of the X API.
        ("https://x.com/XDevelopers/status/1460323737035677698", "XDevelopers",
         "2021-11-15T19:08:05"),
        ("https://x.com/jack/status/20", "jack", None),  # From before ids contained the time.
        ("https://x.com/i/web/status/20", None, None),
        ("https://www.tiktok.com/@scout2015/video/6718335390845095173", "scout2015",
         "2019-07-27T13:32:33"),
        ("https://vt.tiktok.com/ZSabc123/", None, None),
        # The time shown on the page of this post was 19:25:10.
        ("https://www.threads.com/@dyhan81/post/DcbzuLaDzK6", "dyhan81", "2026-08-24T19:25:10"),
        ("https://www.threads.com/t/DhZvX", None, None),
    ],
)
def test_a_link_tells_who_posted_and_sometimes_when(link, author, posted_at):
    ref = REGISTRY.parse(link)
    assert ref.author == author
    assert (ref.posted_at and ref.posted_at.isoformat()[:19]) == posted_at


def test_author_and_time_are_stored_with_the_collection(client):
    link = "https://x.com/XDevelopers/status/1460323737035677698"
    index(client, encode(photo("coffee")), link)
    item = client.get("/images").json()["items"][0]
    assert (item["author"], item["posted_at"]) == ("XDevelopers", "2021-11-15T19:08:05.069Z")
    assert "XDevelopers" in client.get("/export/csv").text


def official_api(request: httpx.Request) -> httpx.Response:
    host = request.url.host
    if host == "api.x.com":
        assert request.headers["authorization"] == "Bearer token-x"
        assert request.url.path == "/2/tweets/20"
        media = [{"type": "photo", "url": "https://pbs.twimg.com/media/a.jpg"}]
        return httpx.Response(200, json={"data": {"text": "halo"}, "includes": {"media": media}})
    if host == "graph.threads.net":
        assert request.url.params["access_token"] == "token-threads"
        if "after" not in request.url.params:  # The wanted post is on the second page.
            return httpx.Response(
                200, json={"data": [{"shortcode": "lain"}], "paging": {"cursors": {"after": "p2"}}}
            )
        children = {"data": [
            {"media_type": "IMAGE", "media_url": "https://scontent.cdninstagram.com/a.jpg"},
            {"media_type": "VIDEO", "media_url": "https://scontent.cdninstagram.com/b.mp4",
             "thumbnail_url": "https://scontent.cdninstagram.com/b.jpg"},
        ]}
        post = {"shortcode": "CuXFPIeLLod", "text": "halo", "children": children,
                "timestamp": "2026-12-01T10:00:00+0000"}
        return httpx.Response(200, json={"data": [post]})
    if host == "open.tiktokapis.com":
        assert request.headers["authorization"] == "Bearer token-tiktok"
        cover = "https://p16-sign.tiktokcdn-us.com/a.jpg"
        videos = [{"id": "1", "title": "halo", "cover_image_url": cover}]
        return httpx.Response(200, json={"data": {"videos": videos}})
    names = {"/a.jpg": "coffee", "/b.jpg": "rocket", "/media/a.jpg": "coffee"}
    return httpx.Response(200, content=encode(photo(names[request.url.path])))


@pytest.mark.parametrize(("platform", "images"), [("x", 1), ("threads", 2), ("tiktok", 1)])
def test_import_through_the_official_api(make_client, platform, images):
    client = make_client(official_api, **TOKENS[platform])
    body = client.post(
        "/images/index", data={"source_url": LINKS[platform], "store_consent": "true"}
    ).json()
    assert body["created"] == images
    assert body["items"][0]["origin"] == "official_api"
    assert body["items"][0]["caption"] == "halo"
    assert body["items"][0]["source_url"] == LINKS[platform]


def test_search_by_link_through_the_official_api(make_client):
    client = make_client(official_api, **TOKENS["x"])
    response = client.post("/search", data={"post_url": LINKS["x"]})
    assert response.status_code == 200
    assert client.get("/images").json()["total"] == 0


@pytest.mark.parametrize("platform", ["x", "threads", "tiktok"])
def test_without_a_token_no_request_is_made(client, platform):
    response = client.post(
        "/images/index", data={"source_url": LINKS[platform], "store_consent": "true"}
    )
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "import_unavailable"


@pytest.mark.parametrize(
    ("status", "expected", "code"),
    [(429, 429, "platform_rate_limited"), (401, 502, "platform_unauthorized"),
     (404, 404, "post_not_found"), (500, 502, "platform_error")],
)
def test_platform_errors_are_reported_and_never_retried(make_client, status, expected, code):
    calls = []

    def handler(request):
        calls.append(request)
        return httpx.Response(status, headers={"retry-after": "60"})

    client = make_client(handler, **TOKENS["x"])
    response = client.post("/search", data={"post_url": LINKS["x"]})
    assert (response.status_code, response.json()["error"]["code"]) == (expected, code)
    assert "token-x" not in response.text
    assert len(calls) == 1
    if status == 429:
        assert response.headers["retry-after"] == "60"


@pytest.mark.parametrize(
    "media",
    ["http://pbs.twimg.com/a.jpg", "https://127.0.0.1/a.jpg", "https://eviltwimg.com/a.jpg",
     "https://pbs.twimg.com:22/a.jpg", "file:///etc/passwd"],
)
def test_media_is_only_downloaded_from_platform_hosts(make_client, media):
    def handler(request):
        assert request.url.host == "api.x.com", "downloaded from a foreign host"
        return httpx.Response(200, json={"includes": {"media": [{"url": media}]}})

    client = make_client(handler, **TOKENS["x"])
    response = client.post("/search", data={"post_url": LINKS["x"]})
    assert response.json()["error"]["code"] == "media_unavailable"


def test_short_links_cannot_be_imported(make_client):
    client = make_client(**TOKENS["tiktok"])
    response = client.post("/search", data={"post_url": "https://vt.tiktok.com/ZSabc123/"})
    assert response.json()["error"]["code"] == "short_link"


def test_status_only_claims_what_works(make_client):
    client = make_client(**TOKENS["x"])
    statuses = {s["platform"]: s for s in client.get("/platforms").json()}
    searchable = [p for p, s in statuses.items() if s["automatic_search_available"]]
    assert searchable == client.get("/health").json()["live_platforms"] == ["bluesky", "mastodon"]
    assert "berbayar" in statuses["x"]["automatic_search_message"]
    importable = [p for p, s in statuses.items() if s["post_import_available"]]
    assert importable == ["x", "bluesky", "mastodon"]
