"""Application logic, independent of HTTP."""

from __future__ import annotations

import csv
import hashlib
import io
import json
import logging
import sqlite3
import threading
import uuid
from collections.abc import Callable, Iterator
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from functools import partial

import httpx
import numpy as np
from PIL import Image

from . import __version__
from . import schemas as s
from .ai import AiAssistant
from .clip import ClipEmbedder, Embedder
from .config import Settings
from .db import Database
from .errors import ApiError, not_found
from .images import ImageStore, decode_image
from .live import LiveSearch
from .phash import PHashIndex, compute_phash, hamming, phash_similarity
from .platforms import LivePost, PlatformAdapter, PlatformRegistry, PostRef, RemoteImage
from .vectors import VectorStore

log = logging.getLogger("social_lens")

MAX_SIMILAR_RESULTS = 200
MAX_LIVE_POSTS = 40  # Per platform.
FEW_LIVE_POSTS = 5  # With fewer, the words of a phrase are also searched one by one.
MAX_LIVE_IMAGES = 4  # Per post; carousels can have dozens.
MAX_LIVE_IMAGE_BYTES = 5 * 1024 * 1024
UNSAVED_SEARCH_LIFETIME = timedelta(hours=1)
SCORE_NOTE = (
    "Skor adalah ukuran kemiripan visual (kemiripan hash atau cosine similarity), "
    "bukan probabilitas kebenaran."
)
# The two score kinds use different scales, so exact matches always rank above similar ones.
_RANK = "CASE r.match_type WHEN 'exact' THEN 0 WHEN 'similar' THEN 1 ELSE 2 END"
_ORDER = {
    # Without a query image there is no score; then the platforms' own order counts.
    s.Sort.similarity_desc: f"{_RANK}, r.score DESC, r.position, i.id",
    s.Sort.similarity_asc: f"{_RANK} DESC, r.score, r.position DESC, i.id",
    s.Sort.newest: "COALESCE(i.posted_at, i.indexed_at) DESC, i.id",
}
_SCORE_KIND = {"exact": "phash_similarity", "similar": "cosine_similarity"}


@dataclass(frozen=True)
class Query:
    """What a search compares with. The fingerprint is missing when only keywords were given."""

    phash: int | None = None
    vector: np.ndarray | None = field(default=None, repr=False)


@dataclass(frozen=True)
class Match:
    kind: str
    score: float | None
    position: int = 0


@dataclass(frozen=True)
class LiveResult:
    image_id: str
    post: LivePost
    size: tuple[int, int]
    match: Match


def _now() -> str:
    return _timestamp(datetime.now(UTC))


def _timestamp(moment: datetime) -> str:
    return moment.isoformat(timespec="milliseconds").replace("+00:00", "Z")


def _image_item(row: sqlite3.Row) -> s.ImageItem:
    return s.ImageItem(
        id=row["id"],
        platform=row["platform"],
        source_url=row["source_url"],
        author=row["author"],
        caption=row["caption"],
        width=row["width"],
        height=row["height"],
        origin=row["origin"],
        posted_at=row["posted_at"],
        indexed_at=row["indexed_at"],
        thumbnail_path=f"/images/{row['id']}/thumbnail",
        image_path=f"/images/{row['id']}/file",
    )


def _csv_cell(value: object) -> object:
    """Neutralise text that a spreadsheet would run as a formula."""
    if isinstance(value, str) and value.lstrip()[:1] in ("=", "+", "-", "@"):
        return "'" + value
    return value


def _find_posts(
    find: Callable[[str], list[LivePost]], phrases: list[str], enough: int
) -> tuple[list[LivePost], str | None]:
    """Search each phrase and, if that yields too little, its single words.

    Returns the posts and the words that were added. Unrelated posts that a loose word brings in
    do no harm: the comparison with the image sorts them to the end.
    """
    posts = {post.ref.key: post for phrase in phrases for post in find(phrase)}
    words = [word for word in phrases[0].split() if len(word) > 2][:2]
    if len(posts) >= enough or len(words) < 2:
        return list(posts.values()), None
    before = len(posts)
    for word in words:
        for post in find(word):
            posts.setdefault(post.ref.key, post)
    return list(posts.values()), ", ".join(words) if len(posts) > before else None


class SocialLens:
    def __init__(
        self,
        settings: Settings,
        embedder: Embedder | None = None,
        http: httpx.Client | None = None,
    ) -> None:
        self.settings = settings
        self.embedder = embedder or ClipEmbedder(settings.model_path)
        self._http = http or httpx.Client(
            timeout=15, headers={"User-Agent": f"SocialLensAI/{__version__}"}
        )
        self.platforms = PlatformRegistry(settings, self._http)
        self.db = Database(settings.data_dir / "social_lens.db")
        self.files = ImageStore(settings.data_dir / "images")
        self.vectors = VectorStore(
            self.embedder.name,
            settings.data_dir / "vectors",
            settings.qdrant_url,
            settings.qdrant_api_key,
        )
        self.live = (
            LiveSearch(self._http, settings.monid_api_key) if settings.monid_api_key else None
        )
        self.ai = AiAssistant(self._http, settings.ai_providers)
        self.hashes = PHashIndex()
        # Bounds peak RAM: at most two images are decoded and embedded at the same time.
        self._processing = threading.BoundedSemaphore(2)
        self._restore_indexes()

    def close(self) -> None:
        self.vectors.close()
        self.db.close()
        self._http.close()

    def _restore_indexes(self) -> None:
        """Load the hashes, and re-embed images the vector store lacks (new model or server)."""
        everything = self.db.all("SELECT id, phash, search_id FROM images")
        self.files.delete_all_except({row["id"] for row in everything})
        rows = [row for row in everything if row["search_id"] is None]
        for row in rows:
            if row["phash"]:
                self.hashes.add(row["id"], int(row["phash"], 16))
        if self.vectors.count() == len(rows):
            return
        for start in range(0, len(rows), 500):
            ids = [row["id"] for row in rows[start : start + 500]]
            for image_id in set(ids) - self.vectors.existing(ids):
                try:
                    with Image.open(self.files.path(image_id)) as image:
                        self.vectors.upsert(image_id, self.embedder.embed(image))
                except OSError:
                    log.warning("Stored file of image %s is missing", image_id)

    # Index ---------------------------------------------------------------------------------

    def index_image(
        self,
        source_url: str,
        data: bytes | None,
        platform: s.Platform | None = None,
        caption: str | None = None,
    ) -> s.IndexResponse:
        ref = self._parse_post(source_url)
        if platform and platform.value != ref.platform:
            raise ApiError(
                422, "platform_mismatch", f"Tautan ini milik {ref.platform}, bukan {platform.value}."
            )
        if data is not None:
            sources = [(data, caption, ref.posted_at, "user")]
        else:
            adapter = self.platforms.adapters[ref.platform]
            sources = [
                (
                    adapter.download(remote, self.settings.max_upload_bytes),
                    caption or remote.caption,
                    remote.posted_at or ref.posted_at,
                    "official_api",
                )
                for remote in adapter.fetch_images(ref)
            ]
        added = [self._add(ref, *source) for source in sources]
        return s.IndexResponse(
            created=sum(created for _, created in added), items=[item for item, _ in added]
        )

    def _add(
        self,
        ref: PostRef,
        data: bytes,
        caption: str | None,
        posted_at: datetime | None,
        origin: str,
    ) -> tuple[s.ImageItem, bool]:
        digest = hashlib.sha256(data).hexdigest()
        duplicate = (
            "SELECT * FROM images WHERE sha256 = ? AND post_key = ? AND search_id IS NULL"
        )
        if row := self.db.one(duplicate, (digest, ref.key)):
            return _image_item(row), False

        image_id = str(uuid.uuid4())
        with self._processing:
            image, _ = decode_image(data, self.settings.max_pixels)
            phash = compute_phash(image)
            vector = self.embedder.embed(image)
            self.files.save(image_id, image)
        try:
            self.vectors.upsert(image_id, vector)
            with self.db.transaction() as tx:
                tx.execute(
                    "INSERT INTO images (id, sha256, phash, platform, source_url, post_key, author,"
                    " caption, width, height, origin, posted_at, indexed_at)"
                    " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (
                        image_id,
                        digest,
                        None if phash is None else f"{phash:016x}",
                        ref.platform,
                        ref.url,
                        ref.key,
                        ref.author,
                        (caption or "").strip()[:500] or None,
                        image.width,
                        image.height,
                        origin,
                        posted_at and _timestamp(posted_at),
                        _now(),
                    ),
                )
        except Exception as error:
            self.files.delete(image_id)
            self.vectors.delete([image_id])
            # Two identical uploads raced each other; the first one is already stored.
            if isinstance(error, sqlite3.IntegrityError) and (
                row := self.db.one(duplicate, (digest, ref.key))
            ):
                return _image_item(row), False
            raise
        if phash is not None:
            self.hashes.add(image_id, phash)
        return _image_item(self._image_row(image_id)), True

    def list_images(self, platform: s.Platform | None, page: int, page_size: int) -> s.ImagePage:
        where, params = "WHERE search_id IS NULL", ()
        if platform:
            where, params = where + " AND platform = ?", (platform.value,)
        rows = self.db.all(
            f"SELECT * FROM images {where} ORDER BY indexed_at DESC, id LIMIT ? OFFSET ?",
            (*params, page_size, (page - 1) * page_size),
        )
        return s.ImagePage(
            items=[_image_item(row) for row in rows],
            page=page,
            page_size=page_size,
            total=self.db.scalar(f"SELECT COUNT(*) FROM images {where}", params),
        )

    def _image_row(self, image_id: str) -> sqlite3.Row:
        row = self.db.one("SELECT * FROM images WHERE id = ?", (image_id,))
        if row is None:
            raise not_found("Gambar")
        return row

    def image_file(self, image_id: str, thumbnail: bool):
        row = self._image_row(image_id)
        # Of a live result only the thumbnail is kept.
        path = self.files.path(image_id, thumbnail or row["search_id"] is not None)
        if not path.is_file():
            raise not_found("Berkas gambar")
        return path

    def delete_image(self, image_id: str) -> None:
        self._image_row(image_id)
        # The row goes last: if an earlier step fails, the image stays listed and can be retried.
        self.vectors.delete([image_id])
        self.hashes.remove(image_id)
        self.files.delete(image_id)
        with self.db.transaction() as tx:
            tx.execute("DELETE FROM images WHERE id = ?", (image_id,))

    # Search --------------------------------------------------------------------------------

    def search(
        self,
        data: bytes | None,
        post_url: str | None,
        keywords: str | None,
        exact_max_distance: int | None,
        similar_threshold: float | None,
        save_history: bool,
        ai_assist: bool = False,
    ) -> str:
        """Run a search and return its id. The query image itself is never written to disk.

        An image or post is matched against the collection. Keywords additionally search the
        platforms live; those results are then compared with the image, if there is one.
        With ai_assist, a vision AI may see an image that came without keywords to suggest some.
        """
        if data is not None and post_url:
            raise ApiError(422, "validation_error", "Kirim gambar atau post_url, bukan keduanya.")
        if data is None and not post_url and not keywords:
            raise ApiError(422, "validation_error", "Kirim gambar, post_url, atau keywords.")
        distance = self.settings.exact_max_distance if exact_max_distance is None else (
            exact_max_distance
        )
        threshold = self.settings.similar_threshold if similar_threshold is None else (
            similar_threshold
        )
        # The image is checked first, so a broken file never costs a paid call.
        if data is not None:
            kind, query = "image", self._fingerprint(data)
        elif post_url:
            kind, query = "post_url", self._post_query(post_url)
        else:
            kind, query = "keywords", Query()

        insight = None
        phrases = [keywords] if keywords else []
        if ai_assist and data is not None and not keywords and self.ai.providers:
            insight = self._ask_ai(data)
            phrases = [p for p in (insight.keywords, insight.keywords_en) if p]

        results = self._search_collection(query, distance, threshold)
        live, status = [], []
        if phrases:
            live, status = self._search_live(phrases, query, distance, threshold)
        return self._store_search(
            results, live, status, insight, kind, distance, threshold, save_history
        )

    def _ask_ai(self, data: bytes) -> s.AiInsight:
        with self._processing:
            image, _ = decode_image(data, self.settings.max_pixels)
        insight = self.ai.look_at(image)
        if insight is None:
            return s.AiInsight(error="AI sedang tidak tersedia. Isi kata kunci secara manual.")
        return s.AiInsight(
            provider=insight.provider,
            description=insight.description or None,
            keywords=insight.keywords,
            keywords_en=insight.keywords_en,
        )

    def _search_collection(
        self, query: Query, distance: int, threshold: float
    ) -> dict[str, Match]:
        exact = self.hashes.search(query.phash, distance) if query.phash is not None else []
        results = {
            hit.image_id: Match("exact", phash_similarity(hit.distance)) for hit in exact
        }
        if query.vector is not None:
            # Exact matches also rank first here, so they must not eat into the similar quota.
            limit = MAX_SIMILAR_RESULTS + len(exact)
            for image_id, score in self.vectors.search(query.vector, threshold, limit):
                results.setdefault(image_id, Match("similar", min(1.0, score)))
        return results

    @property
    def live_platforms(self) -> list[str]:
        """Platforms that can be searched by keyword: for free, or through the paid provider."""
        return [
            name
            for name, adapter in self.platforms.adapters.items()
            if adapter.search_available or self.live
        ]

    def _search_live(
        self, phrases: list[str], query: Query, distance: int, threshold: float
    ) -> tuple[list[LiveResult], list[s.LiveStatus]]:
        """Search all platforms at once. A platform that fails is reported; the others count."""
        adapters = list(self.platforms.adapters.values())
        needs_payment = self.live and not all(a.search_available for a in adapters)
        may_pay = needs_payment and self._reserve_live_search()

        def one_platform(adapter) -> tuple[list[LiveResult], s.LiveStatus]:
            status = s.LiveStatus(
                platform=adapter.platform,
                available=adapter.platform in self.live_platforms,
                found=0,
                error=None,
            )
            if not status.available:
                return [], status
            try:
                if adapter.search_available:
                    posts, status.broadened_to = _find_posts(
                        adapter.search, phrases, FEW_LIVE_POSTS
                    )
                elif may_pay:
                    # Every extra answer costs money, so other words only follow on nothing.
                    posts, status.broadened_to = _find_posts(
                        partial(self.live.find, adapter), phrases[:1], 1
                    )
                else:
                    status.error = "Batas pencarian berbayar hari ini tercapai."
                    return [], status
            except ApiError as error:
                status.error = error.message
                return [], status
            posts = posts[:MAX_LIVE_POSTS]
            with ThreadPoolExecutor(8) as downloads:
                pictures = downloads.map(self._download_post, posts)
                compared = [
                    self._compare_post(post, position, images, query, distance, threshold)
                    for position, (post, images) in enumerate(zip(posts, pictures, strict=True))
                ]
            results = [result for result in compared if result]
            status.found = len(results)
            return results, status

        with ThreadPoolExecutor(len(adapters)) as pool:
            outcomes = list(pool.map(one_platform, adapters))
        return [r for results, _ in outcomes for r in results], [status for _, status in outcomes]

    def _reserve_live_search(self) -> bool:
        """Count a live search against today's limit, which protects the paid balance."""
        with self.db.transaction() as tx:
            row = tx.execute(
                "INSERT INTO live_usage VALUES (?, 1)"
                " ON CONFLICT (day) DO UPDATE SET searches = searches + 1 RETURNING searches",
                (_now()[:10],),
            ).fetchone()
        return row["searches"] <= self.settings.live_daily_limit

    def _download_post(self, post: LivePost) -> list[bytes]:
        adapter = self.platforms.adapters[post.ref.platform]
        images = []
        for url in post.images[:MAX_LIVE_IMAGES]:
            try:
                images.append(adapter.download(RemoteImage(url), MAX_LIVE_IMAGE_BYTES))
            except ApiError:
                continue
        return images

    def _compare_post(
        self,
        post: LivePost,
        position: int,
        images: list[bytes],
        query: Query,
        distance: int,
        threshold: float,
    ) -> LiveResult | None:
        """Represent a post by its picture that is closest to the query image."""
        rank = {"exact": 2, "similar": 1, "topic": 0}
        best = None
        for data in images:
            with self._processing:
                try:
                    image, _ = decode_image(data, self.settings.max_pixels)
                except ApiError:
                    continue
                match = self._match(image, query, distance, threshold, position)
            if best is None or (rank[match.kind], match.score or 0) > (
                rank[best[1].kind],
                best[1].score or 0,
            ):
                best = image, match
            if query.vector is None:
                break  # Nothing to compare with: the first picture represents the post.
        if best is None:
            return None
        image, match = best
        image_id = str(uuid.uuid4())
        self.files.save(image_id, image, thumbnail_only=True)
        return LiveResult(image_id, post, image.size, match)

    def _match(
        self, image: Image.Image, query: Query, distance: int, threshold: float, position: int
    ) -> Match:
        if query.vector is None:
            return Match("topic", None, position)
        phash = compute_phash(image) if query.phash is not None else None
        if phash is not None and (bits := hamming(phash, query.phash)) <= distance:
            return Match("exact", phash_similarity(bits), position)
        score = max(0.0, min(1.0, float(query.vector @ self.embedder.embed(image))))
        return Match("similar" if score >= threshold else "topic", score, position)

    def _store_search(
        self,
        results: dict[str, Match],
        live: list[LiveResult],
        status: list[s.LiveStatus],
        insight: s.AiInsight | None,
        query_kind: str,
        distance: int,
        threshold: float,
        saved: bool,
    ) -> str:
        search_id = str(uuid.uuid4())
        expired = _timestamp(datetime.now(UTC) - UNSAVED_SEARCH_LIFETIME)
        self._delete_searches("saved = 0 AND created_at < ?", (expired,))
        with self.db.transaction() as tx:
            tx.execute(
                "INSERT INTO searches VALUES (?,?,?,?,?,?,0,0,0,?,?)",
                (
                    search_id,
                    _now(),
                    saved,
                    query_kind,
                    distance,
                    threshold,
                    json.dumps([entry.model_dump(mode="json") for entry in status]),
                    insight and insight.model_dump_json(),
                ),
            )
            tx.executemany(
                "INSERT INTO images (id, sha256, platform, source_url, post_key, author, caption,"
                " width, height, origin, posted_at, indexed_at, search_id)"
                " VALUES (?,'',?,?,?,?,?,?,?,'live_search',?,?,?)",
                [
                    (
                        result.image_id,
                        result.post.ref.platform,
                        result.post.ref.url,
                        result.post.ref.key,
                        result.post.ref.author,
                        (result.post.caption or "").strip()[:500] or None,
                        *result.size,
                        result.post.posted_at and _timestamp(result.post.posted_at),
                        _now(),
                        search_id,
                    )
                    for result in live
                ],
            )
            results = results | {result.image_id: result.match for result in live}
            # The SELECT skips images that were deleted while this search was running.
            tx.executemany(
                "INSERT INTO search_results SELECT ?, id, ?, ?, ? FROM images WHERE id = ?",
                [
                    (search_id, match.kind, match.score, match.position, image_id)
                    for image_id, match in results.items()
                ],
            )
            tx.execute(
                "UPDATE searches SET"
                " exact_count = (SELECT COUNT(*) FROM search_results"
                "   WHERE search_id = searches.id AND match_type = 'exact'),"
                " similar_count = (SELECT COUNT(*) FROM search_results"
                "   WHERE search_id = searches.id AND match_type = 'similar'),"
                " topic_count = (SELECT COUNT(*) FROM search_results"
                "   WHERE search_id = searches.id AND match_type = 'topic')"
                " WHERE id = ?",
                (search_id,),
            )
        return search_id

    def _delete_searches(self, where: str, params: tuple = ()) -> int:
        """Delete searches together with the rows and files of their live results."""
        with self.db.transaction() as tx:
            images = tx.execute(
                f"SELECT id FROM images WHERE search_id IN (SELECT id FROM searches WHERE {where})",
                params,
            ).fetchall()
            deleted = tx.execute(f"DELETE FROM searches WHERE {where}", params).rowcount
        for row in images:
            self.files.delete(row["id"])
        return deleted

    def _fingerprint(self, data: bytes) -> Query:
        with self._processing:
            image, _ = decode_image(data, self.settings.max_pixels)
            return Query(compute_phash(image), self.embedder.embed(image))

    def _parse_post(self, url: str) -> PostRef:
        ref = self.platforms.parse(url)
        if ref is None:
            raise ApiError(
                422, "invalid_post_url", "Tautan harus berupa postingan Threads, X, TikTok, "
                "Bluesky, atau mastodon.social."
            )
        return ref

    def _post_query(self, url: str) -> Query:
        ref = self._parse_post(url)
        row = self.db.one(
            "SELECT id, phash FROM images WHERE post_key = ? AND search_id IS NULL"
            " ORDER BY indexed_at LIMIT 1",
            (ref.key,),
        )
        if row and (vector := self.vectors.get(row["id"])) is not None:
            return Query(int(row["phash"], 16) if row["phash"] else None, vector)
        adapter = self.platforms.adapters[ref.platform]
        remote = adapter.fetch_images(ref)[0]
        return self._fingerprint(adapter.download(remote, self.settings.max_upload_bytes))

    def search_page(
        self,
        search_id: str,
        platform: s.Platform | None,
        match: s.MatchType | None,
        sort: s.Sort,
        page: int,
        page_size: int,
    ) -> s.SearchResponse:
        search = self._search_row(search_id)
        rows = self.db.all(
            "SELECT i.platform, r.match_type, COUNT(*) AS n FROM search_results r"
            " JOIN images i ON i.id = r.image_id WHERE r.search_id = ?"
            " GROUP BY i.platform, r.match_type",
            (search_id,),
        )

        # Each filter's counts respect the other filter, so a chip shows what a tap would return.
        def count(platform: str | None, match: str | None) -> int:
            return sum(
                row["n"]
                for row in rows
                if platform in (None, row["platform"]) and match in (None, row["match_type"])
            )

        counts = {"all": count(None, match)}
        counts |= {p.value: count(p.value, match) for p in s.Platform}
        counts |= {m.value: count(platform, m.value) for m in s.MatchType}

        return s.SearchResponse(
            search_id=search_id,
            created_at=search["created_at"],
            saved=bool(search["saved"]),
            query_kind=search["query_kind"],
            exact_max_distance=search["exact_max_distance"],
            similar_threshold=search["similar_threshold"],
            counts=counts,
            items=self._results(search_id, platform, match, sort, page_size, (page - 1) * page_size),
            page=page,
            page_size=page_size,
            total=count(platform, match),
            score_note=SCORE_NOTE,
            platforms=self.platform_statuses(),
            live=json.loads(search["live_status"]),
            ai=search["ai_insight"] and json.loads(search["ai_insight"]),
        )

    def _search_row(self, search_id: str) -> sqlite3.Row:
        row = self.db.one("SELECT * FROM searches WHERE id = ?", (search_id,))
        if row is None:
            raise not_found("Hasil pencarian")
        return row

    def _results(
        self,
        search_id: str,
        platform: s.Platform | None,
        match: s.MatchType | None,
        sort: s.Sort,
        limit: int = -1,
        offset: int = 0,
    ) -> list[s.SearchResult]:
        rows = self.db.all(
            "SELECT i.*, r.match_type, r.score FROM search_results r"
            " JOIN images i ON i.id = r.image_id"
            " WHERE r.search_id = :search"
            " AND (:platform IS NULL OR i.platform = :platform)"
            " AND (:match IS NULL OR r.match_type = :match)"
            f" ORDER BY {_ORDER[sort]} LIMIT :limit OFFSET :offset",
            {
                "search": search_id,
                "platform": platform and platform.value,
                "match": match and match.value,
                "limit": limit,
                "offset": offset,
            },
        )
        return [
            s.SearchResult(
                image=_image_item(row),
                match_type=row["match_type"],
                score=None if row["score"] is None else round(row["score"], 4),
                score_kind=None
                if row["score"] is None
                else _SCORE_KIND.get(row["match_type"], "cosine_similarity"),
            )
            for row in rows
        ]

    # History, statistics, export -----------------------------------------------------------

    def history(self, page: int, page_size: int) -> s.HistoryPage:
        rows = self.db.all(
            "SELECT * FROM searches WHERE saved = 1 ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
            (page_size, (page - 1) * page_size),
        )
        return s.HistoryPage(
            items=[
                s.HistoryItem(
                    search_id=row["id"],
                    created_at=row["created_at"],
                    query_kind=row["query_kind"],
                    exact_count=row["exact_count"],
                    similar_count=row["similar_count"],
                    topic_count=row["topic_count"],
                )
                for row in rows
            ],
            page=page,
            page_size=page_size,
            total=self.db.scalar("SELECT COUNT(*) FROM searches WHERE saved = 1"),
        )

    def delete_search(self, search_id: str) -> None:
        self._search_row(search_id)
        self._delete_searches("id = ?", (search_id,))

    def clear_history(self) -> int:
        return self._delete_searches("1")

    def stats(self) -> s.Stats:
        by_platform = self._indexed_by_platform()
        found = self.db.scalar(
            "SELECT COALESCE(SUM(exact_count + similar_count + topic_count), 0) FROM searches WHERE saved = 1"
        )
        return s.Stats(
            indexed_images=sum(by_platform.values()),
            indexed_by_platform=by_platform,
            saved_searches=self.db.scalar("SELECT COUNT(*) FROM searches WHERE saved = 1"),
            matches_found=found,
        )

    def _indexed_by_platform(self) -> dict[str, int]:
        rows = self.db.all(
            "SELECT platform, COUNT(*) AS n FROM images WHERE search_id IS NULL GROUP BY platform"
        )
        return {p.value: 0 for p in s.Platform} | {row["platform"]: row["n"] for row in rows}

    def _search_message(self, adapter: PlatformAdapter) -> str:
        name, reverse = adapter.display_name, adapter.reverse_search_note
        compared = f"{reverse} Karena itu gambar dibandingkan di server ini."
        if adapter.search_available:
            return (
                f"Postingan publik {name} dicari gratis dengan kata kunci lewat API resminya. "
                f"{adapter.search_note} {compared}"
            ).replace("  ", " ")
        if self.live:
            return (
                f"Postingan publik {name} dicari dengan kata kunci lewat Monid, penyedia data "
                f"pihak ketiga yang berbayar. {compared}"
            )
        return (
            f"Pencarian otomatis belum tersedia. {adapter.search_note} {reverse} "
            "Hasil berasal dari gambar yang ditambahkan ke koleksi."
        )

    def platform_statuses(self) -> list[s.PlatformStatus]:
        indexed = self._indexed_by_platform()
        return [
            s.PlatformStatus(
                platform=adapter.platform,
                display_name=adapter.display_name,
                automatic_search_available=adapter.platform in self.live_platforms,
                automatic_search_message=self._search_message(adapter),
                post_import_available=adapter.import_available,
                post_import_message=(
                    "Impor postingan lewat API resmi tersedia."
                    if adapter.import_available
                    else f"Impor otomatis {adapter.import_note}"
                ),
                indexed_images=indexed[adapter.platform],
            )
            for adapter in self.platforms.adapters.values()
        ]

    def export_csv(self, search_id: str | None) -> Iterator[str]:
        """Export one search's results, or the whole index when no search is given."""
        base = ["platform", "source_url", "author", "caption", "width", "height", "origin", "posted_at",
                "indexed_at"]
        if search_id:
            self._search_row(search_id)
            header = ["match_type", "score", "score_kind", *base]
            rows = (
                [r.match_type.value, r.score, r.score_kind, *self._csv_image(r.image)]
                for r in self._results(search_id, None, None, s.Sort.similarity_desc)
            )
        else:
            header = base
            rows = (
                self._csv_image(_image_item(row))
                for row in self.db.all(
                    "SELECT * FROM images WHERE search_id IS NULL ORDER BY indexed_at DESC, id"
                )
            )
        return self._write_csv(header, rows)

    @staticmethod
    def _csv_image(item: s.ImageItem) -> list[object]:
        return [
            item.platform.value,
            item.source_url,
            item.author or "",
            item.caption or "",
            item.width,
            item.height,
            item.origin,
            item.posted_at,
            item.indexed_at,
        ]

    @staticmethod
    def _write_csv(header: list[str], rows: Iterator[list[object]]) -> Iterator[str]:
        buffer = io.StringIO()
        writer = csv.writer(buffer)
        buffer.write("\ufeff")  # Lets Excel recognise UTF-8.
        writer.writerow(header)
        for row in rows:
            writer.writerow([_csv_cell(value) for value in row])
            yield buffer.getvalue()
            buffer.seek(0)
            buffer.truncate()
        yield buffer.getvalue()
