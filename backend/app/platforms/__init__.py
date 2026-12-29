"""Platform adapters. None of these platforms offers reverse image search in its API."""

from __future__ import annotations

import httpx

from ..config import Settings
from .base import LiveCall, LivePost, PlatformAdapter, PostRef, RemoteImage
from .bluesky import BlueskyAdapter
from .mastodon import MastodonAdapter
from .threads import ThreadsAdapter
from .tiktok import TikTokAdapter
from .x import XAdapter

__all__ = [
    "LiveCall",
    "LivePost",
    "PlatformAdapter",
    "PlatformRegistry",
    "PostRef",
    "RemoteImage",
]


class PlatformRegistry:
    def __init__(self, settings: Settings, http: httpx.Client) -> None:
        self.adapters: dict[str, PlatformAdapter] = {
            "threads": ThreadsAdapter(http, settings.threads_access_token),
            "x": XAdapter(http, settings.x_bearer_token),
            "tiktok": TikTokAdapter(http, settings.tiktok_access_token),
            "bluesky": BlueskyAdapter(http, None),
            "mastodon": MastodonAdapter(http, None),
        }

    def parse(self, url: str) -> PostRef | None:
        for adapter in self.adapters.values():
            if ref := adapter.parse(url):
                return ref
        return None
