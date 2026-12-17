package com.fuan.notes.core.markdown

/** 把一行 Markdown 转成适合摘要 / 片段显示的纯文本：去掉行内标记，双链只留显示文字。 */
object MarkdownPlain {

    private val WIKI = Regex("!?\\[\\[([^\\]|#]*)(?:#([^\\]|]*))?(?:\\|([^\\]]*))?]]")
    private val LINK = Regex("!?\\[([^\\]]*)]\\([^)]*\\)")
    private val EMPHASIS = Regex("(\\*\\*|__|~~|==)(.+?)\\1")
    private val ITALIC = Regex("(?<![*\\w])[*_](?=\\S)(.+?)(?<=\\S)[*_](?![*\\w])")
    private val CODE = Regex("`+([^`]+)`+")
    private val COMMENT = Regex("%%.*?%%")
    private val BLOCK_ID = Regex("[ \\t]+\\^[A-Za-z0-9-]+\\s*$")
    private val MULTI_SPACE = Regex("[ \\t]{2,}")
    private val LINE_PREFIX = Regex("^\\s*(?:>\\s*)*(?:#{1,6}\\s+|[-*+]\\s+\\[[ xX/>?!-]]\\s+|[-*+]\\s+|\\d+[.)]\\s+)?(?:\\[![a-zA-Z0-9_-]+][+-]?(?:\\s+|$))?")

    fun line(s: String): String {
        var t = s.replaceFirst(LINE_PREFIX, "")
        t = COMMENT.replace(t, "")
        t = BLOCK_ID.replace(t, "")
        t = WIKI.replace(t) { m -> m.groupValues[3].ifEmpty { m.groupValues[1].ifEmpty { m.groupValues[2] } } }
        t = LINK.replace(t) { it.groupValues[1] }
        t = CODE.replace(t) { it.groupValues[1] }
        t = EMPHASIS.replace(t) { it.groupValues[2] }
        t = ITALIC.replace(t) { it.groupValues[1] }
        t = MULTI_SPACE.replace(t, " ")
        return t.trim()
    }
}
