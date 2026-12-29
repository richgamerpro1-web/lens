"""Free keyword search through data providers behind Monid (monid.ai).

For platforms without a free search API of their own. The providers read public posts without
logging in; they are third parties, not the platforms' official APIs. Only the keywords are sent
out: the user's image stays on this server, where the results are compared with it.
"""

from __future__ import annotations

import logging
import time
import uuid

import httpx

from .errors import ApiError
from .platforms import LiveCall, LivePost, PlatformAdapter

log = logging.getLogger("social_lens")

_API = "https://api.monid.ai/v1"
_DEADLINE_SECONDS = 75
_FINAL = {"COMPLETED", "FAILED", "TIMED_OUT", "BLOCKED", "STOPPED"}
_LIMIT_REACHED = "Kuota gratis pencarian tercapai. Coba lagi nanti."


class LiveSearch:
    def __init__(self, http: httpx.Client, api_key: str) -> None:
        self._http = http
        self._headers = {"Authorization": f"Bearer {api_key}"}
        # Only endpoints that cost nothing are used. Should one ever charge, all calls stop.
        self._charged = False

    def find(self, adapter: PlatformAdapter, keywords: str) -> list[LivePost]:
        """Raises ApiError with a message for the user; never retries by itself."""
        try:
            return adapter.search_through(self._run, keywords)
        except (httpx.HTTPError, ValueError, KeyError, TypeError, AttributeError):
            raise ApiError(
                502, "live_failed", f"Pencarian di {adapter.display_name} gagal."
            ) from None

    def _run(self, call: LiveCall) -> dict:
        if self._charged:
            raise ApiError(502, "live_failed", "Dihentikan: layanan ini tidak lagi gratis.")
        arguments = {"queryParams": call.query, "body": call.body}
        started = time.monotonic()
        run = self._read(
            self._http.post(
                f"{_API}/run",
                json={
                    "provider": call.provider,
                    "endpoint": call.endpoint,
                    "input": {name: value for name, value in arguments.items() if value},
                },
                # If a proxy repeats the request, it still counts only once.
                headers=self._headers | {"Idempotency-Key": str(uuid.uuid4())},
                timeout=_DEADLINE_SECONDS,
            )
        )
        while run.get("status") not in _FINAL:
            if time.monotonic() - started > _DEADLINE_SECONDS:
                raise ValueError("timeout")
            time.sleep(2)
            run = self._read(self._http.get(f"{_API}/runs/{run['runId']}", headers=self._headers))
        if (run.get("cost") or {}).get("value"):
            self._charged = True
            log.error("%s %s is no longer free; live search stopped", call.provider, call.endpoint)
        if run.get("outcome") != "SUCCEEDED":
            status = (run.get("providerResponse") or {}).get("httpStatus")
            if status == 404:  # The provider's way to say that nothing was found.
                return {}
            if status == 429:
                raise ApiError(502, "live_failed", _LIMIT_REACHED)
            raise ValueError("run failed")
        data = (run.get("output") or {}).get("data", run.get("output"))
        if "download_link" in data:  # Large answers come as a file.
            link = httpx.URL(data["download_link"])
            if link.scheme != "https" or not link.host.endswith(".monid.ai"):
                raise ValueError("unexpected host")
            data = self._http.get(link).raise_for_status().json()
        return data

    @staticmethod
    def _read(response: httpx.Response) -> dict:
        messages = {
            401: "Kunci Monid di server ditolak.",
            402: "Monid menolak permintaan gratis untuk akun ini.",
            429: _LIMIT_REACHED,
        }
        if message := messages.get(response.status_code):
            raise ApiError(502, "live_failed", message)
        body = response.json()
        if not isinstance(body, dict) or "runId" not in body:
            raise ValueError("not a run")
        return body
