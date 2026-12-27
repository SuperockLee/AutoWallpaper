package com.mtime.autowallpaper

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.io.File
import java.io.FileOutputStream

/**
 * 自己做的方形裁剪页：选好图就直接进来，双指缩放、单指拖动，
 * 框住想要的那一块，点“完成”存成小组件图标。
 *
 * 用系统裁剪界面不可靠（三星的裁剪页根本不把结果交回来），所以自己做。
 */
class IconCropActivity : AppCompatActivity() {

    private var cropView: CropView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val srcPath = intent?.getStringExtra(EXTRA_SRC)
        val bitmap = srcPath?.let { loadBitmap(it) }
        if (bitmap == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF000000.toInt())
        }

        val title = TextView(this).apply {
            text = "调整图标"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 17f
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(18)
            lp.bottomMargin = dp(10)
            layoutParams = lp
        }
        root.addView(title)

        val holder = FrameLayout(this)
        root.addView(
            holder,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val view = CropView(this, bitmap)
        cropView = view
        holder.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(dp(16), dp(12), dp(16), dp(24))
            layoutParams = lp
        }

        val cancel = MaterialButton(this).apply {
            text = "取消"
            backgroundTintList = android.content.res.ColorStateList.valueOf(0x22FFFFFF)
            setTextColor(0xFFFFFFFF.toInt())
            flatten(dp(16))
            setOnClickListener {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
        bar.addView(
            cancel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
        )

        val ok = MaterialButton(this).apply {
            text = "完成"
            backgroundTintList = android.content.res.ColorStateList
                .valueOf(ContextCompat.getColor(this@IconCropActivity, R.color.brand_primary))
            setTextColor(0xFFFFFFFF.toInt())
            flatten(dp(16))
            setOnClickListener { finishCrop() }
        }
        bar.addView(
            ok,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(8)
            }
        )
        root.addView(bar)

        setContentView(root)
    }

    private fun finishCrop() {
        val view = cropView
        if (view == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        val out = File(cacheDir, "crop").apply { mkdirs() }
            .resolve("icon_${System.currentTimeMillis()}.png")
        val bitmap = view.exportSquare(512)
        val saved = runCatching {
            FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            true
        }.getOrDefault(false)
        if (saved) {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_OUT, out.absolutePath))
        } else {
            setResult(RESULT_CANCELED)
        }
        finish()
    }

    private fun loadBitmap(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 2000 && bounds.outHeight / (sample * 2) >= 2000) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(path, opts)
    }.getOrNull()

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt() + 0

    /** 统一压平：去掉阴影和浮起动画，圆角统一。 */
    private fun MaterialButton.flatten(radiusPx: Int) {
        stateListAnimator = null
        elevation = 0f
        insetTop = 0
        insetBottom = 0
        cornerRadius = radiusPx
    }

    companion object {
        const val EXTRA_SRC = "src"
        const val EXTRA_OUT = "out"
    }

    /** 画图 + 手势的那个 View。 */
    private class CropView(context: Context, private val source: Bitmap) : View(context) {

        private val matrix = Matrix()
        private var scale = 1f
        private var tx = 0f
        private var ty = 0f
        private var minScale = 1f
        private var maxScale = 4f
        private val square = RectF()

        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val shadePaint = Paint().apply { color = 0x99000000.toInt() }
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFFFFFFFF.toInt()
        }

        private var lastX = 0f
        private var lastY = 0f
        private var downX = 0f
        private var downY = 0f
        private var startDistance = 0f
        private var startScale = 1f
        private var focusX = 0f
        private var focusY = 0f
        private var ready = false

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val side = minOf(w, h) * 0.86f
            val left = (w - side) / 2f
            val top = (h - side) / 2f
            square.set(left, top, left + side, top + side)
            minScale = maxOf(side / source.width, side / source.height)
            maxScale = minScale * 6f
            scale = minScale
            tx = square.centerX() - source.width * scale / 2f
            ty = square.centerY() - source.height * scale / 2f
            clamp()
            ready = true
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(0xFF000000.toInt())
            if (!ready) return
            matrix.setScale(scale, scale)
            matrix.postTranslate(tx, ty)
            canvas.drawBitmap(source, matrix, bitmapPaint)

            // 方框外压暗
            canvas.drawRect(0f, 0f, width.toFloat(), square.top, shadePaint)
            canvas.drawRect(0f, square.bottom, width.toFloat(), height.toFloat(), shadePaint)
            canvas.drawRect(0f, square.top, square.left, square.bottom, shadePaint)
            canvas.drawRect(square.right, square.top, width.toFloat(), square.bottom, shadePaint)
            canvas.drawRect(square, framePaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    lastY = event.y
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2) {
                        startDistance = distance(event)
                        startScale = scale
                        focusX = (event.getX(0) + event.getX(1)) / 2f
                        focusY = (event.getY(0) + event.getY(1)) / 2f
                        downX = focusX
                        downY = focusY
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2) {
                        val d = distance(event)
                        if (startDistance > 0f) {
                            val next = (startScale * (d / startDistance)).coerceIn(minScale, maxScale)
                            val ratio = next / scale
                            tx = focusX - (focusX - tx) * ratio
                            ty = focusY - (focusY - ty) * ratio
                            scale = next
                        }
                    } else {
                        tx += event.x - lastX
                        ty += event.y - lastY
                        lastX = event.x
                        lastY = event.y
                    }
                    clamp()
                    invalidate()
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    lastX = event.x
                    lastY = event.y
                    startDistance = 0f
                }
            }
            return true
        }

        private fun distance(event: MotionEvent): Float {
            if (event.pointerCount < 2) return 0f
            val dx = event.getX(0) - event.getX(1)
            val dy = event.getY(0) - event.getY(1)
            return kotlin.math.hypot(dx, dy)
        }

        /** 别把图拖出方框，方框里始终有图。 */
        private fun clamp() {
            val drawnW = source.width * scale
            val drawnH = source.height * scale
            val minTx = square.right - drawnW
            val maxTx = square.left
            val minTy = square.bottom - drawnH
            val maxTy = square.top
            tx = if (minTx > maxTx) (minTx + maxTx) / 2f else tx.coerceIn(minTx, maxTx)
            ty = if (minTy > maxTy) (minTy + maxTy) / 2f else ty.coerceIn(minTy, maxTy)
        }

        /** 把方框里的那块图切出来，缩成 size×size。 */
        fun exportSquare(size: Int): Bitmap {
            val left = ((square.left - tx) / scale).toInt().coerceAtLeast(0)
            val top = ((square.top - ty) / scale).toInt().coerceAtLeast(0)
            val side = (square.width() / scale).toInt()
                .coerceAtMost(minOf(source.width - left, source.height - top))
                .coerceAtLeast(1)
            val part = Bitmap.createBitmap(source, left, top, side, side)
            if (side == size) return part
            val scaled = Bitmap.createScaledBitmap(part, size, size, true)
            if (scaled !== part) part.recycle()
            return scaled
        }
    }
}
