package com.fuan.notes.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.canvas.CanvasArrow
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasEdge
import com.fuan.notes.core.canvas.CanvasFontSize
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.core.canvas.CanvasSizes
import com.fuan.notes.core.canvas.tabletopModelRenameInitial
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.DialogButtonRow
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Picture
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.SubMenu
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material

// 选中对象上方的操作胶囊、「⋯」与长按菜单、分组确认与输入弹窗（canvas.md「选中与操作」）。
// 胶囊、菜单、弹窗都是系统玻璃上的 PICO 组件，保持 PICO 的缺省外观，不跟画布外观变。

/** 操作胶囊：单选时按对象类型，手动或键盘多选显示「成组 · 删除」。 */
@Composable
internal fun CanvasCapsules(state: CanvasState) {
    val showAi = AiServices.isUiVisible
    val doc = state.doc
    val multi = state.multiSelection
    val node = state.selectedNode
    val edge = state.selectedEdge
    when {
        multi.isNotEmpty() -> {
            val bounds = doc.nodes.filter { it.id in multi }.map(state::displayFrame).reduceOrNull(CanvasRect::union) ?: return
            val selectedImages = doc.nodes.filter { it.id in multi && it.kind == CanvasItemKind.IMAGE && !it.file.isNullOrBlank() }
            Capsule(state, bounds) {
                if (showAi && selectedImages.isNotEmpty()) {
                    CapsuleButton(FuanIcons.Sparkles, "AI 读图") {
                        state.ai?.openPhotoIntent(
                            paths = selectedImages.mapNotNull { it.file },
                            nodeIds = selectedImages.map { it.id },
                        )
                    }
                }
                CapsuleButton(FuanIcons.Group, "成组") { state.groupSelection() }
                CapsuleButton(PicoIcons.Outlined.Delete, "删除", destructive = true) { state.deleteSelection() }
            }
        }
        node != null && state.connectingFrom == null -> {
            val kind = node.kind ?: return
            Capsule(state, state.displayFrame(node)) { NodeButtons(state, node, kind, showAi) }
        }
        edge != null -> {
            val mid = state.edgeCurve(edge)?.midpoint ?: return
            Capsule(state, CanvasRect(mid.x, mid.y - 10 / state.view.zoom, 0.0, 20 / state.view.zoom)) { EdgeButtons(state, edge) }
        }
    }
}

@Composable
private fun NodeButtons(state: CanvasState, node: CanvasNode, kind: CanvasItemKind, showAi: Boolean) {
    val id = node.id
    if (state.editingId == id) {
        Button(
            onClick = { state.finishEditing() },
            leadingIcon = { Icon(FuanIcons.Check, null, Modifier.size(18.dp)) },
            modifier = Modifier.semantics { contentDescription = "完成" },
        ) { Text("完成") }
        return
    }
    when (kind) {
        CanvasItemKind.STICKY, CanvasItemKind.LABEL -> {
            CapsuleButton(PicoIcons.Outlined.Edit, "编辑") { state.beginEditing(id) }
            MenuButton(FuanIcons.FontSize, "字号") { dismiss -> FontSizeItems(node.fontSize) { state.setFontSize(id, it); dismiss() } }
            MenuButton(FuanIcons.Palette, "颜色") { dismiss -> ColorItems(node.color, allowsNone = kind == CanvasItemKind.LABEL) { state.setColor(id, it); dismiss() } }
            CapsuleButton(FuanIcons.Connect, "连线") { state.startConnecting(id) }
            MenuButton(PicoIcons.Outlined.Ellipsis, "更多", iconOnly = true) { dismiss -> MoreItems(state, node, kind, dismiss) }
        }
        CanvasItemKind.NOTE -> {
            CapsuleButton(FuanIcons.OpenAside, "打开") { state.openNote(node.file.orEmpty()) }
            CapsuleButton(FuanIcons.Connect, "连线") { state.startConnecting(id) }
            MenuButton(PicoIcons.Outlined.Ellipsis, "更多", iconOnly = true) { dismiss -> MoreItems(state, node, kind, dismiss) }
        }
        CanvasItemKind.IMAGE -> {
            CapsuleButton(PicoIcons.Outlined.Picture, "查看") { state.viewImage(node.file.orEmpty(), nodeId = id) }
            if (showAi) {
                CapsuleButton(FuanIcons.Sparkles, "AI 读图") {
                    val path = node.file.orEmpty()
                    if (path.isNotBlank()) state.ai?.openPhotoIntent(listOf(path), listOf(id))
                }
            }
            CapsuleButton(FuanIcons.Connect, "连线") { state.startConnecting(id) }
            MenuButton(PicoIcons.Outlined.Ellipsis, "更多", iconOnly = true) { dismiss -> MoreItems(state, node, kind, dismiss) }
        }
        CanvasItemKind.MODEL -> {
            CapsuleButton(PicoIcons.Outlined.Cube, "预览") { state.previewModel(id) }
            CapsuleButton(FuanIcons.Connect, "连线") { state.startConnecting(id) }
            MenuButton(PicoIcons.Outlined.Ellipsis, "更多", iconOnly = true) { dismiss -> MoreItems(state, node, kind, dismiss) }
        }
        CanvasItemKind.GROUP -> {
            CapsuleButton(PicoIcons.Outlined.Edit, "重命名") { state.renamingGroup = id }
            MenuButton(FuanIcons.Palette, "颜色") { dismiss -> ColorItems(node.color, allowsNone = true) { state.setColor(id, it); dismiss() } }
            CapsuleButton(FuanIcons.Group, "解组") { state.requestGroupAction(id, CanvasGroupAction.UNGROUP) }
            CapsuleButton(PicoIcons.Outlined.Delete, "删除", destructive = true) { state.requestGroupAction(id, CanvasGroupAction.DELETE) }
        }
    }
}

@Composable
private fun EdgeButtons(state: CanvasState, edge: CanvasEdge) {
    val id = edge.id
    CapsuleButton(FuanIcons.TextBubble, "标注") { state.labelingEdge = id }
    MenuButton(FuanIcons.ArrowEnd, "箭头") { dismiss ->
        MenuRow("终点箭头", FuanIcons.ArrowEnd, checked = edge.arrow == CanvasArrow.END) { state.setArrow(id, CanvasArrow.END); dismiss() }
        MenuRow("无箭头", FuanIcons.ArrowNone, checked = edge.arrow == CanvasArrow.NONE) { state.setArrow(id, CanvasArrow.NONE); dismiss() }
        MenuRow("双向箭头", FuanIcons.ArrowBoth, checked = edge.arrow == CanvasArrow.BOTH) { state.setArrow(id, CanvasArrow.BOTH); dismiss() }
    }
    MenuButton(FuanIcons.Palette, "颜色") { dismiss -> ColorItems(edge.color, allowsNone = true) { state.setEdgeColor(id, it); dismiss() } }
    CapsuleButton(PicoIcons.Outlined.Delete, "删除", destructive = true) { state.deleteEdge(id) }
}

/**
 * 胶囊放在 [rect]（画布坐标）上方居中；上方放不下时放到下方，左右不出视图。
 * 位置在摆放阶段计算，系统玻璃底，略微浮在画布前面。
 */
@Composable
private fun Capsule(state: CanvasState, rect: CanvasRect, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(36.dp)
    Box(Modifier.layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val top = state.screen(CanvasPoint(rect.centerX, rect.y))
            val bottom = state.screen(CanvasPoint(rect.centerX, rect.bottom))
            val gap = 14.dp.roundToPx()
            val margin = 8.dp.roundToPx()
            var y = top.y.dp.roundToPx() - gap - p.height
            if (y < margin) y = (bottom.y.dp.roundToPx() + gap).coerceAtMost(constraints.maxHeight - p.height - margin)
            val x = (top.x.dp.roundToPx() - p.width / 2).coerceIn(margin, (constraints.maxWidth - p.width - margin).coerceAtLeast(margin))
            p.place(x, y)
        }
    }) {
        Row(
            Modifier
                .zOffset { 6.dp.toPx() }
                .clip(shape)
                .background(Color.Transparent, shape)
                .backgroundMaterial(style = Material.Thick)
                .padding(6.dp)
                .semantics { contentDescription = "操作胶囊" },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}

@Composable
private fun CapsuleButton(icon: ImageVector, label: String, destructive: Boolean = false, iconOnly: Boolean = false, onClick: () -> Unit) {
    val color = if (destructive) PicoTheme.colorScheme.error else PicoTheme.colorScheme.labelPrimary
    if (iconOnly) {
        IconButton(
            onClick = onClick,
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = color),
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = color)
        }
    } else {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = color),
            leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint = color) },
            modifier = Modifier.semantics { contentDescription = label },
        ) { Text(label, color = color) }
    }
}

/** 胶囊里带菜单的按钮（字号、颜色、箭头、⋯）：菜单从按钮处弹出。 */
@Composable
private fun MenuButton(icon: ImageVector, label: String, iconOnly: Boolean = false, items: @Composable (dismiss: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        CapsuleButton(icon, label, iconOnly = iconOnly) { open = !open }
        if (open) Menu(onDismissRequest = { open = false }) { items { open = false } }
    }
}

// —— 菜单内容 ——

@Composable
private fun MenuRow(
    label: String,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    checked: Boolean = false,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val color = if (destructive) PicoTheme.colorScheme.error else PicoTheme.colorScheme.labelPrimary
    MenuItem(
        title = { Text(label, color = color) },
        modifier = Modifier.semantics { contentDescription = label },
        onClick = onClick,
        leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp), tint = tint ?: color) } },
        trailingIcon = if (checked) ({ Icon(FuanIcons.Check, contentDescription = "当前", modifier = Modifier.size(16.dp)) }) else null,
    )
}

/** 带二级菜单的一行（「⋯」里的尺寸、长按菜单里的字号 / 颜色）。 */
@Composable
private fun SubMenuRow(label: String, icon: ImageVector, items: @Composable (dismiss: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    MenuItem(
        title = { Text(label) },
        modifier = Modifier.semantics { contentDescription = label },
        onClick = { open = true },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        trailingIcon = { Icon(FuanIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp)) },
        subMenu = { if (open) SubMenu(onDismissRequest = { open = false }) { items { open = false } } },
    )
}

/** 字号：大 / 中 / 小（48 / 32 / 24），当前档带 ✓。 */
@Composable
private fun FontSizeItems(current: CanvasFontSize, choose: (CanvasFontSize) -> Unit) {
    for (size in CanvasFontSize.entries.reversed()) {
        MenuRow("${size.title}（${size.points.toInt()}）", checked = size == current) { choose(size) }
    }
}

/** 颜色：六种预设色；文本、连线、分组还可以「无」。 */
@Composable
private fun ColorItems(current: String?, allowsNone: Boolean, choose: (String?) -> Unit) {
    if (allowsNone) MenuRow("无", FuanIcons.NoColor, checked = current == null) { choose(null) }
    for (c in CanvasColors.presets) {
        MenuRow(CanvasColors.name(c) ?: c, FuanIcons.Dot, checked = current == c, tint = CanvasPalette.raw(c)) { choose(c) }
    }
}

/** 「⋯」：尺寸（便签、文本没有）、移到最前 / 最后、复制；笔记卡另有在新标签页打开、在星图中定位；删除。 */
@Composable
private fun MoreItems(state: CanvasState, node: CanvasNode, kind: CanvasItemKind, dismiss: () -> Unit) {
    val id = node.id
    if (!kind.isText && kind != CanvasItemKind.GROUP) {
        SubMenuRow("尺寸", FuanIcons.Resize) { sub ->
            MenuRow("小") { state.setTier(id, CanvasSizes.Tier.SMALL); sub(); dismiss() }
            MenuRow("中") { state.setTier(id, CanvasSizes.Tier.MEDIUM); sub(); dismiss() }
            MenuRow("大") { state.setTier(id, CanvasSizes.Tier.LARGE); sub(); dismiss() }
        }
    }
    if (kind == CanvasItemKind.MODEL) {
        MenuRow("重命名", PicoIcons.Outlined.Edit) { dismiss(); state.renamingModel = id }
    }
    MenuRow("移到最前", FuanIcons.BringFront) { state.bringToFront(id); dismiss() }
    MenuRow("移到最后", FuanIcons.SendBack) { state.sendToBack(id); dismiss() }
    MenuRow("复制", FuanIcons.Duplicate) { state.duplicate(id); dismiss() }
    if (kind == CanvasItemKind.NOTE) {
        val path = node.file.orEmpty()
        MenuRow("在新标签页打开", FuanIcons.NewTab) { dismiss(); state.openNoteInNewTab(path) }
        MenuRow("在星图中定位", FuanIcons.Sparkles) { dismiss(); state.locateInStarMap(path) }
    }
    MenuRow("删除", PicoIcons.Outlined.Delete, destructive = true) { dismiss(); state.delete(listOf(id)) }
}

/** 长按对象弹出的菜单：与操作胶囊相同的内容（加速入口）。 */
@Composable
internal fun CanvasItemMenu(state: CanvasState, node: CanvasNode, kind: CanvasItemKind, dismiss: () -> Unit) {
    val showAi = AiServices.isUiVisible
    val id = node.id
    Menu(onDismissRequest = dismiss) {
        when (kind) {
            CanvasItemKind.STICKY, CanvasItemKind.LABEL -> {
                MenuRow("编辑", PicoIcons.Outlined.Edit) { dismiss(); state.beginEditing(id) }
                SubMenuRow("字号", FuanIcons.FontSize) { sub -> FontSizeItems(node.fontSize) { state.setFontSize(id, it); sub(); dismiss() } }
                SubMenuRow("颜色", FuanIcons.Palette) { sub ->
                    ColorItems(node.color, allowsNone = kind == CanvasItemKind.LABEL) { state.setColor(id, it); sub(); dismiss() }
                }
                MenuRow("连线", FuanIcons.Connect) { dismiss(); state.startConnecting(id) }
                MoreItems(state, node, kind, dismiss)
            }
            CanvasItemKind.NOTE -> {
                MenuRow("打开", FuanIcons.OpenAside) { dismiss(); state.openNote(node.file.orEmpty()) }
                MenuRow("连线", FuanIcons.Connect) { dismiss(); state.startConnecting(id) }
                MoreItems(state, node, kind, dismiss)
            }
            CanvasItemKind.IMAGE -> {
                MenuRow("查看", PicoIcons.Outlined.Picture) { dismiss(); state.viewImage(node.file.orEmpty(), nodeId = id) }
                if (showAi) {
                    MenuRow("AI 读图", FuanIcons.Sparkles) {
                        dismiss()
                        val path = node.file.orEmpty()
                        if (path.isNotBlank()) state.ai?.openPhotoIntent(listOf(path), listOf(id))
                    }
                }
                MenuRow("连线", FuanIcons.Connect) { dismiss(); state.startConnecting(id) }
                MoreItems(state, node, kind, dismiss)
            }
            CanvasItemKind.MODEL -> {
                MenuRow("预览", PicoIcons.Outlined.Cube) { dismiss(); state.previewModel(id) }
                MenuRow("连线", FuanIcons.Connect) { dismiss(); state.startConnecting(id) }
                MoreItems(state, node, kind, dismiss)
            }
            CanvasItemKind.GROUP -> {
                MenuRow("重命名", PicoIcons.Outlined.Edit) { dismiss(); state.renamingGroup = id }
                SubMenuRow("颜色", FuanIcons.Palette) { sub -> ColorItems(node.color, allowsNone = true) { state.setColor(id, it); sub(); dismiss() } }
                MenuRow("解组", FuanIcons.Group) {
                    dismiss()
                    state.requestGroupAction(id, CanvasGroupAction.UNGROUP)
                }
                MenuRow("删除", PicoIcons.Outlined.Delete, destructive = true) {
                    dismiss()
                    state.requestGroupAction(id, CanvasGroupAction.DELETE)
                }
            }
        }
    }
}

// —— 弹窗 ——

@Composable
internal fun CanvasDialogs(state: CanvasState) {
    state.groupConfirmation?.let { (id, action) ->
        val name = state.doc.node(id)?.label?.takeIf { it.isNotBlank() }
        val target = name?.let { "分组「$it」" } ?: "这个分组"
        val deleting = action == CanvasGroupAction.DELETE
        val label = if (deleting) "删除" else "解组"
        val message = if (deleting) {
            "将删除分组框、组内对象以及与它们相连的连线。"
        } else {
            "将移除分组框，组内对象留在原位。"
        }
        AlertDialog(
            onDismissRequest = state::dismissGroupAction,
            title = { Text("$label$target？") },
            content = { Text(message) },
            buttons = {
                DialogButtonRow {
                    Button(
                        onClick = state::dismissGroupAction,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "取消" },
                    ) { Text("取消") }
                    Button(
                        onClick = state::confirmGroupAction,
                        modifier = Modifier.weight(1f).semantics { contentDescription = label },
                    ) {
                        if (deleting) Text(label, color = PicoTheme.colorScheme.error) else Text(label)
                    }
                }
            },
        )
    }
    state.renamingGroup?.let { id ->
        InputDialog(
            title = "重命名分组",
            initial = state.doc.node(id)?.label.orEmpty(),
            placeholder = "组名",
            onDismiss = { state.renamingGroup = null },
        ) { state.renameGroup(id, it) }
    }
    state.renamingModel?.let { id ->
        InputDialog(
            title = "重命名模型",
            initial = state.doc.node(id)?.tabletopModelRenameInitial.orEmpty(),
            placeholder = "显示名称（留空恢复文件名）",
            onDismiss = { state.renamingModel = null },
        ) { state.renameModel(id, it) }
    }
    state.labelingEdge?.let { id ->
        InputDialog(
            title = "连线标注",
            initial = state.doc.edge(id)?.label.orEmpty(),
            placeholder = "标注文字",
            onDismiss = { state.labelingEdge = null },
        ) { state.setEdgeLabel(id, it) }
    }
}

@Composable
private fun InputDialog(title: String, initial: String, placeholder: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember(title) { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(title) { runCatching { focus.requestFocus() } }
    Sheet(
        onDismissRequest = onDismiss,
        title = { Text(title) },
    ) {
        Column(
            Modifier.width(420.dp).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (ev.key == Key.Enter || ev.key == Key.NumPadEnter) && !ev.isShiftPressed && !ev.isAltPressed -> {
                                onDismiss()
                                onConfirm(text)
                                true
                            }
                            ev.key == Key.Escape -> {
                                onDismiss()
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = placeholder },
                placeholder = { Text(placeholder) },
                singleLine = true,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = { onDismiss(); onConfirm(text) },
                    modifier = Modifier.semantics { contentDescription = "确定" },
                ) { Text("确定") }
            }
        }
    }
}
