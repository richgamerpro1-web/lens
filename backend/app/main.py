"""HTTP layer. Start with: uvicorn app.main:create_app --factory --host 0.0.0.0 --port 8000"""

from __future__ import annotations

import logging
import secrets
from contextlib import asynccontextmanager
from typing import Annotated
from uuid import UUID

import httpx
from fastapi import APIRouter, Depends, FastAPI, File, Form, Header, Query, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from starlette.concurrency import run_in_threadpool
from starlette.exceptions import HTTPException

from . import __version__
from . import schemas as s
from .clip import Embedder
from .config import Settings
from .errors import ApiError, file_too_large
from .service import SocialLens

log = logging.getLogger("social_lens")

_FORM_OVERHEAD = 64 * 1024  # Multipart boundaries and text fields around the file.


class _BodyTooLarge(HTTPException):
    def __init__(self) -> None:
        super().__init__(413)


class BodyLimitMiddleware:
    """Stops oversized bodies while they arrive, before they fill the disk or memory."""

    def __init__(self, app, limit: int) -> None:
        self.app = app
        self.limit = limit

    async def __call__(self, scope, receive, send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        received = 0

        async def limited_receive():
            nonlocal received
            message = await receive()
            received += len(message.get("body", b""))
            if received > self.limit:
                raise _BodyTooLarge
            return message

        await self.app(scope, limited_receive, send)


def _error(
    status: int, code: str, message: str, headers: dict[str, str] | None = None
) -> JSONResponse:
    return JSONResponse({"error": {"code": code, "message": message}}, status, headers)


def _service(request: Request) -> SocialLens:
    return request.app.state.service


def _authorise(request: Request, x_api_key: Annotated[str | None, Header()] = None) -> None:
    expected = request.app.state.service.settings.api_key
    if expected and not secrets.compare_digest((x_api_key or "").encode(), expected.encode()):
        raise ApiError(401, "unauthorized", "Kunci API server salah atau belum diisi.")


Service = Annotated[SocialLens, Depends(_service)]
Page = Annotated[int, Query(ge=1, le=100_000)]
PageSize = Annotated[int, Query(ge=1, le=100)]


async def _read(file: UploadFile | None, limit: int) -> bytes | None:
    if file is None:
        return None
    data = await file.read(limit + 1)
    if len(data) > limit:
        raise file_too_large(limit)
    return data


def create_app(
    settings: Settings | None = None,
    embedder: Embedder | None = None,
    http: httpx.Client | None = None,
) -> FastAPI:
    settings = settings or Settings.from_env()
    # httpx logs full URLs at INFO, and the Threads API takes its token as a query parameter.
    logging.getLogger("httpx").setLevel(logging.WARNING)

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        if not settings.api_key:
            log.warning("SOCIAL_LENS_API_KEY is not set: anyone who can reach this server can use it")
        app.state.service = await run_in_threadpool(SocialLens, settings, embedder, http)
        yield
        app.state.service.close()

    app = FastAPI(title="Social Lens AI", version=__version__, lifespan=lifespan)
    app.add_middleware(BodyLimitMiddleware, limit=settings.max_upload_bytes + _FORM_OVERHEAD)

    @app.exception_handler(ApiError)
    async def handle_api_error(_: Request, error: ApiError):
        return _error(error.status, error.code, error.message, error.headers)

    @app.exception_handler(HTTPException)
    async def handle_http_error(_: Request, error: HTTPException):
        if isinstance(error, _BodyTooLarge):
            large = file_too_large(settings.max_upload_bytes)
            # The rest of the body is unread, so this connection cannot be reused.
            return _error(large.status, large.code, large.message, {"Connection": "close"})
        return _error(error.status_code, "http_error", str(error.detail), error.headers)

    @app.exception_handler(RequestValidationError)
    async def handle_validation(_: Request, error: RequestValidationError):
        fields = sorted({str(e["loc"][-1]) for e in error.errors()})
        return _error(422, "validation_error", f"Parameter tidak valid: {', '.join(fields)}.")

    @app.exception_handler(Exception)
    async def handle_unexpected(request: Request, error: Exception):
        # The type is enough to investigate; messages may contain user data.
        log.error("%s %s failed: %s", request.method, request.url.path, type(error).__name__)
        return _error(500, "internal_error", "Terjadi kesalahan di server.")

    @app.get("/health")
    def health(service: Service) -> s.Health:
        return s.Health(
            status="ok",
            version=__version__,
            model=service.embedder.name,
            auth_required=settings.api_key is not None,
            live_platforms=service.live_platforms,
            ai_providers=[provider.name for provider in service.ai.providers],
            max_upload_bytes=settings.max_upload_bytes,
            default_exact_max_distance=settings.exact_max_distance,
            default_similar_threshold=settings.similar_threshold,
        )

    api = APIRouter(dependencies=[Depends(_authorise)])

    @api.post("/search")
    async def search(
        service: Service,
        file: Annotated[UploadFile | None, File()] = None,
        post_url: Annotated[str | None, Form(max_length=2048)] = None,
        keywords: Annotated[str | None, Form(max_length=200)] = None,
        exact_max_distance: Annotated[int | None, Form(ge=0, le=16)] = None,
        similar_threshold: Annotated[float | None, Form(ge=0, le=1)] = None,
        save_history: Annotated[bool, Form()] = True,
        ai_assist: Annotated[bool, Form()] = False,
        page_size: Annotated[int, Form(ge=1, le=100)] = 30,
    ) -> s.SearchResponse:
        data = await _read(file, settings.max_upload_bytes)

        def run() -> s.SearchResponse:
            search_id = service.search(
                data,
                post_url or None,
                (keywords or "").strip() or None,
                exact_max_distance,
                similar_threshold,
                save_history,
                ai_assist,
            )
            return service.search_page(
                search_id, None, None, s.Sort.similarity_desc, 1, page_size
            )

        return await run_in_threadpool(run)

    @api.get("/search/{search_id}")
    def search_results(
        service: Service,
        search_id: UUID,
        platform: s.Platform | None = None,
        match: s.MatchType | None = None,
        sort: s.Sort = s.Sort.similarity_desc,
        page: Page = 1,
        page_size: PageSize = 30,
    ) -> s.SearchResponse:
        return service.search_page(str(search_id), platform, match, sort, page, page_size)

    @api.post("/images/index")
    async def index_image(
        service: Service,
        source_url: Annotated[str, Form(max_length=2048)],
        store_consent: Annotated[bool, Form()] = False,
        file: Annotated[UploadFile | None, File()] = None,
        platform: Annotated[s.Platform | None, Form()] = None,
        caption: Annotated[str | None, Form(max_length=500)] = None,
    ) -> s.IndexResponse:
        if not store_consent:
            raise ApiError(
                422,
                "consent_required",
                "Gambar akan disimpan di server. Kirim store_consent=true untuk menyetujui.",
            )
        data = await _read(file, settings.max_upload_bytes)
        return await run_in_threadpool(service.index_image, source_url, data, platform, caption)

    @api.get("/images")
    def list_images(
        service: Service,
        platform: s.Platform | None = None,
        page: Page = 1,
        page_size: PageSize = 30,
    ) -> s.ImagePage:
        return service.list_images(platform, page, page_size)

    def image_response(service: SocialLens, image_id: UUID, thumbnail: bool) -> FileResponse:
        return FileResponse(
            service.image_file(str(image_id), thumbnail),
            media_type="image/jpeg",
            headers={
                "Cache-Control": "private, max-age=86400",
                "X-Content-Type-Options": "nosniff",
            },
        )

    @api.get("/images/{image_id}/file", response_class=FileResponse)
    def image_file(service: Service, image_id: UUID):
        return image_response(service, image_id, thumbnail=False)

    @api.get("/images/{image_id}/thumbnail", response_class=FileResponse)
    def image_thumbnail(service: Service, image_id: UUID):
        return image_response(service, image_id, thumbnail=True)

    @api.delete("/images/{image_id}")
    def delete_image(service: Service, image_id: UUID) -> s.Deleted:
        service.delete_image(str(image_id))
        return s.Deleted(deleted=1)

    @api.get("/history")
    def history(service: Service, page: Page = 1, page_size: PageSize = 30) -> s.HistoryPage:
        return service.history(page, page_size)

    @api.delete("/history")
    def clear_history(service: Service) -> s.Deleted:
        return s.Deleted(deleted=service.clear_history())

    @api.delete("/history/{search_id}")
    def delete_search(service: Service, search_id: UUID) -> s.Deleted:
        service.delete_search(str(search_id))
        return s.Deleted(deleted=1)

    @api.get("/stats")
    def stats(service: Service) -> s.Stats:
        return service.stats()

    @api.get("/platforms")
    def platforms(service: Service) -> list[s.PlatformStatus]:
        return service.platform_statuses()

    @api.get("/export/csv", response_class=StreamingResponse)
    def export_csv(service: Service, search_id: UUID | None = None):
        name = "social-lens-hasil.csv" if search_id else "social-lens-koleksi.csv"
        return StreamingResponse(
            service.export_csv(str(search_id) if search_id else None),
            media_type="text/csv; charset=utf-8",
            headers={"Content-Disposition": f'attachment; filename="{name}"'},
        )

    app.include_router(api)
    return app
