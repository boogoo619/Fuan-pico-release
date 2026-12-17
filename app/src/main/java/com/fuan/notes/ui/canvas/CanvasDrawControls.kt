package com.fuan.notes.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.StrokeSmoothing
import com.fuan.notes.core.canvas.StrokeWidthPreset
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.note.PopoverAbove
import com.fuan.notes.ui.note.PopoverToggle
import com.fuan.notes.ui.note.ThemedSegments
import com.fuan.notes.ui.note.ToolbarPopoverFrame
import com.fuan.notes.ui.note.WindowChromePalette
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect

private enum class DrawDockPopover { COLOR, STYLE }

private fun drawToolIcon(tool: CanvasDrawTool): ImageVector = when (tool) {
    CanvasDrawTool.SELECT, CanvasDrawTool.FREEHAND -> PicoIcons.Outlined.Edit
    CanvasDrawTool.CIRCLE -> FuanIcons.DrawCircle
    CanvasDrawTool.ARROW -> FuanIcons.ArrowEnd
    CanvasDrawTool.ERASE -> FuanIcons.Eraser
}

private fun StrokeWidthPreset.toolbarDotDp(): Float = when (this) {
    StrokeWidthPreset.THIN -> 5f
    StrokeWidthPreset.MEDIUM -> 8f
    StrokeWidthPreset.THICK -> 12f
    StrokeWidthPreset.EXTRA_THICK -> 16f
}

/**
 * 2D 无限画布与 3D 桌面沙盘完全共用的原位双岛「绘制工作条」：
 * - 左岛：`[ 画笔 圆形 箭头 橡皮 │ ●颜色 ◎笔触 │ 撤销 重做 ]`（定宽 `48 × 48 dp` 槽位，切工具/改色/改粗细零抖动）；
 * - 右岛：`[ ✓ 完成 ]` 独立强调退出岛；
 * - `●颜色` 弹出单行精简色盘，点色即用并自动收起；`◎笔触` 弹出「笔触设置」（粗细、平滑与清空笔迹，橡皮态原地置灰定高）。
 */
@Composable
internal fun CanvasDrawingToolbar(
    tool: CanvasDrawTool,
    strokeColor: String?,
    strokeWidth: Double,
    smoothing: StrokeSmoothing,
    tone: CanvasTone,
    barPalette: WindowChromePalette,
    popupPalette: WindowChromePalette,
    editable: Boolean,
    hasStrokes: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    panMode: Boolean = false,
    onTogglePanMode: (() -> Unit)? = null,
    onSelectTool: (CanvasDrawTool) -> Unit,
    onSelectColor: (String?) -> Unit,
    onSelectWidth: (Double) -> Unit,
    onSelectSmoothing: (StrokeSmoothing) -> Unit,
    onClearStrokes: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExitDrawMode: () -> Unit,
) {
    var openPopover by remember { mutableStateOf<DrawDockPopover?>(null) }

    LaunchedEffect(tool, editable) {
        if (!editable || tool == CanvasDrawTool.SELECT) {
            openPopover = null
        } else if (tool == CanvasDrawTool.ERASE && openPopover == DrawDockPopover.COLOR) {
            openPopover = null
        }
    }

    val toolOptions = listOf(
        CanvasDrawTool.FREEHAND,
        CanvasDrawTool.CIRCLE,
        CanvasDrawTool.ARROW,
        CanvasDrawTool.ERASE,
    )
    val inkColor = strokeColor?.let { CanvasPalette.raw(it) } ?: Color(CanvasContrast.ink(tone))
    val widthPreset = StrokeWidthPreset.nearest(strokeWidth)
    val colorEnabled = editable && tool != CanvasDrawTool.ERASE

    Row(
        horizontalArrangement = Arrangement.spacedBy(FloatingToolbarTokens.IslandGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左岛：绘制工具 + 临时抓手平移 + 颜色 / 笔触 + 撤销 / 重做
        FloatingToolbarIsland(barPalette) {
            for (option in toolOptions) {
                val isSelected = !panMode && tool == option
                val container = if (isSelected) barPalette.activePillFill else Color.Transparent
                val content = when {
                    !editable -> barPalette.disabled
                    isSelected -> barPalette.activePillContent
                    else -> barPalette.primary
                }
                IconButton(
                    onClick = {
                        openPopover = null
                        onSelectTool(option)
                    },
                    enabled = editable,
                    size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(containerColor = container, contentColor = content),
                    modifier = Modifier.semantics {
                        contentDescription = option.label
                        selected = isSelected
                    },
                ) {
                    Icon(
                        drawToolIcon(option),
                        contentDescription = null,
                        modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                        tint = content,
                    )
                }
            }

            if (onTogglePanMode != null) {
                val panContainer = if (panMode) barPalette.activePillFill else Color.Transparent
                val panContent = when {
                    !editable -> barPalette.disabled
                    panMode -> barPalette.activePillContent
                    else -> barPalette.primary
                }
                IconButton(
                    onClick = {
                        openPopover = null
                        onTogglePanMode()
                    },
                    enabled = editable,
                    size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(containerColor = panContainer, contentColor = panContent),
                    modifier = Modifier.semantics {
                        contentDescription = "抓手平移"
                        selected = panMode
                    },
                ) {
                    Icon(
                        FuanIcons.HandPan,
                        contentDescription = null,
                        modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                        tint = panContent,
                    )
                }
            }

            VerticalDivider(
                Modifier
                    .height(CanvasToolbarMetrics.DividerHeight)
                    .padding(horizontal = CanvasToolbarMetrics.DividerHorizontalPadding),
                color = barPalette.divider,
            )

            // ●颜色按钮 + 自动收起单行色盘
            PopoverAbove(
                open = openPopover == DrawDockPopover.COLOR,
                onDismiss = { if (openPopover == DrawDockPopover.COLOR) openPopover = null },
                gap = FloatingToolbarTokens.PopupAboveButtonGap,
                toggleKey = DrawDockPopover.COLOR,
                palette = popupPalette,
                anchor = {
                    val colorOpen = openPopover == DrawDockPopover.COLOR
                    val dotShown = if (colorEnabled) inkColor else inkColor.copy(alpha = 0.35f)
                    val ringBorder = when {
                        !colorEnabled -> barPalette.disabled.copy(alpha = 0.5f)
                        colorOpen -> PicoTheme.colorScheme.interaction
                        else -> barPalette.divider
                    }
                    IconButton(
                        onClick = {
                            if (!PopoverToggle.justDismissed(DrawDockPopover.COLOR)) {
                                openPopover = if (openPopover == DrawDockPopover.COLOR) null else DrawDockPopover.COLOR
                            }
                        },
                        enabled = colorEnabled,
                        size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                        shape = CircleShape,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (colorOpen) barPalette.activePillFill else Color.Transparent,
                            contentColor = if (colorEnabled) barPalette.primary else barPalette.disabled,
                        ),
                        modifier = Modifier.semantics { contentDescription = "笔迹颜色" },
                    ) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(dotShown, CircleShape)
                                .border(1.5.dp, ringBorder, CircleShape)
                                .vibrantEffect(Vibrant.None),
                        )
                    }
                },
            ) {
                CanvasDrawColorPopover(
                    selectedColor = strokeColor,
                    tone = tone,
                    palette = popupPalette,
                    enabled = colorEnabled,
                    onSelectColor = { nextColor ->
                        onSelectColor(nextColor)
                        openPopover = null
                    },
                )
            }

            // ◎笔触按钮 + 笔触设置弹层
            PopoverAbove(
                open = openPopover == DrawDockPopover.STYLE,
                onDismiss = { if (openPopover == DrawDockPopover.STYLE) openPopover = null },
                gap = FloatingToolbarTokens.PopupAboveButtonGap,
                toggleKey = DrawDockPopover.STYLE,
                palette = popupPalette,
                anchor = {
                    val styleOpen = openPopover == DrawDockPopover.STYLE
                    val styleContent = when {
                        !editable -> barPalette.disabled
                        styleOpen -> barPalette.activePillContent
                        else -> barPalette.primary
                    }
                    val dotAlpha = if (colorEnabled) 1f else 0.35f
                    IconButton(
                        onClick = {
                            if (!PopoverToggle.justDismissed(DrawDockPopover.STYLE)) {
                                openPopover = if (openPopover == DrawDockPopover.STYLE) null else DrawDockPopover.STYLE
                            }
                        },
                        enabled = editable,
                        size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                        shape = CircleShape,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (styleOpen) barPalette.activePillFill else Color.Transparent,
                            contentColor = styleContent,
                        ),
                        modifier = Modifier.semantics { contentDescription = "笔触设置" },
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, styleContent.copy(alpha = 0.72f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(widthPreset.toolbarDotDp().dp)
                                    .clip(CircleShape)
                                    .background(styleContent.copy(alpha = dotAlpha), CircleShape)
                                    .vibrantEffect(Vibrant.None),
                            )
                        }
                    }
                },
            ) {
                CanvasDrawStylePopover(
                    tool = tool,
                    strokeColor = strokeColor,
                    strokeWidth = strokeWidth,
                    smoothing = smoothing,
                    tone = tone,
                    palette = popupPalette,
                    editable = editable,
                    hasStrokes = hasStrokes,
                    onSelectWidth = onSelectWidth,
                    onSelectSmoothing = onSelectSmoothing,
                    onClearStrokes = {
                        onClearStrokes()
                        openPopover = null
                    },
                    onDismiss = { openPopover = null },
                )
            }

            VerticalDivider(
                Modifier
                    .height(CanvasToolbarMetrics.DividerHeight)
                    .padding(horizontal = CanvasToolbarMetrics.DividerHorizontalPadding),
                color = barPalette.divider,
            )

            IconButton(
                onClick = {
                    openPopover = null
                    onUndo()
                },
                enabled = canUndo,
                size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = if (canUndo) barPalette.primary else barPalette.disabled,
                ),
                modifier = Modifier.semantics { contentDescription = "撤销" },
            ) {
                Icon(
                    FuanIcons.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                    tint = if (canUndo) barPalette.primary else barPalette.disabled,
                )
            }

            IconButton(
                onClick = {
                    openPopover = null
                    onRedo()
                },
                enabled = canRedo,
                size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = if (canRedo) barPalette.primary else barPalette.disabled,
                ),
                modifier = Modifier.semantics { contentDescription = "重做" },
            ) {
                Icon(
                    FuanIcons.Redo,
                    contentDescription = null,
                    modifier = Modifier.size(FloatingToolbarTokens.IconSize),
                    tint = if (canRedo) barPalette.primary else barPalette.disabled,
                )
            }
        }

        // 右岛：独立退出岛 [ ✓ 完成 ]
        FloatingToolbarIsland(barPalette) {
            Button(
                onClick = {
                    openPopover = null
                    onExitDrawMode()
                },
                size = ButtonDefaults.Regular,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PicoTheme.colorScheme.interaction,
                    contentColor = PicoTheme.colorScheme.labelPrimaryLight,
                ),
                contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
                modifier = Modifier
                    .vibrantEffect(Vibrant.None)
                    .semantics { contentDescription = "完成绘制" },
            ) {
                Icon(
                    FuanIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FloatingToolbarTokens.LabelIconSize),
                    tint = PicoTheme.colorScheme.labelPrimaryLight,
                )
                Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
                Text("完成", color = PicoTheme.colorScheme.labelPrimaryLight, maxLines = 1)
            }
        }
    }
}

/** 精简单行色盘：无标题栏/关闭钮，点选任意颜色即刻生效并由调用方自动收起。 */
@Composable
private fun CanvasDrawColorPopover(
    selectedColor: String?,
    tone: CanvasTone,
    palette: WindowChromePalette,
    enabled: Boolean,
    onSelectColor: (String?) -> Unit,
) {
    Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        StrokeColorDots(
            selectedColor = selectedColor,
            tone = tone,
            palette = palette,
            enabled = enabled,
            onSelect = onSelectColor,
        )
    }
}

/**
 * 笔触设置弹层（粗细 / 平滑 / 清空笔迹）：
 * 橡皮模式下粗细与平滑两行原地置灰定高，防止 SpatialPopup 动态缩高裁切（docs/pitfalls/pico.md #11）。
 */
@Composable
private fun CanvasDrawStylePopover(
    tool: CanvasDrawTool,
    strokeColor: String?,
    strokeWidth: Double,
    smoothing: StrokeSmoothing,
    tone: CanvasTone,
    palette: WindowChromePalette,
    editable: Boolean,
    hasStrokes: Boolean,
    onSelectWidth: (Double) -> Unit,
    onSelectSmoothing: (StrokeSmoothing) -> Unit,
    onClearStrokes: () -> Unit,
    onDismiss: () -> Unit,
) {
    val widthPreset = StrokeWidthPreset.nearest(strokeWidth)
    val styleControlsEnabled = editable && tool != CanvasDrawTool.ERASE
    val subtitle = if (tool == CanvasDrawTool.ERASE) {
        "橡皮擦模式 · 粗细与平滑仅作用于绘图笔"
    } else {
        "${widthPreset.label}（${widthPreset.width.toInt()}） · 平滑${smoothing.label}"
    }
    val activeDotColor = strokeColor?.let { CanvasPalette.raw(it) } ?: Color(CanvasContrast.ink(tone))

    ToolbarPopoverFrame(
        title = "笔触设置",
        subtitle = subtitle,
        width = 360.dp,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭笔触设置",
    ) {
        // 线宽行（4 档可视化圆点）
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "粗细",
                style = PicoTheme.typography.labelLarge,
                color = if (styleControlsEnabled) palette.secondary else palette.disabled,
                modifier = Modifier.width(36.dp),
            )
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (preset in StrokeWidthPreset.entries) {
                    val isSelected = widthPreset == preset
                    val container = if (isSelected) palette.activePillFill else palette.controlFill
                    val dotShown = if (styleControlsEnabled) activeDotColor else activeDotColor.copy(alpha = 0.35f)
                    val borderMod = if (isSelected && styleControlsEnabled) {
                        Modifier.border(1.5.dp, PicoTheme.colorScheme.interaction, CircleShape)
                    } else {
                        Modifier
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(container, CircleShape)
                            .then(borderMod)
                            .spatialHoverEffect()
                            .semantics { contentDescription = "线宽 ${preset.label}" }
                            .clickable(enabled = styleControlsEnabled, role = Role.Button) {
                                onSelectWidth(preset.width)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(preset.previewDotDp.dp)
                                .clip(CircleShape)
                                .background(dotShown, CircleShape)
                                .vibrantEffect(Vibrant.None),
                        )
                    }
                }
            }
        }

        // 平滑度行（4 档分段控件，外层用 Box(weight(1f)) 防止 SegmentItem 内部 weight 挤飞左侧标签）
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "平滑",
                style = PicoTheme.typography.labelLarge,
                color = if (styleControlsEnabled) palette.secondary else palette.disabled,
                modifier = Modifier.width(36.dp),
            )
            Box(Modifier.weight(1f)) {
                val options = StrokeSmoothing.entries
                ThemedSegments(
                    labels = options.map { it.label },
                    selected = options.indexOf(smoothing).coerceAtLeast(0),
                    palette = palette,
                    enabled = styleControlsEnabled,
                    onSelect = { idx ->
                        options.getOrNull(idx)?.let(onSelectSmoothing)
                    },
                )
            }
        }

        HorizontalDivider(color = palette.divider)

        val canClear = editable && hasStrokes
        val clearText = if (canClear) PicoTheme.colorScheme.error else palette.disabled
        Button(
            onClick = onClearStrokes,
            enabled = canClear,
            size = ButtonDefaults.Regular,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.controlFill,
                contentColor = clearText,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "清空笔迹" },
        ) {
            Icon(PicoIcons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = clearText)
            Spacer(Modifier.width(6.dp))
            Text("清空笔迹", color = clearText, maxLines = 1)
        }
    }
}

@Composable
internal fun StrokeColorDots(
    selectedColor: String?,
    tone: CanvasTone,
    palette: WindowChromePalette,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val defaultInk = Color(CanvasContrast.ink(tone))
        ColorDotChip(
            color = defaultInk,
            selected = selectedColor == null,
            description = "笔迹颜色 默认",
            borderColor = palette.divider,
            enabled = enabled,
        ) { onSelect(null) }
        for (c in CanvasColors.presets) {
            val dotColor = CanvasPalette.raw(c) ?: defaultInk
            val name = CanvasColors.name(c) ?: c
            ColorDotChip(
                color = dotColor,
                selected = selectedColor == c,
                description = "笔迹颜色 $name",
                borderColor = palette.divider,
                enabled = enabled,
            ) { onSelect(c) }
        }
    }
}

@Composable
private fun ColorDotChip(
    color: Color,
    selected: Boolean,
    description: String,
    borderColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shown = if (enabled) color else color.copy(alpha = 0.35f)
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .spatialHoverEffect()
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(shown, CircleShape)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) PicoTheme.colorScheme.interaction else borderColor,
                    shape = CircleShape,
                )
                .vibrantEffect(Vibrant.None),
        )
    }
}
