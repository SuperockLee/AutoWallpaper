package com.mtime.autowallpaper

import android.content.Context
import java.util.Calendar

/**
 * “换一张”这件事的完整流程：挑相册 → 挑图片 → 设壁纸 → 记账。
 *
 * 挑相册的规则（对应界面上的“白天/晚上”两套图）：
 * 1. 只看已启用、且里面有图的相册；
 * 2. 优先选“当前时间落在它的时段里”的相册；
 * 3. 有时段的相册优先于“全天”相册，避免全天那本把白天/晚上都抢了；
 * 4. 都不满足时退回任何一个可用相册，宁可换也别停。
 */
object Rotation {

    /** 同一本相册里最多连着试这么多张，免得一整本都是坏图时卡太久。 */
    private const val MAX_TRIES_PER_ALBUM = 8

    fun changeOne(context: Context): Result<String> {
        val prefs = Prefs(context)
        val store = AlbumStore(context)
        val indexStore = IndexStore(context)

        val albums = store.load().filter { it.enabled }
        if (albums.isEmpty()) {
            return Result.failure(IllegalStateException("还没有可用的相册，先去“相册”页添加"))
        }

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val active = albums.filter { it.coversHour(hour) }
        val pool = if (active.isNotEmpty()) active else albums
        val ordered = pool.sortedBy { if (it.isAllDay) 1 else 0 }

        for (album in ordered) {
            val list = indexStore.load(album.id).toMutableList()
            if (list.isEmpty()) continue

            // 一张读不出来（被删了、改名了、格式不支持）就换这张相册里的下一张，
            // 同时把这条失效记录从索引里剔掉，省得下回又撞上同一张。
            var tries = 0
            while (list.isNotEmpty() && tries < MAX_TRIES_PER_ALBUM) {
                tries++
                val index = pickIndex(list.size, album, prefs.shuffle)
                val uri = list[index]
                val result = WallpaperEngine.apply(context, uri, prefs.cropMode, prefs.sizeMode)

                if (result.isSuccess) {
                    album.lastAppliedAt = System.currentTimeMillis()
                    album.lastAppliedUri = uri
                    store.update(album)

                    prefs.lastAppliedAt = album.lastAppliedAt
                    prefs.lastAppliedUri = uri
                    prefs.appliedCount = prefs.appliedCount + 1
                    return Result.success(uri)
                }

                list.removeAt(index)
                album.count = list.size
                album.cursor = if (list.isEmpty()) 0 else album.cursor % list.size
                album.bag = ""
                if (list.isEmpty()) {
                    store.update(album)
                }
                indexStore.save(album.id, list)
            }
        }
        return Result.failure(IllegalStateException("相册里没有能用的图片，试试重新扫描"))
    }

    /** 按现在的“图片位置/大小”把当前这张重画一遍，不动轮换进度、也不算换了一张。 */
    fun reapplyCurrent(context: Context): Result<String> {
        val prefs = Prefs(context)
        val uri = prefs.lastAppliedUri
        if (uri.isEmpty()) return Result.failure(IllegalStateException("还没有换过壁纸"))
        return WallpaperEngine.apply(context, uri, prefs.cropMode, prefs.sizeMode).map { uri }
    }

    /** 顺序模式走游标；随机模式走“洗牌袋”，一轮之内保证不重复。 */
    private fun pickIndex(size: Int, album: Album, shuffle: Boolean): Int {
        if (size <= 1) return 0
        if (!shuffle) {
            val current = ((album.cursor % size) + size) % size
            album.cursor = (current + 1) % size
            return current
        }

        val bag = album.bag
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0 until size }
            .toMutableList()

        return if (bag.isEmpty()) {
            val fresh = (0 until size).shuffled()
            album.bag = fresh.drop(1).joinToString(",")
            fresh.first()
        } else {
            val index = bag.removeAt(bag.size - 1)
            album.bag = bag.joinToString(",")
            index
        }
    }

    /** 把某个相册重新扫一遍，返回图片数量。 */
    fun rescanAlbum(context: Context, album: Album): Int {
        val list = runCatching {
            ImageIndexer.scan(context, android.net.Uri.parse(album.uri))
        }.getOrDefault(emptyList())
        IndexStore(context).save(album.id, list)
        val updated = AlbumStore(context).load().firstOrNull { it.id == album.id } ?: album
        updated.count = list.size
        if (list.isNotEmpty()) {
            updated.cursor = 0
            updated.bag = ""
        }
        AlbumStore(context).update(updated)
        return list.size
    }
}
