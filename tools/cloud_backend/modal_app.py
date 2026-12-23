"""Naqi Studio — Serverless GPU Backend (Modal).

Runs high-fidelity vocal/music separation (MDX23C-InstVoc HQ, BS-RoFormer, Inst_HQ_5)
on a scale-to-zero NVIDIA T4 GPU using Modal's Starter tier ($30/mo free credits).

Security & Privacy:
- Protected by Bearer token from Modal Secret `naqi-studio-secret` (`NAQI_API_TOKEN`).
- No user audio is stored permanently; all files are deleted inside TemporaryDirectory.
- Never hardcode your token inside the Android APK.

Deploy:
    pip install modal
    modal setup
    modal secret create naqi-studio-secret NAQI_API_TOKEN=YOUR_STRONG_SECRET
    modal deploy tools/cloud_backend/modal_app.py
"""

from __future__ import annotations

import os
import secrets
import shutil
import tempfile
import zipfile
from pathlib import Path

import modal

APP_NAME = "naqi-studio-backend"
MODEL_CACHE_DIR = "/models"
MAX_UPLOAD_BYTES = 120 * 1024 * 1024  # 120 MB safety limit

DEREVERB_MODEL = "dereverb_mel_band_roformer_anvuew_sdr_19.1729.ckpt"
DEREVERB_FALLBACK = "UVR-DeEcho-DeReverb.pth"

SUPPORTED_MODELS: dict[str, dict[str, str]] = {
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

image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg")
    .pip_install(
        "fastapi[standard]>=0.115",
        "python-multipart>=0.0.12",
        "audio-separator[gpu]>=0.24",
    )
)

volume = modal.Volume.from_name("naqi-studio-models", create_if_missing=True)
app = modal.App(APP_NAME, image=image)


@app.cls(
    gpu="T4",
    timeout=600,
    scaledown_window=60,
    volumes={MODEL_CACHE_DIR: volume},
    secrets=[modal.Secret.from_name("naqi-studio-secret")],
)
class SeparatorService:
    @modal.enter()
    def setup(self) -> None:
        self.loaded_model: str | None = None
        self.separator = None

    def _get_separator(self, model_filename: str):
        from audio_separator.separator import Separator

        if self.separator is None:
            self.separator = Separator(
                model_file_dir=MODEL_CACHE_DIR,
                output_format="MP3",
                output_bitrate="320k",
                use_autocast=True,
                normalization_threshold=0.94,
                mdxc_params={"segment_size": 256, "override_model_segment_size": False, "batch_size": 2, "overlap": 2, "pitch_shift": 0},
            )
        if self.loaded_model != model_filename:
            self.separator.load_model(model_filename=model_filename)
            self.loaded_model = model_filename
            volume.commit()
        return self.separator

    @modal.method()
    def run_separation(self, audio_bytes: bytes, input_suffix: str, model_id: str, apply_dereverb: bool = False) -> bytes:
        spec = SUPPORTED_MODELS.get(model_id)
        if spec is None:
            raise ValueError(f"Unsupported model_id: {model_id}")

        with tempfile.TemporaryDirectory(prefix="naqi_") as tmp_dir:
            tmp = Path(tmp_dir)
            in_path = tmp / f"input{input_suffix}"
            in_path.write_bytes(audio_bytes)

            out_dir = tmp / "out"
            out_dir.mkdir()

            sep = self._get_separator(spec["filename"])
            sep.output_dir = str(out_dir)
            outputs = sep.separate(str(in_path))

            vocals_path: Path | None = None
            inst_path: Path | None = None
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
                for candidate in (DEREVERB_MODEL, DEREVERB_FALLBACK):
                    try:
                        sub = out_dir / "dereverb"
                        sub.mkdir(exist_ok=True)
                        dsep = self._get_separator(candidate)
                        dsep.output_dir = str(sub)
                        outs = dsep.separate(str(vocals_path))
                        found = None
                        for name in outs:
                            dp = Path(name)
                            if not dp.is_absolute():
                                dp = sub / dp
                            if any(k in dp.name.lower() for k in ("no_reverb", "noreverb", "dry")):
                                found = dp
                                break
                        if found is None:
                            dwavs = sorted(sub.glob("*.wav"))
                            if dwavs:
                                found = dwavs[0]
                        if found is not None:
                            vocals_path = found
                            break
                    except Exception as exc:
                        print(f"Dereverb candidate {candidate} skipped: {exc}")

            zip_path = tmp / "stems.zip"
            with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
                zf.write(vocals_path, arcname=f"vocals{vocals_path.suffix.lower()}")
                zf.write(inst_path, arcname=f"instrumental{inst_path.suffix.lower()}")

            return zip_path.read_bytes()


@app.function(
    timeout=660,
    secrets=[modal.Secret.from_name("naqi-studio-secret")],
)
@modal.asgi_app()
def web_app():
    from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
    from fastapi.responses import Response

    api = FastAPI(title="Naqi Studio Cloud Backend")

    def verify_token(authorization: str | None) -> None:
        expected = os.environ.get("NAQI_API_TOKEN", "").strip()
        if not expected:
            raise HTTPException(status_code=500, detail="Server token is not configured.")
        if not authorization or not authorization.startswith("Bearer "):
            raise HTTPException(status_code=401, detail="Missing Bearer token.")
        provided = authorization[len("Bearer "):].strip()
        if not secrets.compare_digest(provided, expected):
            raise HTTPException(status_code=401, detail="Invalid token.")

    @api.get("/health")
    def health():
        return {
            "status": "ok",
            "models": [
                {"id": k, "label": v["label"]}
                for k, v in SUPPORTED_MODELS.items()
            ],
        }

    @api.post("/separate")
    async def separate(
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

        suffix = Path(file.filename or "input.wav").suffix.lower() or ".wav"
        zip_bytes = SeparatorService().run_separation.remote(data, suffix, model_id, apply_dereverb)
        return Response(
            content=zip_bytes,
            media_type="application/zip",
            headers={"Content-Disposition": "attachment; filename=stems.zip"},
        )

    return api
