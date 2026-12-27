package com.mtime.autowallpaper

import android.content.Context
import android.content.SharedPreferences

/**
 * 所有设置项的唯一入口。
 * 2.0 相比 1.0 多出来的：间隔单位（分钟/小时/天）、解锁时更换、
 * 图片填充方式、图片尺寸、自动重新扫描。
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var running: Boolean
        get() = sp.getBoolean(KEY_RUNNING, false)
        set(value) = sp.edit().putBoolean(KEY_RUNNING, value).apply()

    var intervalValue: Int
        get() = sp.getInt(KEY_INTERVAL_VALUE, 30)
        set(value) = sp.edit().putInt(KEY_INTERVAL_VALUE, value).apply()

    /** min / hour / day */
    var intervalUnit: String
        get() = sp.getString(KEY_INTERVAL_UNIT, "min") ?: "min"
        set(value) = sp.edit().putString(KEY_INTERVAL_UNIT, value).apply()

    var changeOnUnlock: Boolean
        get() = sp.getBoolean(KEY_UNLOCK, false)
        set(value) = sp.edit().putBoolean(KEY_UNLOCK, value).apply()

    /** 0 = 填满(fill)，1 = 完整(fit)，2 = 拉伸(stretch) */
    var cropMode: Int
        get() = sp.getInt(KEY_CROP, 0)
        set(value) = sp.edit().putInt(KEY_CROP, value).apply()

    /** 0 = 按屏幕，1 = 按桌面（正方形大图） */
    var sizeMode: Int
        get() = sp.getInt(KEY_SIZE, 0)
        set(value) = sp.edit().putInt(KEY_SIZE, value).apply()

    /** 每隔几小时自动重新扫描；0 = 关闭 */
    var rescanHours: Int
        get() = sp.getInt(KEY_RESCAN, 12)
        set(value) = sp.edit().putInt(KEY_RESCAN, value).apply()

    var shuffle: Boolean
        get() = sp.getBoolean(KEY_SHUFFLE, true)
        set(value) = sp.edit().putBoolean(KEY_SHUFFLE, value).apply()

    var lastAppliedAt: Long
        get() = sp.getLong(KEY_LAST_AT, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_AT, value).apply()

    var lastAppliedUri: String
        get() = sp.getString(KEY_LAST_URI, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_URI, value).apply()

    var appliedCount: Int
        get() = sp.getInt(KEY_APPLIED_COUNT, 0)
        set(value) = sp.edit().putInt(KEY_APPLIED_COUNT, value).apply()

    var lastScanAt: Long
        get() = sp.getLong(KEY_LAST_SCAN, 0L)
        set(value) = sp.edit().putLong(KEY_LAST_SCAN, value).apply()

    /** 桌面小组件用哪个图标（下标对应 WidgetIcons.resources） */
    var widgetIcon: Int
        get() = sp.getInt(KEY_WIDGET_ICON, 0)
        set(value) = sp.edit().putInt(KEY_WIDGET_ICON, value).apply()

    /** 小组件是不是用“我自己选的图片”当图标 */
    var widgetCustomIcon: Boolean
        get() = sp.getBoolean(KEY_WIDGET_CUSTOM, false)
        set(value) = sp.edit().putBoolean(KEY_WIDGET_CUSTOM, value).apply()

    /** 这个图标是“中间镂空、只留一圈边”的那种（纯黑之类没内容的图） */
    var widgetIconHollow: Boolean
        get() = sp.getBoolean(KEY_WIDGET_HOLLOW, false)
        set(value) = sp.edit().putBoolean(KEY_WIDGET_HOLLOW, value).apply()

    /** 边框显示到什么时候为止；过了这个点就变全透明，别一直挡着壁纸 */
    var widgetIconFrameUntil: Long
        get() = sp.getLong(KEY_WIDGET_FRAME_UNTIL, 0L)
        set(value) = sp.edit().putLong(KEY_WIDGET_FRAME_UNTIL, value).apply()

    /** 记下已经出现过的小组件格子，用来判断哪一个是“刚放上桌面”的新格子 */
    var widgetKnownIds: String
        get() = sp.getString(KEY_WIDGET_KNOWN_IDS, "") ?: ""
        set(value) = sp.edit().putString(KEY_WIDGET_KNOWN_IDS, value).apply()

    /** 装完第一次打开时那次“放行后台”的弹窗是否已经弹过 */
    var keepAlivePrompted: Boolean
        get() = sp.getBoolean(KEY_KEEPALIVE_PROMPTED, false)
        set(value) = sp.edit().putBoolean(KEY_KEEPALIVE_PROMPTED, value).apply()

    /** 锁屏那张有没有跟上桌面（换图时先只换桌面，熄屏后再补锁屏，免得闪黑） */
    var lockSynced: Boolean
        get() = sp.getBoolean(KEY_LOCK_SYNCED, true)
        set(value) = sp.edit().putBoolean(KEY_LOCK_SYNCED, value).apply()

    /** 桌面壁纸是不是由我们自己画（动态壁纸已开启） */
    var liveEnabled: Boolean
        get() = sp.getBoolean(KEY_LIVE_ENABLED, false)
        set(value) = sp.edit().putBoolean(KEY_LIVE_ENABLED, value).apply()

    /** 换算成分钟，供 WorkManager 使用。系统对周期任务的下限是 15 分钟。 */
    fun intervalMinutes(): Long {
        val raw = when (intervalUnit) {
            "hour" -> intervalValue * 60L
            "day" -> intervalValue * 24L * 60L
            else -> intervalValue.toLong()
        }
        return raw.coerceAtLeast(15L)
    }

    fun unitLabel(): String = when (intervalUnit) {
        "hour" -> "小时"
        "day" -> "天"
        else -> "分钟"
    }

    fun nextChangeAt(): Long =
        if (lastAppliedAt <= 0L) 0L else lastAppliedAt + intervalMinutes() * 60_000L

    // 1.0 的旧字段，只用于升级时把原来的单文件夹迁移成一个相册
    val legacyFolderUri: String? get() = sp.getString("folder_uri", null)
    val legacyFolderLabel: String get() = sp.getString("folder_label", "") ?: ""
    val legacyImageCount: Int get() = sp.getInt("image_count", 0)
    val migrated: Boolean get() = sp.getBoolean("migrated_v2", false)

    fun markMigrated() = sp.edit().putBoolean("migrated_v2", true).apply()

    companion object {
        private const val KEY_RUNNING = "running"
        private const val KEY_INTERVAL_VALUE = "interval_value"
        private const val KEY_INTERVAL_UNIT = "interval_unit"
        private const val KEY_UNLOCK = "change_on_unlock"
        private const val KEY_CROP = "crop_mode"
        private const val KEY_SIZE = "size_mode"
        private const val KEY_RESCAN = "rescan_hours"
        private const val KEY_SHUFFLE = "shuffle"
        private const val KEY_LAST_AT = "last_applied_at_v2"
        private const val KEY_LAST_URI = "last_applied_uri"
        private const val KEY_APPLIED_COUNT = "applied_count"
        private const val KEY_LAST_SCAN = "last_scan_at"
        private const val KEY_KEEPALIVE_PROMPTED = "keepalive_prompted"
        private const val KEY_WIDGET_ICON = "widget_icon"
        private const val KEY_WIDGET_CUSTOM = "widget_icon_custom"
        private const val KEY_WIDGET_HOLLOW = "widget_icon_hollow"
        private const val KEY_WIDGET_FRAME_UNTIL = "widget_icon_frame_until"
        private const val KEY_WIDGET_KNOWN_IDS = "widget_known_ids"
        private const val KEY_LOCK_SYNCED = "lock_synced"
        private const val KEY_LIVE_ENABLED = "live_enabled"
    }
}
