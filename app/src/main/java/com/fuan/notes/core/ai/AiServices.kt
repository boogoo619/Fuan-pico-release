package com.fuan.notes.core.ai

import java.net.URI

/**
 * 星图 AI 用到的三项外部服务（docs/features/star-map-ai.md 第 1 节）。
 * 纯逻辑：配置、校验、请求构造、测试结果判读。不碰 Keystore 与 Android，可在电脑上跑单测。
 * key 只放在内存里的 [AiConfig] 中，**永不进日志与错误信息**（`toString` 已脱敏）。
 */
enum class AiService(val raw: String, val title: String) {
    SPEECH("speech", "语音识别（阿里云）"),
    LLM("llm", "大模型"),
    JUDGE("judge", "快速判断（Jev）"),
    VISION("vision", "视觉模型（读图 / OCR）");

    companion object {
        val CORE = listOf(SPEECH, LLM, JUDGE)
    }
}

enum class AiServiceMode(val raw: String, val label: String) {
    CLOUD("cloud", "浮案云服务"),
    CUSTOM("custom", "自定义 API");

    companion object {
        fun fromRaw(raw: String?): AiServiceMode = entries.firstOrNull { it.raw == raw } ?: CUSTOM
    }
}

object AiDefaults {
    const val CLOUD_BASE_URL = "https://api.fuan.yeahtech.cn"
    const val CLOUD_AUTH_SENTINEL = "fuan-cloud-auto"
    const val CLOUD_DISCLOSURE = "使用浮案云服务时，相关笔记、语音或图片内容将经由浮案服务加密转发至上游 AI 模型处理，服务端不留存正文内容。"
    const val LLM_BASE_URL = "https://api.deepseek.com"
    const val LLM_MODEL = "deepseek-flash"
    const val SPEECH_MODEL = "qwen3-asr-flash-realtime"
    const val SPEECH_ENDPOINT = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime"
    const val JUDGE_ENDPOINT = "https://api.apikey.fan/v1/systemone"
    const val JUDGE_MODEL = "jev-latest"
    const val VISION_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
    const val VISION_MODEL = "qwen-vl-max"
    const val DISCLOSURE = "使用 AI 时，相关笔记的内容会发送给你配置的服务。"
}

class AiConfigError(val reason: Reason) : Exception(reason.message) {
    enum class Reason(val message: String) {
        BAD_URL("地址格式不对，需要以 https:// 开头"),
        MISSING_KEY("还没有填 key"),
        MISSING_MODEL("还没有填模型名"),
    }
}

data class VisionEndpoint(
    val baseUrl: String,
    val model: String,
    val apiKey: String,
) {
    override fun toString(): String = "VisionEndpoint(baseUrl=$baseUrl, model=$model)"
}

data class AiConfig(
    val mode: AiServiceMode = AiServiceMode.CUSTOM,
    val cloudBaseUrl: String = AiDefaults.CLOUD_BASE_URL,
    val speechKey: String = "",
    val llmBaseUrl: String = AiDefaults.LLM_BASE_URL,
    val llmModel: String = AiDefaults.LLM_MODEL,
    val llmKey: String = "",
    val judgeKey: String = "",
    val visionUseLlm: Boolean = false,
    val visionBaseUrl: String = AiDefaults.VISION_BASE_URL,
    val visionModel: String = AiDefaults.VISION_MODEL,
    val visionKey: String = "",
) {
    val isCloud: Boolean get() = mode == AiServiceMode.CLOUD

    fun effectiveCloudBaseUrl(): String? = normalizedBaseUrlOrNull(cloudBaseUrl)

    private fun cloudWsBaseUrl(): String? {
        val base = effectiveCloudBaseUrl() ?: return null
        return when {
            base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
            base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
            else -> null
        }
    }

    fun effectiveLlmBaseUrl(): String? =
        if (isCloud) effectiveCloudBaseUrl()?.let { "$it/v1/llm" } else normalizedBaseUrlOrNull(llmBaseUrl)

    fun effectiveLlmModel(): String = if (isCloud) AiDefaults.LLM_MODEL else llmModel.trim()

    fun effectiveLlmKey(): String = if (isCloud) AiDefaults.CLOUD_AUTH_SENTINEL else cleanedKey(llmKey)

    fun effectiveJudgeEndpoint(): String? =
        if (isCloud) effectiveCloudBaseUrl()?.let { "$it/v1/judge" } else AiDefaults.JUDGE_ENDPOINT

    fun effectiveJudgeKey(): String = if (isCloud) AiDefaults.CLOUD_AUTH_SENTINEL else cleanedKey(judgeKey)

    fun effectiveSpeechSocketEndpoint(): String? =
        if (isCloud) cloudWsBaseUrl()?.let { "$it/v1/speech/realtime" } else AiDefaults.SPEECH_ENDPOINT

    fun effectiveSpeechFallbackEndpoint(): String? =
        if (isCloud) effectiveCloudBaseUrl()?.let { "$it/v1/speech/fallback" } else FlashAsr.ENDPOINT

    fun effectiveSpeechKey(): String = if (isCloud) AiDefaults.CLOUD_AUTH_SENTINEL else cleanedKey(speechKey)

    /** 解析生效的视觉模型连接配置；云服务走网关 `/v1/vision`，自定义模式按开关复用主大模型或独立配置。 */
    fun effectiveVisionEndpoint(): VisionEndpoint? {
        if (isCloud) {
            val base = effectiveCloudBaseUrl() ?: return null
            return VisionEndpoint("$base/v1/vision", AiDefaults.VISION_MODEL, AiDefaults.CLOUD_AUTH_SENTINEL)
        }
        val rawBase = if (visionUseLlm) llmBaseUrl else visionBaseUrl
        val rawModel = if (visionUseLlm) llmModel else visionModel
        val rawKey = if (visionUseLlm) llmKey else visionKey
        val base = normalizedBaseUrlOrNull(rawBase) ?: return null
        val model = rawModel.trim().ifEmpty { return null }
        val key = cleanedKey(rawKey).ifEmpty { return null }
        return VisionEndpoint(base, model, key)
    }

    /** 某一项是否配好（云服务模式只需网关地址合法；自定义模式按项校验 key/地址/模型名）。 */
    fun isConfigured(service: AiService): Boolean {
        if (isCloud) return effectiveCloudBaseUrl() != null
        return when (service) {
            AiService.SPEECH -> speechKey.isNotBlank()
            AiService.LLM -> llmKey.isNotBlank() && llmModel.isNotBlank() && normalizedBaseUrlOrNull(llmBaseUrl) != null
            AiService.JUDGE -> judgeKey.isNotBlank()
            AiService.VISION -> effectiveVisionEndpoint() != null
        }
    }

    val isVisionReady: Boolean get() = isConfigured(AiService.VISION)

    val missing: List<AiService> get() = AiService.CORE.filter { !isConfigured(it) }

    /** 三项核心服务都配齐，星图里的 AI 入口才可用。 */
    val isComplete: Boolean get() = missing.isEmpty()

    /** 保存前的清理：key 去掉空白与引号；地址与模型名留空则回到默认值。 */
    fun cleaned(): AiConfig = AiConfig(
        mode = mode,
        cloudBaseUrl = cloudBaseUrl.trim().ifEmpty { AiDefaults.CLOUD_BASE_URL },
        speechKey = cleanedKey(speechKey),
        llmBaseUrl = llmBaseUrl.trim().ifEmpty { AiDefaults.LLM_BASE_URL },
        llmModel = llmModel.trim().ifEmpty { AiDefaults.LLM_MODEL },
        llmKey = cleanedKey(llmKey),
        judgeKey = cleanedKey(judgeKey),
        visionUseLlm = visionUseLlm,
        visionBaseUrl = visionBaseUrl.trim().ifEmpty { AiDefaults.VISION_BASE_URL },
        visionModel = visionModel.trim().ifEmpty { AiDefaults.VISION_MODEL },
        visionKey = cleanedKey(visionKey),
    )

    /** 不打印 key：data class 默认会把每个字段都打出来，日志或断言信息里一出现就泄露。 */
    override fun toString(): String =
        "AiConfig(mode=$mode, llmBaseUrl=$llmBaseUrl, llmModel=$llmModel, visionUseLlm=$visionUseLlm, visionBaseUrl=$visionBaseUrl, visionModel=$visionModel, configured=${AiService.entries.filter(::isConfigured).map { it.raw }})"

    companion object {
        fun cloudDefault(): AiConfig = AiConfig(mode = AiServiceMode.CLOUD)

        /** 去掉首尾空白与结尾的 `/`，要求 http(s) 且有主机名。 */
        fun normalizedBaseUrl(raw: String): String =
            normalizedBaseUrlOrNull(raw) ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)

        fun normalizedBaseUrlOrNull(raw: String): String? {
            val s = raw.trim().trimEnd('/')
            val uri = try { URI(s) } catch (e: Exception) { return null }
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            if (uri.host.isNullOrEmpty()) return null
            return s
        }

        /** 去掉 key 里复制时带进来的空白、换行与引号。 */
        fun cleanedKey(raw: String): String = raw.trim { it.isWhitespace() || it == '"' || it == '\'' }
    }
}

/** 构造请求。所有 key 只进 Authorization 头。 */
object AiRequests {
    private fun bearer(key: String, scheme: String = "Bearer") = "$scheme ${AiConfig.cleanedKey(key)}"

    private fun json(url: String, key: String, body: Any?, timeout: Double = 20.0) = AiRequest(
        "POST", url,
        linkedMapOf("Authorization" to bearer(key), "Content-Type" to "application/json"),
        AiJson.write(body), timeout,
    )

    /** 大模型：列模型（最轻量）。 */
    fun llmModels(c: AiConfig): AiRequest {
        val key = c.effectiveLlmKey()
        if (key.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_KEY)
        val base = c.effectiveLlmBaseUrl() ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)
        return AiRequest("GET", "$base/models", mapOf("Authorization" to bearer(key)), null, 15.0)
    }

    /** 大模型：一次最小 chat（`/models` 不通时的兜底，也确认模型名可用）。 */
    fun llmMinimalChat(c: AiConfig): AiRequest {
        val key = c.effectiveLlmKey()
        if (key.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_KEY)
        val model = c.effectiveLlmModel()
        if (model.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_MODEL)
        val base = c.effectiveLlmBaseUrl() ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)
        return json(
            "$base/chat/completions", key,
            jobj("model" to model, "max_tokens" to 1, "stream" to false, "messages" to listOf(jobj("role" to "user", "content" to "hi"))),
        )
    }

    /** Jev：一次最小判断（noul 相关度）。 */
    fun judgeMinimal(c: AiConfig): AiRequest {
        val key = c.effectiveJudgeKey()
        if (key.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_KEY)
        val endpoint = c.effectiveJudgeEndpoint() ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)
        return json(
            endpoint, key,
            jobj(
                "model" to AiDefaults.JUDGE_MODEL,
                "state" to jobj("title" to "参宿四", "content" to "参宿四是一颗红超巨星。"),
                "questions" to jobj("related" to jobj("type" to "noul", "instructions" to "这篇笔记与恒星有关吗？")),
            ),
        )
    }

    /** 视觉模型：一次最小多模态 chat（验证地址、模型名、Key 与识图权限）。 */
    fun visionMinimal(c: AiConfig): AiRequest {
        val ep = if (c.isCloud) {
            c.effectiveVisionEndpoint() ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)
        } else {
            val rawBase = if (c.visionUseLlm) c.llmBaseUrl else c.visionBaseUrl
            val rawModel = if (c.visionUseLlm) c.llmModel else c.visionModel
            val rawKey = if (c.visionUseLlm) c.llmKey else c.visionKey
            val key = AiConfig.cleanedKey(rawKey)
            if (key.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_KEY)
            val model = rawModel.trim()
            if (model.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_MODEL)
            val base = AiConfig.normalizedBaseUrl(rawBase)
            VisionEndpoint(base, model, key)
        }
        return json(
            "${ep.baseUrl}/chat/completions",
            ep.apiKey,
            jobj(
                "model" to ep.model,
                "max_tokens" to 8,
                "stream" to false,
                "messages" to listOf(
                    jobj(
                        "role" to "user",
                        "content" to listOf(
                            jobj("type" to "text", "text" to "ok"),
                            jobj("type" to "image_url", "image_url" to jobj("url" to MINIMAL_PNG_DATA_URL)),
                        ),
                    ),
                ),
            ),
        )
    }

    private const val MINIMAL_PNG_DATA_URL =
        "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="

    /** 语音：WebSocket 建连请求（头 `Authorization: bearer <key>`，不需要 WorkspaceId）。 */
    fun speechSocket(c: AiConfig): AiRequest {
        val key = c.effectiveSpeechKey()
        if (key.isEmpty()) throw AiConfigError(AiConfigError.Reason.MISSING_KEY)
        val endpoint = c.effectiveSpeechSocketEndpoint() ?: throw AiConfigError(AiConfigError.Reason.BAD_URL)
        return AiRequest(
            "GET", "$endpoint?model=${AiDefaults.SPEECH_MODEL}",
            linkedMapOf("Authorization" to bearer(key, "bearer"), "OpenAI-Beta" to "realtime=v1"), null, 15.0,
        )
    }

    /** 语音：会话配置事件。`hotwords` 以空格分隔放进上下文文本（标题、标签）。 */
    fun speechSessionUpdate(hotwords: List<String> = emptyList()): String {
        val transcription = linkedMapOf<String, Any?>("language" to "zh")
        if (hotwords.isNotEmpty()) transcription["corpus"] = jobj("text" to hotwords.joinToString(" "))
        return AiJson.write(
            jobj(
                "event_id" to "session-update", "type" to "session.update",
                "session" to jobj(
                    "input_audio_format" to "pcm", "sample_rate" to 16000,
                    "turn_detection" to null, "input_audio_transcription" to transcription,
                ),
            ),
        )
    }
}

/** 测试连接的结果：一行字。 */
sealed class AiTestOutcome {
    data class Success(val detail: String = "") : AiTestOutcome()
    data class Failure(val reason: String) : AiTestOutcome()

    val line: String
        get() = when (this) {
            is Success -> "成功" + if (detail.isEmpty()) "" else "：$detail"
            is Failure -> "失败：$reason"
        }
    val isSuccess: Boolean get() = this is Success
}

object AiTestInterpreter {
    /** HTTP 响应 → 一行结果。不回显响应体里可能带的 key；只取 `error.message` 的前 80 字。 */
    fun http(status: Int, body: String, service: AiService): AiTestOutcome {
        if (status in 200..299) return AiTestOutcome.Success()
        val code = errorCode(body)
        return when (status) {
            401, 403 -> AiTestOutcome.Failure("key 无效或没有权限（$status）")
            404 -> AiTestOutcome.Failure(if (service == AiService.LLM || service == AiService.VISION) "地址或模型名不对（404）" else "接口不存在（404）")
            429 -> errorMessage(body)?.let { AiTestOutcome.Failure("$it（429）") } ?: AiTestOutcome.Failure("请求过于频繁或额度用完（429）")
            503 -> if (code == "upstream_not_configured") {
                AiTestOutcome.Failure("云服务尚未配置该上游 Key（503）")
            } else {
                AiTestOutcome.Failure("服务暂时不可用（503）")
            }
            in 500..599 -> AiTestOutcome.Failure("服务暂时不可用（$status）")
            else -> errorMessage(body)?.let { AiTestOutcome.Failure("$it（$status）") } ?: AiTestOutcome.Failure("服务返回 $status")
        }
    }

    fun errorCode(body: String): String? {
        val obj = AiJson.parseOrNull(body).obj ?: return null
        val e = obj["error"]
        return (e.obj?.get("code")?.str ?: obj["code"].str)?.trim()?.ifEmpty { null }
    }

    fun errorMessage(body: String): String? {
        val obj = AiJson.parseOrNull(body).obj ?: return null
        val e = obj["error"]
        val text = when {
            e.obj != null -> e["message"].str
            e is String -> e
            else -> obj["message"].str
        }?.trim()
        return if (text.isNullOrEmpty()) null else text.take(80)
    }

    /** 语音 WebSocket 事件 → 结果；null 表示还没有结论（继续等）。收到 `session.updated` 即成功；`error` 事件即失败。 */
    fun speechEvent(json: String): AiTestOutcome? {
        val obj = AiJson.parseOrNull(json).obj ?: return null
        return when (obj["type"].str) {
            "session.updated" -> AiTestOutcome.Success()
            "error" -> AiTestOutcome.Failure(obj["error"]["message"].str?.take(80) ?: "服务返回错误")
            else -> null
        }
    }

    /** 网络层错误 → 一行字（不含 URL，避免把带参数的地址写出来）。 */
    fun transport(e: Throwable?, fallback: String = "网络不通"): AiTestOutcome = when {
        e is AgentError.Timeout -> AiTestOutcome.Failure("超时，网络可能不通")
        e is AgentError.Transport && (e.kind == "unknownHost" || e.kind == "connect") -> AiTestOutcome.Failure("连不上服务地址")
        else -> AiTestOutcome.Failure(fallback)
    }
}
