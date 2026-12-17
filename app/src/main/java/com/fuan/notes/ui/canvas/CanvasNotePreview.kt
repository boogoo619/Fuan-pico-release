package com.fuan.notes.ui.canvas

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import com.fuan.notes.core.markdown.InlineKind
import com.fuan.notes.core.markdown.InlineText
import com.fuan.notes.core.markdown.MarkdownRender
import com.fuan.notes.core.markdown.MdBlock

/** 用一个可折行、可省略的文本布局显示卡内正文。 */
internal fun notePreview(text: String): AnnotatedString = buildAnnotatedString {
    val source = text.replace("\r\n", "\n")
    for (block in MarkdownRender.blocks(source)) {
        when (block) {
            is MdBlock.Properties, is MdBlock.Frontmatter, is MdBlock.Code, is MdBlock.Image, is MdBlock.Rule -> continue
            else -> Unit
        }
        if (length > 0) {
            append('\n')
            // 块起点前紧邻的源码行为空时，多留一个换行。
            val end = block.start - 1
            val start = source.lastIndexOf('\n', end - 1) + 1
            if (source.substring(start, end).isBlank()) append('\n')
        }
        when (block) {
            is MdBlock.Heading -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 1.12.em)) { appendInline(block.inline) }
            is MdBlock.Paragraph -> appendInline(block.inline)
            is MdBlock.Quote -> appendInline(block.inline)
            is MdBlock.ListItem -> appendItem(block.depth, block.checked, block.ordinal, block.inline)
            is MdBlock.QuoteTask -> appendItem(block.depth, block.checked, null, block.inline)
            is MdBlock.Table -> {
                for ((i, row) in (listOf(block.header) + block.rows).withIndex()) {
                    if (i > 0) append('\n')
                    row.forEachIndexed { j, cell ->
                        if (j > 0) append(" | ")
                        appendInline(cell)
                    }
                }
            }
            else -> Unit
        }
    }
}

private fun AnnotatedString.Builder.appendItem(depth: Int, checked: Boolean?, ordinal: String?, inline: InlineText) {
    repeat(depth) { append("  ") }
    append(when (checked) { true -> "☑"; false -> "☐"; null -> ordinal ?: "•" })
    append(' ')
    appendInline(inline)
}

private fun AnnotatedString.Builder.appendInline(inline: InlineText) {
    val start = length
    append(inline.text)
    for (span in inline.spans) {
        val style = when (span.kind) {
            InlineKind.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            InlineKind.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
            else -> continue
        }
        addStyle(style, start + span.start, start + span.end)
    }
}
