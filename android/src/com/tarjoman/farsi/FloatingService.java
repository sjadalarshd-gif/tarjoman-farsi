package com.tarjoman.farsi;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating Overlay Translator Service ("الزر العائم السريع") v2.1:
 *  - Draggable emerald bubble over ANY app (Telegram, Instagram Reels, WhatsApp, Browser)
 *  - 🎧 Smart Dual Audio Listener:
 *      * Android 10+: Captures Internal System Audio (AudioPlaybackCapture) directly at 16kHz PCM!
 *        Zero echo cancellation, zero room noise, works even with earphones!
 *      * Simultaneous / Fallback Raw Mic (CAMCORDER / UNPROCESSED / MIC) 16kHz PCM
 *      * Live audio level meter (▂▄▆█) + silence rejection + Auto-Gain Peak Normalization -> crisp WAV!
 *  - 📸 Screen Translate: captures current screen via MediaProjection -> translates all text on screen!
 *  - ✍️ Quick Mini-Translator: type Arabic or Persian right over any chat without switching apps!
 */
public class FloatingService extends Service {

    private static final int NOTIF_ID = 4401;
    private static final String CHANNEL_ID = "tarjoman_floating_ch";
    private static final int SAMPLE_RATE = 16000;
    private static final int MAX_RECORD_SECONDS = 90;

    private static FloatingService instance;

    private WindowManager wm;
    private View bubbleRoot;
    private WindowManager.LayoutParams bubbleParams;
    private TextView bubbleIcon;
    private TextView recBadge;
    private LinearLayout menuPill;
    private View panelRoot;

    private boolean menuOpen = false;
    private volatile boolean isRecordingAudio = false;
    private String quickDir = "ar_to_fa";

    // Dual-stream 16kHz PCM recorder state
    private MediaProjection audioProjection;
    private AudioRecord internalRecorder;
    private AudioRecord micRecorder;
    private ByteArrayOutputStream internalPcm;
    private ByteArrayOutputStream micPcm;
    private Thread internalThread;
    private Thread micThread;
    private volatile int internalLivePeak = 0;
    private volatile int micLivePeak = 0;
    private volatile int internalMaxPeak = 0;
    private volatile int micMaxPeak = 0;
    private long recordStartMs = 0L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private final Runnable meterUpdater = new Runnable() {
        @Override
        public void run() {
            if (!isRecordingAudio) return;
            long sec = (System.currentTimeMillis() - recordStartMs) / 1000L;
            if (sec >= MAX_RECORD_SECONDS) {
                stopAndTranslateRecordedAudio();
                return;
            }
            boolean usingInt = internalLivePeak >= 220;
            int live = Math.max(internalLivePeak, micLivePeak);
            String bars;
            if (live < 160) bars = "صامت…";
            else if (live < 900) bars = "▂";
            else if (live < 3000) bars = "▂▄";
            else if (live < 9000) bars = "▂▄▆";
            else bars = "▂▄▆█";

            String srcTag = usingInt ? "🔊" : (internalRecorder != null ? "🎧" : "🎙️");
            String timeStr = String.format("%d:%02d", sec / 60, sec % 60);
            if (recBadge != null) {
                recBadge.setText(srcTag + " " + timeStr + " " + bars);
            }
            // Decay live peak smoothly
            internalLivePeak = (int) (internalLivePeak * 0.55f);
            micLivePeak = (int) (micLivePeak * 0.55f);
            mainHandler.postDelayed(this, 180);
        }
    };

    public static boolean isRunning() {
        return instance != null;
    }

    public static void onScreenCaptured(final byte[] jpeg) {
        final FloatingService svc = instance;
        if (svc == null) return;
        svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                svc.setBubbleVisible(true);
                svc.showLoadingCard("📸 جاري قراءة وترجمة الشاشة...");
                svc.executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            JSONObject res = AiEngine.translateImage(svc, jpeg, "fa_to_ar", "iraqi");
                            svc.showResultCard("📸 ترجمة الشاشة", res);
                        } catch (Exception e) {
                            svc.showErrorCard(e.getMessage());
                        }
                    }
                });
            }
        });
    }

    public static void onScreenCaptureCancelled() {
        final FloatingService svc = instance;
        if (svc == null) return;
        svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                svc.setBubbleVisible(true);
            }
        });
    }

    public static void onAudioProjectionReady(final MediaProjection mp) {
        final FloatingService svc = instance;
        if (svc == null) {
            try { if (mp != null) mp.stop(); } catch (Exception ignored) {}
            return;
        }
        svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                svc.startPcmCapture(mp);
            }
        });
    }

    public static void onAudioProjectionCancelled() {
        final FloatingService svc = instance;
        if (svc == null) return;
        svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                // Seamless fallback to raw unprocessed/camcorder mic if user declined internal audio
                svc.startPcmCapture(null);
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        startForegroundSafe();
        createFloatingBubble();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopAudioStreamsOnly();
        removePanel();
        if (bubbleRoot != null && wm != null) {
            try { wm.removeView(bubbleRoot); } catch (Exception ignored) {}
            bubbleRoot = null;
        }
        executor.shutdownNow();
        instance = null;
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private int overlayWindowType() {
        return Build.VERSION.SDK_INT >= 26 ? 2038 : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void startForegroundSafe() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                Class<?> chClass = Class.forName("android.app.NotificationChannel");
                Constructor<?> ctor = chClass.getConstructor(String.class, CharSequence.class, int.class);
                Object ch = ctor.newInstance(CHANNEL_ID, "الزر العائم — ترجمان فارسی", 2);
                Method createCh = nm.getClass().getMethod("createNotificationChannel", chClass);
                createCh.invoke(nm, ch);
            }

            Intent openApp = new Intent(this, MainActivity.class);
            int piFlags = Build.VERSION.SDK_INT >= 23 ? (PendingIntent.FLAG_UPDATE_CURRENT | 67108864) : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(this, 0, openApp, piFlags);

            Notification.Builder nb;
            if (Build.VERSION.SDK_INT >= 26) {
                Constructor<Notification.Builder> c = Notification.Builder.class.getConstructor(Context.class, String.class);
                nb = c.newInstance(this, CHANNEL_ID);
            } else {
                nb = new Notification.Builder(this);
            }
            nb.setContentTitle("ترجمان فارسی — الزر العائم نشط")
              .setContentText("اضغط على الزر العائم لترجمة الصوت أو الشاشة أو الكتابة")
              .setSmallIcon(R.mipmap.ic_launcher)
              .setContentIntent(pi)
              .setOngoing(true);

            startForeground(NOTIF_ID, nb.build());
        } catch (Exception ignored) {}
    }

    private GradientDrawable roundRect(int fillColor, int strokeColor, int strokePx, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    private void createFloatingBubble() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        container.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        bubbleIcon = new TextView(this);
        bubbleIcon.setText("∞");
        bubbleIcon.setTextColor(Color.parseColor("#22D3EE"));
        bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        bubbleIcon.setTypeface(Typeface.DEFAULT_BOLD);
        bubbleIcon.setGravity(Gravity.CENTER);
        bubbleIcon.setBackground(roundRect(Color.parseColor("#060A0D"), Color.parseColor("#22D3EE"), dp(2), 27));
        if (Build.VERSION.SDK_INT >= 21) bubbleIcon.setElevation(dp(8));

        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(52), dp(52));
        container.addView(bubbleIcon, iconLp);

        // Live audio level badge shown ONLY while recording audio
        recBadge = new TextView(this);
        recBadge.setTextColor(Color.WHITE);
        recBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        recBadge.setTypeface(Typeface.DEFAULT_BOLD);
        recBadge.setPadding(dp(11), dp(7), dp(11), dp(7));
        recBadge.setBackground(roundRect(Color.parseColor("#F0060A0D"), Color.parseColor("#22D3EE"), dp(1), 18));
        recBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.setMargins(dp(6), 0, dp(6), 0);
        recBadge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (isRecordingAudio) stopAndTranslateRecordedAudio(); }
        });
        container.addView(recBadge, badgeLp);

        // Expandable pure-obsidian + electric-turquoise action dock
        menuPill = new LinearLayout(this);
        menuPill.setOrientation(LinearLayout.HORIZONTAL);
        menuPill.setGravity(Gravity.CENTER_VERTICAL);
        menuPill.setPadding(dp(7), dp(6), dp(7), dp(6));
        menuPill.setBackground(roundRect(Color.parseColor("#F6060A0D"), Color.parseColor("#1D3E48"), dp(1), 24));
        if (Build.VERSION.SDK_INT >= 21) menuPill.setElevation(dp(8));
        menuPill.setVisibility(View.GONE);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillLp.setMargins(dp(7), 0, dp(7), 0);

        menuPill.addView(makeMenuAction("🎧", Color.parseColor("#0097B2"), new View.OnClickListener() {
            @Override public void onClick(View v) { requestAudioListenMode(); }
        }));
        menuPill.addView(makeMenuAction("📸", Color.parseColor("#0E222B"), new View.OnClickListener() {
            @Override public void onClick(View v) { triggerScreenTranslate(); }
        }));
        menuPill.addView(makeMenuAction("✍️", Color.parseColor("#0E222B"), new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMenu(false); showQuickWriteCard(); }
        }));
        menuPill.addView(makeMenuAction("✕", Color.parseColor("#3B1219"), new View.OnClickListener() {
            @Override public void onClick(View v) { stopSelf(); }
        }));

        container.addView(menuPill, pillLp);
        bubbleRoot = container;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        bubbleParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.LEFT;
        bubbleParams.x = dm.widthPixels - dp(68);
        bubbleParams.y = dm.heightPixels / 3;

        bubbleIcon.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float touchX, touchY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = bubbleParams.x;
                        initY = bubbleParams.y;
                        touchX = ev.getRawX();
                        touchY = ev.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (ev.getRawX() - touchX);
                        int dy = (int) (ev.getRawY() - touchY);
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                        bubbleParams.x = initX + dx;
                        bubbleParams.y = Math.max(dp(24), initY + dy);
                        try { wm.updateViewLayout(bubbleRoot, bubbleParams); } catch (Exception ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            onBubbleTapped();
                        } else if (!menuOpen) {
                            // Magnetic edge-snap so the bubble docks cleanly to left or right edge!
                            DisplayMetrics dmSnap = getResources().getDisplayMetrics();
                            int mid = dmSnap.widthPixels / 2;
                            bubbleParams.x = (bubbleParams.x + dp(27) < mid) ? dp(8) : (dmSnap.widthPixels - dp(62));
                            try { wm.updateViewLayout(bubbleRoot, bubbleParams); } catch (Exception ignored) {}
                        }
                        return true;
                }
                return false;
            }
        });

        wm.addView(bubbleRoot, bubbleParams);
    }

    private TextView makeMenuAction(String label, int bgColor, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(11), dp(8), dp(11), dp(8));
        tv.setBackground(roundRect(bgColor, 0, 0, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        return tv;
    }

    private void onBubbleTapped() {
        if (isRecordingAudio) {
            stopAndTranslateRecordedAudio();
        } else {
            toggleMenu(!menuOpen);
        }
    }

    private void toggleMenu(boolean show) {
        menuOpen = show;
        if (menuPill != null) {
            menuPill.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                bubbleParams.x = dp(12);
                try { wm.updateViewLayout(bubbleRoot, bubbleParams); } catch (Exception ignored) {}
            }
        }
    }

    private void setBubbleVisible(boolean visible) {
        if (bubbleRoot != null) {
            bubbleRoot.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    // ---- 1. SMART DUAL-STREAM AUDIO LISTENER (INTERNAL DIGITAL AUDIO + RAW MIC FALLBACK) ----
    private void requestAudioListenMode() {
        toggleMenu(false);
        removePanel();
        if (Build.VERSION.SDK_INT >= 29) {
            // Request MediaProjection for crystal-clear Internal System Audio Capture (Android 10+)!
            Intent i = new Intent(this, ScreenCaptureActivity.class);
            i.putExtra(ScreenCaptureActivity.EXTRA_MODE, ScreenCaptureActivity.MODE_AUDIO);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } else {
            startPcmCapture(null);
        }
    }

    private void startPcmCapture(MediaProjection mp) {
        stopAudioStreamsOnly();
        audioProjection = mp;
        internalPcm = new ByteArrayOutputStream();
        micPcm = new ByteArrayOutputStream();
        internalLivePeak = 0;
        micLivePeak = 0;
        internalMaxPeak = 0;
        micMaxPeak = 0;

        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) minBuf = 4096;
        final int bufSize = Math.max(minBuf * 2, 4096);

        // Stream A: Android 10+ Internal System Audio Capture (AudioPlaybackCapture via reflection)
        if (mp != null && Build.VERSION.SDK_INT >= 29) {
            internalRecorder = createInternalAudioRecord(mp, bufSize);
        }

        // Stream B: Raw Mic (CAMCORDER -> UNPROCESSED -> MIC) WITHOUT voice echo cancellation!
        micRecorder = createBestMicAudioRecord(bufSize);

        if (internalRecorder == null && micRecorder == null) {
            stopAudioStreamsOnly();
            Toast.makeText(this, "اسمح بصلاحية المايكروفون من داخل التطبيق أولاً ثم أعد المحاولة", Toast.LENGTH_LONG).show();
            return;
        }

        isRecordingAudio = true;
        recordStartMs = System.currentTimeMillis();

        if (internalRecorder != null) {
            try {
                internalRecorder.startRecording();
                internalThread = startReadThread(internalRecorder, internalPcm, bufSize, true);
            } catch (Exception e) {
                try { internalRecorder.release(); } catch (Exception ignored) {}
                internalRecorder = null;
            }
        }

        if (micRecorder != null) {
            try {
                micRecorder.startRecording();
                micThread = startReadThread(micRecorder, micPcm, bufSize, false);
            } catch (Exception e) {
                try { micRecorder.release(); } catch (Exception ignored) {}
                micRecorder = null;
            }
        }

        if (internalRecorder == null && micRecorder == null) {
            stopAudioStreamsOnly();
            Toast.makeText(this, "تعذّر بدء التقاط الصوت", Toast.LENGTH_SHORT).show();
            return;
        }

        bubbleIcon.setText("⏹️");
        bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        bubbleIcon.setBackground(roundRect(Color.parseColor("#DC2626"), Color.parseColor("#FEF08A"), dp(3), 28));
        if (recBadge != null) {
            recBadge.setText(internalRecorder != null ? "🔊 0:00 جاهز..." : "🎙️ 0:00 جاهز...");
            recBadge.setVisibility(View.VISIBLE);
        }
        bubbleParams.x = dp(12);
        try { wm.updateViewLayout(bubbleRoot, bubbleParams); } catch (Exception ignored) {}

        mainHandler.removeCallbacks(meterUpdater);
        mainHandler.postDelayed(meterUpdater, 180);

        String modeHint = internalRecorder != null
            ? "🔊 جاري الاستماع لصوت الجهاز مباشرة! شغّل التسجيل أو الريلز الآن واضغط الأحمر عند الانتهاء"
            : "🎙️ جاري الاستماع عبر المايك! ارفع صوت السماعة وشغّل التسجيل، ثم اضغط الأحمر عند الانتهاء";
        Toast.makeText(this, modeHint, Toast.LENGTH_LONG).show();
    }

    /** Creates an Android 10+ AudioPlaybackCapture AudioRecord cleanly via reflection (compiles with API 23 jar). */
    private AudioRecord createInternalAudioRecord(MediaProjection mp, int bufSize) {
        try {
            Class<?> cfgBuilderCls = Class.forName("android.media.AudioPlaybackCaptureConfiguration$Builder");
            Constructor<?> cfgCtor = cfgBuilderCls.getConstructor(MediaProjection.class);
            Object cfgBuilder = cfgCtor.newInstance(mp);

            Method addUsage = cfgBuilderCls.getMethod("addMatchingUsage", int.class);
            addUsage.invoke(cfgBuilder, 1);  // USAGE_MEDIA (Telegram voice notes on speaker, Reels, YouTube)
            addUsage.invoke(cfgBuilder, 0);  // USAGE_UNKNOWN
            addUsage.invoke(cfgBuilder, 14); // USAGE_GAME

            Object cfg = cfgBuilderCls.getMethod("build").invoke(cfgBuilder);

            AudioFormat fmt = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();

            AudioRecord.Builder arBuilder = new AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(bufSize);

            Class<?> cfgCls = Class.forName("android.media.AudioPlaybackCaptureConfiguration");
            Method setCfg = AudioRecord.Builder.class.getMethod("setAudioPlaybackCaptureConfig", cfgCls);
            setCfg.invoke(arBuilder, cfg);

            AudioRecord ar = arBuilder.build();
            if (ar != null && ar.getState() == AudioRecord.STATE_INITIALIZED) {
                return ar;
            }
            if (ar != null) ar.release();
        } catch (Exception ignored) {}
        return null;
    }

    /** Tries CAMCORDER (no speaker echo cancellation) -> UNPROCESSED (API 24+) -> MIC. */
    private AudioRecord createBestMicAudioRecord(int bufSize) {
        int[] sources = Build.VERSION.SDK_INT >= 24
            ? new int[]{MediaRecorder.AudioSource.CAMCORDER, 9 /* UNPROCESSED */, MediaRecorder.AudioSource.MIC}
            : new int[]{MediaRecorder.AudioSource.CAMCORDER, MediaRecorder.AudioSource.MIC};
        for (int src : sources) {
            try {
                AudioRecord ar = new AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (ar.getState() == AudioRecord.STATE_INITIALIZED) {
                    return ar;
                }
                ar.release();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private Thread startReadThread(final AudioRecord ar, final ByteArrayOutputStream out, final int bufSize, final boolean isInternal) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buf = new byte[bufSize];
                while (isRecordingAudio) {
                    int n;
                    try {
                        n = ar.read(buf, 0, buf.length);
                    } catch (Exception e) {
                        break;
                    }
                    if (n > 0) {
                        out.write(buf, 0, n);
                        int peak = 0;
                        for (int i = 0; i + 1 < n; i += 2) {
                            int sample = (buf[i] & 0xFF) | (buf[i + 1] << 8);
                            int abs = sample < 0 ? -sample : sample;
                            if (abs > peak) peak = abs;
                        }
                        if (isInternal) {
                            if (peak > internalLivePeak) internalLivePeak = peak;
                            if (peak > internalMaxPeak) internalMaxPeak = peak;
                        } else {
                            if (peak > micLivePeak) micLivePeak = peak;
                            if (peak > micMaxPeak) micMaxPeak = peak;
                        }
                    } else if (n < 0) {
                        break;
                    }
                }
            }
        });
        t.start();
        return t;
    }

    private void stopAndTranslateRecordedAudio() {
        mainHandler.removeCallbacks(meterUpdater);
        final int intPeak = internalMaxPeak;
        final int mPeak = micMaxPeak;
        stopAudioStreamsOnly();
        resetBubbleAppearance();

        final byte[] intBytes = internalPcm != null ? internalPcm.toByteArray() : new byte[0];
        final byte[] micBytes = micPcm != null ? micPcm.toByteArray() : new byte[0];
        internalPcm = null;
        micPcm = null;

        // Auto-select the clearest audible stream!
        final byte[] chosenPcm;
        final String sourceLabel;
        if (intBytes.length >= 3200 && intPeak >= 250) {
            chosenPcm = intBytes;
            sourceLabel = "🔊 صوت الجهاز الداخلي";
        } else if (micBytes.length >= 3200 && mPeak >= 180) {
            chosenPcm = micBytes;
            sourceLabel = "🎙️ المايكروفون";
        } else {
            showErrorCard(
                "🔇 لم يُلتقط صوت واضح!\n\n" +
                "• تأكد من تشغيل التسجيل الصوتي أو الريلز أثناء ظهور الزر الأحمر، وأن مؤشر الصوت يتحرك (▂▄▆█).\n" +
                "• نصيحة ذهبية لتسجيلات تيليغرام/واتساب: اضغط «مشاركة / Share» على البصمة الصوتية واختر «ترجمان فارسی» لترجمتها فوراً بدقة 100%!"
            );
            return;
        }

        showLoadingCard("⚡ جاري ترجمة الصوت (" + sourceLabel + ")...");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                File outFile = null;
                try {
                    byte[] processedPcm = trimAndNormalizePcm(chosenPcm);
                    if (processedPcm.length < 3200) {
                        showErrorCard("🔇 الصوت المسموع قصير جداً أو صامت — أعد المحاولة وتأكد من رفع الصوت.");
                        return;
                    }

                    // Compress 16kHz PCM -> tiny 32kbps AAC .m4a (8x smaller, uploads in <0.3s on 4G!)
                    String sendMime = "audio/mp4";
                    outFile = new File(getCacheDir(), "reel_listen_" + System.currentTimeMillis() + ".m4a");
                    boolean encoded = encodePcmToM4a(processedPcm, SAMPLE_RATE, outFile);
                    if (!encoded || !outFile.exists() || outFile.length() < 800) {
                        // Safe fallback: downsample 16kHz -> 8kHz mono WAV (still 2x smaller & crisp for speech)
                        try { outFile.delete(); } catch (Exception ignored) {}
                        outFile = new File(getCacheDir(), "reel_listen_" + System.currentTimeMillis() + ".wav");
                        byte[] pcm8k = downsampleHalf(processedPcm);
                        byte[] wavBytes = wrapPcmAsWav(pcm8k, SAMPLE_RATE / 2);
                        FileOutputStream fos = new FileOutputStream(outFile);
                        fos.write(wavBytes);
                        fos.flush();
                        fos.close();
                        sendMime = "audio/wav";
                    }

                    JSONObject res = AiEngine.translateAudioFile(FloatingService.this, outFile, sendMime, "fa_to_ar", "iraqi");
                    showResultCard("🎧 ترجمة الصوت (" + sourceLabel + ")", res);
                } catch (Exception e) {
                    showErrorCard(e.getMessage());
                } finally {
                    if (outFile != null) {
                        try { outFile.delete(); } catch (Exception ignored) {}
                    }
                }
            }
        });
    }

    /** Hardware AAC-LC 32kbps .m4a encoder via MediaCodec + MediaMuxer (8x smaller uploads!). */
    private boolean encodePcmToM4a(byte[] pcm, int sampleRate, File outFile) {
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, 1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();

            muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int trackIdx = -1;
            int offset = 0;
            long totalSamplesFed = 0;
            boolean inputDone = false;
            boolean outputDone = false;

            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            int rem = pcm.length - offset;
                            if (rem <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, (totalSamplesFed * 1000000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                int chunk = Math.min(inBuf.capacity(), rem);
                                chunk -= (chunk % 2); // keep 16-bit alignment
                                inBuf.put(pcm, offset, chunk);
                                long pts = (totalSamplesFed * 1000000L) / sampleRate;
                                codec.queueInputBuffer(inIdx, 0, chunk, pts, 0);
                                offset += chunk;
                                totalSamplesFed += (chunk / 2);
                            }
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        trackIdx = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size > 0 && muxerStarted && outBuf != null) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIdx, outBuf, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
            return muxerStarted && outFile.exists() && outFile.length() > 800;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            try { if (muxer != null) { if (muxerStarted) muxer.stop(); muxer.release(); } } catch (Exception ignored) {}
        }
    }

    /** Clean 2x speech downsampler (16kHz -> 8kHz mono PCM) used only if MediaCodec AAC is unavailable. */
    private byte[] downsampleHalf(byte[] pcm16k) {
        int samples16k = pcm16k.length / 2;
        int samples8k = samples16k / 2;
        byte[] out = new byte[samples8k * 2];
        for (int i = 0; i < samples8k; i++) {
            int s0 = (short) ((pcm16k[i * 4] & 0xFF) | (pcm16k[i * 4 + 1] << 8));
            int s1 = (short) ((pcm16k[i * 4 + 2] & 0xFF) | (pcm16k[i * 4 + 3] << 8));
            int avg = (s0 + s1) / 2;
            out[i * 2] = (byte) (avg & 0xFF);
            out[i * 2 + 1] = (byte) ((avg >> 8) & 0xFF);
        }
        return out;
    }

    /** Trims leading/trailing dead silence and normalizes quiet speaker audio to crisp full-scale PCM! */
    private byte[] trimAndNormalizePcm(byte[] pcm) {
        int totalSamples = pcm.length / 2;
        if (totalSamples == 0) return pcm;

        short[] samples = new short[totalSamples];
        int maxAbs = 0;
        for (int i = 0; i < totalSamples; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
            samples[i] = s;
            int a = s < 0 ? -s : s;
            if (a > maxAbs) maxAbs = a;
        }
        if (maxAbs < 120) return new byte[0];

        // Trim dead silence at start/end (keeping 0.25s padding)
        int thresh = Math.max(120, maxAbs / 25);
        int start = 0;
        while (start < totalSamples && Math.abs((int) samples[start]) < thresh) start++;
        int end = totalSamples - 1;
        while (end > start && Math.abs((int) samples[end]) < thresh) end--;

        int pad = SAMPLE_RATE / 4;
        start = Math.max(0, start - pad);
        end = Math.min(totalSamples - 1, end + pad);
        int len = Math.max(0, end - start + 1);
        if (len < 1600) return new byte[0];

        // Auto-gain normalization (up to 10x boost for quiet speaker audio, target ~26000 peak)
        float gain = maxAbs < 24000 ? Math.min(10.0f, 26000.0f / (float) maxAbs) : 1.0f;

        byte[] out = new byte[len * 2];
        for (int i = 0; i < len; i++) {
            int v = Math.round(samples[start + i] * gain);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            out[i * 2] = (byte) (v & 0xFF);
            out[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return out;
    }

    private byte[] wrapPcmAsWav(byte[] pcm, int sampleRate) {
        int totalDataLen = pcm.length + 36;
        int byteRate = sampleRate * 2;
        byte[] h = new byte[44];
        h[0]='R'; h[1]='I'; h[2]='F'; h[3]='F';
        h[4]=(byte)(totalDataLen & 0xff); h[5]=(byte)((totalDataLen>>8)&0xff);
        h[6]=(byte)((totalDataLen>>16)&0xff); h[7]=(byte)((totalDataLen>>24)&0xff);
        h[8]='W'; h[9]='A'; h[10]='V'; h[11]='E';
        h[12]='f'; h[13]='m'; h[14]='t'; h[15]=' ';
        h[16]=16; h[20]=1; h[22]=1;
        h[24]=(byte)(sampleRate&0xff); h[25]=(byte)((sampleRate>>8)&0xff);
        h[26]=(byte)((sampleRate>>16)&0xff); h[27]=(byte)((sampleRate>>24)&0xff);
        h[28]=(byte)(byteRate&0xff); h[29]=(byte)((byteRate>>8)&0xff);
        h[30]=(byte)((byteRate>>16)&0xff); h[31]=(byte)((byteRate>>24)&0xff);
        h[32]=2; h[34]=16;
        h[36]='d'; h[37]='a'; h[38]='t'; h[39]='a';
        h[40]=(byte)(pcm.length&0xff); h[41]=(byte)((pcm.length>>8)&0xff);
        h[42]=(byte)((pcm.length>>16)&0xff); h[43]=(byte)((pcm.length>>24)&0xff);
        byte[] wav = new byte[44 + pcm.length];
        System.arraycopy(h, 0, wav, 0, 44);
        System.arraycopy(pcm, 0, wav, 44, pcm.length);
        return wav;
    }

    private void stopAudioStreamsOnly() {
        isRecordingAudio = false;
        mainHandler.removeCallbacks(meterUpdater);
        if (internalRecorder != null) {
            try { internalRecorder.stop(); } catch (Exception ignored) {}
        }
        if (micRecorder != null) {
            try { micRecorder.stop(); } catch (Exception ignored) {}
        }
        if (internalThread != null) {
            try { internalThread.join(400); } catch (Exception ignored) {}
            internalThread = null;
        }
        if (micThread != null) {
            try { micThread.join(400); } catch (Exception ignored) {}
            micThread = null;
        }
        if (internalRecorder != null) {
            try { internalRecorder.release(); } catch (Exception ignored) {}
            internalRecorder = null;
        }
        if (micRecorder != null) {
            try { micRecorder.release(); } catch (Exception ignored) {}
            micRecorder = null;
        }
        if (audioProjection != null) {
            try { audioProjection.stop(); } catch (Exception ignored) {}
            audioProjection = null;
        }
    }

    private void resetBubbleAppearance() {
        if (bubbleIcon != null) {
            bubbleIcon.setText("∞");
            bubbleIcon.setTextColor(Color.parseColor("#22D3EE"));
            bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            bubbleIcon.setBackground(roundRect(Color.parseColor("#060A0D"), Color.parseColor("#22D3EE"), dp(2), 27));
        }
        if (recBadge != null) {
            recBadge.setVisibility(View.GONE);
        }
    }

    // ---- 2. SCREEN CAPTURE + TRANSLATE ----
    private void triggerScreenTranslate() {
        toggleMenu(false);
        removePanel();
        setBubbleVisible(false);
        Intent i = new Intent(this, ScreenCaptureActivity.class);
        i.putExtra(ScreenCaptureActivity.EXTRA_MODE, ScreenCaptureActivity.MODE_SCREEN);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    // ---- 3. QUICK FLOATING MINI-TRANSLATOR OVER ANY CHAT APP ----
    private void showQuickWriteCard() {
        removePanel();
        LinearLayout card = makeBaseCard();

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        final TextView dirBtn = new TextView(this);
        dirBtn.setText("ar_to_fa".equals(quickDir) ? "عربي ⇄ فارسي عامي" : "فارسي ⇄ عربي عراقي");
        dirBtn.setTextColor(Color.parseColor("#FEF08A"));
        dirBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        dirBtn.setTypeface(Typeface.DEFAULT_BOLD);
        dirBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        dirBtn.setBackground(roundRect(Color.parseColor("#1D4E47"), 0, 0, 12));
        dirBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                quickDir = "ar_to_fa".equals(quickDir) ? "fa_to_ar" : "ar_to_fa";
                dirBtn.setText("ar_to_fa".equals(quickDir) ? "عربي ⇄ فارسي عامي" : "فارسي ⇄ عربي عراقي");
            }
        });

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));

        TextView close = makeCloseBtn();
        hdr.addView(dirBtn);
        hdr.addView(spacer);
        hdr.addView(close);
        card.addView(hdr);

        final EditText inp = new EditText(this);
        inp.setHint("اكتب أو الصق الجملة هنا...");
        inp.setHintTextColor(Color.parseColor("#94A3B8"));
        inp.setTextColor(Color.WHITE);
        inp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        inp.setMinLines(2);
        inp.setMaxLines(4);
        inp.setPadding(dp(12), dp(10), dp(12), dp(10));
        inp.setBackground(roundRect(Color.parseColor("#1D2E35"), Color.parseColor("#2E4852"), dp(1), 14));
        LinearLayout.LayoutParams inpLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inpLp.setMargins(0, dp(10), 0, dp(10));
        card.addView(inp, inpLp);

        final TextView outTv = new TextView(this);
        outTv.setTextColor(Color.parseColor("#E2F8F3"));
        outTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        outTv.setTypeface(Typeface.DEFAULT_BOLD);
        outTv.setVisibility(View.GONE);
        outTv.setPadding(dp(10), dp(8), dp(10), dp(8));
        outTv.setBackground(roundRect(Color.parseColor("#0D3B34"), 0, 0, 12));
        card.addView(outTv);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actLp.setMargins(0, dp(10), 0, 0);

        final Button trBtn = new Button(this);
        trBtn.setText("ترجم الآن");
        trBtn.setTextColor(Color.WHITE);
        trBtn.setAllCaps(false);
        trBtn.setBackground(roundRect(Color.parseColor("#0F8B77"), 0, 0, 12));
        trBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));

        final Button cpBtn = new Button(this);
        cpBtn.setText("📋 نسخ");
        cpBtn.setTextColor(Color.WHITE);
        cpBtn.setAllCaps(false);
        cpBtn.setBackground(roundRect(Color.parseColor("#C88A00"), 0, 0, 12));
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(dp(92), dp(42));
        cpLp.setMargins(dp(8), 0, 0, 0);
        cpBtn.setLayoutParams(cpLp);
        cpBtn.setVisibility(View.GONE);

        final String[] lastOut = new String[]{""};
        cpBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard(lastOut[0]);
            }
        });

        trBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String q = inp.getText().toString().trim();
                if (q.isEmpty()) return;
                trBtn.setEnabled(false);
                trBtn.setText("جاري الترجمة...");
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final JSONObject res = AiEngine.translateText(FloatingService.this, q, quickDir, "polite_colloquial", "iraqi");
                            final String tr = res.optString("translation", "");
                            final String pr = res.optString("pronunciation_ar", "");
                            lastOut[0] = tr;
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    outTv.setText(pr.isEmpty() ? tr : (tr + "\n🗣️ " + pr));
                                    outTv.setVisibility(View.VISIBLE);
                                    cpBtn.setVisibility(View.VISIBLE);
                                    trBtn.setEnabled(true);
                                    trBtn.setText("ترجم الآن");
                                }
                            });
                        } catch (final Exception e) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    outTv.setText("خطأ: " + e.getMessage());
                                    outTv.setVisibility(View.VISIBLE);
                                    trBtn.setEnabled(true);
                                    trBtn.setText("ترجم الآن");
                                }
                            });
                        }
                    }
                });
            }
        });

        actions.addView(trBtn);
        actions.addView(cpBtn);
        card.addView(actions, actLp);

        attachPanel(card, true);
    }

    // ---- FLOATING LOADING / RESULT / ERROR CARDS ----
    private void showLoadingCard(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                removePanel();
                LinearLayout card = makeBaseCard();
                LinearLayout row = new LinearLayout(FloatingService.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView tv = new TextView(FloatingService.this);
                tv.setText(message);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(tv);
                row.addView(makeCloseBtn());
                card.addView(row);
                attachPanel(card, false);
            }
        });
    }

    private void showErrorCard(final String err) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                removePanel();
                LinearLayout card = makeBaseCard();
                LinearLayout hdr = new LinearLayout(FloatingService.this);
                hdr.setGravity(Gravity.CENTER_VERTICAL);
                TextView title = new TextView(FloatingService.this);
                title.setText("⚠️ تنبيه");
                title.setTextColor(Color.parseColor("#FCA5A5"));
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                hdr.addView(title);
                hdr.addView(makeCloseBtn());
                card.addView(hdr);

                TextView msg = new TextView(FloatingService.this);
                msg.setText(err != null ? err : "حدث خطأ غير متوقع");
                msg.setTextColor(Color.WHITE);
                msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                msg.setLineSpacing(dp(3), 1.0f);
                msg.setPadding(0, dp(8), 0, 0);
                card.addView(msg);
                attachPanel(card, false);
            }
        });
    }

    private void showResultCard(final String titleText, final JSONObject res) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                removePanel();
                LinearLayout card = makeBaseCard();

                LinearLayout hdr = new LinearLayout(FloatingService.this);
                hdr.setOrientation(LinearLayout.HORIZONTAL);
                hdr.setGravity(Gravity.CENTER_VERTICAL);
                TextView title = new TextView(FloatingService.this);
                title.setText(titleText);
                title.setTextColor(Color.parseColor("#FEF08A"));
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                hdr.addView(title);
                hdr.addView(makeCloseBtn());
                card.addView(hdr);

                ScrollView sv = new ScrollView(FloatingService.this);
                LinearLayout body = new LinearLayout(FloatingService.this);
                body.setOrientation(LinearLayout.VERTICAL);
                body.setPadding(0, dp(8), 0, dp(8));

                String extracted = res.optString("extracted_text", "").trim();
                final String translation = res.optString("translation", "").trim();
                String pron = res.optString("pronunciation_ar", "").trim();
                String note = res.optString("note", "").trim();
                String rule = res.optString("colloquial_rule", "").trim();
                JSONArray vocab = res.optJSONArray("vocab");

                TextView trTv = new TextView(FloatingService.this);
                trTv.setText(translation);
                trTv.setTextColor(Color.WHITE);
                trTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
                trTv.setTypeface(Typeface.DEFAULT_BOLD);
                trTv.setLineSpacing(dp(5), 1.0f);
                trTv.setPadding(dp(12), dp(10), dp(12), dp(10));
                trTv.setBackground(roundRect(Color.parseColor("#0D181E"), Color.parseColor("#174D59"), dp(1), 14));
                body.addView(trTv);

                if (!pron.isEmpty()) {
                    TextView prTv = new TextView(FloatingService.this);
                    prTv.setText("🗣️ " + pron);
                    prTv.setTextColor(Color.parseColor("#6EE7B7"));
                    prTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    prTv.setPadding(0, dp(7), 0, 0);
                    body.addView(prTv);
                }

                if (!note.isEmpty()) {
                    TextView ntTv = new TextView(FloatingService.this);
                    ntTv.setText("💡 " + note);
                    ntTv.setTextColor(Color.parseColor("#FDE68A"));
                    ntTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    ntTv.setLineSpacing(dp(3), 1.0f);
                    ntTv.setPadding(0, dp(7), 0, 0);
                    body.addView(ntTv);
                }

                if (!rule.isEmpty()) {
                    TextView rlTv = new TextView(FloatingService.this);
                    rlTv.setText("📘 سر العامية: " + rule);
                    rlTv.setTextColor(Color.parseColor("#93C5FD"));
                    rlTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
                    rlTv.setLineSpacing(dp(3), 1.0f);
                    rlTv.setPadding(0, dp(6), 0, 0);
                    body.addView(rlTv);
                }

                if (vocab != null && vocab.length() > 0) {
                    StringBuilder vb = new StringBuilder("🧩 كلمات للتعلّم:");
                    for (int i = 0; i < Math.min(vocab.length(), 4); i++) {
                        JSONObject v = vocab.optJSONObject(i);
                        if (v != null && !v.optString("fa", "").trim().isEmpty()) {
                            vb.append("\n• ").append(v.optString("fa").trim());
                            String fm = v.optString("formal", "").trim();
                            if (!fm.isEmpty() && !fm.equals(v.optString("fa").trim())) {
                                vb.append(" (رسمي: ").append(fm).append(")");
                            }
                            vb.append(" = ").append(v.optString("ar", "").trim());
                            String vp = v.optString("pron", "").trim();
                            if (!vp.isEmpty()) vb.append(" [").append(vp).append("]");
                        }
                    }
                    TextView vbTv = new TextView(FloatingService.this);
                    vbTv.setText(vb.toString());
                    vbTv.setTextColor(Color.parseColor("#A7F3D0"));
                    vbTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    vbTv.setLineSpacing(dp(3), 1.0f);
                    vbTv.setPadding(0, dp(6), 0, 0);
                    body.addView(vbTv);
                }

                if (!extracted.isEmpty()) {
                    TextView exTv = new TextView(FloatingService.this);
                    exTv.setText("📝 النص الأصلي: " + extracted);
                    exTv.setTextColor(Color.parseColor("#9FB4BD"));
                    exTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    exTv.setPadding(0, dp(8), 0, 0);
                    body.addView(exTv);
                }

                sv.addView(body);
                DisplayMetrics dm = getResources().getDisplayMetrics();
                LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Math.min(dp(260), dm.heightPixels / 3)
                );
                card.addView(sv, svLp);

                LinearLayout footer = new LinearLayout(FloatingService.this);
                footer.setOrientation(LinearLayout.HORIZONTAL);
                footer.setPadding(0, dp(8), 0, 0);

                Button cp = new Button(FloatingService.this);
                cp.setText("📋 نسخ");
                cp.setTextColor(Color.BLACK);
                cp.setTypeface(Typeface.DEFAULT_BOLD);
                cp.setAllCaps(false);
                cp.setBackground(roundRect(Color.parseColor("#22D3EE"), 0, 0, 14));
                cp.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));
                cp.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { copyToClipboard(translation); }
                });
                footer.addView(cp);

                Button doneBtn = new Button(FloatingService.this);
                doneBtn.setText("إغلاق");
                doneBtn.setTextColor(Color.parseColor("#CBD5E1"));
                doneBtn.setAllCaps(false);
                doneBtn.setBackground(roundRect(Color.parseColor("#1E2F37"), 0, 0, 14));
                LinearLayout.LayoutParams dnLp = new LinearLayout.LayoutParams(dp(76), dp(42));
                dnLp.setMargins(dp(8), 0, 0, 0);
                doneBtn.setLayoutParams(dnLp);
                doneBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { removePanel(); }
                });
                footer.addView(doneBtn);
                card.addView(footer);

                attachPanel(card, false);
            }
        });
    }

    private LinearLayout makeBaseCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(roundRect(Color.parseColor("#F7060A0D"), Color.parseColor("#22D3EE"), dp(1), 22));
        if (Build.VERSION.SDK_INT >= 21) card.setElevation(dp(12));
        return card;
    }

    private TextView makeCloseBtn() {
        TextView cl = new TextView(this);
        cl.setText("✕");
        cl.setTextColor(Color.WHITE);
        cl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cl.setTypeface(Typeface.DEFAULT_BOLD);
        cl.setGravity(Gravity.CENTER);
        cl.setBackground(roundRect(Color.parseColor("#33FFFFFF"), 0, 0, 15));
        cl.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        cl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { removePanel(); }
        });
        return cl;
    }

    private void attachPanel(View card, boolean focusable) {
        removePanel();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int flags = focusable
            ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            : (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            dm.widthPixels - dp(28),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(76);
        panelRoot = card;
        wm.addView(panelRoot, lp);
    }

    private void removePanel() {
        if (panelRoot != null && wm != null) {
            try { wm.removeView(panelRoot); } catch (Exception ignored) {}
            panelRoot = null;
        }
    }

    private void copyToClipboard(String txt) {
        if (txt == null || txt.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("translation", txt));
        Toast.makeText(this, "تم نسخ الترجمة 📋", Toast.LENGTH_SHORT).show();
    }
}
