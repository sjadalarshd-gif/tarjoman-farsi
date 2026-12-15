package com.tarjoman.farsi;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {

    private static final int REQ_AUDIO_PERM = 9101;
    private static final int REQ_FLOAT_AUDIO_PERM = 9102;
    private static final int REQ_OVERLAY_PERM = 9103;
    private static final int REQ_AI_MIC_PERM = 9104;
    private static final int REQ_SPEECH_FALLBACK = 9001;
    private static final int REQ_PICK_IMAGE = 9201;
    private static final int REQ_CAMERA_IMAGE = 9202;
    private static final int REQ_PICK_AUDIO = 9203;
    private static final int REQ_PICK_FILE = 9204;
    private static final int AI_SAMPLE_RATE = 16000;

    private boolean webReady = false;
    private Intent pendingShareIntent = null;

    private WebView webView;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private MediaPlayer mediaPlayer;

    private SpeechRecognizer speechRecognizer;
    private boolean isContinuousListening = false;
    private String listeningLang = "ar";
    private String listeningMode = "main";
    private final StringBuilder accumulatedSpeech = new StringBuilder();
    private final StringBuilder speechAlternatives = new StringBuilder();
    private String lastPartialChunk = "";
    private String pendingPermLang = null;
    private String pendingPermMode = null;

    // Holistic Full-Sentence AI Mic Recorder + Live Streaming VAD (Telegram-style!)
    private volatile boolean isAiRecording = false;
    private volatile boolean isAiPaused = false;
    private AudioRecord aiMicRecorder;
    private ByteArrayOutputStream aiMicPcm;
    private final Object aiPcmLock = new Object();
    private Thread aiMicThread;
    private volatile int aiLivePeak = 0;
    private volatile int aiMaxPeak = 0;
    private volatile int streamChunkPeak = 0;
    private volatile long lastSpeechDetectedMs = 0L;
    private long aiElapsedMs = 0L;
    private long aiLastTickMs = 0L;
    private int lastStreamPcmLen = 0;
    private long lastStreamCallMs = 0L;
    private final AtomicBoolean liveStreamBusy = new AtomicBoolean(false);
    private String aiRecDir = "ar_to_fa";
    private String aiRecPTone = "polite_colloquial";
    private String aiRecAStyle = "iraqi";
    private String pendingAiDir = null;
    private String pendingAiPTone = null;
    private String pendingAiAStyle = null;

    private final Runnable aiMeterTick = new Runnable() {
        @Override
        public void run() {
            if (!isAiRecording) return;
            long now = System.currentTimeMillis();
            if (!isAiPaused) {
                aiElapsedMs += Math.max(0L, now - aiLastTickMs);
            }
            aiLastTickMs = now;

            if (aiElapsedMs >= 90_000L) {
                stopAiVoiceAndTranslate();
                return;
            }
            long totalTenths = aiElapsedMs / 100L;
            long sec = totalTenths / 10L;
            long tenth = totalTenths % 10L;
            String t = String.format("%d:%02d,%d", sec / 60, sec % 60, tenth);

            int live = isAiPaused ? 0 : aiLivePeak;
            int lvl = Math.min(100, (int) (Math.sqrt(live / 16000.0) * 100.0));
            evalJs("window.onNativeAiVoiceMeter && window.onNativeAiVoiceMeter(" + JSONObject.quote(t) + "," + lvl + ");");
            aiLivePeak = (int) (aiLivePeak * 0.55f);

            // Smart VAD-driven live streaming transcription every ~2s (or 450ms after pausing a clause!)
            if (!isAiPaused && !liveStreamBusy.get()) {
                int curLen;
                synchronized (aiPcmLock) {
                    curLen = aiMicPcm != null ? aiMicPcm.size() : 0;
                }
                int newBytes = curLen - lastStreamPcmLen;
                long sinceSpeech = now - lastSpeechDetectedMs;
                long sinceLastCall = now - lastStreamCallMs;
                boolean hasEnoughNew = newBytes >= 32000 && streamChunkPeak >= 220; // >=1.0s of new audible audio
                boolean phrasePaused = hasEnoughNew && sinceSpeech >= 450L && sinceLastCall >= 1100L;
                boolean continuousTick = newBytes >= 64000 && streamChunkPeak >= 220 && sinceLastCall >= 2200L;

                if (phrasePaused || continuousTick) {
                    triggerLiveStreamSnapshot(phrasePaused);
                }
            }

            mainHandler.postDelayed(this, 140);
        }
    };

    private void triggerLiveStreamSnapshot(final boolean runContextFix) {
        if (!liveStreamBusy.compareAndSet(false, true)) return;
        final byte[] pcmSnapshot;
        synchronized (aiPcmLock) {
            if (aiMicPcm == null || aiMicPcm.size() < 16000) {
                liveStreamBusy.set(false);
                return;
            }
            byte[] full = aiMicPcm.toByteArray();
            lastStreamPcmLen = full.length;
            // Cap live preview upload to the latest 10s sliding window (saves ~70% bandwidth/API on long speech!)
            int maxWindow = AI_SAMPLE_RATE * 2 * 10;
            if (full.length > maxWindow) {
                pcmSnapshot = new byte[maxWindow];
                System.arraycopy(full, full.length - maxWindow, pcmSnapshot, 0, maxWindow);
            } else {
                pcmSnapshot = full;
            }
        }
        streamChunkPeak = 0;
        lastStreamCallMs = System.currentTimeMillis();
        final String lang = "ar_to_fa".equals(aiRecDir) ? "ar" : "fa";

        executor.execute(new Runnable() {
            @Override
            public void run() {
                File tmp = null;
                try {
                    byte[] clean = AudioDsp.trimAndNormalizePcm(pcmSnapshot, AI_SAMPLE_RATE);
                    if (clean.length < 3200) return;
                    String[] mimeOut = new String[]{"audio/mp4"};
                    tmp = AudioDsp.writeCompactAudio(getCacheDir(), "live_snap", clean, AI_SAMPLE_RATE, mimeOut);
                    JSONObject res = AiEngine.streamTranscribeLive(MainActivity.this, tmp, mimeOut[0], lang, runContextFix);
                    if (res != null && isAiRecording) {
                        String raw = res.optString("raw", "");
                        String corr = res.optString("corrected", raw);
                        boolean changed = res.optBoolean("changed", false);
                        String hint = res.optString("fix_hint", "");
                        evalJs("window.onNativeAiLiveText && window.onNativeAiLiveText("
                            + JSONObject.quote(raw) + "," + JSONObject.quote(corr) + "," + changed + "," + JSONObject.quote(hint) + ");");
                    }
                } catch (Exception ignored) {
                } finally {
                    if (tmp != null) { try { tmp.delete(); } catch (Exception ignored) {} }
                    liveStreamBusy.set(false);
                }
            }
        });
    }

    private String pendingImgDir = "fa_to_ar";
    private String pendingImgPTone = "polite_colloquial";
    private String pendingImgStyle = "iraqi";
    private File pendingCameraFile = null;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#F5F9FB"));
        setContentView(webView);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                webReady = true;
                if (pendingShareIntent != null) {
                    Intent pi = pendingShareIntent;
                    pendingShareIntent = null;
                    handleIncomingIntent(pi);
                }
            }
        });
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = (status == TextToSpeech.SUCCESS);
            }
        });

        pendingShareIntent = getIntent();
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (webReady) {
            handleIncomingIntent(intent);
        } else {
            pendingShareIntent = intent;
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String type = intent.getType();
        if (type == null) return;
        if (type.startsWith("audio/") || type.equals("application/ogg")) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                pendingImgDir = "fa_to_ar";
                handlePickedAudioUri(uri, type);
            }
        } else if (type.startsWith("image/")) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                pendingImgDir = "fa_to_ar";
                handlePickedImageUri(uri);
            }
        } else if ("application/pdf".equals(type) || type.startsWith("application/vnd.openxmlformats")) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                pendingImgDir = "fa_to_ar";
                handlePickedDocumentUri(uri, type);
            }
        } else if ("text/plain".equals(type)) {
            String txt = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null && !txt.trim().isEmpty()) {
                evalJs("window.onNativeSharedText && window.onNativeSharedText(" + JSONObject.quote(txt.trim()) + ");");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        evalJs("window.onFloatingStateChanged && window.onFloatingStateChanged(" + FloatingService.isRunning() + ");");
    }

    @Override
    public void onBackPressed() {
        if (isAiRecording) {
            stopAiVoiceQuietly();
            evalJs("window.onNativeAiVoiceState && window.onNativeAiVoiceState(false);");
            return;
        }
        if (isContinuousListening) {
            stopContinuousListeningInternal(false);
            return;
        }
        if (webView != null) {
            webView.evaluateJavascript(
                "(function(){ return window.handleAndroidBack ? window.handleAndroidBack() : false; })()",
                new android.webkit.ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (!"true".equals(value)) {
                            MainActivity.super.onBackPressed();
                        }
                    }
                }
            );
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED);
        if (requestCode == REQ_AUDIO_PERM) {
            if (granted && pendingPermLang != null) {
                startContinuousListeningInternal(pendingPermLang, pendingPermMode);
            } else {
                Toast.makeText(this, "الرجاء السماح بصلاحية المايكروفون", Toast.LENGTH_SHORT).show();
                evalJs("window.onNativeSpeechState(false, " + JSONObject.quote(listeningMode) + ");");
            }
            pendingPermLang = null;
            pendingPermMode = null;
        } else if (requestCode == REQ_FLOAT_AUDIO_PERM) {
            // Proceed to start floating bubble even if user declined mic (screen/write still work!)
            ensureOverlayAndStartFloating();
        } else if (requestCode == REQ_AI_MIC_PERM) {
            if (granted && pendingAiDir != null) {
                startAiVoiceInternal(pendingAiDir, pendingAiPTone, pendingAiAStyle);
            } else {
                Toast.makeText(this, "الرجاء السماح بصلاحية المايكروفون", Toast.LENGTH_SHORT).show();
            }
            pendingAiDir = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SPEECH_FALLBACK && resultCode == RESULT_OK && data != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                evalJs("window.onNativeSpeechFinal(" + JSONObject.quote(matches.get(0)) + "," + JSONObject.quote(listeningMode) + ");");
            }
        } else if (requestCode == REQ_OVERLAY_PERM) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                startFloatingServiceNow();
            } else {
                Toast.makeText(this, "يلزم تفعيل صلاحية «الظهور فوق التطبيقات» لتشغيل الزر العائم", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            handlePickedImageUri(data.getData());
        } else if (requestCode == REQ_CAMERA_IMAGE && resultCode == RESULT_OK) {
            final File camFile = pendingCameraFile;
            pendingCameraFile = null;
            if (camFile != null && camFile.exists() && camFile.length() > 1000) {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            FileInputStream fis = new FileInputStream(camFile);
                            ByteArrayOutputStream bos = new ByteArrayOutputStream();
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
                            fis.close();
                            try { camFile.delete(); } catch (Exception ignored) {}
                            processImageTranslation(bos.toByteArray());
                        } catch (Exception e) {
                            evalJs("window.onNativeImageError(" + JSONObject.quote("تعذّرت قراءة صورة الكاميرا: " + e.getMessage()) + ");");
                        }
                    }
                });
            } else if (data != null && data.getExtras() != null) {
                Object obj = data.getExtras().get("data");
                if (obj instanceof Bitmap) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    ((Bitmap) obj).compress(Bitmap.CompressFormat.JPEG, 92, bos);
                    processImageTranslation(bos.toByteArray());
                }
            }
        } else if (requestCode == REQ_CAMERA_IMAGE) {
            if (pendingCameraFile != null) {
                try { pendingCameraFile.delete(); } catch (Exception ignored) {}
                pendingCameraFile = null;
            }
        } else if (requestCode == REQ_PICK_AUDIO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            String mime = getContentResolver().getType(data.getData());
            handlePickedAudioUri(data.getData(), mime);
        } else if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            String mime = getContentResolver().getType(data.getData());
            handlePickedDocumentUri(data.getData(), mime);
        }
    }

    private void handlePickedDocumentUri(final Uri uri, final String mimeHint) {
        evalJs("window.onNativeDocStart && window.onNativeDocStart('جاري قراءة وترجمة الملف...');");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream is = getContentResolver().openInputStream(uri);
                    if (is == null) throw new RuntimeException("تعذّر فتح الملف");
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        bos.write(buf, 0, n);
                        if (bos.size() > 7 * 1024 * 1024) {
                            is.close();
                            throw new RuntimeException("حجم الملف أكبر من 7 ميغابايت");
                        }
                    }
                    is.close();
                    byte[] raw = bos.toByteArray();
                    String name = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : "document";
                    String lower = name.toLowerCase();

                    boolean isPdf = (raw.length >= 4 && raw[0] == '%' && raw[1] == 'P' && raw[2] == 'D' && raw[3] == 'F')
                        || "application/pdf".equals(mimeHint) || lower.endsWith(".pdf");
                    boolean isDocx = (raw.length >= 2 && raw[0] == 'P' && raw[1] == 'K')
                        && (lower.endsWith(".docx") || (mimeHint != null && mimeHint.contains("wordprocessingml")));

                    JSONObject res;
                    if (isPdf) {
                        res = AiEngine.translatePdfBytes(MainActivity.this, raw, pendingImgDir, pendingImgPTone, pendingImgStyle);
                    } else if (isDocx) {
                        String docxText = extractDocxText(raw);
                        res = AiEngine.translateLongDocument(MainActivity.this, docxText, name, pendingImgDir, pendingImgPTone, pendingImgStyle);
                    } else {
                        String txt = new String(raw, StandardCharsets.UTF_8);
                        res = AiEngine.translateLongDocument(MainActivity.this, txt, name, pendingImgDir, pendingImgPTone, pendingImgStyle);
                    }
                    evalJs("window.onNativeDocSuccess && window.onNativeDocSuccess(" + res.toString() + ");");
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "تعذّرت ترجمة الملف";
                    evalJs("window.onNativeDocError && window.onNativeDocError(" + JSONObject.quote(msg) + ");");
                }
            }
        });
    }

    /** Pure-Java DOCX text extractor (reads word/document.xml cleanly without external libraries). */
    private String extractDocxText(byte[] zipBytes) throws Exception {
        ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes));
        ZipEntry entry;
        String xml = null;
        while ((entry = zis.getNextEntry()) != null) {
            if ("word/document.xml".equals(entry.getName())) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = zis.read(buf)) != -1) out.write(buf, 0, n);
                xml = new String(out.toByteArray(), StandardCharsets.UTF_8);
                break;
            }
        }
        zis.close();
        if (xml == null || xml.isEmpty()) throw new RuntimeException("تعذّر استخراج النص من ملف Word");
        return xml
            .replaceAll("</w:p>", "\n")
            .replaceAll("<w:br[^>]*/?>", "\n")
            .replaceAll("<[^>]+>", "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replaceAll("\\n{3,}", "\n\n")
            .trim();
    }

    private void handlePickedAudioUri(final Uri uri, final String mimeHint) {
        evalJs("window.onNativeAudioStart && window.onNativeAudioStart('🎧 جاري الاستماع للتسجيل الصوتي وترجمته...');");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                File tmp = null;
                try {
                    InputStream is = getContentResolver().openInputStream(uri);
                    if (is == null) throw new RuntimeException("تعذّر فتح الملف الصوتي");
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                    is.close();
                    byte[] raw = bos.toByteArray();
                    String detectedMime = AiEngine.detectAudioMime(uri.getLastPathSegment(), mimeHint, raw);
                    String ext = "m4a";
                    if ("audio/ogg".equals(detectedMime)) ext = "ogg";
                    else if ("audio/wav".equals(detectedMime)) ext = "wav";
                    else if ("audio/mpeg".equals(detectedMime)) ext = "mp3";
                    else if ("audio/aac".equals(detectedMime)) ext = "aac";
                    else if ("audio/amr".equals(detectedMime)) ext = "amr";
                    else if ("audio/webm".equals(detectedMime)) ext = "webm";

                    tmp = new File(getCacheDir(), "shared_voice_" + System.currentTimeMillis() + "." + ext);
                    FileOutputStream fos = new FileOutputStream(tmp);
                    fos.write(raw);
                    fos.flush();
                    fos.close();

                    JSONObject res = AiEngine.translateAudioFile(MainActivity.this, tmp, detectedMime, pendingImgDir, pendingImgStyle);
                    evalJs("window.onNativeAudioSuccess && window.onNativeAudioSuccess(" + res.toString() + ");");
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "تعذرت ترجمة التسجيل الصوتي";
                    evalJs("window.onNativeAudioError && window.onNativeAudioError(" + JSONObject.quote(msg) + ");");
                } finally {
                    if (tmp != null) { try { tmp.delete(); } catch (Exception ignored) {} }
                }
            }
        });
    }

    private void handlePickedImageUri(final Uri uri) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream is = getContentResolver().openInputStream(uri);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                    is.close();
                    processImageTranslation(bos.toByteArray());
                } catch (Exception e) {
                    evalJs("window.onNativeImageError(" + JSONObject.quote("تعذّر قراءة الصورة: " + e.getMessage()) + ");");
                }
            }
        });
    }

    private void processImageTranslation(final byte[] rawBytes) {
        final byte[] previewBytes = AiEngine.compressJpeg(rawBytes, 640, 75);
        final String previewUrl = "data:image/jpeg;base64," + Base64.encodeToString(previewBytes, Base64.NO_WRAP);
        evalJs("window.onNativeImagePreview(" + JSONObject.quote(previewUrl) + ");");

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject res = AiEngine.translateImage(MainActivity.this, rawBytes, pendingImgDir, pendingImgStyle);
                    evalJs("window.onNativeImageSuccess(" + res.toString() + ");");
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "فشلت ترجمة الصورة";
                    evalJs("window.onNativeImageError(" + JSONObject.quote(msg) + ");");
                }
            }
        });
    }

    private void ensureOverlayAndStartFloating() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "فعّل خيار «الظهور فوق التطبيقات الأخرى» لتطبيق ترجمان فارسی ثم ارجع", Toast.LENGTH_LONG).show();
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_OVERLAY_PERM);
            return;
        }
        startFloatingServiceNow();
    }

    private void startFloatingServiceNow() {
        try {
            Intent svc = new Intent(this, FloatingService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                Method m = Context.class.getMethod("startForegroundService", Intent.class);
                m.invoke(this, svc);
            } else {
                startService(svc);
            }
            evalJs("window.onFloatingStateChanged && window.onFloatingStateChanged(true);");
            Toast.makeText(this, "🟢 تم تفعيل الزر العائم! يمكنك الآن فتح تيليغرام أو إنستغرام واستخدامه", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "تعذّر تشغيل الزر العائم: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        stopAiVoiceQuietly();
        destroyRecognizer();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        releasePlayer();
        executor.shutdownNow();
        super.onDestroy();
    }

    private void destroyRecognizer() {
        isContinuousListening = false;
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) {}
            speechRecognizer = null;
        }
    }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    private void evalJs(final String js) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) webView.evaluateJavascript(js, null);
            }
        });
    }

    // ---- CONTINUOUS TAP-TO-START / TAP-TO-STOP SPEECH RECOGNITION ----
    private void startContinuousListeningInternal(final String langCode, final String mode) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        pendingPermLang = langCode;
                        pendingPermMode = mode;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
                        return;
                    }
                }
                releasePlayer();
                if (tts != null) { try { tts.stop(); } catch (Exception ignored) {} }

                listeningLang = langCode != null ? langCode : "ar";
                listeningMode = mode != null ? mode : "main";

                if (!SpeechRecognizer.isRecognitionAvailable(MainActivity.this)) {
                    try {
                        Intent intent = createSpeechIntent(listeningLang);
                        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "fa".equals(listeningLang) ? "تحدث بالفارسية..." : "تحدث بالعربية...");
                        startActivityForResult(intent, REQ_SPEECH_FALLBACK);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "التعرف الصوتي غير متوفر على هذا الجهاز", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }

                destroyRecognizer();
                stopAiVoiceQuietly();
                accumulatedSpeech.setLength(0);
                speechAlternatives.setLength(0);
                lastPartialChunk = "";
                isContinuousListening = true;

                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(MainActivity.this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {}
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {}
                    @Override public void onEvent(int eventType, Bundle params) {}

                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        if (!isContinuousListening) return;
                        ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            String chunk = list.get(0).trim();
                            if (!chunk.isEmpty()) {
                                lastPartialChunk = chunk;
                                String combined = accumulatedSpeech.length() == 0 ? chunk : (accumulatedSpeech.toString() + " " + chunk);
                                evalJs("window.onNativeSpeechPartial(" + JSONObject.quote(combined) + "," + JSONObject.quote(listeningMode) + ");");
                            }
                        }
                    }

                    @Override
                    public void onResults(Bundle results) {
                        ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            String chunk = list.get(0).trim();
                            if (!chunk.isEmpty()) {
                                if (accumulatedSpeech.length() > 0) accumulatedSpeech.append(" ");
                                accumulatedSpeech.append(chunk);
                                lastPartialChunk = "";
                                // Capture Top-4 N-Best acoustic alternatives for Telegram-style contextual repair!
                                if (list.size() > 1) {
                                    if (speechAlternatives.length() > 0) speechAlternatives.append(" | ");
                                    int lim = Math.min(list.size(), 4);
                                    for (int i = 1; i < lim; i++) {
                                        String alt = list.get(i).trim();
                                        if (!alt.isEmpty() && !alt.equals(chunk)) {
                                            speechAlternatives.append(alt);
                                            if (i + 1 < lim) speechAlternatives.append(" / ");
                                        }
                                    }
                                }
                                evalJs("window.onNativeSpeechPartial(" + JSONObject.quote(accumulatedSpeech.toString()) + "," + JSONObject.quote(listeningMode) + ");");
                            }
                        }
                        if (isContinuousListening) {
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isContinuousListening && speechRecognizer != null) {
                                        try { speechRecognizer.startListening(createSpeechIntent(listeningLang)); } catch (Exception ignored) {}
                                    }
                                }
                            }, 160);
                        }
                    }

                    @Override
                    public void onError(int error) {
                        if (!isContinuousListening) return;
                        if (!lastPartialChunk.isEmpty()) {
                            if (accumulatedSpeech.length() > 0) accumulatedSpeech.append(" ");
                            accumulatedSpeech.append(lastPartialChunk);
                            lastPartialChunk = "";
                        }
                        if (error == SpeechRecognizer.ERROR_NO_MATCH
                                || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                                || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isContinuousListening && speechRecognizer != null) {
                                        try {
                                            speechRecognizer.cancel();
                                            speechRecognizer.startListening(createSpeechIntent(listeningLang));
                                        } catch (Exception ignored) {}
                                    }
                                }
                            }, 220);
                        } else {
                            stopContinuousListeningInternal(true);
                        }
                    }
                });

                evalJs("window.onNativeSpeechState(true, " + JSONObject.quote(listeningMode) + ");");
                speechRecognizer.startListening(createSpeechIntent(listeningLang));
            }
        });
    }

    private Intent createSpeechIntent(String langCode) {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String loc = "fa".equals(langCode) ? "fa-IR" : "ar-IQ";
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, loc);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, loc);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 8000L);
        return intent;
    }

    private void stopContinuousListeningInternal(final boolean triggerTranslate) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                isContinuousListening = false;
                if (!lastPartialChunk.isEmpty()) {
                    if (accumulatedSpeech.length() > 0) accumulatedSpeech.append(" ");
                    accumulatedSpeech.append(lastPartialChunk);
                    lastPartialChunk = "";
                }
                final String finalText = accumulatedSpeech.toString().trim();
                final String alts = speechAlternatives.toString().trim();
                final String mode = listeningMode;
                if (speechRecognizer != null) {
                    try { speechRecognizer.stopListening(); speechRecognizer.cancel(); speechRecognizer.destroy(); } catch (Exception ignored) {}
                    speechRecognizer = null;
                }
                evalJs("window.onNativeSpeechState(false, " + JSONObject.quote(mode) + ");");
                if (triggerTranslate && !finalText.isEmpty()) {
                    evalJs("window.onNativeSpeechFinal(" + JSONObject.quote(finalText) + "," + JSONObject.quote(mode) + "," + JSONObject.quote(alts) + ");");
                }
            }
        });
    }

    // ---- HOLISTIC FULL-SENTENCE AI MIC RECORDER (🧠 استماع AI) ----
    private void startAiVoiceInternal(final String dir, final String pTone, final String aStyle) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingAiDir = dir;
                    pendingAiPTone = pTone;
                    pendingAiAStyle = aStyle;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AI_MIC_PERM);
                    return;
                }
                destroyRecognizer();
                stopAiVoiceQuietly();
                releasePlayer();
                if (tts != null) { try { tts.stop(); } catch (Exception ignored) {} }

                aiRecDir = dir != null ? dir : "ar_to_fa";
                aiRecPTone = pTone != null ? pTone : "polite_colloquial";
                aiRecAStyle = aStyle != null ? aStyle : "iraqi";
                synchronized (aiPcmLock) {
                    aiMicPcm = new ByteArrayOutputStream();
                }
                aiLivePeak = 0;
                aiMaxPeak = 0;
                streamChunkPeak = 0;
                lastStreamPcmLen = 0;
                lastStreamCallMs = System.currentTimeMillis();
                lastSpeechDetectedMs = System.currentTimeMillis();
                aiElapsedMs = 0L;
                aiLastTickMs = System.currentTimeMillis();
                isAiPaused = false;
                liveStreamBusy.set(false);

                int minBuf = AudioRecord.getMinBufferSize(AI_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (minBuf <= 0) minBuf = 4096;
                final int bufSize = Math.max(minBuf * 2, 4096);

                int[] sources = new int[]{
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.CAMCORDER,
                    MediaRecorder.AudioSource.MIC
                };
                for (int src : sources) {
                    try {
                        AudioRecord ar = new AudioRecord(src, AI_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                        if (ar.getState() == AudioRecord.STATE_INITIALIZED) {
                            aiMicRecorder = ar;
                            break;
                        }
                        ar.release();
                    } catch (Exception ignored) {}
                }
                if (aiMicRecorder == null) {
                    Toast.makeText(MainActivity.this, "تعذّر تشغيل المايكروفون", Toast.LENGTH_SHORT).show();
                    return;
                }

                isAiRecording = true;
                try {
                    aiMicRecorder.startRecording();
                } catch (Exception e) {
                    stopAiVoiceQuietly();
                    Toast.makeText(MainActivity.this, "تعذّر بدء التسجيل", Toast.LENGTH_SHORT).show();
                    return;
                }

                aiMicThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        byte[] buf = new byte[bufSize];
                        while (isAiRecording) {
                            int n;
                            try { n = aiMicRecorder.read(buf, 0, buf.length); }
                            catch (Exception e) { break; }
                            if (n > 0) {
                                if (isAiPaused) continue;
                                synchronized (aiPcmLock) {
                                    if (aiMicPcm != null) aiMicPcm.write(buf, 0, n);
                                }
                                int peak = 0;
                                for (int i = 0; i + 1 < n; i += 2) {
                                    int s = (buf[i] & 0xFF) | (buf[i + 1] << 8);
                                    int a = s < 0 ? -s : s;
                                    if (a > peak) peak = a;
                                }
                                if (peak > aiLivePeak) aiLivePeak = peak;
                                if (peak > aiMaxPeak) aiMaxPeak = peak;
                                if (peak > streamChunkPeak) streamChunkPeak = peak;
                                if (peak >= 260) lastSpeechDetectedMs = System.currentTimeMillis();
                            } else if (n < 0) break;
                        }
                    }
                });
                aiMicThread.start();

                evalJs("window.onNativeAiVoiceState && window.onNativeAiVoiceState(true, false);");
                mainHandler.removeCallbacks(aiMeterTick);
                mainHandler.postDelayed(aiMeterTick, 140);
            }
        });
    }

    private void toggleAiVoicePauseInternal() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!isAiRecording) return;
                isAiPaused = !isAiPaused;
                aiLastTickMs = System.currentTimeMillis();
                if (isAiPaused) {
                    // Trigger an immediate context-corrected snapshot when user pauses!
                    triggerLiveStreamSnapshot(true);
                }
                evalJs("window.onNativeAiVoiceState && window.onNativeAiVoiceState(true, " + isAiPaused + ");");
            }
        });
    }

    private void cancelAiVoiceInternal() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                stopAiVoiceQuietly();
                synchronized (aiPcmLock) { aiMicPcm = null; }
                evalJs("window.onNativeAiVoiceState && window.onNativeAiVoiceState(false, false);");
            }
        });
    }

    private void stopAiVoiceAndTranslate() {
        mainHandler.removeCallbacks(aiMeterTick);
        final int peak = aiMaxPeak;
        final String dir = aiRecDir;
        final String pTone = aiRecPTone;
        final String aStyle = aiRecAStyle;
        stopAiVoiceQuietly();
        evalJs("window.onNativeAiVoiceState && window.onNativeAiVoiceState(false, false);");

        final byte[] rawPcm;
        synchronized (aiPcmLock) {
            rawPcm = aiMicPcm != null ? aiMicPcm.toByteArray() : new byte[0];
            aiMicPcm = null;
        }

        if (rawPcm.length < 3200 || peak < 160) {
            evalJs("window.onNativeAiVoiceError && window.onNativeAiVoiceError('لم يُسمع صوت واضح — تحدّث بصوت أوضح ثم اضغط إيقاف');");
            return;
        }

        evalJs("window.onNativeAiVoiceProcessing && window.onNativeAiVoiceProcessing();");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                File outFile = null;
                try {
                    byte[] cleanPcm = AudioDsp.trimAndNormalizePcm(rawPcm, AI_SAMPLE_RATE);
                    if (cleanPcm.length < 3200) {
                        evalJs("window.onNativeAiVoiceError && window.onNativeAiVoiceError('التسجيل قصير جداً أو صامت');");
                        return;
                    }
                    String[] mimeOut = new String[]{"audio/mp4"};
                    outFile = AudioDsp.writeCompactAudio(getCacheDir(), "ai_mic", cleanPcm, AI_SAMPLE_RATE, mimeOut);
                    JSONObject res = AiEngine.translateAudioFile(MainActivity.this, outFile, mimeOut[0], dir, pTone, aStyle);
                    evalJs("window.onNativeAiVoiceResult && window.onNativeAiVoiceResult(" + res.toString() + ");");
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "تعذّرت ترجمة الصوت";
                    evalJs("window.onNativeAiVoiceError && window.onNativeAiVoiceError(" + JSONObject.quote(msg) + ");");
                } finally {
                    if (outFile != null) { try { outFile.delete(); } catch (Exception ignored) {} }
                }
            }
        });
    }

    private void stopAiVoiceQuietly() {
        isAiRecording = false;
        mainHandler.removeCallbacks(aiMeterTick);
        if (aiMicRecorder != null) {
            try { aiMicRecorder.stop(); } catch (Exception ignored) {}
        }
        if (aiMicThread != null) {
            try { aiMicThread.join(400); } catch (Exception ignored) {}
            aiMicThread = null;
        }
        if (aiMicRecorder != null) {
            try { aiMicRecorder.release(); } catch (Exception ignored) {}
            aiMicRecorder = null;
        }
    }

    // ---- 4-TIER LAZY TTS PLAYBACK WITH LOCAL OFFLINE CACHE & 0.75x SHADOWING SPEED ----
    private String hashTtsKey(String text, String langCode) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest((langCode + "|" + text.trim()).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", dig[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf((langCode + "|" + text).hashCode());
        }
    }

    private File getTtsCacheDir() {
        File dir = new File(getCacheDir(), "tts_cache");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private File findCachedTtsFile(String keyHash) {
        File dir = getTtsCacheDir();
        File mp3 = new File(dir, keyHash + ".mp3");
        if (mp3.exists() && mp3.length() > 400) return mp3;
        File wav = new File(dir, keyHash + ".wav");
        if (wav.exists() && wav.length() > 400) return wav;
        return null;
    }

    private void pruneTtsCache(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null || files.length <= 60) return;
            java.util.Arrays.sort(files, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
            });
            for (int i = 0; i < files.length - 50; i++) {
                try { files[i].delete(); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    private void playAudioFile(final File file, final float rate) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    releasePlayer();
                    MediaPlayer mp = new MediaPlayer();
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        mp.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                    } else {
                        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                    }
                    mp.setDataSource(file.getAbsolutePath());
                    mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                        @Override public void onPrepared(MediaPlayer player) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Math.abs(rate - 1.0f) > 0.03f) {
                                try {
                                    PlaybackParams params = player.getPlaybackParams();
                                    params.setSpeed(Math.max(0.5f, Math.min(1.5f, rate)));
                                    player.setPlaybackParams(params);
                                } catch (Exception ignored) {}
                            }
                            player.start();
                        }
                    });
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        @Override public void onCompletion(MediaPlayer player) { releasePlayer(); }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        @Override public boolean onError(MediaPlayer player, int w, int e) { releasePlayer(); return true; }
                    });
                    mp.prepareAsync();
                    mediaPlayer = mp;
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "تعذّر تشغيل الصوت", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void playAudioBytes(final byte[] audioBytes, final String ext, final String cacheKeyHash, final float rate) throws Exception {
        File dir = getTtsCacheDir();
        final File out = cacheKeyHash != null ? new File(dir, cacheKeyHash + "." + ext) : new File(getCacheDir(), "tts_play." + ext);
        FileOutputStream fos = new FileOutputStream(out);
        fos.write(audioBytes);
        fos.flush();
        fos.close();
        if (cacheKeyHash != null) pruneTtsCache(dir);
        playAudioFile(out, rate);
    }

    private boolean tryGeminiTts(String text, String langCode, String geminiKey, String cacheHash, float rate) {
        String[] models = new String[]{"gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts"};
        for (String m : models) {
            try {
                String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                String promptText = "gemini-2.5-flash-preview-tts".equals(m)
                    ? (("fa".equals(langCode) ? "Read naturally in Tehrani Persian: " : "Read naturally in Iraqi Arabic: ") + text)
                    : text;
                JSONObject body = new JSONObject();
                body.put("contents", new JSONArray().put(new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", promptText)))));
                JSONObject gc = new JSONObject();
                gc.put("responseModalities", new JSONArray().put("AUDIO"));
                gc.put("speechConfig", new JSONObject().put("voiceConfig", new JSONObject().put("prebuiltVoiceConfig", new JSONObject().put("voiceName", "Puck"))));
                body.put("generationConfig", gc);

                String resp = AiEngine.httpPostJson(url, body.toString(), null);
                JSONObject r = new JSONObject(resp);
                String b64 = r.getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getJSONObject("inlineData").getString("data");
                byte[] raw = Base64.decode(b64, Base64.DEFAULT);
                boolean isWav = raw.length > 4 && raw[0] == 'R' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == 'F';
                playAudioBytes(isWav ? raw : AudioDsp.wrapPcmAsWav(raw, 24000), "wav", cacheHash, rate);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private boolean tryDownloadHttpMp3(String urlStr, String cacheHash, float rate) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Referer", "https://translate.google.com/");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            if (conn.getResponseCode() != 200) { conn.disconnect(); return false; }
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            conn.disconnect();
            byte[] mp3 = bos.toByteArray();
            if (mp3.length < 400) return false;
            playAudioBytes(mp3, "mp3", cacheHash, rate);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void speakReliable(final String text, final String langCode, final float rawRate) {
        if (text == null || text.trim().isEmpty()) return;
        final float rate = rawRate > 0.4f && rawRate <= 1.6f ? rawRate : 1.0f;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                String cleanText = text.trim();
                String cacheHash = hashTtsKey(cleanText, langCode);
                File cached = findCachedTtsFile(cacheHash);
                if (cached != null) {
                    cached.setLastModified(System.currentTimeMillis());
                    playAudioFile(cached, rate);
                    return;
                }

                SharedPreferences p = AiEngine.prefs(MainActivity.this);
                String serverUrl = p.getString("serverUrl", "").trim();

                if (!serverUrl.isEmpty()) {
                    try {
                        String ep = serverUrl.endsWith("/") ? serverUrl + "api/tts" : serverUrl + "/api/tts";
                        JSONObject body = new JSONObject();
                        body.put("text", cleanText);
                        body.put("lang", langCode);
                        byte[] mp3 = AiEngine.httpPostBytes(ep, body.toString());
                        if (mp3 != null && mp3.length > 500) {
                            playAudioBytes(mp3, "mp3", cacheHash, rate);
                            return;
                        }
                    } catch (Exception ignored) {}
                }

                List<String> gemKeys = AiEngine.getOrderedKeys(MainActivity.this, "geminiKey");
                for (String gk : gemKeys) {
                    if (tryGeminiTts(cleanText, langCode, gk, cacheHash, rate)) return;
                }

                Locale loc = "fa".equals(langCode) ? new Locale("fa", "IR") : new Locale("ar");
                if (ttsReady && tts != null) {
                    if (tts.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) {
                        tts.setLanguage(loc);
                        tts.setSpeechRate(0.95f * rate);
                        if (tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, "utt_" + System.currentTimeMillis()) == TextToSpeech.SUCCESS) return;
                    }
                }

                try {
                    String trimmed = cleanText.length() > 180 ? cleanText.substring(0, 180) : cleanText;
                    String tl = "fa".equals(langCode) ? "fa" : "ar";
                    String url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl="
                        + tl + "&q=" + URLEncoder.encode(trimmed, "UTF-8");
                    if (tryDownloadHttpMp3(url, cacheHash, rate)) return;
                } catch (Exception ignored) {}

                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(MainActivity.this, "تعذّر تشغيل الصوت — تأكد من الإنترنت", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    public class AndroidBridge {

        @JavascriptInterface
        public String getConfig() {
            try {
                SharedPreferences p = AiEngine.prefs(MainActivity.this);
                JSONObject obj = new JSONObject();
                obj.put("geminiKey", KeyVault.getSecret(MainActivity.this, "geminiKey"));
                obj.put("groqKey", KeyVault.getSecret(MainActivity.this, "groqKey"));
                obj.put("deepgramKey", KeyVault.getSecret(MainActivity.this, "deepgramKey"));
                obj.put("cerebrasKey", KeyVault.getSecret(MainActivity.this, "cerebrasKey"));
                obj.put("openrouterKey", KeyVault.getSecret(MainActivity.this, "openrouterKey"));
                obj.put("serverUrl", p.getString("serverUrl", ""));
                obj.put("dark", p.getBoolean("dark", false));
                return obj.toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface
        public void saveConfig(String jsonStr) {
            try {
                JSONObject obj = new JSONObject(jsonStr);
                if (obj.has("geminiKey")) KeyVault.putSecret(MainActivity.this, "geminiKey", obj.optString("geminiKey", ""));
                if (obj.has("groqKey")) KeyVault.putSecret(MainActivity.this, "groqKey", obj.optString("groqKey", ""));
                if (obj.has("deepgramKey")) KeyVault.putSecret(MainActivity.this, "deepgramKey", obj.optString("deepgramKey", ""));
                if (obj.has("cerebrasKey")) KeyVault.putSecret(MainActivity.this, "cerebrasKey", obj.optString("cerebrasKey", ""));
                if (obj.has("openrouterKey")) KeyVault.putSecret(MainActivity.this, "openrouterKey", obj.optString("openrouterKey", ""));
                SharedPreferences.Editor ed = AiEngine.prefs(MainActivity.this).edit();
                if (obj.has("serverUrl")) ed.putString("serverUrl", obj.optString("serverUrl", "").trim());
                if (obj.has("dark")) ed.putBoolean("dark", obj.optBoolean("dark", false));
                ed.apply();
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void setThemeColors(final boolean dark) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        Window w = getWindow();
                        w.setStatusBarColor(Color.parseColor(dark ? "#000000" : "#F5F9FB"));
                        w.setNavigationBarColor(Color.parseColor(dark ? "#000000" : "#F5F9FB"));
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            View decor = w.getDecorView();
                            int flags = decor.getSystemUiVisibility();
                            if (dark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                            else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                            decor.setSystemUiVisibility(flags);
                        }
                    }
                }
            });
        }

        @JavascriptInterface
        public String getClipboardText() {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
                    return cs != null ? cs.toString() : "";
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public void haptic() {
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    if (webView != null) webView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                }
            });
        }

        @JavascriptInterface
        public void copyText(final String text) {
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("translation", text));
                }
            });
        }

        @JavascriptInterface
        public void shareText(final String text) {
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "مشاركة الترجمة"));
                }
            });
        }

        @JavascriptInterface
        public void toggleVoiceInput(final String langCode, final String mode) {
            if (isContinuousListening) stopContinuousListeningInternal(true);
            else startContinuousListeningInternal(langCode, mode);
        }

        @JavascriptInterface
        public void stopVoiceInput(final boolean triggerTranslate) {
            stopContinuousListeningInternal(triggerTranslate);
        }

        @JavascriptInterface
        public void speak(final String text, final String langCode) {
            speakReliable(text, langCode, 1.0f);
        }

        @JavascriptInterface
        public void speakWithRate(final String text, final String langCode, final float rate) {
            speakReliable(text, langCode, rate);
        }

        @JavascriptInterface
        public void pickGalleryImage(final String direction, final String arabicStyle) {
            pendingImgDir = direction != null ? direction : "fa_to_ar";
            pendingImgStyle = arabicStyle != null ? arabicStyle : "iraqi";
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.setType("image/*");
                    startActivityForResult(Intent.createChooser(i, "اختر صورة للترجمة"), REQ_PICK_IMAGE);
                }
            });
        }

        @JavascriptInterface
        public void captureCameraImage(final String direction, final String arabicStyle) {
            pendingImgDir = direction != null ? direction : "fa_to_ar";
            pendingImgStyle = arabicStyle != null ? arabicStyle : "iraqi";
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    try {
                        File dir = CameraFileProvider.getCaptureDir(MainActivity.this);
                        File outFile = new File(dir, "cam_" + System.currentTimeMillis() + ".jpg");
                        pendingCameraFile = outFile;
                        Uri uri = CameraFileProvider.createCaptureUri(MainActivity.this, outFile);
                        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        startActivityForResult(i, REQ_CAMERA_IMAGE);
                    } catch (Exception e) {
                        pendingCameraFile = null;
                        Toast.makeText(MainActivity.this, "تعذّر فتح الكاميرا", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void openUrl(final String urlStr) {
            if (urlStr == null || urlStr.trim().isEmpty()) return;
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(urlStr.trim()));
                        startActivity(i);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "تعذّر فتح الرابط", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickDocumentFile(final String direction, final String persianTone, final String arabicStyle) {
            pendingImgDir = direction != null ? direction : "fa_to_ar";
            pendingImgPTone = persianTone != null ? persianTone : "polite_colloquial";
            pendingImgStyle = arabicStyle != null ? arabicStyle : "iraqi";
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("*/*");
                        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                            "application/pdf",
                            "text/plain",
                            "text/*",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        });
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(Intent.createChooser(i, "اختر ملف للترجمة (PDF / Word / TXT / SRT)"), REQ_PICK_FILE);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "تعذّر فتح مدير الملفات", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickAudioFile(final String direction, final String arabicStyle) {
            pendingImgDir = direction != null ? direction : "fa_to_ar";
            pendingImgStyle = arabicStyle != null ? arabicStyle : "iraqi";
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("audio/*");
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(Intent.createChooser(i, "اختر تسجيل صوتي أو بصمة (.ogg / .mp3 / .m4a)"), REQ_PICK_AUDIO);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "تعذّر فتح مدير الملفات", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public boolean isFloatingRunning() {
            return FloatingService.isRunning();
        }

        @JavascriptInterface
        public void toggleFloatingBubble() {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (FloatingService.isRunning()) {
                        stopService(new Intent(MainActivity.this, FloatingService.class));
                        evalJs("window.onFloatingStateChanged && window.onFloatingStateChanged(false);");
                        Toast.makeText(MainActivity.this, "تم إيقاف الزر العائم", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    // Ask RECORD_AUDIO first so the floating audio/Reels listener works right away!
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                            && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_FLOAT_AUDIO_PERM);
                        return;
                    }
                    ensureOverlayAndStartFloating();
                }
            });
        }

        @JavascriptInterface
        public void toggleAiVoiceListen(final String direction, final String persianTone, final String arabicStyle) {
            if (isAiRecording) stopAiVoiceAndTranslate();
            else startAiVoiceInternal(direction, persianTone, arabicStyle);
        }

        @JavascriptInterface
        public void toggleAiVoicePause() {
            toggleAiVoicePauseInternal();
        }

        @JavascriptInterface
        public void cancelAiVoice() {
            cancelAiVoiceInternal();
        }

        @JavascriptInterface
        public void translateAsync(final String reqId, final String text, final String direction, final String persianTone, final String arabicStyle) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject result = AiEngine.translateText(MainActivity.this, text, direction, persianTone, arabicStyle, false, null);
                        evalJs("window.onNativeTranslateSuccess(" + JSONObject.quote(reqId) + "," + result.toString() + ");");
                    } catch (Exception e) {
                        String msg = e.getMessage() != null ? e.getMessage() : "تعذّر الاتصال بالإنترنت";
                        evalJs("window.onNativeTranslateError(" + JSONObject.quote(reqId) + "," + JSONObject.quote(msg) + ");");
                    }
                }
            });
        }

        @JavascriptInterface
        public void translateSpeechAsync(final String reqId, final String text, final String alternatives, final String direction, final String persianTone, final String arabicStyle) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject result = AiEngine.translateText(MainActivity.this, text, direction, persianTone, arabicStyle, true, alternatives);
                        evalJs("window.onNativeTranslateSuccess(" + JSONObject.quote(reqId) + "," + result.toString() + ");");
                    } catch (Exception e) {
                        String msg = e.getMessage() != null ? e.getMessage() : "تعذّر الاتصال بالإنترنت";
                        evalJs("window.onNativeTranslateError(" + JSONObject.quote(reqId) + "," + JSONObject.quote(msg) + ");");
                    }
                }
            });
        }
    }
}
