package com.fuan.notes.ui.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.stereo.CaptureCompletionEvent
import com.fuan.notes.core.stereo.CaptureOrigin
import com.fuan.notes.data.stereo.StereoCaptureEngine
import com.fuan.notes.ui.common.StageLifecycleTimeouts
import com.fuan.notes.ui.common.StageSessionRegistry
import com.fuan.notes.ui.matrix.MatrixLauncher
import com.fuan.notes.ui.page.PageState
import com.fuan.notes.ui.starfield.StarFieldLauncher
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 空间双目相机进程级协调器：
 * - 统一处理 `CAMERA` 运行时权限申请与 `ON_RESUME` 自动拉起；
 * - 维护当前发起窗口上下文 [activeOrigin] 与拍后回窗分发事件 [completionEvent]。
 */
object CameraSessionCoordinator {
    private const val TAG = "FuanCamSession"
    const val REQ_CAMERA_PERMISSION = 3102
    const val REQ_HAND_PERMISSION = 3103
    const val PERMISSION_HAND_TRACKING = "com.picovr.permission.HAND_TRACKING"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionRegistry = StageSessionRegistry<SpatialNavigator>()

    var entering by mutableStateOf(false)
        private set
    var aliveSessionCount by mutableIntStateOf(0)
        private set
    private var registrationSeq by mutableIntStateOf(0)

    var activeOrigin: CaptureOrigin? by mutableStateOf(null)
    var completionEvent: CaptureCompletionEvent? by mutableStateOf(null)
    var pendingPermission: CaptureOrigin? = null
    var postCaptureAiHandler: ((CaptureOrigin, List<String>, PageState) -> Boolean)? = null
    private var handTrackingAsked = false

    private fun syncSessionState() {
        Fuan.cameraStageOpen = sessionRegistry.hasForegroundSession
        aliveSessionCount = sessionRegistry.aliveCount
        registrationSeq = sessionRegistry.registrationSequence.toInt()
    }

    internal fun hasOtherFullSpaceStage(): Boolean =
        Fuan.starMapOpen ||
            StarFieldLauncher.entering ||
            StarFieldLauncher.aliveSessionCount > 0 ||
            MatrixLauncher.open ||
            MatrixLauncher.entering ||
            MatrixLauncher.aliveSessionCount > 0

    internal fun registerSession(
        navigator: SpatialNavigator,
        forceFinish: () -> Unit,
    ) = sessionRegistry.register(navigator, forceFinish).also { syncSessionState() }

    internal fun onSessionStarted(sessionId: Long): Boolean =
        sessionRegistry.onStart(sessionId).also { syncSessionState() }

    internal fun markSessionClosing(sessionId: Long): Boolean =
        sessionRegistry.markClosing(sessionId).also { syncSessionState() }

    internal fun unregisterSession(sessionId: Long) {
        sessionRegistry.unregister(sessionId)
        syncSessionState()
    }

    internal fun isSessionOwner(sessionId: Long): Boolean = sessionRegistry.isOwner(sessionId)

    internal fun isSessionAlive(sessionId: Long): Boolean = sessionRegistry.isAlive(sessionId)

    /**
     * 系统方式切出相机取景场（`ON_STOP`）或陈旧实例被拉回前台时，
     * 立即释放前台标记以还原主窗口，并主动关闭后台 Stage 释放追踪与渲染资源。
     */
    internal fun closeSessionFromBackground(sessionId: Long) {
        if (!sessionRegistry.isAlive(sessionId)) return
        sessionRegistry.markClosing(sessionId)
        syncSessionState()
        scope.launch {
            if (Fuan.minimizedWindows > 0) {
                withTimeoutOrNull(StageLifecycleTimeouts.SYSTEM_EXIT_RESTORE_WAIT_MS) {
                    snapshotFlow { Fuan.minimizedWindows }.first { it <= 0 }
                }
            }
            val rec = sessionRegistry.record(sessionId) ?: return@launch
            if (sessionRegistry.activeSessionId == null && !hasOtherFullSpaceStage()) {
                runCatching { rec.navigator.closeStage() }
                withTimeoutOrNull(StageLifecycleTimeouts.STAGE_CLOSE_WAIT_MS) {
                    snapshotFlow { aliveSessionCount }.first { !sessionRegistry.isAlive(sessionId) }
                }
            }
            if (sessionRegistry.isAlive(sessionId)) {
                Log.w(TAG, "系统退场关闭相机 Stage 未释放，强制结束 Activity（session=$sessionId）")
                runCatching { rec.forceFinish() }
            }
        }
    }

    /** 正常退场调用 `closeStage()` 后确认实例在限定时间内销毁，超时兜底结束宿主 Activity。 */
    internal fun ensureSessionDestroyedAfterClose(sessionId: Long) {
        if (!sessionRegistry.isAlive(sessionId)) return
        scope.launch {
            withTimeoutOrNull(StageLifecycleTimeouts.STAGE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { !sessionRegistry.isAlive(sessionId) }
            }
            val rec = sessionRegistry.record(sessionId) ?: return@launch
            Log.w(TAG, "相机 Stage 退场超时未销毁，强制结束 Activity（session=$sessionId）")
            runCatching { rec.forceFinish() }
        }
    }

    fun launchCapture(
        context: Context,
        navigator: SpatialNavigator,
        origin: CaptureOrigin,
        onNotify: (String) -> Unit,
    ) {
        if (Fuan.cameraStageOpen || entering) return
        if (hasOtherFullSpaceStage()) {
            onNotify("请先退出当前沉浸空间")
            return
        }
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm || StereoCaptureEngine.isMockCaptureEnabled()) {
            openCameraStage(navigator, origin, onNotify)
            return
        }

        val hostActivity = context.findActivity()
        if (hostActivity == null) {
            onNotify("无法请求相机权限，请重试")
            return
        }
        pendingPermission = origin
        val perms = buildList {
            add(Manifest.permission.CAMERA)
            if (!hasHandTrackingPermission(context)) {
                handTrackingAsked = true
                add(PERMISSION_HAND_TRACKING)
            }
        }.toTypedArray()
        runCatching {
            hostActivity.requestPermissions(perms, REQ_CAMERA_PERMISSION)
        }.onFailure { err ->
            Log.w(TAG, "请求相机权限失败", err)
            pendingPermission = null
            onNotify("无法拉起相机权限弹窗")
        }
    }

    fun hasHandTrackingPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION_HAND_TRACKING) ==
            PackageManager.PERMISSION_GRANTED

    /** 每个进程仅主动询问一次手部追踪权限；拒绝时由底部悬浮快门条与手柄按键兜底。 */
    fun requestHandTrackingOnceIfMissing(context: Context) {
        if (hasHandTrackingPermission(context) || handTrackingAsked) return
        handTrackingAsked = true
        val hostActivity = context.findActivity() ?: return
        runCatching {
            hostActivity.requestPermissions(arrayOf(PERMISSION_HAND_TRACKING), REQ_HAND_PERMISSION)
        }.onFailure { err ->
            Log.w(TAG, "请求手部追踪权限失败", err)
        }
    }

    fun handleResumePermission(
        context: Context,
        navigator: SpatialNavigator,
        onNotify: (String) -> Unit,
    ) {
        val origin = pendingPermission ?: return
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        pendingPermission = null
        if (hasPerm) {
            openCameraStage(navigator, origin, onNotify)
        } else {
            onNotify("未授予相机权限，无法开启拍照")
        }
    }

    fun consumeCompletion(windowToken: Any): CaptureCompletionEvent? {
        val event = completionEvent ?: return null
        if (event.origin.windowToken !== windowToken) return null
        completionEvent = null
        return event
    }

    fun clearForVaultSwitch() {
        activeOrigin = null
        completionEvent = null
        pendingPermission = null
    }

    private fun openCameraStage(
        navigator: SpatialNavigator,
        origin: CaptureOrigin,
        onNotify: (String) -> Unit,
    ) {
        if (Fuan.cameraStageOpen || entering) return
        if (hasOtherFullSpaceStage()) {
            onNotify("请先退出当前沉浸空间")
            return
        }
        scope.launch {
            if (Fuan.cameraStageOpen || entering) return@launch
            if (hasOtherFullSpaceStage()) {
                onNotify("请先退出当前沉浸空间")
                return@launch
            }
            entering = true
            try {
                if (sessionRegistry.hasAliveSession) {
                    val cleared = closeAllAliveSessionsAndAwait(navigator)
                    if (!cleared) {
                        Log.w(TAG, "进入拦截：仍有残留相机 Stage 未释放（alive=$aliveSessionCount）")
                        onNotify("拍照取景正在退出，请稍后再试")
                        return@launch
                    }
                }
                if (hasOtherFullSpaceStage()) {
                    onNotify("请先退出当前沉浸空间")
                    return@launch
                }
                Fuan.repository?.flushAll()
                activeOrigin = origin
                val expectedSeq = registrationSeq + 1
                val result = runCatching {
                    navigator.openStage(
                        id = Fuan.CAMERA_STAGE,
                        style = StageStyle.Mixed,
                        bundle = null,
                        upperLimbRenderMode = UpperLimbRenderMode.Visible,
                    )
                }.getOrElse { err ->
                    Log.w(TAG, "openStage 抛出异常", err)
                    null
                }
                if (result is OpenStageResult.Allowed) {
                    withTimeoutOrNull(StageLifecycleTimeouts.LAUNCH_MOUNT_WAIT_MS) {
                        snapshotFlow { registrationSeq }.first { it >= expectedSeq }
                    }
                } else {
                    if (activeOrigin === origin) {
                        activeOrigin = null
                    }
                    onNotify("暂时无法进入拍照")
                }
            } finally {
                entering = false
            }
        }
    }

    private suspend fun closeAllAliveSessionsAndAwait(fallbackNavigator: SpatialNavigator): Boolean {
        val stale = sessionRegistry.markAllClosing()
        syncSessionState()
        if (Fuan.minimizedWindows > 0) {
            withTimeoutOrNull(StageLifecycleTimeouts.SYSTEM_EXIT_RESTORE_WAIT_MS) {
                snapshotFlow { Fuan.minimizedWindows }.first { it <= 0 }
            }
        }
        if (!hasOtherFullSpaceStage()) {
            val targetNav = stale.firstOrNull()?.navigator ?: fallbackNavigator
            runCatching { targetNav.closeStage() }
            withTimeoutOrNull(StageLifecycleTimeouts.STALE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { it <= 0 }
            }
        }
        if (aliveSessionCount > 0) {
            for (rec in sessionRegistry.aliveRecords()) {
                runCatching { rec.forceFinish() }
            }
            withTimeoutOrNull(StageLifecycleTimeouts.STAGE_CLOSE_WAIT_MS) {
                snapshotFlow { aliveSessionCount }.first { it <= 0 }
            }
        }
        return aliveSessionCount <= 0
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
