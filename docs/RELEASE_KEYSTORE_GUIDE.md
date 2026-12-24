# دليل توقيع نسخة Release APK بشكل دائم (مجاني)

حالياً GitHub Actions يبني `app-release.apk` موقّعاً بمفتاح احتياطي حتى يشتغل التثبيت المباشر فوراً.
عندما تقرر **نشر التطبيق للناس بشكل دائم** (بحيث التحديثات تركّب فوق النسخة القديمة بدون حذفها)، اعمل الخطوات دي مرة واحدة فقط:

## 1. إنشاء مفتاح التوقيع (Windows PowerShell)

```powershell
keytool -genkeypair -v -keystore "$HOME\naqi-release.jks" -keyalg RSA -keysize 2048 -validity 10000 -alias naqi-key
```

> احتفظ بنسخة احتياطية آمنة من ملف `naqi-release.jks` وكلمات السر — لا ترفعه أبداً داخل GitHub!

## 2. تحويل المفتاح إلى Base64

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\naqi-release.jks")) | Set-Clipboard
```

## 3. إضافة الأسرار داخل GitHub

افتح المستودع ← **Settings** ← **Secrets and variables** ← **Actions** ← **New repository secret** وأضف:

| الاسم | القيمة |
| :--- | :--- |
| `KEYSTORE_BASE64` | الصق النص المنسوخ من الخطوة 2 |
| `KEYSTORE_PASSWORD` | كلمة سر ملف `naqi-release.jks` |
| `KEY_ALIAS` | `naqi-key` |
| `KEY_PASSWORD` | كلمة سر المفتاح |

بعدها أي Push أو Tag جديد (`v2.0.0`) سيُوقَّع تلقائياً بمفتاحك الدائم!
