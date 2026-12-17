package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.ai.VoiceEndMode
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.starfield.StarIcons
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.Material

internal enum class PhotoIntentContext {
    START_PAGE,
    NOTE,
    CANVAS,
    LIGHTBOX_NOTE,
    LIGHTBOX_CANVAS,
    LIGHTBOX_STANDALONE,
}

internal enum class PhotoQuickIntentKind {
    VISION_OCR,
    VISION_ANALYZE,
    HOST_ACTION,
    ORGANIZE_NEW_NOTE,
}

internal data class PhotoQuickIntent(
    val label: String,
    val prompt: String,
    val kind: PhotoQuickIntentKind,
)

/** 根据所在页面上下文与拍摄框选模式（文档/景物），返回顺序合理的快捷意图芯片。 */
internal fun photoQuickIntents(
    context: PhotoIntentContext,
    preferDocument: Boolean,
): List<PhotoQuickIntent> = when (context) {
    PhotoIntentContext.START_PAGE -> if (preferDocument) {
        listOf(
            PhotoQuickIntent("提取全部文字", "提取全部文字并保留结构", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
            PhotoQuickIntent("提炼待办清单", "提炼关键信息与待办清单", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
            PhotoQuickIntent("整理为结构化笔记", "整理为结构化笔记", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
        )
    } else {
        listOf(
            PhotoQuickIntent("整理为图文笔记", "整理为图文笔记并概括要点", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
            PhotoQuickIntent("提炼画面要点", "提炼画面要点与主题标签", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
            PhotoQuickIntent("识别图中文字", "提取并整理图中文字", PhotoQuickIntentKind.ORGANIZE_NEW_NOTE),
        )
    }
    PhotoIntentContext.NOTE -> if (preferDocument) {
        listOf(
            PhotoQuickIntent("提取文字到正文", "提取照片中的全部文字，整理到对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("提炼待办到正文", "提炼照片中的待办清单（- [ ] ）补充到对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("总结要点", "总结照片的核心要点并补充到当前笔记", PhotoQuickIntentKind.HOST_ACTION),
        )
    } else {
        listOf(
            PhotoQuickIntent("总结要点到正文", "解读照片并总结要点补充到对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("提取图中文字", "提取照片中的文字补充到对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("整理为新笔记", "基于这些照片的内容新建一篇独立笔记", PhotoQuickIntentKind.HOST_ACTION),
        )
    }
    PhotoIntentContext.CANVAS -> listOf(
        PhotoQuickIntent("拆为要点便签", "根据图片内容拆分成简明要点便签并连向原图", PhotoQuickIntentKind.HOST_ACTION),
        PhotoQuickIntent("按主题分类", "读取图片并按主题归类成组", PhotoQuickIntentKind.HOST_ACTION),
        PhotoQuickIntent("整理为新笔记", "把所选图片的信息汇总写成一篇新笔记", PhotoQuickIntentKind.HOST_ACTION),
    )
    PhotoIntentContext.LIGHTBOX_NOTE -> if (preferDocument) {
        listOf(
            PhotoQuickIntent("提取全部文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
            PhotoQuickIntent("提取整理到当前笔记", "提取照片中的文字与要点，整理补充到当前笔记对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
        )
    } else {
        listOf(
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
            PhotoQuickIntent("提取整理到当前笔记", "解读照片要点并补充到当前笔记对应图片下方", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("提取图中文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
        )
    }
    PhotoIntentContext.LIGHTBOX_CANVAS -> if (preferDocument) {
        listOf(
            PhotoQuickIntent("提取全部文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
            PhotoQuickIntent("拆为画布便签", "根据这张图片的内容在画布上拆出要点便签并连向原图", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
        )
    } else {
        listOf(
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
            PhotoQuickIntent("拆为画布便签", "根据这张图片的内容在画布上拆出要点便签并连向原图", PhotoQuickIntentKind.HOST_ACTION),
            PhotoQuickIntent("提取图中文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
        )
    }
    PhotoIntentContext.LIGHTBOX_STANDALONE -> if (preferDocument) {
        listOf(
            PhotoQuickIntent("提取全部文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
            PhotoQuickIntent("提炼要点与待办", "提炼要点与待办事项", PhotoQuickIntentKind.VISION_ANALYZE),
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
        )
    } else {
        listOf(
            PhotoQuickIntent("解读画面", "解读画面", PhotoQuickIntentKind.VISION_ANALYZE),
            PhotoQuickIntent("提取图中文字", "提取全部文字", PhotoQuickIntentKind.VISION_OCR),
            PhotoQuickIntent("提炼画面要点", "提炼画面核心要点", PhotoQuickIntentKind.VISION_ANALYZE),
        )
    }
}

/**
 * 统一「语音 + 单行输入 + 发送」意图输入条：
 * 语音按钮严格复用 [VoiceAgentRunner.State] 与 [VoiceEndMode]（与底栏中央麦克风三态、提交流完全对齐）。
 */
@Composable
internal fun PhotoIntentInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    voiceState: VoiceAgentRunner.State,
    voiceEndMode: VoiceEndMode,
    busy: Boolean,
    placeholder: String,
    palette: WindowChromePalette,
    onVoicePress: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    allowEmptySubmit: Boolean = false,
) {
    val listening = voiceState == VoiceAgentRunner.State.LISTENING
    val recognizing = voiceState == VoiceAgentRunner.State.RECOGNIZING || voiceState == VoiceAgentRunner.State.RUNNING
    val selectionColors = remember(palette.accentLink) {
        TextSelectionColors(palette.accentLink, palette.accentLink.copy(alpha = 0.28f))
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(palette.fieldBackground, CircleShape)
            .padding(start = 14.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    when {
                        listening && voiceEndMode == VoiceEndMode.AUTO -> "正在聆听，停顿或点发送提交…"
                        listening -> "正在聆听，说完点发送…"
                        recognizing -> "正在识别语音…"
                        else -> placeholder
                    },
                    style = PicoTheme.typography.bodySmall,
                    color = palette.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    enabled = !busy && !listening && !recognizing,
                    textStyle = TextStyle(
                        fontSize = PicoTheme.typography.bodySmall.fontSize,
                        color = palette.primary,
                    ),
                    cursorBrush = SolidColor(palette.accentLink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { if (allowEmptySubmit || value.isNotBlank()) onSubmit() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                        .semantics { contentDescription = "照片意图输入框" }
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                                if (allowEmptySubmit || value.isNotBlank()) onSubmit()
                                true
                            } else {
                                false
                            }
                        },
                )
            }
        }
        IconButton(
            onClick = onVoicePress,
            enabled = !busy,
            size = IconButtonDefaults.iconButtonSize(44.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = when {
                    listening -> PicoTheme.colorScheme.interaction
                    recognizing -> PicoTheme.colorScheme.error
                    else -> palette.controlFill
                },
                contentColor = if (listening || recognizing) Color.White else palette.primary,
            ),
            modifier = Modifier
                .then(if (listening || recognizing) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                .semantics {
                    contentDescription = when {
                        listening -> "发送语音"
                        recognizing -> "停止语音"
                        else -> "语音输入"
                    }
                },
        ) {
            Icon(
                when {
                    listening -> StarIcons.Send
                    recognizing -> StarIcons.Close
                    else -> StarIcons.Mic
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
        val canSend = !busy && !listening && !recognizing && (allowEmptySubmit || value.isNotBlank())
        IconButton(
            onClick = onSubmit,
            enabled = canSend,
            size = IconButtonDefaults.iconButtonSize(44.dp),
            shape = CircleShape,
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = if (canSend) FuanColors.PrimaryActionFill else palette.controlFill,
                contentColor = if (canSend) FuanColors.OnPrimaryAction else palette.disabled,
            ),
            modifier = Modifier
                .then(if (canSend) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                .semantics { contentDescription = "提交 AI 读图要求" },
        ) {
            Icon(StarIcons.Send, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

/** 快捷意图芯片组：单击直接提交对应处理意图。 */
@Composable
internal fun PhotoQuickIntentChips(
    intents: List<PhotoQuickIntent>,
    enabled: Boolean,
    palette: WindowChromePalette,
    onSelect: (PhotoQuickIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        intents.forEach { intent ->
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(palette.controlFill, CircleShape)
                    .then(
                        if (enabled) Modifier.spatialHoverEffect().clickable { onSelect(intent) }
                        else Modifier.alpha(0.45f),
                    )
                    .semantics { contentDescription = intent.label }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    intent.label,
                    style = PicoTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) palette.primary else palette.disabled,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 笔记与画布共用的底部悬浮「照片 AI 读图意图胶囊」：
 * 点击拍后 8 秒提示条「AI 读图」、画布选中图片胶囊「AI 读图」或右侧 AI 侧栏图片快捷词片时浮出，
 * 让用户用语音、文字或快捷芯片明确要求后再交给 AI 执行。
 */
@Composable
internal fun PhotoIntentFloatingBar(
    open: Boolean,
    badgeLabel: String,
    placeholder: String,
    quickIntents: List<PhotoQuickIntent>,
    voiceState: VoiceAgentRunner.State,
    voiceEndMode: VoiceEndMode,
    windowWidth: Dp,
    palette: WindowChromePalette,
    onVoicePress: () -> Unit,
    onDismiss: () -> Unit,
    onSubmitIntent: (String) -> Unit,
) {
    if (!open) return
    var text by remember(open, badgeLabel) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(open) {
        runCatching { focusRequester.requestFocus() }
    }

    val maxBarWidth = if (windowWidth > 0.dp) {
        (windowWidth - 48.dp).coerceIn(300.dp, 540.dp)
    } else {
        500.dp
    }
    val shape = RoundedCornerShape(24.dp)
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

    val submitText: () -> Unit = {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            text = ""
            onSubmitIntent(trimmed)
        }
    }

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
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 52.dp)
                .zOffset { 28.dp.toPx() }
                .width(maxBarWidth)
                .then(surface)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(palette.controlFill, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            FuanIcons.Sparkles,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp).vibrantEffect(Vibrant.None),
                            tint = palette.accentLink,
                        )
                        Text(
                            badgeLabel,
                            style = PicoTheme.typography.labelMedium,
                            color = palette.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onDismiss,
                    size = IconButtonDefaults.iconButtonSize(34.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = palette.closeButtonFill,
                        contentColor = palette.primary,
                    ),
                    modifier = Modifier.semantics { contentDescription = "关闭 AI 读图栏" },
                ) {
                    Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.primary)
                }
            }

            PhotoQuickIntentChips(
                intents = quickIntents,
                enabled = voiceState == VoiceAgentRunner.State.IDLE,
                palette = palette,
                onSelect = { intent -> onSubmitIntent(intent.prompt) },
            )

            PhotoIntentInputRow(
                value = text,
                onValueChange = { text = it },
                voiceState = voiceState,
                voiceEndMode = voiceEndMode,
                busy = false,
                placeholder = placeholder,
                palette = palette,
                onVoicePress = onVoicePress,
                onSubmit = submitText,
                focusRequester = focusRequester,
            )
        }
    }
}
