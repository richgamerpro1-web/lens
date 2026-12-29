"""Bluesky: official public API. Free, without an account or token.

"Many Bluesky Lexicon endpoints are public, and do not require authentication."
https://bsky.network/docs/advanced-guides/api-directory
"""

import re
from datetime import datetime

from .base import LivePost, PlatformAdapter, PostRef, RemoteImage

_API = "https://api.bsky.app/xrpc"
# "!no-unauthenticated" is an author's wish not to be shown to people without an account.
_HIDDEN = {
    "!no-unauthenticated", "!hide", "!warn", "porn", "sexual", "nudity", "graphic-media", "gore",
}


def _pictures(embed: dict | None, size: str) -> list[str]:
    embed = embed or {}
    embed = embed.get("media") or embed  # A quoted post can come with pictures of its own.
    urls = [image.get(size) for image in embed.get("images") or []]
    # The still of a video, or the picture of a link card.
    urls += [embed.get("thumbnail"), (embed.get("external") or {}).get("thumb")]
    return [url for url in urls if url]


def _visible(post: dict) -> bool:
    labels = [*(post.get("labels") or []), *(post["author"].get("labels") or [])]
    return _HIDDEN.isdisjoint(label.get("val") for label in labels)


class BlueskyAdapter(PlatformAdapter):
    platform = "bluesky"
    display_name = "Bluesky"
    reverse_search_note = "API resmi Bluesky tidak menyediakan pencarian gambar terbalik."
    search_note = ""
    hosts = frozenset({"bsky.app"})
    post_patterns = (
        (
            re.compile(r"[^/]+/profile/(?P<user>[\w.:-]{3,253})/post/(?P<id>[a-z2-7]{13})"),
            "https://bsky.app/profile/{user}/post/{id}",
            False,
        ),
    )
    media_host_suffixes = ("bsky.app",)
    import_available = True
    search_available = True

    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        did = ref.author
        if not did.startswith("did:"):
            identity = f"{_API}/com.atproto.identity.resolveHandle"
            did = self._call("GET", identity, params={"handle": did}).get("did")
        uri = f"at://{did}/app.bsky.feed.post/{ref.post_id}"
        body = self._call("GET", f"{_API}/app.bsky.feed.getPosts", params={"uris": uri})
        return [
            RemoteImage(
                url, post["record"].get("text"), datetime.fromisoformat(post["indexedAt"])
            )
            for post in body.get("posts") or []
            if _visible(post)
            for url in _pictures(post.get("embed"), "fullsize")
        ]

    def search(self, keywords: str) -> list[LivePost]:
        params = {"q": keywords, "sort": "top", "limit": "100"}
        body = self._call("GET", f"{_API}/app.bsky.feed.searchPosts", params=params)
        return self._read_posts(body.get("posts"), self._found)

    @staticmethod
    def _found(post: dict):
        if not _visible(post):
            return None
        author = post["author"]
        # An account whose domain name broke has no usable handle.
        user = author["did"] if author["handle"] == "handle.invalid" else author["handle"]
        return (
            f"https://bsky.app/profile/{user}/post/{post['uri'].rsplit('/', 1)[1]}",
            _pictures(post.get("embed"), "thumb"),
            post["record"].get("text"),
            datetime.fromisoformat(post["indexedAt"]),
        )
