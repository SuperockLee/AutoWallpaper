package com.mtime.autowallpaper

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

/**
 * 桌面小组件可用的图标：5 个内置的，外加“用我自己的图片”。
 * 内置图标的下标存进 Prefs.widgetIcon；自定义图片存在私有目录，靠 FileProvider 交给桌面读。
 */
object WidgetIcons {

    val resources = intArrayOf(
        R.drawable.ic_widget_photo,
        R.drawable.ic_widget_brush,
        R.drawable.ic_widget_grid,
        R.drawable.ic_widget_palette,
        R.drawable.ic_widget_bolt
    )

    fun res(index: Int): Int = resources.getOrElse(index) { resources[0] }

    fun name(context: Context, index: Int): String {
        val names = context.resources.getStringArray(R.array.widget_icon_names)
        return names.getOrElse(index) { names[0] }
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- 自定义图标

    fun customIconFile(context: Context): File =
        File(File(context.filesDir, "widget_icon"), "custom.png")

    fun customIconUri(context: Context): Uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.widgeticon",
        customIconFile(context)
    )

    fun hasCustomIcon(context: Context): Boolean = customIconFile(context).exists()

    /** 桌面进程要能读到这张图，给它所在的桌面应用临时授权。 */
    fun grantToLaunchers(context: Context, uri: Uri) {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = runCatching {
            context.packageManager.queryIntentActivities(home, 0)
        }.getOrDefault(emptyList())
        launchers.forEach { info ->
            runCatching {
                context.grantUriPermission(
                    info.activityInfo.packageName,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
    }
}

/** 一排图标，点哪个选中哪个；选中的那个加一圈蓝边。 */
class WidgetIconPicker(context: Context, initial: Int) : LinearLayout(context) {

    var selected: Int = initial.coerceIn(0, WidgetIcons.resources.size - 1)
        private set

    private val cells = ArrayList<LinearLayout>()
    private val rings = ArrayList<FrameLayout>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, WidgetIcons.dp(context, 8), 0, WidgetIcons.dp(context, 4))

        WidgetIcons.resources.forEachIndexed { index, resId ->
            val cell = LinearLayout(context)
            cell.orientation = VERTICAL
            cell.gravity = Gravity.CENTER
            cell.isClickable = true
            cell.isFocusable = true

            // 蓝色选中框只包住图标，不圈到下面的文字
            val ring = FrameLayout(context)
            ring.setPadding(
                WidgetIcons.dp(context, 5),
                WidgetIcons.dp(context, 5),
                WidgetIcons.dp(context, 5),
                WidgetIcons.dp(context, 5)
            )
            val image = ImageView(context)
            image.setImageResource(resId)
            image.scaleType = ImageView.ScaleType.FIT_CENTER
            ring.addView(
                image,
                FrameLayout.LayoutParams(
                    WidgetIcons.dp(context, 34),
                    WidgetIcons.dp(context, 34),
                    Gravity.CENTER
                )
            )
            cell.addView(
                ring,
                LayoutParams(WidgetIcons.dp(context, 48), WidgetIcons.dp(context, 48))
            )

            val label = TextView(context)
            label.text = WidgetIcons.name(context, index)
            label.textSize = 11f
            label.gravity = Gravity.CENTER
            label.setTextColor(ContextCompat.getColor(context, R.color.text_secondary_light))
            cell.addView(label)

            cell.setOnClickListener { select(index) }

            val lp = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            val gap = WidgetIcons.dp(context, 4)
            lp.setMargins(gap, 0, gap, 0)
            addView(cell, lp)
            cells.add(cell)
            rings.add(ring)
        }
        applySelection()
    }

    fun select(index: Int) {
        selected = index.coerceIn(0, WidgetIcons.resources.size - 1)
        applySelection()
    }

    /** 选了“我自己的图片”时，把内置图标的选中框都去掉 */
    fun selectNone() {
        selected = -1
        applySelection()
    }

    private fun applySelection() {
        rings.forEachIndexed { index, ring ->
            ring.background = if (index == selected) {
                ContextCompat.getDrawable(context, R.drawable.widget_icon_ring)
            } else {
                null
            }
        }
        cells.forEachIndexed { index, cell ->
            cell.alpha = if (index == selected) 1f else 0.5f
        }
    }
}
