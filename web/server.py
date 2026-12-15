#!/usr/bin/env python3
"""
تطبيق «ترجمان فارسی» — Arabic <-> Colloquial Persian Translator Server (aiohttp).

Endpoints:
  GET  /                  -> Mobile-first PWA UI
  GET  /api/health        -> Status & configured AI providers
  POST /api/translate     -> Smart Arabic -> Colloquial Persian / Any Persian -> Arabic
  POST /api/tts           -> Natural spoken Persian (fa-IR) & Arabic (ar-IQ) audio
  POST /api/stt           -> Voice-to-text (Arabic & Persian) via Groq Whisper Large V3 Turbo
"""
import asyncio
import json
import os
import re
import tempfile
import aiohttp
from aiohttp import web
import edge_tts

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
STATIC_DIR = os.path.join(BASE_DIR, "static")
SHARED_DIR = os.path.abspath(os.path.join(BASE_DIR, "..", "shared"))

SYSTEM_AR_TO_FA = """أنت مترجم خبير ثنائي اللغة (عربي وفارسي إيراني محلي) متخصص في الترجمة من العربية (بكل لهجاتها، بما فيها العراقية والفصحى والخليجية والشامية والمصرية) إلى **الفارسية العامية الإيرانية اليومية (فارسی محاوره‌ای تهرانی)** كما يتحدث بها الناس فعلاً في الشارع والسوق والتاكسي والحياة اليومية.

قواعد صارمة:
1. ترجم المعنى الطبيعي وليس الترجمة الحرفية الجامدة.
2. استخدم صيغ الفارسية المحكية الحقيقية دائماً (مثل: می‌خوام بدل می‌خواهم، می‌رم بدل می‌روم، چطوری/حالت چطوره بدل حال شما چطور است، این چنده بدل قیمت این چقدر است، نمیشه بدل نمی‌شود، مرسی/دستت درد نکنه بدل متشکرم، بریم بدل برویم، چخبر بدل چه خبر است).
3. راعِ درجة الاحترام حسب السياق (إذا كان الكلام مع شخص غريب أو أكبر سناً، استخدم العامية المهذبة مثل «ببخشید، این چنده؟» و«شما»).
4. أرجع النتيجة بصيغة JSON صالحة فقط بدون أي نص خارج الـ JSON، بالمفاتيح التالية بالضبط:
{
  "translation": "الترجمة بالفارسية العامية الإيرانية بالخط الفارسي",
  "pronunciation_ar": "طريقة نطق الجملة الفارسية بحروف عربية مشكّلة بوضوح (استخدم پ، چ، ژ، گ عند الحاجة)",
  "pronunciation_lat": "نطق الجملة بحروف لاتينية بسيطة وسهلة القراءة",
  "formal_alt": "المقابل بالفارسية الرسمية/المهذبة جداً (أو العامي إذا طُلب الرسمي)",
  "colloquial_pairs": [{"formal": "الكلمة الرسمية", "colloquial": "نفس الكلمة بالعامية"}],
  "note": "ملاحظة عربية قصيرة ومفيدة عن الاستخدام الشارعي بدون قواعد نحو معقّدة (جملة واحدة قصيرة)"
}"""

SYSTEM_FA_TO_AR = """أنت مترجم خبير ثنائي اللغة (فارسي وعربي) تفهم **كل أنواع الفارسية**: العامية الإيرانية المحكية (محاوره‌ای)، الأمثال والاصطلاحات الشعبية (مثل: دمت گرم، چاکرتم، بی‌خیال، ولش کن، فدات شم)، الفارسية الرسمية والأدبية والإخبارية، وحتى الـ Pinglish (الفارسية المكتوبة بحروف إنجليزية مثل salam chetori).

مهمتك ترجمة النص الفارسي بدقة وسلاسة إلى العربية حسب الأسلوب المطلوب من المستخدم:
- إذا كان الأسلوب المطلوب "msa": ترجم إلى **عربية فصحى سلسة وطبيعية وحديثة** (مفهومة لكل العرب وبعيدة عن الركاكة).
- إذا كان الأسلوب المطلوب "iraqi": ترجم إلى **لهجة عراقية بغدادية طبيعية ومحبّبة** توصل نفس الإحساس والمزاج.

أرجع النتيجة بصيغة JSON صالحة فقط بدون أي نص خارج الـ JSON، بالمفاتيح التالية بالضبط:
{
  "translation": "الترجمة العربية الدقيقة حسب الأسلوب المطلوب",
  "detected_register": "نوع النص الفارسي المدخل (مثلاً: فارسية عامية / فارسية رسمية / پینگلیش)",
  "persian_clean": "النص الفارسي مكتوباً بشكل سليم بالخط الفارسي (مهم جداً خاصة إذا كان المدخل Pinglish)",
  "alt_translation": "الترجمة بالأسلوب البديل (فصحى إذا اختار عراقية، أو عراقية/مقابل عامي إذا اختار فصحى)",
  "note": "شرح قصير وممتع لأي مصطلح أو مثل فارسي في الجملة (جملة واحدة قصيرة)"
}"""


def extract_json_object(raw: str) -> dict:
    raw = raw.strip()
    # Strip markdown code fences if present
    raw = re.sub(r"^```(?:json)?\s*", "", raw, flags=re.IGNORECASE)
    raw = re.sub(r"\s*```$", "", raw)
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        m = re.search(r"\{.*\}", raw, flags=re.DOTALL)
        if m:
            return json.loads(m.group(0))
        raise


async def translate_via_groq(session: aiohttp.ClientSession, system_prompt: str, user_msg: str, api_key: str) -> dict:
    url = "https://api.groq.com/openai/v1/chat/completions"
    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
        "User-Agent": "Mozilla/5.0",
    }
    for model in ("openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b"):
        payload = {
            "model": model,
            "temperature": 0.2,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_msg},
            ],
        }
        try:
            async with session.post(url, json=payload, headers=headers, timeout=aiohttp.ClientTimeout(total=25)) as resp:
                if resp.status != 200:
                    continue
                data = await resp.json()
                content = data["choices"][0]["message"]["content"]
                parsed = extract_json_object(content)
                parsed["_provider"] = f"groq/{model}"
                return parsed
        except Exception:
            continue
    raise RuntimeError("Groq translation models unavailable")


async def translate_via_gemini(session: aiohttp.ClientSession, system_prompt: str, user_msg: str, api_key: str) -> dict:
    for model in ("gemini-3-flash-preview", "gemini-3.5-flash-lite"):
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
        payload = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [{"parts": [{"text": user_msg}]}],
            "generationConfig": {
                "temperature": 0.25,
                "responseMimeType": "application/json",
            },
        }
        try:
            async with session.post(url, json=payload, timeout=aiohttp.ClientTimeout(total=25)) as resp:
                if resp.status != 200:
                    continue
                data = await resp.json()
                text = data["candidates"][0]["content"]["parts"][0]["text"]
                parsed = extract_json_object(text)
                parsed["_provider"] = f"gemini/{model}"
                return parsed
        except Exception:
            continue
    raise RuntimeError("Gemini translation models unavailable")


async def handle_health(request: web.Request):
    return web.json_response({
        "ok": True,
        "providers": {
            "groq": bool(os.environ.get("GROQ_API_KEY")),
            "gemini": bool(os.environ.get("GEMINI_API_KEY")),
            "tts": True,
            "stt": bool(os.environ.get("GROQ_API_KEY")),
        },
    })


async def handle_translate(request: web.Request):
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    text = (body.get("text") or "").strip()
    direction = body.get("direction", "ar_to_fa")
    arabic_style = body.get("arabic_style", "msa")  # "msa" or "iraqi"
    persian_tone = body.get("persian_tone", "casual")  # "casual" or "polite_colloquial"
    custom_groq = (body.get("groq_key") or "").strip()
    custom_gemini = (body.get("gemini_key") or "").strip()

    if not text:
        return web.json_response({"error": "الرجاء إدخال نص للترجمة"}, status=400)
    if len(text) > 3000:
        return web.json_response({"error": "النص طويل جداً (الحد الأقصى 3000 حرف)"}, status=400)

    if direction == "ar_to_fa":
        sys_prompt = SYSTEM_AR_TO_FA
        if persian_tone == "formal":
            tone_hint = "فارسية رسمية وكتابية فصيحة (فارسی رسمی و کتابی، وضع المقابل العامي في formal_alt)"
        elif persian_tone == "casual":
            tone_hint = "عامية إيرانية ودودة (مع أصدقاء/شباب)"
        else:
            tone_hint = "عامية إيرانية مهذبة (بصيغة شما، للسوق والغرباء)"
        user_msg = f"درجة الأسلوب المطلوب: {tone_hint}\nالنص العربي للترجمة:\n{text}"
    else:
        sys_prompt = SYSTEM_FA_TO_AR
        style_hint = "iraqi (لهجة عراقية بغدادية طبيعية)" if arabic_style == "iraqi" else "msa (عربية فصحى سلسة وطبيعية)"
        user_msg = f"الأسلوب العربي المطلوب: {style_hint}\nالنص الفارسي للترجمة:\n{text}"

    groq_key = custom_groq or os.environ.get("GROQ_API_KEY", "")
    gemini_key = custom_gemini or os.environ.get("GEMINI_API_KEY", "")

    async with aiohttp.ClientSession() as session:
        errors = []
        if groq_key:
            try:
                res = await translate_via_groq(session, sys_prompt, user_msg, groq_key)
                res["direction"] = direction
                return web.json_response(res)
            except Exception as e:
                errors.append(f"Groq: {e}")

        if gemini_key:
            try:
                res = await translate_via_gemini(session, sys_prompt, user_msg, gemini_key)
                res["direction"] = direction
                return web.json_response(res)
            except Exception as e:
                errors.append(f"Gemini: {e}")

    return web.json_response(
        {"error": "تعذّر الاتصال بمحرك الترجمة. تأكد من توفر مفتاح GROQ_API_KEY أو GEMINI_API_KEY.", "details": errors},
        status=503,
    )


async def handle_tts(request: web.Request):
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    text = (body.get("text") or "").strip()
    lang = body.get("lang", "fa")  # "fa" or "ar"
    gender = body.get("gender", "male")
    speed = float(body.get("rate", 1.0) or 1.0)
    if not text:
        return web.json_response({"error": "Empty text"}, status=400)

    if lang == "fa":
        voice = "fa-IR-FaridNeural" if gender == "male" else "fa-IR-DilaraNeural"
        base_pct = -2
    else:
        voice = "ar-IQ-BasselNeural" if gender == "male" else "ar-IQ-RanaNeural"
        base_pct = 2

    pct = int(round((max(0.5, min(1.4, speed)) - 1.0) * 100)) + base_pct
    rate = f"{pct:+d}%"

    try:
        comm = edge_tts.Communicate(text[:800], voice=voice, rate=rate)
        chunks = []
        async for ev in comm.stream():
            if ev["type"] == "audio":
                chunks.append(ev["data"])
        audio_bytes = b"".join(chunks)
        return web.Response(body=audio_bytes, content_type="audio/mpeg")
    except Exception as e:
        return web.json_response({"error": f"TTS failed: {e}"}, status=500)


async def handle_stt(request: web.Request):
    groq_key = request.headers.get("X-Groq-Key") or os.environ.get("GROQ_API_KEY", "")
    if not groq_key:
        return web.json_response({"error": "GROQ_API_KEY مطلوب للتحويل الصوتي"}, status=503)

    reader = await request.multipart()
    audio_data = None
    filename = "voice.webm"
    lang = "ar"

    async for field in reader:
        if field.name == "file":
            filename = field.filename or "voice.webm"
            audio_data = await field.read()
        elif field.name == "language":
            lang = (await field.text()).strip() or "ar"

    if not audio_data:
        return web.json_response({"error": "لم يتم استلام ملف صوتي"}, status=400)

    form = aiohttp.FormData()
    form.add_field("model", "whisper-large-v3-turbo")
    form.add_field("language", "fa" if lang == "fa" else "ar")
    form.add_field("response_format", "json")
    form.add_field("file", audio_data, filename=filename, content_type="audio/webm")

    async with aiohttp.ClientSession() as session:
        async with session.post(
            "https://api.groq.com/openai/v1/audio/transcriptions",
            data=form,
            headers={"Authorization": f"Bearer {groq_key}", "User-Agent": "Mozilla/5.0"},
            timeout=aiohttp.ClientTimeout(total=30),
        ) as resp:
            if resp.status != 200:
                err_txt = await resp.text()
                return web.json_response({"error": f"STT error: {err_txt[:200]}"}, status=resp.status)
            data = await resp.json()
            return web.json_response({"text": data.get("text", "").strip()})


async def handle_index(request: web.Request):
    return web.FileResponse(os.path.join(STATIC_DIR, "index.html"))


async def handle_sw(request: web.Request):
    resp = web.FileResponse(os.path.join(STATIC_DIR, "sw.js"))
    resp.headers["Service-Worker-Allowed"] = "/"
    resp.headers["Cache-Control"] = "no-cache"
    return resp


def create_app() -> web.Application:
    app = web.Application(client_max_size=15 * 1024 * 1024)
    app.router.add_get("/", handle_index)
    app.router.add_get("/sw.js", handle_sw)
    app.router.add_get("/api/health", handle_health)
    app.router.add_post("/api/translate", handle_translate)
    app.router.add_post("/api/tts", handle_tts)
    app.router.add_post("/api/stt", handle_stt)
    app.router.add_static("/static", STATIC_DIR, show_index=False)
    if os.path.isdir(SHARED_DIR):
        app.router.add_static("/shared", SHARED_DIR, show_index=False)
    return app


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8090"))
    host = os.environ.get("HOST", "0.0.0.0")
    print(f"Farsi Translator running at http://{host}:{port}")
    web.run_app(create_app(), host=host, port=port)
