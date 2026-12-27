package com.mtime.autowallpaper

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/**
 * 宽度由父容器决定，高度 = 宽度 × ratio。
 * 相册卡片用 0.46，接近旧版那种“一张大图”的比例。
 */
class AspectImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    var ratio: Float = 0.56f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        // 布局里写死了高度就按写死的高度来；没写才按比例算
        val fixed = layoutParams?.height ?: 0
        val height = if (fixed > 0) fixed else (width * ratio).toInt()
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        )
    }
}

