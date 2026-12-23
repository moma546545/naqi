"""Naqi Studio — Free No-Card GPU Backend for Kaggle Notebooks (1-Cell Copy & Paste).

Async Job Queue architecture prevents Cloudflare HTTP 524 (100s timeout):
  POST /jobs             -> uploads file, returns {"job_id": "..."} immediately
  GET  /jobs/{id}        -> live status ("loading_model" | "separating" | "dereverb" | "done" | "failed")
  GET  /jobs/{id}/result -> downloads compact MP3 320k stems.zip, then deletes temp files

How to run on Kaggle:
1. Create a New Notebook on https://www.kaggle.com/code
2. Session options: Accelerator = GPU T4 x2 (or GPU T4), Internet = ON
3. Paste this entire file into ONE cell and click Run!
4. Copy `Server URL` and `API Token` into Naqi Studio Settings (⚙️).
"""

import os
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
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
}

DEREVERB_MODEL = "dereverb_mel_band_roformer_anvuew_sdr_19.1729.ckpt"
DEREVERB_FALLBACK = "UVR-DeEcho-DeReverb.pth"

_sep_lock = threading.Lock()
_state = {"separator": None, "loaded_model": None}
_jobs_lock = threading.Lock()
_jobs: dict[str, dict] = {}


def set_job(job_id: str, **updates) -> None:
    with _jobs_lock:
        if job_id in _jobs:
            _jobs[job_id].update(updates)


def cleanup_job_dir(job_dir: Path) -> None:
    shutil.rmtree(job_dir, ignore_errors=True)


def get_separator(model_filename: str) -> Separator:
    if _state["separator"] is None:
        _state["separator"] = Separator(
            model_file_dir=MODEL_CACHE_DIR,
            output_format="MP3",
            output_bitrate="320k",
            use_autocast=True,
            normalization_threshold=0.94,
            mdxc_params={"segment_size": 256, "override_model_segment_size": False, "batch_size": 2, "overlap": 2, "pitch_shift": 0},
        )
    if _state["loaded_model"] != model_filename:
        t0 = time.time()
        print(f"[MODEL] Loading {model_filename} ...")
        _state["separator"].load_model(model_filename=model_filename)
        _state["loaded_model"] = model_filename
        print(f"[MODEL] Loaded in {time.time() - t0:.1f}s")
    return _state["separator"]


def run_dereverb_pass(vocals_path: Path, out_dir: Path) -> Path:
    for candidate in (DEREVERB_MODEL, DEREVERB_FALLBACK):
        try:
            sub = out_dir / "dereverb"
            sub.mkdir(exist_ok=True)
            sep = get_separator(candidate)
            sep.output_dir = str(sub)
            outs = sep.separate(str(vocals_path))
            for name in outs:
                p = Path(name)
                if not p.is_absolute():
                    p = sub / p
                if any(k in p.name.lower() for k in ("no_reverb", "noreverb", "dry")):
                    return p
            found = sorted(sub.glob("*.mp3")) or sorted(sub.glob("*.wav"))
            if found:
                return found[0]
        except Exception as exc:
            print(f"[DEREVERB] {candidate} skipped: {exc}")
    return vocals_path


def process_job_worker(job_id: str, in_path: Path, model_id: str, apply_dereverb: bool) -> None:
    job_dir = in_path.parent
    out_dir = job_dir / "out"
    out_dir.mkdir(exist_ok=True)
    spec = SUPPORTED_MODELS[model_id]
    try:
        with _sep_lock:
            set_job(job_id, status="loading_model")
            sep = get_separator(spec["filename"])

            set_job(job_id, status="separating")
            t_sep = time.time()
            sep.output_dir = str(out_dir)
            outputs = sep.separate(str(in_path))
            print(f"[JOB {job_id}] Separation took {time.time() - t_sep:.1f}s | outputs={outputs}")

            vocals_path = None
            inst_path = None
            for raw_name in outputs:
                p = Path(raw_name)
                if not p.is_absolute():
                    p = out_dir / p
                low = p.name.lower()
                if "vocal" in low:
                    vocals_path = p
                elif "instrument" in low or "no_vocal" in low or "other" in low:
                    inst_path = p

            if vocals_path is None or inst_path is None:
                candidates = sorted(out_dir.glob("*.mp3")) or sorted(out_dir.glob("*.wav"))
                if len(candidates) >= 2:
                    vocals_path, inst_path = candidates[0], candidates[1]
                else:
                    raise RuntimeError(f"Expected 2 stems, got: {outputs}")

            if apply_dereverb:
                set_job(job_id, status="dereverb")
                t_dr = time.time()
                vocals_path = run_dereverb_pass(vocals_path, out_dir)
                print(f"[JOB {job_id}] De-reverb took {time.time() - t_dr:.1f}s")

        set_job(job_id, status="packing")
        zip_path = job_dir / "stems.zip"
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
            zf.write(vocals_path, arcname=f"vocals{vocals_path.suffix.lower()}")
            zf.write(inst_path, arcname=f"instrumental{inst_path.suffix.lower()}")

        size_mb = zip_path.stat().st_size / 1048576
        print(f"[JOB {job_id}] READY ({size_mb:.2f} MB)")
        set_job(job_id, status="done", zip_path=str(zip_path), size_mb=round(size_mb, 2))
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
        "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
    }


@app.post("/jobs", status_code=202)
async def create_job(
    file: UploadFile = File(...),
    model_id: str = Form("mdx23c_instvoc_hq"),
    dereverb: str = Form("false"),
    authorization: str | None = Header(default=None),
):
    verify_token(authorization)
    if model_id not in SUPPORTED_MODELS:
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

    print(f"[JOB {job_id}] Queued ({len(data) / 1048576:.2f} MB) | model={model_id} | dereverb={apply_dereverb}")
    with _jobs_lock:
        _jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "created_at": time.time(),
            "error": None,
            "size_mb": None,
            "zip_path": None,
        }

    threading.Thread(
        target=process_job_worker,
        args=(job_id, in_path, model_id, apply_dereverb),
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
        time.sleep(120)
        with _jobs_lock:
            _jobs.pop(job_id, None)
        cleanup_job_dir(zip_path.parent)

    threading.Thread(target=cleanup_later, daemon=True).start()
    return FileResponse(str(zip_path), media_type="application/zip", filename="stems.zip")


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
            print("\n" + "=" * 62)
            print("  NAQI STUDIO — KAGGLE GPU SERVER IS READY! (No-524 Async)")
            print("=" * 62)
            print(f"  Server URL : {public_url}")
            print(f"  API Token  : {API_TOKEN}")
            print(f"  CUDA GPU   : {cuda_ok}")
            print("=" * 62)
            print("  Keep this cell running while using the app.\n")
except KeyboardInterrupt:
    print("Stopping tunnel...")
finally:
    tunnel.terminate()
