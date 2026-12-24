"""Naqi Studio — Serverless GPU Backend (Modal).

Runs high-fidelity vocal/music separation (MDX23C-InstVoc HQ, BS-RoFormer, Inst_HQ_5,
HTDemucs 4/6 Stems) on a scale-to-zero NVIDIA T4 GPU using Modal.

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

import gc
import os
import secrets
import shutil
import subprocess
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
    "mdx23c_instvoc_hq": {"filename": "MDX23C-8KFFT-InstVoc_HQ.ckpt", "label": "MDX23C HQ"},
    "bs_roformer_317": {"filename": "model_bs_roformer_ep_317_sdr_12.9755.ckpt", "label": "BS-RoFormer"},
    "inst_hq_5": {"filename": "UVR-MDX-NET-Inst_HQ_5.onnx", "label": "Inst_HQ_5"},
    "htdemucs_ft": {"filename": "htdemucs_ft.yaml", "label": "HTDemucs 4-Stem"},
    "htdemucs_6s": {"filename": "htdemucs_6s.yaml", "label": "HTDemucs 6-Stem"},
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


def _classify_stem_name(filename: str) -> str | None:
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
        self.quality_key: str | None = None
        self.separator = None

    def _release_cuda(self) -> None:
        import torch

        gc.collect()
        if torch.cuda.is_available():
            try:
                torch.cuda.empty_cache()
            except Exception:
                pass

    def _get_separator(self, model_filename: str, quality_key: str = "balanced"):
        from audio_separator.separator import Separator

        params = QUALITY_PARAMS.get(quality_key, QUALITY_PARAMS["balanced"])
        bitrate = {"fast": "128k", "balanced": "192k", "quality": "320k"}.get(quality_key, "192k")
        if self.separator is None or self.quality_key != quality_key:
            self.separator = None
            self.loaded_model = None
            self._release_cuda()
            self.separator = Separator(
                model_file_dir=MODEL_CACHE_DIR,
                output_format="MP3",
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
            self.quality_key = quality_key
        if self.loaded_model != model_filename:
            self.separator.load_model(model_filename=model_filename)
            self.loaded_model = model_filename
            volume.commit()
        return self.separator

    def _separate_with_oom_fallback(self, model_filename: str, input_path: Path, out_dir: Path, quality_key: str):
        def _resolve(raw_name: str, base_dir: Path) -> Path:
            p = Path(raw_name)
            if p.is_absolute() and p.exists():
                return p
            for b in (base_dir, Path.cwd()):
                for c in (b / p.name, b / p):
                    if c.exists():
                        return c
            return base_dir / p.name

        try:
            sep = self._get_separator(model_filename, quality_key)
            sep.output_dir = str(out_dir)
            if getattr(sep, "model_instance", None) is not None:
                sep.model_instance.output_dir = str(out_dir)
            outs = sep.separate(str(input_path))
            return [_resolve(n, out_dir) for n in outs], quality_key
        except RuntimeError as exc:
            low = str(exc).lower()
            if quality_key == "low_vram" or not any(t in low for t in ("out of memory", "cudnn_status_alloc_failed")):
                raise
            self.separator = None
            self.loaded_model = None
            self._release_cuda()
            sep = self._get_separator(model_filename, "low_vram")
            sep.output_dir = str(out_dir)
            if getattr(sep, "model_instance", None) is not None:
                sep.model_instance.output_dir = str(out_dir)
            outs = sep.separate(str(input_path))
            return [_resolve(n, out_dir) for n in outs], "low_vram"

    @modal.method()
    def run_separation(
        self,
        audio_bytes: bytes,
        input_suffix: str,
        model_id: str,
        apply_dereverb: bool = False,
        preset_id: str = "standard",
        quality_key: str = "balanced",
    ) -> bytes:
        preset = PRESET_CONFIGS.get(preset_id, PRESET_CONFIGS["standard"])
        eff_model_id = preset["model_id"] or model_id
        eff_dereverb = bool(apply_dereverb or preset["force_dereverb"])
        is_multi = bool(preset["multi_stem"])
        spec = SUPPORTED_MODELS.get(eff_model_id)
        if spec is None:
            raise ValueError(f"Unsupported model_id: {eff_model_id}")

        with tempfile.TemporaryDirectory(prefix="naqi_") as tmp_dir:
            tmp = Path(tmp_dir)
            in_path = tmp / f"input{input_suffix}"
            in_path.write_bytes(audio_bytes)

            out_dir = tmp / "out"
            out_dir.mkdir()

            resolved, used_profile = self._separate_with_oom_fallback(spec["filename"], in_path, out_dir, quality_key)
            stems_map: dict[str, Path] = {}
            for p in resolved:
                if not p.exists():
                    continue
                key = _classify_stem_name(p.name)
                if key and key not in stems_map:
                    stems_map[key] = p

            if is_multi:
                if "vocals" not in stems_map or len(stems_map) < 3:
                    raise RuntimeError(f"Expected multi-stems, got: {[str(p) for p in resolved]}")
                non_vocals = [p for k, p in stems_map.items() if k not in ("vocals", "instrumental") and p.exists()]
                if "instrumental" not in stems_map and non_vocals:
                    mix_out = out_dir / "instrumental_mix.mp3"
                    if len(non_vocals) == 1:
                        shutil.copy2(non_vocals[0], mix_out)
                    else:
                        cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error"]
                        for p in non_vocals:
                            cmd.extend(["-i", str(p)])
                        labels = "".join(f"[{i}:a]" for i in range(len(non_vocals)))
                        cmd.extend([
                            "-filter_complex",
                            f"{labels}amix=inputs={len(non_vocals)}:duration=longest:normalize=0,alimiter=limit=0.95",
                            "-c:a", "libmp3lame", "-b:a", {"fast": "128k", "balanced": "192k", "quality": "320k"}.get(used_profile, "192k"), str(mix_out),
                        ])
                        subprocess.run(cmd, check=True)
                    if mix_out.exists():
                        stems_map["instrumental"] = mix_out
            else:
                if "vocals" not in stems_map or "instrumental" not in stems_map:
                    candidates = [p for p in resolved if p.exists()]
                    if len(candidates) >= 2:
                        stems_map["vocals"], stems_map["instrumental"] = candidates[0], candidates[1]
                    else:
                        raise RuntimeError(f"Expected 2 stems, got: {[str(p) for p in resolved]}")

            if eff_dereverb and "vocals" in stems_map:
                for candidate in (DEREVERB_MODEL, DEREVERB_FALLBACK):
                    try:
                        sub = out_dir / "dereverb"
                        sub.mkdir(exist_ok=True)
                        d_res, _ = self._separate_with_oom_fallback(candidate, stems_map["vocals"], sub, used_profile)
                        found = next((p for p in d_res if p.exists() and any(k in p.name.lower() for k in ("no_reverb", "noreverb", "dry"))), None)
                        if found is None:
                            found = next((p for p in d_res if p.exists()), None)
                        if found is not None:
                            stems_map["vocals"] = found
                            break
                    except Exception as exc:
                        print(f"Dereverb candidate {candidate} skipped: {exc}")

            zip_path = tmp / "stems.zip"
            with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
                for key, path in stems_map.items():
                    if path.exists():
                        zf.write(path, arcname=f"{key}{path.suffix.lower()}")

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
            "presets": list(PRESET_CONFIGS.keys()),
            "qualities": ["fast", "balanced", "quality"],
            "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
        }

    @api.post("/separate")
    async def separate(
        file: UploadFile = File(...),
        model_id: str = Form("mdx23c_instvoc_hq"),
        dereverb: str = Form("false"),
        preset: str = Form("standard"),
        quality: str = Form("balanced"),
        authorization: str | None = Header(default=None),
    ):
        verify_token(authorization)
        preset_id = preset.strip().lower() if preset.strip().lower() in PRESET_CONFIGS else "standard"
        quality_key = quality.strip().lower() if quality.strip().lower() in ("fast", "balanced", "quality") else "balanced"
        if preset_id == "standard" and model_id not in SUPPORTED_MODELS:
            raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

        apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
        data = await file.read()
        if not data:
            raise HTTPException(status_code=400, detail="Uploaded file is empty.")
        if len(data) > MAX_UPLOAD_BYTES:
            raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")

        suffix = Path(file.filename or "input.wav").suffix.lower() or ".wav"
        zip_bytes = SeparatorService().run_separation.remote(data, suffix, model_id, apply_dereverb, preset_id, quality_key)
        return Response(
            content=zip_bytes,
            media_type="application/zip",
            headers={"Content-Disposition": "attachment; filename=stems.zip"},
        )

    return api
