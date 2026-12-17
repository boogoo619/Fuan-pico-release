package com.fuan.notes.core.vault

import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.JsonCanvas
import com.fuan.notes.core.markdown.MarkdownPlain
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal const val TRASH_META_FILE = ".meta.json"
private const val EXCERPT_READ_BYTES = 2048
private const val EXCERPT_MAX_CHARS = 120
private const val PREVIEW_NOTE_MAX_CHARS = 200_000
private const val PREVIEW_FOLDER_MAX_ENTRIES = 200

/** 回收站中的单个已删除项目（文件、笔记、画布、图片或文件夹）。 */
data class TrashItem(
    val id: String,
    val originalPath: String,
    val isDirectory: Boolean,
    val kind: FileKind?,
    val deletedAtMillis: Long,
    val trashedFile: File,
    val slotDir: File,
    val childCount: Int,
    val sizeBytes: Long,
) {
    /** 用于在列表中展示的标题：笔记去掉 `.md` 后缀，其余保留文件名。 */
    val displayTitle: String
        get() = if (isDirectory) VaultPaths.fileName(originalPath) else VaultPaths.title(originalPath)

    /** 原所在父目录，根目录返回空字符串。 */
    val parentFolder: String
        get() = VaultPaths.parent(originalPath)
}

enum class TrashTimeBucket(val label: String) {
    TODAY("今天"),
    YESTERDAY("昨天"),
    LAST_7_DAYS("7 天内"),
    EARLIER("更早"),
}

sealed interface TrashPreview {
    data class NoteText(val content: String, val truncated: Boolean) : TrashPreview
    data class Image(val file: File, val sizeBytes: Long) : TrashPreview
    data class CanvasSummary(
        val nodeCount: Int,
        val edgeCount: Int,
        val groupCount: Int,
        val snippets: List<String>,
    ) : TrashPreview
    data class FolderListing(val entries: List<String>, val totalCount: Int) : TrashPreview
    data class OtherFile(val extension: String, val sizeBytes: Long) : TrashPreview
}

/** 复原时原路径已存在同名文件或文件夹。 */
class TrashRestoreConflictException(val targetPath: String) :
    IllegalStateException("原位置已有同名文件：$targetPath")

/** 按本地日历日将删除时间归入「今天 / 昨天 / 7 天内 / 更早」。 */
fun trashTimeBucket(
    deletedAtMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): TrashTimeBucket {
    val deletedDate = Instant.ofEpochMilli(deletedAtMillis).atZone(zoneId).toLocalDate()
    val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
    val daysBetween = ChronoUnit.DAYS.between(deletedDate, today)
    return when {
        daysBetween <= 0L -> TrashTimeBucket.TODAY
        daysBetween == 1L -> TrashTimeBucket.YESTERDAY
        daysBetween < 7L -> TrashTimeBucket.LAST_7_DAYS
        else -> TrashTimeBucket.EARLIER
    }
}

/** 格式化回收站删除时间，用于列表副标题与预览元信息。 */
fun formatTrashTime(
    deletedAtMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val diffMs = (nowMillis - deletedAtMillis).coerceAtLeast(0L)
    val deletedZdt = Instant.ofEpochMilli(deletedAtMillis).atZone(zoneId)
    val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
    val daysBetween = ChronoUnit.DAYS.between(deletedZdt.toLocalDate(), nowZdt.toLocalDate())
    return when {
        daysBetween <= 0L && diffMs < 60_000L -> "刚刚"
        daysBetween <= 0L && diffMs < 3_600_000L -> "${diffMs / 60_000L} 分钟前"
        daysBetween <= 0L -> "${diffMs / 3_600_000L} 小时前"
        daysBetween == 1L -> "昨天 ${deletedZdt.format(TIME_FORMATTER)}"
        deletedZdt.year == nowZdt.year -> deletedZdt.format(MONTH_DAY_TIME_FORMATTER)
        else -> deletedZdt.format(FULL_DATE_FORMATTER)
    }
}

private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val MONTH_DAY_TIME_FORMATTER = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
private val FULL_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)

/** 仅读取笔记开头部分字节，跳过 YAML frontmatter 并去除 Markdown 标记后提取首行正文摘要。 */
fun extractNoteExcerpt(file: File): String? {
    if (!file.isFile) return null
    val bytes = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(EXCERPT_READ_BYTES)
            var total = 0
            while (total < buf.size) {
                val n = input.read(buf, total, buf.size - total)
                if (n < 0) break
                total += n
            }
            buf.copyOf(total)
        }
    }.getOrNull() ?: return null
    if (bytes.isEmpty()) return null
    val raw = String(bytes, Charsets.UTF_8)
        .removePrefix("\uFEFF")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
    val lines = raw.split('\n')
    var index = 0
    if (lines.firstOrNull()?.trimEnd() == "---") {
        index = 1
        var closed = false
        while (index < lines.size) {
            val trimmed = lines[index].trimEnd()
            if (trimmed == "---" || trimmed == "...") {
                index++
                closed = true
                break
            }
            index++
        }
        if (!closed) return null
    }
    while (index < lines.size) {
        val candidate = MarkdownPlain.line(lines[index])
        if (candidate.isNotEmpty()) {
            return if (candidate.length > EXCERPT_MAX_CHARS) {
                candidate.take(EXCERPT_MAX_CHARS) + "…"
            } else {
                candidate
            }
        }
        index++
    }
    return null
}

/** 读取二级预览页面所需的内容，超长笔记按字符上限截断，文件夹最多返回前 200 项清单。 */
fun readTrashPreview(item: TrashItem): TrashPreview {
    if (item.isDirectory) {
        val entries = mutableListOf<String>()
        if (item.trashedFile.isDirectory) {
            val root = item.trashedFile
            root.walkTopDown()
                .onEnter { dir -> dir == root || !dir.name.startsWith(".") }
                .filter { it != root && !it.name.startsWith(".") }
                .forEach { f ->
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    entries += if (f.isDirectory) "$rel/" else rel
                }
        }
        val sorted = entries.sortedWith(compareBy({ !it.endsWith("/") }, { it.lowercase() }))
        return TrashPreview.FolderListing(
            entries = sorted.take(PREVIEW_FOLDER_MAX_ENTRIES),
            totalCount = sorted.size,
        )
    }
    val kind = item.kind ?: FileKind.of(item.originalPath)
    return when (kind) {
        FileKind.NOTE -> {
            val raw = runCatching { LoadedText.decode(item.trashedFile.readBytes()).text }.getOrDefault("")
            if (raw.length > PREVIEW_NOTE_MAX_CHARS) {
                TrashPreview.NoteText(raw.take(PREVIEW_NOTE_MAX_CHARS), truncated = true)
            } else {
                TrashPreview.NoteText(raw, truncated = false)
            }
        }
        FileKind.IMAGE -> TrashPreview.Image(item.trashedFile, item.sizeBytes)
        FileKind.CANVAS -> {
            val doc = runCatching {
                JsonCanvas.decode(LoadedText.decode(item.trashedFile.readBytes()).text)
            }.getOrNull()
            if (doc == null) {
                TrashPreview.OtherFile(VaultPaths.extension(item.originalPath), item.sizeBytes)
            } else {
                val groups = doc.visibleNodes.count { it.kind == CanvasItemKind.GROUP }
                val snippets = doc.visibleNodes
                    .asSequence()
                    .mapNotNull { node ->
                        when (node.kind) {
                            CanvasItemKind.STICKY, CanvasItemKind.LABEL ->
                                node.text?.let(MarkdownPlain::line)?.takeIf { it.isNotEmpty() }
                            CanvasItemKind.NOTE -> node.file?.let { VaultPaths.title(it) }
                            CanvasItemKind.GROUP -> node.label?.takeIf { it.isNotBlank() }?.let { "分组：$it" }
                            else -> null
                        }
                    }
                    .take(6)
                    .toList()
                TrashPreview.CanvasSummary(
                    nodeCount = doc.visibleNodes.size - groups,
                    edgeCount = doc.visibleEdges.size,
                    groupCount = groups,
                    snippets = snippets,
                )
            }
        }
        FileKind.OTHER -> TrashPreview.OtherFile(VaultPaths.extension(item.originalPath), item.sizeBytes)
    }
}

/** 复原冲突时自动生成不与现有路径重名的新相对路径，如 `笔记 (已复原).md`。 */
fun resolveConflictPath(
    originalPath: String,
    isDirectory: Boolean,
    exists: (String) -> Boolean,
): String {
    val parent = VaultPaths.parent(originalPath)
    val name = VaultPaths.fileName(originalPath)
    val dot = if (isDirectory) -1 else name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 1
    while (true) {
        val suffix = if (n == 1) " (已复原)" else " (已复原 $n)"
        val candidate = VaultPaths.join(parent, "$stem$suffix$ext")
        if (!exists(candidate)) return candidate
        n++
    }
}

fun formatFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
}
