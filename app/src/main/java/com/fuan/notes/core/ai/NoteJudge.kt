package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.NoteEntry
import kotlinx.coroutines.delay

/** 快速判断：逐篇判断相关度、逐篇归类（star-map-ai.md 第 5 节，由 Jev 做）。 */
interface NoteJudge {
    /** 这篇笔记与用户想找的内容相关的概率 0–1。 */
    suspend fun relevance(note: JudgeInput, intent: String): Double

    /** N 选 1。`categories` 已含「其他」。 */
    suspend fun classify(note: JudgeInput, categories: List<String>): JudgeChoice
}

data class JudgeInput(val title: String, val tags: List<String> = emptyList(), val body: String) {
    constructor(note: NoteEntry) : this(note.title, note.parsed.tags, NoteSearch.body(note))

    /** 发给 Jev 的正文：标签一行 + 正文，截断约 3,000 字。 */
    val content: String
        get() {
            val head = if (tags.isEmpty()) "" else "标签：" + tags.joinToString(" ") { "#$it" } + "\n\n"
            return NoteSearch.truncated(head + body)
        }
}

data class JudgeChoice(val category: String, val confidence: Double)

object JudgeTuning {
    /** 归类把握低于此值归「其他」。 */
    const val CLASSIFY_MIN_CONFIDENCE = 0.5
    const val OTHER_CATEGORY = "其他"
    /** Jev 并发上限（实测 40 不限流，留余量）。 */
    const val CONCURRENCY = 24
    /** 单次调用总时限（秒）。 */
    const val TIMEOUT = 20.0
}

object JevRequests {
    fun relevance(
        key: String,
        note: JudgeInput,
        intent: String,
        endpoint: String = AiDefaults.JUDGE_ENDPOINT,
        model: String = AiDefaults.JUDGE_MODEL,
    ): AiRequest = request(
        key, note,
        jobj("related" to jobj("type" to "noul", "instructions" to "这篇笔记是否与用户想找的内容相关？用户想找：$intent")),
        endpoint,
        model,
    )

    fun classify(
        key: String,
        note: JudgeInput,
        categories: List<String>,
        endpoint: String = AiDefaults.JUDGE_ENDPOINT,
        model: String = AiDefaults.JUDGE_MODEL,
    ): AiRequest {
        val criteria = LinkedHashMap<String, Any?>()
        for (c in categories) criteria[c] = if (c == JudgeTuning.OTHER_CATEGORY) "与以上各类都不相符" else "笔记的主要内容属于「$c」"
        return request(key, note, jobj("cat" to jobj("type" to "choice", "instructions" to "这篇笔记属于哪一类？", "criteria" to criteria)), endpoint, model)
    }

    private fun request(key: String, note: JudgeInput, questions: Any?, endpoint: String, model: String = AiDefaults.JUDGE_MODEL): AiRequest {
        val k = AiConfig.cleanedKey(key)
        if (k.isEmpty()) throw AgentError.NotConfigured
        val body = jobj(
            "model" to model.trim().ifEmpty { AiDefaults.JUDGE_MODEL },
            "state" to jobj("title" to note.title, "content" to note.content),
            "questions" to questions,
        )
        return AiRequest(
            "POST", endpoint,
            linkedMapOf("Authorization" to "Bearer $k", "Content-Type" to "application/json"),
            AiJson.write(body), JudgeTuning.TIMEOUT,
        )
    }

    /** `answers.related.noul` */
    fun parseRelevance(body: String): Double {
        val p = AiJson.parseOrNull(body)["answers"]["related"]["noul"].num ?: throw AgentError.BadResponse("Jev 相关度")
        return p.coerceIn(0.0, 1.0)
    }

    /** `answers.cat.choice / confidence`；把握低于阈值或类名不在列表里 → 「其他」。 */
    fun parseChoice(body: String, categories: List<String>): JudgeChoice {
        val a = AiJson.parseOrNull(body)["answers"]["cat"]
        val choice = a["choice"].str ?: throw AgentError.BadResponse("Jev 归类")
        val conf = a["confidence"].num ?: a["probabilities"][choice].num ?: 0.0
        if (choice !in categories || conf < JudgeTuning.CLASSIFY_MIN_CONFIDENCE) return JudgeChoice(JudgeTuning.OTHER_CATEGORY, conf)
        return JudgeChoice(choice, conf)
    }
}

/** Jev 的真实客户端：每次一个请求，20 秒总时限，429 / 5xx 退避重试两次。并发闸 24。 */
class JevJudge(
    private val key: String,
    private val http: AiHttp = OkHttpAiHttp(),
    private val gate: ConcurrencyGate = ConcurrencyGate(JudgeTuning.CONCURRENCY),
    private val endpoint: String = AiDefaults.JUDGE_ENDPOINT,
    private val model: String = AiDefaults.JUDGE_MODEL,
) : NoteJudge {
    constructor(
        config: AiConfig,
        http: AiHttp = OkHttpAiHttp(),
        gate: ConcurrencyGate = ConcurrencyGate(JudgeTuning.CONCURRENCY),
    ) : this(
        key = config.effectiveJudgeKey(),
        http = http,
        gate = gate,
        endpoint = config.effectiveJudgeEndpoint() ?: AiDefaults.JUDGE_ENDPOINT,
        model = config.effectiveJudgeModel().ifEmpty { AiDefaults.JUDGE_MODEL },
    )

    override suspend fun relevance(note: JudgeInput, intent: String): Double =
        JevRequests.parseRelevance(send(JevRequests.relevance(key, note, intent, endpoint, model)))

    override suspend fun classify(note: JudgeInput, categories: List<String>): JudgeChoice =
        JevRequests.parseChoice(send(JevRequests.classify(key, note, categories, endpoint, model)), categories)

    private suspend fun send(req: AiRequest): String = gate.run { Deadline.run(JudgeTuning.TIMEOUT) { sendWithRetry(req) } }

    private suspend fun sendWithRetry(req: AiRequest): String {
        var attempt = 0
        while (true) {
            val r = http.send(req)
            if (r.status in 200..299) return r.body
            if ((r.status == 429 || r.status >= 500) && attempt < 2) {
                attempt++
                delay(400L * attempt)
                continue
            }
            throw AgentError.Http(r.status, AiTestInterpreter.errorMessage(r.body) ?: "")
        }
    }

    override fun toString(): String = "JevJudge"
}
