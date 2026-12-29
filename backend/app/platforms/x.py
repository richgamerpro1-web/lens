"""X (Twitter): official API v2 post lookup. Paid per request, needs a developer bearer token.

https://docs.x.com/x-api/posts/get-post-by-id
"""

import re
from collections.abc import Callable
from datetime import UTC, datetime

from .base import LiveCall, LivePost, PlatformAdapter, PostRef, RemoteImage


class XAdapter(PlatformAdapter):
    platform = "x"
    display_name = "X"
    reverse_search_note = "API resmi X tidak menyediakan pencarian gambar terbalik."
    search_note = "API pencarian resmi X berbayar."
    import_note = "butuh token API X berbayar (X_BEARER_TOKEN) di server."
    hosts = frozenset({"x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com"})
    post_patterns = (
        (
            re.compile(r"[^/]+/i(?:/web)?/status/(?P<id>\d{1,20})(?:/.*)?"),
            "https://x.com/i/web/status/{id}",
            False,
        ),
        (
            re.compile(r"[^/]+/(?P<user>\w{1,15})/status/(?P<id>\d{1,20})(?:/.*)?"),
            "https://x.com/{user}/status/{id}",
            False,
        ),
    )
    media_host_suffixes = ("twimg.com",)

    def _posted_at(self, post_id: str) -> datetime | None:
        """Ids since November 2010 are snowflakes: milliseconds since X's epoch, then 22 bits."""
        if int(post_id) < 30_000_000_000:
            return None
        return datetime.fromtimestamp(((int(post_id) >> 22) + 1288834974657) / 1000, UTC)

    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        body = self._call(
            "GET",
            f"https://api.x.com/2/tweets/{ref.post_id}",
            headers={"Authorization": f"Bearer {self._token}"},
            params={
                "expansions": "attachments.media_keys",
                "media.fields": "type,url,preview_image_url",
            },
        )
        caption = (body.get("data") or {}).get("text")
        media = (body.get("includes") or {}).get("media") or []
        urls = [item.get("url") or item.get("preview_image_url") for item in media]
        return [RemoteImage(url, caption) for url in urls if url]

    def search_through(self, run: Callable[[LiveCall], dict], keywords: str) -> list[LivePost]:
        body = {"query": keywords, "limit": 10}  # 10 is the provider's maximum.
        answer = run(LiveCall("sft", "/free/x/search", body=body))
        return self._read_posts(answer.get("posts"), self._provider_post)
