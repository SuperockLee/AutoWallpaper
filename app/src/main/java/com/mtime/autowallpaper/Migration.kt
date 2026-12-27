package com.mtime.autowallpaper

import android.content.Context
import java.io.File

/**
 * 1.0 升级到 2.0 时的一次性迁移：
 * 以前全局只有一个文件夹，现在改成多相册，那就把那个文件夹变成第一个相册，
 * 并把已经扫好的图片清单搬过去，用户不用重新选一次。
 */
object Migration {

    fun run(context: Context) {
        val prefs = Prefs(context)
        if (prefs.migrated) return

        val legacyUri = prefs.legacyFolderUri
        if (!legacyUri.isNullOrBlank()) {
            val store = AlbumStore(context)
            if (store.load().isEmpty()) {
                val name = prefs.legacyFolderLabel
                    .substringAfterLast('/')
                    .ifBlank { "我的壁纸" }
                val album = Album(
                    id = AlbumStore.newId(),
                    name = name,
                    uri = legacyUri,
                    count = prefs.legacyImageCount
                )
                store.add(album)

                val legacyIndex = File(context.filesDir, "image_index.txt")
                if (legacyIndex.exists()) {
                    val lines = runCatching {
                        legacyIndex.readLines().filter { it.isNotBlank() }
                    }.getOrDefault(emptyList())
                    IndexStore(context).save(album.id, lines)
                    runCatching { legacyIndex.delete() }
                }
            }
        }
        prefs.markMigrated()
    }
}
