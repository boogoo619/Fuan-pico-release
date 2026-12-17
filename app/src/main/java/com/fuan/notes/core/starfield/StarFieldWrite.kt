package com.fuan.notes.core.starfield

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

// 星图 AI 的「写」类界面的摆放与时间线（star-map-ai.md 第 7、8 节；visionOS `StarFieldFront.previewFrame`、
// `StarFieldCards.setPreview / dimBlocking / openMakingRoom`、`StarFieldTagFloats`）。纯逻辑，坐标是 Stage 坐标（米）。

object StarFieldWrite {
    /** 预览卡比信息卡近（约 1 m，在引路光后面）、中心略高于眼睛（下沿让开引路光）。 */
    const val PREVIEW_DISTANCE = 1.0f
    const val PREVIEW_RAISE = 0.03f
    /** 预览时淡出重叠的卡片；新星诞生时挡在「眼睛 → 新星」视线上的卡淡到 20%。 */
    const val BEHIND_PREVIEW_OPACITY = 0f
    const val DIM_OPACITY = 0.2f
    /** 「眼睛 → 新星」视线的挡板半宽。 */
    const val BIRTH_KEEPOUT_HALF = 4 * DEG
    /** 新笔记的卡找空位只在正前方 ±45° 以内；找不到才放在预览卡原位、把旧卡往两侧让开。 */
    const val NEW_CARD_WITHIN = 45 * DEG

    /** 新星诞生的时间线（秒）：预览卡收起 0.3 → 挡视线的卡淡下 0.3 → 新星淡入 0.4、连线长出 0.6 → 卡片恢复 0.3 → 阅读卡展开。 */
    const val PREVIEW_CLOSE = 0.3
    const val DIM_IN = 0.3
    const val BIRTH_FADE = 0.4
    const val LINK_GROW = 0.6
    const val UNDIM = 0.3
    const val NEW_CARD = 0.35

    /** 预览卡叠在已有卡片前方。优先避让星珠，周围太挤时回到中央，保证确认键容易触及。 */
    fun previewFrame(head: V3, forward: V3, keepouts: List<StarAngularBox> = emptyList()): StarFieldCardFrame {
        val a0 = StarFieldCardLayout.azimuth(forward)
        val size = StarFieldCardSize.READING
        fun frame(o: Float): StarFieldCardFrame {
            val d = StarFieldCardLayout.direction(a0 + o)
            return StarFieldCardFrame(V3(head.x, head.y + PREVIEW_RAISE, head.z) + d * PREVIEW_DISTANCE, atan2(-d.x, -d.z), size.width, size.height)
        }
        val o = StarFieldFront.clearOffset(keepouts) { listOf(StarFieldCardLayout.box(frame(it), head)) }
        return frame(if (abs(o) <= 22 * DEG) o else 0f)
    }

    /** 「已存为画布 / 已加入」小卡（canvas-ai.md 第 6 节）：预览卡的临时锚点，拉近到 0.85 倍（约 0.85 m）、中心略低于眼睛。 */
    const val NOTICE_PULL = 0.85f
    const val NOTICE_DROP = 0.08f
    /** 小卡的大小（米）：AVP 460 pt 宽（× 1/1360 m）。 */
    const val NOTICE_WIDTH = 460f / 1360f
    const val NOTICE_HEIGHT = 160f / 1360f

    fun noticeFrame(head: V3, forward: V3, keepouts: List<StarAngularBox> = emptyList()): StarFieldCardFrame {
        val f = previewFrame(head, forward, keepouts)
        val c = head + (f.center - head) * NOTICE_PULL
        return f.copy(center = V3(c.x, head.y - NOTICE_DROP, c.z), width = NOTICE_WIDTH, height = NOTICE_HEIGHT)
    }

    /** 预览结束后，原位恢复这些被遮挡的卡片。 */
    fun behindPreview(cards: List<StarFieldCardDeck.Card>, preview: StarFieldCardFrame, head: V3): Set<String> {
        val b = StarFieldCardLayout.box(preview, head)
        return cards.filter { StarFieldCardLayout.box(it.frame, head).overlaps(b) }.map { it.path }.toSet()
    }

    /** 挡在「眼睛 → point」视线上的卡（淡到 20%）。 */
    fun blocking(cards: List<StarFieldCardDeck.Card>, point: V3, head: V3): Set<String> {
        val keep = StarFieldFront.keepout(head, point, BIRTH_KEEPOUT_HALF)
        return cards.filter { StarFieldCardLayout.box(it.frame, head).overlaps(keep) }.map { it.path }.toSet()
    }

    /** 一张卡此刻的不透明度倍数：诞生时挡视线 > 被预览卡挡住 > 正常。 */
    fun cardOpacity(path: String, dimmed: Set<String>, behindPreview: Set<String>): Float = when (path) {
        in dimmed -> DIM_OPACITY
        in behindPreview -> BEHIND_PREVIEW_OPACITY
        else -> 1f
    }
}

/** 标签名浮出（每颗被改的星旁小字）：0.15 秒淡入、停一会、0.3 秒淡出，全程 1.1 秒，同时轻轻上浮 2 cm（减弱动态效果时不浮）。 */
object StarTagFloat {
    const val DURATION = 1.1
    const val FADE_IN = 0.15
    const val FADE_OUT = 0.3
    const val RISE = 0.02f

    /** 浮在星的右上方约 1.2°（按距离保持视角不变）。 */
    fun anchor(star: V3, head: V3): V3 {
        val v = star - head
        val d = max(v.length(), 0.3f)
        val dir = v / d
        var right = dir.cross(V3.UP)
        right = if (right.lengthSquared() < 1e-8f) V3(1f, 0f, 0f) else right.normalized()
        return star + (right * 0.7f + V3(0f, 0.6f, 0f)) * (d * 0.02f)
    }

    fun opacity(t: Double): Float = when {
        t < 0 || t >= DURATION -> 0f
        t < FADE_IN -> (t / FADE_IN).toFloat()
        t > DURATION - FADE_OUT -> ((DURATION - t) / FADE_OUT).toFloat()
        else -> 1f
    }

    fun rise(t: Double, reduceMotion: Boolean): Float = if (reduceMotion) 0f else (t / DURATION).coerceIn(0.0, 1.0).toFloat() * RISE

    /** 浮出的文字：加的标签 `#a`，去掉的 `−#b`，空格隔开。 */
    fun label(add: List<String>, remove: List<String>): String = (add.map { "#$it" } + remove.map { "−#$it" }).joinToString(" ")
}

/**
 * 新笔记的卡（合成后）：按普通新卡规则在正前方 ±45° 内找空位；实在没有好位置，放在预览卡原来的位置，
 * 挡住它的旧卡往各自那一侧让开（由近到远，直到不挡新卡、也不挡已经让好的卡）。返回被挪动的卡。
 */
fun StarFieldCardDeck.openMakingRoom(
    path: String, size: StarFieldCardSize, head: V3, forward: V3,
    keepouts: List<StarAngularBox> = emptyList(), fallback: StarFieldCardFrame,
    within: Float = StarFieldWrite.NEW_CARD_WITHIN,
): List<String> {
    if (contains(path)) { open(path, size, head, forward, keepouts); return emptyList() }
    StarFieldCardLayout.placeWithin(size, head, forward, cards.map { it.frame }, keepouts, within)?.let { f ->
        replaceAll(cards + StarFieldCardDeck.Card(path, size, f))
        return emptyList()
    }
    val f = fallback.copy(width = size.width, height = size.height)
    val center = StarFieldCardLayout.azimuth(f.center - head)
    fun rel(c: StarFieldCardDeck.Card): Float {
        var d = StarFieldCardLayout.azimuth(c.frame.center - head) - center
        while (d > PI_F) d -= 2 * PI_F
        while (d < -PI_F) d += 2 * PI_F
        return d
    }
    val placed = mutableListOf(f)
    val moved = ArrayList<String>()
    val next = cards.toMutableList()
    for (i in next.indices.sortedBy { abs(rel(next[it])) }) {
        var g = next[i].frame
        if (placed.none { StarFieldCardLayout.overlaps(g, it, head) }) { placed += g; continue }
        val sign = if (rel(next[i]) >= 0) 1f else -1f
        val v = g.center - head
        val dist = max(sqrt(v.x * v.x + v.z * v.z), 0.3f)
        var a = StarFieldCardLayout.azimuth(v)
        for (step in 0 until 90) {
            a += sign * StarFieldFront.STEP
            val d = StarFieldCardLayout.direction(a)
            g = g.copy(center = V3(head.x, g.center.y, head.z) + d * dist, yaw = atan2(-d.x, -d.z))
            if (placed.none { StarFieldCardLayout.overlaps(g, it, head) }) break
        }
        next[i] = next[i].copy(frame = g)
        placed += g
        moved += next[i].path
    }
    replaceAll(next + StarFieldCardDeck.Card(path, size, f))
    return moved
}
