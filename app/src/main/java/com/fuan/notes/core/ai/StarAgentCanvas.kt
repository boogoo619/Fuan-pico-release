package com.fuan.notes.core.ai

import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasItemKind
import com.fuan.notes.core.canvas.JsonCanvas
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * 星图里的画布工具（canvas-ai.md 第 5、6 节 C3）：create_canvas、read_canvas、canvas_add、canvas_connect
 * （visionOS `StarAgent+Canvas.swift`）。改动算法在 [CanvasAIEdits]，这里只解析参数、读写（经 [StarMapActions]）、拼回复。
 * 星图里看不到画布，所以都没有动效；写完由星图出「已存为画布 / 已加入」小卡（[StarMapActions.canvasSaved]）。
 */
internal class StarCanvasTools(
    private val actions: StarMapActions,
    private val index: VaultIndex,
    private val events: AgentEventHub,
    private val book: ResultBook,
    private val tuning: RelevanceTuning,
    private val request: Int,
) {
    /** 本次请求新建的画布（索引是请求开始时的快照，里面还没有它们）。 */
    val createdCanvases = mutableListOf<String>()

    /** 请求开始时的星图现状（create_canvas 的「面前的东西」与 keep_spatial 的方位）。 */
    var snapshot = StarMapSnapshot()

    /** 仓库里的画布：请求开始时的索引 + 本次请求新建的。 */
    fun canvasPaths(): List<String> = (index.canvasPaths() + createdCanvases).distinct().sorted()

    private fun unknownCanvas(raw: String?, canvases: List<String>): JObject =
        jobj("error" to "找不到这张画布：${raw ?: "（没给）"}", "canvases" to canvases.take(40))

    fun parseItems(v: Any?): Pair<List<CanvasItemSpec>, List<String>> = parseCanvasItems(v, index)

    fun parseLinks(v: Any?): List<CanvasLinkSpec> = parseCanvasLinks(v)

    private suspend fun load(path: String): CanvasDoc? {
        val data = actions.canvasData(path) ?: return null
        return runCatching { JsonCanvas.decode(String(data, Charsets.UTF_8).removePrefix("﻿")) }.getOrNull()
    }

    // —— 读 ——

    suspend fun readCanvas(args: JObject, canvases: List<String>): JObject {
        val raw = args["canvas"].str
        val path = raw?.let { CanvasRefs.resolveCanvas(it, canvases) } ?: return unknownCanvas(raw, canvases)
        val doc = load(path) ?: return jobj("error" to "画布读不出来：$path")
        val group = args["group"].str?.trim()?.ifEmpty { null }
        val out = CanvasReader.describe(doc, path, group, index)
        if (out.containsKey("error")) return out
        return LinkedHashMap(out).apply { put("result_id", book.add(ResultBook.Entry.Canvas(path))) }
    }

    // —— 写 ——

    /** 写入并记撤销；成功后让星图出小卡。 */
    private suspend fun commit(doc: CanvasDoc, path: String, created: Boolean): Boolean {
        val ok = actions.writeCanvas(CanvasWrite(path, JsonCanvas.encode(doc).toByteArray(Charsets.UTF_8), request))
        if (!ok) return false
        if (created) createdCanvases += path
        val kind = if (path in createdCanvases) CanvasNotice.Kind.CREATED else CanvasNotice.Kind.ADDED
        actions.canvasSaved(CanvasNotice(path, kind))
        return true
    }

    suspend fun createCanvas(args: JObject): JObject {
        val snap = snapshot
        val groups = mutableListOf<CanvasGroupSpec>()
        val loose = mutableListOf<CanvasItemSpec>()
        val missing = mutableListOf<String>()
        // 面前的东西：拉到面前的星 + 打开的卡片
        val inFront = (snap.front + snap.openCards).toSet()
        args["from_result"].str?.let { ref ->
            when (val e = book.get(ref)) {
                is ResultBook.Entry.Gather -> for (g in e.groups) {
                    // 聚拢结果按现在还在面前的成员（期间放回的不要）；一团全放回了才按当时的
                    val live = g.paths.filter { it in inFront }
                    groups += CanvasGroupSpec(g.label, items = live.ifEmpty { g.paths }.map { CanvasItemSpec.note(it) })
                }
                is ResultBook.Entry.Classify -> for (cat in e.result.categories) {
                    if (cat == JudgeTuning.OTHER_CATEGORY) continue
                    val ps = e.result.items.filter { it.category == cat }.map { it.path }
                    if (ps.isNotEmpty()) groups += CanvasGroupSpec(cat, items = ps.map { CanvasItemSpec.note(it) })
                }
                is ResultBook.Entry.Read -> loose += e.paths.map { CanvasItemSpec.note(it) }
                is ResultBook.Entry.Search -> loose += e.scores.filter { it.relevance >= tuning.threshold }.map { CanvasItemSpec.note(it.path) }
                is ResultBook.Entry.Canvas, null -> return jobj("error" to "没有这个结果编号：$ref")
            }
        }
        for (g in args["groups"].list ?: emptyList()) {
            val (items, miss) = parseItems(g["items"])
            missing += miss
            if (items.isNotEmpty()) groups += CanvasGroupSpec(g["label"].str ?: "分组", presetColor(g["color"].str), items)
        }
        val (extra, miss) = parseItems(args["items"])
        loose += extra
        missing += miss
        // 什么都没给：用面前的东西（聚拢的各团各成一组，其余面前的卡 / 星零散放）
        if (groups.isEmpty() && loose.isEmpty() && missing.isEmpty()) {
            groups += snap.gathered.map { g -> CanvasGroupSpec(g.label, items = g.paths.map { CanvasItemSpec.note(it) }) }
            val seen = snap.gathered.flatMap { it.paths }.toMutableSet()
            for (p in snap.openCards + snap.front) if (seen.add(p)) loose += CanvasItemSpec.note(p)
        }
        if (groups.isEmpty() && loose.isEmpty()) {
            events.emit(AgentEvent.Notice("面前还没有笔记"))
            val out = linkedMapOf<String, Any?>("error" to "面前还没有笔记，没有新建画布")
            if (missing.isNotEmpty()) out["not_found"] = missing
            return out
        }
        val keep = args["layout"].str == "keep_spatial"
        val sources = (groups.flatMap { it.items } + loose).mapNotNull { it.path }
        val existing = index.files.keys + createdCanvases
        val title = args["title"].str?.trim().orEmpty()
        val path = CanvasDraftPath.make(title.ifEmpty { "未命名画布" }, args["folder"].str, sources, existing)
        val made = CanvasAIEdits.create(groups, loose, parseLinks(args["links"]), if (keep) snap.spatial else null, index)
        val doc = made.doc
        if (!currentCoroutineContext().isActive) return jobj("error" to "已停止，未写入")
        if (!commit(doc, path, created = true)) return jobj("error" to "写入失败")

        val membership = doc.membership()
        val frames = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        val labels = frames.associate { it.id to (it.label ?: "") }
        val out = linkedMapOf<String, Any?>(
            "path" to path, "title" to CanvasRefs.title(path),
            "groups" to frames.map { g -> jobj("id" to g.id, "label" to (g.label ?: ""), "count" to doc.members(g.id).size) },
            "nodes" to doc.visibleNodes.filter { it.kind != CanvasItemKind.GROUP }.map { n ->
                val o = linkedMapOf<String, Any?>("id" to n.id)
                val f = n.file
                if (f != null) { o["path"] = f; o["title"] = VaultPaths.title(f) } else o["text"] = (n.text ?: "").takeCodePoints(60)
                membership[n.id]?.let { o["group"] = labels[it] ?: "" }
                o
            },
            "links_added" to made.connected.added.size,
        )
        if (keep) {
            val unplaced = sources.filter { snap.spatial[it] == null }
            if (unplaced.isNotEmpty()) out["no_position"] = unplaced.map(VaultPaths::title)
        }
        if (made.connected.unresolved.isNotEmpty()) out["links_unresolved"] = made.connected.unresolved
        if (missing.isNotEmpty()) out["not_found"] = missing
        return out
    }

    suspend fun editCanvas(name: AgentToolName, args: JObject): JObject {
        val canvases = canvasPaths()
        val raw = args["canvas"].str
        val path = raw?.let { CanvasRefs.resolveCanvas(it, canvases) } ?: return unknownCanvas(raw, canvases)
        val before = load(path) ?: return jobj("error" to "画布读不出来：$path")
        val out = linkedMapOf<String, Any?>("canvas" to path)
        val doc: CanvasDoc
        if (name == AgentToolName.CANVAS_ADD) {
            val (items, missing) = parseItems(args["items"])
            if (missing.isNotEmpty()) out["not_found"] = missing
            if (items.isEmpty()) { out["error"] = "没有可加的对象"; return out }
            val r = CanvasAIEdits.add(before, items)
            doc = r.doc
            out["added"] = r.ids.zip(r.groups).map { (id, g) ->
                val o = linkedMapOf<String, Any?>("id" to id)
                doc.node(id)?.file?.let { o["title"] = VaultPaths.title(it) }
                o["group"] = g ?: "（组外，视图中心的空位）"
                o
            }
            if (r.already.isNotEmpty()) out["already_on_canvas"] = r.already.map(VaultPaths::title)
            if (r.unknownGroups.isNotEmpty()) out["unknown_groups"] = r.unknownGroups
            if (r.overflow.isNotEmpty()) out["group_full"] = r.overflow
        } else {
            val links = parseLinks(args["links"])
            if (links.isEmpty()) { out["error"] = "没有连线"; return out }
            val r = CanvasAIEdits.connect(before, links, index)
            doc = r.doc
            out["added"] = r.added.size
            if (r.existing.isNotEmpty()) out["already_connected"] = r.existing.size
            if (r.unresolved.isNotEmpty()) out["unresolved"] = r.unresolved
        }
        if (doc == before) { out["note"] = "没有改动"; return out }
        if (!currentCoroutineContext().isActive) return jobj("error" to "已停止，未写入")
        if (!commit(doc, path, created = false)) return jobj("error" to "写入失败")
        return out
    }
}

/** `items` 参数：笔记路径字符串，或 {type, path, content, color, group}。返回 (对象, 找不到的笔记原文)。 */
internal fun parseCanvasItems(v: Any?, index: VaultIndex): Pair<List<CanvasItemSpec>, List<String>> {
    val items = mutableListOf<CanvasItemSpec>()
    val missing = mutableListOf<String>()
    for (e in v.list ?: emptyList()) {
        val s = e.str
        if (s != null) {
            val p = NotePathResolver.resolve(s.removePrefix("note:"), index)
            if (p != null) items += CanvasItemSpec.note(p) else missing += s
            continue
        }
        if (e.obj == null) continue
        val group = e["group"].str?.removePrefix("group:")
        val type = e["type"].str ?: if (e["path"] != null) "note" else "sticky"
        when (type) {
            "note" -> {
                val raw = e["path"].str ?: e["content"].str ?: ""
                val p = NotePathResolver.resolve(raw.removePrefix("note:"), index)
                if (p != null) items += CanvasItemSpec(CanvasItemSpec.Kind.NOTE, path = p, group = group) else missing += raw
            }
            "text", "label" -> {
                val t = e["content"].str ?: ""
                if (t.isNotEmpty()) items += CanvasItemSpec(CanvasItemSpec.Kind.TEXT, t, color = presetColor(e["color"].str), group = group)
            }
            else -> {
                val t = e["content"].str ?: ""
                if (t.isNotEmpty()) items += CanvasItemSpec(CanvasItemSpec.Kind.STICKY, t, color = presetColor(e["color"].str), group = group)
            }
        }
    }
    return items to missing
}

internal fun parseCanvasLinks(v: Any?): List<CanvasLinkSpec> = (v.list ?: emptyList()).mapNotNull { l ->
    val from = l["from"].str ?: return@mapNotNull null
    val to = l["to"].str ?: return@mapNotNull null
    CanvasLinkSpec(from, to, l["label"].str)
}
