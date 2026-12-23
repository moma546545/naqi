"""Naqi Studio — Free No-Card GPU Backend for Kaggle Notebooks (1-Cell Copy & Paste).

Runs `MDX23C-InstVoc HQ`, `BS-RoFormer ep_317`, and `Inst_HQ_5` on Kaggle's free
NVIDIA T4 GPU (~30 hours/week, phone-verified account, NO credit card needed)
and exposes a temporary HTTPS URL via Cloudflare Quick Tunnel (`trycloudflare.com`).

How to run on Kaggle:
1. Create a New Notebook on https://www.kaggle.com/code
2. Right sidebar → Settings:
   - Accelerator: GPU T4 x2 (or GPU T4)
   - Internet: ON
3. Paste this entire file into ONE code cell and click Run!
4. Copy the printed `Server URL` and `API Token` into Naqi Studio → Online mode.
"""

import os
import re
import secrets
import shutil
import subprocess
import tempfile
import threading
import time
import zipfile
from pathlib import Path

# ---------------------------------------------------------------------------
# 1) Install dependencies & download cloudflared (first run takes ~1-2 min)
# ---------------------------------------------------------------------------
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

# ---------------------------------------------------------------------------
# 2) Server configuration (exact same contract as Modal backend)
# ---------------------------------------------------------------------------
import uvicorn
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import Response
from audio_separator.separator import Separator

API_TOKEN = os.environ.get("NAQI_API_TOKEN") or secrets.token_urlsafe(24)
MODEL_CACHE_DIR = "/tmp/naqi_models"
Path(MODEL_CACHE_DIR).mkdir(parents=True, exist_ok=True)
MAX_UPLOAD_BYTES = 120 * 1024 * 1024

SUPPORTED_MODELS = {
    "mdx23c_instvoc_hq": {
        "filename": "MDX23C-8KFFT-InstVoc_HQ.ckpt",
        "label": "MDX23C-InstVoc HQ",
    },
    "bs_roformer_317": {
        "filename": "model_bs_roformer_ep_317_sdr_12.9755.ckpt",
        "label": "BS-RoFormer ep_317",
    },
    "inst_hq_5": {
        "filename": "UVR-MDX-NET-Inst_HQ_5.onnx",
        "label": "UVR-MDX-NET-Inst_HQ_5",
    },
}

DEREVERB_MODEL = "dereverb_mel_band_roformer_anvuew_sdr_19.1729.ckpt"
DEREVERB_FALLBACK = "UVR-DeEcho-DeReverb.pth"

_sep_lock = threading.Lock()
_state = {"separator": None, "loaded_model": None}


def get_separator(model_filename: str) -> Separator:
    if _state["separator"] is None:
        _state["separator"] = Separator(
            model_file_dir=MODEL_CACHE_DIR,
            output_format="WAV",
            normalization_threshold=0.94,
        )
    if _state["loaded_model"] != model_filename:
        print(f"Loading model: {model_filename} ...")
        _state["separator"].load_model(model_filename=model_filename)
        _state["loaded_model"] = model_filename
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
                low = p.name.lower()
                if "no_reverb" in low or "noreverb" in low or "dry" in low:
                    return p
            wavs = sorted(sub.glob("*.wav"))
            if wavs:
                return wavs[0]
        except Exception as exc:
            print(f"Dereverb candidate {candidate} skipped: {exc}")
    return vocals_path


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
        "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
    }


@app.post("/separate")
async def separate(
    file: UploadFile = File(...),
    model_id: str = Form("mdx23c_instvoc_hq"),
    dereverb: str = Form("false"),
    authorization: str | None = Header(default=None),
):
    verify_token(authorization)
    spec = SUPPORTED_MODELS.get(model_id)
    if spec is None:
        raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

    apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
    data = await file.read()
    if not data:
        raise HTTPException(status_code=400, detail="Uploaded file is empty.")
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")

    suffix = Path(file.filename or "input.wav").suffix.lower() or ".wav"

    def run_sync() -> bytes:
        with _sep_lock, tempfile.TemporaryDirectory(prefix="naqi_") as tmp_dir:
            tmp = Path(tmp_dir)
            in_path = tmp / f"input{suffix}"
            in_path.write_bytes(data)
            out_dir = tmp / "out"
            out_dir.mkdir()

            sep = get_separator(spec["filename"])
            sep.output_dir = str(out_dir)
            outputs = sep.separate(str(in_path))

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
                wavs = sorted(out_dir.glob("*.wav"))
                if len(wavs) >= 2:
                    vocals_path, inst_path = wavs[0], wavs[1]
                else:
                    raise RuntimeError(f"Expected 2 stems, got: {outputs}")

            if apply_dereverb:
                vocals_path = run_dereverb_pass(vocals_path, out_dir)

            zip_path = tmp / "stems.zip"
            with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
                zf.write(vocals_path, arcname="vocals.wav")
                zf.write(inst_path, arcname="instrumental.wav")
            return zip_path.read_bytes()

    import asyncio
    zip_bytes = await asyncio.to_thread(run_sync)
    return Response(
        content=zip_bytes,
        media_type="application/zip",
        headers={"Content-Disposition": "attachment; filename=stems.zip"},
    )


# ---------------------------------------------------------------------------
# 3) Start FastAPI in background + open Cloudflare HTTPS Quick Tunnel
# ---------------------------------------------------------------------------
def run_api():
    uvicorn.run(app, host="127.0.0.1", port=8000, log_level="warning")


threading.Thread(target=run_api, daemon=True).start()
time.sleep(2)

tunnel = subprocess.Popen(
    [str(cloudflared_bin), "tunnel", "--no-autoupdate", "--url", "http://127.0.0.1:8000"],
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
            print("  NAQI STUDIO — KAGGLE GPU SERVER IS READY!")
            print("=" * 62)
            print(f"  Server URL : {public_url}")
            print(f"  API Token  : {API_TOKEN}")
            print("=" * 62)
            print("  Paste these into Naqi Studio -> Online (GPU) mode.")
            print("  Keep this cell running while using the app.\n")
except KeyboardInterrupt:
    print("Stopping tunnel...")
finally:
    tunnel.terminate()
