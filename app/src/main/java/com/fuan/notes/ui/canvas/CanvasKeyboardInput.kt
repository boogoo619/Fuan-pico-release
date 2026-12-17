package com.fuan.notes.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import com.fuan.notes.core.canvas.CanvasDrawTool

/** Per canvas. Some spatial pointer presses arrive without the keyboard modifier flags. */
internal class CanvasKeyboardInput {
    private var canvasFocused = false
    private val pressedModifiers = mutableSetOf<Key>()

    var extendsPointerSelection = false
        private set

    var isSpacePanning by mutableStateOf(false)
        private set

    fun setCanvasFocused(focused: Boolean) {
        if (canvasFocused == focused) return
        canvasFocused = focused
        clearPressedKeys()
    }

    fun clearPressedKeys() {
        pressedModifiers.clear()
        extendsPointerSelection = false
        isSpacePanning = false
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
        if (
            key == Key.ShiftLeft || key == Key.ShiftRight ||
            key == Key.CtrlLeft || key == Key.CtrlRight ||
            key == Key.MetaLeft || key == Key.MetaRight
        ) {
            when (type) {
                KeyEventType.KeyDown -> pressedModifiers.add(key)
                KeyEventType.KeyUp -> pressedModifiers.remove(key)
            }
            return false
        }
        if (key == Key.Spacebar && !ctrlOrMeta) {
            if (state.blocksCanvasKeyboard) {
                if (type == KeyEventType.KeyUp) isSpacePanning = false
                return false
            }
            when (type) {
                KeyEventType.KeyDown -> {
                    isSpacePanning = true
                    return true
                }
                KeyEventType.KeyUp -> {
                    isSpacePanning = false
                    return true
                }
                else -> return false
            }
        }
        if (state.blocksCanvasKeyboard || type != KeyEventType.KeyDown) return false
        if (key == Key.Escape) {
            return when {
                state.isDrawing -> {
                    state.exitDrawMode()
                    true
                }
                state.connectingFrom != null -> {
                    state.tapBackground(null)
                    true
                }
                state.isSelecting -> {
                    state.toggleSelecting()
                    true
                }
                state.selection != CanvasSelection.None -> {
                    state.selection = CanvasSelection.None
                    true
                }
                else -> false
            }
        }
        if (key == Key.Delete || key == Key.Backspace) {
            if (repeatCount == 0) state.deleteCurrentSelection()
            return true
        }
        if (!ctrlOrMeta) {
            when (key) {
                Key.Enter, Key.NumPadEnter, Key.F2 -> {
                    if (repeatCount == 0) state.editCurrentSelection()
                    return true
                }
                Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> {
                    val hasSelection = state.selection is CanvasSelection.Node || state.selection is CanvasSelection.Nodes
                    if (hasSelection) {
                        val step = if (shift) 48.0 else 12.0
                        when (key) {
                            Key.DirectionLeft -> state.nudgeSelectedNodes(-step, 0.0)
                            Key.DirectionRight -> state.nudgeSelectedNodes(step, 0.0)
                            Key.DirectionUp -> state.nudgeSelectedNodes(0.0, -step)
                            Key.DirectionDown -> state.nudgeSelectedNodes(0.0, step)
                        }
                    } else {
                        val pan = if (shift) 180.0 else 60.0
                        when (key) {
                            Key.DirectionLeft -> state.panBy(pan, 0.0)
                            Key.DirectionRight -> state.panBy(-pan, 0.0)
                            Key.DirectionUp -> state.panBy(0.0, pan)
                            Key.DirectionDown -> state.panBy(0.0, -pan)
                        }
                    }
                    return true
                }
                else -> Unit
            }
            if (state.isDrawing) {
                when (key) {
                    Key.One, Key.NumPad1 -> { state.enterDrawMode(CanvasDrawTool.FREEHAND); return true }
                    Key.Two, Key.NumPad2 -> { state.enterDrawMode(CanvasDrawTool.CIRCLE); return true }
                    Key.Three, Key.NumPad3 -> { state.enterDrawMode(CanvasDrawTool.ARROW); return true }
                    Key.Four, Key.NumPad4 -> { state.enterDrawMode(CanvasDrawTool.ERASE); return true }
                    Key.Five, Key.NumPad5, Key.H -> { state.drawPanMode = !state.drawPanMode; return true }
                    else -> Unit
                }
            }
            return false
        }
        return when (key) {
            Key.Z -> { if (shift) state.redo() else state.undo(); true }
            Key.Y -> { state.redo(); true }
            Key.V -> { paste(); true }
            Key.D -> { if (repeatCount == 0) state.duplicateCurrentSelection(); true }
            Key.A -> { if (repeatCount == 0) state.selectAllNodes(); true }
            Key.G -> {
                if (repeatCount == 0) {
                    if (shift) state.ungroupSelectedGroup() else state.groupSelection()
                }
                true
            }
            Key.Equals, Key.Plus, Key.NumPadAdd -> { state.zoomBy(1.25); true }
            Key.Minus, Key.NumPadSubtract -> { state.zoomBy(1.0 / 1.25); true }
            Key.Zero, Key.NumPad0 -> { state.resetZoom(); true }
            Key.One, Key.NumPad1 -> { state.fitAll(); true }
            else -> false
        }
    }
}
