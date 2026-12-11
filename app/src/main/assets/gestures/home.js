// Trang chu Husky Browser - VTA Studio
(() => {
  const KEY = "huskyTiles";
  const DEFAULTS = [
    { n: "Google", u: "https://www.google.com/" },
    { n: "YouTube", u: "https://m.youtube.com/" },
    { n: "Facebook", u: "https://m.facebook.com/" },
    { n: "TikTok", u: "https://www.tiktok.com/" },
    { n: "Wikipedia", u: "https://vi.wikipedia.org/" },
    { n: "Báo mới", u: "https://baomoi.com/" },
  ];
  const COLORS = ["#E94F64", "#F08A3C", "#E3B23C", "#4CB870", "#2BA7C4", "#4F7BE9", "#8B5CF6", "#D152A8"];

  const load = () => {
    try { const v = JSON.parse(localStorage.getItem(KEY)); if (Array.isArray(v)) return v; } catch (e) {}
    return DEFAULTS.slice();
  };
  const save = (list) => { try { localStorage.setItem(KEY, JSON.stringify(list)); } catch (e) {} };

  const toUrl = (text) => {
    const t = text.trim();
    if (!t) return null;
    if (/^[a-z]+:\/\//i.test(t)) return t;
    if (!/\s/.test(t) && /\.[a-z]{2,}/i.test(t)) return "https://" + t;
    return "https://www.google.com/search?q=" + encodeURIComponent(t);
  };

  const h = new Date().getHours();
  document.getElementById("greet").textContent =
    h < 11 ? "Chào buổi sáng anh ☀" : h < 14 ? "Chào buổi trưa anh 🍚" : h < 18 ? "Chào buổi chiều anh 🌤" : "Chào buổi tối anh 🌙";

  document.getElementById("search").addEventListener("submit", (e) => {
    e.preventDefault();
    const u = toUrl(document.getElementById("q").value);
    if (u) location.href = u;
  });

  const box = document.getElementById("tiles");
  function render() {
    const list = load();
    box.innerHTML = "";
    list.forEach((t, i) => {
      const a = document.createElement("a");
      a.className = "tile";
      a.href = t.u;
      const ic = document.createElement("div");
      ic.className = "ic";
      ic.style.background = COLORS[i % COLORS.length];
      ic.textContent = (t.n || "?").trim().charAt(0).toUpperCase();
      try {
        const host = new URL(t.u).hostname;
        const img = new Image();
        img.onload = () => { ic.textContent = ""; ic.style.background = "#fff"; ic.appendChild(img); };
        img.src = "https://icons.duckduckgo.com/ip3/" + host + ".ico";
      } catch (e) {}
      const name = document.createElement("div");
      name.className = "name";
      name.textContent = t.n;
      a.append(ic, name);
      let timer = null, longDone = false;
      a.addEventListener("touchstart", () => {
        longDone = false;
        timer = setTimeout(() => {
          longDone = true;
          if (confirm("Xóa \"" + t.n + "\" khỏi trang chủ?")) {
            const l = load(); l.splice(i, 1); save(l); render();
          }
        }, 650);
      }, { passive: true });
      const stop = () => clearTimeout(timer);
      a.addEventListener("touchend", stop);
      a.addEventListener("touchmove", stop);
      a.addEventListener("click", (e) => { if (longDone) e.preventDefault(); });
      a.addEventListener("contextmenu", (e) => e.preventDefault());
      box.appendChild(a);
    });
    const add = document.createElement("a");
    add.className = "tile add";
    add.href = "#";
    add.innerHTML = '<div class="ic">＋</div><div class="name">Thêm</div>';
    add.addEventListener("click", (e) => {
      e.preventDefault();
      const u = prompt("Địa chỉ trang web (vd: vtaanime.vn)");
      if (!u) return;
      const url = toUrl(u.includes(".") && !/\s/.test(u) ? u : "");
      if (!url) { alert("Địa chỉ chưa đúng"); return; }
      let def = "";
      try { def = new URL(url).hostname.replace(/^www\.|^m\./, "").split(".")[0]; } catch (e2) {}
      const n = prompt("Tên hiển thị", def.charAt(0).toUpperCase() + def.slice(1)) || def;
      const l = load(); l.push({ n, u: url }); save(l); render();
    });
    box.appendChild(add);
  }
  render();
})();
