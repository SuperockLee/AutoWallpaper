package com.mtime.autowallpaper

import android.content.Context
import java.io.File

/**
 * 最近换过的那几张图（默认只记 30 张，够用了）。
 *
 * 为什么要单独记一份：混着换的时候有一副牌记进度，按时间走的时候每本相册各记自己的进度，
 * 两套进度互不相通。你把某本停用、或者改一下时段，模式在两者之间一切换，
 * 新模式接着用的是旧进度，很容易马上又抽到几分钟前刚看过的那张。
 * 有了这份名单，不管走哪套进度，抽到名单里的就跳过去，跨模式也不会连着重复。
 */
class RecentStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "recent_uris.txt")

    private val limit = 30

    fun load(): List<String> = runCatching {
        if (!file.exists()) emptyList() else file.readLines().filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    /** 记一笔；同一张只保留最新的一条，最多留 limit 张。 */
    @Synchronized
    fun remember(uri: String) {
        if (uri.isEmpty()) return
        val list = load().toMutableList()
        list.remove(uri)
        list.add(uri)
        while (list.size > limit) list.removeAt(0)
        runCatching { file.writeText(list.joinToString("\n")) }
    }
}
