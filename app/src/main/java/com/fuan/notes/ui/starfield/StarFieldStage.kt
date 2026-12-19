package com.fuan.notes.ui.starfield

import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.ui.common.GuideHeight
import com.fuan.notes.ui.common.GuideSilkState
import com.fuan.notes.ui.common.GuideSilkView
import com.fuan.notes.ui.common.GuideWidth
import com.fuan.notes.ui.common.findActivity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.AgentEvent
import com.fuan.notes.core.ai.AgentPhase
import com.fuan.notes.core.ai.SkillTraceCollector
import com.fuan.notes.core.ai.StarGroup
import com.fuan.notes.core.ai.StarRestoreScope
import com.fuan.notes.core.ai.StarScript
import com.fuan.notes.data.ai.SkillPlaygroundCoordinator
import com.fuan.notes.core.starfield.DEG
import com.fuan.notes.core.starfield.StarFieldArrangement
import com.fuan.notes.core.starfield.StarFieldCardSize
import com.fuan.notes.core.starfield.StarFieldPalmPose
import com.fuan.notes.core.starfield.StarFieldPoseMath
import com.fuan.notes.core.starfield.StarGazeForce
import com.fuan.notes.core.starfield.StarGestureMath
import com.fuan.notes.core.starfield.StarPinchTarget
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.StarFieldStore
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.StarAiController
import com.fuan.notes.ui.camera.CameraSessionCoordinator
import com.fuan.notes.ui.common.BackDebounce
import com.fuan.notes.ui.common.CloudAiConsentCard
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.common.StageLifecycleTimeouts
import com.fuan.notes.ui.common.StageSessionRegistry
import com.fuan.notes.ui.matrix.MatrixLauncher
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.eye.EyeTrackingProvider
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * 星图的进出（star-map.md「进入」「退出」）。
 */
object StarFieldLauncher {
    private val sessionRegistry = StageSessionRegistry<SpatialNavigator>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var arrangement = StarFieldArrangement.FOLDER
    var editRequest by mutableStateOf<String?>(null)
    var origin: Any? = null
    var actions by mutableStateOf<com.fuan.notes.core.ai.StarMapActions?>(null)
    var entering by mutableStateOf(false)
        private set
    var aliveSessionCount by mutableIntStateOf(0)
        private set
    var lastError by mutableStateOf<String?>(null)
    private var registrationSeq by mutableIntStateOf(0)

    private fun syncSessionState() {
        Fuan.starMapOpen = sessionRegistry.hasForegroundSession
        aliveSessionCount = sessionRegistry.aliveCount
        registrationSeq = sessionRegistry.registrationSequence.toInt()
    }

    internal fun hasOtherFullSpaceStage(): Boolean =
        Fuan.cameraStageOpen ||
            CameraSessionCoordinator.entering ||
            CameraSessionCoordinator.aliveSessionCount > 0 ||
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

    fun clearPendingNavigation() {
        editRequest = null
        origin = null
    }

    /**
     * 系统方式切出星图空间（`ON_STOP`）或陈旧实例被拉回前台时，
     * 立即释放前台标记以还原笔记窗口，并主动关闭后台 Stage 释放全部原生资源。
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
                Log.w(TAG, "系统退场关闭星图 Stage 未释放，强制结束 Activity（session=$sessionId）")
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
            Log.w(TAG, "星图 Stage 退场超时未销毁，强制结束 Activity（session=$sessionId）")
            runCatching { rec.forceFinish() }
        }
    }

    suspend fun open(navigator: SpatialNavigator, select: String?, from: Any? = null): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (Fuan.starMapOpen || entering) {
                lastError = null
                return@withContext false
            }
            if (hasOtherFullSpaceStage()) {
                lastError = "请先退出当前沉浸空间"
                return@withContext false
            }
            entering = true
            try {
                if (sessionRegistry.hasAliveSession) {
                    val cleared = closeAllAliveSessionsAndAwait(navigator)
                    if (!cleared) {
                        lastError = "星图正在退出，请稍后再试"
                        Log.w(TAG, "进入拦截：仍有残留星图 Stage 未释放（alive=$aliveSessionCount）")
                        return@withContext false
                    }
                }
                if (hasOtherFullSpaceStage()) {
                    lastError = "请先退出当前沉浸空间"
                    return@withContext false
                }
                Fuan.repository?.flushAll()
                origin = from
                editRequest = null
                val expectedSeq = registrationSeq + 1
                val bundle = Bundle().apply { select?.let { putString(Fuan.ARG_PATH, it) } }
                val result = runCatching {
                    navigator.openStage(Fuan.STAR_STAGE, StageStyle.Progressive, bundle, UpperLimbRenderMode.Default)
                }.getOrElse { Log.w(TAG, "openStage 抛出异常", it); null }
                if (result is OpenStageResult.Allowed) {
                    lastError = null
                    withTimeoutOrNull(StageLifecycleTimeouts.LAUNCH_MOUNT_WAIT_MS) {
                        snapshotFlow { registrationSeq }.first { it >= expectedSeq }
                    }
                    true
                } else {
                    lastError = "暂时无法进入星图"
                    false
                }
            } finally {
                entering = false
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

    const val TAG = "FuanStar"
}

private data class StarFieldStartupBitmaps(
    val dome: StarFieldProcedural.SkyDome,
    val atlas: android.graphics.Bitmap,
    val domeWhite: android.graphics.Bitmap,
    val starSurface: android.graphics.Bitmap,
    val starNormal: android.graphics.Bitmap,
) {
    fun recycle() {
        listOf(atlas, domeWhite, starSurface, starNormal).forEach {
            if (!it.isRecycled) it.recycle()
        }
    }

    companion object {
        fun generate(): StarFieldStartupBitmaps {
            val dome = StarFieldProcedural.SkyDome()
            val atlas = StarFieldAtlas.bitmap()
            var domeWhite: android.graphics.Bitmap? = null
            var starSurface: android.graphics.Bitmap? = null
            var starNormal: android.graphics.Bitmap? = null
            try {
                val domeWhiteBitmap = StarFieldProcedural.createDomeWhiteBitmap()
                    .also { domeWhite = it }
                val starSurfaceBitmap = StarFieldProcedural.createStarSurfaceBitmap()
                    .also { starSurface = it }
                val starNormalBitmap = StarFieldProcedural.createStarNormalBitmap()
                    .also { starNormal = it }
                return StarFieldStartupBitmaps(dome, atlas, domeWhiteBitmap, starSurfaceBitmap, starNormalBitmap)
            } catch (error: Throwable) {
                listOfNotNull(atlas, domeWhite, starSurface, starNormal).forEach {
                    if (!it.isRecycled) it.recycle()
                }
                throw error
            }
        }
    }
}

private data class StarFieldStartupResources(
    val atlas: TextureResource,
    val domeMesh: MeshResource,
    val domeTexture: TextureResource,
    val starSurface: TextureResource,
    val starNormal: TextureResource,
)

private fun StarFieldStartupBitmaps.upload(): StarFieldStartupResources {
    var atlasTexture: TextureResource? = null
    var domeTexture: TextureResource? = null
    var starSurfaceTexture: TextureResource? = null
    var starNormalTexture: TextureResource? = null
    var domeMesh: MeshResource? = null
    try {
        val atlasResource = StarFieldProcedural.uploadTexture(atlas, TextureColorSpace.SRGB)
            .also { atlasTexture = it }
        val domeTextureResource = StarFieldProcedural.uploadTexture(domeWhite, TextureColorSpace.SRGB)
            .also { domeTexture = it }
        val starSurfaceResource = StarFieldProcedural.uploadTexture(starSurface, TextureColorSpace.SRGB)
            .also { starSurfaceTexture = it }
        val starNormalResource = StarFieldProcedural.uploadTexture(starNormal, TextureColorSpace.RAW)
            .also { starNormalTexture = it }
        val domeMeshResource = dome.createMesh().also { domeMesh = it }
        return StarFieldStartupResources(
            atlasResource, domeMeshResource, domeTextureResource, starSurfaceResource, starNormalResource,
        )
    } catch (error: Throwable) {
        listOfNotNull(domeMesh, domeTexture, starSurfaceTexture, starNormalTexture, atlasTexture).forEach {
            runCatching { it.close() }
        }
        throw error
    } finally {
        recycle()
    }
}

private object StarDebug { var consumed = false }

@Composable
fun StarFieldDebugHook() {
    val context = LocalContext.current
    if (!DebugProps.isDebuggable(context)) return
    val navigator = LocalSpatialNavigator.current
    LaunchedEffect(Unit) {
        if (StarDebug.consumed) return@LaunchedEffect
        StarDebug.consumed = true
        val (auto, arr) = withContext(Dispatchers.IO) {
            DebugProps.get(context, "debug.fuan.star") to DebugProps.get(context, "debug.fuan.star.arrangement")
        }
        StarFieldArrangement.of(arr)?.let { StarFieldLauncher.arrangement = it }
        if (auto.isEmpty()) return@LaunchedEffect
        snapshotFlow { Fuan.repository }.first { it != null }
        delay(2_000)
        StarFieldLauncher.open(navigator, auto.takeIf { it != "1" })
    }
}

@Composable
fun StarFieldStage(selectPath: String?) {
    PicoTheme {
        val repo = Fuan.repository ?: return@PicoTheme
        val navigator = LocalSpatialNavigator.current
        val context = LocalContext.current
        val registration = remember {
            val activityRef = WeakReference(context.findActivity())
            StarFieldLauncher.registerSession(
                navigator = navigator,
                forceFinish = {
                    activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
                },
            )
        }
        if (!registration.accepted) {
            LaunchedEffect(registration.sessionId) {
                Log.w(StarFieldLauncher.TAG, "检测到重复星图 Stage（session=${registration.sessionId}），直接关闭")
                context.findActivity()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
            }
            return@PicoTheme
        }
        // 外层先声明、后执行 onDispose（Compose LIFO），确保 StarFieldContent 释放完场景与音频后再归零存活计数
        DisposableEffect(registration.sessionId) {
            onDispose {
                StarFieldLauncher.unregisterSession(registration.sessionId)
            }
        }
        StarFieldContent(repo, selectPath, sessionId = registration.sessionId)
    }
}

private const val TITLE_POOL = 36
private const val GROUP_POOL = 12
private const val GATHER_POOL = 8
private const val CARD_POOL = 6
private const val TAG_FLOAT_POOL = 30

@Composable
private fun StarFieldContent(repo: VaultRepository, selectPath: String?, sessionId: Long) {
    val navigator = LocalSpatialNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { SoundPrefs.init(context) }
    remember { AiServices.init(context) }
    val aiUiVisible = AiServices.isUiVisible
    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters).takeIf { it > 0 && it.isFinite() } ?: 0.001f

    val titleSlots = remember { List(TITLE_POOL) { StarPanelSlot(Entity().apply { setName("starfield.title.$it") }) } }
    val groupSlots = remember { List(GROUP_POOL) { StarPanelSlot(Entity().apply { setName("starfield.groupName.$it") }) } }
    val gatherSlots = remember { List(GATHER_POOL) { StarPanelSlot(Entity().apply { setName("starfield.gatherName.$it") }) } }
    val putBackSlots = remember { List(GATHER_POOL + 1) { StarPanelSlot(Entity().apply { setName("starfield.putBack.$it") }) } }
    val cardSlots = remember {
        List(CARD_POOL) { k ->
            val handle = Entity().apply {
                setName("starfield.card.handle:$k")
                components.set(InteractableComponent())
                components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(1f, 1f, 1f))), PhysicsMaterialResource()))
                components.set(HoverEffectComponent())
                enabled = false
            }
            StarCardSlot(k, Entity().apply { setName("starfield.card.$k"); enabled = false }, Entity().apply { setName("starfield.reading.$k"); enabled = false }, handle)
        }
    }
    val palmEntity = remember { Entity().apply { setName("starfield.palm"); enabled = false } }
    val companionEntity = remember { Entity().apply { setName("starfield.companion") } }
    val dockDrawerEntity = remember { Entity().apply { setName("starfield.dockDrawer"); enabled = false } }
    val reflectionEntity = remember { Entity().apply { setName("starfield.reflection"); enabled = false } }
    val messageEntity = remember { Entity().apply { setName("starfield.message"); enabled = false } }
    val consentEntity = remember { Entity().apply { setName("starfield.aiConsent"); enabled = false } }
    val previewCard = remember { StarPreviewCard(Entity().apply { setName("starfield.preview"); enabled = false }) }
    val canvasNotice = remember { StarCanvasNotice(Entity().apply { setName("starfield.canvas-notice"); enabled = false }) }
    val tagFloatSlots = remember { List(TAG_FLOAT_POOL) { StarTagFloatSlot(Entity().apply { setName("starfield.tagFloat.$it"); enabled = false }) } }
    val guidePanel = remember { Entity().apply { setName("starfield.guide.panel"); enabled = false } }
    val silk = remember { GuideSilkState() }
    var guide by remember { mutableStateOf<StarGuideLight?>(null) }
    var ai by remember { mutableStateOf<StarAiController?>(null) }
    val audio = remember { StarFieldAudio(context) }

    var controller by remember { mutableStateOf<StarFieldController?>(null) }
    LaunchedEffect(aiUiVisible) {
        if (!aiUiVisible) {
            ai?.stop()
            controller?.dismissReflection()
            CloudAiConsent.dismiss()
        }
    }
    var input by remember { mutableStateOf<StarFieldInput?>(null) }
    // 默认简洁紧凑的悬浮底栏，为环绕星域保留前方视野
    var dockMenuOpen by remember { mutableStateOf(false) }
    var enteredAt by remember { mutableStateOf<Double?>(null) }
    var emptyVault by remember { mutableStateOf(false) }
    var loadingText by remember { mutableStateOf<String?>(null) }
    var exiting by remember { mutableStateOf(false) }
    var runtimeTornDown by remember(sessionId) { mutableStateOf(false) }
    var stageCloseDispatched by remember(sessionId) { mutableStateOf(false) }
    val startNanos = remember { System.nanoTime() }
    val clock = remember { { (System.nanoTime() - startNanos) / 1e9 } }
    val reflectionScroll = rememberScrollState()
    val filterScroll = rememberScrollState()
    var reflectionMeasuredHeightDp by remember { mutableFloatStateOf(StarPanelSizes.ReflectionMinH.value) }
    val stageFocusRequester = remember { FocusRequester() }
    val backDebounce = remember { BackDebounce(200L) }
    LaunchedEffect(controller?.arrangement) { filterScroll.scrollTo(0) }

    val teardownRuntime: () -> Unit = remember(sessionId) {
        {
            if (!runtimeTornDown) {
                runtimeTornDown = true
                audio.stopAmbient()
                controller?.stopMotion()
                guide?.hide()
                controller?.closeAllCards()
                repo.flushAll()
                ai?.let { a -> kotlinx.coroutines.MainScope().launch { a.exitStarMap() } }
                if (SkillPlaygroundCoordinator.starTrialRunning) {
                    SkillPlaygroundCoordinator.cancelStarTrial()
                }
                if (StarFieldLauncher.actions === controller) {
                    StarFieldLauncher.actions = null
                }
                if (StarFieldLauncher.isSessionOwner(sessionId)) {
                    StarCardScroll.lists.clear()
                    CloudAiConsent.dismiss()
                }
            }
        }
    }

    val requestBackgroundClose: () -> Unit = remember(sessionId) {
        {
            if (!stageCloseDispatched) {
                stageCloseDispatched = true
                StarFieldLauncher.closeSessionFromBackground(sessionId)
            }
        }
    }

    val exit: (String?) -> Unit = remember(sessionId) {
        { editPath ->
            if (!exiting) {
                exiting = true
                teardownRuntime()
                StarFieldLauncher.editRequest = editPath
                StarFieldLauncher.markSessionClosing(sessionId)
                scope.launch {
                    withTimeoutOrNull(1_500) { snapshotFlow { Fuan.minimizedWindows }.first { it <= 0 } }
                    stageCloseDispatched = true
                    if (!StarFieldLauncher.hasOtherFullSpaceStage() && StarFieldLauncher.isSessionAlive(sessionId)) {
                        runCatching { navigator.closeStage() }
                    }
                    StarFieldLauncher.ensureSessionDestroyedAfterClose(sessionId)
                }
            }
        }
    }
    val restore: () -> Unit = { controller?.let { ctl -> scope.launch { ctl.restore(StarRestoreScope.All) } } }
    val arrange: (StarFieldArrangement) -> Unit = { mode ->
        controller?.let { ctl ->
            StarFieldLauncher.arrangement = mode
            scope.launch { ctl.setLayout(com.fuan.notes.core.ai.StarLayoutMode.of(mode.raw)!!) }
        }
    }
    val triggerStarVoice: () -> Unit = {
        if (AiServices.isUiVisible) {
            val a = ai
            if (a != null) {
                if (a.isBusy) a.pressVoice()
                else if (a.isAvailable) CloudAiConsent.runWithConsent(context) { a.pressVoice() }
            }
        }
    }
    val handleStarBack: () -> Unit = {
        val ctl = controller
        when {
            CloudAiConsent.hasPendingRequest -> CloudAiConsent.dismiss()
            previewCard.isShowing -> previewCard.answer(false)
            ctl?.reflectionText != null -> ctl.dismissReflection()
            dockMenuOpen -> dockMenuOpen = false
            ctl?.deck?.current != null && !ctl.deck.isAnchored(ctl.deck.current!!) ->
                ctl.closeCard(ctl.deck.current!!)
            else -> exit(null)
        }
    }
    SpatialBackHandler(enabled = !exiting) {
        if (backDebounce.tryConsume(SystemClock.uptimeMillis())) {
            handleStarBack()
        }
    }

    val titleComps = List(TITLE_POOL) { k ->
        attachmentPanelComponent(size = panelSize(StarPanelSizes.TitleW, StarPanelSizes.TitleH)) {
            StarTitleView(titleSlots[k], group = false) {
                (titleSlots[k].owner as? Int)?.let { idx -> controller?.summonAndSelect(idx) }
            }
        }
    }
    val groupComps = List(GROUP_POOL) { k -> attachmentPanelComponent(size = panelSize(StarPanelSizes.GroupW, StarPanelSizes.GroupH)) { StarTitleView(groupSlots[k], group = true) } }
    val gatherComps = List(GATHER_POOL) { k -> attachmentPanelComponent(size = panelSize(StarPanelSizes.GroupW, StarPanelSizes.GroupH)) { StarGatherNameView(gatherSlots[k]) } }
    val putBackComps = List(GATHER_POOL + 1) { k ->
        attachmentPanelComponent(size = panelSize(StarPanelSizes.PutBackW, StarPanelSizes.PutBackH)) {
            StarPanelTheme {
                StarPutBackView(putBackSlots[k]) {
                    val ctl = controller ?: return@StarPutBackView
                    if (k == GATHER_POOL) ctl.scene.putBackSelectedStar()
                    else (putBackSlots[k].owner as? Int)?.let { id -> scope.launch { ctl.putBackGroup(id) } }
                }
            }
        }
    }
    val cardComps = List(CARD_POOL) { k ->
        attachmentPanelComponent(size = panelSize(StarPanelSizes.cardW(StarFieldCardSize.CARD), StarPanelSizes.cardH(StarFieldCardSize.CARD) + StarPanelSizes.BarH)) {
            StarPanelTheme { controller?.let { StarCardView(cardSlots[k], StarFieldCardSize.CARD, it) } }
        }
    }
    val readingComps = List(CARD_POOL) { k ->
        attachmentPanelComponent(size = panelSize(StarPanelSizes.cardW(StarFieldCardSize.READING), StarPanelSizes.cardH(StarFieldCardSize.READING) + StarPanelSizes.BarH)) {
            StarPanelTheme { controller?.let { StarCardView(cardSlots[k], StarFieldCardSize.READING, it) } }
        }
    }
    val palmComp = attachmentPanelComponent(size = panelSize(StarPanelSizes.PalmW, StarPanelSizes.PalmH)) {
        StarPanelTheme {
            controller?.let { ctl -> Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { StarPalmPanel(ctl, restore, { ctl.resetViewNow() }, arrange) { exit(null) } } }
        }
    }
    val companionComp = attachmentPanelComponent(size = panelSize(StarPanelSizes.DockPillW, StarPanelSizes.DockPillH)) {
        StarPanelTheme {
            controller?.let { ctl ->
                StarCompanionDockPill(
                    controller = ctl,
                    menuOpen = dockMenuOpen,
                    onToggleMenu = { dockMenuOpen = !dockMenuOpen },
                    onRestore = restore,
                    onExit = { exit(null) },
                )
            }
        }
    }
    val dockDrawerComp = attachmentPanelComponent(size = panelSize(StarPanelSizes.DockDrawerW, StarPanelSizes.DockDrawerH)) {
        StarPanelTheme {
            controller?.let { ctl ->
                StarCompanionDockDrawer(
                    controller = ctl,
                    onRestore = restore,
                    onArrange = arrange,
                    filterScrollState = filterScroll,
                    onCollapseMenu = { dockMenuOpen = false },
                )
            }
        }
    }
    val reflectionComp = attachmentPanelComponent(
        alignment = AttachmentPanelComponent.Alignment.BOTTOM_CENTER,
    ) {
        StarPanelTheme {
            val ctl = controller
            val text = ctl?.reflectionText
            if (aiUiVisible && ctl != null && text != null) {
                val density = LocalDensity.current
                var saveSkillStatus by remember(text) { mutableStateOf<String?>(null) }
                val starAi = ai
                StarReflectionView(
                    text = text,
                    scrollState = reflectionScroll,
                    onContinueVoice = {
                        ctl.dismissReflection()
                        triggerStarVoice()
                    },
                    onDismiss = { ctl.dismissReflection() },
                    onSaveAsSkill = if (starAi?.lastSuccessfulRun != null) {
                        {
                            saveSkillStatus = "正在提炼技能…"
                            starAi.captureLastRunAsSkill { _, msg ->
                                saveSkillStatus = msg
                            }
                        }
                    } else null,
                    saveStatusText = saveSkillStatus,
                    modifier = Modifier.onSizeChanged { size ->
                        val hDp = with(density) { size.height.toDp().value }
                        if (hDp > 0f) reflectionMeasuredHeightDp = hDp
                    },
                )
            } else {
                Spacer(Modifier.size(StarPanelSizes.ReflectionW, StarPanelSizes.ReflectionMinH))
            }
        }
    }
    val previewComp = attachmentPanelComponent(size = panelSize(StarPreviewSizes.W, StarPreviewSizes.H)) { StarPanelTheme { StarPreviewView(previewCard) } }
    val noticeComp = attachmentPanelComponent(size = panelSize(StarCanvasNoticeSizes.W, StarCanvasNoticeSizes.H)) { StarPanelTheme { StarCanvasNoticeView(canvasNotice) } }
    val tagFloatComps = List(TAG_FLOAT_POOL) { k -> attachmentPanelComponent(size = panelSize(360.dp, 40.dp)) { StarTagFloatView(tagFloatSlots[k]) } }
    val guideComp = attachmentPanelComponent(size = panelSize(GuideWidth, GuideHeight)) {
        if (aiUiVisible) {
            GuideSilkView(silk, CanvasTheme.DARK, "星图引路光")
        }
    }
    val messageComp = attachmentPanelComponent(size = panelSize(520.dp, 200.dp)) {
        StarPanelTheme {
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                when {
                    emptyVault -> StarEmptyPanel(aiAvailable = aiUiVisible && ai?.isAvailable == true) { exit(null) }
                    loadingText != null -> StarLoadingPanel(loadingText!!)
                }
            }
        }
    }
    val consentComp = attachmentPanelComponent(size = panelSize(560.dp, 400.dp)) {
        StarPanelTheme {
            if (CloudAiConsent.hasPendingRequest) {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                ) {
                    val shape = RoundedCornerShape(28.dp)
                    Box(
                        Modifier
                            .widthIn(min = 360.dp, max = 520.dp)
                            .clip(shape)
                            .background(StarGlass)
                            .border(1.dp, StarChrome.popupBorder, shape)
                            .padding(24.dp),
                    ) {
                        CloudAiConsentCard(
                            primaryColor = StarInk,
                            secondaryColor = StarSecondary,
                        )
                    }
                }
            }
        }
    }

    val hmd = remember { HMDTrackingProvider() }
    val hands = remember { HandTrackingProvider() }
    val eyes = remember { EyeTrackingProvider() }
    val controllers = remember { ControllerTrackingProvider() }
    val latestControllerAction = remember { AtomicReference<ControllerActionData?>(null) }
    val controllerListener = remember {
        ControllerTrackingProvider.ControllerActionListener { action ->
            latestControllerAction.set(action)
        }
    }
    val buttonTracker = remember { StarControllerButtonTracker() }
    var eyeStarted by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        Log.i(StarFieldLauncher.TAG, "HMD: ${hmd.start()}；手部追踪: ${runCatching { hands.start() }.getOrNull()}")
        controllers.addControllerActionListener(controllerListener)
        runCatching { controllers.start() }
        onDispose {
            controllers.removeControllerActionListener(controllerListener)
            runCatching { controllers.stop() }
            hmd.stop()
            runCatching { hands.stop() }
            if (eyeStarted) runCatching { eyes.stop() }
        }
    }
    LaunchedEffect(Unit) {
        runCatching { stageFocusRequester.requestFocus() }
    }

    var scene by remember { mutableStateOf<StarFieldScene?>(null) }
    var atlasTex by remember { mutableStateOf<TextureResource?>(null) }
    var root by remember { mutableStateOf<Entity?>(null) }
    var viewContent by remember { mutableStateOf<SpatialViewContent?>(null) }

    // Dock 与星夜回响懒跟随状态
    var dockPos by remember { mutableStateOf<V3?>(null) }
    var dockDrawerPos by remember { mutableStateOf<V3?>(null) }
    var dockTargetYaw by remember { mutableStateOf(0f) }
    var dockCurYaw by remember { mutableStateOf(0f) }
    var reflectionPos by remember { mutableStateOf<V3?>(null) }
    var reflectionTargetYaw by remember { mutableStateOf(0f) }
    var reflectionCurYaw by remember { mutableStateOf(0f) }

    fun toStageV3(x: Float, y: Float, z: Float): V3? {
        val c = viewContent ?: return null
        val spatial = c.convertPosition(Vector3(x, y, z), ViewCoordinateSpace.Local, c.localSpatialCoordinateSpace)
        return if (spatial.x.isFinite() && spatial.y.isFinite() && spatial.z.isFinite()) spatial.v3() else null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(stageFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ctl = controller
                val s = scene
                val hasCmd = event.isMetaPressed || event.isCtrlPressed
                when (event.key) {
                    Key.Escape -> {
                        if (backDebounce.tryConsume(SystemClock.uptimeMillis())) {
                            handleStarBack()
                        }
                        true
                    }
                    Key.DirectionLeft -> { ctl?.rotate(20f); true }
                    Key.DirectionRight -> { ctl?.rotate(-20f); true }
                    Key.Equals, Key.Plus, Key.NumPadAdd -> { ctl?.zoom(1.2f); true }
                    Key.Minus, Key.NumPadSubtract -> { ctl?.zoom(1f / 1.2f); true }
                    Key.Zero, Key.R -> { ctl?.resetViewNow(); true }
                    Key.One -> { arrange(StarFieldArrangement.FOLDER); true }
                    Key.Two -> { arrange(StarFieldArrangement.TAG); true }
                    Key.Three -> { arrange(StarFieldArrangement.TIME); true }
                    Key.Spacebar -> { triggerStarVoice(); true }
                    Key.Enter, Key.NumPadEnter -> {
                        if (previewCard.isShowing) previewCard.answer(true)
                        else ctl?.deck?.current?.let { ctl.toggleSize(it) }
                        true
                    }
                    Key.E -> if (hasCmd) {
                        ctl?.deck?.current?.let { ctl.edit(it) }
                        true
                    } else false
                    Key.P -> if (!hasCmd) {
                        ctl?.deck?.current?.let { ctl.toggleAnchor(it) }
                        true
                    } else false
                    Key.Tab -> {
                        val nextIdx = StarFieldControllerMath.pickNextStarIndex(
                            s?.data?.graph,
                            s?.selected,
                            reverse = event.isShiftPressed,
                        )
                        if (nextIdx != null) ctl?.summonAndSelect(nextIdx)
                        true
                    }
                    else -> false
                }
            },
    ) {
    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                StarInitialPassPointerInput(this).detectSpatialPointerEvent(context, TargetEntity.any()) { list ->
                    val inp = input
                    for (info in list) {
                        val isRayOrPointer = info.kind == InteractionKind.RayBasedPinch || info.kind == InteractionKind.Pointer
                        val stagePt = toStageV3(info.x, info.y, info.z)
                        val fallbackPt = stagePt ?: scene?.head?.let { it + (scene?.headForward ?: V3.FORWARD) } ?: V3.FORWARD
                        when {
                            info.isDownEvent() -> {
                                inp?.systemDown(info.pointerId.value, info.targetedEntity, fallbackPt, clock(), isRayOrPointer)
                            }
                            info.isUpEvent() -> {
                                inp?.systemUp(info.pointerId.value)
                                inp?.pointerHover(info.targetedEntity, clock(), isRayOrPointer)
                            }
                            info.pressed -> {
                                val pt = stagePt ?: continue
                                inp?.pointerMove(info.pointerId.value, pt, clock(), isRayOrPointer)
                            }
                            else -> {
                                inp?.pointerHover(info.targetedEntity, clock(), isRayOrPointer)
                            }
                        }
                    }
                    false
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.type == PointerEventType.Scroll) {
                            val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (abs(dy) > 1e-4f) {
                                controller?.zoom(exp(-dy * 0.14f))
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) { content, _ ->
        viewContent = content
        val origin = Entity().apply { setName("starfield.root") }
        content.addEntity(origin)
        titleSlots.forEachIndexed { k, s -> s.entity.components.set(titleComps[k]) }
        groupSlots.forEachIndexed { k, s -> s.entity.components.set(groupComps[k]) }
        gatherSlots.forEachIndexed { k, s -> s.entity.components.set(gatherComps[k]) }
        putBackSlots.forEachIndexed { k, s -> s.entity.components.set(putBackComps[k]) }
        cardSlots.forEachIndexed { k, s ->
            s.card.components.set(cardComps[k]); s.reading.components.set(readingComps[k])
            origin.addChild(s.card); origin.addChild(s.reading); origin.addChild(s.handle)
        }
        palmEntity.components.set(palmComp)
        companionEntity.components.set(companionComp)
        dockDrawerEntity.components.set(dockDrawerComp)
        reflectionEntity.components.set(reflectionComp)
        messageEntity.components.set(messageComp)
        consentEntity.components.set(consentComp)
        previewCard.entity.components.set(previewComp)
        canvasNotice.entity.components.set(noticeComp)
        tagFloatSlots.forEachIndexed { k, t -> t.entity.components.set(tagFloatComps[k]); origin.addChild(t.entity) }
        guidePanel.components.set(guideComp)
        origin.addChild(palmEntity); origin.addChild(companionEntity); origin.addChild(dockDrawerEntity); origin.addChild(reflectionEntity); origin.addChild(messageEntity); origin.addChild(consentEntity)
        origin.addChild(previewCard.entity); origin.addChild(guidePanel); origin.addChild(canvasNotice.entity)
        root = origin
    }
    }

    LaunchedEffect(root) {
        val origin = root ?: return@LaunchedEffect
        val (reduceProp, gazeProp, palmProp) = if (DebugProps.isDebuggable(context)) {
            withContext(Dispatchers.IO) {
                Triple(
                    DebugProps.get(context, "debug.fuan.star.reduce"),
                    DebugProps.get(context, "debug.fuan.star.gaze"),
                    DebugProps.get(context, "debug.fuan.star.palm"),
                )
            }
        } else {
            Triple("", "", "")
        }
        val reduce = reduceProp == "1" || reduceMotionSetting(context)
        val pose = withTimeoutOrNull(2_000) {
            var p = hmd.latestData?.hmdPose
            while (p == null || (p.position.x == 0f && p.position.y == 0f && p.position.z == 0f)) { delay(30); p = hmd.latestData?.hmdPose }
            p
        }
        val head = pose?.let { origin.convertPositionFrom(it.position, null).v3() } ?: V3(0f, 1.2f, 0f)
        val forward = pose?.let { origin.convertRotationFrom(it.rotation, null).rotateVector(Vector3(0f, 0f, -1f)).v3() } ?: V3.FORWARD
        if (repo.index.notes.size > 200) {
            loadingText = "正在排布 ${repo.index.notes.size} 颗星…"
            messageEntity.enabled = true
            messageEntity.place(head + forward.copy(y = 0f).normalized() * 1.6f, facing(head + forward * 1.6f, head).first)
        }
        val (data, startupBitmaps) = coroutineScope {
            val dataTask = async(Dispatchers.Default) {
                StarFieldStore.load(repo.index, repo.files, StarFieldLauncher.arrangement)
            }
            val bitmapTask = async(Dispatchers.Default) {
                StarFieldStartupBitmaps.generate()
            }
            try {
                dataTask.await() to bitmapTask.await()
            } catch (error: Throwable) {
                withContext(NonCancellable) { runCatching { bitmapTask.await().recycle() } }
                throw error
            }
        }
        loadingText = null
        if (!isActive || runtimeTornDown) {
            startupBitmaps.recycle()
            return@LaunchedEffect
        }
        val startupResources = startupBitmaps.upload()
        val texture = startupResources.atlas
        atlasTex = texture
        val s = try {
            StarFieldScene(
                texture,
                StarScenePanels(titleSlots, groupSlots, gatherSlots, putBackSlots, metersPerDp),
                startupResources.domeMesh,
                startupResources.domeTexture,
                startupResources.starSurface,
                startupResources.starNormal,
            )
        } catch (error: Throwable) {
            listOf(
                startupResources.domeMesh,
                startupResources.domeTexture,
                startupResources.starSurface,
                startupResources.starNormal,
            ).forEach { runCatching { it.close() } }
            throw error
        }
        scene = s
        try {
            origin.addChild(s.origin)
            val ctl = StarFieldController(repo, s, cardSlots, scope, clock, exit)
            ctl.reduceMotion = reduce
            ctl.audio = audio
            val inp = StarFieldInput(ctl, s)
            if (gazeProp.isNotEmpty()) {
                inp.force = StarGazeForce.of(gazeProp)
            }
            if (palmProp == "1") {
                inp.pinPalm = true
            }
            ctl.gazeRayProvider = { inp.gaze?.let { it.origin to it.direction } }

            s.buildSky(head)
            s.startSky(clock())
            ctl.start(data, head, forward, selectPath)
            if (data.graph.count == 0) {
                emptyVault = true
                messageEntity.enabled = true
                val at = head + V3(forward.x, 0f, forward.z).normalized() * 1.3f
                messageEntity.place(at, facing(at, head).first, 0f, s.ptScale)
            } else {
                messageEntity.enabled = false
                enteredAt = clock()
                if (!runtimeTornDown) {
                    audio.playEnter()
                    audio.startAmbient()
                }
            }

            // 随身极简 Dock 初始位置与懒跟随初始化（前方 0.84 m、低于眼睛 0.42 m）
            val flat = V3(forward.x, 0f, forward.z).normalized().let { if (it.lengthSquared() < 0.5f) V3.FORWARD else it }
            val initYaw = atan2(-flat.x, -flat.z)
            dockTargetYaw = initYaw
            dockCurYaw = initYaw
            val cp = head + flat * 0.84f + V3(0f, -0.42f, 0f)
            dockPos = cp
            val (cy, cpitch) = facing(cp, head)
            val pillOffset = V3(0f, -24f * 0.82f / 1360f, 0f)
            val dockDrawerUpOffset = (28f + StarPanelSizes.DockDrawerH.value / 2f) * 0.82f / 1360f
            companionEntity.place(cp + pillOffset, cy, cpitch, s.ptScale * 0.82f)

            ctl.panelBoxes = { h ->
                val out = ArrayList<com.fuan.notes.core.starfield.StarAngularBox>()
                val curF = s.headForward
                val curFlat = V3(curF.x, 0f, curF.z).let { if (it.lengthSquared() < 1e-6f) V3.FORWARD else it.normalized() }
                val curDock = dockPos ?: (h + curFlat * 0.84f + V3(0f, -0.42f, 0f))
                val pillH = StarPanelSizes.DockPillH.value
                val pillCenter = curDock + pillOffset
                out += com.fuan.notes.core.starfield.StarFieldFront.box(
                    pillCenter,
                    StarPanelSizes.DockPillW.value * 0.82f / 1360f,
                    pillH * 0.82f / 1360f,
                    h,
                )
                if (dockMenuOpen) {
                    val dp = dockDrawerPos ?: (curDock + V3(0f, dockDrawerUpOffset, 0f))
                    out += com.fuan.notes.core.starfield.StarFieldFront.box(
                        dp,
                        StarPanelSizes.DockDrawerW.value * 0.82f / 1360f,
                        StarPanelSizes.DockDrawerH.value * 0.82f / 1360f,
                        h,
                    )
                }
                if (ctl.reflectionText != null) {
                    val rp = reflectionPos ?: (h + curFlat * 1.08f + V3(0f, -0.32f, 0f))
                    val measuredH = reflectionMeasuredHeightDp.coerceIn(
                        StarPanelSizes.ReflectionMinH.value,
                        StarPanelSizes.ReflectionMaxH.value,
                    )
                    val (ry, rpitch) = facing(rp, h)
                    val panelUp = V3(-sin(ry) * sin(rpitch), cos(rpitch), -cos(ry) * sin(rpitch))
                    val center = rp + panelUp * (measuredH * 0.5f / 1360f)
                    out += com.fuan.notes.core.starfield.StarFieldFront.box(
                        center,
                        StarPanelSizes.ReflectionW.value / 1360f,
                        measuredH / 1360f,
                        h,
                    )
                }
                inp.palmPlacement?.let { pp ->
                    val k = com.fuan.notes.core.starfield.StarFieldPalm.SCALE / 1360f
                    out += com.fuan.notes.core.starfield.StarFieldFront.box(pp.position, StarPanelSizes.PalmW.value * k, StarPanelSizes.PalmH.value * k, h)
                }
                if (messageEntity.enabled) {
                    out += com.fuan.notes.core.starfield.StarFieldFront.box(messageEntity.tc().position.v3(), 520f / 1360f, 200f / 1360f, h)
                }
                if (consentEntity.enabled) {
                    out += com.fuan.notes.core.starfield.StarFieldFront.box(consentEntity.tc().position.v3(), 560f / 1360f, 400f / 1360f, h)
                }
                out
            }

            val gl = StarGuideLight(texture, s, guidePanel, silk) { SoundPrefs.enabled }
            guide = gl
            gl.reduceMotion = reduce
            gl.onWaveBurst = { audio.playPulse() }
            origin.addChild(gl.audio)
            origin.addChild(gl.waveEntity)
            s.waves = gl.waves
            fun centroid(paths: Collection<String>): V3? {
                val ps = paths.mapNotNull { s.rootPosition(it) }
                return if (ps.isEmpty()) null else ps.fold(V3.ZERO) { a, p -> a + p } / ps.size.toFloat()
            }
            gl.target = { centroid(s.pulledPaths) }
            gl.resolve = { paths -> centroid(paths.ifEmpty { s.pulledPaths }) }
            gl.previewShowing = { ctl.previewShowing }
            gl.dockDrawerOpen = { dockMenuOpen }
            previewCard.reduceMotion = reduce
            ctl.previewCard = previewCard
            canvasNotice.reduceMotion = reduce
            canvasNotice.onOpen = { path -> ctl.openCanvas(path) }
            canvasNotice.onUndo = { ctl.undoCanvas() }
            ctl.canvasNotice = canvasNotice
            ctl.tagFloats = StarTagFloats(tagFloatSlots) { s.ptScale }.also { it.reduceMotion = reduce }
            val aiCtl = StarAiController(context, ctl, repo)
            ctl.ai = aiCtl
            ai = aiCtl
            controller = ctl
            input = inp
            if (!runtimeTornDown && StarFieldLauncher.isSessionOwner(sessionId)) {
                StarFieldLauncher.actions = ctl
            }
            StarPermissions.requestMissing(context)
            val pendingTrial = SkillPlaygroundCoordinator.consumePendingStarTrial()
            if (pendingTrial != null) {
                scope.launch {
                    val collector = SkillTraceCollector(pendingTrial.sanitizedTools().toSet())
                    val report = runCatching {
                        aiCtl.runSkillSuspend(pendingTrial, collector)
                    }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        collector.buildReport(pendingTrial, "全空间星图", e.message ?: "星图试跑异常", succeeded = false)
                    }
                    SkillPlaygroundCoordinator.recordStarTrialTrace(report)
                }
            }
        } catch (ce: CancellationException) {
            if (scene !== s) {
                runCatching { s.dispose() }
            }
            throw ce
        }
    }

    LaunchedEffect(scene) {
        val s = scene ?: return@LaunchedEffect
        val origin = root ?: return@LaunchedEffect
        var lastFrame = clock()
        var handsRestarted = false
        var wasLeftStickMoving = false
        while (isActive) {
            withFrameNanos { }
            val ctl = controller ?: continue
            val inp = input ?: continue
            val now = clock()
            val pose = hmd.latestData?.hmdPose
            val head = pose?.let { origin.convertPositionFrom(it.position, null).v3() } ?: s.head
            val forward = pose?.let { origin.convertRotationFrom(it.rotation, null).rotateVector(Vector3(0f, 0f, -1f)).v3() } ?: s.headForward

            if (!handsRestarted && !ctl.handTrackingSeen && StarPermissions.granted(context, StarPermissions.HAND) &&
                (runCatching { hands.supportState }.getOrNull()?.toString()?.contains("PERMISSION") == true || enteredAt?.let { now - it > 1.2 } == true)
            ) {
                handsRestarted = true
                runCatching { hands.stop() }
                Log.i(StarFieldLauncher.TAG, "补启手部追踪: ${runCatching { hands.start() }.getOrNull()}")
            }
            if (!eyeStarted && StarPermissions.granted(context, StarPermissions.EYE)) {
                eyeStarted = true
                inp.eyePermitted = true
                runCatching { eyes.start() }
            }
            val eyeRay = if (eyeStarted) eyes.latestData?.eyePose?.let { e ->
                val p = e.position
                if (p.x == 0f && p.y == 0f && p.z == 0f) null
                else StarGazeRay(origin.convertPositionFrom(p, null).v3(), origin.convertRotationFrom(e.rotation, null).rotateVector(Vector3(0f, 0f, -1f)).v3())
            } else null

            val hd = runCatching { hands.latestData }.getOrNull()
            fun frame(poseH: HandPose?, pinch: com.pico.spatial.tracking.hand.HandPinch?, left: Boolean): StarHandFrame? {
                if (poseH == null && pinch == null) return null
                fun j(i: HandJoint.Index): V3? = runCatching { poseH?.get(i)?.position }.getOrNull()?.takeIf { it.x != 0f || it.y != 0f || it.z != 0f }?.let { origin.convertPositionFrom(it, null).v3() }
                val wrist = j(HandJoint.Index.WRIST)
                val palm = if (wrist != null) {
                    val ik = j(HandJoint.Index.INDEX_PROXIMAL); val mk = j(HandJoint.Index.MIDDLE_PROXIMAL); val lk = j(HandJoint.Index.LITTLE_PROXIMAL)
                    if (ik != null && mk != null && lk != null) StarFieldPalmPose(wrist, ik, mk, lk, left) else null
                } else null
                val ready = pinch?.takeIf { it.isReady }
                val point = ready?.pinchPose?.position?.let { origin.convertPositionFrom(it, null).v3() }
                    ?: j(HandJoint.Index.INDEX_TIP)?.let { tip -> j(HandJoint.Index.THUMB_TIP)?.let { (tip + it) * 0.5f } }
                return StarHandFrame(ready?.pinchValue, point, palm)
            }
            inp.frame(now, head, forward, frame(hd?.left, hd?.leftPinch, true), frame(hd?.right, hd?.rightPinch, false), eyeRay)
            ctl.tick(now)

            guide?.let { gl ->
                gl.tick(now, head, forward)
                s.skyDimTarget = if (gl.machine.dimsSky) com.fuan.notes.core.ai.GuideLightTuning.LISTENING_SKY_DIM else 1f
            }
            val frameDt = (now - lastFrame).coerceIn(0.0, 0.1).toFloat()
            lastFrame = now

            // 手柄 6DoF 按键、双握旋转缩放与双摇杆驱动（独立于手部追踪会话，不污染捏合手势）
            val ctrlAct = latestControllerAction.get()
            if (ctrlAct != null && !exiting && !runtimeTornDown) {
                val btnEvents = buttonTracker.update(
                    now,
                    StarControllerButtonSnapshot(
                        aPressed = ctrlAct.right.aButtonPressed,
                        xPressed = ctrlAct.left.xButtonPressed,
                        bPressed = ctrlAct.right.bButtonPressed,
                        yPressed = ctrlAct.left.yButtonPressed,
                    ),
                )
                if (btnEvents.backPressed && backDebounce.tryConsume(SystemClock.uptimeMillis())) {
                    handleStarBack()
                }
                if (btnEvents.aPressed) {
                    if (previewCard.isShowing) previewCard.answer(true) else triggerStarVoice()
                }
                if (btnEvents.xShortPressed) {
                    dockMenuOpen = !dockMenuOpen
                }
                if (btnEvents.xLongPressed) {
                    ctl.resetViewNow()
                }

                val dualGrip = ctrlAct.left.gripPressed && ctrlAct.right.gripPressed
                if (dualGrip) {
                    val ctrlPose = runCatching { controllers.latestData }.getOrNull()
                    fun gripPoint(raw: Vector3?): V3? {
                        if (raw == null || !raw.x.isFinite() || !raw.y.isFinite() || !raw.z.isFinite()) return null
                        if (raw.x == 0f && raw.y == 0f && raw.z == 0f) return null
                        return origin.convertPositionFrom(raw, null).v3()
                    }
                    inp.controllerTwoHandGrip(now, head, gripPoint(ctrlPose?.left?.position), gripPoint(ctrlPose?.right?.position))
                } else {
                    inp.controllerTwoHandGrip(now, head, null, null)
                }

                val lx = StarFieldControllerMath.applyDeadzone(ctrlAct.left.thumbstickValue.x)
                val ly = StarFieldControllerMath.applyDeadzone(ctrlAct.left.thumbstickValue.y) * StarFieldControllerMath.STICK_Y_SIGN
                val leftStickMoving = lx != 0f || ly != 0f
                if (lx != 0f) {
                    ctl.cancelPoseAnim()
                    inp.stopInertia()
                    s.seaPose = StarFieldPoseMath.rotated(s.seaPose, head, -lx * 65f * DEG * frameDt)
                }
                if (ly != 0f) {
                    if (inp.isDraggingFront) {
                        inp.adjustFrontDragDepth(ly * 0.75f * frameDt, now)
                    } else {
                        ctl.cancelPoseAnim()
                        inp.stopInertia()
                        s.seaPose = StarFieldPoseMath.scaled(s.seaPose, head, exp(ly * 0.85f * frameDt), s.scaleRange())
                    }
                }
                if (wasLeftStickMoving && !leftStickMoving) {
                    s.resizeHits()
                }
                wasLeftStickMoving = leftStickMoving

                val rx = StarFieldControllerMath.applyDeadzone(ctrlAct.right.thumbstickValue.x)
                val ry = StarFieldControllerMath.applyDeadzone(ctrlAct.right.thumbstickValue.y) * StarFieldControllerMath.STICK_Y_SIGN
                if (ry != 0f) {
                    val deltaPx = -ry * 900f * frameDt
                    if (ctl.reflectionText != null) {
                        reflectionScroll.dispatchRawDelta(deltaPx)
                    } else {
                        val activeReadPath = s.gazedCardPath?.takeIf { ctl.deck.card(it)?.size == StarFieldCardSize.READING }
                            ?: ctl.deck.current?.takeIf { ctl.deck.card(it)?.size == StarFieldCardSize.READING }
                            ?: ctl.deck.paths.firstOrNull { ctl.deck.card(it)?.size == StarFieldCardSize.READING }
                        activeReadPath?.let { p -> StarCardScroll.lists[p]?.dispatchRawDelta(deltaPx) }
                    }
                }
                if (rx != 0f && dockMenuOpen) {
                    when (ctl.arrangement) {
                        StarFieldArrangement.FOLDER -> if (ctl.folderNames.isNotEmpty()) {
                            filterScroll.dispatchRawDelta(rx * 900f * frameDt)
                        }
                        StarFieldArrangement.TAG -> if (ctl.tagOptions.isNotEmpty()) {
                            filterScroll.dispatchRawDelta(rx * 900f * frameDt)
                        }
                        StarFieldArrangement.TIME -> if (ctl.timeBounds != null) {
                            val cur = ctl.timeCursorProgress ?: 0.5f
                            ctl.scrubTime((cur + rx * 0.45f * frameDt).coerceIn(0f, 1f))
                        }
                    }
                }
            } else {
                buttonTracker.reset()
                inp.controllerTwoHandGrip(now, head, null, null)
                if (wasLeftStickMoving) {
                    wasLeftStickMoving = false
                    s.resizeHits()
                }
            }

            previewCard.tick(frameDt)
            canvasNotice.tick(now, frameDt)
            ctl.tagFloats?.tick(now, head)
            s.gazeOnPanel = inp.gaze?.let { ctl.deck.gazed(it.origin, it.direction) != null } ?: false
            s.tick(now, head, forward, inp.gaze?.origin, inp.gaze?.direction)

            // 极简 Dock 转头超过 60° 时温和懒跟随（前方 0.84 m、低于眼睛 0.42 m）
            val flatF = V3(forward.x, 0f, forward.z).let { if (it.lengthSquared() > 1e-6f) it.normalized() else V3.FORWARD }
            val curHeadYaw = atan2(-flatF.x, -flatF.z)
            if (abs(StarGestureMath.wrap(curHeadYaw - dockTargetYaw)) > 60f * DEG) {
                dockTargetYaw = curHeadYaw
            }
            val followK = if (ctl.reduceMotion) 1f else min(frameDt / 0.35f, 1f)
            dockCurYaw += StarGestureMath.wrap(dockTargetYaw - dockCurYaw) * followK
            val dockDir = StarGestureMath.rotateY(V3.FORWARD, dockCurYaw)
            val goalDock = head + dockDir * 0.84f + V3(0f, -0.42f, 0f)
            val curDock = dockPos ?: goalDock
            val nextDock = curDock + (goalDock - curDock) * followK
            dockPos = nextDock
            val (dy, dp) = facing(nextDock, head)
            companionEntity.place(nextDock + V3(0f, -24f * 0.82f / 1360f, 0f), dy, dp, s.ptScale * 0.82f)
            dockDrawerEntity.enabled = dockMenuOpen
            if (dockMenuOpen) {
                val panelUp = V3(-sin(dy) * sin(dp), cos(dp), -cos(dy) * sin(dp))
                val nextDrawer = nextDock + panelUp * ((28f + StarPanelSizes.DockDrawerH.value / 2f) * 0.82f / 1360f)
                dockDrawerPos = nextDrawer
                val (dry, drp) = facing(nextDrawer, head)
                dockDrawerEntity.place(nextDrawer, dry, drp, s.ptScale * 0.82f)
            } else {
                dockDrawerPos = null
            }

            // 星夜回响浮卡：前下方 1.08 m、底部锚在眼睛下方 0.32 m 向上自适应延展
            val hasReflection = AiServices.isUiVisible && ctl.reflectionText != null
            if (reflectionEntity.enabled != hasReflection) reflectionEntity.enabled = hasReflection
            if (hasReflection) {
                if (reflectionPos == null) {
                    reflectionTargetYaw = curHeadYaw
                    reflectionCurYaw = curHeadYaw
                    reflectionPos = head + flatF * 1.08f + V3(0f, -0.32f, 0f)
                } else if (abs(StarGestureMath.wrap(curHeadYaw - reflectionTargetYaw)) > 45f * DEG) {
                    reflectionTargetYaw = curHeadYaw
                }
                val refK = if (ctl.reduceMotion) 1f else min(frameDt / 0.28f, 1f)
                reflectionCurYaw += StarGestureMath.wrap(reflectionTargetYaw - reflectionCurYaw) * refK
                val refDir = StarGestureMath.rotateY(V3.FORWARD, reflectionCurYaw)
                val goalRef = head + refDir * 1.08f + V3(0f, -0.32f, 0f)
                val nextRef = (reflectionPos ?: goalRef) + (goalRef - (reflectionPos ?: goalRef)) * refK
                reflectionPos = nextRef
                val (ry, rp) = facing(nextRef, head)
                reflectionEntity.place(nextRef, ry, rp, s.ptScale)
            } else {
                reflectionPos = null
                reflectionMeasuredHeightDp = StarPanelSizes.ReflectionMinH.value
            }

            val pp = inp.palmPlacement
            palmEntity.enabled = pp != null
            if (pp != null) palmEntity.place(pp.position, pp.yaw, pp.pitch, s.ptScale * com.fuan.notes.core.starfield.StarFieldPalm.SCALE)

            val consentShowing = CloudAiConsent.hasPendingRequest
            if (consentEntity.enabled != consentShowing) {
                consentEntity.enabled = consentShowing
                if (consentShowing) {
                    val at = head + flatF * 1.10f + V3(0f, -0.04f, 0f)
                    val (cy, cp) = facing(at, head)
                    consentEntity.place(at, cy, cp, s.ptScale)
                }
            }
        }
    }

    LaunchedEffect(ai) {
        val a = ai ?: return@LaunchedEffect
        val ctl = controller ?: return@LaunchedEffect
        val s = scene ?: return@LaunchedEffect
        a.events.stream().collect { e ->
            val now = clock()
            guide?.handle(e, now)
            when (e) {
                is AgentEvent.Phase -> {
                    val p = e.phase
                    if (p == AgentPhase.LISTENING) dockMenuOpen = false
                    if (p == AgentPhase.NOT_FOUND || p == AgentPhase.FAILED || p == AgentPhase.STOPPED) {
                        if (s.aiRelevance?.isEmpty() == true) s.setRelevance(null)
                        if (p == AgentPhase.STOPPED) ctl.stopMotion()
                    }
                }
                is AgentEvent.SearchStarted -> s.setRelevance(emptyMap())
                is AgentEvent.Relevance -> s.setRelevance(e.levels.groupBy { it.path }.mapValues { (_, v) -> v.maxOf { it.level }.toFloat() })
                is AgentEvent.Reading -> s.pulse(e.paths, now)
                is AgentEvent.Reflection -> {
                    dockMenuOpen = false
                    ctl.showReflection(e.text)
                }
                is AgentEvent.RequestStarted -> {
                    dockMenuOpen = false
                    canvasNotice.hide()
                    ctl.dismissReflection()
                }
                else -> Unit
            }
        }
    }

    LaunchedEffect(controller) {
        val ctl = controller ?: return@LaunchedEffect
        var first = true
        snapshotFlow { repo.index }.collect {
            if (first) { first = false; return@collect }
            delay(600)
            ctl.refreshIfStructureChanged()
            if (emptyVault && repo.index.notes.isNotEmpty()) {
                emptyVault = false
                messageEntity.enabled = false
            }
            ai?.refreshIndex()
        }
    }

    LaunchedEffect(controller) {
        if (!DebugProps.isDebuggable(context)) return@LaunchedEffect
        val ctl = controller ?: return@LaunchedEffect
        val steps = withContext(Dispatchers.IO) { DebugProps.get(context, "debug.fuan.star.steps") }
        if (steps.isNotEmpty()) StarFieldAutomation(ctl, input!!, scope, clock).run(steps)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, sessionId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!exiting && !runtimeTornDown && StarFieldLauncher.onSessionStarted(sessionId)) {
                        if (!emptyVault && enteredAt != null) {
                            audio.startAmbient()
                        }
                    } else {
                        Log.i(StarFieldLauncher.TAG, "陈旧或非当前星图 Stage 回到前台（session=$sessionId），直接关闭")
                        teardownRuntime()
                        requestBackgroundClose()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    repo.flushAll()
                    audio.stopAmbient()
                }
                Lifecycle.Event.ON_STOP -> {
                    teardownRuntime()
                    if (!stageCloseDispatched) {
                        Log.i(StarFieldLauncher.TAG, "系统切出星图空间（ON_STOP，session=$sessionId），自动关闭并释放资源")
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
            StarFieldLauncher.markSessionClosing(sessionId)
            guide?.dispose()
            scene?.dispose()
            runCatching { atlasTex?.close() }
            audio.release()
        }
    }
}

private fun reduceMotionSetting(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

internal object StarPermissions {
    const val EYE = "com.picovr.permission.EYE_TRACKING"
    const val HAND = "com.picovr.permission.HAND_TRACKING"
    private var asked = false

    fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun requestMissing(context: Context) {
        if (asked) return
        asked = true
        val missing = listOf(EYE, HAND).filter { !granted(context, it) }
        if (missing.isEmpty()) return
        context.findActivity()?.requestPermissions(missing.toTypedArray(), 4405)
    }
}

class StarFieldAutomation(private val ctl: StarFieldController, private val input: StarFieldInput, private val scope: CoroutineScope, private val clock: () -> Double) {
    suspend fun run(spec: String) {
        val start = clock()
        val steps = spec.split(',').mapNotNull { raw ->
            val at = raw.substringAfterLast('@', "").toDoubleOrNull() ?: return@mapNotNull null
            val body = raw.substringBeforeLast('@')
            Triple(body.substringBefore(':'), body.substringAfter(':', ""), at)
        }.sortedBy { it.third }
        for ((name, arg, at) in steps) {
            val wait = at - (clock() - start)
            if (wait > 0) delay((wait * 1000).toLong())
            runCatching { step(name, arg) }.onFailure { Log.w(StarFieldLauncher.TAG, "脚本步骤失败：$name", it) }
        }
    }

    private suspend fun step(name: String, arg: String) {
        val g = ctl.scene.data?.graph ?: return
        val n = arg.toIntOrNull() ?: 0
        when (name) {
            "select" -> ctl.selectPath(arg)
            "pick" -> {
                val s = ctl.scene.selected
                val i = if (s != null) g.neighbors[s].getOrNull(n) else g.nodes.indices.maxByOrNull { g.nodes[it].linkCount }
                i?.let { ctl.select(it) }
            }
            "deselect" -> ctl.select(null)
            "gather" -> {
                val k = if (n > 0) n else 3
                val folders = g.nodes.map { it.folder }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(k).map { it.key }
                val groups = folders.map { f -> StarGroup(f, g.nodes.filter { it.folder == f }.sortedByDescending { it.linkCount }.take(5).map { it.path }) }
                ctl.gather(groups)
            }
            "focus" -> ctl.focusStar(arg)
            "highlight" -> ctl.highlight(g.nodes.sortedByDescending { it.linkCount }.take(8).mapIndexed { i, node -> com.fuan.notes.core.ai.HighlightItem(node.path, 1.0 - i * 0.07) })
            "putback" -> ctl.scene.frontGroups.groups.getOrNull(n)?.let { ctl.putBackGroup(it.id) }
            "putbackstar" -> ctl.scene.putBackSelectedStar()
            "restore" -> ctl.restore(StarRestoreScope.All)
            "cards" -> {
                val s = ctl.scene.selected ?: g.nodes.indices.maxByOrNull { g.nodes[it].linkCount } ?: return
                val ns = g.neighbors[s].take(max0(n - 1))
                for (j in ns) { ctl.select(j); delay(350); ctl.toggleAnchor(g.nodes[j].path); delay(350) }
                ctl.select(s)
            }
            "anchor" -> ctl.deck.paths.getOrNull(n)?.let { ctl.toggleAnchor(it) }
            "closecard" -> ctl.deck.paths.getOrNull(n)?.let { ctl.closeCard(it) }
            "reading" -> ctl.deck.paths.getOrNull(n)?.let { ctl.toggleSize(it) }
            "scroll" -> ctl.deck.paths.firstOrNull { ctl.deck.card(it)?.size == StarFieldCardSize.READING }?.let { p -> StarCardScroll.lists[p]?.scrollBy(n.toFloat()) }
            "link" -> ctl.deck.paths.firstOrNull()?.let { p -> ctl.repo.index.outLinks(p).firstOrNull { it.targetPath != null }?.let { ctl.followLink(it.target, p) } }
            "arrange" -> com.fuan.notes.core.ai.StarLayoutMode.of(arg)?.let { ctl.setLayout(it) }
            "rotate" -> ctl.rotate(arg.toFloatOrNull() ?: 20f)
            "zoom" -> ctl.zoom(arg.toFloatOrNull() ?: 1.25f)
            "reset" -> ctl.resetViewNow()
            "viewmode" -> ctl.resetViewNow()
            "folder" -> ctl.focusFolder(arg.takeIf { it.isNotEmpty() })
            "dragstar" -> ctl.scene.frontGroups.groups.getOrNull(n)?.members?.firstOrNull()?.let { p ->
                g.indexOf[p]?.let { input.automationDrag(StarPinchTarget.FrontStar(it, p), V3(0.15f, 0.08f, 0f), clock()) }
            }
            "draggroup" -> ctl.scene.frontGroups.groups.getOrNull(n)?.let { input.automationDrag(StarPinchTarget.FrontGroup(it.id), V3(0f, 0.15f, 0f), clock()) }
            "movecard" -> ctl.deck.paths.getOrNull(n)?.let { input.automationDrag(StarPinchTarget.CardHandle(it), V3(-0.15f, 0f, 0f), clock()) }
            "edit" -> ctl.deck.paths.firstOrNull()?.let { ctl.edit(it) }
            "script" -> StarScript.Kind.entries.firstOrNull { it.name.equals(arg, ignoreCase = true) || it.label == arg }?.let { ctl.ai?.runScript(it) }
            "say" -> ctl.ai?.run(arg)
            "voice" -> if (AiServices.isUiVisible) ctl.ai?.pressVoice()
            "stop" -> ctl.ai?.stop()
            "confirm" -> ctl.previewCard?.answer(true)
            "cancel" -> ctl.previewCard?.answer(false)
            "undo" -> ctl.undoTags()
            "canvasopen" -> ctl.canvasNotice?.path?.let { ctl.openCanvas(it) }
            "canvasundo" -> ctl.undoCanvas()
            "exit" -> ctl.exit()
        }
    }

    private fun max0(x: Int) = if (x < 0) 0 else x
}

/** 将 detectSpatialPointerEvent 的 Main 读取提前到 Initial 阶段，避免被任何子控件在 Main 阶段提前消费而丢失按下与拖拽帧。 */
@Suppress("ILLEGAL_RESTRICTED_SUSPENDING_FUNCTION_CALL")
private class StarInitialPassPointerInput(private val scope: PointerInputScope) : PointerInputScope by scope {
    override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R =
        scope.awaitPointerEventScope {
            val original = this
            val early = object : AwaitPointerEventScope by original {
                override suspend fun awaitPointerEvent(pass: PointerEventPass) =
                    original.awaitPointerEvent(if (pass == PointerEventPass.Main) PointerEventPass.Initial else pass)
            }
            early.block()
        }
}
