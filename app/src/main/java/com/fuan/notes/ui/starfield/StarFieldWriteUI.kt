package com.fuan.notes.ui.starfield

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fuan.notes.core.ai.CanvasNotice
import com.fuan.notes.core.ai.WritePreview
import com.fuan.notes.core.markdown.MarkdownRender
import com.fuan.notes.core.markdown.MdBlock
import com.fuan.notes.core.starfield.StarFieldCardFrame
import com.fuan.notes.core.starfield.StarFieldCardSize
import com.fuan.notes.core.starfield.StarFieldWrite
import com.fuan.notes.core.starfield.StarTagFloat
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.max

// 星图 AI 的「写」类界面（star-map-ai.md 第 4、7、8 节；visionOS `StarFieldWriteUI.swift`）：
// - 预览卡：新建笔记、移除标签之前先给用户看，确认才写。外壳同信息卡（系统玻璃、阅读尺寸、可滚动），叠在已开的卡片前面；
//   不进卡片堆（不算 AI 的上下文）。
// - 标签名浮出：每颗被改的星旁短暂浮出新标签名（小字），约 1 秒后淡去。

/** 预览卡的内容。 */
sealed interface StarPreviewModel {
    data class Note(val title: String, val location: String, val body: String) : StarPreviewModel
    data class Tags(val rows: List<Pair<String, String>>) : StarPreviewModel

    companion object {
        fun from(p: WritePreview, index: VaultIndex): StarPreviewModel = when (p) {
            is WritePreview.NewNote -> {
                val d = p.draft
                val folder = VaultPaths.parent(d.path)
                Note(d.title, (folder.ifEmpty { "仓库根目录" }) + " / " + d.path.substringAfterLast('/'), stripTitle(d.content))
            }
            is WritePreview.Tags -> {
                val c = p.change
                val change = (c.add.map { "+ #$it" } + c.remove.map { "− #$it" }).joinToString("  ")
                Tags(c.paths.map { (index.notes[it]?.title ?: VaultPaths.title(it)) to change })
            }
        }

        /** 正文开头的「# 标题」已在卡片标题里显示，不重复。 */
        fun stripTitle(text: String): String {
            val lines = text.lines().toMutableList()
            if (lines.firstOrNull()?.startsWith("# ") == true) {
                lines.removeAt(0)
                while (lines.firstOrNull()?.isBlank() == true) lines.removeAt(0)
            }
            return lines.joinToString("\n")
        }
    }
}

/** 预览卡：一次只有一张；[ask] 等用户点「确认 / 取消」，协程被取消（停止、退出、新请求）时收起并返回 false。 */
class StarPreviewCard(val entity: Entity) {
    var model by mutableStateOf<StarPreviewModel?>(null)
        private set
    val alpha = mutableFloatStateOf(0f)
    private var opacity = 0f
    private var showing = false
    private var pending: CancellableContinuation<Boolean>? = null
    var reduceMotion = false

    val isShowing: Boolean get() = pending != null

    suspend fun ask(m: StarPreviewModel, frame: StarFieldCardFrame, ptScale: Float): Boolean {
        answer(false)
        model = m
        // 面板含下方的按钮一排：与信息卡同一套尺寸换算
        entity.place(frame.center, frame.yaw, 0f, ptScale)
        showing = true
        return suspendCancellableCoroutine { c ->
            pending = c
            c.invokeOnCancellation { if (pending === c) { pending = null; showing = false } }
        }
    }

    /** 给出答案并收起（没有在等的就只收起）。 */
    fun answer(ok: Boolean) {
        val c = pending
        pending = null
        showing = false
        if (c != null && c.isActive) c.resume(ok)
    }

    /** 淡入淡出（约 0.25 秒）。 */
    fun tick(dt: Float) {
        val goal = if (showing) 1f else 0f
        if (opacity == goal) { entity.enabled = opacity > 0f; return }
        val step = if (reduceMotion) 1f else dt / 0.25f
        opacity = if (goal > opacity) minOf(goal, opacity + step) else maxOf(goal, opacity - step)
        alpha.floatValue = opacity
        entity.enabled = opacity > 0f
        if (opacity <= 0f && !showing) model = null
    }
}

/**
 * 「已存为画布《x》/ 已加入《x》」小卡（canvas-ai.md 第 6 节「星图里的反馈」；visionOS `StarFieldCanvasNotice`）：
 * create_canvas、canvas_add 直接执行后出现在面前，带「打开」「撤销」。同星图卡片的系统玻璃面板，按临时锚点放在面前，
 * 不进卡片堆（不算 AI 的上下文）。同一次请求里再写一张画布就原位换字；下一次请求或退出星图时收起。
 */
class StarCanvasNotice(val entity: Entity) {
    var text by mutableStateOf("")
        private set
    /** 撤销后 / 没撤成时只显示一句话，不再有按钮。 */
    var showsButtons by mutableStateOf(true)
        private set
    /** 现在这张小卡对应的画布。 */
    var path: String? = null
        private set
    val alpha = mutableFloatStateOf(0f)
    private var opacity = 0f
    private var showing = false
    /** 只显示一句话的小卡到这个时刻自动收起。 */
    private var dismissAt: Double? = null
    var reduceMotion = false
    var onOpen: (String) -> Unit = {}
    var onUndo: () -> Unit = {}

    val isShowing: Boolean get() = showing
    /** 现在的位置（挡板用：看着小卡捏不会落到身后的星海）。 */
    var frame: StarFieldCardFrame? = null
        private set

    /** 出现在 [frame]（按临时锚点算好的面前位置）；已有一张就原位换字。 */
    fun show(notice: CanvasNotice, frame: StarFieldCardFrame, ptScale: Float) {
        dismissAt = null
        text = notice.text
        showsButtons = true
        path = notice.path
        if (!showing) { entity.place(frame.center, frame.yaw, 0f, ptScale); this.frame = frame }
        showing = true
    }

    /** 换成一句话（「已撤销」「画布已被修改，没有撤销」），约 2.5 秒后自己收起。 */
    fun say(line: String, now: Double) {
        if (!showing) return
        text = line
        showsButtons = false
        dismissAt = now + SAY_SECONDS
    }

    fun hide() {
        showing = false
        dismissAt = null
    }

    /** 淡入淡出（约 0.25 秒）。 */
    fun tick(now: Double, dt: Float) {
        dismissAt?.let { if (now >= it) hide() }
        val goal = if (showing) 1f else 0f
        if (opacity == goal) { entity.enabled = opacity > 0f; return }
        val step = if (reduceMotion) 1f else dt / 0.25f
        opacity = if (goal > opacity) minOf(goal, opacity + step) else maxOf(goal, opacity - step)
        alpha.floatValue = opacity
        entity.enabled = opacity > 0f
        if (opacity <= 0f && !showing) { path = null; frame = null }
    }

    companion object {
        const val SAY_SECONDS = 2.5
    }
}

@Composable
fun StarCanvasNoticeView(notice: StarCanvasNotice) {
    if (notice.text.isEmpty()) return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = notice.alpha.floatValue }) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(32.dp)).background(StarGlass).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(StarIcons.Canvas, null, Modifier.size(22.dp), tint = StarChrome.accentLink)
                Spacer(Modifier.width(10.dp))
                Text(
                    notice.text, color = StarInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = "画布小卡 ${notice.text}" },
                )
            }
            if (notice.showsButtons) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                    Button(
                        onClick = { notice.onUndo() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = StarInk),
                        modifier = Modifier.semantics { contentDescription = "画布小卡 撤销" },
                    ) { Text("撤销") }
                    Button(
                        onClick = { notice.path?.let(notice.onOpen) },
                        modifier = Modifier.semantics { contentDescription = "画布小卡 打开" },
                    ) { Text("打开") }
                }
            }
        }
    }
}

/** 小卡面板的尺寸（AVP 460 pt 宽）。 */
object StarCanvasNoticeSizes {
    val W = (StarFieldWrite.NOTICE_WIDTH * 1360).dp
    val H = (StarFieldWrite.NOTICE_HEIGHT * 1360).dp
}

private val floatShadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 8f)

@Composable
fun StarPreviewView(card: StarPreviewCard) {
    val m = card.model ?: return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = card.alpha.floatValue }) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(32.dp)).background(StarGlass).padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val (title, subtitle) = when (m) {
                is StarPreviewModel.Note -> m.title to m.location
                is StarPreviewModel.Tags -> "改标签" to "共 ${m.rows.size} 篇"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (m is StarPreviewModel.Note) StarIcons.Sparkle else StarIcons.Tag, null, Modifier.size(20.dp), tint = StarChrome.accentLink)
                Spacer(Modifier.width(10.dp))
                Text(title, color = StarInk, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(subtitle, fontSize = 14.sp, color = StarSecondary, maxLines = 2)
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = 0.18f)).padding(18.dp)) {
                when (m) {
                    is StarPreviewModel.Note -> {
                        val blocks = remember(m.body) { MarkdownRender.blocks(m.body) }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(blocks) { _, b -> PreviewBlock(b) }
                        }
                    }
                    is StarPreviewModel.Tags -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(m.rows) { _, (t, c) ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(t, color = StarInk, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(c, fontSize = 16.sp, color = StarSecondary)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End)) {
                Button(
                    onClick = { card.answer(false) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = StarInk),
                    modifier = Modifier.semantics { contentDescription = "预览卡 取消" },
                ) { Text("取消") }
                Button(
                    onClick = { card.answer(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FuanColors.PrimaryActionFill,
                        contentColor = FuanColors.OnPrimaryAction,
                    ),
                    modifier = Modifier
                        .vibrantEffect(Vibrant.None)
                        .semantics { contentDescription = if (m is StarPreviewModel.Note) "预览卡 创建" else "预览卡 确认" },
                ) { Text(if (m is StarPreviewModel.Note) "创建" else "确认") }
            }
        }
    }
}

/** 预览卡里的正文：只认几种常见写法，够预览用；真正的排版在新笔记的阅读卡里。 */
@Composable
private fun PreviewBlock(b: MdBlock) {
    when (b) {
        is MdBlock.Heading -> Text(b.inline.text, color = StarInk, fontSize = if (b.level <= 1) 20.sp else 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        is MdBlock.Paragraph -> Text(b.inline.text, color = StarInk, fontSize = 16.sp, lineHeight = 25.sp)
        is MdBlock.ListItem -> Row(Modifier.padding(start = (b.depth * 18).dp), verticalAlignment = Alignment.Top) {
            if (b.checked != null) {
                Box(Modifier.width(24.dp).padding(top = 4.dp), contentAlignment = Alignment.CenterStart) {
                    StarTaskBox(checked = b.checked == true, color = StarSecondary)
                }
            } else {
                Text(b.ordinal ?: "•", fontSize = 16.sp, color = StarSecondary, modifier = Modifier.width(24.dp))
            }
            Text(b.inline.text, color = StarInk, fontSize = 16.sp, lineHeight = 25.sp)
        }
        is MdBlock.Quote -> Text(b.inline.text, fontSize = 16.sp, color = StarSecondary)
        is MdBlock.QuoteTask -> Row(verticalAlignment = Alignment.CenterVertically) {
            StarTaskBox(checked = b.checked, color = StarSecondary)
            Spacer(Modifier.width(8.dp))
            Text(b.inline.text, fontSize = 16.sp, color = StarSecondary)
        }
        is MdBlock.Code -> Text(b.text, fontSize = 14.sp, color = StarInk)
        is MdBlock.Table -> StarTable(b, TextStyle(color = StarInk, fontSize = 16.sp, lineHeight = 24.sp))
        is MdBlock.Image -> Text("［图片 ${b.target}］", fontSize = 16.sp, color = StarSecondary)
        is MdBlock.Frontmatter, is MdBlock.Properties, is MdBlock.Rule -> Unit
    }
}

/** 一个标签名浮出的小面板。 */
class StarTagFloatSlot(val entity: Entity) {
    var text by mutableStateOf("")
    val alpha = mutableFloatStateOf(0f)
    var start = -1.0
    var base = V3.ZERO
}

/** 标签名浮出：固定的面板池（约 30 个），每颗被改的星旁一个。 */
class StarTagFloats(private val slots: List<StarTagFloatSlot>, private val ptScale: () -> Float) {
    var reduceMotion = false

    /** 在每颗星（Stage 坐标）旁浮出 text。超过面板池的不浮。 */
    fun spawn(text: String, stars: List<V3>, head: V3, now: Double) {
        val free = slots.filter { it.start < 0 }.iterator()
        for (p in stars) {
            if (!free.hasNext()) break
            val s = free.next()
            s.text = text
            s.start = now
            s.base = StarTagFloat.anchor(p, head)
        }
    }

    fun tick(now: Double, head: V3) {
        for (s in slots) {
            if (s.start < 0) continue
            val t = now - s.start
            if (t >= StarTagFloat.DURATION) { s.start = -1.0; s.alpha.floatValue = 0f; s.entity.enabled = false; continue }
            val at = s.base + V3(0f, StarTagFloat.rise(t, reduceMotion), 0f)
            val (yaw, pitch) = facing(at, head)
            s.entity.place(at, yaw, pitch, ptScale() * max(at.distance(head), 0.3f))
            s.alpha.floatValue = StarTagFloat.opacity(t)
            s.entity.enabled = true
        }
    }

    fun clear() = slots.forEach { it.start = -1.0; it.alpha.floatValue = 0f; it.entity.enabled = false }
}

@Composable
fun StarTagFloatView(slot: StarTagFloatSlot) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = slot.alpha.floatValue }, contentAlignment = Alignment.Center) {
        BasicText(slot.text, style = TextStyle(color = Color.White.copy(alpha = 0.78f), fontSize = 16.sp, shadow = floatShadow), maxLines = 1)
    }
}

/** 预览卡面板的尺寸：阅读尺寸。 */
object StarPreviewSizes {
    val W = StarPanelSizes.cardW(StarFieldCardSize.READING)
    val H = StarPanelSizes.cardH(StarFieldCardSize.READING)
}
