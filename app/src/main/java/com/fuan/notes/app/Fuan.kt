package com.fuan.notes.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.sync.OssClient
import com.fuan.notes.core.sync.OssConfig
import com.fuan.notes.core.sync.SyncMessages
import com.fuan.notes.core.sync.SyncOutcome
import com.fuan.notes.core.sync.VaultSync
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.data.CanvasDrawPrefs
import com.fuan.notes.data.StartupPrefs
import com.fuan.notes.data.VaultCatalog
import com.fuan.notes.data.VaultCatalogStore
import com.fuan.notes.data.VaultEntry
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.WindowPlacementPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.sync.OssCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.Bundle
import com.pico.spatial.ui.platform.containers.SpatialNavigator

/**
 * 进程级单例：持有唯一的仓库。所有笔记窗口都运行在同一进程，因此天然共享它。
 */
object Fuan {

    /** 新建笔记窗口的容器 id。 */
    const val NOTE_WINDOW = "note"
    /** 独立看图浮窗的容器 id。 */
    const val PHOTO_WINDOW = "photo"
    /** 桌面沙盘 Volumetric 窗口的容器 id。 */
    const val TABLETOP_WINDOW = "tabletop_window"
    /** 独立空间 AI 技能实验室窗口的容器 id。 */
    const val SKILL_PLAYGROUND_WINDOW = "skill_playground"
    const val ARG_PATH = "path"
    const val ARG_PLAYLIST = "playlist"

    /** 星图 Stage（STAR）。 */
    const val STAR_STAGE = "starmap"

    /** 空间双目相机取景 Stage（纯透视全空间）。 */
    const val CAMERA_STAGE = "camera"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var repository: VaultRepository? by mutableStateOf(null)
        private set

    var loadError: String? by mutableStateOf(null)
        private set

    /**
     * 星图是否打开。笔记窗口观察它：进入星图时收起自己，退出时还原，
     * 从而在退出时回到进入前的 Shared Space 状态。
     */
    var starMapOpen by mutableStateOf(false)

    /** 空间双目相机取景场是否打开。 */
    var cameraStageOpen by mutableStateOf(false)

    /** 任意全空间 Stage（星图 / 相机取景场）打开时，平面主窗与独立看图浮窗全部收起。 */
    val fullSpaceStageOpen: Boolean get() = starMapOpen || cameraStageOpen

    /**
     * 当前被星图收起的窗口数。收起与还原都只能在 Stage 打开期间调用，
     * 所以退出星图时要等它归零再关闭 Stage。
     */
    var minimizedWindows by mutableIntStateOf(0)

    private var started = false

    fun init(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        appContext = app
        StartupPrefs.init(app)
        WindowPlacementPrefs.init(app)
        CanvasDrawPrefs.init(app)
        AiServices.init(app)
        scope.launch {
            try {
                val base = app.getExternalFilesDir(null) ?: app.filesDir
                val store = VaultCatalogStore(base)
                val creds = OssCredentialStore(app)
                catalogStore = store
                credentials = creds
                // 首次启动或从单仓库版本升级：现有的 vault 成为目录里的第一个仓库
                val loadedCatalog = withContext(Dispatchers.IO) { store.load() }
                    ?: VaultRepository.create(app).let { withContext(Dispatchers.IO) { store.initialize(it.name) } }
                val catalog = cleanDeletedVaults(store, creds, loadedCatalog)
                val configs = withContext(Dispatchers.IO) {
                    catalog.entries.mapNotNull { e -> creds.read(e.id)?.let { e.id to it } }
                }
                val repo = openRepository(catalog.current)
                repo.load()
                ossConfigs.putAll(configs)
                vaults = catalog
                repository = repo
            } catch (e: Exception) {
                Log.e("Fuan", "仓库加载失败", e)
                loadError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    // —— 多仓库（设置 → 仓库） ——

    private var appContext: Context? = null
    private var catalogStore: VaultCatalogStore? = null
    private var credentials: OssCredentialStore? = null

    /** 仓库列表与当前仓库 id；加载完成前为 null。 */
    var vaults: VaultCatalog? by mutableStateOf(null)
        private set

    /** 正在变更仓库或同步配置。期间禁用仓库列表、同步按钮及配置操作。 */
    var vaultBusy by mutableStateOf(false)
        private set

    private suspend fun openRepository(entry: VaultEntry): VaultRepository {
        val app = checkNotNull(appContext)
        return when (entry.location) {
            // 原有仓库沿用原来的打开方式（目录为空时拷入示例仓库）
            VaultEntry.Location.ORIGINAL -> VaultRepository.create(app)
            VaultEntry.Location.MANAGED -> withContext(Dispatchers.IO) {
                val root = checkNotNull(catalogStore).root(entry).apply { mkdirs() }
                VaultRepository(VaultFiles(root), entry.name)
            }
        }
    }

    private fun requireIdle() {
        check(repository != null && vaults != null) { "仓库尚未加载。" }
        check(!syncing) { "请等待当前同步完成。" }
        check(!vaultBusy) { "请等待当前仓库操作完成。" }
    }

    private suspend fun <T> withVaultOperation(action: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        requireIdle()
        vaultBusy = true
        try {
            action()
        } finally {
            vaultBusy = false
        }
    }

    /**
     * 切换到仓库 [id]：先把所有窗口的编辑写盘，再整体换成新仓库并加载。
     * 窗口观察 [repository]，会自动换成新仓库的内容。失败时抛出带中文说明的异常，当前仓库不变。
     */
    suspend fun switchVault(id: String) = scope.async {
        withVaultOperation {
            val catalog = checkNotNull(vaults)
            if (catalog.currentId == id) return@withVaultOperation
            val entry = checkNotNull(catalog.entry(id)) { "找不到该仓库。" }
            repository?.saveAllNow()
            // 新仓库先加载成功，再写目录、换实例，失败时不留下半切换状态
            val repo = openRepository(entry).also { it.load() }
            withContext(NonCancellable) {
                com.fuan.notes.ui.starfield.StarFieldLauncher.clearPendingNavigation()
                com.fuan.notes.ui.camera.CameraSessionCoordinator.clearForVaultSwitch()
                com.fuan.notes.data.ai.SkillPlaygroundCoordinator.clearForVaultSwitch()
                vaults = withContext(Dispatchers.IO) { checkNotNull(catalogStore).select(catalog, id) }
                repository = repo
            }
        }
    }.await()

    /** 新建空仓库并切换过去。名字为空或与已有仓库重名时抛出。 */
    suspend fun createVault(name: String) = scope.async {
        withVaultOperation {
            val catalog = checkNotNull(vaults)
            repository?.saveAllNow()
            withContext(NonCancellable) {
                val next = withContext(Dispatchers.IO) { checkNotNull(catalogStore).create(catalog, name) }
                val repo = openRepository(next.current).also { it.load() }
                com.fuan.notes.ui.starfield.StarFieldLauncher.clearPendingNavigation()
                com.fuan.notes.ui.camera.CameraSessionCoordinator.clearForVaultSwitch()
                com.fuan.notes.data.ai.SkillPlaygroundCoordinator.clearForVaultSwitch()
                vaults = next
                repository = repo
            }
        }
    }.await()

    /** 从列表移除非当前仓库。返回本机文件与凭据是否都已清理。 */
    suspend fun deleteVault(id: String): Boolean = scope.async {
        withVaultOperation {
            val catalog = checkNotNull(vaults)
            val store = checkNotNull(catalogStore)
            val creds = checkNotNull(credentials)
            // 设置窗口可能关闭，目录提交、内存状态和本机清理仍须完成。
            withContext(NonCancellable) {
                val next = withContext(Dispatchers.IO) { store.delete(catalog, id) }
                vaults = next
                ossConfigs.remove(id)
                syncStatus.remove(id)
                val cleaned = cleanDeletedVaults(store, creds, next)
                vaults = cleaned
                cleaned.pendingDeletions.none { it.id == id }
            }
        }
    }.await()

    private suspend fun cleanDeletedVaults(store: VaultCatalogStore, creds: OssCredentialStore, catalog: VaultCatalog): VaultCatalog =
        withContext(Dispatchers.IO) {
            try {
                store.cleanPendingDeletions(catalog, { creds.write(it, null) }) {
                    Log.w("Fuan", "本机仓库待清理，下次启动时重试", it)
                }
            } catch (e: Exception) {
                Log.w("Fuan", "无法更新仓库清理记录，下次启动时重试", e)
                catalog
            }
        }

    // —— 阿里云 OSS 同步 ——

    /** 各仓库的 OSS 配置（仓库 id → 配置）；没有条目即未连接。 */
    val ossConfigs = mutableStateMapOf<String, OssConfig>()

    /** 本次会话中各仓库的同步结果文案（设置页「阿里云 OSS」显示）；不持久化。 */
    val syncStatus = mutableStateMapOf<String, String>()

    /** 正在同步。同步按钮据此显示进度。 */
    var syncing by mutableStateOf(false)
        private set

    /** 当前仓库已配置 OSS：侧栏只在这时显示「同步」。 */
    val canSync: Boolean get() = vaults?.currentId?.let { it in ossConfigs } == true

    /** 当前仓库的 OSS 配置，未连接为 null。 */
    val currentOssConfig: OssConfig? get() = vaults?.currentId?.let { ossConfigs[it] }

    /** 当前仓库的同步结果文案。 */
    val currentSyncStatus: String get() = vaults?.currentId?.let { syncStatus[it] }.orEmpty()

    /**
     * 为当前仓库保存 OSS 配置（先校验，不合格时抛出 [com.fuan.notes.core.sync.SyncException]，消息可直接显示）。
     * 远端位置变了就丢掉新位置上可能残留的旧同步记录，按首次同步合并。
     */
    suspend fun saveOssConfig(draft: OssConfig) = withVaultOperation {
        val value = draft.validated()
        val id = vaults!!.currentId
        val repo = repository!!
        val old = ossConfigs[id]
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                if (old != null && old.remoteId != value.remoteId) VaultSync.resetBaseline(repo.files, value)
                checkNotNull(credentials).write(id, value)
            }
            ossConfigs[id] = value
            syncStatus[id] = SyncMessages.SAVED
        }
    }

    /** 校验并测试当前对象存储草稿的连通性（不修改已保存配置），返回成功提示；失败时抛出 [com.fuan.notes.core.sync.SyncException]。 */
    suspend fun testOssConnection(draft: OssConfig): String {
        requireIdle()
        val value = draft.validated()
        withContext(Dispatchers.IO) { OssClient(value).testConnection() }
        return "成功：已连通 ${value.label}"
    }

    /** 断开当前仓库的 OSS：删掉凭据，本地文件与同步记录都保留，之后可继续离线编辑。 */
    suspend fun disconnectOss() = withVaultOperation {
        val id = vaults!!.currentId
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { checkNotNull(credentials).write(id, null) }
            ossConfigs.remove(id)
            syncStatus[id] = SyncMessages.DISCONNECTED
        }
    }

    /**
     * 手动同步当前仓库。先保存所有窗口的编辑；同步中改写的文件会推给已打开的笔记 / 画布，
     * 结束后重建索引。不抛异常：失败也返回 [SyncOutcome]（[SyncOutcome.failed] 为真）。
     * 在应用级 [scope] 中执行，即使调用方（例如可收起的侧栏 Subwindow）在同步途中销毁，
     * 同步仍会安全完成并更新状态。
     */
    suspend fun sync(): SyncOutcome = scope.async {
        val repo = repository
        val id = vaults?.currentId
        if (repo == null || id == null) return@async SyncOutcome.failure("仓库尚未加载。")
        val config = ossConfigs[id] ?: return@async SyncOutcome.failure("当前仓库尚未配置对象存储同步。")
        if (syncing) return@async SyncOutcome.failure("请等待当前同步完成。")
        if (vaultBusy) return@async SyncOutcome.failure("请等待当前仓库操作完成。")
        syncing = true
        syncStatus[id] = SyncMessages.RUNNING
        try {
            repo.saveAllNow()
            val engine = VaultSync(
                repo.files, OssClient(config), VaultSync.baselinePath(config),
                flush = { withContext(Dispatchers.Main.immediate) { repo.saveAllNow(strict = false) } },
                changed = { path -> withContext(Dispatchers.Main.immediate) { repo.syncChanged(path) } },
            )
            val outcome = SyncOutcome.success(withContext(Dispatchers.IO) { engine.run() })
            syncStatus[id] = outcome.detail
            outcome
        } catch (e: CancellationException) {
            syncStatus[id] = SyncMessages.failure("已取消")
            throw e
        } catch (e: Exception) {
            Log.w("Fuan", "同步失败", e)
            val outcome = SyncOutcome.failure(e.message)
            syncStatus[id] = outcome.detail
            outcome
        } finally {
            withContext(NonCancellable) {
                runCatching { repo.refreshAfterSync() }.onFailure { Log.e("Fuan", "同步后重建索引失败", it) }
            }
            syncing = false
        }
    }.await()

    /** 在应用级作用域发起同步，收起侧栏不会中断同步或丢失完成通知。 */
    fun launchSync(onComplete: (SyncOutcome) -> Unit = {}) {
        scope.launch {
            val outcome = sync()
            onComplete(outcome)
        }
    }

    /** 新开一个窗口（按本设备设置放在当前窗口左侧或右侧）；path 为 null 时是起始页。 */
    fun openNoteWindow(navigator: SpatialNavigator, path: String?) {
        navigator.openWindowContainer(NOTE_WINDOW, null, Bundle().apply { path?.let { putString(ARG_PATH, it) } })
    }

    /** 在独立看图浮窗中打开图片（按本设备设置放在当前聚焦窗口左侧或右侧）。 */
    fun openPhotoWindow(navigator: SpatialNavigator, path: String, playlist: List<String> = listOf(path)) {
        val list = if (playlist.isEmpty()) listOf(path) else playlist
        navigator.openWindowContainer(
            PHOTO_WINDOW,
            null,
            Bundle().apply {
                putString(ARG_PATH, path)
                putStringArrayList(ARG_PLAYLIST, ArrayList(list))
            },
        )
    }

    /** 在独立桌面沙盘 Volumetric 窗口中打开画布（按本设备设置放在当前聚焦窗口左侧或右侧，按路径作为 tag 去重，再次打开自动聚焦）。 */
    fun openTabletopWindow(navigator: SpatialNavigator, path: String) {
        if (path.isBlank()) return
        navigator.openWindowContainer(
            TABLETOP_WINDOW,
            path,
            Bundle().apply { putString(ARG_PATH, path) },
        )
    }

    /** 打开独立空间 AI 技能实验室窗口（单实例复用，按本设备设置浮于当前聚焦窗口左侧或右侧）。 */
    fun openSkillPlayground(navigator: SpatialNavigator) {
        navigator.openWindowContainer(SKILL_PLAYGROUND_WINDOW, SKILL_PLAYGROUND_WINDOW, null)
    }
}
