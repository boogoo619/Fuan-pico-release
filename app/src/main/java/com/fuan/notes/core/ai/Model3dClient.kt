package com.fuan.notes.core.ai

import kotlin.math.roundToInt

data class Model3dSubmitResult(
    val taskId: String,
    val dailyRemaining: Int? = null,
)

data class Model3dTaskState(
    val taskId: String,
    val status: String,
    val progress: Int,
    val downloadPath: String? = null,
    val modelUrl: String? = null,
    val errorMessage: String? = null,
) {
    val isTerminalSuccess: Boolean get() = status == "success"
    val isTerminalFailure: Boolean
        get() = status == "failed" || status == "banned" || status == "cancelled" || status == "expired"
}

/**
 * Tripo v3 与浮案云网关 `/v1/model3d` 的纯逻辑客户端（不依赖 Android，支持 JVM 单测）。
 */
class Model3dClient(
    private val http: AiHttp = OkHttpAiHttp(),
    private val binaryHttp: AiBinaryHttp = OkHttpAiBinaryHttp(),
) {
    suspend fun submitTextToModel(endpoint: Model3dEndpoint, prompt: String): Model3dSubmitResult {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "提示词不能为空" }
        val payload = jobj(
            "prompt" to cleanPrompt.take(1024),
            "model" to endpoint.preset.modelId,
            "face_limit" to AiDefaults.MODEL3D_FACE_LIMIT,
            "texture" to true,
            "texture_quality" to AiDefaults.MODEL3D_TEXTURE_QUALITY,
            "texture_version" to AiDefaults.MODEL3D_TEXTURE_VERSION,
            "pbr" to false,
        )
        val req = AiRequest(
            method = "POST",
            url = "${endpoint.baseUrl}/generation/text-to-model",
            headers = mapOf(
                "Authorization" to "Bearer ${endpoint.apiKey}",
                "Content-Type" to "application/json",
            ),
            body = AiJson.write(payload),
            timeoutSeconds = 25.0,
        )
        val resp = Deadline.run(30.0) { http.send(req) }
        if (resp.status !in 200..299) {
            throw AgentError.Http(resp.status, extractError(resp.status, resp.body))
        }
        val root = AiJson.parseOrNull(resp.body).obj ?: throw AgentError.BadResponse("3D 提交响应")
        val data = root["data"].obj ?: root
        val taskId = data["task_id"].str?.trim().orEmpty()
        if (taskId.isEmpty()) throw AgentError.BadResponse("task_id")
        val remaining = (data["daily_remaining"].num ?: root["daily_remaining"].num)?.toInt()
        return Model3dSubmitResult(taskId = taskId, dailyRemaining = remaining)
    }

    suspend fun queryTask(endpoint: Model3dEndpoint, taskId: String): Model3dTaskState {
        val cleanId = taskId.trim()
        require(cleanId.isNotEmpty()) { "taskId 不能为空" }
        val req = AiRequest(
            method = "GET",
            url = "${endpoint.baseUrl}/tasks/$cleanId",
            headers = mapOf("Authorization" to "Bearer ${endpoint.apiKey}"),
            body = null,
            timeoutSeconds = 15.0,
        )
        val resp = Deadline.run(20.0) { http.send(req) }
        if (resp.status !in 200..299) {
            throw AgentError.Http(resp.status, extractError(resp.status, resp.body))
        }
        val root = AiJson.parseOrNull(resp.body).obj ?: throw AgentError.BadResponse("3D 任务状态")
        val data = root["data"].obj ?: root
        val status = (data["status"].str ?: "running").trim().lowercase()
        val rawProgress = data["progress"].num?.toDouble()
        val progress = when {
            rawProgress != null && rawProgress.isFinite() -> rawProgress.roundToInt().coerceIn(0, 100)
            status == "success" -> 100
            else -> 0
        }
        val downloadPath = data["download_path"].str?.trim()?.takeIf { it.isNotEmpty() }
        val output = data["output"].obj
        val modelUrl = listOfNotNull(
            data["model_url"].str,
            output?.get("model_url")?.str,
            output?.get("pbr_model")?.str,
            output?.get("model")?.str,
            output?.get("base_model")?.str,
        ).firstOrNull { it.trim().startsWith("http", ignoreCase = true) }?.trim()
        val errorMsg = listOfNotNull(
            data["error_message"].str,
            data["failure_reason"].str,
            data["message"].str,
        ).firstOrNull { it.isNotBlank() }?.trim()?.take(120)

        return Model3dTaskState(
            taskId = cleanId,
            status = status,
            progress = progress,
            downloadPath = downloadPath,
            modelUrl = modelUrl,
            errorMessage = errorMsg,
        )
    }

    suspend fun downloadGlb(endpoint: Model3dEndpoint, taskState: Model3dTaskState): ByteArray {
        val req = if (endpoint.isCloud) {
            val path = taskState.downloadPath?.takeIf { it.startsWith("/") }
                ?: "/v1/model3d/tasks/${taskState.taskId}/model.glb"
            val origin = AiGatewayTokens.originOf(endpoint.baseUrl)
            AiRequest(
                method = "GET",
                url = "$origin$path",
                headers = mapOf("Authorization" to "Bearer ${endpoint.apiKey}"),
                body = null,
                timeoutSeconds = 45.0,
            )
        } else {
            val url = taskState.modelUrl ?: throw AgentError.BadResponse("缺少模型下载链接")
            // 签名直链（CloudFront / S3）禁止带 Tripo Authorization 头
            AiRequest(
                method = "GET",
                url = url,
                headers = emptyMap(),
                body = null,
                timeoutSeconds = 45.0,
            )
        }
        val resp = Deadline.run(50.0) { binaryHttp.download(req, MAX_GLB_BYTES) }
        if (resp.status !in 200..299) {
            val msg = runCatching { extractError(resp.status, String(resp.bytes, Charsets.UTF_8)) }
                .getOrDefault("下载模型失败（${resp.status}）")
            throw AgentError.Http(resp.status, msg)
        }
        if (!isValidGlbBytes(resp.bytes)) {
            throw AgentError.BadResponse("模型文件格式无效（非 GLB）")
        }
        return resp.bytes
    }

    companion object {
        const val MAX_GLB_BYTES = 25 * 1024 * 1024

        fun isValidGlbBytes(bytes: ByteArray): Boolean =
            bytes.size >= 12 &&
                bytes[0] == 0x67.toByte() &&
                bytes[1] == 0x6C.toByte() &&
                bytes[2] == 0x54.toByte() &&
                bytes[3] == 0x46.toByte()

        fun extractError(status: Int, body: String): String {
            val outcome = AiTestInterpreter.http(status, body, AiService.MODEL_3D)
            return if (outcome is AiTestOutcome.Failure) outcome.reason else "请求失败（$status）"
        }
    }
}
