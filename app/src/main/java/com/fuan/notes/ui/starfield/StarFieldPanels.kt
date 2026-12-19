package com.fuan.notes.ui.starfield

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fuan.notes.core.ai.BuiltInSkills
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.markdown.InlineKind
import com.fuan.notes.core.markdown.InlineText
import com.fuan.notes.core.markdown.MarkdownRender
import com.fuan.notes.core.markdown.MdBlock
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.starfield.StarFieldArrangement
import com.fuan.notes.core.starfield.StarFieldCardSize
import com.fuan.notes.core.starfield.StarFieldCardText
import com.fuan.notes.core.starfield.StarFieldFilter
import com.fuan.notes.core.starfield.StarFieldLayout
import com.fuan.notes.core.starfield.StarFieldLook
import com.fuan.notes.core.starfield.StarReview
import com.fuan.notes.core.starfield.StarTagOption
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.ui.note.NotePalette
import com.fuan.notes.ui.note.WindowChromePalette
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.SliderDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Check
import kotlin.math.roundToInt

// 星图里的面板（star-map.md「面板与信息卡」「标签」、star-map-ai.md 第 2 节）。
// 尺寸按 AVP 的 pt 设计（1 m 处 1360 pt / m），实体缩放把 dp 换成同样的物理大小（见 StarScenePanels.ptScale）。
// 在固定的深色底上明确指定前景，避免系统浅色主题把正文变为黑色。

object StarPanelSizes {
    /** 标题：一行字，精简留白避免压住立体星系。 */
    val TitleW = 280.dp
    val TitleH = 40.dp
    val GroupW = 360.dp
    val GroupH = 56.dp
    val PutBackW = 128.dp
    val PutBackH = 56.dp
    /** 卡片：名片 0.44 × 0.30 m、阅读 0.56 × 0.47 m（× 1360 pt / m），下面再加一排横条 0.048 m。 */
    fun cardW(size: StarFieldCardSize): Dp = (size.width * 1360).dp
    fun cardH(size: StarFieldCardSize): Dp = (size.height * 1360).dp
    val BarH = (StarFieldController.BAR_HEIGHT * 1360).dp
    /** 左手面板：AVP 第四批 280 pt 宽、0.7 倍（实体缩放另乘 StarFieldPalm.SCALE）。 */
    val PalmW = 320.dp
    val PalmH = 460.dp
    val DockPillW = 460.dp
    /** 收起态悬浮底座。快捷提示位于展开面板底部。 */
    val DockPillH = 82.dp
    val DockDrawerW = 740.dp
    /** 展开态控制台面板：仅展开时启用，浮在底座药丸上方。 */
    val DockDrawerH = 276.dp
    /** 星夜回响：AI 对话与冥想浮卡（按内容自适应高度，贴底向上延展）。 */
    val ReflectionW = 500.dp
    val ReflectionMinH = 210.dp
    val ReflectionMaxH = 460.dp
}

private val titleShadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 10f)
internal val StarChrome = WindowChromePalette.forPaperTheme(NoteTheme.DARK)
private val starNote = NotePalette.forTheme(NoteTheme.DARK)
internal val StarInk = StarChrome.primary
internal val StarSecondary = StarChrome.secondary
private val StarMuted = StarChrome.tertiary
private val StarGlassLine = StarChrome.popupBorder
internal val StarGlass = Brush.verticalGradient(
    listOf(WindowChromePalette.BlackPopup.copy(alpha = 0.96f), WindowChromePalette.BlackBar.copy(alpha = 0.94f)),
)

/** 星名 / 分组名：细一档的字重，字距稍宽，白约 88%，外围一层很淡的暗色柔光。按 1 m 处的大小设计，实体按距离放大。 */
@Composable
fun StarTitleView(slot: StarPanelSlot, group: Boolean, onClick: (() -> Unit)? = null) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickMod = if (onClick != null && slot.alpha.floatValue > 0.05f) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    Box(
        Modifier.fillMaxSize().then(clickMod).graphicsLayer { alpha = slot.alpha.floatValue },
        contentAlignment = Alignment.Center,
    ) {
        if (group) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(40.dp).height(1.5.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, StarChrome.accentLink))))
                BasicText(
                    slot.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 202.dp),
                    style = TextStyle(color = StarInk, fontFamily = FontFamily.Serif, fontSize = 25.sp, letterSpacing = 4.sp, shadow = titleShadow),
                )
                BasicText(slot.memberCount.toString(), style = TextStyle(color = StarChrome.accentLink, fontSize = 19.sp, shadow = titleShadow))
            }
            return@Box
        }
        BasicText(
            slot.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = StarInk,
                fontSize = 19.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = 0.6.sp,
                shadow = titleShadow,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/** 聚拢后每团上方的组名：小字、比星名略亮一点。 */
@Composable
fun StarGatherNameView(slot: StarPanelSlot) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = slot.alpha.floatValue }, contentAlignment = Alignment.Center) {
        BasicText(
            slot.text,
            maxLines = 1,
            style = TextStyle(color = Color.White.copy(alpha = 0.72f), fontSize = 22.sp, letterSpacing = 2.sp, shadow = titleShadow),
        )
    }
}

/** 团的组名旁、选中的面前星的标题旁的「放回」：小、可见、单击可达（系统按钮）。 */
@Composable
fun StarPutBackView(slot: StarPanelSlot, onClick: () -> Unit) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = slot.alpha.floatValue }, contentAlignment = Alignment.Center) {
        if (slot.alpha.floatValue > 0f) {
            Button(
                onClick = onClick,
                leadingIcon = { Icon(StarIcons.PutBack, null, Modifier.size(16.dp)) },
                modifier = Modifier
                    .heightIn(min = 46.dp)
                    .semantics { contentDescription = if (slot.text.isEmpty()) "放回这颗星" else "放回 ${slot.text}" },
            ) { Text("放回", fontSize = 14.sp) }
        }
    }
}

/** 星图固定使用深色窗口色板，避免环境光改变文字对比度。 */
@Composable
fun StarPanelTheme(content: @Composable () -> Unit) {
    PicoTheme { Box(Modifier.vibrantEffect(Vibrant.None)) { content() } }
}

// —— 卡片 ——

@Composable
fun StarCardView(slot: StarCardSlot, size: StarFieldCardSize, controller: StarFieldController) {
    val path = slot.path
    Column(
        Modifier.fillMaxSize().graphicsLayer { alpha = slot.alpha.floatValue },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.width(StarPanelSizes.cardW(size)).height(StarPanelSizes.cardH(size))
                .clip(RoundedCornerShape(32.dp))
                .background(StarGlass)
                .border(1.dp, StarGlassLine, RoundedCornerShape(32.dp)),
        ) {
            if (path != null && slot.size == size) StarCardBody(path, size, slot, controller)
        }
        // 下方一排：关闭在左、半透明拖动胶囊居中（不套 backgroundMaterial，以免 vibrancy 平面截获前方 3D 拖动碰撞体射线）、锚定在右
        Row(
            Modifier.height(StarPanelSizes.BarH).padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (path != null) {
                CircleGlassButton(StarIcons.Close, "关闭卡片 ${VaultPaths.title(path)}") { controller.closeCard(path) }
                val activeDrag = slot.handleDragging
                val activeGaze = slot.handleGazed
                val pillBg = when {
                    activeDrag -> Color.White.copy(alpha = 0.28f)
                    activeGaze -> Color.White.copy(alpha = 0.20f)
                    else -> StarChrome.selectedRow
                }
                val pillBorder = when {
                    activeDrag -> Color.White.copy(alpha = 0.62f)
                    activeGaze -> Color.White.copy(alpha = 0.42f)
                    else -> StarChrome.activePillFill
                }
                val gripW = when {
                    activeDrag -> 84.dp
                    activeGaze -> 72.dp
                    else -> 56.dp
                }
                val gripColor = if (activeDrag || activeGaze) Color.White else StarSecondary
                Box(
                    Modifier.width((StarFieldController.HANDLE_WIDTH * 1360).dp).height(28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(pillBg)
                        .border(1.dp, pillBorder, RoundedCornerShape(14.dp))
                        .semantics { contentDescription = "拖动卡片 ${VaultPaths.title(path)}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.width(gripW).height(5.dp)
                            .clip(RoundedCornerShape(2.5.dp))
                            .background(gripColor),
                    )
                }
                CircleGlassButton(if (slot.anchored) StarIcons.PinFill else StarIcons.Pin, if (slot.anchored) "取消锚定 ${VaultPaths.title(path)}" else "锚定 ${VaultPaths.title(path)}") {
                    controller.toggleAnchor(path)
                }
            }
        }
    }
}

@Composable
private fun CircleGlassButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        size = IconButtonDefaults.iconButtonSize(46.dp),
        modifier = Modifier.size(46.dp).clip(CircleShape).background(StarGlass).semantics { contentDescription = label },
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent),
    ) { Icon(icon, null, Modifier.size(20.dp)) }
}

@Composable
private fun StarCardBody(path: String, size: StarFieldCardSize, slot: StarCardSlot, controller: StarFieldController) {
    val repo = controller.repo
    val index = repo.index
    val note = index.notes[path]
    val folderColor = controller.scene.folderColor(path)?.let { c ->
        fun e(x: Float) = (Math.pow(x.toDouble().coerceIn(0.0, 1.0), 1 / 2.2) * 255).roundToInt()
        Color(e(c.x), e(c.y), e(c.z))
    } ?: Color.White
    val reading = size == StarFieldCardSize.READING
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(folderColor))
            Spacer(Modifier.width(10.dp))
            Text(
                VaultPaths.title(path),
                fontSize = if (reading) 30.sp else 25.sp,
                color = StarInk,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { controller.toggleSize(path) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = StarInk),
                leadingIcon = { Icon(if (reading) StarIcons.Collapse else StarIcons.Expand, null, Modifier.size(16.dp)) },
                modifier = Modifier.semantics { contentDescription = if (reading) "收起 ${VaultPaths.title(path)}" else "展开 ${VaultPaths.title(path)}" },
            ) { Text(if (reading) "收起" else "展开", fontSize = 14.sp) }
            Button(
                onClick = { controller.edit(path) },
                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = StarInk),
                leadingIcon = { Icon(StarIcons.Edit, null, Modifier.size(16.dp)) },
                modifier = Modifier.semantics { contentDescription = "编辑 ${VaultPaths.title(path)}" },
            ) { Text("编辑", fontSize = 14.sp) }
        }
        val tags = note?.parsed?.tags.orEmpty()
        val parent = VaultPaths.parent(path)
        Text(
            listOfNotNull(parent.ifEmpty { null }, tags.takeIf { it.isNotEmpty() }?.joinToString("  ") { "#$it" }).joinToString("  ·  ").ifEmpty { "根目录" },
            fontSize = 16.sp, color = StarSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 20.dp),
        )
        val created = note?.file?.created ?: 0L
        Text(
            StarFieldCardText.stats(index.backlinkCount(path), index.outLinks(path).count { it.targetPath != null }, created),
            fontSize = 15.sp, color = StarMuted, maxLines = 1,
            modifier = Modifier.padding(top = 2.dp, start = 20.dp, bottom = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(34.dp).height(1.dp).background(StarChrome.accentLink.copy(alpha = 0.74f)))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.12f)))
        }
        val text = note?.text.orEmpty()
        if (reading) {
            Box(Modifier.weight(1f)) { StarReader(text, path, slot, controller) }
        } else {
            // 名片：正文开头几行仅用于阅读，尺寸切换由标题栏按钮负责。
            val preview = remember(text) { previewText(text) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .semantics { contentDescription = "卡片正文 ${VaultPaths.title(path)}" },
            ) {
                Text(preview, fontSize = 19.sp, lineHeight = 31.sp, color = StarInk, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
        }
        val aiUiVisible = AiServices.isUiVisible
        val ai = controller.ai
        if (aiUiVisible && ai != null && ai.isAvailable) {
            val context = LocalContext.current
            val title = VaultPaths.title(path)
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { CloudAiConsent.runWithConsent(context) { ai.exploreRelated(path) } },
                    enabled = !ai.isBusy,
                    size = ButtonDefaults.Small,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StarChrome.accentLink.copy(alpha = 0.14f),
                        contentColor = StarChrome.accentLink,
                    ),
                    leadingIcon = { Icon(StarIcons.Graph, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "探索关联 $title" },
                ) { Text("探索关联", fontSize = 14.sp, maxLines = 1, softWrap = false) }
                Button(
                    onClick = { CloudAiConsent.runWithConsent(context) { ai.inspireFollowUp(path) } },
                    enabled = !ai.isBusy,
                    size = ButtonDefaults.Small,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.07f),
                        contentColor = StarInk,
                    ),
                    leadingIcon = { Icon(StarIcons.Sparkle, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "启发追问 $title" },
                ) { Text("启发追问", fontSize = 14.sp, maxLines = 1, softWrap = false) }
                Button(
                    onClick = { CloudAiConsent.runWithConsent(context) { ai.buildContextCanvas(path) } },
                    enabled = !ai.isBusy,
                    size = ButtonDefaults.Small,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.07f),
                        contentColor = StarInk,
                    ),
                    leadingIcon = { Icon(StarIcons.Canvas, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "做成脉络画布 $title" },
                ) { Text("做成脉络画布", fontSize = 14.sp, maxLines = 1, softWrap = false) }
            }
        }
    }
}

private fun previewText(text: String): String {
    val blocks = MarkdownRender.blocks(text)
    return blocks.mapNotNull {
        when (it) {
            is MdBlock.Paragraph -> it.inline.text
            is MdBlock.ListItem -> "· " + it.inline.text
            is MdBlock.Quote -> it.inline.text
            else -> null
        }
    }.joinToString("\n").take(400)
}

/**
 * 阅读尺寸的正文：排版同 PICO 笔记阅读态（行高 1.65、标题 1.9 / 1.55 / 1.3 / 1.16 / 1.08 / 1 倍），可以滚动；
 * 点双链 = 在星图里选中那颗星（当前卡换成那一篇）；点标签不做事。不能编辑（要编辑点「编辑」）。
 */
@Composable
private fun StarReader(text: String, path: String, slot: StarCardSlot, controller: StarFieldController) {
    val index = controller.repo.index
    val body = controller.repo.settings.typography.body.coerceAtLeast(18)
    val blocks = remember(text, index, path) {
        val parsed = MarkdownRender.blocks(text) { t -> index.resolve(t, path) != null }
            .dropWhile { it is MdBlock.Frontmatter || it is MdBlock.Properties }
        val first = parsed.firstOrNull() as? MdBlock.Heading
        if (first?.level == 1 && first.inline.text.trim() == VaultPaths.title(path)) parsed.drop(1) else parsed
    }
    val list = rememberLazyListState()
    LaunchedEffect(slot.generation, path) { list.scrollToItem(0) }
    StarCardScroll.register(path, list)
    val base = TextStyle(fontSize = body.sp, lineHeight = (body * 1.65f).sp, color = StarInk, fontWeight = if (body <= 17) FontWeight.Medium else FontWeight.Normal)
    Box(Modifier.fillMaxWidth().fillMaxHeight()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(blocks) { i, block ->
                Box(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else if (block is MdBlock.Heading) (body * 1.2f).dp else (body * 0.6f).dp)) {
                    when (block) {
                        is MdBlock.Heading -> {
                            val s = body * when (block.level) { 1 -> 1.9f; 2 -> 1.55f; 3 -> 1.3f; 4 -> 1.16f; 5 -> 1.08f; else -> 1f }
                            Inline(block.inline, base.copy(fontSize = s.sp, lineHeight = (s * 1.3f).sp, fontWeight = FontWeight.SemiBold), path, controller)
                        }
                        is MdBlock.Paragraph -> Inline(block.inline, base, path, controller)
                        is MdBlock.ListItem -> Row(
                            Modifier.padding(start = (block.depth * 22).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            when {
                                block.checked != null -> Box(
                                    Modifier.width((body * 1.6f).dp).padding(top = (body * 0.25f).dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    StarTaskBox(checked = block.checked == true, color = StarSecondary)
                                }
                                else -> BasicText(block.ordinal ?: "•", style = base.copy(color = StarSecondary), modifier = Modifier.width((body * 1.6f).dp))
                            }
                            Inline(block.inline, if (block.checked == true) base.copy(color = StarSecondary, textDecoration = TextDecoration.LineThrough) else base, path, controller, Modifier.weight(1f))
                        }
                        is MdBlock.QuoteTask -> Row(Modifier.height(IntrinsicSize.Min)) {
                            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(StarMuted))
                            Spacer(Modifier.width(14.dp))
                            Box(
                                Modifier.width((body * 1.6f).dp).padding(top = (body * 0.25f).dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                StarTaskBox(checked = block.checked, color = StarSecondary)
                            }
                            Inline(block.inline, if (block.checked) base.copy(color = StarSecondary, textDecoration = TextDecoration.LineThrough) else base, path, controller, Modifier.weight(1f))
                        }
                        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(StarMuted))
                            Spacer(Modifier.width(14.dp))
                            Inline(block.inline, base.copy(color = StarSecondary), path, controller, Modifier.weight(1f))
                        }
                        is MdBlock.Code -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.15f)).padding(12.dp)) {
                            BasicText(block.text, style = base.copy(fontFamily = FontFamily.Monospace, fontSize = (body * 0.9f).sp, fontWeight = FontWeight.Normal))
                        }
                        is MdBlock.Table -> StarTable(block, base)
                        is MdBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(StarMuted))
                        is MdBlock.Image -> BasicText("［图片 ${block.target}］", style = base.copy(color = StarSecondary))
                        is MdBlock.Frontmatter, is MdBlock.Properties -> Unit
                    }
                }
            }
        }
        if (list.canScrollForward) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(22.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, WindowChromePalette.BlackBar.copy(alpha = 0.98f)))),
            )
        }
        ScrollIndicator(state = list)
    }
}

/** 名片展开与草稿预览使用同一列宽规则，长文本换行，列数多时整表水平滚动。 */
@Composable
internal fun StarTable(table: MdBlock.Table, style: TextStyle) {
    val rows = remember(table) { listOf(table.header) + table.rows }
    val widths = remember(rows, style.fontSize) {
        List(rows.maxOf { it.size }) { column ->
            val chars = rows.maxOf { it.getOrNull(column)?.text.orEmpty().length }
            (chars.coerceIn(5, 11) * style.fontSize.value + 20f).dp
        }
    }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        rows.forEachIndexed { index, cells ->
            val background = when {
                index == 0 -> StarChrome.accentLink.copy(alpha = 0.12f)
                index % 2 == 0 -> Color.White.copy(alpha = 0.04f)
                else -> Color.Transparent
            }
            val cellStyle = if (index == 0) style.copy(color = StarChrome.accentLink, fontWeight = FontWeight.SemiBold) else style
            Row(Modifier.background(background)) {
                widths.forEachIndexed { column, width ->
                    BasicText(
                        cells.getOrNull(column)?.text.orEmpty(),
                        modifier = Modifier.width(width).padding(horizontal = 10.dp, vertical = 6.dp),
                        style = cellStyle,
                    )
                }
            }
        }
    }
}

@Composable
internal fun StarTaskBox(checked: Boolean, color: Color) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        Modifier
            .size(16.dp)
            .clip(shape)
            .border(1.5.dp, color, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(PicoIcons.Outlined.Check, contentDescription = null, modifier = Modifier.size(12.dp), tint = color)
        }
    }
}

@Composable
private fun Inline(inline: InlineText, style: TextStyle, from: String, controller: StarFieldController, modifier: Modifier = Modifier) {
    val link = starNote.link
    val tag = starNote.tag
    val annotated = remember(inline) {
        buildAnnotatedString {
            append(inline.text)
            inline.spans.forEach { s ->
                val st = when (s.kind) {
                    InlineKind.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
                    InlineKind.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                    InlineKind.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    InlineKind.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
                    InlineKind.HIGHLIGHT -> SpanStyle(background = starNote.link.copy(alpha = 0.24f))
                    InlineKind.WIKILINK, InlineKind.LINK, InlineKind.EMBED -> SpanStyle(color = link)
                    InlineKind.WIKILINK_UNRESOLVED -> SpanStyle(color = starNote.unresolved)
                    InlineKind.TAG -> SpanStyle(color = tag)
                }
                addStyle(st, s.start, s.end)
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val wikis = inline.spans.filter { it.kind == InlineKind.WIKILINK }
    BasicText(
        annotated, style = style, onTextLayout = { layout = it },
        modifier = modifier.then(
            if (wikis.isEmpty()) Modifier else Modifier.pointerInput(inline) {
                detectTapGestures { pos ->
                    val l = layout ?: return@detectTapGestures
                    val offset = l.getOffsetForPosition(pos)
                    val span = wikis.lastOrNull { offset in it.start until it.end } ?: return@detectTapGestures
                    span.target?.let { controller.followLink(it, from) }
                }
            },
        ),
    )
}

/** 阅读卡的滚动状态（调试脚本用来程序化滚动）。 */
object StarCardScroll {
    val lists = HashMap<String, androidx.compose.foundation.lazy.LazyListState>()
    fun register(path: String, state: androidx.compose.foundation.lazy.LazyListState) { lists[path] = state }
}

// —— 左手面板与随身面板 ——

/** 左手面板：语音（最大、居中；AI 运行中变「停止」）、撤销（改过标签时）、还原、复位、排布三段、退出。只放按钮，不显示识别出的文字。 */
@Composable
fun StarPalmPanel(controller: StarFieldController, onRestore: () -> Unit, onReset: () -> Unit, onArrange: (StarFieldArrangement) -> Unit, onExit: () -> Unit) {
    val aiUiVisible = AiServices.isUiVisible
    Column(
        Modifier.width(280.dp).clip(RoundedCornerShape(28.dp)).background(StarGlass)
            .border(1.dp, StarGlassLine, RoundedCornerShape(28.dp)).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (aiUiVisible) {
            VoiceButton(controller, big = true)
            AiHint(controller)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(StarIcons.PutBack, "还原", onRestore)
            SmallButton(StarIcons.Recenter, "复位", onReset)
        }
        UndoButton(controller)
        ArrangeSegments(controller.arrangement, onArrange)
        SmallButton(StarIcons.Exit, "退出星图", onExit)
    }
}

/**
 * 「语音」按钮（star-map-ai.md 第 2 节）：空闲麦克风 → 录音中蓝底发送 → 识别/运行中（含剧本）红底停止。
 * AI 服务没配齐时置灰（[AiHint] 提示去设置）；剧本模式不需要 AI 服务，运行中照样可以按「停止」。
 */
@Composable
fun VoiceButton(controller: StarFieldController, big: Boolean) {
    val ai = controller.ai
    val listening = ai?.isListening == true
    val busy = ai?.isBusy == true
    val enabled = ai != null && (busy || ai.isAvailable)
    val label = when {
        listening -> "发送语音"
        busy -> "停止"
        enabled -> "语音"
        else -> "语音（未配置 AI 服务）"
    }
    val colors = when {
        listening -> IconButtonDefaults.iconButtonColors(
            containerColor = PicoTheme.colorScheme.interaction,
            contentColor = PicoTheme.colorScheme.labelPrimaryLight,
        )
        busy -> IconButtonDefaults.iconButtonColors(
            containerColor = PicoTheme.colorScheme.error,
            contentColor = PicoTheme.colorScheme.labelPrimaryLight,
        )
        !enabled -> IconButtonDefaults.iconButtonColors(
            containerColor = StarChrome.micDisabledContainer,
            contentColor = StarChrome.micDisabledContent,
        )
        else -> IconButtonDefaults.iconButtonColors(
            containerColor = if (big) StarChrome.micIdleContainer else Color.Transparent,
            contentColor = if (big) StarChrome.micIdleContent else StarInk,
        )
    }
    val context = LocalContext.current
    val btnSize = if (big) 62.dp else 44.dp
    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        IconButton(
            onClick = {
                val a = ai ?: return@IconButton
                if (a.isBusy) a.pressVoice()
                else CloudAiConsent.runWithConsent(context) { a.pressVoice() }
            },
            enabled = enabled,
            size = IconButtonDefaults.iconButtonSize(btnSize),
            colors = colors,
            modifier = Modifier.size(btnSize).semantics { contentDescription = label },
        ) {
            Icon(
                when {
                    listening -> StarIcons.Send
                    busy -> StarIcons.Close
                    else -> StarIcons.Mic
                },
                null,
                Modifier.size(if (big) 22.dp else 20.dp),
            )
        }
    }
}

/** 置灰的原因（没配齐 AI 服务、没有麦克风权限）：一行小字。不显示识别出的文字。 */
@Composable
fun AiHint(controller: StarFieldController, compact: Boolean = false) {
    val ai = controller.ai ?: return
    val text = when {
        ai.isBusy -> null
        !ai.isAvailable -> if (compact) "在设置 → AI 服务中配置" else "在设置 → AI 服务中配置（缺 ${AiServices.missing.joinToString("、") { it.title }}）"
        ai.microphoneDenied -> "没有麦克风权限：在系统设置中打开"
        else -> null
    } ?: return
    if (compact) {
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(StarGlass).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(text, fontSize = 12.sp, color = StarSecondary, maxLines = 1)
        }
    } else {
        Text(text, fontSize = 12.sp, color = StarMuted, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** 「撤销」：这次请求改过标签时出现，一次撤回这次请求里的全部标签改动（star-map-ai.md 第 8 节）。 */
@Composable
fun UndoButton(controller: StarFieldController) {
    val ai = controller.ai ?: return
    if (!ai.canUndoTags) return
    SmallButton(StarIcons.Undo, "撤销") { controller.undoTags() }
}

@Composable
private fun SmallButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(14.dp)) },
        modifier = Modifier.semantics { contentDescription = label },
    ) { Text(if (label == "退出星图") "退出" else label, fontSize = 13.sp) }
}

@Composable
private fun ArrangeSegments(current: StarFieldArrangement, onArrange: (StarFieldArrangement) -> Unit) {
    SegmentControl(modifier = Modifier.fillMaxWidth()) {
        StarFieldArrangement.entries.forEach { mode ->
            SegmentItem(
                selected = mode == current,
                onClick = { onArrange(mode) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "按${mode.label}排布" },
                title = { Text(mode.label, fontSize = 16.sp, color = if (mode == current) StarChrome.segmentSelectedText else StarChrome.segmentUnselectedText) },
            )
        }
    }
}

@Composable
private fun QuickPrompt(label: String, ai: Boolean = false, customSkill: Boolean = false, onClick: () -> Unit) {
    val bg = when {
        customSkill -> com.fuan.notes.ui.theme.FuanColors.AiTintDark
        ai -> StarChrome.accentLink.copy(alpha = 0.14f)
        else -> WindowChromePalette.BlackPopup
    }
    val border = when {
        customSkill -> com.fuan.notes.ui.theme.FuanColors.AiBorderDark
        ai -> StarChrome.accentLink.copy(alpha = 0.34f)
        else -> StarGlassLine
    }
    val tint = if (customSkill) com.fuan.notes.ui.theme.FuanColors.AiAccentDark else StarChrome.accentLink
    Button(
        onClick = onClick,
        size = ButtonDefaults.Small,
        colors = ButtonDefaults.buttonColors(containerColor = bg, contentColor = StarInk),
        modifier = Modifier.border(1.dp, border, CircleShape).semantics { contentDescription = label },
    ) {
        if (ai || customSkill) {
            Icon(StarIcons.Sparkle, null, Modifier.size(14.dp), tint = tint)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun QuickPromptSection(controller: StarFieldController, onCollapseMenu: () -> Unit) {
    val aiUiVisible = AiServices.isUiVisible
    val ai = controller.ai
    if (controller.repo.index.notes.size == 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickPrompt("回顾这篇笔记") { controller.review(StarReview.RECENT) }
        }
        return
    }
    if (aiUiVisible && ai != null && ai.isAvailable) {
        val context = LocalContext.current
        val allStarSkills = remember(controller.repo.skills, controller.repo.settings.disabledBuiltInSkills) {
            controller.repo.allSkillsFor(SkillScene.STAR_MAP)
        }
        val customPinned = allStarSkills.filter { !it.builtIn && it.enabled && it.pinned }
        val builtInEnabled = allStarSkills.filter { it.builtIn && it.enabled }
        // 最多展示 4 项星图 AI 技能（自建置顶优先，余位由内置样板补足，保持底部两排秩序）
        val aiSlots: List<SpatialSkill> = (customPinned + builtInEnabled).take(4)

        fun runStarSlot(skill: SpatialSkill) {
            CloudAiConsent.runWithConsent(context) {
                onCollapseMenu()
                if (!skill.builtIn) {
                    ai.launchSkill(skill)
                } else {
                    when (skill.id) {
                        BuiltInSkills.STAR_RECENT_FOCUS -> ai.summarizeRecentFocus()
                        BuiltInSkills.STAR_TODOS_PLANS -> ai.findTodosAndPlans()
                        BuiltInSkills.STAR_HIDDEN_LINKS -> ai.discoverHiddenLinks(controller.scene.selectedPath)
                        BuiltInSkills.STAR_CROSS_DOMAIN -> ai.sparkCrossDomainIdea()
                        else -> ai.launchSkill(skill)
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickPrompt("随机回顾一篇") { controller.review(StarReview.RANDOM) }
                QuickPrompt("看看最近修改") { controller.review(StarReview.RECENT) }
                aiSlots.getOrNull(0)?.let { slot ->
                    QuickPrompt(slot.name, ai = true, customSkill = !slot.builtIn) { runStarSlot(slot) }
                }
            }
            val secondRow = aiSlots.drop(1)
            if (secondRow.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    secondRow.forEach { slot ->
                        QuickPrompt(slot.name, ai = true, customSkill = !slot.builtIn) { runStarSlot(slot) }
                    }
                }
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickPrompt("随机回顾一篇") { controller.review(StarReview.RANDOM) }
            QuickPrompt("看看最近修改") { controller.review(StarReview.RECENT) }
            QuickPrompt("重温最早一篇") { controller.review(StarReview.EARLIEST) }
        }
    }
}

/** 随头转动的紧凑底座。常用快捷提示放在展开面板底部。 */
@Composable
fun StarCompanionDockPill(
    controller: StarFieldController,
    menuOpen: Boolean,
    onToggleMenu: () -> Unit,
    onRestore: () -> Unit,
    onExit: () -> Unit,
) {
    val aiUiVisible = AiServices.isUiVisible
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier
                .clip(RoundedCornerShape(36.dp))
                .background(StarGlass)
                .border(1.dp, StarGlassLine, RoundedCornerShape(36.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon2(
                if (menuOpen) StarIcons.ChevronDown else StarIcons.DockMenu,
                if (menuOpen) "收起星图面板" else "展开星图面板",
                onToggleMenu,
            )
            if (aiUiVisible) {
                VoiceButton(controller, big = true)
            }
            if (controller.hasFrontOrHighlight) {
                Icon2(StarIcons.PutBack, "归位", onRestore)
            }
            Icon2(StarIcons.Exit, "退出星图", onExit)
        }
    }
}

/** 展开态悬浮控制台：仅在展开菜单时启用，避免收起态透明层挡住视场。 */
@Composable
fun StarCompanionDockDrawer(
    controller: StarFieldController,
    onRestore: () -> Unit,
    onArrange: (StarFieldArrangement) -> Unit,
    filterScrollState: ScrollState = rememberScrollState(),
    onCollapseMenu: () -> Unit = {},
) {
    val aiUiVisible = AiServices.isUiVisible
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (aiUiVisible) {
            AiHint(controller, compact = true)
            Spacer(Modifier.height(6.dp))
        }
        Column(
            Modifier
                .clip(RoundedCornerShape(28.dp))
                .background(StarGlass)
                .border(1.dp, StarGlassLine, RoundedCornerShape(28.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 第一排：排布分段器（显式设宽防 Pitfall #34）+ 水平旋转 / 归位 / 复位 / 撤销
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.width(240.dp)) { ArrangeSegments(controller.arrangement, onArrange) }
                Icon2(StarIcons.RotateLeft, "向左转") { controller.rotate(20f) }
                Icon2(StarIcons.RotateRight, "向右转") { controller.rotate(-20f) }
                Icon2(StarIcons.PutBack, "归位", onRestore)
                Icon2(StarIcons.Recenter, "复位") { controller.resetViewNow() }
                if (controller.ai?.canUndoTags == true) Icon2(StarIcons.Undo, "撤销") { controller.undoTags() }
            }

            // 第二排：随排布模式三态联动（星座文件夹 / 一级标签 / 单游标时间巡航条）
            when (controller.arrangement) {
                StarFieldArrangement.FOLDER -> {
                    val folders = controller.folderNames
                    if (folders.isNotEmpty()) {
                        FolderFilterRow(
                            folders = folders,
                            focused = controller.focusedFolder,
                            scrollState = filterScrollState,
                            onSelect = { controller.focusFolder(it) },
                        )
                    }
                }
                StarFieldArrangement.TAG -> {
                    val tags = controller.tagOptions
                    if (tags.isNotEmpty()) {
                        TagFilterRow(
                            tags = tags,
                            focused = (controller.activeFilter as? StarFieldFilter.Tag)?.tagGroup,
                            scrollState = filterScrollState,
                            onSelect = { controller.focusTag(it) },
                        )
                    }
                }
                StarFieldArrangement.TIME -> {
                    if (controller.timeBounds != null) {
                        TimeScrubberRow(
                            progress = controller.timeCursorProgress,
                            minLabel = controller.timeMinLabel,
                            maxLabel = controller.timeMaxLabel,
                            currentLabel = controller.timeCursorLabel,
                            onResetAll = { controller.scrubTime(null) },
                            onScrub = { controller.scrubTime(it) },
                        )
                    }
                }
            }

            // 第三排：常用提示词入口（2 项本地 + 4 项 AI 只读探索；未配 AI 时单排本地回顾）。
            if (controller.showQuickPrompts) QuickPromptSection(controller, onCollapseMenu)
        }
    }
}

/**
 * 星夜回响：温和的语音冥想 / 笔记对话浮卡（随正文自适应高度，仅超长时滚动）。
 */
@Composable
fun StarReflectionView(
    text: String,
    scrollState: ScrollState = rememberScrollState(),
    onContinueVoice: () -> Unit,
    onDismiss: () -> Unit,
    onSaveAsSkill: (() -> Unit)? = null,
    saveStatusText: String? = null,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(text) { scrollState.scrollTo(0) }
    Column(
        modifier
            .width(StarPanelSizes.ReflectionW)
            .heightIn(min = StarPanelSizes.ReflectionMinH, max = StarPanelSizes.ReflectionMaxH)
            .clip(RoundedCornerShape(28.dp))
            .background(StarGlass)
            .border(1.dp, StarGlassLine, RoundedCornerShape(28.dp))
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(StarIcons.Sparkle, null, Modifier.size(15.dp), tint = StarChrome.accentLink)
            Text(
                "星夜回响",
                fontSize = 14.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                color = StarInk,
                letterSpacing = 1.sp,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 68.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(end = if (scrollState.maxValue > 0) 10.dp else 0.dp)
                    .semantics { contentDescription = "星夜回响正文" },
            ) {
                Text(
                    text,
                    fontSize = 16.sp,
                    lineHeight = 26.sp,
                    color = StarInk,
                )
            }
            if (scrollState.maxValue > 0) {
                ScrollIndicator(state = scrollState, orientation = Orientation.Vertical)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!saveStatusText.isNullOrBlank()) {
                Text(
                    saveStatusText,
                    fontSize = 12.sp,
                    color = com.fuan.notes.ui.theme.FuanColors.SuccessDark,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (onSaveAsSkill != null) {
                Button(
                    onClick = onSaveAsSkill,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = com.fuan.notes.ui.theme.FuanColors.AiTintDark,
                        contentColor = com.fuan.notes.ui.theme.FuanColors.AiAccentDark,
                    ),
                    modifier = Modifier.semantics { contentDescription = "存为技能" },
                ) { Text("✨ 存为技能", fontSize = 12.sp) }
                Spacer(Modifier.weight(1f))
            }
            Button(
                onClick = onContinueVoice,
                colors = ButtonDefaults.buttonColors(
                    containerColor = StarChrome.controlFill,
                    contentColor = StarInk,
                ),
                leadingIcon = { Icon(StarIcons.Mic, null, Modifier.size(14.dp)) },
                modifier = Modifier.semantics { contentDescription = "继续对话" },
            ) { Text("继续对话", fontSize = 13.sp) }
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent,
                    contentColor = StarSecondary,
                ),
                modifier = Modifier.semantics { contentDescription = "收起星夜回响" },
            ) { Text("收起", fontSize = 13.sp) }
        }
    }
}

@Composable
private fun FilterChipButton(
    text: String,
    selected: Boolean,
    contentDescription: String,
    dotColor: Color? = null,
    onClick: () -> Unit,
) {
    val activeBg = StarChrome.activePillFill
    val activeBorder = StarChrome.accentLink.copy(alpha = 0.38f)
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) activeBg else Color.Transparent,
            contentColor = StarInk,
        ),
        leadingIcon = dotColor?.let { c -> { Box(Modifier.size(8.dp).clip(CircleShape).background(c)) } },
        modifier = Modifier
            .then(if (selected) Modifier.border(1.dp, activeBorder, RoundedCornerShape(20.dp)) else Modifier)
            .semantics { this.contentDescription = contentDescription },
    ) { Text(text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun FolderFilterRow(
    folders: List<String>,
    focused: String?,
    scrollState: ScrollState,
    onSelect: (String?) -> Unit,
) {
    Row(
        Modifier
            .widthIn(max = 680.dp)
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilterChipButton(
            text = "全部",
            selected = focused == null,
            contentDescription = "显示全部星系",
            onClick = { onSelect(null) },
        )
        folders.forEachIndexed { idx, folder ->
            val dotColor = Color(0xFF000000L or StarFieldLook.palette[idx % StarFieldLook.palette.size].toLong())
            FilterChipButton(
                text = folder,
                selected = focused == folder,
                contentDescription = "聚焦星系 $folder",
                dotColor = dotColor,
                onClick = { onSelect(folder) },
            )
        }
    }
}

@Composable
private fun TagFilterRow(
    tags: List<StarTagOption>,
    focused: String?,
    scrollState: ScrollState,
    onSelect: (String?) -> Unit,
) {
    Row(
        Modifier
            .widthIn(max = 680.dp)
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilterChipButton(
            text = "全部",
            selected = focused == null,
            contentDescription = "显示全部标签",
            onClick = { onSelect(null) },
        )
        tags.forEach { option ->
            val untagged = option.key == StarFieldLayout.UNTAGGED
            val chipText = if (untagged) option.label else "#${option.label}"
            val cd = if (untagged) "聚焦无标签笔记" else "聚焦标签 ${option.label}"
            FilterChipButton(
                text = chipText,
                selected = focused == option.key,
                contentDescription = cd,
                onClick = { onSelect(option.key) },
            )
        }
    }
}

@Composable
private fun TimeScrubberRow(
    progress: Float?,
    minLabel: String,
    maxLabel: String,
    currentLabel: String,
    onResetAll: () -> Unit,
    onScrub: (Float) -> Unit,
) {
    Row(
        Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FilterChipButton(
            text = "全部",
            selected = progress == null,
            contentDescription = "显示全部时间",
            onClick = onResetAll,
        )
        Text(
            minLabel,
            fontSize = 13.sp,
            color = StarSecondary,
            maxLines = 1,
            softWrap = false,
        )
        Slider(
            value = progress ?: 0.5f,
            onValueChange = onScrub,
            valueRange = 0f..1f,
            sliderSpec = SliderDefaults.Small,
            colors = SliderDefaults.sliderColors(
                trackColor = Color.White.copy(alpha = 0.16f),
                progressColor = if (progress != null) StarChrome.accentLink else Color.White.copy(alpha = 0.28f),
                progressHighColor = StarChrome.accentLink,
                thumbColor = if (progress != null) StarInk else StarSecondary,
                thumbHighColor = StarInk,
            ),
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "时间巡航条" },
        )
        Text(
            maxLabel,
            fontSize = 13.sp,
            color = StarSecondary,
            maxLines = 1,
            softWrap = false,
        )
        Box(
            Modifier.widthIn(min = 66.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                if (progress != null && currentLabel.isNotEmpty()) currentLabel else "全时段",
                fontSize = 14.sp,
                fontWeight = if (progress != null) FontWeight.Medium else FontWeight.Normal,
                color = if (progress != null) StarChrome.accentLink else StarMuted,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun Icon2(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        size = IconButtonDefaults.iconButtonSize(52.dp),
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent),
        modifier = Modifier.size(52.dp).semantics { contentDescription = label },
    ) { Icon(icon, null, Modifier.size(22.dp)) }
}

@Composable
fun StarEmptyPanel(aiAvailable: Boolean, onExit: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(32.dp)).background(StarGlass).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("这个仓库还没有笔记", fontSize = 20.sp, color = StarInk)
        val hint = if (aiAvailable) "轻点麦克风，说出你的第一个想法" else "回到窗口创建笔记，它会出现在这里"
        Text(hint, fontSize = 17.sp, color = StarSecondary)
        Button(onClick = onExit, modifier = Modifier.semantics { contentDescription = "退出星图" }) { Text("退出星图") }
    }
}

/** 载入提示（超过 200 篇时）。 */
@Composable
fun StarLoadingPanel(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Color.White.copy(alpha = 0.6f), fontSize = 18.sp, shadow = titleShadow))
    }
}
