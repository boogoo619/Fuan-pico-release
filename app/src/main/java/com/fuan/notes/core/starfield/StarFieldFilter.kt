package com.fuan.notes.core.starfield

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 星图三态筛选：星座（文件夹）、标签（一级标签或无标签）、时间游标（0f 最旧 .. 1f 最新）。 */
sealed interface StarFieldFilter {
    data class Folder(val folder: String) : StarFieldFilter
    data class Tag(val tagGroup: String) : StarFieldFilter // 无标签用 StarFieldLayout.UNTAGGED
    data class TimeCursor(val progress: Float) : StarFieldFilter // 0f(最旧)..1f(最新)
}

data class StarTagOption(val key: String, val label: String, val count: Int)

/** 三态筛选的纯数学逻辑：选项列表、命中下标、目标方位角与时间格式化。 */
object StarFieldFilterMath {
    private const val TIME_WINDOW = 0.12f
    private const val DAY_MILLIS = 86_400_000L

    fun folderOptions(graph: StarFieldGraph): List<String> =
        graph.nodes.mapNotNull { it.folder.takeIf(String::isNotEmpty) }.toSortedSet().toList()

    fun tagOptions(graph: StarFieldGraph): List<StarTagOption> {
        val counts = HashMap<String, Int>()
        var untaggedCount = 0
        for (node in graph.nodes) {
            if (node.tagGroups.isEmpty()) {
                untaggedCount++
            } else {
                for (tag in node.tagGroups.distinct()) {
                    counts[tag] = (counts[tag] ?: 0) + 1
                }
            }
        }
        val sorted = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { StarTagOption(key = it.key, label = it.key, count = it.value) }
        return if (untaggedCount > 0) {
            sorted + StarTagOption(key = StarFieldLayout.UNTAGGED, label = "无标签", count = untaggedCount)
        } else {
            sorted
        }
    }

    fun matchingIndices(graph: StarFieldGraph, filter: StarFieldFilter): Set<Int> = when (filter) {
        is StarFieldFilter.Folder -> graph.nodes.indices.filterTo(HashSet()) {
            graph.nodes[it].folder == filter.folder
        }
        is StarFieldFilter.Tag -> if (filter.tagGroup == StarFieldLayout.UNTAGGED) {
            graph.nodes.indices.filterTo(HashSet()) { graph.nodes[it].tagGroups.isEmpty() }
        } else {
            graph.nodes.indices.filterTo(HashSet()) { filter.tagGroup in graph.nodes[it].tagGroups }
        }
        is StarFieldFilter.TimeCursor -> {
            if (graph.count == 0) emptySet()
            else {
                val p = filter.progress.coerceIn(0f, 1f)
                val halfSpan = max(timeHalfSpan(graph.count), 1f)
                val axis = StarFieldLayout.TimeAxis(graph.nodes.map { it.created }, halfSpan)
                val scored = graph.nodes.indices.map { i ->
                    i to abs(axis.progress(graph.nodes[i].created) - p)
                }
                val within = scored.filter { it.second <= TIME_WINDOW }.mapTo(HashSet()) { it.first }
                if (within.isNotEmpty()) {
                    within
                } else {
                    scored.sortedWith(compareBy<Pair<Int, Float>> { it.second }.thenBy { it.first })
                        .take(3)
                        .mapTo(HashSet()) { it.first }
                }
            }
        }
    }

    fun targetAzimuth(graph: StarFieldGraph, positions: List<V3>, filter: StarFieldFilter): Float? = when (filter) {
        is StarFieldFilter.Folder, is StarFieldFilter.Tag -> {
            val matched = matchingIndices(graph, filter)
            val pts = matched.mapNotNull { positions.getOrNull(it) }
            if (pts.isEmpty()) null
            else {
                val centroid = pts.fold(V3.ZERO) { acc, p -> acc + p } / pts.size.toFloat()
                StarFieldLayout.azimuth(centroid)
            }
        }
        is StarFieldFilter.TimeCursor -> {
            if (graph.count == 0) null
            else {
                val halfSpan = timeHalfSpan(graph.count)
                halfSpan * (1f - 2f * filter.progress.coerceIn(0f, 1f))
            }
        }
    }

    fun timeBounds(graph: StarFieldGraph): Pair<Long, Long>? {
        if (graph.count < 2) return null
        var minT = Long.MAX_VALUE
        var maxT = Long.MIN_VALUE
        for (node in graph.nodes) {
            if (node.created < minT) minT = node.created
            if (node.created > maxT) maxT = node.created
        }
        return if (minT < maxT) minT to maxT else null
    }

    fun formatDate(millis: Long, spanDays: Long): String {
        val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
        return if (spanDays >= 60L) {
            "%04d.%02d".format(date.year, date.monthValue)
        } else {
            "%02d.%02d".format(date.monthValue, date.dayOfMonth)
        }
    }

    fun cursorLabel(graph: StarFieldGraph, progress: Float): String {
        val bounds = timeBounds(graph)
            ?: return graph.nodes.firstOrNull()?.let { formatDate(it.created, 0L) } ?: ""
        val (minT, maxT) = bounds
        val spanDays = (maxT - minT) / DAY_MILLIS
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f) return formatDate(minT, spanDays)
        if (p >= 1f) return formatDate(maxT, spanDays)

        val times = graph.nodes.map { it.created }.toSortedSet().toLongArray()
        val acc = DoubleArray(times.size)
        for (i in 1 until times.size) {
            val gapSec = (times[i] - times[i - 1]) / 1000.0
            acc[i] = acc[i - 1] + if (gapSec <= StarFieldLayout.TimeAxis.GAP_CAP) {
                gapSec
            } else {
                StarFieldLayout.TimeAxis.GAP_CAP + (gapSec - StarFieldLayout.TimeAxis.GAP_CAP) * StarFieldLayout.TimeAxis.GAP_TAIL
            }
        }
        val total = acc.last()
        if (total <= 0.0) return formatDate(minT, spanDays)
        val target = p.toDouble() * total
        var idx = 0
        while (idx + 1 < acc.size && acc[idx + 1] < target) idx++
        if (idx + 1 >= times.size) return formatDate(maxT, spanDays)
        val seg = acc[idx + 1] - acc[idx]
        val f = if (seg > 0.0) ((target - acc[idx]) / seg).coerceIn(0.0, 1.0) else 0.0
        val millis = times[idx] + ((times[idx + 1] - times[idx]) * f).toLong()
        return formatDate(millis, spanDays)
    }

    private fun timeHalfSpan(count: Int): Float =
        min(StarFieldLayout.Params().azimuthHalf, max(0, count - 1) * 9f * DEG)
}
