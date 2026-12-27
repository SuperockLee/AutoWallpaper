package com.mtime.autowallpaper

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

/**
 * 点开一本相册：把这本相册里的图片铺成九宫格，点一张可以放大看。
 *
 * 这一页只看图：不会删除、修改文件夹里的任何图片。
 * 删除/重命名相册是在相册列表页长按相册卡片做的。
 */
class AlbumDetailActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_ALBUM_ID = "album_id"

        fun intentOf(context: Context, albumId: String): Intent =
            Intent(context, AlbumDetailActivity::class.java).putExtra(EXTRA_ALBUM_ID, albumId)
    }

    private lateinit var store: AlbumStore
    private lateinit var indexStore: IndexStore
    private var album: Album? = null
    private lateinit var adapter: PhotoAdapter
    private lateinit var countView: TextView
    private var emptyView: TextView? = null

    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ALBUM_ID)
        store = AlbumStore(this)
        indexStore = IndexStore(this)
        val found = if (id == null) null else store.load().firstOrNull { it.id == id }
        if (found == null) {
            finish()
            return
        }
        album = found

        setContentView(R.layout.activity_album_detail)
        applyInsets()

        findViewById<TextView>(R.id.albumTitle).text = found.name
        countView = findViewById(R.id.albumCount)
        emptyView = findViewById(R.id.photoEmpty)

        adapter = PhotoAdapter(
            applicationContext,
            onTap = { position -> showViewer(position) }
        )
        val grid = findViewById<RecyclerView>(R.id.photoGrid)
        grid.layoutManager = GridLayoutManager(this, 3)
        grid.adapter = adapter

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }

        loadPhotos()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        io.shutdownNow()
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.detailRoot)
        val baseTop = root.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(view.paddingLeft, baseTop + bars.top, view.paddingRight, bars.bottom)
            insets
        }
    }

    private fun loadPhotos() {
        val current = album ?: return
        io.execute {
            val list = indexStore.load(current.id)
            ui.post {
                if (isFinishing) return@post
                adapter.submit(list)
                updateCount()
            }
        }
    }

    private fun updateCount() {
        val n = adapter.count()
        countView.text = getString(R.string.album_detail_count, n)
        emptyView?.visibility = if (n == 0) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ 点一下：放大看

    private fun showViewer(position: Int) {
        val uriString = adapter.get(position)
        val image = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        }
        dialog.setContentView(image)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        image.setOnClickListener { dialog.dismiss() }
        dialog.show()
        io.execute {
            val bmp = WallpaperEngine.loadPreview(applicationContext, uriString, 1800)
            ui.post {
                if (bmp != null && dialog.isShowing) image.setImageBitmap(bmp)
            }
        }
    }
}