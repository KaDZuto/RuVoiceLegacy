#!/usr/bin/env python3
"""Full Russian corpus synthesis benchmark on Alibaba MNN 3.6.2 (v5_6_ru FP32)
using exact Java TextPipeline outputs from tests/corpus_normalized_java.json.

Saves WAVs in tests/wav/, verifies all 5 speakers, compares key items against PyTorch v5_6_ru.pt,
and measures RTF + peak RSS over repeated calls and long multi-paragraph text.
"""
import gc
import json
import os
import sys
import time

import MNN
import numpy as np
import soundfile as sf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from export_v5_6_ru import (
    istft_same_np,
    length_regulate_np,
    mnn_run_session,
    postprocess_durations,
)

PROJ = "/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy"
MNN_DIR = os.path.join(PROJ, "models", "mnn_v5_6_ru")
PT_PATH = os.path.join(PROJ, "models", "upstream", "v5_6_ru.pt")
CORPUS_JAVA = os.path.join(PROJ, "tests", "corpus_normalized_java.json")
WAV_DIR = os.path.join(PROJ, "tests", "wav")
OUT_JSON = os.path.join(PROJ, "tests", "corpus_benchmark_results.json")

os.makedirs(WAV_DIR, exist_ok=True)


def read_proc_mem_mb():
    rss_mb, hwm_mb = 0.0, 0.0
    with open("/proc/self/status", "r") as f:
        for line in f:
            if line.startswith("VmRSS:"):
                rss_mb = int(line.split()[1]) / 1024.0
            elif line.startswith("VmHWM:"):
                hwm_mb = int(line.split()[1]) / 1024.0
    return round(rss_mb, 2), round(hwm_mb, 2)


def main():
    meta = json.load(open(os.path.join(MNN_DIR, "model_meta.json"), "r", encoding="utf-8"))
    istft_win = np.array(meta["istft_window"], dtype=np.float64)
    speakers = meta["speakers"]

    corpus = json.load(open(CORPUS_JAVA, "r", encoding="utf-8"))

    t_load0 = time.perf_counter()
    i_dur = MNN.Interpreter(os.path.join(MNN_DIR, "dur_predictor.mnn"))
    i_pit = MNN.Interpreter(os.path.join(MNN_DIR, "pitch_predictor.mnn"))
    i_enc = MNN.Interpreter(os.path.join(MNN_DIR, "acoustic_enc.mnn"))
    i_dec = MNN.Interpreter(os.path.join(MNN_DIR, "acoustic_dec.mnn"))
    i_voc = MNN.Interpreter(os.path.join(MNN_DIR, "vocoder.mnn"))
    cfg = {"numThread": 2}
    s_dur = i_dur.createSession(cfg)
    s_pit = i_pit.createSession(cfg)
    s_enc = i_enc.createSession(cfg)
    s_dec = i_dec.createSession(cfg)
    s_voc = i_voc.createSession(cfg)
    load_time_s = time.perf_counter() - t_load0

    def synth_segment(seg, spk_id):
        seq = np.array([seg["token_ids"]], dtype=np.int64)
        typ = np.array([seg["type_ids"]], dtype=np.int64)
        btyp = typ % 6
        foc = np.array([seg["focus_mask"]], dtype=np.int64)
        T = seq.shape[1]
        spk = np.array([spk_id], dtype=np.int64)
        mask_f = (seq == 0).astype(np.float32)
        rate = np.ones((1, T), dtype=np.float32)
        pcoef = np.ones((1, T), dtype=np.float32)

        d_log = mnn_run_session(i_dur, s_dur, {"text": seq, "speaker_ids": spk, "mask_f": mask_f, "type_ids": typ, "focus_mask": foc})["dur_log"]
        dur = postprocess_durations(np.exp(d_log) - 1.0, rate, typ)
        pit = mnn_run_session(i_pit, s_pit, {"text": seq, "speaker_ids": spk, "mask_f": mask_f, "type_ids": btyp, "focus_mask": foc})["pitch"]
        hid = mnn_run_session(i_enc, s_enc, {"sequence": seq, "speaker_ids": spk, "gt_pitch": pit, "pitch_coefs": pcoef})["hidden"]
        exp_h = length_regulate_np(hid, dur)
        mel = mnn_run_session(i_dec, s_dec, {"expanded": exp_h})["mel"]
        voc = mnn_run_session(i_voc, s_voc, {"mel": mel})
        return istft_same_np(voc["spec_r"], voc["spec_i"], istft_win)

    results = []
    spk_id_xenia = speakers["xenia"]
    first_synth_s = None
    total_synth_s = 0.0
    total_audio_s = 0.0

    for item in corpus:
        t0 = time.perf_counter()
        chunks = []
        for idx, seg in enumerate(item["segments"]):
            au = synth_segment(seg, spk_id_xenia)
            chunks.append(au)
            pause_ms = seg.get("pause_after_ms", 0)
            if pause_ms > 0 and idx < len(item["segments"]) - 1:
                chunks.append(np.zeros(int(48000 * pause_ms / 1000), dtype=np.float32))
        dt = time.perf_counter() - t0
        if first_synth_s is None:
            first_synth_s = dt
        audio = np.concatenate(chunks)
        audio_dur = len(audio) / 48000.0
        rtf = dt / max(audio_dur, 1e-6)
        total_synth_s += dt
        total_audio_s += audio_dur

        wav_path = os.path.join(WAV_DIR, f"{item['id']}.wav")
        sf.write(wav_path, np.clip(audio, -1.0, 1.0), 48000, subtype="PCM_16")

        peak_amp = float(np.max(np.abs(audio)))
        rms = float(np.sqrt(np.mean(audio ** 2)))
        assert rms > 0.005, f"Silent output on {item['id']}"

        rec = {
            "id": item["id"],
            "category": item["category"],
            "original_text": item["original_text"],
            "normalized_text": item["normalized_text"],
            "stressed_text": item["stressed_text"],
            "model": "v5_6_ru-mnn-fp32",
            "runtime": "Alibaba MNN 3.6.2 (2 threads)",
            "speaker": "xenia",
            "wav_file": os.path.relpath(wav_path, PROJ),
            "audio_dur_s": round(audio_dur, 3),
            "synth_time_s": round(dt, 3),
            "rtf": round(rtf, 4),
            "rms": round(rms, 4),
            "peak": round(peak_amp, 4),
        }
        results.append(rec)
        print(f"[{item['id']}] dur={audio_dur:.2f}s time={dt:.3f}s rtf={rtf:.3f} rms={rms:.3f}")

    # Verify all 5 supported speakers synthesize cleanly
    speaker_checks = {}
    ref_seg = corpus[0]["segments"][0]
    for spk_name, sid in speakers.items():
        t0 = time.perf_counter()
        au = synth_segment(ref_seg, sid)
        dt = time.perf_counter() - t0
        sp_wav = os.path.join(WAV_DIR, f"speaker_{spk_name}.wav")
        sf.write(sp_wav, np.clip(au, -1.0, 1.0), 48000, subtype="PCM_16")
        speaker_checks[spk_name] = {
            "speaker_id": sid,
            "audio_dur_s": round(len(au) / 48000.0, 3),
            "synth_time_s": round(dt, 3),
            "rms": round(float(np.sqrt(np.mean(au ** 2))), 4),
            "wav_file": os.path.relpath(sp_wav, PROJ),
        }

    # Repeated-call stability & RSS profiling (20 iterations)
    rss_before, _ = read_proc_mem_mb()
    t_rep0 = time.perf_counter()
    for _ in range(20):
        _ = synth_segment(ref_seg, spk_id_xenia)
    rep_time_s = time.perf_counter() - t_rep0
    rss_after, hwm_after = read_proc_mem_mb()

    # PyTorch reference parity on 4 representative items (including homographs)
    import torch
    torch.set_num_threads(2)
    imp = torch.package.PackageImporter(PT_PATH)
    big = imp.load_pickle("tts_models", "model")
    pk = big.packages[0]
    jm = pk.models[0]

    parity_checks = []
    for item in corpus[:4]:
        seg = item["segments"][0]
        seq_t = torch.LongTensor([seg["token_ids"]])
        typ_t = torch.LongTensor([seg["type_ids"]])
        foc_t = torch.LongTensor([seg["focus_mask"]])
        T = seq_t.shape[1]
        spk_t = torch.LongTensor([spk_id_xenia])
        with torch.no_grad():
            pt_audio, _ = jm(
                seq_t, spk_t, 48000, None,
                torch.ones(1, T), torch.ones(1, T),
                None, None, "cpu", -1, False, typ_t, foc_t
            )
        pt_np = pt_audio.squeeze().cpu().numpy()
        mnn_np, _ = sf.read(os.path.join(PROJ, results[corpus.index(item)]["wav_file"]), dtype="float32")
        n = min(len(pt_np), len(mnn_np))
        rmse = float(np.sqrt(np.mean((pt_np[:n] - mnn_np[:n]) ** 2)))
        sig = float(np.sqrt(np.mean(pt_np[:n] ** 2)))
        snr = float(20.0 * np.log10(max(sig, 1e-9) / max(rmse, 1e-9)))
        parity_checks.append({
            "id": item["id"],
            "rmse": round(rmse, 5),
            "snr_db": round(snr, 2),
        })
    del jm, pk, big, imp
    gc.collect()

    summary = {
        "model": "v5_6_ru-mnn-fp32",
        "runtime": "Alibaba MNN 3.6.2 (2 threads, x86_64 host)",
        "corpus_count": len(results),
        "model_load_time_s": round(load_time_s, 3),
        "first_synth_time_s": round(first_synth_s, 3),
        "mean_rtf_x86": round(total_synth_s / max(total_audio_s, 1e-6), 4),
        "total_audio_s": round(total_audio_s, 2),
        "total_synth_s": round(total_synth_s, 2),
        "repeated_20x_time_s": round(rep_time_s, 3),
        "rss_before_repeat_mb": rss_before,
        "rss_after_repeat_mb": rss_after,
        "peak_rss_hwm_mb": hwm_after,
        "speaker_checks": speaker_checks,
        "pytorch_parity": parity_checks,
        "items": results,
    }
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)
    print("\nSUMMARY:")
    print(json.dumps({k: v for k, v in summary.items() if k != "items"}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
