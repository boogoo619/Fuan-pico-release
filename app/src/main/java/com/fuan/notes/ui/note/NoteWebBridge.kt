package com.fuan.notes.ui.note

import com.fuan.notes.core.ai.NoteAiJournal
import com.fuan.notes.core.ai.NotePatch
import com.fuan.notes.core.json.Json
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.settings.NoteDisplayState
import com.fuan.notes.core.settings.NotePageWidth
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.TextDelta

data class WebSelection(val anchor: Int, val head: Int)

data class WebViewStateSnapshot(
    val anchor: Int,
    val head: Int,
    val scrollTop: Double,
)

data class WebAiChange(
    val index: Int,
    val start: Int,
    val end: Int,
    val sourceStart: Int,
    val original: String,
    val replacement: String,
)

data class WebAiPatch(
    val source: String,
    val result: String,
    val changes: List<WebAiChange>,
)

data class WebAiTagDiff(
    val add: List<String>,
    val remove: List<String>,
)

data class WebAiReview(
    val patch: WebAiPatch?,
    val tagDiff: WebAiTagDiff?,
    val activeIndex: Int,
    val showOriginal: Boolean,
    val conflictAt: Int?,
)

data class WebEditorConfig(
    val editing: Boolean,
    val source: Boolean,
    val theme: String,
    val size: Int,
    val pageWidth: String = NotePageWidth.STANDARD.raw,
    val compact: Boolean,
    val missing: List<String>,
    val stereoTargets: List<String> = emptyList(),
    val readOnly: Boolean,
    val reduceMotion: Boolean,
)

data class WebStartPayload(
    val clientId: String,
    val text: String,
    val revision: Long,
    val selection: WebSelection,
    val scrollTop: Double,
    val config: WebEditorConfig,
    val aiReview: WebAiReview? = null,
)

sealed interface WebBridgeEvent {
    val clientId: String

    data class Ready(override val clientId: String) : WebBridgeEvent

    data class Change(
        override val clientId: String,
        val baseRevision: Long,
        val changes: List<TextDelta>,
        val selection: WebSelection?,
    ) : WebBridgeEvent

    data class History(
        override val clientId: String,
        val canUndo: Boolean,
        val canRedo: Boolean,
    ) : WebBridgeEvent

    data class Viewport(
        override val clientId: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val visibleOffset: Int,
        val scrollTop: Double?,
    ) : WebBridgeEvent

    data class EnterEditAt(
        override val clientId: String,
        val offset: Int,
    ) : WebBridgeEvent

    data class Link(
        override val clientId: String,
        val target: String,
        val newWindow: Boolean,
    ) : WebBridgeEvent

    data class ContextMenu(
        override val clientId: String,
        val kind: String,
        val target: String?,
        val text: String?,
        val xDp: Float,
        val yDp: Float,
    ) : WebBridgeEvent

    data class Tag(
        override val clientId: String,
        val tag: String,
    ) : WebBridgeEvent

    data class Image(
        override val clientId: String,
        val target: String,
    ) : WebBridgeEvent

    data class TaskDone(override val clientId: String) : WebBridgeEvent

    data class Shortcut(
        override val clientId: String,
        val name: String,
    ) : WebBridgeEvent

    data class Flush(override val clientId: String) : WebBridgeEvent

    data class JsError(
        override val clientId: String,
        val message: String,
    ) : WebBridgeEvent

    data class AiChangeBounds(
        override val clientId: String,
        val topPx: Float,
        val bottomPx: Float,
        val viewportHeightPx: Float,
        val visible: Boolean,
    ) : WebBridgeEvent

    data class AiSelectChange(
        override val clientId: String,
        val index: Int,
    ) : WebBridgeEvent
}

/**
 * Kotlin ↔ WebView(CodeMirror 6) 类型安全桥接编解码器（纯 JVM 实现，便于单元测试）。
 */
object NoteWebBridge {

    private val EXTERNAL_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val ALLOWED_EXTERNAL_SCHEMES = setOf("https", "http", "mailto")

    fun buildStartScript(payload: WebStartPayload): String {
        val map = linkedMapOf<String, Any?>(
            "clientId" to payload.clientId,
            "text" to payload.text,
            "revision" to payload.revision,
            "selection" to linkedMapOf(
                "anchor" to payload.selection.anchor,
                "head" to payload.selection.head,
            ),
            "scrollTop" to payload.scrollTop,
            "config" to configMap(payload.config),
            "aiReview" to payload.aiReview?.let(::aiReviewMap),
        )
        return "window.fuan && window.fuan.start(${encodeJsJson(map)})"
    }

    fun buildConfigureScript(config: WebEditorConfig): String =
        "window.fuan && window.fuan.configure(${encodeJsJson(configMap(config))})"

    fun buildApplyRemoteScript(
        revision: Long,
        changes: List<TextDelta>? = null,
        fullText: String? = null,
    ): String {
        val map = linkedMapOf<String, Any?>("revision" to revision)
        if (fullText != null) {
            map["fullText"] = fullText
        } else if (changes != null) {
            map["changes"] = changes.map {
                linkedMapOf("from" to it.from, "to" to it.to, "insert" to it.insert)
            }
        }
        return "window.fuan && window.fuan.applyRemote(${encodeJsJson(map)})"
    }

    fun buildCommandScript(name: String, arg: Any? = null): String {
        val encodedName = encodeJsJson(name)
        return if (arg == null) {
            "window.fuan && window.fuan.command($encodedName)"
        } else {
            "window.fuan && window.fuan.command($encodedName, ${encodeJsJson(arg)})"
        }
    }

    fun buildSetPinnedSelectionScript(start: Int?, end: Int?): String {
        val arg = if (start != null && end != null && end > start) {
            encodeJsJson(linkedMapOf("start" to start, "end" to end))
        } else {
            "null"
        }
        return "window.fuan && window.fuan.setPinnedSelection($arg)"
    }

    fun buildHighlightCitationScript(offset: Int, durationMs: Long = 2400L): String =
        "window.fuan && window.fuan.highlightCitation($offset, $durationMs)"

    fun buildSetAiReviewScript(review: WebAiReview?): String {
        val arg = review?.let { encodeJsJson(aiReviewMap(it)) } ?: "null"
        return "window.fuan && window.fuan.setAiReview($arg)"
    }

    fun buildViewStateScript(): String = "window.fuan ? window.fuan.viewState() : null"

    fun parseViewStateResult(rawEvalResult: String?): WebViewStateSnapshot? {
        val trimmed = rawEvalResult?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return null
        val first = runCatching { Json.parse(trimmed) }.getOrNull() ?: return null
        val root = when (first) {
            is Map<*, *> -> first
            is String -> {
                val inner = first.trim()
                if (inner.isEmpty() || inner == "null") return null
                runCatching { Json.parse(inner) as? Map<*, *> }.getOrNull()
            }
            else -> null
        } ?: return null
        val anchor = root["anchor"].asInt() ?: return null
        val head = root["head"].asInt() ?: return null
        val rawScrollTop = root["scrollTop"].asDouble()
        val scrollTop = if (rawScrollTop != null && rawScrollTop.isFinite() && rawScrollTop >= 0.0) {
            rawScrollTop
        } else {
            0.0
        }
        return WebViewStateSnapshot(anchor = anchor, head = head, scrollTop = scrollTop)
    }

    internal fun buildWebAiReview(
        draft: NoteAiJournal.Draft?,
        patch: NotePatch?,
        pendingTagDiff: Pair<List<String>, List<String>>?,
        activeIndex: Int,
        showOriginal: Boolean,
    ): WebAiReview? {
        if (draft == null) return null
        val webPatch = patch?.let { p ->
            var delta = 0
            val projected = p.changes.mapIndexed { idx, c ->
                val start = c.start + delta
                val end = start + c.replacement.length
                delta += c.replacement.length - c.original.length
                WebAiChange(
                    index = idx,
                    start = start,
                    end = end,
                    sourceStart = c.start,
                    original = c.original,
                    replacement = c.replacement,
                )
            }
            WebAiPatch(source = p.source, result = p.result, changes = projected)
        }
        val webTagDiff = pendingTagDiff?.let { (add, remove) ->
            WebAiTagDiff(add = add, remove = remove)
        }
        val conflictAt = draft.conflictAt
        if (webPatch == null && webTagDiff == null && conflictAt == null) return null
        val clampedActive = if (webPatch != null && webPatch.changes.isNotEmpty()) {
            activeIndex.coerceIn(0, webPatch.changes.lastIndex)
        } else {
            0
        }
        return WebAiReview(
            patch = webPatch,
            tagDiff = webTagDiff,
            activeIndex = clampedActive,
            showOriginal = showOriginal,
            conflictAt = conflictAt,
        )
    }

    fun parseEvent(rawJson: String): WebBridgeEvent? {
        val root = runCatching { Json.parse(rawJson) as? Map<*, *> }.getOrNull() ?: return null
        val type = root["type"] as? String ?: return null
        val clientId = root["clientId"] as? String ?: ""
        return when (type) {
            "ready" -> WebBridgeEvent.Ready(clientId)
            "change" -> parseChangeEvent(clientId, root)
            "history" -> WebBridgeEvent.History(
                clientId = clientId,
                canUndo = root["canUndo"] as? Boolean ?: false,
                canRedo = root["canRedo"] as? Boolean ?: false,
            )
            "viewport" -> WebBridgeEvent.Viewport(
                clientId = clientId,
                selectionStart = root["selectionStart"].asInt() ?: 0,
                selectionEnd = root["selectionEnd"].asInt() ?: 0,
                visibleOffset = root["visibleOffset"].asInt() ?: 0,
                scrollTop = root["scrollTop"].asDouble(),
            )
            "enterEditAt" -> {
                val offset = root["offset"].asInt() ?: return null
                WebBridgeEvent.EnterEditAt(clientId, offset)
            }
            "link" -> {
                val target = root["target"] as? String ?: return null
                WebBridgeEvent.Link(
                    clientId = clientId,
                    target = target,
                    newWindow = root["newWindow"] as? Boolean ?: false,
                )
            }
            "contextMenu" -> {
                val kind = root["kind"] as? String ?: return null
                WebBridgeEvent.ContextMenu(
                    clientId = clientId,
                    kind = kind,
                    target = root["target"] as? String,
                    text = root["text"] as? String,
                    xDp = root["x"].asDouble()?.toFloat() ?: 0f,
                    yDp = root["y"].asDouble()?.toFloat() ?: 0f,
                )
            }
            "tag" -> {
                val tag = root["tag"] as? String ?: return null
                WebBridgeEvent.Tag(clientId, tag)
            }
            "image" -> {
                val target = root["target"] as? String ?: return null
                WebBridgeEvent.Image(clientId, target)
            }
            "taskDone" -> WebBridgeEvent.TaskDone(clientId)
            "shortcut" -> {
                val name = root["name"] as? String ?: return null
                WebBridgeEvent.Shortcut(clientId, name)
            }
            "flush" -> WebBridgeEvent.Flush(clientId)
            "jsError" -> WebBridgeEvent.JsError(
                clientId = clientId,
                message = root["message"] as? String ?: "Unknown JS error",
            )
            "aiChangeBounds" -> WebBridgeEvent.AiChangeBounds(
                clientId = clientId,
                topPx = root["topPx"].asDouble()?.toFloat() ?: 0f,
                bottomPx = root["bottomPx"].asDouble()?.toFloat() ?: 0f,
                viewportHeightPx = root["viewportHeightPx"].asDouble()?.toFloat() ?: 0f,
                visible = root["visible"] as? Boolean ?: false,
            )
            "aiSelectChange" -> {
                val index = root["index"].asInt() ?: return null
                WebBridgeEvent.AiSelectChange(clientId, index)
            }
            else -> null
        }
    }

    private fun parseChangeEvent(clientId: String, root: Map<*, *>): WebBridgeEvent.Change? {
        val baseRevision = root["baseRevision"].asLong() ?: return null
        val rawChanges = root["changes"] as? List<*> ?: return null
        val deltas = ArrayList<TextDelta>(rawChanges.size)
        for (item in rawChanges) {
            val map = item as? Map<*, *> ?: return null
            val from = map["from"].asInt() ?: return null
            val to = map["to"].asInt() ?: return null
            val insert = map["insert"] as? String ?: return null
            deltas += TextDelta(from = from, to = to, insert = insert)
        }
        val selMap = root["selection"] as? Map<*, *>
        val selection = if (selMap != null) {
            val anchor = selMap["anchor"].asInt()
            val head = selMap["head"].asInt()
            if (anchor != null && head != null) WebSelection(anchor, head) else null
        } else {
            null
        }
        return WebBridgeEvent.Change(
            clientId = clientId,
            baseRevision = baseRevision,
            changes = deltas,
            selection = selection,
        )
    }

    /** 扫描正文中的 `[[...]]` 双链，收集在当前 [VaultIndex] 下解析不到的目标名（供 CM6 虚线悬空样式）。 */
    fun computeMissingTargets(text: String, fromPath: String?, index: VaultIndex): List<String> {
        val links = MarkdownScanner.scan(text).wikiLinks
        if (links.isEmpty()) return emptyList()
        return links.asSequence()
            .filter { !it.embed && it.target.isNotEmpty() }
            .map { it.target }
            .filter { index.resolve(it, fromPath) == null }
            .distinct()
            .sorted()
            .toList()
    }

    /**
     * 扫描正文中的嵌入图片（`![[...]]` 与本地 `![...](...)`），返回经 [VaultIndex.resolve] 解析后
     * 且 `isStereo(resolvedPath)` 为 true 的原始 target 字符串列表（去重排序）。
     */
    fun computeStereoTargets(
        text: String,
        fromPath: String?,
        index: VaultIndex,
        isStereo: (String) -> Boolean,
    ): List<String> {
        val parsed = MarkdownScanner.scan(text)
        if (parsed.wikiLinks.isEmpty() && parsed.mdLinks.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (link in parsed.wikiLinks) {
            if (!link.embed || link.target.isEmpty()) continue
            val resolved = index.resolve(link.target, fromPath)
                ?: index.resolve(VaultPaths.urlDecode(link.target), fromPath)
                ?: continue
            if (FileKind.of(resolved) == FileKind.IMAGE && isStereo(resolved)) {
                out += link.target
            }
        }
        for (link in parsed.mdLinks) {
            if (!link.embed || link.isExternal || link.url.isEmpty()) continue
            val rawTarget = link.url.substringBefore('#')
            val decoded = VaultPaths.urlDecode(rawTarget)
            val resolved = index.resolve(decoded, fromPath)
                ?: index.resolve(rawTarget, fromPath)
                ?: continue
            if (FileKind.of(resolved) == FileKind.IMAGE && isStereo(resolved)) {
                out += decoded
            }
        }
        return out.sorted()
    }

    fun isExternalUrl(target: String): Boolean = EXTERNAL_SCHEME.containsMatchIn(target.trim())

    fun isAllowedExternalScheme(scheme: String?): Boolean =
        scheme?.lowercase() in ALLOWED_EXTERNAL_SCHEMES

    /** 拆分内部链接目标中的 `笔记#标题`，并做 URL 解码。 */
    fun parseInternalLinkTarget(rawTarget: String): Pair<String, String?> {
        val decodedNote = VaultPaths.urlDecode(rawTarget.substringBefore('#'))
        val heading = rawTarget.substringAfter('#', "")
            .ifEmpty { null }
            ?.let(VaultPaths::urlDecode)
        return decodedNote to heading
    }

    private fun aiReviewMap(review: WebAiReview): Map<String, Any?> = linkedMapOf(
        "patch" to review.patch?.let { p ->
            linkedMapOf(
                "source" to p.source,
                "result" to p.result,
                "changes" to p.changes.map { c ->
                    linkedMapOf(
                        "index" to c.index,
                        "start" to c.start,
                        "end" to c.end,
                        "sourceStart" to c.sourceStart,
                        "original" to c.original,
                        "replacement" to c.replacement,
                    )
                },
            )
        },
        "tagDiff" to review.tagDiff?.let { t ->
            linkedMapOf(
                "add" to t.add,
                "remove" to t.remove,
            )
        },
        "activeIndex" to review.activeIndex,
        "showOriginal" to review.showOriginal,
        "conflictAt" to review.conflictAt,
    )

    private fun configMap(config: WebEditorConfig): Map<String, Any?> = linkedMapOf(
        "editing" to config.editing,
        "source" to config.source,
        "theme" to config.theme,
        "size" to config.size,
        "pageWidth" to config.pageWidth,
        "compact" to config.compact,
        "missing" to config.missing,
        "stereoTargets" to config.stereoTargets,
        "readOnly" to config.readOnly,
        "reduceMotion" to config.reduceMotion,
    )

    private fun encodeJsJson(value: Any?): String =
        Json.write(value)
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")

    private fun Any?.asInt(): Int? = (this as? Number)?.toInt()

    private fun Any?.asLong(): Long? = (this as? Number)?.toLong()

    private fun Any?.asDouble(): Double? = (this as? Number)?.toDouble()
}

fun NoteDisplayState.toWebTheme(): String = when (effectiveTheme) {
    NoteTheme.GLASS -> "glass"
    NoteTheme.DARK -> "dark"
    else -> "light"
}

fun NoteDisplayState.toWebPageWidth(): String = pageWidth.raw

fun NoteDisplayState.toAndroidBackgroundColor(): Int = when (effectiveTheme) {
    NoteTheme.GLASS -> 0x00000000
    NoteTheme.DARK -> 0xFF1C1C1F.toInt()
    else -> 0xFFFDFDFC.toInt()
}
