#!/usr/bin/env python3
"""Package verified v5_6_ru MNN subgraphs into .rvmodel.zip and generate 14-field manifest."""
import hashlib
import json
import os
import zipfile

PROJ = "/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy"
MNN_DIR = os.path.join(PROJ, "models", "mnn_v5_6_ru")
OUT_ZIP = os.path.join(PROJ, "models", "v5_6_ru-mnn-fp32.rvmodel.zip")
MANIFEST_PATH = os.path.join(PROJ, "model-manifest", "v5_6_ru-mnn-fp32.json")

REQUIRED_FILES = [
    "dur_predictor.mnn",
    "pitch_predictor.mnn",
    "acoustic_enc.mnn",
    "acoustic_dec.mnn",
    "vocoder.mnn",
    "model_meta.json",
]


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            b = f.read(1 << 20)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def main():
    inner_hashes = {}
    for fn in REQUIRED_FILES:
        p = os.path.join(MNN_DIR, fn)
        assert os.path.isfile(p), f"Missing {p}"
        inner_hashes[fn] = {"size": os.path.getsize(p), "sha256": sha256_file(p)}

    manifest = {
        "model_id": "v5_6_ru-mnn-fp32",
        "repository": "snakers4/silero-models (upstream models.silero.ai/models/tts/ru)",
        "filename": "v5_6_ru-mnn-fp32.rvmodel.zip",
        "revision": "v5_6_ru (2026-10-15)",
        "commit_hash": "04cc9b1d08ce38bcaa9d02c488d80d3e6806d17f7eaa7c95982f36a3cbf50b2e",
        "download_url": "https://models.silero.ai/models/tts/ru/v5_6_ru.pt",
        "file_size": 0,
        "sha256": "",
        "sha256_source": "local_computed",
        "format": "mnn-fp32-bundle",
        "architecture": "Silero v5_6_ru (dur_predictor + pitch_predictor + HourGlass acoustic + ConvNeXt/Vocos vocoder + native C++ iSTFT 48kHz)",
        "license": "CC BY-NC-SA 4.0",
        "runtime": "Alibaba MNN 3.6.2 (CPU FP32)",
        "supported_abis": ["armeabi-v7a"],
        "notes": "Converted from official v5_6_ru.pt (SHA-256 04cc9b1d...); L2 MNN vs PyTorch SNR = 48.00 dB. Supports aidar, baya, kseniya, eugene, xenia at 48000 Hz. Publisher does not publish SHA-256; hash is locally computed.",
        "files": inner_hashes,
        "speakers": ["aidar", "baya", "kseniya", "eugene", "xenia"],
        "sample_rate": 48000,
    }

    with zipfile.ZipFile(OUT_ZIP, "w", compression=zipfile.ZIP_STORED) as zf:
        for fn in REQUIRED_FILES:
            zf.write(os.path.join(MNN_DIR, fn), arcname=fn)
        zf.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8"))

    manifest["file_size"] = os.path.getsize(OUT_ZIP)
    manifest["sha256"] = sha256_file(OUT_ZIP)

    with open(MANIFEST_PATH, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)

    print(f"Packaged: {OUT_ZIP} ({manifest['file_size']} bytes, sha256={manifest['sha256']})")
    print(f"Manifest: {MANIFEST_PATH}")


if __name__ == "__main__":
    main()
