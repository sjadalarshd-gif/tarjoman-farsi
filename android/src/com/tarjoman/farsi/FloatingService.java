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
import android.media.MediaRecorder;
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

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Floating Overlay Translator Service ("الزر العائم السريع"):
 *  - Draggable emerald bubble over ANY app (Instagram Reels, Telegram, WhatsApp, Browser)
 *  - 🎧 Audio Listener: tap Listen -> play Iranian voice note / Reel -> tap Stop -> AI hears & translates!
 *  - 📸 Screen Translate: captures current screen via MediaProjection -> translates all text on screen!
 *  - ✍️ Quick Mini-Translator: type Arabic or Persian right over any chat without switching apps!
 */
public class FloatingService extends Service {

    private static final int NOTIF_ID = 4401;
    private static final String CHANNEL_ID = "tarjoman_floating_ch";

    private static FloatingService instance;

    private WindowManager wm;
    private View bubbleRoot;
    private WindowManager.LayoutParams bubbleParams;
    private TextView bubbleIcon;
    private LinearLayout menuPill;
    private View panelRoot;

    private boolean menuOpen = false;
    private boolean isRecordingAudio = false;
    private MediaRecorder recorder;
    private File recordedFile;
    private String quickDir = "ar_to_fa"; // default inside quick write popup

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();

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
        stopRecordingQuietly();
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
        // TYPE_APPLICATION_OVERLAY (2038) on Android 8+, TYPE_PHONE on Android 6-7
        return Build.VERSION.SDK_INT >= 26 ? 2038 : WindowManager.LayoutParams.TYPE_PHONE;
    }

    /** Creates Android 8+ NotificationChannel safely via reflection (compiles with API 23 jar, runs cleanly on API 26-35!). */
    private void startForegroundSafe() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                Class<?> chClass = Class.forName("android.app.NotificationChannel");
                Constructor<?> ctor = chClass.getConstructor(String.class, CharSequence.class, int.class);
                Object ch = ctor.newInstance(CHANNEL_ID, "الزر العائم — ترجمان فارسی", 2); // IMPORTANCE_LOW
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
              .setContentText("اضغط على الزر العائم لترجمة الشاشة أو الصوت أو الكتابة")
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

        // Main circular floating bubble
        bubbleIcon = new TextView(this);
        bubbleIcon.setText("ع⇄ف");
        bubbleIcon.setTextColor(Color.WHITE);
        bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        bubbleIcon.setTypeface(Typeface.DEFAULT_BOLD);
        bubbleIcon.setGravity(Gravity.CENTER);
        bubbleIcon.setBackground(roundRect(Color.parseColor("#0B6B5C"), Color.parseColor("#F4BA16"), dp(2), 28));
        if (Build.VERSION.SDK_INT >= 21) bubbleIcon.setElevation(dp(6));

        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(54), dp(54));
        container.addView(bubbleIcon, iconLp);

        // Expandable compact action pill (hidden until tapped)
        menuPill = new LinearLayout(this);
        menuPill.setOrientation(LinearLayout.HORIZONTAL);
        menuPill.setGravity(Gravity.CENTER_VERTICAL);
        menuPill.setPadding(dp(8), dp(6), dp(8), dp(6));
        menuPill.setBackground(roundRect(Color.parseColor("#EE132226"), Color.parseColor("#2A444C"), dp(1), 24));
        if (Build.VERSION.SDK_INT >= 21) menuPill.setElevation(dp(6));
        menuPill.setVisibility(View.GONE);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillLp.setMargins(dp(8), 0, dp(8), 0);

        menuPill.addView(makeMenuAction("🎧 سماع", Color.parseColor("#0E7C6B"), new View.OnClickListener() {
            @Override public void onClick(View v) { startAudioListenMode(); }
        }));
        menuPill.addView(makeMenuAction("📸 سكرين", Color.parseColor("#C88A00"), new View.OnClickListener() {
            @Override public void onClick(View v) { triggerScreenTranslate(); }
        }));
        menuPill.addView(makeMenuAction("✍️ كتابة", Color.parseColor("#2563EB"), new View.OnClickListener() {
            @Override public void onClick(View v) { toggleMenu(false); showQuickWriteCard(); }
        }));
        menuPill.addView(makeMenuAction("✕", Color.parseColor("#B91C1C"), new View.OnClickListener() {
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

        // Smooth drag & tap handler on the bubble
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
            // Keep expanded pill inside screen bounds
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

    // ---- 1. LIVE AUDIO / VOICE NOTE / REELS LISTENER ----
    private void startAudioListenMode() {
        toggleMenu(false);
        removePanel();
        try {
            stopRecordingQuietly();
            recordedFile = new File(getCacheDir(), "reel_listen_" + System.currentTimeMillis() + ".m4a");
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(48000);
            recorder.setAudioSamplingRate(24000);
            recorder.setOutputFile(recordedFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            isRecordingAudio = true;

            // Transform bubble into clear pulsing red STOP button so user can press Play on Telegram/Reels!
            bubbleIcon.setText("⏹️");
            bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            bubbleIcon.setBackground(roundRect(Color.parseColor("#DC2626"), Color.parseColor("#FEF08A"), dp(3), 28));
            Toast.makeText(this, "🎧 جاري الاستماع! شغّل التسجيل أو الريلز الآن، واضغط الزر الأحمر عند الانتهاء للترجمة", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            stopRecordingQuietly();
            Toast.makeText(this, "اسمح بصلاحية المايكروفون من داخل التطبيق أولاً ثم أعد المحاولة", Toast.LENGTH_LONG).show();
        }
    }

    private void stopAndTranslateRecordedAudio() {
        final File audio = recordedFile;
        stopRecordingQuietly();
        resetBubbleAppearance();
        if (audio == null || !audio.exists() || audio.length() < 1000) {
            Toast.makeText(this, "التسجيل قصير جداً", Toast.LENGTH_SHORT).show();
            return;
        }
        showLoadingCard("🎧 جاري تحليل الصوت الإيراني وترجمته...");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject res = AiEngine.translateAudioFile(FloatingService.this, audio, "fa_to_ar", "iraqi");
                    showResultCard("🎧 ترجمة الصوت / الريلز", res);
                } catch (Exception e) {
                    showErrorCard(e.getMessage());
                } finally {
                    try { audio.delete(); } catch (Exception ignored) {}
                }
            }
        });
    }

    private void stopRecordingQuietly() {
        isRecordingAudio = false;
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            try { recorder.reset(); } catch (Exception ignored) {}
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
        }
    }

    private void resetBubbleAppearance() {
        if (bubbleIcon != null) {
            bubbleIcon.setText("ع⇄ف");
            bubbleIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            bubbleIcon.setBackground(roundRect(Color.parseColor("#0B6B5C"), Color.parseColor("#F4BA16"), dp(2), 28));
        }
    }

    // ---- 2. SCREEN CAPTURE + TRANSLATE ----
    private void triggerScreenTranslate() {
        toggleMenu(false);
        removePanel();
        setBubbleVisible(false);
        Intent i = new Intent(this, ScreenCaptureActivity.class);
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

                if (!extracted.isEmpty()) {
                    TextView exTv = new TextView(FloatingService.this);
                    exTv.setText("الأصل: " + extracted);
                    exTv.setTextColor(Color.parseColor("#9FB4BD"));
                    exTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    exTv.setPadding(0, 0, 0, dp(6));
                    body.addView(exTv);
                }

                TextView trTv = new TextView(FloatingService.this);
                trTv.setText(translation);
                trTv.setTextColor(Color.WHITE);
                trTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
                trTv.setTypeface(Typeface.DEFAULT_BOLD);
                trTv.setLineSpacing(dp(4), 1.0f);
                body.addView(trTv);

                if (!pron.isEmpty()) {
                    TextView prTv = new TextView(FloatingService.this);
                    prTv.setText("🗣️ " + pron);
                    prTv.setTextColor(Color.parseColor("#6EE7B7"));
                    prTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    prTv.setPadding(0, dp(6), 0, 0);
                    body.addView(prTv);
                }

                if (!note.isEmpty()) {
                    TextView ntTv = new TextView(FloatingService.this);
                    ntTv.setText("💡 " + note);
                    ntTv.setTextColor(Color.parseColor("#FDE68A"));
                    ntTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    ntTv.setPadding(0, dp(6), 0, 0);
                    body.addView(ntTv);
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
                footer.setPadding(0, dp(6), 0, 0);

                Button cp = new Button(FloatingService.this);
                cp.setText("📋 نسخ الترجمة");
                cp.setTextColor(Color.WHITE);
                cp.setAllCaps(false);
                cp.setBackground(roundRect(Color.parseColor("#0F8B77"), 0, 0, 12));
                cp.setLayoutParams(new LinearLayout.LayoutParams(0, dp(40), 1f));
                cp.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { copyToClipboard(translation); }
                });
                footer.addView(cp);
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
        card.setBackground(roundRect(Color.parseColor("#F2121F24"), Color.parseColor("#18A58E"), dp(2), 20));
        if (Build.VERSION.SDK_INT >= 21) card.setElevation(dp(10));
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
