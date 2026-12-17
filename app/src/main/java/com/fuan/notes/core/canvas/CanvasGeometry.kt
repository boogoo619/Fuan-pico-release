package com.fuan.notes.core.canvas

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

/** 连线的三次贝塞尔曲线（画布坐标）。 */
data class CanvasCurve(val p0: CanvasPoint, val c0: CanvasPoint, val c1: CanvasPoint, val p1: CanvasPoint) {
    fun point(t: Double): CanvasPoint {
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        val d = t * t * t
        return CanvasPoint(a * p0.x + b * c0.x + c * c1.x + d * p1.x, a * p0.y + b * c0.y + c * c1.y + d * p1.y)
    }

    val midpoint: CanvasPoint get() = point(0.5)

    fun sampled(n: Int = 24): List<CanvasPoint> = (0..n).map { point(it.toDouble() / n) }
}

/**
 * 画布的几何：相机换算、落点、适应全部、连线的取边与曲线、命中。
 * 视图坐标以视图左上角为原点；size 是视图的尺寸（与画布单位同一量纲，1 = 1 dp）。
 */
object CanvasGeometry {
    const val MIN_ZOOM = 0.1
    const val MAX_ZOOM = 4.0

    fun clampZoom(z: Double): Double = z.coerceIn(MIN_ZOOM, MAX_ZOOM)

    // —— 相机 ——

    fun toScreen(p: CanvasPoint, view: CanvasView, size: CanvasSize): CanvasPoint =
        CanvasPoint((p.x - view.cx) * view.zoom + size.w / 2, (p.y - view.cy) * view.zoom + size.h / 2)

    fun toCanvas(p: CanvasPoint, view: CanvasView, size: CanvasSize): CanvasPoint =
        CanvasPoint((p.x - size.w / 2) / view.zoom + view.cx, (p.y - size.h / 2) / view.zoom + view.cy)

    /** 视图里可见的画布区域。 */
    fun visibleRect(view: CanvasView, size: CanvasSize): CanvasRect =
        CanvasRect(view.cx - size.w / 2 / view.zoom, view.cy - size.h / 2 / view.zoom, size.w / view.zoom, size.h / view.zoom)

    /** 以视图里的某一点为中心缩放：那一点下面的画布位置保持不动。 */
    fun zoom(view: CanvasView, newZoom: Double, anchor: CanvasPoint, size: CanvasSize): CanvasView {
        val z = clampZoom(newZoom)
        val fixed = toCanvas(anchor, view, size)
        return CanvasView(fixed.x - (anchor.x - size.w / 2) / z, fixed.y - (anchor.y - size.h / 2) / z, z)
    }

    /** 平移：视图里拖动的距离换成画布上的位移。 */
    fun pan(view: CanvasView, dxScreen: Double, dyScreen: Double): CanvasView =
        view.copy(cx = view.cx - dxScreen / view.zoom, cy = view.cy - dyScreen / view.zoom)

    /**
     * 「适应全部」：内容（分组框按外框）放进视图并留边，不放大到 [maxZoom]（默认 100%）以上；空画布回到原点 100%。
     * [bottomInset] 是视图底部被面板挡住的高度，内容排在它上面。
     */
    fun fit(
        bounds: CanvasRect?,
        size: CanvasSize,
        margin: Double = 60.0,
        bottomInset: Double = 0.0,
        maxZoom: Double = 1.0,
    ): CanvasView {
        val b = bounds
        if (b == null || b.w <= 0 || b.h <= 0 || size.w <= 0 || size.h <= 0) return CanvasView.DEFAULT
        val usableWidth = max(1.0, size.w - margin * 2)
        val usableHeight = max(1.0, size.h - margin * 2 - bottomInset)
        val zx = usableWidth / b.w
        val zy = usableHeight / b.h
        val zoom = clampZoom(minOf(maxZoom, zx, zy))
        // 内容中心对准可用区域的中心：可用区域比整个视图高出 bottomInset 的一半
        return CanvasView(b.centerX, b.centerY + bottomInset / 2 / zoom, zoom)
    }

    /**
     * 视图相机动画插值：对数插值缩放 + `1 / zoom` 加权插值中心点，
     * 让目标区域在屏幕上严格沿直线平滑收敛，避免大幅缩移时出现弧线漂移。
     */
    fun interpolateView(from: CanvasView, target: CanvasView, t: Double): CanvasView {
        val clamped = t.coerceIn(0.0, 1.0)
        if (clamped <= 0.0) return from
        if (clamped >= 1.0) return target
        if (from.zoom <= 0.0 || target.zoom <= 0.0) {
            return CanvasView(
                from.cx + (target.cx - from.cx) * clamped,
                from.cy + (target.cy - from.cy) * clamped,
                from.zoom + (target.zoom - from.zoom) * clamped,
            )
        }
        val zoom = if (abs(target.zoom - from.zoom) < 1e-6) {
            from.zoom
        } else {
            from.zoom * (target.zoom / from.zoom).pow(clamped)
        }
        val invFrom = 1.0 / from.zoom
        val invTarget = 1.0 / target.zoom
        val invCur = 1.0 / zoom
        val u = if (abs(invTarget - invFrom) > 1e-6) (invCur - invFrom) / (invTarget - invFrom) else clamped
        return CanvasView(
            from.cx + (target.cx - from.cx) * u,
            from.cy + (target.cy - from.cy) * u,
            zoom,
        )
    }

    // —— 落点 ——

    /**
     * 新对象的落点：视图中心的空位。中心被占就向右下错开一档（[step]），
     * 跑出可见区域时回到可见区域左上起点、下移一行继续找；实在没有空位就放在中心。
     */
    fun freeSpot(
        size: CanvasSize,
        around: CanvasPoint,
        occupied: List<CanvasRect>,
        visible: CanvasRect?,
        step: Double = 40.0,
        maxTries: Int = 60,
    ): CanvasRect {
        val start = CanvasRect(around.x - size.w / 2, around.y - size.h / 2, size.w, size.h)
        var candidate = start
        repeat(maxTries) {
            if (occupied.none { it.intersects(candidate) }) return candidate.integralOrigin()
            candidate = candidate.offset(step, step)
            if (visible != null && !visible.contains(candidate.center)) {
                // 往回收：从可见区域左上开始，下移一行再找
                val row = ((candidate.y - start.y) / step).toInt() % 5 + 1
                candidate = CanvasRect(visible.x + step, visible.y + step * row, size.w, size.h)
            }
        }
        return start.integralOrigin()
    }

    private fun CanvasRect.integralOrigin() = copy(x = roundHalfAway(x), y = roundHalfAway(y))

    // —— 连线 ——

    /**
     * 连线两端的取边：水平方向空得多就左右相连，竖直方向空得多就上下相连；
     * 两者有重叠（空隙都是 0）时按中心的相对方向。
     */
    fun sides(a: CanvasRect, b: CanvasRect): Pair<CanvasSide, CanvasSide> {
        val dx = b.centerX - a.centerX
        val dy = b.centerY - a.centerY
        val gapX = maxOf(0.0, b.x - a.right, a.x - b.right)
        val gapY = maxOf(0.0, b.y - a.bottom, a.y - b.bottom)
        val horizontal = if (gapX > 0 || gapY > 0) gapX >= gapY else abs(dx) >= abs(dy)
        return if (horizontal) {
            if (dx >= 0) CanvasSide.RIGHT to CanvasSide.LEFT else CanvasSide.LEFT to CanvasSide.RIGHT
        } else {
            if (dy >= 0) CanvasSide.BOTTOM to CanvasSide.TOP else CanvasSide.TOP to CanvasSide.BOTTOM
        }
    }

    /** 边的中点（连接点）。 */
    fun anchor(rect: CanvasRect, side: CanvasSide): CanvasPoint = when (side) {
        CanvasSide.TOP -> CanvasPoint(rect.centerX, rect.y)
        CanvasSide.BOTTOM -> CanvasPoint(rect.centerX, rect.bottom)
        CanvasSide.LEFT -> CanvasPoint(rect.x, rect.centerY)
        CanvasSide.RIGHT -> CanvasPoint(rect.right, rect.centerY)
    }

    /** 边的外法线方向。 */
    fun normal(side: CanvasSide): CanvasPoint = when (side) {
        CanvasSide.TOP -> CanvasPoint(0.0, -1.0)
        CanvasSide.BOTTOM -> CanvasPoint(0.0, 1.0)
        CanvasSide.LEFT -> CanvasPoint(-1.0, 0.0)
        CanvasSide.RIGHT -> CanvasPoint(1.0, 0.0)
    }

    /** 两端沿各自边的法线方向伸出控制点，样子和 Obsidian 接近。 */
    fun curve(a: CanvasRect, sideA: CanvasSide, b: CanvasRect, sideB: CanvasSide): CanvasCurve {
        val p0 = anchor(a, sideA)
        val p1 = anchor(b, sideB)
        val reach = (hypot(p1.x - p0.x, p1.y - p0.y) * 0.4).coerceIn(40.0, 240.0)
        val n0 = normal(sideA)
        val n1 = normal(sideB)
        return CanvasCurve(
            p0, CanvasPoint(p0.x + n0.x * reach, p0.y + n0.y * reach),
            CanvasPoint(p1.x + n1.x * reach, p1.y + n1.y * reach), p1,
        )
    }

    /** 连线实际用的曲线：文件里写了边就用写的，没写就按方向现算。端点找不到返回 null。 */
    fun curveFor(edge: CanvasEdge, doc: CanvasDoc): CanvasCurve? {
        val a = doc.node(edge.fromNode)?.frame ?: return null
        val b = doc.node(edge.toNode)?.frame ?: return null
        val auto = sides(a, b)
        return curve(a, edge.fromSide ?: auto.first, b, edge.toSide ?: auto.second)
    }

    // —— 命中 ——

    /** 点到线段的距离。 */
    fun distance(p: CanvasPoint, a: CanvasPoint, b: CanvasPoint): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        if (len2 <= 0) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    fun distance(p: CanvasPoint, curve: CanvasCurve): Double =
        curve.sampled().zipWithNext { a, b -> distance(p, a, b) }.minOrNull() ?: Double.POSITIVE_INFINITY

    /**
     * 命中的连线：离点最近、且在 [tolerance]（画布单位）以内的那条。
     * canvas.md 定的是视图里 30 dp，调用方传 `30 / zoom`。
     */
    fun hitEdge(p: CanvasPoint, doc: CanvasDoc, tolerance: Double): String? {
        var best: String? = null
        var bestD = Double.POSITIVE_INFINITY
        for (e in doc.visibleEdges) {
            val c = curveFor(e, doc) ?: continue
            val d = distance(p, c)
            if (d <= tolerance && d < bestD) {
                best = e.id
                bestD = d
            }
        }
        return best
    }

    /** 命中的对象：最上层的内容对象优先；其次是分组框（嵌在大框里的小框优先）。 */
    fun hitNode(p: CanvasPoint, doc: CanvasDoc): String? {
        val visible = doc.visibleNodes
        visible.lastOrNull { it.kind?.isContent == true && it.frame.contains(p) }?.let { return it.id }
        return visible.filter { it.kind == CanvasItemKind.GROUP && it.frame.contains(p) }
            .minByOrNull { it.width * it.height }?.id
    }
}
