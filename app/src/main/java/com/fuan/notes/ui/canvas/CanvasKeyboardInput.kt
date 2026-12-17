package com.fuan.notes.ui.canvas

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

/** Per canvas. Some spatial pointer presses arrive without the keyboard modifier flags. */
internal class CanvasKeyboardInput {
    private var canvasFocused = false
    private val pressedModifiers = mutableSetOf<Key>()

    var extendsPointerSelection = false
        private set

    fun setCanvasFocused(focused: Boolean) {
        if (canvasFocused == focused) return
        canvasFocused = focused
        clearPressedKeys()
    }

    fun clearPressedKeys() {
        pressedModifiers.clear()
        extendsPointerSelection = false
    }

    fun extendsSemanticSelection(windowFocused: Boolean): Boolean =
        windowFocused && canvasFocused && pressedModifiers.isNotEmpty()

    fun pointerDown(hasModifiers: Boolean, windowFocused: Boolean) {
        extendsPointerSelection = hasModifiers || extendsSemanticSelection(windowFocused)
    }

    fun handleKey(
        state: CanvasState,
        key: Key,
        type: KeyEventType,
        windowFocused: Boolean,
        repeatCount: Int = 0,
        ctrlOrMeta: Boolean = false,
        shift: Boolean = false,
        paste: () -> Unit = {},
    ): Boolean {
        if (!windowFocused || !canvasFocused) return false
        if (key == Key.ShiftLeft || key == Key.ShiftRight || key == Key.CtrlLeft || key == Key.CtrlRight) {
            when (type) {
                KeyEventType.KeyDown -> pressedModifiers.add(key)
                KeyEventType.KeyUp -> pressedModifiers.remove(key)
            }
            return false
        }
        if (state.blocksCanvasKeyboard || type != KeyEventType.KeyDown) return false
        if (key == Key.Escape && state.isDrawing) {
            state.exitDrawMode()
            return true
        }
        if (key == Key.Delete || key == Key.Backspace) {
            if (repeatCount == 0) state.deleteCurrentSelection()
            return true
        }
        if (!ctrlOrMeta) return false
        return when (key) {
            Key.Z -> { if (shift) state.redo() else state.undo(); true }
            Key.Y -> { state.redo(); true }
            Key.V -> { paste(); true }
            else -> false
        }
    }
}
