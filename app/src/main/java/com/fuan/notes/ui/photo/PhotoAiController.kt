package com.fuan.notes.ui.photo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiJson
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.FrontmatterTags
import com.fuan.notes.core.ai.NoteDraft
import com.fuan.notes.core.ai.OpenAiChatModel
import com.fuan.notes.core.ai.VisionReadOutcome
import com.fuan.notes.core.ai.VisionReadSession
import com.fuan.notes.core.ai.VisionResult
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.ai.VoiceEndMode
import com.fuan.notes.core.ai.jobj
import com.fuan.notes.core.ai.obj
import com.fuan.notes.core.ai.str
import com.fuan.notes.core.ai.strings
import com.fuan.notes.core.ai.takeCodePoints
import com.fuan.notes.core.ai.uniqueNotePath
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.VaultVisionService
import com.fuan.notes.ui.common.InlineVoiceController
import com.fuan.notes.ui.common.PhotoIntentContext
import com.fuan.notes.ui.common.PhotoQuickIntent
import com.fuan.notes.ui.common.PhotoQuickIntentKind
import com.fuan.notes.ui.page.PhotoLightboxOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 从笔记/画布进入灯箱时的跨上下文处理路由结果。 */
internal sealed interface PhotoHostRouteResult {
    /** 已在原笔记/原画布触发修改或预览（灯箱已收起）。 */
    data object HandledInHost : PhotoHostRouteResult

    /** 仅针对图片回答且未修改原文档/画布，留在灯箱右侧展示。 */
    data class AnswerInLightbox(
        val conclusion: String,
        val points: List<String> = emptyList(),
    ) : PhotoHostRouteResult

    /** 回退到纯视觉模型读图结果展示。 */
    data object FallbackToVision : PhotoHostRouteResult

    data class Error(val message: String) : PhotoHostRouteResult
}

internal typealias PhotoHostRouter = suspend (
    path: String,
    origin: PhotoLightboxOrigin,
    canvasNodeId: String?,
    intent: String,
    preRead: VisionResult?,
) -> PhotoHostRouteResult

/** 灯箱单张图片的一轮处理结果（最多保留 5 轮，追问不覆盖原解读）。 */
internal data class PhotoAiTurn(
    val id: Long,
    val path: String,
    val label: String,
    val isOcrOnly: Boolean,
    val question: String?,
    val visionResult: VisionResult?,
    val answerText: String? = null,
    val answerPoints: List<String> = emptyList(),
) {
    fun displayText(): String {
        val ans = answerText?.trim().orEmpty()
        if (ans.isNotEmpty()) {
            return buildString {
                append(ans)
                if (answerPoints.isNotEmpty()) {
                    append("\n\n")
                    answerPoints.forEachIndexed { idx, p ->
                        if (idx > 0) append('\n')
                        append("${idx + 1}. $p")
                    }
                }
            }
        }
        val vr = visionResult ?: return ""
        return vr.formatForDisplay(extractOcrOnly = isOcrOnly)
    }

    fun exportBodyText(): String {
        val ans = answerText?.trim().orEmpty()
        if (ans.isNotEmpty()) return displayText()
        val vr = visionResult ?: return ""
        return vr.formatBodyWithoutTags(extractOcrOnly = isOcrOnly)
    }
}

/**
 * 灯箱与独立看图浮窗共用的「AI 读图」控制器：
 * - 打开时仅检查 `.fuan/vision-cache/<sha256>.json` 缓存，**无缓存时不自动跑**；
 * - 语音输入完全复用 [InlineVoiceController]（[VoiceAgentRunner] + 设置页 `VoicePrefs.endMode`）；
 * - 保留每张图多轮历史，追问不互覆盖；
 * - 从笔记/画布进入灯箱时支持经 [hostRouter] 直接修改所在笔记或画布。
 */
internal class PhotoAiController(
    private val repo: VaultRepository,
    private val context: Context,
    private val scope: CoroutineScope,
    private val notify: (String, String?, (() -> Unit)?) -> Unit,
    val isStandaloneWindow: Boolean = false,
    private val hostRouter: PhotoHostRouter? = null,
) {
    var isOpen by mutableStateOf(false)
        private set
    var currentPath by mutableStateOf<String?>(null)
        private set
    var currentOrigin by mutableStateOf(PhotoLightboxOrigin.LIBRARY)
        private set
    var currentCanvasNodeId by mutableStateOf<String?>(null)
        private set

    var questionInput by mutableStateOf("")
    var loading by mutableStateOf(false)
        private set
    var loadingMessage by mutableStateOf("正在读图分析…")
        private set
    var missingVisionConfig by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var statusToast by mutableStateOf<String?>(null)
        private set

    private val historyByPath = mutableStateMapOf<String, List<PhotoAiTurn>>()
    private val selectedTurnIdByPath = mutableStateMapOf<String, Long>()
    private val captureModeByPath = mutableStateMapOf<String, String>()

    val currentTurns: List<PhotoAiTurn>
        get() = currentPath?.let { historyByPath[it] }.orEmpty()

    val currentTurn: PhotoAiTurn?
        get() {
            val path = currentPath ?: return null
            val list = historyByPath[path].orEmpty()
            val selectedId = selectedTurnIdByPath[path]
            return list.firstOrNull { it.id == selectedId } ?: list.lastOrNull()
        }

    val currentPreferDocument: Boolean
        get() = currentPath?.let { captureModeByPath[it] } == "document"

    val currentIntentContext: PhotoIntentContext
        get() = when {
            isStandaloneWindow -> PhotoIntentContext.LIGHTBOX_STANDALONE
            currentOrigin == PhotoLightboxOrigin.NOTE -> PhotoIntentContext.LIGHTBOX_NOTE
            currentOrigin == PhotoLightboxOrigin.CANVAS -> PhotoIntentContext.LIGHTBOX_CANVAS
            else -> PhotoIntentContext.LIGHTBOX_STANDALONE
        }

    private var nextTurnId = 1L
    private var readJob: Job? = null
    private var inspectJob: Job? = null
    private var toastJob: Job? = null
    private var disposed = false

    private val voice = InlineVoiceController(
        repo = repo,
        context = context,
        scope = scope,
        onUtterance = { text -> submitCustomIntent(text) },
        onNotice = { msg -> showToast(msg) },
        onMissingSpeechConfig = { showToast("请在设置 → AI 服务中配置语音识别") },
    )

    val voiceState: VoiceAgentRunner.State get() = voice.runnerState
    fun currentVoiceEndMode(): VoiceEndMode = voice.currentEndMode()

    fun refreshConfigStatus() {
        AiServices.init(context)
        missingVisionConfig = !AiServices.config.isVisionReady
    }

    fun openFor(
        path: String,
        origin: PhotoLightboxOrigin = PhotoLightboxOrigin.LIBRARY,
        canvasNodeId: String? = null,
    ) {
        currentOrigin = origin
        currentCanvasNodeId = canvasNodeId
        currentPath = path
        errorMessage = null
        isOpen = true
        refreshConfigStatus()
        inspectPathQuietly(path)
    }

    fun onPathChanged(path: String, canvasNodeId: String? = null) {
        if (currentPath == path && currentCanvasNodeId == canvasNodeId) return
        voice.stop()
        readJob?.cancel()
        readJob = null
        loading = false
        currentPath = path
        currentCanvasNodeId = canvasNodeId
        errorMessage = null
        refreshConfigStatus()
        if (isOpen) {
            inspectPathQuietly(path)
        }
    }

    fun close() {
        voice.stop()
        readJob?.cancel()
        readJob = null
        inspectJob?.cancel()
        inspectJob = null
        loading = false
        errorMessage = null
        isOpen = false
    }

    /** 关闭灯箱切回宿主执行时仅收起面板 UI，不中断正在运行的宿主写操作协程。 */
    fun dismissUiOnly() {
        voice.stop()
        loading = false
        errorMessage = null
        isOpen = false
    }

    fun selectTurn(turnId: Long) {
        val path = currentPath ?: return
        selectedTurnIdByPath[path] = turnId
        errorMessage = null
    }

    fun toggleVoice() {
        if (voice.active) {
            voice.press()
            return
        }
        CloudAiConsent.runWithConsent(context) {
            if (!disposed) voice.press()
        }
    }

    /** 检查拍摄模式并仅加载本地缓存（无缓存时不自动调模型）。 */
    private fun inspectPathQuietly(path: String) {
        inspectJob?.cancel()
        inspectJob = scope.launch {
            try {
                val reader = VaultVisionService.readerFor(repo)
                val mode = reader.inspectCaptureMode(path)
                if (mode != null) captureModeByPath[path] = mode
                if (historyByPath[path].isNullOrEmpty()) {
                    val cached = reader.readCachedOnly(path)
                    if (cached != null && currentPath == path && historyByPath[path].isNullOrEmpty()) {
                        val isDoc = mode == "document" && cached.result.ocrText.isNotBlank()
                        appendTurn(
                            PhotoAiTurn(
                                id = nextTurnId++,
                                path = cached.path,
                                label = if (isDoc) "提取文字" else "解读画面",
                                isOcrOnly = isDoc,
                                question = null,
                                visionResult = cached.result,
                            ),
                            requestPath = path,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "inspectPathQuietly failed for $path", e)
            }
        }
    }

    fun submitQuickIntent(intent: PhotoQuickIntent) {
        val path = currentPath ?: return
        CloudAiConsent.runWithConsent(context) {
            if (disposed || currentPath != path) return@runWithConsent
            when (intent.kind) {
                PhotoQuickIntentKind.VISION_OCR -> runOcr(path, forceRefresh = false)
                PhotoQuickIntentKind.VISION_ANALYZE -> {
                    val focus = if (intent.prompt == "解读画面") null else intent.prompt
                    runVisionOnly(
                        path = path,
                        label = intent.label,
                        isOcrOnly = false,
                        focus = focus,
                        question = focus,
                        forceRefresh = false,
                    )
                }
                PhotoQuickIntentKind.HOST_ACTION, PhotoQuickIntentKind.ORGANIZE_NEW_NOTE -> {
                    runWithHostOrVision(path, label = intent.label, intentText = intent.prompt, allowVisionFallback = false)
                }
            }
        }
    }

    fun submitCustomIntent(rawText: String = questionInput) {
        val path = currentPath ?: return
        val q = rawText.trim()
        if (q.isEmpty()) return
        CloudAiConsent.runWithConsent(context) {
            if (disposed || currentPath != path) return@runWithConsent
            questionInput = ""
            val canRouteToHost = !isStandaloneWindow &&
                hostRouter != null &&
                (currentOrigin == PhotoLightboxOrigin.NOTE || currentOrigin == PhotoLightboxOrigin.CANVAS)
            if (canRouteToHost) {
                runWithHostOrVision(path, label = q.takeCodePoints(12), intentText = q, allowVisionFallback = true)
            } else {
                runVisionOnly(
                    path = path,
                    label = q.takeCodePoints(12),
                    isOcrOnly = false,
                    focus = q,
                    question = q,
                    forceRefresh = false,
                )
            }
        }
    }

    fun refreshCurrent() {
        val path = currentPath ?: return
        CloudAiConsent.runWithConsent(context) {
            if (disposed || currentPath != path) return@runWithConsent
            val turn = currentTurn
            if (turn == null) {
                runVisionOnly(path, label = "解读画面", isOcrOnly = false, focus = null, question = null, forceRefresh = true)
                return@runWithConsent
            }
            when {
                turn.isOcrOnly -> runOcr(path, forceRefresh = true)
                !turn.question.isNullOrBlank() -> runVisionOnly(
                    path = path,
                    label = turn.label,
                    isOcrOnly = false,
                    focus = turn.question,
                    question = turn.question,
                    forceRefresh = true,
                )
                else -> runVisionOnly(
                    path = path,
                    label = "解读画面",
                    isOcrOnly = false,
                    focus = null,
                    question = null,
                    forceRefresh = true,
                )
            }
        }
    }

    private fun runOcr(path: String, forceRefresh: Boolean) {
        val existingVision = historyByPath[path]?.lastOrNull { it.visionResult != null }?.visionResult
        if (!forceRefresh && existingVision != null && existingVision.ocrText.isNotBlank()) {
            appendTurn(
                PhotoAiTurn(
                    id = nextTurnId++,
                    path = path,
                    label = "提取文字",
                    isOcrOnly = true,
                    question = null,
                    visionResult = existingVision,
                ),
                requestPath = path,
            )
            errorMessage = null
            return
        }
        val focus = if (forceRefresh || existingVision != null) {
            "请完整、逐字提取图中所有可见文字（OCR），保留原有的分段、列表或表格结构。"
        } else {
            null
        }
        runVisionOnly(
            path = path,
            label = "提取文字",
            isOcrOnly = true,
            focus = focus,
            question = null,
            forceRefresh = forceRefresh,
        )
    }

    private fun runVisionOnly(
        path: String,
        label: String,
        isOcrOnly: Boolean,
        focus: String?,
        question: String?,
        forceRefresh: Boolean,
    ) {
        refreshConfigStatus()
        if (missingVisionConfig) {
            errorMessage = null
            return
        }
        readJob?.cancel()
        loading = true
        loadingMessage = if (!question.isNullOrBlank()) "正在针对要求精读原图…" else "正在读图分析…"
        errorMessage = null
        readJob = scope.launch {
            try {
                val reader = VaultVisionService.readerFor(repo)
                when (val outcome = reader.read(path, focus = focus, forceRefresh = forceRefresh)) {
                    is VisionReadOutcome.Success -> {
                        if (currentPath == path || currentPath == outcome.path) {
                            appendTurn(
                                PhotoAiTurn(
                                    id = nextTurnId++,
                                    path = outcome.path,
                                    label = label,
                                    isOcrOnly = isOcrOnly,
                                    question = question,
                                    visionResult = outcome.result,
                                ),
                                requestPath = path,
                            )
                            missingVisionConfig = false
                            errorMessage = null
                        }
                    }
                    VisionReadOutcome.NotConfigured -> {
                        missingVisionConfig = true
                        errorMessage = null
                    }
                    is VisionReadOutcome.LimitExceeded -> errorMessage = outcome.message
                    is VisionReadOutcome.NotFound -> errorMessage = "找不到或无法读取图片：${VaultPaths.fileName(outcome.requestedPath)}"
                    is VisionReadOutcome.Failed -> errorMessage = outcome.message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "runVisionOnly failed for $path", e)
                if (currentPath == path) {
                    errorMessage = e.message?.takeIf { it.isNotBlank() } ?: "读图失败，请稍后重试"
                }
            } finally {
                loading = false
            }
        }
    }

    private fun runWithHostOrVision(
        path: String,
        label: String,
        intentText: String,
        allowVisionFallback: Boolean,
    ) {
        AiServices.init(context)
        val config = AiServices.config
        missingVisionConfig = !config.isVisionReady
        if (missingVisionConfig) {
            errorMessage = null
            return
        }
        val router = hostRouter
        if (router == null || !config.isConfigured(AiService.LLM)) {
            if (allowVisionFallback) {
                runVisionOnly(
                    path = path,
                    label = label,
                    isOcrOnly = false,
                    focus = intentText,
                    question = intentText,
                    forceRefresh = false,
                )
            } else {
                errorMessage = "当前操作需要大模型协同，请前往设置 → AI 服务配置大模型。"
            }
            return
        }

        readJob?.cancel()
        loading = true
        loadingMessage = "正在结合当前内容读取照片…"
        errorMessage = null
        val origin = currentOrigin
        val nodeId = currentCanvasNodeId
        readJob = scope.launch {
            try {
                val reader = VaultVisionService.readerFor(repo)
                val focus = if (allowVisionFallback) intentText else null
                val preRead = when (val outcome = reader.read(path, focus = focus, forceRefresh = false)) {
                    is VisionReadOutcome.Success -> outcome.result
                    VisionReadOutcome.NotConfigured -> {
                        missingVisionConfig = true
                        return@launch
                    }
                    is VisionReadOutcome.LimitExceeded -> {
                        errorMessage = outcome.message
                        return@launch
                    }
                    is VisionReadOutcome.NotFound -> {
                        errorMessage = "找不到或无法读取图片：${VaultPaths.fileName(outcome.requestedPath)}"
                        return@launch
                    }
                    is VisionReadOutcome.Failed -> {
                        errorMessage = outcome.message
                        return@launch
                    }
                }

                when (val routeResult = router(path, origin, nodeId, intentText, preRead)) {
                    PhotoHostRouteResult.HandledInHost -> Unit
                    is PhotoHostRouteResult.AnswerInLightbox -> {
                        if (currentPath == path) {
                            appendTurn(
                                PhotoAiTurn(
                                    id = nextTurnId++,
                                    path = path,
                                    label = label,
                                    isOcrOnly = false,
                                    question = intentText,
                                    visionResult = preRead,
                                    answerText = routeResult.conclusion,
                                    answerPoints = routeResult.points,
                                ),
                                requestPath = path,
                            )
                        }
                    }
                    PhotoHostRouteResult.FallbackToVision -> {
                        if (currentPath == path) {
                            appendTurn(
                                PhotoAiTurn(
                                    id = nextTurnId++,
                                    path = path,
                                    label = label,
                                    isOcrOnly = false,
                                    question = intentText,
                                    visionResult = preRead,
                                ),
                                requestPath = path,
                            )
                        }
                    }
                    is PhotoHostRouteResult.Error -> errorMessage = routeResult.message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "runWithHostOrVision failed for $path", e)
                if (currentPath == path) {
                    errorMessage = e.message?.takeIf { it.isNotBlank() } ?: "读图处理失败，请稍后重试"
                }
            } finally {
                loading = false
            }
        }
    }

    private fun appendTurn(turn: PhotoAiTurn, requestPath: String) {
        val current = historyByPath[requestPath].orEmpty().toMutableList()
        current.add(turn)
        while (current.size > MAX_TURNS_PER_PHOTO) current.removeAt(0)
        historyByPath[requestPath] = current
        selectedTurnIdByPath[requestPath] = turn.id
        if (turn.path != requestPath) {
            historyByPath[turn.path] = current
            selectedTurnIdByPath[turn.path] = turn.id
        }
    }

    fun copyResult() {
        val turn = currentTurn ?: return
        val text = turn.displayText().trim()
        if (text.isBlank()) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("FUAN Vision", text))
        showToast("已复制到剪贴板")
    }

    /** 构造插入当前笔记的文本：若笔记已包含 `![[文件名]]`，绝不重复插图。 */
    fun buildMarkdownForNoteInsert(alreadyContainsImage: Boolean): String? {
        val turn = currentTurn ?: return null
        val body = turn.exportBodyText().trim()
        if (body.isBlank()) return null
        val fileName = VaultPaths.fileName(turn.path)
        return buildString {
            if (!alreadyContainsImage) {
                append("![[").append(fileName).append("]]\n\n")
            }
            if (!turn.question.isNullOrBlank()) {
                append("> 要求：").append(turn.question).append("\n\n")
            }
            append(body)
        }
    }

    /** 构造生成画布便签的纯文本（绝不夹带裸 `![[...]]` 语法）。 */
    fun buildTextForCanvasSticky(): String? {
        val turn = currentTurn ?: return null
        val body = turn.exportBodyText().trim()
        if (body.isBlank()) return null
        return buildString {
            if (!turn.question.isNullOrBlank()) {
                append(turn.question).append("\n\n")
            }
            append(body)
        }
    }

    private fun showToast(text: String) {
        toastJob?.cancel()
        statusToast = text
        toastJob = scope.launch {
            delay(2400)
            if (statusToast == text) statusToast = null
        }
    }

    fun dispose() {
        disposed = true
        voice.dispose()
        readJob?.cancel()
        inspectJob?.cancel()
        toastJob?.cancel()
    }

    companion object {
        private const val TAG = "PhotoAiController"
        private const val MAX_TURNS_PER_PHOTO = 5
    }
}

/**
 * 统一「AI 读图 → 整理为新笔记预览」控制器（起始页/侧栏拍后 + 灯箱「整理为新笔记」共用）：
 * - 并发预读目标照片（有具体要求时携带 `focus` 穿透精读），交大模型按用户意图整理为结构化 Markdown；
 * - 写规范 YAML `tags` frontmatter，右侧展示预览，支持「调整要求」「放弃」「创建并打开」。
 */
internal class StartPagePhotoAiController(
    private val repo: VaultRepository,
    private val context: Context,
    private val scope: CoroutineScope,
    private val notify: (String, String?, (() -> Unit)?) -> Unit,
) {
    var isOpen by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var progressText by mutableStateOf<String?>(null)
        private set
    var pendingDraft by mutableStateOf<NoteDraft?>(null)
        private set
    var creating by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var adjustIntentMode by mutableStateOf(false)
        private set
    var intentInput by mutableStateOf("")
    var preferDocument by mutableStateOf(false)
        private set

    private var lastPaths: List<String> = emptyList()
    private var lastFolder: String = ""
    private var lastIntent: String? = null
    private var lastOpenSettings: () -> Unit = {}
    private var organizeJob: Job? = null
    private var disposed = false

    private val voice = InlineVoiceController(
        repo = repo,
        context = context,
        scope = scope,
        onUtterance = { spoken ->
            intentInput = spoken
            if (lastPaths.isNotEmpty()) {
                startOrganize(lastPaths, lastFolder, spoken, lastOpenSettings)
            }
        },
        onNotice = { msg -> notify(msg, null, null) },
        onMissingSpeechConfig = { notify("请在设置 → AI 服务中配置语音识别", "去设置", lastOpenSettings) },
    )

    val voiceState: VoiceAgentRunner.State get() = voice.runnerState
    fun currentVoiceEndMode(): VoiceEndMode = voice.currentEndMode()
    fun toggleVoice() {
        if (voice.active) {
            voice.press()
            return
        }
        CloudAiConsent.runWithConsent(context) {
            if (!disposed) voice.press()
        }
    }

    fun startOrganize(
        paths: List<String>,
        folderPath: String,
        userIntent: String? = null,
        onOpenSettings: () -> Unit,
        fallbackVisionResult: VisionResult? = null,
        fallbackQuestion: String? = null,
        fallbackOcrOnly: Boolean = false,
    ) {
        val validPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }
        if (validPaths.isEmpty()) return

        AiServices.init(context)
        val config = AiServices.config
        val cleanIntent = userIntent?.trim()?.takeIf { it.isNotEmpty() }

        // 若未配大模型，但从灯箱传入了现成视觉结果，直接生成规范 Markdown 走预览确认
        if (!config.isConfigured(AiService.LLM) && fallbackVisionResult != null) {
            val baseSource = fallbackVisionResult.summary.ifBlank { VaultPaths.title(validPaths.first()) }
            val baseTitle = NoteDraft.sanitizedTitle(baseSource.takeCodePoints(28))
            val targetDir = folderPath.trim('/').takeUnless { it == "附件" } ?: ""
            val finalPath = uniqueNotePath(targetDir, baseTitle, repo.index)
            val title = VaultPaths.title(finalPath)
            val fullContent = fallbackVisionResult.toStructuredNoteMarkdown(
                imagePaths = validPaths,
                title = title,
                question = fallbackQuestion,
                extractOcrOnly = fallbackOcrOnly,
            )
            lastPaths = validPaths
            lastFolder = targetDir
            lastIntent = cleanIntent
            lastOpenSettings = onOpenSettings
            adjustIntentMode = false
            errorMessage = null
            busy = false
            pendingDraft = NoteDraft(validPaths, title, finalPath, fullContent)
            isOpen = true
            return
        }

        CloudAiConsent.runWithConsent(context) {
            if (disposed) return@runWithConsent
            AiServices.init(context)
            val latestConfig = AiServices.config
            val missing = buildList {
                if (!latestConfig.isConfigured(AiService.LLM)) add("大模型")
                if (!latestConfig.isVisionReady) add("视觉模型")
            }
            if (missing.isNotEmpty()) {
                notify("请在设置 → AI 服务中配置${missing.joinToString("和")}", "去设置", onOpenSettings)
                return@runWithConsent
            }

            lastPaths = validPaths
            lastFolder = folderPath
            lastIntent = cleanIntent
            if (cleanIntent != null) intentInput = cleanIntent
            lastOpenSettings = onOpenSettings
            organizeJob?.cancel()
            voice.stop()
            adjustIntentMode = false
            isOpen = true
            busy = true
            pendingDraft = null
            errorMessage = null
            progressText = "正在读取 ${validPaths.size} 张照片…"

            organizeJob = scope.launch {
                try {
                    val reader = VaultVisionService.readerFor(repo)
                    preferDocument = validPaths.any { reader.inspectCaptureMode(it) == "document" }
                    val session = VisionReadSession(reader)
                    val outcomes = session.preReadAll(validPaths, focus = cleanIntent)
                    val readings = mutableListOf<Pair<String, VisionResult>>()
                    for ((_, outcome) in outcomes) {
                        when (outcome) {
                            is VisionReadOutcome.Success -> readings += outcome.path to outcome.result
                            VisionReadOutcome.NotConfigured -> {
                                isOpen = false
                                notify("请在设置 → AI 服务中配置视觉模型", "去设置", onOpenSettings)
                                return@launch
                            }
                            is VisionReadOutcome.Failed -> {
                                errorMessage = outcome.message
                                return@launch
                            }
                            is VisionReadOutcome.NotFound -> {
                                errorMessage = "找不到照片：${VaultPaths.fileName(outcome.requestedPath)}"
                                return@launch
                            }
                            is VisionReadOutcome.LimitExceeded -> {
                                errorMessage = outcome.message
                                return@launch
                            }
                        }
                    }

                    progressText = "正在按你的要求整理笔记…"
                    val draft = synthesizeDraft(latestConfig, readings, folderPath, cleanIntent)
                    if (!coroutineContext.isActive || disposed || !isOpen) return@launch
                    pendingDraft = draft
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorMessage = e.message ?: "整理失败，请重试"
                } finally {
                    busy = false
                    progressText = null
                }
            }
        }
    }

    fun enterAdjustIntent() {
        intentInput = lastIntent.orEmpty()
        adjustIntentMode = true
        errorMessage = null
    }

    fun cancelAdjustIntent() {
        voice.stop()
        adjustIntentMode = false
    }

    fun submitAdjustedIntent(rawIntent: String = intentInput) {
        if (lastPaths.isEmpty()) return
        startOrganize(lastPaths, lastFolder, rawIntent, lastOpenSettings)
    }

    fun retry() {
        if (lastPaths.isNotEmpty()) {
            startOrganize(lastPaths, lastFolder, lastIntent, lastOpenSettings)
        }
    }

    fun confirmCreate(onOpened: (String) -> Unit) {
        val draft = pendingDraft ?: return
        if (creating) return
        creating = true
        scope.launch {
            try {
                val targetPath = if (repo.index.files.keys.any { it.equals(draft.path, ignoreCase = true) }) {
                    uniqueNotePath(VaultPaths.parent(draft.path), VaultPaths.title(draft.path), repo.index)
                } else {
                    draft.path
                }
                val created = repo.aiCreateNote(targetPath, draft.content)
                pendingDraft = null
                adjustIntentMode = false
                isOpen = false
                notify("已新建「${VaultPaths.title(created)}」", null, null)
                onOpened(created)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "创建笔记失败"
            } finally {
                creating = false
            }
        }
    }

    fun discard() {
        voice.stop()
        organizeJob?.cancel()
        organizeJob = null
        busy = false
        creating = false
        adjustIntentMode = false
        pendingDraft = null
        errorMessage = null
        isOpen = false
    }

    private suspend fun synthesizeDraft(
        config: AiConfig,
        readings: List<Pair<String, VisionResult>>,
        folderPath: String,
        userIntent: String?,
    ): NoteDraft {
        val dir = folderPath.trim('/').takeUnless { it == "附件" } ?: ""
        val payload = jobj(
            "user_intent" to (userIntent ?: "请整理成结构清晰、便于后续查阅的中文笔记"),
            "photos" to readings.map { (path, vr) ->
                jobj(
                    "path" to path,
                    "embed" to "![[${VaultPaths.fileName(path)}]]",
                    "summary" to vr.summary,
                    "ocr_text" to vr.ocrText,
                    "scene_type" to vr.sceneType,
                    "tags" to vr.tags,
                    "details" to vr.details,
                )
            },
        )
        val systemPrompt = """你是 浮案 空间笔记整理助手。请严格围绕 user_intent（用户要求），结合多张照片的视觉识别结果，整理成一篇中文 Markdown 笔记。
只返回一个 JSON 对象：{"title":"简短笔记标题","tags":["可选2到4个简短标签不带#"],"content":"Markdown正文"}。
要求：
1. 严格满足 user_intent 的重点、结构或体裁要求；
2. 正文必须包含每张照片对应的 ![[文件名]] 嵌入语法作为原图溯源（放在相关段落或小节旁）；
3. 如有待办事项使用 `- [ ] `，如有代码或清单保留原格式；
4. 不要在正文开头重复写一级标题，也不要在正文末尾写「标签：#xxx」（标签放到 JSON 的 tags 数组里），不要虚构图片里没有的信息。"""

        val llmOutcome = try {
            val model = OpenAiChatModel(config)
            val turn = model.complete(
                messages = listOf(
                    jobj("role" to "system", "content" to systemPrompt),
                    jobj("role" to "user", "content" to AiJson.write(payload)),
                ),
                tools = emptyList(),
            )
            val text = turn.content?.trim().orEmpty()
            val stripped = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val parsed = AiJson.parseOrNull(stripped).obj
            val title = parsed?.get("title").str?.trim()?.takeIf { it.isNotEmpty() }
            val content = parsed?.get("content").str?.trim()?.takeIf { it.isNotEmpty() }
            val tags = parsed?.get("tags").strings.orEmpty()
                .map(FrontmatterTags::normalize)
                .filter { it.isNotEmpty() }
                .let(FrontmatterTags::dedupe)
            if (title != null && content != null) Triple(title, content, tags) else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "synthesizeDraft LLM fallback", e)
            null
        }

        val fallbackTitle = readings.firstOrNull()?.second?.summary?.takeCodePoints(20)
            ?.ifBlank { null } ?: "拍照笔记"
        val rawTitle = llmOutcome?.first ?: fallbackTitle
        val rawBody = llmOutcome?.second ?: buildFallbackMarkdown(readings)
        val ensuredBody = ensureEmbedsPresent(rawBody, readings.map { it.first })
        val mergedTags = (llmOutcome?.third ?: readings.flatMap { it.second.tags })
            .map(FrontmatterTags::normalize)
            .filter { it.isNotEmpty() }
            .let(FrontmatterTags::dedupe)
            .take(5)

        val base = NoteDraft.sanitizedTitle(rawTitle)
        val finalPath = uniqueNotePath(dir, base, repo.index)
        val title = VaultPaths.title(finalPath)
        val bodyWithHeading = if (ensuredBody.trimStart().startsWith("# ")) {
            ensuredBody.trimEnd() + "\n"
        } else {
            "# $title\n\n${ensuredBody.trim()}\n"
        }
        val finalContent = when (val fm = FrontmatterTags.edit(bodyWithHeading, add = mergedTags)) {
            is FrontmatterTags.Result.Changed -> fm.text
            else -> bodyWithHeading
        }
        return NoteDraft(
            sources = readings.map { it.first },
            title = title,
            path = finalPath,
            content = finalContent,
        )
    }

    private fun buildFallbackMarkdown(readings: List<Pair<String, VisionResult>>): String =
        readings.mapIndexed { idx, (path, vr) ->
            buildString {
                if (readings.size > 1) append("## 照片 ${idx + 1}\n\n")
                append("![[${VaultPaths.fileName(path)}]]\n\n")
                val body = vr.formatBodyWithoutTags(extractOcrOnly = false)
                if (body.isNotBlank()) append(body)
            }.trim()
        }.joinToString("\n\n")

    private fun ensureEmbedsPresent(body: String, paths: List<String>): String {
        val missing = paths.map { VaultPaths.fileName(it) }
            .distinct()
            .filter { name -> !body.contains("![[$name]]") }
        if (missing.isEmpty()) return body
        val suffix = missing.joinToString("\n") { "![[$it]]" }
        return "${body.trimEnd()}\n\n$suffix"
    }

    fun dispose() {
        disposed = true
        voice.dispose()
        organizeJob?.cancel()
    }

    private companion object {
        private const val TAG = "StartPagePhotoAi"
    }
}
