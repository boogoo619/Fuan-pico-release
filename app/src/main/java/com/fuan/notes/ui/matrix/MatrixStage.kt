package com.fuan.notes.ui.matrix

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.data.NoteDocument
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.common.SpatialBackHandler
import com.fuan.notes.ui.common.findActivity
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** 矩阵荧光绿（面板提示用，sRGB）。 */
internal val MatrixGreen = Color(0xFF59FF73)

/**
 * 矩阵模式 Stage（参见 docs/features/matrix-mode.md）：
 * - 将当前笔记文字 6:4 织入全屋表面、空中雨幕与 52 关节「代码之手」；
 * - 在净空深处错落凝出 8～9 条纯绿「记忆残响」长句，代码之手轻触即传导多米诺解构波并螺旋消散；
 * - 身前垂落 14 道原文词句主雨柱，支持手掌/指尖轻弹水滴渐缩；
 * - 胸前立掌 0.35 s 触发「尼奥子弹时间」空间折光涟漪，全屋雨幕悬停并显影核心词句，放手后平滑恢复；
 * - 左手翻掌朝向自己 0.30 s 浮现纯代码老式硬连线座机话筒并振铃，支持右手触碰/注视捏合快捷退场或左手抬向耳侧接听旋涡抽离退场。
 */
@Composable
fun MatrixStage(path: String?) {
    PicoTheme {
        val repo = Fuan.repository ?: return@PicoTheme
        val navigator = LocalSpatialNavigator.current
        val context = LocalContext.current
        val registration = remember {
            val activityRef = WeakReference(context.findActivity())
            MatrixLauncher.registerSession(
                navigator = navigator,
                forceFinish = {
                    activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
                },
            )
        }
        if (!registration.accepted) {
            LaunchedEffect(registration.sessionId) {
                Log.w(MatrixLauncher.TAG, "检测到重复矩阵 Stage（session=${registration.sessionId}），直接关闭")
                context.findActivity()?.takeIf { !it.isFinishing && !it.isDestroyed }?.finish()
            }
            return@PicoTheme
        }
        // 外层先声明、后执行 onDispose（Compose LIFO），确保 MatrixContent 释放完场景与追踪后再归零存活计数
        DisposableEffect(registration.sessionId) {
            onDispose {
                MatrixLauncher.unregisterSession(registration.sessionId)
            }
        }
        MatrixContent(repo, path ?: MatrixLauncher.path, sessionId = registration.sessionId)
    }
}

@Composable
private fun MatrixContent(repo: VaultRepository, path: String?, sessionId: Long) {
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val scene = remember { MatrixScene() }
    var built by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    var showExitButton by remember { mutableStateOf(false) }
    var exitFade by remember { mutableFloatStateOf(0f) }
    /** 本次退场是否由接听老式话筒触发（走「被线路带走」旋涡演出，时长 [MatrixExitVortex.DURATION]）。 */
    var phoneExit by remember { mutableStateOf(false) }
    var exitJob by remember(sessionId) { mutableStateOf<Job?>(null) }
    var stageCloseDispatched by remember(sessionId) { mutableStateOf(false) }

    val handTracker = remember { MatrixHandTracker() }
    val handLossTracker = remember { MatrixHandLossTracker() }
    val gestures = remember { MatrixGestures() }
    val motion = remember { MatrixMotionClock() }
    val timeline = remember { MatrixTimeline() }
    var document by remember { mutableStateOf<NoteDocument?>(null) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    val teardownRuntime: () -> Unit = remember(sessionId) {
        {
            if (!timeline.finished) {
                timeline.finished = true
                scene.stopHandAudio()
                if (MatrixLauncher.isSessionOwner(sessionId)) {
                    MatrixAudio.stopPhoneRing()
                    MatrixAudio.stopFreeze()
                    MatrixAudio.stopAmbient()
                }
                repo.flushAll()
                document?.let { repo.release(it) }
                document = null
            }
        }
    }

    val requestBackgroundClose: () -> Unit = remember(sessionId) {
        {
            if (!stageCloseDispatched) {
                stageCloseDispatched = true
                MatrixLauncher.closeSessionFromBackground(sessionId)
            }
        }
    }

    val exitWithPan: (Float, Boolean) -> Unit = remember(sessionId) {
        { pan, viaPhone ->
            if (!exiting) {
                exiting = true
                phoneExit = viaPhone
                Log.i(MatrixLauncher.TAG, "退出矩阵模式")
                scene.stopHandFreeze()
                MatrixAudio.playExit(pan)
                MatrixAudio.fadeOutAmbient(
                    if (viaPhone) MatrixAudio.AMBIENT_FADE_OUT_PHONE_MS else MatrixAudio.AMBIENT_FADE_OUT_NORMAL_MS,
                )
                exitJob = scope.launch {
                    val start = System.nanoTime()
                    while (true) {
                        withFrameNanos { now ->
                            val t = (now - start) / 1e9f
                            exitFade = min(1f, t / (if (viaPhone) MatrixExitVortex.DURATION else MatrixTuning.EXIT_FADE))
                        }
                        if (exitFade >= 1f) break
                    }
                    teardownRuntime()
                    MatrixLauncher.markSessionClosing(sessionId)
                    withTimeoutOrNull(MatrixTuning.RESTORE_WAIT_MS) {
                        snapshotFlow { MatrixLauncher.minimizedWindows }.first { it <= 0 }
                    }
                    MatrixAudio.playWelcomeBack(context)
                    stageCloseDispatched = true
                    if (!Fuan.fullSpaceStageOpen && MatrixLauncher.isSessionAlive(sessionId)) {
                        runCatching { navigator.closeStage() }
                    }
                    MatrixLauncher.ensureSessionDestroyedAfterClose(sessionId)
                }
            }
        }
    }
    val exit: () -> Unit = remember(sessionId) { { exitWithPan(0f, false) } }

    SpatialBackHandler(enabled = !exiting) { exit() }

    val exitPanel = attachmentPanelComponent(size = panelSize(260.dp, 72.dp)) {
        if (showExitButton) MatrixExitButton(onClick = exit)
    }

    val hmd = remember { HMDTrackingProvider() }
    val hands = remember { HandTrackingProvider() }
    DisposableEffect(hmd, hands) {
        MatrixAudio.ensureInitialized(context)
        Log.i(MatrixLauncher.TAG, "HMD tracking: ${hmd.start()}")
        val handResult = runCatching { hands.start() }.getOrNull()
        Log.i(MatrixLauncher.TAG, "Hand tracking: $handResult / ${runCatching { hands.supportState }.getOrNull()}")
        onDispose {
            hmd.stop()
            runCatching { hands.stop() }
        }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape && !exiting) {
                    exit()
                    true
                } else {
                    false
                }
            }
            .pointerInput(scene) {
                detectSpatialTapGesture(context, TargetEntity.any()) { tap ->
                    if (tap.targetEntity === scene.phoneHit || tap.targetEntity?.getName() == "MatrixPhoneHandset") {
                        Log.i(MatrixLauncher.TAG, "注视捏合老式话筒接听退出")
                        gestures.markPhoneAnsweredByGaze()
                        val pan = gestures.phonePosition?.let { p ->
                            MatrixAudio.stereoPan(p, timeline.eye ?: scene.viewer, timeline.headForward)
                        } ?: -0.35f
                        exitWithPan(pan, true)
                    }
                }
            }
            .pointerInput(scene) {
                detectSpatialDragGesture(
                    context,
                    TargetEntity.any(),
                    onDragStart = { _, v ->
                        if (v.targetEntity === scene.phoneHit || v.targetEntity?.getName() == "MatrixPhoneHandset") {
                            Log.i(MatrixLauncher.TAG, "捏取老式话筒接听退出")
                            gestures.markPhoneAnsweredByGaze()
                            val pan = gestures.phonePosition?.let { p ->
                                MatrixAudio.stereoPan(p, timeline.eye ?: scene.viewer, timeline.headForward)
                            } ?: -0.35f
                            exitWithPan(pan, true)
                        }
                    },
                    onDragEnd = {},
                    onDragCancel = {},
                    onDrag = {},
                )
            },
    ) { content, _ ->
        scene.build(exitPanel)
        content.addEntity(scene.root)
        built = true
    }

    // —— 进场初始化：头部位姿、权限、声呐显影音效、笔记字符入雨与残响图集、空间网格 ——
    LaunchedEffect(built) {
        if (!built) return@LaunchedEffect
        val validPose = suspend {
            var p = hmd.latestData?.hmdPose
            while (p == null || !p.position.isValidNonZero()) {
                delay(20)
                p = hmd.latestData?.hmdPose
            }
            p
        }
        val pose = withTimeoutOrNull(1_500) { validPose() }
        scene.placeUser(pose?.position, pose?.rotation)
        timeline.eye = scene.viewer
        timeline.headForward = P3(-sin(scene.yaw), 0f, -cos(scene.yaw))
        timeline.headRight = P3(cos(scene.yaw), 0f, -sin(scene.yaw))
        timeline.headUp = P3.UP
        timeline.start()
        MatrixAudio.playEnter(context)
        MatrixAudio.startAmbient(context)
        MatrixPermissions.requestMissing(context)

        // 后台预加载手部 3D 空间音频资源，随后回主线程绑定至左右手音频实体
        launch {
            val loadedRef = AtomicReference<MatrixHandAudioAssets?>(null)
            try {
                withContext(Dispatchers.IO) {
                    val loaded = MatrixHandAudio.loadAssets()
                    loadedRef.set(loaded)
                    if (!isActive || timeline.finished) {
                        loadedRef.getAndSet(null)?.close()
                    }
                }
                val handAssets = loadedRef.getAndSet(null) ?: return@launch
                if (timeline.finished) handAssets.close() else scene.attachHandAudioAssets(handAssets)
            } catch (ce: CancellationException) {
                val dangling = loadedRef.getAndSet(null)
                if (dangling != null) {
                    withContext(NonCancellable) { dangling.close() }
                }
                throw ce
            }
        }

        // 解构当前笔记：织入全屋字符图集 + 构建高清记忆残响图集 + 注入近景主雨柱句序
        launch {
            val doc = path?.let { repo.open(it) }
            if (timeline.finished) {
                doc?.let(repo::release)
                return@launch
            }
            document = doc
            val source = doc?.text ?: "# ${path ?: "浮案"}\n\n<!-- 没有找到这篇笔记 -->"
            val started = System.currentTimeMillis()
            val (digest, roomBmp, echoAtlas) = withContext(Dispatchers.Default) {
                val d = MatrixNoteExtractor.extract(path, source)
                val rBmp = MatrixRoomAtlas.bitmap(d.rainGlyphs)
                val eAtlas = MatrixEchoAtlas.build(d)
                Triple(d, rBmp, eAtlas)
            }
            if (timeline.finished) {
                if (!roomBmp.isRecycled) roomBmp.recycle()
                if (!echoAtlas.bitmap.isRecycled) echoAtlas.bitmap.recycle()
                return@launch
            }
            scene.applyNoteContent(
                digest = digest,
                noteRoomBitmap = roomBmp,
                echoAtlas = echoAtlas,
                liveEye = timeline.eye ?: scene.viewer,
                headForward = timeline.headForward,
            )
            Log.i(
                MatrixLauncher.TAG,
                "笔记织入矩阵：标题「${digest.title}」，${digest.rainGlyphs.size} 字入雨，${digest.phrases.size} 条记忆残响，${System.currentTimeMillis() - started}ms",
            )
        }

        // 房间网格与合批遮挡体编译
        launch {
            val permitted = { MatrixPermissions.granted(context, MatrixPermissions.SPATIAL_DATA) }
            if (pose == null) {
                val provisional = launch { runRoomSource(scene, timeline, sessionId, permitted) }
                val tracked = validPose()
                provisional.cancelAndJoin()
                scene.placeUser(tracked.position, tracked.rotation)
            }
            runRoomSource(scene, timeline, sessionId, permitted)
        }

        // 手部追踪运行时授权后热重启
        launch {
            if (MatrixPermissions.granted(context, MatrixPermissions.HAND_TRACKING)) return@launch
            val granted = withTimeoutOrNull(60_000) {
                while (!MatrixPermissions.granted(context, MatrixPermissions.HAND_TRACKING)) delay(500)
                true
            } ?: false
            if (granted) {
                runCatching { hands.stop() }
                Log.i(MatrixLauncher.TAG, "手部追踪已授权，重启：${runCatching { hands.start() }.getOrNull()}")
            }
        }

        // 无手部数据 4 s 兜底由 VSync 循环的 handLossTracker 持续驱动（支持中途切换手柄恢复退出按钮）

        if (DebugProps.isDebuggable(context)) {
            launch {
                val seconds = withContext(Dispatchers.IO) { MatrixDebug.prop(context, "debug.fuan.matrix.exit") }.toFloatOrNull()
                if (seconds != null && seconds > 0) {
                    delay((seconds * 1000).toLong())
                    Log.i(MatrixLauncher.TAG, "调试：定时退出")
                    exit()
                }
            }

            launch {
                val flag = withContext(Dispatchers.IO) { MatrixDebug.prop(context, "debug.fuan.matrix.handlog") }.trim().lowercase()
                if (flag == "1" || flag == "true") {
                    timeline.handDebugLog = true
                    Log.i(MatrixLauncher.TAG, "调试：已开启手势特征日志（debug.fuan.matrix.handlog）")
                }
            }
        }
    }

    // —— 走动巡检（低频 400 ms）：用户在房间内大幅走动时让近景可触碰主雨柱与远景雨自然跟随当前站位 ——
    LaunchedEffect(built) {
        if (!built) return@LaunchedEffect
        snapshotFlow { timeline.started }.first { it }
        var lastAirEye = scene.viewer
        while (isActive) {
            delay(400)
            val liveEye = timeline.eye ?: continue
            val rooms = scene.allTriangles()
            if ((liveEye - scene.heroRain.userAnchor).length() > 0.60f) {
                scene.heroRain.configureAroundUser(liveEye, timeline.headForward, scene.floorY, rooms)
            }
            if (rooms.isNotEmpty() && (liveEye - lastAirEye).length() > 1.20f) {
                lastAirEye = liveEye
                val rev = scene.roomRevision
                val freshAir = withContext(Dispatchers.Default) { AirLayout.build(rooms, liveEye) }
                if (scene.roomRevision == rev && freshAir != null) {
                    scene.updateAirField(freshAir)
                }
            }
        }
    }

    // —— 通道 A：72 / 90 FPS VSync 满帧交互与近景物理循环（代码之手 + 水滴弹跳飞溅 + 纯绿长句残响爆炸 + 冲击波） ——
    LaunchedEffect(built) {
        if (!built) return@LaunchedEffect
        snapshotFlow { timeline.started }.first { it }
        var lastT = timeline.clock()
        val lastPalmImpactAt = floatArrayOf(-10f, -10f)
        val lastPalmChimeAt = floatArrayOf(-10f, -10f)
        var lastPhoneRingCycle = -1
        var wasPhoneRinging = false
        var freezeEnteredAt = -1f
        var freezeTickStarted = false
        var freezePan = 0f
        var freezeHandSlot = MatrixHandAudioSpec.HAND_RIGHT
        var freezeLastOrigin: P3? = null
        var lastHandDebugAt = -10f
        val prevHandPos = arrayOf<P3?>(null, null)

        while (isActive) {
            withFrameNanos { }
            val now = timeline.clock()
            val dt = (now - lastT).coerceIn(0.001f, 0.08f)
            lastT = now

            // 1. 刷新一次世界→Stage 基矩阵，随后零 JNI 读取 HMD 完整三维姿态与 52 关节手追
            scene.refreshWorldBasis()
            hmd.latestData?.hmdPose?.let { hmdPose ->
                if (hmdPose.position.isValidNonZero()) {
                    timeline.eye = scene.worldToStage(hmdPose.position)
                    timeline.headForward = scene.stageDirection(hmdPose.rotation, Vector3(0f, 0f, -1f))
                    timeline.headRight = scene.stageDirection(hmdPose.rotation, Vector3(1f, 0f, 0f))
                    timeline.headUp = scene.stageDirection(hmdPose.rotation, Vector3(0f, 1f, 0f))
                }
            }
            val eye = timeline.eye ?: scene.viewer
            val headFwd = timeline.headForward
            val headRight = timeline.headRight
            val headUp = timeline.headUp

            val rawHands = runCatching { hands.latestData }.getOrNull()
            val (leftSample, rightSample) = handTracker.extract(rawHands, now, scene)
            if (handTracker.sawAnyHand && !timeline.handsSeen) {
                timeline.handsSeen = true
                Log.i(MatrixLauncher.TAG, "收到手部追踪数据，启用 52 关节代码之手与掌心挡雨分流")
            }
            val shouldShowExit = !exiting && handLossTracker.update(now, handTracker.sawAnyHand)
            if (shouldShowExit != showExitButton) {
                showExitButton = shouldShowExit
                scene.exitButton.enabled = shouldShowExit
                if (shouldShowExit) {
                    Log.i(MatrixLauncher.TAG, "无手部数据已持续 ${handLossTracker.lastLostElapsed}s，显示兜底退出按钮")
                }
            }

            // 2. 防误触手势引擎更新（尼奥子弹时间 & 左手老式硬连线话筒退出状态机）
            if (!exiting) {
                val events = gestures.sample(
                    now = now,
                    left = leftSample,
                    right = rightSample,
                    eye = eye,
                    headForward = headFwd,
                    headRight = headRight,
                    headUp = headUp,
                )
                if (timeline.handDebugLog && now - lastHandDebugAt >= 0.25f) {
                    lastHandDebugAt = now
                    Log.i(MatrixLauncher.TAG, gestures.diagnoseFreeze(now, leftSample, rightSample, eye, headFwd, headRight))
                }
                for (ev in events) {
                    when (ev) {
                        is MatrixGestures.Event.FreezeEntered -> {
                            Log.i(MatrixLauncher.TAG, "触发尼奥子弹时间：冲击波爆发 + 核心记忆齐现")
                            timeline.shockOrigin = ev.origin
                            timeline.shockStartedAt = now
                            scene.echoes?.onBulletTimeEnter(ev.origin, eye, headFwd, scene.allTriangles())
                            freezePan = MatrixAudio.stereoPan(ev.origin, eye, headFwd)
                            freezeHandSlot = ev.handSlot
                            freezeLastOrigin = ev.origin
                            freezeEnteredAt = now
                            freezeTickStarted = false
                            MatrixAudio.stopFreeze()
                            if (!scene.playHandFreeze(ev.handSlot, ev.origin)) {
                                MatrixAudio.playFreeze(freezePan)
                            }
                            MatrixAudio.pauseAmbientForFreeze()
                        }
                        is MatrixGestures.Event.FreezeReleased -> {
                            Log.i(MatrixLauncher.TAG, "解除子弹时间：记忆残响与代码暴雨倾泻")
                            motion.triggerReleaseBurst()
                            scene.echoes?.onBulletTimeRelease()
                            val releasePos = ev.origin ?: freezeLastOrigin
                            freezeEnteredAt = -1f
                            freezeTickStarted = false
                            MatrixAudio.stopFreeze()
                            if (!scene.playHandRelease(ev.handSlot, releasePos)) {
                                val fallbackPan = releasePos?.let { MatrixAudio.stereoPan(it, eye, headFwd) } ?: freezePan
                                MatrixAudio.playRelease(fallbackPan)
                            }
                            freezeLastOrigin = null
                            MatrixAudio.resumeAmbientFromFreeze()
                        }
                        is MatrixGestures.Event.PhoneAnswered -> {
                            val pan = when (ev.reason) {
                                MatrixGestures.PhoneAnswerReason.EAR,
                                MatrixGestures.PhoneAnswerReason.EAR_BLIND_SPOT,
                                -> -0.84f
                                MatrixGestures.PhoneAnswerReason.TOUCH -> MatrixAudio.stereoPan(ev.origin, eye, headFwd)
                            }
                            Log.i(MatrixLauncher.TAG, "接听老式硬连线话筒退出（方式：${ev.reason}）")
                            exitWithPan(pan, true)
                        }
                    }
                }
            }
            // 每帧同步左右手 3D 空间音源坐标（时停期锁定施法掌心前方 4 cm 并跟踪手移动）
            val activeFreezeHand = if (!exiting && gestures.action == MatrixGestures.Action.FREEZE) gestures.ownerHand else -1
            if (leftSample != null) {
                val anchor = MatrixHandAudioSpec.handAnchorPosition(
                    leftSample.palmCenter,
                    leftSample.palmNormal,
                    activeFreezeHand == MatrixHandAudioSpec.HAND_LEFT,
                )
                scene.updateHandAudioPosition(MatrixHandAudioSpec.HAND_LEFT, anchor)
                if (activeFreezeHand == MatrixHandAudioSpec.HAND_LEFT) freezeLastOrigin = anchor
            }
            if (rightSample != null) {
                val anchor = MatrixHandAudioSpec.handAnchorPosition(
                    rightSample.palmCenter,
                    rightSample.palmNormal,
                    activeFreezeHand == MatrixHandAudioSpec.HAND_RIGHT,
                )
                scene.updateHandAudioPosition(MatrixHandAudioSpec.HAND_RIGHT, anchor)
                if (activeFreezeHand == MatrixHandAudioSpec.HAND_RIGHT) freezeLastOrigin = anchor
            }

            if (!exiting && gestures.action == MatrixGestures.Action.FREEZE) {
                if (!SoundPrefs.enabled) {
                    scene.stopHandFreeze()
                    MatrixAudio.stopFreeze()
                } else if (!freezeTickStarted &&
                    freezeEnteredAt >= 0f &&
                    now - freezeEnteredAt >= MatrixAudio.FREEZE_TICK_HANDOFF_S
                ) {
                    freezeTickStarted = true
                    val tickPos = freezeLastOrigin ?: eye
                    if (!scene.startHandFreezeTickLoop(freezeHandSlot, tickPos)) {
                        MatrixAudio.startFreezeTickLoop(MatrixAudio.stereoPan(tickPos, eye, headFwd))
                    }
                }
            } else if (freezeEnteredAt >= 0f || freezeTickStarted) {
                freezeEnteredAt = -1f
                freezeTickStarted = false
                freezeLastOrigin = null
                scene.stopHandFreeze()
                MatrixAudio.stopFreeze()
            }

            // 2b. 老式双钟振铃周期与左耳空间声像实时同步（取消或摘机瞬间立即掐断）
            val phoneRinging = !exiting && (
                gestures.phoneState == MatrixGestures.PhoneExitState.RINGING ||
                    gestures.phoneState == MatrixGestures.PhoneExitState.RAISING
                )
            val ringAge = if (gestures.phoneShown) (now - gestures.phoneShownAt).coerceAtLeast(0f) else -1f
            if (phoneRinging) {
                val cycle = (ringAge / MatrixTuning.PHONE_RING_CYCLE_S).toInt()
                val basePan = gestures.phonePosition?.let { MatrixAudio.stereoPan(it, eye, headFwd) } ?: -0.35f
                val pan = basePan + (-0.86f - basePan) * gestures.phoneEarApproach
                val vol = 0.42f + 0.14f * gestures.phoneEarApproach
                if (!wasPhoneRinging || cycle != lastPhoneRingCycle) {
                    lastPhoneRingCycle = cycle
                    MatrixAudio.playPhoneRingBurst(pan = pan, volume = vol)
                } else {
                    MatrixAudio.updatePhoneRingSpatial(pan = pan, volume = vol)
                }
            } else if (wasPhoneRinging) {
                MatrixAudio.stopPhoneRing()
                lastPhoneRingCycle = -1
            }
            wasPhoneRinging = phoneRinging

            // 3. 时间推进与老式话筒位姿/螺旋线阻尼摆动更新
            // 接听话筒退场：接通的一瞬全场时间冻结（墙面、落雨、词句都停住），随后被旋涡吸走
            val phoneExiting = exiting && phoneExit
            val frozen = gestures.action == MatrixGestures.Action.FREEZE || phoneExiting
            motion.advance(dt, frozen, gestures.charge)
            val flowDt = dt * motion.rate
            val phoneFx = scene.updatePalmPhone(
                state = gestures.phoneState,
                position = gestures.phonePosition,
                axis = gestures.phoneAxis,
                faceDir = gestures.phoneFaceDir,
                earApproach = gestures.phoneEarApproach,
                ringAge = ringAge,
                realTime = now,
                dt = dt,
            )

            val visualHands = handTracker.toVisuals(leftSample, rightSample, gestures)
            timeline.flowTime = motion.time
            timeline.frozenAmount = motion.frozenAmount

            // 退场旋涡的主时钟 = 话筒进入「已接通」后的秒数；被吸入的字符保持明亮，只在最后熄灭
            val vortexT = if (phoneExiting) phoneFx?.takeIf { it.phase == PhoneFxPhase.ANSWERED }?.outAge else null
            val vortexSink = if (vortexT != null) phoneFx?.sink else null
            val level = min(1f, now / MatrixTuning.ENTRY_FADE) *
                (if (phoneExiting) MatrixExitVortex.fxLevel(vortexT ?: exitFade * MatrixExitVortex.DURATION) else 1f - exitDimming(exitFade))
            val sonarRadius = if (now < MatrixTuning.SONAR_DURATION + 0.4f) now * MatrixTuning.SONAR_SPEED else 999f
            val shockElapsed = now - timeline.shockStartedAt
            val shockActive = timeline.shockStartedAt > 0f && shockElapsed in 0f..MatrixTuning.SHOCKWAVE_LIFE
            val shockRadius = if (shockActive) shockElapsed * MatrixTuning.SHOCKWAVE_SPEED else -1f
            val shockAge = if (shockActive) (shockElapsed / MatrixTuning.SHOCKWAVE_LIFE).coerceIn(0f, 1f) else 1f
            timeline.shockRadius = shockRadius

            // 4. 满帧更新空中纯绿锐利「记忆残响」与指尖念力多米诺解构旋流消散
            val echoCtl = scene.echoes
            val echoMesh = scene.echoMesh
            if (echoCtl != null && echoMesh != null) {
                val (echoEmitted, trigger) = echoCtl.tickAndRender(
                    dt = dt,
                    flowDt = flowDt,
                    realTime = now,
                    level = level,
                    frozen = motion.frozenAmount,
                    dissolveExit = if (phoneExiting) 0f else exitFade,
                    eye = eye,
                    headForward = headFwd,
                    hands = if (phoneExiting) emptyList() else visualHands,
                    rooms = scene.allTriangles(),
                    positions = echoMesh.positions,
                    attrs = echoMesh.attributes,
                )
                if (trigger != null) {
                    timeline.echoBlastOrigin = trigger.origin
                    timeline.echoBlastStartedAt = now
                    val parted = scene.heroRain.applyShockBlast(
                        origin = trigger.origin,
                        radius = 1.15f,
                        peakImpulse = 0.78f,
                        handVel = trigger.handVel,
                    )
                    MatrixAudio.playTelekineticDissolve(MatrixAudio.stereoPan(trigger.origin, eye, headFwd))
                    Log.i(MatrixLauncher.TAG, "念力触碰解构记忆残响，无声拨开周围 $parted 颗落雨")
                }
                var echoTotal = echoEmitted
                if (vortexT != null && vortexSink != null) {
                    echoTotal += MatrixExitVortex.pull(
                        echoMesh.positions, echoMesh.attributes, 0, echoEmitted, vortexSink, vortexT,
                        MatrixExitVortex.Mode.WORLD, appendAt = echoEmitted, capacity = MatrixEchoController.CAPACITY,
                    )
                }
                val echoCleared = echoMesh.clearTail(echoTotal)
                runCatching { echoMesh.upload(echoTotal, echoCleared) }
            }

            // 5. 计算双手三维挥动速度，推进近景主雨柱「全手防漏接 + 水滴 360° 随机弹跳飞溅」物理模拟
            val shields = if (visualHands.isEmpty() || phoneExiting) {
                prevHandPos[0] = null; prevHandPos[1] = null
                emptyList()
            } else {
                visualHands.map { h ->
                    val idx = if (h.isRight) 1 else 0
                    val prev = prevHandPos[idx]
                    val vel = if (prev != null && dt > 1e-4f) {
                        ((h.palmCenter - prev) * (1f / dt)).let { v ->
                            val l = v.length()
                            if (l > 4.0f) v * (4.0f / l) else v
                        }
                    } else P3.ZERO
                    prevHandPos[idx] = h.palmCenter
                    PalmShield.fromVisual(h, vel)
                }
            }
            val impact = scene.heroRain.stepSimulation(flowDt, shields)
            if (impact.count > 0 && shields.isNotEmpty()) {
                for (hi in impact.handImpacts) {
                    val slot = hi.handSlot.coerceIn(0, MatrixHandAudioSpec.HAND_COUNT - 1)
                    val freshCatch = now - lastPalmImpactAt[slot] > 0.35f
                    lastPalmImpactAt[slot] = now
                    if (freshCatch || now - lastPalmChimeAt[slot] >= 0.65f) {
                        lastPalmChimeAt[slot] = now
                        val handPos = (if (slot == MatrixHandAudioSpec.HAND_RIGHT) rightSample?.palmCenter else leftSample?.palmCenter)
                            ?: hi.lastPoint
                        if (!scene.playHandRipple(slot, handPos, hi.maxSpeedNorm)) {
                            MatrixAudio.playRipple(
                                pan = MatrixAudio.stereoPan(handPos, eye, headFwd),
                                speedNorm = hi.maxSpeedNorm,
                            )
                        }
                    }
                }
            }

            // 6. 满帧更新特效池（代码之手 + 掌心蓄力环 + 冲击波 + 残响爆炸气浪环 + 近景弹跳水滴 + 远中景球面广告牌雨）
            val blastElapsed = now - timeline.echoBlastStartedAt
            val blastActive = timeline.echoBlastStartedAt > 0f && blastElapsed in 0f..0.52f
            val blastRadius = if (blastActive) blastElapsed * 3.40f else -1f
            val blastAge = if (blastActive) (blastElapsed / 0.52f).coerceIn(0f, 1f) else 1f

            val fxFrame = MatrixFxAnimator.FxFrame(
                flowTime = motion.time,
                realTime = now,
                level = level,
                eye = eye,
                sonarOrigin = scene.viewer,
                sonarRadius = sonarRadius,
                frozen = motion.frozenAmount,
                charge = gestures.charge,
                chargeOrigin = gestures.chargeOrigin,
                shockOrigin = timeline.shockOrigin,
                shockRadius = shockRadius,
                shockAge = shockAge,
                echoBlastOrigin = timeline.echoBlastOrigin,
                echoBlastRadius = blastRadius,
                echoBlastAge = blastAge,
                hands = visualHands,
                phone = phoneFx,
            )
            val fxEmitted = MatrixFxAnimator.render(
                scene.airField,
                scene.heroRain,
                fxFrame,
                scene.fxGlyphMesh.positions,
                scene.fxGlyphMesh.attributes,
            )
            var fxTotal = fxEmitted
            if (vortexT != null && vortexSink != null) {
                // 被线路带走：代码之手 → 最后被带走；话筒自身 → 最后收拢；其余雨与词句 → 由近及远卷入旋涡
                val pos = scene.fxGlyphMesh.positions
                val att = scene.fxGlyphMesh.attributes
                val ps = MatrixFxAnimator.phoneRangeStart.coerceIn(0, fxEmitted)
                val pe = MatrixFxAnimator.phoneRangeEnd.coerceIn(ps, fxEmitted)
                val cap = MatrixTuning.FX_POOL_CAP
                fxTotal += MatrixExitVortex.pull(pos, att, 0, ps, vortexSink, vortexT, MatrixExitVortex.Mode.HANDS, appendAt = fxTotal, capacity = cap)
                MatrixExitVortex.pull(pos, att, ps, pe, vortexSink, vortexT, MatrixExitVortex.Mode.PHONE)
                fxTotal += MatrixExitVortex.pull(pos, att, pe, fxEmitted, vortexSink, vortexT, MatrixExitVortex.Mode.WORLD, appendAt = fxTotal, capacity = cap)
            }
            val fxCleared = scene.fxGlyphMesh.clearTail(fxTotal)
            runCatching { scene.fxGlyphMesh.upload(fxTotal, fxCleared) }
        }
    }

    // —— 通道 B：房间稀疏活跃字符池隔帧 VSync 驱动（约 36/45 Hz，后台无锁串行计算，永不阻塞通道 A） ——
    LaunchedEffect(built) {
        if (!built) return@LaunchedEffect
        snapshotFlow { timeline.started }.first { it }
        var frames = 0
        var cpuNanos = 0L
        var uploadNanos = 0L
        var totalActive = 0L

        while (isActive) {
            withFrameNanos { }
            withFrameNanos { }
            val field = scene.roomField ?: continue
            val now = timeline.clock()
            // 墙面字符不参与旋涡：接听话筒退场时只是逐渐熄灭（房间池隔帧更新，静止淡出看不出帧率）
            val roomDim = if (exiting && phoneExit) MatrixExitVortex.roomDim(exitFade * MatrixExitVortex.DURATION) else exitDimming(exitFade)
            val level = min(1f, now / MatrixTuning.ENTRY_FADE) * (1f - roomDim)
            val sonarRadius = if (now < MatrixTuning.SONAR_DURATION + 0.4f) now * MatrixTuning.SONAR_SPEED else 999f
            val roomFrame = RoomAnimFrame(
                flowTime = timeline.flowTime,
                realTime = now,
                level = level,
                sonarOrigin = scene.viewer,
                sonarRadius = sonarRadius,
                frozen = timeline.frozenAmount,
                shockOrigin = timeline.shockOrigin,
                shockRadius = timeline.shockRadius,
            )
            val t0 = System.nanoTime()
            val (emitted, cleared) = withContext(Dispatchers.Default) {
                val n = RoomFieldAnimator.render(field, roomFrame, scene.roomGlyphMesh.positions, scene.roomGlyphMesh.attributes)
                n to scene.roomGlyphMesh.clearTail(n)
            }
            val t1 = System.nanoTime()
            runCatching { scene.roomGlyphMesh.upload(emitted, cleared) }
            val t2 = System.nanoTime()

            cpuNanos += t1 - t0
            uploadNanos += t2 - t1
            totalActive += emitted
            frames++
            if (frames >= 180) {
                Log.i(
                    MatrixLauncher.TAG,
                    "房间稀疏池平均 ${"%.2f".format(cpuNanos / frames / 1_000_000.0)}ms（上传 ${"%.2f".format(uploadNanos / frames / 1_000_000.0)}ms），活跃方片 ${totalActive / frames} / 总槽位 ${field.slotCount}",
                )
                frames = 0; cpuNanos = 0; uploadNanos = 0; totalActive = 0
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, sessionId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!timeline.finished && MatrixLauncher.onSessionStarted(sessionId)) {
                        Unit
                    } else {
                        Log.i(MatrixLauncher.TAG, "陈旧或非当前矩阵 Stage 回到前台（session=$sessionId），直接关闭")
                        teardownRuntime()
                        requestBackgroundClose()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> repo.flushAll()
                Lifecycle.Event.ON_STOP -> {
                    exitJob?.cancel()
                    exitJob = null
                    teardownRuntime()
                    if (!stageCloseDispatched) {
                        Log.i(MatrixLauncher.TAG, "系统切出矩阵空间（ON_STOP，session=$sessionId），自动关闭并释放资源")
                        requestBackgroundClose()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exitJob?.cancel()
            exitJob = null
            teardownRuntime()
            MatrixLauncher.markSessionClosing(sessionId)
            scene.dispose()
        }
    }
}

private class MatrixTimeline {
    private var startNanos = 0L
    var started by mutableStateOf(false)
        private set
    @Volatile var finished = false
    @Volatile var handsSeen = false
    @Volatile var handDebugLog = false
    @Volatile var eye: P3? = null
    @Volatile var headForward: P3 = P3(0f, 0f, -1f)
    @Volatile var headRight: P3 = P3(1f, 0f, 0f)
    @Volatile var headUp: P3 = P3.UP
    @Volatile var flowTime = 0f
    @Volatile var frozenAmount = 0f
    @Volatile var shockOrigin = P3.ZERO
    @Volatile var shockStartedAt = -10f
    @Volatile var shockRadius = -1f
    @Volatile var echoBlastOrigin = P3.ZERO
    @Volatile var echoBlastStartedAt = -10f

    fun start() {
        startNanos = System.nanoTime()
        started = true
    }

    fun clock(): Float = if (startNanos == 0L) 0f else (System.nanoTime() - startNanos) / 1e9f
}

/** 房间网格来源与合批编译：将多块扫描网格一次性合并编译为单块遮挡网格 + 全局稀疏按列字符场。 */
private suspend fun runRoomSource(
    scene: MatrixScene,
    timeline: MatrixTimeline,
    sessionId: Long,
    permitted: () -> Boolean,
) = kotlinx.coroutines.coroutineScope {
    val virtualPrefix = "virtual"
    var showsVirtual = false
    val pending = LinkedHashMap<UUID, MeshAnchor>()
    var lastRebuildAt = 0L

    suspend fun compileAndCommit() {
        val parts = scene.allTriangles()
        val viewer = scene.viewer
        val liveEye = timeline.eye ?: viewer
        val fwd = timeline.headForward
        if (parts.isEmpty()) {
            scene.commitCompiledRoom(null, null, null, liveEye, fwd)
            return
        }
        val topY = scene.floorY + 3.2f
        val t0 = System.currentTimeMillis()
        val (field, air, merged) = withContext(Dispatchers.Default) {
            val m = RoomTriangles.concat(parts)
            val f = RoomFieldBuilder.build(parts, viewer, topY)
            val a = AirLayout.build(parts, liveEye)
            Triple(f, a, m)
        }
        scene.commitCompiledRoom(field, air, merged, liveEye, fwd)
        Log.i(
            MatrixLauncher.TAG,
            "全屋合批编译：${parts.size} 块网格（${merged.triangleCount} 三角形）→ ${field?.colCount ?: 0} 列 / ${field?.slotCount ?: 0} 槽位，${System.currentTimeMillis() - t0}ms",
        )
    }

    suspend fun showVirtualRoom() {
        if (showsVirtual) return
        showsVirtual = true
        Log.i(MatrixLauncher.TAG, "启用虚拟房间")
        val room = scene.virtualRoom()
        scene.putChunk("${virtualPrefix}0", room)
        compileAndCommit()
    }

    while (!permitted() && isActive) {
        if (!showsVirtual) showVirtualRoom()
        delay(500)
    }
    Log.i(MatrixLauncher.TAG, "有空间数据权限，开始扫描")
    val subscription = runCatching {
        MeshTrackingManager.subscribeAnchorUpdate { update ->
            val anchor = update.anchor
            when (update.event) {
                AnchorUpdate.Event.ADDED, AnchorUpdate.Event.UPDATED -> synchronized(pending) { pending[anchor.anchorUUID] = anchor }
                AnchorUpdate.Event.REMOVED -> {
                    synchronized(pending) { pending.remove(anchor.anchorUUID) }
                    launch(Dispatchers.Main) {
                        if (scene.removeChunk(anchor.anchorUUID.toString())) compileAndCommit()
                    }
                }
                else -> Unit
            }
        }
    }.onFailure { Log.w(MatrixLauncher.TAG, "空间网格订阅失败：${it.message}") }.getOrNull()
    runCatching { MeshTrackingManager.start() }.onFailure { Log.w(MatrixLauncher.TAG, "空间网格启动失败：${it.message}") }

    try {
        val begun = System.currentTimeMillis()
        var loadedOnce = false
        while (isActive) {
            val now = System.currentTimeMillis()
            if (!loadedOnce && now - begun > 700) {
                loadedOnce = true
                runCatching { MeshTrackingManager.loadAllAnchors() }.getOrNull()?.let { all ->
                    Log.i(MatrixLauncher.TAG, "加载已有空间网格 ${all.size} 块")
                    synchronized(pending) { all.forEach { pending.putIfAbsent(it.anchorUUID, it) } }
                }
            }
            val batch = if (now - lastRebuildAt >= MatrixTuning.REBUILD_INTERVAL_MS || lastRebuildAt == 0L) {
                synchronized(pending) {
                    if (pending.isEmpty()) emptyList()
                    else pending.values.toList().also { pending.clear() }
                }
            } else emptyList()

            if (batch.isNotEmpty()) {
                lastRebuildAt = now
                if (showsVirtual) {
                    showsVirtual = false
                    scene.chunkIds().filter { it.startsWith(virtualPrefix) }.forEach(scene::removeChunk)
                }
                val posed = batch.map { anchor -> anchor to scene.anchorPose(anchor) }
                val converted = withContext(Dispatchers.Default) {
                    posed.map { (anchor, pose) -> anchor.anchorUUID.toString() to meshAnchorTriangles(anchor, pose) }
                }
                for ((id, tris) in converted) scene.putChunk(id, tris)
                compileAndCommit()
            } else if (!showsVirtual && lastRebuildAt == 0L && now - begun > MatrixTuning.SCAN_WAIT_MS) {
                showVirtualRoom()
            }
            delay(450)
        }
    } finally {
        subscription?.cancel()
        if (MatrixLauncher.isSessionOwnerOrIdle(sessionId)) {
            runCatching { MeshTrackingManager.stop() }
        }
    }
}

/**
 * 退场时房间的暗场曲线：先留约 0.14 s 给「线路接通」的白热闪光与话筒化雨，再平滑压暗全屋，
 * 让坠落的话筒代码成为最后熄灭的光。
 */
private fun exitDimming(exitFade: Float): Float {
    val u = ((exitFade - 0.15f) / 0.85f).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

private fun Vector3.isValidNonZero(): Boolean =
    x.isFinite() && y.isFinite() && z.isFinite() && (x != 0f || y != 0f || z != 0f)

@Composable
private fun MatrixExitButton(onClick: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .border(1.5.dp, MatrixGreen.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                .spatialHoverEffect()
                .clickable(onClick = onClick)
                .clearAndSetSemantics { contentDescription = "退出矩阵" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "[ 退出矩阵 ]",
                style = TextStyle(color = MatrixGreen, fontSize = 24.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            )
        }
    }
}

internal object MatrixPermissions {
    const val SPATIAL_DATA = "com.picovr.permission.SPATIAL_DATA"
    const val HAND_TRACKING = "com.picovr.permission.HAND_TRACKING"
    private var asked = false

    fun granted(context: android.content.Context, permission: String) =
        context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun requestMissing(context: Context) {
        if (asked) return
        asked = true
        val missing = listOf(SPATIAL_DATA, HAND_TRACKING).filter { !granted(context, it) }
        if (missing.isEmpty()) return
        val activity = context.findActivity()
        Log.i(MatrixLauncher.TAG, "申请权限 $missing（${activity?.javaClass?.simpleName}）")
        activity?.requestPermissions(missing.toTypedArray(), 4404)
    }
}
