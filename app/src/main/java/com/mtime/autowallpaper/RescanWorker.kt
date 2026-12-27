package com.mtime.autowallpaper

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 定期把每个文件夹重新扫一遍，这样你往文件夹里新加的图也能进入轮换。
 */
class RescanWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        val context = applicationContext
        val store = AlbumStore(context)
        val albums = store.load()
        for (album in albums) {
            runCatching { Rotation.rescanAlbum(context, album) }
        }
        Prefs(context).lastScanAt = System.currentTimeMillis()
        return Result.success()
    }
}
