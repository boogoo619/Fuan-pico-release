package com.fuan.notes.ui.tabletop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import com.fuan.notes.core.canvas.CanvasDrawTool

/**
 * 3D 桌面沙盘物理键盘快捷键分发器（纯逻辑，便于 JVM 单测）。
 * - 跟踪 `Shift` / `Ctrl` / `Meta` 修饰键，配合 `TabletopGestureHandler.modifierMultiSelect` 实现加选/减选；
 * - 文本行内编辑或弹窗打开期间屏蔽单字母/数字/方向裸键，仅处理 `Esc`（交由外层逐层退回）。
 */
internal class TabletopKeyboardInput {
    private val pressedModifiers = mutableSetOf<Key>()

    val isModifierHeld: Boolean
        get() = pressedModifiers.isNotEmpty()

    fun clearModifiers() {
        pressedModifiers.clear()
    }

    fun handleKey(
        state: TabletopState,
        key: Key,
        type: KeyEventType,
        repeatCount: Int = 0,
        ctrlOrMeta: Boolean = false,
        shift: Boolean = false,
        alt: Boolean = false,
        hasBlockingDialog: Boolean = false,
        onSelectDrawTool: (CanvasDrawTool) -> Unit = {},
        onDismissLayer: () -> Boolean = { false },
    ): Boolean {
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

        if (type != KeyEventType.KeyDown) return false

        // 编辑态或弹窗期保护：仅 Esc 交由逐层关闭（编辑中 IME 组词优先），不吞普通输入字符
        if (state.editingNodeId != null || hasBlockingDialog) {
            if (key == Key.Escape) {
                return onDismissLayer()
            }
            return false
        }

        if (key == Key.Escape) {
            return onDismissLayer()
        }

        if (ctrlOrMeta && !alt) {
            return when (key) {
                Key.Z -> {
                    if (shift) state.redo() else state.undo()
                    true
                }
                Key.Y -> {
                    state.redo()
                    true
                }
                Key.D -> {
                    if (repeatCount == 0) state.duplicateSelected()
                    true
                }
                Key.G -> {
                    if (repeatCount == 0) {
                        if (shift) state.ungroupSelected() else state.groupSelected()
                    }
                    true
                }
                Key.One, Key.NumPad1 -> {
                    state.fitAll()
                    true
                }
                Key.Equals, Key.Plus, Key.NumPadAdd -> {
                    state.zoomBy(1.18f)
                    true
                }
                Key.Minus, Key.NumPadSubtract -> {
                    state.zoomBy(0.85f)
                    true
                }
                else -> false
            }
        }

        if (alt || ctrlOrMeta) return false

        if (key == Key.Delete || key == Key.Backspace) {
            if (repeatCount == 0) state.deleteSelected()
            return true
        }

        if (state.toolMode.isDrawing) {
            when (key) {
                Key.One, Key.NumPad1 -> { onSelectDrawTool(CanvasDrawTool.FREEHAND); return true }
                Key.Two, Key.NumPad2 -> { onSelectDrawTool(CanvasDrawTool.CIRCLE); return true }
                Key.Three, Key.NumPad3 -> { onSelectDrawTool(CanvasDrawTool.ARROW); return true }
                Key.Four, Key.NumPad4 -> { onSelectDrawTool(CanvasDrawTool.ERASE); return true }
                Key.Five, Key.NumPad5, Key.H -> { state.drawPanMode = !state.drawPanMode; return true }
            }
        }

        val hasSelection = state.selectedNodeIds.isNotEmpty()
        val nudgeCanvas = if (shift) 40.0 else 12.0
        val panStepM = if (shift) 0.10f else 0.04f
        return when (key) {
            Key.T -> {
                if (repeatCount == 0) state.toggleTilt()
                true
            }
            Key.F -> {
                if (repeatCount == 0) state.fitAll()
                true
            }
            Key.Equals, Key.Plus, Key.NumPadAdd -> {
                state.zoomBy(1.15f)
                true
            }
            Key.Minus, Key.NumPadSubtract -> {
                state.zoomBy(0.87f)
                true
            }
            Key.P -> {
                if (repeatCount == 0) state.toggleSelectedPose()
                true
            }
            Key.LeftBracket -> {
                state.stepYaw(-15f)
                true
            }
            Key.RightBracket -> {
                state.stepYaw(15f)
                true
            }
            Key.DirectionUp -> {
                if (hasSelection && shift) state.stepElevation(0.02f)
                else if (hasSelection) state.moveSelectedBy(0.0, -nudgeCanvas)
                else state.panBy(0f, panStepM)
                true
            }
            Key.DirectionDown -> {
                if (hasSelection && shift) state.stepElevation(-0.02f)
                else if (hasSelection) state.moveSelectedBy(0.0, nudgeCanvas)
                else state.panBy(0f, -panStepM)
                true
            }
            Key.DirectionLeft -> {
                if (hasSelection) state.moveSelectedBy(-nudgeCanvas, 0.0)
                else state.panBy(panStepM, 0f)
                true
            }
            Key.DirectionRight -> {
                if (hasSelection) state.moveSelectedBy(nudgeCanvas, 0.0)
                else state.panBy(-panStepM, 0f)
                true
            }
            else -> false
        }
    }
}
