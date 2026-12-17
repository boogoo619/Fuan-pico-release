package com.fuan.notes.core.starfield

import com.fuan.notes.core.ai.StarGroup
import kotlin.math.abs
import kotlin.math.max

// 面前的东西（star-map.md「放回」「拖动面前的东西」「注视高亮 → 面前的东西优先」）。对应 AVP `StarFieldFrontState.swift`。
// 坐标都是 Stage 坐标（米）。

/** 一团拉到面前的星。成员按路径记；被拖出团的星只改位置、不改分组。 */
data class StarFrontGroup(
    val id: Int,
    val label: String,
    val members: List<String>,
    val center: V3,
    val yaw: Float,
    val labelOffset: V3,
) {
    val labelPosition get() = center + labelOffset
}

class StarFrontGroups {
    var groups: List<StarFrontGroup> = emptyList(); private set
    private var nextId = 0

    val isEmpty get() = groups.isEmpty()
    val allMembers get() = groups.flatMap { it.members }

    fun register(list: List<StarGroup>, plan: StarFieldFront.GatherPlan) {
        groups = list.withIndex().filter { it.index < plan.centers.size }.map { (k, g) ->
            StarFrontGroup(nextId++, g.label, g.paths, plan.centers[k], plan.yaws[k], plan.labels[k] - plan.centers[k])
        }
    }

    fun group(id: Int) = groups.firstOrNull { it.id == id }
    fun groupContaining(path: String) = groups.firstOrNull { path in it.members }

    /** 这些星离开面前：从各团删掉；删空的团整团去掉。返回删空的团的 id。 */
    fun remove(paths: Collection<String>): List<Int> {
        val gone = paths.toSet()
        val updated = groups.map { it.copy(members = it.members.filter { m -> m !in gone }) }
        val emptied = updated.filter { it.members.isEmpty() }.map { it.id }
        groups = updated.filter { it.members.isNotEmpty() }
        return emptied
    }

    fun removeAll() { groups = emptyList() }

    /** 直接把团移到新中心（拖动用）；返回位移。 */
    fun setCenter(id: Int, center: V3): V3 {
        val k = groups.indexOfFirst { it.id == id }
        if (k < 0) return V3.ZERO
        val delta = center - groups[k].center
        groups = groups.toMutableList().also { it[k] = it[k].copy(center = center) }
        return delta
    }

    val starGroups get() = groups.map { StarGroup(it.label, it.members) }
}

/** 捏下时注视落在什么上（平台层翻译过来）。 */
sealed interface StarPinchHit {
    data class Star(val index: Int) : StarPinchHit
    data class Group(val id: Int) : StarPinchHit
    data class CardHandle(val path: String) : StarPinchHit
    data object Wall : StarPinchHit
}

/** 捏下时一次定下的目标；之后选中、拖动都用这一个值，不在松手时再解析。 */
sealed interface StarPinchTarget {
    data class FrontStar(val index: Int, val path: String) : StarPinchTarget
    data class FrontGroup(val id: Int) : StarPinchTarget
    data class CardHandle(val path: String) : StarPinchTarget
    data class SeaStar(val index: Int) : StarPinchTarget
    data object Empty : StarPinchTarget
    /** 面前东西的挡板里捏空：什么都没捏，松手不取消选中；仍可开始双手操作星海。 */
    data object Shielded : StarPinchTarget

    val isFrontThing get() = this is FrontStar || this is FrontGroup || this is CardHandle
}

sealed interface StarPinchRelease {
    data class Select(val index: Int) : StarPinchRelease
    data object Deselect : StarPinchRelease
    data object None : StarPinchRelease
}

object StarPinchRules {
    /** 捏下时分类：实体命中优先；落在墙上或没有实体时用注视射线兜底（兜底同样认面前的星）。 */
    fun classify(hit: StarPinchHit?, rayPick: Int?, frontPath: (Int) -> String?): StarPinchTarget {
        fun star(i: Int): StarPinchTarget = frontPath(i)?.let { StarPinchTarget.FrontStar(i, it) } ?: StarPinchTarget.SeaStar(i)
        return when (hit) {
            is StarPinchHit.Star -> star(hit.index)
            is StarPinchHit.Group -> StarPinchTarget.FrontGroup(hit.id)
            is StarPinchHit.CardHandle -> StarPinchTarget.CardHandle(hit.path)
            StarPinchHit.Wall, null -> rayPick?.let(::star) ?: StarPinchTarget.Empty
        }
    }

    /**
     * 面前的东西优先：打中面前的东西照旧；打中星海的星或落在墙上、且射线方向在挡板里 → 2° 以内最近的面前的东西，没有就 Shielded。
     */
    fun classify(
        hit: StarPinchHit?, rayPick: Int?, frontPath: (Int) -> String?,
        direction: V3?, shield: StarFrontShield, things: List<Pair<StarPinchTarget, V3>>,
    ): StarPinchTarget {
        val base = classify(hit, rayPick, frontPath)
        if (direction == null || shield.isEmpty || !shield.contains(direction)) return base
        return if (base.isFrontThing) base else shield.nearest(direction, things) ?: StarPinchTarget.Shielded
    }

    /** 单手捏后松开（没变成双手、没拖动）：单手只用来选中；选中即弹当前卡；捏组名 / 卡片横条 / 挡板里捏空不做事。 */
    fun release(target: StarPinchTarget, dragged: Boolean = false): StarPinchRelease {
        if (dragged) return StarPinchRelease.None
        return when (target) {
            is StarPinchTarget.FrontStar -> StarPinchRelease.Select(target.index)
            is StarPinchTarget.SeaStar -> StarPinchRelease.Select(target.index)
            StarPinchTarget.Empty -> StarPinchRelease.Deselect
            else -> StarPinchRelease.None
        }
    }
}

/** 哪只手的捏合交给整片星海的手势。第一只手捏在面前的东西上时，这次（直到两只手都松开）两只手都不交给星海。 */
class StarPinchArbiter {
    sealed interface Mode {
        data object Idle : Mode
        data class Front(val side: StarHandSide, val target: StarPinchTarget) : Mode
        data class Sea(val first: StarPinchTarget) : Mode
    }

    var mode: Mode = Mode.Idle; private set

    /** 某只手捏下；返回这只手是否交给星海的手势。 */
    fun down(side: StarHandSide, target: StarPinchTarget): Boolean = when (mode) {
        Mode.Idle -> if (target.isFrontThing) { mode = Mode.Front(side, target); false } else { mode = Mode.Sea(target); true }
        is Mode.Front -> false
        is Mode.Sea -> true
    }

    fun feedsSea() = mode is Mode.Sea
    val frontHand get() = (mode as? Mode.Front)

    fun allUp() { mode = Mode.Idle }
}

/** 拉到面前的星由平面光点变成「光做的球」：飞到面前的最后约 0.3 秒淡入，放回时起飞后约 0.3 秒淡出；只在离头约 1.6 m 以内。 */
object StarOrb {
    const val NEAR = 1.6f
    const val EDGE = 0.2f
    const val FADE = 0.3

    fun amount(elapsed: Double, duration: Double, returning: Boolean, distance: Float, reduceMotion: Boolean = false, startsNear: Boolean = false): Float {
        val gate = 1 - smoothstep((distance - NEAR) / EDGE)
        if (gate <= 0) return 0f
        val t = when {
            startsNear && !returning -> 1f
            reduceMotion -> {
                val half = elapsed >= duration / 2
                if (returning) (if (half) 0f else 1f) else (if (half) 1f else 0f)
            }
            returning -> 1 - smoothstep((elapsed / FADE).toFloat())
            else -> smoothstep(((elapsed - (duration - FADE)) / FADE).toFloat())
        }
        return t * gate
    }
}

/**
 * 一只手捏住面前的星 / 组名 / 卡片横条之后：手移超过约 2 cm 才变成拖动；被拖的东西跟手（放大跟手：东西离头 / 手离头，夹在 1–3 倍），
 * 离头限在约 0.5–2 m；松手停住、没有惯性。
 */
class StarFrontDrag(hand: V3, val objectStart: V3, head: V3) {
    var handStart: V3 = hand; private set
    val gain: Float = (objectStart.distance(head) / max(hand.distance(head), MIN_HAND_DISTANCE)).coerceIn(GAIN_MIN, GAIN_MAX)
    var isDragging = false; private set

    fun update(hand: V3, head: V3): V3? {
        if (!isDragging) {
            if ((hand - handStart).length() <= THRESHOLD) return null
            isDragging = true
            handStart = hand
        }
        return clamp(objectStart + (hand - handStart) * gain, head)
    }

    companion object {
        const val THRESHOLD = 0.02f
        const val DISTANCE_MIN = 0.5f
        const val DISTANCE_MAX = 2.0f
        const val GAIN_MIN = 1f
        const val GAIN_MAX = 3f
        const val MIN_HAND_DISTANCE = 0.15f
        const val FILTER_MIN_CUTOFF = 3f
        const val FILTER_BETA = 12f
        const val BRIGHTEN = 1.3f

        fun clamp(p: V3, head: V3): V3 {
            val v = p - head
            val d = v.length()
            if (d <= 1e-4f) return head + V3(0f, 0f, -DISTANCE_MIN)
            val c = d.coerceIn(DISTANCE_MIN, DISTANCE_MAX)
            return if (c == d) p else head + v / d * c
        }
    }
}

/**
 * 面前有拉过来的星、团或卡片时，它们所占的视角范围（外扩约 2°）是一块「挡板」：挡板里后方星海的星不出现注视高亮、捏不中。
 */
class StarFrontShield(boxes: List<StarAngularBox>, val head: V3, margin: Float = MARGIN) {
    val boxes: List<StarAngularBox> = boxes.map { it.expanded(margin) }
    val isEmpty get() = boxes.isEmpty()

    fun contains(direction: V3): Boolean {
        if (boxes.isEmpty() || direction.lengthSquared() <= 1e-10f) return false
        val a = StarFieldFront.azimuth(direction)
        val e = StarFieldFront.elevation(direction)
        return boxes.any { b ->
            if (e < b.elLo || e > b.elHi) return@any false
            val mid = (b.azLo + b.azHi) / 2
            var d = a - mid
            while (d > PI_F) d -= 2 * PI_F
            while (d < -PI_F) d += 2 * PI_F
            abs(d) <= (b.azHi - b.azLo) / 2
        }
    }

    fun covers(point: V3) = contains(point - head)

    fun nearest(direction: V3, things: List<Pair<StarPinchTarget, V3>>, limit: Float = PICK_LIMIT): StarPinchTarget? {
        val l = direction.length()
        if (l <= 1e-6f) return null
        val dir = direction / l
        var best: Pair<StarPinchTarget, Float>? = null
        for ((target, position) in things) {
            val v = position - head
            val d = v.length()
            if (d <= 0.05f) continue
            val angle = angleBetween(v / d, dir)
            if (angle <= limit && angle < (best?.second ?: Float.MAX_VALUE)) best = target to angle
        }
        return best?.first
    }

    companion object {
        const val MARGIN = 2 * DEG
        const val PICK_LIMIT = 2 * DEG
    }
}
