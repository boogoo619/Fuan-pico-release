package com.fuan.notes.ui.matrix

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.ui.camera.CameraSessionCoordinator
import com.fuan.notes.ui.common.StageSessionRecord
import com.fuan.notes.ui.common.StageSessionRegistration
import com.fuan.notes.ui.common.StageSessionRegistry
import com.fuan.notes.ui.starfield.StarFieldLauncher
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 矩阵模式的进出（docs/features/matrix-mode.md「进入」「退出」）。
 *
 * 与星图同一套「收起 / 还原」做法，但标记各自独立、不改 `Fuan`：
 * - [enter] 打开 Stage（[STAGE]，完全沉浸）；
 * - 进程级单实例会话登记表 [MatrixSessionRegistry] 确保同一时间至多存在一个活跃矩阵空间；
 * - Stage 前台可见时 [open] 为 true，挂了 [MatrixWindowHook] 的笔记窗口观察它收起自己，变回 false 时还原；
 * - 收起与还原只能在有 Stage 打开时调用，所以正常退场或系统切出 `ON_STOP` 均先置 [open] 为 false、等 [minimizedWindows] 归零再关 Stage。
 */
object MatrixLauncher {
    /** Stage 的 id（在 `Main.kt` 注册）。 */
    const val STAGE = "matrix"
    const val ARG_PATH = "path"

    private val sessionRegistry = MatrixSessionRegistry<SpatialNavigator>()

    /** 矩阵模式的 Stage 是否可见（拥有当前活跃会话且处于前台）。 */
    var open by mutableStateOf(false)
        internal set

    /** 正在打开或清理重入矩阵 Stage。 */
    var entering by mutableStateOf(false)
        private set

    /** 当前进程中仍存活（尚未走到 `onDispose`）的矩阵 Stage 实例数。 */
    var aliveSessionCount by mutableIntStateOf(0)
        private set

    /** 最近一次进入的笔记。 */
    var path by mutableStateOf<String?>(null)
        private set

    /** 当前被矩阵模式收起的窗口数。 */
    var minimizedWindows by mutableIntStateOf(0)
        internal set

    /** 最近一次进入失败的原因（给界面显示提示用），成功进入后清空。 */
    var lastError by mutableStateOf<String?>(null)

    private var registrationSeq by mutableIntStateOf(0)

    /** 全部存活窗口的导航器栈（栈顶为最近活跃/获得焦点的窗口）。由 [MatrixWindowHook] 登记与移除。 */
    private val navigators = ActiveNavigatorStack<SpatialNavigator>()
    internal val navigator: SpatialNavigator? get() = navigators.top()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun hasOtherFullSpaceStage(): Boolean =
        Fuan.fullSpaceStageOpen ||
            StarFieldLauncher.entering ||
            StarFieldLauncher.aliveSessionCount > 0 ||
            CameraSessionCoordinator.entering ||
            CameraSessionCoordinator.aliveSessionCount > 0

    private fun syncSessionState() {
        open = sessionRegistry.hasForegroundSession
        aliveSessionCount = sessionRegistry.aliveCount
        registrationSeq = sessionRegistry.registrationSequence.toInt()
    }

    internal fun registerNavigator(nav: SpatialNavigator) {
        navigators.register(nav)
    }

    internal fun promoteNavigator(nav: SpatialNavigator) {
        navigators.promote(nav)
    }

    internal fun unregisterNavigator(nav: SpatialNavigator) {
        navigators.unregister(nav)
    }

    internal fun registerSession(
        navigator: SpatialNavigator,
        forceFinish: () -> Unit,
    ): MatrixSessionRegistration =
        sessionRegistry.register(navigator, forceFinish).also { syncSessionState() }

    internal fun onSessionStarted(sessionId: Long): Boolean =
        sessionRegistry.onStart(sessionId).also { syncSessionState() }

    internal fun markSessionClosing(sessionId: Long): Boolean =
        sessionRegistry.markClosing(sessionId).also { syncSessionState() }

    internal fun unregisterSession(sessionId: Long) {
        sessionRegistry.unregister(sessionId)
        syncSessionState()
    }

    internal fun isSessionOwner(sessionId: Long): Boolean = sessionRegistry.isOwner(sessionId)

    internal fun isSessionOwnerOrIdle(sessionId: Long): Boolean = sessionRegistry.isOwnerOrIdle(sessionId)

    internal fun isSessionAlive(sessionId: Long): Boolean = sessionRegistry.isAlive(sessionId)

    /**
     * 系统方式切出矩阵空间（`ON_STOP`）或陈旧实例被拉回前台时，
     * 立即释放前台标记以还原笔记窗口，并主动关闭后台 Stage 释放全部原生资源。
     */
    internal fun closeSessionFromBackground(sessionId: Long) {
        if (!sessionRegistry.isAlive(sessionId)) return
        sessionRegistry.markClosing(sessionId)
        syncSessionState()
        scope.launch {
            if (minimizedWindows > 0) {
                withTimeoutOrNull(MatrixTuning.SYSTEM_EXIT_RESTORE_WAIT_MS) {
                    snapshotFlow { minimizedWindows }.first { it <= 0 }
                }
            }
            val rec = sessionRegistry.record(sessionId) ?: return@launch
            if (sessionRegistry.activeSessionId == null && !hasOtherFullSpaceStage()) {
                runCatching { rec.navigator.closeStage() }
                withTimeoutOrNull(MatrixTuning.STAGE_CLOSE_WAIT_MS) {
                    snapshotFlow { aliveSessionCount }.first { !sessionRegistry.isAlive(sessionId) }
                }
            }
            if (sessionRegistry.isAlive(sessionId)) {
                Log.w(TAG, "系统退场关闭矩阵 Stage 未释放，强制结束 Activity（session=$sessionId）")
                runCatching { rec.forceFinish() }
            }
        }
    }

    /** 正常退场调用 `closeStage()` 后确认实例在限定时间内销毁，超时兜底结束宿主 Activity。 */
    internal fun ensureSessionDestroyedAfterClose(sessionId: Long) {
        if (!sessionRegistry.isAlive(sessionId)) return
        scope.launch {
            withTimeoutOrNull(MatrixTuning.STAGE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { !sessionRegistry.isAlive(sessionId) }
            }
            val rec = sessionRegistry.record(sessionId) ?: return@launch
            Log.w(TAG, "矩阵 Stage 退场超时未销毁，强制结束 Activity（session=$sessionId）")
            runCatching { rec.forceFinish() }
        }
    }

    /** 进入矩阵模式：优先使用调用窗口的 [navigator]，未传入时回落到最近活跃的已登记窗口。 */
    fun enter(path: String, navigator: SpatialNavigator? = null, onFailure: ((String) -> Unit)? = null) {
        if (open || entering) return
        if (hasOtherFullSpaceStage()) {
            val msg = "请先退出当前沉浸空间"
            lastError = msg
            onFailure?.invoke(msg)
            return
        }
        val nav = navigator ?: this.navigator
        if (nav == null) {
            val msg = "没有可用的窗口"
            lastError = msg
            Log.w(TAG, "进入失败：没有登记的窗口（缺 MatrixWindowHook）")
            onFailure?.invoke(msg)
            return
        }
        scope.launch {
            if (!enter(nav, path)) {
                onFailure?.invoke(lastError ?: "暂时无法进入矩阵模式")
            }
        }
    }

    /** 用指定窗口的导航器进入。返回是否成功打开。 */
    suspend fun enter(navigator: SpatialNavigator, path: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (hasOtherFullSpaceStage()) {
                lastError = "请先退出当前沉浸空间"
                return@withContext false
            }
            if (open || entering) return@withContext false
            entering = true
            try {
                if (sessionRegistry.hasAliveSession) {
                    val cleared = closeAllAliveSessionsAndAwait(navigator)
                    if (!cleared) {
                        val msg = "矩阵空间正在退出，请稍后再试"
                        lastError = msg
                        Log.w(TAG, "进入拦截：仍有残留矩阵 Stage 未释放（alive=$aliveSessionCount）")
                        return@withContext false
                    }
                }
                if (hasOtherFullSpaceStage()) {
                    lastError = "请先退出当前沉浸空间"
                    return@withContext false
                }
                this@MatrixLauncher.path = path
                val expectedSeq = registrationSeq + 1
                Fuan.repository?.flushAll()
                val bundle = Bundle().apply { putString(ARG_PATH, path) }
                val result = runCatching {
                    // 隐藏系统默认灰白手模，交由 MatrixStage 渲染 52 关节绿色矩阵「代码之手」
                    navigator.openStage(STAGE, StageStyle.Full, bundle, UpperLimbRenderMode.Hidden)
                }.getOrElse { e -> Log.w(TAG, "openStage 抛出异常", e); null }
                Log.i(TAG, "打开矩阵 Stage：$result")
                if (result is OpenStageResult.Allowed) {
                    lastError = null
                    withTimeoutOrNull(MatrixTuning.LAUNCH_MOUNT_WAIT_MS) {
                        snapshotFlow { registrationSeq }.first { it >= expectedSeq }
                    }
                    true
                } else {
                    lastError = "暂时无法进入矩阵模式"
                    false
                }
            } finally {
                entering = false
            }
        }

    private suspend fun closeAllAliveSessionsAndAwait(fallbackNavigator: SpatialNavigator): Boolean {
        val stale = sessionRegistry.markAllClosing()
        syncSessionState()
        if (minimizedWindows > 0) {
            withTimeoutOrNull(MatrixTuning.SYSTEM_EXIT_RESTORE_WAIT_MS) {
                snapshotFlow { minimizedWindows }.first { it <= 0 }
            }
        }
        if (!hasOtherFullSpaceStage()) {
            val targetNav = stale.firstOrNull()?.navigator ?: fallbackNavigator
            runCatching { targetNav.closeStage() }
            withTimeoutOrNull(MatrixTuning.STALE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { it <= 0 }
            }
        }
        if (aliveSessionCount > 0) {
            for (rec in sessionRegistry.aliveRecords()) {
                runCatching { rec.forceFinish() }
            }
            withTimeoutOrNull(MatrixTuning.STAGE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { it <= 0 }
            }
        }
        return aliveSessionCount <= 0
    }

    internal const val TAG = "FuanMatrix"
}

/**
 * 笔记窗口里的挂钩：矩阵模式打开时收起本窗口，退出前还原；并把本窗口的导航器登记给 [MatrixLauncher.enter]。
 * 没有界面，放在窗口内容的任何位置都可以。
 */
@Composable
fun MatrixWindowHook() {
    val navigator = LocalSpatialNavigator.current
    val focused by LocalSpatialContainerStateManager.current.isFocused
    val scope = rememberCoroutineScope()
    LaunchedEffect(navigator, focused) {
        if (focused) MatrixLauncher.promoteNavigator(navigator)
    }
    DisposableEffect(navigator) {
        MatrixLauncher.registerNavigator(navigator)
        var minimized = false
        val job = scope.launch {
            snapshotFlow { MatrixLauncher.open }.collect { open ->
                if (open && !minimized) {
                    // Stage 刚打开时可能尚未就绪，短暂重试（同星图）
                    repeat(10) {
                        if (minimized || !MatrixLauncher.open) return@repeat
                        minimized = runCatching { navigator.minimizeWindowContainer() }.getOrDefault(false)
                        if (minimized) MatrixLauncher.minimizedWindows++ else delay(200)
                    }
                } else if (!open && minimized) {
                    runCatching { navigator.restoreWindowContainer() }
                    minimized = false
                    MatrixLauncher.minimizedWindows = (MatrixLauncher.minimizedWindows - 1).coerceAtLeast(0)
                }
            }
        }
        onDispose {
            job.cancel()
            if (minimized) {
                MatrixLauncher.minimizedWindows = (MatrixLauncher.minimizedWindows - 1).coerceAtLeast(0)
            }
            MatrixLauncher.unregisterNavigator(navigator)
        }
    }
}

internal typealias MatrixSessionRegistration = StageSessionRegistration

internal typealias MatrixSessionRecord<Nav> = StageSessionRecord<Nav>

internal typealias MatrixSessionRegistry<Nav> = StageSessionRegistry<Nav>

/**
 * 存活窗口导航器栈：按实例引用登记/置顶/移除，避免打开并关闭第二个窗口时把主窗口的导航器清成 null。
 */
internal class ActiveNavigatorStack<T : Any> {
    private val items = ArrayList<T>()

    fun register(item: T) {
        items.removeAll { it === item }
        items.add(item)
    }

    fun promote(item: T) {
        if (items.any { it === item }) {
            items.removeAll { it === item }
            items.add(item)
        }
    }

    fun unregister(item: T) {
        items.removeAll { it === item }
    }

    fun top(): T? = items.lastOrNull()
}

/**
 * 调试开关（默认全部关闭，只在用 adb 设了属性时生效；每个进程只生效一次）：
 * - `adb shell setprop debug.fuan.matrix <笔记路径>`：应用启动、仓库加载完后直接进矩阵模式；
 * - `adb shell setprop debug.fuan.matrix.pills 1`：启动后在主窗口上直接演一次药丸（`red` 则 2 秒后自动选红色，
 *   路径取 `debug.fuan.matrix`，没设就用 `欢迎使用 浮案.md`）；
 * - `adb shell setprop debug.fuan.matrix.exit <秒>`：进入矩阵模式后过这么久自动定时退场（验证还原）。
 * 清掉：`adb shell setprop debug.fuan.matrix ""`（属性在模拟器重启前一直有效）。
 */
@Composable
fun MatrixDebugHook() {
    MatrixWindowHook()
    val context = LocalContext.current
    if (!DebugProps.isDebuggable(context)) return
    val pills = remember { MatrixPillState() }
    var pillPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (MatrixDebug.consumed) return@LaunchedEffect
        MatrixDebug.consumed = true
        val path = withContext(Dispatchers.IO) { MatrixDebug.prop(context, "debug.fuan.matrix") }
        val pillMode = withContext(Dispatchers.IO) { MatrixDebug.prop(context, "debug.fuan.matrix.pills") }
        if (path.isEmpty() && pillMode.isEmpty()) return@LaunchedEffect
        snapshotFlow { Fuan.repository }.first { it != null }
        delay(2_000)
        if (pillMode.isNotEmpty()) {
            Log.i(MatrixLauncher.TAG, "调试：演药丸（$pillMode）")
            pillPath = path.ifEmpty { "欢迎使用 浮案.md" }
            pills.show()
            if (pillMode == "red") {
                delay(2_500)
                pills.chooseRed()
            }
        } else {
            Log.i(MatrixLauncher.TAG, "调试：直接进入矩阵模式 $path")
            MatrixLauncher.enter(path)
        }
    }
    if (pills.visible) {
        Box(Modifier.fillMaxSize()) {
            MatrixPillStage(
                state = pills,
                onRed = { pillPath?.let { MatrixLauncher.enter(it) } },
                onBlue = { Log.i(MatrixLauncher.TAG, "调试：选了蓝色") },
            )
        }
    }
}

internal object MatrixDebug {
    var consumed = false

    /** 仅在 Debuggable 构建中读取调试系统属性，Release 构建直接返回空串。 */
    fun prop(context: Context, key: String): String = DebugProps.get(context, key)
}
