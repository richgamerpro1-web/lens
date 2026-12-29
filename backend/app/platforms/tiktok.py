"""TikTok: official Display API. It only returns videos of the account that authorised the token.

The public oEmbed endpoint is not used: since it stopped returning `thumbnail_url` it has no image.
https://developers.tiktok.com/doc/tiktok-api-v2-video-query
"""

import re
from collections.abc import Callable
from datetime import UTC, datetime

from .base import LiveCall, LivePost, PlatformAdapter, PostRef, RemoteImage


class TikTokAdapter(PlatformAdapter):
    platform = "tiktok"
    display_name = "TikTok"
    reverse_search_note = "API resmi TikTok tidak menyediakan pencarian gambar terbalik."
    search_note = "TikTok tidak membuka API pencarian untuk umum."
    import_note = (
        "butuh token Display API TikTok (TIKTOK_ACCESS_TOKEN) di server, "
        "dan hanya untuk video milik akun token tersebut."
    )
    hosts = frozenset({"tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com"})
    post_patterns = (
        (
            re.compile(r"[^/]+/@(?P<user>[\w.]{1,30})/(?P<kind>video|photo)/(?P<id>\d{5,25})"),
            "https://www.tiktok.com/@{user}/{kind}/{id}",
            False,
        ),
        (
            re.compile(r"(?P<host>v[mt]\.tiktok\.com)/(?P<id>\w{5,20})"),
            "https://{host}/{id}/",
            True,
        ),
        (re.compile(r"tiktok\.com/t/(?P<id>\w{5,20})"), "https://www.tiktok.com/t/{id}/", True),
    )
    media_host_suffixes = ("tiktokcdn.com", "tiktokcdn-us.com", "tiktokcdn-eu.com")

    def _posted_at(self, post_id: str) -> datetime | None:
        """The upper 32 bits of an id are the upload time in seconds."""
        return datetime.fromtimestamp(int(post_id) >> 32, UTC) if len(post_id) == 19 else None

    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        body = self._call(
            "POST",
            "https://open.tiktokapis.com/v2/video/query/",
            headers={"Authorization": f"Bearer {self._token}"},
            params={"fields": "id,title,cover_image_url"},
            json={"filters": {"video_ids": [ref.post_id]}},
        )
        videos = (body.get("data") or {}).get("videos") or []
        return [
            RemoteImage(video["cover_image_url"], video.get("title"))
            for video in videos
            if video.get("cover_image_url")
        ]

    def search_through(self, run: Callable[[LiveCall], dict], keywords: str) -> list[LivePost]:
        body = {"query": keywords, "limit": 20}  # 20 is the provider's maximum.
        answer = run(LiveCall("sft", "/free/tiktok/search", body=body))
        return self._read_posts(answer.get("videos"), self._provider_post)
