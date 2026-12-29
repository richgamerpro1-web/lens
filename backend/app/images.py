"""Validation, decoding and on-disk storage of images."""

from __future__ import annotations

import io
import warnings
from pathlib import Path
from uuid import UUID

from PIL import Image, ImageOps, UnidentifiedImageError

from .errors import ApiError

ALLOWED_FORMATS = ("JPEG", "PNG", "WEBP")
_STORED_EDGE = 1600
_THUMBNAIL_EDGE = 400


def decode_image(data: bytes, max_pixels: int) -> tuple[Image.Image, str]:
    """Decode by content (never by file name or MIME type) and return an upright RGB image."""
    if not data:
        raise ApiError(422, "invalid_image", "Berkas gambar kosong.")
    too_many_pixels = ApiError(
        413,
        "image_dimensions_too_large",
        f"Resolusi gambar melebihi batas {max_pixels // 1_000_000} megapiksel.",
    )
    try:
        with warnings.catch_warnings():
            # The pixel limit below replaces Pillow's own decompression-bomb warning.
            warnings.simplefilter("ignore", Image.DecompressionBombWarning)
            image = Image.open(io.BytesIO(data), formats=ALLOWED_FORMATS)
            # The header is parsed but no pixel is decoded yet, so bombs stop here.
            if image.width * image.height > max_pixels:
                raise too_many_pixels
            source_format = image.format or ""
            image.load()
    except UnidentifiedImageError:
        raise ApiError(
            415, "unsupported_format", "Format tidak didukung. Gunakan JPG, JPEG, PNG, atau WebP."
        ) from None
    except Image.DecompressionBombError:  # Pillow's own, higher limit.
        raise too_many_pixels from None
    except (OSError, ValueError, SyntaxError):
        raise ApiError(422, "invalid_image", "Berkas gambar rusak atau tidak lengkap.") from None

    image = ImageOps.exif_transpose(image)
    if image.has_transparency_data:
        rgba = image.convert("RGBA")
        background = Image.new("RGBA", rgba.size, "white")
        image = Image.alpha_composite(background, rgba)
    return image.convert("RGB"), source_format


class ImageStore:
    """Stores re-encoded copies, which drops EXIF data such as GPS position and device model."""

    def __init__(self, root: Path) -> None:
        self._root = root
        root.mkdir(parents=True, exist_ok=True, mode=0o700)

    def path(self, image_id: str, thumbnail: bool = False) -> Path:
        # Parsing as UUID makes path traversal impossible, whatever the caller passes in.
        name = UUID(image_id).hex
        return self._root / f"{name}{'_thumb' if thumbnail else ''}.jpg"

    def save(self, image_id: str, image: Image.Image, thumbnail_only: bool = False) -> None:
        for thumbnail, edge, quality in ((False, _STORED_EDGE, 88), (True, _THUMBNAIL_EDGE, 80)):
            if thumbnail_only and not thumbnail:
                continue
            copy = Image.new("RGB", image.size)
            copy.paste(image)
            copy.thumbnail((edge, edge), Image.Resampling.LANCZOS)
            target = self.path(image_id, thumbnail)
            copy.save(target, "JPEG", quality=quality, optimize=True)
            target.chmod(0o600)

    def delete_all_except(self, image_ids: set[str]) -> None:
        keep = {UUID(image_id).hex for image_id in image_ids}
        for path in self._root.glob("*.jpg"):
            if path.stem.removesuffix("_thumb") not in keep:
                path.unlink(missing_ok=True)

    def delete(self, image_id: str) -> None:
        for thumbnail in (False, True):
            self.path(image_id, thumbnail).unlink(missing_ok=True)
