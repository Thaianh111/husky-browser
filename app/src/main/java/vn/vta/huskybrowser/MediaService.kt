package vn.vta.huskybrowser

// Giu phim/nhac phat tiep khi tat man hinh hoac ra ngoai, co nut dieu khien o thanh thong bao

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import org.mozilla.geckoview.MediaSession

class MediaService : Service() {

    companion object {
        private const val CHANNEL = "husky_media"
        private const val NOTI_ID = 7
        var media: MediaSession? = null
        var title: String = "Đang phát"
        var playing = false

        fun update(ctx: Context) {
            try {
                val i = Intent(ctx, MediaService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                Log.w("HuskyMedia", "Khong mo duoc dich vu phat nen", e)
            }
        }

        fun stop(ctx: Context) {
            media = null
            playing = false
            ctx.stopService(Intent(ctx, MediaService::class.java))
        }
    }

    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "play" -> { media?.play(); playing = true }
            "pause" -> { media?.pause(); playing = false }
            "back" -> media?.seekBackward()
            "fwd" -> media?.seekForward()
            "stop" -> {
                media?.pause()
                playing = false
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else startForeground(NOTI_ID, n)
        } catch (e: Exception) {
            // Android khong cho chay nen luc nay (vd app dang o ngoai) -> bo qua, khong de vang app
            Log.w("HuskyMedia", "Khong chay nen duoc", e)
            stopSelf()
            return START_NOT_STICKY
        }
        holdWake(playing)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        holdWake(false)
        super.onDestroy()
    }

    private fun holdWake(on: Boolean) {
        if (on) {
            if (wake == null) {
                wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "husky:media").apply { setReferenceCounted(false) }
            }
            wake?.acquire(3 * 60 * 60 * 1000L)
        } else {
            wake?.let { if (it.isHeld) it.release() }
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    private fun action(name: String, icon: Int, label: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code, Intent(this, MediaService::class.java).setAction(name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Phát phim / nhạc", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL)
                else @Suppress("DEPRECATION") Notification.Builder(this)
        b.setSmallIcon(R.drawable.ic_ocarina_fg)
            .setContentTitle(title.ifBlank { "Đang phát" })
            .setContentText(if (playing) "Đang phát" else "Tạm dừng")
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action("back", android.R.drawable.ic_media_rew, "Lùi", 1))
            .addAction(
                if (playing) action("pause", android.R.drawable.ic_media_pause, "Dừng", 2)
                else action("play", android.R.drawable.ic_media_play, "Phát", 3)
            )
            .addAction(action("fwd", android.R.drawable.ic_media_ff, "Tới", 4))
            .addAction(action("stop", android.R.drawable.ic_menu_close_clear_cancel, "Tắt", 5))
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
        return b.build()
    }
}
