package com.mtime.autowallpaper

import android.app.WallpaperManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.PowerManager
import kotlin.math.max
import kotlin.math.min

/**
 * 把一张图片设成壁纸。
 *
 * 三件事必须做对：
 * 1. 大图先算采样率再解码，否则几千万像素的照片直接把内存打爆；
 * 2. 图片比例和屏幕比例不一样时要有个处理策略：填满 / 完整 / 拉伸；
 * 3. 目标尺寸可以是屏幕，也可以是桌面用的正方形大图。
 */
object WallpaperEngine {

    const val CROP_FILL = 0      // 填满屏幕，多出来的裁掉（默认）
    const val CROP_FIT = 1       // 完整显示，左右或上下留黑边
    const val CROP_STRETCH = 2   // 拉满，比例会变形

    const val SIZE_DISPLAY = 0   // 按屏幕分辨率
    const val SIZE_LAUNCHER = 1  // 按桌面尺寸（正方形）

    private const val MAX_PIXELS = 32_000_000L

    /**
     * 换壁纸。只设“桌面”这一张：同时设锁屏会让系统把两层都重画一遍，
     * 屏幕上就会闪一下黑；锁屏那张改成熄屏后再悄悄补上（见 [syncLockIfNeeded]）。
     */
    fun apply(context: Context, uriString: String, cropMode: Int, sizeMode: Int): Result<Unit> =
        runCatching {
            val prefs = Prefs(context)
            // 只要这台手机是“我们自己在画”的模式，就绝不调用系统设壁纸接口：
            // 那个接口会直接把动态壁纸换成静态图，一旦换了就再也回不来。
            // 所以除了真的没开动态壁纸，一律走自己画这条路。
            if (prefs.liveEnabled || LiveWallpaperService.isActive(context, waitMs = 1200)) {
                // 自己画的时候必须按屏幕比例出图：正方形图铺到长屏上会被横向压扁
                LiveWallpaperService.push(context, build(context, uriString, cropMode, SIZE_DISPLAY))
                // 换图的时候绝不碰系统的设壁纸接口（连锁屏那张也不设）：
                // 系统一收到“锁屏壁纸变了”，就要重算模糊图、还要通知桌面重载壁纸，
                // 屏幕上就会闪一下、还卡。锁屏那张留到熄屏后再补，那时屏幕是黑的。
                Prefs(context).lockSynced = false
                // 如果这会儿屏幕本来就是黑的（定时换图），顺手把锁屏也补上，反正看不见
                val interactive = runCatching {
                    (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
                }.getOrDefault(true)
                if (!interactive) {
                    kotlin.concurrent.thread {
                        runCatching { syncLockIfNeeded(context.applicationContext) }
                    }
                }
                return@runCatching
            }

            // 屏幕黑着的时候（比如半夜的定时换图）顺便把锁屏也设了，反正看不见
            val interactive = runCatching {
                (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
            }.getOrDefault(true)
            val flags = if (interactive) {
                WallpaperManager.FLAG_SYSTEM
            } else {
                WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
            }

            val bitmap = build(context, uriString, cropMode, sizeMode)
            try {
                WallpaperManager.getInstance(context).setBitmap(bitmap, null, true, flags)
            } finally {
                bitmap.recycle()
            }
            Prefs(context).lockSynced = !interactive
        }

    /** 熄屏时补设锁屏壁纸：这时屏幕是黑的，系统重画也看不见。 */
    fun syncLockIfNeeded(context: Context): Boolean {
        val prefs = Prefs(context)
        if (prefs.lockSynced) return false
        val uri = prefs.lastAppliedUri
        if (uri.isEmpty()) {
            prefs.lockSynced = true
            return false
        }
        // 动态壁纸模式下桌面上那张已经按屏幕尺寸存好了，直接拿它去设锁屏：
        // 省掉再解码一遍原图，熄屏那一瞬间不会卡。
        if (prefs.liveEnabled) {
            val prepared = runCatching {
                BitmapFactory.decodeFile(LiveImage.file(context).absolutePath)
            }.getOrNull()
            if (prepared != null) {
                val ok = runCatching {
                    try {
                        WallpaperManager.getInstance(context)
                            .setBitmap(prepared, null, true, WallpaperManager.FLAG_LOCK)
                    } finally {
                        prepared.recycle()
                    }
                }.isSuccess
                if (ok) {
                    prefs.lockSynced = true
                    return true
                }
            }
        }
        return setLockWallpaper(context, uri, prefs.cropMode, prefs.sizeMode)
    }

    /** 只设锁屏那一张。 */
    fun setLockWallpaper(context: Context, uriString: String, cropMode: Int, sizeMode: Int): Boolean {
        val ok = runCatching {
            val bitmap = build(context, uriString, cropMode, sizeMode)
            try {
                WallpaperManager.getInstance(context)
                    .setBitmap(bitmap, null, true, WallpaperManager.FLAG_LOCK)
            } finally {
                bitmap.recycle()
            }
        }.isSuccess
        if (ok) Prefs(context).lockSynced = true
        return ok
    }

    /** 读完图、裁好、缩放成屏幕（或桌面）尺寸的那张最终图。 */
    private fun build(context: Context, uriString: String, cropMode: Int, sizeMode: Int): Bitmap {
        val uri = Uri.parse(uriString)
        val dm = context.resources.displayMetrics
        var targetW = dm.widthPixels.coerceAtLeast(720)
        var targetH = dm.heightPixels.coerceAtLeast(1280)
        if (sizeMode == SIZE_LAUNCHER) {
            val side = max(targetW, targetH)
            targetW = side
            targetH = side
        }

        val src = decodeSampled(context.contentResolver, uri, targetW, targetH)
            ?: error("图片无法读取（可能已被移动或删除）")

        val bitmap = render(src, targetW, targetH, cropMode)
        if (bitmap !== src) src.recycle()
        return bitmap
    }

    /** 只解码一张缩略图，用来在界面上做预览。 */
    fun loadPreview(context: Context, uriString: String, targetPx: Int): Bitmap? =
        runCatching {
            decodeSampled(context.contentResolver, Uri.parse(uriString), targetPx, targetPx)
        }.getOrNull()

    private fun decodeSampled(
        resolver: ContentResolver,
        uri: Uri,
        targetW: Int,
        targetH: Int
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetW &&
            bounds.outHeight / (sample * 2) >= targetH
        ) {
            sample *= 2
        }
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight.toLong() / sample) > MAX_PIXELS) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun render(src: Bitmap, targetW: Int, targetH: Int, cropMode: Int): Bitmap =
        when (cropMode) {
            CROP_FIT -> drawInBox(src, targetW, targetH, fit = true)
            CROP_STRETCH -> drawInBox(src, targetW, targetH, fit = false)
            else -> centerCrop(src, targetW, targetH)
        }

    /** 居中裁切填满：不改变比例，多余部分切掉。 */
    private fun centerCrop(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = max(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
        val scaledW = (src.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
        val x = ((scaledW - targetW) / 2).coerceAtLeast(0)
        val y = ((scaledH - targetH) / 2).coerceAtLeast(0)
        val width = targetW.coerceAtMost(scaled.width - x)
        val height = targetH.coerceAtMost(scaled.height - y)
        val result = Bitmap.createBitmap(scaled, x, y, width, height)
        if (result !== scaled && scaled !== src) scaled.recycle()
        return result
    }

    /** 完整显示（fit）或直接拉满（stretch），都画在一张目标尺寸的新图上。 */
    private fun drawInBox(src: Bitmap, targetW: Int, targetH: Int, fit: Boolean): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val rect = if (fit) {
            val scale = min(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
            val w = src.width * scale
            val h = src.height * scale
            val left = (targetW - w) / 2f
            val top = (targetH - h) / 2f
            RectF(left, top, left + w, top + h)
        } else {
            RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        }
        canvas.drawBitmap(src, null, rect, paint)
        return out
    }
}
