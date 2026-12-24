# Naqi Studio — Real-Device & Cloud GPU Benchmarks

This table records verified measurements (never estimates) to guide model defaults and performance tuning.

## Cloud GPU Separation (`Kaggle Tesla T4` — verified from user logs)

Test track: 211.78 s (`3m 31s`), 24-bit stereo FLAC (`~40 MB`).
Environment: `audio-separator 0.49.1`, `PyTorch 2.11.0+cu130`, `ONNX Runtime GPU 1.32.0`, `FFmpeg 6.1.1`.

| Model | Load Time | Inference Time | Old Total (with slow `pydub`) | Notes |
| :--- | :---: | :---: | :---: | :--- |
| `MDX23C-8KFFT-InstVoc_HQ.ckpt` | 22.1 s (cold) / **2.8 s** (cached warmup) | **16 s** (`37/37 @ 2.18 it/s`) / **25 s** (`16/16 @ 1.61 s/it`, `batch=4`) | **30.72 s total** (`norm=0.95s, gpu=28.51s, pack=1.26s`, `keep=vocals`, `BPM+Key` in bg = 0 s!) | Verified on `audio-separator 0.49.2` + `soundfile` (`0.4 s` write!); 36.28 MB 24-bit FLAC -> 30.34 MB vocals FLAC |
| `model_bs_roformer_ep_317_sdr_12.9755.ckpt` | 3.7 s (cached) | **68 s** (`52/52 @ 1.32 s/it`) | 81.3 s | Highest raw SDR; down from 5m20s before CUDA fix |
| `vocals_mel_band_roformer.ckpt` | 10.4 s (913 MB DL in 2 s @ 323 MiB/s) | **85 s** (`96/96 @ 1.12 it/s` on 270.76 s MP3, `quality` `overlap=4`) | _n/a (failed save on 0.49.2 MP3 subtype — fixed)_ | Verified `audio-separator 0.49.2`; emits `(Vocals)` + `(other)` (now normalized to `instrumental`) |
| `mel_band_roformer_karaoke_becruily.ckpt` | _TBD_ | _TBD_ | _TBD_ | Karaoke Pro — benchmark after next run |
| `Ensemble (BS + Mel on T4 x2)` | _TBD_ | _TBD_ | _TBD_ | Runs both GPUs in parallel — verify A/B vs single model |

> **Turbo v2/v3 Speedups (to re-measure on Kaggle):**
> - `use_soundfile=True` + internal `WAV` + parallel `ffmpeg` cuts saving step from `~12 s` to `~1.5 s`.
> - Smart `AAC 256k` upload compression cuts `41 MB` FLAC/WAV uploads to `~5.5 MB` (`~7x` faster).
> - `batch_size=4` (`fast`/`balanced`) and `batch_size=2` (`quality`) keep T4 Tensor Cores utilized with `4 → 2 → 1` OOM fallback.

## Target Android Device Matrix (fill after installing Release APK)

| Device / SoC | Android / RAM | Release APK Size | Local Export 3m WAV24 / M4A192 / OPUS128 | Peak Temp / Battery |
| :--- | :---: | :---: | :---: | :---: |
| User Test Phone (MediaTek) | Android 16 / 8 GB | _TBD (CI Release)_ | _TBD_ | _TBD_ |

## GitHub Actions CI Baseline

- Earlier `Debug` APK (with all resources, unshrunk): `60.37 MB` (`testDebugUnitTest` + `assembleDebug` ✅).
- `Release` APK (`R8` + `shrinkResources`): measure from `Build Android APK (Naqi Studio)` summary after uploading `D:\NaqiStudio_Upload`.
