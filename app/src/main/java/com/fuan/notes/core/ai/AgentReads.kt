package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * 星图与画布共用的「读」类工具（visionOS `AgentReads`）：search_notes、read_notes 的执行，
 * 引用上一步结果（from_results）的解析，以及对一批输入逐个归类。两边只是参数与回复的包装不同。
 */
internal class AgentReads(
    val index: VaultIndex,
    private val judge: NoteJudge,
    private val tuning: AgentTuning,
    private val events: AgentEventHub,
    val book: ResultBook,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val excludeOnboarding: Boolean = false,
) {
    /** search_notes：返回 (回复, 按相关度排序的结果)。网络失败时回复里带 `_fatal`。 */
    suspend fun search(args: JObject, collector: SearchCollector): Pair<JObject, List<ScoredNote>> {
        val keywords = (args["keywords"].strings ?: emptyList()).map { it.trim() }.filter { it.isNotEmpty() }
        val rawFilter = NoteSearch.NoteFilter.fromArgs(args)
        val filter = rawFilter.copy(excludeOnboarding = rawFilter.excludeOnboarding || excludeOnboarding)
        val intent = args["intent"].str ?: keywords.joinToString(" ").ifEmpty { "按条件筛选笔记" }
        if (keywords.isEmpty() && rawFilter.isEmpty) {
            return jobj("error" to "请至少提供 keywords 或筛选条件（folder/tag/updated_within_days/linked_to/untagged）") to emptyList()
        }
        val now = nowMillis()
        if (!filter.isEmpty) {
            val check = NoteSearch.applyFilter(filter, index, now)
            if (check is NoteSearch.FilterResult.Error) return jobj("error" to check.message) to emptyList()
        }
        // 纯筛选快速通道：跳过 Jev，直接精确命中并按修改时间倒序返回
        if (keywords.isEmpty()) {
            val cands = NoteSearch.candidates(emptyList(), index, limit = NoteSearch.FILTER_LIMIT, filter = filter, nowMillis = now)
            events.emit(AgentEvent.SearchStarted(cands.map { it.path }))
            if (cands.isEmpty()) {
                return jobj("intent" to intent, "results" to emptyList<Any?>(), "note" to "没有符合筛选条件的笔记") to emptyList()
            }
            val list = cands.map { ScoredNote(it.path, 1.0) }
            list.forEach { collector.add(it) }
            val byPath = cands.associateBy { it.path }
            val items = list.map { s ->
                jobj(
                    "path" to s.path,
                    "title" to VaultPaths.title(s.path),
                    "relevance" to 1.0,
                    "related" to true,
                    "reason" to "筛选：" + (byPath[s.path]?.matched?.joinToString("、") ?: ""),
                )
            }
            val resultId = book.add(ResultBook.Entry.Search(list))
            val note = "共找到 ${list.size} 篇符合筛选条件的笔记（已点亮，跳过语义打分）"
            return jobj("result_id" to resultId, "intent" to intent, "results" to items, "note" to note) to list
        }

        val cands = NoteSearch.candidates(keywords, index, filter = filter, nowMillis = now)
        events.emit(AgentEvent.SearchStarted(cands.map { it.path }))
        if (cands.isEmpty()) {
            return jobj("intent" to intent, "results" to emptyList<Any?>(), "note" to "没有任何笔记包含这些关键词，可以换一组关键词再搜") to emptyList()
        }
        val results = coroutineScope {
            cands.mapNotNull { c ->
                val note = index.notes[c.path] ?: return@mapNotNull null
                val input = JudgeInput(note)
                async {
                    val r = catching { judge.relevance(input, intent) }
                    r.getOrNull()?.let { collector.add(ScoredNote(c.path, it)) }
                    c.path to r
                }
            }.awaitAll()
        }
        val scores = results.mapNotNull { (p, r) -> r.getOrNull()?.let { ScoredNote(p, it) } }
        if (scores.isEmpty()) {
            val e = results.firstNotNullOfOrNull { it.second.exceptionOrNull() }
            if (e != null) return jobj("error" to "相关度判断失败", "_fatal" to if (e == AgentError.Timeout) "timeout" else "jev") to emptyList()
        }
        val byPath = cands.associateBy { it.path }
        val list = scores.sortedWith(SCORE_ORDER)
        val t = tuning.relevance
        val items = list.map { s ->
            jobj(
                "path" to s.path,
                "title" to VaultPaths.title(s.path),
                "relevance" to Math.round(s.relevance * 100) / 100.0,
                "related" to (s.relevance >= t.threshold),
                "reason" to "命中：" + (byPath[s.path]?.matched?.joinToString("、") ?: ""),
            )
        }
        val related = list.count { it.relevance >= t.threshold }
        val note = if (related == 0) "没有相关的笔记（related 全为 false）" else "related=true 的 $related 篇已在星空里按相关度点亮；relevance ≥ ${t.threshold} 视为相关"
        val resultId = book.add(ResultBook.Entry.Search(list))
        return jobj("result_id" to resultId, "intent" to intent, "results" to items, "note" to note) to list
    }

    fun readNotes(args: JObject): JObject {
        val (found, missing) = NotePathResolver.resolveAll(args["paths"].strings ?: emptyList(), index)
        if (found.isNotEmpty()) events.emit(AgentEvent.Reading(found))
        val notes = found.mapNotNull { p ->
            val n = index.notes[p] ?: return@mapNotNull null
            jobj("path" to p, "title" to n.title, "tags" to n.parsed.tags, "content" to NoteSearch.truncated(NoteSearch.body(n)))
        }
        val out = linkedMapOf<String, Any?>("notes" to notes)
        if (found.isNotEmpty()) out["result_id"] = book.add(ResultBook.Entry.Read(found))
        if (missing.isNotEmpty()) out["not_found"] = missing
        return out
    }

    class Referenced(val found: List<String>, val missing: List<String>, val badRefs: List<String>)

    /** 显式给的路径 + 引用的上一步结果（搜索结果取相关度 ≥ minRelevance 的，按相关度排；读取结果取全部）。 */
    fun referencedPaths(args: JObject, minRelevance: Double): Referenced {
        val (explicit, missing) = NotePathResolver.resolveAll(args["paths"].strings ?: emptyList(), index)
        val found = LinkedHashSet(explicit)
        val bad = mutableListOf<String>()
        val fromSearch = mutableListOf<List<ScoredNote>>()
        for (ref in args["from_results"].strings ?: emptyList()) {
            when (val e = book.get(ref)) {
                is ResultBook.Entry.Search -> fromSearch += e.scores
                is ResultBook.Entry.Read -> found += e.paths
                is ResultBook.Entry.Classify -> found += e.result.items
                    .filter { it.category != JudgeTuning.OTHER_CATEGORY && !it.path.startsWith(NODE_PREFIX) }.map { it.path }
                is ResultBook.Entry.Gather -> found += e.groups.flatMap { it.paths }
                is ResultBook.Entry.Canvas, null -> bad += ref
            }
        }
        for (s in RelevanceMapping.mergeMax(fromSearch)) if (s.relevance >= minRelevance) found += s.path
        return Referenced(found.toList(), missing, bad)
    }

    /**
     * 逐个归类（并行）。返回每个键的结果；全部失败且是网络错误时返回带 `_fatal` 的错误回复（第二项）。
     * 键由调用方定（星图是路径，画布对象是 `node:ID`）。
     */
    suspend fun classifyInputs(inputs: List<Pair<String, JudgeInput>>, categories: List<String>): Pair<Map<String, JudgeChoice>, JObject?> {
        val results = coroutineScope {
            inputs.map { (key, input) -> async { key to catching { judge.classify(input, categories) } } }.awaitAll()
        }
        val choices = results.mapNotNull { (k, r) -> r.getOrNull()?.let { k to it } }.toMap()
        if (choices.isEmpty()) {
            val e = results.firstNotNullOfOrNull { it.second.exceptionOrNull() }
            if (e != null) return emptyMap<String, JudgeChoice>() to jobj("error" to "归类失败", "_fatal" to if (e == AgentError.Timeout) "timeout" else "jev")
        }
        return choices to null
    }

    companion object {
        /** 画布对象在归类结果里的键前缀。 */
        const val NODE_PREFIX = "node:"
    }
}
