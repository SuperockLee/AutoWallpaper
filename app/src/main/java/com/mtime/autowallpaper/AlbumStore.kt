package com.mtime.autowallpaper

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.util.UUID

/**
 * 相册列表的持久化。字段不多、结构简单，用一个 JSON 文件就够，
 * 不值得为它引入数据库。
 */
class AlbumStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "albums.json")

    @Synchronized
    fun load(): MutableList<Album> {
        if (!file.exists()) return mutableListOf()
        return runCatching {
            val text = file.readText()
            if (text.isBlank()) return mutableListOf()
            val arr = JSONArray(text)
            val out = mutableListOf<Album>()
            for (i in 0 until arr.length()) {
                out.add(Album.fromJson(arr.getJSONObject(i)))
            }
            out
        }.getOrDefault(mutableListOf())
    }

    @Synchronized
    fun save(albums: List<Album>) {
        val arr = JSONArray()
        albums.forEach { arr.put(it.toJson()) }
        runCatching { file.writeText(arr.toString()) }
    }

    @Synchronized
    fun add(album: Album): List<Album> {
        val list = load()
        list.add(album)
        save(list)
        return list
    }

    @Synchronized
    fun update(album: Album): List<Album> {
        val list = load()
        val i = list.indexOfFirst { it.id == album.id }
        if (i >= 0) list[i] = album else list.add(album)
        save(list)
        return list
    }

    @Synchronized
    fun remove(id: String): List<Album> {
        val list = load()
        list.removeAll { it.id == id }
        save(list)
        return list
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString().take(8)
    }
}
