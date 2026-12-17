package com.fuan.notes.core.canvas

import kotlin.math.max

/** 左侧大纲展示的画布群组条目。 */
data class CanvasGroupOutlineItem(
    val id: String,
    val label: String,
    val isUntitled: Boolean,
    val color: String?,
    val memberCount: Int,
    val frame: CanvasRect,
)

/**
 * 画布左侧大纲（群组列表与当前视野所在群组计算）。
 * 纯函数实现，不依赖 Compose 或 Android，供 UI 与 JVM 单测共用。
 */
object CanvasOutline {

    private const val ROW_BAND_MIN_TOLERANCE = 120.0

    /**
     * 提取画布中可见的群组列表：
     * 1. 单次遍历 `doc.membership()` 统计每个群组的可见成员数；
     * 2. 按「从上到下、从左到右」的两步贪心行带阅读顺序排列，避免比较器非传递异常。
     */
    fun groups(doc: CanvasDoc): List<CanvasGroupOutlineItem> {
        val rawGroups = doc.visibleNodes.filter { it.kind == CanvasItemKind.GROUP }
        if (rawGroups.isEmpty()) return emptyList()

        val counts = doc.membership().values.groupingBy { it }.eachCount()
        val ordered = orderReadingOrder(rawGroups)
        return ordered.map { node ->
            val trimmed = node.label?.trim().orEmpty()
            CanvasGroupOutlineItem(
                id = node.id,
                label = trimmed.ifEmpty { "分组" },
                isUntitled = trimmed.isEmpty(),
                color = node.color,
                memberCount = counts[node.id] ?: 0,
                frame = node.frame,
            )
        }
    }

    /**
     * 计算当前有效视口中心落入的群组（重叠时取面积较小者，与「框住即属于」规则一致）。
     * [bottomInset] 为底部被底栏/面板占据的视图高度（dp）。
     */
    fun activeGroupId(doc: CanvasDoc, view: CanvasView, bottomInset: Double = 0.0): String? {
        if (!view.zoom.isFinite() || view.zoom <= 0.0) return null
        val focusPoint = CanvasPoint(view.cx, view.cy - bottomInset / 2.0 / view.zoom)
        return doc.visibleNodes
            .filter { it.kind == CanvasItemKind.GROUP && it.frame.contains(focusPoint) }
            .minWithOrNull(compareBy<CanvasNode>({ it.width * it.height }, { it.id }))
            ?.id
    }

    private class RowBand(first: CanvasNode) {
        val anchorTop: Double = first.y
        val anchorHeight: Double = first.height
        var maxBottom: Double = first.frame.bottom
        val items = ArrayList<CanvasNode>().apply { add(first) }
    }

    private fun orderReadingOrder(groups: List<CanvasNode>): List<CanvasNode> {
        val byTop = groups.sortedWith(compareBy<CanvasNode>({ it.y }, { it.x }, { it.id }))
        val bands = ArrayList<RowBand>()
        for (node in byTop) {
            val current = bands.lastOrNull()
            val canJoin = current != null &&
                node.y < current.maxBottom &&
                node.y < current.anchorTop + max(ROW_BAND_MIN_TOLERANCE, current.anchorHeight * 0.5)
            if (canJoin) {
                current!!.items += node
                current.maxBottom = max(current.maxBottom, node.frame.bottom)
            } else {
                bands += RowBand(node)
            }
        }
        val rowComparator = compareBy<CanvasNode>({ it.x }, { it.y }, { it.id })
        val out = ArrayList<CanvasNode>(groups.size)
        for (band in bands) {
            band.items.sortWith(rowComparator)
            out += band.items
        }
        return out
    }
}
