package com.fuan.notes.core.ai

import com.fuan.notes.core.markdown.MarkdownScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 改 frontmatter 的 `tags`（star-map-ai.md 第 8 节）。纯函数：输入、输出都是整篇文本（[com.fuan.notes.core.vault.LoadedText.text]，换行已统一为 `\n`）。
 *
 * - 已有 `tags` 时追加，保持原写法：行内 `tags: [a, b]` 仍是行内，块状 `- a` 仍是块状；
 * - 没有 frontmatter 时在文件开头新建（块状写法）；有 frontmatter 但没有 `tags` 时在末尾加一个块状 `tags`；
 * - 已有同名标签不重复加（不区分大小写，忽略开头的 `#` 与引号）；
 * - **只改 `tags` 这一处，文件其余部分逐字节不变**；
 * - frontmatter 识别不了（多行字符串、嵌套映射、锚点等，同 note-reading-editing.md「整块按原文显示」的情况）时不改，报告 [Result.Unrecognized]。
 */
object FrontmatterTags {
    sealed class Result {
        data class Changed(val text: String) : Result()
        /** 没有需要改的（要加的都已经有、要删的都没有）。 */
        data object Unchanged : Result()
        /** frontmatter 识别不了，这篇不改（引路光短语「有几篇没能改」）。 */
        data object Unrecognized : Result()
    }

    fun edit(text: String, add: List<String>, remove: List<String> = emptyList()): Result {
        val adds = dedupe(add.map(::normalize).filter { it.isNotEmpty() })
        val removes = remove.map { key(normalize(it)) }.filter { it.isNotEmpty() }.toSet()
        val fm = locate(text)
        if (fm == null) {
            // 没有 frontmatter：只有「加」才新建。
            val toAdd = adds.filter { key(it) !in removes }
            if (toAdd.isEmpty()) return Result.Unchanged
            return Result.Changed("---\ntags:\n" + toAdd.joinToString("") { "  - $it\n" } + "---\n" + text)
        }
        val lines = recognizedLines(fm.inner)?.toMutableList() ?: return Result.Unrecognized

        val keyIndex = lines.indexOfFirst { isKey(it, "tags") }
        if (keyIndex < 0) {
            val toAdd = adds.filter { key(it) !in removes }
            if (toAdd.isEmpty()) return Result.Unchanged
            val block = "tags:\n" + toAdd.joinToString("") { "  - $it\n" }
            // 插在结尾分隔线前面；frontmatter 里没有任何行时也一样。
            return Result.Changed(fm.head + fm.inner + block + fm.tail + fm.rest)
        }

        val value = valueOf(lines[keyIndex])
        if (value.isNotEmpty()) {
            // 行内：`tags: [a, b]` 或 `tags: a, b`。
            val bracketed = value.startsWith("[") && value.endsWith("]")
            val inner = if (bracketed) value.substring(1, value.length - 1) else value
            val before = inner.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val raw = before.toMutableList()
            raw.removeAll { key(normalize(it)) in removes }
            val have = raw.map { key(normalize(it)) }.toSet()
            for (t in adds) if (key(t) !in have && raw.none { key(normalize(it)) == key(t) }) raw += t
            if (raw == before) return Result.Unchanged
            val sep = if (inner.contains(", ") || before.size <= 1) ", " else ","
            val joined = raw.joinToString(sep)
            val newValue = if (bracketed || raw.size != 1) "[$joined]" else joined
            val line = lines[keyIndex]
            val prefix = line.substringBefore(':') + ":"
            val space = line.substring(prefix.length).takeWhile { it == ' ' || it == '\t' }
            lines[keyIndex] = prefix + space.ifEmpty { " " } + newValue
            return Result.Changed(fm.head + lines.joinToString("") { "$it\n" } + fm.tail + fm.rest)
        }

        // 块状：`tags:` 后接若干 `  - a`（中间可夹空行、注释行）。
        val items = mutableListOf<Int>()
        var j = keyIndex + 1
        while (j < lines.size) {
            val t = lines[j].trim()
            if (t.isEmpty() || t.startsWith("#")) { j++; continue }
            if (!isItem(lines[j])) break
            items += j
            j++
        }
        val removeIdx = items.filter { key(normalize(itemValue(lines[it]))) in removes }
        val kept = items.filter { it !in removeIdx }
        val have = kept.map { key(normalize(itemValue(lines[it]))) }.toSet()
        val toAdd = adds.filter { key(it) !in have }
        if (removeIdx.isEmpty() && toAdd.isEmpty()) return Result.Unchanged
        val prefix = items.lastOrNull()?.let { itemPrefix(lines[it]) } ?: "  - "
        val insertAt = (items.lastOrNull() ?: keyIndex) + 1
        lines.addAll(insertAt, toAdd.map { prefix + it })
        for (i in removeIdx.sortedDescending()) lines.removeAt(i)
        return Result.Changed(fm.head + lines.joinToString("") { "$it\n" } + fm.tail + fm.rest)
    }

    /** 撤销一篇：文件仍是改后的样子才恢复原文；期间被别处改过就返回 null（这篇不撤）。 */
    fun undo(before: String, after: String, current: String): String? = if (current == after) before else null

    // —— 识别 ——

    internal class Located(
        /** 开头分隔线（含换行）。 */
        val head: String,
        /** 两条分隔线之间的原文，每行以 `\n` 结尾（空 frontmatter 时为空）。 */
        val inner: String,
        /** 结尾分隔线（含其后的换行，若有）。 */
        val tail: String,
        val rest: String,
    )

    internal fun locate(text: String): Located? {
        val fm = MarkdownScanner.parseFrontmatter(text) ?: return null
        val block = text.substring(0, fm.end)
        val rest = text.substring(fm.end)
        val firstNL = block.indexOf('\n')
        if (firstNL < 0) return null
        val head = block.substring(0, firstNL + 1)
        val body = block.substring(firstNL + 1)
        // 结尾分隔线是最后一行。
        val trimmed = if (body.endsWith("\n")) body.dropLast(1) else body
        val lastNL = trimmed.lastIndexOf('\n')
        val tailStart = if (lastNL >= 0) lastNL + 1 else 0
        return Located(head, body.substring(0, tailStart), body.substring(tailStart), rest)
    }

    /** 每行都属于认得的写法才返回行（不含换行）；否则 null。 */
    internal fun recognizedLines(inner: String): List<String>? {
        if (inner.isEmpty()) return emptyList()
        val lines = inner.split("\n").toMutableList()
        if (lines.last() == "") lines.removeAt(lines.size - 1)
        var inList = false
        for (l in lines) {
            val t = l.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (l.startsWith(" ") || l.startsWith("\t") || l.startsWith("-")) {
                if (!inList || !isItem(l)) return null
                val v = itemValue(l)
                if (v.startsWith("{") || v.startsWith("&") || v.startsWith("*") || v.startsWith("|") || v.startsWith(">")) return null
                continue
            }
            val colon = l.indexOf(':')
            if (colon <= 0) return null
            val k = l.substring(0, colon)
            if (k.contains("[") || k.contains("{") || k.startsWith("?")) return null
            val v = valueOf(l)
            if (v.startsWith("|") || v.startsWith(">") || v.startsWith("{") || v.startsWith("&") || v.startsWith("*") || v.startsWith("!")) return null
            if (v.startsWith("[") && !v.endsWith("]")) return null
            inList = v.isEmpty()
        }
        return lines
    }

    internal fun isKey(line: String, name: String): Boolean {
        if (!line.startsWith(name)) return false
        val colon = line.indexOf(':')
        return colon >= 0 && line.substring(0, colon).trim() == name
    }

    internal fun valueOf(line: String): String {
        val colon = line.indexOf(':')
        return if (colon < 0) "" else line.substring(colon + 1).trim()
    }

    internal fun isItem(line: String): Boolean {
        val t = line.trimStart(' ', '\t')
        return t == "-" || t.startsWith("- ") || t.startsWith("-\t")
    }

    internal fun itemValue(line: String): String = line.trimStart(' ', '\t').drop(1).trim()

    /** 最后一项的前缀（缩进 + `-` + 空白），新项照抄。 */
    internal fun itemPrefix(line: String): String {
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        val gap = line.drop(indent.length + 1).takeWhile { it == ' ' || it == '\t' }
        return indent + "-" + gap.ifEmpty { " " }
    }

    internal fun normalize(s: String): String =
        s.trim().trim('"', '\'').trimStart('#').trim().replace(" ", "-")

    internal fun key(s: String): String = s.lowercase()

    internal fun dedupe(xs: List<String>): List<String> {
        val seen = HashSet<String>()
        return xs.filter { seen.add(key(it)) }
    }
}

/**
 * 一次请求里所有标签改动的撤销记录（规格第 8 节「撤销」：把这一次请求里的改动一起撤回）。
 * 星图的 `setTags` 用它读写文件；面板「撤销」调 [undo]；新请求开始（[TagChange.request] 变了）时自动清空旧记录。
 * 读写函数由调用方给（可以挂起）：读磁盘原文（换行统一为 `\n`），写时还原换行与 BOM——App 里用
 * `VaultRepository.aiReadNote` / `aiWriteNote`（见 `data/ai/StarAiController`）。
 */
class TagUndoJournal {
    data class Entry(val path: String, val before: String, val after: String)

    private val mutex = Mutex()
    @Volatile var request: Int? = null
        private set
    /** path → (这次请求改之前的原文, 最近一次写入后的文本)；按首次改动的顺序。 */
    @Volatile private var _entries: List<Entry> = emptyList()
    val entries: List<Entry> get() = _entries

    val canUndo: Boolean get() = _entries.isNotEmpty()

    /**
     * 应用一次标签改动：逐篇 [FrontmatterTags.edit]，写回，并记下原文。读不到、识别不了、写失败的进 skipped；
     * 没有需要改的算 changed（结果已经是要的样子）。
     */
    suspend fun apply(change: TagChange, read: suspend (String) -> String?, write: suspend (String, String) -> Unit): TagChangeResult = mutex.withLock {
        val entries = if (request != change.request) mutableListOf() else _entries.toMutableList()
        request = change.request
        val changed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        for (path in change.paths) {
            val text = read(path)
            if (text == null) { skipped += path; continue }
            when (val r = FrontmatterTags.edit(text, change.add, change.remove)) {
                FrontmatterTags.Result.Unrecognized -> skipped += path
                FrontmatterTags.Result.Unchanged -> changed += path
                is FrontmatterTags.Result.Changed -> try {
                    write(path, r.text)
                    val i = entries.indexOfFirst { it.path == path }
                    if (i >= 0) entries[i] = entries[i].copy(after = r.text) else entries += Entry(path, text, r.text)
                    changed += path
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    skipped += path
                }
            }
        }
        _entries = entries
        TagChangeResult(changed, skipped)
    }

    /** 撤销这次请求的全部改动；期间被别处改过的那篇不撤（进 skipped）。撤完清空。 */
    suspend fun undo(read: suspend (String) -> String?, write: suspend (String, String) -> Unit): Pair<List<String>, List<String>> = mutex.withLock {
        val restored = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        for (e in _entries) {
            val current = read(e.path)
            val back = current?.let { FrontmatterTags.undo(e.before, e.after, it) }
            if (back == null) { skipped += e.path; continue }
            try {
                write(e.path, back)
                restored += e.path
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                skipped += e.path
            }
        }
        _entries = emptyList()
        restored to skipped
    }

    fun clear() { _entries = emptyList() }
}
