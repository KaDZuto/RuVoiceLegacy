#!/usr/bin/env python3
"""Inspect official Silero TTS Russian .pt models one at a time (low-RAM safe)."""
import gc
import hashlib
import json
import os
import sys
import time
import torch

PROJ = "/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy"
UPSTREAM = os.path.join(PROJ, "models", "upstream")
OUT_JSON = os.path.join(PROJ, "docs", "silero_models_inspection.json")

MODELS = [
    "v5_6_ru.pt",
    "v5_5_ru.pt",
    "v4_ru.pt",
    "v3_1_ru.pt",
    "v5_cis_base.pt",
    "v5_cis_base_nostress.pt",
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


def inspect_one(fname):
    path = os.path.join(UPSTREAM, fname)
    if not os.path.exists(path):
        return {"filename": fname, "error": "missing"}
    info = {
        "filename": fname,
        "size_bytes": os.path.getsize(path),
        "sha256": sha256_file(path),
    }
    t0 = time.perf_counter()
    try:
        imp = torch.package.PackageImporter(path)
        model = imp.load_pickle("tts_models", "model")
        info["load_time_s"] = round(time.perf_counter() - t0, 3)
        info["root_type"] = type(model).__name__
        info["root_attrs"] = sorted([a for a in dir(model) if not a.startswith("_")])

        # v5_6_ru / v5_5_ru / v5_cis_base often wrap packages
        if hasattr(model, "packages") and model.packages:
            pk = model.packages[0]
            info["wrapped_packages"] = len(model.packages)
        else:
            pk = model
            info["wrapped_packages"] = 0

        info["pkg_type"] = type(pk).__name__
        if hasattr(pk, "symbols"):
            info["symbols_count"] = len(pk.symbols)
            info["symbols_sample"] = list(pk.symbols[:20])
        if hasattr(pk, "speakers"):
            info["speakers"] = list(pk.speakers)
        elif hasattr(pk, "speaker_to_ids"):
            info["speakers"] = list(pk.speaker_to_ids[0].keys()) if isinstance(pk.speaker_to_ids, (list, tuple)) else list(pk.speaker_to_ids.keys())
        if hasattr(pk, "sample_rates"):
            info["sample_rates"] = list(pk.sample_rates)
        if hasattr(pk, "accentor"):
            info["has_accentor"] = True
            info["accentor_type"] = type(pk.accentor).__name__
            info["has_homosolver"] = hasattr(pk.accentor, "homosolver")
        else:
            info["has_accentor"] = False

        if hasattr(pk, "models") and pk.models:
            sub = pk.models[0]
            info["submodel_type"] = type(sub).__name__
            info["submodel_children"] = [name for name, _ in sub.named_children()] if hasattr(sub, "named_children") else []
        elif hasattr(model, "model"):
            info["submodel_type"] = type(model.model).__name__

        # Try baseline synthesis
        test_text = "Меня зовут Лева Королев. Я из готов. И я уже готов открыть все ваши замки любой сложности!"
        speaker = None
        if info.get("speakers"):
            for pref in ["xenia", "baya", "aidar", "kseniya", "eugene", "ru_xenia"]:
                if pref in info["speakers"]:
                    speaker = pref
                    break
            if speaker is None:
                speaker = info["speakers"][0]
        info["test_speaker"] = speaker
        t1 = time.perf_counter()
        if hasattr(model, "apply_tts") and speaker:
            audio = model.apply_tts(text=test_text, speaker=speaker, sample_rate=48000)
            dur_s = len(audio) / 48000.0
            synth_s = time.perf_counter() - t1
            info["synth_ok"] = True
            info["synth_samples_48k"] = int(len(audio))
            info["synth_audio_dur_s"] = round(dur_s, 3)
            info["synth_time_s"] = round(synth_s, 3)
            info["synth_rtf_x86"] = round(synth_s / max(dur_s, 1e-6), 3)
        elif hasattr(pk, "apply_tts") and speaker:
            audio = pk.apply_tts(text=test_text, speaker=speaker, sample_rate=48000)
            dur_s = len(audio) / 48000.0
            synth_s = time.perf_counter() - t1
            info["synth_ok"] = True
            info["synth_samples_48k"] = int(len(audio))
            info["synth_audio_dur_s"] = round(dur_s, 3)
            info["synth_time_s"] = round(synth_s, 3)
            info["synth_rtf_x86"] = round(synth_s / max(dur_s, 1e-6), 3)
        else:
            info["synth_ok"] = False
            info["synth_note"] = "no apply_tts or no speaker list"
    except Exception as e:
        info["error"] = repr(e)
    finally:
        for var in ("model", "pk", "imp", "audio"):
            if var in locals():
                del locals()[var]
        gc.collect()
    return info


def main():
    torch.set_num_threads(4)
    results = []
    for fname in MODELS:
        print(f"Inspecting {fname}...", flush=True)
        res = inspect_one(fname)
        results.append(res)
        print(json.dumps({k: v for k, v in res.items() if k != "root_attrs"}, ensure_ascii=False, indent=2), flush=True)
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print("Saved:", OUT_JSON)


if __name__ == "__main__":
    main()
