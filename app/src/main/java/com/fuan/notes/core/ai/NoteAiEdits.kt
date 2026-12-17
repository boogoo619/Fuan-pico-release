package com.fuan.notes.core.ai

import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths

internal data class NoteRange(val start: Int, val end: Int) {
    fun read(text: String) = text.substring(start, end)
}

internal data class NoteFocus(
    val path: String,
    val text: String,
    val selection: NoteRange?,
    val caret: Int?,
    val visible: Int,
) {
    val body = MarkdownScanner.parseFrontmatter(text)?.end ?: 0
    val whole = NoteRange(body, text.length)
    val paragraph: NoteRange? = caret?.takeIf { it >= body }?.let { at ->
        val separators = Regex("\\n[ \\t]*\\n").findAll(text, body).toList()
        if (separators.any { at in it.range }) null else NoteRange(
            separators.lastOrNull { it.range.last < at }?.range?.last?.plus(1) ?: body,
            separators.firstOrNull { it.range.first >= at }?.range?.first ?: text.length,
        ).takeIf { it.read(text).isNotBlank() }
    }
    private val headings = MarkdownScanner.scan(text).headings
    val sectionHeading = headings.lastOrNull { it.offset <= visible }
    val section = sectionHeading?.let { heading ->
        NoteRange(heading.offset, headings.firstOrNull { it.offset > heading.offset && it.level <= heading.level }?.offset ?: text.length)
    } ?: NoteRange(body, headings.firstOrNull()?.offset ?: text.length)
    val localized = selection ?: if (caret != null) paragraph else section
}

internal data class NoteChange(val start: Int, val original: String, val replacement: String) {
    val end get() = start + original.length
}

internal data class NotePatch(val source: String, val changes: List<NoteChange>) {
    val result: String = buildString {
        var at = 0
        for (change in changes) {
            append(source, at, change.start)
            append(change.replacement)
            at = change.end
        }
        append(source, at, source.length)
    }

    fun inverse(): NotePatch {
        val inverse = mutableListOf<NoteChange>()
        var shift = 0
        for (change in changes) {
            val at = change.start + shift
            val previous = inverse.lastOrNull()
            if (previous != null && previous.end == at) {
                inverse[inverse.lastIndex] = previous.copy(
                    original = previous.original + change.replacement,
                    replacement = previous.replacement + change.original,
                )
            } else {
                inverse += NoteChange(at, change.replacement, change.original)
            }
            shift += change.replacement.length - change.original.length
        }
        return NotePatch(result, inverse)
    }

    fun mapOffset(offset: Int): Int {
        var shift = 0
        for (change in changes) {
            if (offset <= change.start) break
            if (offset < change.end) return change.start + shift + change.replacement.length
            shift += change.replacement.length - change.original.length
        }
        return offset + shift
    }

    /** 一次文档变更。多个无法区分的同时改动按一个区间处理，遇到交叠时交还给用户。 */
    fun rebase(text: String): NotePatch? {
        if (source == text) return this
        val limit = minOf(source.length, text.length)
        var prefix = 0
        while (prefix < limit && source[prefix] == text[prefix]) prefix++
        var suffix = 0
        // 独立匹配两端。重复字符使差异位置不唯一时，仅相信两端都能证明未动的范围。
        while (suffix < limit && source[source.lastIndex - suffix] == text[text.lastIndex - suffix]) suffix++
        val overlap = (prefix + suffix - limit).coerceAtLeast(0)
        val first = prefix - overlap
        val last = source.length - suffix + overlap
        val shift = text.length - source.length
        val mapped = changes.map { change ->
            val before = change.end <= first && (change.original.isNotEmpty() || change.end < first)
            val after = change.start >= last && (change.original.isNotEmpty() || change.start > last)
            when {
                before -> change
                after -> change.copy(start = change.start + shift)
                else -> return null
            }
        }
        return checked(text, mapped)
    }

    companion object {
        fun checked(text: String, proposed: List<NoteChange>, floor: Int = 0): NotePatch? {
            if (proposed.size !in 1..24) return null
            val changes = proposed.sortedBy { it.start }
            var previous: NoteChange? = null
            for (change in changes) {
                if (change.start !in floor..text.length || change.original.length > text.length - change.start ||
                    change.original == change.replacement || !text.regionMatches(change.start, change.original, 0, change.original.length)
                ) return null
                if (previous != null && (change.start < previous.end || change.start == previous.start)) return null
                if (listOf(change.start, change.end).any { it in 1 until text.length && text[it].isLowSurrogate() }) return null
                previous = change
            }
            return NotePatch(text, changes)
        }
    }
}

internal fun uniqueNoteQuote(text: String, quote: String): Int? {
    if (quote.isBlank()) return null
    val at = text.indexOf(quote)
    return at.takeIf { it >= 0 && text.indexOf(quote, it + 1) < 0 }
}

internal class NoteAiJournal {
    data class Draft(val id: Long, val summary: String, val scope: String, val patch: NotePatch?, val conflictAt: Int?)
    private data class Applied(val id: Long, val inverse: NotePatch?, val conflictAt: Int?)
    private var nextId = 0L
    private var applied: Applied? = null
    var draft: Draft? = null
        private set
    val hasApplied get() = applied != null

    fun stage(edit: NoteAiResult.Edit, text: String, revisionOf: Long?) {
        val patch = edit.patch
        draft = if (patch == null) null else {
            val rebased = patch.rebase(text)
            Draft(revisionOf ?: ++nextId, edit.summary, edit.scope, rebased,
                if (rebased == null) patch.changes.first().start else null)
        }
    }

    fun discard() { draft = null }

    fun apply(id: Long, text: String, write: (NotePatch) -> Unit): Write {
        if (applied?.id == id) return Write.Done
        val pending = draft?.takeIf { it.id == id } ?: return Write.Missing
        val patch = pending.patch?.rebase(text) ?: return Write.Conflict(pending.conflictAt ?: pending.patch?.changes?.first()?.start ?: 0)
        draft = null
        val inverse = patch.inverse()
        write(patch)
        applied = Applied(id, inverse, null)
        return Write.Done
    }

    fun undo(text: String, write: (NotePatch) -> Unit): Write {
        val previous = applied ?: return Write.Missing
        val patch = previous.inverse?.rebase(text) ?: return Write.Conflict(previous.conflictAt ?: previous.inverse?.changes?.first()?.start ?: 0)
        applied = null
        write(patch)
        return Write.Done
    }

    fun documentChanged(text: String) {
        draft = draft?.let { pending ->
            val patch = pending.patch ?: return@let pending
            val rebased = patch.rebase(text)
            pending.copy(patch = rebased, conflictAt = if (rebased == null) patch.changes.first().start else null)
        }
        applied = applied?.let { previous ->
            val inverse = previous.inverse ?: return@let previous
            val rebased = inverse.rebase(text)
            previous.copy(inverse = rebased, conflictAt = if (rebased == null) inverse.changes.first().start else null)
        }
    }

    sealed interface Write {
        data object Done : Write
        data object Missing : Write
        data class Conflict(val at: Int) : Write
    }
}

internal class NoteAiRequests {
    private var serial = 0L
    private var latest: Long? = null
    fun begin(): Long = (++serial).also { latest = it }
    fun stop() { latest = null }
    fun accepts(id: Long): Boolean = latest == id
}

internal sealed interface TagPatchResult {
    data class Changed(val patch: NotePatch) : TagPatchResult
    data object Unchanged : TagPatchResult
    data object Unrecognized : TagPatchResult
}

internal fun tagPatch(text: String, add: List<String>, remove: List<String> = emptyList()): TagPatchResult {
    return when (val result = FrontmatterTags.edit(text, add, remove)) {
        FrontmatterTags.Result.Unrecognized -> TagPatchResult.Unrecognized
        FrontmatterTags.Result.Unchanged -> TagPatchResult.Unchanged
        is FrontmatterTags.Result.Changed -> {
            val fmEnd = MarkdownScanner.parseFrontmatter(text)?.end ?: 0
            val bodyLen = text.length - fmEnd
            val newPrefixLen = result.text.length - bodyLen
            if (newPrefixLen < 0 || !result.text.endsWith(text.substring(fmEnd))) return TagPatchResult.Unrecognized
            val change = NoteChange(0, text.substring(0, fmEnd), result.text.substring(0, newPrefixLen))
            val patch = NotePatch.checked(text, listOf(change), floor = 0) ?: return TagPatchResult.Unchanged
            TagPatchResult.Changed(patch)
        }
    }
}

private val NOTE_FOLDER_BAD = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '#', '^', '[', ']')

internal data class RenameUndoRecord(
    val oldPath: String,
    val newPath: String,
    val request: Int = 0,
)

/**
 * 清洗 AI 给出的笔记或画布名称（去掉对应扩展名、替换非法字符并按平台规则校验）。
 * 名称为空或校验不通过时返回 null。
 */
internal fun sanitizeRenameTitle(raw: String, suffix: String): String? {
    var s = raw.trim()
    if (suffix.isNotEmpty() && s.endsWith(suffix, ignoreCase = true)) {
        s = s.dropLast(suffix.length).trim()
    }
    s = s.map { ch ->
        if (ch == '\r' || ch == '\n' || ch == '\t' || ch in NOTE_FOLDER_BAD) ' ' else ch
    }.joinToString("")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimStart('.')
        .trim()
        .takeCodePoints(80)
        .trim()
    if (VaultPaths.validateName(s) != null) return null
    return s
}

internal fun remapVaultPath(path: String, oldPath: String, newPath: String): String = when {
    path == oldPath -> newPath
    path.startsWith("$oldPath/") -> newPath + path.substring(oldPath.length)
    else -> path
}

internal fun uniqueNotePath(folder: String, baseTitle: String, index: VaultIndex): String {
    var path = VaultPaths.join(folder, "$baseTitle.md")
    var n = 2
    while (index.files.keys.any { it.equals(path, ignoreCase = true) }) {
        path = VaultPaths.join(folder, "$baseTitle $n.md")
        n++
    }
    return path
}

internal fun NoteDraft.Companion.fromNote(
    title: String,
    body: String,
    folder: String?,
    sources: List<String>,
    currentPath: String,
    index: VaultIndex,
): NoteDraft {
    val dir = resolveNewNoteFolder(folder, currentPath, index)
    val base = sanitizedTitle(title)
    val path = uniqueNotePath(dir, base, index)
    val validSources = sources.mapNotNull { raw ->
        val trimmed = raw.trim()
        when {
            trimmed.isEmpty() -> null
            trimmed == currentPath -> currentPath
            else -> NotePathResolver.resolve(trimmed, index)
        }
    }.distinct()
    var text = body.trim()
    if (!text.startsWith("# ")) {
        text = if (text.isEmpty()) "# $base\n" else "# $base\n\n$text"
    }
    if (validSources.isNotEmpty()) {
        val links = validSources.joinToString("、") { "[[${VaultPaths.title(it)}]]" }
        text = text.trimEnd() + "\n\n来源：$links\n"
    } else if (!text.endsWith("\n")) {
        text += "\n"
    }
    return NoteDraft(validSources, VaultPaths.title(path), path, text)
}

private fun resolveNewNoteFolder(folder: String?, currentPath: String, index: VaultIndex): String {
    val raw = folder?.trim()
    if (raw.isNullOrEmpty()) return VaultPaths.parent(currentPath)
    if (raw == "/" || raw == "根目录") return ""
    val segments = raw.replace('\\', '/').split('/').mapNotNull { seg ->
        val cleaned = seg.trim().map { if (it in NOTE_FOLDER_BAD) ' ' else it }.joinToString("").trim()
        if (cleaned.isEmpty() || cleaned.startsWith('.')) null else cleaned.takeCodePoints(80)
    }
    val normalized = segments.joinToString("/")
    if (normalized.isEmpty()) return VaultPaths.parent(currentPath)
    index.folders.firstOrNull { it.equals(normalized, ignoreCase = true) }?.let { return it }
    if ('/' !in normalized) {
        val leafMatches = index.folders.filter { it.isNotEmpty() && it.substringAfterLast('/').equals(normalized, ignoreCase = true) }
        if (leafMatches.size == 1) return leafMatches[0]
    }
    return normalized
}
