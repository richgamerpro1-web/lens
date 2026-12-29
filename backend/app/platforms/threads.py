"""Threads: official Graph API. Posts are only read from the account that owns the token.

The public oEmbed endpoint is deliberately not used: it returns no image, and its terms forbid
deriving data from the response.
https://developers.facebook.com/docs/threads/retrieve-and-discover-posts
"""

import re
from datetime import UTC, datetime

from .base import LiveCall, LivePost, PlatformAdapter, PostRef, RemoteImage

_MEDIA = "media_type,media_url,thumbnail_url"
_MAX_PAGES = 5


def _rendition(media: dict) -> str | None:
    """The smallest rendition that is still sharp as a preview."""
    candidates = (media.get("image_versions2") or {}).get("candidates") or []
    large_enough = [c for c in candidates if (c.get("width") or 0) >= 480]
    if large_enough:
        return min(large_enough, key=lambda c: c["width"])["url"]
    return candidates[0]["url"] if candidates else None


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

    live_items_key = "posts"

    def live_call(self, keywords: str) -> LiveCall:
        return LiveCall("scrapecreators", "/threads/search", query={"query": keywords})

    def _live_post(self, item: dict):
        images = [_rendition(media) for media in item.get("carousel_media") or [item]]
        return (
            f"https://www.threads.com/@{item['user']['username']}/post/{item['code']}",
            [image for image in images if image],
            (item.get("caption") or {}).get("text"),
            datetime.fromtimestamp(item["taken_at"], UTC),
        )
