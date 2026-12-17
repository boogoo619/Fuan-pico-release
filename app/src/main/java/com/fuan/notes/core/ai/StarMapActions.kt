package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths

/**
 * 星图要实现的操作（「看」类与「写」类工具的实际执行）。
 * AI 与面板按钮（还原、复位、排布切换）调同一套方法，AI 不是外挂在界面上的另一套逻辑。
 *
 * 约定（与 visionOS `StarMapActions` 相同）：
 * - 「看」类方法**在动效播完后才返回**；Agent 按调用顺序一个接一个地等，保证同一时刻只有一件事在动。
 *   可以从任意线程调用，实现自己切到主线程（`withContext(Dispatchers.Main)`）。
 * - [confirm] 弹出预览卡，等用户选「确认 / 取消」后返回；**协程被取消时（用户点停止、退出星图）要收起预览卡**
 *   （用 `suspendCancellableCoroutine` + `invokeOnCancellation`，或 `try/finally`）。Agent 那边也会在取消时立即放手、不写文件。
 * - 路径都是仓库相对路径，已经过 [NotePathResolver] 校正，一定是存在的笔记。
 * - 停止时 Agent 不再等没返回的动效（[awaitCancellable]），动效本身由星图自己收尾。
 */
interface StarMapActions {
    /** 每次请求开始时取一次：选中的星、打开着的卡片、点亮 / 聚拢状态、排布方式。 */
    suspend fun snapshot(): StarMapSnapshot

    /** 列出的星按 level（0–1，已按相关度换算好）调亮，其余压暗到约 25%。 */
    suspend fun highlight(items: List<HighlightItem>)

    /** 这颗星飞到用户正前方约 1.5 m 并选中，展开信息卡。 */
    suspend fun focusStar(path: String)

    /** 按组聚拢到面前（每组一团、上方浮着组名），其余退远压暗。Agent 已把总数截到 30。 */
    suspend fun gather(groups: List<StarGroup>)

    /**
     * [StarRestoreScope.All]：所有星回到布局位置，取消点亮、聚拢与选中；开着的卡片不关（面板「还原」）。
     * [StarRestoreScope.Some]：只把这些星 / 这几团放回星海（团或星上的「放回」）：选中保留；
     * 面前最后一颗星放回时聚拢 / 聚焦结束、取消点亮。不在面前的忽略。
     */
    suspend fun restore(scope: StarRestoreScope)

    suspend fun setLayout(mode: StarLayoutMode)

    /** 复位视角（star-map.md「复位」）。AI 没有对应工具，只给面板按钮用，放在这里让面板与 AI 走同一个入口。 */
    suspend fun resetView()

    /** 在面前弹出这篇的卡：成为当前卡（已有当前卡就原位换成这篇；已锚定的卡只改尺寸）。 */
    suspend fun openCard(path: String, size: CardSize)

    /** 剧本开场（模拟用户事先的操作）：弹出这篇的卡并锚定（星飞到卡旁）。缺省同 [openCard]。 */
    suspend fun anchorCard(path: String) = openCard(path, CardSize.CARD)

    /** 剧本开场：选中这颗星（同用户捏下：选中即弹当前卡）。缺省同 [openCard]。 */
    suspend fun selectStar(path: String) = openCard(path, CardSize.CARD)

    /** 写类预览：等用户确认。取消返回 false；被中断时收起预览卡（协程取消）。 */
    suspend fun confirm(preview: WritePreview): Boolean

    /**
     * 改标签（只改 frontmatter 的 tags），返回每篇的结果。实现：用 [TagUndoJournal.apply]（内部调 [FrontmatterTags.edit]）
     * 读写文件，然后播「每颗星旁浮出标签名」，**播完再返回**——同一轮多个 set_tags 因此按顺序依次浮出。
     * 面板「撤销」调同一个 journal 的 `undo`，一次撤回这次请求里的全部标签改动。
     */
    suspend fun setTags(change: TagChange): TagChangeResult

    /** 写入新笔记并播放「新星诞生」、展开阅读尺寸的卡片；返回最终路径，失败返回 null。 */
    suspend fun createNote(draft: NoteDraft): String?

    // —— 画布（canvas-ai.md 第 6 节 C3）。星图里不显示画布，所以这几个都没有动效。 ——

    /** 一张画布现在的内容（文件的原始字节；开着的先存盘再读）；不存在返回 null。 */
    suspend fun canvasData(path: String): ByteArray?

    /** 写入 AI 对画布的改动（新建或整份覆盖），更新索引，并记进这次请求的撤销（[CanvasUndoJournal.apply]）。失败返回 false。 */
    suspend fun writeCanvas(write: CanvasWrite): Boolean

    /** 一张画布写完：面前出现 / 更新「已存为画布 / 已加入」小卡（打开、撤销）。不等用户点。 */
    suspend fun canvasSaved(notice: CanvasNotice)
}

/** 还原 / 放回的范围（star-map-ai.md 第 4 节 `restore` 的 `paths` / `group`）。 */
sealed class StarRestoreScope {
    /** 整片还原。 */
    data object All : StarRestoreScope()

    /** 放回这些星（路径）与这几团（聚拢时的组名）的全部成员。 */
    data class Some(val paths: List<String>, val groups: List<String>) : StarRestoreScope()

    companion object {
        fun paths(ps: List<String>): StarRestoreScope = Some(ps, emptyList())
        fun group(label: String): StarRestoreScope = Some(emptyList(), listOf(label))
    }
}

data class StarMapSnapshot(
    val selectedPath: String? = null,
    /** 面前打开着的卡片：所有锚定的卡 + 当前卡（就是 AI 的上下文，star-map-ai.md 第 6 节）。 */
    val openCards: List<String> = emptyList(),
    /** 其中锚定的卡（星图日志、剧本用；AI 上下文用 openCards）。 */
    val anchoredCards: List<String> = emptyList(),
    /** 当前点亮的星（path → level）。 */
    val highlighted: Map<String, Double> = emptyMap(),
    /** 当前聚拢的组（只含还在面前的成员；整团放回后不再列出）。 */
    val gathered: List<StarGroup> = emptyList(),
    val layout: StarLayoutMode = StarLayoutMode.FOLDER,
    /** 此刻拉到面前的星（聚拢的成员 + 聚焦的星）。 */
    val front: List<String> = emptyList(),
    /** 面前的东西（打开的卡、拉到面前的星）在用户面前的方位：有卡用卡的中心，否则用星（`create_canvas` 的 keep_spatial）。 */
    val spatial: Map<String, SpatialPose> = emptyMap(),
)

data class HighlightItem(val path: String, val level: Double)

data class StarGroup(val label: String, val paths: List<String>)

data class TagChange(
    val paths: List<String>,
    val add: List<String>,
    val remove: List<String> = emptyList(),
    /** 第几次请求（同一次请求里的改动共用一个撤销，[TagUndoJournal] 据此分组）。 */
    val request: Int = 0,
) {
    /** 只加标签：直接执行（可撤销）；有移除：先确认。 */
    val needsConfirmation: Boolean get() = remove.isNotEmpty()
}

data class TagChangeResult(
    val changed: List<String>,
    /** frontmatter 无法识别等原因没改的（引路光短语「有几篇没能改」）。 */
    val skipped: List<String> = emptyList(),
)

/** 新笔记的草稿：存放位置、最终文件名、带来源双链的正文都已算好（第 7 节）。 */
data class NoteDraft(
    val sources: List<String>,
    val title: String,
    /** 最终路径（同名时已加「 2」「 3」）。 */
    val path: String,
    /** 完整正文，末尾已附「来源：[[A]]、[[B]]」。 */
    val content: String,
) {
    companion object {
        /** 存放在来源共同的上级文件夹，没有共同文件夹时放根目录；同名加序号。 */
        fun make(sources: List<String>, title: String, body: String, index: VaultIndex): NoteDraft {
            val folder = commonFolder(sources)
            val base = sanitizedTitle(title)
            var path = VaultPaths.join(folder, "$base.md")
            var n = 2
            while (index.files[path] != null) {
                path = VaultPaths.join(folder, "$base $n.md")
                n++
            }
            val links = sources.joinToString("、") { "[[${VaultPaths.title(it)}]]" }
            var text = body.trim()
            if (!text.startsWith("# ")) text = "# $base\n\n$text"
            text += "\n\n来源：$links\n"
            return NoteDraft(sources, VaultPaths.title(path), path, text)
        }

        fun commonFolder(paths: List<String>): String {
            var common = paths.firstOrNull()?.let { VaultPaths.parent(it).split('/').filter(String::isNotEmpty) } ?: return ""
            for (p in paths.drop(1)) {
                val parts = VaultPaths.parent(p).split('/').filter(String::isNotEmpty)
                var k = 0
                while (k < minOf(common.size, parts.size) && common[k] == parts[k]) k++
                common = common.take(k)
            }
            return common.joinToString("/")
        }

        private val BAD = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '#', '^', '[', ']')

        fun sanitizedTitle(s: String): String {
            val cleaned = s.map { if (it in BAD) ' ' else it }.joinToString("").trim()
            return if (cleaned.isEmpty()) "未命名" else cleaned.takeCodePoints(80)
        }
    }
}

/** 写类预览卡的内容。 */
sealed class WritePreview {
    /** 有「移除标签」的改动：列出每篇的改动。 */
    data class Tags(val change: TagChange) : WritePreview()
    data class NewNote(val draft: NoteDraft) : WritePreview()
}

/** 放回时的组名匹配（visionOS `StarRestoreRules`）。 */
object StarRestoreRules {
    /** 用户说的组名对上面前的哪一团：先全等，再互相包含（「装备那堆」→「装备准备」），只对上一团才算。 */
    fun matchGroup(said: String, labels: List<String>): String? {
        val s = said.trim()
        labels.firstOrNull { it == s }?.let { return it }
        var key = s
        for (tail in listOf("那一堆", "这一堆", "那堆", "这堆", "那团", "这团", "那组", "这组", "那些", "一堆", "一团", "一组", "堆", "团", "组")) {
            if (key.endsWith(tail) && key.length > tail.length) {
                key = key.dropLast(tail.length)
                break
            }
        }
        val hits = labels.filter { it.contains(key) || key.contains(it) }
        if (hits.size == 1) return hits[0]
        // 再宽一点：按共同的前两个字
        if (key.length >= 2) {
            val head = key.take(2)
            val loose = labels.filter { it.contains(head) }
            if (loose.size == 1) return loose[0]
        }
        return null
    }

    /** 要放回的星：显式路径 + 这几团的全部成员（按组名），去重、保持顺序。 */
    fun paths(explicit: List<String>, groups: List<String>, gathered: List<StarGroup>): List<String> {
        val out = LinkedHashSet<String>(explicit)
        for (label in groups) gathered.firstOrNull { it.label == label }?.paths?.let(out::addAll)
        return out.toList()
    }

    /** 放回之后：面前还剩星 → 聚拢只留剩下的成员、点亮不变；一颗不剩 → 聚拢 / 聚焦结束、取消点亮；选中都保留。 */
    data class After(val gathered: Set<String>?, val clearRelevance: Boolean)

    fun after(frontRemaining: Set<String>, gatheredRemaining: Set<String>): After =
        if (frontRemaining.isEmpty()) After(null, true) else After(gatheredRemaining.ifEmpty { null }, false)
}

/** 按 Unicode 码点截断（不把一个汉字的代理对切开）。 */
internal fun String.takeCodePoints(n: Int): String =
    if (codePointCount(0, length) <= n) this else substring(0, offsetByCodePoints(0, n))

internal val String.codePointLength: Int get() = codePointCount(0, length)
