# نقي ستوديو — Naqi Studio v2.0

تطبيق أندرويد مجاني بالكامل (بدون إعلانات أو اشتراكات) لفصل الصوت عن الموسيقى **أونلاين عبر سيرفرك المجاني** (**Kaggle T4×2 GPU** بدون كارت بنكي، أو **Modal Serverless**)، مع استوديو محلي متكامل بتصميم **Moises × Apple Music** وإزالة فراغات ذكية وتصدير صوت وفيديو احترافي.

## المميزات الكاملة
- **فصل صوت وموسيقى عالمي (Kaggle T4×2 `Turbo v3`):**
  - `MDX23C HQ` (الأسرع يومياً) • `Mel-RoFormer` (أنقى صوت وتفاصيل) • `BS-RoFormer ep_317` (أعلى SDR) • `Karaoke Pro` (`mel_band_roformer_karaoke_becruily` لعزل المطرب عن الكورال) • `Inst_HQ_5` • `HTDemucs 4 / 6 Stems`.
  - **وضع `Ensemble` المتوازي (`T4 × 2`):** يشغّل `BS-RoFormer` على `GPU 0` و`Mel-RoFormer` على `GPU 1` بالتوازي ثم يدمج النتيجة.
  - **سرعة صاروخية:** ضغط رفع ذكي (`AAC 256k`) للملفات الكبيرة/الفيديوهات، كتابة `use_soundfile=True` + ترميز متوازٍ بـ `ffmpeg`، تتبع حي `%` من `tqdm`، عداد وقت `LTR` + `ETA`، وخدمة خلفية `Foreground Service (dataSync)` بإشعار تقدم حي.
  - **مربوط بالـ QR Code** في ثانية واحدة + حفظ التوكن مشفّراً بـ **Android Keystore (`AES/GCM`)**.
- **استوديو لايف كامل (2 / 4 / 6 مسارات):**
  - ميكسر حي لكل المسارات (`صوت • طبول • باص • جيتار • بيانو • أخرى`) بموجات مدمجة ومؤشر **VU حقيقي (RMS)** وسحب أفقي لضبط الصوت + `M / S` + **`A/B Comparison`**.
  - تحكم من شاشة القفل والبلوتوث عبر **`MediaSession`** + إيقاف تلقائي مع المكالمات وفصل السماعات (`AudioFocus` + `BECOMING_NOISY`).
  - عرض **`BPM` والمقام (`Key`)** تلقائياً + **تفريغ كلمات عربي/إنجليزي (`.srt`)** عند الطلب عبر **`Whisper large-v3-turbo`**.
  - تغيير **السرعة (`Tempo`)** والمقام بـ **`Semitones (-6..+6)`** + **`A–B Loop`** للتدريب.
- **إزالة الفراغات الذكية (`Smart Gap Remover`) + محرر الموجة المزدوجة:**
  - كشف مزدوج تكيفي (`Vocals vs Instrumental` + `hangover`)، أوضاع (`قص / كتم / تسريع WSOLA`)، حفظ التنفس، `Skip Gaps Live` بدون نقرات، وزوم **`1x–8x`** بمقابض سحب حمراء لتعديل حدود الفراغات مع `Undo / Redo`.
- **ماسترينج وتصدير بدون حدود:**
  - **ITU-R BS.1770 LUFS** (`-14 / -16 / -9`) + **`3-Band EQ`** + **`Auto-Ducking`** للبودكاست والريلز.
  - **صيغ محلية أوفلاين:** `WAV 16 / 24 / 32f`، `M4A (AAC 128k / 192k / 320k)`، `OPUS / OGG (96k / 128k / 192k)`، `MP4` فيديو (`Stream Copy` أو قص متزامن بـ **Media3 Transformer** مع `%` حي)، وملفات **`SRT`**.
  - **بروفايلات تصدير بضغطة واحدة:** `ريل / تيك توك` • `بودكاست صافي` • `كاريوكي نقي` • `واتساب خفيف`.
  - **إدارة المكتبة:** بحث بالاسم/الموديل/المقام/الـ `BPM`، تحديد متعدد + **`تصدير ZIP`** + **`توفير المساحة`**.

## الوثائق والبدء السريع
- تشغيل السيرفر المجاني: [`tools/cloud_backend/README.md`](tools/cloud_backend/README.md) ([`kaggle_server.py`](tools/cloud_backend/kaggle_server.py) أو [`modal_app.py`](tools/cloud_backend/modal_app.py))
- توقيع Release APK بشكل دائم: [`docs/RELEASE_KEYSTORE_GUIDE.md`](docs/RELEASE_KEYSTORE_GUIDE.md)
- قياسات الأداء الفعلية: [`docs/BENCHMARKS.md`](docs/BENCHMARKS.md)
- التراخيص والخصوصية: [`docs/LICENSES.md`](docs/LICENSES.md) • [`docs/PRIVACY.md`](docs/PRIVACY.md)
