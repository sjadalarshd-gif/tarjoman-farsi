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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared AI Engine v2.3:
 *  - Unlimited Multi-Key Pools with Automatic Round-Robin Rotation & 429 Cooldown Failover
 *    across Gemini, Groq, OpenRouter (Free), and Cerebras (Free)!
 *  - Ultra-Fast Audio Translation (Groq Whisper Turbo -> 120B, Gemini thinkingLevel=minimal)
 *  - Rich Interactive Persian Learning Coach (word breakdown, colloquial rules, bonus street example)
 */
public class AiEngine {

    public static final String PREFS_NAME = "tarjoman_farsi_prefs";

    private static final long COOLDOWN_MS = 65_000L;
    private static final Map<String, Long> keyCooldowns = new ConcurrentHashMap<String, Long>();
    private static final Map<String, AtomicInteger> rrCounters = new ConcurrentHashMap<String, AtomicInteger>();

    private static final String SPEECH_REPAIR_BLOCK =
        "قاعدة التصحيح الجراحي المحافظ (ممنوع تغيير المعنى أبداً!):\n" +
        "1. حافظ على كلام المتحدث الأصلي بدقة 100%! لا تُعد الصياغة، لا تغيّر اللهجة العراقية أو الفارسية العامية، ولا تبدّل أي كلمة صحيحة أو مفهومة أبداً.\n" +
        "2. يُسمح بتصحيح كلمة واحدة فقط إذا كانت **مشوّهة صوتياً وغير منطقية إطلاقاً في السياق** (مثل خطأ سمعي واضح: «شدد سعر»←«شكد سعر» أو «قربون تبرم»←«قربونت برم»)، ويجب أن تكون الكلمة البديلة قريبة جداً منها في النطق واللفظ.\n" +
        "3. إذا كانت الجملة مفهومة وصحيحة (حتى لو كانت عامية أو غير مرتّبة)، أرجعها في \"corrected_source\" كما هي حرفياً دون لمس حرف واحد، وضع \"was_corrected\":false و \"correction_note\":\"\".\n" +
        "4. ترجم الجملة بعد ذلك بدقة وأمانة كاملة للمعنى الأصلي!\n";

    private static final String LEARNING_LANG_LOCK =
        "قاعدة لغوية صارمة جداً لركن التعلّم: المستخدم عربي يتعلم الفارسية، لذلك يجب أن تكون لغة الشرح في الحقول (note و colloquial_rule و vocab[].ar و extra_example.ar) باللغة العربية 100% دائماً في كلا الاتجاهين (عربي←فارسي وفارسي←عربي)! " +
        "ممنوع تماماً كتابة الشرح أو المعنى بالفارسية (تُكتب الكلمات الفارسية فقط داخل الحقول fa و formal أو بين قوسين كمثال أثناء الشرح بالعربية).\n";

    private static final String LEARNING_SCHEMA_HINT =
        "\"note\":\"شرح تعليمي وافٍ باللغة العربية 100% (ممنوع الشرح بالفارسية!) يوضح معاني التعابير الفارسية في هذه الجملة والفرق بين العامي والرسمي ولماذا استُخدمت هكذا\"," +
        "\"colloquial_rule\":\"شرح باللغة العربية 100% لقاعدة عامية إيرانية حقيقية ظهرت فعلاً في هذه الجملة تحديداً (لا تذكر قاعدة غير موجودة بالجملة!) مع مثالين سريعين لنفس القاعدة\"," +
        "\"vocab\":[{\"fa\":\"الكلمة أو التعبير بالفارسية العامية\",\"formal\":\"المقابل بالفارسية الرسمية إن اختلف وإلا فارغ\",\"ar\":\"المعنى باللغة العربية فقط (ممنوع كتابة فارسي هنا!)\",\"pron\":\"النطق بحروف عربية مشكّلة\"}]," +
        "\"extra_example\":{\"fa\":\"مثال يومي جديد بالفارسية العامية يستخدم نفس الكلمة أو القاعدة\",\"pron\":\"نطقه بحروف عربية مشكّلة\",\"ar\":\"معناه باللغة العربية فقط\"}";

    private static final String SYSTEM_AR_TO_FA =
        "أنت مترجم ومعلّم لغة فارسية خبير لمتحدثي العربية. تترجم من العربية (فصحى أو عراقية أو أي لهجة) " +
        "إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای تهرانی) كما يتحدث الناس فعلاً في الشارع والسوق، وتشرح للمستخدم الفارسية باللغة العربية الواضحة!\n" +
        "استخدم دائماً صيغ الفارسية المحكية (مثل: می‌خوام، می‌رم، چطوری، این چنده، نمیشه، بریم، مرسی، دستت درد نکنه).\n" +
        LEARNING_LANG_LOCK +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة بالفارسية العامية\",\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة بوضوح\"," +
        "\"pronunciation_lat\":\"النطق بحروف لاتينية سهلة\",\"formal_alt\":\"المقابل بالفارسية الرسمية\"," +
        LEARNING_SCHEMA_HINT + "}";

    private static final String SYSTEM_FA_TO_AR =
        "أنت مترجم فوري ومعلّم فارسية محترف لمتحدثي العربية، متخصص في نقل المعنى الحقيقي من الفارسية (العامية الإيرانية المحكية، التعابير الشعبية، التعارف، الرسمية، أو الـ Pinglish) إلى عربية طبيعية مترابطة ومفهومة تماماً، مع شرح الفارسية باللغة العربية الواضحة!\n" +
        "قواعد صارمة:\n" +
        "1. لا تترجم حرفياً أبداً! افهم الفكرة والمقصود الكامل من الجملة ثم صُغها بأسلوب عربي سلس ومتماسك كأن متحدثاً عربياً يقولها بطبيعته.\n" +
        "2. ترجم التعابير الإيرانية والتعارف بمعناها الحقيقي لا الحرفي (مثلاً: قربونت برم = فدوة إلك/يا غالي، دستم بنده = مشغول هسه، ردیفش می‌کنم = أرتبها/أضبطها، دمت گرم = عاشت إيدك، بی‌خیال = عوفها/انسى، خیالت راحت = لا تشيل هم، زحمتی بکش = بلا زحمة عليك).\n" +
        "3. التزم بالأسلوب المطلوب: (iraqi = لهجة عراقية بغدادية واضحة، راقية وسلسة ومفهومة للجميع؛ msa = عربية فصحى عصرية سلسة) مع علامات ترقيم مرتّبة.\n" +
        "4. فكّك أهم 3 إلى 5 كلمات/تعابير فارسية في الجملة داخل vocab.\n" +
        LEARNING_LANG_LOCK +
        "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط بدون أي نص خارجه:\n" +
        "{\"translation\":\"الترجمة العربية الطبيعية المترابطة والمفهومة\",\"detected_register\":\"نوع النص الفارسي\"," +
        "\"persian_clean\":\"النص الفارسي بالخط الفارسي السليم\",\"alt_translation\":\"الترجمة بالأسلوب البديل\"," +
        LEARNING_SCHEMA_HINT + "}";

    private static final String SPOKEN_FA_TO_AR_RULES =
        "أنت مترجم فوري ومعلّم فارسية محترف متخصص في ترجمة التسجيلات الصوتية والريلز الإيرانية إلى عربية واضحة، مترابطة، ومفهومة كأنها كلام عربي طبيعي 100%.\n" +
        "القواعد الذهبية (مهمة جداً):\n" +
        "1. افهم الكلام كاملاً أولاً ثم انقل المعنى المقصود بجمل عربية متسقة وسلسة ومرتبة بعلامات ترقيم — ممنوع الترجمة الحرفية المفككة!\n" +
        "2. انقل التعابير الإيرانية والتعارف بمعناها الحقيقي: (قربونت برم/فدات شم = فدوة إلك/يا غالي، دستم بنده = مشغول هسه، ردیفش می‌کنم = أرتبه/أضبطه، دمت گرم = عاشت إيدك، زحمتی بکش = بلا زحمة عليك، خیالت راحت = لا تشيل هم، بی‌خیال = عوفها/مو مشكلة، حواست باشه = دير بالك، راستش = الصراحة).\n" +
        "3. إذا كان في الكلام المفرّغ أخطاء سمعية أو كلمات متداخلة بدون فواصل، صحّحها بذكاء حسب السياق حتى يطلع المعنى العربي واضح ومفهوم بالكامل.\n" +
        "4. تجاهل حشو الكلام المكرر الذي يفسد السلاسة، واحتفظ بكل تفصيل ومعلومة مهمة قالها المتحدث.\n";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** Parses newline/comma/semicolon-separated API keys, deduplicates them, and orders via round-robin skipping cooled-down keys. */
    public static List<String> getOrderedKeys(Context ctx, String prefName) {
        String raw = prefs(ctx).getString(prefName, "");
        return orderKeyPool(prefName, raw);
    }

    public static List<String> orderKeyPool(String poolId, String raw) {
        List<String> all = parseRawKeys(raw);
        if (all.size() <= 1) return all;

        AtomicInteger counter = rrCounters.get(poolId);
        if (counter == null) {
            counter = new AtomicInteger(0);
            rrCounters.put(poolId, counter);
        }
        int start = Math.abs(counter.getAndIncrement()) % all.size();
        long now = System.currentTimeMillis();

        List<String> fresh = new ArrayList<String>();
        List<String> cooling = new ArrayList<String>();
        for (int i = 0; i < all.size(); i++) {
            String k = all.get((start + i) % all.size());
            Long until = keyCooldowns.get(k);
            if (until != null && until > now) {
                cooling.add(k);
            } else {
                fresh.add(k);
            }
        }
        fresh.addAll(cooling);
        return fresh;
    }

    public static List<String> parseRawKeys(String raw) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (raw != null && !raw.trim().isEmpty()) {
            String[] parts = raw.split("[\\r\\n,;\\s]+");
            for (String p : parts) {
                String t = p.trim();
                if (t.length() >= 10) set.add(t);
            }
        }
        return new ArrayList<String>(set);
    }

    public static void maybeCooldownKey(String key, Exception e) {
        if (key == null || e == null || e.getMessage() == null) return;
        String m = e.getMessage();
        if (m.contains("HTTP 429") || m.contains("HTTP 403") || m.contains("HTTP 401") || m.contains("quota") || m.contains("rate_limit")) {
            keyCooldowns.put(key, System.currentTimeMillis() + COOLDOWN_MS);
        }
    }

    public static JSONObject translateText(Context ctx, String text, String direction, String persianTone, String arabicStyle) throws Exception {
        return translateText(ctx, text, direction, persianTone, arabicStyle, false, null);
    }

    public static JSONObject translateText(Context ctx, String text, String direction, String persianTone, String arabicStyle, boolean fromSpeech, String speechAlternatives) throws Exception {
        SharedPreferences p = prefs(ctx);
        String serverUrl = p.getString("serverUrl", "").trim();

        if (!serverUrl.isEmpty() && !fromSpeech) {
            try {
                String ep = serverUrl.endsWith("/") ? serverUrl + "api/translate" : serverUrl + "/api/translate";
                JSONObject req = new JSONObject();
                req.put("text", text);
                req.put("direction", direction);
                req.put("persian_tone", persianTone);
                req.put("arabic_style", arabicStyle);
                String resp = httpPostJson(ep, req.toString(), null, 15000);
                JSONObject obj = new JSONObject(resp);
                if (obj.has("translation")) {
                    obj.put("mode", "server");
                    return obj;
                }
            } catch (Exception ignored) {}
        }

        String sysPrompt = "ar_to_fa".equals(direction) ? SYSTEM_AR_TO_FA : SYSTEM_FA_TO_AR;
        if (fromSpeech) {
            sysPrompt = SPEECH_REPAIR_BLOCK + sysPrompt +
                "\nأضف إلى الـ JSON أيضاً المفاتيح الثلاثة التالية بدقة: \"corrected_source\":\"النص المصحح بعد الإصلاح السياقي\",\"was_corrected\":true/false,\"correction_note\":\"توضيح قصير بالعربية لما تم تصحيحه إن وُجد وإلا فارغ\".";
        }
        String userMsg;
        if ("ar_to_fa".equals(direction)) {
            String toneHint = "casual".equals(persianTone)
                ? "عامية إيرانية ودودة (مع الأصدقاء والشباب)"
                : "عامية إيرانية مهذبة (بصيغة شما، للسوق والغرباء)";
            userMsg = "درجة الأسلوب المطلوب: " + toneHint + "\nالنص العربي للترجمة:\n" + text;
        } else {
            String styleHint = "iraqi".equals(arabicStyle)
                ? "iraqi (لهجة عراقية بغدادية واضحة وطبيعية)"
                : "msa (عربية فصحى عصرية سلسة وطبيعية)";
            userMsg = "الأسلوب العربي المطلوب: " + styleHint + "\nالنص الفارسي للترجمة:\n" + text;
        }
        if (fromSpeech && speechAlternatives != null && !speechAlternatives.trim().isEmpty()) {
            userMsg += "\nبدائل سمعية محتملة التقطها المايكروفون (استعن بها لاختيار الكلمة الصحيحة سياقياً):\n" + speechAlternatives.trim();
        }

        // 1. Groq 120B (highest Persian/Iraqi reasoning IQ + blazing fast!) OR Gemini Smart Flash Pool
        List<String> groqKeys = getOrderedKeys(ctx, "groqKey");
        if (!groqKeys.isEmpty()) {
            JSONObject out = callGroqChatPool(groqKeys, sysPrompt, userMsg);
            if (out != null) return out;
        }

        // 2. Gemini Multi-Key Pool (full smart Flash models first, Lite only as fallback!)
        List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
        if (!gemKeys.isEmpty()) {
            JSONObject out = callGeminiTextPool(gemKeys, sysPrompt, userMsg);
            if (out != null) return out;
        }

        // 3. Cerebras Free Multi-Key Pool (1M tokens/day free, Llama 3.3 70B!)
        List<String> cerebrasKeys = getOrderedKeys(ctx, "cerebrasKey");
        if (!cerebrasKeys.isEmpty()) {
            JSONObject out = callOpenAiCompatPool(
                "https://api.cerebras.ai/v1/chat/completions",
                cerebrasKeys,
                new String[]{"llama-3.3-70b", "qwen-3-32b", "llama3.1-8b"},
                sysPrompt, userMsg, "ai_cerebras", null
            );
            if (out != null) return out;
        }

        // 4. OpenRouter Free Multi-Key Pool (top smart :free models first!)
        List<String> orKeys = getOrderedKeys(ctx, "openrouterKey");
        if (!orKeys.isEmpty()) {
            JSONObject out = callOpenAiCompatPool(
                "https://openrouter.ai/api/v1/chat/completions",
                orKeys,
                new String[]{
                    "qwen/qwen3-235b-a22b:free",
                    "deepseek/deepseek-r1:free",
                    "meta-llama/llama-3.3-70b-instruct:free",
                    "google/gemma-3-27b-it:free",
                    "openrouter/free"
                },
                sysPrompt, userMsg, "ai_openrouter", "https://tarjoman-farsi.app"
            );
            if (out != null) return out;
        }

        return quickOnlineTranslate(text, direction);
    }

    private static JSONObject callGeminiTextPool(List<String> keys, String sysPrompt, String userMsg) {
        // Smartest Flash models FIRST, Lite only as fallback!
        String[] gemModels = new String[]{"gemini-3-flash-preview", "gemini-3.5-flash", "gemini-flash-latest", "gemini-flash-lite-latest"};
        for (String key : keys) {
            boolean keyFailedQuota = false;
            for (String m : gemModels) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + key;
                    JSONObject body = new JSONObject();
                    JSONObject sys = new JSONObject();
                    sys.put("parts", new JSONArray().put(new JSONObject().put("text", sysPrompt)));
                    body.put("systemInstruction", sys);

                    JSONObject c = new JSONObject();
                    c.put("parts", new JSONArray().put(new JSONObject().put("text", userMsg)));
                    body.put("contents", new JSONArray().put(c));

                    JSONObject gc = new JSONObject();
                    gc.put("temperature", 0.2);
                    gc.put("responseMimeType", "application/json");
                    gc.put("thinkingConfig", new JSONObject().put("thinkingLevel", "low"));
                    body.put("generationConfig", gc);

                    String resp = httpPostJson(url, body.toString(), null, 15000);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_gemini");
                    return out;
                } catch (Exception e) {
                    maybeCooldownKey(key, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) {
                        keyFailedQuota = true;
                        break;
                    }
                }
            }
            if (keyFailedQuota) continue;
        }
        return null;
    }

    private static JSONObject callGroqChatPool(List<String> keys, String sysPrompt, String userMsg) {
        String[] groqModels = new String[]{"openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"};
        for (String key : keys) {
            for (String m : groqModels) {
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", m);
                    body.put("temperature", 0.15);
                    body.put("response_format", new JSONObject().put("type", "json_object"));
                    if (m.contains("gpt-oss-120b")) {
                        body.put("reasoning_effort", "medium");
                    } else if (m.contains("gpt-oss")) {
                        body.put("reasoning_effort", "low");
                    }
                    JSONArray msgs = new JSONArray();
                    msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                    msgs.put(new JSONObject().put("role", "user").put("content", userMsg));
                    body.put("messages", msgs);

                    String resp = httpPostJson("https://api.groq.com/openai/v1/chat/completions", body.toString(), "Bearer " + key, 16000);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_groq");
                    return out;
                } catch (Exception e) {
                    maybeCooldownKey(key, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 401") || msg.contains("HTTP 403")) {
                        break; // Immediately rotate to next Groq key!
                    }
                }
            }
        }
        return null;
    }

    private static JSONObject callOpenAiCompatPool(
            String endpoint, List<String> keys, String[] models,
            String sysPrompt, String userMsg, String modeTag, String referer) {
        for (String key : keys) {
            for (String m : models) {
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", m);
                    body.put("temperature", 0.2);
                    JSONArray msgs = new JSONArray();
                    msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                    msgs.put(new JSONObject().put("role", "user").put("content", userMsg));
                    body.put("messages", msgs);

                    String resp = httpPostJsonExtra(endpoint, body.toString(), "Bearer " + key, referer, 18000);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                    JSONObject out = parseJsonFromText(raw);
                    if (out.has("translation") && !out.optString("translation", "").trim().isEmpty()) {
                        out.put("mode", modeTag);
                        return out;
                    }
                } catch (Exception e) {
                    maybeCooldownKey(key, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 401") || msg.contains("HTTP 403")) {
                        break;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Translate an image (photo, menu, WhatsApp/Instagram screenshot) using:
     *  1. Gemini Multi-Key Vision (gemini-3.5-flash-lite / gemini-flash-lite-latest / gemini-3-flash-preview)
     *  2. OpenRouter Free Vision (Gemma 4 31B / Gemma 4 26B / Nemotron 3.5 VL)
     *  3. Free OCR.space fallback -> translates extracted text with Groq 120B / Cerebras / Gemini / Quick!
     */
    public static JSONObject translateImage(Context ctx, byte[] imageBytes, String direction, String arabicStyle) throws Exception {
        byte[] compactJpeg = compressJpeg(imageBytes, 1280, 82);
        String b64 = Base64.encodeToString(compactJpeg, Base64.NO_WRAP);
        String lastErr = null;

        String prompt;
        if ("ar_to_fa".equals(direction)) {
            prompt =
                "اقرأ كل النصوص العربية الواضحة في هذه الصورة وترجمها إلى الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای) مع تعليم المستخدم أهم الكلمات.\n" +
                LEARNING_LANG_LOCK +
                "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط:\n" +
                "{\"extracted_text\":\"النص المستخرج من الصورة\",\"translation\":\"الترجمة بالفارسية العامية\"," +
                "\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة\"," + LEARNING_SCHEMA_HINT + "}";
        } else {
            String styleHint = "iraqi".equals(arabicStyle) ? "اللهجة العراقية البغدادية الواضحة والطبيعية" : "العربية الفصحى السلسة";
            prompt =
                "اقرأ كل النصوص الفارسية (أو الإنكليزية/الپينگليش إن وجدت) في هذه الصورة — سواء كانت قائمة طعام، لافتة، محادثة، أو سكرين شوت — " +
                "وافهم المعنى المقصود وترجمه بطلاقة وسلاسة (بدون حرفية!) إلى " + styleHint + "، مع تفكيك أهم 3-4 كلمات فارسية لتعليم المستخدم.\n" +
                LEARNING_LANG_LOCK +
                "أرجع JSON صالح فقط بالمفاتيح التالية بالضبط:\n" +
                "{\"extracted_text\":\"النص الأصلي المستخرج من الصورة\",\"translation\":\"الترجمة العربية الكاملة المتماسكة\"," +
                "\"detected_register\":\"نوع النص في الصورة\"," + LEARNING_SCHEMA_HINT + "}";
        }

        // 1. Gemini Multi-Key Vision (verified working fast models!)
        List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
        if (!gemKeys.isEmpty()) {
            String[] models = new String[]{"gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3-flash-preview", "gemini-3.5-flash"};
            for (String key : gemKeys) {
                for (String m : models) {
                    try {
                        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + key;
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
                        body.put("generationConfig", gc);

                        String resp = httpPostJson(url, body.toString(), null, 20000);
                        JSONObject r = new JSONObject(resp);
                        String raw = r.getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                        JSONObject out = parseJsonFromText(raw);
                        if (out.has("translation") && !out.optString("translation", "").trim().isEmpty()) {
                            out.put("mode", "ai_gemini");
                            return out;
                        }
                    } catch (Exception e) {
                        lastErr = e.getMessage();
                        maybeCooldownKey(key, e);
                        String msg = e.getMessage() != null ? e.getMessage() : "";
                        if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) break;
                    }
                }
            }
        }

        // 2. OpenRouter Live Free Vision (Gemma 4 31B / Gemma 4 26B / Nemotron 3.5 VL)
        List<String> orKeys = getOrderedKeys(ctx, "openrouterKey");
        if (!orKeys.isEmpty()) {
            String[] orVis = new String[]{
                "google/gemma-4-31b-it:free",
                "google/gemma-4-26b-a4b-it:free",
                "nvidia/nemotron-3.5-super-vl:free",
                "openrouter/free"
            };
            for (String key : orKeys) {
                for (String m : orVis) {
                    try {
                        JSONArray content = new JSONArray();
                        content.put(new JSONObject().put("type", "text").put("text", prompt));
                        content.put(new JSONObject().put("type", "image_url")
                            .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + b64)));
                        JSONObject body = new JSONObject();
                        body.put("model", m);
                        body.put("temperature", 0.2);
                        body.put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));
                        String resp = httpPostJsonExtra("https://openrouter.ai/api/v1/chat/completions", body.toString(), "Bearer " + key, "https://tarjoman-farsi.app", 22000);
                        JSONObject r = new JSONObject(resp);
                        String raw = r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                        JSONObject out = parseJsonFromText(raw);
                        if (out.has("translation") && !out.optString("translation", "").trim().isEmpty()) {
                            out.put("mode", "ai_openrouter");
                            return out;
                        }
                    } catch (Exception e) {
                        lastErr = e.getMessage();
                        maybeCooldownKey(key, e);
                        String msg = e.getMessage() != null ? e.getMessage() : "";
                        if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) break;
                    }
                }
            }
        }

        // 3. Universal Fallback (works even with ONLY Groq/Cerebras or ZERO Vision keys!):
        //    Free OCR.space text extraction -> translateText via Groq 120B / Cerebras 70B / Quick!
        try {
            String ocrText = ocrSpaceExtract(compactJpeg);
            if (ocrText != null && !ocrText.trim().isEmpty()) {
                JSONObject tr = translateText(ctx, ocrText.trim(), direction, "polite_colloquial", arabicStyle);
                tr.put("extracted_text", ocrText.trim());
                return tr;
            }
        } catch (Exception e) {
            if (lastErr == null) lastErr = e.getMessage();
        }

        if (lastErr != null && !lastErr.trim().isEmpty()) {
            throw new RuntimeException("تعذّرت قراءة الصورة — تأكد من وضوح النص أو أضف مفتاح Gemini/OpenRouter (" + (lastErr.length() > 80 ? lastErr.substring(0, 80) : lastErr) + ")");
        }
        throw new RuntimeException("لم يُعثر على نص واضح في الصورة — جرّب صورة أوضح أو أضف مفتاح Gemini المجاني من الإعدادات");
    }

    /** Free public OCR fallback (Engine 1 supports Arabic/Persian script!). */
    private static String ocrSpaceExtract(byte[] jpegBytes) throws Exception {
        byte[] small = compressJpeg(jpegBytes, 1024, 75);
        String b64 = "data:image/jpeg;base64," + Base64.encodeToString(small, Base64.NO_WRAP);
        String[] langs = new String[]{"ara", "eng"};
        for (String lg : langs) {
            try {
                String form = "apikey=helloworld&language=" + lg + "&OCREngine=1&isOverlayRequired=false&base64Image=" + URLEncoder.encode(b64, "UTF-8");
                HttpURLConnection conn = (HttpURLConnection) new URL("https://api.ocr.space/parse/image").openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(18000);
                OutputStream os = conn.getOutputStream();
                os.write(form.getBytes(StandardCharsets.UTF_8));
                os.close();
                String resp = readStream(conn);
                JSONObject j = new JSONObject(resp);
                JSONArray pr = j.optJSONArray("ParsedResults");
                if (pr != null && pr.length() > 0) {
                    String txt = pr.getJSONObject(0).optString("ParsedText", "").trim();
                    if (!txt.isEmpty()) return txt;
                }
            } catch (Exception ignored) {}
        }
        return "";
    }

    /**
     * Translate a full document file:
     *  - PDF: sent natively to Gemini Multimodal PDF!
     *  - Text / SRT / MD / DOCX (pre-extracted text): smart chunked full translation preserving paragraphs!
     */
    public static JSONObject translatePdfBytes(Context ctx, byte[] pdfBytes, String direction, String persianTone, String arabicStyle) throws Exception {
        List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
        if (gemKeys.isEmpty()) {
            throw new RuntimeException("لترجمة ملفات PDF مباشرة، أضف مفتاح Gemini المجاني من الإعدادات ⚙️ (أو ارفع ملف TXT/DOCX يعمل على كل المفاتيح!)");
        }
        if (pdfBytes.length > 6 * 1024 * 1024) {
            throw new RuntimeException("حجم ملف PDF كبير جداً (الحد الأقصى 6 ميغابايت)");
        }
        String b64 = Base64.encodeToString(pdfBytes, Base64.NO_WRAP);
        String targetDesc = "ar_to_fa".equals(direction)
            ? "الفارسية العامية الإيرانية اليومية السلسة"
            : ("iraqi".equals(arabicStyle) ? "العربية الواضحة السلسة (بأسلوب عراقي/مفهوم)" : "العربية الفصحى السلسة");
        String prompt =
            "اقرأ محتوى ملف الـ PDF هذا كاملاً بدقة، وترجم كل النصوص فيه إلى " + targetDesc + " بشكل مترابط ومرتّب ومنظّم بالفقرات (بدون ترجمة حرفية!).\n" +
            LEARNING_LANG_LOCK +
            "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
            "{\"extracted_text\":\"ملخص أو بداية النص الأصلي في الملف\",\"translation\":\"الترجمة الكاملة المرتّبة للملف\"," +
            "\"note\":\"ملخص سريع بالعربية لمحتوى الملف وأهم 3 مصطلحات وردت فيه\"}";

        String[] models = new String[]{"gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3-flash-preview"};
        String lastErr = null;
        for (String key : gemKeys) {
            for (String m : models) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + key;
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", prompt));
                    parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "application/pdf").put("data", b64)));
                    JSONObject body = new JSONObject();
                    body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
                    body.put("generationConfig", new JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"));
                    String resp = httpPostJson(url, body.toString(), null, 35000);
                    JSONObject r = new JSONObject(resp);
                    String raw = r.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    JSONObject out = parseJsonFromText(raw);
                    out.put("mode", "ai_gemini");
                    return out;
                } catch (Exception e) {
                    lastErr = e.getMessage();
                    maybeCooldownKey(key, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) break;
                }
            }
        }
        throw new RuntimeException("تعذّرت ترجمة ملف PDF: " + (lastErr != null ? lastErr : "حاول مجدداً"));
    }

    /** Translates long plain-text / DOCX / SRT files cleanly in smart chunks (up to ~18,000 chars). */
    public static JSONObject translateLongDocument(Context ctx, String fullText, String filename, String direction, String persianTone, String arabicStyle) throws Exception {
        String clean = fullText != null ? fullText.trim() : "";
        if (clean.isEmpty()) throw new RuntimeException("الملف فارغ أو لا يحتوي على نص قابل للقراءة");
        if (clean.length() > 18000) clean = clean.substring(0, 18000) + "\n...";

        if (clean.length() <= 2600) {
            JSONObject res = translateText(ctx, clean, direction, persianTone, arabicStyle);
            res.put("extracted_text", "📄 " + (filename != null ? filename : "ملف") + " (" + clean.length() + " حرف)");
            return res;
        }

        // Split cleanly on line/paragraph boundaries into ~2400-char chunks
        List<String> chunks = new ArrayList<String>();
        int pos = 0;
        while (pos < clean.length()) {
            int end = Math.min(clean.length(), pos + 2400);
            if (end < clean.length()) {
                int nl = clean.lastIndexOf('\n', end);
                if (nl > pos + 800) end = nl + 1;
            }
            chunks.add(clean.substring(pos, end).trim());
            pos = end;
        }

        StringBuilder merged = new StringBuilder();
        String mode = "ai_groq";
        JSONObject firstMeta = null;
        for (int i = 0; i < chunks.size(); i++) {
            JSONObject part = translateText(ctx, chunks.get(i), direction, persianTone, arabicStyle);
            if (firstMeta == null) firstMeta = part;
            if (merged.length() > 0) merged.append("\n\n");
            merged.append(part.optString("translation", "").trim());
            mode = part.optString("mode", mode);
        }

        JSONObject out = firstMeta != null ? firstMeta : new JSONObject();
        out.put("translation", merged.toString());
        out.put("extracted_text", "📄 " + (filename != null ? filename : "ملف") + " (" + chunks.size() + " أجزاء · " + clean.length() + " حرف)");
        out.put("mode", mode);
        return out;
    }

    /**
     * Listen to an audio file (compressed AAC .m4a from FloatingService OR shared Telegram .ogg / WhatsApp .m4a / .mp3)
     * and transcribe + translate it accurately with multi-key rotation and natural meaning-first Arabic!
     */
    public static JSONObject translateAudioFile(Context ctx, File audioFile, String direction, String arabicStyle) throws Exception {
        return translateAudioFile(ctx, audioFile, null, direction, arabicStyle);
    }

    public static JSONObject translateAudioFile(Context ctx, File audioFile, String mimeHint, String direction, String arabicStyle) throws Exception {
        return translateAudioFile(ctx, audioFile, mimeHint, direction, "polite_colloquial", arabicStyle);
    }

    public static JSONObject translateAudioFile(Context ctx, File audioFile, String mimeHint, String direction, String persianTone, String arabicStyle) throws Exception {
        byte[] audioBytes = readFileBytes(audioFile);
        if (audioBytes.length < 800) {
            throw new RuntimeException("التسجيل قصير جداً أو لم يُسمع صوت واضح");
        }

        String mimeType = detectAudioMime(audioFile.getName(), mimeHint, audioBytes);
        String styleHint = "iraqi".equals(arabicStyle)
            ? "لهجة عراقية بغدادية واضحة، متماسكة، وطبيعية جداً (مفهومة وسلسة)"
            : "عربية فصحى عصرية سلسة وواضحة جداً";
        String toneHint = "casual".equals(persianTone)
            ? "عامية إيرانية ودودة (مع الأصدقاء والشباب)"
            : "عامية إيرانية مهذبة (بصيغة شما، للسوق والغرباء)";
        String lastErr = null;
        String lang = "ar_to_fa".equals(direction) ? "ar" : "fa";

        // 1. PREMIUM ACOUSTIC PATH: Deepgram Nova-3 (studio-grade Arabic & Persian!) OR Groq Whisper Large v3!
        String heard = null;
        String sttSource = null;

        List<String> dgKeys = getOrderedKeys(ctx, "deepgramKey");
        if (!dgKeys.isEmpty()) {
            try {
                String dgText = deepgramPoolTranscribe(audioBytes, mimeType, lang, dgKeys);
                if (dgText != null && !dgText.trim().isEmpty() && !isHallucinatedMusic(dgText)) {
                    heard = dgText.trim();
                    sttSource = "ai_deepgram_audio";
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
        }

        List<String> groqKeys = getOrderedKeys(ctx, "groqKey");
        if (heard == null && !groqKeys.isEmpty()) {
            try {
                String wText = groqWhisperPoolTranscribe(audioBytes, audioFile.getName(), mimeType, lang, groqKeys);
                if (wText != null && !wText.trim().isEmpty() && !isHallucinatedMusic(wText)) {
                    heard = wText.trim();
                    sttSource = "ai_groq_audio";
                } else {
                    lastErr = "لم يُسمع كلام واضح في التسجيل — ارفع صوت الجهاز أو أعد المحاولة بوضوح";
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
        }

        if (heard != null) {
            String sys = "ar_to_fa".equals(direction)
                ? (SPEECH_REPAIR_BLOCK + SYSTEM_AR_TO_FA +
                   "\nأضف إلى الـ JSON أيضاً: \"corrected_source\":\"النص العربي (كما هو حرفياً إن كان مفهوماً، أو بعد تصحيح كلمة مشوّهة واحدة فقط)\",\"was_corrected\":true/false,\"correction_note\":\"توضيح قصير جداً إن تم تصحيح كلمة مشوّهة وإلا فارغ\".")
                : (SPEECH_REPAIR_BLOCK + SPOKEN_FA_TO_AR_RULES +
                   LEARNING_LANG_LOCK +
                   "الأسلوب المطلوب: " + styleHint + ".\n" +
                   "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                   "{\"corrected_source\":\"النص الفارسي (كما هو إن كان مفهوماً)\",\"was_corrected\":true/false,\"correction_note\":\"توضيح قصير بالعربية إن تم تصحيح كلمة مشوّهة فقط وإلا فارغ\"," +
                   "\"translation\":\"الترجمة العربية الطبيعية المتماسكة والمفهومة\",\"detected_register\":\"عامية إيرانية محكية\"," +
                   LEARNING_SCHEMA_HINT + "}");
            String uMsg = "ar_to_fa".equals(direction)
                ? ("درجة الأسلوب المطلوب: " + toneHint + "\nالنص العربي المسموع من التسجيل (لا تغيّر المعنى ولا تلمس الكلمات الصحيحة!):\n" + heard)
                : ("الكلام الفارسي المسموع من التسجيل (لا تغيّر المعنى، افهم المقصود وترجمه بسلاسة بدون حرفية، وفكّك أهم الكلمات بالعربية):\n" + heard);

            JSONObject tr = !groqKeys.isEmpty() ? callGroqChatPool(groqKeys, sys, uMsg) : null;
            if (tr == null) {
                List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
                if (!gemKeys.isEmpty()) tr = callGeminiTextPool(gemKeys, sys, uMsg);
            }
            if (tr == null) {
                List<String> cerebrasKeys = getOrderedKeys(ctx, "cerebrasKey");
                if (!cerebrasKeys.isEmpty()) {
                    tr = callOpenAiCompatPool("https://api.cerebras.ai/v1/chat/completions", cerebrasKeys,
                        new String[]{"llama-3.3-70b", "qwen-3-32b"}, sys, uMsg, "ai_cerebras", null);
                }
            }
            if (tr == null) {
                List<String> orKeys = getOrderedKeys(ctx, "openrouterKey");
                if (!orKeys.isEmpty()) {
                    tr = callOpenAiCompatPool("https://openrouter.ai/api/v1/chat/completions", orKeys,
                        new String[]{"qwen/qwen3-235b-a22b:free", "meta-llama/llama-3.3-70b-instruct:free", "openrouter/free"},
                        sys, uMsg, "ai_openrouter", "https://tarjoman-farsi.app");
                }
            }
            if (tr != null && !tr.optString("translation", "").trim().isEmpty()) {
                String cleanSrc = tr.optString("corrected_source", "").trim();
                tr.put("extracted_text", !cleanSrc.isEmpty() ? cleanSrc : heard);
                tr.put("raw_heard", heard);
                tr.put("mode", sttSource);
                return tr;
            }
        }

        // 2. FAST GEMINI MULTI-KEY MULTIMODAL AUDIO (hears entire sentence holistically!)
        List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
        if (!gemKeys.isEmpty()) {
            String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);
            String prompt;
            if ("ar_to_fa".equals(direction)) {
                prompt =
                    "استمع لكامل التسجيل الصوتي العربي (بلهجة عراقية أو فصحى) بشكل شمولي، وافهم السياق كاملاً لتصحيح أي كلمة غير واضحة صوتياً، ثم ترجمه إلى الفارسية العامية الإيرانية اليومية (" + toneHint + ").\n" +
                    "لا تصف الكلام بأنه موسيقى ولا تؤلّف كلاماً غير موجود. فقط إذا كان الملف صامتاً تماماً ضع no_speech=true.\n" +
                    LEARNING_LANG_LOCK +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"no_speech\":false,\"extracted_text\":\"الجملة العربية الكاملة المسموعة والمصحّحة سياقياً\",\"corrected_source\":\"الجملة العربية الكاملة المسموعة والمصحّحة سياقياً\",\"was_corrected\":false," +
                    "\"translation\":\"الترجمة بالفارسية العامية\",\"pronunciation_ar\":\"النطق بحروف عربية مشكّلة\",\"pronunciation_lat\":\"النطق بحروف لاتينية\",\"formal_alt\":\"المقابل الرسمي\"," +
                    LEARNING_SCHEMA_HINT + "}";
            } else {
                prompt =
                    SPOKEN_FA_TO_AR_RULES +
                    "5. استمع لكامل التسجيل بشكل شمولي وافهم السياق لتصحيح أي كلمة غير واضحة صوتياً قبل الترجمة. ممنوع تماماً وصف الكلام البشري بأنه «موسيقى» أو تأليف كلام غير موجود. فقط إذا كان التسجيل صامتاً تماماً ضع no_speech=true.\n" +
                    LEARNING_LANG_LOCK +
                    "الأسلوب المطلوب للترجمة: " + styleHint + ".\n" +
                    "أرجع JSON صالح فقط بالمفاتيح التالية:\n" +
                    "{\"no_speech\":false,\"extracted_text\":\"الكلام الفارسي المسموع والمصحّح سياقياً\",\"corrected_source\":\"الكلام الفارسي المسموع والمصحّح سياقياً\",\"was_corrected\":false," +
                    "\"translation\":\"الترجمة العربية الطبيعية المتماسكة والمفهومة بالكامل\"," +
                    "\"detected_register\":\"نوع الصوت (عامية إيرانية / رسمي)\",\"alt_translation\":\"الترجمة بالأسلوب البديل\"," + LEARNING_SCHEMA_HINT + "}";
            }

            String[] models = new String[]{"gemini-flash-lite-latest", "gemini-3.5-flash-lite", "gemini-3-flash-preview"};
            for (String key : gemKeys) {
                for (String m : models) {
                    try {
                        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + key;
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
                        maybeCooldownKey(key, e);
                        String msg = e.getMessage() != null ? e.getMessage() : "";
                        if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) {
                            break; // Immediately switch to next Gemini key!
                        }
                    }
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

    /**
     * Pure Acoustic Live Streaming Transcription (Telegram/Deepgram style — ZERO mid-sentence LLM distortion!).
     * Uses Deepgram Nova-3 first (if configured), then Groq Whisper Large v3, then Gemini Audio!
     * Returns JSON: {"raw":"...", "corrected":"...", "changed":false, "fix_hint":""}
     */
    public static JSONObject streamTranscribeLive(Context ctx, File audioFile, String mimeHint, String lang, boolean runContextFix) throws Exception {
        byte[] audioBytes = readFileBytes(audioFile);
        if (audioBytes.length < 600) return null;
        String mimeType = detectAudioMime(audioFile.getName(), mimeHint, audioBytes);

        // 1. Deepgram Nova-3 (true studio-grade acoustic + built-in language model, zero distortion!)
        List<String> dgKeys = getOrderedKeys(ctx, "deepgramKey");
        if (!dgKeys.isEmpty()) {
            try {
                String raw = deepgramPoolTranscribe(audioBytes, mimeType, lang, dgKeys);
                if (raw != null && !raw.trim().isEmpty() && !isHallucinatedMusic(raw)) {
                    JSONObject out = new JSONObject();
                    out.put("raw", raw.trim());
                    out.put("corrected", raw.trim());
                    out.put("changed", false);
                    out.put("fix_hint", "");
                    return out;
                }
            } catch (Exception ignored) {}
        }

        // 2. Groq Whisper Large v3 (full flagship model for faithful live speech without LLM hallucination!)
        List<String> groqKeys = getOrderedKeys(ctx, "groqKey");
        if (!groqKeys.isEmpty()) {
            String raw = groqWhisperLivePure(audioBytes, audioFile.getName(), mimeType, lang, groqKeys);
            if (raw == null || raw.trim().isEmpty() || isHallucinatedMusic(raw)) return null;
            raw = raw.trim();
            JSONObject out = new JSONObject();
            out.put("raw", raw);
            out.put("corrected", raw);
            out.put("changed", false);
            out.put("fix_hint", "");
            return out;
        }

        // 3. Gemini multimodal acoustic-only live fallback (strict faithful transcription, no rewriting!)
        List<String> gemKeys = getOrderedKeys(ctx, "geminiKey");
        if (!gemKeys.isEmpty()) {
            String b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP);
            String langDesc = "fa".equals(lang) ? "الفارسية الإيرانية" : "العربية";
            String prompt =
                "فرّغ الكلام المنطوق بـ" + langDesc + " حرفياً وبأمانة تامة بدون أي تغيير في المعنى أو إعادة صياغة. إذا لم يوجد كلام واضح أرجع نصاً فارغاً.\n" +
                "أرجع JSON صالح فقط: {\"raw\":\"النص المنطوق بدقة\",\"corrected\":\"نفس النص المنطوق بدقة\",\"changed\":false,\"fix_hint\":\"\"}";
            String[] models = new String[]{"gemini-flash-lite-latest", "gemini-3-flash-preview"};
            for (String key : gemKeys) {
                for (String m : models) {
                    try {
                        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent?key=" + key;
                        JSONArray parts = new JSONArray();
                        parts.put(new JSONObject().put("text", prompt));
                        parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", mimeType).put("data", b64)));
                        JSONObject body = new JSONObject();
                        body.put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));
                        JSONObject gc = new JSONObject();
                        gc.put("temperature", 0.0);
                        gc.put("responseMimeType", "application/json");
                        gc.put("thinkingConfig", new JSONObject().put("thinkingLevel", "minimal"));
                        body.put("generationConfig", gc);

                        String resp = httpPostJson(url, body.toString(), null, 12000);
                        JSONObject r = new JSONObject(resp);
                        String rawJson = r.getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                        JSONObject parsed = parseJsonFromText(rawJson);
                        String txt = parsed.optString("corrected", parsed.optString("raw", "")).trim();
                        if (txt.isEmpty() || isHallucinatedMusic(txt)) return null;
                        parsed.put("raw", txt);
                        parsed.put("corrected", txt);
                        parsed.put("changed", false);
                        return parsed;
                    } catch (Exception e) {
                        maybeCooldownKey(key, e);
                        String msg = e.getMessage() != null ? e.getMessage() : "";
                        if (msg.contains("HTTP 429") || msg.contains("HTTP 403") || msg.contains("HTTP 401")) break;
                    }
                }
            }
        }
        return null;
    }

    /** Deepgram Nova-3 -> Nova-2 Multi-Key Pool Transcriber (Production Arabic + Persian!). */
    private static String deepgramPoolTranscribe(byte[] audioBytes, String mimeType, String lang, List<String> dgKeys) throws Exception {
        String[] dgModels = new String[]{"nova-3", "nova-2"};
        Exception lastErr = null;
        for (String key : dgKeys) {
            for (String m : dgModels) {
                try {
                    String urlStr = "https://api.deepgram.com/v1/listen?model=" + m
                        + "&smart_format=true&punctuate=true&language=" + URLEncoder.encode(lang, "UTF-8");
                    HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Authorization", "Token " + key);
                    conn.setRequestProperty("Content-Type", mimeType != null ? mimeType : "audio/mp4");
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(16000);
                    OutputStream os = conn.getOutputStream();
                    os.write(audioBytes);
                    os.close();
                    String resp = readStream(conn);
                    JSONObject j = new JSONObject(resp);
                    String transcript = j.getJSONObject("results")
                        .getJSONArray("channels").getJSONObject(0)
                        .getJSONArray("alternatives").getJSONObject(0)
                        .optString("transcript", "").trim();
                    if (!transcript.isEmpty()) return transcript;
                    return "";
                } catch (Exception e) {
                    lastErr = e;
                    maybeCooldownKey(key, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 401") || msg.contains("HTTP 403")) break;
                }
            }
        }
        if (lastErr != null) throw lastErr;
        return "";
    }

    /** Pure Whisper Large v3 (flagship accuracy) -> Turbo fallback for live streaming preview. */
    private static String groqWhisperLivePure(byte[] audioBytes, String filename, String mimeType, String lang, List<String> groqKeys) {
        String[] models = new String[]{"whisper-large-v3", "whisper-large-v3-turbo"};
        String hintPrompt = "fa".equals(lang)
            ? "سلام، چطوری؟ قربونت برم، می‌خوام برم میدون آزادی."
            : "سلام خويه، شلونك؟ شكد سعر هذا؟ أريد أروح لساحة آزادي.";
        for (String groqKey : groqKeys) {
            for (String model : models) {
                try {
                    String boundary = "----TarjomanLiveStream991";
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
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(12000);
                    OutputStream os = conn.getOutputStream();
                    os.write(bos.toByteArray());
                    os.close();
                    String resp = readStream(conn);
                    JSONObject j = new JSONObject(resp);
                    JSONArray segs = j.optJSONArray("segments");
                    if (segs != null && segs.length() > 0) {
                        boolean allNoSpeech = true;
                        for (int i = 0; i < segs.length(); i++) {
                            if (segs.getJSONObject(i).optDouble("no_speech_prob", 0.0) < 0.85) { allNoSpeech = false; break; }
                        }
                        if (allNoSpeech) return "";
                    }
                    return j.optString("text", "").trim();
                } catch (Exception e) {
                    maybeCooldownKey(groqKey, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 401") || msg.contains("HTTP 403")) break;
                }
            }
        }
        return "";
    }

    private static boolean isHallucinatedMusic(String s) {
        if (s == null) return true;
        String t = s.trim().toLowerCase()
            .replace("[", "").replace("]", "")
            .replace("(", "").replace(")", "")
            .replace("♪", "").replace("🎵", "").replace("🎶", "").trim();
        if (t.isEmpty()) return true;
        return t.equals("موسیقی") || t.equals("موسيقى") || t.equals("موسيقى.") || t.equals("موسیقی.")
            || t.equals("music") || t.equals("music.") || t.equals("instrumental")
            || t.equals("صوت موسيقى") || t.equals("موسيقى خلفية") || t.equals("موسيقى فقط")
            || t.equals("لا يوجد كلام") || t.equals("زیرنویس") || t.equals("ممنون از تماشای شما")
            || t.equals("thank you for watching") || t.equals("thanks for watching")
            || t.equals("pym jbz");
    }

    private static String groqWhisperPoolTranscribe(byte[] audioBytes, String filename, String mimeType, String lang, List<String> groqKeys) throws Exception {
        // whisper-large-v3 first for maximum Iraqi Arabic & Tehrani Persian phonetic accuracy (~0.44s!), turbo fallback!
        String[] whisperModels = new String[]{"whisper-large-v3", "whisper-large-v3-turbo"};
        String hintPrompt = "fa".equals(lang)
            ? "سلام، چطوری؟ قربونت برم، می‌خوام برم میدون آزادی. مکالمه فارسی محاوره‌ای ایرانی."
            : "سلام خويه، شلونك؟ شكد سعر هذا؟ أريد أروح لساحة آزادي. محادثة عراقية وعربية طبيعية.";
        Exception lastErr = null;

        for (String groqKey : groqKeys) {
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
                    maybeCooldownKey(groqKey, e);
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("HTTP 429") || msg.contains("HTTP 401") || msg.contains("HTTP 403")) {
                        break; // Switch immediately to next Groq key!
                    }
                }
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
            out.put("note", "وضع الترجمة السريعة المجانية — أضف مفاتيح Gemini أو Groq أو Cerebras أو OpenRouter المجانية من الإعدادات لتفعيل ركن تعلّم الفارسية المفصّل!");
        } else {
            out.put("translation", rawTrans);
            out.put("detected_register", "ترجمة فورية");
            out.put("persian_clean", text);
            out.put("alt_translation", "");
            out.put("note", "أضف مفاتيح الذكاء الاصطناعي المجانية بالإعدادات لتفعيل اللهجة العراقية وركن تعلّم الفارسية المفصّل.");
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
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(18000);
        return readStream(conn);
    }

    public static String httpPostJson(String urlStr, String jsonBody, String authHeader) throws Exception {
        return httpPostJsonExtra(urlStr, jsonBody, authHeader, null, 20000);
    }

    public static String httpPostJson(String urlStr, String jsonBody, String authHeader, int readTimeoutMs) throws Exception {
        return httpPostJsonExtra(urlStr, jsonBody, authHeader, null, readTimeoutMs);
    }

    public static String httpPostJsonExtra(String urlStr, String jsonBody, String authHeader, String referer, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (authHeader != null) conn.setRequestProperty("Authorization", authHeader);
        if (referer != null) {
            conn.setRequestProperty("HTTP-Referer", referer);
            conn.setRequestProperty("X-Title", "Tarjoman Farsi");
        }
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
