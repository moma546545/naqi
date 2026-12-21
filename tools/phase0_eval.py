"""Phase 0 tool for Naqi Studio (Android).

Inspects any candidate ONNX vocal-separation model (real SHA-256, inputs/outputs,
tensor shapes, precision hints) and optionally runs a chunked MDX-Net separation
test matching the exact algorithm ported to Android in Phase 2.

Usage:
  python tools/phase0_eval.py inspect path/to/UVR-MDX-NET-Voc_FT.onnx
  python tools/phase0_eval.py separate path/to/model.onnx input.wav out_dir --n-fft 6144 --dim-f 3072 --dim-t 256 --compensate 1.035 --primary-stem vocals
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

import numpy as np


def compute_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(64 * 1024):
            h.update(chunk)
    return h.hexdigest()


def inspect_model(model_path: Path) -> dict:
    import onnxruntime as ort

    sha = compute_sha256(model_path)
    size_mb = round(model_path.stat().st_size / (1024 * 1024), 2)
    sess = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])

    inputs = [
        {"name": i.name, "shape": i.shape, "type": i.type}
        for i in sess.get_inputs()
    ]
    outputs = [
        {"name": o.name, "shape": o.shape, "type": o.type}
        for o in sess.get_outputs()
    ]

    info = {
        "file": model_path.name,
        "size_mb": size_mb,
        "sha256": sha,
        "inputs": inputs,
        "outputs": outputs,
        "provider_tested": "CPUExecutionProvider",
    }
    print(json.dumps(info, indent=2, ensure_ascii=False))
    return info


def stft_mdx(wave: np.ndarray, n_fft: int, hop_length: int, dim_f: int, window: np.ndarray) -> np.ndarray:
    """Computes complex-as-channels STFT [1, 4, dim_f, dim_t] matching UVR MDX-Net."""
    pad = n_fft // 2
    padded = np.pad(wave, ((0, 0), (pad, pad)), mode="reflect")
    frames = []
    for ch in range(2):
        ch_spec = []
        pos = 0
        while pos + n_fft <= padded.shape[1]:
            frame = padded[ch, pos : pos + n_fft] * window
            fft_out = np.fft.rfft(frame)[:dim_f]
            ch_spec.append(fft_out)
            pos += hop_length
        spec = np.stack(ch_spec, axis=-1)  # [dim_f, T]
        frames.append(spec.real.astype(np.float32))
        frames.append(spec.imag.astype(np.float32))
    return np.stack(frames, axis=0)[None, ...]  # [1, 4, dim_f, T]


def istft_mdx(spec_cac: np.ndarray, n_fft: int, hop_length: int, target_len: int, window: np.ndarray) -> np.ndarray:
    """Reconstructs stereo waveform [2, target_len] from MDX-Net output [1, 4, dim_f, T]."""
    _, _, dim_f, t_frames = spec_cac.shape
    freq_bins = n_fft // 2 + 1
    out_len = (t_frames - 1) * hop_length + n_fft
    result = np.zeros((2, out_len), dtype=np.float32)
    win_sum = np.zeros(out_len, dtype=np.float32)
    win_sq = window * window

    for ch in range(2):
        real = spec_cac[0, ch * 2]
        imag = spec_cac[0, ch * 2 + 1]
        full = np.zeros((freq_bins, t_frames), dtype=np.complex64)
        full[:dim_f, :] = real + 1j * imag
        for t in range(t_frames):
            frame = np.fft.irfft(full[:, t], n=n_fft).astype(np.float32) * window
            start = t * hop_length
            result[ch, start : start + n_fft] += frame
            if ch == 0:
                win_sum[start : start + n_fft] += win_sq

    eps = 1e-8
    result /= np.maximum(win_sum[None, :], eps)
    pad = n_fft // 2
    return result[:, pad : pad + target_len]


def separate_mdx(
    model_path: Path,
    audio_path: Path,
    out_dir: Path,
    n_fft: int,
    hop_length: int,
    dim_f: int,
    dim_t: int,
    compensate: float,
    primary_stem: str,
    overlap: float,
) -> None:
    import onnxruntime as ort
    import soundfile as sf

    out_dir.mkdir(parents=True, exist_ok=True)
    wave, sr = sf.read(str(audio_path), dtype="float32", always_2d=True)
    wave = wave.T  # [channels, samples]
    if wave.shape[0] == 1:
        wave = np.repeat(wave, 2, axis=0)
    elif wave.shape[0] > 2:
        wave = wave[:2, :]

    if sr != 44100:
        print(
            f"WARNING: Input sample rate is {sr} Hz. Convert to 44100 Hz first (e.g. via ffmpeg -ar 44100) for MDX-Net.",
            file=sys.stderr,
        )

    chunk_samples = hop_length * (dim_t - 1)
    step = max(1, int(chunk_samples * (1.0 - overlap)))
    window = np.hanning(n_fft + 1)[:-1].astype(np.float32)
    fade_win = np.hanning(chunk_samples).astype(np.float32)

    sess_opts = ort.SessionOptions()
    # Critical on 8GB-RAM devices (matches Android OrtSessionFactory Safe Memory mode):
    # disables the greedy CPU memory arena so peak RAM stays flat across chunks.
    sess_opts.enable_cpu_mem_arena = False
    sess_opts.enable_mem_pattern = False
    sess_opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    sess_opts.intra_op_num_threads = 4
    sess = ort.InferenceSession(str(model_path), sess_options=sess_opts, providers=["CPUExecutionProvider"])
    input_name = sess.get_inputs()[0].name

    total_len = wave.shape[1]
    accum = np.zeros((2, total_len), dtype=np.float32)
    weight = np.zeros(total_len, dtype=np.float32)

    starts = list(range(0, max(1, total_len - chunk_samples + 1), step))
    if starts[-1] + chunk_samples < total_len:
        starts.append(max(0, total_len - chunk_samples))

    print(f"Processing {total_len / sr:.1f}s in {len(starts)} chunks (chunk={chunk_samples / sr:.2f}s)...")
    for idx, start in enumerate(starts, start=1):
        end = start + chunk_samples
        chunk = wave[:, start:end]
        if chunk.shape[1] < chunk_samples:
            chunk = np.pad(chunk, ((0, 0), (0, chunk_samples - chunk.shape[1])))

        spec = stft_mdx(chunk, n_fft, hop_length, dim_f, window)
        # Ensure exact dim_t
        if spec.shape[3] > dim_t:
            spec = spec[:, :, :, :dim_t]
        elif spec.shape[3] < dim_t:
            spec = np.pad(spec, ((0, 0), (0, 0), (0, 0), (0, dim_t - spec.shape[3])))

        pred = sess.run(None, {input_name: spec})[0]
        rec = istft_mdx(pred, n_fft, hop_length, chunk_samples, window) * compensate

        valid = min(chunk_samples, total_len - start)
        accum[:, start : start + valid] += rec[:, :valid] * fade_win[None, :valid]
        weight[start : start + valid] += fade_win[:valid]
        print(f"  Chunk {idx}/{len(starts)} done")

    primary = accum / np.maximum(weight[None, :], 1e-8)
    secondary = wave - primary

    if primary_stem == "vocals":
        vocals, instrumental = primary, secondary
    else:
        instrumental, vocals = primary, secondary

    stem_prefix = f"{audio_path.stem}__{model_path.stem}"
    voc_path = out_dir / f"{stem_prefix}_vocals.wav"
    inst_path = out_dir / f"{stem_prefix}_instrumental.wav"

    sf.write(str(voc_path), vocals.T, sr, subtype="PCM_16")
    sf.write(str(inst_path), instrumental.T, sr, subtype="PCM_16")
    print(f"Saved:\n  {voc_path}\n  {inst_path}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Naqi Studio Phase 0 ONNX Inspector & Eval")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_ins = sub.add_parser("inspect", help="Inspect ONNX metadata and real SHA-256")
    p_ins.add_argument("model", type=Path)

    p_sep = sub.add_parser("separate", help="Run chunked MDX-Net test separation")
    p_sep.add_argument("model", type=Path)
    p_sep.add_argument("audio", type=Path)
    p_sep.add_argument("out_dir", type=Path)
    p_sep.add_argument("--n-fft", type=int, default=6144)
    p_sep.add_argument("--hop-length", type=int, default=1024)
    p_sep.add_argument("--dim-f", type=int, default=3072)
    p_sep.add_argument("--dim-t", type=int, default=256)
    p_sep.add_argument("--compensate", type=float, default=1.035)
    p_sep.add_argument("--primary-stem", choices=["vocals", "instrumental"], default="vocals")
    p_sep.add_argument("--overlap", type=float, default=0.25)

    args = parser.parse_args()
    if args.cmd == "inspect":
        inspect_model(args.model)
    else:
        separate_mdx(
            model_path=args.model,
            audio_path=args.audio,
            out_dir=args.out_dir,
            n_fft=args.n_fft,
            hop_length=args.hop_length,
            dim_f=args.dim_f,
            dim_t=args.dim_t,
            compensate=args.compensate,
            primary_stem=args.primary_stem,
            overlap=args.overlap,
        )


if __name__ == "__main__":
    main()
