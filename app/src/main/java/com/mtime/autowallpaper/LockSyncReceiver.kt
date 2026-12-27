package com.mtime.autowallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 熄屏的瞬间把锁屏壁纸换成和桌面一样的那张。
 *
 * 换壁纸时如果同时设“桌面 + 锁屏”，系统要把两层都重画一遍，屏幕上会闪黑半秒；
 * 所以换的时候只设桌面，锁屏留到这一下——屏幕本来就是黑的，怎么画都看不见。
 */
class LockSyncReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_SCREEN_OFF) return
        val app = context.applicationContext
        if (Prefs(app).lockSynced) return

        val pending = goAsync()
        Thread {
            try {
                WallpaperEngine.syncLockIfNeeded(app)
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }
}
