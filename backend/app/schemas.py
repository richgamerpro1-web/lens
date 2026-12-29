from __future__ import annotations

from enum import StrEnum
from typing import Literal

from pydantic import BaseModel


class Platform(StrEnum):
    threads = "threads"
    x = "x"
    tiktok = "tiktok"
    bluesky = "bluesky"
    mastodon = "mastodon"


class MatchType(StrEnum):
    exact = "exact"
    similar = "similar"
    # Found on a platform by keyword, but the picture itself is different.
    topic = "topic"


class Sort(StrEnum):
    similarity_desc = "similarity_desc"
    similarity_asc = "similarity_asc"
    newest = "newest"


class ImageItem(BaseModel):
    id: str
    platform: Platform
    source_url: str
    author: str | None
    caption: str | None
    width: int
    height: int
    origin: Literal["user", "official_api", "live_search"]
    posted_at: str | None
    indexed_at: str
    thumbnail_path: str
    image_path: str


class ImagePage(BaseModel):
    items: list[ImageItem]
    page: int
    page_size: int
    total: int


class IndexResponse(BaseModel):
    created: int
    items: list[ImageItem]


class SearchResult(BaseModel):
    image: ImageItem
    match_type: MatchType
    # Null when there was no query image to compare with.
    score: float | None
    score_kind: Literal["phash_similarity", "cosine_similarity"] | None


class PlatformStatus(BaseModel):
    platform: Platform
    display_name: str
    automatic_search_available: bool
    automatic_search_message: str
    post_import_available: bool
    post_import_message: str
    indexed_images: int


class LiveStatus(BaseModel):
    """Outcome of the live keyword search on one platform."""

    platform: Platform
    # False when this server has no way to search the platform; then nothing was tried.
    available: bool
    found: int
    error: str | None
    # Set when the full phrase found nothing here and these single words were tried instead.
    broadened_to: str | None = None


class AiInsight(BaseModel):
    """What a vision AI saw in the query image. Exactly one of keywords and error is set."""

    provider: str | None = None
    description: str | None = None
    keywords: str | None = None
    keywords_en: str | None = None
    error: str | None = None


class SearchResponse(BaseModel):
    search_id: str
    created_at: str
    saved: bool
    query_kind: Literal["image", "post_url", "keywords"]
    exact_max_distance: int
    similar_threshold: float
    counts: dict[str, int]
    items: list[SearchResult]
    page: int
    page_size: int
    total: int
    score_note: str
    platforms: list[PlatformStatus]
    live: list[LiveStatus]
    ai: AiInsight | None


class HistoryItem(BaseModel):
    search_id: str
    created_at: str
    query_kind: Literal["image", "post_url", "keywords"]
    exact_count: int
    similar_count: int
    topic_count: int


class HistoryPage(BaseModel):
    items: list[HistoryItem]
    page: int
    page_size: int
    total: int


class Stats(BaseModel):
    indexed_images: int
    indexed_by_platform: dict[str, int]
    saved_searches: int
    matches_found: int


class Health(BaseModel):
    status: Literal["ok"]
    version: str
    model: str
    auth_required: bool
    live_platforms: list[Platform]  # Searched live by keyword.
    # Names of the vision AIs that may see an image when a search asks for ai_assist.
    ai_providers: list[str]
    max_upload_bytes: int
    default_exact_max_distance: int
    default_similar_threshold: float


class Deleted(BaseModel):
    deleted: int
