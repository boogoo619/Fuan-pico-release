package com.fuan.notes.core.vault

import com.fuan.notes.core.markdown.MarkdownScanner
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 笔记的「创建时间 / 修改时间」（docs/features/star-map.md「笔记的时间」）。
 *
 * frontmatter 里有 `demo-created` / `demo-modified` 时优先用它们（分别代替创建、修改时间），两个键互不依赖；
 * 缺省与解析失败都取文件系统的时间。值可以是 `YYYY-MM-DD`，也可以是带时间的 ISO 8601；不带时区的按本机时区。
 * 与 AVP 的 `NoteTimeKeys`（FuanCore/NoteTimes.swift）行为相同，各自实现。
 */
object NoteTimeKeys {
    const val CREATED = "demo-created"
    const val MODIFIED = "demo-modified"

    /** frontmatter 总在文件最前面，读开头这么多字节就够，不读整篇。 */
    const val HEAD_BYTES = 4096

    data class Times(val created: Long?, val modified: Long?)

    /** [head] 是文件开头的字节（可能截断）；截断导致 frontmatter 没闭合时，两个值都为 null。 */
    fun read(head: ByteArray): Times {
        val fm = MarkdownScanner.parseFrontmatter(LoadedText.decode(head).text) ?: return Times(null, null)
        return Times(value(fm.body, CREATED)?.let(::parse), value(fm.body, MODIFIED)?.let(::parse))
    }

    /** 取出 `key: value` 的值（去首尾空白与成对引号）；只认行首的精确键名。 */
    internal fun value(body: String, key: String): String? {
        for (line in body.split('\n')) {
            if (!line.startsWith("$key:")) continue
            var v = line.substring(key.length + 1).trim()
            if (v.length >= 2 && (v[0] == '"' || v[0] == '\'') && v.last() == v[0]) v = v.substring(1, v.length - 1)
            return v
        }
        return null
    }

    /** 解析失败返回 null（调用方当作没有这个键）。 */
    fun parse(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        runCatching { return LocalDate.parse(s).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        return null
    }
}
