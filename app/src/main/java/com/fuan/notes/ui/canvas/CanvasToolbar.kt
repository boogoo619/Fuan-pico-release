package com.fuan.notes.ui.canvas

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.tabletopStrokes
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.CanvasDrawPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.CenterMicIsland
import com.fuan.notes.ui.common.CenteredThreeIslands
import com.fuan.notes.ui.common.FloatingToolbarAugment
import com.fuan.notes.ui.common.FloatingToolbarIsland
import com.fuan.notes.ui.common.FloatingToolbarTokens
import com.fuan.notes.ui.common.loadBitmap
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.note.AppearanceThemeSegments
import com.fuan.notes.ui.note.BarButton
import com.fuan.notes.ui.note.PopoverAbove
import com.fuan.notes.ui.note.PopoverToggle
import com.fuan.notes.ui.note.ToolbarPopoverFrame
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.starfield.StarIcons
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.SearchFieldDefaults
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import com.pico.spatial.ui.design.ToggleIconButton
import com.pico.spatial.ui.design.ToggleIconButtonDefaults
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.design.icons.outlined.Folder
import com.pico.spatial.ui.design.icons.outlined.Picture
import com.pico.spatial.ui.design.icons.outlined.PictureDouble
import com.pico.spatial.ui.design.icons.outlined.Search
import com.pico.spatial.ui.design.icons.outlined.Text as TextIcon
import com.pico.spatial.ui.design.icons.outlined.ZoomIn
import com.pico.spatial.ui.design.icons.outlined.ZoomOut
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlin.math.roundToInt

/**
 * 画布底栏（三段式同心悬浮胶囊岛，与笔记底栏视觉体系一致）：
 * - 左岛（便签、文本、笔记、图片、绘制）/ 中央 64 × 64 AI 麦克风正圆岛 / 右岛（多选、撤销、重做 │ 视图、外观）；
 * - 进入绘制态时原地切换为与桌面沙盘共用的双岛 [CanvasDrawingToolbar]，无弹出大面板阻塞或宽度抖动；
 * - 永远居中于整个窗口宽度、中心骑跨窗口下缘（y = 0 dp）、前浮 16 dp，与顶部标签栏和画布 AI 引路光严格同轴；
 * - 窗宽放不下带文字三岛时整体切换为纯图标三岛，操作入口固定；四个面板从按钮上方 12 dp（距岛顶）弹出。
 *
 * 照片、文件选择器在独立窗口里打开（[PickerWindow]），选完的图片交回 [CanvasState.importUris]。
 */
@Composable
fun CanvasToolbar(
    state: CanvasState,
    windowWidth: Dp,
    palette: WindowChromePalette = WindowChromePalette.of(state.theme.toNoteTheme()),
    onSelectTheme: (NoteTheme) -> Unit = { theme ->
        state.repo.updateSettings { it.copy(theme = theme, canvasTheme = theme.toCanvasTheme()) }
    },
    onCapture: () -> Unit = {},
    showAi: Boolean = AiServices.isUiVisible,
) {
    val context = LocalContext.current
    val pickPhotos = {
        runCatching { PickerWindow.open(context, PickerKind.PHOTOS) { state.importUris(context, it) } }
            .onFailure { state.page.notify("无法打开照片", null, null) }
        Unit
    }
    val pickFiles = {
        runCatching { PickerWindow.open(context, PickerKind.FILES) { state.importUris(context, it) } }
            .onFailure { state.page.notify("无法打开文件", null, null) }
        Unit
    }

    val barPalette = palette.forAugmentBar()

    FloatingToolbarAugment {
        if (state.isDrawing && !state.locked) {
            CanvasDrawingToolbar(
                tool = state.drawTool,
                strokeColor = state.strokeColor,
                strokeWidth = state.strokeWidth,
                smoothing = state.strokeSmoothing,
                tone = state.tone,
                barPalette = barPalette,
                popupPalette = palette,
                editable = true,
                hasStrokes = state.doc.tabletopStrokes.isNotEmpty(),
                canUndo = state.canUndo,
                canRedo = state.canRedo,
                panMode = state.drawPanMode,
                onTogglePanMode = {
                    state.drawPanMode = !state.drawPanMode
                    state.focusCanvas()
                },
                onSelectTool = {
                    state.enterDrawMode(it, context)
                    state.focusCanvas()
                },
                onSelectColor = { CanvasDrawPrefs.setColor(context, it) },
                onSelectWidth = { CanvasDrawPrefs.setWidth(context, it) },
                onSelectSmoothing = { CanvasDrawPrefs.setSmoothing(context, it) },
                onClearStrokes = {
                    if (state.clearStrokes()) state.page.notify("已清空笔迹", "撤销") { state.undo() }
                    state.focusCanvas()
                },
                onUndo = {
                    state.undo()
                    state.focusCanvas()
                },
                onRedo = {
                    state.redo()
                    state.focusCanvas()
                },
                onExitDrawMode = {
                    state.exitDrawMode()
                    state.focusCanvas()
                },
            )
        } else {
            SubcomposeLayout { constraints ->
                val available = CanvasToolbarMetrics.availableContentWidth(this, windowWidth, constraints.maxWidth)
                val labeledWidth = subcompose(CanvasToolbarSlot.WidthProbe) {
                    CanvasToolbarControls(state, barPalette, palette, pickPhotos, pickFiles, onCapture, onSelectTheme, compact = false, measureOnly = true, showAi = showAi)
                }.single().measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)).width
                val compact = windowWidth > 0.dp && CanvasToolbarMetrics.useIconsOnly(available, labeledWidth)
                val maxWidth = if (windowWidth > 0.dp) available.coerceAtLeast(constraints.minWidth) else constraints.maxWidth
                val toolbar = subcompose(CanvasToolbarSlot.Controls) {
                    CanvasToolbarControls(state, barPalette, palette, pickPhotos, pickFiles, onCapture, onSelectTheme, compact, showAi = showAi)
                }.single().measure(constraints.copy(minWidth = 0, maxWidth = maxWidth))
                layout(toolbar.width, toolbar.height) { toolbar.place(0, 0) }
            }
        }
    }
}

private enum class CanvasToolbarSlot { WidthProbe, Controls }

@Composable
private fun CanvasToolbarControls(
    state: CanvasState,
    barPalette: WindowChromePalette,
    popupPalette: WindowChromePalette,
    pickPhotos: () -> Unit,
    pickFiles: () -> Unit,
    onCapture: () -> Unit,
    onSelectTheme: (NoteTheme) -> Unit,
    compact: Boolean,
    measureOnly: Boolean = false,
    showAi: Boolean = AiServices.isUiVisible,
) {
    val context = LocalContext.current
    // AI 运行期间不能新建（canvas-ai.md 第 5 节）；视图、外观、选择模式照常
    val editable = !state.locked
    CenteredThreeIslands(
        left = {
            FloatingToolbarIsland(barPalette) {
                CanvasCommand(FuanIcons.Sticky, "便签", compact, barPalette, editable) { state.addText(CanvasItemKind.STICKY) }
                CanvasCommand(PicoIcons.Outlined.TextIcon, "文本", compact, barPalette, editable) { state.addText(CanvasItemKind.LABEL) }
                PanelButton(state, CanvasPanel.NOTE, PicoIcons.Outlined.Article, "笔记", compact, barPalette, popupPalette, measureOnly, editable) { NotePanel(state, popupPalette) }
                PanelButton(state, CanvasPanel.IMAGE, PicoIcons.Outlined.Picture, "图片", compact, barPalette, popupPalette, measureOnly, editable) { ImagePanel(state, popupPalette, pickPhotos, pickFiles, onCapture) }
                CanvasCommand(PicoIcons.Outlined.Edit, "绘制", compact, barPalette, editable) {
                    state.enterDrawMode(state.lastDrawTool, context)
                }
            }
        },
        center = if (showAi) ({ CenterMicIsland(barPalette) { CanvasMicButton(state, barPalette) } }) else null,
        right = {
            FloatingToolbarIsland(barPalette) {
                MultiSelectButton(state, compact, barPalette)
                CanvasCommand(FuanIcons.Undo, "撤销", compact, barPalette, state.canUndo, alwaysIcon = true) {
                    state.undo()
                    state.focusCanvas()
                }
                CanvasCommand(FuanIcons.Redo, "重做", compact, barPalette, state.canRedo, alwaysIcon = true) {
                    state.redo()
                    state.focusCanvas()
                }
                IslandDivider(barPalette)
                PanelButton(state, CanvasPanel.VIEW, PicoIcons.Outlined.ZoomIn, "视图", compact, barPalette, popupPalette, measureOnly) { ViewPanel(state, popupPalette) }
                PanelButton(state, CanvasPanel.APPEARANCE, FuanIcons.Appearance, "外观", compact, barPalette, popupPalette, measureOnly) { AppearancePanel(state, popupPalette, onSelectTheme) }
            }
        },
    )
}

@Composable
private fun CanvasCommand(
    icon: ImageVector,
    title: String,
    compact: Boolean,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    alwaysIcon: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val container = if (active) palette.activePillFill else Color.Transparent
    val foreground = when {
        !enabled -> palette.disabled
        active -> palette.activePillContent
        else -> palette.primary
    }
    val modifier = Modifier.semantics { contentDescription = title }
    if (compact || alwaysIcon) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            size = IconButtonDefaults.iconButtonSize(FloatingToolbarTokens.ActionHeight),
            shape = CircleShape,
            colors = IconButtonDefaults.iconButtonColors(containerColor = container, contentColor = foreground),
            modifier = modifier,
        ) { Icon(icon, null, Modifier.size(FloatingToolbarTokens.IconSize)) }
        return
    }
    // 图标与文字放进 Button 默认内容槽，避免 leadingIcon 强制撑宽到 104 dp，与笔记底栏一致。
    Button(
        onClick = onClick,
        enabled = enabled,
        size = ButtonDefaults.Regular,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = foreground),
        contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
        modifier = modifier,
    ) {
        Icon(icon, null, Modifier.size(FloatingToolbarTokens.LabelIconSize))
        Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
        Text(title, maxLines = 1)
    }
}

@Composable
private fun MultiSelectButton(state: CanvasState, compact: Boolean, palette: WindowChromePalette) {
    val checked = state.isSelecting
    val onChange: (Boolean) -> Unit = {
        state.toggleSelecting()
        state.focusCanvas()
    }
    val modifier = Modifier
        .then(if (checked) Modifier.vibrantEffect(Vibrant.None) else Modifier)
        .semantics { contentDescription = "多选" }
    val colors = ToggleButtonDefaults.toggleButtonColors(
        checkedContainerColor = PicoTheme.colorScheme.interaction,
        checkedContentColor = PicoTheme.colorScheme.labelPrimaryLight,
        uncheckedContainerColor = Color.Transparent,
        uncheckedContentColor = palette.primary,
    )
    if (compact) {
        ToggleIconButton(
            checked = checked,
            onCheckedChange = onChange,
            size = ToggleIconButtonDefaults.toggleIconButtonSize(FloatingToolbarTokens.ActionHeight),
            shape = CircleShape,
            colors = colors,
            modifier = modifier,
        ) { Icon(FuanIcons.MultiSelect, null, Modifier.size(FloatingToolbarTokens.IconSize)) }
    } else {
        ToggleButton(
            checked = checked,
            onCheckedChange = onChange,
            // SpatialUI 6.3.4 的 ToggleButtonDefaults.Regular 实际误指向 ButtonDefaults.Min（32 dp + 小号字），
            // 显式传 ButtonDefaults.Regular 才能与其他底栏按钮保持完全一致的 48 dp 胶囊高度与字号。
            size = ButtonDefaults.Regular,
            shape = CircleShape,
            colors = colors,
            contentPadding = PaddingValues(horizontal = FloatingToolbarTokens.LabelHorizontalPadding),
            modifier = modifier,
        ) {
            Icon(FuanIcons.MultiSelect, null, Modifier.size(FloatingToolbarTokens.LabelIconSize))
            Spacer(Modifier.width(FloatingToolbarTokens.LabelIconGap))
            Text("多选", maxLines = 1)
        }
    }
}

/**
 * 麦克风（canvas-ai.md 第 2 节）：独立置于中央 64 × 64 dp 正圆岛内（与笔记底栏同款 48 dp 强调圆钮）。
 * 三态：空闲麦克风 → 录音中蓝底发送（点击提交）→ 识别/运行中红底停止（点击中断）。
 * 空闲态长按或右键直接唤出单行文字指令胶囊（即使仅配大模型未配语音也可打开）；语音服务没配齐时单击提示去设置。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CanvasMicButton(state: CanvasState, palette: WindowChromePalette) {
    val ai = state.ai
    val listening = ai?.isListening == true
    val busy = ai?.isBusy == true
    val available = ai?.isAvailable == true
    val idle = ai != null && !busy && !listening
    val container = when {
        listening -> PicoTheme.colorScheme.interaction
        busy -> PicoTheme.colorScheme.error
        available -> palette.micIdleContainer
        else -> palette.micDisabledContainer
    }
    val content = when {
        listening || busy -> PicoTheme.colorScheme.labelPrimaryLight
        available -> palette.micIdleContent
        else -> palette.micDisabledContent
    }
    val label = when {
        listening -> "发送语音"
        busy -> "停止"
        !available -> "语音（未配置 AI 服务）"
        else -> "语音"
    }
    Box(
        Modifier
            .size(FloatingToolbarTokens.ActionHeight)
            .clip(CircleShape)
            .background(container, CircleShape)
            .vibrantEffect(Vibrant.None)
            .spatialHoverEffect()
            .semantics {
                contentDescription = label
                if (idle) onLongClick(label = "输入 AI 文字指令") { ai?.commandBarOpen = true; true }
            }
            .onSecondaryClick { if (idle) ai?.commandBarOpen = true }
            .combinedClickable(
                onClick = {
                    if (available || busy) ai?.press()
                    else state.page.notify("在设置 → AI 服务中配置", null, null)
                },
                onLongClick = if (idle) ({ ai?.commandBarOpen = true }) else null,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when {
                listening -> StarIcons.Send
                busy -> StarIcons.Close
                else -> StarIcons.Mic
            },
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(FloatingToolbarTokens.MicIconSize),
        )
    }
}

@Composable
private fun IslandDivider(palette: WindowChromePalette) {
    VerticalDivider(
        Modifier
            .height(CanvasToolbarMetrics.DividerHeight)
            .padding(horizontal = CanvasToolbarMetrics.DividerHorizontalPadding),
        color = palette.divider,
    )
}

/** 面板按钮：面板从按钮上方弹出，底部距 64 dp 玻璃岛顶缘恒定留出 12 dp 空隙。 */
@Composable
private fun PanelButton(
    state: CanvasState,
    panel: CanvasPanel,
    icon: ImageVector,
    title: String,
    compact: Boolean,
    barPalette: WindowChromePalette,
    popupPalette: WindowChromePalette,
    measureOnly: Boolean,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val active = state.panel == panel
    if (measureOnly) {
        CanvasCommand(icon, title, compact, barPalette, enabled, active = active) {}
        return
    }
    PopoverAbove(
        open = active,
        onDismiss = { if (state.panel == panel) state.panel = null },
        gap = FloatingToolbarTokens.PopupAboveButtonGap,
        toggleKey = panel,
        palette = popupPalette,
        anchor = {
            CanvasCommand(icon, title, compact, barPalette, enabled, active = active) {
                if (!PopoverToggle.justDismissed(panel)) {
                    state.finishEditing()
                    state.panel = if (state.panel == panel) null else panel
                }
            }
        },
    ) { content() }
}

// —— 视图面板 ——

/** 缩小 · 百分比（点回 100%）· 放大 · 适应全部 · 桌面沙盘。连点不收起。 */
@Composable
private fun ViewPanel(state: CanvasState, palette: WindowChromePalette) {
    val navigator = LocalSpatialNavigator.current
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BarButton(PicoIcons.Outlined.ZoomOut, "缩小", contentColor = palette.primary) { state.zoomBy(1 / 1.25); state.focusCanvas() }
        val percent = "${(state.view.zoom * 100).roundToInt()}%"
        Button(
            onClick = { state.resetZoom(); state.focusCanvas() },
            colors = ButtonDefaults.buttonColors(containerColor = palette.controlFill, contentColor = palette.primary),
            modifier = Modifier.width(96.dp).semantics { contentDescription = "缩放 $percent，点按回到 100%" },
        ) {
            Text(percent, color = palette.primary)
        }
        BarButton(PicoIcons.Outlined.ZoomIn, "放大", contentColor = palette.primary) { state.zoomBy(1.25); state.focusCanvas() }
        VerticalDivider(Modifier.height(30.dp), color = palette.divider)
        BarButton(FuanIcons.FitAll, "适应全部", contentColor = palette.primary) { state.fitAll(); state.focusCanvas() }
        VerticalDivider(Modifier.height(30.dp), color = palette.divider)
        Button(
            onClick = {
                state.panel = null
                state.repo.flushAll()
                Fuan.openTabletopWindow(navigator, state.document.path)
            },
            colors = ButtonDefaults.buttonColors(containerColor = palette.controlFill, contentColor = palette.primary),
            leadingIcon = { Icon(PicoIcons.Outlined.Cube, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.primary) },
            modifier = Modifier.semantics { contentDescription = "打开桌面沙盘" },
        ) {
            Text("桌面沙盘", color = palette.primary, maxLines = 1)
        }
    }
}

// —— 外观面板 ——

/** 窗口统一外观（毛玻璃 / 浅色 / 深色）与画布专属点阵开关；切页与笔记同步且不跳变。 */
@Composable
private fun AppearancePanel(
    state: CanvasState,
    palette: WindowChromePalette,
    onSelectTheme: (NoteTheme) -> Unit,
) {
    val repo = state.repo
    ToolbarPopoverFrame(
        title = "外观",
        subtitle = "当前窗口生效，新窗口沿用",
        width = 360.dp,
        palette = palette,
        onDismiss = { if (state.panel == CanvasPanel.APPEARANCE) state.panel = null },
        closeDescription = "关闭外观",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "窗口外观",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
            )
            AppearanceThemeSegments(
                selectedTheme = state.theme.toNoteTheme(),
                palette = palette,
                onSelect = onSelectTheme,
            )
        }
        HorizontalDivider(color = palette.divider)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "点阵",
                style = PicoTheme.typography.titleSmall,
                color = palette.primary,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = repo.settings.canvasDotGrid,
                onCheckedChange = { on -> repo.updateSettings { it.copy(canvasDotGrid = on) } },
                modifier = Modifier.semantics { contentDescription = "点阵" },
            )
        }
    }
}

// —— 笔记面板 ——

/**
 * 搜索框加列表，最近打开的在前。单击即加入；已在画布里的带 ✓，仍可再次加入。
 * 剪贴板里只有文字时，顶部多一行「粘贴」。
 */
@Composable
private fun NotePanel(state: CanvasState, palette: WindowChromePalette) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val index = state.repo.index
    val doc = state.doc
    val q = query.trim()
    val notes = remember(index, q) {
        if (q.isEmpty()) index.recentNotes(60).map { it.path }
        else index.notes.values.filter { it.title.contains(q, ignoreCase = true) }
            .sortedWith(compareBy({ it.title.length }, { it.path })).take(60).map { it.path }
    }
    val pasteText = remember { CanvasImport.clipHasOnlyText(context) }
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
    val listState = rememberLazyListState()
    Column(Modifier.width(420.dp).height(440.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "按标题搜索笔记" },
            placeholder = { Text("按标题搜索笔记", color = palette.tertiary) },
        )
        if (pasteText) {
            PanelRow("粘贴", FuanIcons.Paste, palette) {
                state.panel = null
                state.pasteFromClipboard(context)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(notes, key = { it }) { path ->
                    val count = doc.references(path)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).spatialHoverEffect()
                            .semantics { contentDescription = VaultPaths.title(path) + if (count > 0) "（已在画布中）" else "" }
                            .clickable { state.addNote(path) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(VaultPaths.title(path), color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val folder = VaultPaths.parent(path)
                            if (folder.isNotEmpty()) {
                                Text(folder, style = PicoTheme.typography.bodySmall, color = palette.tertiary, maxLines = 1)
                            }
                        }
                        if (count > 0) Icon(FuanIcons.Check, contentDescription = "已在画布中", modifier = Modifier.size(18.dp), tint = palette.accentLink)
                    }
                }
            }
            ScrollIndicator(state = listState)
        }
        if (notes.isEmpty()) Text("没有匹配的笔记", color = palette.tertiary)
    }
}

@Composable
private fun PanelRow(label: String, icon: ImageVector, palette: WindowChromePalette, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
            .background(palette.controlFill)
            .spatialHoverEffect()
            .semantics { contentDescription = label }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = palette.primary)
        Spacer(Modifier.width(10.dp))
        Text(label, color = palette.primary)
    }
}

// —— 图片面板 ——

/** 从上到下：「粘贴」（剪贴板里有图片时）· 照片 · 文件 · 搜索框 · 仓库里图片的缩略图。 */
@Composable
private fun ImagePanel(
    state: CanvasState,
    palette: WindowChromePalette,
    pickPhotos: (() -> Unit)?,
    pickFiles: (() -> Unit)?,
    onCapture: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val index = state.repo.index
    val q = query.trim()
    val images = remember(index, q) {
        index.filesOf(FileKind.IMAGE).filter { q.isEmpty() || it.path.contains(q, ignoreCase = true) }.sortedByDescending { it.modified }.map { it.path }
    }
    val pasteImage = remember { CanvasImport.clipHasImage(context) }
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
    val gridState = rememberLazyGridState()
    Column(Modifier.width(440.dp).height(480.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SourceButton("拍照", FuanIcons.Camera, palette, Modifier.weight(1f), contentDescription = "拍照") {
                state.panel = null
                onCapture()
            }
            if (pasteImage) {
                SourceButton("粘贴", FuanIcons.Paste, palette, Modifier.weight(1f)) {
                    state.panel = null
                    state.pasteFromClipboard(context)
                }
            }
            if (pickPhotos != null) {
                SourceButton("照片", PicoIcons.Outlined.PictureDouble, palette, Modifier.weight(1f)) {
                    state.panel = null
                    pickPhotos()
                }
            }
            if (pickFiles != null) {
                SourceButton("文件", PicoIcons.Outlined.Folder, palette, Modifier.weight(1f)) {
                    state.panel = null
                    pickFiles()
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
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索仓库里的图片" },
            placeholder = { Text("搜索仓库里的图片", color = palette.tertiary) },
        )
        if (images.isEmpty()) {
            Text("仓库里没有图片", color = palette.tertiary)
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(images, key = { it }) { path -> Thumb(state, path, palette) }
                }
                ScrollIndicator(state = gridState)
            }
        }
    }
}

@Composable
private fun SourceButton(
    label: String,
    icon: ImageVector,
    palette: WindowChromePalette,
    modifier: Modifier,
    contentDescription: String = label,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = palette.controlFill, contentColor = palette.primary),
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = palette.primary) },
        modifier = modifier.semantics { this.contentDescription = contentDescription },
    ) { Text(label, maxLines = 1, color = palette.primary) }
}

@Composable
private fun Thumb(state: CanvasState, path: String, palette: WindowChromePalette) {
    val bitmap by produceState<ImageBitmap?>(null, path) { value = loadBitmap(state.repo.files.file(path), 240) }
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).spatialHoverEffect()
            .semantics { contentDescription = VaultPaths.fileName(path) }
            .clickable { state.addImage(path) }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(100.dp).clip(RoundedCornerShape(10.dp)).background(palette.controlFill)) {
            bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(100.dp)) }
        }
        Spacer(Modifier.height(4.dp))
        Text(VaultPaths.fileName(path), style = PicoTheme.typography.bodySmall, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
