package com.mtime.autowallpaper

import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.util.Locale
import java.util.concurrent.Executors

/**
 * “相册”页：管理多个文件夹。
 * 加一个相册 = 授权一个文件夹；每本相册可以单独设生效时段（白天/晚上）。
 */
class AlbumsFragment : Fragment(R.layout.fragment_albums) {

    private lateinit var store: AlbumStore
    private lateinit var indexStore: IndexStore
    private lateinit var adapter: AlbumAdapter
    private var emptyHint: TextView? = null
    private var list: RecyclerView? = null

    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var scanning = false
    // 连着添加好几本相册时，后面的排队等前面扫完，不会被丢掉
    private val scanQueue = ArrayDeque<Pair<String, (Int) -> Unit>>()

    private val pickFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = context ?: return@registerForActivityResult
        runCatching {
            // 只读就够了：App 只看图、换壁纸，不会去改或删文件夹里的图片
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val name = ImageIndexer.displayName(uri)
        val album = Album(id = AlbumStore.newId(), name = name, uri = uri.toString())
        store.add(album)
        reload()
        toast(getString(R.string.album_scanning))
        scanAsync(album.id) { count ->
            if (count > 0) toast(getString(R.string.album_added, name, count))
            else toast(getString(R.string.album_scan_failed))
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = AlbumStore(requireContext())
        indexStore = IndexStore(requireContext())
        emptyHint = view.findViewById(R.id.emptyHint)
        list = view.findViewById(R.id.albumList)

        adapter = AlbumAdapter(
            requireContext().applicationContext,
            onToggle = { album, checked ->
                album.enabled = checked
                store.update(album)
                adapter.updateEnabled(album)
            },
            onClick = { album ->
                startActivity(AlbumDetailActivity.intentOf(requireContext(), album.id))
            },
            onRename = { album -> showEditDialog(album) },
            onDelete = { album -> confirmDelete(album) }
        )
        list?.layoutManager = LinearLayoutManager(requireContext())
        list?.adapter = adapter

        view.findViewById<MaterialButton>(R.id.addAlbumButton)
            .setOnClickListener { pickFolder.launch(null) }
        view.findViewById<MaterialButton>(R.id.setWallpaperButton)
            .setOnClickListener { openLiveWallpaperSetter() }
        view.findViewById<MaterialButton>(R.id.pinWidgetButton)
            .setOnClickListener { pinWidget() }

        reload()
    }

    /**
     * 一键把「换一张」小组件放到桌面：不再走系统那一长串小组件选择页，
     * 系统只弹一句“要添加吗”。放上去后图标先亮 10 秒（看清位置），随后整块全透明。
     */
    private fun pinWidget() {
        val ctx = requireContext()
        val manager = AppWidgetManager.getInstance(ctx)
        val provider = ComponentName(ctx, WidgetProvider::class.java)
        val prefs = Prefs(ctx)
        if (WidgetIcons.hasCustomIcon(ctx)) prefs.widgetCustomIcon = true

        // 桌面上已经有一个就别再加了（加多了会叠出好几个看不见的格子）
        if (manager.getAppWidgetIds(provider).isNotEmpty()) {
            WidgetProvider.showFrameFor(ctx)
            toast(getString(R.string.pin_widget_already))
            return
        }

        val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.isRequestPinAppWidgetSupported
        if (!supported) {
            showManualPinGuide()
            return
        }
        // 先把框立起来：新加的那一格一出现就是亮的，不会“加完看不见”
        WidgetProvider.showFrameFor(ctx)
        val callback = PendingIntent.getBroadcast(
            ctx,
            2001,
            Intent(ctx, WidgetProvider::class.java).setAction(WidgetProvider.ACTION_PIN_DONE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val requested = runCatching { manager.requestPinAppWidget(provider, null, callback) }
            .getOrDefault(false)
        if (!requested) {
            showManualPinGuide()
            return
        }
        toast(getString(R.string.pin_widget_hint))
        // 有的桌面（华为常见的这种）会弹“添加”确认，点完却没放上去。
        // 但桌面加格子有快有慢，桌面自己会回调 ACTION_PIN_DONE：
        // 只要它说过加上了（或桌子上确实出现了格子），就别再弹手动引导，免得瞎吓人。
        var tries = 0
        val checker = object : Runnable {
            override fun run() {
                if (!isAdded) return
                if (manager.getAppWidgetIds(provider).isNotEmpty()) return
                if (System.currentTimeMillis() - WidgetProvider.lastPinDoneAt < 20_000L) return
                tries++
                if (tries < 6) {
                    Handler(Looper.getMainLooper()).postDelayed(this, 2500L)
                } else {
                    showManualPinGuide()
                }
            }
        }
        Handler(Looper.getMainLooper()).postDelayed(checker, 2500L)
    }

    /** 有些手机（尤其华为）不放上去，就把手动添加的步骤讲清楚。 */
    private fun showManualPinGuide() {
        if (!isAdded || activity == null) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.pin_widget_guide_title)
            .setMessage(R.string.pin_widget_guide_body)
            .setPositiveButton(R.string.pin_widget_guide_ok, null)
            .show()
    }

    /** 进系统「设置壁纸」里本应用那一页（就是设成桌面动态壁纸的那个系统界面）。 */
    private fun openLiveWallpaperSetter() {
        val ctx = requireContext()
        // 先把现在这张图准备好，设完壁纸桌面立刻有图，不会空一下
        LiveWallpaperService.ensureImage(ctx.applicationContext)
        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(ctx.packageName, LiveWallpaperService::class.java.name)
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure {
            toast(getString(R.string.set_wallpaper_failed))
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        ui.removeCallbacksAndMessages(null)
        emptyHint = null
        list = null
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun reload() {
        if (!isAdded) return
        val albums = store.load()
        adapter.submit(albums)
        emptyHint?.visibility = if (albums.isEmpty()) View.VISIBLE else View.GONE
    }

    /** 后台把一个相册扫一遍，扫完刷新列表并回调数量。 */
    private fun scanAsync(albumId: String, onDone: (Int) -> Unit) {
        scanQueue.addLast(albumId to onDone)
        if (!scanning) startNextScan()
    }

    private fun startNextScan() {
        val job = scanQueue.removeFirstOrNull() ?: return
        val appContext = context?.applicationContext ?: return
        scanning = true
        val albumId = job.first
        val onDone = job.second
        io.execute {
            val album = AlbumStore(appContext).load().firstOrNull { it.id == albumId }
            val count = if (album != null) Rotation.rescanAlbum(appContext, album) else 0
            ui.post {
                scanning = false
                if (isAdded) {
                    reload()
                    onDone(count)
                }
                startNextScan()
            }
        }
    }

    /**
     * 重命名相册：改的是这本相册在 App 里显示的名字，顺便也能调它的生效时段。
     * 注意：动的只是 App 里的这本“相册”，手机文件夹里的图片一张都不会动。
     */
    private fun showEditDialog(album: Album) {
        val context = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }

        val nameInput = EditText(context).apply {
            setText(album.name)
            hint = getString(R.string.album_name_hint)
            setSingleLine()
        }
        container.addView(nameInput)

        container.addView(TextView(context).apply {
            text = getString(R.string.album_window_hint)
            textSize = 12f
            setPadding(0, dp(16), 0, dp(8))
        })

        val startHours = (0..23).map { String.format(Locale.getDefault(), "%02d:00", it) }
        val endHours = (1..24).map { String.format(Locale.getDefault(), "%02d:00", it) }

        val startSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, startHours)
            setSelection(album.startHour.coerceIn(0, 23))
        }
        val endSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, endHours)
            setSelection((album.endHour.coerceIn(1, 24)) - 1)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(label(context, getString(R.string.hour_start)))
        row.addView(startSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label(context, getString(R.string.hour_end)).apply {
            setPadding(dp(12), 0, 0, 0)
        })
        row.addView(endSpinner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        container.addView(row)

        AlertDialog.Builder(context)
            .setTitle(R.string.album_rename_title)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val newName = nameInput.text.toString().trim()
                album.name = newName.ifBlank { album.name }
                album.startHour = startSpinner.selectedItemPosition
                album.endHour = endSpinner.selectedItemPosition + 1
                store.update(album)
                reload()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun label(context: android.content.Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
        }

    private fun confirmDelete(album: Album) {
        AlertDialog.Builder(requireContext())
            .setMessage(getString(R.string.album_delete_confirm, album.name))
            .setPositiveButton(R.string.album_delete) { _, _ ->
                store.remove(album.id)
                indexStore.delete(album.id)
                reload()
                toast(getString(R.string.album_deleted))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
