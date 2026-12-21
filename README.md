# نقي ستوديو — Naqi Studio (Android)

تطبيق أندرويد مجاني يعمل بـ **معالجة Offline بعد تجهيز الموديلات** لفصل الصوت عن الموسيقى وإزالة فراغات الموسيقى تلقائياً للأغاني والفيديوهات.

> **الحالة الحالية:** تم تنفيذ **Phase 0 → Phase 4** كاملة + أساس **Phase 5 (`MP4 Stream Copy`)** داخل `D:\VocalStudioAndroid`:
> - **Phase 0:** فحص حقيقي لـ 3 موديلات `.onnx` من UVR5 (`Inst_HQ_5`، `Voc_FT`، `Kim_Vocal_2`) + اكتشاف وحل مشكلة `bad allocation` (ORT Memory Arena) + اختبار 20 ثانية فعلي.
> - **Phase 2:** جسر **`KissFFT 131.2.0` (`BSD-3-Clause`)** + **`StftProcessor`** + **`Resampler`** + **`ChunkedMdxRunner`** بالتدفق على القرص مع Checkpoint/Resume لـ Android 15/16.
> - **Phase 3:** **`MultiTrackPlayer`** + زر **`A/B Comparison`** + **`Auto-Headroom`** + تصدير **`WAV` (`WavWriter`)** و**`M4A` (`MediaCodec` AAC + `MediaMuxer`)**.
> - **Phase 4:** **`Smart Gap Remover`** (`RMS Hysteresis` + `Silero VAD` + `Preserve Breaths` + `Preview Selected Gaps` + `Undo/Redo` + تلوين أحمر تفاعلي على `Waveform` + مزامنة `KeepSegments` على كل المسارات).
> - **Phase 5 (أساس):** **`VideoAudioReplacer`** (`Stream Copy` للحفاظ على جودة الفيديو والتزامن).

## بناء ملف `.apk` بدون Android Studio (عبر GitHub Actions)

1. أنشئ مستودع جديد (Repository) على حسابك في GitHub (مثلاً `naqi-studio-android`).
2. ارفع محتويات هذا المجلد (`D:\VocalStudioAndroid`) إلى المستودع (عن طريق **GitHub Desktop** أو `git push`).
3. ادخل تبويب **Actions** في GitHub ← ستجد Workflow باسم **Build Android APK (Naqi Studio)** يعمل تلقائياً!
4. بعد انتهاء البناء:
   - افتح ملخص الـ Run لمشاهدة **حجم الـ APK الفعلي** (`arm64-v8a` و`armeabi-v7a`).
   - حمّل Artifact باسم **`naqi-studio-arm64-v8a-debug`** وثبّت ملف `.apk` على موبايلك (مناسب لهاتفك Android 16 / MediaTek / 8GB RAM).

## الخطوة التالية (Phase 0 & Phase 2)
- راجع [`docs/PHASE0_EVALUATION.md`](docs/PHASE0_EVALUATION.md) لاختبار موديل `MDX-Net` واحد وتثبيت `pinnedUrl` و`sha256` و`inputShape`.
- سجّل قياسات جهازك الفعلية في [`docs/BENCHMARKS.md`](docs/BENCHMARKS.md).
- راجع التراخيص المستقلة لكل مكتبة وموديل في [`docs/LICENSES.md`](docs/LICENSES.md) (بما في ذلك `KissFFT` بترخيص **`BSD-3-Clause`**).
