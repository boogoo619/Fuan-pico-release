package com.fuan.notes.core.editor

/** 编辑器的纯文本状态：文本 + 选区（start ≤ end；相等时为光标）。 */
data class EditState(val text: String, val start: Int, val end: Int = start) {
    init {
        require(start in 0..end && end <= text.length) { "selection out of range: $start..$end / ${text.length}" }
    }

    val hasSelection: Boolean get() = end > start
    val selected: String get() = text.substring(start, end)
}

enum class LinePrefix(val marker: String) {
    BULLET("- "),
    TASK("- [ ] "),
    QUOTE("> "),
}

/**
 * Toolbar 编辑工具对应的纯文本操作。
 * 规则：有选区时作用于选区；没有选区时作用于光标所在行 / 光标处。
 */
object MarkdownEdits {

    private val HEADING_PREFIX = Regex("^#{1,6}[ \\t]+")
    private val LIST_PREFIX = Regex("^(?:[-*+][ \\t]+\\[[ xX]][ \\t]+|[-*+][ \\t]+|\\d+[.)][ \\t]+)")
    private val QUOTE_PREFIX = Regex("^>[ \\t]?")

    // —— 行级操作 ——

    /** 设置标题级别；level = 0 表示还原为正文。 */
    fun setHeading(state: EditState, level: Int): EditState = mapLines(state) { line ->
        val stripped = line.replaceFirst(HEADING_PREFIX, "")
        if (level == 0) stripped else "#".repeat(level) + " " + stripped
    }

    /** 无序列表 / 待办 / 引用：所选各行都已有该前缀时移除，否则统一加上。 */
    fun toggleLinePrefix(state: EditState, prefix: LinePrefix): EditState {
        val lines = lineRange(state).let { (s, e) -> state.text.substring(s, e).split('\n') }
        val allHave = lines.filter { it.isNotBlank() }.ifEmpty { lines }.all { hasPrefix(it, prefix) }
        return mapLines(state) { line ->
            val indent = line.takeWhile { it == ' ' || it == '\t' }
            val body = line.substring(indent.length)
            when {
                allHave -> indent + removePrefix(body, prefix)
                line.isBlank() && lines.size > 1 -> line
                prefix == LinePrefix.QUOTE -> indent + prefix.marker + body
                else -> indent + prefix.marker + body.replaceFirst(LIST_PREFIX, "")
            }
        }
    }

    private fun hasPrefix(line: String, prefix: LinePrefix): Boolean {
        val body = line.trimStart(' ', '\t')
        return when (prefix) {
            LinePrefix.TASK -> Regex("^[-*+][ \\t]+\\[[ xX]]").containsMatchIn(body)
            LinePrefix.BULLET -> Regex("^[-*+][ \\t]+").containsMatchIn(body) && !hasPrefix(line, LinePrefix.TASK)
            LinePrefix.QUOTE -> body.startsWith(">")
        }
    }

    private fun removePrefix(body: String, prefix: LinePrefix): String = when (prefix) {
        LinePrefix.QUOTE -> body.replaceFirst(QUOTE_PREFIX, "")
        else -> body.replaceFirst(LIST_PREFIX, "")
    }

    // —— 行内操作 ——

    /** 加粗 `**`、斜体 `*`、删除线 `~~`、行内代码 `` ` ``：已被包裹时去掉，否则包上。 */
    fun toggleWrap(state: EditState, marker: String): EditState {
        val text = state.text
        val m = marker.length
        if (state.hasSelection) {
            val sel = state.selected
            if (sel.length >= 2 * m && sel.startsWith(marker) && sel.endsWith(marker) && !isLongerRun(sel, 0, marker)) {
                val inner = sel.substring(m, sel.length - m)
                return replace(state, state.start, state.end, inner, state.start, state.start + inner.length)
            }
            if (isWrappedAround(text, state.start, state.end, marker)) {
                val newText = text.substring(0, state.start - m) + sel + text.substring(state.end + m)
                return EditState(newText, state.start - m, state.end - m)
            }
            return replace(state, state.start, state.end, marker + sel + marker, state.start + m, state.end + m)
        }
        // 无选区：光标恰好在一对空标记中间时删掉，否则插入一对标记并把光标放在中间
        if (isWrappedAround(text, state.start, state.start, marker)) {
            val newText = text.substring(0, state.start - m) + text.substring(state.start + m)
            return EditState(newText, state.start - m)
        }
        return replace(state, state.start, state.start, marker + marker, state.start + m, state.start + m)
    }

    private fun isWrappedAround(text: String, start: Int, end: Int, marker: String): Boolean {
        val m = marker.length
        if (start < m || end + m > text.length) return false
        if (text.substring(start - m, start) != marker || text.substring(end, end + m) != marker) return false
        // 斜体 `*` 不能把加粗 `**` 的一半当成自己的标记
        val c = marker[0]
        val before = start - m - 1
        val after = end + m
        return !(before >= 0 && text[before] == c) && !(after < text.length && text[after] == c)
    }

    private fun isLongerRun(s: String, at: Int, marker: String): Boolean =
        s.length > at + marker.length && s[at + marker.length] == marker[0] && marker.length == 1

    /** 代码块：有选区时包住所选各行，否则在下一行插入空代码块并把光标放进去。 */
    fun insertCodeBlock(state: EditState): EditState {
        if (state.hasSelection) {
            val (s, e) = lineRange(state)
            val body = state.text.substring(s, e)
            val block = "```\n$body\n```"
            return replace(state, s, e, block, s + 4, s + 4 + body.length)
        }
        return insertBlock(state, "```\n\n```", cursorOffset = 4)
    }

    /** 分割线：插在光标所在行之后，独占一行。 */
    fun insertHorizontalRule(state: EditState): EditState = insertBlock(state, "---", cursorOffset = 3)

    /** 插入双链 `[[名称]]`；有选区且未给名称时，把选中文字变成双链。 */
    fun insertWikiLink(state: EditState, name: String?, embed: Boolean = false): EditState {
        val target = name ?: state.selected
        val link = (if (embed) "!" else "") + "[[" + target + "]]"
        if (target.isEmpty()) {
            return replace(state, state.start, state.end, "[[]]", state.start + 2, state.start + 2)
        }
        val caret = state.start + link.length
        return replace(state, state.start, state.end, link, caret, caret)
    }

    /** Ctrl/⌘+K：插入 Markdown 链接 `[文字](|)`，光标停在地址处。 */
    fun insertMarkdownLink(state: EditState): EditState {
        val label = state.selected
        val inserted = "[$label]()"
        val caret = state.start + label.length + 3
        return replace(state, state.start, state.end, inserted, caret, caret)
    }

    /** 切换待办复选框；markOffset 指向 `[ ]` 中间的字符。 */
    fun toggleTask(text: String, markOffset: Int): String {
        val c = text.getOrNull(markOffset) ?: return text
        val next = if (c == ' ') 'x' else ' '
        return text.substring(0, markOffset) + next + text.substring(markOffset + 1)
    }

    /** 当前行（或选区覆盖的各行）的标题级别；混合时返回 null。 */
    fun headingLevel(state: EditState): Int? {
        val (s, e) = lineRange(state)
        val levels = state.text.substring(s, e).split('\n').map { line ->
            HEADING_PREFIX.find(line)?.value?.trimEnd()?.length ?: 0
        }.distinct()
        return levels.singleOrNull()
    }

    // —— 内部工具 ——

    /** 选区所覆盖的完整行的 [start, end)。 */
    fun lineRange(state: EditState): Pair<Int, Int> {
        val text = state.text
        val s = text.lastIndexOf('\n', state.start - 1).let { if (state.start == 0 || it < 0) 0 else it + 1 }
        // 选区结尾正好落在下一行行首时，不把那一行算进来
        val endAnchor = if (state.hasSelection && state.end > s && text.getOrNull(state.end - 1) == '\n') state.end - 1 else state.end
        val e = text.indexOf('\n', endAnchor).let { if (it < 0) text.length else it }
        return s to e
    }

    /** 逐行替换，并按每行的长度变化平移选区两端。 */
    private fun mapLines(state: EditState, transform: (String) -> String): EditState {
        val (s, e) = lineRange(state)
        val oldLines = state.text.substring(s, e).split('\n')
        val newLines = oldLines.map(transform)
        val joined = newLines.joinToString("\n")
        val newText = state.text.substring(0, s) + joined + state.text.substring(e)

        // 选区从行首开始时保持在行首，让整行（含新前缀）仍在选区内
        fun shift(pos: Int, keepLineStart: Boolean = false): Int {
            var oldLineStart = s
            var newLineStart = s
            for (i in oldLines.indices) {
                val oldLen = oldLines[i].length
                val newLen = newLines[i].length
                if (pos <= oldLineStart + oldLen) {
                    val col = pos - oldLineStart
                    if (keepLineStart && col == 0) return newLineStart
                    // 前缀变化发生在行首：光标保持在正文的相对位置
                    val delta = newLen - oldLen
                    return (newLineStart + (col + delta).coerceIn(0, newLen)).coerceAtLeast(newLineStart)
                }
                oldLineStart += oldLen + 1
                newLineStart += newLen + 1
            }
            return pos + (joined.length - (e - s))
        }

        val newStart = if (state.start < s) state.start else shift(state.start, keepLineStart = state.hasSelection)
        val newEnd = if (state.hasSelection) shift(state.end).coerceAtLeast(newStart) else newStart
        return EditState(newText, newStart, newEnd)
    }

    private fun insertBlock(state: EditState, block: String, cursorOffset: Int): EditState {
        val text = state.text
        val lineEnd = text.indexOf('\n', state.end).let { if (it < 0) text.length else it }
        val lineStart = lineRange(state).first
        val currentLineEmpty = text.substring(lineStart, lineEnd).isBlank()
        return if (currentLineEmpty) {
            replace(state, lineStart, lineEnd, block, lineStart + cursorOffset, lineStart + cursorOffset)
        } else {
            val inserted = "\n" + block
            replace(state, lineEnd, lineEnd, inserted, lineEnd + 1 + cursorOffset, lineEnd + 1 + cursorOffset)
        }
    }

    private fun replace(state: EditState, from: Int, to: Int, with: String, selStart: Int, selEnd: Int): EditState {
        val newText = state.text.substring(0, from) + with + state.text.substring(to)
        return EditState(newText, selStart, selEnd)
    }
}
