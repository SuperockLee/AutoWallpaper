package com.mtime.autowallpaper

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.util.LruCache
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import java.util.concurrent.Executors

/**
 * 相册列表。每本一张满宽的大图，图下面压一条横条：
 * 左边勾选框 + “名字 (N图片)” + 生效时段。
 * 点横条（勾选框、文字、空白都算）= 启用/停用这本；点图片 = 进相册看图；
 * 长按相册 = 封面盖上来的操作层：重命名 / 删除 / 取消（针对 App 里的这本相册，不动手机里的图片）。
 */
class AlbumAdapter(
    private val context: Context,
    private val onToggle: (Album, Boolean) -> Unit,
    private val onClick: (Album) -> Unit,
    private val onRename: (Album) -> Unit = {},
    private val onDelete: (Album) -> Unit = {}
) : RecyclerView.Adapter<AlbumAdapter.Holder>() {

    private val items = mutableListOf<Album>()
    private val io = Executors.newFixedThreadPool(2)
    private val ui = Handler(Looper.getMainLooper())
    private val indexStore = IndexStore(context)

    /** 正打开着操作层（重命名/删除/取消）的那本相册，同一时间只有一本。 */
    private var actionAlbumId: String? = null

    /**
     * 封面缓存。没有它的时候，页面来回滑一下列表就会重新绑定，
     * 先把图清空再去后台解码，屏幕上就会闪一下白。
     */
    private val covers = object : LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt()
    ) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    /** 每本相册封面的主色（算过一次就记住），横条颜色跟着它走。 */
    private val tintOfAlbum = HashMap<String, Int>()
    private val tintByCover = object : LruCache<String, Int>(64) {}

    private companion object {
        const val PAYLOAD_BAR = "bar"

        /** 封面还没解码出来时先用原来的深藏蓝。 */
        const val DEFAULT_TINT = 0xFFA8541A.toInt()
    }

    fun submit(list: List<Album>) {
        items.clear()
        items.addAll(list)
        if (actionAlbumId != null && items.none { it.id == actionAlbumId }) actionAlbumId = null
        notifyDataSetChanged()
    }

    /** 关掉操作层（点了取消、或者选完要操作时都先收起来）。 */
    fun clearAction() {
        val id = actionAlbumId ?: return
        actionAlbumId = null
        val i = items.indexOfFirst { it.id == id }
        if (i >= 0) notifyItemChanged(i)
    }

    /** 打开某一本相册的操作层；原来开着别的就先把它收起来。 */
    private fun openAction(album: Album) {
        if (actionAlbumId == album.id) return
        val oldId = actionAlbumId
        actionAlbumId = album.id
        val old = items.indexOfFirst { it.id == oldId }
        if (old >= 0) notifyItemChanged(old)
        val now = items.indexOfFirst { it.id == album.id }
        if (now >= 0) notifyItemChanged(now)
    }

    /** 勾选状态变了：只重绘底下那条横条，不重新加载大图，点下去立刻有反应。 */
    fun updateEnabled(album: Album) {
        val index = items.indexOfFirst { it.id == album.id }
        if (index < 0) return
        items[index].enabled = album.enabled
        notifyItemChanged(index, PAYLOAD_BAR)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_album, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        bindBar(holder, items[position])
        bindCover(holder, items[position])
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            bindBar(holder, items[position])
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private fun bindBar(holder: Holder, album: Album) {
        holder.label.text = context.getString(R.string.album_bar_label, album.name, album.count)
        holder.window.text = album.windowLabel()
        val tint = tintOfAlbum[album.id]
        if (tint != null) {
            holder.bar.setBackgroundColor(barColor(tint, album.enabled))
        } else {
            holder.bar.setBackgroundResource(
                if (album.enabled) R.drawable.album_bar_on else R.drawable.album_bar_off
            )
        }
        holder.check.setImageResource(
            if (album.enabled) R.drawable.ic_album_check_on else R.drawable.ic_album_check_off
        )

        // 整条横条都能点；状态在点击的一刻再取，避免用到旧的启用状态
        holder.bar.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            val current = items[pos]
            onToggle(current, !current.enabled)
        }
        // 横条自己吃掉了触摸事件，长按也得在它身上接一次，不然按在横条上没反应
        holder.bar.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) openAction(items[pos])
            true
        }
        holder.card.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            val current = items[pos]
            // 操作层开着的时候点封面 = 收起来，不跳进相册
            if (current.id == actionAlbumId) {
                clearAction()
            } else {
                onClick(current)
            }
        }
        holder.card.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) openAction(items[pos])
            true
        }

        // 封面上的操作层：重命名 / 删除 / 取消
        val acting = album.id == actionAlbumId
        holder.actions.visibility = if (acting) View.VISIBLE else View.GONE
        holder.actionRename.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            val current = items[pos]
            clearAction()
            onRename(current)
        }
        holder.actionDelete.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            val current = items[pos]
            clearAction()
            onDelete(current)
        }
        holder.actionCancel.setOnClickListener { clearAction() }
    }

    private fun bindCover(holder: Holder, album: Album) {
        val first = indexStore.first(album.id)
        if (first.isNullOrBlank()) {
            holder.cover.tag = album.id
            holder.cover.setImageDrawable(null)
            return
        }

        val key = album.id + "|" + first
        val cached = covers.get(key)
        if (cached != null) {
            holder.cover.tag = album.id
            holder.cover.setImageBitmap(cached)
            applyTint(holder, album, key, cached)
            return
        }

        // 这个位置上原来放的是别的相册的封面，才需要先清掉；同一本就别清，清了会闪一下白
        if (holder.cover.tag != album.id) {
            holder.cover.setImageDrawable(null)
            holder.cover.tag = album.id
        }

        io.execute {
            val bitmap = WallpaperEngine.loadPreview(context, first, 900)
            if (bitmap != null) {
                covers.put(key, bitmap)
                ui.post {
                    if (holder.cover.tag == album.id) {
                        holder.cover.setImageBitmap(bitmap)
                        applyTint(holder, album, key, bitmap)
                    }
                }
            }
        }
    }

    /**
     * 横条颜色 = 封面里出现最多的那个颜色；
     * 最多的是白色（或接近白）就取第二多的，依此类推。
     */
    private fun applyTint(holder: Holder, album: Album, key: String, cover: android.graphics.Bitmap) {
        val color = tintByCover.get(key) ?: dominantColor(cover).also { tintByCover.put(key, it) }
        tintOfAlbum[album.id] = color
        val enabled = items.firstOrNull { it.id == album.id }?.enabled ?: album.enabled
        holder.bar.setBackgroundColor(barColor(color, enabled))
    }

    private fun dominantColor(cover: android.graphics.Bitmap): Int {
        val size = 40
        val small = android.graphics.Bitmap.createScaledBitmap(cover, size, size, false)
        val buckets = HashMap<Int, IntArray>()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p = small.getPixel(x, y)
                if (android.graphics.Color.alpha(p) < 128) continue
                val r = android.graphics.Color.red(p)
                val g = android.graphics.Color.green(p)
                val b = android.graphics.Color.blue(p)
                val bucket = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                val acc = buckets.getOrPut(bucket) { IntArray(4) }
                acc[0]++
                acc[1] += r
                acc[2] += g
                acc[3] += b
            }
        }
        if (small !== cover) small.recycle()
        if (buckets.isEmpty()) return DEFAULT_TINT

        // 按出现次数从多到少排：取出现最多的那个颜色；
        // 如果它（或者后面的）是白色/接近白，就顺延取下一个，直到取到有颜色的
        val sorted = buckets.values.sortedByDescending { it[0] }
        val hsv = FloatArray(3)
        for (acc in sorted) {
            val n = acc[0].coerceAtLeast(1)
            val r = acc[1] / n
            val g = acc[2] / n
            val b = acc[3] / n
            android.graphics.Color.RGBToHSV(r, g, b, hsv)
            val nearWhite = hsv[1] < 0.16f && hsv[2] > 0.82f
            val nearBlack = hsv[2] < 0.18f
            if (nearWhite || nearBlack) continue
            return android.graphics.Color.rgb(r, g, b)
        }
        // 整张封面都是白的：只好用最多的那个颜色
        val first = sorted.first()
        val n = first[0].coerceAtLeast(1)
        return android.graphics.Color.rgb(first[1] / n, first[2] / n, first[3] / n)
    }

    /**
     * 横条底色：就是封面主色本身，只在它太亮时压暗一点，保证白字看得清；
     * 停用的相册再压暗一档（颜色还是那个颜色）。
     */
    private fun barColor(color: Int, enabled: Boolean): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        hsv[2] = if (enabled) {
            hsv[2].coerceIn(0.18f, 0.60f)
        } else {
            (hsv[2] * 0.60f).coerceIn(0.10f, 0.36f)
        }
        val tinted = android.graphics.Color.HSVToColor(hsv)
        return android.graphics.Color.argb(
            if (enabled) 0xF2 else 0xD9,
            android.graphics.Color.red(tinted),
            android.graphics.Color.green(tinted),
            android.graphics.Color.blue(tinted)
        )
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val card: MaterialCardView = view.findViewById(R.id.albumCard)
        val cover: ImageView = view.findViewById(R.id.coverImage)
        val bar: View = view.findViewById(R.id.albumBar)
        val check: ImageView = view.findViewById(R.id.albumCheck)
        val label: TextView = view.findViewById(R.id.albumLabel)
        val window: TextView = view.findViewById(R.id.albumWindow)
        val actions: View = view.findViewById(R.id.albumActions)
        val actionRename: View = view.findViewById(R.id.actionRename)
        val actionDelete: View = view.findViewById(R.id.actionDelete)
        val actionCancel: View = view.findViewById(R.id.actionCancel)
    }
}
