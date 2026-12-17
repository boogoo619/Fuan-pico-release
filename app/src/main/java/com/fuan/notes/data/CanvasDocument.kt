package com.fuan.notes.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasHistory
import com.fuan.notes.core.canvas.CanvasView
import com.fuan.notes.core.canvas.JsonCanvas
import com.fuan.notes.core.canvas.TabletopView
import com.fuan.notes.core.canvas.tableView
import com.fuan.notes.core.canvas.withTableView
import com.fuan.notes.core.ai.CanvasAIUndo

/**
 * 一张打开中的画布（`.canvas` 文件）。同一路径只有一个实例：同一张画布开在几个标签里，
 * 共用同一份内容和撤销栈，各标签自己保留视图和选中（canvas.md「窗口」）。
 *
 * 内容改动后防抖 2 秒保存。视图（平移缩放）只记在内存里的 [view]，不单独触发保存，
 * 随内容保存、离开前台或最后一个标签关闭时一并写进 `fuan.view`。
 */
class CanvasDocument internal constructor(path: String, doc: CanvasDoc) {

    var path by mutableStateOf(path)
        internal set

    /** 当前内容，界面观察它。改它走 [edit] / [undo] / [redo]。 */
    var doc by mutableStateOf(doc)
        private set

    /** 最近一次写到磁盘（或读进来）的内容，含当时的视图。 */
    internal var saved: CanvasDoc = doc

    /**
     * 最近一个标签报告的视图。标签平移缩放时直接写它（不记撤销、不排保存）；
     * null 表示还没有视图，第一次打开按「适应全部」。
     */
    var view: CanvasView? = doc.view

    /**
     * 桌面沙盘视图（不记撤销、不单独排保存）；文件不含 `fuan.tableView` 时保持 null，
     * 直到用户实际平移 / 缩放 / 旋转 / 切倾角时才更新。
     */
    var tableView: TabletopView? = doc.tableView

    fun updateTableView(next: TabletopView?) {
        tableView = next
    }

    val history = CanvasHistory()

    /** 撤销栈每变一次加一；[canUndo]、[canRedo] 读它，好让工具栏按钮跟着重组。 */
    private var revision by mutableIntStateOf(0)

    val canUndo: Boolean get() = revision.let { history.canUndo }
    val canRedo: Boolean get() = revision.let { history.canRedo }

    internal var deleted = false
    internal var refCount = 0
    internal var onChanged: (CanvasDocument) -> Unit = {}

    /** 要写进文件的内容：当前内容加上内存里的视图（视图没变时原样，免得重新取整让原文件「变脏」）。 */
    val docToSave: CanvasDoc
        get() {
            var out = doc
            view?.takeIf { it != out.view }?.let { out = out.withView(it) }
            tableView?.takeIf { it != out.tableView }?.let { out = out.withTableView(it) }
            return out
        }

    val isDirty: Boolean get() = docToSave != saved

    /** 内容（不算视图）有没存盘的改动：画布 AI 开始写之前只在这时先存盘，只差视图时不存，原文件字节不变。 */
    val isContentDirty: Boolean get() = CanvasAIUndo.withoutView(doc) != CanvasAIUndo.withoutView(saved)

    // —— 画布里的 AI（canvas-ai.md 第 5 节 C2） ——

    /** 画布 AI 一次请求合成的那一步撤销（撤销时原样写回请求前的原始字节）。 */
    val aiUndo = CanvasAIUndo()

    /**
     * 画布 AI 正在听、识别或运行：对象不能拖、不能编辑、不能新建，撤销重做、粘贴、拖入都不可用（第 5 节「写入规则」）。
     * 锁在文档上，同一张画布开在别的标签里、侧栏「加入画布…」也一样被挡住。
     */
    var aiLocked by mutableStateOf(false)

    /** 画布 AI 这次写会不会新开一步（调用方据此先存盘、再读请求前的原始字节）。 */
    fun aiStartsNewStep(request: Int): Boolean = aiUndo.startsNewStep(request, doc, history)

    /**
     * 画布 AI 写一次（canvas_organize / canvas_add / canvas_connect）：同一次请求的写并成撤销栈上的一步，不清空原有历史；
     * 随后按普通的防抖保存。[beforeBytes] 是请求前文件的原始字节（只在新开一步时用）。
     */
    fun aiWrite(next: CanvasDoc, request: Int, beforeBytes: ByteArray?) {
        doc = aiUndo.write(next, request, doc, history, beforeBytes)
        revision++
        onChanged(this)
    }

    /** 画布 AI 那一步还在撤销栈顶、没被改过（提示条「已整理 · 撤销」据此决定撤不撤）。 */
    val aiStepOnTop: Boolean get() = revision.let { aiUndo.isOnTop(doc, history) }

    /** 撤销画布 AI 那一步时要原样写回磁盘的字节（仓库来写）。 */
    internal var onAiBytesRestored: (CanvasDocument, ByteArray) -> Unit = { _, _ -> }

    /** 测试用：接住要写回的字节。 */
    fun onAiBytesRestoredForTest(f: (ByteArray) -> Unit) { onAiBytesRestored = { _, b -> f(b) } }

    /** 一次内容改动：记一步撤销并安排保存。没有改动时什么都不做，返回 false。 */
    fun edit(change: (CanvasDoc) -> CanvasDoc): Boolean {
        val next = change(doc)
        if (next == doc) return false
        history.record(doc)
        doc = next
        revision++
        onChanged(this)
        return true
    }

    /**
     * 带返回值的改动（新建对象要拿到新 id），配合 CanvasEdits 里返回 `Pair` 的函数：
     * `val id = canvas.editWith { CanvasEdits.addSticky(it, center) }`。返回 null 或内容没变时不记撤销。
     */
    fun <T> editWith(change: (CanvasDoc) -> Pair<CanvasDoc, T>?): T? {
        val (next, result) = change(doc) ?: return null
        if (next != doc) {
            history.record(doc)
            doc = next
            revision++
            onChanged(this)
        }
        return result
    }

    fun undo(): Boolean {
        val r = aiUndo.undo(doc, history) ?: return false
        val bytes = r.bytes
        if (bytes != null) {
            // 画布 AI 那一步：内容回到请求前文件里的样子（含当时存的视图），当作已保存，原始字节由仓库原样写回
            val parsed = runCatching { JsonCanvas.decode(String(bytes, Charsets.UTF_8)) }.getOrNull()
            if (parsed != null) {
                doc = parsed
                saved = parsed
                view = parsed.view
                tableView = parsed.tableView
                revision++
                onChanged(this)
                onAiBytesRestored(this, bytes)
                return true
            }
        }
        val prev = r.doc
        doc = prev
        revision++
        onChanged(this)
        // 撤掉的是星图 AI 的那一步：小卡的「撤销」随之失效（同一步只能用一次）
        if (aiStep != null && prev === aiStep) {
            aiStep = null
            aiRequest = null
            onAiStepUndone(this)
        }
        return true
    }

    fun redo(): Boolean {
        val next = history.redo(doc) ?: return false
        doc = next
        revision++
        onChanged(this)
        return true
    }

    /**
     * 星图 AI 改写这张开着的画布时进撤销栈的那一步（canvas-ai.md 第 6 节）：记的是改之前的快照（同一个实例），
     * 同一次请求的几次改写合成这一步。小卡「撤销」和画布里的「撤销」指的就是它：用过一个，另一个不再生效。
     */
    private var aiStep: CanvasDoc? = null
    private var aiRequest: Int? = null

    /** 画布里的「撤销」撤掉了 AI 的那一步（仓库据此让星图小卡的「撤销」失效）。 */
    internal var onAiStepUndone: (CanvasDocument) -> Unit = {}

    /** AI 这一步还在撤销栈顶、没被任何一边撤掉。 */
    val hasAiStep: Boolean get() = aiStep != null && history.peek() === aiStep

    /**
     * 文件被星图 AI 整份改写了（canvas_add / canvas_connect）：换成文件里的内容并当作已保存，不排保存（磁盘上已经是它）。
     * 改之前的内容记一步撤销，不清空原有的撤销历史；同一次请求（[request]）里接着改写、期间没有别的改动时并进同一步。
     */
    internal fun applyAiWrite(parsed: CanvasDoc, request: Int) {
        if (parsed == doc) { saved = parsed; return }
        if (!(aiRequest == request && hasAiStep)) {
            history.record(doc)
            aiStep = doc
            aiRequest = request
        }
        replaceFromDisk(parsed)
    }

    /**
     * 星图小卡的「撤销」把文件退回了改之前：撤销栈里 AI 的那一步一并去掉（同一步，不再留在画布里撤）。
     * 小卡只在文件没被别处改过时才撤，所以这时栈顶就是那一步。
     */
    internal fun revertAiWrite(parsed: CanvasDoc) {
        if (hasAiStep) history.dropTop()
        aiStep = null
        aiRequest = null
        replaceFromDisk(parsed)
    }

    private fun replaceFromDisk(parsed: CanvasDoc) {
        doc = parsed
        saved = parsed
        parsed.view?.let { view = it }
        parsed.tableView?.let { tableView = it }
        revision++
    }

    /** 仓库外部的改动（改名后改引用）：不记撤销，撤销栈里的快照同样改掉，免得撤销把旧内容带回来。 */
    internal fun replaceAll(change: (CanvasDoc) -> CanvasDoc): Boolean {
        val next = change(doc)
        if (next == doc) return false
        history.mapSnapshots(change)
        doc = next
        revision++
        onChanged(this)
        return true
    }

    /** 后台静默更新单个节点状态（如 AI 3D 生成回写 taskId 或升级 `.glb`），不额外压入撤销步。 */
    internal fun replaceSilent(change: (CanvasDoc) -> CanvasDoc): Boolean {
        val next = change(doc)
        if (next == doc) return false
        doc = next
        revision++
        onChanged(this)
        return true
    }
}
