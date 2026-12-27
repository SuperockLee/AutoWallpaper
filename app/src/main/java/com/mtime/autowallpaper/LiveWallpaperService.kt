package com.mtime.autowallpaper

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * 自己画的那张壁纸（动态壁纸）。
 *
 * 系统自带的“设壁纸”每次都要把壁纸那一层重新建一遍，屏幕上就会闪黑半秒左右。
 * 换成我们自己画：换图只是把新图淡入到旧图上，一点黑都没有。
 * 代价是第一次要在系统弹窗里点一下“设为壁纸”（设置页有个按钮直接跳过去）。
 */
class LiveWallpaperService : WallpaperService() {

    /** 熄屏那一下把锁屏壁纸补上（写在 Manifest 里的接收器收不到 SCREEN_OFF，只能在这里挂）。 */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_OFF) return
            val app = applicationContext
            thread {
                runCatching { WallpaperEngine.syncLockIfNeeded(app) }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        alive = true
        Prefs(this).liveEnabled = true
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_EXPORTED
            )
        }
    }

    override fun onDestroy() {
        if (alive) {
            alive = false
            // 只有系统真的不再拿我们这张壁纸了（用户换成别的壁纸），才把模式标记关掉。
            // 系统重启我们的服务时别清标记，否则下一次换图会退回系统静态壁纸，把动态壁纸顶掉。
            runCatching {
                if (!viaSystemInfo(this)) Prefs(this).liveEnabled = false
            }
        }
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    override fun onCreateEngine(): Engine = EngineImpl()

    inner class EngineImpl : Engine() {

        private val handler = Handler(Looper.getMainLooper())
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dst = Rect()

        private var current: Bitmap? = null
        private var previous: Bitmap? = null
        private var fadeStart = 0L
        private var visible = false
        private var loadedStamp = 0L

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            if (visible) {
                attached = this
                val waiting = takePending()
                when {
                    waiting != null -> show(waiting)
                    current == null -> loadFromDisk()
                    else -> {
                        fadeStart = 0L
                        drawFrame()
                        loadFromDiskIfNewer()
                    }
                }
            } else if (attached === this) {
                attached = null
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            if (attached === this) attached = null
            super.onSurfaceDestroyed(holder)
        }

        /**
         * 刚被设成壁纸时，系统先建画布、后通知“可见”，顺序在每台机器上不一定一样。
         * 只要画布建好就补画一帧，否则那张图可能一直等不到重绘，桌面就黑着。
         */
        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            attached = this
            if (current == null) loadFromDisk() else {
                fadeStart = 0L
                drawFrame()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            attached = this
            if (current == null) loadFromDisk() else {
                fadeStart = 0L
                drawFrame()
            }
        }

        /** 换一张：新图盖着旧图淡入，不闪。 */
        fun show(bitmap: Bitmap) {
            val old = previous
            previous = current
            if (old != null && old !== previous) old.recycle()
            current = bitmap
            fadeStart = SystemClock.uptimeMillis()
            drawFrame()
        }

        private fun loadFromDisk() = loadDisk()

        private fun loadFromDiskIfNewer() = loadDisk()

        private fun loadDisk() {
            val app = applicationContext
            thread {
                val file = LiveImage.file(app)
                if (!file.exists()) return@thread
                val stamp = file.lastModified() * 1000 + file.length()
                if (stamp == loadedStamp) return@thread
                // 这张就是刚推上去的那张（同一次运行里存的），手里还画着它，别再多解码一遍
                if (stamp == savedStamp) {
                    handler.post { if (current != null) loadedStamp = stamp }
                    return@thread
                }
                val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                    ?: return@thread
                handler.post {
                    // 只有真画上去才算“这张已经载入过”；画布还没就绪就先扔掉，下次再来
                    if (visible && surfaceHolder.surface.isValid) {
                        loadedStamp = stamp
                        show(bmp)
                    } else {
                        bmp.recycle()
                    }
                }
            }
        }

        private fun drawFrame() {
            val holder = surfaceHolder
            if (!holder.surface.isValid) return
            val progress = if (fadeStart <= 0L) 1f else
                ((SystemClock.uptimeMillis() - fadeStart).toFloat() / FADE_MS).coerceIn(0f, 1f)

            var canvas: Canvas? = null
            try {
                // 优先用硬件画布：整屏两张图叠加交给 GPU 画，比 CPU 逐像素快得多，
                // 淡入才不会一顿一顿的（个别机型不支持就退回普通画布）。
                canvas = runCatching { holder.lockHardwareCanvas() }.getOrNull()
                    ?: holder.lockCanvas() ?: return
                canvas.drawColor(Color.BLACK)
                dst.set(0, 0, canvas.width, canvas.height)
                previous?.let { canvas.drawBitmap(it, null, dst, paint) }
                current?.let {
                    paint.alpha = (255 * progress).toInt().coerceIn(0, 255)
                    canvas.drawBitmap(it, null, dst, paint)
                    paint.alpha = 255
                }
            } catch (_: Throwable) {
            } finally {
                canvas?.let { runCatching { holder.unlockCanvasAndPost(it) } }
            }

            if (progress < 1f) {
                handler.postDelayed({ if (visible) drawFrame() }, 16)
            } else {
                val old = previous
                if (old != null && old !== current) {
                    old.recycle()
                    previous = null
                }
            }
        }
    }

    companion object {
        private const val FADE_MS = 380f
        private val lock = Any()

        @Volatile
        private var alive = false

        @Volatile
        private var attached: EngineImpl? = null

        @Volatile
        private var pending: Bitmap? = null

        /** 刚存到磁盘的那张图的时间戳（防止同一次运行里又把它解码一遍造成二次淡入） */
        @Volatile
        private var savedStamp = 0L

        private fun takePending(): Bitmap? = synchronized(lock) {
            val b = pending
            pending = null
            b
        }

        /**
         * 现在桌面壁纸是不是我们自己在画。
         * 系统接口读壁纸信息对普通应用经常返回空，所以主要看我们自己的服务在不在；
         * [waitMs] 用于刚被广播拉起来、服务还没就绪的那一下。
         */
        fun isActive(context: Context, waitMs: Long = 0): Boolean {
            if (alive || viaSystemInfo(context)) return true
            if (!Prefs(context).liveEnabled) return false
            val deadline = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(100)
                if (alive || viaSystemInfo(context)) return true
            }
            return false
        }

        private fun viaSystemInfo(context: Context): Boolean = runCatching {
            val raw = WallpaperManager.getInstance(context).wallpaperInfo?.serviceName ?: return false
            val comp = ComponentName.unflattenFromString(raw) ?: return false
            comp.packageName == context.packageName &&
                comp.className == LiveWallpaperService::class.java.name
        }.getOrDefault(false)

        /** 刚被设为动态壁纸时手里可能还没有图，把现在这张补进去，免得桌面一片黑。 */
        fun ensureImage(context: Context) {
            if (!isActive(context) || LiveImage.exists(context)) return
            val prefs = Prefs(context)
            val uri = prefs.lastAppliedUri
            if (uri.isEmpty()) return
            val app = context.applicationContext
            thread {
                runCatching { WallpaperEngine.apply(app, uri, prefs.cropMode, prefs.sizeMode) }
            }
        }

        /** 把一张已经裁好、缩放好的图交给我们自己画；同时存一份，重启后再拿出来用。 */
        fun push(context: Context, bitmap: Bitmap) {
            val app = context.applicationContext
            // 先画上去再存盘：存盘那点耗时不能挡着换图，否则点一下要愣半秒才动
            Handler(Looper.getMainLooper()).post {
                val engine = attached
                if (engine != null) {
                    engine.show(bitmap)
                } else {
                    synchronized(lock) {
                        pending?.recycle()
                        pending = bitmap
                    }
                }
            }
            thread {
                runCatching {
                    val file = LiveImage.file(app)
                    file.parentFile?.mkdirs()
                    // 先写临时文件再改名：万一写到一半这张图被回收了，也只坏临时文件，
                    // 原来那张还在，重启后不至于黑屏
                    val tmp = File(file.parentFile, "current.tmp")
                    FileOutputStream(tmp).use {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
                    }
                    tmp.renameTo(file)
                    savedStamp = file.lastModified() * 1000 + file.length()
                }
            }
        }
    }
}

object LiveImage {
    fun file(context: Context): File = File(context.filesDir, "live/current.jpg")
    fun exists(context: Context): Boolean = file(context).length() > 0
}
