package com.tarjoman.farsi;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared AI Engine for text, image (OCR+Vision), and audio (Voice Notes / Reels) translation.
 * Used cleanly by both MainActivity and FloatingService.
 */
public class AiEngine {

    public static final String PREFS_NAME = "tarjoman_farsi_prefs";

    private static final String SYSTEM_AR_TO_FA =
        "أنت مترجم خبير ثنائي اللغة (عربي وفارسي إيراني محلي) متخصص في الترجمة من العربية (فصحى أو عراقية أو أي لهجة) " +
        "إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای تهرانی) كما يتحدث الناس فعلاً في الشارع والسوق.\n" +
        "استخدم دائماً صيغ الفارسية المحكية (مثل: می‌خوام، می‌رم، چطوری، این چنده، نمیشه، بریم، مرسی، دستت درد نکنه).\n" +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة بالفارسية العامية\",\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة بوضوح\"," +
        "\"pronunciation_lat\":\"النطق بحروف لاتينية سهلة\",\"formal_alt\":\"المقابل بالفارسية الرسمية\",\"note\":\"ملاحظة عربية قصيرة\"}";

    private static final String SYSTEM_FA_TO_AR =
        "أنت مترجم فوري محترف ثنائي اللغة متخصص في نقل المعنى الحقيقي من الفارسية (العامية الإيرانية المحكية، التعابير الشعبية، التعارف، الرسمية، أو الـ Pinglish) إلى عربية طبيعية مترابطة ومفهومة تماماً.\n" +
        "قواعد صارمة:\n" +
        "1. لا تترجم حرفياً أبداً! افهم الفكرة والمقصود الكامل من الجملة ثم صُغها بأسلوب عربي سلس ومتماسك كأن متحدثاً عربياً يقولها بطبيعته.\n" +
        "2. ترجم التعابير الإيرانية والتعارف بمعناها الحقيقي لا الحرفي (مثلاً: قربونت برم = فدوة إلك/يا غالي، دستم بنده = مشغول هسه، ردیفش می‌کنم = أرتبها/أضبطها، دمت گرم = عاشت إيدك، بی‌خیال = عوفها/انسى، خیالت راحت = لا تشيل هم، زحمتی بکش = بلا زحمة عليك).\n" +
        "3. التزم بالأسلوب المطلوب: (iraqi = لهجة عراقية بغدادية واضحة، راقية وسلسة ومفهومة للجميع؛ msa = عربية فصحى عصرية سلسة) مع علامات ترقيم مرتّبة.\n" +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة العربية الطبيعية المترابطة والمفهومة\",\"detected_register\":\"نوع النص الفارسي\"," +
        "\"persian_clean\":\"النص الفارسي بالخط الفارسي السليم\",\"alt_translation\":\"الترجمة بالأسلوب البديل\",\"note\":\"توضيح قصير جداً لأي مصطلح أو مثل إيراني\"}";

    private static final String SPOKEN_FA_TO_AR_RULES =
        "أنت مترجم فوري محترف متخصص في ترجمة التسجيلات الصوتية والريلز الإيرانية إلى عربية واضحة، مترابطة، ومفهومة كأنها كلام عربي طبيعي 100%.\n" +
        "القواعد الذهبية (مهمة جداً):\n" +
        "1. افهم الكلام كاملاً أولاً ثم انقل المعنى المقصود بجمل عربية متسقة وسلسة ومرتبة بعلامات ترقيم — ممنوع الترجمة الحرفية المفككة!\n" +
        "2. انقل التعابير الإيرانية والتعارف بمعناها الحقيقي: (قربونت برم/فدات شم = فدوة إلك/يا غالي، دستم بنده = مشغول هسه، ردیفش می‌کنم = أرتبه/أضبطه، دمت گرم = عاشت إيدك، زحمتی بکش = بلا زحمة عليك، خیالت راحت = لا تشيل هم، بی‌خیال = عوفها/مو مشكلة، حواست باشه = دير بالك، راستش = الصراحة).\n" +
        "3. إذا كان في الكلام المفرّغ أخطاء سمعية أو كلمات متداخلة بدون فواصل، صحّحها بذكاء حسب السياق حتى يطلع المعنى العربي واضح ومفهوم بالكامل.\n" +
        "4. تجاهل حشو الكلام المكرر الذي يفسد السلاسة، واحتفظ بكل تفصيل ومعلومة مهمة قالها المتحدث.\n";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static JSONObject translateText(Context ctx, String text, String direction, String persianTone, String arabicStyle) throws Exception {
        SharedPreferences p = prefs(ctx);
        String serverUrl = p.getString("serverUrl", "").trim();
        String geminiKey = p.getString("geminiKey", "").trim();
        String groqKey = p.getString("groqKey", "").trim();

        if (!serverUrl.isEmpty()) {
            try {
                String ep = serverUrl.endsWith("/") ? serverUrl + "api/translate" : serverUrl + "/api/translate";
                JSONObject req = new JSONObject();
                req.put("text", text);
                req.put("direction", direction);
                req.put("persian_tone", persianTone);
                req.put("arabic_style", arabicStyle);
                String resp = httpPostJson(ep, req.toString(), null);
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
            String[] gemModels = new String[]{"gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3-flash-preview"};
            for (String m : gemModels) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                    JSONObject body = new JSONObject();
                    JSONObject sys = new JSONObject();
                    sys.put("parts", new JSONArray().put(new JSONObject().put("text", sysPrompt)));
                    body.put("systemInstruction", sys);

                    JSONObject c = new JSONObject();
                    c.put("parts", new JSONArray().put(new JSONObject().put("text", userMsg)));
                    body.put("contents", new JSONArray().put(c));

                    JSONObject gc = new JSONObject();
                    gc.put("temperature", 0.25);
                    gc.put("responseMimeType", "application/json");
                    gc.put("thinkingConfig", new JSONObject().put("thinkingLevel", "minimal"));
                    body.put("generationConfig", gc);

                    String resp = httpPostJson(url, body.toString(), null, 15000);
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
            JSONObject out = callGroqChatJson(groqKey, sysPrompt, userMsg);
            if (out != null) return out;
        }

        return quickOnlineTranslate(text, direction);
    }

    private static JSONObject callGroqChatJson(String groqKey, String sysPrompt, String userMsg) {
        String[] groqModels = new String[]{"openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"};
        for (String m : groqModels) {
            try {
                JSONObject body = new JSONObject();
                body.put("model", m);
                body.put("temperature", 0.2);
                body.put("response_format", new JSONObject().put("type", "json_object"));
                if (m.contains("gpt-oss")) {
                    body.put("reasoning_effort", "low");
                }
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                msgs.put(new JSONObject().put("role", "user").put("content", userMsg));
                body.put("messages", msgs);

                String resp = httpPostJson("https://api.groq.com/openai/v1/chat/completions", body.toString(), "Bearer " + groqKey, 16000);
                JSONObject r = new JSONObject(resp);
                String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                JSONObject out = parseJsonFromText(raw);
                out.put("mode", "ai_groq");
                return out;
            } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * Translate an image (photo, menu, WhatsApp/Instagram screenshot) using Gemini Multimodal Vision
     * or Groq Vision fallback. Automatically compresses large bitmaps for blazing speed.
     */
    public static JSONObject translateImage(Context ctx, byte[] imageBytes, String direction, String arabicStyle) throws Exception {
        SharedPreferences p = prefs(ctx);
        String geminiKey = p.getString("geminiKey", "").trim();
        String groqKey = p.getString("groqKey", "").trim();

        byte[] compactJpeg = compressJpeg(imageBytes, 1280, 82);
        String b64 = Base64.encodeToString(compactJpeg, Base64.NO_WRAP);

        String prompt;
        if ("ar_to_fa".equals(direction)) {
            prompt =
                "اقرأ كل النصوص العربية الواضحة في هذه الصورة وترجمها إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای).\n" +
                "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط:\n" +
                "{\"extracted_text\":\"النص المستخرج من الصورة\",\"translation\":\"الترجمة بالفارسية العامية\"," +
                "\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة\",\"note\":\"ملاحظة سريعة مفيدة\"}";
        } else {
            String styleHint = "iraqi".equals(arabicStyle) ? "اللهجة العراقية البغدادية الطبيعية" : "العربية الفصحى السلسة";
            prompt =
                "اقرأ كل النصوص الفارسية (أو الإنكليزية/الپينگليش إن وجدت) في هذه الصورة — سواء كانت قائمة طعام، لافتة، محادثة، أو سكرين شوت — " +
                "وترجمها بدقة وبوضوح إلى " + styleHint + ".\n" +
                "إذا لم يوجد نص واضح في الصورة صف محتواها باختصار.\n" +
                "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط:\n" +
                "{\"extracted_text\":\"النص الأصلي المستخرج من الصورة\",\"translation\":\"الترجمة العربية الكاملة الواضحة\"," +
                "\"detected_register\":\"نوع النص في الصورة\",\"note\":\"ملاحظة سريعة أو شرح لأي مصطلح\"}";
        }

        if (!geminiKey.isEmpty()) {
            String[] models = new String[]{"gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3-flash-preview"};
            for (String m : models) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", prompt));
                    JSONObject imgPart = new JSONObject();
                    imgPart.put("inlineData", new JSONObject().put("mimeType", "image/jpeg").put("data", b64));
                    parts.put(imgPart);

                    JSONObject body = new JSONObject();
                    body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
                    JSONObject gc = new JSONObject();
                    gc.put("temperature", 0.2);
                    gc.put("responseMimeType", "application/json");
                    gc.put("thinkingConfig", new JSONObject().put("thinkingLevel", "minimal"));
                    body.put("generationConfig", gc);

                    String resp = httpPostJson(url, body.toString(), null, 18000);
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
            String[] vModels = new String[]{"meta-llama/llama-4-scout-17b-16e-instruct", "meta-llama/llama-4-maverick-17b-128e-instruct"};
            for (String m : vModels) {
                try {
                    JSONArray content = new JSONArray();
                    content.put(new JSONObject().put("type", "text").put("text", prompt));
                    content.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + b64)));

                    JSONObject body = new JSONObject();
                    body.put("model", m);
                    body.put("temperature", 0.2);
                    body.put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));

                    String resp = httpPostJson("https://api.groq.com/openai/v1/chat/completions", body.toString(), "Bearer " + groqKey);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_groq");
                    return out;
                } catch (Exception ignored) {}
            }
        }

        throw new RuntimeException("لترجمة الصور والسكرين شوت، أضف مفتاح Gemini أو Groq المجاني من الإعدادات ⚙️");
    }

    /**
     * Listen to an audio file (recorded WAV from FloatingService OR shared Telegram .ogg / WhatsApp .m4a / .mp3)
     * and transcribe + translate it accurately without "music" hallucinations!
     */
    public static JSONObject translateAudioFile(Context ctx, File audioFile, String direction, String arabicStyle) throws Exception {
        return translateAudioFile(ctx, audioFile, null, direction, arabicStyle);
    }

    public static JSONObject translateAudioFile(Context ctx, File audioFile, String mimeHint, String direction, String arabicStyle) throws Exception {
        SharedPreferences p = prefs(ctx);
        String geminiKey = p.getString("geminiKey", "").trim();
        String groqKey = p.getString("groqKey", "").trim();

        byte[] audioBytes = readFileBytes(audioFile);
        if (audioBytes.length < 1000) {
            throw new RuntimeException("التسجيل قصير جداً أو لم يُسمع صوت واضح");
        }

        String mimeType = detectAudioMime(audioFile.getName(), mimeHint, audioBytes);
        String styleHint = "iraqi".equals(arabicStyle)
            ? "لهجة عراقية بغدادية واضحة، متماسكة، وطبيعية جداً (مفهومة وسلسة)"
            : "عربية فصحى عصرية سلسة وواضحة جداً";
        String lastErr = null;

        // 1. ULTRA-FAST PATH (~0.8s total!): Groq Whisper Large v3 Turbo -> Groq 120B Smart Meaning-First Translator!
        // Running Groq FIRST when configured eliminates multi-minute Gemini waits/429s!
        if (!groqKey.isEmpty()) {
            try {
                String lang = "ar_to_fa".equals(direction) ? "ar" : "fa";
                String heard = groqWhisperTranscribe(audioBytes, audioFile.getName(), mimeType, lang, groqKey);
                if (heard != null && !heard.trim().isEmpty() && !isHallucinatedMusic(heard)) {
                    String sys = "ar_to_fa".equals(direction)
                        ? SYSTEM_AR_TO_FA
                        : (SPOKEN_FA_TO_AR_RULES +
                           "الأسلوب المطلوب: " + styleHint + ".\n" +
                           "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                           "{\"translation\":\"الترجمة العربية الطبيعية المتماسكة والمفهومة\",\"detected_register\":\"عامية إيرانية محكية\",\"note\":\"ملخص أو شرح قصير لأي تعبير إيراني مهم\"}");
                    String uMsg = "ar_to_fa".equals(direction)
                        ? ("النص العربي المسموع للترجمة للفارسية العامية:\n" + heard)
                        : ("الكلام الفارسي المسموع من التسجيل الصوتي (افهم المقصود وترجمه بسلاسة بدون حرفية):\n" + heard);

                    JSONObject tr = callGroqChatJson(groqKey, sys, uMsg);
                    if (tr != null && !tr.optString("translation", "").trim().isEmpty()) {
                        tr.put("extracted_text", heard);
                        tr.put("mode", "ai_groq_audio");
                        return tr;
                    }
                } else {
                    lastErr = "لم يُسمع كلام واضح في التسجيل — ارفع صوت الجهاز أو شارك البصمة الصوتية مباشرة إلى «ترجمان فارسی»";
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
        }

        // 2. FAST GEMINI MULTIMODAL AUDIO (with thinkingLevel="minimal" -> 1-4s instead of 35s+ timeout!)
        if (!geminiKey.isEmpty()) {
            String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);
            String prompt;
            if ("ar_to_fa".equals(direction)) {
                prompt =
                    "استمع بدقة للكلام البشري العربي في هذا التسجيل الصوتي، افهم المقصود بالكامل، ثم ترجمه إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای).\n" +
                    "لا تصف الكلام بأنه موسيقى ولا تؤلّف كلاماً غير موجود. فقط إذا كان الملف صامتاً تماماً ضع no_speech=true.\n" +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"no_speech\":false,\"extracted_text\":\"ما قيل في التسجيل\",\"translation\":\"الترجمة بالفارسية العامية\"," +
                    "\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة\",\"note\":\"ملاحظة سريعة\"}";
            } else {
                prompt =
                    SPOKEN_FA_TO_AR_RULES +
                    "5. ممنوع تماماً وصف الكلام البشري بأنه «موسيقى» أو «أغنية»، وممنوع تأليف كلام غير موجود. فقط إذا كان التسجيل صامتاً تماماً ضع no_speech=true.\n" +
                    "الأسلوب المطلوب للترجمة: " + styleHint + ".\n" +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"no_speech\":false,\"extracted_text\":\"الكلام الفارسي المسموع بشكل مرتب\",\"translation\":\"الترجمة العربية الطبيعية المتماسكة والمفهومة بالكامل\"," +
                    "\"detected_register\":\"نوع الصوت (عامية إيرانية / رسمي)\",\"note\":\"توضيح قصير جداً لأي مصطلح أو تعبير إيراني\"}";
            }

            String[] models = new String[]{"gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3-flash-preview"};
            for (String m : models) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", prompt));
                    parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", mimeType).put("data", b64)));

                    JSONObject body = new JSONObject();
                    body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
                    JSONObject gc = new JSONObject();
                    gc.put("temperature", 0.15);
                    gc.put("responseMimeType", "application/json");
                    gc.put("thinkingConfig", new JSONObject().put("thinkingLevel", "minimal"));
                    body.put("generationConfig", gc);

                    String resp = httpPostJson(url, body.toString(), null, 20000);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    JSONObject out = parseJsonFromText(raw);
                    String ex = out.optString("extracted_text", "").trim();
                    String tr = out.optString("translation", "").trim();
                    boolean noSpeech = out.optBoolean("no_speech", false) || isHallucinatedMusic(ex) || isHallucinatedMusic(tr);
                    if (noSpeech) {
                        lastErr = "لم يُسمع كلام بشري واضح في التسجيل — تأكد من رفع صوت السماعة أو شارك البصمة مباشرة إلى «ترجمان فارسی»";
                        continue;
                    }
                    out.put("mode", "ai_gemini_audio");
                    return out;
                } catch (Exception e) {
                    lastErr = e.getMessage();
                }
            }
        }

        if (lastErr != null && !lastErr.isEmpty()) {
            throw new RuntimeException(lastErr);
        }
        throw new RuntimeException("لترجمة التسجيلات الصوتية والريلز، أضف مفتاح Groq (الأسرع) أو Gemini المجاني من الإعدادات ⚙️");
    }

    public static String detectAudioMime(String filename, String hint, byte[] bytes) {
        if (bytes != null && bytes.length >= 4) {
            if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F') return "audio/wav";
            if (bytes[0] == 'O' && bytes[1] == 'g' && bytes[2] == 'g' && bytes[3] == 'S') return "audio/ogg";
            if ((bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') || ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xE0) == 0xE0)) return "audio/mpeg";
            if (bytes.length >= 8 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') return "audio/mp4";
        }
        if (hint != null && hint.startsWith("audio/")) return hint;
        String lower = filename != null ? filename.toLowerCase() : "";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".ogg") || lower.endsWith(".oga") || lower.endsWith(".opus")) return "audio/ogg";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".aac")) return "audio/aac";
        if (lower.endsWith(".amr")) return "audio/amr";
        if (lower.endsWith(".webm")) return "audio/webm";
        return "audio/mp4";
    }

    private static boolean isHallucinatedMusic(String s) {
        if (s == null) return true;
        String t = s.trim().toLowerCase()
            .replace("[", "").replace("]", "")
            .replace("(", "").replace(")", "")
            .replace("♪", "").replace("🎵", "").replace("🎶", "").trim();
        if (t.isEmpty()) return true;
        if (t.equals("موسیقی") || t.equals("موسيقى") || t.equals("موسيقى.") || t.equals("موسیقی.")
            || t.equals("music") || t.equals("music.") || t.equals("instrumental")
            || t.equals("صوت موسيقى") || t.equals("موسيقى خلفية") || t.equals("موسيقى فقط")
            || t.equals("لا يوجد كلام") || t.equals("زیرنویس") || t.equals("ممنون از تماشای شما")
            || t.equals("thank you for watching") || t.equals("thanks for watching")
            || t.equals("pym jbz")) {
            return true;
        }
        return false;
    }

    private static String groqWhisperTranscribe(byte[] audioBytes, String filename, String mimeType, String lang, String groqKey) throws Exception {
        String[] whisperModels = new String[]{"whisper-large-v3-turbo", "whisper-large-v3"};
        String hintPrompt = "fa".equals(lang)
            ? "سلام، چطوری؟ مکالمه فارسی محاوره‌ای ایرانی."
            : "مرحباً، محادثة عربية طبيعية.";
        Exception lastErr = null;

        for (String model : whisperModels) {
            try {
                String boundary = "----TarjomanAudioBoundary8842";
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                String nl = "\r\n";

                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"model\"" + nl + nl + model + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"language\"" + nl + nl + lang + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"temperature\"" + nl + nl + "0" + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"prompt\"" + nl + nl + hintPrompt + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"response_format\"" + nl + nl + "verbose_json" + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"" + nl + "Content-Type: " + mimeType + nl + nl).getBytes(StandardCharsets.UTF_8));
                bos.write(audioBytes);
                bos.write((nl + "--" + boundary + "--" + nl).getBytes(StandardCharsets.UTF_8));

                HttpURLConnection conn = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + groqKey);
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                OutputStream os = conn.getOutputStream();
                os.write(bos.toByteArray());
                os.close();
                String resp = readStream(conn);
                JSONObject j = new JSONObject(resp);
                String text = j.optString("text", "").trim();

                // Check Whisper segment no_speech_prob to reject silence hallucinations
                JSONArray segs = j.optJSONArray("segments");
                if (segs != null && segs.length() > 0) {
                    boolean allNoSpeech = true;
                    for (int i = 0; i < segs.length(); i++) {
                        double nsp = segs.getJSONObject(i).optDouble("no_speech_prob", 0.0);
                        if (nsp < 0.85) { allNoSpeech = false; break; }
                    }
                    if (allNoSpeech) return "";
                }
                if (isHallucinatedMusic(text)) return "";
                return text;
            } catch (Exception e) {
                lastErr = e;
            }
        }
        if (lastErr != null) throw lastErr;
        return "";
    }

    public static byte[] compressJpeg(byte[] rawBytes, int maxDim, int quality) {
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length);
            if (bmp == null) return rawBytes;
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w > maxDim || h > maxDim) {
                float sc = Math.min((float) maxDim / w, (float) maxDim / h);
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, (int) (w * sc)), Math.max(1, (int) (h * sc)), true);
                bmp.recycle();
                bmp = scaled;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Exception e) {
            return rawBytes;
        }
    }

    public static byte[] readFileBytes(File f) throws Exception {
        FileInputStream fis = new FileInputStream(f);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        fis.close();
        return bos.toByteArray();
    }

    private static JSONObject quickOnlineTranslate(String text, String direction) throws Exception {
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
            out.put("note", "وضع الترجمة السريعة المجانية — أضف مفتاح Gemini المجاني بالإعدادات لترجمة الصور والريلز والصوت الإيراني الطبيعي.");
        } else {
            out.put("translation", rawTrans);
            out.put("detected_register", "ترجمة فورية");
            out.put("persian_clean", text);
            out.put("alt_translation", "");
            out.put("note", "أضف مفتاح Gemini أو Groq المجاني بالإعدادات لتفعيل اللهجة العراقية وترجمة الصور والتسجيلات الصوتية.");
        }
        return out;
    }

    private static String toColloquialPersian(String s) {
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

    public static JSONObject parseJsonFromText(String raw) throws Exception {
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

    public static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        return readStream(conn);
    }

    public static String httpPostJson(String urlStr, String jsonBody, String authHeader) throws Exception {
        return httpPostJson(urlStr, jsonBody, authHeader, 20000);
    }

    public static String httpPostJson(String urlStr, String jsonBody, String authHeader, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (authHeader != null) conn.setRequestProperty("Authorization", authHeader);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(readTimeoutMs);
        OutputStream os = conn.getOutputStream();
        os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
        os.close();
        return readStream(conn);
    }

    public static byte[] httpPostBytes(String urlStr, String jsonBody) throws Exception {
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

    private static String readStream(HttpURLConnection conn) throws Exception {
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
