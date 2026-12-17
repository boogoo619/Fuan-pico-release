package com.fuan.notes.core.vault

import com.fuan.notes.core.markdown.MarkdownPlain
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.markdown.ParsedNote
import com.fuan.notes.core.markdown.WikiLink

/** 仓库内的相对路径一律用 `/` 分隔、不带前导 `/`，例如 `项目/FUAN/空间计算笔记.md`。 */
enum class FileKind { NOTE, CANVAS, IMAGE, OTHER;

    companion object {
        private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

        fun of(path: String): FileKind = when (VaultPaths.extension(path).lowercase()) {
            "md" -> NOTE
            "canvas" -> CANVAS
            in IMAGE_EXT -> IMAGE
            else -> OTHER
        }
    }
}

data class VaultFile(val path: String, val kind: FileKind, val modified: Long, val created: Long = modified)

data class NoteEntry(
    val file: VaultFile,
    val text: String,
    val parsed: ParsedNote,
) {
    val path: String get() = file.path
    val title: String get() = VaultPaths.title(file.path)
}

/** 一条出链：可能已解析到仓库内的文件，也可能悬空（目标笔记尚不存在）。 */
data class OutLink(
    val display: String,
    /** 原始目标名（双链的 target，或普通链接的 url）。 */
    val target: String,
    val heading: String?,
    val targetPath: String?,
    val embed: Boolean,
    val start: Int,
    val end: Int,
)

data class Backlink(val sourcePath: String, val snippet: String, val offset: Int)

data class SearchHit(val path: String, val titleMatch: Boolean, val snippet: String)

/**
 * 仓库索引的不可变快照。每次文件变更生成一份新快照；
 * 派生数据（反链、按名查找表）惰性计算，同一快照内只算一次。
 */
class VaultIndex(
    val files: Map<String, VaultFile>,
    val notes: Map<String, NoteEntry>,
    val folders: Set<String>,
) {

    /** 小写文件名（含扩展名，以及笔记去掉 .md 的名字）→ 路径列表。 */
    private val byName: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableList<String>>()
        files.keys.forEach { path ->
            val name = VaultPaths.fileName(path).lowercase()
            map.getOrPut(name) { mutableListOf() } += path
            if (FileKind.of(path) == FileKind.NOTE) {
                map.getOrPut(name.removeSuffix(".md")) { mutableListOf() } += path
            }
        }
        map
    }

    private val backlinkMap: Map<String, List<Backlink>> by lazy {
        val map = HashMap<String, MutableList<Backlink>>()
        notes.values.sortedBy { it.path }.forEach { note ->
            outLinks(note.path).forEach { link ->
                val target = link.targetPath ?: return@forEach
                if (target == note.path) return@forEach
                map.getOrPut(target) { mutableListOf() } += Backlink(note.path, snippetAround(note.text, link.start, link.end), link.start)
            }
        }
        map
    }

    /**
     * 按 Obsidian 规则解析链接目标：可以是完整相对路径或只有文件名，可省略 `.md`；
     * 同名时优先与来源同文件夹，其次路径最短。
     */
    fun resolve(target: String, fromPath: String? = null): String? {
        var t = VaultPaths.normalize(target)
        if (t.isEmpty()) return null
        files[t]?.let { return t }
        files["$t.md"]?.let { return "$t.md" }
        if (fromPath != null && (t.startsWith("./") || t.startsWith("../") || target.contains('/'))) {
            val relative = VaultPaths.normalize(VaultPaths.join(VaultPaths.parent(fromPath), t))
            files[relative]?.let { return relative }
            files["$relative.md"]?.let { return "$relative.md" }
        }
        t = t.lowercase()
        val candidates = byName[t.substringAfterLast('/')].orEmpty().filter { path ->
            if (!t.contains('/')) return@filter true
            val lower = path.lowercase()
            lower.endsWith("/$t") || lower.endsWith("/$t.md") || lower == t || lower == "$t.md"
        }
        if (candidates.isEmpty()) return null
        val fromDir = fromPath?.let { VaultPaths.parent(it) }
        return candidates.minWithOrNull(
            compareBy<String>({ if (VaultPaths.parent(it) == fromDir) 0 else 1 }, { it.length }, { it }),
        )
    }

    fun outLinks(path: String): List<OutLink> {
        val note = notes[path] ?: return emptyList()
        val wiki = note.parsed.wikiLinks.map { link -> link.toOutLink(resolveWiki(link, path)) }
        val md = note.parsed.mdLinks.filter { !it.isExternal }.map { link ->
            val decoded = VaultPaths.urlDecode(link.url.substringBefore('#'))
            val heading = link.url.substringAfter('#', "").ifEmpty { null }?.let(VaultPaths::urlDecode)
            OutLink(link.label.ifEmpty { decoded }, decoded, heading, resolve(decoded, path), link.embed, link.start, link.end)
        }
        return (wiki + md).sortedBy { it.start }
    }

    private fun resolveWiki(link: WikiLink, fromPath: String): String? =
        if (link.target.isEmpty()) fromPath else resolve(link.target, fromPath)

    fun backlinks(path: String): List<Backlink> = backlinkMap[path].orEmpty()

    fun backlinkCount(path: String): Int = backlinkMap[path]?.size ?: 0

    /** 标题与正文全文搜索（LIB-03），不区分大小写；标题命中排在前面。 */
    fun search(query: String, limit: Int = 100): List<SearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = mutableListOf<SearchHit>()
        notes.values.forEach { note ->
            val titleMatch = note.title.contains(q, ignoreCase = true)
            val at = note.text.indexOf(q, ignoreCase = true)
            if (titleMatch || at >= 0) {
                val snippet = if (at >= 0) snippetAround(note.text, at, at + q.length) else firstLine(note)
                hits += SearchHit(note.path, titleMatch, snippet)
            }
        }
        return hits.sortedWith(compareBy({ !it.titleMatch }, { VaultPaths.title(it.path).length }, { it.path })).take(limit)
    }

    fun recentNotes(limit: Int): List<NoteEntry> =
        notes.values.sortedByDescending { it.file.modified }.take(limit)

    fun filesOf(kind: FileKind): List<VaultFile> = files.values.filter { it.kind == kind }.sortedBy { it.path }

    /** 直接子项：文件夹在前，其余按名称排序。根目录用空字符串表示。 */
    fun children(folder: String): Pair<List<String>, List<VaultFile>> {
        val subFolders = folders.filter { it.isNotEmpty() && VaultPaths.parent(it) == folder }
            .sortedWith(compareBy(VaultPaths::naturalKey))
        val subFiles = files.values.filter { VaultPaths.parent(it.path) == folder }
            .sortedWith(compareBy { VaultPaths.naturalKey(it.path) })
        return subFolders to subFiles
    }

    fun firstLine(note: NoteEntry): String {
        val body = note.text.substring(note.parsed.frontmatter?.end ?: 0)
        return body.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("```") && !it.startsWith("---") }
            ?.let(MarkdownPlain::line)?.take(120).orEmpty()
    }

    // —— 增量更新：返回新快照，旧快照不变 ——

    fun withNote(file: VaultFile, text: String): VaultIndex {
        val entry = NoteEntry(file, text, MarkdownScanner.scan(text))
        return VaultIndex(files + (file.path to file), notes + (file.path to entry), folders + VaultPaths.ancestors(file.path))
    }

    fun withFile(file: VaultFile): VaultIndex =
        VaultIndex(files + (file.path to file), notes, folders + VaultPaths.ancestors(file.path))

    fun withFolder(folder: String): VaultIndex =
        VaultIndex(files, notes, folders + VaultPaths.ancestors(folder) + folder)

    /** 删除一个文件，或一个文件夹及其下全部内容。 */
    fun without(path: String): VaultIndex {
        val prefix = "$path/"
        return VaultIndex(
            files.filterKeys { it != path && !it.startsWith(prefix) },
            notes.filterKeys { it != path && !it.startsWith(prefix) },
            folders.filter { it != path && !it.startsWith(prefix) }.toSet(),
        )
    }

    val noteCount: Int get() = notes.size

    companion object {
        val EMPTY = VaultIndex(emptyMap(), emptyMap(), setOf(""))

        fun build(files: List<VaultFile>, readText: (String) -> String): VaultIndex {
            val fileMap = files.associateBy { it.path }
            val notes = files.filter { it.kind == FileKind.NOTE }.associate { f ->
                val text = readText(f.path)
                f.path to NoteEntry(f, text, MarkdownScanner.scan(text))
            }
            val folders = files.flatMap { VaultPaths.ancestors(it.path) }.toSet() + ""
            return VaultIndex(fileMap, notes, folders)
        }

        /** 链接所在行的上下文片段，单行、两侧截断。 */
        fun snippetAround(text: String, start: Int, end: Int, radius: Int = 40): String {
            val lineStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0 || start == 0) 0 else it + 1 }
            val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
            val from = maxOf(lineStart, start - radius)
            val to = minOf(lineEnd, end + radius)
            val core = text.substring(from, to).trim()
            return (if (from > lineStart) "…" else "") + core + (if (to < lineEnd) "…" else "")
        }
    }
}

private fun WikiLink.toOutLink(targetPath: String?) =
    OutLink(display, target, heading, targetPath, embed, start, end)
