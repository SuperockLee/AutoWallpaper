package com.mtime.autowallpaper

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 两种后台任务，都用 WorkManager：
 * - wallpaper_periodic：按设定间隔换壁纸；
 * - album_rescan：按设定小时数重新扫描相册，捡到新放进文件夹的图。
 *
 * 都不需要额外权限，手机重启后依然有效。代价是系统会把时间往后挪几分钟，
 * 这是省电策略，不是程序不准。
 */
object Scheduler {

    private const val WORK_WALLPAPER = "wallpaper_periodic"
    private const val WORK_RESCAN = "album_rescan"

    /**
     * @param lastAppliedAt 上次换图的时间戳。传了就按“上次换图 + 新间隔”来排下一次，
     *        这样把间隔从 3 小时改成 1 小时，不会又从现在重新等满 1 小时。
     *        传 0 表示刚开起来，就从现在开始算一整个间隔。
     */
    fun start(context: Context, minutes: Long, lastAppliedAt: Long = 0L) {
        val interval = minutes.coerceAtLeast(15L)
        val request = PeriodicWorkRequestBuilder<WallpaperWorker>(interval, TimeUnit.MINUTES)
            .setInitialDelay(firstDelayMinutes(interval, lastAppliedAt), TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
            .build()

        // 用 CANCEL_AND_REENQUEUE：改成 UPDATE 时系统会按第一次排队的时间往后推，
        // 算出来的下一次跟“上次换图 + 新间隔”对不上。取消重排才能真的从这一刻重新算。
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_WALLPAPER,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            request
        )
    }

    private fun firstDelayMinutes(interval: Long, lastAppliedAt: Long): Long {
        if (lastAppliedAt <= 0L) return interval
        val gone = (System.currentTimeMillis() - lastAppliedAt) / 60_000L
        return (interval - gone).coerceIn(1L, interval)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_WALLPAPER)
    }

    fun scheduleRescan(context: Context, hours: Int) {
        val wm = WorkManager.getInstance(context)
        if (hours <= 0) {
            wm.cancelUniqueWork(WORK_RESCAN)
            return
        }
        val request = PeriodicWorkRequestBuilder<RescanWorker>(hours.toLong(), TimeUnit.HOURS)
            .setInitialDelay(hours.toLong(), TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_RESCAN, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
