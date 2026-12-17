package com.fuan.notes.core.starfield

import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths

// 星图（2026-12 重写，docs/features/star-map.md）的图结构。对应 AVP FuanCore `StarFieldGraph.swift`，各自实现。

/** 一颗星 = 一篇笔记。时间是毫秒（frontmatter 的 `demo-created` / `demo-modified` 优先，VaultFiles 已处理）。 */
data class StarFieldNode(
    val path: String,
    val title: String,
    /** 顶层文件夹；根目录下的笔记为空字符串。决定颜色、按文件夹排布时的分片。 */
    val folder: String,
    /** 标签的第一级（`天文/恒星` → `天文`），去重、排序。按标签排布时的分片。 */
    val tagGroups: List<String>,
    val created: Long,
    val modified: Long,
    /** 入链 + 出链（按去重后的笔记对计）。 */
    val linkCount: Int,
)

/** 无向连线（a < b）。 */
data class StarPair(val a: Int, val b: Int) : Comparable<StarPair> {
    override fun compareTo(other: StarPair) = if (a == other.a) b.compareTo(other.b) else a.compareTo(other.a)

    companion object {
        fun of(x: Int, y: Int) = StarPair(minOf(x, y), maxOf(x, y))
    }
}

enum class StarReview { RANDOM, RECENT, EARLIEST }

/**
 * 星图的图：只含笔记；同一对笔记只有一条无向连线；自链接、悬空、指向画布 / 图片的不算。
 * 节点按路径排序，所以同一仓库每次编号相同。
 */
class StarFieldGraph(val nodes: List<StarFieldNode>, links: Collection<StarPair>) {
    val links: List<StarPair> = links.map { StarPair.of(it.a, it.b) }.toSet().sorted()
    val indexOf: Map<String, Int> = nodes.withIndex().associate { (i, n) -> n.path to i }
    val neighbors: List<List<Int>>

    init {
        val lists = List(nodes.size) { sortedSetOf<Int>() }
        for (l in this.links) {
            if (l.a == l.b) continue
            lists[l.a].add(l.b)
            lists[l.b].add(l.a)
        }
        neighbors = lists.map { it.toList() }
    }

    val count: Int get() = nodes.size
    fun isDust(i: Int) = neighbors[i].isEmpty()

    /** 仅在点击时选取。正文编辑不会重建星图，时间和路径有效性以当前仓库为准。 */
    fun reviewTarget(mode: StarReview, index: VaultIndex, selected: String?, anchored: List<String>): Int? {
        val notes = nodes.mapNotNull { index.notes[it.path] }
        val target = when (mode) {
            StarReview.RANDOM -> notes.filter { it.path != selected && it.path !in anchored }
                .randomOrNull() ?: notes.randomOrNull()
            StarReview.RECENT -> notes.maxByOrNull { it.file.modified }
            StarReview.EARLIEST -> notes.minByOrNull { it.file.created }
        }
        return target?.let { indexOf[it.path] }
    }

    /** 结构相同（同样的笔记、同样的连线、同样的标签第一级）：只改正文不触发星图更新。 */
    fun sameShape(other: StarFieldGraph): Boolean =
        links == other.links && nodes.map { it.path } == other.nodes.map { it.path } &&
            nodes.map { it.tagGroups } == other.nodes.map { it.tagGroups }

    companion object {
        /** 标签的第一级：去掉开头的 `#`，取第一个 `/` 之前。 */
        fun tagGroup(tag: String): String {
            val t = tag.trimStart('#')
            return t.split('/').firstOrNull { it.isNotEmpty() } ?: t
        }

        fun build(index: VaultIndex): StarFieldGraph {
            val paths = index.notes.keys.sorted()
            val position = paths.withIndex().associate { (i, p) -> p to i }
            val pairs = HashSet<StarPair>()
            for ((i, path) in paths.withIndex()) {
                for (link in index.outLinks(path)) {
                    val target = link.targetPath ?: continue
                    if (FileKind.of(target) != FileKind.NOTE) continue
                    val j = position[target] ?: continue
                    if (j == i) continue
                    pairs += StarPair.of(i, j)
                }
            }
            val degree = IntArray(paths.size)
            for (p in pairs) { degree[p.a]++; degree[p.b]++ }
            val nodes = paths.mapIndexed { i, path ->
                val entry = index.notes[path]
                val slash = path.indexOf('/')
                val groups = entry?.parsed?.tags.orEmpty().map(::tagGroup).filter { it.isNotEmpty() }.toSortedSet().toList()
                StarFieldNode(
                    path = path,
                    title = VaultPaths.title(path),
                    folder = if (slash >= 0) path.substring(0, slash) else "",
                    tagGroups = groups,
                    created = entry?.file?.created ?: 0L,
                    modified = entry?.file?.modified ?: 0L,
                    linkCount = degree[i],
                )
            }
            return StarFieldGraph(nodes, pairs)
        }
    }
}

/** 路径哈希（FNV-1a 64 位，无符号乘法回绕、逻辑右移）：布局里唯一的随机来源，同一仓库多次进入结果一致。与 AVP 同一算法。 */
object StarFieldHash {
    private const val OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    private const val PRIME = 0x00000100000001b3L
    private const val MIX = -0x00ae502812aa7333L // 0xff51afd7ed558ccd
    private const val GOLDEN = -0x61c8864680b583ebL // 0x9E3779B97F4A7C15

    fun hash(s: String, salt: Long = 0L): Long {
        var h = OFFSET xor salt
        for (b in s.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xFF)
            h *= PRIME
        }
        h = h xor (h ushr 33); h *= MIX; h = h xor (h ushr 33)
        return h
    }

    /** 0…1 的确定性随机数；`k` 区分同一路径的不同用途。 */
    fun unit(s: String, k: Long): Float = (hash(s, k * GOLDEN) ushr 40).toFloat() / (1 shl 24).toFloat()
}
