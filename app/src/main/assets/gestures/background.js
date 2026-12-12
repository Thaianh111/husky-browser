// Husky Browser - tiet kiem du lieu cho mang yeu (VTA Studio)
let cfg = { saver: true, lite: false };
try {
  const port = browser.runtime.connectNative("huskyApp");
  port.onMessage.addListener((m) => { if (m && m.t === "cfg") cfg = { saver: !!m.saver, lite: !!m.lite }; });
} catch (e) {}

// Che do sieu nhe (mang rat yeu): khong tai anh, phong chu web
browser.webRequest.onBeforeRequest.addListener((d) => {
  if (cfg.lite && (d.type === "image" || d.type === "imageset" || d.type === "font")) return { cancel: true };
  return {};
}, { urls: ["<all_urls>"] }, ["blocking"]);

// Bao trang web gui ban nhe (Save-Data): Google, nhieu bao, CDN se tra anh/trang nho hon
browser.webRequest.onBeforeSendHeaders.addListener((d) => {
  if (cfg.saver || cfg.lite) d.requestHeaders.push({ name: "Save-Data", value: "on" });
  return { requestHeaders: d.requestHeaders };
}, { urls: ["<all_urls>"] }, ["blocking", "requestHeaders"]);
