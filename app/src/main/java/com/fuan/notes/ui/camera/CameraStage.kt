package com.fuan.notes.ui.camera

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.fuan.notes.ui.common.BackDebounce
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.common.findActivity
import com.fuan.notes.ui.theme.FuanColors
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.stereo.CameraControllerTriggerArbiter
import com.fuan.notes.core.stereo.CameraPalmMath
import com.fuan.notes.core.stereo.CameraPinchShutterController
import com.fuan.notes.core.stereo.CaptureCompletionEvent
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.HeadLevelMath
import com.fuan.notes.core.stereo.HeadStabilityTracker
import com.fuan.notes.core.stereo.PinchHandInput
import com.fuan.notes.core.stereo.StereoCaptureMode
import com.fuan.notes.core.stereo.StereoToneMode
import com.fuan.notes.core.stereo.Vec3
import com.fuan.notes.data.stereo.CameraShutterSound
import com.fuan.notes.data.stereo.ComposedStereoDisplay
import com.fuan.notes.data.stereo.StagedStereoShot
import com.fuan.notes.data.stereo.StereoCaptureEngine
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.fuan.notes.data.stereo.StereoDisplayCacheKey
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.FuanMotion
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.starfield.StarFieldControllerMath
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentControlDefaults
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.containerCornerRadius
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Clock
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.itemContentPadding
import com.pico.spatial.ui.design.stereoImage.StereoImage
import com.pico.spatial.ui.design.stereoImage.TextureLayout
import com.pico.spatial.ui.design.textStyle
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private const val TAG = "FuanCamStage"

private enum class StagePreviewTab(val label: String) {
    STEREO("立体"),
    PLANE("平面"),
}

/**
 * 生产版纯透视全空间双目取景场：
 * - 视线中央零遮挡，仅保留头部水平仪；景物 `4:3` / 文档等高 `3:4` 光学四角框 1:1 WYSIWYG 对齐；
 * - 底部快门条刚性锁定在 `cameraAnchorRoot` 下 `-25°`、`1.05 m`，支持连拍暂存与下方会话缩略图条；
 * - 点击缩略图在正前方 `1.15 m` 展开世界锁定立体预览卡；点击「完成 (N)」统一编码单文件 JPEG + MPF 入库并回窗分流。
 */
@Composable
fun CameraStage() {
    PicoTheme {
        val navigator = LocalSpatialNavigator.current
        val context = LocalContext.current
        val registration = remember {
            val activityRef = WeakReference(context.findActivity())
            CameraSessionCoordinator.registerSession(
                navigator = navigator,
                forceFinish = {
                    activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
                },
            )
        }
        if (!registration.accepted) {
            LaunchedEffect(registration.sessionId) {
                Log.w(TAG, "检测到重复相机 Stage（session=${registration.sessionId}），直接关闭")
                context.findActivity()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
            }
            return@PicoTheme
        }
        // 外层先声明、后执行 onDispose（Compose LIFO），确保内层释放追踪与暂存资源后再归零存活计数
        DisposableEffect(registration.sessionId) {
            onDispose {
                CameraSessionCoordinator.unregisterSession(registration.sessionId)
            }
        }
        CameraStageContent(sessionId = registration.sessionId)
    }
}

@Composable
private fun CameraStageContent(sessionId: Long) {
    val navigator = LocalSpatialNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val engine = remember(context) { StereoCaptureEngine(context.applicationContext) }
    remember(context) { CameraShutterSound.initialize(context.applicationContext) }
    val reduceMotion = rememberReduceMotion()
    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters)
        .takeIf { it > 0f && it.isFinite() } ?: 0.0008f
    val ptScale = 1f / (1360f * metersPerDp)

    var exiting by remember { mutableStateOf(false) }
    var isCommitting by remember { mutableStateOf(false) }
    var exitConfirmArmed by remember { mutableStateOf(false) }
    var runtimeTornDown by remember(sessionId) { mutableStateOf(false) }
    var stageCloseDispatched by remember(sessionId) { mutableStateOf(false) }
    var commitCompleted by remember(sessionId) { mutableStateOf(false) }

    var captureMode by remember { mutableStateOf(StereoCaptureMode.SCENE) }
    var timerEnabled by remember { mutableStateOf(false) }
    var intrinsicsFov by remember {
        mutableStateOf(StereoCaptureEngine.DEFAULT_HFOV_DEG to StereoCaptureEngine.DEFAULT_VFOV_DEG)
    }

    val shots = remember { mutableStateListOf<StagedStereoShot>() }
    var previewShotId by remember { mutableStateOf<String?>(null) }
    var previewTab by remember { mutableStateOf(StagePreviewTab.STEREO) }
    var previewPlacementPending by remember { mutableStateOf(false) }
    var previewPlaneScale by remember(previewShotId, previewTab) { mutableFloatStateOf(1f) }
    var previewPlaneOffset by remember(previewShotId, previewTab) { mutableStateOf(Offset.Zero) }

    val applyPreviewPlaneScale: (Float) -> Unit = { rawScale ->
        val clamped = rawScale.coerceIn(1f, 4f)
        previewPlaneScale = clamped
        if (clamped <= 1.01f) previewPlaneOffset = Offset.Zero
    }

    val deleteActivePreviewShot: () -> Unit = {
        val activeIdx = shots.indexOfFirst { it.id == previewShotId }
        if (activeIdx >= 0) {
            val removed = shots.removeAt(activeIdx)
            if (!removed.thumbnail.isRecycled) removed.thumbnail.recycle()
            previewShotId = if (shots.isEmpty()) null else shots[activeIdx.coerceAtMost(shots.lastIndex)].id
        }
    }

    var headRollDeg by remember { mutableFloatStateOf(0f) }
    var headPitchDeg by remember { mutableFloatStateOf(0f) }
    var headUnsteady by remember { mutableStateOf(false) }
    var countdownSec by remember { mutableStateOf<Int?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var flashAlpha by remember { mutableFloatStateOf(0f) }
    var shutterPulse by remember { mutableStateOf(false) }
    var stageError by remember { mutableStateOf<String?>(null) }
    var captureJob by remember { mutableStateOf<Job?>(null) }

    var lowLightEventId by remember { mutableIntStateOf(0) }
    var lowLightNoticeVisible by remember { mutableStateOf(false) }
    var showPinchHint by remember { mutableStateOf(true) }
    var handTrackingAvailable by remember {
        mutableStateOf(CameraSessionCoordinator.hasHandTrackingPermission(context))
    }

    val pinchController = remember { CameraPinchShutterController() }
    val triggerArbiter = remember { CameraControllerTriggerArbiter() }
    val backDebounce = remember { BackDebounce(200L) }
    val camFocusRequester = remember { FocusRequester() }
    val startNanos = remember { System.nanoTime() }
    val clockSec = remember { { (System.nanoTime() - startNanos) / 1e9 } }
    val onPanelPointerShared: (Boolean) -> Unit = { active ->
        val t = clockSec()
        pinchController.onPanelPointerEvent(t, active)
        triggerArbiter.onPanelPointerEvent(t, active)
    }
    val onUiActionShared: () -> Unit = {
        val t = clockSec()
        pinchController.onUiButtonAction(t)
        triggerArbiter.onUiButtonAction(t)
    }

    LaunchedEffect(exitConfirmArmed, shots.size) {
        if (!exitConfirmArmed) return@LaunchedEffect
        if (shots.isEmpty()) {
            exitConfirmArmed = false
            return@LaunchedEffect
        }
        delay(3_500L)
        exitConfirmArmed = false
    }

    LaunchedEffect(lowLightEventId) {
        if (lowLightEventId > 0 && shots.lastOrNull()?.isLowLight == true) {
            lowLightNoticeVisible = true
            delay(4_000L)
            lowLightNoticeVisible = false
        } else {
            lowLightNoticeVisible = false
        }
    }

    LaunchedEffect(Unit) {
        CameraSessionCoordinator.requestHandTrackingOnceIfMissing(context)
        delay(6_000L)
        showPinchHint = false
    }

    val clearStagedShots: () -> Unit = remember {
        {
            shots.forEach { shot ->
                if (!shot.thumbnail.isRecycled) shot.thumbnail.recycle()
            }
            shots.clear()
            previewShotId = null
        }
    }

    val cancelCountdownOrCapture: () -> Unit = remember {
        {
            captureJob?.cancel()
            captureJob = null
            countdownSec = null
            isCapturing = false
        }
    }

    val teardownRuntime: () -> Unit = remember(sessionId) {
        {
            if (!runtimeTornDown) {
                runtimeTornDown = true
                cancelCountdownOrCapture()
                clearStagedShots()
                if (!commitCompleted && CameraSessionCoordinator.isSessionOwner(sessionId)) {
                    CameraSessionCoordinator.activeOrigin = null
                }
            }
        }
    }

    val requestBackgroundClose: () -> Unit = remember(sessionId) {
        {
            if (!stageCloseDispatched) {
                stageCloseDispatched = true
                CameraSessionCoordinator.closeSessionFromBackground(sessionId)
            }
        }
    }

    val closeStageAfterRestore: () -> Unit = remember(sessionId) {
        {
            if (!exiting) {
                exiting = true
                runtimeTornDown = true
                CameraSessionCoordinator.markSessionClosing(sessionId)
                scope.launch {
                    withTimeoutOrNull(1_500L) {
                        snapshotFlow { Fuan.minimizedWindows }.first { it <= 0 }
                    }
                    stageCloseDispatched = true
                    if (!CameraSessionCoordinator.hasOtherFullSpaceStage() &&
                        CameraSessionCoordinator.isSessionAlive(sessionId)
                    ) {
                        runCatching { navigator.closeStage() }
                    }
                    CameraSessionCoordinator.ensureSessionDestroyedAfterClose(sessionId)
                }
            }
        }
    }

    // 窗口收起/还原生命周期与单实例后台退场同步（docs/pitfalls/pico.md #15）
    DisposableEffect(lifecycleOwner, sessionId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!exiting && !runtimeTornDown && CameraSessionCoordinator.onSessionStarted(sessionId)) {
                        Unit
                    } else {
                        Log.i(TAG, "陈旧或非当前相机 Stage 回到前台（session=$sessionId），直接关闭")
                        teardownRuntime()
                        requestBackgroundClose()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    teardownRuntime()
                    if (!stageCloseDispatched) {
                        Log.i(TAG, "系统切出相机取景场（ON_STOP，session=$sessionId），自动关闭并释放资源")
                        requestBackgroundClose()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            teardownRuntime()
            CameraSessionCoordinator.markSessionClosing(sessionId)
        }
    }

    val exitWithoutCommit: () -> Unit = remember(sessionId) {
        {
            if (!exiting && !isCommitting) {
                teardownRuntime()
                closeStageAfterRestore()
            }
        }
    }

    val commitAndExit: () -> Unit = remember {
        {
            if (!exiting && !isCommitting && !isCapturing && countdownSec == null && shots.isNotEmpty()) {
                val repo = Fuan.repository
                if (repo == null) {
                    stageError = "仓库尚未加载，无法保存照片"
                } else {
                    isCommitting = true
                    stageError = null
                    scope.launch {
                        try {
                            val snapshotShots = shots.toList()
                            val savedPaths = ArrayList<String>(snapshotShots.size)
                            val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                            for ((index, shot) in snapshotShots.withIndex()) {
                                val stamp = formatter.format(Date(shot.metadata.capturedAtMs))
                                val baseName = if (snapshotShots.size > 1) {
                                    "空间照片 ${stamp}_${index + 1}"
                                } else {
                                    "空间照片 $stamp"
                                }
                                val mpfBytes = withContext(Dispatchers.Default) {
                                    engine.encodeShotToMpf(shot)
                                }
                                val savedPath = repo.addAttachment(baseName, "jpg", mpfBytes)
                                savedPaths += savedPath
                            }

                            // 预热第一张立体展示缓存，保证回窗点开灯箱 0 ms 渲染
                            savedPaths.firstOrNull()?.let { firstPath ->
                                withContext(Dispatchers.IO) {
                                    val firstFile = repo.files.file(firstPath)
                                    if (firstFile.isFile) {
                                        val key = StereoDisplayCacheKey(
                                            filePath = firstFile.absolutePath,
                                            lastModifiedMs = firstFile.lastModified(),
                                            fileSizeBytes = firstFile.length(),
                                            convergence = ConvergencePreset.AUTO,
                                            toneMode = StereoToneMode.SRGB_LIFT,
                                            swapEyes = false,
                                            softEdge = true,
                                        )
                                        StereoDisplayCache.getOrComposeDisplayResult(firstFile, key)
                                    }
                                }
                            }

                            val origin = CameraSessionCoordinator.activeOrigin
                            CameraSessionCoordinator.activeOrigin = null
                            if (origin != null && savedPaths.isNotEmpty()) {
                                CameraSessionCoordinator.completionEvent = CaptureCompletionEvent(
                                    origin = origin,
                                    savedPaths = savedPaths,
                                )
                            }
                            commitCompleted = true
                            clearStagedShots()
                            closeStageAfterRestore()
                        } catch (t: kotlinx.coroutines.CancellationException) {
                            throw t
                        } catch (t: Throwable) {
                            Log.e(TAG, "保存立体照片失败", t)
                            stageError = "保存立体照片失败，请稍后重试"
                            isCommitting = false
                        }
                    }
                }
            }
        }
    }

    val triggerShutter: () -> Unit = remember {
        {
            if (!exiting && !isCommitting && !isCapturing && countdownSec == null && previewShotId == null) {
                exitConfirmArmed = false
                showPinchHint = false
                captureJob = scope.launch {
                    stageError = null
                    if (timerEnabled) {
                        for (sec in 3 downTo 1) {
                            countdownSec = sec
                            CameraShutterSound.playCountdownTick()
                            delay(900L)
                        }
                        countdownSec = null
                    }
                    isCapturing = true
                    CameraShutterSound.playShutter()
                    flashAlpha = 0.85f
                    shutterPulse = true
                    try {
                        val shot = engine.captureShot(
                            mode = captureMode,
                            rollDeg = headRollDeg,
                            pitchDeg = headPitchDeg,
                        )
                        intrinsicsFov = shot.metadata.hFovDeg to shot.metadata.vFovDeg
                        shots.add(shot)
                        if (shot.isLowLight) {
                            lowLightEventId++
                        } else {
                            lowLightNoticeVisible = false
                        }
                    } catch (t: kotlinx.coroutines.CancellationException) {
                        throw t
                    } catch (t: Throwable) {
                        Log.e(TAG, "双目拍摄失败", t)
                        val msg = t.message?.takeIf {
                            it.isNotBlank() &&
                                !it.contains("SpatialML", ignoreCase = true) &&
                                !it.contains("debug.fuan", ignoreCase = true) &&
                                !it.contains("PICO 真机") &&
                                !it.contains("Exception")
                        }
                        stageError = msg ?: "无法启动立体相机，请检查相机权限后重试"
                    } finally {
                        isCapturing = false
                    }
                }
            }
        }
    }

    val handleCameraBack: () -> Unit = {
        when {
            previewShotId != null -> previewShotId = null
            countdownSec != null -> cancelCountdownOrCapture()
            shots.isEmpty() || exitConfirmArmed -> {
                exitConfirmArmed = false
                exitWithoutCommit()
            }
            else -> exitConfirmArmed = true
        }
    }
    SpatialBackHandler(enabled = !exiting) {
        if (backDebounce.tryConsume(SystemClock.uptimeMillis())) {
            handleCameraBack()
        }
    }

    // 预热 SpatialML 与读取内参 FOV
    LaunchedEffect(engine) {
        runCatching {
            intrinsicsFov = engine.warmUpAndReadIntrinsics()
        }.onFailure {
            Log.w(TAG, "预热 SpatialML 失败：${it.message}")
        }
    }

    // 快门闪光与取景框回弹脉冲淡出
    LaunchedEffect(flashAlpha) {
        if (flashAlpha > 0f) {
            delay(90L)
            flashAlpha = 0f
        }
    }
    LaunchedEffect(shutterPulse) {
        if (shutterPulse) {
            delay(90L)
            shutterPulse = false
        }
    }

    // ECS 实体：1) 取景框 + 水平仪；2) 刚性锁定快门栏；3) 下方会话缩略图条；4) 世界锁定预览卡
    val reticleEntity = remember { Entity().apply { setName("fuan.cam.reticle") } }
    val controlEntity = remember { Entity().apply { setName("fuan.cam.controls") } }
    val thumbStripEntity = remember { Entity().apply { setName("fuan.cam.thumbs"); enabled = false } }
    val previewEntity = remember { Entity().apply { setName("fuan.cam.preview"); enabled = false } }

    val reticleW = 960.dp
    val reticleH = 720.dp
    val reticleDist = 1.35f

    val reticleComp = attachmentPanelComponent(size = panelSize(reticleW, reticleH)) {
        PicoTheme {
            ViewfinderReticleOverlay(
                rollDeg = headRollDeg,
                pitchDeg = headPitchDeg,
                isUnsteady = headUnsteady,
                captureMode = captureMode,
                countdownSec = countdownSec,
                isCapturing = isCapturing,
                isCommitting = isCommitting,
                lowLightNoticeVisible = lowLightNoticeVisible,
                showPinchHint = handTrackingAvailable && showPinchHint && shots.isEmpty(),
                flashAlpha = flashAlpha,
                shutterPulse = shutterPulse,
                reduceMotion = reduceMotion,
                errorText = stageError,
            )
        }
    }

    val controlComp = attachmentPanelComponent(size = panelSize(640.dp, 84.dp)) {
        PicoTheme {
            FloatingShutterBar(
                captureMode = captureMode,
                timerEnabled = timerEnabled,
                countdownSec = countdownSec,
                isCapturing = isCapturing,
                isCommitting = isCommitting,
                shotCount = shots.size,
                exitConfirmArmed = exitConfirmArmed,
                onPanelPointer = onPanelPointerShared,
                onExitClick = {
                    onUiActionShared()
                    if (shots.isEmpty() || exitConfirmArmed) {
                        exitConfirmArmed = false
                        exitWithoutCommit()
                    } else {
                        exitConfirmArmed = true
                    }
                },
                onSelectMode = { mode ->
                    onUiActionShared()
                    exitConfirmArmed = false
                    captureMode = mode
                },
                onShutter = {
                    onUiActionShared()
                    exitConfirmArmed = false
                    if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
                },
                onToggleTimer = {
                    onUiActionShared()
                    exitConfirmArmed = false
                    timerEnabled = !timerEnabled
                },
                onCommit = {
                    onUiActionShared()
                    exitConfirmArmed = false
                    commitAndExit()
                },
            )
        }
    }

    val thumbStripComp = attachmentPanelComponent(size = panelSize(640.dp, 76.dp)) {
        PicoTheme {
            if (shots.isNotEmpty()) {
                SessionThumbnailStrip(
                    shots = shots,
                    onPanelPointer = onPanelPointerShared,
                    onSelectShot = { shot ->
                        onUiActionShared()
                        exitConfirmArmed = false
                        previewTab = StagePreviewTab.STEREO
                        previewPlacementPending = true
                        previewShotId = shot.id
                    },
                )
            }
        }
    }

    val previewComp = attachmentPanelComponent(size = panelSize(780.dp, 650.dp)) {
        PicoTheme {
            val activeIndex = shots.indexOfFirst { it.id == previewShotId }
            val activeShot = shots.getOrNull(activeIndex)
            if (activeShot != null) {
                WorldLockedPreviewCard(
                    engine = engine,
                    shot = activeShot,
                    currentIndex = activeIndex,
                    totalCount = shots.size,
                    tab = previewTab,
                    planeScale = previewPlaneScale,
                    planeOffset = previewPlaneOffset,
                    onPlaneScaleChange = applyPreviewPlaneScale,
                    onPlaneOffsetChange = { previewPlaneOffset = it },
                    onPanelPointer = onPanelPointerShared,
                    onTabChange = { previewTab = it },
                    onPrev = {
                        onUiActionShared()
                        if (activeIndex > 0) previewShotId = shots[activeIndex - 1].id
                    },
                    onNext = {
                        onUiActionShared()
                        if (activeIndex < shots.lastIndex) previewShotId = shots[activeIndex + 1].id
                    },
                    onDelete = {
                        onUiActionShared()
                        deleteActivePreviewShot()
                    },
                    onKeep = {
                        onUiActionShared()
                        previewShotId = null
                    },
                )
            }
        }
    }

    // 追踪器：HMD + 手部追踪 + 手柄（无锁原子快照交由 VSync 循环消费，对齐手部仲裁与摇杆）
    val hmd = remember { HMDTrackingProvider() }
    val hands = remember { HandTrackingProvider() }
    val controllers = remember { ControllerTrackingProvider() }
    val latestControllerAction = remember { AtomicReference<ControllerActionData?>(null) }

    val controllerListener = remember {
        ControllerTrackingProvider.ControllerActionListener { action ->
            latestControllerAction.set(action)
        }
    }

    DisposableEffect(Unit) {
        hmd.start()
        runCatching { hands.start() }
        controllers.addControllerActionListener(controllerListener)
        controllers.start()
        onDispose {
            cancelCountdownOrCapture()
            controllers.removeControllerActionListener(controllerListener)
            controllers.stop()
            runCatching { hands.stop() }
            hmd.stop()
        }
    }
    LaunchedEffect(Unit) {
        runCatching { camFocusRequester.requestFocus() }
    }

    var root by remember { mutableStateOf<Entity?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(camFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || exiting || runtimeTornDown) return@onPreviewKeyEvent false
                val hasCmd = event.isMetaPressed || event.isCtrlPressed
                when (event.key) {
                    Key.Escape -> {
                        if (backDebounce.tryConsume(SystemClock.uptimeMillis())) {
                            handleCameraBack()
                        }
                        true
                    }
                    else -> if (previewShotId == null) {
                        when (event.key) {
                            Key.Spacebar -> {
                                exitConfirmArmed = false
                                if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
                                true
                            }
                            Key.Enter, Key.NumPadEnter -> {
                                if (hasCmd && shots.isNotEmpty() && !isCommitting) {
                                    exitConfirmArmed = false
                                    commitAndExit()
                                } else {
                                    exitConfirmArmed = false
                                    if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
                                }
                                true
                            }
                            Key.M -> {
                                exitConfirmArmed = false
                                captureMode = if (captureMode == StereoCaptureMode.SCENE) {
                                    StereoCaptureMode.DOCUMENT
                                } else {
                                    StereoCaptureMode.SCENE
                                }
                                true
                            }
                            Key.T -> {
                                exitConfirmArmed = false
                                timerEnabled = !timerEnabled
                                true
                            }
                            else -> false
                        }
                    } else {
                        val activeIdx = shots.indexOfFirst { it.id == previewShotId }
                        when (event.key) {
                            Key.DirectionLeft -> {
                                if (activeIdx > 0) previewShotId = shots[activeIdx - 1].id
                                true
                            }
                            Key.DirectionRight -> {
                                if (activeIdx in 0 until shots.lastIndex) previewShotId = shots[activeIdx + 1].id
                                true
                            }
                            Key.Delete, Key.Backspace -> {
                                deleteActivePreviewShot()
                                true
                            }
                            Key.S -> {
                                previewTab = if (previewTab == StagePreviewTab.STEREO) StagePreviewTab.PLANE else StagePreviewTab.STEREO
                                true
                            }
                            Key.Spacebar, Key.Enter, Key.NumPadEnter -> {
                                previewShotId = null
                                true
                            }
                            Key.Equals, Key.Plus, Key.NumPadAdd -> {
                                if (previewTab == StagePreviewTab.PLANE) applyPreviewPlaneScale(previewPlaneScale * 1.25f)
                                true
                            }
                            Key.Minus, Key.NumPadSubtract -> {
                                if (previewTab == StagePreviewTab.PLANE) applyPreviewPlaneScale(previewPlaneScale / 1.25f)
                                true
                            }
                            Key.Zero -> {
                                if (previewTab == StagePreviewTab.PLANE) applyPreviewPlaneScale(1f)
                                true
                            }
                            else -> false
                        }
                    }
                }
            },
    ) {
    SpatialView(modifier = Modifier.fillMaxSize()) { content, _ ->
        val origin = Entity().apply { setName("fuan.cam.root") }
        content.addEntity(origin)

        reticleEntity.components.set(reticleComp)
        controlEntity.components.set(controlComp)
        thumbStripEntity.components.set(thumbStripComp)
        previewEntity.components.set(previewComp)

        // 实体 1 & 2 & 3：共用 CameraTarget 刚性锁定（-25°、1.05 m），消除拖尾与低头漂移
        val cameraAnchorRoot = AnchorEntity(AnchorTarget.createCameraTarget()).apply {
            setName("fuan.cam.cameraAnchor")
        }
        cameraAnchorRoot.components.get<AnchorComponent>()?.apply {
            trackingMode = AnchorComponent.TrackingMode.CONTINUOUS
            positionOffset = Vector3(0f, 0f, -reticleDist)
            rotationOffset = Quat.identity()
        }
        cameraAnchorRoot.addChild(reticleEntity)

        val barDist = 1.05f
        val barPitchRad = Math.toRadians(25.0).toFloat()
        controlEntity.tc().apply {
            position = Vector3(
                0f,
                -barDist * sin(barPitchRad),
                reticleDist - barDist * cos(barPitchRad),
            )
            quaternion = Quat(Vector3(1f, 0f, 0f), -barPitchRad)
            scaleVector = Vector3(ptScale * barDist, ptScale * barDist, ptScale * barDist)
        }
        // 会话缩略图条紧贴快门条正下方 8 dp，继承 controlEntity 坐标系，无任何悬空空白占位
        thumbStripEntity.tc().apply {
            position = Vector3(0f, -(42f + 8f + 38f) * metersPerDp, 0f)
            quaternion = Quat.identity()
            scaleVector = Vector3(1f, 1f, 1f)
        }
        controlEntity.addChild(thumbStripEntity)
        cameraAnchorRoot.addChild(controlEntity)
        content.addEntity(cameraAnchorRoot)

        // 实体 4：世界锁定立体预览卡
        origin.addChild(previewEntity)
        root = origin
    }
    }

    // 逐帧姿态、手部追踪盲捏仲裁与可见性同步循环
    LaunchedEffect(root) {
        val origin = root ?: return@LaunchedEffect
        val nowStart = clockSec()
        pinchController.reset(nowStart)
        triggerArbiter.reset()
        var prevCtrlAct: ControllerActionData? = null
        var lastPreviewSwitchAtSec = -1.0

        var firstPose = hmd.latestData?.hmdPose
        val deadline = System.nanoTime() + 2_000_000_000L
        while (isActive && System.nanoTime() < deadline) {
            val p = firstPose
            if (p != null && (p.position.x != 0f || p.position.y != 0f || p.position.z != 0f)) break
            delay(25L)
            firstPose = hmd.latestData?.hmdPose
        }

        var prevForward: Vec3? = null
        val stabilityTracker = HeadStabilityTracker()
        var lastFrameNanos = 0L
        var handsRestarted = false
        var sawHandData = false

        while (isActive) {
            val frameNanos = withFrameNanos { it }
            val dtSec = if (lastFrameNanos == 0L) 0.016f
            else ((frameNanos - lastFrameNanos) / 1e9).toFloat().coerceIn(0.001f, 0.2f)
            lastFrameNanos = frameNanos

            if (!handsRestarted &&
                CameraSessionCoordinator.hasHandTrackingPermission(context) &&
                runCatching { hands.supportState }.getOrNull()?.toString()?.contains("PERMISSION") == true
            ) {
                handsRestarted = true
                runCatching { hands.stop() }
                runCatching { hands.start() }
            }

            val clampedFovDeg = intrinsicsFov.first.coerceIn(42f, 62f)
            val desiredReticleMeters = 2f * reticleDist * tan(Math.toRadians(clampedFovDeg / 2.0)).toFloat()
            val reticleScale = desiredReticleMeters / (reticleW.value * metersPerDp)
            reticleEntity.tc().apply {
                position = Vector3(0f, 0f, 0f)
                quaternion = Quat.identity()
                scaleVector = Vector3(reticleScale, reticleScale, reticleScale)
            }

            val hmdPose = hmd.latestData?.hmdPose
            var curHeadPos = Vector3(0f, 1.5f, 0f)
            var curFwd = Vec3.FORWARD
            if (hmdPose != null) {
                val headPos = origin.convertPositionFrom(hmdPose.position, null)
                val headRot = origin.convertRotationFrom(hmdPose.rotation, null)
                curHeadPos = headPos
                val angles = HeadLevelMath.extractHeadAngles(headRot.x, headRot.y, headRot.z, headRot.w)

                headRollDeg = angles.rollDeg
                headPitchDeg = angles.pitchDeg

                curFwd = HeadLevelMath.rotateByQuat(headRot.x, headRot.y, headRot.z, headRot.w, Vec3.FORWARD)
                if (previewShotId != null || isCapturing || isCommitting) {
                    stabilityTracker.reset()
                    prevForward = null
                    headUnsteady = false
                } else {
                    val speed = prevForward?.let { HeadLevelMath.angularSpeedDegPerSec(it, curFwd, dtSec) } ?: 0f
                    prevForward = curFwd
                    headUnsteady = stabilityTracker.update(speed, dtSec)
                }

                if (previewPlacementPending && previewShotId != null) {
                    previewPlacementPending = false
                    val targetPos = Vector3(
                        headPos.x + curFwd.x * 1.15f,
                        (headPos.y + curFwd.y * 1.15f).coerceAtLeast(0.55f),
                        headPos.z + curFwd.z * 1.15f,
                    )
                    placeFacing(previewEntity, targetPos, headPos, ptScale * 1.15f)
                }
            }

            val hd = runCatching { hands.latestData }.getOrNull()
            fun extractPinchInput(pose: HandPose?, pinch: HandPinch?, isLeft: Boolean): PinchHandInput? {
                if (pose == null && pinch == null) return null
                fun jointVec(idx: HandJoint.Index): Vec3? {
                    val p = runCatching { pose?.get(idx)?.position }.getOrNull() ?: return null
                    if (!p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) return null
                    if (p.x == 0f && p.y == 0f && p.z == 0f) return null
                    val local = origin.convertPositionFrom(p, null)
                    return Vec3(local.x, local.y, local.z)
                }
                // 仅信任系统 HandPinch.isReady，不根据指尖距回退，避免「似捏非捏」的自然手姿误触发
                val pinchVal = pinch?.takeIf { it.isReady }?.pinchValue
                val wrist = jointVec(HandJoint.Index.WRIST)
                val ik = jointVec(HandJoint.Index.INDEX_PROXIMAL)
                val mk = jointVec(HandJoint.Index.MIDDLE_PROXIMAL)
                val lk = jointVec(HandJoint.Index.LITTLE_PROXIMAL)
                val palmFacing = if (wrist != null && ik != null && mk != null && lk != null) {
                    CameraPalmMath.isPalmFacingHeadForSystemGesture(
                        wrist = wrist,
                        indexProximal = ik,
                        middleProximal = mk,
                        littleProximal = lk,
                        isLeft = isLeft,
                        headPos = Vec3(curHeadPos.x, curHeadPos.y, curHeadPos.z),
                        headForward = curFwd,
                    )
                } else {
                    false
                }
                return PinchHandInput(pinchVal, palmFacing)
            }

            val leftInput = extractPinchInput(hd?.left, hd?.leftPinch, isLeft = true)
            val rightInput = extractPinchInput(hd?.right, hd?.rightPinch, isLeft = false)
            if (leftInput?.pinchValue != null || rightInput?.pinchValue != null) {
                sawHandData = true
            }
            handTrackingAvailable = sawHandData || CameraSessionCoordinator.hasHandTrackingPermission(context)

            val pinchFired = pinchController.update(
                nowSec = clockSec(),
                left = leftInput,
                right = rightInput,
                blocked = exiting || isCommitting || isCapturing || previewShotId != null,
            )
            if (pinchFired) {
                exitConfirmArmed = false
                if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
            }

            // 手柄输入消费（与手部盲捏共用预览/快门防误触，A 盲拍/保留，X 定时/删除，L-Grip 切模式，R-Grip 完成保存，R-Trigger 90ms 仲裁盲拍）
            val ctrlAct = latestControllerAction.get()
            if (ctrlAct != null && !runtimeTornDown && !exiting) {
                val nowSecCtrl = clockSec()
                val prevC = prevCtrlAct
                val aDown = !(prevC?.right?.aButtonPressed ?: false) && ctrlAct.right.aButtonPressed
                val xDown = !(prevC?.left?.xButtonPressed ?: false) && ctrlAct.left.xButtonPressed
                val bDown = !(prevC?.right?.bButtonPressed ?: false) && ctrlAct.right.bButtonPressed
                val yDown = !(prevC?.left?.yButtonPressed ?: false) && ctrlAct.left.yButtonPressed
                val lGripDown = !(prevC?.left?.gripPressed ?: false) && ctrlAct.left.gripPressed
                val rGripDown = !(prevC?.right?.gripPressed ?: false) && ctrlAct.right.gripPressed
                prevCtrlAct = ctrlAct

                if (bDown || yDown) {
                    if (backDebounce.tryConsume(SystemClock.uptimeMillis())) {
                        handleCameraBack()
                    }
                } else if (aDown) {
                    if (previewShotId != null) {
                        previewShotId = null
                    } else {
                        exitConfirmArmed = false
                        if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
                    }
                } else if (xDown) {
                    if (previewShotId != null) {
                        deleteActivePreviewShot()
                    } else {
                        exitConfirmArmed = false
                        timerEnabled = !timerEnabled
                    }
                }

                if (lGripDown && previewShotId == null) {
                    exitConfirmArmed = false
                    captureMode = if (captureMode == StereoCaptureMode.SCENE) {
                        StereoCaptureMode.DOCUMENT
                    } else {
                        StereoCaptureMode.SCENE
                    }
                }
                if (rGripDown && previewShotId == null && shots.isNotEmpty() && !isCommitting) {
                    exitConfirmArmed = false
                    commitAndExit()
                }

                val rTriggerFired = triggerArbiter.update(
                    nowSec = nowSecCtrl,
                    triggerPressed = ctrlAct.right.triggerPressed,
                    blocked = exiting || isCommitting || isCapturing || previewShotId != null,
                )
                if (rTriggerFired) {
                    exitConfirmArmed = false
                    if (countdownSec != null) cancelCountdownOrCapture() else triggerShutter()
                }

                if (previewShotId != null) {
                    val rx = StarFieldControllerMath.applyDeadzone(ctrlAct.right.thumbstickValue.x)
                    val ry = StarFieldControllerMath.applyDeadzone(ctrlAct.right.thumbstickValue.y) *
                        StarFieldControllerMath.STICK_Y_SIGN
                    if (abs(rx) > 0.55f && (nowSecCtrl - lastPreviewSwitchAtSec) >= 0.35) {
                        val activeIdx = shots.indexOfFirst { it.id == previewShotId }
                        if (rx < 0f && activeIdx > 0) {
                            previewShotId = shots[activeIdx - 1].id
                            lastPreviewSwitchAtSec = nowSecCtrl
                        } else if (rx > 0f && activeIdx in 0 until shots.lastIndex) {
                            previewShotId = shots[activeIdx + 1].id
                            lastPreviewSwitchAtSec = nowSecCtrl
                        }
                    }
                    if (previewTab == StagePreviewTab.PLANE && ry != 0f) {
                        applyPreviewPlaneScale(previewPlaneScale * exp(ry * 1.1f * dtSec))
                    }
                }
            } else {
                prevCtrlAct = null
                triggerArbiter.reset()
            }

            val activeShot = previewShotId?.let { id -> shots.firstOrNull { it.id == id } }
            val showPreview = activeShot != null
            if (previewShotId != null && activeShot == null) {
                previewShotId = null
            }
            if (reticleEntity.selfEnabled == showPreview) reticleEntity.enabled = !showPreview
            if (controlEntity.selfEnabled == showPreview) controlEntity.enabled = !showPreview
            val showThumbs = !showPreview && shots.isNotEmpty()
            if (thumbStripEntity.selfEnabled != showThumbs) thumbStripEntity.enabled = showThumbs
            if (previewEntity.selfEnabled != showPreview) previewEntity.enabled = showPreview
        }
    }
}

private fun Modifier.trackCameraPanelPointer(onActiveChange: (Boolean) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Press -> onActiveChange(true)
                    PointerEventType.Release -> onActiveChange(false)
                    else -> Unit
                }
            }
        }
    }

private fun Entity.tc(): TransformComponent =
    components.get<TransformComponent>() ?: TransformComponent().also { components.set(it) }

private fun placeFacing(entity: Entity, pos: Vector3, lookAt: Vector3, scale: Float) {
    val dx = lookAt.x - pos.x
    val dy = lookAt.y - pos.y
    val dz = lookAt.z - pos.z
    val yaw = atan2(dx, dz)
    val pitch = atan2(dy, sqrt(dx * dx + dz * dz).coerceAtLeast(1e-4f))
    val q = Quat(Vector3(0f, 1f, 0f), yaw).times(Quat(Vector3(1f, 0f, 0f), -pitch))
    entity.tc().apply {
        position = pos
        quaternion = q
        scaleVector = Vector3(scale, scale, scale)
    }
}

@Composable
private fun ViewfinderReticleOverlay(
    rollDeg: Float,
    pitchDeg: Float,
    isUnsteady: Boolean,
    captureMode: StereoCaptureMode,
    countdownSec: Int?,
    isCapturing: Boolean,
    isCommitting: Boolean,
    lowLightNoticeVisible: Boolean,
    showPinchHint: Boolean,
    flashAlpha: Float,
    shutterPulse: Boolean,
    reduceMotion: Boolean,
    errorText: String?,
) {
    val isLevel = abs(rollDeg) <= 1.5f
    val levelAlpha = CameraPalmMath.computeLevelAlpha(pitchDeg)
    val unsteadyAlpha by animateFloatAsState(
        targetValue = if (isUnsteady) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "unsteady_alpha",
    )
    val docFraction by animateFloatAsState(
        targetValue = if (captureMode == StereoCaptureMode.DOCUMENT) 1f else 0f,
        animationSpec = if (reduceMotion) FuanMotion.standardFadeSpec(FuanMotion.DurationReducedFade) else FuanMotion.controlSpring(),
        label = "doc_fraction",
    )
    val pulseFraction by animateFloatAsState(
        targetValue = if (shutterPulse && !reduceMotion) 1f else 0f,
        animationSpec = FuanMotion.instantSpring(),
        label = "shutter_pulse",
    )

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f

            // 1. 光学四角框：景物 4:3 ↔ 等高文档 3:4 平滑过渡，抓拍时限定框内闪白 + 四角微缩脉冲
            val pad = 42.dp.toPx()
            val maxW = (w - pad * 2f).coerceAtLeast(1f)
            val maxH = (h - pad * 2f).coerceAtLeast(1f)
            val sceneH = minOf(maxH, maxW * 0.75f)
            val sceneW = sceneH * (4f / 3f)
            val docW = sceneH * 0.75f
            val baseW = sceneW + (docW - sceneW) * docFraction
            val baseH = sceneH
            val inset = 10.dp.toPx() * pulseFraction
            val boxW = (baseW - inset * 2f).coerceAtLeast(48.dp.toPx())
            val boxH = (baseH - inset * 2f).coerceAtLeast(48.dp.toPx())
            val left = cx - boxW * 0.5f
            val top = cy - boxH * 0.5f
            val right = left + boxW
            val bottom = top + boxH

            if (flashAlpha > 0f) {
                drawRect(
                    color = Color.White.copy(alpha = flashAlpha * 0.35f),
                    topLeft = Offset(left, top),
                    size = Size(boxW, boxH),
                )
            }

            val arm = 48.dp.toPx()
            val stroke = 3.dp.toPx()
            val baseBracketColor = lerp(
                Color.White.copy(alpha = 0.88f),
                FuanColors.SuccessDark.copy(alpha = 0.92f),
                docFraction,
            )
            val bracketColor = lerp(baseBracketColor, Color.White, pulseFraction)

            drawLine(bracketColor, Offset(left, top), Offset(left + arm, top), stroke, StrokeCap.Round)
            drawLine(bracketColor, Offset(left, top), Offset(left, top + arm), stroke, StrokeCap.Round)

            drawLine(bracketColor, Offset(right, top), Offset(right - arm, top), stroke, StrokeCap.Round)
            drawLine(bracketColor, Offset(right, top), Offset(right, top + arm), stroke, StrokeCap.Round)

            drawLine(bracketColor, Offset(left, bottom), Offset(left + arm, bottom), stroke, StrokeCap.Round)
            drawLine(bracketColor, Offset(left, bottom), Offset(left, bottom - arm), stroke, StrokeCap.Round)

            drawLine(bracketColor, Offset(right, bottom), Offset(right - arm, bottom), stroke, StrokeCap.Round)
            drawLine(bracketColor, Offset(right, bottom), Offset(right, bottom - arm), stroke, StrokeCap.Round)

            // 2. 头部水平仪（视线中央 0° 净空；大幅俯拍桌面时平滑淡出，避免遮挡文字）
            if (levelAlpha > 0.01f) {
                val baseLineColor = when {
                    isLevel -> FuanColors.SuccessDark
                    isUnsteady -> FuanColors.WarningDark
                    else -> Color.White.copy(alpha = 0.86f)
                }
                val lineColor = baseLineColor.copy(alpha = baseLineColor.alpha * levelAlpha)
                val wingOuter = 68.dp.toPx()
                val wingInner = 34.dp.toPx()
                val wingStroke = 2.dp.toPx()
                drawLine(lineColor.copy(alpha = lineColor.alpha * 0.6f), Offset(cx - wingOuter, cy), Offset(cx - wingInner, cy), wingStroke, StrokeCap.Round)
                drawLine(lineColor.copy(alpha = lineColor.alpha * 0.6f), Offset(cx + wingInner, cy), Offset(cx + wingOuter, cy), wingStroke, StrokeCap.Round)

                rotate(degrees = -rollDeg, pivot = Offset(cx, cy)) {
                    val barHalf = if (isLevel) 30.dp.toPx() else 26.dp.toPx()
                    drawLine(
                        color = lineColor,
                        start = Offset(cx - barHalf, cy),
                        end = Offset(cx + barHalf, cy),
                        strokeWidth = if (isLevel) 3.dp.toPx() else 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(color = lineColor, radius = 3.dp.toPx(), center = Offset(cx, cy))
                }
            }
        }

        // 底边沿瞬态提示区（移除常驻倾斜/俯仰度数，平时完全净空）
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 50.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val statusPrompt = when {
                countdownSec != null -> countdownSec.toString()
                isCommitting -> "正在保存立体照片…"
                isCapturing -> "正在定格双目画面…"
                else -> null
            }
            if (statusPrompt != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Text(
                        statusPrompt,
                        color = Color.White,
                        fontSize = if (countdownSec != null) 34.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (errorText != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(FuanColors.DangerSurfaceDark)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(errorText, color = Color.White, fontSize = 13.sp)
                }
            }

            if (lowLightNoticeVisible) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.50f))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text("光线偏暗，建议补光", color = FuanColors.WarningDark, fontSize = 12.sp)
                }
            }

            if (unsteadyAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .graphicsLayer { alpha = unsteadyAlpha }
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.50f))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text("头部移动较快，请保持平稳", color = FuanColors.WarningDark, fontSize = 12.sp)
                }
            }

            if (showPinchHint && countdownSec == null && !isCapturing && !isCommitting && errorText == null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.42f))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        "直接捏合即可拍摄",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingShutterBar(
    captureMode: StereoCaptureMode,
    timerEnabled: Boolean,
    countdownSec: Int?,
    isCapturing: Boolean,
    isCommitting: Boolean,
    shotCount: Int,
    exitConfirmArmed: Boolean,
    onPanelPointer: (Boolean) -> Unit,
    onExitClick: () -> Unit,
    onSelectMode: (StereoCaptureMode) -> Unit,
    onShutter: () -> Unit,
    onToggleTimer: () -> Unit,
    onCommit: () -> Unit,
) {
    CompositionLocalProvider(LocalDisableAlpha provides 1f) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .wrapContentWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(42.dp))
                    .backgroundMaterial(style = Material.Thick)
                    .background(Color.Black.copy(alpha = 0.25f))
                    .trackCameraPanelPointer(onPanelPointer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                val confirmingExit = exitConfirmArmed && shotCount > 0
                Button(
                    onClick = onExitClick,
                    enabled = !isCommitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (confirmingExit) FuanColors.DangerSurfaceDark else Color.White.copy(alpha = 0.14f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.semantics {
                        contentDescription = if (confirmingExit) "确认放弃已拍照片并退出" else "退出取景"
                    },
                ) { Text(if (confirmingExit) "确认放弃?" else "退出", maxLines = 1) }

                val regular = SegmentControlDefaults.Regular
                val segColors = SegmentControlDefaults.colors(
                    itemBackgroundColor = Color.Transparent,
                    itemContentColor = Color.White.copy(alpha = 0.72f),
                    selectedItemBackgroundColor = Color.White.copy(alpha = 0.22f),
                    selectedItemContentColor = Color.White,
                )
                SegmentControl(
                    modifier = Modifier.width(124.dp),
                    backgroundColor = Color.White.copy(alpha = 0.12f),
                    cornerRadius = regular.containerCornerRadius(),
                ) {
                    SegmentItem(
                        selected = captureMode == StereoCaptureMode.SCENE,
                        onClick = { onSelectMode(StereoCaptureMode.SCENE) },
                        textStyle = regular.textStyle(),
                        colors = segColors,
                        contentPadding = regular.itemContentPadding(),
                        title = { Text("景物", maxLines = 1) },
                    )
                    SegmentItem(
                        selected = captureMode == StereoCaptureMode.DOCUMENT,
                        onClick = { onSelectMode(StereoCaptureMode.DOCUMENT) },
                        textStyle = regular.textStyle(),
                        colors = segColors,
                        contentPadding = regular.itemContentPadding(),
                        title = { Text("文档", maxLines = 1) },
                    )
                }

                // 核心实心快门圆钮（盲捏未触发或无权限时兜底，兼作倒计时取消键）
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White, CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(if (countdownSec != null) FuanColors.WarningDark else Color.White)
                        .spatialHoverEffect()
                        .semantics { contentDescription = "拍摄快门" }
                        .clickable(enabled = !isCapturing && !isCommitting) { onShutter() },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        isCapturing -> Icon(FuanIcons.Camera, null, Modifier.size(24.dp), tint = Color.Black)
                        countdownSec != null -> Text("取消", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        else -> Unit
                    }
                }

                Button(
                    onClick = onToggleTimer,
                    enabled = !isCommitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (timerEnabled) FuanColors.WarningDark.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.14f),
                        contentColor = if (timerEnabled) FuanColors.WarningDark else Color.White.copy(alpha = 0.78f),
                    ),
                    modifier = Modifier.semantics { contentDescription = "3秒倒计时" },
                ) {
                    Icon(PicoIcons.Outlined.Clock, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("3s", maxLines = 1)
                }

                val canCommit = shotCount > 0 && !isCapturing && !isCommitting && countdownSec == null
                Button(
                    onClick = onCommit,
                    enabled = canCommit,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (canCommit) FuanColors.PrimaryActionFill else Color.White.copy(alpha = 0.10f),
                        contentColor = if (canCommit) FuanColors.OnPrimaryAction else Color.White.copy(alpha = 0.42f),
                    ),
                    modifier = Modifier
                        .then(if (canCommit) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                        .semantics { contentDescription = "完成拍摄" },
                ) {
                    Text(if (shotCount > 0) "完成 ($shotCount)" else "完成", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SessionThumbnailStrip(
    shots: List<StagedStereoShot>,
    onPanelPointer: (Boolean) -> Unit,
    onSelectShot: (StagedStereoShot) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .wrapContentWidth()
                .height(72.dp)
                .clip(RoundedCornerShape(24.dp))
                .backgroundMaterial(style = Material.Thick)
                .background(Color.Black.copy(alpha = 0.25f))
                .trackCameraPanelPointer(onPanelPointer)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            LazyRow(
                modifier = Modifier.wrapContentWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(shots, key = { _, item -> item.id }) { index, shot ->
                    Box(
                        modifier = Modifier
                            .size(width = 72.dp, height = 56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .spatialHoverEffect()
                            .semantics { contentDescription = "查看第 ${index + 1} 张照片" }
                            .clickable { onSelectShot(shot) },
                    ) {
                        if (!shot.thumbnail.isRecycled) {
                            Image(
                                bitmap = shot.thumbnail.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldLockedPreviewCard(
    engine: StereoCaptureEngine,
    shot: StagedStereoShot,
    currentIndex: Int,
    totalCount: Int,
    tab: StagePreviewTab,
    planeScale: Float,
    planeOffset: Offset,
    onPlaneScaleChange: (Float) -> Unit,
    onPlaneOffsetChange: (Offset) -> Unit,
    onPanelPointer: (Boolean) -> Unit,
    onTabChange: (StagePreviewTab) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDelete: () -> Unit,
    onKeep: () -> Unit,
) {
    var stereoResult by remember(shot.id) { mutableStateOf<ComposedStereoDisplay?>(null) }
    var leftBitmap by remember(shot.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(shot.id) {
        stereoResult = engine.composePreviewStereoResult(shot)
        leftBitmap = engine.decodeLeftBitmap(shot)
    }

    DisposableEffect(shot.id) {
        onDispose {
            stereoResult?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            leftBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    val d = shot.metadata

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(28.dp))
            .backgroundMaterial(style = Material.Thick)
            .background(FuanColors.CameraPreviewCardBg)
            .trackCameraPanelPointer(onPanelPointer)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "双目拍摄预览",
                style = PicoTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            val regular = SegmentControlDefaults.Regular
            val segColors = SegmentControlDefaults.colors(
                itemBackgroundColor = Color.Transparent,
                itemContentColor = Color.White.copy(alpha = 0.72f),
                selectedItemBackgroundColor = Color.White.copy(alpha = 0.22f),
                selectedItemContentColor = Color.White,
            )
            SegmentControl(
                modifier = Modifier.width(140.dp),
                backgroundColor = Color.White.copy(alpha = 0.12f),
                cornerRadius = regular.containerCornerRadius(),
            ) {
                StagePreviewTab.entries.forEach { item ->
                    SegmentItem(
                        selected = tab == item,
                        onClick = { onTabChange(item) },
                        textStyle = regular.textStyle(),
                        colors = segColors,
                        contentPadding = regular.itemContentPadding(),
                        title = { Text(item.label, maxLines = 1) },
                    )
                }
            }
        }

        // 柔边立体渲染容器必须保持 Color.Transparent 且传 deviceCrop = null
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(if (tab == StagePreviewTab.STEREO) Color.Transparent else Color.Black.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center,
        ) {
            when (tab) {
                StagePreviewTab.STEREO -> {
                    val res = stereoResult
                    val bmp = res?.bitmap
                    if (res != null && bmp != null && !bmp.isRecycled) {
                        val eyeAspect = ((bmp.width / 2f) / bmp.height.toFloat()).coerceAtLeast(0.1f)
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                            val sizeMod = if (containerAspect > eyeAspect) {
                                Modifier.fillMaxHeight().aspectRatio(eyeAspect)
                            } else {
                                Modifier.fillMaxWidth().aspectRatio(eyeAspect)
                            }
                            StereoImage(
                                bitmap = bmp.asImageBitmap(),
                                textureLayout = TextureLayout.SideBySide,
                                deviceCrop = null,
                                modifier = sizeMod.vibrantEffect(Vibrant.None),
                            )
                        }
                    } else {
                        Text("正在合成空间立体视图…", color = Color.White.copy(alpha = 0.72f))
                    }
                }
                StagePreviewTab.PLANE -> {
                    val bmp = leftBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .pointerInput(shot.id) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (planeScale > 1.05f) {
                                                onPlaneScaleChange(1f)
                                                onPlaneOffsetChange(Offset.Zero)
                                            } else {
                                                onPlaneScaleChange(2.2f)
                                            }
                                        },
                                    )
                                }
                                .pointerInput(shot.id) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = (planeScale * zoom).coerceIn(1f, 4f)
                                        onPlaneScaleChange(nextScale)
                                        onPlaneOffsetChange(
                                            if (nextScale <= 1.01f) {
                                                Offset.Zero
                                            } else {
                                                planeOffset + pan
                                            },
                                        )
                                    }
                                }
                                .pointerInput(shot.id) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val ev = awaitPointerEvent(PointerEventPass.Main)
                                            if (ev.type == PointerEventType.Scroll) {
                                                val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                                if (abs(dy) > 1e-4f) {
                                                    onPlaneScaleChange(planeScale * exp(-dy * 0.14f))
                                                    ev.changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "平面细节视图",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = planeScale
                                        scaleY = planeScale
                                        translationX = planeOffset.x
                                        translationY = planeOffset.y
                                    },
                            )
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.Black.copy(alpha = 0.58f))
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { onPlaneScaleChange(planeScale / 1.25f) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White.copy(alpha = 0.14f),
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.semantics { contentDescription = "缩小平面预览" },
                                ) { Text("−", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                                Button(
                                    onClick = { onPlaneScaleChange(planeScale * 1.25f) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White.copy(alpha = 0.14f),
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.semantics { contentDescription = "放大平面预览" },
                                ) { Text("+", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    } else {
                        Text("正在加载平面视图…", color = Color.White.copy(alpha = 0.72f))
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val modeLabel = if (d.captureMode == StereoCaptureMode.DOCUMENT) "文档" else "景物"
            Text(
                "第 ${currentIndex + 1} / $totalCount 张 · $modeLabel",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 13.sp,
            )
            if (shot.isLowLight) {
                Text("光线偏暗，建议补光", color = FuanColors.WarningDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        CompositionLocalProvider(LocalDisableAlpha provides 1f) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (totalCount > 1) {
                    val canPrev = currentIndex > 0
                    val canNext = currentIndex < totalCount - 1
                    Button(
                        onClick = onPrev,
                        enabled = canPrev,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = if (canPrev) 0.14f else 0.06f),
                            contentColor = Color.White.copy(alpha = if (canPrev) 1f else 0.32f),
                        ),
                        modifier = Modifier.semantics { contentDescription = "上一张" },
                    ) {
                        Icon(
                            FuanIcons.ChevronLeft,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White.copy(alpha = if (canPrev) 1f else 0.32f),
                        )
                    }
                    Button(
                        onClick = onNext,
                        enabled = canNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = if (canNext) 0.14f else 0.06f),
                            contentColor = Color.White.copy(alpha = if (canNext) 1f else 0.32f),
                        ),
                        modifier = Modifier.semantics { contentDescription = "下一张" },
                    ) {
                        Icon(
                            FuanIcons.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White.copy(alpha = if (canNext) 1f else 0.32f),
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                Button(
                    onClick = onDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.14f),
                        contentColor = Color.White,
                    ),
                    leadingIcon = { Icon(PicoIcons.Outlined.Delete, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "删除此张照片" },
                ) { Text("删除") }
                Button(
                    onClick = onKeep,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FuanColors.PrimaryActionFill,
                        contentColor = FuanColors.OnPrimaryAction,
                    ),
                    modifier = Modifier
                        .vibrantEffect(Vibrant.None)
                        .semantics { contentDescription = "保留并继续拍摄" },
                ) { Text("保留") }
            }
        }
    }
}
