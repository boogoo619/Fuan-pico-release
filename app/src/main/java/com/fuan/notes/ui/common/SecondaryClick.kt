package com.fuan.notes.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/** 鼠标右键和触控板辅助点击共用系统的 secondary 按键。 */
@Composable
internal fun Modifier.onSecondaryClick(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    if (!enabled) return this
    val latestClick = rememberUpdatedState(onClick)
    return pointerInput(Unit) {
        awaitEachGesture {
            // 在常规点击与拖动识别之前接管右键按下，例如标签内部的关闭按钮。
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!event.buttons.isSecondaryPressed) return@awaitEachGesture
            val down = event.changes.firstOrNull { it.changedToDown() } ?: return@awaitEachGesture
            down.consume()
            latestClick.value()
        }
    }
}
