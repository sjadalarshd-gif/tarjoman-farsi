# التوثيق المعماري — Tarjoman Farsi Architecture (`v4.2.0`)

## 1. مصدر الحقيقة الواحد (`shared/`)
لتفادي تكرار البيانات أو تباين الميزات بين تطبيق الأندرويد ونسخة الويب PWA:
- **`shared/tarjoman-core.js`:** وحدة UMD/Browser تحتوي على:
  - `escapeHtml`: تعقيم صارم لكل نص ديناميكي لمنع ثغرات XSS.
  - `normalizeSearch`: توحيد الهمزات والياء والكاف وإزالة التشكيل للبحث الأوفلاين.
  - `detectLikelyDirection`: كشف اتجاه اللغة (عربي / فارسي / Pinglish) عند اللصق أو المشاركة.
  - `buildColloquialDiff`: استخراج أزواج المقارنة البصرية (`formal → colloquial`) بدون شروح نحوية ثقيلة.
  - `createTranslationCache`: كاش محلي فوري (`<5ms`) بآلية LRU لحفظ الترجمات للعمل أوفلاين.
  - `createSrsEngine`: محرك مراجعة متباعدة (`again` / `hard` / `easy`) + عداد استمرارية يومي + مولّد تدريبات 30 ثانية.
  - `createPlatformAdapter`: عقد المنصة الموحد (`translate`, `speak`, `cache`).
- **`shared/survival-kit.json`:** قاعدة بيانات لغوية خالصة (114 عبارة في 8 فئات + 30 تعبيراً شارعياً + 10 قوالب جُمل + 6 حوارات مصغّرة).
- **`shared/sync_shared.py`:** يتحقق من سلامة JSON، ويولّد `shared/offline-data.js` (لتحميل فوري داخل `file:///android_asset/` بدون قيود CORS)، وينسخ الملفات إلى `android/assets/shared/` تلقائياً وقت البناء.

## 2. طبقة الأندرويد (`android/src/com/tarjoman/farsi/`)
التطبيق مكتوب بـ **Pure Android SDK Java** بدون مكتبات ثقيلة (حجم الـ APK النهائي ~218 KB):
- **`CameraFileProvider.java`:** مزوّد محتوى خفيف (`com.tarjoman.farsi.camera`) يحفظ صور الكاميرا بدقتها الكاملة عبر `MediaStore.EXTRA_OUTPUT` داخل `getCacheDir()/camera_captures/` مع حماية ضد Path Traversal.
- **`KeyVault.java`:** تشفير AES-256-GCM بمفتاح محمي داخل `AndroidKeyStore` (API 23+ مع توافق تراجعي لـ API 21–22) وترحيل تلقائي لمرة واحدة لأي مفاتيح نصية قديمة.
- **`MainActivity.java`:** جسر `AndroidBridge`، تسجيل AI Voice بنافذة منزلقة (10 ثوانٍ للمعاينة الحية وتوفير الاستهلاك)، كاش صوتي محلي في `getCacheDir()/tts_cache/` (مع تقليم تلقائي)، ودعم سرعة `0.75x` عبر `PlaybackParams` و`TextToSpeech`.
- **`AiEngine.java`:** تدوير متعدد المفاتيح مع تبريد تلقائي عند `429`، ترجمة الصور عبر Vision AI فقط (`1280px` / `JPEG 82%`) بدون `ocr.space`، ترجمة متوازية محدودة (3 خيوط) للمستندات مع الحفاظ على توقيتات `.srt`، ودعم كامل للنبرات (`polite_colloquial`, `casual`, `formal`).
- **`FloatingService.java` & `ScreenCaptureActivity.java`:** توافق Android 14/15 (`targetSdkVersion 35`) عبر التدرج من `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` إلى `MEDIA_PROJECTION` / `MICROPHONE` قبل بدء الالتقاط مباشرة، واستخدام `AudioDsp` الموحّد، وتصغير تلقائي للفقاعة بعد 8 ثوانٍ من الخمول.

## 3. نسخة الويب التقدمية (`web/`)
- **`web/server.py`:** يخدم `/` و`/static` و`/shared` و`/sw.js` (مع ترويسة `Service-Worker-Allowed: /`)، ويدعم سرعة `rate` في `/api/tts` عبر `edge-tts`، وخيار `formal` و`colloquial_pairs` في `/api/translate`.
- **`web/static/sw.js`:** يخزّن واجهة التطبيق وملفات `/shared/` مسبقاً للعمل 100% أوفلاين في قسم التعلّم والعبارات والذاكرة المحلية.
