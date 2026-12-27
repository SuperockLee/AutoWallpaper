package com.mtime.autowallpaper

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * “让它在后台活得好一点”这一组系统设置。
 *
 * 能做的：电池优化可以让系统弹一次确认框（这是安卓允许的最轻方式）；
 * 不能做的：三星/小米那类“自启动/自动运行”是厂商私有开关，没有公开接口，
 * 只能跳过去让用户手动点一下。所以统一收成一个入口，别再分散在界面上。
 */
object KeepAlive {

    fun isBatteryExempt(context: Context): Boolean = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    /** 弹系统那个“允许后台运行”的确认框；当前系统拿不到就退回列表页。 */
    fun requestBattery(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (runCatching { context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) {
            return true
        }
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return runCatching { context.startActivity(list.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** 跳各家的自启动管理页；三星落到“电池”页（自动运行在电池 → 后台控制里）。 */
    fun openAutoStart(context: Context): Boolean {
        val candidates = listOf(
            // 国行三星（本机实测可用）
            ComponentName(
                "com.samsung.android.sm_cn",
                "com.samsung.android.sm.battery.ui.BatteryActivity"
            ),
            // 海外版三星
            ComponentName(
                "com.samsung.android.lool",
                "com.samsung.android.sm.ui.battery.BatteryActivity"
            ),
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
        )
        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
        return runCatching { context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
