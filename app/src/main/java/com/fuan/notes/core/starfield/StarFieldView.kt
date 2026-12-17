package com.fuan.notes.core.starfield

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

// 记忆星域的光学四级星等、低饱和星色、视位姿、缩放极限与命中范围。

/** 四级星等：远近与连接数量决定光核大小、辉光层级和星芒。 */
enum class StarMagnitude(
    val angularRadiusDeg: Float,
    val restBrightness: Float,
    val hasHalo: Boolean,
    val hasGlint: Boolean,
) {
    FIRST(0.96f, 1.00f, true, true),
    SECOND(0.69f, 0.94f, true, false),
    THIRD(0.50f, 0.86f, false, false),
    FAINT(0.38f, 0.72f, false, false),
}

/** 星的外观（与状态无关的部分）。 */
object StarFieldLook {
    /** 选中三档：其余 1.0、相连 1.18、选中 1.38。 */
    enum class Tier(val scale: Float) { REST(1.0f), LINKED(1.18f), SELECTED(1.38f) }

    /** 唤落到面前的 3D 悬浮晶球物理半径（米）：1.4–2.1 cm。 */
    const val ORB_RADIUS_MIN = 0.014f
    const val ORB_RADIUS_MAX = 0.021f
    const val FIRST_ORB_BONUS = 1.12f

    const val RECENT_WINDOW_MS = 7L * 86_400_000

    /** 光核面片半角。中心高亮区约占半径的五分之一。 */
    val clampLo = tan(0.32f * DEG)
    val clampHi = tan(1.40f * DEG)

    /**
     * 9 色低饱和记忆星色，按文件夹名排序分配，根目录使用纸白。
     */
    val palette = intArrayOf(
        0x9BC7FF, 0x8ABBC2, 0xB2A0D5, 0x90B9A2, 0xC7ABBC,
        0xB7C3D9, 0x9EA9D9, 0xAFCECA, 0xF2F2F3,
    )

    /**
     * 划分四级星等：
     * - FIRST：有链接星中前 ~5%（上限 12 颗），且至少 3 条链接；
     * - SECOND：次 ~15% 有链接星，且至少 2 条链接；
     * - THIRD：其余有链接星；
     * - FAINT：linkCount == 0 的孤立星。
     */
    fun magnitudes(graph: StarFieldGraph): List<StarMagnitude> {
        val n = graph.count
        if (n == 0) return emptyList()
        val linked = graph.nodes.indices.filter { graph.nodes[it].linkCount > 0 }
        val sorted = linked.sortedWith(compareByDescending<Int> { graph.nodes[it].linkCount }.thenBy { it })

        val firstCap = if (linked.isEmpty()) 0 else min(12, max(1, ceil(linked.size * 0.05f).toInt()))
        val firstSet = sorted.filter { graph.nodes[it].linkCount >= 3 }.take(firstCap).toSet()

        val secondCap = if (linked.isEmpty()) 0 else max(1, ceil(linked.size * 0.15f).toInt())
        val secondSet = sorted.filter { it !in firstSet && graph.nodes[it].linkCount >= 2 }.take(secondCap).toSet()

        return graph.nodes.indices.map { i ->
            val links = graph.nodes[i].linkCount
            when {
                links == 0 -> StarMagnitude.FAINT
                i in firstSet -> StarMagnitude.FIRST
                i in secondSet -> StarMagnitude.SECOND
                else -> StarMagnitude.THIRD
            }
        }
    }

    /** 环绕星域里的光学角半径（弧度）。 */
    fun angularRadius(mag: StarMagnitude, links: Int, maxLinks: Int): Float {
        val t = if (maxLinks > 0) ln(1f + links) / ln(1f + maxLinks) else 0f
        return mag.angularRadiusDeg * DEG * (0.90f + 0.18f * t)
    }

    /** 唤落到面前成为 3D 水晶星珠时的物理半径（米）：1.4–2.1 cm，一等星额外 +12%。 */
    fun orbRadius(links: Int, maxLinks: Int, mag: StarMagnitude): Float {
        val t = if (maxLinks > 0) ln(1f + links) / ln(1f + maxLinks) else 0f
        val baseMax = ORB_RADIUS_MAX / FIRST_ORB_BONUS
        val r = ORB_RADIUS_MIN + (baseMax - ORB_RADIUS_MIN) * t
        return if (mag == StarMagnitude.FIRST) (r * FIRST_ORB_BONUS).coerceIn(ORB_RADIUS_MIN, ORB_RADIUS_MAX) else r
    }

    fun colorIndices(graph: StarFieldGraph): List<Int> {
        val folders = graph.nodes.map { it.folder }.filter { it.isNotEmpty() }.toSortedSet().toList()
        val index = folders.withIndex().associate { (i, f) -> f to i % palette.size }
        return graph.nodes.map { index[it.folder] ?: (palette.size - 1) }
    }

    fun isRecent(node: StarFieldNode, now: Long): Boolean =
        now - node.modified <= RECENT_WINDOW_MS && node.modified <= now + 86_400_000

    /** sRGB 十六进制 → 线性 RGB。 */
    fun linear(hex: Int): V3 {
        fun ch(v: Int): Float {
            val c = (v and 0xFF) / 255f
            return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
        return V3(ch(hex shr 16), ch(hex shr 8), ch(hex))
    }
}

/** 环绕星域缩放与偏移极限。 */
object StarFieldLimits {
    const val SKY_RADIUS = 120f
    const val CENTER_DISTANCE = 3.0f
    const val SCALE_MIN = 0.45f
    const val SCALE_MAX = 1.80f

    fun seaDiameter(positions: List<V3>): Float {
        var d = 0f
        for (i in positions.indices) for (j in i + 1 until positions.size) d = max(d, positions[i].distance(positions[j]))
        return d
    }

    fun scaleRange(seaDiameter: Float, largestStarDiameter: Float, farthestStar: Float): ClosedFloatingPointRange<Float> {
        val safeSky = SKY_RADIUS * 0.9f / (max(farthestStar, 1f) + CENTER_DISTANCE)
        val hi = min(SCALE_MAX, safeSky).coerceAtLeast(SCALE_MIN)
        return SCALE_MIN..hi
    }

    fun centerLimit(scale: Float) = CENTER_DISTANCE * max(scale, 1f)
}

/** 星空根节点的变换辅助：维持水平参照，只绕竖直轴水平转动。 */
object StarFieldPoseMath {
    fun canopyPose(head: V3, yaw: Float, scale: Float = 1f): StarViewPose = StarViewPose(head, yaw, scale, 0f)

    /** 只绕竖直轴转到 target 位于正前方（−Z）。 */
    fun yawToFront(target: V3): Float = -StarFieldLayout.azimuth(target)

    /** 绕用户（头部）的竖直轴转 Δ（向左为正），俯仰恒为 0。 */
    fun rotated(pose: StarViewPose, head: V3, delta: Float): StarViewPose =
        StarViewPose(head + StarGestureMath.rotateY(pose.position - head, delta), pose.yaw + delta, pose.scale, 0f)

    /** 以用户（头部）为中心缩放 k 倍，结果夹在 range；俯仰恒为 0。 */
    fun scaled(pose: StarViewPose, head: V3, k: Float, range: ClosedFloatingPointRange<Float>): StarViewPose {
        val s = (pose.scale * k).coerceIn(range.start, range.endInclusive)
        val ratio = s / max(pose.scale, 1e-4f)
        val p = StarGestureMath.clampCenter(head + (pose.position - head) * ratio, head, StarFieldLimits.centerLimit(s))
        return StarViewPose(p, pose.yaw, s, 0f)
    }

    /** 切换排布后回到头部中心与进入朝向。 */
    fun afterArrangementSwitch(pose: StarViewPose, head: V3, entryYaw: Float = 0f): StarViewPose =
        StarViewPose(head, entryYaw, max(pose.scale, 1f), 0f)

    /** 星空本地坐标里的点：位姿从 a 换成 b 后，要在空间里不动，本地坐标应是多少。 */
    fun rebase(p: V3, a: StarViewPose, b: StarViewPose): V3 = b.local(a.apply(p))
}

/**
 * 「看 + 捏」的命中体与注视高亮大小：按从眼睛看过去的角尺寸算。
 */
object StarHitSizing {
    const val PREFERRED = 2.35f * DEG
    const val FLOOR = 0.65f * DEG
    const val GLOW_RATIO = 0.55f
    const val GLOW_MIN = 0.55f * DEG
    const val GLOW_MAX = 1.0f * DEG

    data class Size(val hitRadius: Float, val glowRadius: Float, val hitAngle: Float)

    fun angle(a: V3, b: V3, eye: V3): Float {
        val u = a - eye
        val v = b - eye
        if (u.length() <= 1e-5f || v.length() <= 1e-5f) return PI_F
        return angleBetween(u, v)
    }

    fun sizes(points: List<V3>, eye: V3, layers: List<Int>? = null): List<Size> = points.mapIndexed { i, p ->
        var nearest = PI_F
        for ((j, q) in points.withIndex()) {
            if (j == i || (layers != null && layers[j] != layers[i])) continue
            nearest = min(nearest, angle(p, q, eye))
        }
        val a = min(PREFERRED, max(FLOOR, nearest / 2))
        val g = (a * GLOW_RATIO).coerceIn(GLOW_MIN, GLOW_MAX)
        val d = max(p.distance(eye), 0.05f)
        Size(d * tan(a), d * tan(g), a)
    }
}
