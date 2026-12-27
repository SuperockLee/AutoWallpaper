package com.mtime.autowallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 用户解锁（加密存储刚可用）时，补一次开机恢复。
 * 开机广播到达时设置文件还读不到，只能等到这一刻再拉服务。
 */
class UserUnlockedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_USER_UNLOCKED) return
        Log.i(TAG, "user unlocked, pending=${BootReceiver.hasPending(context)}")
        if (BootReceiver.hasPending(context)) {
            BootReceiver.restore(context)
        }
    }

    companion object {
        private const val TAG = "UserUnlockedReceiver"
    }
}
