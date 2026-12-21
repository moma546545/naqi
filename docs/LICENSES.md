# تدقيق التراخيص — Naqi Studio

> **قاعدة المشروع:** وجود وسم `MIT` على مستودع يعيد استضافة ملف أوزان لا يكفي وحده لإثبات حقوق إعادة توزيع الموديل. يتم تدقيق كل مكتبة وكل ملف أوزان بشكل مستقل قبل أي نشر عام.

## 1. المكتبات البرمجية (Dependencies)

| المكتبة | الترخيص | الحالة | ملاحظات |
| :--- | :--- | :---: | :--- |
| Kotlin / Kotlinx Coroutines / Serialization | Apache-2.0 | ✅ Verified | |
| AndroidX / Jetpack Compose / Material 3 | Apache-2.0 | ✅ Verified | |
| ONNX Runtime Android (`com.microsoft.onnxruntime`) | MIT | ✅ Verified | |
| **KissFFT** (للـ STFT/iSTFT في Phase 2) | **BSD-3-Clause** | ✅ Verified | **ليس MIT.** يجب الاحتفاظ بملف الترخيص والإشعارات المطلوبة (`COPYING` / copyright notice) داخل المستودع وشاشة About. |

## 2. موديلات الذكاء الاصطناعي (Model Weights)

| الموديل | الدور | المصدر الأصلي / المرجع | الترخيص | حالة التدقيق المستقل |
| :--- | :--- | :--- | :--- | :---: |
| `UVR-MDX-NET-Voc_FT.onnx` | فصل `Vocals / Instrumental` | Ultimate Vocal Remover (TRvlvr) | يحتاج تدقيقاً مستقلاً لملف الأوزان وبيانات التدريب | ⚠️ Pending Audit |
| `UVR-MDX-NET-Inst_HQ_5.onnx` | فصل `Instrumental / Vocals` | Ultimate Vocal Remover (TRvlvr) | يحتاج تدقيقاً مستقلاً لملف الأوزان وبيانات التدريب | ⚠️ Pending Audit |
| `Kim_Vocal_2.onnx` | فصل `Vocals / Instrumental` | Community (Kim / UVR) | يحتاج تدقيقاً مستقلاً قبل إعادة التوزيع | ⚠️ Pending Audit |
| `MDX23C-8KFFT-InstVoc_HQ` | فصل (تجريبي في Phase 6) | UVR / MDX23C | يحتاج تدقيقاً مستقلاً | ⚠️ Pending Audit |
| `HTDemucs` | فصل 4 مسارات (Phase 6) | Meta Research (Demucs) | يُراجع ترخيص الكود والأوزان بشكل منفصل (MIT في مستودع Demucs، تُراجع شروط الأوزان) | ⚠️ Pending Audit |
| `GTCRN` | **تحسين كلام وإزالة ضوضاء فقط** (ليس فصل موسيقى) | GTCRN | يحتاج تدقيقاً مستقلاً عند إضافته في Phase 6 | ⚠️ Pending Audit |
| `Silero VAD` (`silero_vad.onnx`) | كشف نشاط الكلام (Phase 4) | `snakers4/silero-vad` | **MIT** | ✅ Verified (مع تثبيت Release Tag) |

## 3. قائمة التحقق قبل أي نشر عام
- [ ] حفظ نص ترخيص `BSD-3-Clause` الكامل لـ `KissFFT` عند إضافتها في Phase 2.
- [ ] حفظ نص ترخيص `MIT` لـ `ONNX Runtime` و`Silero VAD`.
- [ ] عدم إعادة استضافة أي ملف أوزان لا يملك إذن إعادة توزيع صريح؛ بدلاً من ذلك يتيح التطبيق الاستيراد المحلي للمستخدم.
- [ ] التأكد من عدم تضمين أي أدوات تحميل من YouTube أو خدمات محمية بحقوق النشر.
