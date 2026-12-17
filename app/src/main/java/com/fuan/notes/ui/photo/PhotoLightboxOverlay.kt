package com.fuan.notes.ui.photo

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.note.NotePalette
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.shell.ShellMetrics

/**
 * 窗内全画幅沉浸灯箱：
 * - 留在 2D 平面并使用 `zIndex(30f) + clip(WindowRadius)`（严禁在大遮罩上使用 `zOffset`）；
 * - 默认延续当前窗口三态外观（毛玻璃透出系统原生玻璃，雾白/曜石黑沿用窗口底色），
 *   仅在用户打开「暗室」开关时平滑压暗至 [PhotoDarkroomBackdrop]；
 * - 拦截点击与滚轮事件防止穿透下层已隐藏的 WebView / 画布，全部操作收口至底部 `FloatingToolbarAugment`。
 */
@Composable
fun PhotoLightboxOverlay(
    repo: VaultRepository,
    dialog: PageDialog.ViewImage,
    palette: WindowChromePalette,
    windowTheme: NoteTheme,
    windowWidth: Dp,
    aiOpen: Boolean,
    aiInputFocused: Boolean = false,
    darkroomEnabled: Boolean,
    onToggleDarkroom: () -> Unit,
    useThemedBackdrop: Boolean,
    onDismiss: () -> Unit,
    onOpenStandalone: (currentPath: String, playlist: List<String>) -> Unit,
    onAskAi: ((currentPath: String) -> Unit)? = null,
    onCurrentPathChanged: ((String) -> Unit)? = null,
    aiFallbackOverlay: (@Composable () -> Unit)? = null,
) {
    val windowShape = RoundedCornerShape(ShellMetrics.WindowRadius)
    val targetBackdrop = when {
        darkroomEnabled -> PhotoDarkroomBackdrop
        useThemedBackdrop -> NotePalette.of(windowTheme).background ?: Color.Transparent
        else -> Color.Transparent
    }
    val animatedBackdrop by animateColorAsState(
        targetValue = targetBackdrop,
        animationSpec = FuanMotion.standardFadeSpec(),
        label = "photoLightboxBackdrop",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(30f)
            .clip(windowShape)
            .background(animatedBackdrop, windowShape)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        if (event.type == PointerEventType.Scroll) {
                            event.changes.forEach { if (!it.isConsumed) it.consume() }
                        }
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        StereoPhotoStageView(
            repo = repo,
            initialPath = dialog.path,
            playlist = dialog.playlist,
            isStandaloneWindow = false,
            palette = palette,
            windowWidth = windowWidth,
            aiOpen = aiOpen,
            aiInputFocused = aiInputFocused,
            darkroomEnabled = darkroomEnabled,
            onToggleDarkroom = onToggleDarkroom,
            onClose = onDismiss,
            onOpenStandalone = onOpenStandalone,
            onAskAi = onAskAi,
            onCurrentPathChanged = onCurrentPathChanged,
            modifier = Modifier.fillMaxSize(),
        )
        if (aiFallbackOverlay != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .zIndex(35f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                aiFallbackOverlay()
            }
        }
    }
}
