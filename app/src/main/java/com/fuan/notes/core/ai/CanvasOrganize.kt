package com.fuan.notes.core.ai

import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasHistory
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.CanvasLayout
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasRect

// 画布里的 AI（canvas-ai.md 第 4、5、7 节 C2；visionOS FuanCore `AI/CanvasOrganize.swift`）：范围、`canvas_organize` 的就地重排、
// 一次请求的撤销。坐标只由排布引擎 [CanvasLayout] 算；大模型只给分组结构。纯逻辑，不碰磁盘。

// —— 范围 ——

/** AI 这次动的是哪些东西（第 4 节）。 */
data class CanvasScope(
    /** 范围内的内容对象（便签、文本、笔记卡、图片），按文件顺序，最多 [LIMIT] 个。 */
    val nodes: List<String>,
    /** 范围内的分组框（重排时被新框替换）。 */
    val frames: List<String>,
    /** 超过上限、这次没算进来的对象数（短语「先整理了一部分」）。 */
    val overflow: Int = 0,
    /** 范围是不是整张画布。 */
    val isWholeCanvas: Boolean,
) {
    val isEmpty: Boolean get() = nodes.isEmpty()
    val all: Set<String> get() = nodes.toSet() + frames

    companion object {
        /** 单次整理范围上限（超过时按文件顺序取前 60 个）。 */
        const val LIMIT = 60

        val EMPTY = CanvasScope(emptyList(), emptyList(), 0, true)

        /**
         * - [selection] 为空：整张画布。
         * - 选中了分组框：这个框和它框住的所有对象。
         * - 选中了对象：这些对象；只框住某个分组框一部分成员时那个框不在范围内（框住全部成员才算）。
         * 暂不支持的节点（`kind == null`）不读不动。超过 [limit] 个时按文件顺序取前面的，部分成员落在外面的框不算。
         */
        fun make(doc: CanvasDoc, selection: Set<String>, limit: Int = LIMIT): CanvasScope {
            val visible = doc.visibleNodes
            val membership = doc.membership()
            val whole = selection.none { doc.node(it)?.kind != null }
            var content: List<String>
            var frames: List<String>
            if (whole) {
                content = visible.filter { it.kind?.isContent == true }.map { it.id }
                frames = visible.filter { it.kind == CanvasItemKind.GROUP }.map { it.id }
            } else {
                val picked = HashSet<String>()
                val pickedFrames = HashSet<String>()
                for (id in selection) {
                    val k = doc.node(id)?.kind ?: continue
                    if (k == CanvasItemKind.GROUP) {
                        pickedFrames += id
                        picked += doc.members(id)
                    } else {
                        picked += id
                    }
                }
                // 框住的成员全在范围里的框，也一起替换
                for (g in visible) {
                    if (g.kind != CanvasItemKind.GROUP || g.id in pickedFrames) continue
                    val members = visible.filter { membership[it.id] == g.id }.map { it.id }
                    if (members.isNotEmpty() && members.all { it in picked }) pickedFrames += g.id
                }
                content = visible.filter { it.kind?.isContent == true && it.id in picked }.map { it.id }
                frames = visible.filter { it.id in pickedFrames }.map { it.id }
            }
            val overflow = maxOf(content.size - limit, 0)
            if (overflow > 0) {
                content = content.take(limit)
                // 部分成员被留在范围外的框不能替换（否则那些成员失去框）
                val kept = content.toSet()
                frames = frames.filter { f -> visible.filter { membership[it.id] == f }.all { it.id in kept } }
            }
            return CanvasScope(content, frames, overflow, whole)
        }
    }
}

// —— 重排 ——

/** 一组：组名、颜色、成员（范围内的节点 id，按顺序）。 */
data class OrganizeGroup(val label: String, val color: String? = null, val items: List<String>)

data class Organized(
    val doc: CanvasDoc,
    /** 每个新组：组名与分组框 id（同名的旧框沿用 id，连线因此保留）。 */
    val groups: List<Pair<String, String>>,
    /** 排进右侧一列的（keep_ungrouped）或留在原位的未归类对象。 */
    val ungrouped: List<String>,
    /** 移动了的对象（动效、「适应」用）。 */
    val moved: List<String>,
    /** 被替换掉、没有同名新框接上的旧框；连到它们的连线随框一起去掉（撤销能恢复）。 */
    val removedFrames: List<String>,
    val removedEdges: List<String>,
    /** 不在范围内、没有排的引用原文。 */
    val outOfScope: List<String>,
)

/**
 * `canvas_organize`：把范围内的对象就地重排成组（第 1 节）。
 * - 范围内的旧分组框按新结构替换：同名（忽略首尾空白与大小写）的沿用原 id，连线保留；其余去掉。
 * - 新布局从原范围的左上角开始；范围外的对象（含分组框）都是障碍，不推开、不框进来。
 * - [keepUngrouped] 为真：范围内没进组的排成右侧一列；为假：留在原位不动，也当作障碍。
 * - 连线保留，跟着对象走（两端重新取边）。新框放在最底层（按组的顺序），不压住对象。
 */
fun CanvasAIEdits.organize(
    start: CanvasDoc,
    scope: CanvasScope,
    groups: List<OrganizeGroup>,
    keepUngrouped: Boolean = true,
    config: CanvasLayout.Config = CanvasLayout.Config(),
): Organized {
    var doc = start
    val inScope = scope.nodes.toSet()
    val used = HashSet<String>()
    val outOfScope = ArrayList<String>()
    val cleaned = groups.mapNotNull { g ->
        val items = ArrayList<String>()
        for (id in g.items) {
            if (id !in inScope) { outOfScope += id; continue }
            if (used.add(id)) items += id
        }
        val label = g.label.trim()
        if (items.isEmpty()) null else OrganizeGroup(label.ifEmpty { "分组" }, g.color, items)
    }
    val loose = scope.nodes.filter { it !in used }

    fun frame(id: String): CanvasRect = doc.node(id)?.frame ?: CanvasRect(0.0, 0.0, 0.0, 0.0)
    // 原范围的左上角：范围内的对象和框
    val region = (scope.nodes + scope.frames).map(::frame).reduceOrNull(CanvasRect::union) ?: CanvasRect(0.0, 0.0, 0.0, 0.0)
    val replaced = scope.frames.toSet()
    val obstacles = doc.visibleNodes.filter { it.id !in inScope && it.id !in replaced }.map { it.frame }.toMutableList()
    if (!keepUngrouped) obstacles += loose.map(::frame)

    val layoutGroups = cleaned.map { g -> CanvasLayout.Group(g.label, g.color, g.items.map { CanvasLayout.Item(it, frame(it).size) }) }
    val r = CanvasLayout.arrange(
        layoutGroups,
        if (keepUngrouped) loose.map { CanvasLayout.Item(it, frame(it).size) } else emptyList(),
        region.origin, obstacles, config,
    )
    val moved = ArrayList<String>()
    for (p in r.items) {
        val before = frame(p.id).origin
        if (before != p.origin) moved += p.id
        doc = CanvasEdits.update(doc, p.id) { it.copy(x = p.origin.x, y = p.origin.y) }
    }

    // 旧框：同名的沿用 id（按出现顺序一一对应），其余去掉
    fun key(s: String?) = (s ?: "").trim().lowercase()
    val oldByLabel = LinkedHashMap<String, ArrayDeque<String>>()
    for (id in scope.frames) oldByLabel.getOrPut(key(doc.node(id)?.label)) { ArrayDeque() }.addLast(id)
    val out = ArrayList<Pair<String, String>>()
    val reused = HashSet<String>()
    val fresh = ArrayList<CanvasNode>()
    for (f in r.groups) {
        val id = oldByLabel[key(f.label)]?.removeFirstOrNull()
        if (id != null) {
            reused += id
            doc = CanvasEdits.update(doc, id) { n -> n.withFrame(f.frame).copy(label = f.label, color = f.color ?: n.color) }
            out += f.label to id
        } else {
            val n = CanvasNode(CanvasEdits.newId(doc), CanvasNode.TYPE_GROUP, f.frame.x, f.frame.y, f.frame.w, f.frame.h, color = f.color, label = f.label)
            // 先占住 id，免得下一个新框拿到同一个
            doc = doc.copy(nodes = doc.nodes + n)
            fresh += n
            out += f.label to n.id
        }
    }
    val freshIds = fresh.map { it.id }.toSet()
    doc = doc.copy(nodes = fresh + doc.nodes.filter { it.id !in freshIds })
    val removed = scope.frames.filter { it !in reused }
    val removedSet = removed.toSet()
    val removedEdges = doc.edges.filter { it.fromNode in removedSet || it.toNode in removedSet }.map { it.id }
    if (removed.isNotEmpty()) doc = CanvasEdits.delete(doc, removedSet)
    doc = CanvasEdits.rerouteEdges(doc, moved.toSet() + reused)
    return Organized(doc, out, loose, moved, removed, removedEdges, outOfScope)
}

// —— 一次请求的撤销 ——

/**
 * 画布里 AI 一次请求的全部改动合成一步撤销（第 5 节「写入规则」），挂在画布自己的撤销栈上（底栏「撤销」、Ctrl+Z、
 * 提示条「已整理 · 撤销」同一步），不清空原有历史。
 *
 * 第一次写时记下请求前文件的**原始字节**（调用方先把未保存的内容改动存盘；只差视图不存盘）。撤销时撤销栈正好退到这一步、
 * 内容还是 AI 写完的样子，就把原始字节原样写回：画布逐字节回到请求前，即使原文件不是本应用的写法、或之后视图被「适应」挪过。
 * 期间别处改过（撤销栈上压了别的步骤）就按普通的一步撤销处理。比较内容时不看视图。
 */
class CanvasAIUndo {
    class Step(
        val request: Int,
        val beforeBytes: ByteArray?,
        val beforeDoc: CanvasDoc,
        /** AI 写完后的内容。 */
        var after: CanvasDoc,
        /** 这一步压上撤销栈后栈的深度。 */
        val depth: Int,
    )

    var step: Step? = null
        private set

    /** 这次写会不会新开一步（需要先取请求前的原始字节）。 */
    fun startsNewStep(request: Int, doc: CanvasDoc, history: CanvasHistory): Boolean {
        val s = step ?: return true
        return !(s.request == request && s.depth == history.depth && withoutView(s.after) == withoutView(doc))
    }

    /**
     * AI 写一次：这次请求第一次写时在撤销栈上记一步，之后的写并进同一步。返回写入后的文档（沿用当前的视图字段，AI 不改视图）。
     * [beforeBytes] 只在 [startsNewStep] 为真时用到。
     */
    fun write(next: CanvasDoc, request: Int, doc: CanvasDoc, history: CanvasHistory, beforeBytes: ByteArray?): CanvasDoc {
        val written = keepingView(next, doc)
        if (!startsNewStep(request, doc, history)) {
            step?.after = written
        } else {
            history.record(doc)
            step = Step(request, beforeBytes, doc, written, history.depth)
        }
        return written
    }

    /** 撤销栈顶是不是 AI 那一步、内容没被改过。 */
    fun isOnTop(doc: CanvasDoc, history: CanvasHistory): Boolean {
        val s = step ?: return false
        return history.depth == s.depth && withoutView(doc) == withoutView(s.after)
    }

    class Undone(val doc: CanvasDoc, /** 要原样写回磁盘的字节；null 是普通的一步（按内容保存）。 */ val bytes: ByteArray?)

    /** 撤销一步。撤销栈是空的返回 null。 */
    fun undo(doc: CanvasDoc, history: CanvasHistory): Undone? {
        val top = isOnTop(doc, history)
        val prev = history.undo(doc) ?: return null
        val s = step
        if (!top || s == null) return Undone(prev, null)
        step = null
        return Undone(s.beforeDoc, s.beforeBytes)
    }

    fun clear() { step = null }

    companion object {
        fun withoutView(d: CanvasDoc): CanvasDoc =
            if ("view" in d.fuan || "tableView" in d.fuan) d.copy(fuan = d.fuan - "view" - "tableView") else d

        /** AI 不改视图：写入的文档沿用当前的视图字段（同时处理 2D `view` 与沙盘 `tableView`）。 */
        fun keepingView(d: CanvasDoc, current: CanvasDoc): CanvasDoc {
            var next = withoutView(d)
            current.fuan["view"]?.let { next = next.copy(fuan = next.fuan + ("view" to it)) }
            current.fuan["tableView"]?.let { next = next.copy(fuan = next.fuan + ("tableView" to it)) }
            return next
        }
    }
}
