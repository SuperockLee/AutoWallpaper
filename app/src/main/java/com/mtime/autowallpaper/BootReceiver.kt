package com.mtime.autowallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log

/**
 * 开机 / 应用更新后把“解锁时更换”的前台服务重新拉起来。
 *
 * 两个坑都在这儿处理：
 * 1. 开机瞬间用户还没解锁，/data 里属于本应用的加密存储读不到，
 *    这时候读设置永远是 false。所以先往“设备加密存储”里记一笔待恢复标记；
 * 2. 用户解锁后由 [UserUnlockedReceiver] 再读真正的设置并拉起服务。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != "android.intent.action.MY_PACKAGE_REPLACED"
        ) return

        Log.i(TAG, "received $action, userUnlocked=${isUserUnlocked(context)}")

        // 记在设备加密存储里，锁屏状态下也能写
        runCatching {
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PENDING, true).apply()
        }

        if (isUserUnlocked(context)) restore(context)
    }

    private fun isUserUnlocked(context: Context): Boolean =
        runCatching {
            context.getSystemService(UserManager::class.java).isUserUnlocked
        }.getOrDefault(false)

    companion object {
        private const val TAG = "BootReceiver"
        private const val PREFS = "boot_flag"
        private const val KEY_PENDING = "pending_restore"

        fun hasPending(context: Context): Boolean =
            runCatching {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_PENDING, false)
            }.getOrDefault(false)

        fun clearPending(context: Context) {
            runCatching {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_PENDING, false).apply()
            }
        }

        /** 用户存储已解密，设置读得到了，这时候再决定要不要拉起服务。 */
        fun restore(context: Context) {
            val prefs = Prefs(context)
            Log.i(TAG, "restore: unlockEnabled=${prefs.changeOnUnlock}")
            clearPending(context)
            if (prefs.changeOnUnlock) {
                val result = UnlockService.start(context)
                Log.i(TAG, "restore: start service -> $result")
            }
        }
    }
}
