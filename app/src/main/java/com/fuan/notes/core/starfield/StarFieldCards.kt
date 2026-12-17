package com.fuan.notes.core.starfield

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// 星图的信息卡：打开着的卡片、按临时锚点摆到面前（雕塑态支持侧翼避让）、新卡不挡旧卡、注视落在哪张卡上。
// 坐标都是 Stage 坐标（米），卡片不随星空手势动。方位角向右为正。

/** 卡片的两种固定尺寸（米）。 */
enum class StarFieldCardSize(val raw: String, val width: Float, val height: Float) {
    CARD("card", 0.44f, 0.30f),
    // 长文在卡内滚动，给底部的拖动、锚定与关闭操作留出面板高度。
    READING("reading", 0.56f, 0.47f);

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
    }
}

/** 一张卡在空间里的位置：中心、绕竖直轴的朝向（实体 +Z 朝向用户）、尺寸。 */
data class StarFieldCardFrame(val center: V3, val yaw: Float, val width: Float, val height: Float) {
    val normal get() = V3(sin(yaw), 0f, cos(yaw))
    val right get() = V3(cos(yaw), 0f, -sin(yaw))
}

object StarFieldCardLayout {
    const val DISTANCE = 1.15f
    const val DROP = 0.24f
    const val ORRERY_DROP = 0.10f
    const val SIDE_PREF_DEG = 26f
    const val GAP = 2.5f * DEG
    const val MAX_OFFSET = 80 * DEG
    const val FRONT_SPAN = 30 * DEG
    const val ABOVE_GAP = 3 * DEG
    const val ABOVE_MAX_ELEVATION = 40 * DEG
    const val BESIDE_GAP = 0.07f
    const val BESIDE_DROP = 0.06f
    const val BESIDE_ORB_DISTANCE = 1.16f
    const val BESIDE_ORB_DROP = 0.08f
    const val BESIDE_ORB_GAP = 4.5f * DEG

    /** 头的水平朝向 → 方位角（0 = −Z，向右为正）。 */
    fun azimuth(forward: V3): Float {
        if (forward.x * forward.x + forward.z * forward.z <= 1e-8f) return 0f
        return atan2(forward.x, -forward.z)
    }

    fun direction(azimuth: Float) = V3(sin(azimuth), 0f, -cos(azimuth))

    fun frame(head: V3, azimuth: Float, size: StarFieldCardSize, row: Int, rowHeight: Float, drop: Float = DROP): StarFieldCardFrame {
        val d = direction(azimuth)
        val c = V3(head.x, head.y - drop + row * rowHeight, head.z) + d * DISTANCE
        return StarFieldCardFrame(c, atan2(-d.x, -d.z), size.width, size.height)
    }

    fun box(f: StarFieldCardFrame, head: V3): StarAngularBox {
        val corners = listOf(-1f, 1f).flatMap { sx -> listOf(-1f, 1f).map { sy -> f.center + f.right * (sx * f.width / 2) + V3(0f, sy * f.height / 2, 0f) } }
        val base = azimuth(f.center - head)
        val az = ArrayList<Float>()
        val el = ArrayList<Float>()
        for (p in corners) {
            val v = p - head
            var a = azimuth(v) - base
            if (a > PI_F) a -= 2 * PI_F else if (a < -PI_F) a += 2 * PI_F
            az.add(base + a)
            el.add(atan2(v.y, sqrt(v.x * v.x + v.z * v.z)))
        }
        return StarAngularBox(az.min(), az.max(), el.min(), el.max())
    }

    fun overlaps(a: StarFieldCardFrame, b: StarFieldCardFrame, head: V3): Boolean = box(a, head).overlaps(box(b, head), GAP)

    fun blocked(f: StarFieldCardFrame, head: V3, existing: List<StarFieldCardFrame>, keepouts: List<StarAngularBox>): Boolean {
        if (existing.any { overlaps(f, it, head) }) return true
        if (keepouts.isEmpty()) return false
        val b = box(f, head)
        return keepouts.any { b.overlaps(it, GAP) }
    }

    /** 只在正前方 ±within、仰角 −35°～25° 以内找（找不到返回 null）。 */
    fun placeWithin(size: StarFieldCardSize, head: V3, forward: V3, existing: List<StarFieldCardFrame>, keepouts: List<StarAngularBox>, within: Float): StarFieldCardFrame? {
        val a0 = azimuth(forward)
        val rowHeight = size.height + 0.06f
        for (row in listOf(0, 1, -1)) for (o in StarFieldFront.offsets(MAX_OFFSET)) {
            val f = frame(head, a0 + o, size, row, rowHeight)
            val b = box(f, head)
            var lo = b.azLo - a0
            var hi = b.azHi - a0
            while (lo < -PI_F) { lo += 2 * PI_F; hi += 2 * PI_F }
            while (lo > PI_F) { lo -= 2 * PI_F; hi -= 2 * PI_F }
            if (lo < -within || hi > within || b.elLo < -35 * DEG || b.elHi > 25 * DEG) continue
            if (!blocked(f, head, existing, keepouts)) return f
        }
        return null
    }

    /**
     * 立体星系雕塑态优先把卡片摆在侧翼（±26° 起向外搜），不遮挡中央悬浮的三维星系；放不下时退回标准排布。
     */
    fun placeSidePreferred(
        size: StarFieldCardSize,
        head: V3,
        forward: V3,
        existing: List<StarFieldCardFrame>,
        keepouts: List<StarAngularBox> = emptyList(),
        groups: List<StarAngularBox> = emptyList(),
    ): StarFieldCardFrame {
        val a0 = azimuth(forward)
        val all = keepouts + groups
        val sideAngles = listOf(26f, -26f, 34f, -34f, 42f, -42f, 50f, -50f).map { it * DEG }
        for (o in sideAngles) {
            val f = frame(head, a0 + o, size, 0, size.height + 0.06f, drop = ORRERY_DROP)
            if (!blocked(f, head, existing, all)) return f
        }
        return place(size, head, forward, existing, keepouts, groups)
    }

    /**
     * 把伴随卡片摆在悬浮星珠旁边（约 1.16 m、略低 8 cm）：紧邻星珠右侧（orbAz + 半卡宽角 + 4.5°），
     * 右侧受阻时退回星珠左侧，仍受阻则退回标准 [place]。
     */
    fun placeBesideOrb(
        size: StarFieldCardSize,
        orbPos: V3,
        head: V3,
        forward: V3,
        existing: List<StarFieldCardFrame>,
        keepouts: List<StarAngularBox> = emptyList(),
        groups: List<StarAngularBox> = emptyList(),
    ): StarFieldCardFrame {
        val v = orbPos - head
        val orbAz = if (v.x * v.x + v.z * v.z > 1e-6f) azimuth(v) else azimuth(forward)
        val halfCardAngle = atan2(size.width / 2f, BESIDE_ORB_DISTANCE)
        val shift = halfCardAngle + BESIDE_ORB_GAP
        val all = keepouts + groups
        for (az in listOf(orbAz + shift, orbAz - shift)) {
            val d = direction(az)
            val c = V3(head.x, head.y - BESIDE_ORB_DROP, head.z) + d * BESIDE_ORB_DISTANCE
            val f = StarFieldCardFrame(c, atan2(-d.x, -d.z), size.width, size.height)
            // 已内置 4.5° 离珠间距（> KEEPOUT_HALF 3°），额外避让阈值取 1° 以免被星珠自身的 3° keepout 误拒
            val b = box(f, head)
            val hitsCard = existing.any { overlaps(f, it, head) }
            val hitsObstacle = all.any { b.overlaps(it, 1.0f * DEG) }
            if (!hitsCard && !hitsObstacle) return f
        }
        return place(size, head, forward, existing, keepouts, groups)
    }

    /**
     * 新卡放在哪：正前方；被已有的卡或「眼睛 → 选中星」的视线挡住时沿圆弧顺次往旁边找（先右后左），一行放不下再换行。
     * 面前有团时（groups）：先在 ±30° 内水平找；找不到放到团的上方；仍放不下再照常往外。不叠在团前面。
     */
    fun place(size: StarFieldCardSize, head: V3, forward: V3, existing: List<StarFieldCardFrame>, keepouts: List<StarAngularBox> = emptyList(), groups: List<StarAngularBox> = emptyList()): StarFieldCardFrame {
        val a0 = azimuth(forward)
        val rowHeight = size.height + 0.06f
        val offsets = StarFieldFront.offsets(MAX_OFFSET)
        val all = keepouts + groups
        if (groups.isNotEmpty()) {
            for (o in offsets) {
                if (abs(o) > FRONT_SPAN) continue
                val f = frame(head, a0 + o, size, 0, rowHeight)
                if (!blocked(f, head, existing, all)) return f
            }
            val top = groups.maxOf { it.elHi } + ABOVE_GAP
            for (o in offsets) {
                if (abs(o) > FRONT_SPAN) continue
                var f = frame(head, a0 + o, size, 0, rowHeight)
                val dist = sqrt((f.center.x - head.x).let { it * it } + (f.center.z - head.z).let { it * it })
                f = f.copy(center = f.center.copy(y = head.y + dist * tan(top) + size.height / 2))
                if (box(f, head).elHi > ABOVE_MAX_ELEVATION) break
                if (!blocked(f, head, existing, all)) return f
            }
        }
        for (row in listOf(0, 1, -1)) for (o in offsets) {
            val f = frame(head, a0 + o, size, row, rowHeight)
            if (!blocked(f, head, existing, all)) return f
        }
        val f = frame(head, a0, size, 0, rowHeight)
        return f.copy(center = f.center - direction(a0) * (0.05f * existing.size))
    }

    /** 换了尺寸的卡挡住别的卡或选中星的视线时，自己挪到最近的空位（水平优先，同样远先右）；别的卡不动。不挡就不动。 */
    fun relocate(f: StarFieldCardFrame, head: V3, others: List<StarFieldCardFrame>, keepouts: List<StarAngularBox> = emptyList()): StarFieldCardFrame {
        if (!blocked(f, head, others, keepouts)) return f
        val v = f.center - head
        val dist = max(sqrt(v.x * v.x + v.z * v.z), 0.3f)
        val a0 = azimuth(v)
        val rowHeight = f.height + 0.06f
        for (dy in listOf(0f, rowHeight, -rowHeight)) for (o in StarFieldFront.offsets(MAX_OFFSET)) {
            val d = direction(a0 + o)
            val g = StarFieldCardFrame(V3(head.x, f.center.y + dy, head.z) + d * dist, atan2(-d.x, -d.z), f.width, f.height)
            if (!blocked(g, head, others, keepouts)) return g
        }
        return f
    }

    /** 锚定时星停在卡片朝视野中间那一侧的上角外面一点。 */
    fun besideStar(f: StarFieldCardFrame, head: V3, forward: V3): V3 {
        val ahead = head + direction(azimuth(forward)) * DISTANCE
        val side = if (f.right.dot(ahead - f.center) >= 0) 1f else -1f
        return f.center + f.right * (side * (f.width / 2 + BESIDE_GAP)) + V3(0f, f.height / 2 - BESIDE_DROP, 0f)
    }

    /** 被挪过的卡：中心放到 center，正面重新朝向头（只绕竖直轴）。 */
    fun moved(f: StarFieldCardFrame, center: V3, head: V3): StarFieldCardFrame {
        val v = head - center
        val yaw = if (v.x * v.x + v.z * v.z > 1e-6f) atan2(v.x, v.z) else f.yaw
        return f.copy(center = center, yaw = yaw)
    }

    /** 射线（或头朝向）落在哪张卡上：返回下标（最近的一张）。 */
    fun hit(head: V3, forward: V3, frames: List<StarFieldCardFrame>): Int? {
        if (forward.lengthSquared() <= 1e-8f) return null
        val d = forward.normalized()
        var best: Pair<Int, Float>? = null
        frames.forEachIndexed { i, f ->
            val n = f.normal
            val denom = d.dot(n)
            if (abs(denom) <= 1e-4f) return@forEachIndexed
            val t = (f.center - head).dot(n) / denom
            if (t <= 0.05f) return@forEachIndexed
            val p = head + d * t - f.center
            val x = p.dot(f.right)
            if (abs(x) > f.width / 2 || abs(p.y) > f.height / 2) return@forEachIndexed
            if (t < (best?.second ?: Float.MAX_VALUE)) best = i to t
        }
        return best?.first
    }
}

/** 打开着的卡片（按打开先后）。同一篇只开一张。对外暴露的 [paths] 就是 AI 的上下文。 */
class StarFieldCardDeck {
    data class Card(val path: String, val size: StarFieldCardSize, val frame: StarFieldCardFrame, val anchored: Boolean = false)

    var cards: List<Card> = emptyList(); private set

    val current: String? get() = cards.firstOrNull { !it.anchored }?.path
    val anchoredPaths get() = cards.filter { it.anchored }.map { it.path }
    val paths get() = cards.map { it.path }
    fun isAnchored(path: String) = card(path)?.anchored == true
    fun card(path: String) = cards.firstOrNull { it.path == path }
    fun contains(path: String) = cards.any { it.path == path }

    sealed interface CurrentChange {
        data object AlreadyOpen : CurrentChange
        data object Opened : CurrentChange
        data class Replaced(val old: String) : CurrentChange
    }

    /** 选中即弹卡：这篇成为当前卡。已开着就不动；已有当前卡就在原位（或新星珠旁）换成这篇（尺寸回到 size）；否则新开一张。 */
    fun showCurrent(
        path: String,
        size: StarFieldCardSize = StarFieldCardSize.CARD,
        head: V3,
        forward: V3,
        keepouts: List<StarAngularBox> = emptyList(),
        groups: List<StarAngularBox> = emptyList(),
        sidePreferred: Boolean = false,
        besideOrb: V3? = null,
    ): CurrentChange {
        if (contains(path)) return CurrentChange.AlreadyOpen
        val i = cards.indexOfFirst { !it.anchored }
        if (i >= 0) {
            val old = cards[i].path
            val others = cards.filterIndexed { k, _ -> k != i }.map { it.frame }
            val f = if (besideOrb != null) {
                StarFieldCardLayout.placeBesideOrb(size, besideOrb, head, forward, others, keepouts, groups)
            } else {
                cards[i].frame.copy(width = size.width, height = size.height)
            }
            cards = cards.toMutableList().also { it[i] = Card(path, size, f) }
            return CurrentChange.Replaced(old)
        }
        open(path, size, head, forward, keepouts, groups, sidePreferred, besideOrb)
        return CurrentChange.Opened
    }

    fun anchor(path: String) = update(path) { it.copy(anchored = true) }

    /** 取消锚定：这张卡变回当前卡，原来的当前卡关掉（返回被关掉的那张）。 */
    fun unanchor(path: String): String? {
        if (card(path)?.anchored != true) return null
        val old = current
        if (old != null) close(old)
        update(path) { it.copy(anchored = false) }
        return old
    }

    /** 打开（或把已开着的切到 size）。返回是否新开。 */
    fun open(
        path: String,
        size: StarFieldCardSize,
        head: V3,
        forward: V3,
        keepouts: List<StarAngularBox> = emptyList(),
        groups: List<StarAngularBox> = emptyList(),
        sidePreferred: Boolean = false,
        besideOrb: V3? = null,
    ): Boolean {
        if (contains(path)) {
            resize(path, size, head, keepouts)
            return false
        }
        val frame = when {
            besideOrb != null -> StarFieldCardLayout.placeBesideOrb(size, besideOrb, head, forward, cards.map { it.frame }, keepouts, groups)
            sidePreferred -> StarFieldCardLayout.placeSidePreferred(size, head, forward, cards.map { it.frame }, keepouts, groups)
            else -> StarFieldCardLayout.place(size, head, forward, cards.map { it.frame }, keepouts, groups)
        }
        cards = cards + Card(path, size, frame)
        return true
    }

    /** 名片 ↔ 阅读，变大后挡住别的卡或选中星的视线时自己挪到最近的空位。 */
    fun resize(path: String, size: StarFieldCardSize, head: V3, keepouts: List<StarAngularBox> = emptyList()) {
        val i = cards.indexOfFirst { it.path == path }
        if (i < 0) return
        val resized = cards[i].frame.copy(width = size.width, height = size.height)
        val others = cards.filterIndexed { k, _ -> k != i }.map { it.frame }
        val f = StarFieldCardLayout.relocate(resized, head, others, keepouts)
        cards = cards.toMutableList().also { it[i] = it[i].copy(size = size, frame = f) }
    }

    fun move(path: String, center: V3, head: V3) = update(path) { it.copy(frame = StarFieldCardLayout.moved(it.frame, center, head)) }

    fun close(path: String) { cards = cards.filter { it.path != path } }
    fun closeAll() { cards = emptyList() }

    /** 笔记被重命名时跟着改路径；笔记被删时关掉它的卡。 */
    fun sync(existing: Set<String>, renamed: Map<String, String> = emptyMap()) {
        cards = cards.mapNotNull { c ->
            val p = renamed[c.path] ?: c.path
            if (p in existing) c.copy(path = p) else null
        }
    }

    fun gazed(head: V3, forward: V3): String? = StarFieldCardLayout.hit(head, forward, cards.map { it.frame })?.let { cards[it].path }

    /** 整体替换（[openMakingRoom] 用）。 */
    internal fun replaceAll(list: List<Card>) { cards = list }

    private fun update(path: String, change: (Card) -> Card) {
        cards = cards.map { if (it.path == path) change(it) else it }
    }
}

/** 名片上那一行小字：「被 N 篇引用 · 引用 M 篇 · 创建于 …」。 */
object StarFieldCardText {
    fun stats(backlinks: Int, outlinks: Int, created: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(created).atZone(zone)
        return "被 $backlinks 篇引用 · 引用 $outlinks 篇 · 创建于 ${d.year} 年 ${d.monthValue} 月 ${d.dayOfMonth} 日"
    }
}

/** 当前卡原位换成另一篇时的刷新：旧卡约 0.12 秒淡出；新卡等 0.1 秒后 0.2 秒淡入，同时从 0.96 倍缓出放大到 1 倍。减弱动态效果时不缩放。 */
object StarCardSwap {
    const val FADE_OUT = 0.12
    const val DELAY = 0.1
    const val FADE_IN = 0.2
    const val START_SCALE = 0.96f

    data class Look(val opacity: Float, val scale: Float, val done: Boolean)

    fun appearance(elapsed: Double, reduceMotion: Boolean): Look {
        val t = ((elapsed - DELAY) / FADE_IN).coerceIn(0.0, 1.0).toFloat()
        val opacity = t * t * (3 - 2 * t)
        val eased = 1 - (1 - t) * (1 - t)
        val scale = if (reduceMotion) 1f else START_SCALE + (1 - START_SCALE) * eased
        return Look(opacity, scale, t >= 1)
    }
}
