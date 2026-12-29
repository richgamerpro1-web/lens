"""Adapter contract shared by all platforms."""

from __future__ import annotations

import re
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from urllib.parse import urlsplit

import httpx

from ..errors import ApiError


@dataclass(frozen=True)
class PostRef:
    """A post link, normalised so that tracking parameters and host aliases do not matter."""

    platform: str
    post_id: str
    url: str
    is_short_link: bool = False
    author: str | None = None
    # Read from the post id, where the platform's ids contain the time.
    posted_at: datetime | None = None

    @property
    def key(self) -> str:
        return f"{self.platform}:{'short:' if self.is_short_link else ''}{self.post_id}"


@dataclass(frozen=True)
class RemoteImage:
    url: str
    caption: str | None = None
    posted_at: datetime | None = None


@dataclass(frozen=True)
class LivePost:
    """A public post found by keyword. [images] are candidates; the best match represents it."""

    ref: PostRef
    images: list[str]
    caption: str | None
    posted_at: datetime | None


@dataclass(frozen=True)
class LiveCall:
    """One call to a free data provider behind Monid."""

    provider: str
    endpoint: str
    query: dict | None = None
    body: dict | None = None


# (post URL, image URLs, caption, time)
_Found = tuple[str, list[str], str | None, datetime | None]


class PlatformAdapter(ABC):
    platform: str
    display_name: str
    # Verified against the official documentation in December 2026.
    reverse_search_note: str
    search_note: str  # Why there is no free search, or what limits it.
    import_note: str = ""
    hosts: frozenset[str]
    # (pattern for "host/path", URL template, is_short_link); each pattern has an `id` group.
    post_patterns: tuple[tuple[re.Pattern[str], str, bool], ...]
    media_host_suffixes: tuple[str, ...]

    def __init__(self, http: httpx.Client, token: str | None) -> None:
        self._http = http
        self._token = token

    @property
    def import_available(self) -> bool:
        return self._token is not None

    def parse(self, url: str) -> PostRef | None:
        try:
            parts = urlsplit(url.strip())
            port = parts.port
        except ValueError:
            return None
        host = (parts.hostname or "").removeprefix("www.")
        if parts.scheme not in ("http", "https") or port or parts.username or host not in self.hosts:
            return None
        for pattern, template, is_short in self.post_patterns:
            if match := pattern.fullmatch(f"{host}{parts.path.rstrip('/')}"):
                groups = match.groupdict()
                return PostRef(
                    self.platform,
                    groups["id"],
                    template.format(**groups),
                    is_short,
                    groups.get("user"),
                    None if is_short else self._posted_at(groups["id"]),
                )
        return None

    def _posted_at(self, post_id: str) -> datetime | None:
        return None

    @property
    def search_available(self) -> bool:
        """Whether the platform's own free API can search public posts by keyword."""
        return False

    def search(self, keywords: str) -> list[LivePost]:
        raise NotImplementedError

    def fetch_images(self, ref: PostRef) -> list[RemoteImage]:
        if not self.import_available:
            raise ApiError(
                422,
                "import_unavailable",
                f"Impor otomatis dari {self.display_name} belum tersedia: {self.import_note} "
                "Unggah gambarnya secara manual.",
            )
        if ref.is_short_link:
            raise ApiError(
                422, "short_link", "Tautan pendek tidak memuat ID postingan. Pakai tautan lengkap."
            )
        images = self._fetch_images(ref)
        if not images:
            raise ApiError(
                404,
                "post_without_image",
                f"{self.display_name} tidak mengembalikan gambar untuk postingan ini.",
            )
        return images

    @abstractmethod
    def _fetch_images(self, ref: PostRef) -> list[RemoteImage]: ...

    def search_through(self, run: Callable[[LiveCall], dict], keywords: str) -> list[LivePost]:
        """For platforms without a free search of their own: ask a free data provider."""
        raise NotImplementedError

    def _provider_post(self, item: dict) -> _Found:
        """One post in an answer of the provider "Simple Free Tools"."""
        return (
            item["url"],
            [item.get("thumbnailUrl")],
            item.get("text"),
            datetime.fromisoformat(item["postedAt"]),
        )

    def _read_posts(
        self, items: list[dict] | None, read: Callable[[dict], _Found | None]
    ) -> list[LivePost]:
        posts = {}
        for item in items or []:
            try:
                found = read(item)
                if found is None:
                    continue
                url, images, caption, posted_at = found
            except (KeyError, TypeError, ValueError, AttributeError, IndexError):
                continue  # One odd post must not hide the others.
            ref = self.parse(url)
            images = [image for image in images if image and self.allows_media_url(image)]
            if ref and images:
                posts.setdefault(ref.key, LivePost(ref, images, caption, posted_at))
        return list(posts.values())

    def _call(self, method: str, url: str, expect: type = dict, **kwargs):
        """One official API call. Limits are respected: a 429 is reported, never retried."""
        try:
            response = self._http.request(method, url, **kwargs)
        except httpx.HTTPError:
            raise ApiError(
                502, "platform_unreachable", f"API {self.display_name} tidak dapat dihubungi."
            ) from None
        if response.status_code == 429:
            retry_after = response.headers.get("retry-after")
            raise ApiError(
                429,
                "platform_rate_limited",
                f"Batas permintaan API {self.display_name} tercapai. Coba lagi nanti.",
                {"Retry-After": retry_after} if retry_after else None,
            )
        if response.status_code in (401, 403):
            raise ApiError(
                502,
                "platform_unauthorized",
                f"API {self.display_name} menolak akses."
                + (" Periksa token dan izinnya di server." if self._token else ""),
            )
        if response.status_code == 404:
            raise ApiError(404, "post_not_found", "Postingan tidak ditemukan atau tidak publik.")
        try:
            body = response.json() if response.is_success else None
        except ValueError:
            body = None
        if not isinstance(body, expect):
            raise ApiError(
                502, "platform_error", f"API {self.display_name} mengembalikan kesalahan."
            )
        return body

    def allows_media_url(self, url: str) -> bool:
        """Only HTTPS downloads from the platform's own media hosts (prevents SSRF)."""
        try:
            parts = urlsplit(url)
            host, port = parts.hostname or "", parts.port
        except ValueError:
            return False
        return (
            parts.scheme == "https"
            and port in (None, 443)
            and any(host == s or host.endswith("." + s) for s in self.media_host_suffixes)
        )

    def download(self, image: RemoteImage, max_bytes: int) -> bytes:
        failure = ApiError(
            502, "media_unavailable", f"Gambar dari {self.display_name} gagal diunduh."
        )
        return self._download(image.url, max_bytes, failure, redirects=2)

    def _download(self, url: str, max_bytes: int, failure: ApiError, redirects: int) -> bytes:
        if not self.allows_media_url(url):
            raise failure
        data = bytearray()
        try:
            with self._http.stream("GET", url, follow_redirects=False) as response:
                if redirects and response.next_request:
                    # Followed by hand, so that the next address is checked as well.
                    target = str(response.next_request.url)
                    return self._download(target, max_bytes, failure, redirects - 1)
                if response.status_code != 200:
                    raise failure
                for chunk in response.iter_bytes():
                    data += chunk
                    if len(data) > max_bytes:
                        raise failure
        except httpx.HTTPError:
            raise failure from None
        return bytes(data)
