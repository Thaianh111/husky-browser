package vn.vta.huskybrowser

// Husky Browser - trinh duyet rieng cua Vo Thai Anh (VTA Studio)
// Loi Firefox (GeckoView) + vuot video: ngang = tua, doc phai = am luong, doc trai = do sang

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.FrameLayout
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.util.Rational
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebResponse
import org.mozilla.geckoview.WebRequestError

class MainActivity : Activity() {

    companion object {
        private const val TAG = "HuskyBrowser"
        private const val GOOGLE = "https://www.google.com/"
        private const val EXT_ID = "gestures@huskybrowser.vta"
        private const val EXT_URL = "resource://android/assets/gestures/"
        private const val NATIVE_APP = "huskyApp"
        private const val UBO_ID = "uBlock0@raymondhill.net"
        private const val UBO_URL = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
        private const val DNS_1111 = "https://mozilla.cloudflare-dns.com/dns-query"
        private const val DARK_ID = "addon@darkreader.org"
        private const val DARK_URL = "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi"
        private const val SLEEP_MS = 10 * 60 * 1000L     // tab khong dung 10 phut thi cho ngu
        private const val SLEEP_SAVER_MS = 3 * 60 * 1000L // che do tiet kiem: 3 phut
        private const val LOCK_MS = 60 * 1000L           // roi app 1 phut thi khoa lai bang sao
        private const val REQ_FILE = 41

        // Moi tien trinh chi duoc tao 1 GeckoRuntime
        private var runtime: GeckoRuntime? = null
        private var gestureExt: WebExtension? = null
        private var ubo: WebExtension? = null
        private var uboBusy = false
        private var darkBusy = false
        private var bgPort: WebExtension.Port? = null
    }

    class Tab(val session: GeckoSession, val incognito: Boolean = false) {
        var title: String = if (incognito) "Tab ẩn danh" else "Tab mới"
        var lastUsed = System.currentTimeMillis()
        var sleeping = false
        var media: MediaSession? = null
        var mediaPlaying = false
        var posState: MediaSession.PositionState? = null
        var posTime = 0L
        var errorUrl: String? = null
        var videoW = 0L
        var videoH = 0L
        var url: String = ""
        var canGoBack = false
        var canGoForward = false
        var progress = 100
    }

    private lateinit var geckoView: GeckoView
    private lateinit var urlBar: EditText
    private lateinit var toolbar: View
    private lateinit var progressBar: ProgressBar
    private lateinit var btnTabs: TextView
    private lateinit var bottomBar: View
    private lateinit var btnAdblock: TextView
    private lateinit var btnDns: TextView
    private lateinit var hud: View
    private lateinit var hudText: TextView
    private lateinit var hudSub: TextView
    private lateinit var hudBar: ProgressBar
    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager

    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var fullscreen = false
    private var exiting = false
    private var lastStop = 0L
    private var internalNav = false
    private var pendingFile: Pair<PromptDelegate.FilePrompt, GeckoResult<PromptDelegate.PromptResponse>>? = null
    private val ports = mutableListOf<WebExtension.Port>()
    private lateinit var gestureLayer: VideoGestureLayer
    private lateinit var skipBtn: TextView
    private lateinit var rotateBtn: TextView
    private var videoStateCache: Pair<Double, Double>? = null
    private var sleepAt = 0L
    private val sleepRun = Runnable { sleepNow() }
    private val hideSkip = Runnable {
        for (b in arrayOf(skipBtn, rotateBtn))
            b.animate().alpha(0f).setDuration(300).withEndAction { if (b.alpha == 0f) b.visibility = View.GONE }.start()
    }

    // Huong man hinh khi xem phim toan man hinh: 0 = ngang, 1 = doc, 2 = tu xoay theo may
    private val ORIENT_NAMES = arrayOf("Màn hình ngang", "Màn hình dọc", "Tự xoay theo máy")
    private val ORIENT_ICONS = arrayOf("📺 Ngang", "📱 Dọc", "🔄 Tự xoay")
    private fun fsOrientation() = when (prefs.getInt("fsOrient", 0)) {
        1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        2 -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    private val ui = Handler(Looper.getMainLooper())
    private val hideHud = Runnable { hud.visibility = View.GONE }

    // ---- ghi lai loi khi app vang, lan mo sau hien cho anh xem / sao chep gui em
    private fun installCrashLogger() {
        val p = getSharedPreferences("husky", Context.MODE_PRIVATE)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                val url = current?.url ?: ""
                p.edit().putString("lastCrash",
                    "Bản $versionName · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}\nTrang: $url\n\n" + sw.toString().take(6000)
                ).commit()
            } catch (x: Throwable) { }
            prev?.uncaughtException(th, e)
        }
        val last = p.getString("lastCrash", null) ?: return
        p.edit().remove("lastCrash").apply()
        ui.postDelayed({
            AlertDialog.Builder(this)
                .setTitle("Lần trước app bị văng 😢")
                .setMessage("Anh bấm Sao chép rồi dán gửi em để em sửa nha.\n\n" + last.take(1500))
                .setPositiveButton("Sao chép") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Husky crash", last))
                    toast("Đã sao chép lỗi")
                }
                .setNegativeButton("Bỏ qua", null)
                .show()
        }, 800)
    }

    // ---- tiet kiem du lieu / mang yeu
    private fun saver() = prefs.getBoolean("saver", true)
    private fun lite() = prefs.getBoolean("lite", false)

    private fun pushNetCfg() {
        val m = JSONObject().put("t", "cfg").put("saver", saver()).put("lite", lite())
        try { bgPort?.postMessage(m) } catch (e: Exception) { }
        runtime?.settings?.setLargeKeepaliveFactor(if (saver()) 4 else 1)
    }

    private val bgDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            bgPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onDisconnect(port: WebExtension.Port) { if (bgPort === port) bgPort = null }
            })
            pushNetCfg()
        }
    }

    // Trang chu rieng (nam trong tien ich gan san); chua san sang thi dung Google
    private fun homeUrl(): String {
        val base = gestureExt?.metaData?.baseUrl ?: return GOOGLE
        return (if (base.endsWith("/")) base else "$base/") + "home.html"
    }

    private val versionName: String
        get() = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (e: Exception) { "?" }

    // ------------------------------------------------------------------ vong doi

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        setContentView(R.layout.activity_main)
        OcarinaActivity.immersive(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Toan man hinh: chua cho ban phim va tai tho/camera
            findViewById<View>(android.R.id.content).setOnApplyWindowInsetsListener { v, ins ->
                val cut = ins.getInsets(WindowInsets.Type.displayCutout())
                v.setPadding(cut.left, cut.top, cut.right, ins.getInsets(WindowInsets.Type.ime()).bottom)
                ins
            }
        }
        prefs = getSharedPreferences("husky", Context.MODE_PRIVATE)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        geckoView = findViewById(R.id.geckoView)
        urlBar = findViewById(R.id.urlBar)
        toolbar = findViewById(R.id.toolbar)
        progressBar = findViewById(R.id.progress)
        btnTabs = findViewById(R.id.btnTabs)
        bottomBar = findViewById(R.id.bottomBar)
        btnAdblock = findViewById(R.id.btnAdblock)
        btnDns = findViewById(R.id.btnDns)
        hud = findViewById(R.id.hud)
        hudText = findViewById(R.id.hudText)
        hudSub = findViewById(R.id.hudSub)
        hudBar = findViewById(R.id.hudBar)
        setupGestureLayer()

        val rt = runtime ?: GeckoRuntime.create(
            applicationContext,
            GeckoRuntimeSettings.Builder()
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.STRICT)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                        .build()
                )
                .consoleOutput(false)
                // giam RAM / CPU: it tien trinh hon, bao dong khi may sap het RAM, tat khu rang cua GPU
                .fissionEnabled(false)
                .lowMemoryDetection(true)
                .glMsaaLevel(0)
                .largeKeepaliveFactor(if (saver()) 4 else 1)
                .trustedRecursiveResolverUri(DNS_1111)
                .preferredColorScheme(
                    if (prefs.getBoolean("darkWeb", false)) GeckoRuntimeSettings.COLOR_SCHEME_DARK
                    else GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
                )
                .trustedRecursiveResolverMode(
                    if (prefs.getBoolean("dns1111", false)) GeckoRuntimeSettings.TRR_MODE_FIRST
                    else GeckoRuntimeSettings.TRR_MODE_OFF
                )
                .build()
        ).also { runtime = it }

        // Cho phep cai uBlock Origin khong can hoi
        rt.webExtensionController.setPromptDelegate(object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<WebExtension.PermissionPromptResponse>? =
                GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, false, false))
        })
        syncAdblock(rt, showToast = false)
        syncDark(rt, showToast = false)

        installGestureExtension(rt)
        watchNetwork()

        urlBar.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                loadInput(urlBar.text.toString())
                true
            } else false
        }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener { current?.session?.loadUri(homeUrl()) }
        btnTabs.setOnClickListener { showTabs() }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.btnReload).setOnClickListener { current?.session?.reload() }
        findViewById<View>(R.id.btnBack).setOnClickListener { current?.session?.goBack() }
        findViewById<View>(R.id.btnForward).setOnClickListener { current?.session?.goForward() }
        findViewById<View>(R.id.btnExit).setOnClickListener { exitApp() }
        btnAdblock.setOnClickListener {
            val on = !prefs.getBoolean("adblock", true)
            prefs.edit().putBoolean("adblock", on).apply()
            syncAdblock(runtime!!, showToast = true)
        }
        btnDns.setOnClickListener {
            val on = !prefs.getBoolean("dns1111", false)
            prefs.edit().putBoolean("dns1111", on).apply()
            runtime?.settings?.setTrustedRecursiveResolverMode(
                if (on) GeckoRuntimeSettings.TRR_MODE_FIRST else GeckoRuntimeSettings.TRR_MODE_OFF
            )
            updateBottomBar()
            toast(if (on) "Đã bật DNS 1.1.1.1 (Cloudflare, mã hóa)" else "Đã tắt DNS 1.1.1.1")
            current?.session?.reload()
        }
        updateBottomBar()

        // Mo lai cac tab lan truoc
        val saved = prefs.getString("tabs", "")!!.split('\n').filter { it.isNotBlank() }
        val incoming = intentUrl(intent)
        if (saved.isEmpty() && incoming == null) {
            newTab(homeUrl())
        } else {
            saved.forEach { newTab(it, select = false) }
            val idx = prefs.getInt("cur", 0).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
            if (incoming != null) newTab(incoming) else selectTab(tabs[idx])
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) OcarinaActivity.immersive(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intentUrl(intent)?.let { newTab(it) }
    }

    override fun onPause() {
        super.onPause()
        if (!exiting) saveTabs()
    }

    override fun onStop() {
        super.onStop()
        lastStop = System.currentTimeMillis()
    }

    override fun onStart() {
        super.onStart()
        val away = System.currentTimeMillis() - lastStop
        if (lastStop > 0 && !internalNav && !exiting && prefs.getBoolean("autolock", true) && away > LOCK_MS) {
            // Roi app lau -> phai thoi sao lai moi vao duoc
            startActivity(Intent(this, OcarinaActivity::class.java).putExtra(OcarinaActivity.EXTRA_RELOCK, true))
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        internalNav = false
        sleepOldTabs()
    }

    // ---- video noi (PiP) khi thoat ra ngoai luc dang xem phim
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val t = current ?: return
        if (fullscreen && t.mediaPlaying && prefs.getBoolean("pip", true) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                var ratio = if (t.videoW > 0 && t.videoH > 0) t.videoW.toFloat() / t.videoH else 16f / 9f
                ratio = ratio.coerceIn(0.42f, 2.38f)
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000)).build()
                )
            } catch (e: Exception) { Log.w(TAG, "Khong vao duoc PiP", e) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val hide = isInPictureInPictureMode || fullscreen
        toolbar.visibility = if (hide) View.GONE else View.VISIBLE
        bottomBar.visibility = if (hide) View.GONE else View.VISIBLE
        if (isInPictureInPictureMode) hud.visibility = View.GONE
    }

    private fun sleepOldTabs() {
        val now = System.currentTimeMillis()
        tabs.forEach {
            if (it !== current && !it.sleeping && !it.mediaPlaying && now - it.lastUsed > (if (saver()) SLEEP_SAVER_MS else SLEEP_MS) && it.session.isOpen) {
                it.session.close()
                it.sleeping = true
            }
        }
    }

    // May sap het RAM -> cho het cac tab khac ngu (tru tab dang phat nhac/phim)
    @Deprecated("Deprecated in Java")
    override fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            tabs.forEach {
                if (it !== current && !it.sleeping && !it.mediaPlaying && it.session.isOpen) {
                    it.session.close(); it.sleeping = true
                }
            }
        }
    }

    // ---- theo doi mang: mat mang / co mang lai / mang yeu
    private var netCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var weakWarned = false

    private fun watchNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                ui.post {
                    val waiting = tabs.filter { it.errorUrl != null }
                    if (waiting.isNotEmpty()) {
                        toast("Có mạng lại rồi, đang tải lại…")
                        waiting.forEach { t -> t.errorUrl?.let { u -> t.errorUrl = null; if (t.session.isOpen) t.session.loadUri(u) } }
                    }
                }
            }
            override fun onLost(network: android.net.Network) {
                ui.post { toast("Mất kết nối mạng") }
            }
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                val kbps = caps.linkDownstreamBandwidthKbps
                if (kbps in 1..1500 && !weakWarned) {
                    weakWarned = true
                    ui.post {
                        toast(if (saver()) "Mạng đang yếu — đã bật tiết kiệm dữ liệu cho mượt" else "Mạng đang yếu — bật 🍃 Tiết kiệm dữ liệu trong menu cho mượt hơn")
                    }
                }
            }
        }
        try { cm.registerDefaultNetworkCallback(cb); netCallback = cb } catch (e: Exception) { }
    }

    override fun onDestroy() {
        netCallback?.let {
            try { (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(it) } catch (e: Exception) { }
        }
        super.onDestroy()
    }

    private fun errorPage(url: String, code: Int): String {
        val (title, msg) = when (code) {
            WebRequestError.ERROR_OFFLINE -> "Không có mạng" to "Máy đang mất kết nối. Có mạng lại là trang tự tải lại."
            WebRequestError.ERROR_UNKNOWN_HOST -> "Không tìm thấy trang" to "Có thể mạng yếu hoặc nhà mạng chặn. Thử bật ⚡ 1.1.1.1 ở thanh dưới."
            WebRequestError.ERROR_NET_TIMEOUT -> "Mạng quá chậm" to "Trang phản hồi lâu quá. Thử lại, hoặc bật 📄 Mạng rất yếu trong menu."
            WebRequestError.ERROR_CONNECTION_REFUSED -> "Trang không phản hồi" to "Máy chủ của trang đang lỗi hoặc bị chặn."
            else -> "Không tải được trang" to "Mạng chập chờn. Có mạng ổn định lại là trang tự tải lại."
        }
        val safe = android.text.TextUtils.htmlEncode(url)
        val html = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;font-family:system-ui,sans-serif;
background:#141C3D;color:#EEF3FA;text-align:center}div{padding:24px;max-width:420px}.i{font-size:64px}h1{font-size:22px;margin:10px 0}
p{color:#9FB3D9;line-height:1.5}a{display:inline-block;margin-top:14px;padding:12px 28px;border-radius:24px;background:#5EC8FF;
color:#0B1026;font-weight:700;text-decoration:none}small{display:block;margin-top:18px;color:#56658C;word-break:break-all}</style></head>
<body><div><div class="i">🐺📶</div><h1>$title</h1><p>$msg</p><a href="$safe">Thử lại</a><small>$safe</small></div></body></html>"""
        return "data:text/html;base64," + android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_FILE) return
        val (prompt, res) = pendingFile ?: return
        pendingFile = null
        if (resultCode != RESULT_OK || data == null) { res.complete(prompt.dismiss()); return }
        val uris = mutableListOf<Uri>()
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        when {
            uris.isEmpty() -> res.complete(prompt.dismiss())
            prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE -> res.complete(prompt.confirm(this, uris.toTypedArray()))
            else -> res.complete(prompt.confirm(this, uris[0]))
        }
    }

    private fun saveTabs() {
        prefs.edit()
            .putString("tabs", tabs.filter { !it.incognito }.joinToString("\n") { it.url.ifBlank { homeUrl() } })
            .putInt("cur", tabs.filter { !it.incognito }.indexOf(current).coerceAtLeast(0))
            .commit()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val tab = current
        when {
            fullscreen -> tab?.session?.exitFullScreen()
            tab != null && tab.canGoBack -> tab.session.goBack()
            tabs.size > 1 && tab != null -> closeTab(tab)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun intentUrl(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_WEB_SEARCH) {
            val q = intent.getStringExtra("query") ?: return null
            return searchUrl(q)
        }
        return intent.dataString?.takeIf { it.startsWith("http") }
    }

    // ------------------------------------------------------------------ tien ich vuot video

    private fun installGestureExtension(rt: GeckoRuntime) {
        if (gestureExt != null) return
        rt.webExtensionController.ensureBuiltIn(EXT_URL, EXT_ID).accept({ ext ->
            gestureExt = ext
            ext?.setMessageDelegate(bgDelegate, NATIVE_APP)
            tabs.forEach { attachExtension(it.session) }
        }, { e ->
            Log.e(TAG, "Khong cai duoc tien ich vuot video", e)
        })
    }

    private fun attachExtension(session: GeckoSession) {
        val ext = gestureExt ?: return
        session.webExtensionController.setMessageDelegate(ext, messageDelegate, NATIVE_APP)
    }

    private val messageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            ports.add(port)
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onDisconnect(port: WebExtension.Port) { ports.remove(port) }
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val m = message as? JSONObject ?: return
                    if (m.optString("t") == "state" && port.sender.session === current?.session) {
                        val d = m.optDouble("d", -1.0)
                        if (d > 0) videoStateCache = Pair(m.optDouble("c", 0.0), d)
                    }
                }
            })
            val r = prefs.getFloat("rate", 1f)
            if (r != 1f) port.postMessage(JSONObject().put("t", "rate").put("v", r.toDouble()))
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender
        ): GeckoResult<Any>? {
            val msg = message as? JSONObject ?: return null
            val reply = JSONObject()
            try {
                when (msg.optString("t")) {
                    "cfg" -> {
                        reply.put("enabled", prefs.getBoolean("gestures", true))
                        reply.put("dtap", prefs.getBoolean("doubleTap", true))
                        reply.put("vinline", prefs.getBoolean("vertInline", true))
                        reply.put("saver", saver())
                    }
                    "vol" -> {
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        if (msg.has("set")) {
                            val v = msg.getInt("set").coerceIn(0, max)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        }
                        reply.put("cur", audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                        reply.put("max", max)
                    }
                    "bri" -> {
                        if (msg.has("set")) {
                            val v = msg.getDouble("set").toFloat().coerceIn(0.01f, 1f)
                            val lp = window.attributes
                            lp.screenBrightness = v
                            window.attributes = lp
                        }
                        reply.put("v", currentBrightness().toDouble())
                    }
                    "hud" -> showHud(
                        msg.optString("text"),
                        msg.optString("sub", ""),
                        msg.optInt("pct", -1)
                    )
                    "pos" -> {
                        if (sender.session?.settings?.usePrivateMode != true) savePos(msg.optString("k"), msg.optDouble("c"), msg.optDouble("d"))
                    }
                    "getpos" -> reply.put("c", getPos(msg.optString("k")))
                    "hudHide" -> {
                        ui.removeCallbacks(hideHud)
                        ui.postDelayed(hideHud, msg.optLong("delay", 500))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Loi xu ly tin nhan vuot video", e)
            }
            return GeckoResult.fromValue<Any>(reply)
        }
    }

    private fun currentBrightness(): Float {
        val w = window.attributes.screenBrightness
        if (w >= 0f) return w
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) { 0.5f }.coerceIn(0.01f, 1f)
    }

    private fun showHud(text: String, sub: String, pct: Int) {
        ui.removeCallbacks(hideHud)
        hudText.text = text
        hudSub.text = sub
        hudSub.visibility = if (sub.isBlank()) View.GONE else View.VISIBLE
        if (pct in 0..100) {
            hudBar.progress = pct
            hudBar.visibility = View.VISIBLE
        } else hudBar.visibility = View.GONE
        hud.visibility = View.VISIBLE
        ui.postDelayed(hideHud, 2500)
    }

    // ------------------------------------------------------------------ tab

    private fun createSession(incognito: Boolean = false): GeckoSession {
        val desktop = prefs.getBoolean("desktop", false)
        return GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(incognito)
                .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build()
        )
    }

    private fun newTab(url: String?, select: Boolean = true, incognito: Boolean = false): Tab {
        val tab = Tab(createSession(incognito), incognito)
        setupTab(tab)
        tab.session.open(runtime!!)
        tabs.add(tab)
        if (url != null) {
            tab.url = url
            tab.session.loadUri(url)
        }
        if (select) selectTab(tab) else updateTabCount()
        return tab
    }

    private fun setupTab(tab: Tab) {
        val s = tab.session
        attachExtension(s)

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canGoBack = canGoBack }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tab.canGoForward = canGoForward }
            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                if (uri == null || error.category != WebRequestError.ERROR_CATEGORY_NETWORK) return null
                tab.errorUrl = uri
                return GeckoResult.fromValue(errorPage(uri, error.code))
            }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // Trang mo cua so moi -> mo thanh tab moi (Gecko tu open session nay)
                val t = Tab(createSession(tab.incognito), tab.incognito)
                t.url = uri
                setupTab(t)
                tabs.add(t)
                // Gecko se tu mo session nay. Doi no mo xong roi moi chuyen (truoc day chuyen qua som -> vang app)
                if (prefs.getBoolean("popupBg", true)) {
                    ui.post { updateTabCount(); toast("Trang vừa mở thêm 1 tab (để ở nền, xem trong nút Tab)") }
                } else waitOpenThenSelect(t, 0)
                return GeckoResult.fromValue(t.session)
            }
        }

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (url.startsWith("data:")) return
                if (!url.startsWith("data:")) tab.errorUrl = null
                tab.url = url
                tab.progress = 5
                if (tab === current) { showUrl(tab); showProgress(tab) }
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
                if (tab === current) showProgress(tab)
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
                if (tab === current) showProgress(tab)
            }
        }

        s.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onHistoryStateChange(session: GeckoSession, historyList: GeckoSession.HistoryDelegate.HistoryList) {
                val i = historyList.currentIndex
                if (i in historyList.indices && !historyList[i].uri.startsWith("data:")) {
                    tab.url = historyList[i].uri
                    if (tab === current) showUrl(tab)
                    if (!tab.incognito) Store.addHistory(prefs, historyList[i].title, historyList[i].uri)
                }
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title?.takeIf { it.isNotBlank() } ?: tab.url
            }
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (tab === current) setFullscreen(fullScreen)
            }
            override fun onCloseRequest(session: GeckoSession) {
                closeTab(tab)
            }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                download(response)
            }
            // Trang bi loi nang (tien trinh trang web chet) -> mo lai trang, khong de vang app
            override fun onCrash(session: GeckoSession) = reviveTab(tab, "Trang vừa bị lỗi, em đã tải lại")
            override fun onKill(session: GeckoSession) = reviveTab(tab, "Máy thiếu RAM nên trang bị đóng, em đã tải lại")
        }

        s.promptDelegate = promptDelegate

        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession, perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int>? {
                val allow = when (perm.permission) {
                    // che do mang rat yeu: khong cho video quang cao / video tat tieng tu chay
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE -> !lite()
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS -> true
                    else -> false
                }
                return GeckoResult.fromValue(
                    if (allow) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                    else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                )
            }
        }

        s.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) { tab.media = mediaSession }
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                tab.media = null; tab.mediaPlaying = false
                if (MediaService.media === mediaSession) MediaService.stop(this@MainActivity)
            }
            override fun onMetadata(session: GeckoSession, mediaSession: MediaSession, meta: MediaSession.Metadata) {
                if (MediaService.media === mediaSession) {
                    MediaService.title = meta.title ?: tab.title
                    MediaService.update(this@MainActivity)
                }
            }
            override fun onPositionState(session: GeckoSession, mediaSession: MediaSession, state: MediaSession.PositionState) {
                tab.posState = state; tab.posTime = SystemClock.elapsedRealtime()
            }
            override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
                if (meta != null) { tab.videoW = meta.width; tab.videoH = meta.height }
            }
            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                tab.media = mediaSession; tab.mediaPlaying = true
                if (prefs.getBoolean("bgPlay", true)) {
                    askNotificationPermission()
                    MediaService.media = mediaSession
                    MediaService.title = tab.title
                    MediaService.playing = true
                    MediaService.update(this@MainActivity)
                }
            }
            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                tab.mediaPlaying = false
                if (MediaService.media === mediaSession) {
                    MediaService.playing = false
                    MediaService.update(this@MainActivity)
                }
            }
            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                tab.mediaPlaying = false
                if (MediaService.media === mediaSession) MediaService.stop(this@MainActivity)
            }
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNoti", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("askedNoti", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 77)
        }
    }

    private fun reviveTab(tab: Tab, msg: String) {
        ui.post {
            try {
                if (tab.session.isOpen) tab.session.close()
                if (tab === current) {
                    tab.session.open(runtime!!)
                    attachExtension(tab.session)
                    tab.session.loadUri(tab.url.ifBlank { homeUrl() })
                    toast(msg)
                } else tab.sleeping = true
            } catch (e: Exception) {
                Log.w(TAG, "Khong hoi phuc duoc tab", e)
                tab.sleeping = true
            }
        }
    }

    private fun waitOpenThenSelect(t: Tab, tries: Int) {
        ui.postDelayed({
            if (!tabs.contains(t)) return@postDelayed
            if (t.session.isOpen || tries >= 40) selectTab(t) else waitOpenThenSelect(t, tries + 1)
        }, 50)
    }

    private fun selectTab(tab: Tab) {
        if (current === tab && geckoView.session === tab.session) return
        current?.session?.setActive(false)
        current?.lastUsed = System.currentTimeMillis()
        geckoView.releaseSession()
        current = tab
        tab.lastUsed = System.currentTimeMillis()
        if (tab.sleeping || !tab.session.isOpen) {
            try {
                if (!tab.session.isOpen) tab.session.open(runtime!!)
                attachExtension(tab.session)
                tab.session.loadUri(tab.url.ifBlank { homeUrl() })
            } catch (e: Exception) { Log.w(TAG, "Loi mo lai tab", e) }
            tab.sleeping = false
        }
        toolbar.setBackgroundColor(if (tab.incognito) 0xFF3B2A5C.toInt() else getColor(R.color.husky_bar))
        geckoView.setSession(tab.session)
        tab.session.setActive(true)
        showUrl(tab)
        showProgress(tab)
        updateTabCount()
    }

    private fun closeTab(tab: Tab) {
        val idx = tabs.indexOf(tab)
        if (idx < 0) return
        tabs.removeAt(idx)
        if (tab === current) {
            geckoView.releaseSession()
            current = null
            if (fullscreen) setFullscreen(false)
        }
        if (tab.session.isOpen) tab.session.close()
        if (MediaService.media === tab.media && tab.media != null) MediaService.stop(this)
        if (tabs.isEmpty()) newTab(homeUrl())
        else if (current == null) selectTab(tabs[(idx - 1).coerceAtLeast(0)])
        else updateTabCount()
    }

    private fun updateTabCount() {
        btnTabs.text = (if (tabs.size > 99) ":D" else tabs.size.toString()) + "\nTab"
    }

    private fun showUrl(tab: Tab) {
        if (!urlBar.hasFocus()) urlBar.setText(if (tab.url.startsWith("moz-extension:")) "" else tab.url)
    }

    private fun showProgress(tab: Tab) {
        progressBar.progress = tab.progress
        progressBar.visibility = if (tab.progress in 1..99 && !fullscreen) View.VISIBLE else View.GONE
    }

    private fun showTabs() {
        val names = tabs.map {
            (if (it === current) "● " else "") + (if (it.incognito) "🕶 " else "") +
                (if (it.sleeping) "💤 " else "") + it.title.ifBlank { it.url }
        }.toMutableList()
        names.add("＋ Tab mới")
        AlertDialog.Builder(this)
            .setTitle("Các tab (${tabs.size})")
            .setItems(names.toTypedArray()) { _, which ->
                if (which == tabs.size) newTab(homeUrl()) else selectTab(tabs[which])
            }
            .setNeutralButton("Đóng tab này") { _, _ -> current?.let { closeTab(it) } }
            .setNegativeButton("Đóng tất cả") { _, _ ->
                tabs.toList().forEach { closeTab(it) }
            }
            .show()
    }

    // ------------------------------------------------------------------ dieu huong

    private fun searchUrl(q: String) = "https://www.google.com/search?q=" + Uri.encode(q)

    private fun loadInput(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val url = when {
            text.contains("://") || text.startsWith("about:") -> text
            !text.contains(' ') && text.contains('.') -> "https://$text"
            else -> searchUrl(text)
        }
        val tab = current ?: newTab(null)
        tab.session.loadUri(url)
        urlBar.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
        geckoView.requestFocus()
    }

    private fun showMenu(anchor: View) {
        val t = current
        val m = PopupMenu(this, anchor)
        fun item(id: Int, title: String) = m.menu.add(0, id, id, title)
        fun check(id: Int, title: String, key: String, def: Boolean) =
            item(id, title).apply { isCheckable = true; isChecked = prefs.getBoolean(key, def) }
        val starred = t != null && Store.isBookmarked(prefs, t.url)
        item(1, if (starred) "★  Bỏ dấu trang này" else "☆  Lưu dấu trang")
        item(2, "📑  Dấu trang")
        item(3, "🕘  Lịch sử")
        item(4, "＋  Tab mới")
        item(5, "🕶  Tab ẩn danh mới")
        item(6, "⏩  Tốc độ phát (${fmtRate(prefs.getFloat("rate", 1f))})")
        item(19, if (sleepAt > 0) "⏲  Hẹn giờ tắt phim (còn ${((sleepAt - System.currentTimeMillis()) / 60000 + 1)} phút)" else "⏲  Hẹn giờ tắt phim")
        check(20, "🍃  Tiết kiệm dữ liệu (mạng yếu)", "saver", true)
        check(21, "📄  Mạng rất yếu: không tải ảnh", "lite", false)
        check(22, "🚫  Tab trang tự mở: để ở nền", "popupBg", true)
        check(7, "🌙  Chế độ tối cho web", "darkWeb", false)
        check(8, "📺  Video nổi khi thoát ra", "pip", true)
        check(9, "🎧  Phát tiếp khi tắt màn hình", "bgPlay", true)
        check(10, "🔒  Tự khóa bằng sáo sau 1 phút", "autolock", true)
        check(11, "🖥  Chế độ máy tính", "desktop", false)
        check(12, "👆  Vuốt video", "gestures", true)
        check(13, "↕  Vuốt dọc cả khi chưa toàn màn hình", "vertInline", true)
        check(14, "⏪  Chạm đúp tua 10 giây", "doubleTap", true)
        item(15, "🎵  Đổi bài mở khóa")
        item(16, "❔  Hướng dẫn vuốt")
        item(17, "ℹ  Giới thiệu (bản $versionName)")
        item(18, "⏻  Thoát app")
        fun flip(key: String, def: Boolean): Boolean {
            val on = !prefs.getBoolean(key, def); prefs.edit().putBoolean(key, on).apply(); return on
        }
        m.setOnMenuItemClickListener { mi ->
            val s = t?.session
            when (mi.itemId) {
                1 -> if (t != null) {
                    val added = Store.toggleBookmark(prefs, t.title, t.url)
                    toast(if (added) "Đã lưu dấu trang" else "Đã bỏ dấu trang")
                }
                2 -> showList("Dấu trang", Store.bookmarks(prefs), { Store.removeBookmark(prefs, it) }, null)
                3 -> showList("Lịch sử", Store.history(prefs), { Store.removeHistory(prefs, it) }) {
                    Store.clearHistory(prefs); toast("Đã xóa lịch sử")
                }
                4 -> newTab(homeUrl())
                5 -> { newTab(homeUrl(), incognito = true); toast("Tab ẩn danh: không lưu lịch sử, cookie") }
                6 -> pickRate()
                7 -> {
                    val on = flip("darkWeb", false)
                    runtime?.settings?.setPreferredColorScheme(
                        if (on) GeckoRuntimeSettings.COLOR_SCHEME_DARK else GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
                    )
                    syncDark(runtime!!, showToast = true)
                }
                8 -> toast(if (flip("pip", true)) "Đang xem phim toàn màn hình mà thoát ra sẽ thành video nổi" else "Đã tắt video nổi")
                9 -> {
                    val on = flip("bgPlay", true)
                    if (!on) MediaService.stop(this)
                    toast(if (on) "Phim/nhạc phát tiếp khi tắt màn hình" else "Đã tắt phát nền")
                }
                10 -> toast(if (flip("autolock", true)) "Rời app quá 1 phút sẽ phải thổi sáo lại" else "Đã tắt tự khóa")
                11 -> {
                    val on = flip("desktop", false)
                    tabs.forEach {
                        it.session.settings.setUserAgentMode(if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                        it.session.settings.setViewportMode(if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                    }
                    s?.reload()
                }
                12 -> { toast(if (flip("gestures", true)) "Đã bật vuốt video" else "Đã tắt vuốt video"); s?.reload() }
                13 -> { toast(if (flip("vertInline", true)) "Vuốt dọc trên video ở mọi lúc" else "Vuốt dọc chỉ khi toàn màn hình"); s?.reload() }
                14 -> { flip("doubleTap", true); s?.reload() }
                15 -> {
                    internalNav = true
                    startActivity(Intent(this, OcarinaActivity::class.java).putExtra(OcarinaActivity.EXTRA_RECORD, true))
                }
                16 -> AlertDialog.Builder(this)
                    .setTitle("Vuốt trên video")
                    .setMessage(
                        "• Vuốt ngang: tua tới / lùi (thả tay mới nhảy)\n" +
                        "• Vuốt lên / xuống nửa phải: tăng / giảm âm lượng\n" +
                        "• Vuốt lên / xuống nửa trái: tăng / giảm độ sáng\n" +
                        "• Chạm đúp bên trái / phải: lùi / tới 10 giây (chạm thêm để cộng dồn)\n" +
                        "• Nhấn giữ: tua nhanh 2×, thả ra trở lại bình thường\n\n" +
                        "Muốn cuộn trang thì vuốt ở chỗ không có video."
                    )
                    .setPositiveButton("OK", null)
                    .show()
                17 -> showAbout()
                19 -> pickSleep()
                22 -> toast(if (flip("popupBg", true)) "Tab trang tự mở sẽ nằm ở nền, không tự nhảy sang" else "Tab trang tự mở sẽ tự chuyển sang")
                20 -> {
                    val on = flip("saver", true)
                    pushNetCfg()
                    toast(if (on) "Bật tiết kiệm dữ liệu: trang nhẹ hơn, tab rảnh 3 phút tự ngủ" else "Đã tắt tiết kiệm dữ liệu")
                }
                21 -> {
                    val on = flip("lite", false)
                    pushNetCfg()
                    toast(if (on) "Chế độ siêu nhẹ: không tải ảnh, phông chữ, video tự chạy" else "Đã tắt chế độ siêu nhẹ")
                    s?.reload()
                }
                18 -> exitApp()
            }
            true
        }
        m.show()
    }

    // ------------------------------------------------------------------ lop vuot video toan man hinh

    private fun currentPorts() = ports.filter { it.sender.session === current?.session }

    private fun postAll(msg: JSONObject) = currentPorts().forEach { try { it.postMessage(msg) } catch (e: Exception) { } }

    private fun mediaNow(): Pair<Double, Double>? {
        val t = current ?: return null
        val st = t.posState ?: return null
        if (st.duration <= 0) return null
        val pos = if (t.mediaPlaying) st.position + (SystemClock.elapsedRealtime() - t.posTime) / 1000.0 * st.playbackRate else st.position
        return Pair(pos.coerceIn(0.0, st.duration), st.duration)
    }

    private fun setupGestureLayer() {
        val parent = geckoView.parent as FrameLayout
        gestureLayer = VideoGestureLayer(this, object : VideoGestureLayer.Host {
            override fun forwardTouch(ev: MotionEvent) { geckoView.dispatchTouchEvent(ev) }
            override fun volume() = Pair(audio.getStreamVolume(AudioManager.STREAM_MUSIC), audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            override fun setVolume(v: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
            override fun brightness() = currentBrightness()
            override fun setBrightness(v: Float) {
                val lp = window.attributes; lp.screenBrightness = v; window.attributes = lp
            }
            override fun requestVideoState() {
                videoStateCache = null
                postAll(JSONObject().put("t", "state"))
            }
            override fun videoState() = videoStateCache ?: mediaNow()
            override fun seekTo(sec: Double) {
                postAll(JSONObject().put("t", "seekTo").put("v", sec))
                if (currentPorts().isEmpty()) current?.media?.seekTo(sec, true)
            }
            override fun seekBy(sec: Double) {
                if (currentPorts().isNotEmpty()) postAll(JSONObject().put("t", "seekBy").put("s", sec))
                else mediaNow()?.let { current?.media?.seekTo((it.first + sec).coerceIn(0.0, it.second), true) }
            }
            override fun hold2x(on: Boolean) { postAll(JSONObject().put("t", "hold").put("on", on)) }
            override fun hud(text: String, sub: String, pct: Int) = showHud(text, sub, pct)
            override fun hudHide(delay: Long) { ui.removeCallbacks(hideHud); ui.postDelayed(hideHud, delay) }
            override fun onAnyTouch() = showSkip()
        })
        gestureLayer.visibility = View.GONE
        parent.addView(gestureLayer, parent.indexOfChild(geckoView) + 1, FrameLayout.LayoutParams(-1, -1))

        val dp = resources.displayMetrics.density
        skipBtn = TextView(this).apply {
            text = "⏭  +85s"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            setPadding((16 * dp).toInt(), (9 * dp).toInt(), (16 * dp).toInt(), (9 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 22 * dp; setColor(0x99000000.toInt()); setStroke((1 * dp).toInt(), 0x66FFFFFF)
            }
            visibility = View.GONE
            setOnClickListener {
                if (currentPorts().isNotEmpty()) postAll(JSONObject().put("t", "seekBy").put("s", 85))
                else mediaNow()?.let { m -> current?.media?.seekTo((m.first + 85).coerceIn(0.0, m.second), true) }
                showHud("⏭ +85 giây", "Bỏ qua đoạn mở đầu", -1)
                ui.removeCallbacks(hideHud); ui.postDelayed(hideHud, 900)
                showSkip()
            }
        }
        parent.addView(skipBtn, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
            rightMargin = (24 * dp).toInt(); bottomMargin = (70 * dp).toInt()
        })
        // nut xoay man hinh (ngang / doc / tu xoay) khi xem toan man hinh
        rotateBtn = TextView(this).apply {
            text = ORIENT_ICONS[prefs.getInt("fsOrient", 0).coerceIn(0, 2)]
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            setPadding((14 * dp).toInt(), (9 * dp).toInt(), (14 * dp).toInt(), (9 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 22 * dp; setColor(0x99000000.toInt()); setStroke((1 * dp).toInt(), 0x66FFFFFF)
            }
            visibility = View.GONE
            setOnClickListener {
                val next = (prefs.getInt("fsOrient", 0) + 1) % 3
                prefs.edit().putInt("fsOrient", next).apply()
                text = ORIENT_ICONS[next]
                if (fullscreen) requestedOrientation = fsOrientation()
                showHud(ORIENT_ICONS[next].substringBefore(' '), ORIENT_NAMES[next], -1)
                ui.removeCallbacks(hideHud); ui.postDelayed(hideHud, 900)
                showSkip()
            }
        }
        parent.addView(rotateBtn, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.END).apply {
            rightMargin = (24 * dp).toInt(); topMargin = (24 * dp).toInt()
        })
        hud.bringToFront()
    }

    private fun showSkip() {
        if (!fullscreen) return
        for (b in arrayOf(skipBtn, rotateBtn)) {
            b.animate().cancel()
            b.alpha = 1f
            b.visibility = View.VISIBLE
        }
        skipBtn.removeCallbacks(hideSkip)
        skipBtn.postDelayed(hideSkip, 4000)
    }

    // ------------------------------------------------------------------ xem tiep cho dang do

    private fun savePos(key: String, cur: Double, dur: Double) {
        if (key.isBlank()) return
        val o = try { JSONObject(prefs.getString("positions", "{}")!!) } catch (e: Exception) { JSONObject() }
        if (cur < 30 || cur > dur - 30) o.remove(key)
        else o.put(key, JSONObject().put("c", cur).put("t", System.currentTimeMillis()))
        if (o.length() > 200) {
            // bo bot cac phim cu nhat
            val keys = o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("t") ?: 0L }
            keys.take(o.length() - 200).forEach { o.remove(it) }
        }
        prefs.edit().putString("positions", o.toString()).apply()
    }

    private fun getPos(key: String): Double = try {
        JSONObject(prefs.getString("positions", "{}")!!).optJSONObject(key)?.optDouble("c", 0.0) ?: 0.0
    } catch (e: Exception) { 0.0 }

    // ------------------------------------------------------------------ hen gio tat phim

    private fun pickSleep() {
        val mins = intArrayOf(15, 30, 45, 60, 90, 120)
        val labels = mins.map { "$it phút" }.toMutableList()
        if (sleepAt > 0) labels.add(0, "Hủy hẹn giờ")
        AlertDialog.Builder(this)
            .setTitle("Hẹn giờ tắt phim")
            .setItems(labels.toTypedArray()) { _, i ->
                ui.removeCallbacks(sleepRun)
                val idx = if (sleepAt > 0) i - 1 else i
                if (idx < 0) { sleepAt = 0; toast("Đã hủy hẹn giờ"); return@setItems }
                sleepAt = System.currentTimeMillis() + mins[idx] * 60_000L
                ui.postDelayed(sleepRun, mins[idx] * 60_000L)
                toast("Phim sẽ tự dừng sau ${mins[idx]} phút")
            }
            .show()
    }

    private fun sleepNow() {
        sleepAt = 0
        val msg = JSONObject().put("t", "pauseAll")
        ports.toList().forEach { try { it.postMessage(msg) } catch (e: Exception) { } }
        tabs.forEach { it.media?.pause() }
        MediaService.media?.pause()
        toast("Hết giờ hẹn — đã dừng phim. Ngủ ngon nha anh 🌙")
    }

    private fun fmtRate(r: Float) = (if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()) + "×"

    private fun pickRate() {
        val rates = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
        val cur = prefs.getFloat("rate", 1f)
        AlertDialog.Builder(this)
            .setTitle("Tốc độ phát video")
            .setSingleChoiceItems(rates.map { fmtRate(it) }.toTypedArray(), rates.indexOfFirst { it == cur }) { d, i ->
                prefs.edit().putFloat("rate", rates[i]).apply()
                val msg = JSONObject().put("t", "rate").put("v", rates[i].toDouble())
                ports.toList().forEach { try { it.postMessage(msg) } catch (e: Exception) { } }
                toast("Tốc độ " + fmtRate(rates[i]))
                d.dismiss()
            }
            .show()
    }

    private fun showList(title: String, list: List<Store.Item>, remove: (String) -> Unit, clearAll: (() -> Unit)?) {
        if (list.isEmpty()) { toast("$title đang trống"); return }
        val labels = list.map { it.title + "\n" + it.url }.toTypedArray()
        val b = AlertDialog.Builder(this)
            .setTitle("$title (${list.size}) — giữ để xóa")
            .setItems(labels) { _, i -> (current ?: newTab(null)).session.loadUri(list[i].url) }
            .setNegativeButton("Đóng", null)
        if (clearAll != null) b.setNeutralButton("Xóa hết") { _, _ -> clearAll() }
        val d = b.show()
        d.listView?.setOnItemLongClickListener { _, _, i, _ ->
            remove(list[i].url)
            toast("Đã xóa")
            d.dismiss()
            true
        }
    }

    // ------------------------------------------------------------------ che do toi (Dark Reader)

    private fun syncDark(rt: GeckoRuntime, showToast: Boolean) {
        if (darkBusy) return
        val want = prefs.getBoolean("darkWeb", false)
        val ctl = rt.webExtensionController
        darkBusy = true
        ctl.list().accept({ list ->
            val found = list?.firstOrNull { it.id == DARK_ID }
            when {
                want && found == null -> {
                    if (showToast) toast("Đang tải chế độ tối…")
                    ctl.install(DARK_URL).accept({
                        darkBusy = false
                        if (showToast) { toast("Đã bật chế độ tối cho web"); current?.session?.reload() }
                    }, { e ->
                        darkBusy = false
                        Log.e(TAG, "Khong cai duoc Dark Reader", e)
                        if (showToast) toast("Chưa tải được chế độ tối, kiểm tra mạng rồi bật lại nha")
                    })
                }
                found != null && found.metaData.enabled != want -> {
                    val r = if (want) ctl.enable(found, WebExtensionController.EnableSource.USER)
                            else ctl.disable(found, WebExtensionController.EnableSource.USER)
                    r.accept({
                        darkBusy = false
                        if (showToast) { toast(if (want) "Đã bật chế độ tối cho web" else "Đã tắt chế độ tối"); current?.session?.reload() }
                    }, { darkBusy = false })
                }
                else -> {
                    darkBusy = false
                    if (showToast) current?.session?.reload()
                }
            }
        }, { darkBusy = false })
    }

    private fun showAbout() {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(48, 40, 48, 10)
        }
        val size = (resources.displayMetrics.density * 180).toInt()
        box.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.vta_studio_logo)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, 36f)
                }
            }
        }, android.widget.LinearLayout.LayoutParams(size, size))
        box.addView(TextView(this).apply {
            text = "Husky Browser — bản $versionName\n\nTrình duyệt riêng của Võ Thái Anh\n© VTA Studio\n\nLõi Firefox (GeckoView) · vuốt video · chặn quảng cáo (uBlock Origin) · DNS 1.1.1.1"
            gravity = android.view.Gravity.CENTER
            textSize = 15f
            setPadding(0, 30, 0, 0)
        })
        AlertDialog.Builder(this).setView(box).setPositiveButton("OK", null).show()
    }

    // ------------------------------------------------------------------ chan quang cao (uBlock Origin)

    private fun syncAdblock(rt: GeckoRuntime, showToast: Boolean) {
        if (uboBusy) return
        val want = prefs.getBoolean("adblock", true)
        val ctl = rt.webExtensionController
        uboBusy = true
        updateBottomBar()
        ctl.list().accept({ list ->
            val found = list?.firstOrNull { it.id == UBO_ID }
            ubo = found
            when {
                want && found == null -> {
                    if (showToast) toast("Đang tải bộ chặn quảng cáo…")
                    ctl.install(UBO_URL).accept({ ext ->
                        ubo = ext
                        doneAdblock(showToast, "Đã bật chặn quảng cáo")
                    }, { e ->
                        Log.e(TAG, "Khong cai duoc uBlock", e)
                        doneAdblock(showToast, "Chưa tải được bộ chặn quảng cáo, kiểm tra mạng rồi bấm lại nha")
                    })
                }
                found != null && found.metaData.enabled != want -> {
                    val r = if (want) ctl.enable(found, WebExtensionController.EnableSource.USER)
                            else ctl.disable(found, WebExtensionController.EnableSource.USER)
                    r.accept({ ext ->
                        ubo = ext
                        doneAdblock(showToast, if (want) "Đã bật chặn quảng cáo" else "Đã tắt chặn quảng cáo")
                    }, { e ->
                        Log.e(TAG, "Loi bat/tat uBlock", e)
                        doneAdblock(showToast, "Lỗi bật/tắt chặn quảng cáo")
                    })
                }
                else -> doneAdblock(showToast, if (want) "Đã bật chặn quảng cáo" else "Đã tắt chặn quảng cáo")
            }
        }, { e ->
            Log.e(TAG, "Loi doc danh sach tien ich", e)
            doneAdblock(false, "")
        })
    }

    private fun doneAdblock(showToast: Boolean, msg: String) {
        uboBusy = false
        updateBottomBar()
        if (showToast && msg.isNotEmpty()) {
            toast(msg)
            current?.session?.reload()
        }
    }

    private fun updateBottomBar() {
        val ad = prefs.getBoolean("adblock", true)
        btnAdblock.text = if (uboBusy) "⏳\nChặn QC" else "🛡\nChặn QC"
        btnAdblock.alpha = if (ad) 1f else 0.4f
        btnAdblock.setTextColor(if (ad) 0xFF5EC8FF.toInt() else 0xFFEEF3FA.toInt())
        val dns = prefs.getBoolean("dns1111", false)
        btnDns.alpha = if (dns) 1f else 0.4f
        btnDns.setTextColor(if (dns) 0xFFFFC94D.toInt() else 0xFFEEF3FA.toInt())
    }

    // ------------------------------------------------------------------ thoat app

    private fun exitApp() {
        MediaService.stop(this)
        // Thoat han: lan sau mo lai bat dau tu trang Google
        exiting = true
        prefs.edit().putString("tabs", "").putInt("cur", 0).commit()
        tabs.forEach { it.session.close() }
        tabs.clear()
        geckoView.releaseSession()
        current = null
        finishAndRemoveTask()
        ui.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
    }

    // ------------------------------------------------------------------ toan man hinh

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        toolbar.visibility = if (on) View.GONE else View.VISIBLE
        bottomBar.visibility = if (on) View.GONE else View.VISIBLE
        current?.let { showProgress(it) }
        gestureLayer.visibility = if (on && prefs.getBoolean("gestures", true)) View.VISIBLE else View.GONE
        if (on) showSkip() else {
            skipBtn.removeCallbacks(hideSkip); skipBtn.visibility = View.GONE; rotateBtn.visibility = View.GONE
        }
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            requestedOrientation = fsOrientation()
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            // tra do sang ve mac dinh cua may
            val lp = window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
        OcarinaActivity.immersive(this)
    }

    // ------------------------------------------------------------------ tai file

    private fun download(response: WebResponse) {
        try {
            val url = response.uri
            response.body?.close()
            if (!url.startsWith("http")) { toast("Không tải được file này"); return }
            val name = URLUtil.guessFileName(
                url,
                response.headers["Content-Disposition"] ?: response.headers["content-disposition"],
                response.headers["Content-Type"] ?: response.headers["content-type"]
            )
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            toast("Đang tải: $name")
        } catch (e: Exception) {
            toast("Lỗi tải file: ${e.message}")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------ hop thoai cua trang (alert, confirm, o chon)

    private val promptDelegate = object : PromptDelegate {
        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val res = GeckoResult<PromptDelegate.PromptResponse>()
            val types = prompt.mimeTypes?.filter { it.isNotBlank() && it.contains('/') } ?: emptyList()
            val intent = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = if (types.size == 1) types[0] else "*/*"
            if (types.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            if (prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            pendingFile = prompt to res
            internalNav = true
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent.createChooser(intent, "Chọn file"), REQ_FILE)
            } catch (e: Exception) {
                pendingFile = null
                return GeckoResult.fromValue(prompt.dismiss())
            }
            return res
        }

        override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val res = GeckoResult<PromptDelegate.PromptResponse>()
            var done = false
            val input = EditText(this@MainActivity).apply { setText(prompt.defaultValue ?: "") }
            AlertDialog.Builder(this@MainActivity)
                .setTitle(prompt.title)
                .setMessage(prompt.message)
                .setView(input)
                .setPositiveButton("OK") { _, _ -> done = true; res.complete(prompt.confirm(input.text.toString())) }
                .setNegativeButton("Hủy", null)
                .setOnDismissListener { if (!done) res.complete(prompt.dismiss()) }
                .show()
            return res
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val res = GeckoResult<PromptDelegate.PromptResponse>()
            AlertDialog.Builder(this@MainActivity)
                .setTitle(prompt.title)
                .setMessage(prompt.message)
                .setPositiveButton("OK", null)
                .setOnDismissListener { res.complete(prompt.dismiss()) }
                .show()
            return res
        }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            val res = GeckoResult<PromptDelegate.PromptResponse>()
            var done = false
            AlertDialog.Builder(this@MainActivity)
                .setTitle(prompt.title)
                .setMessage(prompt.message)
                .setPositiveButton("OK") { _, _ ->
                    done = true; res.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE))
                }
                .setNegativeButton("Hủy") { _, _ ->
                    done = true; res.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                }
                .setOnDismissListener { if (!done) res.complete(prompt.dismiss()) }
                .show()
            return res
        }

        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptDelegate.PromptResponse>? {
            // Lam phang nhom (optgroup) thanh 1 danh sach
            val flat = mutableListOf<PromptDelegate.ChoicePrompt.Choice>()
            fun add(list: Array<PromptDelegate.ChoicePrompt.Choice>?) {
                list?.forEach { c ->
                    if (c.items != null) add(c.items) else if (!c.separator && !c.disabled) flat.add(c)
                }
            }
            add(prompt.choices)
            if (flat.isEmpty()) return GeckoResult.fromValue(prompt.dismiss())
            val res = GeckoResult<PromptDelegate.PromptResponse>()
            var done = false
            val labels = flat.map { (if (it.selected) "✓ " else "") + it.label }.toTypedArray()
            AlertDialog.Builder(this@MainActivity)
                .setTitle(prompt.title ?: prompt.message)
                .setItems(labels) { _, which ->
                    done = true; res.complete(prompt.confirm(flat[which]))
                }
                .setOnDismissListener { if (!done) res.complete(prompt.dismiss()) }
                .show()
            return res
        }
    }
}
