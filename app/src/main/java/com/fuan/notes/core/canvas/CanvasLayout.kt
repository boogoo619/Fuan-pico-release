package com.fuan.notes.core.canvas

/**
 * 画布 AI 的排布引擎（canvas-ai.md 第 1 节）：把「分组结构」换算成画布坐标。纯计算，不碰文档。
 *
 * 两端各实现一份（visionOS：FuanCore `Canvas/CanvasLayout.swift`），用
 * `fixtures/golden/canvas-layout/cases.json` 锁住结果，必须逐值一致。所以所有中间值都是整数
 * （输入尺寸取整、投影后立即取整），取整一律 [roundHalfAway]，表达式的运算顺序与 Swift 版一一对应，
 * 改一边要同时改另一边。规则细节见 canvas-ai.md 第 1 节「实现补充」。
 */
object CanvasLayout {

    /** 排布用到的数值，缺省是规格初值。 */
    data class Config(
        /** 组内对象之间、未归类一列里对象之间的间距。 */
        val itemGap: Double = 40.0,
        /** 组与组之间（左右、上下）的间距。 */
        val groupGap: Double = 120.0,
        /** 一行最多几组，再多就换行。 */
        val groupsPerRow: Int = 4,
        /** 分组框框头（组名）的高度。 */
        val frameHeader: Double = 44.0,
        /** 分组框四周的留白；上边在框头下方再留这么多。 */
        val framePadding: Double = 40.0,
        /** 未归类那一列离分组的距离。 */
        val ungroupedGap: Double = 120.0,
        /** 新布局与范围外对象之间至少空出的距离。 */
        val clearance: Double = 40.0,
        /** 平移避让的方向权重：位移 × 权重最小者胜。 */
        val shiftWeightRight: Double = 1.0,
        val shiftWeightDown: Double = 1.5,
        val shiftWeightLeft: Double = 2.0,
        val shiftWeightUp: Double = 2.0,
        /** 保留空间位置：水平角每度、高度每米换成多少画布单位。 */
        val unitsPerDegree: Double = 25.0,
        val unitsPerMeter: Double = 900.0,
        /** 保留空间位置：投影后对象之间的最小间距。 */
        val spatialGap: Double = 40.0,
        /** 一次加入多个不进组的对象时横排，一行最多几个（canvas_add）。 */
        val rowItems: Int = 5,
    ) {
        /** 分组框上边的总留白：框头 + 留白。 */
        val frameTop: Double get() = frameHeader + framePadding
    }

    data class Item(val id: String, val size: CanvasSize)

    /** [color] 为 "1"–"6"；没给就不设颜色。 */
    data class Group(val label: String, val color: String? = null, val items: List<Item>)

    /** 保留空间位置的输入：[azimuth] 水平角（度，向右为正），[height] 相对眼睛的高度（米，向上为正）。 */
    data class SpatialItem(val id: String, val size: CanvasSize, val azimuth: Double, val height: Double)

    /** 新分组框；[items] 是框里的对象，按排布顺序。 */
    data class Frame(val label: String, val color: String?, val frame: CanvasRect, val items: List<String>)

    /** 对象的新位置（左上角）。 */
    data class Placement(val id: String, val origin: CanvasPoint)

    /**
     * [items]：先按组、组内按顺序，最后是未归类；[groups]：按组的顺序（空组不出框）；
     * [offset]：为避开范围外对象而做的整体平移。
     */
    data class Result(val items: List<Placement>, val groups: List<Frame>, val offset: CanvasPoint) {
        fun origin(id: String): CanvasPoint? = items.firstOrNull { it.id == id }?.origin
    }

    // —— 分组排布 ——

    /**
     * 按分组结构排：组内网格、组间成行（超过 groupsPerRow 换行）、分组框、未归类一列放右侧，
     * 从 [origin]（原范围的左上角）开始；和 [obstacles]（范围外的对象，含分组框）重叠时整体平移。
     */
    fun arrange(
        groups: List<Group>,
        ungrouped: List<Item> = emptyList(),
        origin: CanvasPoint = CanvasPoint(0.0, 0.0),
        obstacles: List<CanvasRect> = emptyList(),
        config: Config = Config(),
    ): Result {
        val c = config
        val seen = HashSet<String>()
        fun unique(items: List<Item>) = items.filter { seen.add(it.id) }
            .map { Item(it.id, CanvasSize(r(it.size.w), r(it.size.h))) }
        val cleaned = groups.map { Group(it.label, it.color, unique(it.items)) }.filter { it.items.isNotEmpty() }
        val loose = unique(ungrouped)
        val ox = r(origin.x)
        val oy = r(origin.y)

        val placements = ArrayList<Placement>()
        val frames = ArrayList<Frame>()
        var rowX = ox
        var rowY = oy
        var rowHeight = 0.0
        var inRow = 0
        for (g in cleaned) {
            if (inRow == c.groupsPerRow) {
                rowY = rowY + rowHeight + c.groupGap
                rowX = ox
                rowHeight = 0.0
                inRow = 0
            }
            val grid = gridOffsets(g.items.map { it.size }, c.itemGap)
            val w = grid.width + c.framePadding + c.framePadding
            val h = grid.height + c.frameTop + c.framePadding
            g.items.forEachIndexed { i, item ->
                val p = grid.offsets[i]
                placements += Placement(item.id, CanvasPoint(rowX + c.framePadding + p.x, rowY + c.frameTop + p.y))
            }
            frames += Frame(g.label, g.color, CanvasRect(rowX, rowY, w, h), g.items.map { it.id })
            rowX = rowX + w + c.groupGap
            rowHeight = maxOf(rowHeight, h)
            inRow += 1
        }

        if (loose.isNotEmpty()) {
            val columnX = if (frames.isEmpty()) ox else frames.maxOf { it.frame.right } + c.ungroupedGap
            var y = oy
            for (item in loose) {
                placements += Placement(item.id, CanvasPoint(columnX, y))
                y = y + item.size.h + c.itemGap
            }
        }

        // 占位：分组框代表框里的对象，未归类的对象各自占位
        val looseSizes = loose.associate { it.id to it.size }
        val occupied = frames.map { it.frame } + placements.mapNotNull { p ->
            looseSizes[p.id]?.let { CanvasRect(p.origin.x, p.origin.y, it.w, it.h) }
        }
        val shift = avoid(occupied, obstacles.map(::rounded), c)
        return Result(
            placements.map { Placement(it.id, CanvasPoint(it.origin.x + shift.x, it.origin.y + shift.y)) },
            frames.map { it.copy(frame = it.frame.offset(shift.x, shift.y)) },
            shift,
        )
    }

    internal class Grid(val offsets: List<CanvasPoint>, val width: Double, val height: Double)

    /**
     * 组内网格：列数取 ⌈√n⌉（接近正方形），按顺序从左到右、从上到下；每列宽取该列最宽的对象，
     * 每行高取该行最高的对象，对象贴在格子左上角。
     */
    internal fun gridOffsets(sizes: List<CanvasSize>, gap: Double): Grid {
        val n = sizes.size
        if (n == 0) return Grid(emptyList(), 0.0, 0.0)
        var cols = 1
        while (cols * cols < n) cols += 1
        val rows = (n + cols - 1) / cols
        val colWidth = DoubleArray(cols)
        val rowHeight = DoubleArray(rows)
        sizes.forEachIndexed { i, s ->
            colWidth[i % cols] = maxOf(colWidth[i % cols], s.w)
            rowHeight[i / cols] = maxOf(rowHeight[i / cols], s.h)
        }
        val colX = DoubleArray(cols)
        for (j in 1 until cols) colX[j] = colX[j - 1] + colWidth[j - 1] + gap
        val rowY = DoubleArray(rows)
        for (i in 1 until rows) rowY[i] = rowY[i - 1] + rowHeight[i - 1] + gap
        val offsets = (0 until n).map { CanvasPoint(colX[it % cols], rowY[it / cols]) }
        val usedCols = minOf(cols, n)
        return Grid(offsets, colX[usedCols - 1] + colWidth[usedCols - 1], rowY[rows - 1] + rowHeight[rows - 1])
    }

    // —— 加进已有分组 ——

    /**
     * 往已有分组里加对象，框跟着撑大（canvas_add，C3 ③ / C2 ⑤）。已有成员与框外的对象都不动。
     *
     * 新对象自己排成组内网格（同 [arrange]），整块放在已有成员的外接框旁边，依次试：下方、右侧、左侧
     * （与成员相距 itemGap，下方与右侧左 / 上对齐成员）；组里没有成员时放在框内左上角（留白 framePadding，上边 frameTop）。
     * 框撑到能装下新对象，新对象的右、下（往左放时还有左）留 framePadding；只往外撑，不缩，上边不动，往下、往右放时左边也不动。
     * 新对象或框新撑出去的部分（下、右、左三条）与 [obstacles]（框外的对象与别的分组框）靠得比 clearance 近时，这个位置不行，换下一个；
     * 都不行返回 null（调用方改放到组外的空位）。这样撑大的框不会把别的对象框进来（「框住即属于」）。
     *
     * 返回：items 是新对象的位置，groups 只有一项：撑大后的框，items 列新对象；offset 为零。
     */
    fun addToGroup(
        label: String,
        color: String? = null,
        frame: CanvasRect,
        members: List<CanvasRect>,
        items: List<Item>,
        obstacles: List<CanvasRect> = emptyList(),
        config: Config = Config(),
    ): Result? {
        val c = config
        val seen = HashSet<String>()
        val list = items.filter { seen.add(it.id) }.map { Item(it.id, CanvasSize(r(it.size.w), r(it.size.h))) }
        val f = rounded(frame)
        val zero = CanvasPoint(0.0, 0.0)
        if (list.isEmpty()) return Result(emptyList(), listOf(Frame(label, color, f, emptyList())), zero)
        val grid = gridOffsets(list.map { it.size }, c.itemGap)
        val ms = members.map(::rounded)
        val anchors = ArrayList<CanvasPoint>()
        // 成员外接框的左边：只有放到它左侧时，框的左边才往外撑（手动成组的框留白是 20，往下、往右加时不改左边）
        var left = f.x + c.framePadding
        if (ms.isNotEmpty()) {
            val bx = ms.minOf { it.x }
            val by = ms.minOf { it.y }
            val br = ms.maxOf { it.right }
            val bb = ms.maxOf { it.bottom }
            left = bx
            anchors += CanvasPoint(bx, bb + c.itemGap)
            anchors += CanvasPoint(br + c.itemGap, by)
            anchors += CanvasPoint(bx - c.itemGap - grid.width, by)
        } else {
            anchors += CanvasPoint(f.x + c.framePadding, f.y + c.frameTop)
        }
        val obs = obstacles.map(::rounded)
        for (a in anchors) {
            val minX = if (a.x < left) minOf(f.x, a.x - c.framePadding) else f.x
            val maxX = maxOf(f.right, a.x + grid.width + c.framePadding)
            val maxY = maxOf(f.bottom, a.y + grid.height + c.framePadding)
            val grown = CanvasRect(minX, f.y, maxX - minX, maxY - f.y)
            // 只查新占的地方：新对象本身，和框撑出去的三条（下、右、左；没撑的那边不算）
            val fresh = ArrayList<CanvasRect>()
            list.indices.forEach { fresh += CanvasRect(a.x + grid.offsets[it].x, a.y + grid.offsets[it].y, list[it].size.w, list[it].size.h) }
            if (grown.bottom > f.bottom) fresh += CanvasRect(grown.x, f.bottom, grown.w, grown.bottom - f.bottom)
            if (grown.right > f.right) fresh += CanvasRect(f.right, f.y, grown.right - f.right, f.h)
            if (grown.x < f.x) fresh += CanvasRect(grown.x, f.y, f.x - grown.x, f.h)
            val blocked = fresh.any { r -> obs.any { overlaps(r, it, c.clearance) } }
            if (blocked) continue
            val placements = list.indices.map { Placement(list[it].id, CanvasPoint(a.x + grid.offsets[it].x, a.y + grid.offsets[it].y)) }
            return Result(placements, listOf(Frame(label, color, grown, list.map { it.id })), zero)
        }
        return null
    }

    // —— 横排（canvas_add 多个不进组的对象） ——

    /**
     * 一次加入多个不进组的对象（canvas-ai.md 第 5 节 canvas_add）：从 [start]（第一个对象的落点，左上角）起横排，
     * 间距 itemGap，一行最多 rowItems 个，满了换行（下一行的顶 = 上一行最高的对象底 + itemGap，左对齐 start）。
     * 任何一个对象和 [obstacles]（已有对象，含分组框）靠得比 clearance 近时，整排一起平移避开（同 [arrange] 的避让）。
     */
    fun row(
        items: List<Item>,
        start: CanvasPoint,
        obstacles: List<CanvasRect> = emptyList(),
        config: Config = Config(),
    ): Result {
        val c = config
        val seen = HashSet<String>()
        val list = items.filter { seen.add(it.id) }.map { Item(it.id, CanvasSize(r(it.size.w), r(it.size.h))) }
        val sx = r(start.x)
        val sy = r(start.y)
        val rects = ArrayList<CanvasRect>()
        var x = sx
        var y = sy
        var rowHeight = 0.0
        var inRow = 0
        for (item in list) {
            if (inRow == c.rowItems) {
                y = y + rowHeight + c.itemGap
                x = sx
                rowHeight = 0.0
                inRow = 0
            }
            rects += CanvasRect(x, y, item.size.w, item.size.h)
            x = x + item.size.w + c.itemGap
            rowHeight = maxOf(rowHeight, item.size.h)
            inRow += 1
        }
        val shift = avoid(rects, obstacles.map(::rounded), c)
        return Result(
            list.indices.map { Placement(list[it].id, CanvasPoint(rects[it].x + shift.x, rects[it].y + shift.y)) },
            emptyList(),
            shift,
        )
    }

    // —— 保留空间位置 ——

    /**
     * 保留空间位置（只用于 C3）：水平角决定左右、高度决定上下，投到平面后按 spatialGap 推开重叠，
     * 推开的方向与两者中心的相对方位一致（右边的往右推、下面的往下推），所以左右上下关系不变。
     * 整体左上角落在 [origin]，再按范围外对象避让。没有分组框。
     */
    fun spatial(
        items: List<SpatialItem>,
        origin: CanvasPoint = CanvasPoint(0.0, 0.0),
        obstacles: List<CanvasRect> = emptyList(),
        config: Config = Config(),
    ): Result {
        val c = config
        val seen = HashSet<String>()
        val list = items.filter { seen.add(it.id) }
        if (list.isEmpty()) return Result(emptyList(), emptyList(), CanvasPoint(0.0, 0.0))
        // 投影：中心 = (水平角 × 每度单位, −高度 × 每米单位)，左上角立即取整
        val rects = list.map { it ->
            val w = r(it.size.w)
            val h = r(it.size.h)
            val cx = it.azimuth * c.unitsPerDegree
            val cy = -it.height * c.unitsPerMeter
            CanvasRect(r(cx - w / 2), r(cy - h / 2), w, h)
        }.toMutableList()
        // 从上到下、从左到右逐个放；后放的与已放的重叠就推开
        val order = rects.indices.sortedWith(compareBy<Int>({ rects[it].y }, { rects[it].x }, { it }))
        val placed = ArrayList<Int>()
        for (i in order) {
            var dir: Direction? = null
            while (true) {
                val j = placed.firstOrNull { overlaps(rects[i], rects[it], c.spatialGap) } ?: break
                val d = dir ?: pushDirection(rects[i], rects[j], c.spatialGap)
                dir = d
                val v = escape(rects[i], rects[j], d, c.spatialGap)
                rects[i] = rects[i].offset(d.dx * v, d.dy * v)
            }
            placed += i
        }
        // 整体左上角对齐 origin
        val dx = r(origin.x) - rects.minOf { it.x }
        val dy = r(origin.y) - rects.minOf { it.y }
        val moved = rects.map { it.offset(dx, dy) }
        val shift = avoid(moved, obstacles.map(::rounded), c)
        return Result(
            list.indices.map { Placement(list[it].id, CanvasPoint(moved[it].x + shift.x, moved[it].y + shift.y)) },
            emptyList(),
            shift,
        )
    }

    internal enum class Direction(val dx: Double, val dy: Double) {
        RIGHT(1.0, 0.0), DOWN(0.0, 1.0), LEFT(-1.0, 0.0), UP(0.0, -1.0)
    }

    /**
     * 与已放的 [b] 重叠时，[a] 往哪边推：只考虑与两者中心相对方位一致的方向，取推开距离最短的；
     * 平局按右、下、左、上。中心完全重合时往右。中心用两倍坐标比较，免得出现半数。
     */
    internal fun pushDirection(a: CanvasRect, b: CanvasRect, gap: Double): Direction {
        val acx = a.x + a.x + a.w
        val bcx = b.x + b.x + b.w
        val acy = a.y + a.y + a.h
        val bcy = b.y + b.y + b.h
        val allowed = ArrayList<Direction>()
        if (acx > bcx) allowed += Direction.RIGHT
        if (acy > bcy) allowed += Direction.DOWN
        if (acx < bcx) allowed += Direction.LEFT
        if (acy < bcy) allowed += Direction.UP
        var best = allowed.firstOrNull() ?: return Direction.RIGHT
        for (d in allowed.drop(1)) if (escape(a, b, d, gap) < escape(a, b, best, gap)) best = d
        return best
    }

    /** 把 [a] 沿 [d] 推到与 [b] 相距 [gap] 所需的距离。 */
    internal fun escape(a: CanvasRect, b: CanvasRect, d: Direction, gap: Double): Double = when (d) {
        Direction.RIGHT -> b.right + gap - a.x
        Direction.LEFT -> a.right + gap - b.x
        Direction.DOWN -> b.bottom + gap - a.y
        Direction.UP -> a.bottom + gap - b.y
    }

    /** 两个矩形是否比 [gap] 靠得更近（正好相距 gap 不算）。 */
    internal fun overlaps(a: CanvasRect, b: CanvasRect, gap: Double): Boolean =
        a.x < b.right + gap && b.x < a.right + gap && a.y < b.bottom + gap && b.y < a.bottom + gap

    // —— 避让范围外的对象 ——

    /**
     * 新布局里任何一块（分组框、未归类对象）与范围外对象靠得比 clearance 近时，整个布局沿一个方向平移到
     * 最近的空位；四个方向各取最短的可行位移，乘方向权重后最小者胜（平局按右、下、左、上）。不推开别人。
     */
    internal fun avoid(rects: List<CanvasRect>, obstacles: List<CanvasRect>, c: Config): CanvasPoint {
        fun free(dx: Double, dy: Double): Boolean = rects.none { r ->
            val m = r.offset(dx, dy)
            obstacles.any { overlaps(m, it, c.clearance) }
        }
        if (rects.isEmpty() || obstacles.isEmpty() || free(0.0, 0.0)) return CanvasPoint(0.0, 0.0)
        var bestCost = Double.POSITIVE_INFINITY
        var best = CanvasPoint(0.0, 0.0)
        for (d in Direction.entries) {
            // 候选位移：让某一块正好贴到某个障碍物另一侧（相距 clearance）
            val candidates = ArrayList<Double>()
            for (r in rects) for (o in obstacles) {
                val v = escape(r, o, d, c.clearance)
                if (v > 0) candidates += v
            }
            val weight = when (d) {
                Direction.RIGHT -> c.shiftWeightRight
                Direction.DOWN -> c.shiftWeightDown
                Direction.LEFT -> c.shiftWeightLeft
                Direction.UP -> c.shiftWeightUp
            }
            val v = candidates.distinct().sorted().firstOrNull { free(d.dx * it, d.dy * it) } ?: continue
            val cost = v * weight
            if (cost < bestCost) {
                bestCost = cost
                best = CanvasPoint(d.dx * v, d.dy * v)
            }
        }
        return best
    }

    // —— 取整 ——

    private fun r(v: Double): Double = roundHalfAway(v)

    private fun rounded(rect: CanvasRect) = CanvasRect(r(rect.x), r(rect.y), r(rect.w), r(rect.h))
}
