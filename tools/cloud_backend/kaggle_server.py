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
"""

import gc
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import threading
import time
import uuid
import zipfile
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

import onnxruntime as ort
import qrcode
import torch
import uvicorn
from audio_separator.separator import Separator
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse

cuda_ok = torch.cuda.is_available()
print(f"CUDA available: {cuda_ok} | Device: {torch.cuda.get_device_name(0) if cuda_ok else 'CPU ONLY!'}")
print(f"ORT providers: {ort.get_available_providers()}")

API_TOKEN = os.environ.get("NAQI_API_TOKEN") or secrets.token_urlsafe(24)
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
    "bs_roformer_317": {
        "filename": "model_bs_roformer_ep_317_sdr_12.9755.ckpt",
        "label": "BS-RoFormer",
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
    "standard": {"model_id": None, "force_dereverb": False, "multi_stem": False},
    "acapella": {"model_id": "bs_roformer_317", "force_dereverb": True, "multi_stem": False},
    "karaoke": {"model_id": "inst_hq_5", "force_dereverb": False, "multi_stem": False},
    "podcast": {"model_id": "mdx23c_instvoc_hq", "force_dereverb": True, "multi_stem": False},
    "stems4": {"model_id": "htdemucs_ft", "force_dereverb": False, "multi_stem": True},
    "stems6": {"model_id": "htdemucs_6s", "force_dereverb": False, "multi_stem": True},
}

QUALITY_PARAMS = {
    "fast": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 2, "overlap": 1, "pitch_shift": 0},
    "balanced": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 2, "overlap": 2, "pitch_shift": 0},
    "quality": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 1, "overlap": 4, "pitch_shift": 0},
    "low_vram": {"segment_size": 128, "override_model_segment_size": True, "batch_size": 1, "overlap": 1, "pitch_shift": 0},
}

DEREVERB_MODEL = "dereverb_mel_band_roformer_anvuew_sdr_19.1729.ckpt"
DEREVERB_FALLBACK = "UVR-DeEcho-DeReverb.pth"

_sep_lock = threading.Lock()
_state = {"separator": None, "loaded_model": None, "quality_key": None}
_jobs_lock = threading.Lock()
_jobs: dict[str, dict] = {}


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


def _sep_format_for_target(target_fmt: str) -> str:
    return "MP3" if target_fmt == "mp3" else "FLAC"


def transcode_stem_if_needed(src: Path, target_fmt: str, quality_key: str, out_dir: Path, stem_key: str) -> Path:
    fmt = target_fmt.lower()
    if fmt in ("mp3", "flac") and src.suffix.lower() == f".{fmt}":
        return src
    dst = out_dir / f"{stem_key}_final.{fmt}"
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-i", str(src)]
    if fmt == "flac":
        cmd.extend(["-c:a", "flac", "-compression_level", "5"])
    elif fmt == "wav":
        cmd.extend(["-c:a", "pcm_s24le"])
    elif fmt == "m4a":
        cmd.extend(["-c:a", "aac", "-b:a", _bitrate_for_quality(quality_key)])
    elif fmt == "ogg":
        cmd.extend(["-c:a", "libopus", "-b:a", _opus_bitrate_for_quality(quality_key)])
    else:
        cmd.extend(["-c:a", "libmp3lame", "-b:a", _bitrate_for_quality(quality_key)])
    cmd.append(str(dst))
    subprocess.run(cmd, check=True)
    return dst if dst.exists() else src


def get_separator(model_filename: str, quality_key: str = "balanced", sep_format: str = "MP3") -> Separator:
    params = QUALITY_PARAMS.get(quality_key, QUALITY_PARAMS["balanced"])
    bitrate = _bitrate_for_quality(quality_key)
    cache_key = f"{quality_key}:{sep_format}"
    if _state["separator"] is None or _state["quality_key"] != cache_key:
        _state["separator"] = None
        _state["loaded_model"] = None
        release_cuda_cache()
        _state["separator"] = Separator(
            model_file_dir=MODEL_CACHE_DIR,
            output_format=sep_format,
            output_bitrate=bitrate,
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
        print(f"[MODEL] Loading {model_filename} (profile={cache_key}) ...")
        _state["separator"].load_model(model_filename=model_filename)
        _state["loaded_model"] = model_filename
        print(f"[MODEL] Loaded in {time.time() - t0:.1f}s")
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


def separate_with_oom_fallback(
    model_filename: str,
    input_path: Path,
    out_dir: Path,
    quality_key: str,
    job_id: str,
    sep_format: str = "MP3",
) -> tuple[list[Path], str]:
    try:
        sep = get_separator(model_filename, quality_key, sep_format)
        apply_output_dir(sep, out_dir)
        outs = sep.separate(str(input_path))
        return [resolve_output_file(name, out_dir) for name in outs], quality_key
    except RuntimeError as exc:
        if not is_oom_error(exc) or quality_key == "low_vram":
            raise
        print(f"[JOB {job_id}] CUDA OOM on profile={quality_key}; retrying automatically with batch_size=1 (low_vram)...")
        set_job(job_id, status="retrying_low_vram")
        _state["separator"] = None
        _state["loaded_model"] = None
        release_cuda_cache()
        sep = get_separator(model_filename, "low_vram", sep_format)
        apply_output_dir(sep, out_dir)
        outs = sep.separate(str(input_path))
        return [resolve_output_file(name, out_dir) for name in outs], "low_vram"


def run_dereverb_pass(vocals_path: Path, out_dir: Path, quality_key: str, job_id: str, cleanup_list: list[Path], sep_format: str = "MP3") -> Path:
    for candidate in (DEREVERB_MODEL, DEREVERB_FALLBACK):
        try:
            sub = out_dir / "dereverb"
            sub.mkdir(exist_ok=True)
            resolved, _ = separate_with_oom_fallback(candidate, vocals_path, sub, quality_key, job_id, sep_format)
            cleanup_list.extend(resolved)
            for p in resolved:
                if p.exists() and any(k in p.name.lower() for k in ("no_reverb", "noreverb", "dry")):
                    return p
            existing = [p for p in resolved if p.exists()]
            if existing:
                return existing[0]
        except Exception as exc:
            print(f"[DEREVERB] {candidate} skipped: {exc}")
    return vocals_path


def mix_instrumental_with_ffmpeg(non_vocal_paths: list[Path], out_path: Path, bitrate: str = "192k") -> Path | None:
    existing = [p for p in non_vocal_paths if p.exists()]
    if not existing:
        return None
    if len(existing) == 1:
        shutil.copy2(existing[0], out_path)
        return out_path
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error"]
    for p in existing:
        cmd.extend(["-i", str(p)])
    inputs_label = "".join(f"[{i}:a]" for i in range(len(existing)))
    filter_expr = f"{inputs_label}amix=inputs={len(existing)}:duration=longest:normalize=0,alimiter=limit=0.95"
    if out_path.suffix.lower() == ".flac":
        cmd.extend(["-filter_complex", filter_expr, "-c:a", "flac", "-compression_level", "5", str(out_path)])
    else:
        cmd.extend(["-filter_complex", filter_expr, "-c:a", "libmp3lame", "-b:a", bitrate, str(out_path)])
    subprocess.run(cmd, check=True)
    return out_path if out_path.exists() else None


def classify_stem_name(filename: str) -> str | None:
    low = filename.lower()
    if "no_vocal" in low or "instrument" in low:
        return "instrumental"
    if "vocal" in low:
        return "vocals"
    if "drum" in low:
        return "drums"
    if "bass" in low:
        return "bass"
    if "guitar" in low:
        return "guitar"
    if "piano" in low:
        return "piano"
    if "other" in low:
        return "other"
    return None


def process_job_worker(
    job_id: str,
    in_path: Path,
    model_id: str,
    preset_id: str,
    quality_key: str,
    apply_dereverb: bool,
    output_format: str = "mp3",
) -> None:
    job_dir = in_path.parent
    out_dir = job_dir / "out"
    out_dir.mkdir(exist_ok=True)
    preset = PRESET_CONFIGS.get(preset_id, PRESET_CONFIGS["standard"])
    effective_model_id = preset["model_id"] or model_id
    effective_dereverb = bool(apply_dereverb or preset["force_dereverb"])
    is_multi_stem = bool(preset["multi_stem"])
    spec = SUPPORTED_MODELS[effective_model_id]
    sep_fmt = _sep_format_for_target(output_format)
    all_resolved: list[Path] = []

    try:
        with _sep_lock:
            set_job(job_id, status="loading_model")
            t_sep = time.time()
            set_job(job_id, status="separating")
            resolved_outputs, used_profile = separate_with_oom_fallback(
                spec["filename"], in_path, out_dir, quality_key, job_id, sep_fmt
            )
            all_resolved.extend(resolved_outputs)
            print(
                f"[JOB {job_id}] Separation took {time.time() - t_sep:.1f}s "
                f"| model={effective_model_id} | profile={used_profile} | fmt={output_format} | outputs={[str(p) for p in resolved_outputs]}"
            )

            stems_map: dict[str, Path] = {}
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
                    mix_ext = "mp3" if sep_fmt == "MP3" else "flac"
                    inst_mix = mix_instrumental_with_ffmpeg(non_vocals, out_dir / f"instrumental_mix.{mix_ext}", _bitrate_for_quality(used_profile))
                    if inst_mix is not None:
                        stems_map["instrumental"] = inst_mix
            else:
                if "vocals" not in stems_map or "instrumental" not in stems_map:
                    existing = [p for p in resolved_outputs if p.exists()]
                    if len(existing) >= 2:
                        stems_map["vocals"] = existing[0]
                        stems_map["instrumental"] = existing[1]
                    else:
                        raise RuntimeError(f"Expected 2 stems, got: {[str(p) for p in resolved_outputs]}")

            if effective_dereverb and "vocals" in stems_map:
                set_job(job_id, status="dereverb")
                t_dr = time.time()
                stems_map["vocals"] = run_dereverb_pass(
                    stems_map["vocals"], out_dir, used_profile, job_id, all_resolved, sep_fmt
                )
                print(f"[JOB {job_id}] De-reverb took {time.time() - t_dr:.1f}s")

        set_job(job_id, status="packing")
        final_stems: dict[str, Path] = {}
        for key, path in stems_map.items():
            if path.exists():
                final_stems[key] = transcode_stem_if_needed(path, output_format, quality_key, out_dir, key)
        zip_path = job_dir / "stems.zip"
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
            for key, path in final_stems.items():
                if path.exists():
                    zf.write(path, arcname=f"{key}{path.suffix.lower()}")

        # Remove any stem files written to cwd so /kaggle/working stays spotless.
        for p in set(all_resolved):
            if p.parent == Path.cwd() and p.exists():
                p.unlink(missing_ok=True)

        size_mb = zip_path.stat().st_size / 1048576
        print(f"[JOB {job_id}] READY ({size_mb:.2f} MB) | stems={list(stems_map.keys())}")
        set_job(job_id, status="done", zip_path=str(zip_path), size_mb=round(size_mb, 2), stems=list(stems_map.keys()))
        in_path.unlink(missing_ok=True)
    except Exception as exc:
        print(f"[JOB {job_id}] FAILED: {exc}")
        set_job(job_id, status="failed", error=str(exc))
        cleanup_job_dir(job_dir)


app = FastAPI(title="Naqi Studio Kaggle GPU Backend")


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
        "cuda": cuda_ok,
        "async_jobs": True,
        "presets": list(PRESET_CONFIGS.keys()),
        "qualities": ["fast", "balanced", "quality"],
        "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
    }


@app.post("/jobs", status_code=202)
async def create_job(
    file: UploadFile = File(...),
    model_id: str = Form("mdx23c_instvoc_hq"),
    dereverb: str = Form("false"),
    preset: str = Form("standard"),
    quality: str = Form("balanced"),
    output_format: str = Form("mp3"),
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
    if preset_id == "standard" and model_id not in SUPPORTED_MODELS:
        raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

    apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
    data = await file.read()
    if not data:
        raise HTTPException(status_code=400, detail="Uploaded file is empty.")
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")

    job_id = uuid.uuid4().hex[:12]
    job_dir = JOBS_DIR / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    suffix = Path(file.filename or "input.mp3").suffix.lower() or ".mp3"
    in_path = job_dir / f"input{suffix}"
    in_path.write_bytes(data)

    print(
        f"[JOB {job_id}] Queued ({len(data) / 1048576:.2f} MB) "
        f"| preset={preset_id} | model={model_id} | quality={quality_key} | fmt={out_fmt} | dereverb={apply_dereverb}"
    )
    with _jobs_lock:
        _jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "created_at": time.time(),
            "error": None,
            "size_mb": None,
            "zip_path": None,
            "stems": [],
        }

    threading.Thread(
        target=process_job_worker,
        args=(job_id, in_path, model_id, preset_id, quality_key, apply_dereverb, out_fmt),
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
            "elapsed_s": round(time.time() - job["created_at"], 1),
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
assert tunnel.stdout is not None
try:
    for line in tunnel.stdout:
        m = url_pattern.search(line)
        if m and public_url is None:
            public_url = m.group(0)
            print("\n" + "=" * 64, flush=True)
            print("  NAQI STUDIO — KAGGLE GPU SERVER READY! (v1.1 Presets + QR)", flush=True)
            print("=" * 64, flush=True)
            print(f"  Server URL : {public_url}", flush=True)
            print(f"  API Token  : {API_TOKEN}", flush=True)
            print(f"  CUDA GPU   : {cuda_ok}", flush=True)
            print(f"  Presets    : {', '.join(PRESET_CONFIGS.keys())}", flush=True)
            print("=" * 64, flush=True)
            show_pairing_qr(public_url, API_TOKEN)
            print("  Keep this cell running while using the app.\n", flush=True)
        elif public_url is None:
            low = line.lower()
            if any(k in low for k in ("err", "failed", "unable", "timeout", "denied")):
                print(f"[cloudflared] {line.strip()}", flush=True)
    if public_url is None:
        rc = tunnel.wait(timeout=5)
        print(f"[cloudflared] Tunnel exited early (code={rc}) without returning a URL.", flush=True)
except KeyboardInterrupt:
    print("Stopping tunnel...")
finally:
    tunnel.terminate()
