"""Threads: official Graph API. Posts are only read from the account that owns the token.

The public oEmbed endpoint is deliberately not used: it returns no image, and its terms forbid
deriving data from the response.
https://developers.facebook.com/docs/threads/retrieve-and-discover-posts
"""

import re
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime
from urllib.parse import urlsplit

from .base import LiveCall, LivePost, PlatformAdapter, PostRef, RemoteImage

_MEDIA = "media_type,media_url,thumbnail_url"
_MAX_PAGES = 5


_ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
_FETCH_SIZE = 10  # Pages per call; the provider's maximum.


def _page_pictures(links: list[str]) -> list[str]:
    """The pictures of the post itself, in a page that also shows the replies to it.

    Every author's profile picture precedes what they posted, so the post ends at the second one.
    """
    profile, pictures = None, {}
    for link in links:
        path = urlsplit(link).path
        name = path.rsplit("/", 1)[-1]
        if re.search(r"/t51\.\d+-19/", path):
            if profile not in (None, name):
                break
            profile = name
        elif re.search(r"/t51\.\d+-15/", path):
            renditions = pictures.setdefault(name, [])
            renditions.append(link)
    # Each picture comes in several sizes; 640 pixels is sharp enough and quick to load.
    return [
        next((link for link in renditions if "640x640" in link), renditions[0])
        for renditions in pictures.values()
    ]


def _pictures(post: dict) -> list[str]:
    items = (post.get("children") or {}).get("data") or [post]
    urls = [
        item.get("thumbnail_url" if item.get("media_type") == "VIDEO" else "media_url")
        for item in items
    ]
    return [url for url in urls if url]


class ThreadsAdapter(PlatformAdapter):
    platform = "threads"
    display_name = "Threads"
    reverse_search_note = "API resmi Threads tidak menyediakan pencarian gambar terbalik."
    search_note = (
        "Pencarian resmi Threads gratis, tetapi server butuh token (THREADS_ACCESS_TOKEN) dengan "
        "izin threads_keyword_search. Sebelum disetujui Meta, hanya postingan pemilik token "
        "yang dicari."
    )
    import_note = (
        "butuh token API Threads (THREADS_ACCESS_TOKEN) di server, "
        "dan hanya untuk postingan milik akun token tersebut."
    )
    hosts = frozenset({"threads.net", "threads.com"})
    post_patterns = (
        (
            re.compile(r"[^/]+/@(?P<user>[\w.]{1,30})/post/(?P<id>[\w-]{5,20})(?:/.*)?"),
            "https://www.threads.com/@{user}/post/{id}",
            False,
        ),
        (re.compile(r"[^/]+/t/(?P<id>[\w-]{5,20})"), "https://www.threads.com/t/{id}", False),
    )
    media_host_suffixes = ("cdninstagram.com", "fbcdn.net")

    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        params = {
            "fields": f"shortcode,text,timestamp,{_MEDIA},children{{{_MEDIA}}}",
            "limit": "100",
            "access_token": self._token,
        }
        for _ in range(_MAX_PAGES):
            body = self._call("GET", "https://graph.threads.net/v1.0/me/threads", params=params)
            for post in body.get("data") or []:
                if post.get("shortcode") == ref.post_id:
                    time = post.get("timestamp")
                    posted_at = datetime.fromisoformat(time) if time else None
                    return [
                        RemoteImage(url, post.get("text"), posted_at) for url in _pictures(post)
                    ]
            after = ((body.get("paging") or {}).get("cursors") or {}).get("after")
            if not after:
                break
            params["after"] = after
        return []

    @property
    def search_available(self) -> bool:
        return self._token is not None

    def search(self, keywords: str) -> list[LivePost]:
        """https://developers.facebook.com/docs/threads/keyword-search"""
        body = self._call(
            "GET",
            "https://graph.threads.com/v1.0/keyword_search",
            params={
                "q": keywords,
                "limit": "50",
                "fields": f"permalink,text,timestamp,{_MEDIA},children{{{_MEDIA}}}",
                "access_token": self._token,
            },
        )
        return self._read_posts(
            body.get("data"),
            lambda post: (
                post["permalink"],
                _pictures(post),
                post.get("text"),
                datetime.fromisoformat(post["timestamp"]),
            ),
        )

    def _posted_at(self, post_id: str) -> datetime | None:
        """The code in a link is the post's id in base 64: milliseconds, then 23 bits."""
        if len(post_id) != 11:
            return None
        number = 0
        for character in post_id:
            number = number * 64 + _ID_ALPHABET.index(character)
        return datetime.fromtimestamp(((number >> 23) + 1314220021721) // 1000, UTC)

    def search_through(self, run: Callable[[LiveCall], dict], keywords: str) -> list[LivePost]:
        """Find public posts with a web search, then read their pages for the pictures."""
        queries = [f'site:threads.com "/post/" {keywords}', f"site:threads.com {keywords} photo"]
        with ThreadPoolExecutor(4) as pool:
            answers = pool.map(
                lambda query: run(
                    LiveCall("tinyfish", "/free/search", query={"query": query, "language": "id"})
                ),
                queries,
            )
            refs = {}
            for answer in answers:
                for result in answer.get("results") or []:
                    if ref := self.parse(str(result.get("url"))):
                        refs.setdefault(ref.key, ref)
            urls = [ref.url for ref in refs.values()]
            batches = [urls[i : i + _FETCH_SIZE] for i in range(0, len(urls), _FETCH_SIZE)]
            pages = pool.map(
                lambda batch: run(
                    LiveCall("tinyfish", "/free/fetch", body={"urls": batch, "image_links": True})
                ),
                batches,
            )
            found = [page for answer in pages for page in answer.get("results") or []]
        return self._read_posts(found, self._page_post)

    def _page_post(self, page: dict):
        time = page.get("published_date")
        return (
            page["url"],
            _page_pictures(page.get("image_links") or []),
            page.get("description"),
            datetime.fromisoformat(time) if time else self.parse(page["url"]).posted_at,
        )
