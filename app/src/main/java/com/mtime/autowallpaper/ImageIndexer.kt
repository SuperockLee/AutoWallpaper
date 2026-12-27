package com.mtime.autowallpaper

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

/**
 * 把一个“用户授权的文件夹”变成一串图片 URI。
 *
 * 只用 SAF（DocumentFile）遍历，不碰 MediaStore，也不申请任何读取照片的权限：
 * 你授权哪个文件夹，就只能读到那个文件夹里的东西，卸载或撤回授权后立刻失效。
 * 代价是几千张图要扫一两秒，所以扫描一律放后台线程，并缓存结果。
 */
object ImageIndexer {

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif"
    )

    private const val MAX_DEPTH = 3
    private const val MAX_FILES = 20000

    fun scan(context: Context, treeUri: Uri): List<String> {
        val root = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<String>()
        traverse(root, out, 0)
        return out
    }

    private fun traverse(dir: DocumentFile, out: MutableList<String>, depth: Int) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        // 先收当前层的图片，再进子目录，保证同一层的顺序稳定
        for (child in children) {
            if (out.size >= MAX_FILES) return
            if (child.isDirectory) continue
            if (isImage(child)) out.add(child.uri.toString())
        }
        for (child in children) {
            if (out.size >= MAX_FILES) return
            if (child.isDirectory) traverse(child, out, depth + 1)
        }
    }

    private fun isImage(file: DocumentFile): Boolean {
        val mime = file.type
        if (mime != null && mime.startsWith("image/")) return true
        val name = file.name ?: return false
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /** 授权是否还在（用户可能清除了权限或重装过）。 */
    fun hasPermission(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }

    /** 从树 URI 反推一个人类可读的路径，例如 Pictures/BZBT。 */
    fun displayPath(treeUri: Uri): String = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val path = docId.substringAfter(':', docId)
        if (path.isBlank()) "存储根目录" else path
    }.getOrDefault(treeUri.toString())

    /** 文件夹名，用作相册默认名称。 */
    fun displayName(treeUri: Uri): String {
        val path = displayPath(treeUri)
        return path.substringAfterLast('/').ifBlank { path }
    }
}
