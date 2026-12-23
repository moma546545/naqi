# تشغيل سيرفر `Naqi Studio` السحابي المجاني (`Kaggle` بدون كارت بنكي — أو `Modal`)

عندك طريقتين لتشغيل **`MDX23C-InstVoc HQ`** و**`BS-RoFormer ep_317`** و**`Inst_HQ_5`** أونلاين على كارت شاشة **NVIDIA T4** في ثواني:

---

## الخيار 1 (الأسهل — بدون كارت بنكي نهائياً!): `Kaggle Notebooks`
**~30 ساعة/أسبوع مجاناً** (تحتاج فقط تفعيل رقم موبايل، **بدون فيزا/كارت بنكي!**).

1. افتح [kaggle.com/code](https://www.kaggle.com/code) ← اضغط **New Notebook**.
2. من القائمة الجانبية يمين → **Settings**:
   - **Accelerator:** `GPU T4 x2` (أو `GPU T4`)
   - **Internet:** `ON`
3. انسخ محتوى ملف [`kaggle_server.py`](kaggle_server.py) كله في **خلية واحدة (Cell)** ← واضغط **Run**.
4. بعد دقيقة هيطبعلك:
   - **`Server URL:`** `https://xxxx.trycloudflare.com`
   - **`API Token:`** `<كلمة السر العشوائية>`
5. الصقهم في تطبيق **`Naqi Studio`** ← وضع **`Online (GPU سحابي)`** ← اضغط **`اختبار الاتصال`** ← واستمتع! *(الرابط بيتغير فقط لما تفتح جلسة جديدة).*

---

## الخيار 2 (رابط ثابت دايماً — يحتاج كارت للتأكيد فقط): `Modal`
موقع **Modal** يعطيك **`$30` رصيد مجاني يتجدد كل شهر** (دفع بالثانية فقط، وبيقفل لوحده لما مفيش طلبات). ده كافي لمئات الأغاني شهرياً باستخدام **`MDX23C-InstVoc HQ`** أو **`BS-RoFormer ep_317`** على كارت شاشة **NVIDIA T4** في ~10–20 ثانية!

> **أمان وخصوصية:**
> - **إياك تحط الـ `API Token` بتاعك جوه كود الأندرويد** لو هتشارك الـ APK مع الناس!
> - كل مستخدم للتطبيق يقدر يعمل حساب Modal خاص بيه ويحط رابط السيرفر + الـ Token جوه إعدادات التطبيق على موبايله فقط.
> - السيرفر بيحذف كل ملفات الصوت فوراً بعد ما يرجعلك `stems.zip`.

## خطوات التفعيل (مرة واحدة فقط — 3 دقائق)

1. اعمل حساب مجاني على [modal.com](https://modal.com).
2. افتح PowerShell على الكمبيوتر وشغّل:
   ```powershell
   pip install modal
   modal setup
   ```
3. اعمل كلمة سر خاصة بيك (بدّل `CHANGE_ME_STRONG_SECRET` بكلمة طويلة):
   ```powershell
   modal secret create naqi-studio-secret NAQI_API_TOKEN=CHANGE_ME_STRONG_SECRET
   ```
4. انشر السيرفر:
   ```powershell
   modal deploy D:\VocalStudioAndroid\tools\cloud_backend\modal_app.py
   ```
5. هيديك رابط بالشكل ده:
   `https://<your-name>--naqi-studio-backend-web-app.modal.run`
6. افتح تطبيق **`Naqi Studio`** على موبايلك ← اختار وضع **`☁️ Online (GPU سحابي)`** ← حط الرابط والـ `API Token` ← اضغط **`اختبار الاتصال`** ← واستمتع بالفصل في ثواني!

## الموديلات المدعومة
| المعرّف (`model_id`) | الاسم |
| :--- | :--- |
| `mdx23c_instvoc_hq` | **`MDX23C-InstVoc HQ`** *(الافتراضي)* |
| `bs_roformer_317` | **`BS-RoFormer ep_317`** *(أعلى نقاء)* |
| `inst_hq_5` | **`UVR-MDX-NET-Inst_HQ_5`** *(سريع جداً على T4)* |
