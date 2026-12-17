package com.fuan.notes.core.ai

/**
 * 相关度 → 亮度、是否自动飞到面前（star-map-ai.md 第 5 节）。
 * 基于 198 篇演示库校准：点亮线 0.7、自动 focus 线 0.85 且领先次高 0.05、整理分堆线 0.5。
 */
data class RelevanceTuning(
    /** 低于这条线视为不相关，和其余星一样压暗。 */
    val threshold: Double = 0.7,
    /** 最高一篇至少这么高，才自动 focus。 */
    val focusMin: Double = 0.85,
    /** 最高一篇比第二名至少高这么多，才自动 focus。 */
    val focusMargin: Double = 0.05,
    /** 相关的星亮度区间（本批最大值恒为 maxLevel）。 */
    val minLevel: Double = 0.45,
    val maxLevel: Double = 1.0,
    /** 不相关的星压暗到的亮度（只给星图参考，`highlight` 里不列出它们）。 */
    val dimLevel: Double = 0.25,
    /** 整理（分堆）时送去归类的最低相关度：比点亮线宽，归为「其他」的再由归类筛掉。 */
    val groupMin: Double = 0.5,
) {
    companion object {
        val STANDARD = RelevanceTuning()
    }
}

data class ScoredNote(val path: String, val relevance: Double)

/** 按相关度降序、同分按路径升序（与 visionOS 的排序一致，结果可复现）。 */
internal val SCORE_ORDER: Comparator<ScoredNote> = compareByDescending<ScoredNote> { it.relevance }.thenBy { it.path }

object RelevanceMapping {
    /** ≥ 阈值的按本批最大值相对映射到 [minLevel, maxLevel]，最亮的恒为 maxLevel；按亮度降序。返回空即「没有找到」。 */
    fun levels(scores: List<ScoredNote>, t: RelevanceTuning = RelevanceTuning.STANDARD): List<HighlightItem> {
        val lit = scores.filter { it.relevance >= t.threshold }
        val top = lit.maxOfOrNull { it.relevance } ?: return emptyList()
        val span = top - t.threshold
        return lit.map { s ->
            val x = if (span > 1e-9) (s.relevance - t.threshold) / span else 1.0
            HighlightItem(s.path, t.minLevel + (t.maxLevel - t.minLevel) * x.coerceIn(0.0, 1.0))
        }.sortedWith(compareByDescending<HighlightItem> { it.level }.thenBy { it.path })
    }

    /** 只有最高一篇 ≥ focusMin 且比第二名（不论是否过阈值）高 focusMargin 以上，才自动 focus。 */
    fun autoFocus(scores: List<ScoredNote>, t: RelevanceTuning = RelevanceTuning.STANDARD): String? {
        val sorted = scores.sortedByDescending { it.relevance }
        val first = sorted.firstOrNull() ?: return null
        if (first.relevance < t.focusMin) return null
        val second = sorted.getOrNull(1)?.relevance ?: 0.0
        return if (first.relevance - second >= t.focusMargin - 1e-9) first.path else null
    }

    fun notFound(scores: List<ScoredNote>, t: RelevanceTuning = RelevanceTuning.STANDARD): Boolean =
        scores.none { it.relevance >= t.threshold }

    /** 同一路径出现多次（同一轮多个搜索）时取最高。 */
    fun mergeMax(lists: List<List<ScoredNote>>): List<ScoredNote> {
        val best = LinkedHashMap<String, Double>()
        for (s in lists.flatten()) best[s.path] = maxOf(best[s.path] ?: 0.0, s.relevance)
        return best.map { ScoredNote(it.key, it.value) }.sortedWith(SCORE_ORDER)
    }
}
