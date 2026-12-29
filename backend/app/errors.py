"""One error type; every failure reaches the client as {"error": {"code", "message"}}."""


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str, headers: dict | None = None) -> None:
        super().__init__(code)
        self.status = status
        self.code = code
        self.message = message
        self.headers = headers


def not_found(what: str) -> ApiError:
    return ApiError(404, "not_found", f"{what} tidak ditemukan.")


def file_too_large(limit_bytes: int) -> ApiError:
    limit = f"{limit_bytes / 1024 / 1024:g}"
    return ApiError(413, "file_too_large", f"Ukuran berkas melebihi batas {limit} MB.")
