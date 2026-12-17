package com.fuan.notes.core.markdown

/**
 * 笔记属性：把 frontmatter 识别成「标签 / 别名 / 创建 / 其余键」（docs/features/note-reading-editing.md 第 5 节）。
 * 只认最常见的几种写法，有一行认不出就整块按原文显示，不做部分渲染。
 *
 * 规则与 AVP 网页编辑器的 `properties.js` 相同，标签须与索引（[MarkdownScanner.parseFrontmatter]）一致；
 * 两端共用样本 `fixtures/golden/frontmatter/`。
 */
data class NoteProperties(
    /** 胶囊：顺序同文件，已去引号和开头的 `#`。 */
    val tags: List<String>,
    val aliases: List<String>,
    /** 空串表示摘要里省略。 */
    val created: String,
    /** 展开区的其余键，按文件顺序；列表值用「、」连接，空值为 `""`（界面显示「—」）。 */
    val rest: List<Pair<String, String>>,
) {
    val isEmpty: Boolean get() = tags.isEmpty() && aliases.isEmpty() && created.isEmpty() && rest.isEmpty()
}

/** 阅读态里 frontmatter 的显示方式；[end] 是 frontmatter 在源码里的结束偏移（含结尾换行）。 */
sealed interface FrontmatterView {
    /** 没有 frontmatter（或只有开头的 `---`）：按正文处理。 */
    data object None : FrontmatterView
    /** 空 frontmatter：整块不显示。 */
    data class Empty(val end: Int) : FrontmatterView
    /** 认不出：整块按原文显示。 */
    data class Raw(val end: Int) : FrontmatterView
    data class Shown(val end: Int, val properties: NoteProperties) : FrontmatterView
}

object NotePropertiesParser {

    private val KEY_LINE = Regex("^([^\\s:#'\"\\[\\]{}&*!|>%@,?`-](?:[^:]*[^\\s:])?):(?:[ \\t]+(.*?))?[ \\t]*$")
    private val ITEM_LINE = Regex("^[ \\t]+-(?:[ \\t]+(.*?))?[ \\t]*$")
    private val COMMENT = Regex("^[ \\t]*#")
    private val MAPPING_ITEM = Regex("^[^\\s'\"]+:(\\s|$)")
    private val LIST_KEYS = setOf("tags", "aliases")
    private val HIDDEN_KEYS = setOf("demo-created", "demo-modified")

    fun classify(text: String): FrontmatterView {
        val fm = MarkdownScanner.parseFrontmatter(text) ?: return FrontmatterView.None
        if (fm.body.isBlank()) return FrontmatterView.Empty(fm.end)
        val props = parse(fm.body) ?: return FrontmatterView.Raw(fm.end)
        return FrontmatterView.Shown(fm.end, props)
    }

    /** [body]：两条分隔线之间的文字。返回 null 表示认不出。 */
    fun parse(body: String): NoteProperties? {
        val entries = ArrayList<Pair<String, MutableList<String>>>()
        var list: MutableList<String>? = null
        for (raw in body.split('\n')) {
            val line = raw.trimEnd('\r')
            if (line.isBlank() || COMMENT.containsMatchIn(line)) continue
            val item = ITEM_LINE.find(line)
            if (item != null) {
                val current = list ?: return null
                val value = item.groups[1]?.value ?: ""
                if (MAPPING_ITEM.containsMatchIn(value) || value.startsWith('[') || value.startsWith('{') || scalar(value) == null) return null
                current += value
                continue
            }
            val key = KEY_LINE.find(line) ?: return null
            val value = key.groups[2]?.value ?: ""
            val parts: MutableList<String>
            if (value.isEmpty()) {
                parts = ArrayList()
                list = parts
            } else {
                list = null
                parts = when {
                    value[0] == '[' -> flowList(value) ?: return null
                    scalar(value) == null -> return null
                    key.groupValues[1] in LIST_KEYS -> value.split(',').toMutableList()
                    else -> mutableListOf(value)
                }
            }
            entries += key.groupValues[1] to parts
        }

        var tags = emptyList<String>()
        var aliases = emptyList<String>()
        var created = ""
        val rest = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        for ((key, parts) in entries) {
            // 演示用时间键不在属性区显示，展开区也不列（star-map.md「笔记的时间」）
            if (key in HIDDEN_KEYS) continue
            val values = parts.map(::unquote).filter { it.isNotEmpty() }
            if (key !in seen && (key in LIST_KEYS || key == "created")) {
                seen += key
                when (key) {
                    "tags" -> tags = values.map { it.removePrefix("#") }.filter { it.isNotEmpty() }
                    "aliases" -> aliases = values
                    else -> created = values.joinToString("、")
                }
            } else {
                rest += key to values.joinToString("、")
            }
        }
        return NoteProperties(tags, aliases, created, rest)
    }

    private fun unquote(value: String) = value.trim().trimStart('"', '\'').trimEnd('"', '\'')

    /** 标量：带引号的必须成对闭合；块标量、锚点、别名、类型标记、映射都不认（null）。 */
    private fun scalar(value: String): String? {
        if (value.isEmpty()) return ""
        if (value[0] in "|>&*!{%@`") return null
        val q = value[0]
        if ((q == '"' || q == '\'') && (value.length < 2 || value.last() != q)) return null
        return unquote(value)
    }

    private fun flowList(value: String): MutableList<String>? {
        if (!value.endsWith(']')) return null
        val inner = value.substring(1, value.length - 1)
        if (inner.any { it in "[]{}" }) return null
        return inner.split(',').toMutableList()
    }
}
