# مصفوفة قياس الأداء على الأجهزة الحقيقية (Benchmarks)

> **قاعدة:** لا نحدد قدرة الجهاز على تشغيل موديل اعتماداً على **RAM وحدها**. يتم تسجيل القياسات الفعلية لكل جهاز وموديل وإصدار دقة (`FP32`/`FP16`) ومزود تشغيل (`CPU`/`XNNPACK`/`NNAPI`).

## الجهاز الأساسي للاختبار
- **إصدار أندرويد:** Android 16 (API 36)
- **المعالج (SoC):** MediaTek *(يُحدّث باسم الشريحة الدقيق لاحقاً)*
- **الذاكرة (RAM):** 8 GB
- **معمارية الـ ABI:** `arm64-v8a`

## جدول القياسات

| الجهاز | الموديل | الدقة | Execution Provider | حجم الـ Chunk | وقت فصل دقيقة صوت (ث/د) | ذروة RAM (MB) | حرارة الجهاز (°C) | البطارية المستهلكة (%) | ملاحظات الاستماع (رجالي / نسائي / موسيقى عالية) |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| MediaTek / 8GB / A16 | `UVR-MDX-NET-Voc_FT` | FP32 | XNNPACK | — | — | — | — | — | *يُملأ في Phase 2* |
| MediaTek / 8GB / A16 | `UVR-MDX-NET-Voc_FT` | FP16 | XNNPACK | — | — | — | — | — | *يُملأ في Phase 2* |
| MediaTek / 8GB / A16 | `UVR-MDX-NET-Voc_FT` | FP16 | NNAPI | — | — | — | — | — | *يُملأ في Phase 2 (مقارنة على MediaTek)* |
| MediaTek / 8GB / A16 | `UVR-MDX-NET-Inst_HQ_5` | FP32 | XNNPACK | — | — | — | — | — | *يُملأ في Phase 2 (nFFT=5120 أخف)* |
| MediaTek / 8GB / A16 | `Kim_Vocal_2` | FP32 | XNNPACK | — | — | — | — | — | *يُملأ في Phase 2* |

## قياس حجم الـ APK الفعلي (Phase 1)
- **حجم `app-arm64-v8a-debug.apk`:** *(يُملأ من مخرجات أول Build على GitHub Actions)*
- **حجم `app-armeabi-v7a-debug.apk`:** *(إن فُعِّل)*
