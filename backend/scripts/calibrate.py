"""Measure pHash distances and CLIP cosines on a folder of photos named `<class>_<id>.jpg`.

    python scripts/calibrate.py PHOTO_DIR MODEL.onnx

This is how the default thresholds in app/config.py were chosen.
"""

import io
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app.clip import ClipEmbedder  # noqa: E402
from app.phash import compute_phash, hamming  # noqa: E402


def recompress(image, quality, fmt="JPEG"):
    buffer = io.BytesIO()
    image.save(buffer, fmt, quality=quality)
    return Image.open(buffer).convert("RGB")


def crop(image, fraction):
    w, h = image.size
    dx, dy = int(w * fraction), int(h * fraction)
    return image.crop((dx, dy, w - dx, h - dy))


EDITS = {
    "resize 50%": lambda im: im.resize((im.width // 2, im.height // 2)),
    "resize 25%": lambda im: im.resize((im.width // 4, im.height // 4)),
    "jpeg q40": lambda im: recompress(im, 40),
    "jpeg q15": lambda im: recompress(im, 15),
    "webp q50": lambda im: recompress(im, 50, "WEBP"),
    "brightness +25%": lambda im: im.point(lambda v: min(255, int(v * 1.25))),
    "crop 3% per side": lambda im: crop(im, 0.03),
    "crop 10% per side": lambda im: crop(im, 0.10),
}


def describe(name, values, unit=""):
    q = np.percentile(values, [0, 5, 50, 95, 99, 100])
    print(f"{name:<34}" + "  ".join(f"{v:7.3f}" for v in q) + unit)


def main():
    paths = sorted(Path(sys.argv[1]).glob("*.jpg"))
    clip = ClipEmbedder(Path(sys.argv[2]))
    images = [Image.open(p).convert("RGB") for p in paths]
    labels = np.array([p.stem.split("_")[0] for p in paths])
    hashes = [compute_phash(im) for im in images]
    vectors = np.stack([clip.embed(im) for im in images])

    print(f"{len(images)} images, model {clip.name}\n{'':<34}" + "  ".join(
        f"{h:>7}" for h in ("min", "p5", "p50", "p95", "p99", "max")))
    for name, edit in EDITS.items():
        edited = [edit(im) for im in images]
        describe(f"pHash distance: {name}", [
            hamming(a, compute_phash(e)) for a, e in zip(hashes, edited)])
        describe(f"CLIP cosine:    {name}", [
            float(v @ clip.embed(e)) for v, e in zip(vectors, edited)])
    upper = np.triu_indices(len(images), 1)
    describe("pHash distance: different photos", [
        hamming(hashes[i], hashes[j]) for i, j in zip(*upper)])
    cosines = (vectors @ vectors.T)[upper]
    same = (labels[:, None] == labels[None, :])[upper]
    describe("CLIP cosine:    same class", cosines[same])
    describe("CLIP cosine:    other class", cosines[~same])
    print("\nthreshold  same-class kept  other-class kept")
    for t in (0.60, 0.65, 0.70, 0.75, 0.80, 0.85):
        print(f"{t:9.2f}  {np.mean(cosines[same] >= t):15.1%}  {np.mean(cosines[~same] >= t):16.1%}")


if __name__ == "__main__":
    main()
