package com.fuan.notes.ui.note

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.settings.EditorTypography
import com.fuan.notes.core.settings.NoteDisplayState
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.vault.BacklinkSnippetFormatter
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.ui.canvas.PickerKind
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.CenterMicIsland
import com.fuan.notes.ui.common.CenteredThreeIslands
import com.fuan.notes.ui.common.FloatingToolbarAugment
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.common.LinkIcon
import com.fuan.notes.ui.common.icon
import com.fuan.notes.ui.common.loadBitmap
import com.fuan.notes.ui.matrix.MatrixPillState
import com.fuan.notes.ui.page.PageState
import com.fuan.notes.ui.starfield.StarIcons
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.SearchFieldDefaults
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentControlDefaults
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.SegmentSlider
import com.pico.spatial.ui.design.SliderDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.containerCornerRadius
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Folder
import com.pico.spatial.ui.design.icons.outlined.Minus
import com.pico.spatial.ui.design.icons.outlined.PictureDouble
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.icons.outlined.Search
import com.pico.spatial.ui.design.itemContentPadding
import com.pico.spatial.ui.design.textStyle
import com.pico.spatial.ui.design.windows.SpatialPopup
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import com.pico.spatial.ui.design.windows.rememberSpatialPopupPositionProvider
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class NotePanel { More, Display, Backlinks, Insert }

private object NotePopoverTokens {
    val CornerRadius = 20.dp
    val Padding = 20.dp
    val SectionGap = 14.dp
    val DisplayWidth = 360.dp
    val BacklinksWidth = 380.dp
    val InsertWidth = 380.dp
    val MoreMenuWidth = 188.dp
    val MinWidth = 280.dp
    val WindowMargin = 24.dp
    val BacklinksMaxListHeight = 320.dp
    val InsertNotesHeight = 264.dp
    val InsertImagesHeight = 208.dp
    val CloseButtonSize = 44.dp
    val MatrixGreen = FuanColors.MatrixEggGreen
}

/**
 * 笔记底栏（三段式同心悬浮胶囊岛）：
 * - 左岛 / 中央 64 × 64 AI 麦克风正圆岛 / 右岛，每座岛高 64 dp、圆角 32 dp、四边内边距 8 dp；
 * - 岛面与全部弹出浮层随 [palette]（毛玻璃 / 浅色 / 深色）同步联动；
 * - 「外观 / 反链 / 插入」统一用 PICO `SpatialPopup` 锚定在触发按钮正上方（距岛顶 12 dp）；
 *   打开「反链 / 插入 / 更多」时通知外壳平滑压暗后方主笔记窗与侧栏，「外观」保持不压暗便于实时观测材质明度。
 */
@Composable
fun NoteToolbar(
    page: PageState,
    display: NoteDisplayState,
    palette: WindowChromePalette,
    onUpdateDisplay: ((NoteDisplayState) -> NoteDisplayState) -> Unit,
    onDimBackdropChange: (Boolean) -> Unit,
    preferredPaths: List<String>,
    contentWidth: Dp,
    minimal: Boolean,
    onLocate: () -> Unit,
    allowMatrix: Boolean,
    onCapture: () -> Unit = {},
    showAi: Boolean = AiServices.isUiVisible,
) {
    val ctrl = page.editor ?: return
    val path = page.currentPath ?: return
    val editing = page.editing
    val mode = NoteToolbarMetrics.modeFor(contentWidth, editing, minimal, showAi = showAi)
    val showLabels = mode.showLabels
    var panel by remember(ctrl, editing, minimal) { mutableStateOf<NotePanel?>(null) }

    LaunchedEffect(mode) {
        if (mode == NoteToolbarMode.HIDDEN) {
            panel = null
        } else if (mode != NoteToolbarMode.EDITING_COMPACT_ICONS && panel == NotePanel.More) {
            panel = null
        }
    }

    val effectivePanel = panel.takeUnless { mode == NoteToolbarMode.HIDDEN }
    LaunchedEffect(effectivePanel) { ctrl.toolbarPanelOpen = effectivePanel != null }
    // 「外观」不压暗背景以便实时判断亮度与字号；其余弹层（反链 / 插入 / 更多）平滑压暗背景聚焦前景。
    val shouldDim = effectivePanel == NotePanel.Backlinks || effectivePanel == NotePanel.Insert || effectivePanel == NotePanel.More
    LaunchedEffect(shouldDim) { onDimBackdropChange(shouldDim) }
    DisposableEffect(ctrl) {
        ctrl.onDismissToolbarPanel = { panel = null }
        onDispose {
            ctrl.onDismissToolbarPanel = null
            ctrl.toolbarPanelOpen = false
            onDimBackdropChange(false)
        }
    }
    if (mode == NoteToolbarMode.HIDDEN) return

    fun toggle(next: NotePanel) {
        if (!PopoverToggle.justDismissed(next)) {
            panel = if (panel == next) null else next
        }
    }

    val dismiss = { panel = null }
    val maxPopupWidth = if (contentWidth > 0.dp) {
        (contentWidth - NotePopoverTokens.WindowMargin).coerceAtLeast(NotePopoverTokens.MinWidth)
    } else {
        400.dp
    }
    val displayWidth = minOf(NotePopoverTokens.DisplayWidth, maxPopupWidth)
    val backlinksWidth = minOf(NotePopoverTokens.BacklinksWidth, maxPopupWidth)
    val insertWidth = minOf(NotePopoverTokens.InsertWidth, maxPopupWidth)
    val pills = page.pills.takeIf { allowMatrix }

    val insertText: (String) -> Unit = { text ->
        dismiss()
        ctrl.insert(text)
        ctrl.requestEditorFocus()
    }

    // 历史随正文提交更新，读取可观察的正文让撤销/重做按钮及时刷新。
    if (editing) ctrl.doc.text

    val finishEditing = {
        dismiss()
        page.editing = false
        page.repo.flushAll()
    }

    val barPalette = palette.forAugmentBar()

    // 透明 Augment 承载底栏：水平永远居中于整个窗口宽度（x = 0 dp）、垂直中心骑跨窗口下边缘（y = 0 dp）、前浮 16 dp。
    // 开启 AI 时保持三座独立胶囊岛；关闭 AI（纯净笔记模式）时合并为单条居中大胶囊。
    FloatingToolbarAugment {
        val leftActions: (@Composable RowScope.() -> Unit)? = when (mode) {
            NoteToolbarMode.HIDDEN, NoteToolbarMode.READING_MIC_ONLY -> null
            NoteToolbarMode.READING_LABELED, NoteToolbarMode.READING_ICONS -> ({
                PopoverAbove(
                    open = panel == NotePanel.Display,
                    onDismiss = { if (panel == NotePanel.Display) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.Display,
                    palette = palette,
                    anchor = {
                        NoteBarAction(FuanIcons.Appearance, "外观", showLabels, barPalette, active = panel == NotePanel.Display) {
                            toggle(NotePanel.Display)
                        }
                    },
                ) {
                    DisplayPanel(display, palette, onUpdateDisplay, pills, displayWidth, dismiss)
                }
                NoteBarAction(StarIcons.Graph, "星图", showLabels, barPalette, description = "在星图中定位", onClick = onLocate)
            })
            NoteToolbarMode.EDITING_LABELED, NoteToolbarMode.EDITING_ICONS -> ({
                PopoverAbove(
                    open = panel == NotePanel.Display,
                    onDismiss = { if (panel == NotePanel.Display) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.Display,
                    palette = palette,
                    anchor = {
                        NoteBarAction(FuanIcons.Appearance, "外观", showLabels, barPalette, active = panel == NotePanel.Display) {
                            toggle(NotePanel.Display)
                        }
                    },
                ) {
                    DisplayPanel(display, palette, onUpdateDisplay, pills, displayWidth, dismiss)
                }
                NoteBarAction(FuanIcons.Undo, "撤销", showLabels, barPalette, enabled = ctrl.canUndo, onClick = ctrl::undo)
                NoteBarAction(FuanIcons.Redo, "重做", showLabels, barPalette, enabled = ctrl.canRedo, onClick = ctrl::redo)
            })
            NoteToolbarMode.EDITING_COMPACT_ICONS -> ({
                val moreActive = panel == NotePanel.More ||
                    panel == NotePanel.Display ||
                    panel == NotePanel.Backlinks ||
                    panel == NotePanel.Insert
                PopoverAbove(
                    open = panel == NotePanel.More,
                    onDismiss = { if (panel == NotePanel.More) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.More,
                    horizontalPlacement = HorizontalPlacement.alignStart(),
                    palette = palette,
                    anchor = {
                        NoteBarAction(PicoIcons.Outlined.Ellipsis, "更多", showLabels = false, palette = barPalette, active = moreActive) {
                            if (panel == NotePanel.Display || panel == NotePanel.Backlinks || panel == NotePanel.Insert) {
                                panel = null
                            } else {
                                toggle(NotePanel.More)
                            }
                        }
                    },
                ) {
                    CompactMoreMenu(palette) { target -> panel = target }
                }
                NoteBarAction(FuanIcons.Undo, "撤销", showLabels = false, palette = barPalette, enabled = ctrl.canUndo, onClick = ctrl::undo)
            })
            NoteToolbarMode.EDITING_MINIMAL -> ({
                NoteBarAction(FuanIcons.Undo, "撤销", showLabels = false, palette = barPalette, enabled = ctrl.canUndo, onClick = ctrl::undo)
            })
        }

        val rightActions: (@Composable RowScope.() -> Unit)? = when (mode) {
            NoteToolbarMode.HIDDEN, NoteToolbarMode.READING_MIC_ONLY -> null
            NoteToolbarMode.READING_LABELED, NoteToolbarMode.READING_ICONS -> ({
                PopoverAbove(
                    open = panel == NotePanel.Backlinks,
                    onDismiss = { if (panel == NotePanel.Backlinks) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.Backlinks,
                    palette = palette,
                    anchor = {
                        NoteBarAction(LinkIcon, "反链", showLabels, barPalette, active = panel == NotePanel.Backlinks) {
                            toggle(NotePanel.Backlinks)
                        }
                    },
                ) {
                    BacklinksPanel(page, path, backlinksWidth, palette, dismiss)
                }
                NoteBarAction(FuanIcons.Compose, "编辑", showLabels, barPalette, emphasized = true) {
                    dismiss()
                    page.editing = true
                }
            })
            NoteToolbarMode.EDITING_LABELED, NoteToolbarMode.EDITING_ICONS -> ({
                PopoverAbove(
                    open = panel == NotePanel.Backlinks,
                    onDismiss = { if (panel == NotePanel.Backlinks) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.Backlinks,
                    palette = palette,
                    anchor = {
                        NoteBarAction(LinkIcon, "反链", showLabels, barPalette, active = panel == NotePanel.Backlinks) {
                            toggle(NotePanel.Backlinks)
                        }
                    },
                ) {
                    BacklinksPanel(page, path, backlinksWidth, palette, dismiss)
                }
                PopoverAbove(
                    open = panel == NotePanel.Insert,
                    onDismiss = { if (panel == NotePanel.Insert) panel = null },
                    gap = FloatingToolbarTokens.PopupAboveButtonGap,
                    toggleKey = NotePanel.Insert,
                    palette = palette,
                    anchor = {
                        NoteBarAction(PicoIcons.Outlined.Plus, "插入", showLabels, barPalette, active = panel == NotePanel.Insert) {
                            toggle(NotePanel.Insert)
                        }
                    },
                ) {
                    InsertPanel(page, ctrl, preferredPaths, insertWidth, palette, dismiss, insertText, onCapture)
                }
                NoteBarAction(FuanIcons.Check, "完成", showLabels, barPalette, emphasized = true, onClick = finishEditing)
            })
            NoteToolbarMode.EDITING_COMPACT_ICONS -> ({
                NoteBarAction(FuanIcons.Redo, "重做", showLabels = false, palette = barPalette, enabled = ctrl.canRedo, onClick = ctrl::redo)
                NoteBarAction(FuanIcons.Check, "完成", showLabels = false, palette = barPalette, emphasized = true, onClick = finishEditing)
            })
            NoteToolbarMode.EDITING_MINIMAL -> ({
                NoteBarAction(FuanIcons.Check, "完成", showLabels = false, palette = barPalette, emphasized = true, onClick = finishEditing)
            })
        }

        val compactPanel = panel?.takeIf { mode == NoteToolbarMode.EDITING_COMPACT_ICONS && it != NotePanel.More }
        val compactPopoverContent: @Composable () -> Unit = {
            when (compactPanel) {
                NotePanel.Display -> DisplayPanel(display, palette, onUpdateDisplay, pills, displayWidth, dismiss)
                NotePanel.Backlinks -> BacklinksPanel(page, path, backlinksWidth, palette, dismiss)
                NotePanel.Insert -> InsertPanel(page, ctrl, preferredPaths, insertWidth, palette, dismiss, insertText, onCapture)
                else -> Unit
            }
        }
        if (showAi) {
            CenteredThreeIslands(
                left = leftActions?.let { actions -> { FloatingToolbarIsland(barPalette, actions) } },
                center = {
                    PopoverAbove(
                        open = compactPanel != null,
                        onDismiss = { if (panel == compactPanel) panel = null },
                        // CenterMicIsland 外盒即 64 dp 岛边界，距顶缘留 12 dp 视觉缝隙即可与其他面板严格对齐。
                        gap = FloatingToolbarTokens.PanelGap,
                        toggleKey = compactPanel,
                        palette = palette,
                        anchor = {
                            CenterMicIsland(barPalette) {
                                NoteAiMic(ctrl, minimal, palette = palette, buttonPalette = barPalette)
                            }
                        },
                        content = compactPopoverContent,
                    )
                },
                right = rightActions?.let { actions -> { FloatingToolbarIsland(barPalette, actions) } },
            )
        } else {
            PopoverAbove(
                open = compactPanel != null,
                onDismiss = { if (panel == compactPanel) panel = null },
                gap = FloatingToolbarTokens.PanelGap,
                toggleKey = compactPanel,
                palette = palette,
                anchor = {
                    FloatingToolbarIsland(barPalette) {
                        leftActions?.invoke(this)
                        rightActions?.invoke(this)
                    }
                },
                content = compactPopoverContent,
            )
        }
    }
}

@Composable
private fun NoteBarAction(
    icon: ImageVector,
    title: String,
    showLabels: Boolean,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    active: Boolean = false,
    description: String = title,
    onClick: () -> Unit,
) {
    val highlight = emphasized || active
    val container = if (highlight) palette.activePillFill else Color.Transparent
    val foreground = when {
        !enabled -> palette.disabled
        highlight -> palette.activePillContent
        else -> palette.primary
    }
    val actionModifier = Modifier.semantics { contentDescription = description }
    if (!showLabels) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            size = IconButtonDefaults.iconButtonSize(NoteToolbarMetrics.ActionHeight),
            shape = CircleShape,
            colors = IconButtonDefaults.iconButtonColors(containerColor = container, contentColor = foreground),
            modifier = actionModifier,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(NoteToolbarMetrics.IconSize), tint = foreground)
        }
        return
    }
    // 图标与文字放进 Button 默认内容槽，避免 leadingIcon 强制撑宽到 104 dp，保留完整原生反馈与 16 dp 水平内边距。
    Button(
        onClick = onClick,
        enabled = enabled,
        size = ButtonDefaults.Regular,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = foreground),
        contentPadding = PaddingValues(horizontal = NoteToolbarMetrics.LabelHorizontalPadding),
        modifier = actionModifier,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(NoteToolbarMetrics.LabelIconSize), tint = foreground)
        Spacer(Modifier.width(NoteToolbarMetrics.LabelIconGap))
        Text(title, maxLines = 1, color = foreground)
    }
}

/** 窄编辑态（420–455 dp）「更多」菜单：走统一 [SpatialPopup] 外壳，确保四套材质下背景与文字颜色严格跟随当前窗口。 */
@Composable
private fun CompactMoreMenu(palette: WindowChromePalette, onSelect: (NotePanel) -> Unit) {
    Column(
        Modifier.width(NotePopoverTokens.MoreMenuWidth).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CompactMoreItem(FuanIcons.Appearance, "外观", palette) { onSelect(NotePanel.Display) }
        CompactMoreItem(LinkIcon, "反链", palette) { onSelect(NotePanel.Backlinks) }
        CompactMoreItem(PicoIcons.Outlined.Plus, "插入", palette) { onSelect(NotePanel.Insert) }
    }
}

@Composable
private fun CompactMoreItem(icon: ImageVector, title: String, palette: WindowChromePalette, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .spatialHoverEffect()
            .semantics { contentDescription = title }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.primary)
        }
        Text(title, style = PicoTheme.typography.bodyLarge, color = palette.primary, maxLines = 1)
    }
}

/**
 * 笔记与画布底栏弹层共用的统一面板外壳与标题栏（对标 PICO `Sheet` 与 `Typesetting` 规范）：
 * - 主标题使用 `titleLarge (20 sp SemiBold)`；可选右侧圆胶囊计数徽标（如反链数量）或标题下方 `2 dp` 的次要说明；
 * - 右上角使用带柔和圆底的 36 dp 圆形 `×` 关闭按钮，位置端正、与标题垂直居中对齐。
 */
@Composable
internal fun ToolbarPopoverFrame(
    title: String,
    width: Dp,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    badge: String? = null,
    closeDescription: String = "关闭$title",
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.width(width).padding(NotePopoverTokens.Padding),
        verticalArrangement = Arrangement.spacedBy(NotePopoverTokens.SectionGap),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title,
                        style = PicoTheme.typography.titleLarge,
                        color = palette.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!badge.isNullOrEmpty()) {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(palette.controlFill, CircleShape)
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                badge,
                                style = PicoTheme.typography.labelMedium,
                                color = palette.secondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        style = PicoTheme.typography.bodySmall,
                        color = palette.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                size = IconButtonDefaults.iconButtonSize(NotePopoverTokens.CloseButtonSize),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = palette.closeButtonFill,
                    contentColor = palette.primary,
                ),
                modifier = Modifier.semantics { contentDescription = closeDescription },
            ) {
                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
            }
        }
        content()
    }
}

@Composable
internal fun BarButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    contentColor: Color = PicoTheme.colorScheme.labelPrimary,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = contentColor),
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = contentColor) },
        modifier = Modifier.semantics { contentDescription = label },
    ) { Text(label, color = contentColor) }
}

/**
 * 从按钮上方弹出的面板（AVP `popover(arrowEdge: .bottom)`）。锚点只装按钮和弹层（PICO 文档建议）。
 *
 * - `VerticalPlacement.above(offset)` 按视图坐标系向下为正，故上方视觉空隙传 `-gap`；
 * - 纸张模式下在弹层内部铺设伴生纸色/暗曜石底面与细描边，同时保留系统 `Material.Thick` 窗面与 3D 阴影；
 *   禁止在存活弹窗上动态切换 `disableMaterialBackground`，否则会触发 Uni-Render `BufferQueue` 重建、
 *   `AHardwareBuffer` 失效与 `WindowMaterialProvider` 初始材质锁死导致的切回毛玻璃变黑问题；
 * - 按 key 区分的 [PopoverToggle] 吞掉再点同按钮时的重开，同时允许直接单击另一按钮一次切换。
 */
@Composable
internal fun PopoverAbove(
    open: Boolean,
    onDismiss: () -> Unit,
    gap: Dp = 12.dp,
    toggleKey: Any? = null,
    horizontalPlacement: HorizontalPlacement = HorizontalPlacement.center(),
    cornerRadius: Dp = NotePopoverTokens.CornerRadius,
    palette: WindowChromePalette? = null,
    anchor: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box {
        anchor()
        if (open) {
            SpatialPopup(
                onDismissRequest = {
                    PopoverToggle.recordDismiss(toggleKey)
                    onDismiss()
                },
                popupPositionProvider = rememberSpatialPopupPositionProvider(
                    horizontalPlacement,
                    VerticalPlacement.above(-gap),
                ),
                cornerRadius = cornerRadius,
                defaultMinWidth = Dp.Unspecified,
                defaultMinHeight = Dp.Unspecified,
            ) {
                val popupBg = palette?.popupSurface ?: Color.Transparent
                val popupBorder = if (palette?.popupSurface != null) palette.popupBorder else Color.Transparent
                val surface = Modifier
                    .clip(shape)
                    .background(popupBg, shape)
                    .border(1.dp, popupBorder, shape)
                    .then(if (palette?.popupSurface != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                // FloatingToolbarIsland 为透明底栏把 LocalDisableAlpha 设为 1f；
                // 弹层自身拥有独立窗面，恢复系统默认 0.3f 使禁用态控件清晰可辨。
                CompositionLocalProvider(LocalDisableAlpha provides 0.3f) {
                    Box(surface) { content() }
                }
            }
        }
    }
}

/** 面板刚被「点外面」收起时，吞掉同一触发按钮紧接着的点击，但不阻断切去另一个面板。 */
internal object PopoverToggle {
    var dismissedAt = 0L
    private var dismissedKey: Any? = null

    fun recordDismiss(key: Any? = null) {
        dismissedAt = System.currentTimeMillis()
        dismissedKey = key
    }

    fun justDismissed(key: Any? = null): Boolean {
        if (System.currentTimeMillis() - dismissedAt >= 350) return false
        return key == null || dismissedKey == key
    }
}

// —— 外观（仅当前窗口，不压暗背景） ——

/**
 * 外观弹层：调整当前窗口的正文字号（10–24 pt 离散刻度）、排版 / 源码、页面宽度（标准 / 宽幅）与窗口外观（毛玻璃 / 浅色 / 深色）；
 * 窗口外观同时联动当前窗口内的笔记、无限画布与全窗外围 Chrome（左侧 Subwindow、右侧 AI 侧栏、顶栏、底栏三岛与弹层本身），
 * 并自动写回 `.fuan/settings.json`（同步更新 `theme` 与 `canvasTheme`）供新开窗口与下次启动恢复（不覆盖其他已开窗口）。
 *
 * 矩阵模式彩蛋：长按「源码」1.2 秒（前 0.3 秒静默），`</>` 渐隐、发绿光的白兔渐现，
 * 满 1.2 秒收起弹层并召出红蓝药丸，不切换源码模式。
 */
@Composable
private fun DisplayPanel(
    display: NoteDisplayState,
    palette: WindowChromePalette,
    onUpdateDisplay: ((NoteDisplayState) -> NoteDisplayState) -> Unit,
    pills: MatrixPillState?,
    width: Dp,
    onDismiss: () -> Unit,
) {
    val size = display.bodyFontSize
    val theme = display.effectiveTheme

    ToolbarPopoverFrame(
        title = "外观",
        subtitle = "当前窗口生效，新窗口沿用",
        width = width,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭外观",
    ) {
        // —— 正文字号 ——
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "正文字号",
                    style = PicoTheme.typography.titleSmall,
                    color = palette.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "$size",
                    style = PicoTheme.typography.labelLarge,
                    color = palette.secondary,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val canDecrease = size > EditorTypography.MIN
                IconButton(
                    onClick = { onUpdateDisplay { it.withBodyFontSize(it.bodyFontSize - EditorTypography.STEP) } },
                    enabled = canDecrease,
                    size = IconButtonDefaults.Small,
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = palette.controlFill,
                        contentColor = if (canDecrease) palette.primary else palette.disabled,
                    ),
                    modifier = Modifier.semantics { contentDescription = "减小字号" },
                ) {
                    Icon(
                        PicoIcons.Outlined.Minus,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (canDecrease) palette.primary else palette.disabled,
                    )
                }
                SegmentSlider(
                    initialStep = display.fontStep,
                    segmentCount = NoteDisplayState.FONT_STEP_COUNT,
                    onStepChange = { step -> onUpdateDisplay { it.withFontStep(step) } },
                    colors = if (palette.isPaper) {
                        SliderDefaults.sliderColors(
                            trackColor = palette.sliderTrack,
                            progressColor = palette.sliderProgress,
                            progressHighColor = palette.sliderProgress,
                            thumbColor = palette.sliderThumb,
                            thumbHighColor = palette.sliderThumb,
                            segmentDotColor = palette.sliderDot,
                        )
                    } else {
                        SliderDefaults.sliderColors()
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "正文字号" },
                )
                val canIncrease = size < EditorTypography.MAX
                IconButton(
                    onClick = { onUpdateDisplay { it.withBodyFontSize(it.bodyFontSize + EditorTypography.STEP) } },
                    enabled = canIncrease,
                    size = IconButtonDefaults.Small,
                    shape = CircleShape,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = palette.controlFill,
                        contentColor = if (canIncrease) palette.primary else palette.disabled,
                    ),
                    modifier = Modifier.semantics { contentDescription = "增大字号" },
                ) {
                    Icon(
                        PicoIcons.Outlined.Plus,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (canIncrease) palette.primary else palette.disabled,
                    )
                }
            }
        }

        HorizontalDivider(color = palette.divider)

        // —— 正文显示（排版 / 源码 + 长按「源码」白兔彩蛋） ——
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "正文显示",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
            )
            DisplayModeSegment(
                sourceMode = display.sourceMode,
                palette = palette,
                pills = pills,
                onSelectSource = { enabled -> onUpdateDisplay { it.withSourceMode(enabled) } },
                onDismiss = onDismiss,
            )
        }

        HorizontalDivider(color = palette.divider)

        // —— 页面宽度（标准 / 宽幅，高度恒定） ——
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "页面宽度",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
            )
            val widths = NoteDisplayState.PAGE_WIDTHS
            ThemedSegments(
                labels = widths.map { it.label },
                selected = widths.indexOf(display.pageWidth).coerceAtLeast(0),
                palette = palette,
                onSelect = { i -> onUpdateDisplay { it.withPageWidth(widths[i]) } },
            )
        }

        HorizontalDivider(color = palette.divider)

        // —— 窗口外观（毛玻璃 / 浅色 / 深色三选一，单行直达且高度恒定） ——
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "窗口外观",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
            )
            AppearanceThemeSegments(
                selectedTheme = theme,
                palette = palette,
                onSelect = { next -> onUpdateDisplay { it.withTheme(next) } },
            )
        }
    }
}

@Composable
private fun DisplayModeSegment(
    sourceMode: Boolean,
    palette: WindowChromePalette,
    pills: MatrixPillState?,
    onSelectSource: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var charge by remember(pills) { mutableStateOf(0f) }
    var triggeredAt by remember(pills) { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()

    fun triggerMatrix() {
        triggeredAt = System.currentTimeMillis()
        onDismiss()
        pills?.show()
    }

    val regular = SegmentControlDefaults.Regular
    val itemColors = segmentItemColors(palette)
    SegmentControl(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = if (palette.isPaper) palette.segmentTrack else SegmentControlDefaults.backgroundColor,
        cornerRadius = regular.containerCornerRadius(),
    ) {
        val formattedColor = segmentContentColor(!sourceMode, palette)
        SegmentItem(
            selected = !sourceMode,
            onClick = { onSelectSource(false) },
            textStyle = regular.textStyle(),
            colors = itemColors,
            contentPadding = regular.itemContentPadding(),
            modifier = Modifier.weight(1f).semantics { contentDescription = "排版" },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(FuanIcons.FormattedView, contentDescription = null, modifier = Modifier.size(16.dp), tint = formattedColor)
                    Text("排版", maxLines = 1, color = formattedColor)
                }
            },
        )
        val sourceColor = segmentContentColor(sourceMode, palette)
        SegmentItem(
            selected = sourceMode,
            onClick = {
                if (System.currentTimeMillis() - triggeredAt >= 500L) {
                    onSelectSource(true)
                }
            },
            textStyle = regular.textStyle(),
            colors = itemColors,
            contentPadding = regular.itemContentPadding(),
            modifier = Modifier
                .weight(1f)
                .then(
                    if (pills != null) {
                        Modifier.pointerInput(pills) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var released = false
                                val started = System.currentTimeMillis()
                                val animation = scope.launch {
                                    delay(300)
                                    while (true) {
                                        charge = ((System.currentTimeMillis() - started - 300) / 900f).coerceIn(0f, 1f)
                                        delay(16)
                                    }
                                }
                                try {
                                    withTimeoutOrNull(1200L) {
                                        waitForUpOrCancellation(pass = PointerEventPass.Initial)
                                        released = true
                                    }
                                    if (!released) triggerMatrix()
                                } finally {
                                    animation.cancel()
                                    charge = 0f
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    contentDescription = "源码"
                    if (pills != null) {
                        customActions = listOf(CustomAccessibilityAction("红色药丸") { triggerMatrix(); true })
                    }
                },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SourceEasterEggIcon(charge, sourceColor)
                    Text("源码", maxLines = 1, color = sourceColor)
                }
            },
        )
    }
}

/** 平时为克制的 `</>` 源码符号；长按 0.3–1.2 秒蓄力时渐隐并浮现带矩阵微光的白兔。 */
@Composable
private fun SourceEasterEggIcon(charge: Float, baseTint: Color) {
    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
        if (charge > 0f) {
            Canvas(Modifier.size(22.dp).vibrantEffect(Vibrant.None)) {
                drawCircle(
                    color = NotePopoverTokens.MatrixGreen.copy(alpha = 0.34f * charge),
                    radius = size.minDimension / 2f * (0.75f + 0.35f * charge),
                )
            }
            val codeAlpha = (1f - charge * 1.45f).coerceIn(0f, 1f)
            if (codeAlpha > 0.01f) {
                Icon(
                    FuanIcons.SourceCode,
                    contentDescription = null,
                    tint = baseTint,
                    modifier = Modifier.size(16.dp).graphicsLayer {
                        alpha = codeAlpha
                        val s = 1f - 0.14f * charge
                        scaleX = s
                        scaleY = s
                    },
                )
            }
            val rabbitAlpha = ((charge - 0.15f) / 0.85f).coerceIn(0f, 1f)
            val rabbitTint = lerp(
                NotePopoverTokens.MatrixGreen,
                Color.White,
                ((charge - 0.65f) / 0.35f).coerceIn(0f, 1f),
            )
            Icon(
                FuanIcons.WhiteRabbit,
                contentDescription = null,
                tint = rabbitTint,
                modifier = Modifier
                    .size(17.dp)
                    .vibrantEffect(Vibrant.None)
                    .graphicsLayer {
                        alpha = rabbitAlpha
                        val s = 0.85f + 0.28f * charge
                        scaleX = s
                        scaleY = s
                    },
            )
        } else {
            Icon(FuanIcons.SourceCode, contentDescription = null, modifier = Modifier.size(16.dp), tint = baseTint)
        }
    }
}

@Composable
private fun segmentItemColors(palette: WindowChromePalette, enabled: Boolean = true) =
    if (palette.isPaper) {
        SegmentControlDefaults.colors(
            itemBackgroundColor = Color.Transparent,
            itemContentColor = if (enabled) palette.segmentUnselectedText else palette.disabled,
            selectedItemBackgroundColor = if (enabled) palette.segmentSelectedFill else palette.segmentSelectedFill.copy(alpha = 0.4f),
            selectedItemContentColor = if (enabled) palette.segmentSelectedText else palette.disabled,
        )
    } else if (!enabled) {
        SegmentControlDefaults.colors(
            itemBackgroundColor = Color.Transparent,
            itemContentColor = palette.disabled,
            selectedItemBackgroundColor = Color.White.copy(alpha = 0.12f),
            selectedItemContentColor = palette.disabled,
        )
    } else {
        SegmentControlDefaults.colors()
    }

private fun segmentContentColor(selected: Boolean, palette: WindowChromePalette, enabled: Boolean = true): Color =
    when {
        !enabled -> palette.disabled
        selected -> palette.segmentSelectedText
        else -> palette.segmentUnselectedText
    }

@Composable
internal fun ThemedSegments(
    labels: List<String>,
    selected: Int,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    val regular = SegmentControlDefaults.Regular
    val itemColors = segmentItemColors(palette, enabled)
    SegmentControl(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = if (palette.isPaper) palette.segmentTrack else SegmentControlDefaults.backgroundColor,
        cornerRadius = regular.containerCornerRadius(),
    ) {
        labels.forEachIndexed { i, label ->
            val active = i == selected
            val color = segmentContentColor(active, palette, enabled)
            SegmentItem(
                selected = active,
                onClick = { if (enabled) onSelect(i) },
                textStyle = regular.textStyle(),
                colors = itemColors,
                contentPadding = regular.itemContentPadding(),
                modifier = Modifier.weight(1f).semantics { contentDescription = label },
                title = { Text(label, maxLines = 1, color = color) },
            )
        }
    }
}

/** 笔记与画布「外观」弹层共用的三档外观分段控件（名称与顺序同源于 [NoteDisplayState.APPEARANCE_THEMES]）。 */
@Composable
internal fun AppearanceThemeSegments(
    selectedTheme: NoteTheme,
    palette: WindowChromePalette,
    onSelect: (NoteTheme) -> Unit,
) {
    val themes = NoteDisplayState.APPEARANCE_THEMES
    ThemedSegments(
        labels = themes.map { it.appearanceLabel },
        selected = themes.indexOf(selectedTheme).coerceAtLeast(0),
        palette = palette,
        onSelect = { i -> onSelect(themes[i]) },
    )
}

// —— 反链 ——

@Composable
private fun BacklinksPanel(
    page: PageState,
    path: String,
    width: Dp,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
) {
    val index = page.repo.index
    val backlinks = remember(index, path) { index.backlinks(path) }
    val targetTitle = remember(path) { VaultPaths.title(path) }
    val listState = rememberLazyListState()
    val highlightColor = palette.accentLink
    val snippetColor = if (palette.isPaper) palette.secondary else FuanColors.DarkInk.copy(alpha = 0.68f)

    ToolbarPopoverFrame(
        title = "反链",
        badge = if (backlinks.isEmpty()) null else "${backlinks.size}",
        width = width,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭反链",
    ) {
        if (backlinks.isEmpty()) {
            PopoverEmptyState(LinkIcon, "没有其他笔记引用本文", palette = palette)
        } else {
            Box(Modifier.fillMaxWidth().heightIn(max = NotePopoverTokens.BacklinksMaxListHeight)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(backlinks) { backlink ->
                        val sourceTitle = VaultPaths.title(backlink.sourcePath)
                        val folder = VaultPaths.parent(backlink.sourcePath)
                        val formatted = remember(backlink.snippet, targetTitle) {
                            BacklinkSnippetFormatter.format(backlink.snippet, targetTitle)
                        }
                        val annotated = remember(formatted, highlightColor) {
                            buildAnnotatedString {
                                append(formatted.text)
                                formatted.highlights.forEach { range ->
                                    addStyle(
                                        SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold),
                                        start = range.first.coerceIn(0, formatted.text.length),
                                        end = (range.last + 1).coerceIn(0, formatted.text.length),
                                    )
                                }
                            }
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.cardFill)
                                .spatialHoverEffect()
                                .semantics { contentDescription = sourceTitle }
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    val indexedText = index.notes[backlink.sourcePath]?.text
                                    page.open(backlink.sourcePath, sourceOffset = { text ->
                                        backlink.offset.takeIf { text == indexedText }
                                    })
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    FileKind.NOTE.icon(),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = palette.secondary,
                                )
                                Text(
                                    sourceTitle,
                                    style = PicoTheme.typography.titleSmall,
                                    color = palette.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (folder.isNotEmpty()) {
                                    Text(
                                        folder,
                                        style = PicoTheme.typography.bodySmall,
                                        color = palette.tertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (annotated.isNotEmpty()) {
                                Text(
                                    annotated,
                                    style = PicoTheme.typography.bodySmall,
                                    color = snippetColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.vibrantEffect(Vibrant.None),
                                )
                            }
                        }
                    }
                }
                ScrollIndicator(state = listState)
            }
        }
    }
}

// —— 插入（笔记链接 / 图片 + 从相册导入 / 从文件导入） ——

/**
 * 插入弹层：「笔记链接 | 图片」：
 * - 笔记链接：原生 `SearchField` +「已打开的标签 / 最近笔记」分组卡片；
 * - 图片：顶部并排「从相册导入」「从文件导入」独立窗口选图（自动拷贝至 `附件/` 并一次插入记为一步撤销），
 *   下方为原生 `SearchField` + 3 列方形缩略图网格。
 */
@Composable
private fun InsertPanel(
    page: PageState,
    ctrl: EditorController,
    preferredPaths: List<String>,
    width: Dp,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
    onInsert: (String) -> Unit,
    onCapture: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    val index = page.repo.index
    val q = query.trim()

    val searchColors = if (palette.isPaper) {
        SearchFieldDefaults.searchFieldColors(
            textColor = palette.primary,
            backgroundColor = palette.fieldBackground,
            focusedColor = palette.fieldFocused,
            placeholderColor = palette.tertiary,
        )
    } else {
        SearchFieldDefaults.searchFieldColors()
    }

    ToolbarPopoverFrame(
        title = "插入",
        width = width,
        palette = palette,
        onDismiss = onDismiss,
        closeDescription = "关闭插入",
    ) {
        ThemedSegments(listOf("笔记链接", "图片"), tab, palette) { next ->
            if (next != tab) {
                tab = next
                query = ""
            }
        }

        if (tab == 1) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ImportSourceButton(
                    icon = FuanIcons.Camera,
                    label = "拍照",
                    containerColor = palette.activePillFill,
                    contentColor = palette.activePillContent,
                    modifier = Modifier.weight(1f),
                ) {
                    onDismiss()
                    onCapture()
                }
                ImportSourceButton(
                    icon = PicoIcons.Outlined.PictureDouble,
                    label = "相册",
                    containerColor = palette.controlFill,
                    contentColor = palette.primary,
                    modifier = Modifier.weight(1f),
                ) {
                    onDismiss()
                    NoteMediaImport.importImages(context, scope, page, ctrl, PickerKind.PHOTOS)
                }
                ImportSourceButton(
                    icon = PicoIcons.Outlined.Folder,
                    label = "文件",
                    containerColor = palette.controlFill,
                    contentColor = palette.primary,
                    modifier = Modifier.weight(1f),
                ) {
                    onDismiss()
                    NoteMediaImport.importImages(context, scope, page, ctrl, PickerKind.FILES)
                }
            }
        }

        SearchField(
            value = query,
            onValueChange = { query = it },
            onSearch = {},
            colors = searchColors,
            leadingContent = {
                Icon(
                    PicoIcons.Outlined.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = palette.tertiary,
                )
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索要插入的内容" },
            placeholder = { Text(if (tab == 0) "搜索笔记" else "搜索仓库图片", color = palette.tertiary) },
        )

        val listHeight = if (tab == 0) NotePopoverTokens.InsertNotesHeight else NotePopoverTokens.InsertImagesHeight
        Box(Modifier.fillMaxWidth().height(listHeight)) {
            if (tab == 0) {
                val openNotes = remember(preferredPaths, page.currentPath) {
                    preferredPaths.filter { it != page.currentPath && FileKind.of(it) == FileKind.NOTE }.distinct()
                }
                val recentNotes = remember(index, openNotes, page.currentPath) {
                    val excluded = openNotes.toSet()
                    index.recentNotes(40)
                        .map { it.path }
                        .filter { it != page.currentPath && it !in excluded && FileKind.of(it) == FileKind.NOTE }
                }
                val searchMatches = remember(index, q, page.currentPath) {
                    if (q.isEmpty()) emptyList()
                    else index.notes.keys
                        .filter { it != page.currentPath && FileKind.of(it) == FileKind.NOTE && VaultPaths.title(it).contains(q, ignoreCase = true) }
                        .sortedBy { VaultPaths.title(it) }
                }
                val empty = if (q.isEmpty()) openNotes.isEmpty() && recentNotes.isEmpty() else searchMatches.isEmpty()
                if (empty) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PopoverEmptyState(
                            icon = FileKind.NOTE.icon(),
                            message = if (q.isEmpty()) "仓库里还没有其他笔记" else "没有匹配的笔记",
                            palette = palette,
                        )
                    }
                } else {
                    val listState = rememberLazyListState()
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (q.isEmpty()) {
                            if (openNotes.isNotEmpty()) {
                                item(key = "hdr:open") { InsertSectionHeader("已打开的标签", palette) }
                                items(openNotes, key = { "open:$it" }) { notePath ->
                                    InsertNoteRow(notePath, palette) { onInsert("[[${VaultPaths.title(notePath)}]]") }
                                }
                            }
                            if (recentNotes.isNotEmpty()) {
                                item(key = "hdr:recent") {
                                    InsertSectionHeader("最近笔记", palette, topPadding = if (openNotes.isNotEmpty()) 6.dp else 0.dp)
                                }
                                items(recentNotes, key = { "recent:$it" }) { notePath ->
                                    InsertNoteRow(notePath, palette) { onInsert("[[${VaultPaths.title(notePath)}]]") }
                                }
                            }
                        } else {
                            items(searchMatches, key = { "hit:$it" }) { notePath ->
                                InsertNoteRow(notePath, palette) { onInsert("[[${VaultPaths.title(notePath)}]]") }
                            }
                        }
                    }
                    ScrollIndicator(state = listState)
                }
            } else {
                val images = remember(index, q) {
                    index.filesOf(FileKind.IMAGE)
                        .map { it.path }
                        .filter { q.isEmpty() || VaultPaths.fileName(it).contains(q, ignoreCase = true) }
                }
                if (images.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PopoverEmptyState(
                            icon = FileKind.IMAGE.icon(),
                            message = if (q.isEmpty()) "仓库里还没有图片" else "没有匹配的图片",
                            hint = if (q.isEmpty()) "可点上方「拍照」「相册」或「文件」" else null,
                            palette = palette,
                        )
                    }
                } else {
                    val gridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(images, key = { it }) { imagePath ->
                            InsertImageCard(page, imagePath, palette) {
                                onInsert("![[${VaultPaths.fileName(imagePath)}]]")
                            }
                        }
                    }
                    ScrollIndicator(state = gridState)
                }
            }
        }
    }
}

@Composable
private fun ImportSourceButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        size = ButtonDefaults.Regular,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = containerColor, contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = modifier.semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = contentColor)
        Spacer(Modifier.width(4.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = contentColor)
    }
}

@Composable
private fun InsertSectionHeader(title: String, palette: WindowChromePalette, topPadding: Dp = 0.dp) {
    Text(
        title,
        style = PicoTheme.typography.labelMedium,
        color = palette.tertiary,
        modifier = Modifier.padding(start = 4.dp, top = topPadding, bottom = 2.dp),
    )
}

@Composable
private fun InsertNoteRow(notePath: String, palette: WindowChromePalette, onClick: () -> Unit) {
    val title = VaultPaths.title(notePath)
    val folder = VaultPaths.parent(notePath)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.cardFill)
            .spatialHoverEffect()
            .semantics { contentDescription = VaultPaths.fileName(notePath) }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            FileKind.NOTE.icon(),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = palette.secondary,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (folder.isNotEmpty()) {
                Text(
                    folder,
                    style = PicoTheme.typography.bodySmall,
                    color = palette.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun InsertImageCard(
    page: PageState,
    imagePath: String,
    palette: WindowChromePalette,
    onClick: () -> Unit,
) {
    val fileName = VaultPaths.fileName(imagePath)
    val bitmap by produceState<ImageBitmap?>(null, imagePath) {
        value = loadBitmap(page.repo.files.file(imagePath), 240)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.cardFill)
            .spatialHoverEffect()
            .semantics { contentDescription = fileName }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(9.dp))
                .background(palette.controlFill),
            contentAlignment = Alignment.Center,
        ) {
            val img = bitmap
            if (img != null) {
                Image(
                    img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    FileKind.IMAGE.icon(),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = palette.tertiary,
                )
            }
        }
        Text(
            fileName,
            style = PicoTheme.typography.bodySmall,
            color = palette.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PopoverEmptyState(
    icon: ImageVector,
    message: String,
    palette: WindowChromePalette,
    hint: String? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = palette.tertiary,
        )
        Text(
            message,
            style = PicoTheme.typography.bodyMedium,
            color = palette.secondary,
            textAlign = TextAlign.Center,
        )
        if (!hint.isNullOrEmpty()) {
            Text(
                hint,
                style = PicoTheme.typography.bodySmall,
                color = palette.tertiary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
