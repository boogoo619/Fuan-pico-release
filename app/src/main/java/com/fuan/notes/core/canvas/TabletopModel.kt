package com.fuan.notes.core.canvas

import com.fuan.notes.core.vault.VaultPaths
import kotlin.math.abs
import kotlin.random.Random

/**
 * 桌面沙盘模式（Tabletop Volume Canvas）的数据模型与 JSON Canvas `fuan` 扩展读写（SPEC §4）。
 *
 * 2D 画布现已一并识别 `.glb`/`.usdz` 文件节点为 [CanvasItemKind.MODEL] 并纳入分组成员联动；
 * 沙盘专用的预设/AI 占位模型识别与属性读写通过 [tabletopKind]、[tabletopNodes] 与 [TabletopEdits] 提供。
 */

private fun cleanZero(v: Double): Double = if (v == 0.0) 0.0 else v

private fun sanitizeCoord(v: Double): Double = if (v.isFinite()) cleanZero(roundHalfAway(v)) else 0.0

private const val MAX_ELEVATION_M = 0.42

// —— 沙盘相机视图（fuan.tableView） ——

data class TabletopView(
    val cx: Double,
    val cz: Double,
    val zoom: Double = 1.0,
    val yaw: Double = 0.0,
    val tilt: Double = TILT_FLAT,
    val extra: Map<String, Any?> = emptyMap(),
) {
    val center: CanvasPoint get() = CanvasPoint(cx, cz)

    fun normalized(): TabletopView = copy(
        cx = sanitizeCoord(cx),
        cz = sanitizeCoord(cz),
        zoom = roundZoom(zoom),
        yaw = roundYaw(yaw),
        tilt = normalizeTilt(tilt),
    )

    companion object {
        const val MIN_ZOOM = 0.2
        const val MAX_ZOOM = 3.0
        const val TILT_FLAT = 0.0
        const val TILT_ANGLE = 25.0

        val DEFAULT = TabletopView(0.0, 0.0, 1.0, 0.0, TILT_FLAT)

        internal val KNOWN_KEYS = setOf("cx", "cz", "zoom", "yaw", "tilt")

        fun clampZoom(zoom: Double): Double =
            if (!zoom.isFinite()) 1.0 else zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

        fun roundZoom(zoom: Double): Double =
            cleanZero(roundHalfAway(clampZoom(zoom) * 1000.0) / 1000.0)

        fun normalizeYaw(deg: Double): Double {
            if (!deg.isFinite()) return 0.0
            var d = deg
            if (d < -180.0 || d >= 180.0) {
                d = ((d + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
                if (d == 180.0) d = -180.0
            }
            return cleanZero(d)
        }

        fun roundYaw(deg: Double): Double =
            normalizeYaw(roundHalfAway(normalizeYaw(deg) * 10.0) / 10.0)

        fun normalizeTilt(deg: Double): Double {
            if (!deg.isFinite()) return TILT_FLAT
            return if (abs(deg - TILT_ANGLE) < abs(deg - TILT_FLAT)) TILT_ANGLE else TILT_FLAT
        }
    }
}

val CanvasDoc.tableView: TabletopView?
    get() {
        val m = fuan["tableView"] as? Map<*, *> ?: return null
        val cx = (m["cx"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val cz = (m["cz"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
        val zoom = (m["zoom"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val yaw = (m["yaw"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: 0.0
        val tilt = (m["tilt"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: TabletopView.TILT_FLAT
        val extra = LinkedHashMap<String, Any?>()
        m.forEach { (k, v) ->
            if (k is String && k !in TabletopView.KNOWN_KEYS) extra[k] = v
        }
        return TabletopView(
            cx = cx,
            cz = cz,
            zoom = TabletopView.clampZoom(zoom),
            yaw = TabletopView.normalizeYaw(yaw),
            tilt = TabletopView.normalizeTilt(tilt),
            extra = extra,
        )
    }

fun CanvasDoc.withTableView(view: TabletopView?): CanvasDoc {
    if (view == null) return if ("tableView" in fuan) copy(fuan = fuan - "tableView") else this
    val out = LinkedHashMap<String, Any?>()
    (fuan["tableView"] as? Map<*, *>)?.forEach { (k, value) -> if (k is String) out[k] = value }
    view.extra.forEach { (k, value) -> if (k !in TabletopView.KNOWN_KEYS) out[k] = value }
    out["cx"] = sanitizeCoord(view.cx)
    out["cz"] = sanitizeCoord(view.cz)
    out["zoom"] = TabletopView.roundZoom(view.zoom)
    out["yaw"] = TabletopView.roundYaw(view.yaw)
    out["tilt"] = TabletopView.normalizeTilt(view.tilt)
    return copy(fuan = fuan + ("tableView" to out))
}

// —— 贴地手绘笔迹（fuan.strokes） ——

enum class TabletopStrokeKind {
    FREEHAND,
    CIRCLE,
    ARROW;

    val raw: String get() = name.lowercase()

    companion object {
        fun of(raw: String?): TabletopStrokeKind? = entries.firstOrNull { it.raw == raw }
    }
}

data class TabletopStroke(
    val id: String,
    val kind: TabletopStrokeKind,
    val color: String? = null,
    val width: Double = 4.0,
    val points: List<Pair<Double, Double>>,
    val extra: Map<String, Any?> = emptyMap(),
) {
    companion object {
        internal val KNOWN_KEYS = setOf("id", "kind", "color", "width", "points")
    }
}

val CanvasDoc.tabletopStrokes: List<TabletopStroke>
    get() {
        val raw = fuan["strokes"] as? List<*> ?: return emptyList()
        val out = ArrayList<TabletopStroke>(raw.size)
        for (item in raw) {
            val m = item as? Map<*, *> ?: continue
            val id = m["id"] as? String ?: continue
            val kind = TabletopStrokeKind.of(m["kind"] as? String) ?: continue
            val color = m["color"] as? String
            val width = (m["width"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: 4.0
            val rawPoints = m["points"] as? List<*> ?: continue
            val points = ArrayList<Pair<Double, Double>>(rawPoints.size)
            for (pt in rawPoints) {
                val pair = pt as? List<*> ?: continue
                if (pair.size < 2) continue
                val x = (pair[0] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: continue
                val y = (pair[1] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: continue
                points += x to y
            }
            if (points.isEmpty()) continue
            val extra = LinkedHashMap<String, Any?>()
            m.forEach { (k, v) ->
                if (k is String && k !in TabletopStroke.KNOWN_KEYS) extra[k] = v
            }
            out += TabletopStroke(id, kind, color, width, points, extra)
        }
        return out
    }

fun CanvasDoc.withTabletopStrokes(strokes: List<TabletopStroke>): CanvasDoc {
    val encoded = strokes.mapNotNull { s ->
        val validPoints = s.points.filter { (x, y) -> x.isFinite() && y.isFinite() }
        if (validPoints.isEmpty()) return@mapNotNull null
        val m = LinkedHashMap<String, Any?>()
        s.extra.forEach { (k, v) -> if (k !in TabletopStroke.KNOWN_KEYS) m[k] = v }
        m["id"] = s.id
        m["kind"] = s.kind.raw
        s.color?.let { m["color"] = it }
        m["width"] = cleanZero(if (s.width.isFinite() && s.width > 0.0) s.width else 4.0)
        m["points"] = validPoints.map { (x, y) -> listOf(cleanZero(x), cleanZero(y)) }
        m
    }
    if (encoded.isEmpty()) return if ("strokes" in fuan) copy(fuan = fuan - "strokes") else this
    return copy(fuan = fuan + ("strokes" to encoded))
}

// —— 节点沙盘属性与 3D 模型（fuan.pose / yaw / elevation / model） ——

enum class TabletopPose {
    FLAT,
    UPRIGHT;

    val raw: String get() = name.lowercase()

    companion object {
        fun of(raw: String?): TabletopPose = entries.firstOrNull { it.raw == raw } ?: FLAT
    }
}

enum class TabletopPresetModel(
    val raw: String,
    val label: String,
    val defaultColor: String,
    val defaultSize: CanvasSize,
) {
    PAWN("pawn", "棋子", "1", CanvasSize(160.0, 160.0)),
    ROOK("rook", "堡垒", "5", CanvasSize(160.0, 160.0)),
    CUBE("cube", "方块", "3", CanvasSize(160.0, 160.0)),
    CYLINDER("cylinder", "圆柱", "4", CanvasSize(160.0, 160.0)),
    CONE("cone", "圆锥", "2", CanvasSize(160.0, 160.0)),
    SPHERE("sphere", "球体", "6", CanvasSize(160.0, 160.0)),
    PRISM("prism", "棱柱", "3", CanvasSize(160.0, 160.0));

    companion object {
        fun of(raw: String?): TabletopPresetModel? = entries.firstOrNull { it.raw == raw }
    }
}

data class TabletopModelSpec(
    val source: String,
    val preset: String? = null,
    val scale: Double = 1.0,
    val prompt: String? = null,
    val status: String? = null,
    val label: String? = null,
    val taskId: String? = null,
    val channel: String? = null,
    val error: String? = null,
    val extra: Map<String, Any?> = emptyMap(),
) {
    val presetModel: TabletopPresetModel? get() = TabletopPresetModel.of(preset)

    fun toMap(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        extra.forEach { (k, v) -> if (k !in KNOWN_KEYS) m[k] = v }
        m["source"] = source
        preset?.trim()?.takeIf { it.isNotEmpty() }?.let { m["preset"] = it }
        val normalizedScale = roundScale(scale)
        if (source != SOURCE_AI_PLACEHOLDER || normalizedScale != 1.0) {
            m["scale"] = normalizedScale
        }
        prompt?.let { m["prompt"] = it }
        status?.trim()?.takeIf { it.isNotEmpty() }?.let { m["status"] = it }
        label?.trim()?.takeIf { it.isNotEmpty() }?.let { m["label"] = it }
        taskId?.trim()?.takeIf { it.isNotEmpty() }?.let { m["taskId"] = it }
        channel?.trim()?.takeIf { it.isNotEmpty() }?.let { m["channel"] = it }
        error?.trim()?.takeIf { it.isNotEmpty() }?.let { m["error"] = it }
        return m
    }

    companion object {
        const val SOURCE_PRESET = "preset"
        const val SOURCE_FILE = "file"
        const val SOURCE_AI_PLACEHOLDER = "ai_placeholder"
        const val STATUS_PLACEHOLDER = "placeholder"
        const val STATUS_GENERATING = "generating"
        const val STATUS_FAILED = "failed"
        const val MIN_SCALE = 0.25
        const val MAX_SCALE = 3.0
        const val SCALE_STEP = 0.25

        internal val KNOWN_KEYS = setOf("source", "preset", "scale", "prompt", "status", "label", "taskId", "channel", "error")

        fun clampScale(scale: Double): Double =
            if (!scale.isFinite() || scale <= 0.0) 1.0 else scale.coerceIn(MIN_SCALE, MAX_SCALE)

        fun roundScale(scale: Double): Double =
            cleanZero(roundHalfAway(clampScale(scale) * 100.0) / 100.0)

        fun parseScalePercentInput(raw: String): Double? {
            var trimmed = raw.trim()
            if (trimmed.endsWith('%') || trimmed.endsWith('％')) {
                trimmed = trimmed.dropLast(1).trim()
            }
            val percent = trimmed.toDoubleOrNull() ?: return null
            if (!percent.isFinite()) return null
            if (percent < MIN_SCALE * 100.0 || percent > MAX_SCALE * 100.0) return null
            return roundScale(percent / 100.0)
        }

        fun fromMap(raw: Map<*, *>): TabletopModelSpec? {
            val source = raw["source"] as? String ?: return null
            val preset = (raw["preset"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val rawScale = (raw["scale"] as? Number)?.toDouble()
            val scale = if (rawScale != null && rawScale.isFinite() && rawScale > 0.0) clampScale(rawScale) else 1.0
            val prompt = raw["prompt"] as? String
            val status = (raw["status"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val label = (raw["label"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val taskId = (raw["taskId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val channel = (raw["channel"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val error = (raw["error"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val extra = LinkedHashMap<String, Any?>()
            raw.forEach { (k, v) ->
                if (k is String && k !in KNOWN_KEYS) extra[k] = v
            }
            return TabletopModelSpec(source, preset, scale, prompt, status, label, taskId, channel, error, extra)
        }
    }
}

enum class CanvasTabletopKind {
    TEXT,
    STICKY,
    LABEL,
    FILE,
    IMAGE,
    GROUP,
    MODEL;

    val isContent: Boolean get() = this != GROUP
    val isText: Boolean get() = this == TEXT || this == STICKY || this == LABEL
}

val CanvasNode.tabletopKind: CanvasTabletopKind?
    get() {
        if (type == CanvasNode.TYPE_FILE && file?.let(::isSupportedModelFilePath) == true) {
            return CanvasTabletopKind.MODEL
        }
        if (fuan["kind"] == "model" || fuan["model"] != null) {
            return CanvasTabletopKind.MODEL
        }
        return when (kind) {
            CanvasItemKind.STICKY -> CanvasTabletopKind.STICKY
            CanvasItemKind.LABEL -> CanvasTabletopKind.LABEL
            CanvasItemKind.NOTE -> CanvasTabletopKind.FILE
            CanvasItemKind.IMAGE -> CanvasTabletopKind.IMAGE
            CanvasItemKind.MODEL -> CanvasTabletopKind.MODEL
            CanvasItemKind.GROUP -> CanvasTabletopKind.GROUP
            null -> null
        }
    }

val CanvasNode.tabletopPose: TabletopPose
    get() = when (tabletopKind) {
        CanvasTabletopKind.GROUP, CanvasTabletopKind.MODEL -> TabletopPose.FLAT
        else -> TabletopPose.of(fuan["pose"] as? String)
    }

val CanvasNode.tabletopYaw: Double
    get() {
        if (tabletopKind == CanvasTabletopKind.GROUP) return 0.0
        val raw = (fuan["yaw"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return 0.0
        return TabletopView.normalizeYaw(raw)
    }

val CanvasNode.tabletopElevation: Double
    get() {
        if (tabletopKind == CanvasTabletopKind.GROUP) return 0.0
        val raw = (fuan["elevation"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return 0.0
        return cleanZero(raw.coerceIn(0.0, MAX_ELEVATION_M))
    }

val CanvasNode.tabletopModel: TabletopModelSpec?
    get() = (fuan["model"] as? Map<*, *>)?.let(TabletopModelSpec::fromMap)

val CanvasNode.tabletopModelSource: String?
    get() {
        if (tabletopKind != CanvasTabletopKind.MODEL) return null
        return tabletopModel?.source
            ?: if (type == CanvasNode.TYPE_FILE) TabletopModelSpec.SOURCE_FILE else TabletopModelSpec.SOURCE_PRESET
    }

val CanvasNode.tabletopModelScale: Double
    get() = if (tabletopKind == CanvasTabletopKind.MODEL) {
        TabletopModelSpec.clampScale(tabletopModel?.scale ?: 1.0)
    } else {
        1.0
    }

val CanvasNode.tabletopModelDisplayName: String?
    get() = when (tabletopModelSource) {
        TabletopModelSpec.SOURCE_FILE -> tabletopModel?.label?.takeIf { it.isNotBlank() }
        TabletopModelSpec.SOURCE_AI_PLACEHOLDER ->
            tabletopModel?.prompt?.takeIf { it.isNotBlank() } ?: text?.takeIf { it.isNotBlank() }
        TabletopModelSpec.SOURCE_PRESET ->
            text?.takeIf { it.isNotBlank() } ?: tabletopModel?.presetModel?.label
        else -> null
    }

val CanvasNode.tabletopModelRenameInitial: String
    get() = when (tabletopModelSource) {
        TabletopModelSpec.SOURCE_FILE -> tabletopModel?.label.orEmpty()
        TabletopModelSpec.SOURCE_AI_PLACEHOLDER ->
            tabletopModel?.prompt?.takeIf { it.isNotBlank() } ?: text.orEmpty()
        TabletopModelSpec.SOURCE_PRESET ->
            text?.takeIf { it.isNotBlank() } ?: tabletopModel?.presetModel?.label.orEmpty()
        else -> ""
    }

fun CanvasNode.withTabletopProps(
    pose: TabletopPose = this.tabletopPose,
    yaw: Double = this.tabletopYaw,
    elevation: Double = this.tabletopElevation,
    model: TabletopModelSpec? = this.tabletopModel,
): CanvasNode {
    val nextFuan = LinkedHashMap(fuan)
    val isGroup = tabletopKind == CanvasTabletopKind.GROUP
    val isModel = tabletopKind == CanvasTabletopKind.MODEL || model != null

    if (isGroup || isModel || pose == TabletopPose.FLAT) {
        nextFuan.remove("pose")
    } else {
        nextFuan["pose"] = pose.raw
    }

    if (isGroup) {
        nextFuan.remove("yaw")
    } else {
        val ny = TabletopView.roundYaw(yaw)
        if (ny == 0.0) nextFuan.remove("yaw") else nextFuan["yaw"] = ny
    }

    if (isGroup) {
        nextFuan.remove("elevation")
    } else {
        val clamped = if (elevation.isFinite()) elevation.coerceIn(0.0, MAX_ELEVATION_M) else 0.0
        val ne = cleanZero(roundHalfAway(clamped * 1000.0) / 1000.0)
        if (ne == 0.0) nextFuan.remove("elevation") else nextFuan["elevation"] = ne
    }

    if (model == null) {
        nextFuan.remove("model")
    } else {
        nextFuan["model"] = model.toMap()
    }

    return if (nextFuan == fuan) this else copy(fuan = nextFuan)
}

// —— 沙盘视图节点与「框住即属于」成员（包含 .glb / .usdz 模型） ——

val CanvasDoc.tabletopNodes: List<CanvasNode>
    get() = nodes.filter { it.tabletopKind != null }

val CanvasDoc.tabletopVisibleEdges: List<CanvasEdge>
    get() {
        val shown = tabletopNodes.mapTo(HashSet()) { it.id }
        return edges.filter { it.fromNode in shown && it.toNode in shown }
    }

fun CanvasDoc.tabletopMembership(): Map<String, String> {
    val visible = tabletopNodes
    val groups = visible.filter { it.tabletopKind == CanvasTabletopKind.GROUP }
    if (groups.isEmpty()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (n in visible) {
        if (n.tabletopKind?.isContent != true) continue
        val f = n.frame
        groups.filter { it.frame.contains(f) }.minByOrNull { it.width * it.height }?.let { out[n.id] = it.id }
    }
    return out
}

fun CanvasDoc.tabletopMembers(groupId: String): List<String> {
    val map = tabletopMembership()
    return tabletopNodes.filter { map[it.id] == groupId }.map { it.id }
}

fun CanvasDoc.tabletopContentBounds(): CanvasRect? =
    tabletopNodes.map { it.frame }.reduceOrNull(CanvasRect::union)

/** 计算全部手绘笔迹的外接矩形（含线宽外扩、圆半径与箭头翼展）。 */
fun CanvasDoc.strokeBounds(): CanvasRect? {
    var total: CanvasRect? = null
    for (s in tabletopStrokes) {
        val halfW = (if (s.width.isFinite() && s.width > 0.0) s.width else 4.0) * 0.5
        val rect: CanvasRect? = when (s.kind) {
            TabletopStrokeKind.CIRCLE -> {
                val fitted = TabletopMath.fitCircle(s.points)
                if (fitted != null) {
                    CanvasRect(
                        fitted.centerX - fitted.radius,
                        fitted.centerY - fitted.radius,
                        fitted.radius * 2.0,
                        fitted.radius * 2.0,
                    )
                } else {
                    pointsRect(s.points)
                }
            }
            TabletopStrokeKind.ARROW -> {
                val arrow = TabletopMath.arrowGeometry(s.points, s.width)
                val allPts = if (arrow != null) {
                    s.points + listOf(arrow.tip, arrow.headLeft, arrow.headRight)
                } else {
                    s.points
                }
                pointsRect(allPts)
            }
            TabletopStrokeKind.FREEHAND -> pointsRect(s.points)
        }
        val expanded = rect?.let { CanvasRect(it.x - halfW, it.y - halfW, it.w + halfW * 2.0, it.h + halfW * 2.0) }
        if (expanded != null) {
            total = total?.union(expanded) ?: expanded
        }
    }
    return total
}

fun CanvasDoc.fitAllBounds(): CanvasRect? =
    listOfNotNull(contentBounds(), strokeBounds()).reduceOrNull(CanvasRect::union)

fun CanvasDoc.tabletopFitAllBounds(): CanvasRect? =
    listOfNotNull(tabletopContentBounds(), strokeBounds()).reduceOrNull(CanvasRect::union)

private fun pointsRect(points: List<Pair<Double, Double>>): CanvasRect? {
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    var any = false
    for ((x, y) in points) {
        if (!x.isFinite() || !y.isFinite()) continue
        any = true
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }
    return if (any) CanvasRect(minX, minY, maxX - minX, maxY - minY) else null
}

// —— 沙盘编辑纯函数 ——

object TabletopEdits {

    /** 16 位十六进制 id，不与已有节点、连线、笔迹重复。 */
    fun newStrokeId(doc: CanvasDoc, random: Random = Random.Default): String {
        val used = HashSet<String>().apply {
            doc.nodes.mapTo(this) { it.id }
            doc.edges.mapTo(this) { it.id }
            doc.tabletopStrokes.mapTo(this) { it.id }
        }
        while (true) {
            val id = String.format("%016x", random.nextLong())
            if (id !in used) return id
        }
    }

    /** 沙盘落点：避开沙盘内容对象（含 `.glb`/`.usdz` 模型）。 */
    fun spot(doc: CanvasDoc, size: CanvasSize, center: CanvasPoint, visible: CanvasRect? = null): CanvasRect {
        val occupied = doc.tabletopNodes.filter { it.tabletopKind?.isContent == true }.map { it.frame }
        return CanvasGeometry.freeSpot(size, center, occupied, visible?.inset(CanvasEdits.STEP, CanvasEdits.STEP))
    }

    /** 拖动集合：分组框带上内部成员（含 `.glb`/`.usdz` 模型）。 */
    fun dragSet(doc: CanvasDoc, ids: Collection<String>): Set<String> {
        val out = LinkedHashSet(ids)
        ids.forEach { id ->
            if (doc.node(id)?.tabletopKind == CanvasTabletopKind.GROUP) {
                out += doc.tabletopMembers(id)
            }
        }
        return out
    }

    /** 沙盘内水平平移（分组框联动含模型在内的全部成员）。 */
    fun move(doc: CanvasDoc, ids: Collection<String>, dx: Double, dy: Double): CanvasDoc {
        if (dx == 0.0 && dy == 0.0 || ids.isEmpty()) return doc
        val moving = dragSet(doc, ids)
        val moved = doc.copy(nodes = doc.nodes.map {
            if (it.id in moving) it.copy(x = roundHalfAway(it.x + dx), y = roundHalfAway(it.y + dy)) else it
        })
        return CanvasEdits.rerouteEdges(moved, moving)
    }

    /** 沙盘成组：支持框住所选的全部沙盘内容对象（含 `.glb`/`.usdz` 模型）。 */
    fun group(doc: CanvasDoc, ids: Collection<String>, label: String = "分组"): Pair<CanvasDoc, String>? {
        val wanted = ids.toSet()
        val bounds = doc.nodes.filter { it.id in wanted && it.tabletopKind?.isContent == true }
            .map { it.frame }.reduceOrNull(CanvasRect::union) ?: return null
        val id = CanvasEdits.newId(doc)
        val g = CanvasNode(
            id, CanvasNode.TYPE_GROUP,
            bounds.x - CanvasSizes.GROUP_PAD_LEFT, bounds.y - CanvasSizes.GROUP_PAD_TOP,
            bounds.w + CanvasSizes.GROUP_PAD_LEFT + CanvasSizes.GROUP_PAD_RIGHT,
            bounds.h + CanvasSizes.GROUP_PAD_TOP + CanvasSizes.GROUP_PAD_BOTTOM,
            label = label,
        )
        return doc.copy(nodes = listOf(g) + doc.nodes) to id
    }

    /** 删除分组框及其内部成员（含 `.glb`/`.usdz` 模型）与相连连线。 */
    fun deleteGroupAndContents(doc: CanvasDoc, id: String): CanvasDoc =
        CanvasEdits.delete(doc, listOf(id) + doc.tabletopMembers(id))

    fun setPose(doc: CanvasDoc, id: String, pose: TabletopPose): CanvasDoc =
        CanvasEdits.update(doc, id) { it.withTabletopProps(pose = pose) }

    fun setYaw(doc: CanvasDoc, id: String, yaw: Double): CanvasDoc =
        CanvasEdits.update(doc, id) { it.withTabletopProps(yaw = yaw) }

    fun setElevation(doc: CanvasDoc, id: String, elevation: Double): CanvasDoc =
        CanvasEdits.update(doc, id) { it.withTabletopProps(elevation = elevation) }

    fun setModelScale(doc: CanvasDoc, id: String, scale: Double): CanvasDoc =
        CanvasEdits.update(doc, id) { node ->
            if (node.tabletopKind != CanvasTabletopKind.MODEL) return@update node
            val nextScale = TabletopModelSpec.roundScale(scale)
            val baseSpec = node.tabletopModel ?: TabletopModelSpec(
                source = node.tabletopModelSource ?: TabletopModelSpec.SOURCE_FILE,
            )
            node.withTabletopProps(model = baseSpec.copy(scale = nextScale))
        }

    fun renameModel(doc: CanvasDoc, id: String, newName: String): CanvasDoc =
        CanvasEdits.update(doc, id) { node ->
            val source = node.tabletopModelSource ?: return@update node
            val trimmed = newName.trim()
            when (source) {
                TabletopModelSpec.SOURCE_FILE -> {
                    val baseSpec = node.tabletopModel ?: TabletopModelSpec(source = TabletopModelSpec.SOURCE_FILE)
                    node.withTabletopProps(model = baseSpec.copy(label = trimmed.ifEmpty { null }))
                }
                TabletopModelSpec.SOURCE_AI_PLACEHOLDER -> {
                    val baseSpec = node.tabletopModel ?: TabletopModelSpec(
                        source = TabletopModelSpec.SOURCE_AI_PLACEHOLDER,
                        status = TabletopModelSpec.STATUS_PLACEHOLDER,
                    )
                    node.copy(text = trimmed)
                        .withTabletopProps(model = baseSpec.copy(prompt = trimmed.ifEmpty { null }))
                }
                else -> node.copy(text = trimmed)
            }
        }

    /**
     * 复制选中的沙盘节点（或分组及其成员），完整保留沙盘姿态/高度/朝向/模型缩放与名称：
     * - 单选单个非分组节点：借助 [spot] 找邻近空位摆放；
     * - 分组或多选：保留成员相对布局与内部连线；分组框优先向右/下无重叠错开，避免与原分组「框住即属于」冲突。
     */
    fun duplicate(
        doc: CanvasDoc,
        ids: Collection<String>,
        visible: CanvasRect? = null,
        random: Random = Random.Default,
    ): Pair<CanvasDoc, Set<String>>? {
        val selected = ids.distinct()
            .mapNotNull { doc.node(it) }
            .filter { it.tabletopKind != null }
        if (selected.isEmpty()) return null

        if (selected.size == 1 && selected[0].tabletopKind != CanvasTabletopKind.GROUP) {
            val orig = selected[0]
            val desiredCenter = CanvasPoint(orig.frame.centerX + CanvasEdits.STEP, orig.frame.centerY + CanvasEdits.STEP)
            val rect = spot(doc, orig.frame.size, desiredCenter, visible)
            val copyId = CanvasEdits.newId(doc, random)
            val copied = orig.copy(
                id = copyId,
                x = roundHalfAway(rect.x),
                y = roundHalfAway(rect.y),
            )
            return doc.copy(nodes = doc.nodes + copied) to setOf(copyId)
        }

        val copyIds = dragSet(doc, selected.map { it.id })
        val toCopy = doc.nodes.filter { it.id in copyIds && it.tabletopKind != null }
        if (toCopy.isEmpty()) return null

        val bounds = toCopy.map { it.frame }.reduce(CanvasRect::union)
        val hasGroup = toCopy.any { it.tabletopKind == CanvasTabletopKind.GROUP }
        val (dx, dy) = chooseDuplicateOffset(bounds, hasGroup, visible)

        val usedIds = HashSet<String>().apply {
            doc.nodes.mapTo(this) { it.id }
            doc.edges.mapTo(this) { it.id }
        }
        fun nextUniqueId(): String {
            while (true) {
                val candidate = String.format("%016x", random.nextLong())
                if (usedIds.add(candidate)) return candidate
            }
        }

        val idMap = LinkedHashMap<String, String>(toCopy.size)
        for (n in toCopy) {
            idMap[n.id] = nextUniqueId()
        }

        val copiedGroups = ArrayList<CanvasNode>()
        val copiedContent = ArrayList<CanvasNode>()
        for (n in toCopy) {
            val copied = n.copy(
                id = idMap.getValue(n.id),
                x = roundHalfAway(n.x + dx),
                y = roundHalfAway(n.y + dy),
            )
            if (copied.tabletopKind == CanvasTabletopKind.GROUP) {
                copiedGroups += copied
            } else {
                copiedContent += copied
            }
        }

        val copiedEdges = doc.edges.mapNotNull { e ->
            val newFrom = idMap[e.fromNode] ?: return@mapNotNull null
            val newTo = idMap[e.toNode] ?: return@mapNotNull null
            e.copy(id = nextUniqueId(), fromNode = newFrom, toNode = newTo)
        }

        val nextNodes = copiedGroups + doc.nodes + copiedContent
        val nextSelected = selected.mapNotNull { idMap[it.id] }.toSet()
        return doc.copy(nodes = nextNodes, edges = doc.edges + copiedEdges) to nextSelected
    }

    private fun chooseDuplicateOffset(
        bounds: CanvasRect,
        hasGroup: Boolean,
        visible: CanvasRect?,
    ): Pair<Double, Double> {
        val step = CanvasEdits.STEP
        if (!hasGroup) {
            if (visible == null) return step to step
            val sx = if (bounds.right + step <= visible.right) step else if (bounds.x - step >= visible.x) -step else step
            val sy = if (bounds.bottom + step <= visible.bottom) step else if (bounds.y - step >= visible.y) -step else step
            return sx to sy
        }
        val candidates = listOf(
            (bounds.w + step) to 0.0,
            0.0 to (bounds.h + step),
            -(bounds.w + step) to 0.0,
            0.0 to -(bounds.h + step),
        )
        if (visible != null) {
            for ((dx, dy) in candidates) {
                if (visible.contains(bounds.offset(dx, dy))) return dx to dy
            }
        }
        return candidates.first()
    }

    fun addPresetModel(
        doc: CanvasDoc,
        preset: TabletopPresetModel,
        center: CanvasPoint,
        color: String? = preset.defaultColor,
        label: String? = preset.label,
        visible: CanvasRect? = null,
    ): Pair<CanvasDoc, String> {
        val id = CanvasEdits.newId(doc)
        val rect = spot(doc, preset.defaultSize, center, visible)
        val spec = TabletopModelSpec(source = TabletopModelSpec.SOURCE_PRESET, preset = preset.raw, scale = 1.0)
        val node = CanvasNode(
            id = id,
            type = CanvasNode.TYPE_TEXT,
            x = rect.x,
            y = rect.y,
            width = rect.w,
            height = rect.h,
            color = color,
            text = label.orEmpty(),
            fuan = mapOf("kind" to "model", "model" to spec.toMap()),
        )
        return doc.copy(nodes = doc.nodes + node) to id
    }

    fun addFileModel(
        doc: CanvasDoc,
        filePath: String,
        center: CanvasPoint,
        scale: Double = 1.0,
        visible: CanvasRect? = null,
    ): Pair<CanvasDoc, String> {
        val id = CanvasEdits.newId(doc)
        val rect = spot(doc, CanvasSize(220.0, 220.0), center, visible)
        val spec = TabletopModelSpec(source = TabletopModelSpec.SOURCE_FILE, scale = scale)
        val node = CanvasNode(
            id = id,
            type = CanvasNode.TYPE_FILE,
            x = rect.x,
            y = rect.y,
            width = rect.w,
            height = rect.h,
            file = filePath,
            fuan = mapOf("model" to spec.toMap()),
        )
        return doc.copy(nodes = doc.nodes + node) to id
    }

    fun addAiPlaceholderModel(
        doc: CanvasDoc,
        prompt: String,
        center: CanvasPoint,
        color: String? = "5",
        visible: CanvasRect? = null,
        status: String = TabletopModelSpec.STATUS_PLACEHOLDER,
        channel: String? = null,
        preset: String? = null,
    ): Pair<CanvasDoc, String> {
        val id = CanvasEdits.newId(doc)
        val rect = spot(doc, CanvasSize(220.0, 220.0), center, visible)
        val spec = TabletopModelSpec(
            source = TabletopModelSpec.SOURCE_AI_PLACEHOLDER,
            preset = preset,
            prompt = prompt,
            status = status,
            channel = channel,
        )
        val node = CanvasNode(
            id = id,
            type = CanvasNode.TYPE_TEXT,
            x = rect.x,
            y = rect.y,
            width = rect.w,
            height = rect.h,
            color = color,
            text = prompt,
            fuan = mapOf("kind" to "model", "model" to spec.toMap()),
        )
        return doc.copy(nodes = doc.nodes + node) to id
    }

    /** 更新 AI 占位节点状态（`generating` / `failed`、`taskId`、`error`）；节点已被删除或已升级时静默跳过。 */
    fun updateAiPlaceholderState(
        doc: CanvasDoc,
        nodeId: String,
        status: String,
        taskId: String? = null,
        channel: String? = null,
        preset: String? = null,
        error: String? = null,
    ): CanvasDoc = CanvasEdits.update(doc, nodeId) { node ->
        if (node.tabletopModelSource != TabletopModelSpec.SOURCE_AI_PLACEHOLDER) return@update node
        val base = node.tabletopModel ?: TabletopModelSpec(
            source = TabletopModelSpec.SOURCE_AI_PLACEHOLDER,
            prompt = node.text?.takeIf { it.isNotBlank() },
        )
        val nextSpec = base.copy(
            status = status,
            taskId = taskId ?: base.taskId,
            channel = channel ?: base.channel,
            preset = preset ?: base.preset,
            error = error,
        )
        node.withTabletopProps(model = nextSpec)
    }

    /**
     * 将生成中的 AI 占位节点原位升级为真实 `.glb` 文件模型节点：
     * 保留节点 id、最新位置、朝向、悬空高度、缩放与连线；若节点已被删除则绝不复活。
     */
    fun upgradeAiPlaceholderToFileModel(
        doc: CanvasDoc,
        nodeId: String,
        vaultRelativePath: String,
    ): CanvasDoc = CanvasEdits.update(doc, nodeId) { node ->
        if (node.tabletopModelSource != TabletopModelSpec.SOURCE_AI_PLACEHOLDER) return@update node
        val oldSpec = node.tabletopModel
        val prompt = oldSpec?.prompt?.trim()?.takeIf { it.isNotEmpty() } ?: node.text?.trim()?.takeIf { it.isNotEmpty() }
        val label = oldSpec?.label?.trim()?.takeIf { it.isNotEmpty() } ?: prompt?.take(24)
        val fileSpec = TabletopModelSpec(
            source = TabletopModelSpec.SOURCE_FILE,
            scale = oldSpec?.scale ?: 1.0,
            prompt = prompt,
            label = label,
        )
        val nextFuan = LinkedHashMap(node.fuan)
        nextFuan.remove("kind")
        nextFuan["model"] = fileSpec.toMap()
        CanvasNode(
            id = node.id,
            type = CanvasNode.TYPE_FILE,
            x = node.x,
            y = node.y,
            width = node.width,
            height = node.height,
            color = null,
            text = null,
            file = vaultRelativePath,
            fuan = nextFuan,
            extra = node.extra,
        )
    }

    fun addStroke(doc: CanvasDoc, stroke: TabletopStroke): CanvasDoc =
        doc.withTabletopStrokes(doc.tabletopStrokes + stroke)

    fun removeStroke(doc: CanvasDoc, strokeId: String): CanvasDoc {
        val current = doc.tabletopStrokes
        val filtered = current.filter { it.id != strokeId }
        return if (filtered.size == current.size) doc else doc.withTabletopStrokes(filtered)
    }

    fun clearStrokes(doc: CanvasDoc): CanvasDoc = doc.withTabletopStrokes(emptyList())
}
