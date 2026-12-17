package com.fuan.notes.ui.page

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasFormatException
import com.fuan.notes.core.editor.NavHistory
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.NoteLinkTarget
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultEvent
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.canvas.CanvasState
import com.fuan.notes.ui.note.EditorController
import com.fuan.notes.ui.note.NoteAiController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 灯箱打开的来源上下文：决定「AI 读图」的快捷操作与跨上下文写回权限。 */
enum class PhotoLightboxOrigin {
    NOTE,
    CANVAS,
    LIBRARY,
}

/** 页面级的弹出层（只作用于这个标签）。 */
sealed interface PageDialog {
    data class ViewImage(
        val path: String,
        val playlist: List<String> = listOf(path),
        val origin: PhotoLightboxOrigin = PhotoLightboxOrigin.LIBRARY,
        val canvasNodeId: String? = null,
    ) : PageDialog
    data class PreviewModel(
        val modelPath: String,
        val displayName: String,
    ) : PageDialog
    data class AddToCanvas(val notePath: String) : PageDialog
}

/**
 * 一个标签里的位置与状态（AVP `NoteWindowModel` 的对应物）。位置可以是笔记、画布或起始页（null），
 * 每个标签有自己的前进后退历史，跨笔记和画布。
 *
 * 星图的编辑面板也用它承载一篇笔记（只用到笔记部分）。
 */
class PageState(
    val repo: VaultRepository,
    private val scope: CoroutineScope,
    /** 在新窗口中打开笔记（画布笔记卡的「打开」、侧栏长按「在新窗口打开」）。 */
    val openInNewWindow: (String) -> Unit,
    /** 显示一条提示；action 非空时带一个按钮，点击后回调。 */
    val notify: (message: String, action: String?, onAction: (() -> Unit)?) -> Unit,
    /** 进入星图；参数非空时进入后直接选中该笔记。 */
    val openStarMap: (selectPath: String?) -> Unit = {},
    /** 在新标签页打开（画布卡片「在新标签页打开」、「加入画布」后的「打开画布」）。 */
    val openInNewTab: (String) -> Unit = {},
    /**
     * 单击正文里已存在的链接时先交给它；返回 true 表示已处理。
     * 星图编辑面板用它把「跟随链接」变成「选中目标星」。
     */
    private val onLinkResolved: ((path: String, heading: String?) -> Boolean)? = null,
    /** 单击正文里的 `#标签`：外壳打开侧栏按标签搜索。 */
    val onTag: (tag: String) -> Unit = {},
    /** Android Context（用于笔记 AI 音效与减弱动态效果设置，单测可为空）。 */
    val context: Context? = null,
    /** 当前窗口外观只读访问器（与笔记、起始页、无限画布共用同一窗口级外观）。 */
    val windowTheme: () -> NoteTheme = { repo.settings.theme },
) {
    private val nav = NavHistory()
    private var disposed = false

    var currentPath: String? by mutableStateOf(null)
        private set
    var canBack by mutableStateOf(false)
        private set
    var canForward by mutableStateOf(false)
        private set

    /** 当前是笔记时的编辑器状态；起始页、画布、加载中为 null。 */
    var editor: EditorController? by mutableStateOf(null)
        private set

    /** 当前是画布时的画布界面状态；起始页、笔记、加载中、文件损坏为 null。 */
    var canvas: CanvasState? by mutableStateOf(null)
        private set

    /** 画布打不开时给用户看的原因（「画布文件格式有误，无法打开」等），不覆盖文件。 */
    var canvasError: String? by mutableStateOf(null)
        private set

    var noteError: String? by mutableStateOf(null)
        private set

    /** 阅读 / 编辑：打开笔记默认阅读；只有当前标签能编辑。 */
    var editing by mutableStateOf(false)

    var dialog: PageDialog? by mutableStateOf(null)

    /** 关闭当前标签内的瞬态媒体查看浮层（照片灯箱 / 3D 模型预览）。 */
    fun dismissTransientViewer() {
        if (dialog is PageDialog.ViewImage || dialog is PageDialog.PreviewModel) {
            dialog = null
        }
    }

    /** 矩阵模式入口的药丸演出，只在笔记标签出现。 */
    val pills = com.fuan.notes.ui.matrix.MatrixPillState()

    val kind: FileKind? get() = currentPath?.let(FileKind::of)
    val isNote: Boolean get() = kind == FileKind.NOTE
    val isCanvas: Boolean get() = kind == FileKind.CANVAS

    /** 标签上显示的标题。 */
    val title: String
        get() = when (val p = currentPath) {
            null -> "起始页"
            else -> canvasTitleOrNote(p)
        }

    // —— 导航 ——

    /** 在本标签里打开文件。发起新建笔记等操作时可以指定进入编辑。 */
    fun open(path: String, heading: String? = null, editNote: Boolean = false, sourceOffset: ((String) -> Int?)? = null) {
        if (disposed) return
        when (FileKind.of(path)) {
            FileKind.NOTE, FileKind.CANVAS -> {
                dismissTransientViewer()
                val navigate = { nav.visit(path); show(path, heading, editNote, sourceOffset) }
                if (path == currentPath) navigate() else leaveNote(navigate)
            }
            FileKind.IMAGE -> dialog = PageDialog.ViewImage(
                path = path,
                playlist = PhotoPlaylistExtractor.fromVaultFolder(path, repo.index).ifEmpty { listOf(path) },
                origin = PhotoLightboxOrigin.LIBRARY,
            )
            FileKind.OTHER -> notify("暂不支持打开这种文件", null, null)
        }
    }

    fun back() { if (nav.canBack) leaveNote { show(nav.back(), null) } }
    fun forward() { if (nav.canForward) leaveNote { show(nav.forward(), null) } }

    internal var pendingNoteDeparture by mutableStateOf<(() -> Unit)?>(null)
        private set

    internal fun leaveNote(leave: () -> Unit) {
        val ai = editor?.ai
        ai?.stop()
        if (ai?.draft != null) pendingNoteDeparture = leave else {
            ai?.dismissCommandBar(restoreFocus = false)
            ai?.inspectorOpen = false
            leave()
        }
    }

    internal fun confirmNoteDeparture(discard: Boolean) {
        val action = pendingNoteDeparture
        pendingNoteDeparture = null
        if (discard && action != null) {
            editor?.ai?.discard(silent = true)
            editor?.ai?.dismissCommandBar(restoreFocus = false)
            editor?.ai?.inspectorOpen = false
            action()
        }
    }

    private fun show(path: String?, heading: String?, editNote: Boolean = false, sourceOffset: ((String) -> Int?)? = null) {
        if (disposed) return
        dismissTransientViewer()
        canBack = nav.canBack
        canForward = nav.canForward
        val note = path != null && FileKind.of(path) == FileKind.NOTE
        if (path == currentPath && (editor != null || !note)) {
            editor?.pendingHeading = heading
            editor?.let { locateSource(it, sourceOffset) }
            if (editNote && note) editing = true
            return
        }
        pendingNoteDeparture = null
        val previous = editor
        val previousCanvas = canvas
        currentPath = path
        editor = null
        noteError = null
        editing = editNote && note
        canvas = null
        canvasError = null
        previous?.let { it.ai?.dispose(); repo.release(it.doc) }
        previousCanvas?.dispose()
        if (path != null && FileKind.of(path) == FileKind.CANVAS) {
            openCanvas(path)
            return
        }
        if (path == null || FileKind.of(path) != FileKind.NOTE) return
        scope.launch {
            val doc = repo.open(path)
            if (disposed || currentPath != path) {
                doc?.let(repo::release)
                return@launch
            }
            if (doc == null) {
                val msg = "无法打开：${VaultPaths.title(path)}"
                noteError = msg
                notify(msg, null, null)
                return@launch
            }
            editor = EditorController(doc).also {
                it.pendingHeading = heading
                locateSource(it, sourceOffset)
                it.ai = NoteAiController(this@PageState, it)
            }
        }
    }

    private fun locateSource(ctrl: EditorController, locate: ((String) -> Int?)?) {
        if (locate == null) return
        val offset = locate(ctrl.doc.text)
        if (offset == null) notify("出处已改动，无法定位原文", null, null) else ctrl.jumpTo = offset
    }

    /** 进入画布位置：打开（或复用）共享的画布文档；文件损坏时只显示原因，不覆盖文件。 */
    private fun openCanvas(path: String) {
        scope.launch {
            val doc = try {
                repo.openCanvas(path)
            } catch (e: CanvasFormatException) {
                if (!disposed && currentPath == path) canvasError = e.message
                return@launch
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!disposed && currentPath == path) {
                    canvasError = if (e is IllegalStateException) e.message else "画布文件格式有误，无法打开"
                }
                return@launch
            }
            if (disposed || currentPath != path || canvas != null) {
                repo.releaseCanvas(doc)
                return@launch
            }
            canvas = CanvasState(this@PageState, doc, scope)
        }
    }

    /**
     * 跟随正文里的链接：目标存在就原地打开（或新窗口），
     * 不存在就在当前笔记所在文件夹新建并打开。
     */
    fun followLink(target: String, heading: String?, newWindow: Boolean) {
        val from = currentPath
        if (target.isEmpty()) {
            // `[[#标题]]`：本文内跳转
            editor?.pendingHeading = heading
            return
        }
        val resolved = repo.index.resolve(target, from)
        if (resolved != null) {
            if (!newWindow && onLinkResolved?.invoke(resolved, heading) == true) return
            if (newWindow && FileKind.of(resolved) == FileKind.NOTE) openInNewWindow(resolved) else open(resolved, heading)
            return
        }
        // 带非 .md 扩展名（如 [[x.canvas]]）、又找不到文件：那是别的文件的链接，不新建「x.canvas.md」（canvas-ai.md「平台差异」）
        if (!NoteLinkTarget.canCreateNote(target)) {
            notify("找不到文件「$target」", null, null)
            return
        }
        val name = NoteLinkTarget.baseName(target)
        val error = VaultPaths.validateName(name)
        if (error != null) {
            notify("无法创建「$name」：$error", null, null)
            return
        }
        scope.launch {
            val folder = from?.let(VaultPaths::parent).orEmpty()
            val created = repo.createNote(folder, name)
            notify("已新建「$name」", null, null)
            if (newWindow) openInNewWindow(created) else open(created)
        }
    }

    // —— 加入画布 ——

    /** 把笔记加入一张画布，放在该画布视图中心的空位。 */
    fun addToCanvas(canvasPath: String, notePath: String) {
        scope.launch {
            try {
                repo.editCanvas(canvasPath) { doc ->
                    // 开着的画布用标签最近的视图，否则用文件里存的视图
                    val view = repo.openedCanvas(canvasPath)?.view ?: doc.view
                    CanvasEdits.addNote(doc, notePath, CanvasEdits.placementCenter(doc, view)).first
                }
                notify("已加入「${canvasTitleOrNote(canvasPath)}」", "打开画布") { openInNewTab(canvasPath) }
            } catch (e: Exception) {
                notify(e.message ?: "加入失败", null, null)
            }
        }
    }

    /** 新建画布（与笔记同一文件夹，以笔记标题命名）并加入，随后在新标签页打开。 */
    fun addToNewCanvas(notePath: String) {
        scope.launch {
            try {
                val canvas = repo.createCanvas(VaultPaths.parent(notePath), VaultPaths.title(notePath) + " 画布")
                repo.editCanvas(canvas) { CanvasEdits.addNote(it, notePath, CanvasEdits.placementCenter(it)).first }
                openInNewTab(canvas)
            } catch (e: Exception) {
                notify(e.message ?: "新建画布失败", null, null)
            }
        }
    }

    /** 处理其他窗口（或本窗口）引起的重命名 / 删除。 */
    fun onVaultEvent(event: VaultEvent) {
        when (event) {
            is VaultEvent.Renamed -> {
                nav.rename(event.oldPath, event.newPath)
                currentPath?.let { cur ->
                    if (cur == event.oldPath || cur.startsWith(event.oldPath + "/")) {
                        currentPath = nav.current
                        editor?.ai?.onDocumentRenamed(event.oldPath, event.newPath)
                        canvas?.ai?.onDocumentRenamed(event.oldPath, event.newPath)
                    }
                }
                syncDialogOnRename(event.oldPath, event.newPath)
            }
            is VaultEvent.Deleted -> {
                val showing = currentPath
                val next = nav.remove(event.path)
                if (showing != null && (showing == event.path || showing.startsWith(event.path + "/"))) show(next, null)
                canBack = nav.canBack
                canForward = nav.canForward
                syncDialogOnDelete(event.path)
            }
        }
    }

    private fun syncDialogOnRename(oldPath: String, newPath: String) {
        val remap: (String) -> String = { p ->
            when {
                p == oldPath -> newPath
                p.startsWith("$oldPath/") -> newPath + p.removePrefix(oldPath)
                else -> p
            }
        }
        when (val d = dialog) {
            is PageDialog.ViewImage -> {
                val mappedPath = remap(d.path)
                val mappedList = d.playlist.map(remap).distinct().ifEmpty { listOf(mappedPath) }
                if (mappedPath != d.path || mappedList != d.playlist) {
                    dialog = d.copy(path = mappedPath, playlist = mappedList)
                }
            }
            is PageDialog.PreviewModel -> {
                val mappedPath = remap(d.modelPath)
                if (mappedPath != d.modelPath) {
                    dialog = d.copy(
                        modelPath = mappedPath,
                        displayName = VaultPaths.fileName(mappedPath).substringBeforeLast('.').ifBlank { d.displayName },
                    )
                }
            }
            else -> Unit
        }
    }

    private fun syncDialogOnDelete(deletedPath: String) {
        val matches: (String) -> Boolean = { p -> p == deletedPath || p.startsWith("$deletedPath/") }
        when (val d = dialog) {
            is PageDialog.ViewImage -> {
                val oldList = d.playlist.ifEmpty { listOf(d.path) }
                val oldIndex = oldList.indexOf(d.path).coerceAtLeast(0)
                val remaining = oldList.filterNot(matches)
                if (matches(d.path)) {
                    dialog = if (remaining.isEmpty()) {
                        null
                    } else {
                        d.copy(path = remaining[oldIndex.coerceAtMost(remaining.lastIndex)], playlist = remaining)
                    }
                } else if (remaining.size != oldList.size) {
                    dialog = d.copy(playlist = remaining)
                }
            }
            is PageDialog.PreviewModel -> {
                if (matches(d.modelPath)) dialog = null
            }
            else -> Unit
        }
    }

    /** 单击正文里的标签。 */
    fun showTag(tag: String) = onTag(tag)

    /** 当前笔记的标题列表，供「大纲」使用；直接扫描正文，保证与未保存的内容一致。 */
    fun outline() = editor?.doc?.text?.let { MarkdownScanner.scan(it).headings }.orEmpty()

    fun dispose() {
        disposed = true
        currentPath = null
        pendingNoteDeparture = null
        noteError = null
        canvasError = null
        editor?.let { it.ai?.dispose(); repo.release(it.doc) }
        editor = null
        canvas?.dispose()
        canvas = null
    }

    companion object {
        /** 标签标题：画布去掉 `.canvas`，笔记去掉 `.md`。 */
        fun canvasTitleOrNote(path: String): String {
            val name = VaultPaths.fileName(path)
            return if (name.lowercase().endsWith(".canvas")) name.dropLast(7) else VaultPaths.title(path)
        }
    }
}
