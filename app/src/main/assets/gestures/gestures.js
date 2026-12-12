// Husky Browser - vuot video (VTA Studio)
// Vuot ngang: tua | Vuot len/xuong nua phai: tang/giam am luong | nua trai: tang/giam do sang
// Cham dup trai/phai: lui/toi 10s | Nhan giu: 2x
(() => {
  if (window.__huskyGestures) return;
  window.__huskyGestures = true;

  const APP = "huskyApp";
  const EDGE = 24;      // bo qua mep man hinh (cu chi Back cua he thong)
  const LOCK = 12;      // px truoc khi khoa huong vuot
  const LONG = 500;     // ms nhan giu
  const SEEK_SPAN = 180; // vuot het chieu ngang = 3 phut (hoac ca video neu ngan hon)

  const send = (m) => {
    try { return browser.runtime.sendNativeMessage(APP, m).catch(() => null); }
    catch (e) { return Promise.resolve(null); }
  };

  let cfg = { enabled: true, dtap: true, vinline: true };
  send({ t: "cfg" }).then((r) => { if (r) cfg = Object.assign(cfg, r); });

  // ---------- toc do phat do app chon (0.5x - 3x)
  let forcedRate = 1;
  function applyRate() {
    const vids = document.getElementsByTagName("video");
    for (const v of vids) {
      if (g && g.mode === "long" && g.v === v) continue;
      v.playbackRate = forcedRate;
    }
    return vids.length;
  }
  // Video dang toan man hinh trong khung nay (neu co)
  function fsVideo() {
    const f = fsEl();
    if (!f) return null;
    if (f.tagName === "VIDEO") return f;
    let best = null, area = 0;
    for (const v of f.querySelectorAll("video")) {
      const r = v.getBoundingClientRect();
      const a = r.width * r.height;
      if (a > area) { area = a; best = v; }
    }
    return best;
  }
  let holdRate = null;
  try {
    const port = browser.runtime.connectNative(APP);
    port.onMessage.addListener((m) => {
      if (!m) return;
      if (m.t === "rate") {
        forcedRate = Number(m.v) || 1;
        if (applyRate() > 0 && window === window.top) { hud("⏩ " + forcedRate + "×", "Tốc độ phát"); hudHide(900); }
        return;
      }
      if (m.t === "pauseAll") {
        for (const v of document.getElementsByTagName("video")) v.pause();
        for (const a of document.getElementsByTagName("audio")) a.pause();
        return;
      }
      const v = fsVideo();
      if (!v) return;
      if (m.t === "state") {
        port.postMessage({ t: "state", c: v.currentTime, d: isFinite(v.duration) ? v.duration : -1 });
      } else if (m.t === "seekTo") {
        const d = v.duration;
        v.currentTime = Math.max(0, isFinite(d) ? Math.min(d - 0.5, m.v) : m.v);
      } else if (m.t === "seekBy") {
        const d = v.duration;
        const t = v.currentTime + Number(m.s);
        v.currentTime = Math.max(0, isFinite(d) ? Math.min(d - 0.5, t) : t);
      } else if (m.t === "hold") {
        if (m.on) { holdRate = v.playbackRate; v.playbackRate = 2; }
        else { v.playbackRate = holdRate || forcedRate || 1; holdRate = null; }
      }
    });
  } catch (e) {}

  // ---------- tiet kiem du lieu: video chua bam phat thi chi tai thong tin, khong tai truoc ca doan phim
  document.addEventListener("loadstart", (e) => {
    const v = e.target;
    if (cfg.saver && v && (v.tagName === "VIDEO" || v.tagName === "AUDIO") && v.paused && !v.autoplay && v.preload !== "none") {
      v.preload = "metadata";
    }
  }, true);

  // ---------- xem tiep cho dang do
  const posKey = () => location.href.split("#")[0];
  let lastSave = 0;
  document.addEventListener("timeupdate", (e) => {
    const v = e.target;
    if (!v || v.tagName !== "VIDEO" || !isFinite(v.duration) || v.duration < 120) return;
    const now = Date.now();
    if (now - lastSave < 5000) return;
    lastSave = now;
    send({ t: "pos", k: posKey(), c: v.currentTime, d: v.duration });
  }, true);
  const resumed = new WeakSet();
  document.addEventListener("loadedmetadata", (e) => {
    const v = e.target;
    if (!v || v.tagName !== "VIDEO" || resumed.has(v) || !isFinite(v.duration) || v.duration < 120) return;
    resumed.add(v);
    send({ t: "getpos", k: posKey() }).then((r) => {
      if (r && r.c > 30 && r.c < v.duration - 60 && v.currentTime < r.c - 10) {
        v.currentTime = r.c;
        hud("▶ Xem tiếp từ " + fmt(r.c), fmt(r.c) + " / " + fmt(v.duration));
        hudHide(2000);
      }
    });
  }, true);
  document.addEventListener("ended", (e) => {
    const v = e.target;
    if (v && v.tagName === "VIDEO" && isFinite(v.duration) && v.duration >= 120) send({ t: "pos", k: posKey(), c: 0, d: v.duration });
  }, true);
  document.addEventListener("play", (e) => {
    const v = e.target;
    if (v && v.tagName === "VIDEO" && forcedRate !== 1 && v.playbackRate !== forcedRate && !(g && g.mode === "long")) {
      v.playbackRate = forcedRate;
    }
  }, true);

  // YouTube da co san cham dup tua -> khong chen them
  const siteHasDtap = /(^|\.)youtube\.com$/.test(location.hostname);

  const fmt = (s) => {
    s = Math.max(0, Math.floor(s));
    const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
    const p = (n) => String(n).padStart(2, "0");
    return h ? `${h}:${p(m)}:${p(x)}` : `${p(m)}:${p(x)}`;
  };
  const fsEl = () => document.fullscreenElement || document.mozFullScreenElement || null;

  function videoAt(x, y) {
    const vids = Array.from(document.getElementsByTagName("video"));
    let best = null, area = 0;
    for (const v of vids) {
      const r = v.getBoundingClientRect();
      if (r.width < 80 || r.height < 60) continue;
      if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) {
        const a = r.width * r.height;
        if (a > area) { area = a; best = v; }
      }
    }
    if (!best && fsEl()) {
      for (const v of vids) {
        const r = v.getBoundingClientRect();
        const a = r.width * r.height;
        if (a > area) { area = a; best = v; }
      }
    }
    return best;
  }

  // ---------- HUD (ve ben ngoai app, nen hien duoc ca khi video toan man hinh / trong iframe)
  let lastHud = "";
  function hud(text, sub = "", pct = -1) {
    const k = text + "|" + sub + "|" + pct;
    if (k === lastHud) return;
    lastHud = k;
    send({ t: "hud", text, sub, pct });
  }
  function hudHide(delay = 500) {
    lastHud = "";
    send({ t: "hudHide", delay });
  }

  function block(e) {
    if (e.cancelable) e.preventDefault();
    e.stopPropagation();
  }

  let g = null; // cu chi hien tai
  let lastTap = { t: 0, x: 0, side: 0 };
  const tapSeek = { active: false, side: 0, acc: 0, timer: null };

  function cancel() {
    if (g) clearTimeout(g.longTimer);
    g = null;
  }

  // ---------- cham
  window.addEventListener("touchstart", (e) => {
    if (!cfg.enabled) return;
    if (e.touches.length !== 1) { if (g && g.mode === "long") g.v.playbackRate = g.rate || 1; cancel(); return; }
    const t = e.touches[0];
    const W = window.innerWidth, H = window.innerHeight;
    if (t.clientX < EDGE || t.clientX > W - EDGE) return;
    const v = videoAt(t.clientX, t.clientY);
    if (!v) { g = null; return; }
    g = {
      v, W, H,
      x0: t.clientX, y0: t.clientY, x: t.clientX, y: t.clientY,
      fs: !!fsEl(), t0: Date.now(),
      mode: null, decided: false, own: false,
      startTime: v.currentTime, target: null,
      base: null, max: 0, lastStep: -1, lastB: -1, rate: null,
      longTimer: null,
    };
    const me = g;
    g.longTimer = setTimeout(() => {
      if (g === me && !me.mode && !me.v.paused) {
        me.mode = "long";
        me.rate = me.v.playbackRate;
        me.v.playbackRate = 2;
        hud("⏩ 2×", "Đang tua nhanh");
      }
    }, LONG);
  }, { capture: true, passive: true });

  // ---------- di chuyen
  window.addEventListener("touchmove", (e) => {
    if (!g) return;
    if (e.touches.length !== 1) { cancel(); return; }
    const t = e.touches[0];
    const dx = t.clientX - g.x0, dy = t.clientY - g.y0;
    g.x = t.clientX; g.y = t.clientY;

    if (g.mode === "long") { block(e); return; }

    if (!g.mode) {
      const ax = Math.abs(dx), ay = Math.abs(dy);
      if (!g.decided) {
        // Quyet dinh ngay lan di chuyen dau tien, de trinh duyet khong cuon trang mat
        // Cham tren video: vuot ngang luon la tua; vuot doc la am luong/do sang
        // (khi chua toan man hinh thi tuy cai dat "vinline")
        g.own = g.fs || cfg.vinline ? true : ax > ay;
        g.decided = true;
      }
      if (!g.own) { cancel(); return; }
      block(e);
      if (ax < LOCK && ay < LOCK) return;
      clearTimeout(g.longTimer);
      if (ax >= ay) {
        g.mode = "seek";
      } else if (g.fs || cfg.vinline) {
        g.mode = g.x0 > g.W / 2 ? "vol" : "bri";
        startLevel(g);
      } else { cancel(); return; }
    }

    block(e);
    if (g.mode === "seek") updateSeek(g, dx);
    else updateLevel(g, dy);
  }, { capture: true, passive: false });

  // ---------- tha tay
  window.addEventListener("touchend", (e) => {
    if (!g) return;
    const cur = g;
    g = null;
    clearTimeout(cur.longTimer);
    if (cur.mode === "seek") {
      block(e);
      if (cur.target != null) cur.v.currentTime = cur.target;
      hudHide();
      return;
    }
    if (cur.mode === "vol" || cur.mode === "bri") { block(e); hudHide(); return; }
    if (cur.mode === "long") { block(e); cur.v.playbackRate = cur.rate || 1; hudHide(0); return; }
    if (Date.now() - cur.t0 < 300 && cfg.dtap && !siteHasDtap) tap(cur, e);
  }, { capture: true, passive: false });

  window.addEventListener("touchcancel", () => {
    if (g && g.mode === "long") g.v.playbackRate = g.rate || 1;
    if (g && g.mode) hudHide(0);
    cancel();
  }, true);

  // Khong hien menu chuot phai / boi den chu khi dang giu tren video
  window.addEventListener("contextmenu", (e) => { if (g) block(e); }, true);

  // ---------- tua bang vuot ngang
  function updateSeek(s, dx) {
    const v = s.v, d = v.duration;
    if (!isFinite(d) || d <= 0) { hud("Không tua được", "Video trực tiếp"); return; }
    const span = Math.min(d, SEEK_SPAN);
    const delta = (dx / s.W) * span;
    s.target = Math.max(0, Math.min(d - 0.5, s.startTime + delta));
    const diff = s.target - s.startTime;
    hud((diff >= 0 ? "⏩ +" : "⏪ -") + fmt(Math.abs(diff)),
        fmt(s.target) + " / " + fmt(d),
        Math.round((s.target / d) * 100));
  }

  // ---------- am luong / do sang
  function startLevel(s) {
    if (s.mode === "vol") {
      send({ t: "vol" }).then((r) => {
        if (g !== s) return;
        if (r && r.max) { s.max = r.max; s.base = r.cur / r.max; }
        else { s.max = 0; s.base = s.v.volume; }
        updateLevel(s, s.y - s.y0);
      });
    } else {
      send({ t: "bri" }).then((r) => {
        if (g !== s) return;
        s.base = r && typeof r.v === "number" ? r.v : 0.5;
        updateLevel(s, s.y - s.y0);
      });
    }
  }

  function updateLevel(s, dy) {
    if (s.base == null) return;
    const val = Math.max(0, Math.min(1, s.base - dy / (s.H * 0.6)));
    if (s.mode === "vol") {
      if (s.max) {
        const step = Math.round(val * s.max);
        if (step !== s.lastStep) { s.lastStep = step; send({ t: "vol", set: step }); }
        const pct = Math.round((step / s.max) * 100);
        hud((step === 0 ? "🔇 " : "🔊 ") + pct + "%", "Âm lượng", pct);
      } else {
        s.v.volume = val;
        s.v.muted = val === 0;
        hud("🔊 " + Math.round(val * 100) + "%", "Âm lượng", Math.round(val * 100));
      }
    } else {
      const b = Math.max(0.01, val);
      if (Math.abs(s.lastB - b) > 0.01) { s.lastB = b; send({ t: "bri", set: b }); }
      hud("☀ " + Math.round(val * 100) + "%", "Độ sáng", Math.round(val * 100));
    }
  }

  // ---------- cham dup tua 10 giay (cham them de cong don)
  function tap(cur, e) {
    const r = cur.v.getBoundingClientRect();
    const rel = (cur.x0 - r.left) / r.width;
    const side = rel < 0.35 ? -1 : rel > 0.65 ? 1 : 0;
    const now = Date.now();
    const isDouble = side !== 0 && lastTap.side === side && now - lastTap.t < 320 && Math.abs(cur.x0 - lastTap.x) < 80;
    const isChain = side !== 0 && tapSeek.active && tapSeek.side === side && now - lastTap.t < 700;
    if (isDouble || isChain) {
      block(e);
      if (!tapSeek.active || tapSeek.side !== side) tapSeek.acc = 0;
      tapSeek.active = true;
      tapSeek.side = side;
      tapSeek.acc += 10 * side;
      clearTimeout(tapSeek.timer);
      const d = cur.v.duration;
      const max = isFinite(d) ? d - 0.5 : Number.MAX_SAFE_INTEGER;
      const target = Math.max(0, Math.min(max, cur.v.currentTime + 10 * side));
      cur.v.currentTime = target;
      hud((tapSeek.acc > 0 ? "⏩ +" : "⏪ -") + Math.abs(tapSeek.acc) + " giây",
          fmt(target) + (isFinite(d) ? " / " + fmt(d) : ""));
      tapSeek.timer = setTimeout(() => {
        tapSeek.active = false;
        tapSeek.acc = 0;
        hudHide(0);
      }, 700);
    }
    lastTap = { t: now, x: cur.x0, side };
  }
})();
