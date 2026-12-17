package com.fuan.notes.ui.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.settings.NoteDisplayState
import com.fuan.notes.core.settings.WindowSession
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultEvent
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.page.PageState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 一个标签：id 在窗口内唯一；位置与历史在 [page] 里。 */
class TabItem(val id: Int, val page: PageState)

/** 侧栏的两个页签。 */
enum class SidebarMode(val label: String) { LIBRARY("资源库"), OUTLINE("大纲") }

/**
 * 侧栏的浏览位置：资源库逐层进入（当前文件夹）、搜索、高亮（「在侧栏中显示」）。
 * 属于窗口，各标签共用。
 */
class SidebarState {
    var mode by mutableStateOf(SidebarMode.LIBRARY)
    /** 当前文件夹（仓库相对路径，根目录为 ""）。 */
    var folder by mutableStateOf("")
    var searching by mutableStateOf(false)
    var query by mutableStateOf("")
    /** 被「在侧栏中显示」高亮的文件。 */
    var highlight: String? by mutableStateOf(null)

    fun reveal(path: String) {
        mode = SidebarMode.LIBRARY
        searching = false
        query = ""
        folder = VaultPaths.parent(path)
        highlight = path
    }

    fun search(tag: String) {
        mode = SidebarMode.LIBRARY
        searching = true
        query = "#$tag"
    }

    fun endSearch() {
        searching = false
        query = ""
    }

    fun onVaultEvent(event: VaultEvent) {
        when (event) {
            is VaultEvent.Renamed -> {
                if (folder == event.oldPath || folder.startsWith(event.oldPath + "/")) folder = event.newPath + folder.substring(event.oldPath.length)
                if (highlight == event.oldPath) highlight = event.newPath
            }
            is VaultEvent.Deleted -> {
                if (folder == event.path || folder.startsWith(event.path + "/")) folder = VaultPaths.parent(event.path)
            }
        }
    }
}

/** 窗口级弹层：重命名、移到回收站确认（来自侧栏）、设置、回收站。 */
sealed interface ShellDialog {
    data class Rename(val path: String) : ShellDialog
    data class ConfirmTrash(val path: String) : ShellDialog
    data object Settings : ShellDialog
    data object AiSettings : ShellDialog
    data object Trash : ShellDialog
}

/**
 * 一个窗口外壳的全部状态（对应 AVP `ShellView`）：标签列表、当前标签、侧栏、窗口级弹层。
 *
 * 规则（docs/features/tab-actions.md）：
 * - 窗口至少保留一个标签；
 * - 只有当前标签能编辑，切走就回到阅读；
 * - 「＋」新建的标签是起始页。
 */
class ShellState(
    val repo: VaultRepository,
    private val scope: CoroutineScope,
    private val context: Context,
    /** 在新窗口打开；path 为 null 表示起始页。 */
    val openWindow: (path: String?) -> Unit,
    val openStarMap: (selectPath: String?) -> Unit,
    val notify: (message: String, action: String?, onAction: (() -> Unit)?) -> Unit,
    /** 打开侧栏（侧栏的开合由外壳 Subwindow 状态管，状态层只发请求）。 */
    private val showSidebar: () -> Unit,
) {
    val tabs = mutableStateListOf<TabItem>()
    var currentId by mutableIntStateOf(0)
        private set
    private var nextId = 1

    val sidebar = SidebarState()
    /**
     * 当前窗口统一的显示与外观状态（字号、排版/源码、页面宽度、窗口外观）。
     * 同时驱动本窗口内的笔记、起始页与无限画布（实时仅作用于当前窗口，不影响其他已开窗口），
     * 并写回仓库 `.fuan/settings.json` 供新窗口与下次启动恢复。
     */
    var display by mutableStateOf(NoteDisplayState.from(repo.settings))
        private set

    fun updateDisplay(change: (NoteDisplayState) -> NoteDisplayState) {
        val next = change(display)
        if (next == display) return
        display = next
        repo.updateSettings { next.applyTo(it) }
    }
    /** 并排对照中（docs/features/side-by-side-compare.md）。 */
    var comparing by mutableStateOf(false)
    /** 用户选的「同时显示几篇」（2–5，缺省 3）；实际篇数不超过标签数。 */
    var columns by mutableIntStateOf(3)
    val shownColumns: Int get() = columns.coerceAtMost(tabs.size).coerceAtLeast(1)
    /** 退出对照时，等待系统恢复进入前实测的窗口总尺寸。 */
    var compareRestoreSize: androidx.compose.ui.unit.DpSize? by mutableStateOf(null)
    /** 外壳提供：进入 / 退出对照（要改窗口尺寸）。参数非空时先把篇数设为它。 */
    var toggleCompare: (columns: Int?) -> Unit = {}
    var dialog: ShellDialog? by mutableStateOf(null)

    val current: TabItem? get() = tabs.firstOrNull { it.id == currentId } ?: tabs.firstOrNull()
    val page: PageState? get() = current?.page

    private fun newPage(): PageState = PageState(
        repo = repo,
        scope = scope,
        openInNewWindow = { openWindow(it) },
        notify = notify,
        openStarMap = openStarMap,
        openInNewTab = { openTab(it) },
        onTag = { tag ->
            requestSidebar()
            sidebar.search(tag)
        },
        context = context,
        windowTheme = { display.effectiveTheme },
    )

    private fun makeTab(path: String?, editing: Boolean = false): TabItem {
        val page = newPage()
        if (path != null) page.open(path, editNote = editing)
        return TabItem(nextId++, page)
    }

    /** 新窗口的初始标签。 */
    fun start(path: String?) = startSession(listOf(path), 0)

    /** 初始化窗口全部标签并激活指定下标的标签。 */
    fun startSession(paths: List<String?>, activeIndex: Int) {
        if (tabs.isNotEmpty()) return
        val effective = paths.ifEmpty { listOf(null) }
        val resolved = activeIndex.coerceIn(0, effective.lastIndex)
        effective.forEach { tabs += makeTab(it) }
        currentId = tabs[resolved].id
    }

    /** 采集当前窗口的标签页路径、激活下标与侧栏开关状态。 */
    fun captureSession(sidebarOpen: Boolean): WindowSession {
        val paths = tabs.map { it.page.currentPath }
        val active = tabs.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
        return WindowSession(
            tabs = paths.ifEmpty { listOf(null) },
            activeIndex = active,
            sidebarOpen = sidebarOpen,
        )
    }

    fun select(id: Int) {
        if (id == currentId) {
            current?.page?.dismissTransientViewer()
            return
        }
        val page = current?.page
        val change = {
            page?.editing = false
            page?.pills?.hide()
            page?.dismissTransientViewer()
            currentId = id
        }
        if (page != null) page.leaveNote(change) else change()
    }

    /** 「＋」：新标签就是起始页。 */
    fun addStartTab() = leaveCurrentNote { insertTab(makeTab(null), tabs.size) }

    /** 在新标签页打开某个文件；editing 为真时直接进入编辑（侧栏「新建笔记」）。 */
    fun openTab(path: String, editing: Boolean = false) {
        leaveCurrentNote { insertTab(makeTab(path, editing), tabs.size) }
    }

    private fun leaveCurrentNote(action: () -> Unit) {
        val page = current?.page
        if (page == null) action() else page.leaveNote(action)
    }

    private fun insertTab(tab: TabItem, at: Int) {
        current?.page?.editing = false
        current?.page?.dismissTransientViewer()
        tabs.add(at.coerceIn(0, tabs.size), tab)
        currentId = tab.id
    }

    fun close(id: Int) {
        if (tabs.size <= 1) return
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val tab = tabs[index]
        tab.page.leaveNote {
            val at = tabs.indexOfFirst { it.id == id }
            if (at < 0) return@leaveNote
            tabs.removeAt(at).page.dispose()
            if (currentId == id) currentId = tabs[minOf(at, tabs.size - 1)].id
        }
    }

    fun closeOthers(id: Int) {
        val keep = tabs.firstOrNull { it.id == id } ?: return
        leaveCurrentNote {
            tabs.filter { it.id != id }.forEach { it.page.dispose() }
            tabs.retainAll { it.id == id }
            currentId = keep.id
        }
    }

    fun move(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in tabs.indices) return
        val tab = tabs.removeAt(fromIndex)
        tabs.add(toIndex.coerceIn(0, tabs.size), tab)
    }

    // —— 标签长按操作（docs/features/tab-actions.md） ——

    /** 在右侧打开同一篇：新标签指向同一篇，插在原标签右边并成为当前标签；不在对照中则进入 2 篇对照。 */
    fun duplicate(id: Int) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        tabs[index].page.dismissTransientViewer()
        val path = tabs[index].page.currentPath
        insertTab(makeTab(path), index + 1)
        if (!comparing) toggleCompare(2)
    }

    /** 移到新窗口：标签离开本窗口，成为新窗口里唯一的标签。 */
    fun moveToNewWindow(id: Int) {
        if (tabs.size <= 1) return
        val tab = tabs.firstOrNull { it.id == id } ?: return
        repo.flushAll()
        openWindow(tab.page.currentPath)
        close(id)
    }

    fun addToCanvas(id: Int) {
        val page = tabs.firstOrNull { it.id == id }?.page ?: return
        val path = page.currentPath ?: return
        if (page.isNote) page.dialog = PageDialog.AddToCanvas(path)
    }

    fun locateInStarMap(id: Int) = openStarMap(tabs.firstOrNull { it.id == id }?.page?.currentPath)

    fun revealInSidebar(id: Int) {
        val path = tabs.firstOrNull { it.id == id }?.page?.currentPath ?: return
        requestSidebar()
        sidebar.reveal(path)
    }

    fun copyLink(id: Int) {
        val page = tabs.firstOrNull { it.id == id }?.page ?: return
        copyText("[[${page.title}]]")
    }

    fun copyText(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("浮案", text))
        notify("已复制 $text", null, null)
    }

    /** 两个及以上标签指向同一篇时，标题后加角标。 */
    fun isShared(tab: TabItem): Boolean {
        val path = tab.page.currentPath ?: return false
        return tabs.count { it.page.currentPath == path } > 1
    }

    // —— 侧栏发起的文件操作 ——

    /** 资源库里单击：笔记和画布在当前标签打开（回到阅读），图片用查看器。 */
    fun openFromSidebar(path: String) {
        val page = page ?: return
        page.editing = false
        page.open(path)
    }

    fun createNote(folder: String) {
        scope.launch {
            val path = repo.createNote(folder, "未命名")
            openTab(path, editing = true)
        }
    }

    /** 起始页「新建笔记」：在当前标签新建并进入编辑。 */
    fun createNoteHere(folder: String) {
        val startPage = page ?: return
        scope.launch {
            val path = repo.createNote(folder, "未命名")
            if (page === startPage && startPage.currentPath == null) {
                startPage.open(path, editNote = true)
            }
        }
    }

    fun requestSidebar() { if (!comparing) showSidebar() }

    fun createCanvas(folder: String) {
        scope.launch {
            val path = repo.createCanvas(folder)
            page?.open(path) ?: openTab(path)
        }
    }

    fun createFolder(parent: String) {
        scope.launch {
            val path = repo.createFolder(parent)
            dialog = ShellDialog.Rename(path)
        }
    }

    /** 重命名时显示的名称，笔记和画布隐藏扩展名。 */
    fun editableName(path: String): String = VaultPaths.fileName(path).removeSuffix(repo.renameSuffix(path))

    fun rename(path: String, input: String, onError: (String) -> Unit): String? {
        val currentName = VaultPaths.fileName(path)
        val suffix = repo.renameSuffix(path)
        val trimmed = input.trim()
        // 初始名称本身可能以扩展名结尾，直接确认时保留这个名称。
        val stem = if (suffix.isNotEmpty() && trimmed != currentName.removeSuffix(suffix) &&
            trimmed.endsWith(suffix, ignoreCase = true)
        ) {
            trimmed.dropLast(suffix.length)
        } else {
            trimmed
        }
        VaultPaths.validateName(stem)?.let { return it }
        val newName = stem + suffix
        if (newName == currentName) return null
        scope.launch {
            try {
                repo.rename(path, newName)
            } catch (e: Exception) {
                onError(e.message ?: "重命名失败")
            }
        }
        return null
    }

    fun trash(path: String) {
        scope.launch {
            try {
                val name = editableName(path)
                val entry = repo.trash(path)
                notify("已移到回收站「$name」", "撤销") {
                    scope.launch {
                        runCatching { repo.restore(entry) }.onFailure { notify(it.message ?: "恢复失败", null, null) }
                    }
                }
            } catch (e: Exception) {
                notify(e.message ?: "操作未完成", null, null)
            }
        }
    }

    fun onVaultEvent(event: VaultEvent) {
        tabs.forEach { it.page.onVaultEvent(event) }
        sidebar.onVaultEvent(event)
    }

    fun dispose() {
        tabs.forEach { it.page.dispose() }
    }
}
