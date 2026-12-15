(function () {
  "use strict";
  const Core = window.TarjomanCore;
  const DATA = window.TARJOMAN_OFFLINE || { categories: [], phrases: [], slang: [], patterns: [], dialogues: [] };
  const $ = (id) => document.getElementById(id);
  const esc = Core.escapeHtml;

  const cache = Core.createTranslationCache("ft_tr_cache_v1", 200);
  const srs = Core.createSrsEngine("ft_srs_v1");

  const state = {
    screen: "translate",
    direction: "ar_to_fa",
    persianTone: localStorage.getItem("ft_ptone") || "polite_colloquial",
    arabicStyle: localStorage.getItem("ft_astyle") || "iraqi",
    activeCategory: (DATA.categories[0] && DATA.categories[0].id) || "greetings",
    learnTab: "patterns",
    savedTab: "favorites",
    offlineMode: "phrases",
    patIdx: 0,
    slotIdx: 0,
    dlgIdx: 0,
    curDrill: null,
    drillAnswered: false,
    lastResult: null,
    showPayload: null,
    history: JSON.parse(localStorage.getItem("ft_history") || "[]"),
    favorites: JSON.parse(localStorage.getItem("ft_favorites") || "[]"),
    settings: JSON.parse(localStorage.getItem("ft_settings") || '{"gender":"male","groqKey":"","geminiKey":""}'),
    recording: false,
    mediaRecorder: null,
    audioChunks: [],
    currentAudio: null
  };

  function showToast(msg) {
    const t = $("toast");
    t.textContent = msg;
    t.classList.remove("hidden");
    clearTimeout(t._timer);
    t._timer = setTimeout(() => t.classList.add("hidden"), 2200);
  }

  function showError(msg) {
    const b = $("errorBox");
    if (!msg) { b.classList.add("hidden"); return; }
    b.textContent = msg;
    b.classList.remove("hidden");
  }

  function updateDirectionUI() {
    if (state.direction === "ar_to_fa") {
      $("srcLangBtn").textContent = "العربية";
      $("tgtLangBtn").textContent = state.persianTone === "formal" ? "فارسي · رسمي ▾" : "فارسي · عامي ▾";
      $("inputHint").textContent = state.persianTone === "formal" ? "عربي ← فارسي رسمي وكتابي" : "عربي ← فارسي عامي طهراني";
    } else {
      $("srcLangBtn").textContent = "الفارسية";
      $("tgtLangBtn").textContent = state.arabicStyle === "msa" ? "عربي · فصحى ▾" : "عربي · عراقي ▾";
      $("inputHint").textContent = state.arabicStyle === "msa" ? "فارسي ← عربية فصحى سلسة" : "فارسي ← لهجة عراقية طبيعية";
    }
  }

  function renderSmartEmpty() {
    const idiom = Core.getDailyIdiom(DATA.slang);
    if (!idiom) return;
    $("dailyIdiomCard").innerHTML = `
      <div style="display:flex;justify-content:space-between;margin-bottom:6px;font-size:0.78rem;font-weight:800;color:var(--accent);">
        <span>تعبير شارعي اليوم · أوفلاين</span>
        <span>عامية طهرانية</span>
      </div>
      <div class="phrase-fa" style="font-size:1.3rem;">${esc(idiom.fa)}</div>
      <div class="phrase-pron">${esc(idiom.pr)}</div>
      <div class="phrase-ar" style="margin:4px 0 10px;">${esc(idiom.iraqi)} — ${esc(idiom.ar)}</div>
      <div style="display:flex;gap:8px;">
        <button class="mini-pill" id="dailySpk" type="button">استماع</button>
        <button class="mini-pill" id="dailySlow" type="button">بطيء 0.75x</button>
      </div>`;
    $("dailySpk").onclick = () => speakText(idiom.fa, "fa", 1.0);
    $("dailySlow").onclick = () => speakText(idiom.fa, "fa", 0.75);
  }

  async function doTranslate() {
    const text = $("sourceText").value.trim();
    if (!text) { showToast("اكتب جملة أولاً"); return; }
    showError("");

    const cached = cache.get(text, state.direction, state.persianTone, state.arabicStyle);
    if (cached) {
      state.lastResult = cached;
      renderResult(cached);
      return;
    }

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
          gemini_key: state.settings.geminiKey || ""
        })
      });
      const data = await resp.json();
      if (!resp.ok) throw new Error(data.error || "فشلت الترجمة");

      const entry = Object.assign({ id: Date.now().toString(), source: text, direction: state.direction }, data);
      entry.colloquial_pairs = Core.buildColloquialDiff(
        state.direction === "ar_to_fa" ? entry.translation : (entry.persian_clean || text),
        state.direction === "ar_to_fa" ? entry.formal_alt : "",
        entry.colloquial_pairs
      );
      cache.set(text, state.direction, state.persianTone, state.arabicStyle, entry);
      state.lastResult = entry;
      renderResult(entry);
      saveToHistory(entry);
    } catch (err) {
      const q = Core.normalizeSearch(text);
      const hit = DATA.phrases.find((p) => Core.normalizeSearch(p.ar) === q || Core.normalizeSearch(p.fa) === q);
      if (hit) {
        const off = state.direction === "ar_to_fa"
          ? { source: text, direction: state.direction, translation: hit.fa, pronunciation_ar: hit.pr, formal_alt: hit.formal, _cached: true }
          : { source: text, direction: state.direction, translation: hit.ar, persian_clean: hit.fa, _cached: true };
        state.lastResult = off;
        renderResult(off);
        showToast("عُرضت من القاموس الأوفلاين");
      } else {
        showError(err.message);
      }
    } finally {
      $("translateBtn").disabled = false;
      $("translateBtnText").textContent = "ترجم الآن";
      $("translateSpinner").classList.add("hidden");
    }
  }

  function renderResult(res) {
    $("resultCard").classList.remove("hidden");
    $("smartEmpty").classList.add("hidden");
    $("mainTranslation").textContent = res.translation || "";
    $("cacheBadge").textContent = res._cached ? "فوري · أوفلاين" : (res._provider || "");

    if (res.direction === "ar_to_fa") {
      $("registerBadge").textContent = state.persianTone === "formal" ? "فارسي رسمي" : "فارسي عامي طهراني";
      const hasPron = !!(res.pronunciation_ar || res.pronunciation_lat);
      $("pronBox").classList.toggle("hidden", !hasPron);
      $("pronAr").textContent = res.pronunciation_ar || "";
      $("pronLat").textContent = res.pronunciation_lat || "";
      $("cleanFaBox").classList.add("hidden");
      $("altBox").classList.toggle("hidden", !res.formal_alt);
      $("altLabel").textContent = state.persianTone === "formal" ? "المقابل العامي" : "المقابل الرسمي";
      $("altText").textContent = res.formal_alt || "";
    } else {
      $("registerBadge").textContent = res.detected_register || "ترجمة إلى العربية";
      $("pronBox").classList.add("hidden");
      const showClean = !!(res.persian_clean && res.persian_clean.trim() !== (res.source || "").trim());
      $("cleanFaBox").classList.toggle("hidden", !showClean);
      $("cleanFaText").textContent = res.persian_clean || "";
      $("altBox").classList.toggle("hidden", !res.alt_translation);
      $("altLabel").textContent = state.arabicStyle === "iraqi" ? "بالفصحى السلسة" : "باللهجة العراقية";
      $("altText").textContent = res.alt_translation || "";
    }

    const pairs = Core.buildColloquialDiff(
      res.direction === "ar_to_fa" ? res.translation : (res.persian_clean || res.source),
      res.direction === "ar_to_fa" ? res.formal_alt : "",
      res.colloquial_pairs
    );
    $("diffBox").classList.toggle("hidden", !pairs.length);
    if (pairs.length) {
      $("diffChips").innerHTML = pairs.map((p) =>
        `<span class="diff-chip"><span class="diff-frm">${esc(p.formal)}</span><span>←</span><span class="diff-col">${esc(p.colloquial)}</span></span>`
      ).join("");
    }

    if (res.note && res.note.trim()) {
      $("noteBox").classList.remove("hidden");
      $("noteText").textContent = res.note;
    } else {
      $("noteBox").classList.add("hidden");
    }
    updateFavBtnState();
  }

  async function speakText(text, lang, rate) {
    if (!text) return;
    const speed = typeof rate === "number" ? rate : 1.0;
    if (state.currentAudio) { state.currentAudio.pause(); state.currentAudio = null; }
    try {
      const resp = await fetch("/api/tts", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ text, lang, gender: state.settings.gender || "male", rate: speed })
      });
      if (!resp.ok) throw new Error("TTS server error");
      const blob = await resp.blob();
      const url = URL.createObjectURL(blob);
      const audio = new Audio(url);
      state.currentAudio = audio;
      audio.onended = () => URL.revokeObjectURL(url);
      await audio.play();
    } catch {
      if ("speechSynthesis" in window) {
        const u = new SpeechSynthesisUtterance(text);
        u.lang = lang === "fa" ? "fa-IR" : "ar-IQ";
        u.rate = speed;
        speechSynthesis.cancel();
        speechSynthesis.speak(u);
      } else {
        showToast("تعذّر تشغيل الصوت أوفلاين");
      }
    }
  }

  function openShow(main, pron, lang) {
    state.showPayload = { main, pron, lang };
    $("showBody").classList.remove("rotated");
    $("showMain").textContent = main || "";
    $("showPron").textContent = pron || "";
    $("showOverlay").classList.remove("hidden");
  }

  async function toggleMic() {
    if (state.recording && state.mediaRecorder) { state.mediaRecorder.stop(); return; }
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) { showToast("المتصفح لا يدعم تسجيل المايكروفون"); return; }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      state.audioChunks = [];
      const mr = new MediaRecorder(stream);
      state.mediaRecorder = mr;
      state.recording = true;
      $("micBtn").classList.add("recording");
      $("micLabel").textContent = "إيقاف...";
      mr.ondataavailable = (e) => { if (e.data.size > 0) state.audioChunks.push(e.data); };
      mr.onstop = async () => {
        state.recording = false;
        $("micBtn").classList.remove("recording");
        $("micLabel").textContent = "تحدّث";
        stream.getTracks().forEach((tr) => tr.stop());
        const blob = new Blob(state.audioChunks, { type: "audio/webm" });
        if (blob.size < 500) return;
        const fd = new FormData();
        fd.append("file", blob, "voice.webm");
        fd.append("language", state.direction === "ar_to_fa" ? "ar" : "fa");
        const headers = {};
        if (state.settings.groqKey) headers["X-Groq-Key"] = state.settings.groqKey;
        try {
          const resp = await fetch("/api/stt", { method: "POST", body: fd, headers });
          const data = await resp.json();
          if (!resp.ok) throw new Error(data.error || "فشل التعرف على الصوت");
          if (data.text) { $("sourceText").value = data.text; updateCharCount(); doTranslate(); }
        } catch (err) { showError(err.message); }
      };
      mr.start();
    } catch { showToast("اسمح بصلاحية المايكروفون أولاً"); }
  }

  function saveToHistory(entry) {
    state.history = [entry, ...state.history.filter((h) => h.source !== entry.source)].slice(0, 50);
    localStorage.setItem("ft_history", JSON.stringify(state.history));
    renderSavedLists();
  }

  function isFavorite(entry) {
    return entry && state.favorites.some((f) => f.source === entry.source && f.translation === entry.translation);
  }
  function updateFavBtnState() {
    const btn = $("favBtn");
    const saved = isFavorite(state.lastResult);
    btn.classList.toggle("saved", !!saved);
    btn.textContent = saved ? "محفوظ ★" : "حفظ ☆";
    $("favCount").textContent = state.favorites.length;
  }
  function toggleFavorite() {
    if (!state.lastResult) return;
    if (isFavorite(state.lastResult)) {
      state.favorites = state.favorites.filter((f) => !(f.source === state.lastResult.source && f.translation === state.lastResult.translation));
      showToast("تمت الإزالة من المفضلة");
    } else {
      state.favorites = [state.lastResult, ...state.favorites].slice(0, 80);
      showToast("تم الحفظ في المفضلة ✓");
    }
    localStorage.setItem("ft_favorites", JSON.stringify(state.favorites));
    updateFavBtnState();
    renderSavedLists();
  }

  /* ======== COLLOQUIAL LEARNING SCHOOL (100% XSS-SAFE & OFFLINE) ======== */
  function updateLearnStats() {
    const st = srs.getStats();
    $("statStreak").textContent = "الاستمرار: " + st.streak + " يوم";
    $("statReviewed").textContent = "تدريب: " + st.totalReviewed;
    $("statMastered").textContent = "أتقنت: " + st.mastered;
  }

  function renderLearn() {
    updateLearnStats();
    document.querySelectorAll("[data-ltab]").forEach((b) => b.classList.toggle("active", b.dataset.ltab === state.learnTab));
    const body = $("learnBody");

    if (state.learnTab === "patterns") {
      const pats = DATA.patterns || [];
      const pat = pats[state.patIdx] || pats[0];
      if (!pat) { body.innerHTML = '<div class="empty-state">لا توجد قوالب</div>'; return; }
      if (state.slotIdx >= pat.slots.length) state.slotIdx = 0;
      const slot = pat.slots[state.slotIdx];
      const fullFa = pat.templateFa.replace("[SLOT]", slot.fa);
      const tplHtml = esc(pat.templateFa).replace("[SLOT]", `<span class="pat-slot">${esc(slot.fa)}</span>`);
      body.innerHTML = `
        <div class="cat-chips">${pats.map((p, i) => `<button class="cat-chip ${i === state.patIdx ? "active" : ""}" data-pi="${i}" type="button">${esc(p.title)}</button>`).join("")}</div>
        <div class="focus-card">
          <div class="result-top"><span class="badge-pill">${esc(pat.formalNote)}</span></div>
          <div class="pat-template">${tplHtml}</div>
          <div class="pat-meaning">${esc(slot.ar)}</div>
          <div class="pat-pron">${esc(slot.pr)}</div>
          <div class="result-actions" style="margin-bottom:12px;">
            <button class="act-btn primary" id="pSpk" type="button">استماع</button>
            <button class="act-btn" id="pSlow" type="button">0.75x</button>
            <button class="act-btn" id="pShow" type="button">عرض كبير</button>
          </div>
          <div class="slot-chips">${pat.slots.map((sl, i) => `<button class="slot-chip ${i === state.slotIdx ? "active" : ""}" data-si="${i}" type="button">${esc(sl.fa)}</button>`).join("")}</div>
        </div>`;
      body.querySelectorAll("[data-pi]").forEach((b) => { b.onclick = () => { state.patIdx = Number(b.dataset.pi); state.slotIdx = 0; renderLearn(); }; });
      body.querySelectorAll("[data-si]").forEach((b) => { b.onclick = () => { state.slotIdx = Number(b.dataset.si); renderLearn(); speakText(pat.templateFa.replace("[SLOT]", pat.slots[state.slotIdx].fa), "fa", 1.0); }; });
      $("pSpk").onclick = () => speakText(fullFa, "fa", 1.0);
      $("pSlow").onclick = () => speakText(fullFa, "fa", 0.75);
      $("pShow").onclick = () => openShow(fullFa, slot.pr, "fa");
      return;
    }

    if (state.learnTab === "drill") {
      const pool = [];
      state.history.forEach((h) => { if (h.direction === "ar_to_fa" && h.translation) pool.push({ id: "h_" + h.translation, fa: h.translation, ar: h.source, pr: h.pronunciation_ar || "", src: "ترجماتك" }); });
      DATA.slang.forEach((s) => pool.push({ id: s.id, fa: s.fa, ar: s.iraqi, pr: s.pr, src: "تعابير الشارع" }));
      DATA.phrases.slice(0, 30).forEach((p) => pool.push({ id: p.id, fa: p.fa, ar: p.ar, pr: p.pr, src: "عبارات يومية" }));
      if (!state.curDrill) { state.curDrill = srs.buildQuickDrill(pool); state.drillAnswered = false; }
      const d = state.curDrill;
      if (!d) { body.innerHTML = '<div class="empty-state">لا توجد بيانات كافية</div>'; return; }
      body.innerHTML = `
        <div class="focus-card">
          <div class="result-top"><span class="badge-pill">${esc(d.card.src)}</span><span class="muted-tag">أوفلاين 100%</span></div>
          <div class="pat-template">${esc(d.card.fa)}</div>
          <div class="pat-pron">${esc(d.card.pr || "")}</div>
          <div style="display:flex;justify-content:center;gap:8px;margin-bottom:10px;">
            <button class="mini-pill" id="dSpk" type="button">استماع</button>
            <button class="mini-pill" id="dSlow" type="button">0.75x</button>
          </div>
          <div class="quiz-opts">${d.options.map((o, i) => `<button class="quiz-opt" data-qi="${i}" type="button">${esc(o.label)}</button>`).join("")}</div>
          <div id="srsBar" class="srs-bar ${state.drillAnswered ? "" : "hidden"}">
            <button class="srs-btn again" data-r="again" type="button">أعد لاحقاً</button>
            <button class="srs-btn" data-r="hard" type="button">صعبة</button>
            <button class="srs-btn easy" data-r="easy" type="button">أعرفها ✓</button>
          </div>
        </div>`;
      $("dSpk").onclick = () => speakText(d.card.fa, "fa", 1.0);
      $("dSlow").onclick = () => speakText(d.card.fa, "fa", 0.75);
      body.querySelectorAll("[data-qi]").forEach((btn) => {
        btn.onclick = () => {
          if (state.drillAnswered) return;
          state.drillAnswered = true;
          const opt = d.options[Number(btn.dataset.qi)];
          body.querySelectorAll("[data-qi]").forEach((b, idx) => {
            if (d.options[idx].isCorrect) b.classList.add("ok");
            else if (b === btn && !opt.isCorrect) b.classList.add("bad");
          });
          $("srsBar").classList.remove("hidden");
        };
      });
      body.querySelectorAll("[data-r]").forEach((b) => {
        b.onclick = () => { srs.review(d.card.id || d.card.fa, b.dataset.r); state.curDrill = null; state.drillAnswered = false; renderLearn(); };
      });
      return;
    }

    if (state.learnTab === "slang") {
      body.innerHTML = `<input id="slangQ" class="search-inp" type="search" placeholder="ابحث في تعابير الشارع..." /><div id="slangBox"></div>`;
      const draw = () => {
        const q = Core.normalizeSearch($("slangQ").value);
        const items = q ? DATA.slang.filter((s) => Core.normalizeSearch(s.fa + " " + s.iraqi + " " + s.ar).includes(q)) : DATA.slang;
        $("slangBox").innerHTML = items.map((s, i) => `
          <div class="phrase-item">
            <div>
              <div class="phrase-fa">${esc(s.fa)}</div>
              <div class="phrase-pron">${esc(s.pr)}</div>
              <div class="phrase-ar">${esc(s.iraqi)} · ${esc(s.ar)}</div>
              <div class="phrase-meta">الحرفي: ${esc(s.literal)}</div>
            </div>
            <div style="display:flex;gap:4px;">
              <button class="rnd-btn" data-sp="${i}" type="button">1x</button>
              <button class="rnd-btn" data-sl="${i}" type="button">0.75</button>
            </div>
          </div>`).join("") || '<div class="empty-state">لا توجد نتائج</div>';
        $("slangBox").querySelectorAll("[data-sp]").forEach((b) => { b.onclick = () => speakText(items[Number(b.dataset.sp)].fa, "fa", 1.0); });
        $("slangBox").querySelectorAll("[data-sl]").forEach((b) => { b.onclick = () => speakText(items[Number(b.dataset.sl)].fa, "fa", 0.75); });
      };
      $("slangQ").oninput = draw;
      draw();
      return;
    }

    // Offline phrases + Micro-Dialogues
    body.innerHTML = `
      <div style="display:flex;gap:8px;margin-bottom:10px;">
        <button class="mini-pill" id="mPhr" type="button">عبارات (${DATA.phrases.length})</button>
        <button class="mini-pill" id="mDlg" type="button">حوارات (${DATA.dialogues.length})</button>
      </div>
      <div id="offBox"></div>`;
    $("mPhr").onclick = () => { state.offlineMode = "phrases"; renderLearn(); };
    $("mDlg").onclick = () => { state.offlineMode = "dialogues"; renderLearn(); };

    if (state.offlineMode === "dialogues") {
      const cur = DATA.dialogues[state.dlgIdx] || DATA.dialogues[0];
      $("offBox").innerHTML = `
        <div class="cat-chips">${DATA.dialogues.map((d, i) => `<button class="cat-chip ${i === state.dlgIdx ? "active" : ""}" data-di="${i}" type="button">${esc(d.title)}</button>`).join("")}</div>
        ${cur.turns.map((t, i) => `
          <div class="phrase-item">
            <div>
              <div class="phrase-meta">${t.who === "you" ? "أنت" : "الطرف الإيراني"}</div>
              <div class="phrase-fa">${esc(t.fa)}</div>
              <div class="phrase-pron">${esc(t.pr)}</div>
              <div class="phrase-ar">${esc(t.ar)}</div>
            </div>
            <div style="display:flex;gap:4px;">
              <button class="rnd-btn" data-tp="${i}" type="button">1x</button>
              <button class="rnd-btn" data-tl="${i}" type="button">0.75</button>
            </div>
          </div>`).join("")}`;
      $("offBox").querySelectorAll("[data-di]").forEach((b) => { b.onclick = () => { state.dlgIdx = Number(b.dataset.di); renderLearn(); }; });
      $("offBox").querySelectorAll("[data-tp]").forEach((b) => { b.onclick = () => speakText(cur.turns[Number(b.dataset.tp)].fa, "fa", 1.0); });
      $("offBox").querySelectorAll("[data-tl]").forEach((b) => { b.onclick = () => speakText(cur.turns[Number(b.dataset.tl)].fa, "fa", 0.75); });
      return;
    }

    $("offBox").innerHTML = `<input id="phrQ" class="search-inp" type="search" placeholder="ابحث بالعراقية أو الفصحى أو الفارسية..." /><div class="cat-chips" id="catChips"></div><div id="phraseList"></div>`;
    const drawPhrases = () => {
      const q = Core.normalizeSearch($("phrQ").value);
      $("catChips").innerHTML = DATA.categories.map((c) => `<button class="cat-chip ${c.id === state.activeCategory && !q ? "active" : ""}" data-cat="${esc(c.id)}" type="button">${esc(c.label)}</button>`).join("");
      $("catChips").querySelectorAll(".cat-chip").forEach((b) => { b.onclick = () => { state.activeCategory = b.dataset.cat; $("phrQ").value = ""; drawPhrases(); }; });
      const items = q
        ? DATA.phrases.filter((p) => Core.normalizeSearch(p.ar + " " + p.fa + " " + p.pr).includes(q))
        : DATA.phrases.filter((p) => p.cat === state.activeCategory);
      $("phraseList").innerHTML = items.map((p, i) => `
        <div class="phrase-item">
          <div>
            <div class="phrase-ar">${esc(p.ar)}</div>
            <div class="phrase-fa">${esc(p.fa)}</div>
            <div class="phrase-pron">${esc(p.pr)}</div>
          </div>
          <div style="display:flex;gap:4px;">
            <button class="rnd-btn" data-ps="${i}" type="button">1x</button>
            <button class="rnd-btn" data-pl="${i}" type="button">0.75</button>
            <button class="rnd-btn" data-pf="${i}" type="button">⛶</button>
          </div>
        </div>`).join("") || '<div class="empty-state">لا توجد نتائج</div>';
      $("phraseList").querySelectorAll("[data-ps]").forEach((b) => { b.onclick = () => speakText(items[Number(b.dataset.ps)].fa, "fa", 1.0); });
      $("phraseList").querySelectorAll("[data-pl]").forEach((b) => { b.onclick = () => speakText(items[Number(b.dataset.pl)].fa, "fa", 0.75); });
      $("phraseList").querySelectorAll("[data-pf]").forEach((b) => { const it = items[Number(b.dataset.pf)]; b.onclick = () => openShow(it.fa, it.pr, "fa"); });
    };
    $("phrQ").oninput = drawPhrases;
    drawPhrases();
  }

  /* ======== XSS-SAFE SAVED LISTS ======== */
  function renderSavedLists() {
    $("favCount").textContent = state.favorites.length;
    document.querySelectorAll("[data-stab]").forEach((b) => b.classList.toggle("active", b.dataset.stab === state.savedTab));
    const arr = state.savedTab === "favorites" ? state.favorites : state.history;
    $("clearHistoryBtn").classList.toggle("hidden", state.savedTab !== "history" || !state.history.length);
    const el = $("savedList");
    if (!arr.length) {
      el.innerHTML = `<div class="empty-state">${state.savedTab === "favorites" ? "لا توجد عبارات محفوظة بعد." : "السجل فارغ حالياً."}</div>`;
      return;
    }
    el.innerHTML = arr.map((item, idx) => `
      <div class="phrase-item" data-idx="${idx}" style="cursor:pointer;">
        <div>
          <div class="phrase-ar">${esc(item.source)}</div>
          <div class="phrase-fa">${esc(item.translation)}</div>
          ${item.pronunciation_ar ? `<div class="phrase-pron">${esc(item.pronunciation_ar)}</div>` : ""}
        </div>
        <button class="rnd-btn" data-play="${idx}" type="button" aria-label="استماع">1x</button>
      </div>`).join("");
    el.querySelectorAll("[data-play]").forEach((btn) => {
      btn.onclick = (e) => {
        e.stopPropagation();
        const it = arr[Number(btn.dataset.play)];
        speakText(it.translation, it.direction === "ar_to_fa" ? "fa" : "ar", 1.0);
      };
    });
    el.querySelectorAll(".phrase-item").forEach((card) => {
      card.onclick = () => {
        const it = arr[Number(card.dataset.idx)];
        state.direction = it.direction || "ar_to_fa";
        updateDirectionUI();
        $("sourceText").value = it.source || "";
        updateCharCount();
        state.lastResult = it;
        renderResult(it);
        switchScreen("translate");
      };
    });
  }

  function switchScreen(name) {
    state.screen = name;
    document.querySelectorAll(".screen").forEach((s) => s.classList.toggle("active", s.id === "scr-" + name));
    document.querySelectorAll(".nav-btn").forEach((b) => b.classList.toggle("active", b.dataset.scr === name));
    if (name === "learn") renderLearn();
    else if (name === "saved") renderSavedLists();
  }

  function updateCharCount() {
    const len = $("sourceText").value.length;
    $("charCount").textContent = len;
    $("clearBtn").classList.toggle("hidden", len === 0);
  }

  function init() {
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker.register("/sw.js").catch(() => {});
    }

    const applyDark = (isDark) => {
      document.body.classList.toggle("dark", isDark);
      $("themeBtn").textContent = isDark ? "الوضع الفاتح" : "الوضع الداكن";
      localStorage.setItem("ft_theme", isDark ? "dark" : "light");
    };
    applyDark(localStorage.getItem("ft_theme") === "dark");
    $("themeBtn").onclick = () => applyDark(!document.body.classList.contains("dark"));

    document.querySelectorAll(".nav-btn").forEach((b) => { b.onclick = () => switchScreen(b.dataset.scr); });
    document.querySelectorAll("[data-ltab]").forEach((b) => { b.onclick = () => { state.learnTab = b.dataset.ltab; renderLearn(); }; });
    document.querySelectorAll("[data-stab]").forEach((b) => { b.onclick = () => { state.savedTab = b.dataset.stab; renderSavedLists(); }; });

    $("swapBtn").onclick = () => {
      state.direction = state.direction === "ar_to_fa" ? "fa_to_ar" : "ar_to_fa";
      if (state.lastResult && state.lastResult.translation) { $("sourceText").value = state.lastResult.translation; updateCharCount(); }
      updateDirectionUI();
    };
    $("tgtLangBtn").onclick = () => {
      if (state.direction === "ar_to_fa") {
        state.persianTone = state.persianTone === "formal" ? "polite_colloquial" : "formal";
        localStorage.setItem("ft_ptone", state.persianTone);
        showToast(state.persianTone === "formal" ? "فارسي رسمي/كتابي" : "فارسي عامي طهراني");
      } else {
        state.arabicStyle = state.arabicStyle === "msa" ? "iraqi" : "msa";
        localStorage.setItem("ft_astyle", state.arabicStyle);
        showToast(state.arabicStyle === "msa" ? "عربية فصحى سلسة" : "لهجة عراقية طبيعية");
      }
      updateDirectionUI();
    };

    $("sourceText").addEventListener("input", updateCharCount);
    $("sourceText").addEventListener("keydown", (e) => { if ((e.ctrlKey || e.metaKey) && e.key === "Enter") doTranslate(); });
    $("clearBtn").onclick = () => {
      $("sourceText").value = ""; updateCharCount();
      $("resultCard").classList.add("hidden"); $("smartEmpty").classList.remove("hidden"); showError("");
    };
    $("pasteBtn").onclick = async () => {
      try {
        const txt = await navigator.clipboard.readText();
        const autoDir = Core.detectLikelyDirection(txt);
        if (autoDir) { state.direction = autoDir; updateDirectionUI(); }
        $("sourceText").value = txt; updateCharCount();
      } catch { showToast("الصق النص يدوياً"); }
    };

    $("translateBtn").onclick = doTranslate;
    $("micBtn").onclick = toggleMic;
    $("listenBtn").onclick = () => state.lastResult && speakText(state.lastResult.translation, state.lastResult.direction === "ar_to_fa" ? "fa" : "ar", 1.0);
    $("slowBtn").onclick = () => state.lastResult && speakText(state.lastResult.translation, state.lastResult.direction === "ar_to_fa" ? "fa" : "ar", 0.75);
    $("listenAltBtn").onclick = () => state.lastResult && speakText(state.lastResult.formal_alt || state.lastResult.alt_translation, state.lastResult.direction === "ar_to_fa" ? "fa" : "ar", 1.0);
    $("showBtn").onclick = () => state.lastResult && openShow(state.lastResult.translation, state.lastResult.pronunciation_ar || "", state.lastResult.direction === "ar_to_fa" ? "fa" : "ar");
    $("copyBtn").onclick = () => { if (!state.lastResult) return; navigator.clipboard?.writeText(state.lastResult.translation); showToast("تم النسخ ✓"); };
    $("favBtn").onclick = toggleFavorite;

    $("closeShowBtn").onclick = () => $("showOverlay").classList.add("hidden");
    $("rotShowBtn").onclick = () => $("showBody").classList.toggle("rotated");
    $("showSpeakBtn").onclick = () => state.showPayload && speakText(state.showPayload.main, state.showPayload.lang, 1.0);
    $("showSlowBtn").onclick = () => state.showPayload && speakText(state.showPayload.main, state.showPayload.lang, 0.75);

    $("clearHistoryBtn").onclick = () => { state.history = []; localStorage.setItem("ft_history", "[]"); renderSavedLists(); showToast("تم مسح السجل"); };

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
        geminiKey: $("geminiKeyInput").value.trim()
      };
      localStorage.setItem("ft_settings", JSON.stringify(state.settings));
      closeSettings();
      showToast("تم حفظ الإعدادات ✓");
    };

    updateDirectionUI();
    renderSmartEmpty();
    renderSavedLists();
  }

  init();
})();
