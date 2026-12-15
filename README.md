<div align="center">

<img src="android/icon_512.png" alt="ترجمان فارسی — Tarjoman Farsi" width="112" height="112" />

# ترجمان فارسی — Tarjoman Farsi

**المترجم الذكي ومدرسة الفارسية العامية الإيرانية اليومية (عربي / عراقي ⇄ فارسی محاوره‌ای تهرانی)**  
*Android 5.0–15 Native App · Offline-First PWA · Grammar-Free Colloquial Learning School*

[![Release](https://img.shields.io/github/v/release/sjadalarshd-gif/tarjoman-farsi?color=00798C&label=الإصدار)](https://github.com/sjadalarshd-gif/tarjoman-farsi/releases/latest)
[![Android](https://img.shields.io/badge/Android-5.0%20--%2015%20(API%2035)-00798C?logo=android&logoColor=white)](https://github.com/sjadalarshd-gif/tarjoman-farsi/releases/latest)
[![APK Size](https://img.shields.io/badge/APK-~218%20KB-0F766E)](#التثبيت-السريع-للأندرويد)
[![WCAG](https://img.shields.io/badge/Accessibility-WCAG%202.2%20AA%2FAAA-00798C)](#تجربة-المستخدم-وإمكانية-الوصول)
[![License: MIT](https://img.shields.io/badge/License-MIT-546E7A.svg)](#الترخيص)

[**⬇️ تحميل أحدث APK للأندرويد**](https://github.com/sjadalarshd-gif/tarjoman-farsi/releases/latest) · [**📖 التوثيق المعماري**](docs/ARCHITECTURE.md) · [**📝 سجل التغييرات**](CHANGELOG.md) · [**🇬🇧 English Summary**](#english-overview)

</div>

---

## لماذا «ترجمان فارسی»؟ (مقارنة مع المترجمات التقليدية)

المترجمات العامة تترجم إلى **فارسية كتابية رسمية** لا يتحدث بها الناس في الشارع الإيراني، بينما كرّاسات تعليم اللغة تغرق المتعلم بقواعد نحو وتصريفات جافة. **ترجمان فارسی** بُني خصيصاً ليسد هذه الفجوة بتركيز لغوي خالص 100%:

| الميزة | ترجمان فارسی `v4.2.0` | المترجمات التقليدية (Google / DeepL) | تطبيقات التعلّم العامة |
| :--- | :---: | :---: | :---: |
| **العامية الطهرانية الحقيقية** (`می‌خوام، چنده، دمت گرم`) مع تبديل فوري للرسمي | ✅ مدمج بلمسة واحدة | ❌ فصحى/كتابي فقط | ⚠️ نادر جداً |
| **فهم اللهجة العراقية والعربية اليومية + الـ Pinglish** (`salam chetori`) | ✅ أصيل ودقيق | ⚠️ حرفي أو غير طبيعي | ❌ غير مدعوم |
| **تعلّم العامية بالتراكيب بدون نحو معقّد** (قوالب جُمل + مقارنة بصرية + تدريبات 30ث) | ✅ 100% أوفلاين | ❌ غير موجود | ⚠️ قواعد وتصريفات طويلة |
| **نطق بطيء `0.75x` للتقليد (Shadowing) + كاش صوتي أوفلاين** | ✅ فوري ومخبّأ | ❌ غير مخصص | ✅ جزئي |
| **زر عائم يترجم صوت الريلز والشاشة فوق تيليغرام وإنستغرام** | ✅ صوت داخلي + شاشة | ❌ غير موجود | ❌ غير موجود |
| **حجم التطبيق والخصوصية** | ✅ **~218 KB** · مفاتيح مشفّرة AES-256-GCM | ⚠️ 50–120 MB | ⚠️ 80–200 MB |

---

## أبرز المميزات في `v4.2.0`

### 1. واجهة `Bottom-First` مريحة بيد واحدة (`WCAG 2.2 AA/AAA`)
* **منطقة الإبهام السفلية:** شريط `[ العربية ] ⇄ [ فارسي · عامي ▾ ]` (بنقرة واحدة يبدّل بين `عامي طهراني ⇄ رسمي/كتابي` أو `عراقي ⇄ فصحى`)، الكاميرا بنقرة واحدة، وزر المايك المركزي كلها في أسفل الشاشة.
* **استجابة ذكية للكيبورد (`visualViewport`):** يختفي الشريط السفلي تلقائياً عند الكتابة ويرتفع شريط «ترجم الآن» مباشرة فوق لوحة المفاتيح.
* **قراءة فائقة تحت الشمس:** تباين لوني محسوب رياضياً (`#00798C` بنسبة `5.10:1` في الوضع الفاتح، و`#22D3EE` بنسبة `11.62:1` AAA في الوضع الداكن)، أهداف لمسية `>= 44–48px`، وأيقونات SVG موحّدة مع تسميات عربية واضحة.
* **شاشة بداية ذكية (`Smart Empty State`):** تعرض يومياً «تعبير شارعي اليوم» أوفلاين بنقرة للاستماع والحفظ، مع اختصارات فورية لآخر الترجمات.

### 2. مدرسة الفارسية العامية بالتراكيب (100% بدون إنترنت، بدون نحو)
* **10 قوالب جُمل متبدّلة (`Sentence Pattern Builder`):** بدّل كلمة واحدة داخل القالب الشارعي (`می‌خوام [برم / بخوابم / بخرم]`، `می‌شه [کمکم کنی / کارت بکشم]؟`) واستمع فوراً — 54 تركيباً حياً تُحفظ بالسليقة.
* **مقارنة العين للعامي ⇄ الرسمي (`Visual Diff`):** شرائح بصرية فورية (`می‌خواهم ← می‌خوام`، `خانه ← خونه`) داخل بطاقة الترجمة بدل فقرات الشرح النحوي الطويلة.
* **تدريب 30 ثانية + مراجعة متباعدة (`SRS`):** يبني اختبارات مصغّرة تلقائياً من ترجماتك اليومية وبطاقاتك المحفوظة مع عداد استمرارية يومي.
* **30 تعبيراً ومثلاً شارعياً (`Koocheh Slang`):** مثل `دمت گرم`، `بی‌خیال`، `قربونت برم`، `قابل نداره` مع المعنى الحرفي ومكافئها العراقي والعربي الدارج ومثال حي.
* **114 عبارة يومية أوفلاين (8 فئات) + 6 حوارات شارع مصغّرة:** بحث ذكي متسامح مع الهمزات واللهجات + نطق عادي وبطيء **`0.75x`** + عرض كبير بملء الشاشة (`Show-to-Local`).

### 3. الأداء، الأمان، وتوافق Android 15
* **كاميرا بدقة كاملة (`CameraFileProvider` + `EXTRA_OUTPUT`):** تصوير اللافتات والقوائم بدقتها الأصلية مع ضغط ذكي (`1280px` / `JPEG 82%`) وإرسال مباشر لـ Vision AI (تمت إزالة `ocr.space` بالكامل لحماية الخصوصية).
* **تشفير عتادي للمفاتيح (`KeyVault`):** حفظ مفاتيح API بتشفير **AES-256-GCM** عبر `AndroidKeyStore` مع ترحيل تلقائي آمن للمفاتيح القديمة.
* **سرعة وأوفلاين ذكي:** كاش ترجمة محلي فوري (`<5ms`) + كاش صوتي محلي (`Lazy TTS`) + تصحيح النطق الفارسي (`fa-IR`) + نافذة منزلقة (10 ثوانٍ) للبث الصوتي الحي + ترجمة متوازية للملفات الطويلة (PDF / DOCX / TXT) مع الحفاظ على توقيتات ملفات **`.srt`**.
* **توافق كامل مع Android 14 و15 (`targetSdkVersion = 35`):** دعم `foregroundServiceType="specialUse|microphone|mediaProjection"` مع الترقية الديناميكية قبل التقاط الشاشة أو الصوت الداخلي، وتصغير تلقائي ذكي للفقاعة عند الخمول.
* **تطبيق ويب تقدمي (`Offline-First PWA`):** سد كامل لثغرة XSS عبر `TarjomanCore.escapeHtml`، مزامنة كاملة مع مجلد `shared/`، وService Worker حقيقي (`web/static/sw.js`).

---

## المعمارية: مصدر حقيقة واحد (`shared/`)

```mermaid
flowchart TD
    S["shared/ (Single Source of Truth)<br/>tarjoman-core.js + survival-kit.json"]
    S -->|"sync_shared.py (build time)"| A1["android/assets/shared/"]
    S -->|"HTTP /shared + Service Worker"| W1["web/ Offline-First PWA"]

    subgraph Android["Android Native App (API 21–35 · ~218 KB)"]
      A1 --> WV["WebView Bottom-First UI"]
      WV <-->|"AndroidBridge"| MA["MainActivity.java<br/>CameraFileProvider · Lazy TTS 0.75x"]
      MA --> AE["AiEngine.java<br/>Multi-Key Pools · Parallel SRT"]
      MA --> KV["KeyVault.java<br/>AES-256-GCM Keystore"]
      FS["FloatingService.java<br/>AudioDsp · Auto-Minimize"] --> AE
    end

    subgraph Web["Web PWA (aiohttp + Edge-TTS)"]
      W1 --> WS["web/server.py<br/>/api/translate · /api/tts · /api/stt"]
      W1 --> SW["sw.js Offline Cache"]
    end
```

---

## التثبيت السريع للأندرويد

1. حمّل ملف **`TarjomanFarsi-4.2.0.apk`** من صفحة [**الإصدارات (Releases)**](https://github.com/sjadalarshd-gif/tarjoman-farsi/releases/latest).
2. ثبّت الـ APK على هاتفك (يعمل على **Android 5.0 حتى Android 15+**).
3. افتح الإعدادات من الزاوية العلوية وأضف مفتاحاً مجانياً واحداً أو أكثر (**Groq** / **Gemini** / **Deepgram** / **Cerebras** / **OpenRouter**) — تُحفظ جميعها مشفّرة عتادياً داخل الجهاز.

> **ملاحظة للترقية من `v4.1.0` أو أقدم:** بسبب ترقية شهادة التوقيع في `v4.2.0` إلى مفتاح إصدار آمن جديد، احذف النسخة الأقدم (بعد نسخ مفاتيحك) قبل تثبيت `v4.2.0`، وستتلقى كل التحديثات اللاحقة فوقها بسلاسة.

---

## البناء من المصدر والتشغيل المحلي

### 1. بناء تطبيق الأندرويد (`APK`)
```bash
git clone https://github.com/sjadalarshd-gif/tarjoman-farsi.git
cd tarjoman-farsi/android
bash build_apk.sh
```
*(يقوم السكربت تلقائياً بمزامنة `shared/`، واكتشاف Android SDK و`aapt2`/`d8`/`apksigner`، وإنتاج ملف `TarjomanFarsi.apk` موقّع v1+v2+v3 بدون أي مسارات أو كلمات مرور ثابتة.)*

### 2. تشغيل نسخة الويب (`Offline-First PWA`)
```bash
cd web
pip install -r requirements.txt
export GROQ_API_KEY="your_groq_key"     # أو GEMINI_API_KEY
python3 server.py
```
ثم افتح المتصفح على: `http://localhost:8090` (قابل للتثبيت كـ PWA ويعمل أوفلاين لقسم التعلّم والعبارات والذاكرة المحلية).

### 3. أتمتة البناء عبر GitHub Actions
يحتوي المستودع على [build-apk.yml](.github/workflows/build-apk.yml) لبناء وتوقيع الـ APK تلقائياً عند كل `push` أو `pull_request` (يدعم الأسرار الاختيارية `TARJOMAN_KEYSTORE_B64` و`TARJOMAN_KEYSTORE_PASS` و`TARJOMAN_KEY_ALIAS`).

---

## هيكل المشروع

```text
tarjoman-farsi/
├── shared/                     # النواة المشتركة + موسوعة العامية الأوفلاين (Single Source of Truth)
│   ├── tarjoman-core.js        # escapeHtml · كشف اللغة · Visual Diff · Cache · SRS · Adapter
│   ├── survival-kit.json       # 114 عبارة + 30 تعبيراً شارعياً + 10 قوالب + 6 حوارات
│   └── sync_shared.py          # مزامنة تلقائية مع android/assets/shared/
├── android/                    # تطبيق الأندرويد الأصلي (Pure Java · Zero external bloat)
│   ├── AndroidManifest.xml     # targetSdk 35 · CameraFileProvider · FGS types
│   ├── build_apk.sh            # سكربت بناء محمول وآمن
│   ├── assets/index.html       # واجهة Bottom-First WCAG 2.2 + مدرسة العامية
│   └── src/com/tarjoman/farsi/ # MainActivity · AiEngine · FloatingService · KeyVault · CameraFileProvider · AudioDsp
├── web/                        # نسخة الويب التقدمية Offline-First PWA
│   ├── server.py               # خادم aiohttp + Edge-TTS (مع دعم 0.75x) + /shared + /sw.js
│   └── static/                 # index.html · styles.css · app.js · sw.js · manifest.json
├── docs/ARCHITECTURE.md        # التوثيق المعماري المفصّل
└── .github/workflows/          # GitHub Actions CI/CD
```

---

## English Overview

**Tarjoman Farsi (`v4.2.0`)** is a lightweight (~218 KB) **Android 5.0–15** native app and **Offline-First PWA** built specifically for **Arabic (MSA & Iraqi) ⇄ Colloquial Tehrani Persian (`فارسی محاوره‌ای`)** translation and grammar-free spoken Persian acquisition.

* **Bottom-First One-Handed UX (WCAG 2.2 AA/AAA):** Language/register pill (`Colloquial ⇄ Formal`), 1-tap full-res camera, and primary voice trigger sit in the lower thumb zone with `visualViewport` keyboard adaptation.
* **100% Offline Colloquial Learning School:** 10 interactive Sentence Pattern Builders (54 slots), 30-second Auto-Drills with Spaced Repetition (`SRS`) & daily streak, 30 Tehrani Street Idioms (`Koocheh Slang`), 114 categorized offline phrases, 6 Micro-Dialogues, Visual Spoken-vs-Written Diff (`می‌خواهم → می‌خوام`), and `0.75x` shadowing playback.
* **Security & Modern Android:** Hardware-backed **AES-256-GCM** API key storage (`KeyVault`), full-resolution `CameraFileProvider` (`EXTRA_OUTPUT`) with direct Vision AI, Android 15 `targetSdkVersion 35` foreground service compliance, XSS-hardened Web/WebView rendering, and automated GitHub Actions CI.

---

## الترخيص

مرخّص بموجب رخصة [MIT License](https://opensource.org/licenses/MIT).
