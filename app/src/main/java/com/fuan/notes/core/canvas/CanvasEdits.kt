package com.fuan.notes.core.canvas

import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** 画布初始尺寸与「⋯」里的三档预设尺寸。 */
object CanvasSizes {
    val sticky = CanvasSize(250.0, 250.0)
    /** 规格写 250×60，AVP 代码是 300×80，以代码为准。 */
    val label = CanvasSize(300.0, 80.0)
    val note = CanvasSize(400.0, 300.0)
    const val imageBox = 400.0

    /** 成组时分组框比所选对象的外接矩形大出的留白：左右 20，上 44（放组名），下 20。 */
    const val GROUP_PAD_LEFT = 20.0
    const val GROUP_PAD_TOP = 44.0
    const val GROUP_PAD_RIGHT = 20.0
    const val GROUP_PAD_BOTTOM = 20.0

    enum class Tier { SMALL, MEDIUM, LARGE }

    fun size(kind: CanvasItemKind, tier: Tier, current: CanvasSize): CanvasSize {
        val i = tier.ordinal
        return when (kind) {
            CanvasItemKind.NOTE -> listOf(CanvasSize(280.0, 200.0), CanvasSize(400.0, 300.0), CanvasSize(560.0, 420.0))[i]
            CanvasItemKind.STICKY -> listOf(200.0, 250.0, 320.0)[i].let { CanvasSize(it, it) }
            // 高度随文字，由界面层量完再回写（CanvasEdits.fitTextHeight）；这里先保持原高
            CanvasItemKind.LABEL -> CanvasSize(listOf(250.0, 400.0, 560.0)[i], current.h)
            CanvasItemKind.IMAGE -> fit(current, listOf(280.0, 400.0, 560.0)[i])
            CanvasItemKind.MODEL -> listOf(180.0, 220.0, 300.0)[i].let { CanvasSize(it, it) }
            CanvasItemKind.GROUP -> current
        }
    }

    /** 把一张图放进 box×box 的方框，保持宽高比。尺寸未知时给一个方框。 */
    fun fit(size: CanvasSize, box: Double): CanvasSize {
        if (size.w <= 0 || size.h <= 0) return CanvasSize(box, box)
        val s = min(box / size.w, box / size.h)
        return CanvasSize(roundHalfAway(size.w * s), roundHalfAway(size.h * s))
    }

    /** 粘贴来的文字：宽同文本，高按行数估一个（之后界面量完再回写）。 */
    fun pastedText(text: String): CanvasSize =
        CanvasSize(label.w, max(60.0, text.split('\n').count { it.isNotEmpty() } * 28.0 + 24))

    /** 便签、文本自动贴合文字时的最小高度。 */
    fun minTextHeight(node: CanvasNode): Double =
        if (node.kind == CanvasItemKind.STICKY) min(node.width, sticky.h) else 40.0
}

/**
 * 画布的编辑操作。全部是纯函数：传入文档，返回新文档；新建类返回 `新文档 to 新 id`。
 * 找不到对象时原样返回传入的文档，调用方可以用 `==` 判断有没有改动（CanvasDocument.edit 就这么做）。
 */
object CanvasEdits {

    /** 新对象相对视图中心错开的一档，也是落点离可见区域边缘的留白。 */
    const val STEP = 40.0

    // —— id ——

    /** 16 位十六进制 id，与 Obsidian、AVP 一致；不与已有的节点、连线重复。 */
    fun newId(doc: CanvasDoc, random: Random = Random.Default): String {
        val used = HashSet<String>().apply {
            doc.nodes.mapTo(this) { it.id }
            doc.edges.mapTo(this) { it.id }
        }
        while (true) {
            val id = String.format("%016x", random.nextLong())
            if (id !in used) return id
        }
    }

    // —— 落点 ——

    /**
     * 视图中心的空位。只避开内容对象：落在分组框里就成为它的成员（框住即属于）。
     * [visible] 是视图里可见的画布区域（[CanvasGeometry.visibleRect]），四边各收 40 再用；不知道时传 null。
     */
    fun spot(doc: CanvasDoc, size: CanvasSize, center: CanvasPoint, visible: CanvasRect? = null): CanvasRect {
        val occupied = doc.visibleNodes.filter { it.kind?.isContent == true }.map { it.frame }
        return CanvasGeometry.freeSpot(size, center, occupied, visible?.inset(STEP, STEP))
    }

    /** 不开标签加卡片时的视图中心：有视图用视图，没有就是「适应全部」时的中心，空画布是原点。 */
    fun placementCenter(doc: CanvasDoc, view: CanvasView? = doc.view): CanvasPoint =
        view?.center ?: doc.contentBounds()?.center ?: CanvasPoint.ZERO

    // —— 新建 ——

    /** 新建便签或文本，放在给定位置。新节点在最上层。 */
    fun addText(doc: CanvasDoc, kind: CanvasItemKind, frame: CanvasRect, text: String = "", color: String? = null): Pair<CanvasDoc, String> {
        require(kind.isText) { "只能新建便签或文本" }
        val id = newId(doc)
        val node = CanvasNode(
            id, CanvasNode.TYPE_TEXT, frame.x, frame.y, frame.w, frame.h,
            color = if (kind == CanvasItemKind.STICKY) color ?: CanvasColors.defaultSticky else color,
            text = text,
            fuan = mapOf("kind" to if (kind == CanvasItemKind.STICKY) "sticky" else "label"),
        )
        return doc.copy(nodes = doc.nodes + node) to id
    }

    /** 加入笔记卡或图片，放在给定位置（拖进来的用松手的位置）。 */
    fun addFile(doc: CanvasDoc, path: String, frame: CanvasRect): Pair<CanvasDoc, String> {
        val id = newId(doc)
        return doc.copy(nodes = doc.nodes + CanvasNode(id, CanvasNode.TYPE_FILE, frame.x, frame.y, frame.w, frame.h, file = path)) to id
    }

    /** 便签：视图中心的空位，250×250，默认黄。 */
    fun addSticky(doc: CanvasDoc, center: CanvasPoint, visible: CanvasRect? = null, color: String = CanvasColors.defaultSticky): Pair<CanvasDoc, String> =
        addText(doc, CanvasItemKind.STICKY, spot(doc, CanvasSizes.sticky, center, visible), color = color)

    /** 文本：视图中心的空位。带 [text]（粘贴）时按行数估高度。 */
    fun addLabel(doc: CanvasDoc, center: CanvasPoint, visible: CanvasRect? = null, text: String = ""): Pair<CanvasDoc, String> {
        val size = if (text.isEmpty()) CanvasSizes.label else CanvasSizes.pastedText(text)
        return addText(doc, CanvasItemKind.LABEL, spot(doc, size, center, visible), text = text)
    }

    fun addNote(doc: CanvasDoc, path: String, center: CanvasPoint, visible: CanvasRect? = null): Pair<CanvasDoc, String> =
        addFile(doc, path, spot(doc, CanvasSizes.note, center, visible))

    /** 图片放进 400 的方框并保持比例；[pixelSize] 不知道时按方图。 */
    fun addImage(doc: CanvasDoc, path: String, pixelSize: CanvasSize?, center: CanvasPoint, visible: CanvasRect? = null): Pair<CanvasDoc, String> {
        val size = CanvasSizes.fit(pixelSize ?: CanvasSize(CanvasSizes.imageBox, CanvasSizes.imageBox), CanvasSizes.imageBox)
        return addFile(doc, path, spot(doc, size, center, visible))
    }

    /** 批量按顺序加入多张图片（由调用方包裹为单次编辑以合并为一步撤销）。 */
    fun addImagesBatch(
        doc: CanvasDoc,
        images: List<Pair<String, CanvasSize?>>,
        center: CanvasPoint,
        visible: CanvasRect? = null,
    ): Pair<CanvasDoc, List<String>> {
        var current = doc
        val ids = ArrayList<String>(images.size)
        for ((path, pixelSize) in images) {
            if (path.isBlank()) continue
            val (next, id) = addImage(current, path, pixelSize, center, visible)
            current = next
            ids += id
        }
        return current to ids
    }

    // —— 改 ——

    fun update(doc: CanvasDoc, id: String, change: (CanvasNode) -> CanvasNode): CanvasDoc {
        val i = doc.indexOf(id)
        if (i < 0) return doc
        val next = change(doc.nodes[i])
        // 没改就返回同一个实例，调用方可以用 === 判断
        if (next == doc.nodes[i]) return doc
        return doc.copy(nodes = doc.nodes.toMutableList().also { it[i] = next })
    }

    fun updateEdge(doc: CanvasDoc, id: String, change: (CanvasEdge) -> CanvasEdge): CanvasDoc {
        val i = doc.edges.indexOfFirst { it.id == id }
        if (i < 0) return doc
        val next = change(doc.edges[i])
        if (next == doc.edges[i]) return doc
        return doc.copy(edges = doc.edges.toMutableList().also { it[i] = next })
    }

    /** 拖动时一起走的对象：分组框带上成员（成员按移动前算）。 */
    fun dragSet(doc: CanvasDoc, ids: Collection<String>): Set<String> {
        val out = LinkedHashSet(ids)
        ids.forEach { id -> if (doc.node(id)?.kind == CanvasItemKind.GROUP) out += doc.members(id) }
        return out
    }

    /** 移动一批对象（分组框带成员一起走），位置取整，相连的连线重新取边。 */
    fun move(doc: CanvasDoc, ids: Collection<String>, dx: Double, dy: Double): CanvasDoc {
        if (dx == 0.0 && dy == 0.0 || ids.isEmpty()) return doc
        val moving = dragSet(doc, ids)
        val moved = doc.copy(nodes = doc.nodes.map {
            if (it.id in moving) it.copy(x = roundHalfAway(it.x + dx), y = roundHalfAway(it.y + dy)) else it
        })
        return rerouteEdges(moved, moving)
    }

    /**
     * 改位置和大小（拖右下角的尺寸手柄）。取整，最小 20。
     * [fixedHeight] 为 true 时便签、文本记上「手动尺寸」，之后不再随文字长高。
     */
    fun resize(doc: CanvasDoc, id: String, rect: CanvasRect, fixedHeight: Boolean = true): CanvasDoc {
        val next = update(doc, id) { n ->
            val r = CanvasRect(
                roundHalfAway(rect.x), roundHalfAway(rect.y),
                max(roundHalfAway(rect.w), 20.0), max(roundHalfAway(rect.h), 20.0),
            )
            n.withFrame(r).let { if (fixedHeight && n.kind?.isText == true) it.withFixedHeight(true) else it }
        }
        return rerouteEdges(next, setOf(id))
    }

    /**
     * 便签、文本的高度贴合文字（界面量出文字高度后回写，编辑结束、改字号时用）。
     * 手动拖过尺寸的不动；不低于最小高度。
     */
    fun fitTextHeight(doc: CanvasDoc, id: String, height: Double): CanvasDoc = update(doc, id) { n ->
        if (n.fixedHeight || n.kind?.isText != true) n else n.copy(height = max(CanvasSizes.minTextHeight(n), roundHalfAway(height)))
    }

    /** 连线跟着对象走：两端都按当前位置重新取最近的边。 */
    fun rerouteEdges(doc: CanvasDoc, ids: Set<String>): CanvasDoc {
        if (doc.edges.none { it.fromNode in ids || it.toNode in ids }) return doc
        return doc.copy(edges = doc.edges.map { e ->
            if (e.fromNode !in ids && e.toNode !in ids) return@map e
            val a = doc.node(e.fromNode)?.frame ?: return@map e
            val b = doc.node(e.toNode)?.frame ?: return@map e
            val (fs, ts) = CanvasGeometry.sides(a, b)
            e.copy(fromSide = fs, toSide = ts)
        })
    }

    fun setText(doc: CanvasDoc, id: String, text: String): CanvasDoc = update(doc, id) { it.copy(text = text) }

    fun setColor(doc: CanvasDoc, id: String, color: String?): CanvasDoc = update(doc, id) { it.copy(color = color) }

    fun setFontSize(doc: CanvasDoc, id: String, size: CanvasFontSize): CanvasDoc = update(doc, id) { it.withFontSize(size) }

    /** 改尺寸档位；文字类同时清掉「手动尺寸」，让高度重新随文字。 */
    fun setTier(doc: CanvasDoc, id: String, tier: CanvasSizes.Tier): CanvasDoc {
        val n = doc.node(id) ?: return doc
        val kind = n.kind ?: return doc
        val s = CanvasSizes.size(kind, tier, n.frame.size)
        val next = update(doc, id) {
            val resized = it.copy(width = s.w, height = s.h)
            if (kind.isText) resized.withFixedHeight(false) else resized
        }
        return rerouteEdges(next, setOf(id))
    }

    // —— 层序 ——

    fun bringToFront(doc: CanvasDoc, id: String): CanvasDoc {
        val i = doc.indexOf(id)
        if (i < 0) return doc
        val list = doc.nodes.toMutableList()
        list.add(list.removeAt(i))
        return doc.copy(nodes = list)
    }

    fun sendToBack(doc: CanvasDoc, id: String): CanvasDoc {
        val i = doc.indexOf(id)
        if (i < 0) return doc
        val list = doc.nodes.toMutableList()
        list.add(0, list.removeAt(i))
        return doc.copy(nodes = list)
    }

    // —— 复制、删除 ——

    /** 复制一个对象，副本向右下错开 40，在最上层。找不到返回 null。 */
    fun duplicate(doc: CanvasDoc, id: String): Pair<CanvasDoc, String>? {
        val n = doc.node(id) ?: return null
        val copyId = newId(doc)
        return doc.copy(nodes = doc.nodes + n.copy(id = copyId, x = n.x + STEP, y = n.y + STEP)) to copyId
    }

    /** 删除对象，与它们相连的连线一并删除（ids 里也可以有连线 id）。 */
    fun delete(doc: CanvasDoc, ids: Collection<String>): CanvasDoc {
        val gone = ids.toSet()
        return doc.copy(
            nodes = doc.nodes.filter { it.id !in gone },
            edges = doc.edges.filter { it.fromNode !in gone && it.toNode !in gone && it.id !in gone },
        )
    }

    // —— 连线 ——

    /**
     * 从一个对象连到另一个，自动取最近的边，缺省终点箭头。
     * 同一方向已连过就不再新增，返回已有那条；连自己或端点不存在返回 null。
     */
    fun connect(doc: CanvasDoc, from: String, to: String): Pair<CanvasDoc, String>? {
        if (from == to) return null
        val a = doc.node(from)?.frame ?: return null
        val b = doc.node(to)?.frame ?: return null
        doc.edges.firstOrNull { it.fromNode == from && it.toNode == to }?.let { return doc to it.id }
        val (fs, ts) = CanvasGeometry.sides(a, b)
        val id = newId(doc)
        return doc.copy(edges = doc.edges + CanvasEdge(id, from, to, fromSide = fs, toSide = ts)) to id
    }

    /** 标注；空字符串（去掉首尾空白后）等于去掉标注。 */
    fun setEdgeLabel(doc: CanvasDoc, id: String, label: String?): CanvasDoc =
        updateEdge(doc, id) { it.copy(label = label?.trim()?.takeIf(String::isNotEmpty)) }

    /** 箭头样式。只写与 JSON Canvas 缺省值不同的那一端，Obsidian 看到的一样。 */
    fun setArrow(doc: CanvasDoc, id: String, arrow: CanvasArrow): CanvasDoc = updateEdge(doc, id) {
        when (arrow) {
            CanvasArrow.END -> it.copy(fromEnd = null, toEnd = null)
            CanvasArrow.NONE -> it.copy(fromEnd = null, toEnd = CanvasEnd.NONE)
            CanvasArrow.BOTH -> it.copy(fromEnd = CanvasEnd.ARROW, toEnd = null)
        }
    }

    fun setEdgeColor(doc: CanvasDoc, id: String, color: String?): CanvasDoc = updateEdge(doc, id) { it.copy(color = color) }

    fun deleteEdge(doc: CanvasDoc, id: String): CanvasDoc = doc.copy(edges = doc.edges.filter { it.id != id })

    // —— 分组 ——

    /**
     * 成组：新建一个刚好框住所选内容对象的分组框（留白左右 20、上 44、下 20），放在最底层。
     * 所选里的分组框被忽略；没有内容对象时返回 null。
     */
    fun group(doc: CanvasDoc, ids: Collection<String>, label: String = "分组"): Pair<CanvasDoc, String>? {
        val wanted = ids.toSet()
        val bounds = doc.nodes.filter { it.id in wanted && it.kind?.isContent == true }
            .map { it.frame }.reduceOrNull(CanvasRect::union) ?: return null
        val id = newId(doc)
        val g = CanvasNode(
            id, CanvasNode.TYPE_GROUP,
            bounds.x - CanvasSizes.GROUP_PAD_LEFT, bounds.y - CanvasSizes.GROUP_PAD_TOP,
            bounds.w + CanvasSizes.GROUP_PAD_LEFT + CanvasSizes.GROUP_PAD_RIGHT,
            bounds.h + CanvasSizes.GROUP_PAD_TOP + CanvasSizes.GROUP_PAD_BOTTOM,
            label = label,
        )
        return doc.copy(nodes = listOf(g) + doc.nodes) to id
    }

    fun renameGroup(doc: CanvasDoc, id: String, label: String): CanvasDoc = update(doc, id) { it.copy(label = label) }

    /** 只删除分组框，成员留在原位。 */
    fun deleteGroupOnly(doc: CanvasDoc, id: String): CanvasDoc = delete(doc, listOf(id))

    /** 框、框里的全部对象和它们的连线一起删除。 */
    fun deleteGroupAndContents(doc: CanvasDoc, id: String): CanvasDoc = delete(doc, listOf(id) + doc.members(id))

    // —— 引用与视图 ——

    /**
     * 仓库里的文件或文件夹改名后，把指向旧路径的引用改成新路径（文件夹按 `旧/` 前缀匹配）。
     * 没有改动时返回同一个实例。
     */
    fun renameReferences(doc: CanvasDoc, oldPath: String, newPath: String): CanvasDoc {
        var changed = false
        val nodes = doc.nodes.map { n ->
            val path = n.file
            when {
                n.type != CanvasNode.TYPE_FILE || path == null -> n
                path == oldPath -> n.copy(file = newPath).also { changed = true }
                path.startsWith("$oldPath/") -> n.copy(file = newPath + path.substring(oldPath.length)).also { changed = true }
                else -> n
            }
        }
        return if (changed) doc.copy(nodes = nodes) else doc
    }

    /** 写进顶层 `fuan.view`；保留 view 里别的子字段。 */
    fun setView(doc: CanvasDoc, view: CanvasView?): CanvasDoc = doc.withView(view)
}

/**
 * 快照撤销栈。画布文件只有几 KB，存整份快照最简单，也不会出现「反向操作算错」。
 * 不是线程安全的，只在主线程用。
 */
class CanvasHistory(val limit: Int = 200) {
    private val undoStack = ArrayDeque<CanvasDoc>()
    private val redoStack = ArrayDeque<CanvasDoc>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** 一步操作之前调用，传入改之前的文档。新操作清空重做。 */
    fun record(before: CanvasDoc) {
        undoStack.addLast(before)
        while (undoStack.size > limit) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: CanvasDoc): CanvasDoc? {
        val prev = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: CanvasDoc): CanvasDoc? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }

    /** 撤销栈的深度（画布 AI 那一步记下压栈后的深度，判断它是不是还在栈顶）。 */
    val depth: Int get() = undoStack.size

    /** 撤销栈顶（上一步之前的内容）。 */
    fun peek(): CanvasDoc? = undoStack.lastOrNull()

    /** 去掉撤销栈顶（外部把上一步原样退回了，不再留这一步）。 */
    fun dropTop() { undoStack.removeLastOrNull() }

    /** 对所有快照做同一个改动（仓库文件改名后改引用），免得撤销把旧路径带回来。 */
    fun mapSnapshots(change: (CanvasDoc) -> CanvasDoc) {
        for (i in undoStack.indices) undoStack[i] = change(undoStack[i])
        for (i in redoStack.indices) redoStack[i] = change(redoStack[i])
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
