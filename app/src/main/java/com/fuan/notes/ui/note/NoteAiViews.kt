package com.fuan.notes.ui.note

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.starfield.StarIcons
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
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
import kotlin.math.roundToInt

internal val NoteAiTint = Color(0x3934AF86)
internal val NoteAiDeletionTint = Color(0x39F06D63)
internal val NoteAiAccent = Color(0xFF18A97A)
internal val NoteAiConflictAccent = Color(0xFFD97706)
private val NoteAiApplyFill = Color(0xFF166659)

/**
 * 笔记底栏正中央的三态麦克风按钮：
 * 空闲麦克风 → 录音中蓝色底发送图标 → 识别/处理中红底停止图标。
 * 空闲态长按或右键直接唤出单行文字指令胶囊；过程状态全交由窗口级 [com.fuan.notes.ui.common.WindowGuideLightHost] 承载。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NoteAiMic(
    ctrl: EditorController,
    @Suppress("UNUSED_PARAMETER") minimal: Boolean,
    @Suppress("UNUSED_PARAMETER") palette: WindowChromePalette = WindowChromePalette.of(com.fuan.notes.core.settings.NoteTheme.GLASS),
    buttonPalette: WindowChromePalette = WindowChromePalette.of(com.fuan.notes.core.settings.NoteTheme.GLASS),
) {
    val ai = ctrl.ai ?: return
    val context = LocalContext.current
    val idle = !ai.busy && !ai.listening
    val label = when {
        ai.listening -> "发送语音"
        ai.busy -> "停止笔记语音"
        else -> "笔记语音"
    }
    val container = when {
        ai.listening -> PicoTheme.colorScheme.interaction
        ai.busy -> PicoTheme.colorScheme.error
        else -> buttonPalette.micIdleContainer
    }
    val content = when {
        ai.listening || ai.busy -> PicoTheme.colorScheme.labelPrimaryLight
        else -> buttonPalette.micIdleContent
    }
    Box(
        Modifier
            .size(NoteToolbarMetrics.ActionHeight)
            .clip(CircleShape)
            .background(container, CircleShape)
            .vibrantEffect(Vibrant.None)
            .spatialHoverEffect()
            .semantics {
                contentDescription = label
                if (idle) onLongClick(label = "输入 AI 文字指令") { ai.openCommandBar(); true }
            }
            .onSecondaryClick { if (idle) ai.openCommandBar() }
            .combinedClickable(
                onClick = { ai.press(context) },
                onLongClick = if (idle) ({ ai.openCommandBar() }) else null,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when {
                ai.listening -> StarIcons.Send
                ai.busy -> StarIcons.Close
                else -> StarIcons.Mic
            },
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(NoteToolbarMetrics.MicIconSize),
        )
    }
}

/**
 * 页面原位修改的「紧贴跟随浮条」（方向 A 核心交互）：
 * - 两行紧凑布局：上行（语义圆点 + 改动说明 + 停靠「定位」 + 多处 `‹ 1/N ›` + 「对比原文」），下行（「放弃」vs 高对比「✓ 应用」）；
 * - 彻底移除歧义 `×` 按钮；
 * - 依据当前聚焦修改块的视口边界做三态摆位：紧贴块下 → 靠底翻块上 → 跨屏/滚离软停靠视口顶部安全区。
 */
@Composable
internal fun NoteInlineReviewBar(
    ctrl: EditorController,
    palette: WindowChromePalette,
    contentWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val ai = ctrl.ai ?: return
    val draft = ai.draft ?: return
    val density = LocalDensity.current
    val changes = draft.patch?.changes.orEmpty()
    val hasReplaceOriginal = ai.pendingTagDiff == null &&
        changes.any { it.original.isNotEmpty() && it.replacement.isNotEmpty() }
    val conflict = draft.conflictAt != null
    val barWidth = if (contentWidth > 0.dp) {
        (contentWidth - 32.dp).coerceIn(260.dp, 440.dp)
    } else {
        420.dp
    }
    var barHeightPx by remember { mutableFloatStateOf(with(density) { 104.dp.toPx() }) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val placement = InlineReviewPlacement.compute(
            bounds = ctrl.activeChangeBounds,
            barHeightPx = barHeightPx,
            viewportHeightPx = viewportHeightPx,
            gapPx = with(density) { 10.dp.toPx() },
            topSafePx = with(density) { 16.dp.toPx() },
            bottomSafePx = with(density) { 96.dp.toPx() },
        )

        val shape = RoundedCornerShape(18.dp)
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

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, placement.offsetYPx.roundToInt()) }
                .zIndex(10f)
                .zOffset { 20.dp.toPx() }
                .width(barWidth)
                .then(surface)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
                .onSizeChanged { barHeightPx = it.height.toFloat() }
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics { contentDescription = "原位修改确认浮条" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (conflict) NoteAiConflictAccent else NoteAiAccent)
                            .vibrantEffect(Vibrant.None),
                    )
                    Text(
                        if (conflict) "草稿与现文有冲突，请查看高亮处" else draft.summary.ifBlank { "AI 修改建议" },
                        style = PicoTheme.typography.bodySmall,
                        color = palette.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (placement.dockedAtTop) {
                        ReviewChip(
                            label = "定位",
                            active = false,
                            palette = palette,
                            onClick = ai::jumpToActiveChange,
                        )
                    }
                    if (changes.size > 1) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(palette.controlFill, CircleShape)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Box(
                                Modifier
                                    .widthIn(min = 40.dp)
                                    .heightIn(min = 38.dp)
                                    .clip(CircleShape)
                                    .spatialHoverEffect()
                                    .semantics { contentDescription = "上一处修改" }
                                    .clickable(onClick = ai::prevChange),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(FuanIcons.ChevronLeft, null, Modifier.size(14.dp), tint = palette.primary)
                            }
                            Text(
                                "${ai.changeNumber}/${changes.size}",
                                style = PicoTheme.typography.labelMedium,
                                color = palette.secondary,
                            )
                            Box(
                                Modifier
                                    .widthIn(min = 40.dp)
                                    .heightIn(min = 38.dp)
                                    .clip(CircleShape)
                                    .spatialHoverEffect()
                                    .semantics { contentDescription = "下一处修改" }
                                    .clickable(onClick = ai::nextChange),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(FuanIcons.ChevronRight, null, Modifier.size(14.dp), tint = palette.primary)
                            }
                        }
                    }
                    if (hasReplaceOriginal) {
                        ReviewChip(
                            label = "对比原文",
                            active = ai.showDiffOriginal,
                            palette = palette,
                            onClick = { ai.showDiffOriginal = !ai.showDiffOriginal },
                        )
                    }
                }

                HorizontalDivider(color = palette.divider)

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Button(
                        onClick = { ai.discard() },
                        size = ButtonDefaults.Small,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.controlFill,
                            contentColor = palette.primary,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        modifier = Modifier.semantics { contentDescription = "放弃修改" },
                    ) {
                        Text("放弃", style = PicoTheme.typography.labelLarge)
                    }
                    Button(
                        onClick = { ai.apply(draft.id) },
                        enabled = !conflict,
                        size = ButtonDefaults.Small,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (conflict) palette.controlFill else NoteAiApplyFill,
                            contentColor = if (conflict) palette.disabled else Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                        modifier = Modifier
                            .then(if (conflict) Modifier else Modifier.vibrantEffect(Vibrant.None))
                            .semantics { contentDescription = "应用修改" },
                    ) {
                        Icon(FuanIcons.Check, null, Modifier.size(16.dp), tint = if (conflict) palette.disabled else Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (changes.size > 1) "应用全部" else "应用",
                            style = PicoTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewChip(
    label: String,
    active: Boolean,
    palette: WindowChromePalette,
    onClick: () -> Unit,
) {
    val bg = if (active) NoteAiAccent.copy(alpha = 0.16f) else palette.controlFill
    val fg = if (active) NoteAiAccent else palette.secondary
    Box(
        Modifier
            .heightIn(min = 38.dp)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .then(if (active) Modifier.vibrantEffect(Vibrant.None) else Modifier)
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = PicoTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}
