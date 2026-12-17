package com.fuan.notes.core.starfield

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// 流星唤落、面前悬浮星珠与三维星团怎么摆（star-map.md「流星唤落」「聚拢团」、star-map-ai.md 第 4、7 节）。

/** 从头的位置看过去的一块角范围（方位、仰角，弧度）。方位 0 = −Z，向右为正。 */
data class StarAngularBox(val azLo: Float, val azHi: Float, val elLo: Float, val elHi: Float) {
    fun overlaps(o: StarAngularBox, gap: Float = 0f): Boolean {
        var shift = (o.azLo + o.azHi) / 2 - (azLo + azHi) / 2
        while (shift > PI_F) shift -= 2 * PI_F
        while (shift < -PI_F) shift += 2 * PI_F
        val half = (azHi - azLo) / 2 + (o.azHi - o.azLo) / 2
        val azHit = abs(shift) < half + gap
        val elHit = elLo < o.elHi + gap && o.elLo < elHi + gap
        return azHit && elHit
    }

    fun expanded(m: Float) = StarAngularBox(azLo - m, azHi + m, elLo - m, elHi + m)
}

object StarFieldFront {
    const val KEEPOUT_HALF = 3 * DEG
    const val FOCUS_DISTANCE = 1.24f
    const val FOCUS_DROP = 0.04f
    const val FOCUS_LEFT_DEG = -10f
    const val GATHER_DISTANCE = 1.22f
    const val GATHER_DROP = 0.04f
    /** 球团直径 34–44 cm（按 3–18 颗线性），组间 9°；整排超过 85° 时按比例收拢。 */
    const val GATHER_DIAMETER_MIN = 0.34f
    const val GATHER_DIAMETER_MAX = 0.44f
    const val GATHER_COUNT_MIN = 3
    const val GATHER_COUNT_MAX = 18
    const val GATHER_LABEL_LIFT = 0.2f
    const val GATHER_GAP = 9 * DEG
    const val GATHER_MAX_SPAN = 85 * DEG
    const val METEOR_DURATION = 1.05
    const val RETURN_DURATION = 0.85
    const val FLIGHT_DURATION = METEOR_DURATION
    const val IGNITION_FRACTION = 0.12f
    const val STAGGER_MIN = 0.045
    const val STAGGER_MAX = 0.085
    const val STAGGER_SPAN = 0.72
    const val BIRTH_PULL = 0.15f
    const val STEP = 1 * DEG
    const val MAX_OFFSET = 70 * DEG

    fun azimuth(v: V3): Float = StarFieldCardLayout.azimuth(v)
    fun elevation(v: V3): Float = atan2(v.y, sqrt(v.x * v.x + v.z * v.z))
    fun direction(az: Float) = V3(sin(az), 0f, -cos(az))

    fun keepout(head: V3, star: V3, half: Float = KEEPOUT_HALF): StarAngularBox {
        val v = star - head
        val a = azimuth(v)
        val e = elevation(v)
        return StarAngularBox(a - half, a + half, e - half, e + half)
    }

    /** 一块正对头的平面（中心、宽高）占的角范围。 */
    fun box(center: V3, w: Float, h: Float, head: V3): StarAngularBox {
        val v = center - head
        val d = max(sqrt(v.x * v.x + v.z * v.z), 0.05f)
        val a = azimuth(v)
        val e = elevation(v)
        val ha = atan2(w / 2, d)
        val he = atan2(h / 2, d)
        return StarAngularBox(a - ha, a + ha, e - he, e + he)
    }

    /** 横向候选偏角：0、+1°、−1°、+2°……（同样远时先右后左）。 */
    fun offsets(max: Float = MAX_OFFSET): List<Float> {
        val out = arrayListOf(0f)
        var k = 1
        while (k * STEP <= max + 1e-6f) {
            out.add(k * STEP); out.add(-k * STEP); k++
        }
        return out
    }

    fun clearOffset(obstacles: List<StarAngularBox>, gap: Float = 2 * DEG, boxes: (Float) -> List<StarAngularBox>): Float {
        if (obstacles.isEmpty()) return 0f
        for (o in offsets()) {
            val bs = boxes(o)
            if (bs.none { b -> obstacles.any { b.overlaps(it, gap) } }) return o
        }
        return 0f
    }

    /** 聚焦的星珠落在哪：正前方偏左 10°、约 1.24 m、略低于眼睛，把右侧留给伴随名片；挡住视线时往旁边让。 */
    fun focusPoint(head: V3, forward: V3, obstacles: List<StarAngularBox> = emptyList()): V3 {
        val a0 = azimuth(forward) + FOCUS_LEFT_DEG * DEG
        fun point(o: Float) = V3(head.x, head.y - FOCUS_DROP, head.z) + direction(a0 + o) * FOCUS_DISTANCE
        val o = clearOffset(obstacles) { listOf(box(point(it), 0.12f, 0.12f, head)) }
        return point(o)
    }

    data class GatherPlan(val stars: List<List<V3>>, val labels: List<V3>, val centers: List<V3>, val yaws: List<Float>)

    fun discDiameter(count: Int): Float {
        val t = ((count - GATHER_COUNT_MIN).toFloat() / (GATHER_COUNT_MAX - GATHER_COUNT_MIN)).coerceIn(0f, 1f)
        return GATHER_DIAMETER_MIN + (GATHER_DIAMETER_MAX - GATHER_DIAMETER_MIN) * t
    }

    /** 局部坐标 x 向右、y 向上、z 朝用户。先安排视野内的间距，再为星珠增加前后起伏。 */
    fun disc(count: Int, diameter: Float): List<V3> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(V3.ZERO)
        val golden = PI_F * (3 - sqrt(5f))
        val r = diameter / 2
        // 少量结果围成一圈，给中间留出呼吸空间，避免前后两颗星从正面看重叠。
        if (count <= 8) return List(count) { k ->
            val angle = 2f * PI_F * k / count + 0.18f
            V3(r * cos(angle), r * 0.86f * sin(angle), r * 0.32f * cos(2f * angle))
        }
        // 结果较多时，沿黄金角螺旋等面积排布，避免球体正反两面的星珠重合。
        return List(count) { k ->
            val radius = r * sqrt((k + 0.5f) / count)
            val angle = k * golden
            V3(radius * cos(angle), radius * 0.86f * sin(angle), r * 0.5f * cos(2f * angle))
        }
    }

    /** 几组沿以头为圆心的弧线并排，组中心在面前约 1.22 m；整排挡住卡片或选中星视线时整体横移。 */
    fun gather(counts: List<Int>, head: V3, forward: V3, obstacles: List<StarAngularBox> = emptyList()): GatherPlan {
        val n = counts.size
        if (n == 0) return GatherPlan(emptyList(), emptyList(), emptyList(), emptyList())
        val full = counts.sumOf { (atan2(discDiameter(it) / 2, GATHER_DISTANCE) * 2).toDouble() }.toFloat() + GATHER_GAP * (n - 1)
        val fit = min(1f, GATHER_MAX_SPAN / max(full, 1e-4f))
        fun diameter(k: Int) = discDiameter(counts[k]) * fit
        val gap = GATHER_GAP * fit
        val widths = (0 until n).map { atan2(diameter(it) / 2, GATHER_DISTANCE) * 2 }
        val total = widths.sum() + gap * (n - 1)
        val rel = ArrayList<Float>()
        var x = -total / 2
        for (w in widths) { rel.add(x + w / 2); x += w + gap }
        val a0 = azimuth(forward)
        val y = head.y - GATHER_DROP
        fun center(k: Int, o: Float) = V3(head.x, y, head.z) + direction(a0 + o + rel[k]) * GATHER_DISTANCE
        val o = clearOffset(obstacles) { o ->
            (0 until n).map { k ->
                val d = diameter(k)
                box(center(k, o) + V3(0f, 0.05f, 0f), d, d * 0.86f + 0.2f, head)
            }
        }
        val stars = ArrayList<List<V3>>()
        val labels = ArrayList<V3>()
        val centers = ArrayList<V3>()
        val yaws = ArrayList<Float>()
        for (k in 0 until n) {
            val c = center(k, o)
            val d = direction(a0 + o + rel[k])
            val yaw = atan2(-d.x, -d.z)
            val right = V3(cos(yaw), 0f, -sin(yaw))
            val toUser = V3(sin(yaw), 0f, cos(yaw))
            stars.add(disc(counts[k], diameter(k)).map { c + right * it.x + V3(0f, it.y, 0f) + toUser * it.z })
            labels.add(c + V3(0f, diameter(k) * 0.45f + GATHER_LABEL_LIFT * 0.5f, 0f))
            centers.add(c)
            yaws.add(yaw)
        }
        return GatherPlan(stars, labels, centers, yaws)
    }

    /** 一团里每颗星的标题放在星下方还是上方：默认在下方，叠住才换到上方，两边都叠再往下错开一行。返回相对星的竖直偏移（米）。 */
    fun titleOffsets(points: List<V2>, widths: List<Float>, height: Float, gap: Float): List<Float> {
        val n = points.size
        val out = MutableList(n) { -gap }
        val placed = ArrayList<Pair<V2, Float>>()
        fun hits(c: V2, w: Float): Boolean {
            val touchesStar = points.any { abs(it.x - c.x) < w / 2 + 0.024f && abs(it.y - c.y) < height / 2 + 0.022f }
            return touchesStar || placed.any { abs(it.first.x - c.x) < (it.second + w) / 2 && abs(it.first.y - c.y) < height }
        }
        val order = (0 until n).sortedWith(compareByDescending<Int> { points[it].y }.thenBy { points[it].x })
        for (i in order) {
            val p = points[i]
            val w = widths.getOrElse(i) { 0.06f }
            val candidates = mutableListOf(-gap, gap)
            for (k in 1..3) {
                candidates.add(-gap - k * height)
                candidates.add(gap + k * height)
            }
            val choice = candidates.firstOrNull { !hits(p + V2(0f, it), w) } ?: -gap
            out[i] = choice
            placed.add((p + V2(0f, choice)) to w)
        }
        return out
    }

    /** 在来源的平均方向点亮新星。来源相抵或没有来源时，落在当前视线前方。 */
    fun birthPoint(sources: List<V3>, forward: V3 = V3.FORWARD): V3 {
        val params = StarFieldLayout.Params()
        val mid = sources.fold(V3.ZERO) { a, p -> a + p } / max(1, sources.size).toFloat()
        val dir = if (mid.lengthSquared() < 0.25f) forward else mid
        val radius = (mid.length() * (1 - BIRTH_PULL)).coerceIn(params.radiusFirst, params.radiusFaint)
        val elevation = (StarFieldLayout.elevation(dir) + 3f * DEG).coerceIn(params.elevationMin, params.elevationMax)
        return StarFieldLayout.direction(StarFieldLayout.azimuth(dir), elevation) * radius
    }

    /** 多颗星同时化作流星雨：起飞错开（按给定顺序），每颗 45–85 ms，整体不超过约 0.72 秒。 */
    fun staggers(count: Int): List<Double> {
        if (count <= 1) return List(count) { 0.0 }
        val step = (STAGGER_SPAN / (count - 1)).coerceIn(STAGGER_MIN, STAGGER_MAX)
        return (0 until count).map { it * step }
    }

    fun flightTotal(count: Int) = METEOR_DURATION + (staggers(count).lastOrNull() ?: 0.0)

    private fun cubicBezier(p0: V3, p1: V3, p2: V3, p3: V3, s: Float): V3 {
        val om = 1f - s
        val om2 = om * om
        val s2 = s * s
        return p0 * (om2 * om) + p1 * (3f * om2 * s) + p2 * (3f * om * s2) + p3 * (s2 * s)
    }

    /**
     * 流星唤落 / 归位弧线（Stage 坐标）。
     * - 唤落（!returning）：前 12% 原地点亮蓄势；随后按视线夹角调整弧高，末段缓入阅读位。
     * - 归位（returning）：先轻柔抬升，再沿弧线滑回原位。
     */
    fun meteorArc(from: V3, to: V3, head: V3, t: Float, returning: Boolean = false): V3 {
        val tc = t.coerceIn(0f, 1f)
        if (!returning) {
            if (tc <= IGNITION_FRACTION) return from
            val u = ((tc - IGNITION_FRACTION) / (1f - IGNITION_FRACTION)).coerceIn(0f, 1f)
            val s = 1f - (1f - u) * (1f - u) * (1f - u)
            val vFrom = from - head
            val vTo = to - head
            val rFrom = max(vFrom.length(), 1f)
            val rTo = max(vTo.length(), 0.5f)
            val dFrom = if (vFrom.lengthSquared() > 1e-6f) vFrom.normalized() else V3.UP
            val dTo = if (vTo.lengthSquared() > 1e-6f) vTo.normalized() else V3.FORWARD
            // 正面用低弧，来自身后的星仍从上方绕行。
            val opp = ((1f - dFrom.dot(dTo)) * 0.5f).coerceIn(0f, 1f)
            val arcDir = (dFrom * 0.55f + dTo * 0.45f + V3(0f, 0.16f + 1.04f * opp, 0f)).normalized()
            val r1 = max(rFrom * 0.46f + rTo * 0.54f, rTo + 0.85f)
            val p1 = head + arcDir * r1
            val p2 = to + V3(0f, 0.16f + 0.2f * abs(dFrom.y), 0f) + dTo * 0.12f
            return cubicBezier(from, p1, p2, to, s)
        }
        val s = smoothstep(tc)
        val vTo = to - head
        val dTo = if (vTo.lengthSquared() > 1e-6f) vTo.normalized() else V3.UP
        val rFrom = max(from.distance(head), 0.5f)
        val rTo = max(vTo.length(), 1f)
        val dFrom = (from - head).normalized()
        val opp = ((1f - dFrom.dot(dTo)) * 0.5f).coerceIn(0f, 1f)
        val p1 = from + V3(0f, 0.18f + 0.6f * opp, 0f)
        val arcDir = (dTo * 0.55f + dFrom * 0.45f + V3.UP * (0.16f + 1.04f * opp)).normalized()
        val p2 = head + arcDir * max(rFrom * 0.45f + rTo * 0.55f, 2.0f)
        return cubicBezier(from, p1, p2, to, s)
    }

    /** 唤落起飞瞬间的星芒耀斑脉冲（[0..0.18] 内升至 2.2 倍，其余时间 1.0）。 */
    fun meteorIgnitionFlare(t: Float, returning: Boolean): Float {
        if (returning || t < 0f || t > 0.18f) return 1f
        return 1f + 1.2f * sin(PI_F * (t / 0.18f))
    }

    /** 流星尾迹强度（0–1）：唤落划过天穹时明亮（0.10–0.78）并在抵达时渐隐；归位时柔和 0.55 倍。 */
    fun meteorTailStrength(t: Float, returning: Boolean): Float {
        val tc = t.coerceIn(0f, 1f)
        if (!returning) {
            if (tc <= IGNITION_FRACTION) {
                return 0.12f * smoothstep(tc / IGNITION_FRACTION)
            }
            val u = ((tc - IGNITION_FRACTION) / (1f - IGNITION_FRACTION)).coerceIn(0f, 1f)
            val rampIn = smoothstep(u / 0.14f)
            val fadeOut = 1f - smoothstep((u - 0.65f) / 0.35f)
            return ((0.12f + (0.78f - 0.12f) * rampIn) * fadeOut).coerceIn(0f, 0.78f)
        }
        return (sin(PI_F * tc) * 0.78f * 0.55f).coerceIn(0f, 1f)
    }

    /** 绕用户的弧线（以头为圆心）。t 0…1，内部缓入缓出。 */
    fun arc(from: V3, to: V3, head: V3, t: Float): V3 = head + StarFieldFlight.point(from - head, to - head, t.coerceIn(0f, 1f))

    /** 面前的东西此刻占的角范围：每团一块（团 + 组名），每颗面前的星一块（12 cm 见方）。 */
    fun frontBoxes(groups: List<Pair<V3, Int>>, stars: List<V3>, head: V3): List<StarAngularBox> {
        val out = ArrayList<StarAngularBox>()
        for ((c, count) in groups) {
            val d = discDiameter(count)
            out.add(box(c + V3(0f, 0.05f, 0f), d, d * 0.86f + 0.2f, head))
        }
        for (s in stars) out.add(box(s, 0.12f, 0.12f, head))
        return out
    }
}
