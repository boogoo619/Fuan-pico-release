package com.fuan.notes.core.vault

/**
 * 反链引用片段的展示清洗与目标高亮范围计算（纯 Kotlin，便于单测）：
 * - 去掉行首列表符、引用符、标题井号与待办框等冗余 Markdown 前缀；
 * - 将 `[[目标|别名]]` / `[[目标#标题]]` 还原为可读文字，剥除粗斜体星号与行内反引号；
 * - 返回清理后的文本及其中所有命中当前笔记标题（或别名引用）的区间，用于界面局部高亮。
 */
data class FormattedBacklinkSnippet(
    val text: String,
    val highlights: List<IntRange>,
)

object BacklinkSnippetFormatter {
    private val leadingPrefix = Regex("""^(…)?\s*(?:#{1,6}\s+|>\s+|[-*+]\s+(?:\[[ xX]\]\s+)?|\d+\.\s+)""")
    private val wikiLink = Regex("""!?\[\[([^\]|]+)(?:\|([^\]]+))?\]\]""")
    private val mdLink = Regex("""\[([^\]]+)\]\([^)]+\)""")
    private val emphasis = Regex("""(\*\*|__|~~|\*|`+)""")
    private val multiSpace = Regex("""\s+""")

    fun format(rawSnippet: String, targetTitle: String): FormattedBacklinkSnippet {
        val normalizedTarget = targetTitle.trim()
        val stripped = rawSnippet.trim()
            .replace(leadingPrefix) { m -> m.groupValues[1] }
            .replace(mdLink) { m -> m.groupValues[1] }

        // 先展开双链，同时记录直接指向 targetTitle 的展示区间，避免别名与标题不同时丢掉高亮。
        val sb = StringBuilder()
        val rawHighlights = mutableListOf<IntRange>()
        var cursor = 0
        for (match in wikiLink.findAll(stripped)) {
            if (match.range.first > cursor) {
                sb.append(cleanInline(stripped.substring(cursor, match.range.first)))
            }
            val rawTarget = match.groupValues[1]
            val alias = match.groupValues[2]
            val targetBase = rawTarget.substringBefore('#').substringAfterLast('/').removeSuffix(".md").trim()
            val heading = rawTarget.substringAfter('#', "").trim()
            val display = when {
                alias.isNotBlank() -> alias.trim()
                heading.isNotEmpty() && targetBase.isNotEmpty() -> "$targetBase › $heading"
                targetBase.isNotEmpty() -> targetBase
                else -> rawTarget.trim()
            }
            val start = sb.length
            sb.append(display)
            if (normalizedTarget.isNotEmpty() && targetBase.equals(normalizedTarget, ignoreCase = true) && display.isNotEmpty()) {
                rawHighlights += start until (start + display.length)
            }
            cursor = match.range.last + 1
        }
        if (cursor < stripped.length) {
            sb.append(cleanInline(stripped.substring(cursor)))
        }

        val cleaned = sb.toString().replace(multiSpace, " ").trim()
        if (cleaned.isEmpty()) return FormattedBacklinkSnippet("", emptyList())

        // 对压缩空格后的文本重新定位：优先按 targetTitle 命中，如原始双链使用了别名则一并补充。
        val highlights = mutableListOf<IntRange>()
        if (normalizedTarget.isNotEmpty()) {
            var from = 0
            while (from < cleaned.length) {
                val idx = cleaned.indexOf(normalizedTarget, startIndex = from, ignoreCase = true)
                if (idx < 0) break
                highlights += idx until (idx + normalizedTarget.length)
                from = idx + normalizedTarget.length
            }
        }
        if (highlights.isEmpty() && rawHighlights.isNotEmpty()) {
            val rawText = sb.toString()
            for (r in rawHighlights) {
                val phrase = rawText.substring(r.first, (r.last + 1).coerceAtMost(rawText.length)).trim()
                if (phrase.isEmpty()) continue
                val idx = cleaned.indexOf(phrase, ignoreCase = true)
                if (idx >= 0) highlights += idx until (idx + phrase.length)
            }
        }
        return FormattedBacklinkSnippet(cleaned, mergeRanges(highlights))
    }

    private fun cleanInline(part: String): String = emphasis.replace(part, "")

    private fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
        if (ranges.size <= 1) return ranges
        val sorted = ranges.sortedBy { it.first }
        val out = mutableListOf(sorted.first())
        for (r in sorted.drop(1)) {
            val last = out.last()
            if (r.first <= last.last + 1) {
                out[out.lastIndex] = last.first..maxOf(last.last, r.last)
            } else {
                out += r
            }
        }
        return out
    }
}
