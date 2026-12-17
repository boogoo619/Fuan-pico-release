package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.starfield.StarIcons
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.Material

/**
 * 独立单行「指令胶囊」（方向 A：替代 Chatbot 对话框的轻量文字入口，笔记与画布共用）：
 * - 按 `⌘J` / `Ctrl+J`、顶栏「输入 AI 指令」或右侧面板「文字追问」唤出；
 * - 悬浮在中央麦克风正上方，仅需配置大模型即可使用；
 * - 提交后立即收起，交由窗口级「引路光」执行并分流展示结果。
 */
@Composable
fun AiCommandBar(
    open: Boolean,
    placeholder: String,
    windowWidth: Dp,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    if (!open) return
    var text by remember(open) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(open) {
        runCatching { focusRequester.requestFocus() }
    }

    val submit = {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            text = ""
            onSubmit(trimmed)
        }
    }

    val maxBarWidth = if (windowWidth > 0.dp) {
        (windowWidth - 48.dp).coerceIn(240.dp, 460.dp)
    } else {
        460.dp
    }
    val shape = CircleShape
    val surface = palette.popupSurface?.let { bg ->
        Modifier
            .clip(shape)
            .background(bg, shape)
            .border(1.dp, palette.popupBorder, shape)
            .vibrantEffect(Vibrant.None)
    } ?: Modifier
        .clip(shape)
        .background(Color.Transparent, shape)
        .backgroundMaterial(style = Material.Thick)

    val selectionColors = remember(palette.accentLink) {
        TextSelectionColors(palette.accentLink, palette.accentLink.copy(alpha = 0.28f))
    }

    // 透明背景层：点击胶囊外区域直接安静收起
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 52.dp)
                .zOffset { 28.dp.toPx() }
                .width(maxBarWidth)
                .height(52.dp)
                .then(surface)
                .padding(start = 16.dp, end = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    FuanIcons.Sparkles,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp).vibrantEffect(Vibrant.None),
                    tint = palette.accentLink,
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        Text(
                            placeholder,
                            style = PicoTheme.typography.bodyMedium,
                            color = palette.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = PicoTheme.typography.bodyMedium.fontSize,
                                color = palette.primary,
                            ),
                            cursorBrush = SolidColor(palette.accentLink),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submit() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .semantics { contentDescription = "AI 文字指令输入框" }
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    if ((e.isCtrlPressed || e.isMetaPressed) && e.key == Key.J) {
                                        onDismiss()
                                        return@onPreviewKeyEvent true
                                    }
                                    when (e.key) {
                                        Key.Enter, Key.NumPadEnter -> {
                                            submit()
                                            true
                                        }
                                        Key.Escape -> {
                                            onDismiss()
                                            true
                                        }
                                        else -> false
                                    }
                                },
                        )
                    }
                }
                val canSend = text.isNotBlank()
                IconButton(
                    onClick = submit,
                    enabled = canSend,
                    size = IconButtonDefaults.iconButtonSize(44.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (canSend) PicoTheme.colorScheme.interaction else palette.controlFill,
                        contentColor = if (canSend) PicoTheme.colorScheme.labelPrimaryLight else palette.disabled,
                    ),
                    modifier = Modifier
                        .then(if (canSend) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                        .semantics { contentDescription = "发送 AI 指令" },
                ) {
                    Icon(StarIcons.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
