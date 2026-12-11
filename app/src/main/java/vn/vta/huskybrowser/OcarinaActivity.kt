package vn.vta.huskybrowser

// Vo app: cay sao ocarina. Thoi dung bai mo khoa thi mo trinh duyet Husky Browser.
// Vo Thai Anh - VTA Studio

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class OcarinaActivity : Activity() {

    companion object {
        const val EXTRA_RECORD = "record"
        const val EXTRA_RELOCK = "relock"
        // Sao 12 lo tong Do trung (Alto C): La4 -> Mi6, chu am Do5
        const val HOLES = 12
        val FREQS = doubleArrayOf(440.00, 493.88, 523.25, 587.33, 659.25, 698.46, 783.99,
            880.00, 987.77, 1046.50, 1174.66, 1318.51)
        val NOTE_NAMES = arrayOf("La thấp", "Si thấp", "Đô", "Rê", "Mi", "Fa", "Son",
            "La", "Si", "Đô cao", "Rê cao", "Mi cao")
        // Bai mo khoa mac dinh (sang tac rieng): Re Mi Son La Son Mi
        const val DEFAULT_SONG = "3,4,6,7,6,4"
        const val SONG_KEY = "unlockSong12"
        // 4 kieu tieng: 0 = Am (gom), 1 = Tram, 2 = Trong, 3 = Sao truc (mac dinh)
        val TONE_NAMES = arrayOf("Ấm", "Trầm", "Trong", "Sáo trúc")
        const val DEFAULT_TONE = 3

        fun loadSong(ctx: Context): List<Int> =
            (ctx.getSharedPreferences("husky", Context.MODE_PRIVATE).getString(SONG_KEY, DEFAULT_SONG) ?: DEFAULT_SONG)
                .split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0 until HOLES }
                .ifEmpty { DEFAULT_SONG.split(',').map { it.toInt() } }

        fun immersive(a: Activity) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                a.window.attributes = a.window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                a.window.setDecorFitsSystemWindows(false)
                a.window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                a.window.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        }
    }

    private lateinit var view: OcarinaView
    private var sound: SoundPool? = null
    private val ids = IntArray(HOLES)
    private var chimeId = 0
    private val played = mutableListOf<Int>()
    private var recordMode = false
    private var relock = false
    private val ui = Handler(Looper.getMainLooper())
    private var unlocking = false
    private val clearRun = Runnable { if (!recordMode) { played.clear(); view.fadeNotes() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recordMode = intent.getBooleanExtra(EXTRA_RECORD, false)
        relock = intent.getBooleanExtra(EXTRA_RELOCK, false)
        val root = FrameLayout(this)
        view = OcarinaView(this, recordMode) { onHole(it) }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))

        val toneBtn = Button(this).apply {
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFFFFE9A8.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 50f; setColor(0x33FFFFFF)
            }
            setPadding(36, 10, 36, 10)
            text = "♪ Tiếng: " + TONE_NAMES[tone()]
            setOnClickListener {
                val t = (tone() + 1) % TONE_NAMES.size
                getSharedPreferences("husky", Context.MODE_PRIVATE).edit().putInt("ocTone", t).apply()
                text = "♪ Tiếng: " + TONE_NAMES[t]
                sound?.release(); sound = null
                Thread { buildSounds() }.start()
            }
        }
        root.addView(toneBtn, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = (resources.displayMetrics.density * 36).toInt()
            rightMargin = (resources.displayMetrics.density * 14).toInt()
        })

        if (recordMode) {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun btn(t: String, color: Int, click: () -> Unit) = Button(this).apply {
                text = t
                setTextColor(Color.WHITE)
                textSize = 16f
                isAllCaps = false
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 60f; setColor(color)
                }
                setPadding(60, 20, 60, 20)
                setOnClickListener { click() }
            }
            val lp = LinearLayout.LayoutParams(-2, -2).apply { setMargins(24, 0, 24, 0) }
            bar.addView(btn("Xóa", 0xFF3A4568.toInt()) { played.clear(); view.setNotes(played) }, lp)
            bar.addView(btn("Lưu bài này", 0xFF2E9E6A.toInt()) { saveSong() }, lp)
            bar.addView(btn("Hủy", 0xFFD3182F.toInt()) { finish() }, lp)
            root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = 230 })
        }
        setContentView(root)
        immersive(this)
        Thread { buildSounds() }.start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Dang khoa thi nut Back chi dua app ra ngoai, khong lo trinh duyet
        if (relock) moveTaskToBack(true) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        sound?.release()
        sound = null
    }

    private fun onHole(i: Int) {
        if (unlocking) return
        sound?.play(ids[i], 1f, 1f, 1, 0, 1f)
        played.add(i)
        if (!recordMode && played.size > 16) played.removeAt(0)
        if (recordMode && played.size > 12) played.removeAt(0)
        view.setNotes(played)
        if (recordMode) return
        ui.removeCallbacks(clearRun)
        ui.postDelayed(clearRun, 2500)
        val song = loadSong(this)
        if (played.size >= song.size && played.takeLast(song.size) == song) unlock()
    }

    private fun unlock() {
        unlocking = true
        ui.removeCallbacks(clearRun)
        ui.postDelayed({ sound?.play(chimeId, 1f, 1f, 2, 0, 1f) }, 250)
        view.celebrate()
        ui.postDelayed({
            if (!relock) startActivity(Intent(this, MainActivity::class.java))
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            finish()
        }, 1500)
    }

    private fun saveSong() {
        if (played.size < 4) {
            Toast.makeText(this, "Thổi ít nhất 4 nốt nha anh", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences("husky", Context.MODE_PRIVATE).edit()
            .putString(SONG_KEY, played.joinToString(",")).apply()
        Toast.makeText(this, "Đã lưu bài mở khóa (${played.size} nốt): " +
            played.joinToString(" ") { NOTE_NAMES[it] }, Toast.LENGTH_LONG).show()
        finish()
    }

    // ------------------------------------------------------------------ am thanh sao (tu tong hop)

    private fun tone() = getSharedPreferences("husky", Context.MODE_PRIVATE).getInt("ocTone", DEFAULT_TONE).coerceIn(0, 3)

    private fun buildSounds() {
        val tn = tone()
        // hoa am cho tung kieu tieng
        val harm = when (tn) {
            0 -> doubleArrayOf(1.0, 0.30, 0.14, 0.06, 0.025)
            1 -> doubleArrayOf(1.0, 0.38, 0.20, 0.09, 0.04)
            3 -> doubleArrayOf(1.0, 0.42, 0.24, 0.13, 0.07, 0.035, 0.015)
            else -> doubleArrayOf(1.0, 0.035, 0.012)
        }
        val truc = tn == 3
        val mult = if (tn == 1) 0.5 else 1.0
        val sp = SoundPool.Builder().setMaxStreams(8).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        ).build()
        for (i in 0 until HOLES) {
            val f = File(cacheDir, "ocarina_v5_t${tn}_$i.wav")
            if (!f.exists()) writeWav(f, reverb(synth(doubleArrayOf(FREQS[i] * mult), if (truc) 1.3 else 1.1, harm = harm,
                chorus = tn == 0 || tn == 1, bamboo = truc)))
            ids[i] = sp.load(f.path, 1)
        }
        val c = File(cacheDir, "ocarina_v2_chime.wav")
        if (!c.exists()) writeWav(c, reverb(chime()))
        chimeId = sp.load(c.path, 1)
        runOnUiThread { if (isDestroyed) sp.release() else { sound?.release(); sound = sp } }
    }

    private val RATE = 44100

    // Tieng ocarina dat nung: gan nhu sin thuan (tieng rong, tron), hoi gio dau not,
    // rung nhe (vibrato) va tieng vang
    private fun synth(
        freqs: DoubleArray, seconds: Double, startAt: DoubleArray? = null,
        harm: DoubleArray = doubleArrayOf(1.0, 0.035, 0.012), chorus: Boolean = false,
        bamboo: Boolean = false
    ): ShortArray {
        // sao truc: nhieu hoi gio, vao not luyen tu duoi len, rung sau va mem hon
        val vibDelay = if (bamboo) 0.30 else 0.22
        val vibDepth = if (bamboo) 0.012 else 0.007
        val vibRate = if (bamboo) 5.8 else 5.4
        val hsum = harm.sum()
        val n = (RATE * seconds).toInt()
        val out = DoubleArray(n)
        val rnd = Random(11)
        freqs.forEachIndexed { k, freq ->
            val st = startAt?.get(k) ?: 0.0
            val s0 = (st * RATE).toInt()
            val len = seconds - st
            var phase = 0.0
            var phase2 = 0.0
            var noiseLp = 0.0
            for (j in s0 until n) {
                val t = (j - s0).toDouble() / RATE
                val vibAmt = if (t > vibDelay) min(1.0, (t - vibDelay) * 2.5) else 0.0
                val scoop = if (bamboo) 1 - 0.035 * exp(-t * 28) else 1.0
                val vib = scoop * (1 + vibDepth * vibAmt * sin(2 * PI * vibRate * t))
                phase += 2 * PI * freq * vib / RATE
                phase2 += 2 * PI * freq * 1.0025 * vib / RATE
                var tone = 0.0
                for (h in harm.indices) tone += harm[h] * sin((h + 1) * phase)
                if (chorus) {
                    // giong thu 2 lech rat nhe -> tieng day, am nhu sao gom
                    var t2 = 0.0
                    for (h in harm.indices) t2 += harm[h] * sin((h + 1) * phase2)
                    tone = (tone + 0.6 * t2) / 1.6
                }
                tone /= hsum * 0.75
                // hoi gio: nhieu loc thap, manh luc dau (chiff) roi giu nhe
                noiseLp += 0.18 * ((rnd.nextDouble() - 0.5) - noiseLp)
                val breath = if (bamboo) noiseLp * (1.3 * exp(-t * 22) + 0.38)
                             else noiseLp * (0.9 * exp(-t * 30) + 0.12)
                val attack = min(1.0, t / 0.06)
                val trem = 1 + (if (bamboo) 0.08 else 0.03) * vibAmt * sin(2 * PI * vibRate * t + 1.0)
                val release = min(1.0, max(0.0, (len - t) / 0.35))
                out[j] += (tone * attack * trem + breath) * release * 0.30
            }
        }
        return ShortArray(n) { (max(-1.0, min(1.0, out[it])) * 32000).toInt().toShort() }
    }

    // vang nhe nhu thoi trong phong da
    private fun reverb(src: ShortArray): ShortArray {
        val tail = (RATE * 0.7).toInt()
        val n = src.size + tail
        val x = DoubleArray(n) { if (it < src.size) src[it] / 32000.0 else 0.0 }
        val y = DoubleArray(n)
        val d1 = (RATE * 0.083).toInt(); val d2 = (RATE * 0.131).toInt(); val d3 = (RATE * 0.197).toInt()
        for (i in 0 until n) {
            var v = x[i]
            if (i >= d1) v += 0.28 * y[i - d1]
            if (i >= d2) v += 0.18 * y[i - d2]
            if (i >= d3) v += 0.10 * y[i - d3]
            y[i] = v
        }
        return ShortArray(n) { (max(-1.0, min(1.0, y[it] * 0.85)) * 32000).toInt().toShort() }
    }

    private fun chime(): ShortArray {
        // hop am vui khi mo khoa: Do Mi Son Do (rai tung not)
        val f = doubleArrayOf(1046.5, 1318.5, 1568.0, 2093.0)
        return synth(f, 1.3, doubleArrayOf(0.0, 0.09, 0.18, 0.27))
    }

    private fun writeWav(file: File, pcm: ShortArray) {
        DataOutputStream(FileOutputStream(file).buffered()).use { o ->
            fun le32(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff); o.write(v shr 16 and 0xff); o.write(v shr 24 and 0xff) }
            fun le16(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff) }
            val dataLen = pcm.size * 2
            o.writeBytes("RIFF"); le32(36 + dataLen); o.writeBytes("WAVE")
            o.writeBytes("fmt "); le32(16); le16(1); le16(1); le32(RATE); le32(RATE * 2); le16(2); le16(16)
            o.writeBytes("data"); le32(dataLen)
            for (s in pcm) le16(s.toInt())
        }
    }
}

// ---------------------------------------------------------------------- ve cay sao

class OcarinaView(
    ctx: Context,
    private val recordMode: Boolean,
    private val onHole: (Int) -> Unit
) : View(ctx) {

    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val holeGlow = FloatArray(OcarinaActivity.HOLES)
    private val holeColors = intArrayOf(0xFFFF8A80.toInt(), 0xFFFF9E80.toInt(), 0xFFFFB74D.toInt(),
        0xFFFFE082.toInt(), 0xFFE6EE9C.toInt(), 0xFFC5E99B.toInt(), 0xFFA7FFEB.toInt(),
        0xFF80DEEA.toInt(), 0xFF80D8FF.toInt(), 0xFF9FA8DA.toInt(), 0xFFB39DDB.toInt(), 0xFFEA80FC.toInt())
    private var notes: List<Int> = emptyList()
    private var notesAlpha = 1f
    private var celebrateT = -1f
    private val stars = List(70) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 1.6f + 0.6f, Random.nextFloat() * 6.28f) }
    private val floaters = mutableListOf<FloatArray>() // x, y, life, color
    private val holes = Array(OcarinaActivity.HOLES) { floatArrayOf(0f, 0f) }
    private var holeR = 0f
    private val logo: Bitmap? = try { BitmapFactory.decodeResource(resources, R.drawable.vta_studio_logo) } catch (e: Exception) { null }
    private val t0 = SystemClock.uptimeMillis()
    private val pressed = HashMap<Int, Int>() // pointerId -> hole

    // Sao gom men ngoc hinh giot nuoc (kieu ocarina ngang 12 lo).
    // Vi tri lo theo don vi S: x, y, co lo. Hang tren (trai->phai): La thap Si thap Do Re Mi Fa Son
    // Hang duoi (trai->phai): La Si Do cao Re cao Mi cao
    private val holePos = arrayOf(
        floatArrayOf(-0.80f, 0.02f, 0.55f), floatArrayOf(-0.63f, -0.13f, 0.62f), floatArrayOf(-0.40f, -0.25f, 1f),
        floatArrayOf(-0.15f, -0.33f, 1f), floatArrayOf(0.10f, -0.36f, 0.95f), floatArrayOf(0.34f, -0.33f, 0.9f),
        floatArrayOf(0.62f, -0.16f, 0.9f),
        floatArrayOf(-0.32f, 0.22f, 1f), floatArrayOf(-0.04f, 0.29f, 1f), floatArrayOf(0.24f, 0.32f, 1.05f),
        floatArrayOf(0.52f, 0.29f, 1.05f), floatArrayOf(0.80f, 0.15f, 1f)
    )

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        postOnAnimation(object : Runnable {
            override fun run() { tick(); invalidate(); postOnAnimation(this) }
        })
    }

    fun setNotes(list: List<Int>) { notes = list.toList(); notesAlpha = 1f }
    fun fadeNotes() {
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 500
            addUpdateListener { notesAlpha = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { notes = emptyList(); notesAlpha = 1f }
            })
            start()
        }
    }
    fun celebrate() { celebrateT = 0f }

    private fun tick() {
        for (i in 0 until OcarinaActivity.HOLES) holeGlow[i] = max(0f, holeGlow[i] - 0.035f)
        val it = floaters.iterator()
        while (it.hasNext()) {
            val f = it.next()
            f[1] -= 2.2f * dp; f[0] += sin(f[2] * 8f) * 0.8f * dp; f[2] -= 0.012f
            if (f[2] <= 0f) it.remove()
        }
        if (celebrateT >= 0f) celebrateT += 0.016f
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val x = e.getX(idx); val y = e.getY(idx)
                var best = -1; var bd = Float.MAX_VALUE
                for (i in 0 until OcarinaActivity.HOLES) {
                    val d = hypot(x - holes[i][0], y - holes[i][1])
                    if (d < holeR * 1.45f && d < bd) { bd = d; best = i }
                }
                if (best >= 0) {
                    pressed[e.getPointerId(idx)] = best
                    holeGlow[best] = 1f
                    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    floaters.add(floatArrayOf(holes[best][0], holes[best][1] - holeR, 1f, best.toFloat()))
                    onHole(best)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL ->
                pressed.remove(e.getPointerId(e.actionIndex))
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val time = (SystemClock.uptimeMillis() - t0) / 1000f

        // nen dem sao
        p.shader = LinearGradient(0f, 0f, 0f, h, 0xFF0A0F2C.toInt(), 0xFF1F2B5C.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        for (s in stars) {
            val tw = 0.45f + 0.55f * abs(sin(time * 0.9f + s[3]))
            p.color = Color.argb((200 * tw).toInt(), 255, 240, 200)
            c.drawCircle(s[0] * w, s[1] * h * 0.9f, s[2] * dp * 0.8f, p)
        }

        // tieu de
        p.color = 0xFFFFE9A8.toInt(); p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        p.textSize = 38 * dp
        c.drawText("Ocarina", w / 2, h * 0.10f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 14 * dp; p.color = 0xB3FFFFFF.toInt()
        c.drawText(if (recordMode) "Thổi bài mở khóa mới (4–12 nốt) rồi bấm Lưu" else "Chạm vào lỗ sáo để thổi", w / 2, h * 0.10f + 26 * dp, p)

        // khuong nhac
        val staffTop = h * 0.20f; val gap = 11 * dp
        val left = w * 0.08f; val right = w * 0.92f
        p.color = 0x55FFFFFF; p.strokeWidth = 1.2f * dp
        for (i in 0 until 5) c.drawLine(left, staffTop + i * gap, right, staffTop + i * gap, p)
        val maxShow = if (recordMode) 12 else 8
        val show = notes.takeLast(maxShow)
        val step = (right - left - 30 * dp) / maxShow
        show.forEachIndexed { k, n ->
            val x = left + 30 * dp + k * step
            val y = staffTop + 5.5f * gap - n * (gap * 0.5f)
            p.color = holeColors[n]; p.alpha = (255 * notesAlpha).toInt()
            c.drawOval(RectF(x - 8 * dp, y - 6 * dp, x + 8 * dp, y + 6 * dp), p)
            p.strokeWidth = 2 * dp
            c.drawLine(x + 7 * dp, y, x + 7 * dp, y - 30 * dp, p)
            p.alpha = 255
        }

        // than sao gom men ngoc
        val cx = w * 0.48f; val cy = h * 0.62f
        val S = min(w * 0.42f, h * 0.30f)
        fun X(v: Float) = cx + v * S
        fun Y(v: Float) = cy + v * S
        holeR = S * 0.075f
        // co sao (ong thoi) + dai vang co dau chan husky
        val mouth = Path().apply {
            moveTo(X(0.52f), Y(-0.50f)); lineTo(X(0.56f), Y(-0.98f))
            cubicTo(X(0.58f), Y(-1.08f), X(0.80f), Y(-1.08f), X(0.82f), Y(-0.98f))
            lineTo(X(0.88f), Y(-0.48f)); close()
        }
        p.shader = LinearGradient(X(0.52f), 0f, X(0.88f), 0f,
            intArrayOf(0xFF4E9C86.toInt(), 0xFFA9DECB.toInt(), 0xFF2F6B5C.toInt()), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(mouth, p); p.shader = null
        p.color = 0xFFC9A24A.toInt()
        c.drawRoundRect(RectF(X(0.53f), Y(-0.80f), X(0.86f), Y(-0.67f)), 3 * dp, 3 * dp, p)
        p.color = 0xFF5A3A10.toInt()
        val pawX = X(0.695f); val pawY = Y(-0.735f)
        c.drawCircle(pawX, pawY + S * 0.02f, S * 0.026f, p)
        for (d in arrayOf(floatArrayOf(-0.03f, -0.015f), floatArrayOf(-0.01f, -0.032f), floatArrayOf(0.012f, -0.032f), floatArrayOf(0.032f, -0.015f)))
            c.drawCircle(pawX + d[0] * S, pawY + d[1] * S, S * 0.012f, p)
        // than hinh giot nuoc
        val body = Path().apply {
            moveTo(X(-1.05f), Y(0.08f))
            cubicTo(X(-0.95f), Y(-0.14f), X(-0.45f), Y(-0.50f), X(0.30f), Y(-0.56f))
            cubicTo(X(0.85f), Y(-0.60f), X(1.08f), Y(-0.30f), X(1.08f), Y(0.04f))
            cubicTo(X(1.08f), Y(0.42f), X(0.78f), Y(0.60f), X(0.30f), Y(0.57f))
            cubicTo(X(-0.35f), Y(0.52f), X(-0.92f), Y(0.30f), X(-1.05f), Y(0.08f))
            close()
        }
        p.shader = RadialGradient(X(-0.25f), Y(-0.35f), S * 1.5f,
            intArrayOf(0xFFC6EBDD.toInt(), 0xFF6DB8A0.toInt(), 0xFF2D6656.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(body, p); p.shader = null
        // vet bong men
        p.color = 0x59FFFFFF
        val hl = Path().apply {
            moveTo(X(-0.55f), Y(-0.30f))
            cubicTo(X(-0.30f), Y(-0.42f), X(0.20f), Y(-0.48f), X(0.50f), Y(-0.42f))
            cubicTo(X(0.20f), Y(-0.40f), X(-0.20f), Y(-0.36f), X(-0.55f), Y(-0.30f)); close()
        }
        c.drawPath(hl, p)
        // lo thoi gio (labium)
        p.color = 0xFF173B32.toInt()
        c.drawRoundRect(RectF(X(0.60f), Y(-0.50f), X(0.78f), Y(-0.44f)), 2 * dp, 2 * dp, p)

        // 12 lo sao
        for (i in 0 until OcarinaActivity.HOLES) {
            val x = X(holePos[i][0]); val y = Y(holePos[i][1])
            holes[i][0] = x; holes[i][1] = y
            val r = holeR * holePos[i][2]
            if (holeGlow[i] > 0f) {
                p.shader = RadialGradient(x, y, r * 3f, intArrayOf(holeColors[i] and 0x00FFFFFF or ((180 * holeGlow[i]).toInt() shl 24), 0x00000000),
                    null, Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r * 3f, p); p.shader = null
            }
            p.color = 0xFF3C7E6C.toInt(); c.drawCircle(x, y, r * 1.2f, p)
            p.color = 0xFF0F2A23.toInt(); c.drawCircle(x, y, r, p)
            if (holeGlow[i] > 0f) { p.color = holeColors[i]; p.alpha = (255 * holeGlow[i]).toInt(); c.drawCircle(x, y, r * 0.55f, p); p.alpha = 255 }
        }

        // not nhac bay len
        p.textSize = 26 * dp; p.textAlign = Paint.Align.CENTER
        for (f in floaters) {
            p.color = holeColors[f[3].toInt()]; p.alpha = (255 * f[2]).toInt()
            c.drawText("♪", f[0], f[1], p)
        }
        p.alpha = 255

        // mo khoa: vong sang lan ra
        if (celebrateT >= 0f) {
            val r = celebrateT * max(w, h) * 0.9f
            p.shader = RadialGradient(cx, cy, max(1f, r), intArrayOf(0x00FFFFFF, 0x99FFE9A8.toInt(), 0x00FFE9A8), floatArrayOf(0f, 0.85f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, max(1f, r), p); p.shader = null
            p.color = Color.argb((min(1f, celebrateT) * 200).toInt(), 255, 250, 235)
            if (celebrateT > 0.8f) c.drawRect(0f, 0f, w, h, p)
        }

        // logo VTA Studio
        logo?.let {
            val s = 44 * dp
            val lx = w / 2 - s / 2 - 46 * dp; val ly = h - s - 26 * dp
            val path = Path().apply { addRoundRect(RectF(lx, ly, lx + s, ly + s), 10 * dp, 10 * dp, Path.Direction.CW) }
            c.save(); c.clipPath(path)
            c.drawBitmap(it, null, RectF(lx, ly, lx + s, ly + s), p)
            c.restore()
            p.color = 0xCCFFFFFF.toInt(); p.textSize = 15 * dp; p.textAlign = Paint.Align.LEFT
            p.typeface = Typeface.DEFAULT_BOLD
            c.drawText("VTA Studio", lx + s + 10 * dp, ly + s / 2 + 5 * dp, p)
            p.typeface = Typeface.DEFAULT
        }
    }
}
