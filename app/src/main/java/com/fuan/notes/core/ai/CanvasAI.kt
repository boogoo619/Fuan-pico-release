package com.fuan.notes.core.ai

import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasGeometry
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasLayout
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasPoint
import com.fuan.notes.core.canvas.CanvasRect
import com.fuan.notes.core.canvas.CanvasSize
import com.fuan.notes.core.canvas.CanvasSizes
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.roundHalfAway
import com.fuan.notes.core.canvas.tabletopModelDisplayName
import com.fuan.notes.core.starfield.StarFieldCardLayout
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 画布 AI 的纯逻辑（docs/features/canvas-ai.md 第 5、6 节；visionOS FuanCore `AI/CanvasAI.swift`）：星图里的
// `create_canvas`、`read_canvas`、`canvas_add`、`canvas_connect` 对画布文档的改动、引用的解析、`read_canvas` 的返回、
// 新画布的存放位置、一次请求的撤销。坐标只由排布引擎 [CanvasLayout] 算；大模型只给结构。这里不碰磁盘。

// —— 输入 ——

/** 要放到画布上的一个对象（`canvas_add` 的 items，`create_canvas` 的组成员与零散对象）。 */
data class CanvasItemSpec(
    val kind: Kind,
    /** 便签、文本的文字。 */
    val text: String = "",
    /** 笔记卡：已校正的仓库路径。 */
    val path: String? = null,
    /** "1"–"6"。 */
    val color: String? = null,
    /** 要落进的组（组名）。 */
    val group: String? = null,
) {
    enum class Kind { STICKY, TEXT, NOTE }

    /** 画布上的初始尺寸。 */
    val size: CanvasSize
        get() = when (kind) {
            Kind.NOTE -> CanvasSizes.note
            Kind.STICKY -> CanvasSizes.sticky
            Kind.TEXT -> CanvasSizes.label
        }

    companion object {
        fun note(path: String, group: String? = null) = CanvasItemSpec(Kind.NOTE, path = path, group = group)
    }
}

data class CanvasGroupSpec(val label: String, val color: String? = null, val items: List<CanvasItemSpec>)

/** 一根连线：两端是引用（`note:路径`、`node:ID`、`group:组名`，或不带前缀的路径 / 标题 / 组名 / ID）。 */
data class CanvasLinkSpec(val from: String, val to: String, val label: String? = null)

/** 一张卡在用户面前的方位：水平角（度，向右为正，相对请求开始时头的朝向），相对眼睛的高度（米，向上为正）。 */
data class SpatialPose(val azimuth: Double, val height: Double)

object CanvasSpatial {
    /**
     * Stage 里的一点 → 相对头的方位。方位角同 [StarFieldCardLayout.azimuth]（0 = 头的水平朝向，向右为正），
     * 换成度、绕到 ±180；高度 = 点的 y − 头的 y。不要用 `StarFieldLayout.azimuth` / `headingYaw`（向左为正）。
     */
    fun pose(point: V3, head: V3, forward: V3): SpatialPose {
        val v = point - head
        var a = (StarFieldCardLayout.azimuth(v) - StarFieldCardLayout.azimuth(forward)).toDouble() * 180 / Math.PI
        while (a > 180) a -= 360
        while (a <= -180) a += 360
        return SpatialPose(a, v.y.toDouble())
    }
}

// —— 引用 ——

object CanvasRefs {
    /** 画布标题：文件名去掉 `.canvas`（[VaultPaths.title] 只去 `.md`）。 */
    fun title(path: String): String {
        val name = VaultPaths.fileName(path)
        return if (name.lowercase().endsWith(".canvas")) name.dropLast(7) else VaultPaths.title(path)
    }

    /** 画布路径或标题 → 仓库里的 `.canvas` 路径。依次认：完整路径、补上 `.canvas`、文件名（不区分大小写）、唯一包含。 */
    fun resolveCanvas(raw: String, canvases: List<String>): String? {
        var s = raw.trim()
        if (s.startsWith("[[") && s.endsWith("]]")) s = s.substring(2, s.length - 2)
        for (p in listOf("《", "〈", "「")) if (s.startsWith(p)) s = s.drop(1)
        for (p in listOf("》", "〉", "」")) if (s.endsWith(p)) s = s.dropLast(1)
        s = s.trimStart('/')
        if (s.isEmpty()) return null
        val set = canvases.toSet()
        if (s in set) return s
        if ("$s.canvas" in set) return "$s.canvas"
        val lower = s.lowercase().replace(".canvas", "")
        canvases.filter { title(it).lowercase() == lower }.minOrNull()?.let { return it }
        val partial = canvases.filter { title(it).lowercase().contains(lower) }
        return partial.singleOrNull()
    }

    /** 组名 → 分组框 id：先精确，再忽略首尾空白与大小写，再唯一包含。 */
    fun group(raw: String, doc: CanvasDoc): String? {
        var s = raw.trim()
        if (s.startsWith("group:")) s = s.drop(6).trim()
        if (s.isEmpty()) return null
        val groups = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        groups.firstOrNull { (it.label ?: "") == s }?.let { return it.id }
        val lower = s.lowercase()
        groups.firstOrNull { (it.label ?: "").trim().lowercase() == lower }?.let { return it.id }
        val partial = groups.filter { val l = (it.label ?: "").lowercase(); l.isNotEmpty() && (l.contains(lower) || lower.contains(l)) }
        return partial.singleOrNull()?.id
    }

    /**
     * 引用 → 画布节点 id。`note:` 找引用这篇笔记的第一张卡，`group:` 找分组框，`node:` 是节点 id；
     * 不带前缀时依次按节点 id、组名、笔记试。
     */
    fun node(raw: String, doc: CanvasDoc, index: VaultIndex): String? {
        val s = raw.trim()
        fun noteNode(r: String): String? {
            val p = NotePathResolver.resolve(r, index) ?: return null
            return doc.visibleNodes.firstOrNull { it.kind == CanvasItemKind.NOTE && it.file == p }?.id
        }
        if (s.startsWith("node:")) {
            val id = s.drop(5).trim()
            return if (doc.node(id) != null) id else null
        }
        if (s.startsWith("group:")) return group(s, doc)
        if (s.startsWith("note:")) return noteNode(s.drop(5))
        if (doc.node(s) != null) return s
        return group(s, doc) ?: noteNode(s)
    }
}

// —— 新画布的位置 ——

// —— 从画布写笔记（C4，canvas-ai.md 第 5、8 节） ——

/**
 * `create_note_from` 在画布里的来源：展开成「笔记卡对应的笔记」「便签 / 文本的文字」「来源之间的连线及标注」交给大模型。
 * 分组按成员展开；图片忽略（同 visionOS `CanvasNoteSource`）。
 */
data class CanvasNoteSource(
    val canvas: String,
    /**
     * 来源分组框的 id：来源**正好是一个**分组框（`group:` 引用或分组框节点）时才有，新卡片从它连线；
     * 只引用了零散对象、引用了几个组、或整张画布时为 null（不连线）。
     */
    val group: String?,
    /** 笔记卡（按笔记路径）、便签和文本（按节点 id）所在分组的组名，给大模型写小节用。 */
    val groupOf: Map<String, String> = emptyMap(),
    /** 来源里显示得出来的节点，按文件顺序。 */
    val nodes: List<String>,
    /** 节点里的笔记卡 → 笔记路径（按文件顺序，去重）。 */
    val notes: List<String>,
    /** 便签、文本的文字（按文件顺序）。 */
    val texts: List<Pair<String, String>>,
    /** 来源之间的连线（两端都在来源里），带标注。 */
    val links: List<Triple<String, String, String?>>,
    /** 解析不出来的引用原文。 */
    val missing: List<String>,
    /** 每个节点给大模型看的名字：笔记卡是标题，便签、文本是前 20 字，图片是文件名，分组框是组名。 */
    val labels: Map<String, String>,
    /** 图片节点（节点 id → 仓库图片路径，按文件顺序；所属组名在 [groupOf]）。 */
    val images: List<Pair<String, String>> = emptyList(),
) {
    /** 正文末尾的来源：画布写仓库内完整路径并带 `.canvas`（不带的话只会去找 `.md`），再逐张附笔记卡的双链。 */
    val sourceLine: String
        get() {
            val canvasLink = if (canvas.endsWith(".canvas")) canvas else "$canvas.canvas"
            val links = LinkedHashSet<String>()
            links += "[[$canvasLink]]"
            for (n in notes) links += "[[$n]]"
            return "来源：" + links.joinToString("、")
        }

    /** 给大模型看的关系：组内连线及标注。 */
    val relationLines: List<String>
        get() = links.map { (from, to, label) ->
            val a = labels[from] ?: from
            val b = labels[to] ?: to
            if (label != null) "$a →($label) $b" else "$a → $b"
        }

    companion object {
        /**
         * 引用 → 来源。`group:组名`、`node:ID`（分组框按成员展开）、`note:路径`（那篇的笔记卡）；
         * 不带前缀的按节点 id、组名、笔记依次试（同 [CanvasRefs.node]）。`all` / `全部` / `整张画布` 是整张画布。
         */
        fun resolve(refs: List<String>, doc: CanvasDoc, canvas: String, index: VaultIndex): CanvasNoteSource {
            val picked = LinkedHashSet<String>()
            val groups = ArrayList<String>()
            var wholeCanvas = false
            val missing = ArrayList<String>()
            for (ref in refs) {
                if (ref.trim().lowercase() in listOf("all", "全部", "整张画布")) {
                    picked += doc.visibleNodes.map { it.id }
                    wholeCanvas = true
                    continue
                }
                val id = CanvasRefs.node(ref, doc, index)
                val kind = id?.let { doc.node(it)?.kind }
                if (id == null || kind == null) {
                    missing += ref
                    continue
                }
                if (kind == CanvasItemKind.GROUP) {
                    if (id !in groups) groups += id
                    picked += id
                    picked += doc.members(id)
                } else {
                    picked += id
                }
            }
            val group = if (!wholeCanvas && groups.size == 1) groups[0] else null
            val nodes = doc.visibleNodes.filter { it.id in picked }
            val membership = doc.membership()
            val groupOf = LinkedHashMap<String, String>()
            for (n in nodes) {
                val g = membership[n.id] ?: continue
                val label = doc.node(g)?.label?.takeIf { it.isNotEmpty() } ?: continue
                when (n.kind) {
                    CanvasItemKind.NOTE -> n.file?.let { if (it !in groupOf) groupOf[it] = label }
                    CanvasItemKind.STICKY, CanvasItemKind.LABEL, CanvasItemKind.IMAGE, CanvasItemKind.MODEL -> groupOf[n.id] = label
                    else -> Unit
                }
            }
            val notes = LinkedHashSet<String>()
            val texts = ArrayList<Pair<String, String>>()
            val images = ArrayList<Pair<String, String>>()
            for (n in nodes) {
                when (n.kind) {
                    CanvasItemKind.NOTE -> n.file?.let { notes += it }
                    CanvasItemKind.STICKY, CanvasItemKind.LABEL -> {
                        val t = (n.text ?: "").trim()
                        if (t.isNotEmpty()) texts += n.id to t
                    }
                    CanvasItemKind.IMAGE -> {
                        val p = (n.file ?: "").trim()
                        if (p.isNotEmpty()) images += n.id to p
                    }
                    else -> Unit
                }
            }
            val ids = nodes.map { it.id }.toSet()
            val links = doc.visibleEdges.filter { it.fromNode in ids && it.toNode in ids }
                .map { Triple(it.fromNode, it.toNode, it.label) }
            val labels = LinkedHashMap<String, String>()
            for (n in nodes) {
                labels[n.id] = when (n.kind) {
                    CanvasItemKind.NOTE -> n.file?.let { index.notes[it]?.title ?: VaultPaths.title(it) } ?: ""
                    CanvasItemKind.STICKY, CanvasItemKind.LABEL -> (n.text ?: "").trim().takeCodePoints(20)
                    CanvasItemKind.IMAGE -> VaultPaths.fileName(n.file ?: "")
                    CanvasItemKind.MODEL -> n.tabletopModelDisplayName ?: VaultPaths.title(n.file.orEmpty())
                    CanvasItemKind.GROUP -> n.label ?: "分组"
                    null -> continue
                }
            }
            return CanvasNoteSource(
                canvas = canvas, group = group, groupOf = groupOf, nodes = nodes.map { it.id },
                notes = notes.toList(), texts = texts, links = links, missing = missing, labels = labels,
                images = images,
            )
        }
    }
}

/**
 * 从画布写一篇笔记（canvas-ai.md 第 8 节）：存放在**画布所在的文件夹**（不是来源笔记的共同上级），同名加「 2」「 3」。
 * 正文末尾附「来源：[[画布完整路径.canvas]]、[[组内每张笔记卡]]」。同 visionOS `NoteDraft.fromCanvas`。
 * [existing] 是仓库里已有的全部文件路径（含本次请求里刚建的笔记，同一张画布连写几篇也不会撞名）。
 */
fun NoteDraft.Companion.fromCanvas(
    source: CanvasNoteSource,
    title: String,
    body: String,
    existing: Set<String>,
): NoteDraft {
    val folder = VaultPaths.parent(source.canvas)
    val base = sanitizedTitle(title)
    var path = VaultPaths.join(folder, "$base.md")
    var n = 2
    while (path in existing) {
        path = VaultPaths.join(folder, "$base $n.md")
        n++
    }
    var text = body.trim()
    if (!text.startsWith("# ")) text = "# $base\n\n$text"
    text += "\n\n" + source.sourceLine + "\n"
    return NoteDraft(source.notes, VaultPaths.title(path), path, text)
}

object CanvasDraftPath {
    /**
     * 新画布的路径：[folder] 给了就放那里，否则放来源笔记共同的上级文件夹（没有就根目录，同 `create_note_from`）；
     * 同名时加「 2」「 3」。[existing] 是仓库里已有的全部文件路径（含本次请求里刚建的）。
     */
    fun make(title: String, folder: String?, sources: List<String>, existing: Set<String>): String {
        var dir = folder?.trim().orEmpty().trim('/')
        if (dir.isEmpty()) dir = NoteDraft.commonFolder(sources)
        val base = NoteDraft.sanitizedTitle(title)
        var path = VaultPaths.join(dir, "$base.canvas")
        var n = 2
        while (path in existing) {
            path = VaultPaths.join(dir, "$base $n.canvas")
            n++
        }
        return path
    }
}

// —— 改画布 ——

/** `create_canvas` / `canvas_add` / `canvas_connect` 对文档的改动。都是纯函数：传入文档，返回新文档与报告。 */
object CanvasAIEdits {

    data class Added(
        val doc: CanvasDoc,
        /** 新节点 id，按输入顺序（跳过的不算）。 */
        val ids: List<String>,
        /** 每个新节点落进了哪个组（组名）；null 是放在组外的空位。 */
        val groups: List<String?>,
        /** 笔记已在画布上、没有再加的（路径）。 */
        val already: List<String>,
        /** 给了组名但找不到这个组的。 */
        val unknownGroups: List<String>,
        /** 组旁放不下（撑大会框进别人），改放组外的。 */
        val overflow: List<String>,
    )

    data class Connected(
        val doc: CanvasDoc,
        val added: List<String>,
        /** 同一对已经连过（任一方向）：只补标注，不重复加。 */
        val existing: List<String>,
        /** 端点找不到的原文。 */
        val unresolved: List<String>,
    )

    data class Created(val doc: CanvasDoc, val connected: Connected)

    /**
     * 新建一张画布。[groups] 每组一个分组框、按排布引擎排；[loose] 是零散对象（排成未归类一列）。
     * [spatial] 不为 null 时按「保留空间位置」排（不出分组框，组只决定顺序）：有方位的按方位投影，
     * 没有方位的排成一列放在右侧。[links] 随后连上。
     */
    fun create(
        groups: List<CanvasGroupSpec>,
        loose: List<CanvasItemSpec>,
        links: List<CanvasLinkSpec>,
        spatial: Map<String, SpatialPose>?,
        index: VaultIndex,
        config: CanvasLayout.Config = CanvasLayout.Config(),
    ): Created {
        var doc = CanvasDoc.EMPTY
        // 同一篇笔记只放一张卡：在组里又在零散里时按组
        val seenNotes = HashSet<String>()
        fun keep(s: CanvasItemSpec) = s.path?.let { seenNotes.add(it) } ?: true
        val gs = groups.map { it.copy(items = it.items.filter(::keep)) }.filter { it.items.isNotEmpty() }
        val ls = loose.filter(::keep)

        val specs = HashMap<String, CanvasItemSpec>()
        fun makeNode(s: CanvasItemSpec): String {
            val (next, id) = insert(doc, s, CanvasPoint.ZERO)
            doc = next
            specs[id] = s
            return id
        }
        val groupIds = gs.map { g -> g.items.map(::makeNode) }
        val looseIds = ls.map(::makeNode)
        fun item(id: String) = CanvasLayout.Item(id, specs.getValue(id).size)
        fun moveTo(id: String, p: CanvasPoint) { doc = CanvasEdits.update(doc, id) { it.copy(x = p.x, y = p.y) } }

        if (spatial != null) {
            val posed = ArrayList<CanvasLayout.SpatialItem>()
            val rest = ArrayList<CanvasLayout.Item>()
            for (id in groupIds.flatten() + looseIds) {
                val pose = specs.getValue(id).path?.let { spatial[it] }
                if (pose != null) posed += CanvasLayout.SpatialItem(id, specs.getValue(id).size, pose.azimuth, pose.height) else rest += item(id)
            }
            val r = CanvasLayout.spatial(posed, config = config)
            for (p in r.items) moveTo(p.id, p.origin)
            if (rest.isNotEmpty()) {
                val right = if (r.items.isEmpty()) 0.0 else r.items.maxOf { it.origin.x + specs.getValue(it.id).size.w } + config.ungroupedGap
                val top = r.items.minOfOrNull { it.origin.y } ?: 0.0
                val col = CanvasLayout.arrange(emptyList(), rest, CanvasPoint(right, top), config = config)
                for (p in col.items) moveTo(p.id, p.origin)
            }
        } else {
            val layoutGroups = gs.zip(groupIds).map { (g, ids) -> CanvasLayout.Group(g.label, g.color, ids.map(::item)) }
            val r = CanvasLayout.arrange(layoutGroups, looseIds.map(::item), config = config)
            for (p in r.items) moveTo(p.id, p.origin)
            // 分组框放在最底层，按组的顺序
            val frames = r.groups.map { f ->
                val id = CanvasEdits.newId(doc)
                val n = CanvasNode(id, CanvasNode.TYPE_GROUP, f.frame.x, f.frame.y, f.frame.w, f.frame.h, color = f.color, label = f.label)
                doc = doc.copy(nodes = listOf(n) + doc.nodes)
                n
            }
            // 上面每次插到最前，顺序颠倒了：按组的顺序重新排在最前
            doc = doc.copy(nodes = frames + doc.nodes.drop(frames.size))
        }
        val c = connect(doc, links, index)
        return Created(c.doc, c)
    }

    /**
     * 往画布里加对象：给了已有组名的落进那个组、框撑大（排布引擎 `addToGroup`）；
     * 当 [createMissingGroups] 为 true 时，遇到画布上尚未存在的组名自动新建分组框并排入；
     * 没给组、找不到组（[createMissingGroups] 为 false）、组旁放不下的，
     * 放在视图中心的空位（canvas.md「落点」，分组框也算占用，免得落进框里成了成员），多个时从那里横排（`CanvasLayout.row`）。
     * 已在画布上的笔记不重复加。已有对象都不动。
     */
    fun add(
        start: CanvasDoc,
        items: List<CanvasItemSpec>,
        config: CanvasLayout.Config = CanvasLayout.Config(),
        createMissingGroups: Boolean = false,
    ): Added {
        var doc = start
        val already = ArrayList<String>()
        val unknown = ArrayList<String>()
        val overflow = ArrayList<String>()
        data class Pending(val spec: CanvasItemSpec, var group: String?, val newGroupKey: String? = null)
        val pending = ArrayList<Pending>()
        val newGroupLabels = LinkedHashMap<String, String>()
        val seen = HashSet<String>()
        for (s in items) {
            val p = s.path
            if (p != null && (doc.references(p) > 0 || !seen.add(p))) { already += p; continue }
            var gid: String? = null
            var newKey: String? = null
            val g = s.group?.trim()
            if (!g.isNullOrEmpty()) {
                gid = CanvasRefs.group(g, doc)
                if (gid == null) {
                    if (createMissingGroups) {
                        val key = g.lowercase()
                        newGroupLabels.putIfAbsent(key, g)
                        newKey = key
                    } else {
                        unknown += g
                    }
                }
            }
            pending += Pending(s, gid, newKey)
        }
        // 每个已有组一次排完（同组的几个对象排成一块网格），按组第一次出现的顺序
        val order = pending.mapNotNull { it.group }.distinct()
        val placed = HashMap<Int, Pair<String, String?>>()
        for (gid in order) {
            val g = doc.node(gid) ?: continue
            val idxs = pending.indices.filter { pending[it].group == gid }
            val memberIds = doc.members(gid).toSet()
            val members = doc.visibleNodes.filter { it.id in memberIds }.map { it.frame }
            val obstacles = doc.visibleNodes.filter { it.id != gid && it.id !in memberIds }.map { it.frame }
            val temp = idxs.map { CanvasLayout.Item("#$it", pending[it].spec.size) }
            val r = CanvasLayout.addToGroup(g.label ?: "", g.color, g.frame, members, temp, obstacles, config)
            if (r != null) {
                val f = r.groups[0].frame
                doc = CanvasEdits.update(doc, gid) { it.withFrame(f) }
                for (p in r.items) {
                    val i = p.id.drop(1).toInt()
                    val (next, id) = insert(doc, pending[i].spec, p.origin)
                    doc = next
                    placed[i] = id to (g.label ?: "")
                }
            } else {
                overflow += g.label ?: ""
                for (i in idxs) pending[i].group = null
            }
        }
        // 画布内指定尚不存在的组名：自动新建分组框（用排布引擎在空位排好并避开已有对象）
        val newKeys = pending.mapNotNull { it.newGroupKey }.distinct()
        if (newKeys.isNotEmpty()) {
            val layoutGroups = newKeys.map { key ->
                val label = newGroupLabels.getValue(key)
                val idxs = pending.indices.filter { pending[it].newGroupKey == key }
                CanvasLayout.Group(label, items = idxs.map { CanvasLayout.Item("#$it", pending[it].spec.size) })
            }
            val anchor = doc.view?.center ?: doc.contentBounds()?.let { CanvasPoint(it.right + config.groupGap, it.y) } ?: CanvasPoint.ZERO
            val occupied = doc.visibleNodes.map { it.frame }
            val r = CanvasLayout.arrange(layoutGroups, emptyList(), anchor, occupied, config)
            for (p in r.items) {
                val i = p.id.drop(1).toInt()
                val label = newGroupLabels.getValue(pending[i].newGroupKey!!)
                val (next, id) = insert(doc, pending[i].spec, p.origin)
                doc = next
                placed[i] = id to label
            }
            val frames = r.groups.map { f ->
                val id = CanvasEdits.newId(doc)
                val n = CanvasNode(id, CanvasNode.TYPE_GROUP, f.frame.x, f.frame.y, f.frame.w, f.frame.h, color = f.color, label = f.label)
                doc = doc.copy(nodes = listOf(n) + doc.nodes)
                n
            }
            doc = doc.copy(nodes = frames + doc.nodes.drop(frames.size))
        }
        // 不进组的（没给组、找不到组、组旁放不下）：第一个按 canvas.md「落点」放到视图中心的空位；
        // 同一次调用里有多个时从这个落点起横排（间距 40，一行最多 5 个，整排避开已有对象，排布引擎 row），
        // 不逐个往右下错开（canvas-ai.md 第 5 节）。
        val loose = pending.indices.filter { placed[it] == null }
        if (loose.isNotEmpty()) {
            val occupied = doc.visibleNodes.map { it.frame }
            val first = loose.first()
            val spot = landing(pending[first].spec.size, doc, occupied)
            if (loose.size == 1) {
                val (next, id) = insert(doc, pending[first].spec, spot.origin)
                doc = next
                placed[first] = id to null
            } else {
                val r = CanvasLayout.row(loose.map { CanvasLayout.Item("#$it", pending[it].spec.size) }, spot.origin, occupied, config)
                for (p in r.items) {
                    val i = p.id.drop(1).toInt()
                    val (next, id) = insert(doc, pending[i].spec, p.origin)
                    doc = next
                    placed[i] = id to null
                }
            }
        }
        val ids = pending.indices.map { placed.getValue(it).first }
        val groups = pending.indices.map { placed.getValue(it).second }
        return Added(doc, ids, groups, already, unknown, overflow)
    }

    /**
     * canvas.md「落点」：视图中心的空位（没有存视图时用全部内容的中心）；分组框也算占用。
     * 中心附近都被占（例如一个大分组框）时放到全部内容的右侧。
     */
    fun landing(size: CanvasSize, doc: CanvasDoc, occupied: List<CanvasRect>): CanvasRect {
        val center = doc.view?.center ?: doc.contentBounds()?.center ?: CanvasPoint.ZERO
        var spot = CanvasGeometry.freeSpot(size, center, occupied, null)
        val b = doc.contentBounds()
        if (b != null && occupied.any { it.intersects(spot) }) {
            spot = CanvasRect(roundHalfAway(b.right + 80), roundHalfAway(b.y), size.w, size.h)
            while (occupied.any { it.intersects(spot) }) spot = spot.offset(0.0, size.h + 40)
        }
        return spot
    }

    private fun insert(doc: CanvasDoc, s: CanvasItemSpec, origin: CanvasPoint): Pair<CanvasDoc, String> {
        val frame = CanvasRect.of(origin, s.size)
        return when (s.kind) {
            CanvasItemSpec.Kind.NOTE -> CanvasEdits.addFile(doc, s.path ?: "", frame)
            CanvasItemSpec.Kind.STICKY -> CanvasEdits.addText(doc, CanvasItemKind.STICKY, frame, s.text, s.color)
            CanvasItemSpec.Kind.TEXT -> CanvasEdits.addText(doc, CanvasItemKind.LABEL, frame, s.text, s.color)
        }
    }

    /** 加连线（可带标注）；两端可以是对象，也可以是分组框。同一对（任一方向）已连过就不重复加，只在原来没有标注时补上。 */
    fun connect(start: CanvasDoc, links: List<CanvasLinkSpec>, index: VaultIndex): Connected {
        var doc = start
        val added = ArrayList<String>()
        val existing = ArrayList<String>()
        val unresolved = ArrayList<String>()
        for (l in links) {
            val a = CanvasRefs.node(l.from, doc, index) ?: run { unresolved += l.from; null } ?: continue
            val b = CanvasRefs.node(l.to, doc, index) ?: run { unresolved += l.to; null } ?: continue
            if (a == b) { unresolved += l.to; continue }
            val label = l.label?.trim()?.ifEmpty { null }
            val e = doc.edges.firstOrNull { (it.fromNode == a && it.toNode == b) || (it.fromNode == b && it.toNode == a) }
            if (e != null) {
                if (e.label == null && label != null) doc = CanvasEdits.setEdgeLabel(doc, e.id, label)
                existing += e.id
                continue
            }
            val (next, id) = CanvasEdits.connect(doc, a, b) ?: run { unresolved += l.to; null } ?: continue
            doc = if (label != null) CanvasEdits.setEdgeLabel(next, id, label) else next
            added += id
        }
        return Connected(doc, added, existing, unresolved)
    }

    /** `placeNote` 的结果：改好的文档、新卡片的 id、落点的左上角、从来源分组框连过来的那根线（不连线时为 null）。 */
    data class Placed(val doc: CanvasDoc, val node: String, val origin: CanvasPoint, val edge: String?)

    /**
     * `create_note_from` 的新卡片：落在**来源分组框右侧的空位**（不进组），再连一根不带标注的线
     * （canvas-ai.md 第 8 节）。起点 = 来源（含分组框）外接框的右边 + 组间距，与来源的顶对齐；和任何已有对象
     * （含分组框）靠得比 clearance 近就往下挪「卡片高 + 间距」，直到放得下，所以不会落进别的框里成了它的成员。
     * 来源不是分组框时不连线。整张画布时来源 = 全部内容。
     */
    fun placeNote(
        path: String,
        size: CanvasSize,
        source: CanvasNoteSource,
        doc: CanvasDoc,
        config: CanvasLayout.Config = CanvasLayout.Config(),
    ): Placed {
        val frames = source.nodes.mapNotNull { doc.node(it)?.frame }
        var anchor = frames.reduceOrNull(CanvasRect::union)
        if (anchor == null) anchor = source.group?.let { doc.node(it)?.frame }
        val occupied = doc.visibleNodes.map { it.frame }
        val base = doc.contentBounds()
        var spot = CanvasRect(
            roundHalfAway((anchor?.right ?: base?.right ?: 0.0) + config.groupGap),
            roundHalfAway(anchor?.y ?: base?.y ?: 0.0),
            size.w, size.h,
        )
        fun free(r: CanvasRect): Boolean = occupied.none { o ->
            r.x < o.right + config.clearance && o.x < r.right + config.clearance &&
                r.y < o.bottom + config.clearance && o.y < r.bottom + config.clearance
        }
        val step = size.h + config.itemGap
        while (!free(spot)) spot = spot.offset(0.0, step)
        val (added, id) = CanvasEdits.addFile(doc, path, spot)
        val g = source.group?.takeIf { doc.node(it)?.kind == CanvasItemKind.GROUP }
        val connected = g?.let { CanvasEdits.connect(added, it, id) }
        return Placed(connected?.first ?: added, id, spot.origin, connected?.second)
    }
}

// —— read_canvas ——

object CanvasReader {
    /** 九宫格方位：按对象中心在全部内容外接框里的位置。 */
    fun direction(rect: CanvasRect, bounds: CanvasRect): String {
        fun third(v: Double, lo: Double, size: Double): Int {
            if (size <= 0) return 1
            val t = (v - lo) / size
            return if (t < 1.0 / 3) 0 else if (t < 2.0 / 3) 1 else 2
        }
        val names = listOf(listOf("左上", "上方", "右上"), listOf("左侧", "正中", "右侧"), listOf("左下", "下方", "右下"))
        return names[third(rect.centerY, bounds.y, bounds.h)][third(rect.centerX, bounds.x, bounds.w)]
    }

    /**
     * `read_canvas` 的返回（不含坐标）：每个节点的 id、类型、文字（便签和文本取前约 200 字、笔记卡给标题、图片给文件名）、
     * 所属分组与大致方位；所有组的名字、对象数与方位；所有连线。[group] 给了只返回那个组（含框和成员，连线只列两端都在里面的）；
     * [only] 给了只返回这些节点（画布里 C2 的「这次请求的范围」）。
     * 最多 [limit] 个节点。
     */
    fun describe(doc: CanvasDoc, path: String, group: String?, index: VaultIndex, limit: Int = 200, only: Set<String>? = null): JObject {
        val bounds = doc.contentBounds() ?: CanvasRect(0.0, 0.0, 0.0, 0.0)
        val membership = doc.membership()
        val groups = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        val label = groups.associate { it.id to (it.label ?: "") }
        var scope: Set<String>? = null
        if (group != null) {
            val gid = CanvasRefs.group(group, doc)
                ?: return jobj("error" to "这张画布上没有叫「$group」的组", "groups" to groups.map { it.label ?: "" })
            scope = doc.members(gid).toSet() + gid
        } else if (only != null) {
            scope = only
        }
        val shown = doc.visibleNodes.filter { scope?.contains(it.id) ?: true }
        val nodes = shown.take(limit).map { n ->
            val o = linkedMapOf<String, Any?>("id" to n.id, "type" to typeName(n.kind), "position" to direction(n.frame, bounds))
            when (n.kind) {
                CanvasItemKind.STICKY, CanvasItemKind.LABEL -> o["text"] = (n.text ?: "").takeCodePoints(200)
                CanvasItemKind.NOTE -> n.file?.let { f -> o["path"] = f; o["title"] = index.notes[f]?.title ?: VaultPaths.title(f) }
                CanvasItemKind.IMAGE -> {
                    o["file"] = VaultPaths.fileName(n.file ?: "")
                    o["path"] = n.file ?: ""
                }
                CanvasItemKind.MODEL -> {
                    o["name"] = n.tabletopModelDisplayName ?: VaultPaths.title(n.file.orEmpty())
                    o["file"] = VaultPaths.fileName(n.file ?: "")
                    o["path"] = n.file ?: ""
                }
                CanvasItemKind.GROUP -> { o["label"] = n.label ?: ""; o["count"] = doc.members(n.id).size }
                null -> Unit
            }
            n.color?.let { o["color"] = it }
            membership[n.id]?.let { o["group"] = label[it] ?: "" }
            o
        }
        val ids = shown.map { it.id }.toSet()
        val edges = doc.visibleEdges.filter { it.fromNode in ids && it.toNode in ids }.map { e ->
            val o = linkedMapOf<String, Any?>("from" to e.fromNode, "to" to e.toNode)
            e.label?.let { o["label"] = it }
            o
        }
        val out = linkedMapOf<String, Any?>(
            "canvas" to path, "title" to CanvasRefs.title(path),
            "groups" to groups.filter { it.id in ids }.map { g ->
                jobj("id" to g.id, "label" to (g.label ?: ""), "count" to doc.members(g.id).size, "position" to direction(g.frame, bounds))
            },
            "nodes" to nodes, "edges" to edges,
        )
        if (shown.size > limit) out["note"] = "节点太多，只列了前 $limit 个"
        return out
    }

    fun typeName(k: CanvasItemKind?): String = when (k) {
        CanvasItemKind.STICKY -> "sticky"
        CanvasItemKind.LABEL -> "text"
        CanvasItemKind.NOTE -> "note"
        CanvasItemKind.IMAGE -> "image"
        CanvasItemKind.MODEL -> "model"
        CanvasItemKind.GROUP -> "group"
        null -> "unknown"
    }
}

// —— 撤销 ——

/** 一次请求里 AI 对画布的写入（同一次请求的改动合成一步撤销，canvas-ai.md 第 5 节「写入规则」、第 6 节「撤销」）。 */
class CanvasWrite(val path: String, val data: ByteArray, /** 第几次请求（同 [TagChange.request]）。 */ val request: Int)

/** 写完之后星图要出的小卡：「已存为画布《x》」或「已加入《x》」，带「打开」「撤销」。 */
data class CanvasNotice(val path: String, val kind: Kind) {
    enum class Kind { CREATED, ADDED }

    val title: String get() = CanvasRefs.title(path)
    val text: String get() = if (kind == Kind.CREATED) "已存为画布《$title》" else "已加入《$title》"
}

/**
 * 画布写入的撤销记录：每张画布记这次请求之前的原文（新建的记 null）和最近一次写入的内容（都是文件的原始字节）。
 * 撤销时现在的内容和最近一次写入的逐字节一致才回退（新建的删掉，即移进 `.fuan/trash/`；其余写回原文）；期间被别处改过就不撤。
 * 读写函数由调用方给（可以挂起）。
 */
class CanvasUndoJournal {
    class Entry(val path: String, val before: ByteArray?, var after: ByteArray)

    sealed class UndoResult {
        /** 全部回退了。 */
        data object Undone : UndoResult()
        /** 有画布在期间被改过（或写失败）、没有回退（其余照常回退）。 */
        data class Modified(val paths: List<String>) : UndoResult()
        data object Nothing : UndoResult()
    }

    private val mutex = Mutex()
    @Volatile var request: Int? = null
        private set
    @Volatile private var _entries: List<Entry> = emptyList()
    val entries: List<Entry> get() = _entries

    val canUndo: Boolean get() = _entries.isNotEmpty()

    /** 这次请求里新建的画布。 */
    val created: Set<String> get() = _entries.filter { it.before == null }.map { it.path }.toSet()

    /** 应用一次写入：换了请求就清掉上一次的记录；第一次碰这张画布时记下原文（`read` 读不到 = 新建）。写失败抛出。 */
    suspend fun apply(w: CanvasWrite, read: suspend (String) -> ByteArray?, write: suspend (String, ByteArray) -> Unit) = mutex.withLock {
        if (request != w.request) {
            // 换了请求：先清掉上一次的记录（即使这次写失败，也不会把上一次的改动混进这次的撤销）
            request = w.request
            _entries = emptyList()
        }
        val entries = _entries.toMutableList()
        val known = entries.firstOrNull { it.path == w.path }
        val before = if (known != null) null else read(w.path)
        write(w.path, w.data)
        if (known != null) known.after = w.data else entries += Entry(w.path, before, w.data)
        _entries = entries
    }

    suspend fun undo(
        read: suspend (String) -> ByteArray?,
        write: suspend (String, ByteArray) -> Unit,
        delete: suspend (String) -> Unit,
    ): UndoResult = mutex.withLock {
        val list = _entries
        if (list.isEmpty()) return@withLock UndoResult.Nothing
        val skipped = ArrayList<String>()
        for (e in list.reversed()) {
            val now = read(e.path)
            if (now == null || !now.contentEquals(e.after)) { skipped += e.path; continue }
            try {
                val b = e.before
                if (b != null) write(e.path, b) else delete(e.path)
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                skipped += e.path
            }
        }
        _entries = emptyList()
        if (skipped.isEmpty()) UndoResult.Undone else UndoResult.Modified(skipped.reversed())
    }

    /** 这张画布的改动已经在别处撤掉了（画布里的「撤销」，同一步）：不再由这里撤。 */
    fun forget(path: String) {
        _entries = _entries.filter { it.path != path }
    }

    fun clear() {
        request = null
        _entries = emptyList()
    }
}

/** 仓库里的画布路径（排好序）。 */
internal fun VaultIndex.canvasPaths(): List<String> = files.values.filter { it.kind == FileKind.CANVAS }.map { it.path }.sorted()

/** 只接受预设色 "1"–"6"。 */
internal fun presetColor(s: String?): String? = s?.takeIf { it in CanvasColors.presets }
