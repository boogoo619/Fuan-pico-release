package com.fuan.notes.data.ai

import com.fuan.notes.core.ai.AgentError
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.core.ai.Model3dClient
import com.fuan.notes.core.ai.Model3dEndpoint
import com.fuan.notes.core.ai.Model3dPreset
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.TabletopEdits
import com.fuan.notes.core.canvas.TabletopModelSpec
import com.fuan.notes.core.canvas.tabletopModel
import com.fuan.notes.core.canvas.tabletopModelSource
import com.fuan.notes.data.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class Model3dJobProgress(
    val nodeId: String,
    val status: String,
    val progress: Int,
    val error: String? = null,
)

/**
 * 进程级 AI 3D 模型生成管理器：
 * - 独立于沙盘窗口生命周期（关闭体积窗或切换标签不中断）；
 * - 始终使用用户自备 Tripo API（支持中国大陆 / 国际站 / 自定义地址与 `v3.1` / `P1` 档位切换）；
 * - 完成后将 `.glb` 写入仓库 `附件/` 并静默原位升级占位体，不复活已删除节点。
 */
object Model3dGenerationManager {
    private const val FAST_POLL_INTERVAL_MS = 3_000L
    private const val SLOW_POLL_INTERVAL_MS = 5_000L
    private const val FAST_POLL_WINDOW_MS = 30_000L
    private const val MAX_GENERATION_MS = 6 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = Model3dClient()
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _jobs = MutableStateFlow<Map<String, Model3dJobProgress>>(emptyMap())
    val jobs: StateFlow<Map<String, Model3dJobProgress>> = _jobs.asStateFlow()

    fun startGeneration(
        repo: VaultRepository,
        canvasPath: String,
        nodeId: String,
        prompt: String,
        config: AiConfig,
        presetOverride: Model3dPreset? = null,
        onNotice: (String) -> Unit = {},
    ) {
        if (activeJobs[nodeId]?.isActive == true) return
        val endpoint = config.effectiveModel3dEndpoint(presetOverride)
        if (endpoint == null) {
            val msg = if (config.isCloud) {
                AiDefaults.MODEL3D_CLOUD_UNAVAILABLE_NOTICE
            } else {
                "尚未配置个人 Tripo API Key，请在「设置 → AI 服务」配置"
            }
            scope.launch {
                markFailed(repo, canvasPath, nodeId, msg)
            }
            return
        }
        launchJob(
            repo = repo,
            canvasPath = canvasPath,
            nodeId = nodeId,
            prompt = prompt,
            endpoint = endpoint,
            existingTaskId = null,
            onNotice = onNotice,
        )
    }

    fun retryGeneration(
        repo: VaultRepository,
        canvasPath: String,
        node: CanvasNode,
        config: AiConfig,
        onNotice: (String) -> Unit = {},
    ) {
        val spec = node.tabletopModel
        val prompt = spec?.prompt?.trim()?.takeIf { it.isNotEmpty() }
            ?: node.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: "AI 3D 模型"
        val presetOverride = spec?.preset?.let(Model3dPreset::fromRaw)
        scope.launch {
            val endpoint = config.effectiveModel3dEndpoint(presetOverride)
            if (endpoint == null) {
                val msg = if (config.isCloud) {
                    AiDefaults.MODEL3D_CLOUD_UNAVAILABLE_NOTICE
                } else {
                    "尚未配置个人 Tripo API Key，请在「设置 → AI 服务」配置"
                }
                markFailed(repo, canvasPath, node.id, msg)
                return@launch
            }
            repo.patchCanvasSilent(canvasPath) { doc ->
                TabletopEdits.updateAiPlaceholderState(
                    doc = doc,
                    nodeId = node.id,
                    status = TabletopModelSpec.STATUS_GENERATING,
                    taskId = "",
                    channel = endpoint.channelId,
                    preset = endpoint.preset.raw,
                    error = null,
                )
            }
            launchJob(
                repo = repo,
                canvasPath = canvasPath,
                nodeId = node.id,
                prompt = prompt,
                endpoint = endpoint,
                existingTaskId = null,
                onNotice = onNotice,
            )
        }
    }

    fun resumePendingForCanvas(
        repo: VaultRepository,
        canvasPath: String,
        doc: CanvasDoc,
        config: AiConfig,
        onNotice: (String) -> Unit = {},
    ) {
        for (node in doc.nodes) {
            if (node.tabletopModelSource != TabletopModelSpec.SOURCE_AI_PLACEHOLDER) continue
            val spec = node.tabletopModel ?: continue
            if (spec.status != TabletopModelSpec.STATUS_GENERATING) continue
            if (activeJobs[node.id]?.isActive == true) continue

            val taskId = spec.taskId?.trim().orEmpty()
            val prompt = spec.prompt?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: "AI 3D 模型"

            if (taskId.isEmpty()) {
                scope.launch {
                    markFailed(repo, canvasPath, node.id, "上次生成未完成，可点击重试")
                }
                continue
            }

            val endpoint = resolveResumeEndpoint(config, spec)
            if (endpoint == null) {
                scope.launch {
                    markFailed(repo, canvasPath, node.id, "通道已切换或未配置，无法续接任务")
                }
                continue
            }

            launchJob(
                repo = repo,
                canvasPath = canvasPath,
                nodeId = node.id,
                prompt = prompt,
                endpoint = endpoint,
                existingTaskId = taskId,
                onNotice = onNotice,
            )
        }
    }

    private fun resolveResumeEndpoint(config: AiConfig, spec: TabletopModelSpec): Model3dEndpoint? {
        val recordedChannel = spec.channel?.trim().orEmpty()
        if (recordedChannel == "cloud") return null
        val presetOverride = spec.preset?.let(Model3dPreset::fromRaw)
        return config.effectiveModel3dEndpoint(presetOverride)
    }

    private fun launchJob(
        repo: VaultRepository,
        canvasPath: String,
        nodeId: String,
        prompt: String,
        endpoint: Model3dEndpoint,
        existingTaskId: String?,
        onNotice: (String) -> Unit,
    ) {
        updateProgress(nodeId, TabletopModelSpec.STATUS_GENERATING, 0, null)
        val job = scope.launch {
            try {
                val taskId = if (!existingTaskId.isNullOrBlank()) {
                    existingTaskId
                } else {
                    val submitted = client.submitTextToModel(endpoint, prompt)
                    if (!isNodeStillPresent(repo, canvasPath, nodeId)) {
                        clearProgress(nodeId)
                        return@launch
                    }
                    repo.patchCanvasSilent(canvasPath) { doc ->
                        TabletopEdits.updateAiPlaceholderState(
                            doc = doc,
                            nodeId = nodeId,
                            status = TabletopModelSpec.STATUS_GENERATING,
                            taskId = submitted.taskId,
                            channel = endpoint.channelId,
                            preset = endpoint.preset.raw,
                            error = null,
                        )
                    }
                    updateProgress(nodeId, TabletopModelSpec.STATUS_GENERATING, 5, null)
                    submitted.taskId
                }

                val startedMs = System.currentTimeMillis()
                var finalState = client.queryTask(endpoint, taskId)
                while (!finalState.isTerminalSuccess && !finalState.isTerminalFailure) {
                    if (!isNodeStillPresent(repo, canvasPath, nodeId)) {
                        clearProgress(nodeId)
                        return@launch
                    }
                    updateProgress(nodeId, TabletopModelSpec.STATUS_GENERATING, finalState.progress.coerceAtLeast(5), null)
                    val elapsed = System.currentTimeMillis() - startedMs
                    if (elapsed >= MAX_GENERATION_MS) {
                        throw AgentError.Timeout
                    }
                    delay(if (elapsed < FAST_POLL_WINDOW_MS) FAST_POLL_INTERVAL_MS else SLOW_POLL_INTERVAL_MS)
                    finalState = client.queryTask(endpoint, taskId)
                }

                if (finalState.isTerminalFailure) {
                    val reason = finalState.errorMessage?.takeIf { it.isNotBlank() } ?: "云端生成失败"
                    markFailed(repo, canvasPath, nodeId, reason)
                    notifyMain(onNotice, "3D 模型「${prompt.take(12)}」生成失败：$reason")
                    return@launch
                }

                if (!isNodeStillPresent(repo, canvasPath, nodeId)) {
                    clearProgress(nodeId)
                    return@launch
                }

                updateProgress(nodeId, TabletopModelSpec.STATUS_GENERATING, 98, null)
                val bytes = client.downloadGlb(endpoint, finalState)

                if (!isNodeStillPresent(repo, canvasPath, nodeId)) {
                    clearProgress(nodeId)
                    return@launch
                }

                val attachmentPath = withContext(Dispatchers.Main.immediate) {
                    repo.addAttachment(sanitizedBaseName(prompt), "glb", bytes)
                }
                repo.patchCanvasSilent(canvasPath) { doc ->
                    TabletopEdits.upgradeAiPlaceholderToFileModel(doc, nodeId, attachmentPath)
                }
                clearProgress(nodeId)
                notifyMain(onNotice, "3D 模型「${prompt.take(12)}」已生成并添加到沙盘")
            } catch (ce: CancellationException) {
                clearProgress(nodeId)
                throw ce
            } catch (t: Throwable) {
                val msg = formatErrorMessage(t)
                markFailed(repo, canvasPath, nodeId, msg)
                notifyMain(onNotice, "3D 模型生成失败：$msg")
            } finally {
                activeJobs.remove(nodeId)
            }
        }
        activeJobs[nodeId] = job
    }

    private suspend fun isNodeStillPresent(repo: VaultRepository, canvasPath: String, nodeId: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val opened = repo.openedCanvas(canvasPath)
            if (opened != null) {
                opened.doc.node(nodeId)?.tabletopModelSource == TabletopModelSpec.SOURCE_AI_PLACEHOLDER
            } else {
                // 画布暂时关闭时允许继续跑完；最终升级会再次检查磁盘节点是否仍在
                repo.index.files[canvasPath] != null
            }
        }

    private suspend fun markFailed(repo: VaultRepository, canvasPath: String, nodeId: String, reason: String) {
        val cleanReason = reason.trim().take(80).ifEmpty { "生成失败" }
        repo.patchCanvasSilent(canvasPath) { doc ->
            TabletopEdits.updateAiPlaceholderState(
                doc = doc,
                nodeId = nodeId,
                status = TabletopModelSpec.STATUS_FAILED,
                error = cleanReason,
            )
        }
        updateProgress(nodeId, TabletopModelSpec.STATUS_FAILED, 0, cleanReason)
    }

    private suspend fun notifyMain(onNotice: (String) -> Unit, text: String) {
        withContext(Dispatchers.Main.immediate) {
            onNotice(text)
        }
    }

    private fun updateProgress(nodeId: String, status: String, progress: Int, error: String?) {
        _jobs.update { it + (nodeId to Model3dJobProgress(nodeId, status, progress, error)) }
    }

    private fun clearProgress(nodeId: String) {
        _jobs.update { it - nodeId }
    }

    internal fun sanitizedBaseName(prompt: String): String {
        val cleaned = prompt
            .replace(Regex("[\\\\/:*?\"<>|#^\\[\\]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(28)
            .trim()
        val stamp = SimpleDateFormat("MMdd-HHmmss", Locale.ROOT).format(Date())
        return if (cleaned.isNotEmpty()) "$cleaned-$stamp" else "ai-model-$stamp"
    }

    private fun formatErrorMessage(t: Throwable): String = when (t) {
        is AgentError.Http -> t.detail.ifBlank { "服务返回 ${t.status}" }
        is AgentError.Timeout -> "生成超时，请稍后重试"
        is AgentError.Transport -> "网络不可用，请检查连接"
        is AgentError.BadResponse -> t.message ?: "服务响应异常"
        else -> (t.message ?: "生成失败").take(60)
    }
}
