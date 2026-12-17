package com.fuan.notes.ui.canvas

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasUse
import com.fuan.notes.core.canvas.tabletopModel
import com.fuan.notes.core.canvas.tabletopModelDisplayName
import com.fuan.notes.core.canvas.tabletopModelScale
import com.fuan.notes.core.markdown.InlineKind
import com.fuan.notes.core.markdown.MarkdownRender
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.fuan.notes.ui.common.loadBitmap
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Picture
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

// 六种对象的外观、按缩放的简化显示、便签 / 文本的行内渲染与内嵌编辑（canvas.md「一」，AVP `CanvasNodes.swift`）。
// 排版按缩放后的尺寸做（字号、内边距都乘缩放），不靠整体缩放位图，任何缩放下文字都清晰。

/** 画布上的配色：全部按基调走 [CanvasContrast]（canvas.md「配色自动适配」）。 */
object CanvasPalette {
    fun color(argb: Int) = Color(argb)

    /** 按基调和用途调过明度的显示值；未设颜色返回 null。 */
    fun shown(intent: String?, use: CanvasUse, tone: CanvasTone): Color? = CanvasContrast.displayColor(intent, use, tone)?.let(::Color)

    /** 原色：只给颜色菜单里的色点用。 */
    fun raw(intent: String?): Color? = com.fuan.notes.core.canvas.CanvasColors.rgb(intent)?.argb?.let(::Color)

    fun ink(tone: CanvasTone) = Color(CanvasContrast.ink(tone))

    /** 次要文字（笔记卡摘要、路径）。 */
    fun secondaryInk(tone: CanvasTone) = ink(tone).copy(alpha = if (tone == CanvasTone.LIGHT) 0.65f else 0.72f)

    fun stickyFill(intent: String?) = Color(CanvasContrast.stickyFill(intent))

    val stickyInk = Color(CanvasContrast.STICKY_INK)

    /** 便签上的双链：深蓝，在所有便签底上都清楚。 */
    val stickyLink = FuanColors.StickyLink

    fun warning(tone: CanvasTone) = Color(CanvasContrast.warning(tone))

    /** 画布的底：毛玻璃直接透出主窗系统原生玻璃（不叠暗色遮罩）；白、黑与笔记的「雾白」「墨黑」同色。 */
    fun background(theme: com.fuan.notes.core.settings.CanvasTheme): Color =
        CanvasContrast.solidBackground(theme)?.let(::Color) ?: Color.Transparent

    /** 笔记卡的底：毛玻璃用半透明浅白卡（透出空间玻璃并保持深色字高对比），浅色用实白卡，深色用淡白。 */
    fun cardFill(theme: com.fuan.notes.core.settings.CanvasTheme): Color = when (theme) {
        com.fuan.notes.core.settings.CanvasTheme.GLASS -> Color.White.copy(alpha = 0.72f)
        com.fuan.notes.core.settings.CanvasTheme.LIGHT -> Color.White
        com.fuan.notes.core.settings.CanvasTheme.DARK -> Color.White.copy(alpha = 0.10f)
    }

    /** 笔记卡的底：浅底白卡，深底用一层淡白（PICO 上画布内不叠系统材质，免得被 vibrant 混色）。 */
    fun cardFill(tone: CanvasTone) = if (tone == CanvasTone.LIGHT) Color.White else Color.White.copy(alpha = 0.10f)

    /** 连线标注的底。 */
    fun labelFill(tone: CanvasTone) = if (tone == CanvasTone.LIGHT) Color.White.copy(alpha = 0.92f) else FuanColors.DarkFloatingSurface.copy(alpha = 0.90f)
}

/** 简化显示的档位（canvas.md「视图」，初值）。 */
enum class CanvasDetail {
    FULL, TITLES, BLOCKS;

    companion object {
        fun of(zoom: Double) = if (zoom < 0.2) BLOCKS else if (zoom < 0.4) TITLES else FULL
    }
}

/** 视图里的 dp 数换成字号：不跟系统字体缩放走，保证文字与框按同一比例缩放。 */
internal fun Density.zsp(v: Double): TextUnit = v.toFloat().dp.toSp()

/** 一个对象的内容（外框、手势、选中框由 [CanvasSurface] 负责）。 */
@Composable
internal fun CanvasNodeContent(state: CanvasState, node: CanvasNode, kind: CanvasItemKind) {
    val z = state.view.zoom
    if (CanvasDetail.of(z) == CanvasDetail.BLOCKS && kind != CanvasItemKind.GROUP) {
        // 缩放很小时只留一个色块，标出位置，不排文字
        val fill = if (kind == CanvasItemKind.STICKY) CanvasPalette.stickyFill(node.color) else CanvasPalette.ink(state.tone).copy(alpha = 0.18f)
        Box(Modifier.fillMaxSize().background(fill, RoundedCornerShape((6 * z + 1).dp)))
        return
    }
    when (kind) {
        CanvasItemKind.STICKY, CanvasItemKind.LABEL -> CanvasTextNode(state, node, kind)
        CanvasItemKind.NOTE -> CanvasNoteCard(state, node)
        CanvasItemKind.IMAGE -> CanvasImageCard(state, node)
        CanvasItemKind.MODEL -> CanvasModelCard(state, node)
        CanvasItemKind.GROUP -> CanvasGroupView(state, node)
    }
}

// —— 便签与文本 ——

@Composable
private fun CanvasTextNode(state: CanvasState, node: CanvasNode, kind: CanvasItemKind) {
    val z = state.view.zoom
    val tone = state.tone
    val density = LocalDensity.current
    val sticky = kind == CanvasItemKind.STICKY
    val padding = ((if (sticky) 16 else 6) * z).dp
    val textColor = if (sticky) CanvasPalette.stickyInk else CanvasPalette.shown(node.color, CanvasUse.TEXT, tone) ?: CanvasPalette.ink(tone)
    val style = TextStyle(fontSize = density.zsp(node.fontSize.points * z), color = textColor, textAlign = TextAlign.Center)
    val shape = RoundedCornerShape((10 * z).dp)
    val editing = state.editingId == node.id
    val isModelNode = node.tabletopModel != null || node.fuan["kind"] == "model"
    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (!sticky) Modifier else Modifier
                    .shadow(((if (tone == CanvasTone.LIGHT) 6 else 4) * z).dp, shape, clip = false)
                    .background(CanvasPalette.stickyFill(node.color), shape)
                    .then(
                        // 白底上便签底和画布底几乎同色，补一圈描边
                        if (tone == CanvasTone.LIGHT) Modifier.border(
                            1.dp,
                            (CanvasPalette.shown(node.color ?: com.fuan.notes.core.canvas.CanvasColors.defaultSticky, CanvasUse.GRAPHIC, tone) ?: Color.Gray).copy(alpha = 0.5f),
                            shape,
                        ) else Modifier,
                    ),
            ),
    ) {
        Box(
            Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            if (editing) {
                TextEditor(state, node.id, style, textColor)
            } else {
                RenderedText(state, node, kind, style, textColor)
            }
        }
        if (isModelNode && !editing && CanvasDetail.of(z) != CanvasDetail.BLOCKS) {
            val badgeShape = RoundedCornerShape(50)
            val badgeScale = z.coerceIn(0.65, 1.35)
            Text(
                text = "3D",
                style = TextStyle(
                    fontSize = density.zsp(10.5 * badgeScale),
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.94f),
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding((6 * badgeScale).dp)
                    .background(FuanColors.MediaBadgeBg, badgeShape)
                    .border(1.dp, Color.White.copy(alpha = 0.24f), badgeShape)
                    .padding(horizontal = (6 * badgeScale).dp, vertical = (2 * badgeScale).dp)
                    .semantics { contentDescription = "3D 模型" },
            )
        }
    }
}

@Composable
private fun RenderedText(state: CanvasState, node: CanvasNode, kind: CanvasItemKind, style: TextStyle, color: Color) {
    val source = node.text.orEmpty()
    if (source.isEmpty()) {
        BasicText(if (kind == CanvasItemKind.STICKY) "便签" else "文本", style = style.copy(color = color.copy(alpha = 0.35f)))
        return
    }
    val titles = CanvasDetail.of(state.view.zoom) == CanvasDetail.TITLES
    val shown = if (titles) source.lineSequence().firstOrNull().orEmpty() else source
    val linkColor = if (kind == CanvasItemKind.STICKY) CanvasPalette.stickyLink else com.pico.spatial.ui.design.PicoTheme.colorScheme.interaction
    val (annotated, links) = remember(shown, linkColor) { renderInline(shown, linkColor) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        annotated,
        style = style,
        overflow = TextOverflow.Clip,
        maxLines = if (titles) 1 else Int.MAX_VALUE,
        onTextLayout = { layout = it },
        modifier = if (links.isEmpty()) Modifier else Modifier.pointerInput(annotated) {
            // 单击双链：在右侧新窗口打开那篇笔记；点在别处交给对象自己的单击（选中）
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (state.keyboardInput.extendsPointerSelection || (!state.isSelecting && state.multiSelection.isNotEmpty())) {
                    return@awaitEachGesture
                }
                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                val offset = layout?.getOffsetForPosition(up.position) ?: return@awaitEachGesture
                val target = links.firstOrNull { offset in it.first }?.second ?: return@awaitEachGesture
                up.consume()
                state.followLink(target)
            }
        },
    )
}

/**
 * 便签、文本的行内渲染：粗体、斜体、删除线、行内代码、高亮、`[[双链]]`。标题、列表等块级标记原样显示
 * （与 Obsidian 的文本节点一致）。返回渲染结果与双链的位置。
 */
private fun renderInline(text: String, linkColor: Color): Pair<AnnotatedString, List<Pair<IntRange, String>>> {
    val links = ArrayList<Pair<IntRange, String>>()
    val annotated = buildAnnotatedString {
        text.split('\n').forEachIndexed { i, line ->
            if (i > 0) append('\n')
            val inline = MarkdownRender.inline(line)
            val base = length
            append(inline.text)
            for (s in inline.spans) {
                val style = when (s.kind) {
                    InlineKind.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
                    InlineKind.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                    InlineKind.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    InlineKind.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
                    InlineKind.HIGHLIGHT -> SpanStyle(background = FuanColors.HighlightFill)
                    InlineKind.WIKILINK, InlineKind.WIKILINK_UNRESOLVED, InlineKind.LINK ->
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                    else -> null
                } ?: continue
                addStyle(style, base + s.start, base + s.end)
                if ((s.kind == InlineKind.WIKILINK || s.kind == InlineKind.WIKILINK_UNRESOLVED) && !s.target.isNullOrEmpty()) {
                    links += (base + s.start until base + s.end) to s.target!!
                }
            }
        }
    }
    return annotated to links
}

/** 内嵌编辑器：文字在框里水平、竖直都居中；高度随文字长（量出的高度由状态写回）。 */
@Composable
private fun TextEditor(state: CanvasState, id: String, style: TextStyle, color: Color) {
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    var placed by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = state.editingValue,
        onValueChange = { state.onEditingChange(id, it) },
        textStyle = style,
        cursorBrush = SolidColor(color),
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { placed = true }
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val composing = state.editingValue.composition != null
                when {
                    event.key == Key.Escape && !composing -> {
                        state.finishEditing()
                        true
                    }
                    (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                        (event.isCtrlPressed || event.isMetaPressed) && !composing -> {
                        state.finishEditing()
                        true
                    }
                    else -> false
                }
            }
            .onFocusChanged {
                // 键盘收起、焦点去了别处也算结束编辑
                focused = it.isFocused
                if (focused) hadFocus = true
                else if (hadFocus) state.onEditorBlur(id)
            }
            .semantics { contentDescription = "编辑文字" },
    )
    LaunchedEffect(state, id, window) {
        snapshotFlow { placed && window.isWindowFocused }.first { it }
        if (state.editingId == id && focus.requestFocus()) {
            withFrameNanos { }
            if (state.editingId == id && focused && window.isWindowFocused) keyboard?.show()
        }
    }
}

// —— 笔记卡 ——

@Composable
private fun CanvasNoteCard(state: CanvasState, node: CanvasNode) {
    val z = state.view.zoom
    val tone = state.tone
    val density = LocalDensity.current
    val repo = state.repo
    val path = node.file.orEmpty()
    val entry = repo.index.notes[path]
    val titlesOnly = CanvasDetail.of(z) == CanvasDetail.TITLES
    val shape = RoundedCornerShape((14 * z).dp)
    val frameColor = CanvasPalette.shown(node.color, CanvasUse.GRAPHIC, tone)
    Column(
        Modifier
            .fillMaxSize()
            .then(if (tone == CanvasTone.LIGHT) Modifier.shadow((6 * z).dp, shape, clip = false) else Modifier)
            .background(CanvasPalette.cardFill(state.theme), shape)
            .border(
                if (frameColor != null) max(1.0, 3 * z).dp else 1.dp,
                frameColor ?: CanvasPalette.ink(tone).copy(alpha = if (tone == CanvasTone.LIGHT) 0.12f else 0.16f),
                shape,
            )
            .clip(shape)
            .padding((18 * z).dp),
        verticalArrangement = Arrangement.spacedBy((8 * z).dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                VaultPaths.title(path),
                style = TextStyle(
                    fontSize = density.zsp((if (titlesOnly) 30 else 22) * z),
                    fontWeight = FontWeight.SemiBold,
                    color = CanvasPalette.ink(tone),
                ),
                maxLines = if (titlesOnly) 3 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.repo.notesOnScreen.containsKey(path)) {
                Spacer(Modifier.size((8 * z).dp))
                BasicText(
                    "已打开",
                    style = TextStyle(fontSize = density.zsp(13 * z), fontWeight = FontWeight.Medium, color = CanvasPalette.ink(tone)),
                    modifier = Modifier
                        .background(com.pico.spatial.ui.design.PicoTheme.colorScheme.interaction.copy(alpha = 0.25f), RoundedCornerShape(50))
                        .padding(horizontal = (8 * z).dp, vertical = (3 * z).dp)
                        .semantics { contentDescription = "已打开" },
                )
            }
        }
        if (entry == null) {
            BasicText("找不到文件", style = TextStyle(fontSize = density.zsp(16 * z), fontWeight = FontWeight.Medium, color = CanvasPalette.warning(tone)))
            BasicText(path, style = TextStyle(fontSize = density.zsp(13 * z), color = CanvasPalette.secondaryInk(tone)), maxLines = 2)
            if (!titlesOnly) RemoveButton(state, node)
        } else if (!titlesOnly) {
            // 笔记开着时用内存里的最新内容（含未保存的改动），否则用索引
            val text = repo.openedNote(path)?.text ?: entry.text
            val excerpt = remember(text) { notePreview(text) }
            BasicText(
                excerpt,
                style = TextStyle(fontSize = density.zsp(16 * z), color = CanvasPalette.secondaryInk(tone)),
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 「找不到文件」卡片上的「移除」（canvas.md「边界」）。 */
@Composable
private fun RemoveButton(state: CanvasState, node: CanvasNode) {
    if (state.view.zoom < 0.5) return
    val window = LocalWindowInfo.current
    val keyboard = state.keyboardInput
    var pointerExtendsSelection by remember { mutableStateOf<Boolean?>(null) }
    Button(
        onClick = {
            if (pointerExtendsSelection ?: keyboard.extendsSemanticSelection(window.isWindowFocused)) {
                state.tap(node.id, extendSelection = true)
            } else {
                state.delete(listOf(node.id))
            }
        },
        size = ButtonDefaults.Small,
        modifier = Modifier
            .semantics { contentDescription = "移除" }
            .pointerInput(state, node.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pointerExtendsSelection = keyboard.extendsPointerSelection
                    try {
                        // Keep the press modifiers until the button handles the release in Main.
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pointerExtendsSelection = null
                    }
                }
            },
    ) { Text("移除") }
}

// —— 图片 ——

@Composable
private fun CanvasImageCard(state: CanvasState, node: CanvasNode) {
    val z = state.view.zoom
    val tone = state.tone
    val density = LocalDensity.current
    val path = node.file.orEmpty()
    val file = state.repo.files.file(path)
    val modified = state.repo.index.files[path]?.modified
    val shape = RoundedCornerShape((8 * z).dp)
    if (modified != null && file.exists()) {
        val bitmap by produceState<ImageBitmap?>(null, file.path, modified) { value = loadBitmap(file, 1600) }
        val isStereo by produceState(false, file.path, modified) {
            value = withContext(Dispatchers.IO) { StereoDisplayCache.isStereoCached(file) }
        }
        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .then(if (tone == CanvasTone.LIGHT) Modifier.border(1.dp, CanvasPalette.ink(tone).copy(alpha = 0.12f), shape) else Modifier),
        ) {
            val b = bitmap
            if (b != null) Image(b, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(CanvasPalette.ink(tone).copy(alpha = 0.12f)))
            if (isStereo && CanvasDetail.of(z) == CanvasDetail.FULL) {
                val badgeShape = RoundedCornerShape(50)
                val badgeScale = z.coerceIn(0.65, 1.35)
                BasicText(
                    "立体",
                    style = TextStyle(
                        fontSize = density.zsp(11.0 * badgeScale),
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.94f),
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding((8 * badgeScale).dp)
                        .background(FuanColors.MediaBadgeBg, badgeShape)
                        .border(1.dp, Color.White.copy(alpha = 0.22f), badgeShape)
                        .padding(horizontal = (7 * badgeScale).dp, vertical = (2.5 * badgeScale).dp),
                )
            }
        }
    } else {
        Column(
            Modifier.fillMaxSize().background(CanvasPalette.ink(tone).copy(alpha = 0.08f), shape).padding((10 * z).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy((6 * z).dp, Alignment.CenterVertically),
        ) {
            val c = CanvasPalette.secondaryInk(tone)
            Icon(PicoIcons.Outlined.Picture, contentDescription = null, tint = c, modifier = Modifier.size((28 * z).dp))
            BasicText("找不到文件", style = TextStyle(fontSize = density.zsp(16 * z), fontWeight = FontWeight.Medium, color = CanvasPalette.warning(tone)))
            BasicText(path, style = TextStyle(fontSize = density.zsp(12 * z), color = c, textAlign = TextAlign.Center), maxLines = 2)
            RemoveButton(state, node)
        }
    }
}

// —— 3D 模型卡 ——

@Composable
private fun CanvasModelCard(state: CanvasState, node: CanvasNode) {
    val z = state.view.zoom
    val tone = state.tone
    val density = LocalDensity.current
    val path = node.file.orEmpty()
    val file = state.repo.files.file(path)
    val exists = path.isNotBlank() && (state.repo.index.files[path] != null || file.exists()) && file.exists()
    val titlesOnly = CanvasDetail.of(z) == CanvasDetail.TITLES
    val shape = RoundedCornerShape((14 * z).dp)
    val frameColor = CanvasPalette.shown(node.color, CanvasUse.GRAPHIC, tone)
    val displayName = node.tabletopModelDisplayName ?: VaultPaths.title(path).ifBlank { "3D 模型" }
    val extLabel = VaultPaths.extension(path).uppercase().ifBlank { "3D" }
    val scalePct = (node.tabletopModelScale * 100.0).roundToInt()

    Box(
        Modifier
            .fillMaxSize()
            .then(if (tone == CanvasTone.LIGHT) Modifier.shadow((6 * z).dp, shape, clip = false) else Modifier)
            .background(CanvasPalette.cardFill(state.theme), shape)
            .border(
                if (frameColor != null) max(1.0, 3 * z).dp else 1.dp,
                frameColor ?: CanvasPalette.ink(tone).copy(alpha = if (tone == CanvasTone.LIGHT) 0.12f else 0.16f),
                shape,
            )
            .clip(shape),
    ) {
        if (!exists) {
            Column(
                Modifier.fillMaxSize().padding((12 * z).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((6 * z).dp, Alignment.CenterVertically),
            ) {
                Icon(
                    PicoIcons.Outlined.Cube,
                    contentDescription = null,
                    tint = CanvasPalette.secondaryInk(tone),
                    modifier = Modifier.size((28 * z).dp),
                )
                BasicText(
                    "找不到文件",
                    style = TextStyle(fontSize = density.zsp(15 * z), fontWeight = FontWeight.Medium, color = CanvasPalette.warning(tone)),
                )
                if (!titlesOnly) {
                    BasicText(
                        path,
                        style = TextStyle(fontSize = density.zsp(12 * z), color = CanvasPalette.secondaryInk(tone), textAlign = TextAlign.Center),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RemoveButton(state, node)
                }
            }
            return@Box
        }

        if (titlesOnly) {
            Column(
                Modifier.fillMaxSize().padding((12 * z).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((6 * z).dp, Alignment.CenterVertically),
            ) {
                Icon(
                    PicoIcons.Outlined.Cube,
                    contentDescription = null,
                    tint = frameColor ?: CanvasPalette.ink(tone).copy(alpha = 0.78f),
                    modifier = Modifier.size((26 * z).dp),
                )
                BasicText(
                    displayName,
                    style = TextStyle(
                        fontSize = density.zsp(18 * z),
                        fontWeight = FontWeight.SemiBold,
                        color = CanvasPalette.ink(tone),
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            return@Box
        }

        Column(
            Modifier.fillMaxSize().padding((12 * z).dp),
            verticalArrangement = Arrangement.spacedBy((8 * z).dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(
                        CanvasPalette.ink(tone).copy(alpha = if (tone == CanvasTone.LIGHT) 0.05f else 0.08f),
                        RoundedCornerShape((10 * z).dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    PicoIcons.Outlined.Cube,
                    contentDescription = null,
                    tint = frameColor ?: CanvasPalette.ink(tone).copy(alpha = 0.78f),
                    modifier = Modifier.size((40 * z).dp),
                )
            }
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((2 * z).dp),
            ) {
                BasicText(
                    displayName,
                    style = TextStyle(
                        fontSize = density.zsp(17 * z),
                        fontWeight = FontWeight.SemiBold,
                        color = CanvasPalette.ink(tone),
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = if (scalePct != 100) {
                    "${VaultPaths.fileName(path)} · ${scalePct}%"
                } else {
                    VaultPaths.fileName(path)
                }
                BasicText(
                    meta,
                    style = TextStyle(
                        fontSize = density.zsp(12 * z),
                        color = CanvasPalette.secondaryInk(tone),
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val badgeShape = RoundedCornerShape(50)
        val badgeScale = z.coerceIn(0.65, 1.35)
        BasicText(
            "3D · $extLabel",
            style = TextStyle(
                fontSize = density.zsp(10.5 * badgeScale),
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.94f),
            ),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding((8 * badgeScale).dp)
                .background(Color(0xC812141A), badgeShape)
                .border(1.dp, Color.White.copy(alpha = 0.24f), badgeShape)
                .padding(horizontal = (7 * badgeScale).dp, vertical = (2.5 * badgeScale).dp),
        )
    }
}

// —— 分组框 ——

@Composable
private fun CanvasGroupView(state: CanvasState, node: CanvasNode) {
    val z = state.view.zoom
    val tone = state.tone
    val density = LocalDensity.current
    // 设了颜色：框线用图形版、组名用大字版；没设颜色用主文字色，随基调变
    val line = CanvasPalette.shown(node.color, CanvasUse.GRAPHIC, tone) ?: CanvasPalette.ink(tone).copy(alpha = 0.7f)
    val title = CanvasPalette.shown(node.color, CanvasUse.LARGE_TEXT, tone) ?: CanvasPalette.ink(tone)
    val fill = (CanvasPalette.raw(node.color) ?: CanvasPalette.ink(tone)).copy(alpha = 0.07f)
    val shape = RoundedCornerShape((16 * z).dp)
    Box(Modifier.fillMaxSize().background(fill, shape).border(max(1.0, 2 * z).dp, line, shape)) {
        GroupLabel(node.label?.takeIf { it.isNotEmpty() } ?: "分组", title, density.zsp(max(11.0, 20 * z)), z)
    }
}

@Composable
private fun BoxScope.GroupLabel(text: String, color: Color, size: TextUnit, z: Double) {
    BasicText(
        text,
        style = TextStyle(fontSize = size, fontWeight = FontWeight.SemiBold, color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.align(Alignment.TopStart).padding(horizontal = (14 * z).dp, vertical = (8 * z).dp).heightIn(min = 1.dp),
    )
}
