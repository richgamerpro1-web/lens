"""Optional PAID keyword search through the data providers behind Monid (monid.ai).

Only used when the server owner sets MONID_API_KEY, for platforms without a free search API.

These providers return public posts; they are not the platforms' official APIs. Only the keywords
are sent out. The user's image stays on this server, where the results are compared with it.
"""

from __future__ import annotations

import time
import uuid

import httpx

from .errors import ApiError
from .platforms import LivePost, PlatformAdapter

_API = "https://api.monid.ai/v1"
_DEADLINE_SECONDS = 75
_FINAL = {"COMPLETED", "FAILED", "TIMED_OUT", "BLOCKED", "STOPPED"}


class LiveSearch:
    def __init__(self, http: httpx.Client, api_key: str) -> None:
        self._http = http
        self._headers = {"Authorization": f"Bearer {api_key}"}

    def find(self, adapter: PlatformAdapter, keywords: str) -> list[LivePost]:
        """One paid call. Raises ApiError with a message for the user; never retries by itself."""
        call = adapter.live_call(keywords)
        arguments = {"queryParams": call.query, "body": call.body}
        request = {
            "provider": call.provider,
            "endpoint": call.endpoint,
            "input": {name: value for name, value in arguments.items() if value},
        }
        failure = ApiError(502, "live_failed", f"Pencarian di {adapter.display_name} gagal.")
        try:
            answer = self._run(request)
        except (httpx.HTTPError, ValueError):
            raise failure from None
        if not isinstance(answer, dict):
            raise failure
        return adapter.parse_live(answer)

    def _run(self, request: dict) -> object:
        started = time.monotonic()
        run = self._read(
            self._http.post(
                f"{_API}/run",
                json=request,
                # If a proxy repeats the request, it is still charged only once.
                headers=self._headers | {"Idempotency-Key": str(uuid.uuid4())},
                timeout=_DEADLINE_SECONDS,
            )
        )
        while run.get("status") not in _FINAL:
            if time.monotonic() - started > _DEADLINE_SECONDS:
                raise ValueError("timeout")
            time.sleep(2)
            run = self._read(self._http.get(f"{_API}/runs/{run['runId']}", headers=self._headers))
        if run.get("outcome") != "SUCCEEDED":
            raise ValueError("run failed")
        data = (run.get("output") or {}).get("data", run.get("output"))
        if isinstance(data, dict) and "download_link" in data:  # Large answers come as a file.
            link = httpx.URL(data["download_link"])
            if link.scheme != "https" or not link.host.endswith(".monid.ai"):
                raise ValueError("unexpected host")
            data = self._http.get(link).raise_for_status().json()
        return data

    @staticmethod
    def _read(response: httpx.Response) -> dict:
        messages = {
            401: "Kunci Monid di server ditolak.",
            402: "Saldo Monid di server habis.",
            429: "Batas permintaan Monid tercapai. Coba lagi nanti.",
        }
        if message := messages.get(response.status_code):
            raise ApiError(502, "live_failed", message)
        body = response.json()
        if not isinstance(body, dict) or "runId" not in body:
            raise ValueError("not a run")
        return body
