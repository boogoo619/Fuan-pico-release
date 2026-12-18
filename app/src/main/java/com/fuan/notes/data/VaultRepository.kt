package com.fuan.notes.data

import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.settings.AppSettings
import com.fuan.notes.core.settings.WindowSession
import com.fuan.notes.core.canvas.CanvasDoc
import com.fuan.notes.core.canvas.CanvasEdits
import com.fuan.notes.core.canvas.CanvasFormatException
import com.fuan.notes.core.canvas.JsonCanvas

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.TrashEntry
import com.fuan.notes.core.vault.TrashItem
import com.fuan.notes.core.vault.TrashPreview
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.core.vault.extractNoteExcerpt
import com.fuan.notes.core.vault.readTrashPreview
import com.fuan.notes.data.ai.VaultVisionService
import com.fuan.notes.data.stereo.StereoDisplayCache
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 文件结构变化，窗口据此更新自己的导航历史。 */
sealed interface VaultEvent {
    data class Renamed(val oldPath: String, val newPath: String) : VaultEvent
    data class Deleted(val path: String) : VaultEvent
}

/**
 * 进程内唯一的仓库：所有窗口共享同一个实例。
 *
 * - [index] 是 Compose 状态，任何窗口都能直接读取并在变化时重组；
 * - 打开中的笔记以 [NoteDocument] 共享，跨窗口即时同步；
 * - 自动保存：停止输入 2 秒后、窗口失去焦点或关闭时保存。
 */
class VaultRepository(val files: VaultFiles, val name: String) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var index by mutableStateOf(VaultIndex.EMPTY)
        private set

    var loaded by mutableStateOf(false)
        private set

    /** 应用设置（正文字号等），存在 `.fuan/settings.json`。 */
    var settings by mutableStateOf(AppSettings())
        private set

    /** 主窗口会话快照（标签页与侧栏开关），存在 `.fuan/session.json`。 */
    var savedSession: WindowSession? = null
        private set

    /** 仓库自定义声明式 AI 技能（`.fuan/skills/` 目录下 `.md` 文件）。 */
    var skills by mutableStateOf<List<SpatialSkill>>(emptyList())
        private set

    /** 全新安装首次初始化示例仓库时需自动打开的欢迎笔记路径（消费一次即清除）。 */
    @Volatile
    private var pendingFirstLaunchPath: String? = null

    private val _events = MutableSharedFlow<VaultEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<VaultEvent> = _events

    /** 当前显示在笔记窗口中的笔记（路径 → 窗口数）。画布据此把已在窗口中打开的卡片显示为「已打开」。 */
    val notesOnScreen = mutableStateMapOf<String, Int>()

    fun noteShown(path: String) {
        notesOnScreen[path] = (notesOnScreen[path] ?: 0) + 1
    }

    fun noteHidden(path: String) {
        val n = (notesOnScreen[path] ?: 0) - 1
        if (n <= 0) notesOnScreen.remove(path) else notesOnScreen[path] = n
    }

    private val documents = HashMap<String, NoteDocument>()
    private val pendingSaves = HashMap<NoteDocument, Job>()
    private val canvases = HashMap<String, CanvasDocument>()
    private val pendingCanvasSaves = HashMap<CanvasDocument, Job>()
    /** 串行化所有写盘，避免同一篇笔记的两次保存交错。 */
    private val writeLock = Mutex()
    /** 串行化设置写盘，避免连续滑动字号或切换选项时乱序覆盖 `.fuan/settings.json`。 */
    private val settingsWriteLock = Mutex()
    private val sessionWriteLock = Mutex()
    private var pendingSessionSave: Job? = null
    private var latestSession: WindowSession? = null
    private var persistedSession: WindowSession? = null

    suspend fun load() {
        val built = withContext(Dispatchers.IO) {
            val (list, folders) = files.scan()
            folders.fold(VaultIndex.build(list) { files.readText(it) }) { idx, f -> idx.withFolder(f) }
        }
        settings = withContext(Dispatchers.IO) {
            AppSettings.decode(if (files.exists(AppSettings.FILE)) runCatching { files.readText(AppSettings.FILE) }.getOrNull() else null)
        }
        val session = withContext(Dispatchers.IO) {
            WindowSession.decode(if (files.exists(WindowSession.FILE)) runCatching { files.readText(WindowSession.FILE) }.getOrNull() else null)
        }
        val firstLaunch = withContext(Dispatchers.IO) {
            if (files.exists(SampleVault.WELCOME_PENDING)) SampleVault.WELCOME_NOTE else null
        }
        val loadedSkills = withContext(Dispatchers.IO) { SkillStore.loadAll(files) }
        pendingFirstLaunchPath = firstLaunch
        savedSession = session
        latestSession = session
        persistedSession = session
        skills = loadedSkills
        index = built
        loaded = true
    }

    /** 消费全新安装首次初始化示例仓库时的直开欢迎笔记路径，并清理本地一次性标记。 */
    fun consumeFirstLaunchPath(): String? {
        val path = synchronized(this) {
            pendingFirstLaunchPath.also { pendingFirstLaunchPath = null }
        } ?: return null
        scope.launch(Dispatchers.IO) {
            runCatching { files.file(SampleVault.WELCOME_PENDING).delete() }
        }
        return path
    }

    /** 防抖保存主窗口会话（`.fuan/session.json`）。 */
    fun scheduleSessionSave(session: WindowSession) {
        savedSession = session
        latestSession = session
        if (session == persistedSession) {
            pendingSessionSave?.cancel()
            pendingSessionSave = null
            return
        }
        pendingSessionSave?.cancel()
        pendingSessionSave = scope.launch {
            delay(SESSION_AUTOSAVE_DELAY_MS)
            pendingSessionSave = null
            saveSessionNow()
        }
    }

    /** 立即异步落盘主窗口会话。 */
    fun flushSession() {
        pendingSessionSave?.cancel()
        pendingSessionSave = null
        val target = latestSession ?: return
        if (target == persistedSession) return
        scope.launch { saveSessionNow() }
    }

    /** 挂起落盘主窗口会话（切换仓库、同步或关闭窗口前确保写盘完成）。 */
    suspend fun saveSessionNow() {
        pendingSessionSave?.cancel()
        pendingSessionSave = null
        sessionWriteLock.withLock {
            val target = latestSession ?: return
            if (target == persistedSession) return
            val encoded = target.encode()
            withContext(Dispatchers.IO) {
                runCatching { files.writeText(WindowSession.FILE, encoded) }
                    .onSuccess { persistedSession = target }
                    .onFailure { Log.e("Fuan", "会话保存失败", it) }
            }
        }
    }

    /** 修改设置：更新仓库默认设置并串行写盘（`.fuan/settings.json`）。 */
    fun updateSettings(change: (AppSettings) -> AppSettings) {
        val next = change(settings)
        if (next == settings) return
        settings = next
        scope.launch {
            settingsWriteLock.withLock {
                val encoded = settings.encode()
                withContext(Dispatchers.IO) {
                    runCatching { files.writeText(AppSettings.FILE, encoded) }
                        .onFailure { Log.e("Fuan", "设置保存失败", it) }
                }
            }
        }
    }

    // —— 声明式 AI 技能（.fuan/skills/*.md） ——

    fun allSkillsFor(scene: SkillScene): List<SpatialSkill> =
        SkillStore.forScene(skills, settings.disabledBuiltInSkills, scene)

    suspend fun saveSkill(skill: SpatialSkill): SpatialSkill {
        val saved = writeLock.withLock {
            withContext(Dispatchers.IO) { SkillStore.save(files, skill) }
        }
        skills = withContext(Dispatchers.IO) { SkillStore.loadAll(files) }
        return saved
    }

    suspend fun importSkill(skill: SpatialSkill, overwrite: Boolean): SpatialSkill {
        val saved = writeLock.withLock {
            withContext(Dispatchers.IO) { SkillStore.importSkill(files, skill, overwrite) }
        }
        skills = withContext(Dispatchers.IO) { SkillStore.loadAll(files) }
        return saved
    }

    suspend fun deleteSkill(id: String): Boolean {
        val removed = writeLock.withLock {
            withContext(Dispatchers.IO) { SkillStore.delete(files, id) }
        }
        skills = withContext(Dispatchers.IO) { SkillStore.loadAll(files) }
        return removed
    }

    suspend fun setSkillEnabled(id: String, enabled: Boolean) {
        val existing = skills.firstOrNull { it.id == id } ?: return
        saveSkill(existing.copy(enabled = enabled))
    }

    suspend fun setSkillPinned(id: String, pinned: Boolean) {
        val existing = skills.firstOrNull { it.id == id } ?: return
        saveSkill(existing.copy(pinned = pinned))
    }

    fun setBuiltInSkillEnabled(id: String, enabled: Boolean) {
        updateSettings { cur ->
            val next = if (enabled) cur.disabledBuiltInSkills - id else cur.disabledBuiltInSkills + id
            cur.copy(disabledBuiltInSkills = next)
        }
    }

    // —— 文档 ——

    /** 打开（或复用）一篇笔记的共享文档；调用方用完后必须 [release]。 */
    suspend fun open(path: String): NoteDocument? {
        documents[path]?.let { it.refCount++; return it }
        if (index.notes[path] == null) return null
        val loaded = withContext(Dispatchers.IO) { runCatching { files.read(path) }.getOrNull() } ?: return null
        // 读文件期间另一个窗口可能已经打开了它
        documents[path]?.let { it.refCount++; return it }
        val doc = NoteDocument(path, loaded)
        doc.onChanged = ::scheduleSave
        doc.refCount = 1
        documents[path] = doc
        return doc
    }

    /** 已经打开的笔记（不增加引用计数），供画布卡片显示未保存的最新内容。 */
    fun openedNote(path: String): NoteDocument? = documents[path]

    fun release(doc: NoteDocument) {
        doc.refCount--
        if (doc.refCount <= 0) {
            scope.launch { save(doc) }
            if (documents[doc.path] === doc) documents.remove(doc.path)
        }
    }

    private fun scheduleSave(doc: NoteDocument) {
        pendingSaves.remove(doc)?.cancel()
        pendingSaves[doc] = scope.launch {
            delay(AUTOSAVE_DELAY_MS)
            // 先摘掉自己，再保存：save() 会取消「待执行」的任务，不能把正在运行的自己也取消掉
            pendingSaves.remove(doc)
            save(doc)
        }
    }

    /** 立即保存所有未保存的文档（窗口失去焦点或关闭时调用）。 */
    fun flushAll() {
        documents.values.toList().forEach { doc -> scope.launch { save(doc) } }
        canvases.values.toList().forEach { doc -> scope.launch { saveCanvas(doc) } }
        flushSession()
    }

    suspend fun save(doc: NoteDocument) {
        pendingSaves.remove(doc)?.cancel()
        writeLock.withLock {
            if (doc.deleted || !doc.isDirty) return
            val text = doc.text
            val path = doc.path
            try {
                val file = withContext(Dispatchers.IO) {
                    files.write(path, doc.format.encode(text))
                    files.describe(path)
                }
                doc.savedText = text
                index = index.withNote(file, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "保存失败：$path", e)
            }
        }
    }

    // —— 画布（canvas.md「三、保存与撤销」） ——

    /**
     * 打开（或复用）一张画布；调用方用完后必须 [releaseCanvas]。
     * 同一路径共用一个 [CanvasDocument]（多个标签共用内容和撤销栈）。
     * 文件损坏时抛出 [CanvasFormatException]（message 是给用户看的中文），绝不覆盖原文件。
     */
    suspend fun openCanvas(path: String): CanvasDocument {
        canvases[path]?.let { it.refCount++; return it }
        if (index.files[path] == null) error("画布不存在：${VaultPaths.title(path)}")
        val parsed = withContext(Dispatchers.IO) { JsonCanvas.decode(files.readText(path)) }
        // 读文件期间另一个标签可能已经打开了它
        canvases[path]?.let { it.refCount++; return it }
        val doc = CanvasDocument(path, parsed)
        doc.onChanged = ::scheduleCanvasSave
        doc.onAiStepUndone = { onAiCanvasUndone(it.path) }
        doc.onAiBytesRestored = { d, bytes -> scope.launch { restoreCanvasBytes(d, bytes) } }
        doc.refCount = 1
        canvases[path] = doc
        return doc
    }

    /** 归还 [openCanvas] 拿到的文档。最后一个标签关掉时立即保存（连同视图）。 */
    fun releaseCanvas(doc: CanvasDocument) {
        doc.refCount--
        if (doc.refCount <= 0) {
            scope.launch { saveCanvas(doc) }
            if (canvases[doc.path] === doc) canvases.remove(doc.path)
        }
    }

    /**
     * 不开标签直接修改一张画布（「加入画布…」、资源库「＋」）：
     * 已经开着的改内存并记一步撤销（随后自动保存），没开的直接读改写文件。
     * 文件损坏时抛出 [CanvasFormatException]，不覆盖文件。返回是否有改动。
     */
    suspend fun editCanvas(path: String, change: (CanvasDoc) -> CanvasDoc): Boolean {
        // 画布里的 AI 正在运行：不让别处改它（canvas-ai.md 第 5 节「写入规则」）
        canvases[path]?.let { if (it.aiLocked) throw CanvasBusyException(); return it.edit(change) }
        if (index.files[path] == null) error("画布不存在：${VaultPaths.title(path)}")
        return writeLock.withLock {
            // 拿锁期间可能有标签打开了它：改内存，免得两份内容互相覆盖
            canvases[path]?.let { if (it.aiLocked) throw CanvasBusyException(); return@withLock it.edit(change) }
            // change 在主线程跑（调用方可能读仓库状态），只把读写文件放到 IO
            val before = withContext(Dispatchers.IO) { JsonCanvas.decode(files.readText(path)) }
            val after = change(before)
            if (after == before) return@withLock false
            val file = withContext(Dispatchers.IO) {
                files.writeText(path, JsonCanvas.encode(after))
                files.describe(path)
            }
            index = index.withFile(file)
            true
        }
    }

    /** 已经打开的画布（不增加引用计数），供界面读取实时内容。 */
    fun openedCanvas(path: String): CanvasDocument? = canvases[path]

    /**
     * 后台静默修补指定画布（例如 AI 3D 生成回写 taskId 或完成升级）：
     * 开着的画布直接静默更新内存（不压入多余撤销步、不因 `aiLocked` 拒写）；
     * 已关闭的画布加锁直改磁盘文件。
     */
    suspend fun patchCanvasSilent(path: String, change: (CanvasDoc) -> CanvasDoc): Boolean =
        withContext(Dispatchers.Main.immediate) {
            canvases[path]?.let { return@withContext it.replaceSilent(change) }
            if (index.files[path] == null) return@withContext false
            writeLock.withLock {
                canvases[path]?.let { return@withLock it.replaceSilent(change) }
                val before = withContext(Dispatchers.IO) { JsonCanvas.decode(files.readText(path)) }
                val after = change(before)
                if (after == before) return@withLock false
                val file = withContext(Dispatchers.IO) {
                    files.writeText(path, JsonCanvas.encode(after))
                    files.describe(path)
                }
                index = index.withFile(file)
                true
            }
        }

    private fun scheduleCanvasSave(doc: CanvasDocument) {
        pendingCanvasSaves.remove(doc)?.cancel()
        pendingCanvasSaves[doc] = scope.launch {
            delay(AUTOSAVE_DELAY_MS)
            // 先摘掉自己再保存，saveCanvas() 不能把正在运行的自己取消掉
            pendingCanvasSaves.remove(doc)
            saveCanvas(doc)
        }
    }

    /** 立即保存（若有改动，含内存里的视图）。离开前台由 [flushAll] 调到这里。 */
    suspend fun saveCanvas(doc: CanvasDocument) {
        pendingCanvasSaves.remove(doc)?.cancel()
        writeLock.withLock {
            if (doc.deleted || !doc.isDirty) return
            val out = doc.docToSave
            val path = doc.path
            try {
                val file = withContext(Dispatchers.IO) {
                    files.writeText(path, JsonCanvas.encode(out))
                    files.describe(path)
                }
                doc.saved = out
                index = index.withFile(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "画布保存失败：$path", e)
            }
        }
    }

    /**
     * 笔记、图片、文件夹改名后，所有画布里的引用跟着改：
     * 开着的改内存（不记撤销，撤销栈里的快照一起改，随后自动保存），其余直接改文件。
     */
    private suspend fun updateCanvasReferences(oldPath: String, newPath: String) {
        canvases.values.toList().forEach { it.replaceAll { d -> CanvasEdits.renameReferences(d, oldPath, newPath) } }
        val closed = index.files.values.filter { it.kind == FileKind.CANVAS && canvases[it.path] == null }.map { it.path }
        if (closed.isEmpty()) return
        val written = writeLock.withLock {
            withContext(Dispatchers.IO) {
                closed.mapNotNull { path ->
                    // 损坏的画布跳过，不覆盖
                    val before = runCatching { JsonCanvas.decode(files.readText(path)) }.getOrNull() ?: return@mapNotNull null
                    val after = CanvasEdits.renameReferences(before, oldPath, newPath)
                    if (after === before) return@mapNotNull null
                    runCatching {
                        files.writeText(path, JsonCanvas.encode(after))
                        files.describe(path)
                    }.onFailure { Log.e(TAG, "更新画布引用失败：$path", it) }.getOrNull()
                }
            }
        }
        index = written.fold(index) { idx, f -> idx.withFile(f) }
    }

    // —— 新建 / 重命名 / 删除 ——

    suspend fun createNote(folder: String, baseName: String = "未命名", content: String = ""): String {
        val path = withContext(Dispatchers.IO) { files.createNote(folder, baseName, content) }
        index = index.withNote(files.describe(path), content)
        return path
    }

    suspend fun createCanvas(folder: String, baseName: String = "未命名画布"): String {
        val path = withContext(Dispatchers.IO) { files.createCanvas(folder, baseName) }
        index = index.withFile(files.describe(path))
        return path
    }

    suspend fun createFolder(parent: String): String {
        val path = withContext(Dispatchers.IO) { files.createFolder(parent) }
        index = index.withFolder(path)
        return path
    }

    /** 笔记和画布重命名时保留原扩展名。 */
    fun renameSuffix(path: String): String = when (index.files[path]?.kind) {
        FileKind.NOTE, FileKind.CANVAS -> ".${VaultPaths.extension(path)}"
        else -> ""
    }

    /** 重命名文件或文件夹；调用方传入完整的新文件名。失败时抛出带中文说明的异常。 */
    suspend fun rename(path: String, newName: String): String {
        VaultPaths.validateName(newName.removeSuffix(renameSuffix(path)))?.let { error(it) }
        documents.values.filter { it.path == path || it.path.startsWith("$path/") }.forEach { save(it) }
        canvases.values.filter { it.path == path || it.path.startsWith("$path/") }.forEach { saveCanvas(it) }
        val newPath = writeLock.withLock {
            val moved = withContext(Dispatchers.IO) {
                files.rename(path, newName).also { if (it != path) StarFieldStore.onRenamed(files, path, it) }
            }
            if (moved != path) moveDocuments(path, moved)
            moved
        }
        if (newPath == path) return path
        StereoDisplayCache.invalidatePath(files.file(path).absolutePath)
        reindexSubtree(path, newPath)
        updateCanvasReferences(path, newPath)
        _events.emit(VaultEvent.Renamed(path, newPath))
        return newPath
    }

    /** 移入 `.fuan/trash/`，返回可用于撤销的凭据。 */
    suspend fun trash(path: String): TrashEntry {
        val entry = writeLock.withLock {
            documents.values.filter { it.path == path || it.path.startsWith("$path/") }.forEach {
                pendingSaves.remove(it)?.cancel()
                it.deleted = true
            }
            canvases.values.filter { it.path == path || it.path.startsWith("$path/") }.forEach {
                pendingCanvasSaves.remove(it)?.cancel()
                it.deleted = true
            }
            withContext(Dispatchers.IO) {
                files.trash(path).also { trashed ->
                    runCatching { VaultVisionService.invalidateImageTree(files, trashed.trashedFile, path) }
                }
            }
        }
        StereoDisplayCache.invalidatePath(files.file(path).absolutePath)
        index = index.without(path)
        _events.emit(VaultEvent.Deleted(path))
        return entry
    }

    suspend fun restore(entry: TrashEntry) {
        val restoredPath = writeLock.withLock {
            withContext(Dispatchers.IO) { files.restore(entry) }
        }
        reindexSubtree(null, restoredPath)
        markRestoredDocuments(restoredPath)
    }

    /** 列出当前仓库回收站全部项目（按删除时间倒序）。 */
    suspend fun listTrash(): List<TrashItem> = withContext(Dispatchers.IO) {
        files.listTrash()
    }

    /** 读取回收站中 Markdown 笔记的首行正文摘要。 */
    suspend fun loadTrashExcerpt(item: TrashItem): String? = withContext(Dispatchers.IO) {
        if (item.isDirectory || item.kind != FileKind.NOTE) return@withContext null
        extractNoteExcerpt(item.trashedFile)
    }

    /** 读取回收站项目的二级只读预览内容。 */
    suspend fun loadTrashPreview(item: TrashItem): TrashPreview = withContext(Dispatchers.IO) {
        readTrashPreview(item)
    }

    /**
     * 从回收站复原项目并重建索引（含已缺失的祖先文件夹）。
     * 返回实际复原到的仓库相对路径（冲突保留两者时可能为新文件名）。
     */
    suspend fun restoreFromTrash(item: TrashItem, renameOnConflict: Boolean = false): String {
        val restoredPath = writeLock.withLock {
            withContext(Dispatchers.IO) {
                files.restore(TrashEntry(item.originalPath, item.trashedFile), renameOnConflict)
            }
        }
        reindexSubtree(null, restoredPath)
        markRestoredDocuments(restoredPath)
        return restoredPath
    }

    /** 彻底删除回收站中的单个项目。 */
    suspend fun deleteTrashItem(item: TrashItem) {
        writeLock.withLock {
            withContext(Dispatchers.IO) { files.deleteTrashItem(item) }
        }
    }

    /** 清空当前仓库回收站，返回清除条目数。 */
    suspend fun emptyTrash(): Int = writeLock.withLock {
        withContext(Dispatchers.IO) { files.emptyTrash() }
    }

    private fun markRestoredDocuments(restoredPath: String) {
        documents.values.filter { it.path == restoredPath || it.path.startsWith("$restoredPath/") }
            .forEach { it.deleted = false }
        canvases.values.filter { it.path == restoredPath || it.path.startsWith("$restoredPath/") }
            .forEach { it.deleted = false }
    }

    private fun moveDocuments(oldPath: String, newPath: String) {
        canvases.entries.filter { it.key == oldPath || it.key.startsWith("$oldPath/") }.toList().forEach { (key, doc) ->
            canvases.remove(key)
            val updated = newPath + key.substring(oldPath.length)
            doc.path = updated
            canvases[updated] = doc
        }
        val moved = documents.entries.filter { it.key == oldPath || it.key.startsWith("$oldPath/") }
        moved.forEach { (key, doc) ->
            documents.remove(key)
            val updated = newPath + key.substring(oldPath.length)
            doc.path = updated
            documents[updated] = doc
        }
    }

    /** 从磁盘重新读入一个文件或整棵子树，替换掉旧路径下的索引。 */
    private suspend fun reindexSubtree(oldPath: String?, newPath: String) {
        val rescanned = withContext(Dispatchers.IO) {
            val root = files.file(newPath)
            val collected = mutableListOf<Pair<String, String?>>()
            if (root.isDirectory) {
                collected += newPath to null
                root.walkTopDown().filter { it != root && !it.name.startsWith(".") }.forEach { f ->
                    val rel = newPath + "/" + f.relativeTo(root).invariantSeparatorsPath
                    collected += rel to if (f.isFile && FileKind.of(rel) == FileKind.NOTE) files.readText(rel) else if (f.isDirectory) null else ""
                }
            } else {
                collected += newPath to if (FileKind.of(newPath) == FileKind.NOTE) files.readText(newPath) else ""
            }
            collected
        }
        var idx = if (oldPath != null) index.without(oldPath) else index
        VaultPaths.ancestors(newPath).forEach { ancestor ->
            if (files.file(ancestor).isDirectory) idx = idx.withFolder(ancestor)
        }
        rescanned.forEach { (path, text) ->
            val f = files.file(path)
            idx = when {
                f.isDirectory -> idx.withFolder(path)
                FileKind.of(path) == FileKind.NOTE -> idx.withNote(files.describe(path), text.orEmpty())
                else -> idx.withFile(files.describe(path))
            }
        }
        index = idx
    }

    companion object {
        private const val TAG = "FuanVault"
        /** 笔记与画布共用：停止修改 2 秒后保存。 */
        const val AUTOSAVE_DELAY_MS = 2_000L
        /** 主窗口标签页与侧栏会话防抖保存延迟。 */
        const val SESSION_AUTOSAVE_DELAY_MS = 300L
        private const val SAMPLE_ASSET_DIR = "sample-vault"
        private const val VAULT_DIR = "vault"

        /**
         * 仓库放在应用的外部私有目录（`/sdcard/Android/data/com.fuan.notes/files/vault`），
         * 不需要存储权限，开发期可直接 `adb push` 真实仓库进去。
         * 目录为空时拷入内置示例仓库。
         */
        suspend fun create(context: Context): VaultRepository = withContext(Dispatchers.IO) {
            val base = context.getExternalFilesDir(null) ?: context.filesDir
            val root = File(base, VAULT_DIR)
            val files = VaultFiles(root)
            // 空目录拷入示例仓库；是示例仓库且应用带来了新版时按版本刷新（规则见 SampleVault）；用户自己的仓库不动
            val outcome = runCatching { SampleVault.prepare(root, AssetBundled(context.assets, SAMPLE_ASSET_DIR)) }
                .onFailure { Log.e(TAG, "示例仓库准备失败", it) }.getOrNull()
            if (outcome != null && outcome != SampleVault.Outcome.NotSample && outcome != SampleVault.Outcome.UpToDate) Log.i(TAG, "示例仓库：$outcome（$root）")
            VaultRepository(files, if (File(root, SampleVault.MARKER).exists()) "示例仓库" else "我的仓库")
        }

        /** assets 里的示例仓库（`fixtures/vaults/sample-vault`，与 visionOS 共用）。 */
        private class AssetBundled(private val assets: AssetManager, private val dir: String) : SampleVault.Bundled {
            private val list: List<String> by lazy {
                val out = ArrayList<String>()
                fun walk(rel: String) {
                    val children = assets.list(if (rel.isEmpty()) dir else "$dir/$rel").orEmpty()
                    if (children.isEmpty() && rel.isNotEmpty()) { out += rel; return }
                    for (c in children) if (!c.startsWith(".")) walk(if (rel.isEmpty()) c else "$rel/$c")
                }
                walk("")
                out.sorted()
            }
            override fun files() = list
            override fun bytes(path: String): ByteArray = assets.open("$dir/$path").use { it.readBytes() }
        }

    }

    // —— 同步与切换仓库（只在文件末尾追加，不改上面已有函数的行为） ——

    /**
     * 立即保存所有打开中的笔记与画布，并等到写完。[flushAll] 只是发起保存；
     * 同步要读落盘后的字节、切换仓库前要确认没丢编辑，所以需要这个挂起版本。
     * [strict] 时仍有未保存的内容就抛出；同步过程中逐个文件调用时传 false，免得用户边打字边同步被误判为保存失败。
     */
    suspend fun saveAllNow(strict: Boolean = true) {
        documents.values.toList().forEach { save(it) }
        canvases.values.toList().forEach { saveCanvas(it) }
        saveSessionNow()
        // 已经 release 的文档在 scope 里另起了保存任务；排到写锁后面，等它们写完
        writeLock.withLock { }
        if (strict && (documents.values.any { !it.deleted && it.isDirty } || canvases.values.any { !it.deleted && it.isDirty })) {
            error("有笔记或画布未能保存，请稍后再试。")
        }
    }

    /**
     * 同步改写或删除了 [path] 之后调用：已打开的笔记 / 画布换成磁盘上的新内容（不留撤销点，
     * 否则撤销会把远端的修改悄悄改回去）；文件被删时按删除处理并通知窗口。
     */
    suspend fun syncChanged(path: String) {
        if (path.startsWith(".fuan/skills/")) {
            skills = withContext(Dispatchers.IO) { SkillStore.loadAll(files) }
            return
        }
        StereoDisplayCache.invalidatePath(files.file(path).absolutePath)
        val exists = withContext(Dispatchers.IO) {
            val target = files.file(path)
            if (target.isFile && FileKind.of(path) == FileKind.IMAGE) {
                runCatching { VaultVisionService.invalidateImageTree(files, target, path) }
            }
            target.isFile
        }
        documents[path]?.let { doc ->
            pendingSaves.remove(doc)?.cancel()
            if (!exists) {
                doc.deleted = true
                return@let
            }
            val loaded = withContext(Dispatchers.IO) { runCatching { files.read(path) }.getOrNull() } ?: return@let
            doc.format = loaded
            doc.savedText = loaded.text
            doc.replaceText(loaded.text)
            doc.history.clear()
        }
        canvases[path]?.let { doc ->
            pendingCanvasSaves.remove(doc)?.cancel()
            if (!exists) {
                doc.deleted = true
                return@let
            }
            // 远端的画布坏了就保留当前内容；不覆盖文件，等用户自己处理
            val parsed = withContext(Dispatchers.IO) { runCatching { JsonCanvas.decode(files.readText(path)) }.getOrNull() }
                ?: return@let
            doc.saved = parsed
            doc.replaceAll { parsed }
        }
        if (!exists) _events.emit(VaultEvent.Deleted(path))
    }

    /** 同步结束后重建索引（新增、改名、删除的文件都在这里体现）。 */
    suspend fun refreshAfterSync() = load()

    // —— 画布导入图片 ——

    /**
     * 把外来的图片（照片、文件、剪贴板）存进仓库的 `附件/`，重名时加序号（`名字 1.png`），返回仓库路径。
     * 撤销「加入」只移除卡片，不删这里写下的文件（canvas.md「新建与加入 · 导入」）。
     */
    suspend fun addAttachment(baseName: String, extension: String, bytes: ByteArray): String {
        val path = writeLock.withLock {
            withContext(Dispatchers.IO) {
                val p = files.uniquePath(ATTACHMENT_DIR, baseName, extension)
                files.write(p, bytes)
                p
            }
        }
        index = index.withFile(withContext(Dispatchers.IO) { files.describe(path) })
        return path
    }

    // —— 星图 AI 写入（docs/features/star-map-ai.md 第 7、8 节；visionOS aiReadNote / aiWriteNote / aiCreateNote）。
    //    只追加、不改上面已有函数的行为；调用方见 data/ai/StarAiController。 ——

    /** 读一篇笔记的磁盘原文（换行统一为 `\n`）。这篇正开着且有没存的修改时先存盘，免得改标签把它冲掉。读不到返回 null。 */
    internal suspend fun readNoteForAi(path: String): String? =
        withContext(Dispatchers.IO) { runCatching { files.read(path).text }.getOrNull() }

    suspend fun aiReadNote(path: String): String? {
        documents[path]?.let { if (!it.deleted && it.isDirty) save(it) }
        return readNoteForAi(path)
    }

    /** 改写一篇笔记（AI 改 frontmatter 标签与撤销用）：保持原文件的换行与 BOM，立即更新索引，开着的文档换成新内容。 */
    suspend fun aiWriteNote(path: String, text: String) {
        writeLock.withLock {
            withContext(Dispatchers.IO) { files.write(path, files.read(path).encode(text)) }
        }
        index = index.withNote(withContext(Dispatchers.IO) { files.describe(path) }, text)
        syncChanged(path)
    }

    // —— 画布 AI（docs/features/canvas-ai.md 第 6 节 C3；visionOS aiReadCanvas / aiWriteCanvas / aiDeleteCanvas）——

    /** 一张画布现在的原始字节。开着且有没存的改动时先存盘再读，保证内存与磁盘一致（撤销按字节比较）。读不到返回 null。 */
    suspend fun aiReadCanvas(path: String): ByteArray? {
        canvases[path]?.let { if (!it.deleted && it.isDirty) saveCanvas(it) }
        return withContext(Dispatchers.IO) { runCatching { files.file(path).takeIf { it.isFile }?.readBytes() }.getOrNull() }
    }

    /** 开着的画布里用画布的「撤销」撤掉了星图 AI 的那一步（星图据此让小卡的「撤销」失效）。 */
    var onAiCanvasUndone: (String) -> Unit = {}

    /**
     * AI 写画布（新建或整份覆盖）：直接写文件（会建缺的文件夹）；索引立即更新。开着的换成新内容：
     * [request] 非空是第几次请求的改写（进撤销栈、同一请求算一步）；null 是小卡的「撤销」退回（去掉那一步）。
     */
    suspend fun aiWriteCanvas(path: String, bytes: ByteArray, request: Int?) {
        val open = canvases[path]
        writeLock.withLock {
            open?.let { pendingCanvasSaves.remove(it)?.cancel() }
            withContext(Dispatchers.IO) { files.write(path, bytes) }
        }
        // 新建在还没有的文件夹里：文件夹也进索引
        var idx = index
        for (folder in VaultPaths.ancestors(path)) if (folder !in idx.folders) idx = idx.withFolder(folder)
        index = idx.withFile(withContext(Dispatchers.IO) { files.describe(path) })
        if (open != null) {
            runCatching { JsonCanvas.decode(String(bytes, Charsets.UTF_8)) }
                .onSuccess { open.deleted = false; if (request != null) open.applyAiWrite(it, request) else open.revertAiWrite(it) }
                .onFailure { Log.e(TAG, "AI 写入的画布读不回来：$path", it) }
        }
    }

    /**
     * 画布里的 AI（C2）开始写之前：内容有没存的改动先存盘（只差视图不存），再读文件的原始字节，撤销时原样写回。
     */
    suspend fun canvasBytesBeforeAi(doc: CanvasDocument): ByteArray? {
        if (!doc.deleted && doc.isContentDirty) saveCanvas(doc)
        return withContext(Dispatchers.IO) { runCatching { files.file(doc.path).takeIf { it.isFile }?.readBytes() }.getOrNull() }
    }

    /** 撤销画布 AI 那一步：把请求前的原始字节原样写回（排着的保存先取消；之后内容不脏，不会再按本应用的写法覆盖）。 */
    private suspend fun restoreCanvasBytes(doc: CanvasDocument, bytes: ByteArray) {
        writeLock.withLock {
            pendingCanvasSaves.remove(doc)?.cancel()
            if (doc.deleted) return
            val path = doc.path
            try {
                val file = withContext(Dispatchers.IO) {
                    files.write(path, bytes)
                    files.describe(path)
                }
                index = index.withFile(file)
                // 拿锁之前可能正有一次自动保存在写 AI 的内容、并把 saved 改回了它：内容还是撤销后的样子就重新记成已保存，
                // 免得下一次保存按本应用的写法覆盖刚写回的原始字节
                doc.saved = doc.docToSave
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "画布撤销写回失败：$path", e)
            }
        }
    }

    /** 撤销 AI 新建的画布：移进 `.fuan/trash/`（同手动删除，可从废纸篓找回）。 */
    suspend fun aiDeleteCanvas(path: String) { trash(path) }

    /** 写入 AI 合成的新笔记（路径已由 NoteDraft 算好、同名已加序号）；路径已被占用时抛异常，不覆盖。 */
    suspend fun aiCreateNote(path: String, content: String): String {
        writeLock.withLock {
            withContext(Dispatchers.IO) {
                check(!files.exists(path)) { "已有同名笔记：$path" }
                files.writeText(path, content)
            }
        }
        var idx = index
        for (folder in VaultPaths.ancestors(path)) if (folder !in idx.folders) idx = idx.withFolder(folder)
        index = idx.withNote(withContext(Dispatchers.IO) { files.describe(path) }, content)
        return path
    }
}

/** 画布里的 AI 正在运行，暂时不能从别处改这张画布。 */
class CanvasBusyException : Exception("画布里的 AI 正在整理，稍后再试")

/** 导入的图片放在仓库根目录的这个文件夹里（与 AVP 相同）。 */
const val ATTACHMENT_DIR = "附件"
