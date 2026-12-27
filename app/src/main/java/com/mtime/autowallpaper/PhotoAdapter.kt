package com.mtime.autowallpaper

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

/**
 * 相册里的图片九宫格：点一下 = 放大看这张。
 * 这里只负责显示，不做删除/改名（相册的删除和重命名在相册列表页长按相册做）。
 */
class PhotoAdapter(
    private val context: Context,
    private val onTap: (Int) -> Unit
) : RecyclerView.Adapter<PhotoAdapter.Holder>() {

    private val items = ArrayList<String>()
    private val io = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())
    private val cellPx: Int = context.resources.displayMetrics.widthPixels / 3

    private val thumbs = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 10).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun submit(list: List<String>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun get(position: Int): String = items[position]

    fun count(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
        val gap = (2 * parent.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        view.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (cellPx - gap).coerceAtLeast(1)
        ).apply { setMargins(0, 0, 0, gap) }
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val uri = items[position]
        holder.image.tag = uri
        val cached = thumbs.get(uri)
        if (cached != null) {
            holder.image.setImageBitmap(cached)
        } else {
            holder.image.setImageDrawable(null)
            io.execute {
                val bmp = WallpaperEngine.loadPreview(context, uri, cellPx)
                if (bmp != null) {
                    thumbs.put(uri, bmp)
                    ui.post {
                        if (holder.image.tag == uri) holder.image.setImageBitmap(bmp)
                    }
                }
            }
        }
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onTap(pos)
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.photoImage)
    }
}