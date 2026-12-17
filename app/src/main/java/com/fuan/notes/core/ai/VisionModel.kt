package com.fuan.notes.core.ai

/** 送给视觉模型的已缩放图像载荷（纯 JVM，不含 Android Bitmap）。 */
data class VisionImagePayload(
    val mimeType: String,
    val base64: String,
    val width: Int,
    val height: Int,
) {
    override fun toString(): String =
        "VisionImagePayload(mimeType=$mimeType, size=${width}x$height, base64Len=${base64.length})"
}

/**
 * 视觉模型的结构化读图结果。
 * 支持结构化 JSON 解析，也支持普通纯文本回复的安全降级。
 */
data class VisionResult(
    val summary: String,
    val ocrText: String,
    val sceneType: String,
    val tags: List<String>,
    val details: String,
    val rawText: String,
    val cached: Boolean = false,
) {
    fun toJson(): JObject = jobj(
        "summary" to summary,
        "ocr_text" to ocrText,
        "scene_type" to sceneType,
        "tags" to tags,
        "details" to details,
        "raw_text" to rawText,
    )

    fun toToolReply(path: String, focus: String? = null): JObject {
        val out = linkedMapOf<String, Any?>(
            "path" to path,
            "cached" to cached,
        )
        focus?.trim()?.takeIf { it.isNotEmpty() }?.let { out["focus"] = it }
        if (summary.isNotBlank()) out["summary"] = summary
        if (ocrText.isNotBlank()) out["ocr_text"] = ocrText
        if (sceneType.isNotBlank()) out["scene_type"] = sceneType
        if (tags.isNotEmpty()) out["tags"] = tags
        if (details.isNotBlank()) out["details"] = details
        if (summary.isBlank() && details.isBlank() && rawText.isNotBlank()) {
            out["raw_text"] = rawText
        }
        return out
    }

    fun formatForDisplay(extractOcrOnly: Boolean = false): String {
        if (extractOcrOnly) {
            return ocrText.trim()
                .ifEmpty { details.trim() }
                .ifEmpty { summary.trim() }
                .ifEmpty { rawText.trim() }
        }
        val sections = mutableListOf<String>()
        if (summary.isNotBlank()) {
            sections += summary.trim()
        }
        if (details.isNotBlank() && details.trim() != summary.trim()) {
            sections += details.trim()
        }
        if (ocrText.isNotBlank()) {
            sections += "识别文字：\n${ocrText.trim()}"
        }
        if (tags.isNotEmpty()) {
            sections += "标签：${tags.joinToString(" ") { "#$it" }}"
        }
        return if (sections.isNotEmpty()) {
            sections.joinToString("\n\n")
        } else {
            rawText.trim()
        }
    }

    /** 构造不包含末尾裸 `标签：#...` 的正文展示文本，供写笔记或便签使用。 */
    fun formatBodyWithoutTags(extractOcrOnly: Boolean = false): String {
        if (extractOcrOnly) {
            return ocrText.trim()
                .ifEmpty { details.trim() }
                .ifEmpty { summary.trim() }
                .ifEmpty { rawText.trim() }
        }
        val sections = mutableListOf<String>()
        if (summary.isNotBlank()) {
            sections += summary.trim()
        }
        if (details.isNotBlank() && details.trim() != summary.trim()) {
            sections += details.trim()
        }
        if (ocrText.isNotBlank()) {
            sections += "## 识别文字\n\n${ocrText.trim()}"
        }
        return if (sections.isNotEmpty()) {
            sections.joinToString("\n\n")
        } else {
            rawText.trim()
        }
    }

    /** 生成带标准 YAML `tags` frontmatter 与 `![[文件名]]` 溯源的结构化笔记 Markdown。 */
    fun toStructuredNoteMarkdown(
        imagePaths: List<String>,
        title: String,
        question: String? = null,
        extractOcrOnly: Boolean = false,
    ): String {
        val cleanTags = FrontmatterTags.dedupe(tags.map(FrontmatterTags::normalize).filter { it.isNotEmpty() })
        val embeds = imagePaths.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { "![[${com.fuan.notes.core.vault.VaultPaths.fileName(it)}]]" }
            .distinct()
            .joinToString("\n")
        val bodyText = formatBodyWithoutTags(extractOcrOnly).trim()
        return buildString {
            if (cleanTags.isNotEmpty()) {
                append("---\ntags:\n")
                cleanTags.forEach { tag -> append("  - ").append(tag).append('\n') }
                append("---\n\n")
            }
            append("# ").append(title.trim().ifEmpty { "照片笔记" }).append("\n\n")
            if (embeds.isNotEmpty()) {
                append(embeds).append("\n\n")
            }
            val cleanQuestion = question?.trim().orEmpty()
            if (cleanQuestion.isNotEmpty()) {
                append("> 提问：").append(cleanQuestion).append("\n\n")
            }
            if (bodyText.isNotEmpty()) {
                append(bodyText).append('\n')
            }
        }
    }

    companion object {
        fun fromJson(raw: Any?, cached: Boolean = false): VisionResult? {
            val o = raw.obj ?: return null
            val summary = o["summary"].str?.trim().orEmpty()
            val ocrText = (o["ocr_text"].str ?: o["ocrText"].str)?.trim().orEmpty()
            val sceneType = (o["scene_type"].str ?: o["sceneType"].str)?.trim().orEmpty()
            val tags = o["tags"].strings.orEmpty()
                .map { it.trim().trimStart('#') }
                .filter { it.isNotEmpty() }
                .distinct()
            val details = o["details"].str?.trim().orEmpty()
            val rawText = (o["raw_text"].str ?: o["rawText"].str)?.trim().orEmpty()
            if (summary.isEmpty() && ocrText.isEmpty() && details.isEmpty() && rawText.isEmpty()) {
                return null
            }
            return VisionResult(
                summary = summary,
                ocrText = ocrText,
                sceneType = sceneType,
                tags = tags,
                details = details,
                rawText = rawText,
                cached = cached,
            )
        }
    }
}

interface VisionModel {
    suspend fun analyze(image: VisionImagePayload, focus: String? = null): VisionResult

    suspend fun analyze(
        image: VisionImagePayload,
        focus: String? = null,
        captureModeHint: String? = null,
    ): VisionResult = analyze(image, focus)
}

object VisionTuning {
    const val TIMEOUT = 30.0
    const val TEMPERATURE = 0.2
    const val MAX_TOKENS = 1800
    const val MAX_CALLS_PER_RUN = 8
    const val MAX_UNCACHED_CALLS_PER_RUN = 6
    const val MAX_CONCURRENCY = 2
    const val MAX_IMAGE_LONG_SIDE = 1600
    const val JPEG_QUALITY = 88
}

object VisionRequests {
    private const val SYSTEM_PROMPT = """你是 浮案 空间笔记的视觉读图与 OCR 助手。
请仔细观察图片并返回**单个合法 JSON 对象**（不要加多余解释），字段如下：
{
  "summary": "1-2句中文核心摘要，概括画面主题或文档主旨",
  "ocr_text": "尽可能完整、逐字提取图中的可见文字与代码；保留列表或分段换行；无文字则为空字符串",
  "scene_type": "如 文档/白板/书页/代码屏幕/笔记手写/实物/风景 等简短分类",
  "tags": ["2到5个简短中文标签，不带#"],
  "details": "关键细节、要点、图表关系或结构化说明（中文）"
}
如果用户提供了 focus 追问焦点，请在保证事实准确的前提下优先聚焦回答该问题，并填写 summary 与 details（若涉及文字提取也填写 ocr_text）。"""

    fun analyze(
        config: AiConfig,
        image: VisionImagePayload,
        focus: String? = null,
        captureModeHint: String? = null,
    ): AiRequest {
        val endpoint = config.effectiveVisionEndpoint() ?: throw AgentError.NotConfigured
        val cleanFocus = focus?.trim()?.takeIf { it.isNotEmpty() }
        val cleanModeHint = captureModeHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val userPrompt = when {
            cleanFocus != null -> "请围绕以下焦点分析这张图片，并按约定 JSON 格式返回：\n$cleanFocus"
            cleanModeHint == "document" -> "这张照片在拍摄时标记为「文档/白板模式」。请优先完整、逐字提取图中所有可见文字、公式、代码与列表/表格结构填入 ocr_text，同时补充简短 summary、scene_type、tags 与 details，按约定 JSON 格式返回。"
            else -> "请全面解读这张图片并尽可能完整提取图中可见文字（OCR），按约定 JSON 格式返回。"
        }
        val body = jobj(
            "model" to endpoint.model,
            "temperature" to VisionTuning.TEMPERATURE,
            "max_tokens" to VisionTuning.MAX_TOKENS,
            "stream" to false,
            "messages" to listOf(
                jobj("role" to "system", "content" to SYSTEM_PROMPT),
                jobj(
                    "role" to "user",
                    "content" to listOf(
                        jobj("type" to "text", "text" to userPrompt),
                        jobj(
                            "type" to "image_url",
                            "image_url" to jobj("url" to "data:${image.mimeType};base64,${image.base64}"),
                        ),
                    ),
                ),
            ),
        )
        return AiRequest(
            method = "POST",
            url = "${endpoint.baseUrl}/chat/completions",
            headers = linkedMapOf(
                "Authorization" to "Bearer ${endpoint.apiKey}",
                "Content-Type" to "application/json",
            ),
            body = AiJson.write(body),
            timeoutSeconds = VisionTuning.TIMEOUT,
        )
    }

    fun parse(body: String): VisionResult {
        val msg = AiJson.parseOrNull(body)["choices"].list?.firstOrNull()["message"].obj
            ?: throw AgentError.BadResponse("视觉模型")
        val rawContent = extractContentText(msg["content"]).trim()
        if (rawContent.isEmpty()) throw AgentError.BadResponse("视觉模型")

        val stripped = stripCodeFences(rawContent)
        val parsed = AiJson.parseOrNull(stripped)
            ?: extractBalancedJsonObject(stripped)?.let(AiJson::parseOrNull)

        val structured = parsed?.let { node ->
            val o = node.obj ?: return@let null
            val hasKnownKey = o.containsKey("summary") ||
                o.containsKey("ocr_text") || o.containsKey("ocrText") ||
                o.containsKey("scene_type") || o.containsKey("sceneType") ||
                o.containsKey("tags") || o.containsKey("details")
            if (!hasKnownKey) return@let null
            val summary = o["summary"].str?.trim().orEmpty()
            val ocrText = (o["ocr_text"].str ?: o["ocrText"].str)?.trim().orEmpty()
            val sceneType = (o["scene_type"].str ?: o["sceneType"].str)?.trim().orEmpty()
            val tags = o["tags"].strings.orEmpty()
                .map { it.trim().trimStart('#') }
                .filter { it.isNotEmpty() }
                .distinct()
            val details = o["details"].str?.trim().orEmpty()
            if (summary.isEmpty() && ocrText.isEmpty() && details.isEmpty()) return@let null
            VisionResult(
                summary = summary.ifEmpty { details.lineSequence().firstOrNull()?.takeCodePoints(80).orEmpty() },
                ocrText = ocrText,
                sceneType = sceneType,
                tags = tags,
                details = details,
                rawText = rawContent,
                cached = false,
            )
        }
        if (structured != null) return structured

        val fallbackSummary = stripped.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.takeCodePoints(80)
            .orEmpty()
        return VisionResult(
            summary = fallbackSummary,
            ocrText = "",
            sceneType = "",
            tags = emptyList(),
            details = stripped,
            rawText = rawContent,
            cached = false,
        )
    }

    private fun extractContentText(content: Any?): String = when (content) {
        is String -> content
        is List<*> -> content.mapNotNull { item ->
            when (item) {
                is String -> item
                is Map<*, *> -> item["text"] as? String ?: item["content"] as? String
                else -> null
            }
        }.joinToString("\n")
        else -> ""
    }

    internal fun stripCodeFences(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline < 0) return trimmed.removePrefix("```").removeSuffix("```").trim()
        val afterHeader = trimmed.substring(firstNewline + 1)
        val closing = afterHeader.lastIndexOf("```")
        return (if (closing >= 0) afterHeader.substring(0, closing) else afterHeader).trim()
    }

    private fun extractBalancedJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}

class OpenAiVisionModel(
    private val config: AiConfig,
    private val http: AiHttp = OkHttpAiHttp(),
    private val gate: ConcurrencyGate = ConcurrencyGate(VisionTuning.MAX_CONCURRENCY),
) : VisionModel {
    override suspend fun analyze(image: VisionImagePayload, focus: String?): VisionResult =
        analyze(image, focus, captureModeHint = null)

    override suspend fun analyze(
        image: VisionImagePayload,
        focus: String?,
        captureModeHint: String?,
    ): VisionResult {
        val req = VisionRequests.analyze(config, image, focus, captureModeHint)
        val resp = gate.run { Deadline.run(VisionTuning.TIMEOUT) { http.send(req) } }
        if (resp.status !in 200..299) {
            throw AgentError.Http(resp.status, AiTestInterpreter.errorMessage(resp.body) ?: "")
        }
        return VisionRequests.parse(resp.body)
    }

    override fun toString(): String = "OpenAiVisionModel($config)"
}
