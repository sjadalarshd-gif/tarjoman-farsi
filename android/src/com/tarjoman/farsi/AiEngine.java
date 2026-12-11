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
        "أنت مترجم خبير ثنائي اللغة تفهم كل أنواع الفارسية: العامية الإيرانية المحكية، الأمثال الشعبية، الرسمية والأدبية، وحتى الـ Pinglish.\n" +
        "ترجم بدقة وسلاسة إلى العربية حسب الأسلوب المطلوب (iraqi = لهجة عراقية بغدادية طبيعية، msa = عربية فصحى سلسة).\n" +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة العربية\",\"detected_register\":\"نوع النص الفارسي\"," +
        "\"persian_clean\":\"النص الفارسي بالخط الفارسي السليم\",\"alt_translation\":\"الترجمة بالأسلوب البديل\",\"note\":\"شرح قصير لأي مصطلح أو مثل\"}";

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
            String[] gemModels = new String[]{"gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-2.5-flash"};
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
            String[] models = new String[]{"gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-2.5-flash"};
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
                    body.put("generationConfig", new JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"));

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
     * Listen to a recorded audio file (Iranian Telegram voice note, Instagram Reel, or speech)
     * and transcribe + translate it directly!
     */
    public static JSONObject translateAudioFile(Context ctx, File audioFile, String direction, String arabicStyle) throws Exception {
        SharedPreferences p = prefs(ctx);
        String geminiKey = p.getString("geminiKey", "").trim();
        String groqKey = p.getString("groqKey", "").trim();

        byte[] audioBytes = readFileBytes(audioFile);
        if (audioBytes.length < 1000) {
            throw new RuntimeException("التسجيل قصير جداً أو لم يُسمع صوت واضح");
        }

        // 1. Gemini Native Multimodal Audio (hears Persian slang + Reels background music directly!)
        if (!geminiKey.isEmpty()) {
            String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);
            String styleHint = "iraqi".equals(arabicStyle) ? "اللهجة العراقية البغدادية الطبيعية" : "العربية الفصحى السلسة";
            String prompt;
            if ("ar_to_fa".equals(direction)) {
                prompt =
                    "استمع لهذا التسجيل الصوتي العربي بدقة، اكتب ما قيل، وترجمه إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای).\n" +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"extracted_text\":\"ما قيل في التسجيل\",\"translation\":\"الترجمة بالفارسية العامية\"," +
                    "\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة\",\"note\":\"ملاحظة سريعة\"}";
            } else {
                prompt =
                    "استمع لهذا التسجيل الصوتي أو الريلز الإيراني/الفارسي بدقة (تجاهل أي موسيقى خلفية وركز على الكلام الفارسي العامي أو الرسمي).\n" +
                    "اكتب الكلام الفارسي المسموع، وترجمه بدقة وسلاسة إلى " + styleHint + ".\n" +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"extracted_text\":\"الكلام الفارسي المسموع\",\"translation\":\"الترجمة العربية الكاملة\"," +
                    "\"detected_register\":\"نوع الصوت (عامية إيرانية / رسمي)\",\"note\":\"ملخص أو شرح لأي مصطلح إيراني\"}";
            }

            String[] models = new String[]{"gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-2.5-flash"};
            for (String m : models) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + geminiKey;
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", prompt));
                    parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/mp4").put("data", b64)));

                    JSONObject body = new JSONObject();
                    body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
                    body.put("generationConfig", new JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"));

                    String resp = httpPostJson(url, body.toString(), null);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_gemini_audio");
                    return out;
                } catch (Exception ignored) {}
            }
        }

        // 2. Groq Whisper Large V3 Turbo -> Groq LLM Translation!
        if (!groqKey.isEmpty()) {
            String lang = "ar_to_fa".equals(direction) ? "ar" : "fa";
            String heard = groqWhisperTranscribe(audioBytes, audioFile.getName(), lang, groqKey);
            if (heard == null || heard.trim().isEmpty()) {
                throw new RuntimeException("لم يُسمع كلام واضح في التسجيل — ارفع صوت الهاتف قليلاً وأعد المحاولة");
            }
            JSONObject tr = translateText(ctx, heard, direction, "polite_colloquial", arabicStyle);
            tr.put("extracted_text", heard);
            return tr;
        }

        throw new RuntimeException("لترجمة التسجيلات الصوتية والريلز، أضف مفتاح Gemini أو Groq المجاني من الإعدادات ⚙️");
    }

    private static String groqWhisperTranscribe(byte[] audioBytes, String filename, String lang, String groqKey) throws Exception {
        String boundary = "----TarjomanAudioBoundary8842";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        String nl = "\r\n";

        bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"model\"" + nl + nl + "whisper-large-v3-turbo" + nl).getBytes(StandardCharsets.UTF_8));
        bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"language\"" + nl + nl + lang + nl).getBytes(StandardCharsets.UTF_8));
        bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"response_format\"" + nl + nl + "json" + nl).getBytes(StandardCharsets.UTF_8));
        bos.write(("--" + boundary + nl + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"" + nl + "Content-Type: audio/mp4" + nl + nl).getBytes(StandardCharsets.UTF_8));
        bos.write(audioBytes);
        bos.write((nl + "--" + boundary + "--" + nl).getBytes(StandardCharsets.UTF_8));

        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "Bearer " + groqKey);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(35000);
        OutputStream os = conn.getOutputStream();
        os.write(bos.toByteArray());
        os.close();
        String resp = readStream(conn);
        return new JSONObject(resp).optString("text", "").trim();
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
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (authHeader != null) conn.setRequestProperty("Authorization", authHeader);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(35000);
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
