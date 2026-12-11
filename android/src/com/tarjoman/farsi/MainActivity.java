package com.tarjoman.farsi;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_AUDIO_PERM = 9101;
    private static final int REQ_SPEECH_FALLBACK = 9001;
    private static final String PREFS_NAME = "tarjoman_farsi_prefs";

    private WebView webView;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private MediaPlayer mediaPlayer;

    // Continuous Tap-to-Start / Tap-to-Stop Speech Recognition state!
    private SpeechRecognizer speechRecognizer;
    private boolean isContinuousListening = false;
    private String listeningLang = "ar";
    private String listeningMode = "main";
    private final StringBuilder accumulatedSpeech = new StringBuilder();
    private String lastPartialChunk = "";
    private String pendingPermLang = null;
    private String pendingPermMode = null;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final String SYSTEM_AR_TO_FA =
        "أنت مترجم خبير ثنائي اللغة (عربي وفارسي إيراني محلي) متخصص في الترجمة من العربية (فصحى أو عراقية أو أي لهجة) " +
        "إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای تهرانی) كما يتحدث الناس فعلاً في الشارع والسوق.\n" +
        "استخدم دائماً صيغ الفارسية المحكية (مثل: می‌خوام، می‌رم، چطوری، این چنده، نمیشه، بریم، مرسی، دستت درد نکنه).\n" +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة بالفارسية العامية\",\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة بوضوح\"," +
        "\"pronunciation_lat\":\"النطق بحروف لاتينية سهلة\",\"formal_alt\":\"المقابل بالفارسية الرسمية\",\"note\":\"ملاحظة عربية قصيرة\"}";

    private static final String SYSTEM_FA_TO_AR =
        "أنت مترجم خبير ثنائي اللغة تفهم كل أنواع الفارسية: العامية الإيرانية المحكية، الأمثال الشعبية، الرسمية والأدبية، وحتى الـ Pinglish.\n" +
        "ترجم بدقة وسلاسة إلى العربية حسب الأسلوب المطلوب (iraqi = لهجة عراقية بغدادية طبيعية، msa = عربية فصحى سلسة).\n" +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة العربية\",\"detected_register\":\"نوع النص الفارسي\"," +
        "\"persian_clean\":\"النص الفارسي بالخط الفارسي السليم\",\"alt_translation\":\"الترجمة بالأسلوب البديل\",\"note\":\"شرح قصير لأي مصطلح أو مثل\"}";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#F5F3EB"));
        setContentView(webView);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setTextZoom(100);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = (status == TextToSpeech.SUCCESS);
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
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
        if (requestCode == REQ_AUDIO_PERM) {
            if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingPermLang != null) {
                    startContinuousListeningInternal(pendingPermLang, pendingPermMode);
                }
            } else {
                Toast.makeText(this, "الرجاء السماح بصلاحية المايكروفون لاستخدام الصوت", Toast.LENGTH_SHORT).show();
                evalJs("window.onNativeSpeechState(false, " + JSONObject.quote(listeningMode) + ");");
            }
            pendingPermLang = null;
            pendingPermMode = null;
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
        }
    }

    @Override
    protected void onDestroy() {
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
            try {
                speechRecognizer.cancel();
                speechRecognizer.destroy();
            } catch (Exception ignored) {}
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
                if (webView != null) {
                    webView.evaluateJavascript(js, null);
                }
            }
        });
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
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

                // Stop any playing audio so mic doesn't hear TTS
                releasePlayer();
                if (tts != null) {
                    try { tts.stop(); } catch (Exception ignored) {}
                }

                listeningLang = langCode != null ? langCode : "ar";
                listeningMode = mode != null ? mode : "main";

                if (!SpeechRecognizer.isRecognitionAvailable(MainActivity.this)) {
                    // Fallback to system dialog with long silence timeout
                    launchModalSpeechFallback(listeningLang);
                    return;
                }

                destroyRecognizer();
                accumulatedSpeech.setLength(0);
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
                                String combined = buildCombinedSpeech(chunk);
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
                                evalJs("window.onNativeSpeechPartial(" + JSONObject.quote(accumulatedSpeech.toString()) + "," + JSONObject.quote(listeningMode) + ");");
                            }
                        }
                        // KEY FIX: If user hasn't tapped STOP yet, seamlessly keep listening after any pause!
                        if (isContinuousListening) {
                            mainHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isContinuousListening && speechRecognizer != null) {
                                        try {
                                            speechRecognizer.startListening(createSpeechIntent(listeningLang));
                                        } catch (Exception ignored) {}
                                    }
                                }
                            }, 160);
                        }
                    }

                    @Override
                    public void onError(int error) {
                        if (!isContinuousListening) return;
                        // Commit any partial chunk before restarting after silence timeout
                        if (!lastPartialChunk.isEmpty()) {
                            if (accumulatedSpeech.length() > 0) accumulatedSpeech.append(" ");
                            accumulatedSpeech.append(lastPartialChunk);
                            lastPartialChunk = "";
                        }
                        // Auto-restart on silence/no-match/busy so a 1-second pause NEVER ends the recording!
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
                            // Fatal error (e.g. no network): stop cleanly & keep whatever was captured
                            stopContinuousListeningInternal(true);
                        }
                    }
                });

                evalJs("window.onNativeSpeechState(true, " + JSONObject.quote(listeningMode) + ");");
                speechRecognizer.startListening(createSpeechIntent(listeningLang));
            }
        });
    }

    private String buildCombinedSpeech(String currentPartial) {
        if (accumulatedSpeech.length() == 0) return currentPartial;
        if (currentPartial.isEmpty()) return accumulatedSpeech.toString();
        return accumulatedSpeech.toString() + " " + currentPartial;
    }

    private Intent createSpeechIntent(String langCode) {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String loc = "fa".equals(langCode) ? "fa-IR" : "ar-IQ";
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, loc);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, loc);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 8000L);
        return intent;
    }

    private void launchModalSpeechFallback(String langCode) {
        try {
            Intent intent = createSpeechIntent(langCode);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "fa".equals(langCode) ? "تحدث بالفارسية..." : "تحدث بالعربية...");
            startActivityForResult(intent, REQ_SPEECH_FALLBACK);
        } catch (Exception e) {
            Toast.makeText(this, "خدمة التعرف الصوتي غير متوفرة على هذا الجهاز", Toast.LENGTH_SHORT).show();
        }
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
                final String mode = listeningMode;
                if (speechRecognizer != null) {
                    try {
                        speechRecognizer.stopListening();
                        speechRecognizer.cancel();
                        speechRecognizer.destroy();
                    } catch (Exception ignored) {}
                    speechRecognizer = null;
                }
                evalJs("window.onNativeSpeechState(false, " + JSONObject.quote(mode) + ");");
                if (triggerTranslate && !finalText.isEmpty()) {
                    evalJs("window.onNativeSpeechFinal(" + JSONObject.quote(finalText) + "," + JSONObject.quote(mode) + ");");
                }
            }
        });
    }

    // ---- ROCK-SOLID 4-TIER TTS PLAYBACK (LOCAL CACHED AUDIO -> MEDIAPLAYER!) ----
    private void playAudioBytes(final byte[] audioBytes, final String ext) throws Exception {
        final File out = new File(getCacheDir(), "tts_play." + ext);
        FileOutputStream fos = new FileOutputStream(out);
        fos.write(audioBytes);
        fos.flush();
        fos.close();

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
                    mp.setDataSource(out.getAbsolutePath());
                    mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                        @Override
                        public void onPrepared(MediaPlayer player) {
                            player.start();
                        }
                    });
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        @Override
                        public void onCompletion(MediaPlayer player) {
                            releasePlayer();
                        }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        @Override
                        public boolean onError(MediaPlayer player, int what, int extra) {
                            releasePlayer();
                            return true;
                        }
                    });
                    mp.prepareAsync();
                    mediaPlayer = mp;
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "تعذّر تشغيل الصوت", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private byte[] wrapPcmAsWav(byte[] pcm, int sampleRate) {
        int totalDataLen = pcm.length + 36;
        int byteRate = sampleRate * 2;
        byte[] header = new byte[44];
        header[0]='R'; header[1]='I'; header[2]='F'; header[3]='F';
        header[4]=(byte)(totalDataLen & 0xff); header[5]=(byte)((totalDataLen>>8)&0xff);
        header[6]=(byte)((totalDataLen>>16)&0xff); header[7]=(byte)((totalDataLen>>24)&0xff);
        header[8]='W'; header[9]='A'; header[10]='V'; header[11]='E';
        header[12]='f'; header[13]='m'; header[14]='t'; header[15]=' ';
        header[16]=16; header[17]=0; header[18]=0; header[19]=0;
        header[20]=1; header[21]=0; header[22]=1; header[23]=0;
        header[24]=(byte)(sampleRate&0xff); header[25]=(byte)((sampleRate>>8)&0xff);
        header[26]=(byte)((sampleRate>>16)&0xff); header[27]=(byte)((sampleRate>>24)&0xff);
        header[28]=(byte)(byteRate&0xff); header[29]=(byte)((byteRate>>8)&0xff);
        header[30]=(byte)((byteRate>>16)&0xff); header[31]=(byte)((byteRate>>24)&0xff);
        header[32]=2; header[33]=0; header[34]=16; header[35]=0;
        header[36]='d'; header[37]='a'; header[38]='t'; header[39]='a';
        header[40]=(byte)(pcm.length&0xff); header[41]=(byte)((pcm.length>>8)&0xff);
        header[42]=(byte)((pcm.length>>16)&0xff); header[43]=(byte)((pcm.length>>24)&0xff);
        byte[] wav = new byte[44 + pcm.length];
        System.arraycopy(header, 0, wav, 0, 44);
        System.arraycopy(pcm, 0, wav, 44, pcm.length);
        return wav;
    }

    private boolean tryGeminiTts(String text, String langCode, String geminiKey) {
        String[] models = new String[]{"gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts"};
        for (String m : models) {
            try {
                String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                String promptText = "gemini-2.5-flash-preview-tts".equals(m)
                    ? (("fa".equals(langCode) ? "Read naturally in Tehrani Persian: " : "Read naturally in Iraqi Arabic: ") + text)
                    : text;
                JSONObject body = new JSONObject();
                JSONArray contents = new JSONArray();
                JSONObject c = new JSONObject();
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("text", promptText));
                c.put("parts", parts);
                contents.put(c);
                body.put("contents", contents);

                JSONObject gc = new JSONObject();
                JSONArray mods = new JSONArray();
                mods.put("AUDIO");
                gc.put("responseModalities", mods);
                JSONObject sc = new JSONObject();
                JSONObject vc = new JSONObject();
                vc.put("prebuiltVoiceConfig", new JSONObject().put("voiceName", "Puck"));
                sc.put("voiceConfig", vc);
                gc.put("speechConfig", sc);
                body.put("generationConfig", gc);

                String resp = httpPostJson(url, body.toString(), null);
                JSONObject r = new JSONObject(resp);
                String b64 = r.getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getJSONObject("inlineData").getString("data");
                byte[] raw = Base64.decode(b64, Base64.DEFAULT);
                boolean isWav = raw.length > 4 && raw[0] == 'R' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == 'F';
                playAudioBytes(isWav ? raw : wrapPcmAsWav(raw, 24000), "wav");
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private boolean tryDownloadHttpMp3(String urlStr) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
            conn.setRequestProperty("Referer", "https://translate.google.com/");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            if (conn.getResponseCode() != 200) {
                conn.disconnect();
                return false;
            }
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            conn.disconnect();
            byte[] mp3 = bos.toByteArray();
            if (mp3.length < 400) return false;
            playAudioBytes(mp3, "mp3");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void speakReliable(final String text, final String langCode) {
        if (text == null || text.trim().isEmpty()) return;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                SharedPreferences p = prefs();
                String serverUrl = p.getString("serverUrl", "").trim();
                String geminiKey = p.getString("geminiKey", "").trim();

                // 1. Custom Backend /api/tts (true Edge fa-IR-FaridNeural & ar-IQ-BasselNeural!)
                if (!serverUrl.isEmpty()) {
                    try {
                        String ep = serverUrl.endsWith("/") ? serverUrl + "api/tts" : serverUrl + "/api/tts";
                        JSONObject body = new JSONObject();
                        body.put("text", text);
                        body.put("lang", langCode);
                        byte[] mp3 = httpPostBytes(ep, body.toString());
                        if (mp3 != null && mp3.length > 500) {
                            playAudioBytes(mp3, "mp3");
                            return;
                        }
                    } catch (Exception ignored) {}
                }

                // 2. Gemini Native Audio TTS (human-grade Tehrani Persian & Iraqi Arabic when Gemini key is set!)
                if (!geminiKey.isEmpty() && tryGeminiTts(text, langCode, geminiKey)) {
                    return;
                }

                // 3. Native Android TextToSpeech if exact Persian/Arabic voice is actually installed on device
                Locale loc = "fa".equals(langCode) ? new Locale("fa", "IR") : new Locale("ar");
                if (ttsReady && tts != null) {
                    int avail = tts.isLanguageAvailable(loc);
                    if (avail >= TextToSpeech.LANG_AVAILABLE) {
                        tts.setLanguage(loc);
                        tts.setSpeechRate(0.95f);
                        int res = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "utt_" + System.currentTimeMillis());
                        if (res == TextToSpeech.SUCCESS) return;
                    }
                }

                // 4. Guaranteed Local-Cached MP3 Download Fallback (works on EVERY phone with ZERO API key!)
                // Note: Google translate_tts supports tl=ar (Arabic) and tl=ur (Urdu, which shares پ چ ژ گ with Persian!),
                // whereas tl=fa returns HTTP 400. Downloading via HttpURLConnection with browser User-Agent into cache fixes MediaPlayer!
                try {
                    String trimmed = text.length() > 180 ? text.substring(0, 180) : text;
                    String tl = "fa".equals(langCode) ? "ur" : "ar";
                    String url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl="
                        + tl + "&q=" + URLEncoder.encode(trimmed, "UTF-8");
                    if (tryDownloadHttpMp3(url)) return;
                } catch (Exception ignored) {}

                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this, "تعذّر تشغيل الصوت — تأكد من الاتصال بالإنترنت", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    public class AndroidBridge {

        @JavascriptInterface
        public String getConfig() {
            try {
                SharedPreferences p = prefs();
                JSONObject obj = new JSONObject();
                obj.put("geminiKey", p.getString("geminiKey", ""));
                obj.put("groqKey", p.getString("groqKey", ""));
                obj.put("serverUrl", p.getString("serverUrl", ""));
                obj.put("dark", p.getBoolean("dark", false));
                return obj.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void saveConfig(String jsonStr) {
            try {
                JSONObject obj = new JSONObject(jsonStr);
                SharedPreferences.Editor ed = prefs().edit();
                if (obj.has("geminiKey")) ed.putString("geminiKey", obj.optString("geminiKey", "").trim());
                if (obj.has("groqKey")) ed.putString("groqKey", obj.optString("groqKey", "").trim());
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
                        w.setStatusBarColor(Color.parseColor(dark ? "#0D1518" : "#0B6B5C"));
                        w.setNavigationBarColor(Color.parseColor(dark ? "#131E23" : "#FFFFFF"));
                    }
                }
            });
        }

        @JavascriptInterface
        public void haptic() {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (webView != null) {
                        webView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                }
            });
        }

        @JavascriptInterface
        public void copyText(final String text) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("translation", text));
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareText(final String text) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "مشاركة الترجمة"));
                }
            });
        }

        @JavascriptInterface
        public void toggleVoiceInput(final String langCode, final String mode) {
            if (isContinuousListening) {
                stopContinuousListeningInternal(true);
            } else {
                startContinuousListeningInternal(langCode, mode);
            }
        }

        @JavascriptInterface
        public void stopVoiceInput(final boolean triggerTranslate) {
            stopContinuousListeningInternal(triggerTranslate);
        }

        @JavascriptInterface
        public void speak(final String text, final String langCode) {
            speakReliable(text, langCode);
        }

        @JavascriptInterface
        public void translateAsync(final String reqId, final String text, final String direction, final String persianTone, final String arabicStyle) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject result = performTranslation(text, direction, persianTone, arabicStyle);
                        evalJs("window.onNativeTranslateSuccess(" + JSONObject.quote(reqId) + "," + result.toString() + ");");
                    } catch (Exception e) {
                        String msg = e.getMessage() != null ? e.getMessage() : "تعذّر الاتصال بالإنترنت";
                        evalJs("window.onNativeTranslateError(" + JSONObject.quote(reqId) + "," + JSONObject.quote(msg) + ");");
                    }
                }
            });
        }
    }

    private JSONObject performTranslation(String text, String direction, String persianTone, String arabicStyle) throws Exception {
        SharedPreferences p = prefs();
        String serverUrl = p.getString("serverUrl", "").trim();
        String geminiKey = p.getString("geminiKey", "").trim();
        String groqKey = p.getString("groqKey", "").trim();

        if (!serverUrl.isEmpty()) {
            try {
                String endpoint = serverUrl.endsWith("/") ? serverUrl + "api/translate" : serverUrl + "/api/translate";
                JSONObject req = new JSONObject();
                req.put("text", text);
                req.put("direction", direction);
                req.put("persian_tone", persianTone);
                req.put("arabic_style", arabicStyle);
                String resp = httpPostJson(endpoint, req.toString(), null);
                JSONObject obj = new JSONObject(resp);
                if (obj.has("translation")) {
                    obj.put("mode", "server");
                    return obj;
                }
            } catch (Exception ignored) {}
        }

        String sysPrompt = "ar_to_fa".equals(direction) ? SYSTEM_AR_TO_FA : SYSTEM_FA_TO_AR;
        String userMsg;
        if ("ar_to_fa".equals(direction)) {
            String toneHint = "casual".equals(persianTone)
                ? "عامية إيرانية ودودة (مع الأصدقاء والشباب)"
                : "عامية إيرانية مهذبة (بصيغة شما، للسوق والغرباء)";
            userMsg = "درجة الأسلوب المطلوب: " + toneHint + "\nالنص العربي للترجمة:\n" + text;
        } else {
            String styleHint = "iraqi".equals(arabicStyle)
                ? "iraqi (لهجة عراقية بغدادية طبيعية)"
                : "msa (عربية فصحى سلسة وطبيعية)";
            userMsg = "الأسلوب العربي المطلوب: " + styleHint + "\nالنص الفارسي للترجمة:\n" + text;
        }

        if (!geminiKey.isEmpty()) {
            String[] gemModels = new String[]{"gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-2.5-flash"};
            for (String m : gemModels) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                    JSONObject body = new JSONObject();
                    JSONObject sys = new JSONObject();
                    JSONArray sysParts = new JSONArray();
                    sysParts.put(new JSONObject().put("text", sysPrompt));
                    sys.put("parts", sysParts);
                    body.put("systemInstruction", sys);

                    JSONArray contents = new JSONArray();
                    JSONObject c = new JSONObject();
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", userMsg));
                    c.put("parts", parts);
                    contents.put(c);
                    body.put("contents", contents);

                    JSONObject gc = new JSONObject();
                    gc.put("temperature", 0.25);
                    gc.put("responseMimeType", "application/json");
                    body.put("generationConfig", gc);

                    String resp = httpPostJson(url, body.toString(), null);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_gemini");
                    return out;
                } catch (Exception ignored) {}
            }
        }

        if (!groqKey.isEmpty()) {
            String[] groqModels = new String[]{"openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"};
            for (String m : groqModels) {
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", m);
                    body.put("temperature", 0.2);
                    JSONArray msgs = new JSONArray();
                    msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                    msgs.put(new JSONObject().put("role", "user").put("content", userMsg));
                    body.put("messages", msgs);

                    String resp = httpPostJson("https://api.groq.com/openai/v1/chat/completions", body.toString(), "Bearer " + groqKey);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_groq");
                    return out;
                } catch (Exception ignored) {}
            }
        }

        return quickOnlineTranslate(text, direction);
    }

    private JSONObject quickOnlineTranslate(String text, String direction) throws Exception {
        String sl = "ar_to_fa".equals(direction) ? "ar" : "fa";
        String tl = "ar_to_fa".equals(direction) ? "fa" : "ar";
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
            + sl + "&tl=" + tl + "&dt=t&dt=rm&q=" + URLEncoder.encode(text, "UTF-8");

        String resp = httpGet(url);
        JSONArray root = new JSONArray(resp);
        JSONArray segs = root.getJSONArray(0);
        StringBuilder translated = new StringBuilder();
        StringBuilder latinPron = new StringBuilder();

        for (int i = 0; i < segs.length(); i++) {
            JSONArray seg = segs.optJSONArray(i);
            if (seg != null) {
                if (!seg.isNull(0)) translated.append(seg.optString(0, ""));
                if (seg.length() > 2 && !seg.isNull(2)) {
                    if (latinPron.length() > 0) latinPron.append(" ");
                    latinPron.append(seg.optString(2, ""));
                }
            }
        }

        String rawTrans = translated.toString().trim();
        JSONObject out = new JSONObject();
        out.put("mode", "quick_free");
        if ("ar_to_fa".equals(direction)) {
            String colloquial = toColloquialPersian(rawTrans);
            out.put("translation", colloquial);
            out.put("formal_alt", colloquial.equals(rawTrans) ? "" : rawTrans);
            out.put("pronunciation_lat", latinPron.toString().trim());
            out.put("pronunciation_ar", "");
            out.put("note", "وضع الترجمة السريعة المجانية — أضف مفتاح Gemini المجاني بالإعدادات لترجمة عامية تهرانية احترافية + صوت فارسي بشري طبيعي.");
        } else {
            out.put("translation", rawTrans);
            out.put("detected_register", "ترجمة فورية");
            out.put("persian_clean", text);
            out.put("alt_translation", "");
            out.put("note", "أضف مفتاح Gemini أو Groq المجاني بالإعدادات لتفعيل اللهجة العراقية وشرح الأمثال الفارسية.");
        }
        return out;
    }

    private String toColloquialPersian(String s) {
        String r = s;
        r = r.replace("می‌خواهم", "می‌خوام").replace("می خواهم", "می‌خوام");
        r = r.replace("می‌خواهی", "می‌خوای").replace("می‌خواهد", "می‌خواد");
        r = r.replace("می‌روم", "می‌رم").replace("می روم", "می‌رم");
        r = r.replace("می‌روی", "می‌ری").replace("می‌رود", "می‌ره");
        r = r.replace("نمی‌دانم", "نمی‌دونم").replace("می‌دانم", "می‌دونم");
        r = r.replace("نمی‌توانم", "نمی‌تونم").replace("می‌توانم", "می‌تونم");
        r = r.replace("می‌توانی", "می‌تونی").replace("می‌شود", "می‌شه").replace("نمی‌شود", "نمی‌شه");
        r = r.replace("حال شما چطور است", "حالتون چطوره").replace("چطور هستید", "چطورین");
        r = r.replace("قیمت این چقدر است", "این چنده").replace("چقدر است", "چنده");
        r = r.replace("کجا است", "کجاست").replace("اینجا است", "اینجاست");
        r = r.replace("متشکرم", "مرسی").replace("سپاسگزارم", "ممنونم");
        r = r.replace("بسیار خوب", "خیلی خوب").replace("خیلی متشکرم", "خیلی ممنون");
        r = r.replace(" است.", "ه.").replace(" است؟", "ه؟");
        return r;
    }

    private JSONObject parseJsonFromText(String raw) throws Exception {
        String cleaned = raw.trim();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "").trim();
        }
        try {
            return new JSONObject(cleaned);
        } catch (Exception e) {
            Matcher m = Pattern.compile("\\{.*\\}", Pattern.DOTALL).matcher(cleaned);
            if (m.find()) return new JSONObject(m.group(0));
            throw e;
        }
    }

    private String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        return readStream(conn);
    }

    private byte[] httpPostBytes(String urlStr, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        OutputStream os = conn.getOutputStream();
        os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
        os.close();
        if (conn.getResponseCode() != 200) {
            conn.disconnect();
            return null;
        }
        InputStream is = conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        is.close();
        conn.disconnect();
        return bos.toByteArray();
    }

    private String httpPostJson(String urlStr, String jsonBody, String authHeader) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (authHeader != null) conn.setRequestProperty("Authorization", authHeader);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        OutputStream os = conn.getOutputStream();
        os.write(bytes);
        os.flush();
        os.close();
        return readStream(conn);
    }

    private String readStream(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        br.close();
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new RuntimeException("HTTP " + code + ": " + sb.toString());
        }
        return sb.toString();
    }
}
