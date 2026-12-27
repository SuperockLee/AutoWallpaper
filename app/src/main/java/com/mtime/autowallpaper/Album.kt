package com.mtime.autowallpaper

import org.json.JSONObject

/**
 * 一个“相册”= 手机里的一个文件夹。
 *
 * 和 1.0 最大的不同：以前全局只有一个文件夹，现在可以有多个，
 * 每个相册还能带一个生效时段（比如白天 06:00-18:00、晚上 18:00-06:00），
 * 到点自动换用对应相册里的图。
 */
data class Album(
    val id: String,
    var name: String,
    var uri: String,
    var count: Int = 0,
    var enabled: Boolean = true,
    /** 生效起始整点，0-23。 */
    var startHour: Int = 0,
    /** 生效结束整点，1-24；startHour == endHour 表示全天。 */
    var endHour: Int = 24,
    var cursor: Int = 0,
    var bag: String = "",
    var lastAppliedAt: Long = 0L,
    var lastAppliedUri: String = ""
) {

    val isAllDay: Boolean get() = startHour == endHour || (startHour == 0 && endHour == 24)

    /** 某个整点是否落在这个相册的时段里。 */
    fun coversHour(hour: Int): Boolean {
        if (isAllDay) return true
        return if (startHour < endHour) {
            hour in startHour until endHour
        } else {
            hour >= startHour || hour < endHour
        }
    }

    fun windowLabel(): String = when {
        isAllDay -> "全天"
        endHour == 24 -> String.format("%02d:00-24:00", startHour)
        else -> String.format("%02d:00-%02d:00", startHour, endHour)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("uri", uri)
        put("count", count)
        put("enabled", enabled)
        put("start", startHour)
        put("end", endHour)
        put("cursor", cursor)
        put("bag", bag)
        put("lastAt", lastAppliedAt)
        put("lastUri", lastAppliedUri)
    }

    companion object {
        fun fromJson(o: JSONObject): Album = Album(
            id = o.optString("id"),
            name = o.optString("name"),
            uri = o.optString("uri"),
            count = o.optInt("count", 0),
            enabled = o.optBoolean("enabled", true),
            startHour = o.optInt("start", 0),
            endHour = o.optInt("end", 24),
            cursor = o.optInt("cursor", 0),
            bag = o.optString("bag", ""),
            lastAppliedAt = o.optLong("lastAt", 0L),
            lastAppliedUri = o.optString("lastUri", "")
        )
    }
}
