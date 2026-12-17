package com.fuan.notes.core.editor

/**
 * 撤销 / 重做。连续输入在 [coalesceMillis] 内合并为一步，
 * Toolbar 命令与跨窗口的整体替换各自单独成一步。
 */
class EditHistory(private val limit: Int = 200, private val coalesceMillis: Long = 1_000) {

    private val undoStack = ArrayDeque<EditState>()
    private val redoStack = ArrayDeque<EditState>()
    private var lastTypingAt = Long.MIN_VALUE

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /**
     * 记录一次变更；[before] 是变更前的状态。
     * [composing] 表示这次变化延续了输入法的组合（拼音逐键、选词上屏）：不论间隔多久都并进同一步，
     * 撤销不会停在 `ni'ha` 这种组合中途的文本上。
     */
    fun record(before: EditState, now: Long, typing: Boolean, composing: Boolean = false) {
        val merge = typing && undoStack.isNotEmpty() && (composing || now - lastTypingAt in 0..coalesceMillis)
        if (!merge) {
            undoStack.addLast(before)
            if (undoStack.size > limit) undoStack.removeFirst()
        }
        redoStack.clear()
        lastTypingAt = if (typing) now else Long.MIN_VALUE
    }

    fun undo(current: EditState): EditState? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        lastTypingAt = Long.MIN_VALUE
        return previous
    }

    fun redo(current: EditState): EditState? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        lastTypingAt = Long.MIN_VALUE
        return next
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        lastTypingAt = Long.MIN_VALUE
    }
}
