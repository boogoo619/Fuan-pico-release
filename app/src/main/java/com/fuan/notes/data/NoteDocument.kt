package com.fuan.notes.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.editor.EditHistory
import com.fuan.notes.core.editor.EditState
import com.fuan.notes.core.vault.LoadedText

/** 单段文本增量（UTF-16 字符偏移，与 CodeMirror 6 `ChangeSet.iterChanges` 一致）。 */
data class TextDelta(val from: Int, val to: Int, val insert: String)

/** [NoteDocument] 变更广播：若由某个 WebView 增量发起，带 [originClientId] 与 [changes]；整文替换时 [fullText] 非空。 */
data class NoteDocumentChange(
    val revision: Long,
    val originClientId: String?,
    val changes: List<TextDelta>?,
    val fullText: String?,
)

sealed interface ApplyChangesResult {
    data class Applied(val revision: Long) : ApplyChangesResult
    data class RevisionMismatch(val currentRevision: Long, val currentText: String) : ApplyChangesResult
}

/**
 * 一篇打开中的笔记。同一篇笔记无论开了几个窗口，都共享同一个 NoteDocument：
 * 任一窗口写入 [text]，其他窗口通过 Compose 状态或 [changeListeners] 立刻同步；各窗口自己保留光标与滚动位置。
 */
class NoteDocument internal constructor(path: String, loaded: LoadedText) {

    var path by mutableStateOf(path)
        internal set

    var text by mutableStateOf(loaded.text)
        private set

    var revision by mutableLongStateOf(0L)
        private set

    /** 磁盘上最后一次保存的内容；与 [text] 不同即为「有未保存的修改」。 */
    var savedText by mutableStateOf(loaded.text)
        internal set

    /** 换行与 BOM 的原始格式，保存时还原。 */
    internal var format: LoadedText = loaded

    internal var deleted = false
    internal var refCount = 0

    val history = EditHistory()
    internal val textObservers = mutableListOf<(String) -> Unit>()
    internal val changeListeners = mutableListOf<(NoteDocumentChange) -> Unit>()

    val isDirty: Boolean get() = text != savedText

    /** 由编辑器调用；记录撤销点并通知仓库安排自动保存。 */
    internal var onChanged: (NoteDocument) -> Unit = {}

    fun edit(before: EditState, after: EditState, now: Long, typing: Boolean, composing: Boolean = false) {
        if (after.text == text) return
        history.record(before.copy(text = text), now, typing, composing)
        replaceText(after.text)
    }

    /**
     * 应用来自单个 WebView 客户端的原子增量并递增 [revision]，同时向其他打开同一篇笔记的窗口广播增量。
     * 若 [baseRevision] 与当前 [revision] 不一致或区间非法，返回 [ApplyChangesResult.RevisionMismatch] 供前端自愈。
     */
    fun applyIncremental(
        originClientId: String,
        baseRevision: Long,
        changes: List<TextDelta>,
    ): ApplyChangesResult {
        if (baseRevision != revision) {
            return ApplyChangesResult.RevisionMismatch(revision, text)
        }
        if (changes.isEmpty()) {
            return ApplyChangesResult.Applied(revision)
        }
        val current = text
        var prevTo = 0
        for (c in changes) {
            if (c.from < prevTo || c.from < 0 || c.to > current.length || c.from > c.to) {
                return ApplyChangesResult.RevisionMismatch(revision, current)
            }
            prevTo = c.to
        }
        val sb = StringBuilder(current)
        for (i in changes.lastIndex downTo 0) {
            val c = changes[i]
            sb.replace(c.from, c.to, c.insert)
        }
        val nextText = sb.toString()
        revision += 1
        text = nextText
        textObservers.toList().forEach { it(nextText) }
        val event = NoteDocumentChange(
            revision = revision,
            originClientId = originClientId,
            changes = changes,
            fullText = null,
        )
        changeListeners.toList().forEach { it(event) }
        onChanged(this)
        return ApplyChangesResult.Applied(revision)
    }

    /** 撤销 / 重做 / AI 应用 / 外部整体替换：不记录新的撤销点。 */
    fun replaceText(newText: String) {
        if (newText == text) return
        revision += 1
        text = newText
        textObservers.toList().forEach { it(newText) }
        val event = NoteDocumentChange(
            revision = revision,
            originClientId = null,
            changes = null,
            fullText = newText,
        )
        changeListeners.toList().forEach { it(event) }
        onChanged(this)
    }
}
