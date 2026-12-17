package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PreparedVisionImage(
    val sha256: String,
    val payload: VisionImagePayload,
)

fun interface VisionImageLoader {
    suspend fun load(resolvedPath: String): PreparedVisionImage?
}

sealed interface VisionReadOutcome {
    data class Success(val path: String, val sha256: String, val result: VisionResult) : VisionReadOutcome
    data object NotConfigured : VisionReadOutcome
    data class LimitExceeded(val message: String) : VisionReadOutcome
    data class NotFound(val requestedPath: String) : VisionReadOutcome
    data class Failed(val message: String, val error: AgentError? = null) : VisionReadOutcome
}

/**
 * 统一读图引擎（纯 JVM）：
 * - 支持精确路径、`VaultIndex.resolve`、`![[...]]` 剥离与 `FileKind.IMAGE` 校验；
 * - `focus` 为空且非强制刷新时先查 `VisionCache`，命中即返回并标记 `cached = true`，未命中调用视觉模型后写回；
 * - `focus` 非空时穿透缓存直调视觉模型，且绝不覆盖通用缓存。
 */
class VisionReader(
    private val indexProvider: () -> VaultIndex,
    private val loader: VisionImageLoader,
    private val cache: VisionCache?,
    private val modelProvider: () -> VisionModel?,
    private val sha256Provider: (suspend (resolvedPath: String) -> String?)? = null,
    private val captureModeProvider: (suspend (resolvedPath: String) -> String?)? = null,
) {
    fun resolveImagePath(rawPath: String): String? {
        var s = rawPath.trim()
        if (s.startsWith("![[") && s.endsWith("]]")) {
            s = s.substring(3, s.length - 2)
        } else if (s.startsWith("[[") && s.endsWith("]]")) {
            s = s.substring(2, s.length - 2)
        }
        s = s.substringBefore('|').substringBefore('#').trim().trimStart('/')
        if (s.isEmpty()) return null

        val index = indexProvider()
        val normalized = VaultPaths.normalize(s)
        val candidates = listOf(s, normalized, VaultPaths.urlDecode(s), VaultPaths.urlDecode(normalized))
            .filter { it.isNotEmpty() }
            .distinct()

        for (candidate in candidates) {
            if (index.files[candidate]?.kind == FileKind.IMAGE) return candidate
        }
        for (candidate in candidates) {
            val resolved = index.resolve(candidate) ?: continue
            if (FileKind.of(resolved) == FileKind.IMAGE && index.files[resolved] != null) return resolved
        }
        return null
    }

    /** 仅查询本地缓存（不加载模型也不触发网络请求）；命中返回带 `cached = true` 的结果，未命中返回 null。 */
    suspend fun readCachedOnly(rawPath: String): VisionReadOutcome.Success? {
        val resolvedPath = resolveImagePath(rawPath) ?: return null
        val activeCache = cache ?: return null
        val sha256 = sha256Provider?.invoke(resolvedPath)
            ?: loader.load(resolvedPath)?.sha256
            ?: return null
        val hit = activeCache.get(sha256) ?: return null
        return VisionReadOutcome.Success(resolvedPath, sha256, hit.copy(cached = true))
    }

    /** 读取拍摄时的光学框选模式（`"document"` / `"scene"` / `null`）。 */
    suspend fun inspectCaptureMode(rawPath: String): String? {
        val resolvedPath = resolveImagePath(rawPath) ?: return null
        return captureModeProvider?.invoke(resolvedPath)
    }

    suspend fun read(
        rawPath: String,
        focus: String? = null,
        forceRefresh: Boolean = false,
    ): VisionReadOutcome = readInternal(rawPath, focus, forceRefresh, onUncachedRequired = { true })

    internal suspend fun readInternal(
        rawPath: String,
        focus: String? = null,
        forceRefresh: Boolean = false,
        onUncachedRequired: suspend () -> Boolean,
    ): VisionReadOutcome {
        val resolvedPath = resolveImagePath(rawPath) ?: return VisionReadOutcome.NotFound(rawPath)
        val prepared = loader.load(resolvedPath) ?: return VisionReadOutcome.NotFound(rawPath)
        val cleanFocus = focus?.trim()?.takeIf { it.isNotEmpty() }

        if (cleanFocus == null && !forceRefresh && cache != null) {
            cache.get(prepared.sha256)?.let { hit ->
                return VisionReadOutcome.Success(resolvedPath, prepared.sha256, hit.copy(cached = true))
            }
        }

        val model = modelProvider() ?: return VisionReadOutcome.NotConfigured
        if (!onUncachedRequired()) {
            return VisionReadOutcome.LimitExceeded("本轮原图精读次数已达上限，请先基于已读取内容继续处理")
        }

        val modeHint = if (cleanFocus == null) captureModeProvider?.invoke(resolvedPath) else null
        val result = try {
            model.analyze(prepared.payload, cleanFocus, modeHint)
        } catch (e: CancellationException) {
            throw e
        } catch (_: AgentError.NotConfigured) {
            return VisionReadOutcome.NotConfigured
        } catch (e: AgentError) {
            return VisionReadOutcome.Failed(errorMessage(e), e)
        } catch (_: Exception) {
            return VisionReadOutcome.Failed("读图失败，请重试")
        }

        val fresh = result.copy(cached = false)
        if (cleanFocus == null) {
            cache?.put(prepared.sha256, fresh)
        }
        return VisionReadOutcome.Success(resolvedPath, prepared.sha256, fresh)
    }

    private fun errorMessage(e: AgentError): String = when (e) {
        AgentError.Timeout -> "视觉模型请求超时，请再试一次"
        AgentError.NotConfigured -> "尚未配置视觉模型"
        is AgentError.BadResponse -> "视觉模型返回格式异常"
        is AgentError.Transport -> "网络请求失败，请检查视觉模型连接"
        is AgentError.Http -> when (e.status) {
            401, 403 -> "视觉模型 Key 无效或没有权限（${e.status}）"
            404 -> "视觉模型地址或模型名不对（404）"
            429 -> "视觉模型请求过于频繁或额度不足（429）"
            else -> e.detail.ifBlank { "视觉模型服务返回 ${e.status}" }
        }
    }
}

/**
 * 单次 Agent 运行的读图会话：提供并发闸门与总调用 / 非缓存调用上限保护。
 */
class VisionReadSession(
    private val reader: VisionReader,
    private val maxTotalCalls: Int = VisionTuning.MAX_CALLS_PER_RUN,
    private val maxUncachedCalls: Int = VisionTuning.MAX_UNCACHED_CALLS_PER_RUN,
    maxConcurrency: Int = VisionTuning.MAX_CONCURRENCY,
) {
    private val mutex = Mutex()
    private val gate = ConcurrencyGate(maxConcurrency)
    private var totalCalls = 0
    private var uncachedCalls = 0

    suspend fun read(rawPath: String, focus: String? = null, forceRefresh: Boolean = false): VisionReadOutcome {
        val allowed = mutex.withLock {
            if (totalCalls >= maxTotalCalls) {
                false
            } else {
                totalCalls++
                true
            }
        }
        if (!allowed) {
            return VisionReadOutcome.LimitExceeded("本轮读图次数已达上限（最多 $maxTotalCalls 次）")
        }

        return gate.run {
            reader.readInternal(rawPath, focus, forceRefresh) {
                mutex.withLock {
                    if (uncachedCalls >= maxUncachedCalls) {
                        false
                    } else {
                        uncachedCalls++
                        true
                    }
                }
            }
        }
    }

    /** 并发预读多张图片（受并发闸门与调用上限约束），按输入顺序返回结果。 */
    suspend fun preReadAll(
        rawPaths: List<String>,
        focus: String? = null,
        forceRefresh: Boolean = false,
    ): List<Pair<String, VisionReadOutcome>> = coroutineScope {
        rawPaths.map { path ->
            async { path to read(path, focus = focus, forceRefresh = forceRefresh) }
        }.awaitAll()
    }

    suspend fun readToolReply(rawPath: String, focus: String? = null): JObject =
        when (val outcome = read(rawPath, focus)) {
            is VisionReadOutcome.Success -> outcome.result.toToolReply(outcome.path, focus)
            VisionReadOutcome.NotConfigured -> jobj(
                "not_configured" to true,
                "error" to "尚未配置视觉模型，请在设置 → AI 服务中配置视觉模型（或开启复用主大模型）。",
            )
            is VisionReadOutcome.LimitExceeded -> jobj(
                "limit_exceeded" to true,
                "error" to outcome.message,
            )
            is VisionReadOutcome.NotFound -> jobj(
                "not_found" to true,
                "path" to outcome.requestedPath,
                "error" to "找不到图片：${outcome.requestedPath}",
            )
            is VisionReadOutcome.Failed -> jobj("error" to outcome.message)
        }
}
