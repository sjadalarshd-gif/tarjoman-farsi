/**
 * Tarjoman Core v4.2 — Shared Linguistic Engine, Cache, Visual Diff, SRS & Platform Adapter.
 * Single Source of Truth used by both Android WebView (assets/shared/) and Web PWA (/shared/).
 */
(function (root, factory) {
  if (typeof module === "object" && module.exports) {
    module.exports = factory();
  } else {
    root.TarjomanCore = factory();
  }
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";

  /** Strict HTML escaping to prevent XSS across both Android WebView and Web PWA. */
  function escapeHtml(str) {
    return String(str == null ? "" : str)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  /** Normalizes Arabic & Persian characters & strips diacritics for forgiving offline search. */
  function normalizeSearch(str) {
    return String(str == null ? "" : str)
      .toLowerCase()
      .replace(/[\u064B-\u065F\u0670\u200C\u200D]/g, "")
      .replace(/[أإآٱ]/g, "ا")
      .replace(/[ىيی]/g, "ي")
      .replace(/[كک]/g, "ك")
      .replace(/ة/g, "ه")
      .replace(/[؟?.,!،؛:"'()]/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }

  /** Detects whether text is likely Persian (or Pinglish) vs Arabic for smart auto-direction. */
  function detectLikelyDirection(text) {
    const t = String(text || "").trim();
    if (!t) return null;
    // Persian-exclusive letters: پ چ ژ گ
    if (/[پچژگ]/.test(t)) return "fa_to_ar";
    // Common Persian-only words & endings
    if (/(?:^|\s)(می‌|می |نمی|چقدر|چنده|چطوری|ببخشید|مرسی|خیلی|هستم|دارم|نیست|باشه|دیگه|همه|اینجا|اونجا|کجا|بیا|برو|دمت|بی‌خیال|قربونت)(?:\s|$|[؟!.,])/.test(t)) {
      return "fa_to_ar";
    }
    // Pinglish heuristic (Latin letters with common Persian romanizations)
    if (/^[A-Za-z0-9\s.,!?'"-]+$/.test(t) && /\b(salam|chetori|mersi|khubi|chande|bebakhshid|mikham|beram|khoda|damet|garm|koja|che|khabar)\b/i.test(t)) {
      return "fa_to_ar";
    }
    // Persian 'ی' (U+06CC) or 'ک' (U+06A9) strongly suggests Persian script
    const faChars = (t.match(/[\u06CC\u06A9]/g) || []).length;
    const arChars = (t.match(/[\u064A\u0643\u0629]/g) || []).length;
    if (faChars > arChars && faChars >= 2) return "fa_to_ar";
    if (arChars > 0) return "ar_to_fa";
    return null;
  }

  /** Known spoken-vs-written colloquial Persian transformations for zero-grammar visual diff. */
  const KNOWN_COLLOQUIAL_PAIRS = [
    ["می‌خواهم", "می‌خوام"],
    ["می‌خواهی", "می‌خوای"],
    ["می‌خواهد", "می‌خواد"],
    ["می‌خواهیم", "می‌خوایم"],
    ["می‌خواهید", "می‌خواین"],
    ["می‌روم", "می‌رم"],
    ["می‌روی", "می‌ری"],
    ["می‌رود", "می‌ره"],
    ["می‌رویم", "می‌ریم"],
    ["می‌شود", "می‌شه"],
    ["نمی‌شود", "نمی‌شه"],
    ["می‌توانم", "می‌تونم"],
    ["می‌توانی", "می‌تونی"],
    ["نمی‌توانم", "نمی‌تونم"],
    ["می‌دانم", "می‌دونم"],
    ["نمی‌دانم", "نمی‌دونم"],
    ["می‌آیم", "می‌آم"],
    ["بگویم", "بگم"],
    ["بگیرم", "بگیرم"],
    ["خانه", "خونه"],
    ["داروخانه", "داروخونه"],
    ["نان", "نون"],
    ["ارزان", "ارزون"],
    ["گران", "گرون"],
    ["تهران", "تهرون"],
    ["آن‌ها", "اونا"],
    ["این‌ها", "اینا"],
    ["آن", "اون"],
    ["یک", "یه"],
    ["دیگر", "دیگه"],
    ["چگونه", "چطوری"],
    ["چقدر است", "چنده"],
    ["کجا است", "کجاست"],
    ["برای", "واسه"],
    ["را", "رو"],
    ["هم", "م"],
    ["آرام‌تر", "آروم‌تر"],
    ["کوچک", "کوچیک"],
    ["تمام", "تموم"],
    ["می‌گوید", "می‌گه"],
    ["می‌بینم", "می‌بینم"],
    ["است", "ه"]
  ];

  /**
   * Builds compact visual pairs [{ formal, colloquial }] without grammar jargon.
   * Uses AI-provided pairs first, then augments from colloquial vs formal_alt strings.
   */
  function buildColloquialDiff(colloquialText, formalText, aiPairs) {
    const out = [];
    const seen = new Set();
    const pushPair = (formal, colloquial) => {
      const f = String(formal || "").trim();
      const c = String(colloquial || "").trim();
      if (!f || !c || f === c) return;
      const key = f + "->" + c;
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ formal: f, colloquial: c });
    };

    if (Array.isArray(aiPairs)) {
      for (const p of aiPairs) {
        if (p && p.formal && p.colloquial) pushPair(p.formal, p.colloquial);
      }
    }

    const col = String(colloquialText || "");
    const frm = String(formalText || "");
    if (col) {
      for (const [f, c] of KNOWN_COLLOQUIAL_PAIRS) {
        if (c.length < 2) continue;
        if (col.includes(c) && (!frm || frm.includes(f) || c.length >= 4)) {
          pushPair(f, c);
        }
        if (out.length >= 4) break;
      }
    }
    return out.slice(0, 4);
  }

  /** Instant (<5ms) Local Translation Cache with LRU eviction (localStorage backed). */
  function createTranslationCache(storageKey, maxEntries) {
    const key = storageKey || "tf_tr_cache_v1";
    const limit = maxEntries || 200;
    let map = {};

    try {
      const raw = typeof localStorage !== "undefined" ? localStorage.getItem(key) : null;
      if (raw) {
        const parsed = JSON.parse(raw);
        if (parsed && typeof parsed === "object") map = parsed;
      }
    } catch (_) {
      map = {};
    }

    function makeKey(text, direction, tone, style) {
      return [direction || "ar_to_fa", tone || "polite_colloquial", style || "iraqi", normalizeSearch(text)].join("|");
    }

    function persist() {
      try {
        if (typeof localStorage === "undefined") return;
        const entries = Object.entries(map);
        if (entries.length > limit) {
          entries.sort((a, b) => (b[1]._ts || 0) - (a[1]._ts || 0));
          map = Object.fromEntries(entries.slice(0, limit));
        }
        localStorage.setItem(key, JSON.stringify(map));
      } catch (_) {}
    }

    return {
      get(text, direction, tone, style) {
        const k = makeKey(text, direction, tone, style);
        const hit = map[k];
        if (!hit) return null;
        hit._ts = Date.now();
        return Object.assign({}, hit, { _cached: true });
      },
      set(text, direction, tone, style, result) {
        if (!text || !result || !result.translation) return;
        const k = makeKey(text, direction, tone, style);
        map[k] = Object.assign({}, result, { _ts: Date.now() });
        persist();
      },
      searchOffline(query, maxResults) {
        const q = normalizeSearch(query);
        if (!q) return [];
        const lim = maxResults || 12;
        const out = [];
        for (const val of Object.values(map)) {
          if (!val || !val.translation) continue;
          const hay = normalizeSearch((val.source || "") + " " + val.translation + " " + (val.pronunciation_ar || ""));
          if (hay.includes(q)) {
            out.push(val);
            if (out.length >= lim) break;
          }
        }
        return out;
      },
      size() {
        return Object.keys(map).length;
      },
      clear() {
        map = {};
        try {
          if (typeof localStorage !== "undefined") localStorage.removeItem(key);
        } catch (_) {}
      }
    };
  }

  /** Lightweight Offline Spaced Repetition (SRS) + Streak + Auto-Drill Generator. */
  function createSrsEngine(storageKey) {
    const key = storageKey || "tf_srs_v1";
    let state = { items: {}, streak: 0, lastDay: "", totalReviewed: 0 };

    try {
      const raw = typeof localStorage !== "undefined" ? localStorage.getItem(key) : null;
      if (raw) {
        const parsed = JSON.parse(raw);
        if (parsed && typeof parsed === "object") {
          state = Object.assign(state, parsed);
          if (!state.items || typeof state.items !== "object") state.items = {};
        }
      }
    } catch (_) {}

    function todayKey() {
      const d = new Date();
      return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
    }

    function save() {
      try {
        if (typeof localStorage !== "undefined") localStorage.setItem(key, JSON.stringify(state));
      } catch (_) {}
    }

    function touchStreak() {
      const today = todayKey();
      if (state.lastDay === today) return;
      if (state.lastDay) {
        const prev = new Date(state.lastDay + "T00:00:00");
        const cur = new Date(today + "T00:00:00");
        const diffDays = Math.round((cur - prev) / 86400000);
        state.streak = diffDays === 1 ? (state.streak || 0) + 1 : 1;
      } else {
        state.streak = 1;
      }
      state.lastDay = today;
    }

    return {
      getStats() {
        const now = Date.now();
        let mastered = 0;
        let due = 0;
        for (const it of Object.values(state.items)) {
          if ((it.intervalDays || 0) >= 7) mastered++;
          if ((it.nextDue || 0) <= now) due++;
        }
        return {
          streak: state.streak || 0,
          totalReviewed: state.totalReviewed || 0,
          mastered,
          due
        };
      },
      /** Rating: 'again' (10 min), 'hard' (1 day), 'easy' (progressive 3 -> 7 -> 14 -> 30 days) */
      review(cardId, rating) {
        if (!cardId) return;
        const now = Date.now();
        const cur = state.items[cardId] || { reps: 0, intervalDays: 0, nextDue: 0 };
        let nextMs;
        if (rating === "again") {
          cur.reps = 0;
          cur.intervalDays = 0;
          nextMs = 10 * 60 * 1000;
        } else if (rating === "hard") {
          cur.reps = Math.max(1, cur.reps);
          cur.intervalDays = Math.max(1, Math.round((cur.intervalDays || 1) * 1.2));
          nextMs = cur.intervalDays * 86400000;
        } else {
          cur.reps = (cur.reps || 0) + 1;
          const schedule = [1, 3, 7, 14, 30];
          cur.intervalDays = schedule[Math.min(cur.reps - 1, schedule.length - 1)];
          nextMs = cur.intervalDays * 86400000;
        }
        cur.nextDue = now + nextMs;
        cur.lastRating = rating;
        state.items[cardId] = cur;
        state.totalReviewed = (state.totalReviewed || 0) + 1;
        touchStreak();
        save();
        return cur;
      },
      sortByPriority(cards) {
        const now = Date.now();
        return (cards || []).slice().sort((a, b) => {
          const sa = state.items[a.id || a.fa];
          const sb = state.items[b.id || b.fa];
          const dueA = sa ? sa.nextDue : now - 1;
          const dueB = sb ? sb.nextDue : now - 1;
          return dueA - dueB;
        });
      },
      /** Generates a quick 30-second multiple-choice / meaning drill from a pool of cards (100% offline). */
      buildQuickDrill(pool) {
        const valid = (pool || []).filter((c) => c && c.fa && (c.ar || c.iraqi));
        if (valid.length < 3) return null;
        const prioritized = this.sortByPriority(valid);
        const target = prioritized[0];
        const distractors = valid
          .filter((c) => c.fa !== target.fa && (c.ar || c.iraqi) !== (target.ar || target.iraqi))
          .sort(() => Math.random() - 0.5)
          .slice(0, 3);
        const options = [target, ...distractors].sort(() => Math.random() - 0.5).map((c) => ({
          id: c.id || c.fa,
          label: c.iraqi || c.ar,
          isCorrect: c.fa === target.fa
        }));
        return {
          card: target,
          options
        };
      }
    };
  }

  /** Returns a deterministic daily street idiom from offline slang corpus for Smart Empty State. */
  function getDailyIdiom(slangList) {
    if (!Array.isArray(slangList) || !slangList.length) return null;
    const dayNum = Math.floor(Date.now() / 86400000);
    return slangList[dayNum % slangList.length];
  }

  /**
   * Unified Platform Adapter Contract (AndroidBridge <-> Web Fetch + Lazy TTS).
   */
  function createPlatformAdapter(options) {
    const opts = options || {};
    const bridge = opts.androidBridge || (typeof window !== "undefined" ? window.AndroidBridge : null);
    const cache = opts.cache || createTranslationCache();

    return {
      isAndroid: !!bridge,
      cache,

      speak(text, lang, rate) {
        const clean = String(text || "").trim();
        if (!clean) return;
        const speed = typeof rate === "number" && rate > 0 ? rate : 1.0;
        if (bridge) {
          if (typeof bridge.speakWithRate === "function") {
            bridge.speakWithRate(clean, lang || "fa", speed);
            return;
          }
          if (typeof bridge.speak === "function") {
            bridge.speak(clean, lang || "fa");
            return;
          }
        }
        if (typeof opts.webSpeak === "function") {
          opts.webSpeak(clean, lang || "fa", speed);
        }
      },

      async translate(payload) {
        const p = payload || {};
        const useCache = p.useCache !== false;
        if (useCache) {
          const cached = cache.get(p.text, p.direction, p.persianTone, p.arabicStyle);
          if (cached) return cached;
        }
        let result;
        if (typeof opts.fetchTranslate === "function") {
          result = await opts.fetchTranslate(p);
        } else {
          throw new Error("No translate transport configured");
        }
        if (result && result.translation) {
          result.source = result.source || p.text;
          result.direction = result.direction || p.direction;
          result.colloquial_pairs = buildColloquialDiff(
            p.direction === "ar_to_fa" ? result.translation : (result.persian_clean || p.text),
            p.direction === "ar_to_fa" ? result.formal_alt : "",
            result.colloquial_pairs
          );
          if (useCache) {
            cache.set(p.text, p.direction, p.persianTone, p.arabicStyle, result);
          }
        }
        return result;
      }
    };
  }

  return {
    version: "4.2.0",
    escapeHtml,
    normalizeSearch,
    detectLikelyDirection,
    buildColloquialDiff,
    createTranslationCache,
    createSrsEngine,
    getDailyIdiom,
    createPlatformAdapter
  };
});
