# Phase 0 — نتائج التحقق من موديلات ONNX المحلية (UVR5)

> تم استخراج المعاملات وبصمات **SHA-256** الفعلية مباشرةً من ملفات UVR5 على الجهاز وملف `model_data.json` الرسمي (مطابقة عبر tail-MD5 الخاص بـ UVR5).

## 1. الموديلات الجاهزة للموبايل (ONNX) — مواصفات مُتحقق منها

| الموديل | الحجم | `n_fft` | `dim_f` | `dim_t` | `compensate` | `primary_stem` | SHA-256 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **`UVR-MDX-NET-Inst_HQ_5.onnx`** | **56.34 MB** | **5120** | **2560** | `256` (`2^8`) | `1.01` | `Instrumental` | `811cb24095d865763752310848b7ec86aeede0626cb05749ab35350e46897000` |
| **`UVR-MDX-NET-Voc_FT.onnx`** | 63.67 MB | `7680` | `3072` | `256` (`2^8`) | `1.021` | `Vocals` | `534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111` |
| **`Kim_Vocal_2.onnx`** | 63.67 MB | `7680` | `3072` | `256` (`2^8`) | `1.009` | `Vocals` | `ce74ef3b6a6024ce44211a07be9cf8bc6d87728cc852a68ab34eb8e58cde9c8b` |

*(كما يتوفر محلياً كمرجع للمقارنة: `MDX23C-8KFFT-InstVoc_HQ.ckpt` بحجم `427.34 MB` و`model_bs_roformer_ep_317_sdr_12.9755.ckpt` بحجم `609.71 MB`.)*

## 2. ملاحظة هندسية حاسمة
- لاحظ أن **`UVR-MDX-NET-Inst_HQ_5.onnx`** يستخدم `n_fft=5120` و`dim_f=2560` — **أصغر حجماً وأسرع حسابياً** من `Voc_FT` و`Kim_Vocal_2` (`n_fft=7680, dim_f=3072`)، لذا يجب اختباره كمرشح قوي جداً للموبايل!
- **تم التحقق من المعاملات من `model_data.json` المحلي** — لا تزال **التراخيص** و**روابط التحميل المثبّتة (`pinnedUrl`)** قيد التدقيق المستقل؛ أما للاستخدام الشخصي فيمكن استيراد الملفات الـ 3 مباشرة داخل التطبيق والتحقق من بصمتها بـ `Sha256Verifier`.

## 3. المقاطع المطلوبة لاختبار الاستماع (A/B)
1. **مقطع بصوت رجالي** (مثلاً 60 ثانية).
2. **مقطع بصوت نسائي أو حاد** (لاختبار الترددات العالية).
3. **مقطع بموسيقى عالية وصوت منخفض** (أصعب حالة للتسرب Bleed).

## 4. نتائج الفحص والاختبار الفعلي (20 ثانية من `إبراهيم الخماري - العالمي.mp3`)

- **أبعاد الـ Tensors الفعلية (تطابقت 100%):**
  - `Inst_HQ_5`: input `"input"` `["batch_size", 4, 2560, 256]` `tensor(float)` → output `"output"` نفس الشكل.
  - `Voc_FT` & `Kim_Vocal_2`: input `"input"` `["batch_size", 4, 3072, 256]` `tensor(float)` → output `"output"` نفس الشكل.
- **اكتشاف الذاكرة الحاسم (OOM Fix):**
  - مع الإعدادات الافتراضية لـ ONNX Runtime، فشل `Inst_HQ_5` عند Chunk 2 بخطأ **`bad allocation`** عند توفر ~3.2 GB RAM.
  - بعد تعطيل `enable_cpu_mem_arena` و`enable_mem_pattern`، اكتملت الموديلات الثلاثة **5/5 chunks** بدون أي خطأ — وتم تثبيت نفس الإعداد في `OrtSessionFactory.kt` (`lowMemoryMode = true`).
- **الأزمنة المقاسة على CPU (مقارنة نسبية — ليست قياس الموبايل بعد):**

| الموديل | زمن 20 ثانية (5 chunks) | ملفات الاستماع |
| :--- | :---: | :--- |
| **`UVR-MDX-NET-Inst_HQ_5`** | **27.9 s** *(أسرع ~18%)* | `phase0_outputs/sample_20s__UVR-MDX-NET-Inst_HQ_5_vocals.wav` |
| **`Kim_Vocal_2`** | 33.8 s | `phase0_outputs/sample_20s__Kim_Vocal_2_vocals.wav` |
| **`UVR-MDX-NET-Voc_FT`** | 34.0 s | `phase0_outputs/sample_20s__UVR-MDX-NET-Voc_FT_vocals.wav` |

## 5. تشغيل اختبار إضافي عبر `tools/phase0_eval.py`
```powershell
D:\VocalStudioAndroid\.venv-phase0\Scripts\python.exe tools\phase0_eval.py inspect "C:\Users\Mosta\AppData\Local\Programs\Ultimate Vocal Remover\models\MDX_Net_Models\UVR-MDX-NET-Inst_HQ_5.onnx"
```
