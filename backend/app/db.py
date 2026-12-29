"""SQLite storage for image metadata, searches and their results."""

from __future__ import annotations

import sqlite3
import threading
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path

_SCHEMA = """
CREATE TABLE IF NOT EXISTS images (
    id          TEXT PRIMARY KEY,
    sha256      TEXT NOT NULL,
    phash       TEXT,
    platform    TEXT NOT NULL CHECK (platform IN ('threads', 'x', 'tiktok', 'bluesky', 'mastodon')),
    source_url  TEXT NOT NULL,
    post_key    TEXT NOT NULL,
    author      TEXT,
    caption     TEXT,
    width       INTEGER NOT NULL,
    height      INTEGER NOT NULL,
    origin      TEXT NOT NULL CHECK (origin IN ('user', 'official_api', 'live_search')),
    posted_at   TEXT,
    indexed_at  TEXT NOT NULL,
    -- NULL: part of the collection. Otherwise a live result that lives and dies with its search.
    search_id   TEXT REFERENCES searches (id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX IF NOT EXISTS images_once ON images (sha256, post_key) WHERE search_id IS NULL;
CREATE INDEX IF NOT EXISTS images_by_search ON images (search_id);
CREATE INDEX IF NOT EXISTS images_by_date ON images (indexed_at DESC);
CREATE INDEX IF NOT EXISTS images_by_post ON images (post_key);

CREATE TABLE IF NOT EXISTS searches (
    id                  TEXT PRIMARY KEY,
    created_at          TEXT NOT NULL,
    saved               INTEGER NOT NULL,
    query_kind          TEXT NOT NULL,
    exact_max_distance  INTEGER NOT NULL,
    similar_threshold   REAL NOT NULL,
    exact_count         INTEGER NOT NULL,
    similar_count       INTEGER NOT NULL,
    topic_count         INTEGER NOT NULL,
    live_status         TEXT NOT NULL,
    ai_insight          TEXT
);
CREATE INDEX IF NOT EXISTS searches_by_date ON searches (created_at DESC);

CREATE TABLE IF NOT EXISTS search_results (
    search_id   TEXT NOT NULL REFERENCES searches (id) ON DELETE CASCADE,
    image_id    TEXT NOT NULL REFERENCES images (id) ON DELETE CASCADE,
    match_type  TEXT NOT NULL CHECK (match_type IN ('exact', 'similar', 'topic')),
    score       REAL,
    position    INTEGER NOT NULL,
    PRIMARY KEY (search_id, image_id)
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS results_by_image ON search_results (image_id);

CREATE TABLE IF NOT EXISTS live_usage (
    day       TEXT PRIMARY KEY,
    searches  INTEGER NOT NULL
);
"""


class Database:
    def __init__(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        self._lock = threading.Lock()
        self._connection = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self._connection.row_factory = sqlite3.Row
        # secure_delete overwrites removed rows, so deleted data cannot be read from the file.
        self._connection.executescript(
            "PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA secure_delete=ON;" + _SCHEMA
        )
        path.chmod(0o600)

    @contextmanager
    def transaction(self) -> Iterator[sqlite3.Connection]:
        with self._lock:
            self._connection.execute("BEGIN IMMEDIATE")
            try:
                yield self._connection
            except BaseException:
                self._connection.execute("ROLLBACK")
                raise
            self._connection.execute("COMMIT")

    def all(self, sql: str, params: tuple | dict = ()) -> list[sqlite3.Row]:
        with self._lock:
            return self._connection.execute(sql, params).fetchall()

    def one(self, sql: str, params: tuple | dict = ()) -> sqlite3.Row | None:
        with self._lock:
            return self._connection.execute(sql, params).fetchone()

    def scalar(self, sql: str, params: tuple | dict = ()) -> int:
        return self.one(sql, params)[0]

    def close(self) -> None:
        with self._lock:
            self._connection.close()
