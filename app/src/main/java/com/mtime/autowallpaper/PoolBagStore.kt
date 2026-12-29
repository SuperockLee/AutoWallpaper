package com.mtime.autowallpaper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 多本相册混着换时用的那副“牌”。
 *
 * 牌面是一串“相册id<TAB>图片uri”，洗好后存在文件里，抽一张少一张，
 * 抽完一轮才会重新洗——这样好几本相册一起用时，轮换期间也不会重复出现同一张图。
 *
 * key 是参与这次轮换的相册 id 列表：相册加了、删了，key 对不上，
 * 这副牌就作废重新洗，免得抽到已经不存在的相册。
 */
class PoolBagStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "pool_bag.json")

    /** 读出来；key 对不上（相册变了）就返回 null，让调用方重新洗牌。 */
    @Synchronized
    fun load(key: String): MutableList<String>? {
        if (!file.exists()) return null
        return runCatching {
            val o = JSONObject(file.readText())
            if (o.optString("key") != key) return null
            val arr = o.optJSONArray("items") ?: return null
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) out.add(arr.getString(i))
            out
        }.getOrNull()
    }

    @Synchronized
    fun save(key: String, remaining: List<String>) {
        val arr = JSONArray()
        remaining.forEach { arr.put(it) }
        val o = JSONObject().apply {
            put("key", key)
            put("items", arr)
        }
        runCatching { file.writeText(o.toString()) }
    }
}
