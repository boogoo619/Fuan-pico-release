package com.fuan.notes.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasGroupOutlineItem
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasOutline
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasUse
import com.fuan.notes.core.canvas.fitAllBounds
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.canvas.CanvasGroupAction
import com.fuan.notes.ui.canvas.CanvasPalette
import com.fuan.notes.ui.canvas.CanvasState
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FolderIcon
import com.fuan.notes.ui.common.LinkIcon
import com.fuan.notes.ui.common.icon
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.page.PageState
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.SearchFieldDefaults
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentControlDefaults
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.containerCornerRadius
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.design.icons.outlined.FolderPlus
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.icons.outlined.Search
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.SubMenu
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.textStyle
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect

/**
 * 左侧独立 Subwindow 侧栏：第一行「资源库 | 大纲」+ 搜索；
 * 第二行是当前文件夹（返回、新建）或当前笔记标题；下面是目录列表、搜索结果或大纲；底部是纯图标「设置」、（可选）「同步」与「回收站」。
 *
 * 材质与色面随当前窗口的 [palette]（毛玻璃 / 浅色 / 深色）同步变化，纸张态关掉 glass vibrant 以免冲淡色面与深底反白字。
 */
@Composable
fun Sidebar(
    state: ShellState,
    palette: WindowChromePalette = WindowChromePalette.of(state.display.theme),
    onCapture: (folder: String) -> Unit = {},
    searchFocusTick: Int = 0,
    modifier: Modifier = Modifier,
) {
    val bar = state.sidebar
    val bg = palette.sidebarSurface ?: Color.Transparent
    val surface = Modifier
        .background(bg)
        .then(if (palette.sidebarSurface != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
    Column(
        modifier
            .fillMaxSize()
            .then(surface)
            .padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 16.dp),
    ) {
        HeaderRow(state, palette, searchFocusTick = searchFocusTick)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.alpha(if (bar.searching) 0f else 1f)) { SecondRow(state, palette, enabled = !bar.searching, onCapture = onCapture) }
        Spacer(Modifier.height(4.dp))
        when {
            bar.searching -> SearchResults(state, palette)
            bar.mode == SidebarMode.LIBRARY -> FolderList(state, palette)
            else -> Outline(state, palette)
        }
        HorizontalDivider(color = palette.divider)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderButton(FuanIcons.Gear, "设置", palette) { state.dialog = ShellDialog.Settings }
            SyncButton(state, contentColor = palette.primary)
            HeaderButton(PicoIcons.Outlined.Delete, "回收站", palette) { state.dialog = ShellDialog.Trash }
        }
    }
}

/** 头部按钮：56 dp 热区（PICO 规范），平时只显示符号。 */
@Composable
private fun HeaderButton(
    icon: ImageVector,
    label: String,
    palette: WindowChromePalette,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = if (enabled) palette.primary else palette.disabled
    IconButton(
        onClick = onClick,
        enabled = enabled,
        size = IconButtonDefaults.Small,
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = tint),
        modifier = Modifier.semantics { contentDescription = label },
    ) { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint) }
}

/** 侧栏首行主控件（「资源库 | 大纲」、搜索框与右侧操作圆钮）统一高度，与 `SegmentControlDefaults.Regular` / `SearchField` 最小高度一致。 */
private val SidebarHeaderControlHeight = 48.dp

/** 侧栏首行控件（「资源库 | 大纲」或搜索框）与右侧操作圆钮的水平间距，避免空间悬浮态外框碰撞。 */
private val SidebarHeaderGap = 12.dp

/** 侧栏首行右侧圆形操作钮（搜索 / 结束搜索）：48 dp 正圆对齐左侧胶囊高度，平时与胶囊轨道同质感，悬浮态给出清晰高亮。 */
@Composable
private fun SidebarHeaderActionButton(
    icon: ImageVector,
    label: String,
    palette: WindowChromePalette,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = if (enabled) palette.primary else palette.disabled
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    // 毛玻璃态下直接使用系统 Vibrant 色值切态，避免普通 Color 动画破坏 Vibrant 编码。
    val containerColor = when {
        !enabled -> palette.controlFill
        hovered -> when {
            !palette.isPaper -> palette.selectedRow
            palette.isDark -> Color.White.copy(alpha = 0.22f)
            else -> FuanColors.DarkInk.copy(alpha = 0.14f)
        }
        else -> palette.controlFill
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        size = IconButtonDefaults.iconButtonSize(SidebarHeaderControlHeight),
        shape = CircleShape,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = containerColor,
            contentColor = tint,
        ),
        modifier = Modifier
            .hoverable(hoverSource, enabled = enabled)
            .semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(iconSize), tint = tint)
    }
}

@Composable
private fun HeaderRow(state: ShellState, palette: WindowChromePalette, searchFocusTick: Int = 0) {
    val bar = state.sidebar
    val isPaper = palette.isPaper
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(SidebarHeaderGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bar.searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(searchFocusTick) { runCatching { focus.requestFocus() } }
            val searchColors = if (isPaper) {
                SearchFieldDefaults.searchFieldColors(
                    textColor = palette.primary,
                    backgroundColor = palette.fieldBackground,
                    focusedColor = palette.fieldFocused,
                    placeholderColor = palette.tertiary,
                )
            } else {
                SearchFieldDefaults.searchFieldColors()
            }
            SearchField(
                value = bar.query,
                onValueChange = { bar.query = it },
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
                modifier = Modifier
                    .weight(1f)
                    .height(SidebarHeaderControlHeight)
                    .focusRequester(focus)
                    .semantics { contentDescription = "搜索此仓库" },
                placeholder = { Text("搜索此仓库", color = palette.tertiary, maxLines = 1) },
            )
            SidebarHeaderActionButton(FuanIcons.Close, "结束搜索", palette) { bar.endSearch() }
        } else {
            val itemColors = if (isPaper) {
                SegmentControlDefaults.colors(
                    itemBackgroundColor = Color.Transparent,
                    itemContentColor = palette.segmentUnselectedText,
                    selectedItemBackgroundColor = palette.segmentSelectedFill,
                    selectedItemContentColor = palette.segmentSelectedText,
                )
            } else {
                SegmentControlDefaults.colors()
            }
            val regular = SegmentControlDefaults.Regular
            SegmentControl(
                modifier = Modifier.weight(1f).height(SidebarHeaderControlHeight),
                backgroundColor = if (isPaper) palette.segmentTrack else SegmentControlDefaults.backgroundColor,
                cornerRadius = regular.containerCornerRadius(),
            ) {
                SidebarMode.entries.forEach { mode ->
                    val selected = bar.mode == mode
                    SegmentItem(
                        selected = selected,
                        onClick = { bar.mode = mode },
                        textStyle = regular.textStyle(),
                        colors = itemColors,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f),
                        title = {
                            Text(
                                mode.label,
                                maxLines = 1,
                                color = if (isPaper) {
                                    if (selected) palette.segmentSelectedText else palette.segmentUnselectedText
                                } else {
                                    Color.Unspecified
                                },
                            )
                        },
                    )
                }
            }
            SidebarHeaderActionButton(PicoIcons.Outlined.Search, "搜索此仓库", palette) { bar.searching = true }
        }
    }
}

@Composable
private fun SecondRow(
    state: ShellState,
    palette: WindowChromePalette,
    enabled: Boolean,
    onCapture: (folder: String) -> Unit,
) {
    val bar = state.sidebar
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (bar.mode == SidebarMode.LIBRARY) {
            if (bar.folder.isNotEmpty()) {
                HeaderButton(FuanIcons.Back, "上一级", palette, enabled = enabled) { bar.folder = VaultPaths.parent(bar.folder) }
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Text(
                if (bar.folder.isEmpty()) state.repo.name else VaultPaths.fileName(bar.folder),
                style = PicoTheme.typography.titleMedium,
                color = palette.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            NewMenu(state, bar.folder, palette, enabled, onCapture)
        } else {
            val page = state.page
            Spacer(Modifier.width(8.dp))
            Text(
                page?.takeIf { it.isNote || it.isCanvas }?.title ?: "大纲",
                style = PicoTheme.typography.titleMedium,
                color = palette.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val canvas = page?.takeIf { it.isCanvas }?.canvas
            if (canvas != null) {
                HeaderButton(
                    icon = FuanIcons.FitAll,
                    label = "适应全部",
                    palette = palette,
                    enabled = enabled && canvas.doc.fitAllBounds() != null,
                ) {
                    page.dismissTransientViewer()
                    canvas.fitAll()
                }
            }
        }
    }
}

@Composable
private fun NewMenu(
    state: ShellState,
    folder: String,
    palette: WindowChromePalette,
    enabled: Boolean,
    onCapture: (folder: String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderButton(PicoIcons.Outlined.Plus, "新建", palette, enabled = enabled) { open = true }
        if (open) {
            val where = if (folder.isEmpty()) state.repo.name else VaultPaths.fileName(folder)
            Menu(
                onDismissRequest = { open = false },
                modifier = Modifier.widthIn(max = SubwindowGeometry.Width - 32.dp),
                positionProvider = rememberMenuPositionProvider(
                    horizontalPlacement = HorizontalPlacement.alignEnd(),
                ),
            ) {
                Text(
                    "在「$where」中新建",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Item("新建笔记", FuanIcons.Compose) { open = false; state.createNote(folder) }
                Item("新建画布", FuanIcons.CanvasGrid) { open = false; state.createCanvas(folder) }
                Item("拍照", FuanIcons.Camera) { open = false; onCapture(folder) }
                Item("新建文件夹", PicoIcons.Outlined.FolderPlus) { open = false; state.createFolder(folder) }
            }
        }
    }
}

// —— 目录 ——

/** 侧栏条目垂直间距（对齐 PICO SideNavigation 规范：透明底 + 选中/悬浮胶囊使用 4 dp 间隙）。 */
private val SidebarListItemGap = 4.dp

/** 侧栏列表首尾滚动留白，避免首尾行选中/悬浮胶囊紧顶标题行或底部分隔线。 */
private val SidebarListContentPadding = PaddingValues(vertical = 4.dp)

@Composable
private fun ColumnScope.FolderList(state: ShellState, palette: WindowChromePalette) {
    val bar = state.sidebar
    val index = state.repo.index
    val (folders, files) = remember(index, bar.folder) { index.children(bar.folder) }
    val list = rememberLazyListState()
    // 「在侧栏中显示」：滚到被高亮的文件
    LaunchedEffect(bar.highlight, bar.folder) {
        val target = bar.highlight ?: return@LaunchedEffect
        val at = files.indexOfFirst { it.path == target }
        if (at >= 0) list.animateScrollToItem(folders.size + at)
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = list,
            contentPadding = SidebarListContentPadding,
            verticalArrangement = Arrangement.spacedBy(SidebarListItemGap),
        ) {
            items(folders, key = { "d:$it" }) { folder ->
                SidebarRow(
                    icon = FolderIcon,
                    title = VaultPaths.fileName(folder),
                    selected = false,
                    palette = palette,
                    onClick = { bar.folder = folder; bar.highlight = null },
                    menu = { dismiss -> FolderMenu(state, folder, dismiss) },
                )
            }
            items(files, key = { "f:${it.path}" }) { file ->
                val current = state.page?.currentPath
                SidebarRow(
                    icon = file.kind.icon(),
                    title = state.editableName(file.path),
                    selected = file.path == current || file.path == bar.highlight,
                    palette = palette,
                    enabled = file.kind != FileKind.OTHER,
                    onClick = { bar.highlight = null; state.openFromSidebar(file.path) },
                    menu = { dismiss -> FileMenu(state, file.path, dismiss) },
                )
            }
        }
        ScrollIndicator(state = list)
    }
    if (folders.isEmpty() && files.isEmpty()) {
        Text("这个文件夹是空的", color = palette.tertiary, modifier = Modifier.padding(8.dp))
    }
}

/** 侧栏一行：单击打开，长按或辅助点击出菜单。最小高度 48 dp，圆角 14，垂直内边距 8 dp。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarRow(
    icon: ImageVector?,
    title: String,
    selected: Boolean,
    palette: WindowChromePalette,
    onClick: () -> Unit,
    enabled: Boolean = true,
    subtitle: String? = null,
    indent: Int = 0,
    bold: Boolean = false,
    menu: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
) {
    var showMenu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .then(if (selected) Modifier.background(palette.selectedRow) else Modifier)
                .spatialHoverEffect()
                .semantics {
                    contentDescription = title
                    if (menu != null) onLongClick(label = "更多操作") { showMenu = true; true }
                }
                .onSecondaryClick(enabled = menu != null) { showMenu = true }
                .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = if (menu != null) ({ showMenu = true }) else null)
                .padding(start = 8.dp + (indent * 10).dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (enabled) palette.secondary else palette.disabled,
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (bold) FontWeight.SemiBold else null,
                    color = if (enabled) palette.primary else palette.disabled,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = PicoTheme.typography.bodySmall, color = palette.secondary)
                }
            }
        }
        if (showMenu && menu != null) menu { showMenu = false }
    }
}

@Composable
private fun FileMenu(state: ShellState, path: String, dismiss: () -> Unit) {
    val kind = FileKind.of(path)
    Menu(onDismissRequest = dismiss) {
        if (kind == FileKind.NOTE || kind == FileKind.CANVAS) {
            Item("在新标签页打开", FuanIcons.NewTab) { dismiss(); state.openTab(path) }
            Item("在新窗口打开", FuanIcons.NewWindow) { dismiss(); state.repo.flushAll(); state.openWindow(path) }
            if (kind == FileKind.NOTE) {
                Item("复制双链", LinkIcon) { dismiss(); state.copyText("[[${path.removeSuffix(".md")}]]") }
            }
            HorizontalDivider()
        }
        Item("重命名", PicoIcons.Outlined.Edit) { dismiss(); state.dialog = ShellDialog.Rename(path) }
        Item("移到回收站", PicoIcons.Outlined.Delete, destructive = true) { dismiss(); state.dialog = ShellDialog.ConfirmTrash(path) }
    }
}

@Composable
private fun FolderMenu(state: ShellState, path: String, dismiss: () -> Unit) {
    Menu(onDismissRequest = dismiss) {
        Item("重命名", PicoIcons.Outlined.Edit) { dismiss(); state.dialog = ShellDialog.Rename(path) }
        Item("移到回收站", PicoIcons.Outlined.Delete, destructive = true) { dismiss(); state.dialog = ShellDialog.ConfirmTrash(path) }
    }
}

// —— 搜索 ——

private data class Hit(val path: String, val title: String, val snippet: String)

private fun searchHits(index: VaultIndex, query: String): List<Hit> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val raw = if (q.startsWith("#") && q.length > 1 && !q.contains(' ')) {
        val tag = q.drop(1)
        index.notes.values
            .filter { note -> note.parsed.tags.any { it.equals(tag, true) || it.startsWith("$tag/", true) } }
            .sortedBy { it.path }
            .map { it.path to it.parsed.tags.joinToString("  ") { t -> "#$t" } }
    } else {
        index.search(q).map { it.path to it.snippet }
    }
    // 标题重名时显示父目录
    val counts = raw.groupingBy { VaultPaths.title(it.first) }.eachCount()
    return raw.map { (path, snippet) ->
        val title = VaultPaths.title(path)
        val shown = if ((counts[title] ?: 0) > 1) "$title · ${VaultPaths.parent(path).ifEmpty { "根目录" }}" else title
        Hit(path, shown, snippet)
    }
}

@Composable
private fun ColumnScope.SearchResults(state: ShellState, palette: WindowChromePalette) {
    val index = state.repo.index
    val query = state.sidebar.query
    val hits = remember(index, query) { searchHits(index, query) }
    val list = rememberLazyListState()
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = list,
            contentPadding = SidebarListContentPadding,
            verticalArrangement = Arrangement.spacedBy(SidebarListItemGap),
        ) {
            items(hits, key = { it.path }) { hit ->
                SidebarRow(
                    icon = null,
                    title = hit.title,
                    subtitle = hit.snippet,
                    selected = state.page?.currentPath == hit.path,
                    palette = palette,
                    onClick = { state.openFromSidebar(hit.path) },
                    menu = { dismiss -> FileMenu(state, hit.path, dismiss) },
                )
            }
        }
        ScrollIndicator(state = list)
    }
    if (query.isNotBlank() && hits.isEmpty()) {
        Text("没有匹配的笔记", color = palette.tertiary, modifier = Modifier.padding(8.dp))
    }
}

// —— 大纲 ——

@Composable
private fun ColumnScope.Outline(state: ShellState, palette: WindowChromePalette) {
    val page = state.page
    when {
        page?.isCanvas == true -> CanvasGroupOutline(page, palette)
        page?.isNote == true -> NoteOutline(page, palette)
        else -> Box(Modifier.weight(1f).fillMaxWidth()) {
            Text(
                "打开笔记或画布以查看大纲",
                color = palette.tertiary,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

@Composable
private fun ColumnScope.NoteOutline(page: PageState, palette: WindowChromePalette) {
    val ctrl = page.editor
    val headings = ctrl?.doc?.text?.let { remember(it) { page.outline() } }.orEmpty()
    val list = rememberLazyListState()
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (headings.isEmpty()) {
            Text(
                "这篇笔记还没有标题",
                color = palette.tertiary,
                modifier = Modifier.padding(8.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = list,
                contentPadding = SidebarListContentPadding,
                verticalArrangement = Arrangement.spacedBy(SidebarListItemGap),
            ) {
                items(headings, key = { it.offset }) { h ->
                    SidebarRow(
                        icon = null,
                        title = h.text,
                        indent = (h.level - 1).coerceAtMost(3),
                        bold = h.level == 1,
                        selected = false,
                        palette = palette,
                        onClick = {
                            // 按标题在正文中的位置跳转，同名章节也能分别到达
                            page.dismissTransientViewer()
                            ctrl?.jumpTo = h.offset
                        },
                    )
                }
            }
            ScrollIndicator(state = list)
        }
    }
}

@Composable
private fun ColumnScope.CanvasGroupOutline(page: PageState, palette: WindowChromePalette) {
    val canvas = page.canvas
    val error = page.canvasError
    if (error != null || canvas == null) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Text(
                if (error != null) "无法读取画布大纲" else "正在打开画布…",
                color = palette.tertiary,
                modifier = Modifier.padding(8.dp),
            )
        }
        return
    }
    val groups = remember(canvas.doc) { CanvasOutline.groups(canvas.doc) }
    val activeGroupId by remember(canvas) {
        derivedStateOf {
            canvas.selectedNode?.takeIf { it.kind == CanvasItemKind.GROUP }?.id
                ?: CanvasOutline.activeGroupId(canvas.doc, canvas.view, canvas.currentBottomInset)
        }
    }
    val list = rememberLazyListState()
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (groups.isEmpty()) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("当前画布还没有群组", color = palette.secondary)
                Text(
                    "多选对象后点击「成组」，群组会显示在这里。",
                    style = PicoTheme.typography.bodySmall,
                    color = palette.tertiary,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = list,
                contentPadding = SidebarListContentPadding,
                verticalArrangement = Arrangement.spacedBy(SidebarListItemGap),
            ) {
                items(groups, key = { it.id }) { group ->
                    CanvasGroupRow(
                        canvas = canvas,
                        group = group,
                        selected = group.id == activeGroupId,
                        palette = palette,
                        onBeforeFocus = { page.dismissTransientViewer() },
                    )
                }
            }
            ScrollIndicator(state = list)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CanvasGroupRow(
    canvas: CanvasState,
    group: CanvasGroupOutlineItem,
    selected: Boolean,
    palette: WindowChromePalette,
    onBeforeFocus: () -> Unit = {},
) {
    val sidebarTone = if (palette.isDark) CanvasTone.DARK else CanvasTone.LIGHT
    val countLabel = if (group.memberCount > 0) "${group.memberCount} 项" else "空"
    val locked = canvas.locked
    var showMenu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .then(if (selected) Modifier.background(palette.selectedRow) else Modifier)
                .spatialHoverEffect()
                .semantics {
                    contentDescription = "群组：${group.label}，$countLabel"
                    if (!locked) onLongClick(label = "更多操作") { showMenu = true; true }
                }
                .onSecondaryClick(enabled = !locked) { showMenu = true }
                .combinedClickable(
                    onClick = {
                        onBeforeFocus()
                        canvas.focusGroup(group.id)
                    },
                    onLongClick = if (!locked) ({ showMenu = true }) else null,
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (group.color != null) {
                val dotColor = CanvasContrast.displayColor(group.color, CanvasUse.GRAPHIC, sidebarTone)?.let(::Color)
                    ?: palette.secondary
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .vibrantEffect(Vibrant.None)
                            .background(dotColor, CircleShape)
                            .border(0.75.dp, palette.primary.copy(alpha = 0.2f), CircleShape),
                    )
                }
            } else {
                Icon(
                    FuanIcons.Group,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = palette.secondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                group.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (group.isUntitled) palette.secondary else palette.primary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                countLabel,
                style = PicoTheme.typography.bodySmall,
                color = palette.tertiary,
                maxLines = 1,
            )
        }
        if (showMenu && !locked) {
            CanvasGroupMenu(canvas, group) { showMenu = false }
        }
    }
}

@Composable
private fun CanvasGroupMenu(
    canvas: CanvasState,
    group: CanvasGroupOutlineItem,
    dismiss: () -> Unit,
) {
    var colorOpen by remember { mutableStateOf(false) }
    Menu(onDismissRequest = dismiss) {
        Item("重命名", PicoIcons.Outlined.Edit) {
            dismiss()
            canvas.focusGroup(group.id)
            canvas.renamingGroup = group.id
        }
        MenuItem(
            title = { Text("颜色") },
            modifier = Modifier.semantics { contentDescription = "颜色" },
            onClick = { colorOpen = true },
            leadingIcon = { Icon(FuanIcons.Palette, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = { Icon(FuanIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp)) },
            subMenu = {
                if (colorOpen) {
                    SubMenu(onDismissRequest = { colorOpen = false }) {
                        CanvasGroupColorRow("无", FuanIcons.NoColor, checked = group.color == null) {
                            canvas.setColor(group.id, null)
                            colorOpen = false
                            dismiss()
                        }
                        for (c in CanvasColors.presets) {
                            CanvasGroupColorRow(
                                label = CanvasColors.name(c) ?: c,
                                icon = FuanIcons.Dot,
                                checked = group.color == c,
                                tint = CanvasPalette.raw(c),
                            ) {
                                canvas.setColor(group.id, c)
                                colorOpen = false
                                dismiss()
                            }
                        }
                    }
                }
            },
        )
        HorizontalDivider()
        Item("解组", FuanIcons.Group) {
            dismiss()
            canvas.requestGroupAction(group.id, CanvasGroupAction.UNGROUP)
        }
        Item("删除分组", PicoIcons.Outlined.Delete, destructive = true) {
            dismiss()
            canvas.requestGroupAction(group.id, CanvasGroupAction.DELETE)
        }
    }
}

@Composable
private fun CanvasGroupColorRow(
    label: String,
    icon: ImageVector,
    checked: Boolean,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val iconColor = tint ?: PicoTheme.colorScheme.labelPrimary
    MenuItem(
        title = { Text(label) },
        modifier = Modifier.semantics { contentDescription = label },
        onClick = onClick,
        leadingIcon = {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp).then(if (tint != null) Modifier.vibrantEffect(Vibrant.None) else Modifier),
                tint = iconColor,
            )
        },
        trailingIcon = if (checked) ({ Icon(FuanIcons.Check, contentDescription = "当前", modifier = Modifier.size(16.dp)) }) else null,
    )
}
