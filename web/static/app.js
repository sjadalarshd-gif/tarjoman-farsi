const PHRASEBOOK = {
  "التعارف والتحية": [
    { ar: "شلونك؟ شخبارك؟", fa: "سلام، چطوری؟ چه خبر؟", pron: "سَلام، چِطوري؟ چِه خَبَر؟" },
    { ar: "الحمد لله زين، شكراً", fa: "خوبم، مرسی! دستت درد نکنه", pron: "خوبَم، مِرسي! دَستِت دَرد نَکُنِه" },
    { ar: "عاشت إيدك / كفو", fa: "دمت گرم! ایول!", pron: "دَمِت گَرم! اِیوَل!" },
    { ar: "عفواً / لو سمحت", fa: "ببخشید، یه لحظه!", pron: "بِبَخشید، یِه لَحظِه!" },
    { ar: "فرصة سعيدة", fa: "خیلی خوشحال شدم از دیدنت", pron: "خِیلي خوشحال شُدَم أَز دیدَنِت" },
  ],
  "السوق والأسعار": [
    { ar: "شكد سعر هذا؟", fa: "ببخشید، این چنده؟", pron: "بِبَخشید، این چَندِه؟" },
    { ar: "غالي شوية، بيها مجال تخفض؟", fa: "یه کم گرونه، راه داره کمتر بدی؟", pron: "یِه کَم گِرونِه، راه دارِه کَمتَر بِدي؟" },
    { ar: "آخر سعر شكد؟", fa: "قیمت آخرش چنده؟", pron: "قِیمَتِ آخَرِش چَندِه؟" },
    { ar: "أريد واحد من هذا", fa: "یه دونه از این می‌خوام", pron: "یِه دونِه أَز این میـخوام" },
    { ar: "ممكن أدفع بالبطاقة؟", fa: "می‌شه کارت بکشم؟", pron: "میـشِه کارت بِکِشَم؟" },
  ],
  "التاكسي والاتجاهات": [
    { ar: "أريد أروح لهذا العنوان", fa: "می‌خوام برم این آدرس", pron: "میـخوام بِرَم این آدرِس" },
    { ar: "شكد تاخذ للمطار؟", fa: "تا فرودگاه چقدر می‌گیری؟", pron: "تا فُرودگاه چِقَدر میـگیري؟" },
    { ar: "وگّف هنا لو سمحت", fa: "بی‌زحمت همین‌جا نگه دار", pron: "بیـزَحمَت هَمینجا نِگَه دار" },
    { ar: "وين أقرب محطة مترو؟", fa: "نزدیک‌ترین ایستگاه مترو کجاست؟", pron: "نَزدیکـتَرین ایستگاهِ مِترو کُجاست؟" },
  ],
  "المطعم والأكل": [
    { ar: "الأكل كلش طيب!", fa: "غذا خیلی خوشمزه بود!", pron: "غَذا خِیلي خوشمَزِّه بود!" },
    { ar: "ممكن الحساب لو سمحت؟", fa: "ببخشید، حسابمون چقدر شد؟", pron: "بِبَخشید، حِسابِمون چِقَدر شُد؟" },
    { ar: "ما أريد حار / فلفل", fa: "تند نباشه لطفا", pron: "تُند نَباشِه لُطفاً" },
    { ar: "چاي واحد وماء بارد", fa: "یه چایی و آب خنک بیارین", pron: "یِه چایي و آبِ خُنَک بِیارین" },
  ],
  "الطوارئ والصحة": [
    { ar: "أحتاج دكتور بسرعة", fa: "سریع دکتر لازم دارم", pron: "سَریع دُکتُر لازِم دارَم" },
    { ar: "وين أقرب صيدلية؟", fa: "نزدیک‌ترین داروخونه کجاست؟", pron: "نَزدیکـتَرین داروخانِه کُجاست؟" },
    { ar: "تلفوني ضاع", fa: "گوشیم گم شده", pron: "گوشیم گُم شُدِه" },
    { ar: "ما أفهم فارسي زين، احچي على كيفك", fa: "فارسی خوب بلد نیستم، آروم‌تر بگو", pron: "فارسي خوب بَلَد نیستَم، آرومـتَر بِگو" },
  ],
};

const state = {
  direction: "ar_to_fa", // "ar_to_fa" | "fa_to_ar"
  persianTone: "polite_colloquial", // "casual" | "polite_colloquial"
  arabicStyle: "iraqi", // "msa" | "iraqi"
  activeCategory: Object.keys(PHRASEBOOK)[0],
  lastResult: null,
  history: JSON.parse(localStorage.getItem("ft_history") || "[]"),
  favorites: JSON.parse(localStorage.getItem("ft_favorites") || "[]"),
  settings: JSON.parse(localStorage.getItem("ft_settings") || '{"gender":"male","groqKey":"","geminiKey":""}'),
  recording: false,
  mediaRecorder: null,
  audioChunks: [],
  currentAudio: null,
};

const $ = (id) => document.getElementById(id);

function showToast(msg) {
  const t = $("toast");
  t.textContent = msg;
  t.classList.remove("hidden");
  clearTimeout(t._timer);
  t._timer = setTimeout(() => t.classList.add("hidden"), 2200);
}

function showError(msg) {
  const b = $("errorBox");
  if (!msg) {
    b.classList.add("hidden");
    return;
  }
  b.textContent = msg;
  b.classList.remove("hidden");
}

function renderToneBar() {
  const bar = $("toneBar");
  if (state.direction === "ar_to_fa") {
    bar.innerHTML = `
      <button class="tone-chip ${state.persianTone === "polite_colloquial" ? "active" : ""}" data-ptone="polite_colloquial">🤝 عامية مهذبة (السوق والناس)</button>
      <button class="tone-chip ${state.persianTone === "casual" ? "active" : ""}" data-ptone="casual">😄 عامية ودودة (أصدقاء وشباب)</button>
    `;
    bar.querySelectorAll("[data-ptone]").forEach((btn) => {
      btn.onclick = () => {
        state.persianTone = btn.dataset.ptone;
        renderToneBar();
      };
    });
  } else {
    bar.innerHTML = `
      <button class="tone-chip ${state.arabicStyle === "iraqi" ? "active" : ""}" data-astyle="iraqi">🇮🇶 لهجة عراقية طبيعية</button>
      <button class="tone-chip ${state.arabicStyle === "msa" ? "active" : ""}" data-astyle="msa">📖 عربية فصحى سلسة</button>
    `;
    bar.querySelectorAll("[data-astyle]").forEach((btn) => {
      btn.onclick = () => {
        state.arabicStyle = btn.dataset.astyle;
        renderToneBar();
      };
    });
  }
}

function updateDirectionUI() {
  if (state.direction === "ar_to_fa") {
    $("srcLangLabel").textContent = "العربية (فصحى / عراقية)";
    $("tgtLangLabel").textContent = "الفارسية العامية";
    $("inputHint").textContent = "اكتب بالعربية (فصحى أو عراقية) أو اضغط المايكروفون...";
    $("sourceText").placeholder = "مثال: شلونك خويه؟ شكد سعر هذا؟ أريد أروح للفندق...";
  } else {
    $("srcLangLabel").textContent = "الفارسية (عامية / رسمية / Pinglish)";
    $("tgtLangLabel").textContent = "العربية";
    $("inputHint").textContent = "اكتب بأي فارسية (عامية، رسمية، أو حتی salam chetori)...";
    $("sourceText").placeholder = "مثال: دمت گرم داداش! یا: سلام چطوری؟ قیمتش چنده؟";
  }
  renderToneBar();
}

async function doTranslate() {
  const text = $("sourceText").value.trim();
  if (!text) {
    showToast("اكتب جملة أولاً");
    return;
  }
  showError("");
  $("translateBtn").disabled = true;
  $("translateBtnText").textContent = "جاري الترجمة...";
  $("translateSpinner").classList.remove("hidden");

  try {
    const resp = await fetch("/api/translate", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        text,
        direction: state.direction,
        arabic_style: state.arabicStyle,
        persian_tone: state.persianTone,
        groq_key: state.settings.groqKey || "",
        gemini_key: state.settings.geminiKey || "",
      }),
    });
    const data = await resp.json();
    if (!resp.ok) throw new Error(data.error || "فشلت الترجمة");

    const entry = {
      id: Date.now().toString(),
      source: text,
      direction: state.direction,
      ...data,
    };
    state.lastResult = entry;
    renderResult(entry);
    saveToHistory(entry);
  } catch (err) {
    showError(err.message);
  } finally {
    $("translateBtn").disabled = false;
    $("translateBtnText").textContent = "ترجم الآن";
    $("translateSpinner").classList.add("hidden");
  }
}

function renderResult(res) {
  $("resultCard").classList.remove("hidden");
  $("mainTranslation").textContent = res.translation || "";

  if (res.direction === "ar_to_fa") {
    $("registerBadge").textContent = state.persianTone === "casual" ? "فارسی محاوره‌ای (ودود)" : "فارسی محاوره‌ای (مهذّب)";
    if (res.pronunciation_ar || res.pronunciation_lat) {
      $("pronBox").classList.remove("hidden");
      $("pronAr").textContent = res.pronunciation_ar || "";
      $("pronLat").textContent = res.pronunciation_lat || "";
    } else {
      $("pronBox").classList.add("hidden");
    }
    $("cleanFaBox").classList.add("hidden");

    if (res.formal_alt) {
      $("altBox").classList.remove("hidden");
      $("altLabel").textContent = "🎩 المقابل الرسمي (فارسی کتابی / رسمی)";
      $("altText").textContent = res.formal_alt;
      $("listenAltBtn").classList.remove("hidden");
    } else {
      $("altBox").classList.add("hidden");
    }
  } else {
    $("registerBadge").textContent = res.detected_register || "ترجمة إلى العربية";
    $("pronBox").classList.add("hidden");
    if (res.persian_clean && res.persian_clean.trim() !== res.source.trim()) {
      $("cleanFaBox").classList.remove("hidden");
      $("cleanFaText").textContent = res.persian_clean;
    } else {
      $("cleanFaBox").classList.add("hidden");
    }
    if (res.alt_translation) {
      $("altBox").classList.remove("hidden");
      $("altLabel").textContent = state.arabicStyle === "iraqi" ? "📖 بالفصحى السلسة" : "🇮🇶 باللهجة العراقية";
      $("altText").textContent = res.alt_translation;
      $("listenAltBtn").classList.remove("hidden");
    } else {
      $("altBox").classList.add("hidden");
    }
  }

  if (res.note && res.note.trim()) {
    $("noteBox").classList.remove("hidden");
    $("noteText").textContent = res.note;
  } else {
    $("noteBox").classList.add("hidden");
  }

  updateFavBtnState();
}

async function speakText(text, lang) {
  if (!text) return;
  if (state.currentAudio) {
    state.currentAudio.pause();
    state.currentAudio = null;
  }
  showToast("🔊 جاري تشغيل الصوت...");
  try {
    const resp = await fetch("/api/tts", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text, lang, gender: state.settings.gender || "male" }),
    });
    if (!resp.ok) throw new Error("TTS server error");
    const blob = await resp.blob();
    const url = URL.createObjectURL(blob);
    const audio = new Audio(url);
    state.currentAudio = audio;
    audio.onended = () => URL.revokeObjectURL(url);
    await audio.play();
  } catch {
    // Graceful browser Web Speech fallback
    if ("speechSynthesis" in window) {
      const u = new SpeechSynthesisUtterance(text);
      u.lang = lang === "fa" ? "fa-IR" : "ar-IQ";
      speechSynthesis.speak(u);
    } else {
      showToast("تعذّر تشغيل الصوت");
    }
  }
}

async function toggleMic() {
  if (state.recording && state.mediaRecorder) {
    state.mediaRecorder.stop();
    return;
  }
  if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
    showToast("المتصفح لا يدعم تسجيل المايكروفون هنا");
    return;
  }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.audioChunks = [];
    const mr = new MediaRecorder(stream);
    state.mediaRecorder = mr;
    state.recording = true;
    $("micBtn").classList.add("recording");
    $("micLabel").textContent = "إيقاف...";

    mr.ondataavailable = (e) => {
      if (e.data.size > 0) state.audioChunks.push(e.data);
    };
    mr.onstop = async () => {
      state.recording = false;
      $("micBtn").classList.remove("recording");
      $("micLabel").textContent = "تحدّث";
      stream.getTracks().forEach((tr) => tr.stop());

      const blob = new Blob(state.audioChunks, { type: "audio/webm" });
      if (blob.size < 500) return;

      showToast("🎙️ جاري تحويل صوتك لنص...");
      const fd = new FormData();
      fd.append("file", blob, "voice.webm");
      fd.append("language", state.direction === "ar_to_fa" ? "ar" : "fa");
      const headers = {};
      if (state.settings.groqKey) headers["X-Groq-Key"] = state.settings.groqKey;

      try {
        const resp = await fetch("/api/stt", { method: "POST", body: fd, headers });
        const data = await resp.json();
        if (!resp.ok) throw new Error(data.error || "فشل التعرف على الصوت");
        if (data.text) {
          $("sourceText").value = data.text;
          updateCharCount();
          doTranslate();
        }
      } catch (err) {
        showError(err.message);
      }
    };
    mr.start();
  } catch {
    showToast("اسمح بصلاحية المايكروفون أولاً");
  }
}

function saveToHistory(entry) {
  state.history = [entry, ...state.history.filter((h) => h.source !== entry.source)].slice(0, 40);
  localStorage.setItem("ft_history", JSON.stringify(state.history));
  renderSavedLists();
}

function isFavorite(entry) {
  return entry && state.favorites.some((f) => f.source === entry.source && f.translation === entry.translation);
}

function updateFavBtnState() {
  const btn = $("favBtn");
  if (isFavorite(state.lastResult)) {
    btn.classList.add("saved");
    btn.textContent = "★ محفوظ";
  } else {
    btn.classList.remove("saved");
    btn.textContent = "☆ حفظ";
  }
  $("favCount").textContent = state.favorites.length;
}

function toggleFavorite() {
  if (!state.lastResult) return;
  if (isFavorite(state.lastResult)) {
    state.favorites = state.favorites.filter(
      (f) => !(f.source === state.lastResult.source && f.translation === state.lastResult.translation)
    );
    showToast("تمت الإزالة من المفضلة");
  } else {
    state.favorites = [state.lastResult, ...state.favorites].slice(0, 60);
    showToast("⭐ تم الحفظ في المفضلة");
  }
  localStorage.setItem("ft_favorites", JSON.stringify(state.favorites));
  updateFavBtnState();
  renderSavedLists();
}

function renderPhrasebook() {
  const cats = Object.keys(PHRASEBOOK);
  $("catChips").innerHTML = cats
    .map((c) => `<button class="cat-chip ${c === state.activeCategory ? "active" : ""}" data-cat="${c}">${c}</button>`)
    .join("");
  $("catChips").querySelectorAll(".cat-chip").forEach((b) => {
    b.onclick = () => {
      state.activeCategory = b.dataset.cat;
      renderPhrasebook();
    };
  });

  const items = PHRASEBOOK[state.activeCategory] || [];
  $("phraseList").innerHTML = items
    .map(
      (p, i) => `
      <div class="phrase-item" data-pidx="${i}">
        <div>
          <div class="phrase-ar">${p.ar}</div>
          <div class="phrase-fa">${p.fa}</div>
          <div class="phrase-pron">🗣️ ${p.pron}</div>
        </div>
        <button class="tiny-sound-btn" data-speak-fa="${i}" title="استماع">🔊</button>
      </div>`
    )
    .join("");

  $("phraseList").querySelectorAll("[data-speak-fa]").forEach((btn) => {
    btn.onclick = (e) => {
      e.stopPropagation();
      speakText(items[Number(btn.dataset.speakFa)].fa, "fa");
    };
  });
  $("phraseList").querySelectorAll(".phrase-item").forEach((el) => {
    el.onclick = () => {
      const p = items[Number(el.dataset.pidx)];
      navigator.clipboard?.writeText(p.fa);
      showToast("تم نسخ العبارة الفارسية 📋");
    };
  });
}

function renderSavedLists() {
  $("favCount").textContent = state.favorites.length;
  const renderList = (arr, containerId, emptyMsg) => {
    const el = $(containerId);
    if (!arr.length) {
      el.innerHTML = `<div class="empty-state">${emptyMsg}</div>`;
      return;
    }
    el.innerHTML = arr
      .map(
        (item, idx) => `
        <div class="phrase-item" data-idx="${idx}">
          <div>
            <div class="phrase-ar">${item.source}</div>
            <div class="phrase-fa">${item.translation}</div>
            ${item.pronunciation_ar ? `<div class="phrase-pron">🗣️ ${item.pronunciation_ar}</div>` : ""}
          </div>
          <button class="tiny-sound-btn" data-play="${idx}">🔊</button>
        </div>`
      )
      .join("");
    el.querySelectorAll("[data-play]").forEach((btn) => {
      btn.onclick = (e) => {
        e.stopPropagation();
        const it = arr[Number(btn.dataset.play)];
        speakText(it.translation, it.direction === "ar_to_fa" ? "fa" : "ar");
      };
    });
    el.querySelectorAll(".phrase-item").forEach((card) => {
      card.onclick = () => {
        const it = arr[Number(card.dataset.idx)];
        state.direction = it.direction;
        updateDirectionUI();
        $("sourceText").value = it.source;
        updateCharCount();
        state.lastResult = it;
        renderResult(it);
        window.scrollTo({ top: 0, behavior: "smooth" });
      };
    });
  };
  renderList(state.favorites, "favoritesList", "لا توجد عبارات محفوظة بعد — اضغط ☆ حفظ على أي ترجمة.");
  renderList(state.history, "historyList", "السجل فارغ حالياً.");
}

function updateCharCount() {
  const len = $("sourceText").value.length;
  $("charCount").textContent = len;
  $("clearBtn").classList.toggle("hidden", len === 0);
}

// Init Events
function init() {
  if (localStorage.getItem("ft_theme") === "dark") {
    document.body.classList.add("dark");
    $("themeBtn").textContent = "☀️";
  }

  $("themeBtn").onclick = () => {
    const isDark = document.body.classList.toggle("dark");
    $("themeBtn").textContent = isDark ? "☀️" : "🌙";
    localStorage.setItem("ft_theme", isDark ? "dark" : "light");
  };

  $("swapBtn").onclick = () => {
    $("swapBtn").classList.toggle("flipped");
    state.direction = state.direction === "ar_to_fa" ? "fa_to_ar" : "ar_to_fa";
    if (state.lastResult && state.lastResult.translation) {
      $("sourceText").value = state.lastResult.translation;
      updateCharCount();
    }
    updateDirectionUI();
  };

  $("sourceText").addEventListener("input", updateCharCount);
  $("sourceText").addEventListener("keydown", (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key === "Enter") doTranslate();
  });

  $("clearBtn").onclick = () => {
    $("sourceText").value = "";
    updateCharCount();
    $("resultCard").classList.add("hidden");
    showError("");
    $("sourceText").focus();
  };

  $("pasteBtn").onclick = async () => {
    try {
      const txt = await navigator.clipboard.readText();
      $("sourceText").value = txt;
      updateCharCount();
    } catch {
      showToast("الصق النص يدوياً داخل الصندوق");
    }
  };

  $("translateBtn").onclick = doTranslate;
  $("micBtn").onclick = toggleMic;

  $("listenBtn").onclick = () => {
    if (!state.lastResult) return;
    speakText(state.lastResult.translation, state.lastResult.direction === "ar_to_fa" ? "fa" : "ar");
  };
  $("listenAltBtn").onclick = () => {
    if (!state.lastResult) return;
    const alt = state.lastResult.formal_alt || state.lastResult.alt_translation;
    speakText(alt, state.lastResult.direction === "ar_to_fa" ? "fa" : "ar");
  };
  $("copyBtn").onclick = () => {
    if (!state.lastResult) return;
    navigator.clipboard?.writeText(state.lastResult.translation);
    showToast("تم النسخ 📋");
  };
  $("favBtn").onclick = toggleFavorite;

  // Tabs
  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
      btn.classList.add("active");
      $(`panel-${btn.dataset.tab}`).classList.add("active");
    };
  });

  $("clearHistoryBtn").onclick = () => {
    state.history = [];
    localStorage.setItem("ft_history", "[]");
    renderSavedLists();
    showToast("تم مسح السجل");
  };

  // Settings modal
  const openSettings = () => {
    $("voiceGenderSelect").value = state.settings.gender || "male";
    $("groqKeyInput").value = state.settings.groqKey || "";
    $("geminiKeyInput").value = state.settings.geminiKey || "";
    $("settingsModal").classList.remove("hidden");
  };
  const closeSettings = () => $("settingsModal").classList.add("hidden");
  $("settingsBtn").onclick = openSettings;
  $("closeSettingsBtn").onclick = closeSettings;
  $("modalBackdrop").onclick = closeSettings;
  $("saveSettingsBtn").onclick = () => {
    state.settings = {
      gender: $("voiceGenderSelect").value,
      groqKey: $("groqKeyInput").value.trim(),
      geminiKey: $("geminiKeyInput").value.trim(),
    };
    localStorage.setItem("ft_settings", JSON.stringify(state.settings));
    closeSettings();
    showToast("تم حفظ الإعدادات ✓");
  };

  updateDirectionUI();
  renderPhrasebook();
  renderSavedLists();
}

init();
