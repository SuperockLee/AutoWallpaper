package com.mtime.autowallpaper

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * 桌面上的“换一张”小组件：点一下就换壁纸，图标可以在配置页或设置页换。
 */
class WidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // 桌面上新冒出来一格时，先把它亮 10 秒，让人看清放哪了
        val prefs = Prefs(context)
        val known = prefs.widgetKnownIds.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
        if (appWidgetIds.any { it !in known }) {
            prefs.widgetKnownIds = (known + appWidgetIds.toList())
                .joinToString(",")
            showFrameFor(context.applicationContext)
            return
        }
        appWidgetIds.forEach { updateOne(context, appWidgetManager, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TAP) {
            handleTap(context.applicationContext)
            return
        }
        if (intent.action == ACTION_FRAME_HIDE) {
            // 边框时间到：整块变全透明（位置照样点得到）
            refreshAll(context.applicationContext)
            return
        }
        if (intent.action == ACTION_PIN_DONE) {
            // 桌面回调说“加上了”，记一笔：页面那边就不要再弹“没放上去”的手动引导
            lastPinDoneAt = System.currentTimeMillis()
            // 刚被放到桌面：先亮 10 秒，让人看清位置，然后自动全透明
            showFrameFor(context.applicationContext)
            return
        }
        super.onReceive(context, intent)
    }

    private fun handleTap(context: Context) {
        val pending = goAsync()
        val appContext = context.applicationContext
        executor.execute {
            val hasAlbum = AlbumStore(appContext).load().any { it.enabled }
            val ok = hasAlbum &&
                runCatching { Rotation.changeOne(appContext).isSuccess }.getOrDefault(false)
            Handler(Looper.getMainLooper()).post {
                // 换成的时候不出任何提示；只有换不了才吭一声
                if (!ok) {
                    val message = if (!hasAlbum) {
                        R.string.widget_need_album
                    } else {
                        R.string.widget_failed
                    }
                    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                }
                refreshAll(appContext)
                pending.finish()
            }
        }
    }

    companion object {

        const val ACTION_TAP = "com.mtime.autowallpaper.action.WIDGET_TAP"
        const val ACTION_FRAME_HIDE = "com.mtime.autowallpaper.action.WIDGET_FRAME_HIDE"
        const val ACTION_PIN_DONE = "com.mtime.autowallpaper.action.WIDGET_PIN_DONE"

        /** 桌面最近一次回报“已经放上去”的时间，用来避免误弹手动引导 */
        @Volatile
        var lastPinDoneAt: Long = 0L

        /** 图标亮多久（毫秒）：放到桌面后先显示这么久，之后整块全透明 */
        const val FRAME_SHOW_MS = 10_000L

        private val executor = Executors.newSingleThreadExecutor()

        /** 把图标亮出来一段时间，到点再自动全透明。 */
        fun showFrameFor(context: Context, millis: Long = FRAME_SHOW_MS) {
            val prefs = Prefs(context)
            prefs.widgetIconHollow = true
            prefs.widgetIconFrameUntil = System.currentTimeMillis() + millis
            refreshAll(context)
            scheduleFrameHide(context)
        }

        /** 图标换了、或者别的地方改了设置，都调它把桌面上的图刷新一遍 */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, WidgetProvider::class.java)
            )
            ids.forEach { updateOne(context, manager, it) }
        }

        private fun updateOne(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val prefs = Prefs(context)
            val views = RemoteViews(context.packageName, R.layout.widget_change)

            val useCustom = prefs.widgetCustomIcon && WidgetIcons.hasCustomIcon(context)
            // 镂空模式：先露一会儿框，到点整块全透明，不挡壁纸（没选图也用内置图标的时候一样）
            val frameGone = prefs.widgetIconHollow &&
                System.currentTimeMillis() >= prefs.widgetIconFrameUntil
            if (frameGone) {
                views.setViewVisibility(R.id.widgetIcon, View.INVISIBLE)
            } else if (useCustom) {
                views.setViewVisibility(R.id.widgetIcon, View.VISIBLE)
                // 直接塞图片，不用文件地址：桌面会把地址缓存起来，
                // 换了新图标还显示旧的。
                val ok = runCatching {
                    val icon = customIconBitmap(context)
                    if (icon != null) {
                        views.setImageViewBitmap(R.id.widgetIcon, icon)
                        true
                    } else {
                        false
                    }
                }.getOrDefault(false)
                if (!ok) views.setImageViewResource(R.id.widgetIcon, WidgetIcons.res(prefs.widgetIcon))
            } else {
                // 亮框期间必须把可见性写回来：桌面会沿用上一次的 RemoteViews 状态，
                // 上一次如果是 INVISIBLE，这里不写 VISIBLE 就永远不亮
                views.setViewVisibility(R.id.widgetIcon, View.VISIBLE)
                views.setImageViewResource(R.id.widgetIcon, WidgetIcons.res(prefs.widgetIcon))
            }

            views.setOnClickPendingIntent(R.id.widgetRoot, tapIntent(context))
            manager.updateAppWidget(appWidgetId, views)
        }

        /** 到点把边框收起来：先用应用内的计时器，再用闹钟兜底。 */
        fun scheduleFrameHide(context: Context) {
            val prefs = Prefs(context)
            val until = prefs.widgetIconFrameUntil
            if (!prefs.widgetIconHollow || until <= 0L) return
            val remain = (until - System.currentTimeMillis()).coerceAtLeast(0L)

            val appContext = context.applicationContext
            Handler(Looper.getMainLooper()).postDelayed({
                refreshAll(appContext)
            }, remain + 150L)

            runCatching {
                val am = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val pi = PendingIntent.getBroadcast(
                    appContext,
                    4321,
                    Intent(appContext, WidgetProvider::class.java).setAction(ACTION_FRAME_HIDE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pi)
                val at = until + 200L
                runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
                    .onFailure { am.set(AlarmManager.RTC_WAKEUP, at, pi) }
            }
        }

        /** 读用户自己选的图标，缩到桌面够用的大小（别把桌面传爆）。 */
        private fun customIconBitmap(context: Context): Bitmap? = runCatching {
            val file = WidgetIcons.customIconFile(context)
            if (!file.exists()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 240) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val side = minOf(raw.width, raw.height)
            if (side <= 240) return raw
            val scaled = Bitmap.createScaledBitmap(raw, 240, 240, true)
            if (scaled !== raw) raw.recycle()
            scaled
        }.getOrNull()

        private fun tapIntent(context: Context): PendingIntent {
            val intent = Intent(context, WidgetProvider::class.java).setAction(ACTION_TAP)
            return PendingIntent.getBroadcast(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
