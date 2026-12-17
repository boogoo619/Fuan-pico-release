package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.NoteEntry
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlin.math.ln
import kotlin.math.max

/** 读类工具的本地部分：关键词全文检索取候选、结构化筛选、读正文、把大模型给的路径校正成仓库里的笔记。 */
object NoteSearch {
    const val CANDIDATE_LIMIT = 20
    const val FILTER_LIMIT = 30
    const val READ_LIMIT = 3_000
    private const val DAY_MILLIS = 86_400_000.0

    data class Candidate(
        val path: String,
        val score: Double,
        /** 命中的关键词或筛选条件（给大模型的 reason 用）；只靠双链进来的标「←链出者标题」。 */
        val matched: List<String>,
    )

    data class NoteFilter(
        val folder: String? = null,
        val tag: String? = null,
        val updatedWithinDays: Double? = null,
        val linkedTo: String? = null,
        val untagged: Boolean = false,
        val excludeOnboarding: Boolean = false,
    ) {
        val isEmpty: Boolean
            get() = folder == null && tag == null && updatedWithinDays == null && linkedTo == null && !untagged && !excludeOnboarding

        companion object {
            val EMPTY = NoteFilter()

            fun fromArgs(args: JObject): NoteFilter {
                val rawFolder = args["folder"].str
                val folder = if (rawFolder != null) {
                    val t = rawFolder.trim()
                    if (t.isEmpty() || t == "/" || t == "根目录") "/" else t.trim('/')
                } else null
                val tag = args["tag"].str?.trim()?.trimStart('#')?.ifEmpty { null }
                val days = args["updated_within_days"].num?.takeIf { it > 0.0 }
                val linkedTo = args["linked_to"].str?.trim()?.ifEmpty { null }
                val untagged = (args["untagged"] as? Boolean) == true
                return NoteFilter(folder, tag, days, linkedTo, untagged)
            }
        }
    }

    sealed class FilterResult {
        data class Ok(val paths: Set<String>, val reasons: List<String>) : FilterResult()
        data class Error(val message: String) : FilterResult()
    }

    private val ORDER = compareByDescending<Candidate> { it.score }.thenBy { it.path }

    /** 按结构化元数据与双链关系筛选笔记。 */
    fun applyFilter(filter: NoteFilter, index: VaultIndex, nowMillis: Long = System.currentTimeMillis()): FilterResult {
        val reasons = mutableListOf<String>()
        var paths: Set<String> = index.notes.keys
        filter.linkedTo?.let { raw ->
            val target = NotePathResolver.resolve(raw, index) ?: return FilterResult.Error("找不到要查关联的笔记：$raw")
            val linked = LinkedHashSet<String>()
            for (l in index.outLinks(target)) l.targetPath?.let { if (it != target && index.notes.containsKey(it)) linked += it }
            for (b in index.backlinks(target)) if (b.sourcePath != target && index.notes.containsKey(b.sourcePath)) linked += b.sourcePath
            paths = linked
            reasons += "关联：《${VaultPaths.title(target)}》"
        }
        filter.folder?.let { rawFolder ->
            val f = if (rawFolder.trim().let { it.isEmpty() || it == "/" || it == "根目录" }) "/" else rawFolder.trim().trim('/')
            if (f == "/") {
                paths = paths.filterTo(LinkedHashSet()) { VaultPaths.parent(it).isEmpty() }
                reasons += "文件夹：根目录"
            } else {
                fun inFolder(path: String, dir: String): Boolean {
                    val parent = VaultPaths.parent(path)
                    return parent.equals(dir, ignoreCase = true) || parent.startsWith("$dir/", ignoreCase = true)
                }
                var hits = paths.filterTo(LinkedHashSet()) { inFolder(it, f) }
                if (hits.isEmpty()) {
                    val byLeaf = index.folders.filter { it.isNotEmpty() && it.substringAfterLast('/').equals(f, ignoreCase = true) }
                    if (byLeaf.size == 1) {
                        val resolvedDir = byLeaf[0]
                        hits = paths.filterTo(LinkedHashSet()) { inFolder(it, resolvedDir) }
                        reasons += "文件夹：$resolvedDir"
                    } else {
                        reasons += "文件夹：$f"
                    }
                } else {
                    reasons += "文件夹：$f"
                }
                paths = hits
            }
        }
        filter.tag?.let { rawTag ->
            val t = rawTag.trim().trimStart('#')
            if (t.isNotEmpty()) {
                paths = paths.filterTo(LinkedHashSet()) { p ->
                    index.notes[p]?.parsed?.tags?.any { it.trimStart('#').equals(t, ignoreCase = true) } == true
                }
                reasons += "标签：#$t"
            }
        }
        if (filter.untagged) {
            paths = paths.filterTo(LinkedHashSet()) { p -> index.notes[p]?.parsed?.tags?.isEmpty() == true }
            reasons += "无标签"
        }
        filter.updatedWithinDays?.let { days ->
            val cutoff = nowMillis - (days * DAY_MILLIS).toLong()
            paths = paths.filterTo(LinkedHashSet()) { p -> (index.notes[p]?.file?.modified ?: Long.MIN_VALUE) >= cutoff }
            val dStr = if (days % 1.0 == 0.0) days.toLong().toString() else days.toString()
            reasons += "最近 $dStr 天内修改"
        }
        if (filter.excludeOnboarding) {
            paths = paths.filterTo(LinkedHashSet()) { !OnboardingNotes.isOnboarding(it) }
        }
        return FilterResult.Ok(paths, reasons)
    }

    /**
     * 每个关键词按子串匹配标题、正文、标签（不区分大小写，中文不分词），合并后取前 [limit] 篇。
     * 打分：关键词按稀有程度加权（越少笔记含它越重要），标题命中 > 标签命中 > 正文命中。
     * 支持可选 [filter]：纯筛选（[keywords] 为空）时按修改时间倒序取前 [limit] 篇；组合时先按筛选收窄候选再打分。
     */
    fun candidates(
        keywords: List<String>,
        index: VaultIndex,
        limit: Int = CANDIDATE_LIMIT,
        filter: NoteFilter = NoteFilter.EMPTY,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<Candidate> {
        val keys = keywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSortedSet().toList()
        val filtered = if (filter.isEmpty) null else when (val r = applyFilter(filter, index, nowMillis)) {
            is FilterResult.Error -> return emptyList()
            is FilterResult.Ok -> r
        }
        if (keys.isEmpty()) {
            val allowed = filtered ?: return emptyList()
            return allowed.paths
                .sortedWith(compareByDescending<String> { index.notes[it]?.file?.modified ?: Long.MIN_VALUE }.thenBy { it })
                .take(limit)
                .map { Candidate(it, 1.0, allowed.reasons) }
        }
        val allowedPaths = filtered?.paths
        class Doc(val path: String, val title: String, val tags: String, val body: String)
        val sourceNotes = (allowedPaths?.mapNotNull { index.notes[it] } ?: index.notes.values)
            .let { notes -> if (filter.excludeOnboarding) notes.filter { !OnboardingNotes.isOnboarding(it.path) } else notes }
        val docs = sourceNotes.map { n ->
            Doc(n.path, n.title.lowercase(), n.parsed.tags.joinToString(" ").lowercase(), body(n).lowercase())
        }
        val total = max(docs.size, 1).toDouble()
        val df = keys.associateWith { k -> docs.count { it.title.contains(k) || it.tags.contains(k) || it.body.contains(k) } }
        val out = mutableListOf<Candidate>()
        for (d in docs) {
            var score = 0.0
            val matched = mutableListOf<String>()
            for (k in keys) {
                val inTitle = d.title.contains(k)
                val inTags = d.tags.contains(k)
                val occ = occurrences(k, d.body)
                if (!inTitle && !inTags && occ == 0) continue
                val idf = ln(1 + total / max(df[k] ?: 1, 1))
                var s = 0.0
                if (inTitle) s += 3
                if (inTags) s += 1.5
                if (occ > 0) s += 1 + ln(occ.toDouble()) * 0.5
                score += idf * s
                matched += k
            }
            if (score > 0) out += Candidate(d.path, score, matched)
        }
        out.sortWith(ORDER)
        val boosted = linkBoosted(out, index, excludeOnboarding = filter.excludeOnboarding)
        val finalList = if (allowedPaths != null) boosted.filter { it.path in allowedPaths } else boosted
        return finalList.take(limit)
    }

    /**
     * 双链邻居加分：关键词得分最高的几篇（常是 MOC、索引页）链出去的笔记，加上链出者得分的一部分。
     * 只改排序、不突破 20 篇上限；让「猎户座」「冬季星空 MOC」带出没有直接命中关键词的《参宿四》。
     * 加分只决定能否进候选：进来后照样逐篇过 Jev，亮度只看 Jev 相关度。
     */
    internal const val LINK_SOURCES = 5
    internal const val LINK_WEIGHT = 0.5

    internal fun linkBoosted(
        ranked: List<Candidate>,
        index: VaultIndex,
        excludeOnboarding: Boolean = false,
    ): List<Candidate> {
        val byPath = LinkedHashMap<String, Candidate>()
        ranked.forEach { byPath[it.path] = it }
        for (src in ranked.take(LINK_SOURCES)) {
            val targets = index.outLinks(src.path).mapNotNull { it.targetPath }
                .filter { index.notes.containsKey(it) && it != src.path && (!excludeOnboarding || !OnboardingNotes.isOnboarding(it)) }
                .toSet()
            for (t in targets) {
                val c = byPath[t] ?: Candidate(t, 0.0, emptyList())
                byPath[t] = c.copy(score = c.score + src.score * LINK_WEIGHT, matched = c.matched + "←${VaultPaths.title(src.path)}")
            }
        }
        return byPath.values.sortedWith(ORDER)
    }

    internal fun occurrences(k: String, s: String): Int {
        if (k.isEmpty()) return 0
        var n = 0
        var from = 0
        while (true) {
            val at = s.indexOf(k, from)
            if (at < 0) break
            n++
            from = at + k.length
            if (n >= 50) break
        }
        return n
    }

    /** 正文（去掉 frontmatter）。 */
    fun body(note: NoteEntry): String = note.text.substring(note.parsed.frontmatter?.end ?: 0)

    /** 单篇截断到约 3,000 字（按码点，不切开代理对），截断时末尾标「…（已截断）」。 */
    fun truncated(s: String, limit: Int = READ_LIMIT): String =
        if (s.codePointLength <= limit) s else s.takeCodePoints(limit) + "…（已截断）"
}

/** 大模型给的路径常常不带 `.md`、只给标题或带了前导 `/`：按仓库索引校正，找不到返回 null（工具结果里报错，不抛异常）。 */
object NotePathResolver {
    fun resolve(raw: String, index: VaultIndex): String? {
        var s = raw.trim()
        if (s.startsWith("[[") && s.endsWith("]]")) s = s.substring(2, s.length - 2)
        s = s.trimStart('/')
        if (s.isEmpty()) return null
        if (index.notes.containsKey(s)) return s
        if (index.notes.containsKey("$s.md")) return "$s.md"
        index.resolve(s)?.let { if (index.notes.containsKey(it)) return it }
        val lower = s.lowercase()
        return index.notes.keys.filter { VaultPaths.title(it).lowercase() == lower }.minOrNull()
    }

    /** 批量校正；返回 (找到的，找不到的原文)。去重并保持顺序。 */
    fun resolveAll(raws: List<String>, index: VaultIndex): Pair<List<String>, List<String>> {
        val found = LinkedHashSet<String>()
        val missing = mutableListOf<String>()
        for (r in raws) {
            val p = resolve(r, index)
            if (p != null) found += p else missing += r
        }
        return found.toList() to missing
    }
}
