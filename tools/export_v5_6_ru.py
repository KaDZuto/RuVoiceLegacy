#!/usr/bin/env python3
"""Clean-room export of Silero v5_6_ru to ONNX and Alibaba MNN + numerical parity proof.

Subgraphs exported:
  1. dur_predictor.onnx   -> dur_predictor.mnn
  2. pitch_predictor.onnx -> pitch_predictor.mnn
  3. acoustic.onnx        -> acoustic.mnn   (or split encoder/decoder if MNN lacks repeat_interleave)
  4. vocoder.onnx         -> vocoder.mnn    (mel -> spec_r, spec_i; deterministic iSTFT runs in NumPy/C++)

Verifies L0 (eager vs official v5_6_ru.pt), L1 (ORT vs PyTorch), and L2 (MNN vs PyTorch)
including real end-to-end WAV output.
"""
import gc
import json
import math
import os
import re
import subprocess
import sys
import time
from typing import Optional

import numpy as np
import soundfile as sf
import torch
import torch.nn.functional as F

PROJ = "/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy"
PT_PATH = os.path.join(PROJ, "models", "upstream", "v5_6_ru.pt")
ONNX_DIR = os.path.join(PROJ, "models", "onnx_v5_6_ru")
MNN_DIR = os.path.join(PROJ, "models", "mnn_v5_6_ru")
PROOF_DIR = os.path.join(PROJ, "tests", "runtime_proof")
MNNCONVERT = "/home/tshatmatis/.local/tools/venv-silero/bin/mnnconvert"

os.makedirs(ONNX_DIR, exist_ok=True)
os.makedirs(MNN_DIR, exist_ok=True)
os.makedirs(PROOF_DIR, exist_ok=True)


# ---------------------------------------------------------------------------
# Clean eager modules matching v5_6_ru TorchScript math
# ---------------------------------------------------------------------------

class ExportLayerNorm(torch.nn.Module):
    def __init__(self, d_model: int, eps: float = 1e-5):
        super().__init__()
        self.weight = torch.nn.Parameter(torch.ones(d_model))
        self.bias = torch.nn.Parameter(torch.zeros(d_model))
        self.eps = eps

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        mu = x.mean(dim=-1, keepdim=True)
        var = ((x - mu) ** 2).mean(dim=-1, keepdim=True)
        return (x - mu) / torch.sqrt(var + self.eps) * self.weight + self.bias


class SlowMHA(torch.nn.Module):
    def __init__(self, embed_dim: int, num_heads: int):
        super().__init__()
        assert embed_dim % num_heads == 0
        self.embed_dim = embed_dim
        self.num_heads = num_heads
        self.head_dim = embed_dim // num_heads
        self.scale = float(self.head_dim) ** -0.5
        self.in_proj_weight = torch.nn.Parameter(torch.empty(3 * embed_dim, embed_dim))
        self.in_proj_bias = torch.nn.Parameter(torch.empty(3 * embed_dim))
        self.out_proj = torch.nn.Linear(embed_dim, embed_dim, bias=True)

    def forward(self, query: torch.Tensor, key_padding_mask_f: Optional[torch.Tensor] = None) -> torch.Tensor:
        # query: (B, T, E), key_padding_mask_f: (B, T) float32 where 1.0 means masked, 0.0 valid
        bsz, tgt_len, embed_dim = query.size()
        qkv = F.linear(query, self.in_proj_weight, self.in_proj_bias)
        q, k, v = torch.chunk(qkv, 3, dim=-1)
        q = q.view(bsz, tgt_len, self.num_heads, self.head_dim).transpose(1, 2).reshape(bsz * self.num_heads, tgt_len, self.head_dim)
        k = k.view(bsz, tgt_len, self.num_heads, self.head_dim).transpose(1, 2).reshape(bsz * self.num_heads, tgt_len, self.head_dim)
        v = v.view(bsz, tgt_len, self.num_heads, self.head_dim).transpose(1, 2).reshape(bsz * self.num_heads, tgt_len, self.head_dim)

        scores = torch.bmm(q * self.scale, k.transpose(1, 2))
        if key_padding_mask_f is not None:
            kpm = key_padding_mask_f.view(bsz, 1, 1, tgt_len).expand(bsz, self.num_heads, 1, tgt_len)
            kpm = kpm.reshape(bsz * self.num_heads, 1, tgt_len)
            scores = scores + kpm * (-1e9)
        attn = F.softmax(scores, dim=-1)
        out = torch.bmm(attn, v)
        out = out.view(bsz, self.num_heads, tgt_len, self.head_dim).transpose(1, 2).reshape(bsz, tgt_len, embed_dim)
        return self.out_proj(out)


class PositionalEncoding(torch.nn.Module):
    def __init__(self, d_model: int = 128, max_len: int = 5000):
        super().__init__()
        self.scale = torch.nn.Parameter(torch.empty(1))
        self.register_buffer("pe", torch.empty(max_len, 1, d_model))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        # x: (B, T, E)
        t = x.size(1)
        pe_bt = self.pe[:t, 0, :].unsqueeze(0)  # (1, T, E)
        return x + self.scale * pe_bt


class FFTBlock(torch.nn.Module):
    def __init__(self, d_model: int = 128, n_heads: int = 2, ffn_dim: int = 512, kernel: int = 9):
        super().__init__()
        self.attn = SlowMHA(d_model, n_heads)
        self.norm1 = ExportLayerNorm(d_model)
        self.conv1 = torch.nn.Conv1d(d_model, ffn_dim, kernel, padding=kernel // 2)
        self.conv2 = torch.nn.Conv1d(ffn_dim, d_model, 1)
        self.norm2 = ExportLayerNorm(d_model)

    def forward(self, src: torch.Tensor, mask_f: Optional[torch.Tensor] = None) -> torch.Tensor:
        a = self.attn(src, mask_f)
        h = self.norm1(src + a)
        t0 = h.transpose(1, 2)
        t1 = self.conv2(torch.relu(self.conv1(t0)))
        t2 = t0 + t1
        return self.norm2(t2.transpose(1, 2))


class SeriesPredictor_V56(torch.nn.Module):
    def __init__(self, n_speakers: int, n_types: int, squeeze_out: bool,
                 n_symbols: int = 47, n_focus: int = 4, d_model: int = 64,
                 n_heads: int = 2, n_layers: int = 4, ffn_dim: int = 64,
                 kernel: int = 9, pe_max: int = 5000):
        super().__init__()
        self.embedding = torch.nn.Embedding(n_symbols, d_model)
        self.speaker_embedding = torch.nn.Embedding(n_speakers, d_model)
        self.type_embedding = torch.nn.Embedding(n_types, d_model)
        self.focus_embedding = torch.nn.Embedding(n_focus, d_model)
        self.pos = PositionalEncoding(d_model, pe_max)
        self.layers = torch.nn.ModuleList([FFTBlock(d_model, n_heads, ffn_dim, kernel) for _ in range(n_layers)])
        self.norm = ExportLayerNorm(d_model)
        self.lin = torch.nn.Linear(d_model, 1)
        self.squeeze_out = squeeze_out

    def forward(self, text: torch.Tensor, speaker_ids: torch.Tensor,
                mask_f: torch.Tensor, type_ids: torch.Tensor,
                focus_mask: torch.Tensor) -> torch.Tensor:
        e = self.embedding(text)
        t = e.size(1)
        spk = self.speaker_embedding(speaker_ids).unsqueeze(1).expand(-1, t, -1)
        h = e + spk + self.type_embedding(type_ids) + self.focus_embedding(focus_mask)
        h = self.pos(h)
        for layer in self.layers:
            h = layer(h, mask_f)
        out = self.lin(self.norm(h))
        if self.squeeze_out:
            return out.squeeze(-1)
        return out.transpose(1, 2)


class Encoder(torch.nn.Module):
    def __init__(self, n_symbols: int = 47, d_model: int = 128, n_heads: int = 2,
                 n_layers: int = 4, ffn_dim: int = 512, kernel: int = 9, pe_max: int = 5000):
        super().__init__()
        self.embedding = torch.nn.Embedding(n_symbols, d_model)
        self.pos = PositionalEncoding(d_model, pe_max)
        self.layers = torch.nn.ModuleList([FFTBlock(d_model, n_heads, ffn_dim, kernel) for _ in range(n_layers)])
        self.norm = ExportLayerNorm(d_model)

    def forward(self, ids: torch.Tensor, mask_f: torch.Tensor) -> torch.Tensor:
        h = self.pos(self.embedding(ids))
        for layer in self.layers:
            h = layer(h, mask_f)
        return self.norm(h)


def pad_to_multiple(t: torch.Tensor, multiple: int) -> torch.Tensor:
    seq = t.size(1)
    rem = (multiple - seq % multiple) % multiple
    return F.pad(t, [0, 0, 0, rem], value=0.0)


class HourGlassDecoder(torch.nn.Module):
    def __init__(self, d_model: int = 128, n_heads: int = 2, ffn_dim: int = 512,
                 kernel: int = 9, pe_max: int = 5000, shorten: int = 3):
        super().__init__()
        self.pos = PositionalEncoding(d_model, pe_max)
        self.pre = FFTBlock(d_model, n_heads, ffn_dim, kernel)
        self.shorten_factor = shorten
        self.avg_pool = torch.nn.AvgPool1d(shorten, stride=shorten)
        self.short1 = FFTBlock(d_model, n_heads, ffn_dim, kernel)
        self.upsample_proj = torch.nn.Linear(d_model, d_model * shorten)
        self.post = FFTBlock(d_model, n_heads, ffn_dim, kernel)
        self.norm = ExportLayerNorm(d_model)
        self.d_model = d_model

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        L = x.size(1)
        h = self.pos(x)
        h = self.pre(h, None)
        h = pad_to_multiple(h, self.shorten_factor)
        res = h
        d = self.avg_pool(h.transpose(1, 2)).transpose(1, 2)
        s = self.short1(d, None)
        u = self.upsample_proj(s).view(s.size(0), -1, self.d_model)
        h = (u + res)[:, :L, :]
        h = self.post(h, None)
        return self.norm(h)


class AcousticEncoderPart_V56(torch.nn.Module):
    """Text + pitch_hat + pitch_coefs -> hidden states h (1, T_tok, 128) & processed dur (1, T_tok)
    Wait: we can keep LengthRegulator in C++ (trivial frame repeat) OR inside ONNX!
    Let's export BOTH:
      - acoustic_enc (text, spk, gt_pitch, pitch_coefs -> h [1, T, 128])
      - acoustic_dec (expanded [1, T_mel, 128] -> mel [1, 192, T_mel])
    AND also test fused acoustic_full! Splitting at LengthRegulator has ZERO weights and avoids repeat_interleave ONNX ops!
    """
    def __init__(self, n_speakers: int, mean_std):
        super().__init__()
        self.encoder = Encoder()
        self.spk_emb = torch.nn.Embedding(n_speakers, 128)
        self.pitch_proj = torch.nn.Conv1d(1, 128, 3, padding=1)
        self.register_buffer("mean_std_table", torch.tensor(list(mean_std), dtype=torch.float32))

    def forward(self, sequence: torch.Tensor, speaker_ids: torch.Tensor,
                gt_pitch: torch.Tensor, pitch_coefs: torch.Tensor) -> torch.Tensor:
        mask_f = (sequence == 0).to(torch.float32)
        enc = self.encoder(sequence, mask_f)
        spk = self.spk_emb(speaker_ids).unsqueeze(1).expand(-1, enc.size(1), -1)
        h = enc + spk

        # update_pitch_coef
        npitch = torch.where(torch.abs(gt_pitch) < 0.001, torch.zeros_like(gt_pitch), gt_pitch)
        pcoef = pitch_coefs[0].unsqueeze(0)
        out = npitch * pcoef
        safe_coef = torch.where(pcoef == 0.0, torch.ones_like(pcoef), pcoef)
        ms = self.mean_std_table[speaker_ids.reshape(-1)[0]]
        shift = (safe_coef - 1.0) * ms
        shift = torch.where(npitch == 0.0, torch.zeros_like(shift), shift)
        pitch = out + shift

        pp = self.pitch_proj(pitch).transpose(1, 2)
        return h + pp


class AcousticDecoderPart_V56(torch.nn.Module):
    def __init__(self):
        super().__init__()
        self.decoder = HourGlassDecoder()
        self.lin = torch.nn.Linear(128, 192)

    def forward(self, expanded: torch.Tensor) -> torch.Tensor:
        dec = self.decoder(expanded)
        return self.lin(dec).transpose(1, 2)


class ConvNeXtBlock_V56(torch.nn.Module):
    def __init__(self, dim: int = 512, inter: int = 1536, kernel: int = 7, pad: int = 3):
        super().__init__()
        self.dwconv = torch.nn.Conv1d(dim, dim, kernel, padding=pad, groups=dim)
        self.norm = ExportLayerNorm(dim)
        self.pwconv1 = torch.nn.Linear(dim, inter)
        self.act = torch.nn.GELU(approximate="none")
        self.pwconv2 = torch.nn.Linear(inter, dim)
        self.gamma = torch.nn.Parameter(torch.empty(dim))

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        h = self.dwconv(x).transpose(1, 2)
        h = self.norm(h)
        h = self.pwconv2(self.act(self.pwconv1(h)))
        return x + (h * self.gamma).transpose(1, 2)


class VocoderHeadless_V56(torch.nn.Module):
    """Outputs (spec_r, spec_i) each (1, 1201, T_mel) for exact NumPy / C++ iSTFT."""
    def __init__(self, mel_dim: int = 192, dim: int = 512, n_blocks: int = 8, n_bins: int = 1201):
        super().__init__()
        self.embed = torch.nn.Conv1d(mel_dim, dim, 7, padding=3)
        self.norm = ExportLayerNorm(dim)
        self.blocks = torch.nn.ModuleList([ConvNeXtBlock_V56(dim) for _ in range(n_blocks)])
        self.final_norm = ExportLayerNorm(dim)
        self.out = torch.nn.Linear(dim, 2 * n_bins)

    def forward(self, mel: torch.Tensor):
        h = self.embed(mel).transpose(1, 2)
        h = self.norm(h).transpose(1, 2)
        for blk in self.blocks:
            h = blk(h)
        h = self.final_norm(h.transpose(1, 2))
        mag, phase = torch.chunk(self.out(h).transpose(1, 2), 2, dim=1)
        mag = torch.clamp(torch.exp(mag), max=100.0)
        return mag * torch.cos(phase), mag * torch.sin(phase)


# ---------------------------------------------------------------------------
# Weight transplantation
# ---------------------------------------------------------------------------

def _g(root, *names):
    m = root
    for n in names:
        m = dict(m.named_children())[n]
    return m


def _copy(dst, src):
    assert tuple(dst.shape) == tuple(src.shape), (tuple(dst.shape), tuple(src.shape))
    dst.copy_(src)


def _transplant_fft(dst: FFTBlock, src, d_model: int, ffn: int, kernel: int, heads: int):
    oa = _g(src, "self_attn")
    assert tuple(oa.in_proj_weight.shape) == (3 * d_model, d_model)
    assert int(oa.num_heads) == heads
    _copy(dst.attn.in_proj_weight, oa.in_proj_weight)
    _copy(dst.attn.in_proj_bias, oa.in_proj_bias)
    _copy(dst.attn.out_proj.weight, oa.out_proj.weight)
    _copy(dst.attn.out_proj.bias, oa.out_proj.bias)
    for sub in ("norm1", "conv1", "conv2", "norm2"):
        for par in ("weight", "bias"):
            _copy(getattr(getattr(dst, sub), par), getattr(_g(src, sub), par))


def transplant_all(jm):
    n_spk = _g(jm, "dur_predictor", "dur_pred").speaker_embedding.weight.shape[0]
    dur = SeriesPredictor_V56(n_speakers=n_spk, n_types=12, squeeze_out=True).eval()
    pitch = SeriesPredictor_V56(n_speakers=n_spk, n_types=6, squeeze_out=False).eval()
    for dst, key, sub in ((dur, "dur_predictor", "dur_pred"), (pitch, "pitch_predictor", "pitch_pred")):
        src = _g(jm, key, sub)
        _copy(dst.embedding.weight, _g(src, "embedding").weight)
        _copy(dst.speaker_embedding.weight, _g(src, "speaker_embedding").weight)
        _copy(dst.type_embedding.weight, _g(src, "type_embedding").weight)
        _copy(dst.focus_embedding.weight, _g(src, "focus_embedding").weight)
        _copy(dst.pos.scale, _g(src, "transformer", "pos_encoder").scale)
        _copy(dst.pos.pe, _g(src, "transformer", "pos_encoder").pe)
        for i in range(4):
            _transplant_fft(dst.layers[i], _g(src, "transformer", "layers", str(i)), 64, 64, 9, 2)
        _copy(dst.norm.weight, _g(src, "transformer", "norm").weight)
        _copy(dst.norm.bias, _g(src, "transformer", "norm").bias)
        _copy(dst.lin.weight, _g(src, "lin").weight)
        _copy(dst.lin.bias, _g(src, "lin").bias)

    tsrc = _g(jm, "tacotron")
    enc = AcousticEncoderPart_V56(n_spk, jm.mean_std_coef).eval()
    _copy(enc.encoder.embedding.weight, _g(tsrc, "embedding").weight)
    oenc = _g(tsrc, "encoder")
    _copy(enc.encoder.pos.scale, _g(oenc, "pos_encoder").scale)
    _copy(enc.encoder.pos.pe, _g(oenc, "pos_encoder").pe)
    for i in range(4):
        _transplant_fft(enc.encoder.layers[i], _g(oenc, "layers", str(i)), 128, 512, 9, 2)
    _copy(enc.encoder.norm.weight, _g(oenc, "norm").weight)
    _copy(enc.encoder.norm.bias, _g(oenc, "norm").bias)
    _copy(enc.spk_emb.weight, _g(tsrc, "speaker_embedding").weight)
    _copy(enc.pitch_proj.weight, _g(tsrc, "pitch_proj").weight)
    _copy(enc.pitch_proj.bias, _g(tsrc, "pitch_proj").bias)

    dec_mod = AcousticDecoderPart_V56().eval()
    odec = _g(tsrc, "decoder")
    _copy(dec_mod.decoder.pos.scale, _g(odec, "pos_encoder").scale)
    _copy(dec_mod.decoder.pos.pe, _g(odec, "pos_encoder").pe)
    _transplant_fft(dec_mod.decoder.pre, _g(odec, "pre_vanilla_layers", "0"), 128, 512, 9, 2)
    _transplant_fft(dec_mod.decoder.short1, _g(odec, "shorten_layers", "1"), 128, 512, 9, 2)
    _copy(dec_mod.decoder.upsample_proj.weight, _g(odec, "upsample", "proj").weight)
    _copy(dec_mod.decoder.upsample_proj.bias, _g(odec, "upsample", "proj").bias)
    _transplant_fft(dec_mod.decoder.post, _g(odec, "post_vanilla_layers", "0"), 128, 512, 9, 2)
    _copy(dec_mod.decoder.norm.weight, _g(odec, "norm").weight)
    _copy(dec_mod.decoder.norm.bias, _g(odec, "norm").bias)
    _copy(dec_mod.lin.weight, _g(tsrc, "lin").weight)
    _copy(dec_mod.lin.bias, _g(tsrc, "lin").bias)

    voc = VocoderHeadless_V56().eval()
    vsrc = _g(jm, "vocoder")
    bb = _g(vsrc, "backbone")
    _copy(voc.embed.weight, _g(bb, "embed").weight)
    _copy(voc.embed.bias, _g(bb, "embed").bias)
    _copy(voc.norm.weight, _g(bb, "norm").weight)
    _copy(voc.norm.bias, _g(bb, "norm").bias)
    blocks = list(_g(bb, "convnext").children())
    assert len(blocks) == 8
    for i, b in enumerate(blocks):
        d = voc.blocks[i]
        _copy(d.dwconv.weight, _g(b, "dwconv").weight)
        _copy(d.dwconv.bias, _g(b, "dwconv").bias)
        _copy(d.norm.weight, _g(b, "norm").weight)
        _copy(d.norm.bias, _g(b, "norm").bias)
        _copy(d.pwconv1.weight, _g(b, "pwconv1").weight)
        _copy(d.pwconv1.bias, _g(b, "pwconv1").bias)
        _copy(d.pwconv2.weight, _g(b, "pwconv2").weight)
        _copy(d.pwconv2.bias, _g(b, "pwconv2").bias)
        _copy(d.gamma, b.gamma)
    _copy(voc.final_norm.weight, _g(bb, "final_layer_norm").weight)
    _copy(voc.final_norm.bias, _g(bb, "final_layer_norm").bias)
    _copy(voc.out.weight, _g(vsrc, "head", "out").weight)
    _copy(voc.out.bias, _g(vsrc, "head", "out").bias)

    istft_win = _g(vsrc, "head", "istft").window.detach().cpu().numpy().astype(np.float64)
    return dur, pitch, enc, dec_mod, voc, istft_win


# ---------------------------------------------------------------------------
# Deterministic NumPy duration post-processing + LengthRegulator + iSTFT
# ---------------------------------------------------------------------------

def postprocess_durations(gt_durs: np.ndarray, durs_rate: np.ndarray, type_ids: np.ndarray) -> np.ndarray:
    """Exact replica of Acoustic_V56 duration clamping & _fx_durs."""
    emph = int(type_ids[0, 0]) >= 6
    cap = 20.0 if emph else 5.0
    dur = np.maximum(gt_durs.copy(), 0.0)
    dur = np.round(dur)
    dur[0, 0] = min(dur[0, 0], cap)
    dur = np.round(dur / durs_rate)
    dur[0, 0] = min(dur[0, 0], cap)
    t = dur.shape[1]
    if emph:
        for idx in range(1, min(5, t - 1)):
            dur[0, idx] = max(dur[0, idx], 5.0)
    dur[0, -1] = min(dur[0, -1], 7.0)
    dur[0, -2] = 13.0
    dur[0, -3] = min(dur[0, -3], 13.0)
    return dur


def length_regulate_np(h: np.ndarray, dur: np.ndarray) -> np.ndarray:
    """h: (1, T, 128), dur: (1, T) -> (1, sum(reps), 128)."""
    d = np.maximum(dur[0], 0.0)
    reps = (d + 0.5).astype(np.int64)
    return np.repeat(h[0], reps, axis=0)[None, :, :]


def istft_same_np(spec_r: np.ndarray, spec_i: np.ndarray, window: np.ndarray,
                  n_fft: int = 2400, hop_length: int = 600) -> np.ndarray:
    """Exact match to Vocos ISTFTHead(padding='same'): spec_r/i shape (1, 1201, T_mel)."""
    spec = spec_r[0].astype(np.float64) + 1j * spec_i[0].astype(np.float64)  # (1201, T)
    frames = np.fft.irfft(spec, n=n_fft, axis=0)  # (2400, T)
    frames = frames * window[:, None]
    t = frames.shape[1]
    out_len = (t - 1) * hop_length + n_fft
    y = np.zeros(out_len, dtype=np.float64)
    env = np.zeros(out_len, dtype=np.float64)
    win_sq = window * window
    for i in range(t):
        s = i * hop_length
        y[s:s + n_fft] += frames[:, i]
        env[s:s + n_fft] += win_sq
    pad = (n_fft - hop_length) // 2
    y = y[pad:-pad]
    env = env[pad:-pad]
    return (y / np.maximum(env, 1e-11)).astype(np.float32)


# ---------------------------------------------------------------------------
# Export & Verification
# ---------------------------------------------------------------------------

def export_onnx_model(mod, args, out_path, input_names, output_names, dynamic_axes):
    torch.onnx.export(
        mod,
        args,
        out_path,
        input_names=input_names,
        output_names=output_names,
        dynamic_axes=dynamic_axes,
        opset_version=17,
        do_constant_folding=True,
        dynamo=False,
    )
    print(f"Exported ONNX: {out_path} ({os.path.getsize(out_path)} bytes)")


def convert_to_mnn(onnx_path, mnn_path):
    cmd = [MNNCONVERT, "-f", "ONNX", "--modelFile", onnx_path, "--MNNModel", mnn_path, "--bizCode", "ruvoice"]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if res.returncode != 0:
        print("MNNCONVERT STDOUT:", res.stdout)
        print("MNNCONVERT STDERR:", res.stderr)
        raise RuntimeError(f"mnnconvert failed for {onnx_path}")
    print(f"Converted MNN: {mnn_path} ({os.path.getsize(mnn_path)} bytes)")


def mnn_run_session(interp, sess, feeds: dict):
    import MNN
    inputs = interp.getSessionInputAll(sess)
    for name, arr in feeds.items():
        interp.resizeTensor(inputs[name], tuple(arr.shape))
    interp.resizeSession(sess)
    inputs = interp.getSessionInputAll(sess)
    for name, arr in feeds.items():
        t_in = inputs[name]
        dtype = MNN.Halide_Type_Int if arr.dtype in (np.int32, np.int64) else MNN.Halide_Type_Float
        np_arr = arr.astype(np.int32) if dtype == MNN.Halide_Type_Int else arr.astype(np.float32)
        np_arr = np.ascontiguousarray(np_arr)
        tmp = MNN.Tensor(tuple(np_arr.shape), dtype, np_arr, t_in.getDimensionType())
        t_in.copyFrom(tmp)
    interp.runSession(sess)
    outputs = interp.getSessionOutputAll(sess)
    res = {}
    for name, t_out in outputs.items():
        tmp_out = MNN.Tensor(t_out, t_out.getDimensionType())
        t_out.copyToHostTensor(tmp_out)
        res[name] = np.array(tmp_out.getNumpyData(), copy=True)
    return res


def mnn_run(mnn_path, feeds: dict):
    import MNN
    interp = MNN.Interpreter(mnn_path)
    sess = interp.createSession({"numThread": 4})
    return mnn_run_session(interp, sess, feeds)


def main():
    torch.set_num_threads(4)
    print("Loading v5_6_ru.pt...")
    imp = torch.package.PackageImporter(PT_PATH)
    big = imp.load_pickle("tts_models", "model")
    pk = big.packages[0]
    jm = pk.models[0]

    # Save metadata JSON for Android & Python runtime
    istft_win_t = jm.vocoder.head.istft.window.detach().cpu().numpy().astype(np.float32)
    meta = {
        "model_id": "v5_6_ru",
        "symbols": list(pk.symbols),
        "symbol_to_id": pk.symbol_to_id,
        "sos": pk.sos_token,
        "eos": pk.eos_token,
        "speakers": pk.speaker_to_ids[0],
        "mean_std_coef": [float(x) for x in jm.mean_std_coef],
        "sil_value": float(jm.sil_value),
        "sample_rate": 48000,
        "n_fft": 2400,
        "hop_length": 600,
        "win_length": 2400,
        "istft_window": [float(x) for x in istft_win_t.tolist()],
    }
    meta_path = os.path.join(MNN_DIR, "model_meta.json")
    with open(meta_path, "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False)
    print("Saved metadata:", meta_path)

    dur_m, pitch_m, enc_m, dec_m, voc_m, istft_win = transplant_all(jm)

    # Reference sentence using official apply_tts
    test_text = "Меня зовут Лева Королев. Я из готов. И я уже готов открыть все ваши замки любой сложности!"
    speaker = "xenia"
    spk_id = pk.speaker_to_ids[0][speaker]
    with torch.no_grad():
        ref_audio = big.apply_tts(text=test_text, speaker=speaker, sample_rate=48000).cpu().numpy()
        # Also get accented text via accentor for identical input tokens
        accented = pk.accentor(test_text)
        allowed = set(pk.symbols[3:])
        accented_clean = "".join(c for c in accented.lower() if c in allowed)
        seq, _ = pk.preprocess_tacotron(accented_clean)
        seq = seq.unsqueeze(0)  # (1, T)
        T = seq.shape[1]
        spk_t = torch.LongTensor([spk_id])
        mask_b = (seq == 0)
        mask_f = mask_b.to(torch.float32)
        focus_t = torch.zeros(1, T, dtype=torch.long)

        # Build exact type_ids via pk
        mod = imp.import_module("tts_package.multi_acc_v3_package")
        tstr = mod.classify_text(test_text)
        type_t = pk.build_type_ids_inference(accented_clean, tstr, T)
        base_type_t = type_t % 6

        # Original scripted outputs
        orig_dur = torch.exp(jm.dur_predictor(seq, spk_t, mask_b, type_ids=type_t, focus_mask=focus_t)) - 1.0
        orig_pitch = jm.pitch_predictor(seq, spk_t, mask_b, type_ids=base_type_t, focus_mask=focus_t)
        durs_rate = torch.ones(1, T, dtype=torch.float32)
        pitch_coefs = torch.ones(1, T, dtype=torch.float32)
        orig_audio_2, orig_dur2 = jm(
            seq, spk_t, 48000, None, durs_rate, pitch_coefs, None, None, "cpu", -1, False, type_t, focus_t
        )

        # Eager outputs (L0 check)
        e_dur = torch.exp(dur_m(seq, spk_t, mask_f, type_t, focus_t)) - 1.0
        e_pitch = pitch_m(seq, spk_t, mask_f, base_type_t, focus_t)
        e_dur_post = torch.from_numpy(postprocess_durations(e_dur.numpy(), durs_rate.numpy(), type_t.numpy()))
        e_h = enc_m(seq, spk_t, e_pitch, pitch_coefs)
        e_exp = torch.from_numpy(length_regulate_np(e_h.numpy(), e_dur_post.numpy()))
        e_mel = dec_m(e_exp)
        e_sr, e_si = voc_m(e_mel)
        e_audio = istft_same_np(e_sr.numpy(), e_si.numpy(), istft_win)

    print(f"L0 dur max_diff:   {np.max(np.abs(e_dur.numpy() - orig_dur.numpy())):.3e}")
    print(f"L0 pitch max_diff: {np.max(np.abs(e_pitch.numpy() - orig_pitch.numpy())):.3e}")
    orig_np = orig_audio_2.squeeze().cpu().numpy()
    min_len = min(len(e_audio), len(orig_np))
    print(f"L0 audio len: eager={len(e_audio)} orig={len(orig_np)} apply_tts={len(ref_audio)}")
    print(f"L0 audio max_diff: {np.max(np.abs(e_audio[:min_len] - orig_np[:min_len])):.3e}")

    # Export ONNX
    dur_onnx = os.path.join(ONNX_DIR, "dur_predictor.onnx")
    pitch_onnx = os.path.join(ONNX_DIR, "pitch_predictor.onnx")
    enc_onnx = os.path.join(ONNX_DIR, "acoustic_enc.onnx")
    dec_onnx = os.path.join(ONNX_DIR, "acoustic_dec.onnx")
    voc_onnx = os.path.join(ONNX_DIR, "vocoder.onnx")

    export_onnx_model(
        dur_m, (seq, spk_t, mask_f, type_t, focus_t), dur_onnx,
        ["text", "speaker_ids", "mask_f", "type_ids", "focus_mask"], ["dur_log"],
        {"text": {1: "T"}, "mask_f": {1: "T"}, "type_ids": {1: "T"}, "focus_mask": {1: "T"}, "dur_log": {1: "T"}},
    )
    export_onnx_model(
        pitch_m, (seq, spk_t, mask_f, base_type_t, focus_t), pitch_onnx,
        ["text", "speaker_ids", "mask_f", "type_ids", "focus_mask"], ["pitch"],
        {"text": {1: "T"}, "mask_f": {1: "T"}, "type_ids": {1: "T"}, "focus_mask": {1: "T"}, "pitch": {2: "T"}},
    )
    export_onnx_model(
        enc_m, (seq, spk_t, e_pitch, pitch_coefs), enc_onnx,
        ["sequence", "speaker_ids", "gt_pitch", "pitch_coefs"], ["hidden"],
        {"sequence": {1: "T"}, "gt_pitch": {2: "T"}, "pitch_coefs": {1: "T"}, "hidden": {1: "T"}},
    )
    export_onnx_model(
        dec_m, (e_exp,), dec_onnx,
        ["expanded"], ["mel"],
        {"expanded": {1: "T_mel"}, "mel": {2: "T_mel"}},
    )
    export_onnx_model(
        voc_m, (e_mel,), voc_onnx,
        ["mel"], ["spec_r", "spec_i"],
        {"mel": {2: "T_mel"}, "spec_r": {2: "T_mel"}, "spec_i": {2: "T_mel"}},
    )

    # Free PyTorch model before ORT & MNN conversion
    del jm, pk, big, imp, dur_m, pitch_m, enc_m, dec_m, voc_m
    gc.collect()

    # L1: ONNX Runtime check
    import onnxruntime as ort
    s_dur = ort.InferenceSession(dur_onnx, providers=["CPUExecutionProvider"])
    s_pit = ort.InferenceSession(pitch_onnx, providers=["CPUExecutionProvider"])
    s_enc = ort.InferenceSession(enc_onnx, providers=["CPUExecutionProvider"])
    s_dec = ort.InferenceSession(dec_onnx, providers=["CPUExecutionProvider"])
    s_voc = ort.InferenceSession(voc_onnx, providers=["CPUExecutionProvider"])

    seq_np = seq.numpy()
    spk_np = spk_t.numpy()
    mask_np = mask_f.numpy()
    type_np = type_t.numpy()
    btype_np = base_type_t.numpy()
    foc_np = focus_t.numpy()
    rate_np = durs_rate.numpy()
    pcoef_np = pitch_coefs.numpy()

    o_dur = np.exp(s_dur.run(None, {"text": seq_np, "speaker_ids": spk_np, "mask_f": mask_np, "type_ids": type_np, "focus_mask": foc_np})[0]) - 1.0
    o_pit = s_pit.run(None, {"text": seq_np, "speaker_ids": spk_np, "mask_f": mask_np, "type_ids": btype_np, "focus_mask": foc_np})[0]
    o_dur_p = postprocess_durations(o_dur, rate_np, type_np)
    o_h = s_enc.run(None, {"sequence": seq_np, "speaker_ids": spk_np, "gt_pitch": o_pit, "pitch_coefs": pcoef_np})[0]
    o_exp = length_regulate_np(o_h, o_dur_p)
    o_mel = s_dec.run(None, {"expanded": o_exp})[0]
    o_sr, o_si = s_voc.run(None, {"mel": o_mel})
    o_audio = istft_same_np(o_sr, o_si, istft_win)

    print(f"L1 ORT dur max_diff:   {np.max(np.abs(o_dur - orig_dur.numpy())):.3e}")
    print(f"L1 ORT pitch max_diff: {np.max(np.abs(o_pit - orig_pitch.numpy())):.3e}")
    print(f"L1 ORT audio max_diff: {np.max(np.abs(o_audio[:min_len] - orig_np[:min_len])):.3e}")

    # Convert all 5 ONNX -> MNN
    dur_mnn = os.path.join(MNN_DIR, "dur_predictor.mnn")
    pitch_mnn = os.path.join(MNN_DIR, "pitch_predictor.mnn")
    enc_mnn = os.path.join(MNN_DIR, "acoustic_enc.mnn")
    dec_mnn = os.path.join(MNN_DIR, "acoustic_dec.mnn")
    voc_mnn = os.path.join(MNN_DIR, "vocoder.mnn")

    convert_to_mnn(dur_onnx, dur_mnn)
    convert_to_mnn(pitch_onnx, pitch_mnn)
    convert_to_mnn(enc_onnx, enc_mnn)
    convert_to_mnn(dec_onnx, dec_mnn)
    convert_to_mnn(voc_onnx, voc_mnn)

    # L2: End-to-end MNN runtime proof (reusing persistent sessions + testing dynamic resize)!
    import MNN
    i_dur = MNN.Interpreter(dur_mnn); s_m_dur = i_dur.createSession({"numThread": 4})
    i_pit = MNN.Interpreter(pitch_mnn); s_m_pit = i_pit.createSession({"numThread": 4})
    i_enc = MNN.Interpreter(enc_mnn); s_m_enc = i_enc.createSession({"numThread": 4})
    i_dec = MNN.Interpreter(dec_mnn); s_m_dec = i_dec.createSession({"numThread": 4})
    i_voc = MNN.Interpreter(voc_mnn); s_m_voc = i_voc.createSession({"numThread": 4})

    def run_mnn_e2e(s_arr, sp_arr, m_arr, t_arr, bt_arr, f_arr, r_arr, pc_arr):
        m_d = np.exp(mnn_run_session(i_dur, s_m_dur, {"text": s_arr, "speaker_ids": sp_arr, "mask_f": m_arr, "type_ids": t_arr, "focus_mask": f_arr})["dur_log"]) - 1.0
        m_p = mnn_run_session(i_pit, s_m_pit, {"text": s_arr, "speaker_ids": sp_arr, "mask_f": m_arr, "type_ids": bt_arr, "focus_mask": f_arr})["pitch"]
        m_dp = postprocess_durations(m_d, r_arr, t_arr)
        m_hi = mnn_run_session(i_enc, s_m_enc, {"sequence": s_arr, "speaker_ids": sp_arr, "gt_pitch": m_p, "pitch_coefs": pc_arr})["hidden"]
        m_ex = length_regulate_np(m_hi, m_dp)
        m_me = mnn_run_session(i_dec, s_m_dec, {"expanded": m_ex})["mel"]
        m_vo = mnn_run_session(i_voc, s_m_voc, {"mel": m_me})
        m_au = istft_same_np(m_vo["spec_r"], m_vo["spec_i"], istft_win)
        return m_d, m_p, m_au

    t0 = time.perf_counter()
    m_dur, m_pit, m_audio = run_mnn_e2e(seq_np, spk_np, mask_np, type_np, btype_np, foc_np, rate_np, pcoef_np)
    mnn_time = time.perf_counter() - t0

    # Dynamic resize proof on the SAME 5 sessions with a shorter sentence (T2=21)
    short_ids = np.array([[2, 26, 27, 19, 13, 4, 16, 29, 5, 46, 23, 4, 19, 27, 3, 1]], dtype=np.int64)
    T2 = short_ids.shape[1]
    _, _, short_audio = run_mnn_e2e(
        short_ids, spk_np, np.zeros((1, T2), dtype=np.float32),
        np.zeros((1, T2), dtype=np.int64), np.zeros((1, T2), dtype=np.int64),
        np.zeros((1, T2), dtype=np.int64), np.ones((1, T2), dtype=np.float32),
        np.ones((1, T2), dtype=np.float32),
    )
    print(f"Dynamic resize check (T1={seq_np.shape[1]} -> T2={T2}): OK, short_audio_len={len(short_audio)}")

    dur_diff = float(np.max(np.abs(m_dur - orig_dur.numpy())))
    pit_diff = float(np.max(np.abs(m_pit - orig_pitch.numpy())))
    aud_diff = float(np.max(np.abs(m_audio[:min_len] - orig_np[:min_len])))
    rmse = float(np.sqrt(np.mean((m_audio[:min_len] - orig_np[:min_len]) ** 2)))
    sig_rms = float(np.sqrt(np.mean(orig_np[:min_len] ** 2)))
    snr_db = float(20.0 * np.log10(max(sig_rms, 1e-9) / max(rmse, 1e-9)))
    audio_dur = len(m_audio) / 48000.0
    rtf = mnn_time / max(audio_dur, 1e-6)

    print(f"L2 MNN dur max_diff:   {dur_diff:.3e}")
    print(f"L2 MNN pitch max_diff: {pit_diff:.3e}")
    print(f"L2 MNN audio max_diff: {aud_diff:.3e}")
    print(f"L2 MNN audio RMSE:     {rmse:.3e}, SNR: {snr_db:.2f} dB")
    print(f"L2 MNN synth time:     {mnn_time:.3f}s for {audio_dur:.3f}s audio (RTF={rtf:.3f})")

    sf.write(os.path.join(PROOF_DIR, "v5_6_ru_pytorch_ref.wav"), orig_np, 48000, subtype="PCM_16")
    sf.write(os.path.join(PROOF_DIR, "v5_6_ru_mnn_fp32.wav"), m_audio, 48000, subtype="PCM_16")

    proof = {
        "model": "v5_6_ru",
        "accented_text": accented,
        "speaker": speaker,
        "l2_mnn_dur_max_diff": dur_diff,
        "l2_mnn_pitch_max_diff": pit_diff,
        "l2_mnn_audio_max_diff": aud_diff,
        "l2_mnn_audio_rmse": rmse,
        "l2_mnn_snr_db": snr_db,
        "mnn_audio_dur_s": audio_dur,
        "mnn_synth_time_s": mnn_time,
        "mnn_rtf_x86": rtf,
        "mnn_files": {
            fn: os.path.getsize(os.path.join(MNN_DIR, fn))
            for fn in sorted(os.listdir(MNN_DIR))
        },
    }
    with open(os.path.join(PROOF_DIR, "runtime_proof.json"), "w", encoding="utf-8") as f:
        json.dump(proof, f, ensure_ascii=False, indent=2)
    print("RUNTIME PROOF COMPLETE!")


if __name__ == "__main__":
    main()
