package com.fuan.notes.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.TrashItem
import com.fuan.notes.core.vault.TrashPreview
import com.fuan.notes.core.vault.TrashRestoreConflictException
import com.fuan.notes.core.vault.TrashTimeBucket
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.core.vault.formatFileSize
import com.fuan.notes.core.vault.formatTrashTime
import com.fuan.notes.core.vault.trashTimeBucket
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FolderIcon
import com.fuan.notes.ui.common.icon
import com.fuan.notes.ui.common.loadBitmap
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Search
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import kotlinx.coroutines.launch

/**
 * 回收站主窗居中模态面板（docs/features/trash.md）：
 * 一级为按时间分组的已删除项目总览，点击任意项进入二级只读预览，支持一键复原、同名保留两者与彻底清理。
 */
@Composable
fun TrashSheet(state: ShellState, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val repo = state.repo
    var items by remember(repo) { mutableStateOf<List<TrashItem>>(emptyList()) }
    var excerpts by remember(repo) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember(repo) { mutableStateOf(true) }
    var query by remember(repo) { mutableStateOf("") }
    var previewItem by remember(repo) { mutableStateOf<TrashItem?>(null) }
    var conflictItem by remember { mutableStateOf<TrashItem?>(null) }
    var pendingDelete by remember { mutableStateOf<TrashItem?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val syncLocked = Fuan.syncing || Fuan.vaultBusy

    suspend fun reloadTrash() {
        val loaded = repo.listTrash()
        items = loaded
        val currentPreview = previewItem
        if (currentPreview != null && loaded.none { it.id == currentPreview.id }) {
            previewItem = null
        }
        val nextExcerpts = LinkedHashMap<String, String>()
        for (item in loaded) {
            if (!item.isDirectory && item.kind == FileKind.NOTE) {
                val existing = excerpts[item.id]
                val excerpt = existing ?: repo.loadTrashExcerpt(item)
                if (!excerpt.isNullOrEmpty()) nextExcerpts[item.id] = excerpt
            }
        }
        excerpts = nextExcerpts
    }

    LaunchedEffect(repo) {
        loading = true
        runCatching { reloadTrash() }
        loading = false
    }

    fun performRestore(item: TrashItem, renameOnConflict: Boolean) {
        if (busy || syncLocked) return
        busy = true
        scope.launch {
            try {
                val restoredPath = repo.restoreFromTrash(item, renameOnConflict = renameOnConflict)
                reloadTrash()
                val title = if (item.isDirectory) VaultPaths.fileName(restoredPath) else VaultPaths.title(restoredPath)
                val openable = !item.isDirectory && (item.kind == FileKind.NOTE || item.kind == FileKind.CANVAS)
                if (openable) {
                    state.notify("已复原「$title」", "打开") {
                        onDismiss()
                        state.openTab(restoredPath)
                    }
                } else {
                    state.notify("已复原「$title」", null, null)
                }
            } catch (_: TrashRestoreConflictException) {
                conflictItem = item
            } catch (e: Exception) {
                state.notify(e.message ?: "复原失败", null, null)
            } finally {
                busy = false
            }
        }
    }

    fun performDelete(item: TrashItem) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                repo.deleteTrashItem(item)
                reloadTrash()
                state.notify("已彻底删除「${item.displayTitle}」", null, null)
            } catch (e: Exception) {
                state.notify(e.message ?: "删除失败", null, null)
            } finally {
                busy = false
            }
        }
    }

    fun performEmpty() {
        if (busy || syncLocked) return
        busy = true
        scope.launch {
            try {
                val count = repo.emptyTrash()
                reloadTrash()
                state.notify(if (count > 0) "已清空回收站（$count 项）" else "回收站已清空", null, null)
            } catch (e: Exception) {
                state.notify(e.message ?: "清空失败", null, null)
            } finally {
                busy = false
            }
        }
    }

    val activePreview = previewItem
    if (activePreview == null) {
        TrashListSheet(
            items = items,
            excerpts = excerpts,
            loading = loading,
            query = query,
            onQueryChange = { query = it },
            busy = busy,
            syncLocked = syncLocked,
            onPreview = { previewItem = it },
            onRestore = { performRestore(it, renameOnConflict = false) },
            onDelete = { pendingDelete = it },
            onRequestEmpty = { confirmEmpty = true },
            onDismiss = onDismiss,
        )
    } else {
        TrashPreviewSheet(
            state = state,
            item = activePreview,
            busy = busy,
            syncLocked = syncLocked,
            onBack = { previewItem = null },
            onRestore = { performRestore(activePreview, renameOnConflict = false) },
            onDelete = { pendingDelete = activePreview },
            onDismiss = onDismiss,
        )
    }

    conflictItem?.let { target ->
        AlertDialog(
            onDismissRequest = { conflictItem = null },
            title = { Text("原位置已有同名项目") },
            content = {
                Text("「${target.originalPath}」已存在。是否自动改名为新副本并保留两者？")
            },
            buttons = {
                DialogButtonRow {
                    Button(onClick = { conflictItem = null }, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            conflictItem = null
                            performRestore(target, renameOnConflict = true)
                        },
                        enabled = !busy && !syncLocked,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "保留两者" },
                    ) { Text("保留两者") }
                }
            },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("彻底删除？") },
            content = {
                Text("将永久删除「${target.displayTitle}」，删除后无法恢复。")
            },
            buttons = {
                DialogButtonRow {
                    Button(onClick = { pendingDelete = null }, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            pendingDelete = null
                            performDelete(target)
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "确认彻底删除" },
                    ) { Text("彻底删除", color = PicoTheme.colorScheme.error) }
                }
            },
        )
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站？") },
            content = {
                Text("将永久删除回收站中的 ${items.size} 个项目，删除后无法恢复。")
            },
            buttons = {
                DialogButtonRow {
                    Button(onClick = { confirmEmpty = false }, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            confirmEmpty = false
                            performEmpty()
                        },
                        enabled = !busy && !syncLocked,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "确认清空回收站" },
                    ) { Text("清空回收站", color = PicoTheme.colorScheme.error) }
                }
            },
        )
    }
}

@Composable
private fun TrashListSheet(
    items: List<TrashItem>,
    excerpts: Map<String, String>,
    loading: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    busy: Boolean,
    syncLocked: Boolean,
    onPreview: (TrashItem) -> Unit,
    onRestore: (TrashItem) -> Unit,
    onDelete: (TrashItem) -> Unit,
    onRequestEmpty: () -> Unit,
    onDismiss: () -> Unit,
) {
    val trimmed = query.trim()
    val filtered = remember(items, trimmed) {
        if (trimmed.isEmpty()) items
        else items.filter {
            it.displayTitle.contains(trimmed, ignoreCase = true) ||
                it.originalPath.contains(trimmed, ignoreCase = true)
        }
    }
    val now = remember(items) { System.currentTimeMillis() }
    val grouped = remember(filtered, now) {
        val buckets = filtered.groupBy { trashTimeBucket(it.deletedAtMillis, now) }
        TrashTimeBucket.entries.mapNotNull { bucket ->
            buckets[bucket]?.takeIf { it.isNotEmpty() }?.let { bucket to it }
        }
    }

    Sheet(
        onDismissRequest = onDismiss,
        title = { Text("回收站") },
        trailingAction = if (items.isNotEmpty()) {
            {
                Button(
                    onClick = onRequestEmpty,
                    size = ButtonDefaults.Small,
                    enabled = !busy && !syncLocked,
                    modifier = Modifier.semantics { contentDescription = "清空回收站" },
                ) {
                    Text("清空", color = PicoTheme.colorScheme.error)
                }
            }
        } else {
            null
        },
        bottom = {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(
                    text = if (syncLocked) {
                        "同步进行中，暂不可复原或清空。回收站仅保存在当前仓库本机目录。"
                    } else {
                        "回收站仅保存在当前仓库的本机目录，不参与云同步，也不会自动清理。"
                    },
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
        },
    ) {
        Box(Modifier.width(560.dp).heightIn(min = 320.dp, max = 560.dp)) {
            when {
                loading -> Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
                items.isEmpty() -> TrashEmptyState(Modifier.fillMaxWidth().height(320.dp))
                else -> {
                    val listState = rememberLazyListState()
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SearchField(
                                value = query,
                                onValueChange = onQueryChange,
                                onSearch = {},
                                leadingContent = {
                                    Icon(
                                        PicoIcons.Outlined.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = PicoTheme.colorScheme.labelTertiary,
                                    )
                                },
                                placeholder = { Text("搜索文件名或原路径") },
                                modifier = Modifier.weight(1f).semantics { contentDescription = "搜索回收站" },
                            )
                            if (query.isNotEmpty()) {
                                Spacer(Modifier.width(4.dp))
                                IconButton(
                                    onClick = { onQueryChange("") },
                                    size = IconButtonDefaults.Small,
                                    modifier = Modifier.semantics { contentDescription = "清空搜索" },
                                ) {
                                    Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        if (filtered.isEmpty()) {
                            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                                Text("没有匹配的已删除项目", color = PicoTheme.colorScheme.labelTertiary)
                            }
                        } else {
                            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 470.dp)) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(bottom = 8.dp),
                                ) {
                                    grouped.forEach { (bucket, groupItems) ->
                                        item(key = "header:${bucket.name}") {
                                            Text(
                                                bucket.label,
                                                style = PicoTheme.typography.titleSmall,
                                                color = PicoTheme.colorScheme.labelSecondary,
                                                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                                            )
                                        }
                                        item(key = "card:${bucket.name}") {
                                            Column(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(PicoTheme.colorScheme.fillTertiary),
                                            ) {
                                                groupItems.forEachIndexed { idx, item ->
                                                    if (idx > 0) HorizontalDivider()
                                                    TrashItemRow(
                                                        item = item,
                                                        excerpt = excerpts[item.id],
                                                        nowMillis = now,
                                                        restoreEnabled = !busy && !syncLocked,
                                                        deleteEnabled = !busy,
                                                        onClick = { onPreview(item) },
                                                        onRestore = { onRestore(item) },
                                                        onDelete = { onDelete(item) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                ScrollIndicator(state = listState)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            PicoIcons.Outlined.Delete,
            contentDescription = null,
            modifier = Modifier.size(38.dp),
            tint = PicoTheme.colorScheme.labelTertiary,
        )
        Spacer(Modifier.height(12.dp))
        Text("回收站是空的", style = PicoTheme.typography.titleMedium, color = PicoTheme.colorScheme.labelPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "删除的笔记、画布和文件夹会暂时保留在这里，随时可以复原。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TrashItemRow(
    item: TrashItem,
    excerpt: String?,
    nowMillis: Long,
    restoreEnabled: Boolean,
    deleteEnabled: Boolean,
    onClick: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val icon = if (item.isDirectory) FolderIcon else (item.kind ?: FileKind.OTHER).icon()
    val folderText = item.parentFolder.ifEmpty { "根目录" }
    val timeText = formatTrashTime(item.deletedAtMillis, nowMillis)
    val metaLine = buildString {
        append(folderText)
        append(" · ")
        append(timeText)
        if (item.isDirectory) append(" · ${item.childCount} 项")
    }

    Row(
        Modifier
            .fillMaxWidth()
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .semantics { contentDescription = item.displayTitle }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = PicoTheme.colorScheme.labelSecondary,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.displayTitle,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.isDirectory) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "文件夹",
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.labelTertiary,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                metaLine,
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!excerpt.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    excerpt,
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onRestore,
            size = ButtonDefaults.Small,
            enabled = restoreEnabled,
            modifier = Modifier.semantics { contentDescription = "复原 ${item.displayTitle}" },
        ) {
            Text("复原")
        }
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = onDelete,
            size = IconButtonDefaults.Small,
            enabled = deleteEnabled,
            modifier = Modifier.semantics { contentDescription = "彻底删除 ${item.displayTitle}" },
        ) {
            Icon(
                PicoIcons.Outlined.Delete,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = PicoTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun TrashPreviewSheet(
    state: ShellState,
    item: TrashItem,
    busy: Boolean,
    syncLocked: Boolean,
    onBack: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var preview by remember(item.id) { mutableStateOf<TrashPreview?>(null) }
    LaunchedEffect(item.id) {
        preview = state.repo.loadTrashPreview(item)
    }

    Sheet(
        onDismissRequest = onDismiss,
        title = {
            Text(
                item.displayTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingAction = {
            IconButton(
                onClick = onBack,
                size = IconButtonDefaults.Small,
                modifier = Modifier.semantics { contentDescription = "返回回收站" },
            ) {
                Icon(FuanIcons.ChevronLeft, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        },
        bottom = {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onDelete,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "彻底删除" },
                ) {
                    Text("彻底删除", color = PicoTheme.colorScheme.error)
                }
                Button(
                    onClick = onRestore,
                    enabled = !busy && !syncLocked,
                    modifier = Modifier.weight(1.4f).semantics { contentDescription = "复原到原位置" },
                ) {
                    Text("复原到原位置")
                }
            }
        },
    ) {
        val scroll = rememberScrollState()
        val now = remember(item.id) { System.currentTimeMillis() }
        val locationText = item.parentFolder.ifEmpty { "根目录" }
        val metaSummary = buildString {
            append("原位置：")
            append(locationText)
            append("  ·  删除于 ")
            append(formatTrashTime(item.deletedAtMillis, now))
            if (!item.isDirectory && item.sizeBytes > 0L) {
                append("  ·  ")
                append(formatFileSize(item.sizeBytes))
            }
        }

        Box(Modifier.width(560.dp).heightIn(min = 280.dp, max = 500.dp)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    metaSummary,
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )

                val loaded = preview
                if (loaded == null) {
                    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp))
                    }
                } else {
                    TrashPreviewBody(item, loaded)
                }
            }
            ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
        }
    }
}

@Composable
private fun TrashPreviewBody(item: TrashItem, preview: TrashPreview) {
    when (preview) {
        is TrashPreview.NoteText -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (preview.content.isBlank()) {
                    Text("（空白笔记）", color = PicoTheme.colorScheme.labelTertiary)
                } else {
                    Text(
                        preview.content,
                        style = PicoTheme.typography.bodyMedium,
                        color = PicoTheme.colorScheme.labelPrimary,
                    )
                }
                if (preview.truncated) {
                    Text(
                        "仅预览前段内容，复原后可查看全文。",
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.labelTertiary,
                    )
                }
            }
        }
        is TrashPreview.Image -> {
            var bitmap by remember(preview.file.path) { mutableStateOf<ImageBitmap?>(null) }
            var loadedOnce by remember(preview.file.path) { mutableStateOf(false) }
            LaunchedEffect(preview.file.path) {
                bitmap = loadBitmap(preview.file, maxSide = 960)
                loadedOnce = true
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 380.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                when {
                    bmp != null -> Image(
                        bitmap = bmp,
                        contentDescription = item.displayTitle,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 356.dp).clip(RoundedCornerShape(12.dp)),
                    )
                    !loadedOnce -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    else -> Text("无法预览此图片", color = PicoTheme.colorScheme.labelTertiary)
                }
            }
        }
        is TrashPreview.CanvasSummary -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "画布内容概览",
                    style = PicoTheme.typography.titleSmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
                Text(
                    "共 ${preview.nodeCount} 个对象 · ${preview.edgeCount} 条连线 · ${preview.groupCount} 个分组",
                    style = PicoTheme.typography.bodyMedium,
                )
                if (preview.snippets.isNotEmpty()) {
                    HorizontalDivider()
                    preview.snippets.forEach { snippet ->
                        Text(
                            "• $snippet",
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        is TrashPreview.FolderListing -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "文件夹内容（共 ${preview.totalCount} 项）",
                    style = PicoTheme.typography.titleSmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
                if (preview.entries.isEmpty()) {
                    Text("（空文件夹）", color = PicoTheme.colorScheme.labelTertiary)
                } else {
                    preview.entries.forEach { path ->
                        Text(
                            path,
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (preview.totalCount > preview.entries.size) {
                        Text(
                            "其余 ${preview.totalCount - preview.entries.size} 项将在复原后一并恢复。",
                            style = PicoTheme.typography.bodySmall,
                            color = PicoTheme.colorScheme.labelTertiary,
                        )
                    }
                }
            }
        }
        is TrashPreview.OtherFile -> {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val extLabel = preview.extension.ifEmpty { "未知" }.uppercase()
                Text("文件类型：$extLabel  ·  大小：${formatFileSize(preview.sizeBytes)}")
                Text(
                    "此文件类型暂不支持直接预览，复原后可在原位置继续使用。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
            }
        }
    }
}
