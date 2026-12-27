package com.mtime.autowallpaper

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 定时换壁纸。刻意不返回 retry：失败时反复被拉起只会白耗电，
 * 下一个周期照常会来。
 */
class WallpaperWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (!prefs.running) return Result.success()
        Rotation.changeOne(applicationContext)
            .onFailure { Log.w(TAG, "定时更换失败: ${it.message}") }
        return Result.success()
    }

    companion object {
        private const val TAG = "WallpaperWorker"
    }
}
