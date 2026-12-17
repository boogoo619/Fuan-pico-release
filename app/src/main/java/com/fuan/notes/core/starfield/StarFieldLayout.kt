package com.fuan.notes.core.starfield

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 排布方式（star-map.md「排布方式」）。每种各有一份布局缓存。 */
enum class StarFieldArrangement(val raw: String, val label: String) {
    FOLDER("folder", "星座"), TAG("tag", "标签"), TIME("time", "时间");

    companion object {
        fun of(raw: String?): StarFieldArrangement? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * 环绕式记忆星域布局（纯函数、确定性：随机只来自路径哈希）。
 *
 * 坐标：米，以观星者所在天地原点为中心（y 向上，−Z 为正前方，+X 向右）。
 * 笔记星分布在用户视线周围，按星等分入 4.3–7.7 m 景深层：
 * - 文件夹与标签排布以环绕用户的群落为中心，由力导向留出清楚的星间距；
 * - 时间排布沿近乎环绕一周的低弧记忆流展开，并保留纵深层次。
 */
object StarFieldLayout {
    data class Params(
        val elevationMin: Float = -12f * DEG,
        val elevationMax: Float = 34f * DEG,
        val radiusFirst: Float = 4.8f,
        val radiusSecond: Float = 5.6f,
        val radiusThird: Float = 6.4f,
        val radiusFaint: Float = 7.2f,
        val radiusJitter: Float = 0.48f,
        val iterations: Int = 140,
        val groupPull: Float = 0.85f,
        val minAngularSep: Float = 2.8f * DEG,
        val azimuthHalf: Float = 172f * DEG,
    )

    /** 环绕式记忆星域布局 version 8，旧布局坐标会自动重算。 */
    const val VERSION = 8

    /** 按标签排布时「没有标签」那一片的组名。 */
    const val UNTAGGED = "\u0000untagged"

    // —— 方向 ——

    fun direction(az: Float, el: Float) = V3(-sin(az) * cos(el), sin(el), -cos(az) * cos(el))
    fun azimuth(p: V3) = atan2(-p.x, -p.z)
    fun elevation(p: V3) = atan2(p.y, sqrt(p.x * p.x + p.z * p.z))

    private fun wrapAz(a: Float): Float {
        var x = a % (2f * PI_F)
        if (x > PI_F) x -= 2f * PI_F
        if (x < -PI_F) x += 2f * PI_F
        return x
    }

    // —— 分组 ——

    fun groups(node: StarFieldNode, mode: StarFieldArrangement): List<String> = when (mode) {
        StarFieldArrangement.FOLDER -> listOf(node.folder)
        StarFieldArrangement.TAG -> node.tagGroups.ifEmpty { listOf(UNTAGGED) }
        StarFieldArrangement.TIME -> emptyList()
    }

    /**
     * 各组沿环形视线带分布的锚点（单位方向向量）。
     * 最大分组从正前方开始，依照均匀方位角向两侧与身后展开。
     */
    fun groupAnchorsSky(graph: StarFieldGraph, mode: StarFieldArrangement, params: Params = Params()): Map<String, V3> {
        val counts = HashMap<String, Int>()
        for (n in graph.nodes) for (g in groups(n, mode)) counts[g] = (counts[g] ?: 0) + 1
        val sorted = counts.keys.sortedWith(
            compareByDescending<String> { counts[it]!! }.thenBy { it },
        )
        val out = HashMap<String, V3>()
        for ((i, name) in sorted.withIndex()) {
            // 从最大分组向左右依次排开，未标记笔记也拥有独立的方位。
            val step = if (i % 2 == 0) -i / 2 else (i + 1) / 2
            val az = wrapAz(2f * PI_F * step / sorted.size)
            val elevation = (5f + 10f * (step % 2)) * DEG
            out[name] = direction(az, elevation.coerceIn(params.elevationMin, params.elevationMax))
        }
        return out
    }

    /** 各组中心方位角。 */
    fun groupCenters(graph: StarFieldGraph, mode: StarFieldArrangement, params: Params = Params()): Map<String, Float> =
        groupAnchorsSky(graph, mode, params).mapValues { (_, p) -> azimuth(p) }

    // —— 整体天穹布局 ——

    fun layout(graph: StarFieldGraph, mode: StarFieldArrangement, params: Params = Params()): List<V3> {
        val n = graph.count
        if (n == 0) return emptyList()
        if (mode == StarFieldArrangement.TIME) return timeLayout(graph, params)

        val magnitudes = StarFieldLook.magnitudes(graph)
        val anchors = groupAnchorsSky(graph, mode, params)
        val anchorAz = FloatArray(n)
        val anchorEl = FloatArray(n)
        val az = FloatArray(n)
        val el = FloatArray(n)

        graph.nodes.forEachIndexed { i, node ->
            val cs = groups(node, mode).mapNotNull { anchors[it] }
            val anchorDir = if (cs.isEmpty()) {
                direction(0f, 5f * DEG)
            } else {
                val sum = cs.fold(V3.ZERO) { a, c -> a + c }
                if (sum.lengthSquared() > 1e-6f) sum.normalized() else direction(0f, 5f * DEG)
            }
            val aAz = azimuth(anchorDir)
            val aEl = elevation(anchorDir).coerceIn(params.elevationMin, params.elevationMax)
            anchorAz[i] = aAz
            anchorEl[i] = aEl

            val u1 = StarFieldHash.unit(node.path, 1) * 2f - 1f
            val u2 = StarFieldHash.unit(node.path, 2) * 2f - 1f
            az[i] = wrapAz(aAz + u1 * 7f * DEG)
            el[i] = (aEl + u2 * 5.0f * DEG).coerceIn(params.elevationMin, params.elevationMax)
        }

        relaxSky(
            graph = graph,
            magnitudes = magnitudes,
            az = az,
            el = el,
            anchorAz = anchorAz,
            anchorEl = anchorEl,
            linkWeight = if (mode == StarFieldArrangement.FOLDER) 0.20f else 0.35f,
            params = params,
        )

        return List(n) { i ->
            val node = graph.nodes[i]
            val baseR = shellRadius(magnitudes[i], params)
            val jitter = (StarFieldHash.unit(node.path, 6) * 2f - 1f) * params.radiusJitter
            val r = baseR + jitter
            direction(az[i], el[i]) * r
        }
    }

    private fun shellRadius(mag: StarMagnitude, params: Params): Float = when (mag) {
        StarMagnitude.FIRST -> params.radiusFirst
        StarMagnitude.SECOND -> params.radiusSecond
        StarMagnitude.THIRD -> params.radiusThird
        StarMagnitude.FAINT -> params.radiusFaint
    }

    /**
     * 按时间排布：接近环绕一周的低弧记忆流。
     * 旧笔记由一侧进入，经过前方视野，再延伸至身后的近期内容；低差异序列铺出带宽与景深。
     */
    fun timeLayout(graph: StarFieldGraph, params: Params = Params()): List<V3> {
        val n = graph.count
        if (n == 0) return emptyList()
        // 笔记很少时缩短时间弧，避免最早和最新两颗星都落在身后。
        val halfSpan = min(params.azimuthHalf, (n - 1) * 9f * DEG)
        val axis = TimeAxis(graph.nodes.map { it.created }, halfSpan)
        val order = (0 until n).sortedWith(compareBy<Int> { graph.nodes[it].created }.thenBy { graph.nodes[it].path })
        val g = 1.324717957244746
        val a1 = 1.0 / g
        val a2 = 1.0 / (g * g)
        val elMin = params.elevationMin
        val elMax = params.elevationMax
        val rMin = params.radiusFirst
        val rMax = params.radiusFaint
        val out = Array(n) { V3.ZERO }
        order.forEachIndexed { k, i ->
            val node = graph.nodes[i]
            val s = axis.progress(node.created)
            val fv = ((0.5 + a1 * k) % 1.0).toFloat()
            val fr = ((0.5 + a2 * k) % 1.0).toFloat()
            val jAz = (StarFieldHash.unit(node.path, 1) - 0.5f) * 3.0f * DEG
            val jEl = (StarFieldHash.unit(node.path, 2) - 0.5f) * 3.0f * DEG
            val jR = (StarFieldHash.unit(node.path, 3) - 0.5f) * 0.45f
            val az = wrapAz(axis.azimuth(node.created) + jAz)
            // 记忆流从身侧经过眼前，再绕回另一侧，起伏保持在自然视线范围。
            val archEl = -3f * DEG + 17f * DEG * sin(PI_F * s)
            val bandOffset = (fv - 0.5f) * 20f * DEG
            val el = (archEl + bandOffset + jEl).coerceIn(elMin, elMax)
            val r = (rMin + fr * (rMax - rMin) + jR).coerceIn(rMin, rMax)
            out[i] = direction(az, el) * r
        }
        return out.toList()
    }

    /** 天球切平面 Fruchterman-Reingold 力导向：球面角斥力（含硬核排斥）、双链引力、星座锚点引力，严格约束仰角。 */
    private fun relaxSky(
        graph: StarFieldGraph,
        magnitudes: List<StarMagnitude>,
        az: FloatArray,
        el: FloatArray,
        anchorAz: FloatArray,
        anchorEl: FloatArray,
        linkWeight: Float,
        params: Params,
    ) {
        val n = graph.count
        if (n <= 1) {
            if (n == 1) el[0] = el[0].coerceIn(params.elevationMin, params.elevationMax)
            return
        }
        val k = min(0.19f, sqrt(4.2f / n) * 0.72f)
        val dAz = FloatArray(n)
        val dEl = FloatArray(n)
        val steps = params.iterations
        val repCutoff = max(2.5f * k, 3.0f * params.minAngularSep)
        val repCutoff2 = repCutoff * repCutoff

        for (step in 0 until steps) {
            val temp = k * 0.55f * (1f - step.toFloat() / steps) + k * 0.015f
            dAz.fill(0f)
            dEl.fill(0f)

            // 两两球面切平面斥力 + 近距硬核推开
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val daz = wrapAz(az[i] - az[j])
                    val del = el[i] - el[j]
                    val cosEl = max(cos(0.5f * (el[i] + el[j])), 0.2f)
                    var dx = daz * cosEl
                    var dy = del
                    var d2 = dx * dx + dy * dy
                    if (d2 < 1e-8f) {
                        dx = (((i * 7 + j) % 11) - 5) * 1e-3f + 2e-4f
                        dy = (((j * 5 + i) % 9) - 4) * 1e-3f - 2e-4f
                        d2 = dx * dx + dy * dy
                    }
                    if (d2 > repCutoff2) continue
                    val d = sqrt(d2)
                    var f = (k * k) / d
                    if (d < params.minAngularSep) {
                        val overlap = (params.minAngularSep - d) / params.minAngularSep
                        f += (k * k / d) * (2.6f * overlap + 1.8f * overlap * overlap)
                    }
                    val ux = dx / d
                    val uy = dy / d
                    val pushAz = (ux * f) / cosEl
                    val pushEl = uy * f
                    dAz[i] += pushAz; dEl[i] += pushEl
                    dAz[j] -= pushAz; dEl[j] -= pushEl
                }
            }

            // 双链球面引力
            if (linkWeight > 0f) {
                for (l in graph.links) {
                    val daz = wrapAz(az[l.a] - az[l.b])
                    val del = el[l.a] - el[l.b]
                    val cosEl = max(cos(0.5f * (el[l.a] + el[l.b])), 0.2f)
                    val dx = daz * cosEl
                    val dy = del
                    val d = sqrt(dx * dx + dy * dy)
                    if (d <= 1e-5f) continue
                    val factor = (d / k) * linkWeight
                    val pullAz = (dx * factor) / cosEl
                    val pullEl = dy * factor
                    dAz[l.a] -= pullAz; dEl[l.a] -= pullEl
                    dAz[l.b] += pullAz; dEl[l.b] += pullEl
                }
            }

            // 星座锚点引力（孤立微星只受 0.45 倍向心牵引，自然形成外围星尘光环）
            for (i in 0 until n) {
                val daz = wrapAz(az[i] - anchorAz[i])
                val del = el[i] - anchorEl[i]
                val cosEl = max(cos(0.5f * (el[i] + anchorEl[i])), 0.2f)
                val dx = daz * cosEl
                val dy = del
                val d = sqrt(dx * dx + dy * dy)
                if (d > 1e-5f) {
                    val pull = params.groupPull * (if (magnitudes[i] == StarMagnitude.FAINT) 0.45f else 1f)
                    val factor = (d / k) * pull
                    dAz[i] -= (dx * factor) / cosEl
                    dEl[i] -= dy * factor
                }
            }

            // 温度步长截断 + 严格仰角边界
            for (i in 0 until n) {
                val cosEl = max(cos(el[i]), 0.2f)
                val tx = dAz[i] * cosEl
                val ty = dEl[i]
                val len = sqrt(tx * tx + ty * ty)
                if (len > 1e-7f) {
                    val s = min(len, temp) / len
                    az[i] = wrapAz(az[i] + (tx * s) / cosEl)
                    el[i] = (el[i] + ty * s).coerceIn(params.elevationMin, params.elevationMax)
                } else {
                    el[i] = el[i].coerceIn(params.elevationMin, params.elevationMax)
                }
            }
        }
    }

    /** 越过边界的部分反弹回来；反弹后仍越界才夹住。 */
    fun bounce(x: Float, lo: Float, hi: Float): Float {
        var y = x
        if (y < lo) y = lo + (lo - y)
        if (y > hi) y = hi - (y - hi)
        return min(max(y, lo), hi)
    }

    /** 创建时间（毫秒）→ 方位角 / 归一化进度：超过 30 天的空白压缩到 30 天 + 余下的 15%。 */
    class TimeAxis(dates: List<Long>, val half: Float) {
        private val times: LongArray = dates.toSortedSet().toLongArray()
        private val positions: FloatArray

        init {
            if (times.size <= 1) {
                positions = FloatArray(times.size)
            } else {
                val acc = DoubleArray(times.size)
                for (i in 1 until times.size) {
                    val g = (times[i] - times[i - 1]) / 1000.0
                    acc[i] = acc[i - 1] + if (g <= GAP_CAP) g else GAP_CAP + (g - GAP_CAP) * GAP_TAIL
                }
                val total = acc.last()
                positions = FloatArray(times.size) { half - (acc[it] / total).toFloat() * 2 * half }
            }
        }

        fun azimuth(date: Long): Float {
            if (times.isEmpty()) return 0f
            if (date <= times.first()) return positions.first()
            if (date >= times.last()) return positions.last()
            var lo = 0
            var hi = times.size - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) / 2
                if (times[mid] <= date) lo = mid else hi = mid
            }
            val f = ((date - times[lo]).toDouble() / (times[hi] - times[lo])).toFloat()
            return positions[lo] + (positions[hi] - positions[lo]) * f
        }

        /** 0（最旧）→ 1（最新）。 */
        fun progress(date: Long): Float {
            if (times.size <= 1 || half <= 1e-6f) return 0.5f
            return ((half - azimuth(date)) / (2f * half)).coerceIn(0f, 1f)
        }

        companion object {
            const val GAP_CAP = 30.0 * 86_400
            const val GAP_TAIL = 0.15
        }
    }

    // —— 缓存之上的增量更新 ——

    data class Update(val positions: List<V3>, val changed: Boolean)

    /** 用缓存的位置；缓存里没有的笔记插到已放置邻居或同组星的旁边，已有星不移动。缓存为空时整体布局。 */
    fun update(graph: StarFieldGraph, mode: StarFieldArrangement, cached: Map<String, V3>, params: Params = Params()): Update {
        val n = graph.count
        val hits = graph.nodes.count { cached.containsKey(it.path) }
        if (hits == 0) return Update(layout(graph, mode, params), n > 0 || cached.isNotEmpty())
        val placed = graph.nodes.map { cached[it.path] }.toMutableList()
        val missing = (0 until n).filter { placed[it] == null }
        val byTime = (0 until n).sortedBy { graph.nodes[it].created }
        val magnitudes = StarFieldLook.magnitudes(graph)
        for (i in missing) placed[i] = insertion(i, graph, mode, placed, byTime, magnitudes[i], params)
        val removed = cached.size != hits
        return Update(placed.map { it!! }, missing.isNotEmpty() || removed)
    }

    private fun insertion(
        i: Int,
        graph: StarFieldGraph,
        mode: StarFieldArrangement,
        placed: List<V3?>,
        byTime: List<Int>,
        mag: StarMagnitude,
        params: Params,
    ): V3 {
        val node = graph.nodes[i]
        val jAz = (StarFieldHash.unit(node.path, 11) * 2f - 1f)
        val jEl = (StarFieldHash.unit(node.path, 12) * 2f - 1f)
        val jR = (StarFieldHash.unit(node.path, 13) * 2f - 1f) * params.radiusJitter
        val rMin = min(params.radiusFirst, params.radiusFaint)
        val rMax = max(params.radiusFirst, params.radiusFaint)
        val targetR = (shellRadius(mag, params) + jR).coerceIn(rMin, rMax)

        fun aroundSky(ps: List<V3>, spreadAz: Float, spreadEl: Float): V3 {
            val meanDir = ps.fold(V3.ZERO) { a, p -> a + p.normalized() }
            val dir = if (meanDir.lengthSquared() > 1e-6f) meanDir.normalized() else direction(0f, 5f * DEG)
            val az = wrapAz(azimuth(dir) + jAz * spreadAz)
            val el = (elevation(dir) + jEl * spreadEl).coerceIn(params.elevationMin, params.elevationMax)
            return direction(az, el) * targetR
        }

        when (mode) {
            StarFieldArrangement.FOLDER, StarFieldArrangement.TAG -> {
                val linked = graph.neighbors[i].mapNotNull { placed[it] }
                if (linked.isNotEmpty()) return aroundSky(linked, 3.5f * DEG, 2.5f * DEG)
                val mine = groups(node, mode).toSet()
                val peers = graph.nodes.indices.filter { j ->
                    j != i && placed[j] != null && groups(graph.nodes[j], mode).any { it in mine }
                }.map { placed[it]!! }
                if (peers.isNotEmpty()) return aroundSky(peers, 6f * DEG, 4.5f * DEG)
            }
            StarFieldArrangement.TIME -> {
                val k = byTime.indexOf(i)
                if (k >= 0) {
                    val older = byTime.subList(0, k).lastOrNull { placed[it] != null }
                    val newer = byTime.subList(k + 1, byTime.size).firstOrNull { placed[it] != null }
                    if (older != null && newer != null) {
                        val ta = graph.nodes[older].created
                        val tb = graph.nodes[newer].created
                        val f = if (tb > ta) ((node.created - ta).toDouble() / (tb - ta)).toFloat() else 0.5f
                        val po = placed[older]!!
                        val pn = placed[newer]!!
                        val azO = azimuth(po); val azN = azimuth(pn)
                        val az = wrapAz(azO + wrapAz(azN - azO) * f + jAz * 2.5f * DEG)
                        val elO = elevation(po); val elN = elevation(pn)
                        val el = (elO + (elN - elO) * f + jEl * 2.5f * DEG).coerceIn(params.elevationMin, params.elevationMax)
                        val r = (po.length() + (pn.length() - po.length()) * f + jR * 0.5f).coerceIn(rMin, rMax)
                        return direction(az, el) * r
                    }
                    val neighbor = older ?: newer
                    if (neighbor != null) return aroundSky(listOf(placed[neighbor]!!), 4f * DEG, 3f * DEG)
                }
            }
        }
        val az = jAz * 110f * DEG
        val el = (params.elevationMin + StarFieldHash.unit(node.path, 3) * (params.elevationMax - params.elevationMin))
            .coerceIn(params.elevationMin, params.elevationMax)
        return direction(az, el) * targetR
    }

    // —— 分组标签（星座名 / 标签名 / 年月） ——

    data class GroupLabel(val text: String, val position: V3, val members: List<Int>)

    fun groupLabels(
        graph: StarFieldGraph,
        positions: List<V3>,
        mode: StarFieldArrangement,
        zone: ZoneId = ZoneId.systemDefault(),
        params: Params = Params(),
    ): List<GroupLabel> {
        if (positions.size != graph.count || graph.count == 0) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<Int>>()
        when (mode) {
            StarFieldArrangement.FOLDER, StarFieldArrangement.TAG ->
                graph.nodes.forEachIndexed { i, node -> for (g in groups(node, mode)) buckets.getOrPut(g) { ArrayList() }.add(i) }
            StarFieldArrangement.TIME -> {
                val dates = graph.nodes.map { Instant.ofEpochMilli(it.created).atZone(zone) }
                val lo = dates.minOrNull()!!
                val hi = dates.maxOrNull()!!
                val months = ChronoUnit.MONTHS.between(lo, hi)
                val byMonth = months < 18
                for (i in graph.nodes.indices.sortedBy { graph.nodes[it].created }) {
                    val d = dates[i]
                    val key = if (byMonth) "%04d-%02d".format(d.year, d.monthValue) else d.year.toString()
                    buckets.getOrPut(key) { ArrayList() }.add(i)
                }
            }
        }
        return buckets.mapNotNull { (key, members) ->
            if (members.size < 3) return@mapNotNull null
            var anchorMembers: List<Int> = members
            if (mode == StarFieldArrangement.TAG) {
                anchorMembers = members.filter { graph.nodes[it].tagGroups.size <= 1 }
                if (anchorMembers.size < 3) return@mapNotNull null
            }
            val ps = anchorMembers.map { positions[it] }
            val dirSum = ps.fold(V3.ZERO) { a, p -> a + p.normalized() }
            val dir = if (dirSum.lengthSquared() > 1e-6f) dirSum.normalized() else direction(0f, 5f * DEG)
            val meanR = (ps.sumOf { it.length().toDouble() } / ps.size).toFloat().coerceAtLeast(1f)
            val az = azimuth(dir)
            val el = (elevation(dir) - 3.5f * DEG).coerceIn(params.elevationMin, params.elevationMax)
            val pos = direction(az, el) * meanR
            val text = when (mode) {
                StarFieldArrangement.FOLDER -> key.ifEmpty { "根目录" }
                StarFieldArrangement.TAG -> if (key == UNTAGGED) "无标签" else key
                StarFieldArrangement.TIME -> if (key.length == 7) {
                    val m = key.substring(5).toInt()
                    if (m == 1) "${key.substring(0, 4)}年1月" else "${m}月"
                } else "${key}年"
            }
            GroupLabel(text, pos, members)
        }
    }
}
