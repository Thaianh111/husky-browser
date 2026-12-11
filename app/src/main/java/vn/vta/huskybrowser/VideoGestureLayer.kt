package vn.vta.huskybrowser

// Lop cam ung phu len video khi toan man hinh (app tu xu ly, khong phu thuoc trang web):
//  - Vuot len/xuong nua PHAI: tang/giam am luong
//  - Vuot len/xuong nua TRAI: tang/giam do sang
//  - Vuot ngang: tua (tha tay moi nhay)
//  - Cham dup trai/phai: lui/toi 10 giay (cong don)
//  - Nhan giu: 2x
//  - Cham 1 lan: chuyen xuong trang web (hien thanh dieu khien cua trinh phat)

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@SuppressLint("ViewConstructor")
class VideoGestureLayer(ctx: Context, private val host: Host) : View(ctx) {

    interface Host {
        fun forwardTouch(ev: MotionEvent)
        fun volume(): Pair<Int, Int>              // (hien tai, toi da)
        fun setVolume(v: Int)
        fun brightness(): Float
        fun setBrightness(v: Float)
        fun requestVideoState()                   // tra ve qua videoState()
        fun videoState(): Pair<Double, Double>?   // (dang o giay, tong giay)
        fun seekTo(sec: Double)
        fun seekBy(sec: Double)
        fun hold2x(on: Boolean)
        fun hud(text: String, sub: String, pct: Int)
        fun hudHide(delay: Long)
        fun onAnyTouch()
    }

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 1.5f
    private val ui = Handler(Looper.getMainLooper())
    private val buffered = mutableListOf<MotionEvent>()
    private var x0 = 0f; private var y0 = 0f; private var t0 = 0L
    private var mode = 0 // 0 chua ro, 1 tua, 2 am luong, 3 do sang, 4 giu 2x, 9 bo qua
    private var baseVol = 0f; private var maxVol = 1; private var lastStep = -1
    private var baseBri = 0.5f
    private var seekStart = -1.0; private var seekTarget = -1.0
    private var lastTapTime = 0L; private var lastTapSide = 0; private var lastTapX = 0f
    private var tapAcc = 0
    private val tapReset = Runnable { tapAcc = 0; host.hudHide(0) }

    private val longPress = Runnable {
        if (mode == 0) {
            mode = 4
            clearBuffer()
            host.hold2x(true)
            host.hud("⏩ 2×", "Đang tua nhanh", -1)
        }
    }

    private fun clearBuffer() { buffered.forEach { it.recycle() }; buffered.clear() }

    private fun fmt(s: Double): String {
        val t = max(0, s.toInt()); val h = t / 3600; val m = t % 3600 / 60; val x = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%02d:%02d".format(m, x)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        host.onAnyTouch()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearBuffer()
                mode = 0
                x0 = e.x; y0 = e.y; t0 = e.eventTime
                buffered.add(MotionEvent.obtain(e))
                ui.postDelayed(longPress, 500)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 2 ngon tro len: tra het cho trang web
                ui.removeCallbacks(longPress)
                if (mode == 0) { buffered.forEach { host.forwardTouch(it) }; clearBuffer(); mode = 9 }
                if (mode == 9) host.forwardTouch(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == 9) { host.forwardTouch(e); return true }
                val dx = e.x - x0; val dy = e.y - y0
                if (mode == 0) {
                    if (abs(dx) < slop && abs(dy) < slop) { buffered.add(MotionEvent.obtain(e)); return true }
                    ui.removeCallbacks(longPress)
                    clearBuffer()
                    if (abs(dx) > abs(dy)) {
                        mode = 1
                        seekStart = -1.0; seekTarget = -1.0
                        host.requestVideoState()
                    } else if (x0 > width / 2f) {
                        mode = 2
                        val (c, m) = host.volume(); maxVol = max(1, m); baseVol = c.toFloat() / maxVol; lastStep = -1
                    } else {
                        mode = 3
                        baseBri = host.brightness()
                    }
                }
                when (mode) {
                    1 -> updateSeek(dx)
                    2 -> {
                        val v = (baseVol - dy / (height * 0.6f)).coerceIn(0f, 1f)
                        val step = (v * maxVol).toInt().coerceIn(0, maxVol)
                        if (step != lastStep) { lastStep = step; host.setVolume(step) }
                        val pct = step * 100 / maxVol
                        host.hud((if (step == 0) "🔇 " else "🔊 ") + "$pct%", "Âm lượng", pct)
                    }
                    3 -> {
                        val v = (baseBri - dy / (height * 0.6f)).coerceIn(0.01f, 1f)
                        host.setBrightness(v)
                        val pct = (v * 100).toInt()
                        host.hud("☀ $pct%", "Độ sáng", pct)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                ui.removeCallbacks(longPress)
                when (mode) {
                    9 -> host.forwardTouch(e)
                    1 -> { if (seekTarget >= 0) host.seekTo(seekTarget); host.hudHide(400) }
                    2, 3 -> host.hudHide(500)
                    4 -> { host.hold2x(false); host.hudHide(0) }
                    0 -> handleTap(e)
                }
                clearBuffer()
                mode = 0
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == 9) host.forwardTouch(e)
            MotionEvent.ACTION_CANCEL -> {
                ui.removeCallbacks(longPress)
                if (mode == 4) host.hold2x(false)
                if (mode == 9) host.forwardTouch(e)
                clearBuffer(); mode = 0
                host.hudHide(0)
            }
        }
        return true
    }

    private fun updateSeek(dx: Float) {
        val st = host.videoState()
        if (st == null || st.second <= 0.0 || st.second.isInfinite() || st.second.isNaN()) {
            host.hud("⏳", "Đang đọc thời lượng video…", -1)
            return
        }
        val (cur, dur) = st
        if (seekStart < 0) seekStart = cur
        val span = min(dur, 180.0)
        seekTarget = (seekStart + dx / width * span).coerceIn(0.0, max(0.0, dur - 0.5))
        val diff = seekTarget - seekStart
        host.hud((if (diff >= 0) "⏩ +" else "⏪ -") + fmt(abs(diff)), fmt(seekTarget) + " / " + fmt(dur),
            (seekTarget / dur * 100).toInt())
    }

    private fun handleTap(e: MotionEvent) {
        val rel = x0 / width
        val side = if (rel < 0.35f) -1 else if (rel > 0.65f) 1 else 0
        val now = e.eventTime
        val isDouble = side != 0 && side == lastTapSide && now - lastTapTime < 320 && abs(x0 - lastTapX) < width * 0.2f
        val isChain = side != 0 && tapAcc != 0 && (tapAcc > 0) == (side > 0) && now - lastTapTime < 700
        if (isDouble || isChain) {
            if (!isChain) tapAcc = 0
            tapAcc += 10 * side
            host.seekBy(10.0 * side)
            host.hud((if (tapAcc > 0) "⏩ +" else "⏪ -") + abs(tapAcc) + " giây", "", -1)
            ui.removeCallbacks(tapReset)
            ui.postDelayed(tapReset, 700)
        } else {
            // cham 1 lan: dua xuong trang web
            buffered.forEach { host.forwardTouch(it) }
            host.forwardTouch(e)
        }
        lastTapTime = now; lastTapSide = side; lastTapX = x0
    }
}
