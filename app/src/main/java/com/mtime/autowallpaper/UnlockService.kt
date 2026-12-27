package com.mtime.autowallpaper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * “解锁时更换”的活体。
 *
 * 为什么要一个前台服务：安卓 8 以后系统不再把 USER_PRESENT（解锁）这种广播
 * 送给写在 Manifest 里的静态接收器，只有进程里动态注册的接收器才收得到。
 * 想让接收器活着，就得有一个常驻进程，于是用最低优先级的前台服务挂着它
 * （状态栏会有一条不响不弹的通知，这是系统强制要求的，关不掉）。
 */
class UnlockService : Service() {

    private val io = Executors.newSingleThreadExecutor()
    private var registered = false
    private var lastUnlockAt = 0L

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            android.util.Log.i(TAG, "onReceive ${intent?.action}")
            if (intent?.action != Intent.ACTION_USER_PRESENT) return
            val prefs = Prefs(this@UnlockService)
            // 用户把开关关掉了：顺手把自己收掉
            if (!prefs.changeOnUnlock) {
                stopSelf()
                return
            }
            val now = System.currentTimeMillis()
            // 20 秒内连着解锁好几次只换一张，避免来回点亮屏幕把手机当取暖器
            if (now - lastUnlockAt < 20_000L) return
            lastUnlockAt = now
            val ctx = applicationContext
            io.execute {
                runCatching { Rotation.changeOne(ctx) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        // USER_PRESENT 是系统广播。用 RECEIVER_EXPORTED 才收得到（NOT_EXPORTED 只收本应用自己发的）。
        ContextCompat.registerReceiver(
            this, unlockReceiver, filter, ContextCompat.RECEIVER_EXPORTED
        )
        registered = true
        android.util.Log.i(TAG, "receiver registered")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).changeOnUnlock = false
            stopSelf()
            return START_NOT_STICKY
        }
        // 通知被系统重发时也保持通知内容最新
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
        return START_STICKY
    }

    override fun onDestroy() {
        if (registered) {
            runCatching { unregisterReceiver(unlockReceiver) }
            registered = false
        }
        io.shutdown()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.unlock_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.unlock_channel_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, UnlockService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_wallpaper)
            .setContentTitle(getString(R.string.unlock_notify_title))
            .setContentText(getString(R.string.unlock_notify_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(0, getString(R.string.unlock_notify_stop), stop)
            .build()
    }

    companion object {
        private const val TAG = "UnlockService"
        private const val CHANNEL_ID = "unlock_watch"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.mtime.autowallpaper.STOP_UNLOCK"

        /** 前台必须活着才收得到解锁广播，所以调用点要么在界面里，要么在开机接收器里。 */
        fun start(context: Context): Boolean =
            runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, UnlockService::class.java)
                )
                true
            }.onFailure {
                android.util.Log.e(TAG, "start failed: ${it::class.java.simpleName} ${it.message}")
            }.getOrDefault(false)

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, UnlockService::class.java)) }
        }
    }
}
