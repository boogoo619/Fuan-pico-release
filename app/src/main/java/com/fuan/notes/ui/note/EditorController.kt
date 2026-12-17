package com.fuan.notes.ui.note

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.fuan.notes.core.editor.EditState
import com.fuan.notes.core.editor.LinePrefix
import com.fuan.notes.core.editor.MarkdownEdits
import com.fuan.notes.core.editor.TextRebase
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.data.ApplyChangesResult
import com.fuan.notes.data.NoteDocument
import com.fuan.notes.data.TextDelta
import java.util.UUID

/** 由 [NoteWebViewHost] 实现，向当前挂载的 WebView(CodeMirror 6) 下发编辑与视图指令。 */
internal interface WebEditorHost {
    fun undo()
    fun redo()
    fun insert(text: String)
    fun toggleTaskPrefix()
    fun scrollToOffset(offset: Int)
    fun scrollToAiTarget(offset: Int)
    fun highlightCitation(offset: Int, durationMs: Long = 2400L)
    fun setSelection(anchor: Int, head: Int)
    fun setPinnedSelection(start: Int?, end: Int?)
    fun setAiReview(review: WebAiReview?)
    fun requestFocusAndKeyboard()
    fun blurAndHideKeyboard()
    fun captureViewState()
}

/**
 * 一个窗口里的编辑器状态：文本来自共享的 [NoteDocument]，光标、选区、滚动位置属于本窗口。
 * 挂载 [NoteWebViewHost] 后由 WebView + CodeMirror 6 承载输入与排版；未挂载时（如单测）保持纯 Kotlin 回退路径。
 */
class EditorController(val doc: NoteDocument) {

    val clientId: String = UUID.randomUUID().toString()

    // 初始光标放在正文开头（frontmatter 之后），避免未点击正文就用 Toolbar 插入内容时破坏 frontmatter
    var value by mutableStateOf(
        TextFieldValue(doc.text, TextRange(MarkdownScanner.parseFrontmatter(doc.text)?.end ?: 0)),
    )

    internal var webHost: WebEditorHost? = null

    var canUndo by mutableStateOf(doc.history.canUndo)
        private set
    var canRedo by mutableStateOf(doc.history.canRedo)
        private set

    var toolbarPanelOpen by mutableStateOf(false)
    var onDismissToolbarPanel: (() -> Unit)? = null
    var savedScrollTop: Double = 0.0
    internal var webVisibleSourceOffset: Int = 0
    internal var pendingEditAtOffset: Int? = null

    internal var ai: NoteAiController? by mutableStateOf(null)
    internal var activeChangeBounds by mutableStateOf<ChangeViewportBounds?>(null)

    internal fun visibleSourceOffset(): Int = webVisibleSourceOffset

    /** 待跳转的源码位置（大纲点击 / AI 出处定位）。 */
    var jumpTo: Int? by mutableStateOf(null)

    /** 在光标处插入文字（插入面板），单独记为一步撤销。 */
    fun insert(text: String) {
        val host = webHost
        if (host != null) {
            host.insert(text)
            return
        }
        apply { st ->
            val newText = st.text.substring(0, st.start) + text + st.text.substring(st.end)
            val at = st.start + text.length
            EditState(newText, at, at)
        }
    }

    fun toggleTaskPrefix() {
        val host = webHost
        if (host != null) {
            host.toggleTaskPrefix()
            return
        }
        apply { MarkdownEdits.toggleLinePrefix(it, LinePrefix.TASK) }
    }

    fun requestEditorFocus() {
        webHost?.requestFocusAndKeyboard()
    }

    /** 打开 `[[笔记#标题]]` 后待滚动到的标题。 */
    var pendingHeading: String? by mutableStateOf(null)

    val state: EditState
        get() {
            val sel = value.selection
            return EditState(value.text, minOf(sel.start, sel.end), maxOf(sel.start, sel.end))
        }

    /** Toolbar / AI 命令：单独记为一步撤销。 */
    fun apply(command: (EditState) -> EditState) {
        val before = state
        val after = command(before)
        doc.edit(before, after, System.currentTimeMillis(), typing = false)
        value = TextFieldValue(after.text, TextRange(after.start, after.end))
        syncHistoryFlags()
    }

    fun undo() {
        val host = webHost
        if (host != null) {
            host.undo()
            return
        }
        val restored = doc.history.undo(state) ?: return
        doc.replaceText(restored.text)
        value = TextFieldValue(restored.text, TextRange(restored.start, restored.end))
        syncHistoryFlags()
    }

    fun redo() {
        val host = webHost
        if (host != null) {
            host.redo()
            return
        }
        val restored = doc.history.redo(state) ?: return
        doc.replaceText(restored.text)
        value = TextFieldValue(restored.text, TextRange(restored.start, restored.end))
        syncHistoryFlags()
    }

    internal fun onWebChange(
        baseRevision: Long,
        changes: List<TextDelta>,
        selection: WebSelection?,
    ): ApplyChangesResult {
        val result = doc.applyIncremental(clientId, baseRevision, changes)
        if (result is ApplyChangesResult.Applied) {
            val nextText = doc.text
            val anchor = (selection?.anchor ?: value.selection.start).coerceIn(0, nextText.length)
            val head = (selection?.head ?: value.selection.end).coerceIn(0, nextText.length)
            value = TextFieldValue(nextText, TextRange(anchor, head))
        }
        return result
    }

    internal fun onWebHistory(canUndo: Boolean, canRedo: Boolean) {
        this.canUndo = canUndo
        this.canRedo = canRedo
    }

    internal fun onWebViewport(
        selectionStart: Int,
        selectionEnd: Int,
        visibleOffset: Int,
        scrollTop: Double?,
    ) {
        val text = doc.text
        webVisibleSourceOffset = visibleOffset.coerceIn(0, text.length)
        if (scrollTop != null) savedScrollTop = scrollTop
        val start = selectionStart.coerceIn(0, text.length)
        val end = selectionEnd.coerceIn(0, text.length)
        if (value.text != text || value.selection.start != start || value.selection.end != end) {
            value = TextFieldValue(text, TextRange(start, end))
        }
    }

    internal fun applyViewStateSnapshot(anchor: Int, head: Int, scrollTop: Double) {
        val text = doc.text
        if (scrollTop.isFinite() && scrollTop >= 0.0) {
            savedScrollTop = scrollTop
        }
        val safeAnchor = anchor.coerceIn(0, text.length)
        val safeHead = head.coerceIn(0, text.length)
        if (value.text != text || value.selection.start != safeAnchor || value.selection.end != safeHead) {
            value = TextFieldValue(text, TextRange(safeAnchor, safeHead))
        }
    }

    /** 另一个窗口改了同一篇笔记：换成新文本，把本窗口的光标平移到对应位置。 */
    fun syncFromDocument() {
        val newText = doc.text
        val old = value
        if (newText == old.text) return
        val start = TextRebase.rebase(old.text, newText, old.selection.start)
        val end = TextRebase.rebase(old.text, newText, old.selection.end)
        value = TextFieldValue(newText, TextRange(start, end))
    }

    private fun syncHistoryFlags() {
        canUndo = doc.history.canUndo
        canRedo = doc.history.canRedo
    }
}
