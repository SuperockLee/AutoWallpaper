package com.mtime.autowallpaper

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 往桌面加小组件时先弹这个页面：挑一个内置图标，或者用自己相册里的图。
 *
 * 用自己的图走两步：先在手机自带的相册里挑一张，再进系统的裁剪界面自己框一块想要的，
 * 框完存成圆角小图标；已经设过的图还能再点“编辑”重新框一次。
 */
class WidgetConfigActivity : AppCompatActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var prefs: Prefs
    private var useCustom = false
    private var customPreview: ImageView? = null
    private var editButton: MaterialButton? = null
    private var cropOutputFile: File? = null
    private var pendingSourceFile: File? = null

    private val io = Executors.newSingleThreadExecutor()

    companion object {
        /** 边框显示多久（毫秒）：看得清位置就够了，之后自动全透明 */
        private const val FRAME_SHOW_MS = 10_000L
    }

    /** 打开这台手机自带的那款相册挑一张图（三星相册、小米相册、华为图库…）。 */
    private val pickImage = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        prepareAndCrop(uri)
    }

    /** 系统裁剪界面回来了。 */
    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(IconCropActivity.EXTRA_OUT)
        if (result.resultCode == RESULT_OK && path != null) {
            val file = File(path)
            if (file.exists() && file.length() > 0L) {
                saveIcon(Uri.fromFile(file))
                return@registerForActivityResult
            }
        }
        // 什么都没裁出来：退回用原图保存，别让用户白选一张
        val origin = pendingSourceFile
        if (result.resultCode == RESULT_OK && origin != null && origin.exists()) {
            saveIcon(Uri.fromFile(origin))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 用户直接返回就不添加小组件
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        prefs = Prefs(this)
        useCustom = prefs.widgetCustomIcon && WidgetIcons.hasCustomIcon(this)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.setPadding(dp(20), dp(32), dp(20), dp(24))
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.surface_light))

        val title = TextView(this)
        title.text = getString(R.string.widget_pick_title)
        title.textSize = 20f
        title.setTextColor(ContextCompat.getColor(this, R.color.text_primary_light))
        root.addView(title)

        // 自己选图片那一行：预览 + 选图 + 编辑
        val customRow = LinearLayout(this)
        customRow.orientation = LinearLayout.HORIZONTAL
        customRow.gravity = Gravity.CENTER_VERTICAL
        val customRowLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        customRowLp.topMargin = dp(10)
        root.addView(customRow, customRowLp)

        val preview = ImageView(this)
        preview.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        preview.visibility = if (useCustom) View.VISIBLE else View.GONE
        if (useCustom) preview.setImageURI(WidgetIcons.customIconUri(this))
        customPreview = preview
        customRow.addView(preview)

        val customButton = MaterialButton(this)
        customButton.text = getString(R.string.widget_use_my_image)
        customButton.backgroundTintList = android.content.res.ColorStateList.valueOf(0x00000000)
        customButton.setTextColor(ContextCompat.getColor(this, R.color.brand_primary))
        customButton.flatten(dp(16))
        customButton.setOnClickListener { openGallery() }
        customRow.addView(customButton)

        // 已经设过自己图片时，可以再框一次
        val edit = MaterialButton(this)
        edit.text = getString(R.string.widget_edit_my_image)
        edit.backgroundTintList = android.content.res.ColorStateList.valueOf(0x00000000)
        edit.setTextColor(ContextCompat.getColor(this, R.color.text_secondary_light))
        edit.visibility = if (useCustom) View.VISIBLE else View.GONE
        edit.flatten(dp(16))
        edit.setOnClickListener { cropExistingIcon() }
        editButton = edit
        customRow.addView(edit)

        val confirm = MaterialButton(this)
        confirm.text = getString(R.string.widget_pick_ok)
        confirm.backgroundTintList = android.content.res.ColorStateList
            .valueOf(ContextCompat.getColor(this, R.color.brand_primary))
        confirm.setTextColor(0xFFFFFFFF.toInt())
        confirm.setPadding(dp(8), dp(15), dp(8), dp(15))
        confirm.flatten(dp(16))
        val confirmLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        confirmLp.topMargin = dp(22)
        root.addView(confirm, confirmLp)

        val cancel = MaterialButton(this)
        cancel.text = getString(R.string.widget_pick_cancel)
        cancel.backgroundTintList = android.content.res.ColorStateList.valueOf(0x00000000)
        cancel.setTextColor(ContextCompat.getColor(this, R.color.text_secondary_light))
        cancel.flatten(dp(16))
        val cancelLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        cancelLp.topMargin = dp(8)
        root.addView(cancel, cancelLp)

        confirm.setOnClickListener {
            // 页面上不再选内置图标：用自己的图就用图，没有就沿用原来那个
            if (WidgetIcons.hasCustomIcon(this)) {
                prefs.widgetCustomIcon = true
            } else {
                prefs.widgetCustomIcon = false
            }
            showFrameForAWhile()
            WidgetProvider.refreshAll(this)
            val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, result)
            finish()
        }
        cancel.setOnClickListener { finish() }

        setContentView(root)
    }

    /** 统一压平：去掉阴影和浮起动画，圆角统一，界面更沉浸。 */
    private fun MaterialButton.flatten(radiusPx: Int) {
        stateListAnimator = null
        elevation = 0f
        insetTop = 0
        insetBottom = 0
        cornerRadius = radiusPx
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    // ------------------------------------------------------------ 调用手机自带相册

    private fun openGallery() {
        galleryIntent()?.let { intent ->
            if (runCatching { pickImage.launch(intent) }.isSuccess) return
        }
        // 兜底：让系统自己弹选择器，别让用户卡住
        val plain = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        if (runCatching { pickImage.launch(plain) }.isFailure) {
            Toast.makeText(this, "这台手机没有可用的相册", Toast.LENGTH_SHORT).show()
        }
    }

    /** 这台手机是什么品牌，就用那个品牌自带的相册。 */
    private fun galleryIntent(): Intent? {
        oemGalleryPackages().forEach { pkg ->
            pickIntentFor(pkg)?.let { return it }
        }
        // 品牌没认出来，就在系统里找名字像相册的应用
        val probes = listOf(
            Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        )
        for (probe in probes) {
            val hit = runCatching { packageManager.queryIntentActivities(probe, 0) }
                .getOrDefault(emptyList())
                .firstOrNull { info ->
                    val p = info.activityInfo.packageName.lowercase()
                    p.contains("gallery") || p.contains("album") || p.contains("photos")
                } ?: continue
            pickIntentFor(hit.activityInfo.packageName)?.let { return it }
        }
        return null
    }

    private fun pickIntentFor(pkg: String): Intent? {
        val get = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            setPackage(pkg)
        }
        if (runCatching { get.resolveActivity(packageManager) }.getOrNull() != null) return get

        val pick = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
            setPackage(pkg)
        }
        if (runCatching { pick.resolveActivity(packageManager) }.getOrNull() != null) return pick
        return null
    }

    private fun oemGalleryPackages(): List<String> {
        val brand = (Build.BRAND + " " + Build.MANUFACTURER).lowercase()
        val own = when {
            brand.contains("samsung") -> listOf("com.sec.android.gallery3d")
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                listOf("com.miui.gallery")
            brand.contains("honor") -> listOf("com.hihonor.photos")
            brand.contains("huawei") -> listOf("com.huawei.photos", "com.huawei.gallery")
            brand.contains("oneplus") ->
                listOf("com.oneplus.gallery", "com.oplus.gallery3d", "com.coloros.gallery3d")
            brand.contains("oppo") || brand.contains("realme") ->
                listOf("com.oplus.gallery3d", "com.coloros.gallery3d")
            brand.contains("vivo") || brand.contains("iqoo") ->
                listOf("com.vivo.gallery", "com.bbk.album")
            brand.contains("meizu") -> listOf("com.meizu.media.gallery")
            brand.contains("motorola") || brand.contains("lenovo") ->
                listOf("com.motorola.MotGallery2", "com.lenovo.gallery")
            brand.contains("sony") -> listOf("com.sonymobile.album", "com.sonyericsson.album")
            brand.contains("asus") -> listOf("com.asus.gallery")
            brand.contains("nokia") -> listOf("com.hmdglobal.gallery")
            else -> emptyList()
        }
        return own + listOf("com.android.gallery3d")
    }

    // ------------------------------------------------------------ 选图 → 裁剪 → 保存

    /**
     * 相册回来的图先复制一份到自己缓存目录，再交给系统裁剪界面。
     * 直接用相册给的地址交给别的应用，经常因为没授权而读不出来。
     */
    private fun prepareAndCrop(source: Uri) {
        io.execute {
            val bitmap = loadBitmap(source)
            if (bitmap == null) {
                runOnUiThread {
                    Toast.makeText(this, "这张图读不出来，换一张试试", Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            val dir = File(cacheDir, "crop").apply { mkdirs() }
            // 用 PNG 存：纯黑/透明这类图用 JPEG 会掉色，裁剪界面也更容易写坏
            val copy = File(dir, "src.png")
            val ok = runCatching {
                FileOutputStream(copy).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                true
            }.getOrDefault(false)
            bitmap.recycle()
            pendingSourceFile = copy
            runOnUiThread {
                if (!ok) {
                    Toast.makeText(this, "这张图读不出来，换一张试试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                // 选好图就直接进裁剪页，自己框一块要的部分
                launchCrop(copy)
            }
        }
    }

    /** 对已经设好的图标再框一次。 */
    private fun cropExistingIcon() {
        if (!WidgetIcons.hasCustomIcon(this)) return
        io.execute {
            val bitmap = loadBitmap(WidgetIcons.customIconUri(this)) ?: return@execute
            val dir = File(cacheDir, "crop").apply { mkdirs() }
            val copy = File(dir, "src.png")
            val ok = runCatching {
                FileOutputStream(copy).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                true
            }.getOrDefault(false)
            bitmap.recycle()
            pendingSourceFile = copy
            runOnUiThread {
                if (ok) launchCrop(copy) else Toast
                    .makeText(this, "这张图读不出来，换一张试试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 打开自带的方形裁剪页。 */
    private fun launchCrop(source: File) {
        val intent = Intent(this, IconCropActivity::class.java)
            .putExtra(IconCropActivity.EXTRA_SRC, source.absolutePath)
        runCatching { cropLauncher.launch(intent) }
            .onFailure { saveIcon(Uri.fromFile(source)) }
    }

    /** 手机里能裁剪的应用挑一个，别让系统弹“用哪个应用打开”。 */
    private fun pickCropActivity(intent: Intent): android.content.ComponentName? {
        val handlers = runCatching { packageManager.queryIntentActivities(intent, 0) }
            .getOrDefault(emptyList())
        if (handlers.isEmpty()) return null
        fun pick(vararg keys: String) = handlers.firstOrNull { info ->
            val p = info.activityInfo.packageName.lowercase()
            val n = info.activityInfo.name.lowercase()
            keys.any { p.contains(it) || n.contains(it) }
        }
        val chosen = pick("gallery3d", "photoeditor", "sec.android.gallery")
            ?: pick("photos")
            ?: handlers.first()
        return android.content.ComponentName(chosen.activityInfo.packageName, chosen.activityInfo.name)
    }

    /** 裁剪界面直接把图交回来了，先落到缓存文件再走正常流程。 */
    private fun saveBitmapAsIcon(bitmap: Bitmap) {
        io.execute {
            val dir = File(cacheDir, "crop").apply { mkdirs() }
            val out = File(dir, "data_${System.currentTimeMillis()}.png")
            val ok = runCatching {
                FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (ok) {
                    saveIcon(Uri.fromFile(out))
                } else {
                    Toast.makeText(this, "没拿到裁好的图，再试一次", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 把（裁好的）图做成圆角方形图标存下来。 */
    private fun saveIcon(source: Uri) {
        io.execute {
            val saved = runCatching {
                val source2 = loadBitmap(source) ?: return@runCatching false
                val side = minOf(source2.width, source2.height)
                val square = Bitmap.createBitmap(
                    source2, (source2.width - side) / 2, (source2.height - side) / 2, side, side
                )
                val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
                // 纯黑这种没内容的图会做成“中间镂空”的框，所以要记下来
                val hollow = isBlank(scaled) && luminance(scaled) < 30f
                val rounded = roundedIcon(scaled)
                prefs.widgetIconHollow = hollow
                val file = WidgetIcons.customIconFile(this)
                file.parentFile?.mkdirs()
                FileOutputStream(file).use { rounded.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (rounded !== scaled) rounded.recycle()
                if (scaled !== square) scaled.recycle()
                if (square !== source2) square.recycle()
                source2.recycle()
                true
            }.getOrDefault(false)

            runOnUiThread {
                if (!saved) {
                    Toast.makeText(this, "这张图读不出来，换一张试试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val uri = WidgetIcons.customIconUri(this)
                useCustom = true
                prefs.widgetCustomIcon = true
                customPreview?.setImageURI(null)
                customPreview?.setImageURI(uri)
                customPreview?.visibility = View.VISIBLE
                editButton?.visibility = View.VISIBLE
                showFrameForAWhile()
                WidgetProvider.refreshAll(this)
            }
        }
    }

    /**
     * 镂空的图标先显示一圈边框，让用户看清它放在桌面的哪个位置，
     * 十几秒后边框自动消失，整块变成全透明（照样点得到）。
     */
    private fun showFrameForAWhile() {
        prefs.widgetIconFrameUntil = if (prefs.widgetIconHollow) {
            System.currentTimeMillis() + FRAME_SHOW_MS
        } else {
            0L
        }
        WidgetProvider.scheduleFrameHide(this)
    }

    /** 读图时先算采样率，大图不会把内存撑爆。 */    private fun loadBitmap(uri: Uri, maxSide: Int = 1600): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (uri.scheme == "file") {
            BitmapFactory.decodeFile(uri.path, bounds)
        } else {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        if (uri.scheme == "file") {
            BitmapFactory.decodeFile(uri.path, opts)
        } else {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    }.getOrNull()

    /**
     * 切成带圆角的正方图，跟桌面图标一个样子。
     *
     * 纯黑、全透明的图会把中间挖空，只留一圈边：桌面上能看清图标在哪，
     * 框里面直接透出壁纸。
     */
    private fun roundedIcon(source: Bitmap): Bitmap {
        val size = source.width
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        val radius = size * 0.24f
        val blank = isBlank(source)
        val luma = luminance(source)
        val hollow = blank && luma < 30f

        if (!hollow) {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.shader = android.graphics.BitmapShader(
                source,
                android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(
                android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()),
                radius,
                radius,
                paint
            )
        }

        if (blank) {
            if (hollow) {
                // 双层边：外深内浅，白壁纸和黑壁纸上都看得出这个框
                drawRing(canvas, size, radius, size * 0.030f, size * 0.030f, 0x66000000.toInt())
                drawRing(canvas, size, radius, size * 0.048f, size * 0.018f, 0xE6FFFFFF.toInt())
            } else {
                // 纯白这类浅色图：保留填充，描一圈淡边
                val color = if (luma > 140f) 0x40000000 else 0x40FFFFFF
                drawRing(canvas, size, radius, size * 0.020f, size * 0.020f, color)
            }
        }
        return output
    }

    private fun drawRing(
        canvas: android.graphics.Canvas,
        size: Int,
        radius: Float,
        inset: Float,
        width: Float,
        color: Int
    ) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = width
            this.color = color
        }
        val left = inset
        val right = size - inset
        canvas.drawRoundRect(
            android.graphics.RectF(left, left, right, right),
            radius,
            radius,
            paint
        )
    }

    /** 中间那个像素的亮度，用来判断这张图是深色还是浅色。 */
    private fun luminance(source: Bitmap): Float {
        val c = source.getPixel(source.width / 2, source.height / 2)
        return android.graphics.Color.red(c) * 0.299f +
            android.graphics.Color.green(c) * 0.587f +
            android.graphics.Color.blue(c) * 0.114f
    }

    /** 近似纯色／没有内容的图：算出这块图基本是同一个颜色。 */
    private fun isBlank(source: Bitmap): Boolean {
        val sample = Bitmap.createScaledBitmap(source, 24, 24, true)
        var min = 255
        var max = 0
        val buckets = HashSet<Int>()
        for (y in 0 until 24) {
            for (x in 0 until 24) {
                val c = sample.getPixel(x, y)
                val r = android.graphics.Color.red(c)
                val g = android.graphics.Color.green(c)
                val b = android.graphics.Color.blue(c)
                val v = (r + g + b) / 3
                if (v < min) min = v
                if (v > max) max = v
                buckets.add((r / 16 shl 8) or (g / 16 shl 4) or (b / 16))
            }
        }
        if (sample !== source) sample.recycle()
        return max - min < 14 || buckets.size <= 2
    }
}
