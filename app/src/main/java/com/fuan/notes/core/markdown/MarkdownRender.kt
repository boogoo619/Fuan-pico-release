package com.fuan.notes.core.markdown

/**
 * 阅读态排版的纯逻辑（AVP 用 CodeMirror 的 liveLayout 隐藏标记；PICO 走原生排版）。
 *
 * 只做显示：块级结构 + 行内样式，标记符去掉；每个块记住它在源码里的起点，
 * 用于大纲跳转、勾选待办（改源码对应位置）。不改写文件。
 */
sealed interface MdBlock {
    /** 块在源码中的起始偏移。 */
    val start: Int

    /** 认不出的 frontmatter：整块按原文显示。 */
    data class Frontmatter(override val start: Int, val text: String) : MdBlock

    /** 认得出的 frontmatter：阅读 + 排版时显示为属性区。 */
    data class Properties(override val start: Int, val properties: NoteProperties) : MdBlock
    data class Heading(override val start: Int, val level: Int, val inline: InlineText) : MdBlock
    data class Paragraph(override val start: Int, val inline: InlineText) : MdBlock

    /**
     * 列表项。[depth] 从 0 起；[ordinal] 非空时是有序列表的序号文字（如 "3."）；
     * [checked] 非空时是待办，[boxOffset] 是 `[ ]` 里那个字符在源码中的位置。
     */
    data class ListItem(
        override val start: Int,
        val depth: Int,
        val ordinal: String?,
        val checked: Boolean?,
        val boxOffset: Int,
        val inline: InlineText,
    ) : MdBlock

    data class Quote(override val start: Int, val inline: InlineText) : MdBlock
    data class QuoteTask(
        override val start: Int,
        val depth: Int,
        val checked: Boolean,
        val boxOffset: Int,
        val inline: InlineText,
    ) : MdBlock
    data class Code(override val start: Int, val language: String, val text: String) : MdBlock
    data class Table(override val start: Int, val header: List<InlineText>, val rows: List<List<InlineText>>) : MdBlock
    data class Rule(override val start: Int) : MdBlock

    /** 单独成行的图片嵌入（`![[x.png]]` 或 `![](x.png)`），[target] 待外层解析成仓库路径。 */
    data class Image(override val start: Int, val target: String, val alt: String) : MdBlock
}

enum class InlineKind { BOLD, ITALIC, STRIKE, CODE, HIGHLIGHT, WIKILINK, WIKILINK_UNRESOLVED, LINK, TAG, EMBED }

/** 行内样式范围（在 [InlineText.text] 里的位置）；链接类带目标。 */
data class InlineSpan(val start: Int, val end: Int, val kind: InlineKind, val target: String? = null, val heading: String? = null)

data class InlineText(val text: String, val spans: List<InlineSpan>) {
    companion object {
        val EMPTY = InlineText("", emptyList())
    }
}

/**
 * 行内渲染后，显示文字的一段与源码的对应关系（编辑态实时排版用，见 [MarkdownRender.inlineWithPieces]）。
 * [displayStart]/[displayEnd] 相对这次行内渲染的输出；[sourceStart]/[sourceEnd] 是整篇里的绝对偏移。
 * 合成文字（如 `[[笔记#标题]]` 显示成「笔记 › 标题」）没有一对一区间，两端口都记在锚点 [sourceStart] 上。
 */
data class InlinePiece(
    val displayStart: Int,
    val displayEnd: Int,
    val sourceStart: Int,
    val sourceEnd: Int,
    val synthetic: Boolean,
)

/** 行内渲染的结果：显示文字与样式，加上与源码的对应片段。 */
data class RenderedInline(val text: InlineText, val pieces: List<InlinePiece>)

object MarkdownRender {

    internal val HEADING = Regex("^(#{1,6})[ \\t]+(.*?)[ \\t]*#*[ \\t]*$")
    internal val FENCE = Regex("^[ \\t]{0,3}(`{3,}|~{3,})[ \\t]*([^`\\s]*)")
    internal val HR = Regex("^[ \\t]{0,3}(?:(?:\\*[ \\t]*){3,}|(?:-[ \\t]*){3,}|(?:_[ \\t]*){3,})$")
    internal val QUOTE = Regex("^[ \\t]{0,3}>[ \\t]?")
    internal val LIST = Regex("^([ \\t]*)([-*+]|\\d+[.)])[ \\t]+(?:\\[([ xX])][ \\t]+)?")
    private val TABLE_SEP = Regex("^[ \\t]*\\|?[ \\t]*:?-{2,}:?[ \\t]*(\\|[ \\t]*:?-{2,}:?[ \\t]*)*\\|?[ \\t]*$")
    private val IMAGE_LINE = Regex("^[ \\t]*(?:!\\[\\[([^\\[\\]\\n|]+)(?:\\|([^\\]]*))?]]|!\\[([^\\]]*)]\\(<?([^)>\\s]+)>?\\))[ \\t]*$")

    /** 把整篇笔记切成块。[resolved] 判断双链目标是否存在（悬空链接换色）。 */
    fun blocks(text: String, resolved: (String) -> Boolean = { true }): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        val lines = ArrayList<Pair<String, Int>>()
        MarkdownScanner.forEachLine(text) { line, offset -> lines += line to offset }
        var i = 0
        // frontmatter：认得出 → 属性区；认不出 → 原文；空 → 不显示（note-reading-editing.md 第 5 节）
        val end = when (val fm = NotePropertiesParser.classify(text)) {
            FrontmatterView.None -> 0
            is FrontmatterView.Empty -> fm.end
            is FrontmatterView.Raw -> fm.end.also { out += MdBlock.Frontmatter(0, text.substring(0, it).trimEnd('\n', '\r')) }
            // 认得出但什么都没有（如只有 `tags: []` 或注释）：与空 frontmatter 一样不出块，不留空白
            is FrontmatterView.Shown -> fm.end.also { if (!fm.properties.isEmpty) out += MdBlock.Properties(0, fm.properties) }
        }
        while (i < lines.size && lines[i].second < end) i++
        val paragraph = StringBuilder()
        var paragraphStart = -1
        fun flush() {
            if (paragraphStart >= 0) out += MdBlock.Paragraph(paragraphStart, inline(paragraph.toString(), resolved))
            paragraph.clear()
            paragraphStart = -1
        }
        while (i < lines.size) {
            val (line, offset) = lines[i]
            if (line.isBlank()) { flush(); i++; continue }

            val fence = FENCE.find(line)
            if (fence != null) {
                val m = fence
                flush()
                val marker = m.groupValues[1].take(3)
                val code = StringBuilder()
                var j = i + 1
                while (j < lines.size && !lines[j].first.trimStart().startsWith(marker)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[j].first)
                    j++
                }
                out += MdBlock.Code(offset, m.groupValues[2], code.toString())
                i = j + 1
                continue
            }

            val heading = HEADING.find(line)
            if (heading != null) {
                flush()
                out += MdBlock.Heading(offset, heading.groupValues[1].length, inline(heading.groupValues[2], resolved))
                i++
                continue
            }

            if (HR.matches(line)) { flush(); out += MdBlock.Rule(offset); i++; continue }

            val image = IMAGE_LINE.find(line)
            if (image != null) {
                val m = image
                flush()
                val wiki = m.groupValues[1]
                out += if (wiki.isNotEmpty()) MdBlock.Image(offset, wiki.trim(), m.groupValues[2])
                else MdBlock.Image(offset, MarkdownScannerUrl.decode(m.groupValues[4]), m.groupValues[3])
                i++
                continue
            }

            // 表格：表头 + 分隔行
            if (line.contains('|') && i + 1 < lines.size && TABLE_SEP.matches(lines[i + 1].first)) {
                flush()
                val header = cells(line).map { inline(it, resolved) }
                val rows = ArrayList<List<InlineText>>()
                var j = i + 2
                while (j < lines.size && lines[j].first.contains('|') && lines[j].first.isNotBlank()) {
                    rows += cells(lines[j].first).map { inline(it, resolved) }
                    j++
                }
                out += MdBlock.Table(offset, header, rows)
                i = j
                continue
            }

            val quote = QUOTE.find(line)
            if (quote != null) {
                val m = quote
                val contentStart = m.range.last + 1
                val quotedList = LIST.find(line.substring(contentStart))
                val quotedBox = quotedList?.groups?.get(3)
                if (quotedList != null && quotedBox != null) {
                    flush()
                    val indent = quotedList.groupValues[1].replace("\t", "    ").length
                    out += MdBlock.QuoteTask(
                        start = offset,
                        depth = indent / 2,
                        checked = quotedBox.value != " ",
                        boxOffset = offset + contentStart + quotedBox.range.first,
                        inline = inline(line.substring(contentStart + quotedList.range.last + 1), resolved),
                    )
                    i++
                    continue
                }
                flush()
                // 连续的引用行合成一块，保留换行
                val sb = StringBuilder(line.substring(contentStart))
                var j = i + 1
                while (j < lines.size) {
                    val q = QUOTE.find(lines[j].first) ?: break
                    val nextStart = q.range.last + 1
                    val nextList = LIST.find(lines[j].first.substring(nextStart))
                    if (nextList?.groups?.get(3) != null) break
                    sb.append('\n').append(lines[j].first.substring(nextStart))
                    j++
                }
                out += MdBlock.Quote(offset, inline(sb.toString(), resolved))
                i = j
                continue
            }

            val list = LIST.find(line)
            if (list != null) {
                val m = list
                flush()
                val indent = m.groupValues[1].replace("\t", "    ").length
                val marker = m.groupValues[2]
                val box = m.groups[3]
                out += MdBlock.ListItem(
                    start = offset,
                    depth = indent / 2,
                    ordinal = if (marker[0].isDigit()) marker.dropLast(1) + "." else null,
                    checked = box?.let { it.value != " " },
                    boxOffset = box?.let { offset + it.range.first } ?: -1,
                    inline = inline(line.substring(m.range.last + 1), resolved),
                )
                i++
                continue
            }

            // 普通段落：Obsidian 缺省把单个换行显示成换行
            if (paragraphStart < 0) paragraphStart = offset else paragraph.append('\n')
            paragraph.append(line.trimEnd())
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith('|')) s = s.drop(1)
        if (s.endsWith('|')) s = s.dropLast(1)
        return s.split('|').map { it.trim() }
    }

    // —— 行内 ——

    private val CODE = Regex("(`+)(.+?)\\1")
    private val WIKI = Regex("(!?)\\[\\[([^\\[\\]\\n]+?)]]")
    private val MD_LINK = Regex("(!?)\\[([^\\]\\n]*)]\\(<?([^)>\\s]+)>?(?:\\s+\"[^\"\\n]*\")?\\)")
    private val BOLD = Regex("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1")
    private val STRIKE = Regex("~~(?=\\S)(.+?)(?<=\\S)~~")
    private val HIGHLIGHT = Regex("==(?=\\S)(.+?)(?<=\\S)==")
    private val ITALIC = Regex("(?<![*\\w])([*_])(?=[^\\s*_])(.+?)(?<=[^\\s*_])\\1(?![*\\w])")
    private val TAG = Regex("(?<=^|[\\s(（，。、；：,;:])#[\\p{L}\\p{N}_/\\-]*[\\p{L}_/\\-][\\p{L}\\p{N}_/\\-]*")
    private val ESCAPE = Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|~=])")

    private val PATTERNS = listOf(CODE, WIKI, MD_LINK, BOLD, STRIKE, HIGHLIGHT, ITALIC, TAG, ESCAPE)

    /** 渲染一段行内 Markdown：去掉标记，记下样式与链接目标。支持嵌套（粗体里的链接、链接里的斜体等）。 */
    fun inline(src: String, resolved: (String) -> Boolean = { true }): InlineText {
        val out = StringBuilder()
        val spans = ArrayList<InlineSpan>()
        render(src, 0, out, spans, resolved, null)
        return InlineText(out.toString(), spans)
    }

    /**
     * 与 [inline] 相同的解析与样式，另外给出显示文字与源码的逐段对应（编辑态实时排版用）。
     * [srcBase] 是 [src] 在整篇里的起始偏移，片段里的源码位置都是绝对偏移。
     */
    fun inlineWithPieces(src: String, srcBase: Int, resolved: (String) -> Boolean = { true }): RenderedInline {
        val out = StringBuilder()
        val spans = ArrayList<InlineSpan>()
        val pieces = ArrayList<InlinePiece>()
        render(src, srcBase, out, spans, resolved, pieces)
        return RenderedInline(InlineText(out.toString(), spans), pieces)
    }

    private fun render(
        src: String,
        srcBase: Int,
        out: StringBuilder,
        spans: MutableList<InlineSpan>,
        resolved: (String) -> Boolean,
        pieces: MutableList<InlinePiece>?,
    ) {
        // 记录这一小段显示文字来自源码的哪里：合成文字的两端相同
        fun emit(text: String, from: Int, to: Int) {
            val start = out.length
            out.append(text)
            if (pieces != null && text.isNotEmpty()) {
                pieces += InlinePiece(start, out.length, srcBase + from, srcBase + to, from == to)
            }
        }

        var pos = 0
        while (pos < src.length) {
            // 找最靠前的记号；同一位置按列表顺序（代码优先）
            var best: MatchResult? = null
            var bestIndex = -1
            for ((k, p) in PATTERNS.withIndex()) {
                val m = p.find(src, pos) ?: continue
                if (best == null || m.range.first < best.range.first) { best = m; bestIndex = k }
            }
            if (best == null) { emit(src.substring(pos), pos, src.length); break }
            emit(src.substring(pos, best.range.first), pos, best.range.first)
            val g = best.groupValues
            val at = out.length
            when (PATTERNS[bestIndex]) {
                CODE -> {
                    val content = best.groups[2]!!.range
                    emit(g[2], content.first, content.last + 1)
                    spans += InlineSpan(at, out.length, InlineKind.CODE)
                }
                WIKI -> {
                    val embed = g[1] == "!"
                    val inner = g[2]
                    val innerRange = best.groups[2]!!.range
                    val pipe = inner.indexOf('|')
                    val targetPart = if (pipe >= 0) inner.substring(0, pipe) else inner
                    val target = targetPart.substringBefore('#').trim()
                    val heading = targetPart.substringAfter('#', "").trim().ifEmpty { null }
                    val label = when {
                        pipe >= 0 -> inner.substring(pipe + 1).trim()
                        heading != null && target.isNotEmpty() -> "$target › $heading"
                        heading != null -> heading
                        else -> targetPart.trim()
                    }
                    when {
                        pipe >= 0 -> {
                            val rawLabel = inner.substring(pipe + 1)
                            val lead = rawLabel.length - rawLabel.trimStart().length
                            val from = innerRange.first + pipe + 1 + lead
                            emit(label, from, from + label.length)
                        }
                        // 「笔记 › 标题」是拼出来的，没有对应的源码区间
                        heading != null && target.isNotEmpty() -> emit(label, innerRange.first, innerRange.first)
                        else -> {
                            val lead = targetPart.length - targetPart.trimStart().length
                            val from = innerRange.first + lead
                            emit(label, from, from + label.length)
                        }
                    }
                    val kind = when {
                        embed -> InlineKind.EMBED
                        target.isEmpty() || resolved(target) -> InlineKind.WIKILINK
                        else -> InlineKind.WIKILINK_UNRESOLVED
                    }
                    spans += InlineSpan(at, out.length, kind, target, heading)
                }
                MD_LINK -> {
                    val inner = ArrayList<InlineSpan>()
                    val label = StringBuilder()
                    // 标签单独渲染，再整体接到输出上：片段先记在标签自己的坐标系里，接到输出时加回偏移
                    val local = if (pieces != null) ArrayList<InlinePiece>() else null
                    val labelRange = best.groups[2]!!.range
                    val urlRange = best.groups[3]!!.range
                    val hasLabel = g[2].isNotEmpty()
                    render(g[2].ifEmpty { g[3] }, srcBase + if (hasLabel) labelRange.first else urlRange.first, label, inner, resolved, local)
                    out.append(label)
                    local?.forEach { pieces!! += it.copy(displayStart = it.displayStart + at, displayEnd = it.displayEnd + at) }
                    inner.forEach { spans += it.copy(start = it.start + at, end = it.end + at) }
                    spans += InlineSpan(at, out.length, if (g[1] == "!") InlineKind.EMBED else InlineKind.LINK, MarkdownScannerUrl.decode(g[3]))
                }
                BOLD -> nested(g[2], srcBase + best.groups[2]!!.range.first, InlineKind.BOLD, out, spans, resolved, pieces)
                STRIKE -> nested(g[1], srcBase + best.groups[1]!!.range.first, InlineKind.STRIKE, out, spans, resolved, pieces)
                HIGHLIGHT -> nested(g[1], srcBase + best.groups[1]!!.range.first, InlineKind.HIGHLIGHT, out, spans, resolved, pieces)
                ITALIC -> nested(g[2], srcBase + best.groups[2]!!.range.first, InlineKind.ITALIC, out, spans, resolved, pieces)
                TAG -> {
                    emit(best.value, best.range.first, best.range.last + 1)
                    spans += InlineSpan(at, out.length, InlineKind.TAG, best.value.drop(1))
                }
                ESCAPE -> emit(g[1], best.groups[1]!!.range.first, best.groups[1]!!.range.last + 1)
            }
            pos = best.range.last + 1
        }
    }

    private fun nested(
        inner: String,
        srcBase: Int,
        kind: InlineKind,
        out: StringBuilder,
        spans: MutableList<InlineSpan>,
        resolved: (String) -> Boolean,
        pieces: MutableList<InlinePiece>?,
    ) {
        val at = out.length
        render(inner, srcBase, out, spans, resolved, pieces)
        spans += InlineSpan(at, out.length, kind)
    }
}

/** Markdown 链接里的 URL 解码（`%20` 等），失败时原样返回。 */
internal object MarkdownScannerUrl {
    fun decode(s: String): String = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
}
