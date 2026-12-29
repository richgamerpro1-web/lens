"""Download the CLIP ViT-B/32 vision encoder (89 MB, MIT licence) and verify its checksum."""

import hashlib
import sys
import urllib.request
from pathlib import Path

URL = (
    "https://huggingface.co/Xenova/clip-vit-base-patch32/resolve/"
    "6b7c523703ae26e39be4b03774966f8571c7f523/onnx/vision_model_quantized.onnx"
)
SHA256 = "583fd1110a514667812fee7d684952aaf82a99b959760c8d7dca7e0ab9839299"
TARGET = Path(__file__).resolve().parents[1] / "models" / "vision_model_quantized.onnx"


def checksum(path: Path) -> str:
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def main() -> None:
    if TARGET.is_file() and checksum(TARGET) == SHA256:
        print(f"Model already present: {TARGET}")
        return
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    partial = TARGET.with_suffix(".part")
    print("Downloading CLIP model (89 MB)...")
    urllib.request.urlretrieve(URL, partial)
    if checksum(partial) != SHA256:
        partial.unlink()
        sys.exit("Checksum mismatch: the download is corrupt or was altered.")
    partial.replace(TARGET)
    print(f"Saved to {TARGET}")


if __name__ == "__main__":
    main()
