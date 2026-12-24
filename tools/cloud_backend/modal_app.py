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
    "mel_band_roformer": {"filename": "vocals_mel_band_roformer.ckpt", "label": "Mel-RoFormer"},
    "bs_roformer_317": {"filename": "model_bs_roformer_ep_317_sdr_12.9755.ckpt", "label": "BS-RoFormer"},
    "karaoke_becruily": {"filename": "mel_band_roformer_karaoke_becruily.ckpt", "label": "Karaoke Pro"},
    "inst_hq_5": {"filename": "UVR-MDX-NET-Inst_HQ_5.onnx", "label": "Inst_HQ_5"},
    "htdemucs_ft": {"filename": "htdemucs_ft.yaml", "label": "HTDemucs 4-Stem"},
    "htdemucs_6s": {"filename": "htdemucs_6s.yaml", "label": "HTDemucs 6-Stem"},
}

PRESET_CONFIGS = {
    "standard": {"model_id": None, "force_dereverb": False, "multi_stem": False},
    "acapella": {"model_id": "mel_band_roformer", "force_dereverb": True, "multi_stem": False},
    "karaoke": {"model_id": "karaoke_becruily", "force_dereverb": False, "multi_stem": False},
    "podcast": {"model_id": "mdx23c_instvoc_hq", "force_dereverb": True, "multi_stem": False},
    "stems4": {"model_id": "htdemucs_ft", "force_dereverb": False, "multi_stem": True},
    "stems6": {"model_id": "htdemucs_6s", "force_dereverb": False, "multi_stem": True},
}

QUALITY_PARAMS = {
    "fast": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 1, "pitch_shift": 0},
    "balanced": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 2, "pitch_shift": 0},
    "quality": {"segment_size": 256, "override_model_segment_size": False, "batch_size": 4, "overlap": 3, "pitch_shift": 0},
    "low_vram": {"segment_size": 128, "override_model_segment_size": True, "batch_size": 1, "overlap": 1, "pitch_shift": 0},
}

image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg")
    .pip_install(
        "fastapi[standard]>=0.115",
        "python-multipart>=0.0.12",
        "audio-separator[gpu]>=0.24",
        "soundfile>=0.12",
    )
)

volume = modal.Volume.from_name("naqi-studio-models", create_if_missing=True)
app = modal.App(APP_NAME, image=image)


_SAFE_WAV_SUBTYPES = frozenset({"PCM_16", "PCM_24", "PCM_32", "FLOAT", "DOUBLE"})
_LOSSY_EXTS = frozenset({".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wma"})


def _ensure_pcm_wav_input(in_path: Path, tmp_dir: Path) -> Path:
    """Normalizes non-PCM inputs (MP3/M4A/OGG/FLAC) to WAV before separation.

    audio-separator >=0.49 with use_soundfile=True + output_format="WAV" reuses the
    input file's soundfile subtype (e.g. MPEG_LAYER_III) when writing output WAVs.
    """
    try:
        import soundfile as sf

        info = sf.info(str(in_path))
        if info.format == "WAV" and info.subtype in _SAFE_WAV_SUBTYPES:
            return in_path
    except Exception:
        pass
    codec = "pcm_s16le" if in_path.suffix.lower() in _LOSSY_EXTS else "pcm_s24le"
    wav_path = tmp_dir / "input_pcm.wav"
    subprocess.run(
        [
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-threads", "0", "-i", str(in_path),
            "-c:a", codec, str(wav_path),
        ],
        check=True,
    )
    return wav_path


def _normalize_two_stem_map(stems_map: dict[str, Path], candidate_paths: list[Path]) -> dict[str, Path]:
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


def _classify_stem_name(filename: str) -> str | None:
    """Extracts the stem label from audio-separator's `_(Stem)_Model.wav` pattern first
    so model names like `vocals_mel_band_roformer` never misclassify `_(other)_` as vocals.
    """
    import re

    low = filename.lower()
    for tok in reversed(re.findall(r"\(([^)]+)\)", low)):
        matched = _match_stem_token(tok.strip())
        if matched:
            return matched
    return _match_stem_token(low)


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
        output_format: str = "mp3",
        keep_stems: str = "both",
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
            sep_input = _ensure_pcm_wav_input(in_path, tmp)

            out_dir = tmp / "out"
            out_dir.mkdir()

            resolved, used_profile = self._separate_with_oom_fallback(spec["filename"], sep_input, out_dir, quality_key)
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
                    mix_out = out_dir / "instrumental_mix.wav"
                    if len(non_vocals) == 1:
                        shutil.copy2(non_vocals[0], mix_out)
                    else:
                        cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-threads", "0"]
                        for p in non_vocals:
                            cmd.extend(["-i", str(p)])
                        labels = "".join(f"[{i}:a]" for i in range(len(non_vocals)))
                        cmd.extend([
                            "-filter_complex",
                            f"{labels}amix=inputs={len(non_vocals)}:duration=longest:normalize=0,alimiter=limit=0.95",
                            "-c:a", "pcm_s24le", str(mix_out),
                        ])
                        subprocess.run(cmd, check=True)
                    if mix_out.exists():
                        stems_map["instrumental"] = mix_out
            else:
                _normalize_two_stem_map(stems_map, resolved)
                if "vocals" not in stems_map or "instrumental" not in stems_map:
                    raise RuntimeError(f"Expected 2 stems, got: {[str(p) for p in resolved]}")

            if eff_dereverb and "vocals" in stems_map and keep_stems != "instrumental":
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

            if not is_multi and keep_stems == "vocals" and "vocals" in stems_map:
                stems_map = {"vocals": stems_map["vocals"]}
            elif not is_multi and keep_stems == "instrumental" and "instrumental" in stems_map:
                stems_map = {"instrumental": stems_map["instrumental"]}

            bitrate = {"fast": "128k", "balanced": "192k", "quality": "320k"}.get(used_profile, "192k")
            opus_br = {"fast": "96k", "balanced": "128k", "quality": "192k"}.get(used_profile, "128k")
            fmt = output_format.lower() if output_format.lower() in ("mp3", "flac", "m4a", "ogg", "wav") else "mp3"
            zip_path = tmp / "stems.zip"
            with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_STORED) as zf:
                for key, path in stems_map.items():
                    if not path.exists():
                        continue
                    if fmt == "wav" and path.suffix.lower() == ".wav":
                        out_p = path
                    else:
                        out_p = out_dir / f"{key}_final.{fmt}"
                        cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-threads", "0", "-i", str(path)]
                        if fmt == "flac":
                            cmd.extend(["-c:a", "flac", "-compression_level", "3"])
                        elif fmt == "wav":
                            cmd.extend(["-c:a", "pcm_s24le"])
                        elif fmt == "m4a":
                            cmd.extend(["-c:a", "aac", "-b:a", bitrate, "-movflags", "+faststart"])
                        elif fmt == "ogg":
                            cmd.extend(["-c:a", "libopus", "-b:a", opus_br])
                        else:
                            cmd.extend(["-c:a", "libmp3lame", "-b:a", bitrate])
                        cmd.append(str(out_p))
                        subprocess.run(cmd, check=True)
                    zf.write(out_p, arcname=f"{key}{out_p.suffix.lower()}")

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
            "backend": "modal-t4",
            "speed_mode": "turbo_v3_modal",
            "gpus": 1,
            "cuda": True,
            "async_jobs": True,
            "features": ["karaoke_pro", "output_formats"],
            "presets": list(PRESET_CONFIGS.keys()),
            "qualities": ["fast", "balanced", "quality"],
            "models": [{"id": k, "label": v["label"]} for k, v in SUPPORTED_MODELS.items()],
        }

    @api.post("/jobs", status_code=202)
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
        """Async job route matching `kaggle_server.py` (uses Modal FunctionCall)."""
        verify_token(authorization)
        preset_id = preset.strip().lower() if preset.strip().lower() in PRESET_CONFIGS else "standard"
        quality_key = quality.strip().lower() if quality.strip().lower() in ("fast", "balanced", "quality") else "balanced"
        out_fmt = output_format.strip().lower() if output_format.strip().lower() in ("mp3", "flac", "m4a", "ogg", "wav") else "mp3"
        keep_key = keep_stems.strip().lower() if keep_stems.strip().lower() in ("both", "vocals", "instrumental") else "both"
        if preset_id == "standard" and model_id not in SUPPORTED_MODELS:
            raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

        apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
        chunks: list[bytes] = []
        total = 0
        while True:
            chunk = await file.read(1024 * 1024)
            if not chunk:
                break
            total += len(chunk)
            if total > MAX_UPLOAD_BYTES:
                raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")
            chunks.append(chunk)
        if total == 0:
            raise HTTPException(status_code=400, detail="Uploaded file is empty.")

        suffix = Path(file.filename or "input.wav").suffix.lower() or ".wav"
        call = SeparatorService().run_separation.spawn(b"".join(chunks), suffix, model_id, apply_dereverb, preset_id, quality_key, out_fmt, keep_key)
        return {"job_id": call.object_id, "status": "queued"}

    @api.get("/jobs/{job_id}")
    def get_job_status(job_id: str, authorization: str | None = Header(default=None)):
        verify_token(authorization)
        try:
            call = modal.functions.FunctionCall.from_id(job_id)
            try:
                call.get(timeout=0)
                return {"job_id": job_id, "status": "done", "progress": 100.0, "step_text": "", "eta_s": 0, "elapsed_s": 0, "size_mb": None, "stems": [], "error": None}
            except TimeoutError:
                return {"job_id": job_id, "status": "separating", "progress": -1.0, "step_text": "", "eta_s": None, "elapsed_s": 0, "size_mb": None, "stems": [], "error": None}
        except Exception as exc:
            return {"job_id": job_id, "status": "failed", "error": str(exc)}

    @api.get("/jobs/{job_id}/result")
    def download_job_result(job_id: str, authorization: str | None = Header(default=None)):
        verify_token(authorization)
        call = modal.functions.FunctionCall.from_id(job_id)
        zip_bytes = call.get(timeout=30)
        return Response(
            content=zip_bytes,
            media_type="application/zip",
            headers={"Content-Disposition": "attachment; filename=stems.zip", "Content-Length": str(len(zip_bytes))},
        )

    @api.delete("/jobs/{job_id}")
    def cancel_job(job_id: str, authorization: str | None = Header(default=None)):
        verify_token(authorization)
        try:
            modal.functions.FunctionCall.from_id(job_id).cancel()
        except Exception:
            pass
        return {"job_id": job_id, "status": "cancelled"}

    @api.post("/separate")
    async def separate(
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
        preset_id = preset.strip().lower() if preset.strip().lower() in PRESET_CONFIGS else "standard"
        quality_key = quality.strip().lower() if quality.strip().lower() in ("fast", "balanced", "quality") else "balanced"
        out_fmt = output_format.strip().lower() if output_format.strip().lower() in ("mp3", "flac", "m4a", "ogg", "wav") else "mp3"
        keep_key = keep_stems.strip().lower() if keep_stems.strip().lower() in ("both", "vocals", "instrumental") else "both"
        if preset_id == "standard" and model_id not in SUPPORTED_MODELS:
            raise HTTPException(status_code=400, detail=f"Unsupported model_id: {model_id}")

        apply_dereverb = dereverb.strip().lower() in ("1", "true", "yes")
        data = await file.read()
        if not data:
            raise HTTPException(status_code=400, detail="Uploaded file is empty.")
        if len(data) > MAX_UPLOAD_BYTES:
            raise HTTPException(status_code=413, detail="File exceeds 120 MB limit.")

        suffix = Path(file.filename or "input.wav").suffix.lower() or ".wav"
        zip_bytes = SeparatorService().run_separation.remote(data, suffix, model_id, apply_dereverb, preset_id, quality_key, out_fmt, keep_key)
        return Response(
            content=zip_bytes,
            media_type="application/zip",
            headers={"Content-Disposition": "attachment; filename=stems.zip"},
        )

    return api
