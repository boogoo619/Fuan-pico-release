package com.fuan.notes.ui.matrix

/**
 * 将当前笔记解构为矩阵空间的三层视觉养料：
 * 1. [rainGlyphs]：最多 38 个去重后的笔记核心汉字 / 字母，与 24 个经典半角片假名混编进 `MatrixRoomAtlas`，
 *    让全屋墙壁、桌面、空中雨丝与用户的代码双手直接流淌这篇笔记的字符；
 * 2. [title] / [highlights] / [phrases]：供空中「记忆残响」凝结显影的主标题、双链词与 **10～28 字完整优美长句**；
 * 3. [streamSequences]：按原文词句顺序映射为图集下标的竖排序列，供触手可及的近景主雨柱逐字淌下。
 */
internal class MatrixNoteDigest(
    val title: String,
    /** 高优词条：二级标题与 [[双链词]]（子弹时间爆发时围绕用户同步定格显影）。 */
    val highlights: List<String>,
    /** 浮游词句池（优先保留 10～28 字的完整长句，兼具可读性与空间存在感）。 */
    val phrases: List<String>,
    /** 混入全屋雨图集的前 38 个去重笔记单字。 */
    val rainGlyphs: List<String>,
    /** 每条近景主雨柱循环流淌的字在 `MatrixRoomAtlas`（0..61）中的下标序列。 */
    val streamSequences: List<IntArray>,
)

internal object MatrixNoteExtractor {
    private val WIKILINK_REGEX = Regex("""\[\[([^\]|#]+)(?:#[^\]|]*)?(?:\|([^\]]+))?\]\]""")
    private val MD_LINK_REGEX = Regex("""\[([^\]]+)\]\([^)]+\)""")
    // 优先只在句末终止符处断句，保留句内逗号以产出更完整、更有韵味的长句（10～28 字）
    private val SENTENCE_SPLIT = Regex("""[。；！？!?;]+|\r?\n""")
    private val SUB_CLAUSE_SPLIT = Regex("""[，、：,:]+""")

    fun extract(path: String?, rawSource: String): MatrixNoteDigest {
        val fallbackTitle = path
            ?.substringAfterLast('/')
            ?.removeSuffix(".md")
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "浮案"

        val body = stripFrontmatter(rawSource)
        var mainTitle: String? = null
        val headings = ArrayList<String>()
        val wikiTerms = ArrayList<String>()
        val cleanLines = ArrayList<String>()

        // 1. 提取 [[双链]] 显示词
        for (m in WIKILINK_REGEX.findAll(body)) {
            val alias = m.groupValues.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
            val target = m.groupValues[1].trim().substringAfterLast('/').removeSuffix(".md").trim()
            val term = cleanInline(alias ?: target)
            if (term.codePointCount(0, term.length) in 2..22 && term !in wikiTerms) {
                wikiTerms += term
            }
        }

        // 2. 逐行扫描标题与正文语句（跳过代码块围栏、HTML 注释与表格分隔线）
        var inCodeFence = false
        for (rawLine in body.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence
                continue
            }
            if (inCodeFence || trimmed.isEmpty() || trimmed.startsWith("<!--") || trimmed.startsWith("|---")) continue

            if (trimmed.startsWith("#")) {
                val level = trimmed.takeWhile { it == '#' }.length
                val hText = cleanInline(trimmed.drop(level).trim())
                if (hText.isNotEmpty()) {
                    if (level == 1 && mainTitle == null) {
                        mainTitle = trimCodePoints(hText, 26)
                    } else if (hText.codePointCount(0, hText.length) in 2..24 && hText !in headings) {
                        headings += hText
                    }
                }
                continue
            }
            cleanLines += cleanInline(trimmed)
        }

        val resolvedTitle = mainTitle ?: fallbackTitle

        // 3. 组装高优词条与更修长的浮游长句池（优先拼合出 16～35 字的舒展长句，让逐字多米诺解构涟漪拥有充足传导跨度）
        val highlights = LinkedHashSet<String>()
        headings.take(10).forEach { if (it != resolvedTitle) highlights += it }
        wikiTerms.take(10).forEach { if (it != resolvedTitle) highlights += it }

        val longSentences = LinkedHashSet<String>()
        for (line in cleanLines) {
            var lineCarry = ""
            for (rawSent in SENTENCE_SPLIT.split(line)) {
                val sent = rawSent.trim()
                val len = sent.codePointCount(0, sent.length)
                if (len < 4) continue
                if (len <= 35) {
                    // 若同一段落内相邻两句较短（拼合后 <= 35 字），自动串成一条修长词句，避免满天都是十来字的短句
                    if (lineCarry.isEmpty()) {
                        if (len < 18) {
                            lineCarry = sent
                        } else {
                            longSentences += sent
                        }
                    } else {
                        val merged = "$lineCarry · $sent"
                        if (merged.codePointCount(0, merged.length) <= 35) {
                            lineCarry = merged
                            if (lineCarry.codePointCount(0, lineCarry.length) >= 18) {
                                longSentences += lineCarry
                                lineCarry = ""
                            }
                        } else {
                            longSentences += lineCarry
                            lineCarry = if (len < 18) sent else {
                                longSentences += sent
                                ""
                            }
                        }
                    }
                } else {
                    if (lineCarry.isNotEmpty()) {
                        longSentences += lineCarry
                        lineCarry = ""
                    }
                    // 超长句按逗号贪心合并为 18～34 字的修长分句
                    val subParts = SUB_CLAUSE_SPLIT.split(sent).map { it.trim() }.filter { it.isNotEmpty() }
                    var acc = ""
                    for (part in subParts) {
                        val combined = if (acc.isEmpty()) part else "$acc，$part"
                        val cLen = combined.codePointCount(0, combined.length)
                        if (cLen <= 34) {
                            acc = combined
                        } else {
                            if (acc.codePointCount(0, acc.length) >= 8) {
                                longSentences += acc
                            }
                            acc = if (part.codePointCount(0, part.length) <= 34) {
                                part
                            } else {
                                sliceLongClause(part, longSentences)
                                ""
                            }
                        }
                        if (longSentences.size >= 36) break
                    }
                    if (acc.codePointCount(0, acc.length) >= 8 && longSentences.size < 36) {
                        longSentences += acc
                    }
                }
                if (longSentences.size >= 36) break
            }
            if (lineCarry.codePointCount(0, lineCarry.length) >= 5 && longSentences.size < 36) {
                longSentences += lineCarry
            }
            if (longSentences.size >= 36) break
        }

        // 词句池以 16～35 字修长语句为主力（占 80%+），少量穿插较长标题/双链，减少零碎短词占比
        val phrases = LinkedHashSet<String>()
        phrases += resolvedTitle
        val sentList = longSentences.sortedByDescending {
            val l = it.codePointCount(0, it.length)
            if (l in 18..34) 100 + l else l
        }
        val hiList = highlights.filter { it.codePointCount(0, it.length) >= 7 }
        for (i in sentList.indices) {
            phrases += sentList[i]
            if (i % 4 == 3 && i / 4 < hiList.size) phrases += hiList[i / 4]
            if (phrases.size >= 44) break
        }
        if (phrases.size < 6) {
            highlights.forEach { if (phrases.size < 44) phrases += it }
        }
        if (phrases.size < 3) {
            phrases += fallbackTitle
            phrases += "浮案 · $fallbackTitle"
        }

        // 4. 提取最多 38 个有代表性的笔记单字（按标题 → 双链 → 正文顺序去重）
        val charSet = LinkedHashSet<String>()
        fun collectChars(s: String) {
            var i = 0
            while (i < s.length && charSet.size < MatrixRoomAtlas.MAX_NOTE_GLYPHS) {
                val cp = s.codePointAt(i)
                i += Character.charCount(cp)
                if (isGoodRainCodePoint(cp)) {
                    charSet += String(Character.toChars(cp))
                }
            }
        }
        collectChars(resolvedTitle)
        highlights.forEach(::collectChars)
        cleanLines.forEach(::collectChars)
        val rainGlyphs = charSet.toList()

        // 建立字符 → MatrixRoomAtlas 槽位 (0..61) 映射，使近景主雨柱按原文顺序落字
        val atlasGlyphs = MatrixRoomAtlas.composeGlyphList(rainGlyphs)
        val glyphToIndex = HashMap<String, Int>(atlasGlyphs.size * 2)
        atlasGlyphs.forEachIndexed { idx, g -> glyphToIndex.putIfAbsent(g, idx) }

        val streamSequences = ArrayList<IntArray>()
        for (phrase in phrases) {
            val seq = ArrayList<Int>()
            var i = 0
            while (i < phrase.length) {
                val cp = phrase.codePointAt(i)
                i += Character.charCount(cp)
                val ch = String(Character.toChars(cp))
                val idx = glyphToIndex[ch]
                if (idx != null) {
                    seq += idx
                } else if (!Character.isWhitespace(cp)) {
                    val kataStart = rainGlyphs.size.coerceAtMost(MatrixRoomAtlas.GLYPHS - 1)
                    val span = (MatrixRoomAtlas.GLYPHS - kataStart).coerceAtLeast(1)
                    seq += kataStart + ((cp and 0x7FFF) % span)
                }
            }
            if (seq.size >= 2) {
                val tailBase = rainGlyphs.size.coerceAtMost(MatrixRoomAtlas.GLYPHS - 2)
                seq += tailBase
                streamSequences += seq.toIntArray()
            }
        }
        if (streamSequences.isEmpty()) {
            streamSequences += IntArray(12) { it % MatrixRoomAtlas.GLYPHS }
        }

        return MatrixNoteDigest(
            title = resolvedTitle,
            highlights = highlights.toList(),
            phrases = phrases.toList(),
            rainGlyphs = rainGlyphs,
            streamSequences = streamSequences,
        )
    }

    private fun sliceLongClause(clause: String, out: MutableSet<String>) {
        var offset = 0
        while (offset < clause.length && out.size < 36) {
            val rem = clause.codePointCount(offset, clause.length)
            if (rem < 8) break
            val take = minOf(30, rem)
            val end = clause.offsetByCodePoints(offset, take)
            out += clause.substring(offset, end).trim()
            offset = end
        }
    }

    internal fun stripFrontmatter(raw: String): String {
        val text = raw.removePrefix("\uFEFF")
        if (!text.startsWith("---\n") && !text.startsWith("---\r\n")) return text
        val lines = text.lines()
        for (i in 1 until minOf(lines.size, 60)) {
            val t = lines[i].trimEnd()
            if (t == "---" || t == "...") {
                return lines.drop(i + 1).joinToString("\n")
            }
        }
        return text
    }

    private fun cleanInline(s: String): String {
        var out = s
        out = WIKILINK_REGEX.replace(out) { m ->
            m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
                ?: m.groupValues[1].substringAfterLast('/').removeSuffix(".md")
        }
        out = MD_LINK_REGEX.replace(out, "$1")
        out = out.replace(Regex("""^[-*+]\s*(\[[ xX]\]\s*)?"""), "")
        out = out.replace(Regex("""^\d+\.\s+"""), "")
        out = out.replace(Regex("""^>\s*"""), "")
        out = out.replace(Regex("""[*_`~]"""), "")
        return out.replace(Regex("""\s+"""), " ").trim()
    }

    private fun isGoodRainCodePoint(cp: Int): Boolean {
        val type = Character.getType(cp)
        return cp in 0x4E00..0x9FFF ||
            cp in 0x3400..0x4DBF ||
            type == Character.UPPERCASE_LETTER.toInt() ||
            type == Character.LOWERCASE_LETTER.toInt() ||
            type == Character.DECIMAL_DIGIT_NUMBER.toInt()
    }

    private fun trimCodePoints(s: String, maxChars: Int): String {
        if (s.codePointCount(0, s.length) <= maxChars) return s
        val endOffset = s.offsetByCodePoints(0, maxChars)
        return s.substring(0, endOffset).trim()
    }
}
