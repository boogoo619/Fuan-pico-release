package com.fuan.notes.core.markdown

/**
 * Markdown 的「结构扫描」：只找索引与交互需要的东西（frontmatter、标题、双链、普通链接、标签、待办），
 * 不做完整的 CommonMark 解析。所有位置都是相对整段文本的绝对字符偏移。
 *
 * 规则对齐 Obsidian：代码块与行内代码中的内容不算链接或标签。
 */
data class Frontmatter(
    /** 含首尾 `---` 行；end 为不含的结束偏移（包括结尾换行）。 */
    val start: Int,
    val end: Int,
    val tags: List<String>,
    val aliases: List<String>,
    /** 两条分隔线之间的原文（不含分隔线，行尾的 `\r` 已去掉），属性区识别用（[NoteProperties]）。 */
    val body: String = "",
)

data class Heading(
    val level: Int,
    val text: String,
    /** 标题所在行的起始偏移。 */
    val offset: Int,
)

data class WikiLink(
    val target: String,
    val heading: String?,
    val alias: String?,
    val embed: Boolean,
    val start: Int,
    val end: Int,
) {
    /** 在界面上显示的文字：别名优先，其次「笔记 › 标题」。 */
    val display: String
        get() = alias ?: if (heading != null && target.isNotEmpty()) "$target › $heading" else heading ?: target
}

data class MdLink(
    val label: String,
    val url: String,
    val embed: Boolean,
    val start: Int,
    val end: Int,
) {
    val isExternal: Boolean get() = EXTERNAL.containsMatchIn(url)

    private companion object {
        val EXTERNAL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    }
}

data class TagRef(val tag: String, val start: Int, val end: Int)

data class TaskItem(
    /** 复选框中间那个字符（空格或 x）的偏移。 */
    val markOffset: Int,
    val checked: Boolean,
    val lineStart: Int,
)

data class ParsedNote(
    val frontmatter: Frontmatter?,
    val headings: List<Heading>,
    val wikiLinks: List<WikiLink>,
    val mdLinks: List<MdLink>,
    val inlineTags: List<TagRef>,
    val tasks: List<TaskItem>,
) {
    /** frontmatter 与正文中的标签，去重、保持首次出现的顺序，不带 #。 */
    val tags: List<String>
        get() = (frontmatter?.tags.orEmpty() + inlineTags.map { it.tag }).distinct()
}

object MarkdownScanner {

    private val HEADING = Regex("^(#{1,6})[ \\t]+(.*?)(?:[ \\t]+#+)?[ \\t]*$")
    private val FENCE = Regex("^[ \\t]{0,3}(`{3,}|~{3,})")
    private val WIKI = Regex("(!?)\\[\\[([^\\[\\]\\n]+?)]]")
    private val MD_LINK = Regex("(!?)\\[([^\\]\\n]*)]\\((<[^>\\n]*>|[^)\\s]+)(?:\\s+\"[^\"\\n]*\")?\\)")
    private val TAG = Regex("(?<=^|[\\s(（，。、；：,;:])#([\\p{L}\\p{N}_/\\-]+)")
    private val TASK = Regex("^(?:[ \\t]*>[ \\t]?)*[ \\t]*(?:[-*+]|\\d+[.)])[ \\t]+\\[([ xX])]")

    fun scan(text: String): ParsedNote {
        val frontmatter = parseFrontmatter(text)
        val headings = mutableListOf<Heading>()
        val wikiLinks = mutableListOf<WikiLink>()
        val mdLinks = mutableListOf<MdLink>()
        val tags = mutableListOf<TagRef>()
        val tasks = mutableListOf<TaskItem>()

        val fmEnd = frontmatter?.end ?: 0
        val comments = commentRanges(text, fmEnd)
        fun inComment(absOffset: Int) = comments.any { absOffset in it }

        var fence: String? = null
        forEachLine(text, from = fmEnd) { line, lineStart ->
            val fenceMatch = FENCE.find(line)
            if (fence != null) {
                if (fenceMatch != null && fenceMatch.groupValues[1].startsWith(fence!!)) fence = null
                return@forEachLine
            }
            if (fenceMatch != null) {
                fence = fenceMatch.groupValues[1].take(3)
                return@forEachLine
            }
            if (comments.any { lineStart >= it.first && lineStart + line.length <= it.last + 1 }) {
                return@forEachLine
            }

            HEADING.find(line)?.let { m ->
                headings += Heading(m.groupValues[1].length, m.groupValues[2].trim(), lineStart)
            }
            TASK.find(line)?.let { m ->
                val mark = m.groups[1]!!.range.first
                tasks += TaskItem(lineStart + mark, m.groupValues[1] != " ", lineStart)
            }

            val code = inlineCodeRanges(line)
            fun ignored(i: Int) = code.any { i in it } || inComment(lineStart + i)

            WIKI.findAll(line).forEach { m ->
                if (ignored(m.range.first)) return@forEach
                parseWikiLink(m.groupValues[2], m.groupValues[1] == "!", lineStart + m.range.first, lineStart + m.range.last + 1)
                    ?.let { wikiLinks += it }
            }
            MD_LINK.findAll(line).forEach { m ->
                if (ignored(m.range.first)) return@forEach
                val raw = m.groupValues[3].removePrefix("<").removeSuffix(">")
                mdLinks += MdLink(m.groupValues[2], raw, m.groupValues[1] == "!", lineStart + m.range.first, lineStart + m.range.last + 1)
            }
            // 标题行的 `# ` 不会命中（要求 # 后紧跟字符）；纯数字（如 #1）不算标签，与 Obsidian 一致
            TAG.findAll(line).forEach { m ->
                val tag = m.groupValues[1].trimEnd('/')
                if (ignored(m.range.first) || tag.all { it.isDigit() || it == '/' }) return@forEach
                if (wikiLinks.any { lineStart + m.range.first in it.start until it.end }) return@forEach
                tags += TagRef(tag, lineStart + m.range.first, lineStart + m.range.first + 1 + tag.length)
            }
        }
        return ParsedNote(frontmatter, headings, wikiLinks, mdLinks, tags, tasks)
    }

    /** 找出已闭合的 Obsidian `%%...%%` 注释字符区间（忽略围栏代码块与行内代码内的 `%%`，未闭合不吞后续正文）。 */
    private fun commentRanges(text: String, from: Int): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var fence: String? = null
        var blockStart = -1
        forEachLine(text, from = from) { line, lineStart ->
            val clean = line.trimEnd('\r')
            if (blockStart >= 0) {
                val closeAt = clean.indexOf("%%")
                if (closeAt >= 0 && (closeAt == 0 || clean[closeAt - 1] != '\\') && clean.substring(closeAt + 2).isBlank()) {
                    ranges += blockStart until (lineStart + line.length)
                    blockStart = -1
                }
                return@forEachLine
            }
            val fenceMatch = FENCE.find(clean)
            if (fence != null) {
                if (fenceMatch != null && fenceMatch.groupValues[1].startsWith(fence!!)) fence = null
                return@forEachLine
            }
            if (fenceMatch != null) {
                fence = fenceMatch.groupValues[1].take(3)
                return@forEachLine
            }
            val trimmed = clean.trimStart(' ', '\t')
            if (trimmed.startsWith("%%")) {
                val lead = clean.length - trimmed.length
                if (lead < 4) {
                    val sameLineClose = trimmed.indexOf("%%", 2)
                    if (sameLineClose < 0) {
                        blockStart = lineStart
                        return@forEachLine
                    } else if (trimmed.substring(sameLineClose + 2).isBlank()) {
                        ranges += lineStart until (lineStart + line.length)
                        return@forEachLine
                    }
                }
            }
            val code = inlineCodeRanges(clean)
            var i = 0
            var inlineStart = -1
            while (i + 1 < clean.length) {
                if (code.any { i in it }) {
                    i++
                    continue
                }
                if (clean[i] == '\\') {
                    i += 2
                    continue
                }
                if (clean[i] == '%' && clean[i + 1] == '%') {
                    if (inlineStart < 0) {
                        inlineStart = lineStart + i
                    } else {
                        ranges += inlineStart until (lineStart + i + 2)
                        inlineStart = -1
                    }
                    i += 2
                } else {
                    i++
                }
            }
        }
        return ranges
    }

    /** `目标#标题|别名` → WikiLink。表格中转义的 `\|` 也按别名分隔处理。 */
    fun parseWikiLink(inner: String, embed: Boolean, start: Int, end: Int): WikiLink? {
        val pipe = inner.indexOf('|')
        var targetPart = if (pipe >= 0) inner.substring(0, pipe) else inner
        val alias = if (pipe >= 0) inner.substring(pipe + 1).trim().ifEmpty { null } else null
        targetPart = targetPart.removeSuffix("\\")
        val hash = targetPart.indexOf('#')
        val target = (if (hash >= 0) targetPart.substring(0, hash) else targetPart).trim()
        val heading = if (hash >= 0) targetPart.substring(hash + 1).trim().ifEmpty { null } else null
        if (target.isEmpty() && heading == null) return null
        return WikiLink(target, heading, alias, embed, start, end)
    }

    /**
     * 文本开头的 YAML frontmatter；只解析 tags 与 aliases 两个字段（给索引）。
     * 结尾分隔线后可以跟空格或 Tab；块列表中间的空行与注释跳过——与属性区识别、AVP 一致
     *（docs/features/note-reading-editing.md 第 5 节，样本 fixtures/golden/frontmatter/）。
     */
    fun parseFrontmatter(text: String): Frontmatter? {
        if (!text.startsWith("---")) return null
        val firstEnd = text.indexOf('\n')
        if (firstEnd < 0 || text.substring(0, firstEnd).trimEnd() != "---") return null
        var pos = firstEnd + 1
        val lines = mutableListOf<String>()
        while (pos <= text.length) {
            val nl = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
            val line = text.substring(pos, nl).trimEnd('\r')
            val fence = line.trimEnd(' ', '\t')
            if (fence == "---" || fence == "...") {
                val end = if (nl < text.length) nl + 1 else nl
                return Frontmatter(0, end, yamlList(lines, "tags").map { it.removePrefix("#") }, yamlList(lines, "aliases"), lines.joinToString("\n"))
            }
            lines += line
            if (nl >= text.length) break
            pos = nl + 1
        }
        return null
    }

    private fun yamlList(lines: List<String>, key: String): List<String> {
        val idx = lines.indexOfFirst { it.startsWith("$key:") }
        if (idx < 0) return emptyList()
        val inline = lines[idx].substringAfter(':').trim()
        val values = mutableListOf<String>()
        if (inline.isNotEmpty()) {
            inline.removePrefix("[").removeSuffix("]").split(',').forEach { values += it }
        } else {
            for (i in idx + 1 until lines.size) {
                val l = lines[i]
                if (l.isBlank() || l.trimStart(' ', '\t').startsWith('#')) continue
                val item = Regex("^\\s+-\\s*(.*)$").find(l) ?: break
                values += item.groupValues[1]
            }
        }
        return values.map { it.trim().trim('"', '\'') }.filter { it.isNotEmpty() }
    }

    /** 行内代码的字符区间（行内相对偏移），支持多个反引号的定界。 */
    fun inlineCodeRanges(line: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var i = 0
        while (i < line.length) {
            if (line[i] != '`') { i++; continue }
            var n = 0
            while (i + n < line.length && line[i + n] == '`') n++
            val ticks = "`".repeat(n)
            val close = line.indexOf(ticks, i + n)
            if (close < 0) { i += n; continue }
            ranges += i until close + n
            i = close + n
        }
        return ranges
    }

    inline fun forEachLine(text: String, from: Int = 0, block: (line: String, lineStart: Int) -> Unit) {
        var pos = from
        while (pos <= text.length) {
            val nl = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
            block(text.substring(pos, nl), pos)
            if (nl >= text.length) break
            pos = nl + 1
        }
    }
}
