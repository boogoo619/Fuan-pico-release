package com.fuan.notes.core.canvas

import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultPaths
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// 画布的数据模型（canvas.md「一 · 对象」「三 · 文件格式」）。
// 坐标用画布单位，缩放 100% 时 1 单位 = 1 dp。所有类型不可变，编辑见 CanvasEdits。

// —— 几何基本类型 ——

data class CanvasPoint(val x: Double, val y: Double) {
    companion object {
        val ZERO = CanvasPoint(0.0, 0.0)
    }
}

data class CanvasSize(val w: Double, val h: Double)

/** 画布上的矩形。[contains] 对点是左闭右开，和命中判断保持一致。 */
data class CanvasRect(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right: Double get() = x + w
    val bottom: Double get() = y + h
    val centerX: Double get() = x + w / 2
    val centerY: Double get() = y + h / 2
    val center: CanvasPoint get() = CanvasPoint(centerX, centerY)
    val origin: CanvasPoint get() = CanvasPoint(x, y)
    val size: CanvasSize get() = CanvasSize(w, h)
    val area: Double get() = w * h

    fun contains(p: CanvasPoint): Boolean = p.x >= x && p.x < right && p.y >= y && p.y < bottom

    /** 完全落在里面（边重合也算）。「框住即属于」用它。 */
    fun contains(r: CanvasRect): Boolean = r.x >= x && r.y >= y && r.right <= right && r.bottom <= bottom

    /** 有面积的重叠；只碰边不算。 */
    fun intersects(r: CanvasRect): Boolean = x < r.right && r.x < right && y < r.bottom && r.y < bottom

    fun union(r: CanvasRect): CanvasRect {
        val l = min(x, r.x)
        val t = min(y, r.y)
        return CanvasRect(l, t, max(right, r.right) - l, max(bottom, r.bottom) - t)
    }

    fun offset(dx: Double, dy: Double): CanvasRect = copy(x = x + dx, y = y + dy)

    fun inset(dx: Double, dy: Double): CanvasRect = CanvasRect(x + dx, y + dy, w - dx * 2, h - dy * 2)

    companion object {
        fun of(origin: CanvasPoint, size: CanvasSize) = CanvasRect(origin.x, origin.y, size.w, size.h)
    }
}

/** 四舍五入，0.5 远离零取整（与 Swift 的 `rounded()` 相同，两端写出的整数坐标才一致）。 */
internal fun roundHalfAway(v: Double): Double =
    if (!v.isFinite()) v else if (v >= 0) floor(v + 0.5) else -floor(-v + 0.5)

// —— 对象种类与属性 ——

/** 画布上显示得出来的对象（连线另算）。 */
enum class CanvasItemKind {
    /** 带底色的便签 */
    STICKY,
    /** 没有边框的文字 */
    LABEL,
    /** 引用仓库里的 `.md` */
    NOTE,
    /** 引用仓库里的图片 */
    IMAGE,
    /** 引用仓库里的 3D 模型（`.glb` / `.usdz`） */
    MODEL,
    /** 分组框 */
    GROUP;

    /** 选择模式能选、能连线、能成组的对象类型。 */
    val isContent: Boolean get() = this != GROUP
    val isText: Boolean get() = this == STICKY || this == LABEL
}

/** 便签、文本的三档字号（缩放 100% 时的点数）。存在 `fuan.fontSize`，中不写。 */
enum class CanvasFontSize(val points: Double, val title: String) {
    SMALL(24.0, "小"),
    MEDIUM(32.0, "中"),
    LARGE(48.0, "大");

    val raw: String get() = name.lowercase()

    companion object {
        /** 不认识的值按「中」。 */
        fun of(raw: String?): CanvasFontSize = entries.firstOrNull { it.raw == raw } ?: MEDIUM
    }
}

/** 连线端点所在的边。JSON Canvas 没有缺省值，所以 浮案 写出的连线总带上它。 */
enum class CanvasSide {
    TOP, BOTTOM, LEFT, RIGHT;

    val raw: String get() = name.lowercase()

    companion object {
        fun of(raw: String?): CanvasSide? = entries.firstOrNull { it.raw == raw }
    }
}

/** 连线一端的样式（JSON Canvas 的 `fromEnd` / `toEnd`）：缺省起点 none、终点 arrow。 */
enum class CanvasEnd {
    NONE, ARROW;

    val raw: String get() = name.lowercase()

    companion object {
        fun of(raw: String?): CanvasEnd? = entries.firstOrNull { it.raw == raw }
    }
}

/** 箭头的三种样式：终点箭头（缺省）、无箭头、双向。 */
enum class CanvasArrow { END, NONE, BOTH }

/** 六种预设色，与 Obsidian 同号：1 红、2 橙、3 黄、4 绿、5 青、6 紫。 */
object CanvasColors {
    val presets = listOf("1", "2", "3", "4", "5", "6")
    val names = mapOf("1" to "红", "2" to "橙", "3" to "黄", "4" to "绿", "5" to "青", "6" to "紫")

    /** 新建便签的默认色：黄。 */
    const val defaultSticky = "3"

    /** 预设色的原色。分量取 AVP 的小数值，不取 hex，这样混色结果与 AVP 逐位一致。 */
    private val presetRgb = mapOf(
        "1" to CanvasRgb(0.91, 0.30, 0.29),
        "2" to CanvasRgb(0.95, 0.58, 0.24),
        "3" to CanvasRgb(0.96, 0.80, 0.27),
        "4" to CanvasRgb(0.36, 0.73, 0.42),
        "5" to CanvasRgb(0.30, 0.72, 0.80),
        "6" to CanvasRgb(0.62, 0.44, 0.86),
    )

    /** 预设色的原色 hex（`#E84D4A` 等）。 */
    val hex: Map<String, String> = presetRgb.mapValues { it.value.hex }

    fun name(value: String?): String? = names[value]

    /** 预设号取原色，`#rrggbb` 原样解析，其余（含 null）返回 null。 */
    fun rgb(value: String?): CanvasRgb? = when (value) {
        null -> null
        in presetRgb -> presetRgb.getValue(value)
        else -> parseHex(value)
    }

    /** `#rrggbb`；格式不对返回 null。 */
    fun parseHex(hex: String): CanvasRgb? {
        if (hex.length != 7 || hex[0] != '#') return null
        // toIntOrNull 会接受负号，所以先逐字检查
        if (!hex.substring(1).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val n = hex.substring(1).toInt(16)
        return CanvasRgb(((n shr 16) and 0xFF) / 255.0, ((n shr 8) and 0xFF) / 255.0, (n and 0xFF) / 255.0)
    }
}

// —— 节点、连线、视图、文档 ——

/**
 * 一个节点。认识的字段放进属性，节点上的 `fuan` 扩展放进 [fuan]，其余不认识的字段（`url`、`subpath`、
 * `background`……）放进 [extra]；写回时都原样带上。JSON 值用 Map / List / String / Double / Boolean / null 表示。
 */
data class CanvasNode(
    val id: String,
    /** `text` / `file` / `link` / `group`，也可能是别的应用写的未知类型。 */
    val type: String,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    /** 预设色 `"1"`–`"6"` 或 `#rrggbb`。 */
    val color: String? = null,
    val text: String? = null,
    val file: String? = null,
    val label: String? = null,
    val fuan: Map<String, Any?> = emptyMap(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    val frame: CanvasRect get() = CanvasRect(x, y, width, height)

    fun withFrame(r: CanvasRect): CanvasNode = copy(x = r.x, y = r.y, width = r.w, height = r.h)

    /** 可渲染的对象返回种类；链接、PDF、视频、未知类型返回 null，界面上不显示。 */
    val kind: CanvasItemKind?
        get() = when (type) {
            TYPE_TEXT -> when (fuan["kind"]) {
                "sticky" -> CanvasItemKind.STICKY
                "label" -> CanvasItemKind.LABEL
                // 没有 kind 或不认识（如 PICO 旧版的 shape）：带颜色的按便签，其余按文本
                else -> if (color != null) CanvasItemKind.STICKY else CanvasItemKind.LABEL
            }
            TYPE_FILE -> when {
                file?.let(FileKind::of) == FileKind.NOTE -> CanvasItemKind.NOTE
                file?.let(FileKind::of) == FileKind.IMAGE -> CanvasItemKind.IMAGE
                file?.let(::isSupportedModelFilePath) == true -> CanvasItemKind.MODEL
                else -> null
            }
            TYPE_GROUP -> CanvasItemKind.GROUP
            else -> null
        }

    /** 便签、文本的字号档位；缺省为中。 */
    val fontSize: CanvasFontSize get() = CanvasFontSize.of(fuan["fontSize"] as? String)

    /** 手动拖过尺寸后，文字不再自动撑高。 */
    val fixedHeight: Boolean get() = fuan["fixedHeight"] == true

    fun withFontSize(size: CanvasFontSize): CanvasNode =
        copy(fuan = if (size == CanvasFontSize.MEDIUM) fuan - "fontSize" else fuan + ("fontSize" to size.raw))

    fun withFixedHeight(fixed: Boolean): CanvasNode =
        copy(fuan = if (fixed) fuan + ("fixedHeight" to true) else fuan - "fixedHeight")

    companion object {
        const val TYPE_TEXT = "text"
        const val TYPE_FILE = "file"
        const val TYPE_GROUP = "group"
        const val TYPE_LINK = "link"
    }
}

data class CanvasEdge(
    val id: String,
    val fromNode: String,
    val toNode: String,
    val fromSide: CanvasSide? = null,
    val toSide: CanvasSide? = null,
    val fromEnd: CanvasEnd? = null,
    val toEnd: CanvasEnd? = null,
    val color: String? = null,
    val label: String? = null,
    val extra: Map<String, Any?> = emptyMap(),
) {
    /** 起点、终点实际的样式（套上 JSON Canvas 的缺省值）。 */
    val startsWithArrow: Boolean get() = (fromEnd ?: CanvasEnd.NONE) == CanvasEnd.ARROW
    val endsWithArrow: Boolean get() = (toEnd ?: CanvasEnd.ARROW) == CanvasEnd.ARROW

    /** 箭头样式。只有起点带箭头（别的应用写的）不属于三种之一，返回 null。 */
    val arrow: CanvasArrow?
        get() = when {
            startsWithArrow && endsWithArrow -> CanvasArrow.BOTH
            endsWithArrow -> CanvasArrow.END
            !startsWithArrow -> CanvasArrow.NONE
            else -> null
        }
}

/** 画布视图：中心点与缩放，存在文件顶层的 `fuan.view`。 */
data class CanvasView(val cx: Double, val cy: Double, val zoom: Double) {
    val center: CanvasPoint get() = CanvasPoint(cx, cy)

    companion object {
        val DEFAULT = CanvasView(0.0, 0.0, 1.0)
    }
}

/**
 * 一张画布的不可变快照。节点顺序就是平面上的重叠次序：越靠后越在上。
 * [fuan] 是顶层的 `fuan` 扩展（`view`，以及 PICO 旧版写的 `background`、`immersion` 等），[extra] 是顶层其余字段。
 */
data class CanvasDoc(
    val nodes: List<CanvasNode> = emptyList(),
    val edges: List<CanvasEdge> = emptyList(),
    val fuan: Map<String, Any?> = emptyMap(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    fun node(id: String): CanvasNode? = nodes.firstOrNull { it.id == id }
    fun edge(id: String): CanvasEdge? = edges.firstOrNull { it.id == id }
    fun indexOf(id: String): Int = nodes.indexOfFirst { it.id == id }

    /** 文件里存的视图；没有或不合法时为 null（第一次打开按「适应全部」）。 */
    val view: CanvasView?
        get() {
            val v = fuan["view"] as? Map<*, *> ?: return null
            val cx = v["cx"] as? Double ?: return null
            val cy = v["cy"] as? Double ?: return null
            val zoom = v["zoom"] as? Double ?: return null
            return if (zoom > 0 && cx.isFinite() && cy.isFinite()) CanvasView(cx, cy, zoom) else null
        }

    /** 换上新视图，保留 PICO 等在 view 里写的其他子字段。中心取整、缩放保留三位小数。 */
    fun withView(view: CanvasView?): CanvasDoc {
        if (view == null) return copy(fuan = fuan - "view")
        val v = LinkedHashMap<String, Any?>()
        (fuan["view"] as? Map<*, *>)?.forEach { (k, value) -> if (k is String) v[k] = value }
        v["cx"] = roundHalfAway(view.cx)
        v["cy"] = roundHalfAway(view.cy)
        v["zoom"] = roundHalfAway(view.zoom * 1000) / 1000
        return copy(fuan = fuan + ("view" to v))
    }

    /** 显示出来的节点（按文件顺序）。界面每帧都会读，所以缓存。 */
    val visibleNodes: List<CanvasNode> by lazy { nodes.filter { it.kind != null } }

    /** 两端都显示得出来的连线。端点是不支持的节点时不显示。 */
    val visibleEdges: List<CanvasEdge> by lazy {
        val shown = visibleNodes.mapTo(HashSet()) { it.id }
        edges.filter { it.fromNode in shown && it.toNode in shown }
    }

    private val membershipMap: Map<String, String> by lazy {
        val groups = visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        if (groups.isEmpty()) return@lazy emptyMap()
        val out = LinkedHashMap<String, String>()
        for (n in visibleNodes) {
            if (n.kind?.isContent != true) continue
            val f = n.frame
            groups.filter { it.frame.contains(f) }.minByOrNull { it.width * it.height }?.let { out[n.id] = it.id }
        }
        out
    }

    /**
     * 「框住即属于」：内容对象 id → 所属分组 id。完全落在框里才算；落在两个框里属于面积小的那个；
     * 分组框不当成员。每次现算，不读文件里的 `fuan.members`。
     */
    fun membership(): Map<String, String> = membershipMap

    fun members(groupId: String): List<String> {
        val map = membershipMap
        return visibleNodes.filter { map[it.id] == groupId }.map { it.id }
    }

    /** 显示出来的对象的外接矩形（分组框按自己的外框算）；「适应全部」与落点只看这些。 */
    fun contentBounds(): CanvasRect? = visibleNodes.map { it.frame }.reduceOrNull(CanvasRect::union)

    /** 引用了这个仓库文件的卡片数量（笔记面板的 ✓）。 */
    fun references(path: String): Int = nodes.count { it.type == CanvasNode.TYPE_FILE && it.file == path }

    companion object {
        val EMPTY = CanvasDoc()
    }
}

/** 2D 画布与桌面沙盘共同识别的自包含三维模型后缀（`.glb` / `.usdz`）。 */
fun isSupportedModelFilePath(path: String): Boolean {
    val name = VaultPaths.fileName(path)
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot >= name.lastIndex) return false
    val ext = name.substring(dot + 1).lowercase()
    return ext == "glb" || ext == "usdz"
}

/** 文件不是合法的 JSON Canvas。界面显示 [message]，不覆盖文件。 */
class CanvasFormatException(cause: Throwable? = null) : Exception("画布文件格式有误，无法打开", cause)
