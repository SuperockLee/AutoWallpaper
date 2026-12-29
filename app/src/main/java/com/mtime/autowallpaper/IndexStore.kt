package com.mtime.autowallpaper

import android.content.Context
import java.io.File

/**
 * 每个相册的图片清单，存成一个纯文本文件（一行一个 URI）。
 *
 * 为什么不存进相册 JSON：一个相册上千张图，序列化进 JSON 又慢又难增量更新，
 * 拆成独立文件之后，重新扫描一个相册不会影响别的相册。
 */
class IndexStore(context: Context) {

    private val dir = context.applicationContext.filesDir

    private fun fileOf(albumId: String) = File(dir, "index_$albumId.txt")

    fun load(albumId: String): List<String> {
        val f = fileOf(albumId)
        if (!f.exists()) return emptyList()
        return runCatching {
            f.readLines().filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun save(albumId: String, uris: List<String>) {
        runCatching { fileOf(albumId).writeText(uris.joinToString("\n")) }
    }

    /** 只读第一张，用来做相册封面，避免为了一个缩略图把整份清单读进内存。 */
    fun first(albumId: String): String? {
        val f = fileOf(albumId)
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().use { it.readLine() }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * 这份清单的“指纹”：文件大小 + 最后修改时间。
     * 图一有增删清单就会被重写，指纹跟着变，用来判断混着换的那副牌还作不作数。
     */
    fun stamp(albumId: String): String {
        val f = fileOf(albumId)
        return if (!f.exists()) "0" else f.length().toString() + "-" + f.lastModified()
    }

    fun delete(albumId: String) {
        runCatching { fileOf(albumId).delete() }
    }
}
