"""Mastodon: official public API of mastodon.social. Free, without an account or token.

Its hashtag timelines also contain posts from the many servers it is connected with.
https://docs.joinmastodon.org/methods/timelines/#tag
"""

import html
import re
from datetime import datetime

from .base import LivePost, PlatformAdapter, PostRef, RemoteImage

_API = "https://mastodon.social/api/v1"


def _text(content: str) -> str:
    spaced = re.sub(r"<br[^>]*>|</p>", " ", content)
    return " ".join(html.unescape(re.sub(r"<[^>]+>", "", spaced)).split())


class MastodonAdapter(PlatformAdapter):
    platform = "mastodon"
    display_name = "Mastodon"
    reverse_search_note = "API resmi Mastodon tidak menyediakan pencarian gambar terbalik."
    search_note = ""
    hosts = frozenset({"mastodon.social"})
    post_patterns = (
        (
            re.compile(r"[^/]+/@(?P<user>[\w.-]+(?:@[\w.-]+)?)/(?P<id>\d{5,20})"),
            "https://mastodon.social/@{user}/{id}",
            False,
        ),
    )
    media_host_suffixes = ("files.mastodon.social",)
    import_available = True
    search_available = True

    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        post = self._call("GET", f"{_API}/statuses/{ref.post_id}")
        url, images, caption, posted_at = self._found(post, "url")
        return [RemoteImage(image, caption, posted_at) for image in images]

    def search(self, keywords: str) -> list[LivePost]:
        """Mastodon finds public posts by hashtag, which is one word: kartu kucing > kartukucing."""
        hashtag = re.sub(r"[\W_]+", "", keywords)
        if not hashtag:
            return []
        posts = self._call(
            "GET",
            f"{_API}/timelines/tag/{hashtag}",
            expect=list,
            params={"only_media": "true", "limit": "40"},
        )
        return self._read_posts(
            posts, lambda post: None if post["sensitive"] else self._found(post, "preview_url")
        )

    @staticmethod
    def _found(post: dict, size: str):
        # A video's own file is no picture, but its preview is.
        images = [
            media.get(size if media["type"] == "image" else "preview_url")
            for media in post["media_attachments"]
        ]
        return (
            f"https://mastodon.social/@{post['account']['acct']}/{post['id']}",
            [image for image in images if image],
            _text(post["content"]),
            datetime.fromisoformat(post["created_at"]),
        )
