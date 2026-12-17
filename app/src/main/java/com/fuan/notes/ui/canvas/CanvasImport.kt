package com.fuan.notes.ui.canvas

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.fuan.notes.core.stereo.HeifStereoParser
import com.fuan.notes.core.stereo.MediaImportProcessor
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.stereo.HeifStereoDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 剪贴板里的内容：图片（content 地址）优先，其次是文字。 */
data class CanvasClip(val images: List<Uri>, val text: String?)

/**
 * 画布的导入与粘贴（canvas.md「新建与加入 · 导入 / 粘贴」）：
 * 从照片、文件、剪贴板来的图片先复制到仓库的 `附件/`（重名加序号），节点引用仓库里的路径。
 */
object CanvasImport {

    private fun clipboard(context: Context) = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    /** 剪贴板里有没有图片（只看描述，不读内容，不会触发系统的「已粘贴」提示）。 */
    fun clipHasImage(context: Context): Boolean = clipboard(context)?.primaryClipDescription?.let { d ->
        (0 until d.mimeTypeCount).any { d.getMimeType(it).startsWith("image/") }
    } ?: false

    /** 剪贴板里只有文字（笔记面板顶部的「粘贴」只在这时出现）。 */
    fun clipHasOnlyText(context: Context): Boolean {
        val d = clipboard(context)?.primaryClipDescription ?: return false
        val hasText = d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || d.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        return hasText && !clipHasImage(context)
    }

    fun readClipboard(context: Context): CanvasClip {
        val clip = clipboard(context)?.primaryClip ?: return CanvasClip(emptyList(), null)
        val images = ArrayList<Uri>()
        val texts = ArrayList<String>()
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val uri = item.uri
            if (uri != null && context.contentResolver.getType(uri)?.startsWith("image/") == true) {
                images += uri
                continue
            }
            item.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }?.let(texts::add)
        }
        return CanvasClip(images, texts.joinToString("\n").ifEmpty { null })
    }

    /** 把一张图片复制进仓库的 `附件/`，返回仓库路径。 */
    suspend fun copyToVault(context: Context, repo: VaultRepository, uri: Uri): String {
        val resolver = context.contentResolver
        val (bytes, name, mime) = withContext(Dispatchers.IO) {
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取图片")
            Triple(bytes, name, resolver.getType(uri))
        }
        val fromName = name?.let { VaultPaths.extension(it).lowercase() }?.takeIf { it.isNotEmpty() }
        val ext = fromName ?: mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: sniffExtension(bytes)
        val base = name?.substringBeforeLast('.')?.let(::sanitize)?.takeIf { it.isNotBlank() }
            ?: ("图片 " + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()))
        val processed = withContext(Dispatchers.Default) {
            MediaImportProcessor.process(
                rawBytes = bytes,
                originalExt = ext,
                transcodeStereoHeic = HeifStereoDecoder::transcodeStereoHeicToMpf,
                transcodeMonoHeic = HeifStereoDecoder::transcodeMonoHeicToJpeg,
            )
        }
        return repo.addAttachment(base, processed.extension, processed.bytes)
    }

    /** 文件名里去掉仓库不接受的字符。 */
    private fun sanitize(name: String): String = name.replace(Regex("[\\\\/:*?\"<>|#^\\[\\]]"), " ").trim()

    /** 按文件头猜扩展名；猜不出就当 PNG（与 AVP `imageExtension` 相同）。 */
    fun sniffExtension(data: ByteArray): String {
        fun at(i: Int) = if (i < data.size) data[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> "jpg"
            at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46 -> "gif"
            data.size >= 12 && String(data, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
            HeifStereoParser.isHeifContainer(data) -> "heic"
            else -> "png"
        }
    }
}
