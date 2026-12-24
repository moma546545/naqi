"""Naqi Studio — Free No-Card GPU Backend for Kaggle Notebooks (1-Cell Copy & Paste).

Features:
- Async Job Queue (prevents Cloudflare HTTP 524 100s timeout):
    POST /jobs             -> uploads file, returns {"job_id": "..."} immediately
    GET  /jobs/{id}        -> live status ("queued" | "loading_model" | "separating" | "dereverb" | "packing" | "done" | "failed")
    GET  /jobs/{id}/result -> downloads compact MP3 320k stems.zip, then deletes temp files
- One-Tap AI Presets: standard, acapella, karaoke, podcast, stems4 (HTDemucs), stems6 (HTDemucs 6s)
- Quality selector: fast (overlap=1, batch=2), balanced (overlap=2, batch=2), quality (overlap=4, batch=1)
- Automatic CUDA OOM fallback (batch_size=2 -> batch_size=1, segment_size=128)
- Scannable QR Code printed right inside Kaggle output for 1-second pairing in Naqi Studio Settings.

How to run on Kaggle:
1. Create a New Notebook on https://www.kaggle.com/code
2. Session options: Accelerator = GPU T4 x2 (or GPU T4), Internet = ON
3. Paste this entire file into ONE cell and click Run!
4. Scan the printed QR Code (or copy URL & Token) inside Naqi Studio Settings.

Headless mode (close browser & PC, still keep server alive up to 12h!):
- Set `NTFY_TOPIC = "naqi-<long-random-secret>"` below (free, zero card, zero signup — ntfy.sh).
- Open `https://ntfy.sh/naqi-<long-random-secret>` on your phone (or the free ntfy app).
- In Kaggle click: Save Version -> Save & Run All (Commit).
- When the server starts, URL & Token are pushed straight to your phone!
- Auto-shuts down cleanly after `IDLE_SHUTDOWN_MINUTES` (default 45m) of no requests to save your 30h/week quota.
"""

import gc
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import threading
import time
import uuid
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

print("Installing dependencies...")
subprocess.run(
    [
        "pip", "install", "-q",
        "fastapi>=0.115",
        "uvicorn>=0.30",
        "python-multipart>=0.0.12",
        "audio-separator[gpu]>=0.24",
        "qrcode[pil]>=7.4",
        "soundfile>=0.12",
        "librosa>=0.10",
    ],
    check=True,
)

cloudflared_bin = Path("/tmp/cloudflared")
if not cloudflared_bin.exists():
    print("Downloading cloudflared...")
    subprocess.run(
        [
            "curl", "-sSL",
            "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64",
            "-o", str(cloudflared_bin),
        ],
        check=True,
    )
    cloudflared_bin.chmod(0o755)

import numpy as np
import onnxruntime as ort
import qrcode
import soundfile as sf
import torch
import uvicorn
from audio_separator.separator import Separator
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse

cuda_ok = torch.cuda.is_available()
if cuda_ok:
    try:
        torch.backends.cuda.matmul.allow_tf32 = True
        torch.backends.cudnn.allow_tf32 = True
        torch.backends.cudnn.benchmark = True
        if hasattr(torch, "set_float32_matmul_precision"):
            torch.set_float32_matmul_precision("high")
    except Exception:
        pass
GPU_COUNT = torch.cuda.device_count() if cuda_ok else 0
print(f"CUDA available: {cuda_ok} | GPUs: {GPU_COUNT} | Device: {torch.cuda.get_device_name(0) if cuda_ok else 'CPU ONLY!'}")
print(f"ORT providers: {ort.get_available_providers()}")

API_TOKEN = os.environ.get("NAQI_API_TOKEN") or secrets.token_urlsafe(24)
# Optional headless pairing push via free ntfy.sh (no card/signup). Use a long random name!
NTFY_TOPIC = os.environ.get("NAQI_NTFY_TOPIC", "").strip()
# Automatically stop the server after N idle minutes (0 disables) to save Kaggle's 30h/week GPU quota.
IDLE_SHUTDOWN_MINUTES = int(os.environ.get("NAQI_IDLE_MINUTES", "45"))
MODEL_CACHE_DIR = "/tmp/naqi_models"
JOBS_DIR = Path("/tmp/naqi_jobs")
Path(MODEL_CACHE_DIR).mkdir(parents=True, exist_ok=True)
JOBS_DIR.mkdir(parents=True, exist_ok=True)
MAX_UPLOAD_BYTES = 120 * 1024 * 1024

SUPPORTED_MODELS = {
    "mdx23c_instvoc_hq": {
        "filename": "MDX23C-8KFFT-InstVoc_HQ.ckpt",
        "label": "MDX23C HQ",
    },
    "mel_band_roformer": {
        "filename": "vocals_mel_band_roformer.ckpt",
        "label": "Mel-RoFormer",
    },
    "bs_roformer_317": {
        "filename": "model_bs_roformer_ep_317_sdr_12.9755.ckpt",
        "label": "BS-RoFormer",
    },
    "karaoke_becruily": {
        "filename": "mel_band_roformer_karaoke_becruily.ckpt",
        "label": "Karaoke Pro",
    },
    "inst_hq_5": {
        "filename": "UVR-MDX-NET-Inst_HQ_5.onnx",
        "label": "Inst_HQ_5",
    },
    "htdemucs_ft": {
        "filename": "htdemucs_ft.yaml",
        "label": "HTDemucs 4-Stem",
    },
    "htdemucs_6s": {
        "filename": "htdemucs_6s.yaml",
        "label": "HTDemucs 6-Stem",
    },
}

PRESET_CONFIGS = {
    "standard": {"model_id": None, "force_dereverb": False, "multi_stem": False, "ensemble": False},
    "acapella": {"model_id": "mel_band_roformer", "force_dereverb": True, "multi_stem": False, "ensemble": False},
    "karaoke": {"model_id": "karaoke_becruily", "force_dereverb": False, "multi_stem": False, "ensemble": False},
    "ensemble": {"model_id": "bs_roformer_317", "force_dereverb": False, "multi_stem": False, "ensemble": True},
    "podcast": {"model_id": "mdx23c_instvoc_hq", "force_dereverb": True, "multi_stem": False, "ensemble": False},
    "stems4": {"model_id": "htdemucs_ft", "force_dereverb": False, "multi_stem": True, "ensemble": False},
    "stems6": {"model_id": "htdemucs_6s", "force_dereverb": False, "multi_stem": True, "ensemble": False},
}

# Tuned for Tesla T4 (15 GB VRAM + FP16 autocast): higher batch_size keeps Tensor Cores full,
# while automatic OOM fallback steps down gracefully (4 -> 2 -> 1).
QUALITY_PARAMS = {
    "fast": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 1, "pitch_shift": 0},
    "balanced": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 2, "pitch_shift": 0},
    "quality": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 3, "pitch_shift": 0},
    "low_vram_b2": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 2, "overlap": 2, "pitch_shift": 0},
    "low_vram": {"segment_size": 128, "override_model_segment_size": True, "batch_size": 1, "overlap": 1, "pitch_shift": 0},
}

DEREVERB_MODEL = "dereverb_mel_band_roformer_anvuew_sdr_19.1729.ckpt"
DEREVERB_FALLBACK = "UVR-DeEcho-DeReverb.pth"

_sep_lock = threading.Lock()
_state = {"separator": None, "loaded_model": None, "quality_key": None}
_jobs_lock = threading.Lock()
_jobs: dict[str, dict] = {}
_cancelled_jobs: set[str] = set()


def set_job(job_id: str, **updates) -> None:
    with _jobs_lock:
        if job_id in _jobs:
            _jobs[job_id].update(updates)


def cleanup_job_dir(job_dir: Path) -> None:
    shutil.rmtree(job_dir, ignore_errors=True)


def is_oom_error(exc: Exception) -> bool:
    msg = str(exc).lower()
    return any(tok in msg for tok in ("out of memory", "cudnn_status_alloc_failed", "cuda error: memory"))


def release_cuda_cache() -> None:
    gc.collect()
    if torch.cuda.is_available():
        try:
            torch.cuda.empty_cache()
        except Exception:
            pass


def _bitrate_for_quality(quality_key: str) -> str:
    return {"fast": "128k", "balanced": "192k", "quality": "320k"}.get(quality_key, "192k")


def _opus_bitrate_for_quality(quality_key: str) -> str:
    return {"fast": "96k", "balanced": "128k", "quality": "192k"}.get(quality_key, "128k")


_TQDM_RE = re.compile(r"(\d{1,3})%\|[^|]*\|\s*(\d+/\d+)\s*\[[^<\]]*<([^,\]]+)")


class _TqdmProgressTee:
    """Tees stderr while parsing tqdm bars like `65%|...| 60/92 [03:16<01:52, 3.51s/it]`."""

    def __init__(self, wrapped, job_id: str, stage_base: float = 0.0, stage_span: float = 1.0):
        self._wrapped = wrapped
        self._job_id = job_id
        self._base = stage_base
        self._span = stage_span
        self._buf = ""

    def write(self, data: str):
        try:
            self._wrapped.write(data)
        except Exception:
            pass
        if not data:
            return 0
        self._buf += data
        if len(self._buf) > 4096:
            self._buf = self._buf[-1024:]
        matches = _TQDM_RE.findall(self._buf)
        if matches:
            pct_str, step_txt, eta_str = matches[-1]
            pct = max(0, min(100, int(pct_str)))
            mapped = round((self._base + (pct / 100.0) * self._span) * 100.0, 1)
            eta_s = _parse_eta_seconds(eta_str.strip())
            set_job(self._job_id, progress=mapped, step_text=step_txt, eta_s=eta_s)
            # Clear consumed tail so old lines don't re-match on plain newlines.
            self._buf = self._buf[-64:]
        return len(data)

    def flush(self):
        try:
            self._wrapped.flush()
        except Exception:
            pass

    def __getattr__(self, name):
        return getattr(self._wrapped, name)


def _parse_eta_seconds(raw: str) -> int | None:
    if not raw or "?" in raw:
        return None
    parts = raw.split(":")
    try:
        nums = [int(p) for p in parts]
        if len(nums) == 2:
            return nums[0] * 60 + nums[1]
        if len(nums) == 3:
            return nums[0] * 3600 + nums[1] * 60 + nums[2]
    except ValueError:
        return None
    return None


def _sep_format_for_target(target_fmt: str) -> str:
    # Always write WAV internally via libsndfile (~0.2s vs ~12s pydub MP3 encoding!),
    # then encode all stems in parallel with native multi-threaded ffmpeg.
    return "WAV"


_SAFE_WAV_SUBTYPES = frozenset({"PCM_16", "PCM_24", "PCM_32", "FLOAT", "DOUBLE"})
_LOSSY_EXTS = frozenset({".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wma"})


def ensure_pcm_wav_input(in_path: Path, job_dir: Path) -> Path:
    """Normalizes non-PCM inputs (MP3/M4A/OGG/FLAC) to WAV before separation.

    audio-separator >=0.49 with use_soundfile=True + output_format="WAV" reuses the
    input file's soundfile subtype (e.g. MPEG_LAYER_III) when writing output WAVs,
    which crashes libsndfile with 'Supported file format but unsupported encoding'.

    Uses pcm_s16le for lossy inputs (cuts temp + FLAC/WAV downloads nearly in half
    without losing real dynamic range) and pcm_s24le for lossless inputs.
    """
    try:
        info = sf.info(str(in_path))
        if info.format == "WAV" and info.subtype in _SAFE_WAV_SUBTYPES:
            return in_path
    except Exception:
        pass
    codec = "pcm_s16le" if in_path.suffix.lower() in _LOSSY_EXTS else "pcm_s24le"
    wav_path = job_dir / "input_pcm.wav"
    cmd = [
        "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
        "-threads", "0", "-i", str(in_path),
        "-c:a", codec, str(wav_path),
    ]
    subprocess.run(cmd, check=True)
    return wav_path


def normalize_two_stem_map(stems_map: dict[str, Path], candidate_paths: list[Path]) -> dict[str, Path]:
    """Maps 'other' -> 'instrumental' for 2-stem models (e.g. vocals_mel_band_roformer)
    and fills any single missing stem without overwriting an already-classified stem.
    """
    if "instrumental" not in stems_map and "other" in stems_map:
        stems_map["instrumental"] = stems_map.pop("other")
    if "vocals" not in stems_map or "instrumental" not in stems_map:
        existing = [p for p in candidate_paths if p.exists()]
        used = set(stems_map.values())
        leftovers = [p for p in existing if p not in used]
        if "vocals" not in stems_map and leftovers:
            stems_map["vocals"] = leftovers.pop(0)
        if "instrumental" not in stems_map and leftovers:
            stems_map["instrumental"] = leftovers.pop(0)
    return stems_map


def transcode_stem_if_needed(src: Path, target_fmt: str, quality_key: str, out_dir: Path, stem_key: str) -> Path:
    fmt = target_fmt.lower()
    if fmt == "wav" and src.suffix.lower() == ".wav":
        return src
    dst = out_dir / f"{stem_key}_final.{fmt}"
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-threads", "0", "-i", str(src)]
    if fmt == "flac":
        cmd.extend(["-c:a", "flac", "-compression_level", "3"])
    elif fmt == "wav":
        cmd.extend(["-c:a", "pcm_s24le"])
    elif fmt == "m4a":
        cmd.extend(["-c:a", "aac", "-b:a", _bitrate_for_quality(quality_key), "-movflags", "+faststart"])
    elif fmt == "ogg":
        cmd.extend(["-c:a", "libopus", "-b:a", _opus_bitrate_for_quality(quality_key)])
    else:
        cmd.extend(["-c:a", "libmp3lame", "-b:a", _bitrate_for_quality(quality_key)])
    cmd.append(str(dst))
    subprocess.run(cmd, check=True)
    return dst if dst.exists() else src


def get_separator(model_filename: str, quality_key: str = "balanced", sep_format: str = "WAV") -> Separator:
    params = QUALITY_PARAMS.get(quality_key, QUALITY_PARAMS["balanced"])
    # Output format is always fast internal WAV via soundfile, so changing output format
    # NEVER forces an expensive GPU model reload!
    cache_key = f"{quality_key}"
    if _state["separator"] is None or _state["quality_key"] != cache_key:
        _state["separator"] = None
        _state["loaded_model"] = None
        release_cuda_cache()
        _state["separator"] = Separator(
            model_file_dir=MODEL_CACHE_DIR,
            output_format="WAV",
            use_soundfile=True,
            use_autocast=True,
            normalization_threshold=0.94,
            mdxc_params=dict(params),
            demucs_params={
                "segment_size": 6 if quality_key == "low_vram" else 10,
                "shifts": 2 if quality_key == "quality" else 1,
                "overlap": 0.25,
                "segments_enabled": True,
            },
        )
        _state["quality_key"] = cache_key
    if _state["loaded_model"] != model_filename:
        t0 = time.time()
        print(f"[MODEL] Loading {model_filename} (profile={cache_key}) ...", flush=True)
        _state["separator"].load_model(model_filename=model_filename)
        _state["loaded_model"] = model_filename
        print(f"[MODEL] Loaded in {time.time() - t0:.1f}s", flush=True)
    return _state["separator"]


def apply_output_dir(sep: Separator, out_dir: Path) -> None:
    sep.output_dir = str(out_dir)
    if getattr(sep, "model_instance", None) is not None:
        sep.model_instance.output_dir = str(out_dir)


def resolve_output_file(raw_name: str, out_dir: Path) -> Path:
    p = Path(raw_name)
    if p.is_absolute() and p.exists():
        return p
    for base in (out_dir, Path.cwd()):
        candidate = base / p.name
        if candidate.exists():
            return candidate
        rel = base / p
        if rel.exists():
            return rel
    return out_dir / p.name


def _run_separate_with_progress(sep: Separator, input_path: Path, job_id: str, stage_base: float, stage_span: float) -> list[str]:
    orig_stderr = sys.stderr
    tee = _TqdmProgressTee(orig_stderr, job_id, stage_base=stage_base, stage_span=stage_span)
    sys.stderr = tee
    try:
        return sep.separate(str(input_path))
    finally:
        sys.stderr = orig_stderr


def separate_with_oom_fallback(
    model_filename: str,
    input_path: Path,
    out_dir: Path,
    quality_key: str,
    job_id: str,
    sep_format: str = "WAV",
    stage_base: float = 0.0,
    stage_span: float = 1.0,
) -> tuple[list[Path], str]:
    chain = [quality_key]
    if quality_key in ("fast", "balanced", "quality"):
        chain.extend(["low_vram_b2", "low_vram"])
    elif quality_key != "low_vram":
        chain.append("low_vram")

    last_exc: Exception | None = None
    for idx, profile in enumerate(chain):
        try:
            if idx > 0:
                print(f"[JOB {job_id}] CUDA OOM — retrying automatically with profile={profile}...", flush=True)
                set_job(job_id, status="retrying_low_vram", progress=round(stage_base * 100.0, 1), step_text="")
                _state["separator"] = None
                _state["loaded_model"] = None
                release_cuda_cache()
            sep = get_separator(model_filename, profile, sep_format)
            apply_output_dir(sep, out_dir)
            outs = _run_separate_with_progress(sep, input_path, job_id, stage_base, stage_span)
            return [resolve_output_file(name, out_dir) for name in outs], profile
        except RuntimeError as exc:
            last_exc = exc
            if not is_oom_error(exc) or idx == len(chain) - 1:
                raise
    raise last_exc or RuntimeError("Separation failed.")


def run_dereverb_pass(
    vocals_path: Path,
    out_dir: Path,
    quality_key: str,
    job_id: str,
    cleanup_list: list[Path],
    sep_format: str = "WAV",
    stage_base: float = 0.72,
    stage_span: float = 0.25,
) -> Path:
    for candidate in (DEREVERB_MODEL, DEREVERB_FALLBACK):
        try:
            sub = out_dir / "dereverb"
            sub.mkdir(exist_ok=True)
            resolved, _ = separate_with_oom_fallback(
                candidate, vocals_path, sub, quality_key, job_id, sep_format,
                stage_base=stage_base, stage_span=stage_span,
            )
            cleanup_list.extend(resolved)
            for p in resolved:
                if p.exists() and any(k in p.name.lower() for k in ("no_reverb", "noreverb", "dry")):
                    return p
            existing = [p for p in resolved if p.exists()]
            if existing:
                return existing[0]
        except Exception as exc:
            print(f"[DEREVERB] {candidate} skipped: {exc}", flush=True)
    return vocals_path


def mix_instrumental_with_ffmpeg(non_vocal_paths: list[Path], out_path: Path, bitrate: str = "192k") -> Path | None:
    existing = [p for p in non_vocal_paths if p.exists()]
    if not existing:
        return None
    if len(existing) == 1:
        shutil.copy2(existing[0], out_path)
        return out_path
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-threads", "0"]
    for p in existing:
        cmd.extend(["-i", str(p)])
    inputs_label = "".join(f"[{i}:a]" for i in range(len(existing)))
    filter_expr = f"{inputs_label}amix=inputs={len(existing)}:duration=longest:normalize=0,alimiter=limit=0.95"
    if out_path.suffix.lower() == ".wav":
        cmd.extend(["-filter_complex", filter_expr, "-c:a", "pcm_s24le", str(out_path)])
    elif out_path.suffix.lower() == ".flac":
        cmd.extend(["-filter_complex", filter_expr, "-c:a", "flac", "-compression_level", "3", str(out_path)])
    else:
        cmd.extend(["-filter_complex", filter_expr, "-c:a", "libmp3lame", "-b:a", bitrate, str(out_path)])
    subprocess.run(cmd, check=True)
    return out_path if out_path.exists() else None


def _match_stem_token(tok: str) -> str | None:
    if "no_vocal" in tok or "novocal" in tok or "instrument" in tok:
        return "instrumental"
    if "vocal" in tok:
        return "vocals"
    if "drum" in tok:
        return "drums"
    if "bass" in tok:
        return "bass"
    if "guitar" in tok:
        return "guitar"
    if "piano" in tok:
        return "piano"
    if "other" in tok:
        return "other"
    return None


def classify_stem_name(filename: str) -> str | None:
    """Extracts the stem label from audio-separator's `_(Stem)_Model.wav` pattern first
    so model names like `vocals_mel_band_roformer` never misclassify `_(other)_` as vocals.
    """
    low = filename.lower()
    for tok in reversed(re.findall(r"\(([^)]+)\)", low)):
        matched = _match_stem_token(tok.strip())
        if matched:
            return matched
    return _match_stem_token(low)


WORKER_SCRIPT = Path("/tmp/naqi_gpu_worker.py")
WORKER_SCRIPT.write_text(
    '''import sys, json
from pathlib import Path
import torch
from audio_separator.separator import Separator

def main():
    model_filename, input_path, out_dir, model_cache, profile_json = sys.argv[1:6]
    params = json.loads(profile_json)
    if torch.cuda.is_available():
        torch.backends.cuda.matmul.allow_tf32 = True
        torch.backends.cudnn.benchmark = True
    sep = Separator(
        model_file_dir=model_cache,
        output_format="WAV",
        use_soundfile=True,
        use_autocast=True,
        normalization_threshold=0.94,
        mdxc_params=params,
    )
    sep.load_model(model_filename=model_filename)
    sep.output_dir = out_dir
    if getattr(sep, "model_instance", None) is not None:
        sep.model_instance.output_dir = out_dir
    outs = sep.separate(input_path)
    resolved = []
    for raw in outs:
        p = Path(raw)
        if not p.exists():
            c1 = Path(out_dir) / p.name
            c2 = Path.cwd() / p.name
            p = c1 if c1.exists() else (c2 if c2.exists() else c1)
        resolved.append(str(p))
    print("NAQI_OUT_JSON=" + json.dumps(resolved), flush=True)

if __name__ == "__main__":
    main()
''',
    encoding="utf-8",
)


def blend_wav_stems(path_a: Path, path_b: Path, out_path: Path, weight_a: float = 0.5) -> Path:
    a, sr_a = sf.read(str(path_a), dtype="float32", always_2d=True)
    b, sr_b = sf.read(str(path_b), dtype="float32", always_2d=True)
    if sr_a != sr_b:
        return path_a
    n = min(len(a), len(b))
    c = min(a.shape[1], b.shape[1])
    mixed = a[:n, :c] * weight_a + b[:n, :c] * (1.0 - weight_a)
    peak = float(np.max(np.abs(mixed))) if mixed.size else 0.0
    if peak > 0.98:
        mixed *= 0.96 / peak
    sf.write(str(out_path), mixed, sr_a, subtype="PCM_24")
    return out_path


_MAJOR_PROFILE = np.array([6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88])
_MINOR_PROFILE = np.array([6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17])
_KEY_NAMES = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"]


def detect_key_bpm(audio_path: Path) -> tuple[int | None, str | None]:
    try:
        import librosa  # type: ignore

        # Fast 45s slice at 11.025 kHz (~1.5s on CPU instead of 15-25s for 120s @ 22 kHz).
        y, sr = librosa.load(str(audio_path), sr=11025, mono=True, offset=20.0, duration=45.0)
        if y.size < sr * 4:
            y, sr = librosa.load(str(audio_path), sr=11025, mono=True, duration=45.0)
        if y.size < sr * 2:
            return None, None
        tempo, _ = librosa.beat.beat_track(y=y, sr=sr)
        bpm_val = int(round(float(np.atleast_1d(tempo)[0])))
        if bpm_val < 40 or bpm_val > 240:
            bpm_val = None
        chroma = librosa.feature.chroma_stft(y=y, sr=sr).mean(axis=1)
        best_score = -1e9
        best_key = None
        for i in range(12):
            maj = float(np.corrcoef(chroma, np.roll(_MAJOR_PROFILE, i))[0, 1])
            mnr = float(np.corrcoef(chroma, np.roll(_MINOR_PROFILE, i))[0, 1])
            if maj > best_score:
                best_score, best_key = maj, f"{_KEY_NAMES[i]} major"
            if mnr > best_score:
                best_score, best_key = mnr, f"{_KEY_NAMES[i]} minor"
        return bpm_val, best_key
    except Exception as exc:
        print(f"[META] Key/BPM skipped: {exc}", flush=True)
        return None, None


def run_ensemble_parallel(in_path: Path, out_dir: Path, quality_key: str, job_id: str, cleanup_list: list[Path]) -> dict[str, Path]:
    bs_model = SUPPORTED_MODELS["bs_roformer_317"]["filename"]
    mel_model = SUPPORTED_MODELS["mel_band_roformer"]["filename"]
    dir_bs = out_dir / "ens_bs"
    dir_mel = out_dir / "ens_mel"
    dir_bs.mkdir(exist_ok=True)
    dir_mel.mkdir(exist_ok=True)
    profile = QUALITY_PARAMS.get(quality_key, QUALITY_PARAMS["balanced"])

    def _classify_pair(paths: list[Path]) -> dict[str, Path]:
        m: dict[str, Path] = {}
        for p in paths:
            if not p.exists():
                continue
            k = classify_stem_name(p.name)
            if k and k not in m:
                m[k] = p
        return normalize_two_stem_map(m, paths)

    if GPU_COUNT >= 2:
        print(f"[JOB {job_id}] Running T4x2 Parallel Ensemble: BS-RoFormer (GPU0) + Mel-RoFormer (GPU1)", flush=True)
        env1 = dict(os.environ)
        env1["CUDA_VISIBLE_DEVICES"] = "1"
        proc1 = subprocess.Popen(
            [sys.executable, str(WORKER_SCRIPT), mel_model, str(in_path), str(dir_mel), MODEL_CACHE_DIR, json.dumps(profile)],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, env=env1,
        )
        bs_outs, _ = separate_with_oom_fallback(
            bs_model, in_path, dir_bs, quality_key, job_id, "WAV", stage_base=0.04, stage_span=0.84
        )
        stdout1, stderr1 = proc1.communicate()
        mel_outs: list[Path] = []
        if proc1.returncode == 0:
            for line in stdout1.splitlines():
                if line.startswith("NAQI_OUT_JSON="):
                    mel_outs = [Path(x) for x in json.loads(line[len("NAQI_OUT_JSON="):])]
        else:
            print(f"[JOB {job_id}] GPU1 Mel-RoFormer failed (rc={proc1.returncode}): {stderr1[-300:]}", flush=True)
        cleanup_list.extend(bs_outs + mel_outs)
        bs_map = _classify_pair(bs_outs)
        mel_map = _classify_pair(mel_outs)
    else:
        print(f"[JOB {job_id}] Running Ensemble sequentially (1 GPU detected)", flush=True)
        bs_outs, _ = separate_with_oom_fallback(bs_model, in_path, dir_bs, quality_key, job_id, "WAV", stage_base=0.04, stage_span=0.45)
        mel_outs, _ = separate_with_oom_fallback(mel_model, in_path, dir_mel, quality_key, job_id, "WAV", stage_base=0.49, stage_span=0.45)
        cleanup_list.extend(bs_outs + mel_outs)
        bs_map = _classify_pair(bs_outs)
        mel_map = _classify_pair(mel_outs)

    out_map: dict[str, Path] = {}
    for stem_k in ("vocals", "instrumental"):
        if stem_k in bs_map and stem_k in mel_map:
            out_map[stem_k] = blend_wav_stems(bs_map[stem_k], mel_map[stem_k], out_dir / f"{stem_k}_ensemble.wav", weight_a=0.52)
        elif stem_k in bs_map:
            out_map[stem_k] = bs_map[stem_k]
        elif stem_k in mel_map:
            out_map[stem_k] = mel_map[stem_k]
    return out_map


_SPLIT_MODELS = frozenset({"mel_band_roformer", "bs_roformer_317", "karaoke_becruily"})


def stitch_wav_halves(path_a: Path, path_b: Path, out_path: Path, mid_frame: int, ov_frames: int, expected_frames: int | None = None) -> Path:
    """Seamlessly stitches two overlapping separated halves using a 2s cosine crossfade
    centered away from both chunk edges, preserving exact original length and zero clicks.
    Raises instead of silently returning half the song if durations or sample rates mismatch.
    """
    a, sr_a = sf.read(str(path_a), dtype="float32", always_2d=True)
    b, sr_b = sf.read(str(path_b), dtype="float32", always_2d=True)
    if sr_a != sr_b or len(a) < mid_frame or len(b) < ov_frames:
        raise RuntimeError(
            f"Split-half mismatch: sr=({sr_a},{sr_b}) len_a={len(a)} len_b={len(b)} mid={mid_frame} ov={ov_frames}"
        )
    half_cf = max(1, ov_frames // 3)
    a_start = max(0, mid_frame - half_cf)
    b_start = max(0, ov_frames - half_cf)
    max_cf = min(2 * half_cf, len(a) - a_start, len(b) - b_start)
    if max_cf <= 1:
        merged = np.concatenate([a[:mid_frame], b[ov_frames:]], axis=0)
    else:
        t = np.linspace(0.0, 1.0, max_cf, dtype=np.float32)[:, None]
        w_b = 0.5 - 0.5 * np.cos(np.pi * t)
        w_a = 1.0 - w_b
        cross = a[a_start:a_start + max_cf] * w_a + b[b_start:b_start + max_cf] * w_b
        merged = np.concatenate([a[:a_start], cross, b[b_start + max_cf:]], axis=0)
    if expected_frames is not None and abs(len(merged) - expected_frames) > int(0.5 * sr_a):
        raise RuntimeError(f"Stitched length mismatch: got {len(merged)} vs expected {expected_frames} frames")
    peak = float(np.max(np.abs(merged))) if merged.size else 0.0
    if peak > 0.98:
        merged *= 0.96 / peak
    info_a = sf.info(str(path_a))
    subtype = info_a.subtype if info_a.subtype in ("PCM_16", "PCM_24") else "PCM_16"
    sf.write(str(out_path), merged, sr_a, subtype=subtype)
    return out_path


def run_split_parallel_t4x2(
    model_filename: str,
    in_path: Path,
    out_dir: Path,
    quality_key: str,
    job_id: str,
    stage_base: float,
    stage_span: float,
    cleanup_list: list[Path],
) -> tuple[dict[str, Path], str]:
    """Splits a heavy song (>=60s) in half across Kaggle's 2x Tesla T4 GPUs in parallel,
    cutting RoFormer separation time nearly in half with a seamless 2s cosine crossfade.
    """
    data, sr = sf.read(str(in_path), dtype="float32", always_2d=True)
    n_frames = len(data)
    mid_frame = n_frames // 2
    ov_frames = int(3.0 * sr)
    info = sf.info(str(in_path))
    subtype = info.subtype if info.subtype in ("PCM_16", "PCM_24") else "PCM_16"

    half_a_path = out_dir / "_split_half_a.wav"
    half_b_path = out_dir / "_split_half_b.wav"
    dir_a = out_dir / "split_a"
    dir_b = out_dir / "split_b"
    dir_a.mkdir(exist_ok=True)
    dir_b.mkdir(exist_ok=True)
    sf.write(str(half_a_path), data[:mid_frame + ov_frames], sr, subtype=subtype)
    sf.write(str(half_b_path), data[mid_frame - ov_frames:], sr, subtype=subtype)
    cleanup_list.extend([half_a_path, half_b_path])

    profile = QUALITY_PARAMS.get(quality_key, QUALITY_PARAMS["balanced"])
    print(f"[JOB {job_id}] T4x2 Split-Parallel ON: half A (GPU0) + half B (GPU1) | {n_frames / sr:.1f}s", flush=True)
    env1 = dict(os.environ)
    env1["CUDA_VISIBLE_DEVICES"] = "1"
    proc1 = subprocess.Popen(
        [sys.executable, str(WORKER_SCRIPT), model_filename, str(half_b_path), str(dir_b), MODEL_CACHE_DIR, json.dumps(profile)],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, env=env1,
    )
    outs_a, used_profile = separate_with_oom_fallback(
        model_filename, half_a_path, dir_a, quality_key, job_id, "WAV",
        stage_base=stage_base, stage_span=stage_span,
    )
    stdout1, stderr1 = proc1.communicate()
    outs_b: list[Path] = []
    if proc1.returncode == 0:
        for line in stdout1.splitlines():
            if line.startswith("NAQI_OUT_JSON="):
                outs_b = [Path(x) for x in json.loads(line[len("NAQI_OUT_JSON="):])]
    else:
        print(f"[JOB {job_id}] GPU1 half-B failed (rc={proc1.returncode}); finishing half-B on GPU0: {stderr1[-240:]}", flush=True)
        outs_b, _ = separate_with_oom_fallback(
            model_filename, half_b_path, dir_b, used_profile, job_id, "WAV",
            stage_base=stage_base + stage_span * 0.5, stage_span=stage_span * 0.5,
        )
    cleanup_list.extend(outs_a + outs_b)

    def _classify_pair(paths: list[Path]) -> dict[str, Path]:
        m: dict[str, Path] = {}
        for p in paths:
            if not p.exists():
                continue
            k = classify_stem_name(p.name)
            if k and k not in m:
                m[k] = p
        return normalize_two_stem_map(m, paths)

    map_a = _classify_pair(outs_a)
    map_b = _classify_pair(outs_b)
    if "vocals" not in map_a or "instrumental" not in map_a or "vocals" not in map_b or "instrumental" not in map_b:
        raise RuntimeError("Split-parallel stems incomplete")
    stitched: dict[str, Path] = {}
    for k in ("vocals", "instrumental"):
        stitched[k] = stitch_wav_halves(
            map_a[k], map_b[k], out_dir / f"{k}_split.wav", mid_frame, ov_frames, expected_frames=n_frames
        )
    return stitched, used_profile


def process_job_worker(
    job_id: str,
    in_path: Path,
    model_id: str,
    preset_id: str,
    quality_key: str,
    apply_dereverb: bool,
    output_format: str = "mp3",
    keep_stems: str = "both",
) -> None:
    job_dir = in_path.parent
    out_dir = job_dir / "out"
    out_dir.mkdir(exist_ok=True)
    preset = PRESET_CONFIGS.get(preset_id, PRESET_CONFIGS["standard"])
    effective_model_id = preset["model_id"] or model_id
    effective_dereverb = bool(apply_dereverb or preset["force_dereverb"])
    is_multi_stem = bool(preset["multi_stem"])
    is_ensemble = bool(preset.get("ensemble", False))
    spec = SUPPORTED_MODELS[effective_model_id]
    sep_fmt = _sep_format_for_target(output_format)
    all_resolved: list[Path] = []
    sep_input = in_path
    t_job_start = time.time()
    norm_s = 0.0
    gpu_s = 0.0
    meta_result: dict[str, int | str | None] = {"bpm": None, "musical_key": None}
    meta_thread: threading.Thread | None = None

    try:
        if job_id in _cancelled_jobs:
            _cancelled_jobs.discard(job_id)
            cleanup_job_dir(job_dir)
            return

        t_norm = time.time()
        sep_input = ensure_pcm_wav_input(in_path, job_dir)
        norm_s = round(time.time() - t_norm, 2)
        if sep_input != in_path:
            print(f"[JOB {job_id}] Normalized input -> {in_path.suffix.lower()} WAV in {norm_s:.2f}s", flush=True)

        # Compute Key/BPM in parallel on CPU while the GPU separates (adds 0s latency!).
        def _bg_meta() -> None:
            b, k = detect_key_bpm(sep_input)
            meta_result["bpm"] = b
            meta_result["musical_key"] = k
            if b or k:
                print(f"[JOB {job_id}] Meta (bg): BPM={b} | Key={k}", flush=True)
                set_job(job_id, bpm=b, musical_key=k)

        meta_thread = threading.Thread(target=_bg_meta, daemon=True)
        meta_thread.start()

        with _sep_lock:
            if job_id in _cancelled_jobs:
                _cancelled_jobs.discard(job_id)
                cleanup_job_dir(job_dir)
                return

            set_job(job_id, status="loading_model", progress=2.0, step_text="", eta_s=None)
            t_sep = time.time()
            sep_span = 0.72 if effective_dereverb else 0.92
            set_job(job_id, status="separating", progress=4.0, step_text="")

            stems_map: dict[str, Path] = {}
            used_profile = quality_key
            if is_ensemble:
                stems_map = run_ensemble_parallel(sep_input, out_dir, quality_key, job_id, all_resolved)
                print(f"[JOB {job_id}] Ensemble finished in {time.time() - t_sep:.1f}s | stems={list(stems_map.keys())}", flush=True)
            else:
                used_split = False
                if GPU_COUNT >= 2 and not is_multi_stem and effective_model_id in _SPLIT_MODELS:
                    dur_s = 0.0
                    try:
                        info_s = sf.info(str(sep_input))
                        dur_s = float(info_s.duration)
                    except Exception:
                        pass
                    if dur_s >= 60.0:
                        try:
                            stems_map, used_profile = run_split_parallel_t4x2(
                                spec["filename"], sep_input, out_dir, quality_key, job_id,
                                stage_base=0.04, stage_span=sep_span, cleanup_list=all_resolved,
                            )
                            used_split = True
                            print(f"[JOB {job_id}] T4x2 Split finished in {time.time() - t_sep:.1f}s | model={effective_model_id} | dur={dur_s:.1f}s", flush=True)
                        except Exception as split_exc:
                            print(f"[JOB {job_id}] T4x2 Split skipped ({split_exc}); running single-GPU", flush=True)

                if not used_split:
                    try:
                        resolved_outputs, used_profile = separate_with_oom_fallback(
                            spec["filename"], sep_input, out_dir, quality_key, job_id, sep_fmt,
                            stage_base=0.04, stage_span=sep_span,
                        )
                    except Exception as exc:
                        if effective_model_id == "karaoke_becruily":
                            print(f"[JOB {job_id}] karaoke_becruily unavailable ({exc}); falling back to Inst_HQ_5", flush=True)
                            resolved_outputs, used_profile = separate_with_oom_fallback(
                                SUPPORTED_MODELS["inst_hq_5"]["filename"], sep_input, out_dir, quality_key, job_id, sep_fmt,
                                stage_base=0.04, stage_span=sep_span,
                            )
                        else:
                            raise
                    all_resolved.extend(resolved_outputs)
                    print(
                        f"[JOB {job_id}] Separation took {time.time() - t_sep:.1f}s "
                        f"| model={effective_model_id} | profile={used_profile} | fmt={output_format} | keep={keep_stems} | outputs={[str(p) for p in resolved_outputs]}",
                        flush=True,
                    )
                    for p in resolved_outputs:
                        if not p.exists():
                            continue
                        key = classify_stem_name(p.name)
                        if key and key not in stems_map:
                            stems_map[key] = p

                    if is_multi_stem:
                        if "vocals" not in stems_map or len(stems_map) < 3:
                            raise RuntimeError(f"Expected multi-stems, got: {[str(p) for p in resolved_outputs]}")
                        non_vocals = [p for k, p in stems_map.items() if k != "vocals" and k != "instrumental"]
                        if "instrumental" not in stems_map:
                            inst_mix = mix_instrumental_with_ffmpeg(non_vocals, out_dir / "instrumental_mix.wav", _bitrate_for_quality(used_profile))
                            if inst_mix is not None:
                                stems_map["instrumental"] = inst_mix
                    else:
                        normalize_two_stem_map(stems_map, resolved_outputs)
                        if "vocals" not in stems_map or "instrumental" not in stems_map:
                            raise RuntimeError(f"Expected 2 stems, got: {[str(p) for p in resolved_outputs]}")

            if effective_dereverb and "vocals" in stems_map and keep_stems != "instrumental":
                set_job(job_id, status="dereverb", progress=76.0, step_text="", eta_s=None)
                t_dr = time.time()
                stems_map["vocals"] = run_dereverb_pass(
                    stems_map["vocals"], out_dir, used_profile, job_id, all_resolved, sep_fmt,
                    stage_base=0.76, stage_span=0.20,
                )
                print(f"[JOB {job_id}] De-reverb took {time.time() - t_dr:.1f}s", flush=True)
            gpu_s = round(time.time() - t_sep, 2)

        if job_id in _cancelled_jobs:
            _cancelled_jobs.discard(job_id)
            cleanup_job_dir(job_dir)
            return

        # Universal duration integrity check so a truncated stem is NEVER silently returned!
        try:
            in_dur_s = float(sf.info(str(sep_input)).duration)
            for sk, sp in list(stems_map.items()):
                if sp.exists():
                    out_dur_s = float(sf.info(str(sp)).duration)
                    if in_dur_s > 5.0 and out_dur_s < in_dur_s - max(2.0, in_dur_s * 0.03):
                        raise RuntimeError(
                            f"Output stem '{sk}' truncated: got {out_dur_s:.1f}s vs input {in_dur_s:.1f}s"
                        )
        except RuntimeError:
            raise
        except Exception as dur_exc:
            print(f"[JOB {job_id}] Duration check skipped: {dur_exc}", flush=True)

        set_job(job_id, status="packing", progress=97.0, step_text="", eta_s=None)
        t_pack = time.time()
        # Keep only requested stem(s) — cuts encode, download, decode & storage in half!
        if not is_multi_stem and keep_stems == "vocals" and "vocals" in stems_map:
            selected_map = {"vocals": stems_map["vocals"]}
        elif not is_multi_stem and keep_stems == "instrumental" and "instrumental" in stems_map:
            selected_map = {"instrumental": stems_map["instrumental"]}
        else:
            selected_map = stems_map
        stems_map = selected_map
        final_stems: dict[str, Path] = {}
        existing_items = [(k, p) for k, p in stems_map.items() if p.exists()]
        with ThreadPoolExecutor(max_workers=min(4, max(1, len(existing_items)))) as pool:
            futures = {
                k: pool.submit(transcode_stem_if_needed, p, output_format, quality_key, out_dir, k)
                for k, p in existing_items
            }
            for k, fut in futures.items():
                final_stems[k] = fut.result()

        zip_path = job_dir / "stems.zip"
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
            for key, path in final_stems.items():
                if path.exists():
                    zf.write(path, arcname=f"{key}{path.suffix.lower()}")
        pack_s = round(time.time() - t_pack, 2)
        if meta_thread is not None:
            meta_thread.join(timeout=0.5)
        bpm_val = meta_result["bpm"]
        musical_key = meta_result["musical_key"]
        print(f"[JOB {job_id}] Pack+transcode took {pack_s:.1f}s", flush=True)

        # Remove any stem files written to cwd so /kaggle/working stays spotless.
        for p in set(all_resolved):
            if p.parent == Path.cwd() and p.exists():
                p.unlink(missing_ok=True)

        size_mb = zip_path.stat().st_size / 1048576
        total_s = round(time.time() - t_job_start, 2)
        print(
            f"[JOB {job_id}] READY ({size_mb:.2f} MB) | norm={norm_s}s gpu={gpu_s}s pack={pack_s}s total={total_s}s | stems={list(stems_map.keys())}",
            flush=True,
        )
        set_job(
            job_id,
            status="done",
            progress=100.0,
            step_text="",
            eta_s=0,
            zip_path=str(zip_path),
            size_mb=round(size_mb, 2),
            stems=list(stems_map.keys()),
            bpm=bpm_val,
            musical_key=musical_key,
            norm_s=norm_s,
            gpu_s=gpu_s,
            pack_s=pack_s,
        )
        in_path.unlink(missing_ok=True)
        if sep_input != in_path:
            sep_input.unlink(missing_ok=True)
    except Exception as exc:
        print(f"[JOB {job_id}] FAILED: {exc}", flush=True)
        set_job(job_id, status="failed", error=str(exc))
        cleanup_job_dir(job_dir)


app = FastAPI(title="Naqi Studio Kaggle GPU Backend")

_activity_lock = threading.Lock()
_last_activity_ts = time.time()
_active_requests = 0


def _touch_activity() -> None:
    global _last_activity_ts
    with _activity_lock:
        _last_activity_ts = time.time()


@app.middleware("http")
async def _track_activity_middleware(request, call_next):
    global _active_requests
    with _activity_lock:
        _active_requests += 1
        _last_activity_ts = time.time()
    try:
        return await call_next(request)
    finally:
        with _activity_lock:
            _active_requests = max(0, _active_requests - 1)
            _last_activity_ts = time.time()


def verify_token(authorization: str | None) -> None:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing Bearer token.")
    provided = authorization[len("Bearer "):].strip()
    if not secrets.compare_digest(provided, API_TOKEN):
        raise HTTPException(status_code=401, detail="Invalid token.")


@app.get("/health")
def health():
    return {
        "status": "ok",
        "backend": "kaggle-t4",
        "speed_mode": "turbo_v3_t4x2",
        "gpus": GPU_COUNT,
        "cuda": cuda_ok,
        "async_jobs": True,
        "features": ["ensemble", "split_t4x2", "keep_stems", "karaoke_pro", "key_bpm", "whisper_srt"],
        "presets": list(PRESET_CONFIGS.keys()),
        "qualities": ["fast", "balanced", "quality"],
        "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
    }


_whisper_model = None
_whisper_lock = threading.Lock()


def _format_srt_ts(sec: float) -> str:
    ms = int(round(max(0.0, sec) * 1000))
    h, ms = divmod(ms, 3_600_000)
    m, ms = divmod(ms, 60_000)
    s, ms = divmod(ms, 1000)
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


_whisper_batched = None
_whisper_meta: dict = {"device": "unknown", "model": "large-v3", "batched": False}

_HALLUCINATION_SUBSTRINGS = (
    "اشتركوا في القناة",
    "لا تنسوا الاشتراك",
    "اشترك في القناة",
    "ترجمة نانسي",
    "نانسي قنقر",
    "شكراً للمشاهدة",
    "شكرا للمشاهدة",
    "تابعونا على",
    "حقوق النشر",
    "thanks for watching",
    "thank you for watching",
    "subscribe to",
    "subtitles by",
)


def _clean_lyrics_segments(segs: list) -> tuple[list[str], list[dict]]:
    """Filters classic Whisper Arabic/English hallucinations & runaway repeat loops while keeping real choruses."""
    srt_lines: list[str] = []
    lines_payload: list[dict] = []
    cue_idx = 0
    last_norm = ""
    repeat_streak = 0
    for seg in segs:
        txt = (getattr(seg, "text", "") or "").strip()
        if not txt:
            continue
        low = txt.lower()
        if any(bad in low for bad in _HALLUCINATION_SUBSTRINGS):
            continue
        no_sp = getattr(seg, "no_speech_prob", 0.0) or 0.0
        avg_lp = getattr(seg, "avg_logprob", 0.0) or 0.0
        if no_sp >= 0.80 and avg_lp < -0.9:
            continue
        norm = re.sub(r"[\s\.,!؟?،…]+", "", low)
        if norm and norm == last_norm:
            repeat_streak += 1
            if repeat_streak >= 2:
                continue
        else:
            last_norm = norm
            repeat_streak = 0
        cue_idx += 1
        s_ms = max(0, int(round(float(seg.start) * 1000.0)))
        e_ms = max(s_ms + 200, int(round(float(seg.end) * 1000.0)))
        srt_lines.append(f"{cue_idx}\n{_format_srt_ts(seg.start)} --> {_format_srt_ts(seg.end)}\n{txt}\n")
        word_items: list[dict] = []
        for rw in (getattr(seg, "words", None) or []):
            wtxt = (getattr(rw, "word", "") or "").strip()
            if not wtxt:
                continue
            ws = max(s_ms, int(round(float(getattr(rw, "start", seg.start)) * 1000.0)))
            we = max(ws + 40, int(round(float(getattr(rw, "end", seg.end)) * 1000.0)))
            word_items.append({"w": wtxt, "s": ws, "e": we})
        if word_items:
            e_ms = max(e_ms, word_items[-1]["e"])
        lines_payload.append({"s": s_ms, "e": e_ms, "t": txt, "w": word_items})
    return srt_lines, lines_payload


def _decode_for_whisper(audio_path: Path) -> np.ndarray:
    """Decodes audio to mono 16 kHz float32 PCM via ffmpeg with a light singing-cleanup chain:
    removes sub-bass rumble (<85 Hz) & hiss (>7.6 kHz) and evens out quiet verses without distorting timbre.
    """
    proc = subprocess.run(
        [
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-threads", "0", "-i", str(audio_path),
            "-af", "highpass=f=85,lowpass=f=7600,dynaudnorm=f=180:g=11:m=6",
            "-f", "f32le", "-acodec", "pcm_f32le",
            "-ac", "1", "-ar", "16000", "-",
        ],
        stdout=subprocess.PIPE,
        check=True,
    )
    return np.frombuffer(proc.stdout, dtype=np.float32).copy()


def _preload_cuda12_libs() -> bool:
    """PyTorch 2.11+cu130 ships CUDA 13, while faster-whisper/ctranslate2 needs libcublas.so.12.
    Installs nvidia-cublas-cu12 + nvidia-cudnn-cu12 if missing and preloads them via RTLD_GLOBAL.
    """
    import ctypes
    import glob
    import site

    def _try_load() -> bool:
        try:
            ctypes.CDLL("libcublas.so.12")
            return True
        except OSError:
            pass
        roots = list(site.getsitepackages()) + [site.getusersitepackages()]
        loaded_cublas = False
        for root in roots:
            for pattern in (
                os.path.join(root, "nvidia", "cublas", "lib", "libcublasLt.so.12*"),
                os.path.join(root, "nvidia", "cublas", "lib", "libcublas.so.12*"),
                os.path.join(root, "nvidia", "cudnn", "lib", "libcudnn*.so.9*"),
            ):
                for so in sorted(glob.glob(pattern)):
                    try:
                        ctypes.CDLL(so, mode=ctypes.RTLD_GLOBAL)
                        if "libcublas.so.12" in so:
                            loaded_cublas = True
                    except OSError:
                        pass
        return loaded_cublas

    if _try_load():
        return True
    try:
        subprocess.run(["pip", "install", "-q", "nvidia-cublas-cu12", "nvidia-cudnn-cu12"], check=True)
    except Exception as exc:
        print(f"[WHISPER] Could not install cu12 libs: {exc}", flush=True)
        return False
    return _try_load()


@app.post("/transcribe")
async def transcribe_audio(
    file: UploadFile = File(...),
    language: str = Form("auto"),
    authorization: str | None = Header(default=None),
):
    """Fast, singing-tuned Arabic/English lyrics transcription with word timestamps.
    Uses full 32-layer `large-v3` + `BatchedInferencePipeline` (T4 FP16) for dramatically
    higher dialect/singing accuracy & 4-6x faster speed than sequential `large-v3-turbo`.
    """
    verify_token(authorization)
    import inspect

    t0 = time.time()
    tmp_dir = JOBS_DIR / f"tr_{uuid.uuid4().hex[:8]}"
    tmp_dir.mkdir(parents=True, exist_ok=True)
    suffix = Path(file.filename or "vocals.mp3").suffix.lower() or ".mp3"
    in_path = tmp_dir / f"vocals{suffix}"
    try:
        with in_path.open("wb") as out_f:
            total = 0
            while True:
                chunk = await file.read(1024 * 1024)
                if not chunk:
                    break
                total += len(chunk)
                if total > MAX_UPLOAD_BYTES:
                    raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")
                out_f.write(chunk)
        if in_path.stat().st_size == 0:
            raise HTTPException(status_code=400, detail="Empty audio file.")

        lang_arg = None if language.strip().lower() in ("", "auto") else language.strip().lower()
        audio_np = _decode_for_whisper(in_path)
        if audio_np.size == 0:
            return {"language": lang_arg or "auto", "srt": "", "lines": []}

        global _whisper_model, _whisper_batched, _whisper_meta

        def _load_whisper(force_cpu: bool = False):
            global _whisper_model, _whisper_batched, _whisper_meta
            if torch.cuda.is_available():
                gc.collect()
                torch.cuda.empty_cache()
            from faster_whisper import WhisperModel  # type: ignore

            use_cuda = (not force_cpu) and bool(cuda_ok and _preload_cuda12_libs())
            device = "cuda" if use_cuda else "cpu"
            compute = "float16" if use_cuda else "int8"
            # Full 32-layer large-v3 is drastically better on Arabic singing & dialects than 4-layer turbo.
            # On CPU fallback, use turbo so it stays reasonably fast.
            model_name = "large-v3" if use_cuda else "large-v3-turbo"
            print(f"[WHISPER] Loading {model_name} on {device} ({compute})...", flush=True)
            _whisper_model = WhisperModel(model_name, device=device, compute_type=compute)
            _whisper_batched = None
            if use_cuda:
                try:
                    from faster_whisper import BatchedInferencePipeline  # type: ignore

                    _whisper_batched = BatchedInferencePipeline(model=_whisper_model)
                except Exception as exc:
                    print(f"[WHISPER] BatchedInferencePipeline unavailable ({exc}); using standard.", flush=True)
            _whisper_meta = {"device": device, "model": model_name, "batched": _whisper_batched is not None}

        def _build_kwargs(fn, is_batched: bool, batch_size: int = 8) -> dict:
            sig = inspect.signature(fn).parameters
            desired = {
                "language": lang_arg,
                "task": "transcribe",
                "beam_size": 5,
                "temperature": (0.0, 0.2, 0.4, 0.6),
                "condition_on_previous_text": False,
                "repetition_penalty": 1.05,
                "compression_ratio_threshold": 2.2,
                "log_prob_threshold": -1.0,
                "no_speech_threshold": 0.55,
                "word_timestamps": True,
                "vad_filter": True,
                # Lower threshold & wider padding so stretched sung Arabic vowels aren't chopped!
                "vad_parameters": {"threshold": 0.30, "min_silence_duration_ms": 600, "speech_pad_ms": 380},
            }
            if lang_arg == "ar":
                desired["initial_prompt"] = "كلمات أغنية عربية باللهجة المصرية أو الفصحى."
            if not is_batched:
                desired["hallucination_silence_threshold"] = 1.8
            else:
                desired["batch_size"] = batch_size
            return {k: v for k, v in desired.items() if k in sig}

        def _run_once(batch_size: int = 8):
            if _whisper_batched is not None:
                kw = _build_kwargs(_whisper_batched.transcribe, is_batched=True, batch_size=batch_size)
                gen, inf = _whisper_batched.transcribe(audio_np, **kw)
            else:
                kw = _build_kwargs(_whisper_model.transcribe, is_batched=False)
                gen, inf = _whisper_model.transcribe(audio_np, **kw)
            return list(gen), inf

        with _whisper_lock:
            if _whisper_model is None:
                print("[WHISPER] Lazy-installing faster-whisper...", flush=True)
                subprocess.run(["pip", "install", "-q", "faster-whisper>=1.1"], check=True)
                _load_whisper(force_cpu=False)

            try:
                segs, info = _run_once(batch_size=8)
            except RuntimeError as exc:
                low = str(exc).lower()
                if "out of memory" in low and _whisper_batched is not None:
                    print("[WHISPER] CUDA OOM at batch=8; retrying batch=4...", flush=True)
                    torch.cuda.empty_cache()
                    try:
                        segs, info = _run_once(batch_size=4)
                    except RuntimeError:
                        print("[WHISPER] Batched retry failed; falling back to sequential WhisperModel...", flush=True)
                        _whisper_batched = None
                        torch.cuda.empty_cache()
                        segs, info = _run_once()
                elif any(tok in low for tok in ("libcublas", "libcudnn", "cuda", "cudnn")):
                    print(f"[WHISPER] CUDA runtime failed ({exc}); falling back to CPU int8...", flush=True)
                    _load_whisper(force_cpu=True)
                    segs, info = _run_once()
                else:
                    raise

            srt_lines, lines_payload = _clean_lyrics_segments(segs)

        elapsed_s = round(time.time() - t0, 1)
        print(
            f"[WHISPER] Done in {elapsed_s}s | device={_whisper_meta['device']} | "
            f"model={_whisper_meta['model']} | batched={_whisper_meta['batched']} | lines={len(lines_payload)}",
            flush=True,
        )
        return {
            "language": getattr(info, "language", lang_arg or "auto"),
            "srt": "\n".join(srt_lines),
            "lines": lines_payload,
            "model": _whisper_meta["model"],
            "device": _whisper_meta["device"],
            "elapsed_s": elapsed_s,
        }
    finally:
        cleanup_job_dir(tmp_dir)


@app.post("/jobs", status_code=202)
async def create_job(
    file: UploadFile = File(...),
    model_id: str = Form("mdx23c_instvoc_hq"),
    dereverb: str = Form("false"),
    preset: str = Form("standard"),
    quality: str = Form("balanced"),
    output_format: str = Form("mp3"),
    keep_stems: str = Form("both"),
    authorization: str | None = Header(default=None),
):
    verify_token(authorization)
    preset_id = preset.strip().lower()
    if preset_id not in PRESET_CONFIGS:
        preset_id = "standard"
    quality_key = quality.strip().lower()
    if quality_key not in ("fast", "balanced", "quality"):
        quality_key = "balanced"
    out_fmt = output_format.strip().lower()
    if out_fmt not in ("mp3", "flac", "m4a", "ogg", "wav"):
        out_fmt = "mp3"
    keep_key = keep_stems.strip().lower()
    if keep_key not in ("both", "vocals", "instrumental"):
        keep_key = "both"
    if preset_id == "standard" and model_id not in SUPPORTED_MODELS:
        raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

    apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
    job_id = uuid.uuid4().hex[:12]
    job_dir = JOBS_DIR / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    suffix = Path(file.filename or "input.mp3").suffix.lower() or ".mp3"
    in_path = job_dir / f"input{suffix}"

    total_written = 0
    try:
        with in_path.open("wb") as out_f:
            while True:
                chunk = await file.read(1024 * 1024)
                if not chunk:
                    break
                total_written += len(chunk)
                if total_written > MAX_UPLOAD_BYTES:
                    raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")
                out_f.write(chunk)
        if total_written == 0:
            raise HTTPException(status_code=400, detail="Uploaded file is empty.")
    except HTTPException:
        cleanup_job_dir(job_dir)
        raise
    except Exception:
        cleanup_job_dir(job_dir)
        raise

    print(
        f"[JOB {job_id}] Queued ({total_written / 1048576:.2f} MB) "
        f"| preset={preset_id} | model={model_id} | quality={quality_key} | fmt={out_fmt} | keep={keep_key} | dereverb={apply_dereverb}",
        flush=True,
    )
    with _jobs_lock:
        _jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "progress": 0.0,
            "step_text": "",
            "eta_s": None,
            "created_at": time.time(),
            "error": None,
            "size_mb": None,
            "zip_path": None,
            "stems": [],
        }

    threading.Thread(
        target=process_job_worker,
        args=(job_id, in_path, model_id, preset_id, quality_key, apply_dereverb, out_fmt, keep_key),
        daemon=True,
    ).start()

    return {"job_id": job_id, "status": "queued"}


@app.get("/jobs/{job_id}")
def get_job_status(job_id: str, authorization: str | None = Header(default=None)):
    verify_token(authorization)
    with _jobs_lock:
        job = _jobs.get(job_id)
        if not job:
            raise HTTPException(status_code=404, detail="Job not found.")
        return {
            "job_id": job["job_id"],
            "status": job["status"],
            "progress": job.get("progress", 0.0),
            "step_text": job.get("step_text", ""),
            "eta_s": job.get("eta_s"),
            "bpm": job.get("bpm"),
            "musical_key": job.get("musical_key"),
            "elapsed_s": round(time.time() - job["created_at"], 1),
            "norm_s": job.get("norm_s"),
            "gpu_s": job.get("gpu_s"),
            "pack_s": job.get("pack_s"),
            "size_mb": job["size_mb"],
            "stems": job["stems"],
            "error": job["error"],
        }


@app.get("/jobs/{job_id}/result")
def download_job_result(job_id: str, authorization: str | None = Header(default=None)):
    verify_token(authorization)
    with _jobs_lock:
        job = _jobs.get(job_id)
        if not job:
            raise HTTPException(status_code=404, detail="Job not found.")
        if job["status"] != "done" or not job["zip_path"]:
            raise HTTPException(status_code=409, detail=f"Job not ready: {job['status']}")
        zip_path = Path(job["zip_path"])

    if not zip_path.exists():
        raise HTTPException(status_code=404, detail="Result file missing.")

    def cleanup_later() -> None:
        time.sleep(600)
        with _jobs_lock:
            _jobs.pop(job_id, None)
        cleanup_job_dir(zip_path.parent)

    threading.Thread(target=cleanup_later, daemon=True).start()
    return FileResponse(str(zip_path), media_type="application/zip", filename="stems.zip")


@app.delete("/jobs/{job_id}")
def cancel_job(job_id: str, authorization: str | None = Header(default=None)):
    verify_token(authorization)
    _cancelled_jobs.add(job_id)
    with _jobs_lock:
        job = _jobs.pop(job_id, None)
    if not job:
        raise HTTPException(status_code=404, detail="Job not found.")
    if job.get("zip_path"):
        cleanup_job_dir(Path(job["zip_path"]).parent)
    else:
        cleanup_job_dir(JOBS_DIR / job_id)
    return {"job_id": job_id, "status": "cancelled"}


def _ttl_reaper_loop() -> None:
    """Deletes finished/failed/abandoned job folders older than 45 minutes."""
    ttl_s = 45 * 60
    while True:
        time.sleep(300)
        cutoff = time.time() - ttl_s
        stale_ids: list[str] = []
        with _jobs_lock:
            for jid, info in list(_jobs.items()):
                if info.get("status") in ("done", "failed") and info.get("created_at", 0) < cutoff:
                    stale_ids.append(jid)
                    _jobs.pop(jid, None)
        for jid in stale_ids:
            cleanup_job_dir(JOBS_DIR / jid)
        if JOBS_DIR.exists():
            for child in JOBS_DIR.iterdir():
                if child.is_dir():
                    try:
                        if child.stat().st_mtime < cutoff:
                            cleanup_job_dir(child)
                    except OSError:
                        pass


threading.Thread(target=_ttl_reaper_loop, daemon=True).start()


def _send_ntfy(title: str, message: str, tags: str = "musical_note") -> bool:
    """Sends a free no-card push notification via ntfy.sh when NTFY_TOPIC is configured."""
    if not NTFY_TOPIC:
        return False
    import urllib.request

    topic = NTFY_TOPIC.strip().lstrip("/")
    if not topic:
        return False
    try:
        req = urllib.request.Request(
            url=f"https://ntfy.sh/{topic}",
            data=message.encode("utf-8"),
            method="POST",
            headers={
                "Title": title,
                "Tags": tags,
                "Priority": "default",
                "Content-Type": "text/plain; charset=utf-8",
            },
        )
        with urllib.request.urlopen(req, timeout=10) as resp:
            ok = 200 <= resp.status < 300
        print(f"[NTFY] Push sent to '{topic}' (ok={ok})", flush=True)
        return ok
    except Exception as exc:
        print(f"[NTFY] Push failed: {exc}", flush=True)
        return False


def _has_active_jobs() -> bool:
    with _jobs_lock:
        return any(j.get("status") not in ("done", "failed", "cancelled") for j in _jobs.values())


def _start_idle_shutdown_watcher(proc: subprocess.Popen, stop_reason_flag: list[str]) -> None:
    if IDLE_SHUTDOWN_MINUTES <= 0:
        print("[IDLE] Auto-shutdown disabled (NAQI_IDLE_MINUTES=0).", flush=True)
        return
    timeout_s = IDLE_SHUTDOWN_MINUTES * 60

    def _watch() -> None:
        while proc.poll() is None:
            time.sleep(30)
            with _activity_lock:
                active_req = _active_requests
                idle_for = time.time() - _last_activity_ts
            if active_req > 0 or _has_active_jobs():
                _touch_activity()
                continue
            if idle_for >= timeout_s:
                stop_reason_flag.append(f"idle_{IDLE_SHUTDOWN_MINUTES}m")
                print(
                    f"\n[IDLE] No activity for {IDLE_SHUTDOWN_MINUTES} min — "
                    "stopping tunnel & server cleanly to save Kaggle GPU quota.",
                    flush=True,
                )
                _send_ntfy(
                    "Naqi Server Stopped",
                    f"Stopped automatically after {IDLE_SHUTDOWN_MINUTES} min idle to save your Kaggle GPU quota.",
                    tags="zzz",
                )
                proc.terminate()
                time.sleep(5)
                if proc.poll() is None:
                    proc.kill()
                break

    threading.Thread(target=_watch, daemon=True).start()


def show_pairing_qr(public_url: str, api_token: str) -> None:
    payload = json.dumps({"url": public_url, "token": api_token}, separators=(",", ":"))
    qr = qrcode.QRCode(border=2, box_size=6)
    qr.add_data(payload)
    qr.make(fit=True)
    displayed_img = False
    try:
        from IPython.display import display  # type: ignore

        img = qr.make_image(fill_color="black", back_color="white")
        display(img)
        displayed_img = True
    except Exception:
        pass
    if not displayed_img:
        print("\nScan this QR code in Naqi Studio Settings:")
        qr.print_ascii(invert=True)


def find_free_port(preferred: int = 8000) -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        try:
            s.bind(("127.0.0.1", preferred))
            return preferred
        except OSError:
            s.bind(("127.0.0.1", 0))
            return int(s.getsockname()[1])


PORT = find_free_port(8000)


def run_api():
    uvicorn.run(app, host="127.0.0.1", port=PORT, log_level="warning")


threading.Thread(target=run_api, daemon=True).start()
time.sleep(2)

def _prewarm_default_model() -> None:
    if not cuda_ok:
        return
    try:
        with _sep_lock:
            print("[WARMUP] Pre-loading MDX23C HQ onto GPU so first song is instant...", flush=True)
            get_separator(SUPPORTED_MODELS["mdx23c_instvoc_hq"]["filename"], "balanced", "WAV")
            print("[WARMUP] Ready!", flush=True)
    except Exception as exc:
        print(f"[WARMUP] Skipped: {exc}", flush=True)


print(f"Starting FastAPI on 127.0.0.1:{PORT} and Cloudflare tunnel...", flush=True)
tunnel = subprocess.Popen(
    [str(cloudflared_bin), "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{PORT}"],
    stdout=subprocess.PIPE,
    stderr=subprocess.STDOUT,
    text=True,
    bufsize=1,
)

url_pattern = re.compile(r"https://[a-z0-9-]+\.trycloudflare\.com")
public_url = None
stop_reason: list[str] = []
assert tunnel.stdout is not None
_touch_activity()
_start_idle_shutdown_watcher(tunnel, stop_reason)
try:
    for line in tunnel.stdout:
        m = url_pattern.search(line)
        if m and public_url is None:
            public_url = m.group(0)
            _touch_activity()
            print("\n" + "=" * 64, flush=True)
            print("  NAQI STUDIO — KAGGLE GPU SERVER READY! (Turbo v3 T4x2 + Ensemble + SRT)", flush=True)
            print("=" * 64, flush=True)
            print(f"  Server URL : {public_url}", flush=True)
            print(f"  API Token  : {API_TOKEN}", flush=True)
            print(f"  CUDA GPUs  : {GPU_COUNT} ({cuda_ok})", flush=True)
            print(f"  Auto-Off   : {IDLE_SHUTDOWN_MINUTES} min idle (0 = off)", flush=True)
            print(f"  ntfy Push  : {NTFY_TOPIC or 'disabled (set NTFY_TOPIC)'}", flush=True)
            print(f"  Models     : {', '.join(SUPPORTED_MODELS.keys())}", flush=True)
            print("=" * 64, flush=True)
            show_pairing_qr(public_url, API_TOKEN)
            if NTFY_TOPIC:
                qr_json = json.dumps({"url": public_url, "token": API_TOKEN}, separators=(",", ":"))
                push_body = (
                    f"URL: {public_url}\n"
                    f"Token: {API_TOKEN}\n"
                    f"GPUs: {GPU_COUNT} (CUDA={cuda_ok}) | Auto-off: {IDLE_SHUTDOWN_MINUTES}m idle\n\n"
                    f"{qr_json}"
                )
                threading.Thread(
                    target=_send_ntfy,
                    args=("Naqi GPU Server Ready", push_body, "rocket"),
                    daemon=True,
                ).start()
            print("  Keep this cell running (or use Save & Run All Commit + NTFY_TOPIC).\n", flush=True)
            threading.Thread(target=_prewarm_default_model, daemon=True).start()
        elif public_url is None:
            low = line.lower()
            if any(k in low for k in ("err", "failed", "unable", "timeout", "denied")):
                print(f"[cloudflared] {line.strip()}", flush=True)
    if public_url is None and not stop_reason:
        rc = tunnel.wait(timeout=5)
        print(f"[cloudflared] Tunnel exited early (code={rc}) without returning a URL.", flush=True)
except KeyboardInterrupt:
    print("Stopping tunnel...")
finally:
    tunnel.terminate()
