package com.fuan.notes.ui.matrix

import android.graphics.Paint
import android.graphics.Typeface
import android.provider.Settings
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import androidx.compose.ui.graphics.toArgb
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 红蓝药丸的状态（参见 docs/features/matrix-mode.md）。在「Aa 显示」弹层长按「源码」1.2 秒后 [show]。
 *
 * - 选蓝（或点药丸以外的正文）：[chooseBlue]；
 * - 选红：[chooseRed]，演完「Wake up, Neo…」后回调 `onRed`，由调用方 `MatrixLauncher.enter(path)`；
 * - 切换标签、进入并排对照：[hide]，药丸直接消失。
 */
class MatrixPillState {
    enum class Phase { Hidden, Entering, Idle, Leaving, Red }

    var phase by mutableStateOf(Phase.Hidden)
        internal set

    /** 演出是否在进行（包括飞回、打字的过程）。 */
    val visible: Boolean get() = phase != Phase.Hidden

    /** 长按满 1.2 秒：开始演出。 */
    fun show() {
        if (phase == Phase.Hidden) phase = Phase.Entering
    }

    /** 选蓝色：药丸飞回起点，灯亮回来，什么也没发生。 */
    fun chooseBlue() {
        if (phase == Phase.Entering || phase == Phase.Idle) phase = Phase.Leaving
    }

    /** 选红色：过程中不能取消。 */
    fun chooseRed() {
        if (phase == Phase.Entering || phase == Phase.Idle) phase = Phase.Red
    }

    /** 立即消失（切换标签等）。 */
    fun hide() {
        phase = Phase.Hidden
    }
}

/** 药丸与光的颜色（电影里红药丸偏橙红、蓝药丸偏青蓝）。 */
private object PillPalette {
    val blueGlow = Color(0xFF33B8FF)
    val redGlow = Color(0xFFFF4529)
    val blue = Color4(0.0006f, 0.21f, 0.57f, 1f)  // sRGB (0.02, 0.5, 0.78) 的线性值
    val red = Color4(0.71f, 0.006f, 0.003f, 1f)    // sRGB (0.86, 0.07, 0.04) 的线性值
}

private const val WAKE_UP = "Wake up, Neo…"



/**
 * 叠在笔记卡片（正文区域）上的药丸演出。调用方用 `Box` 把它盖在正文上面，只在 `state.visible` 时放进来也可以
 * （不可见时这里什么都不画）。
 *
 * 做法：正文暗下来、光、代码雨、打字都是 2D 的 Compose 层；两颗药丸是窗口里 `SpatialView` 中的 3D 实体
 * （自己生成的超椭球软胶囊、`PhysicallyBasedMaterial` 半透明 + 自发光），浮在窗口平面前方。
 * 选择靠两块透明的点击区（「蓝色药丸」「红色药丸」，带 contentDescription，旁白与 `pico-cli interact` 可点），
 * 和 AVP 一样按位置判断，不依赖实体命中。
 */
@Composable
fun MatrixPillStage(state: MatrixPillState, onRed: () -> Unit, onBlue: () -> Unit, modifier: Modifier = Modifier) {
    if (!state.visible) return
    val context = LocalContext.current
    val reduceMotion = remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
    }
    val dim = remember { Animatable(0f) }
    val glow = remember { Animatable(0f) }
    val rain = remember { Animatable(0f) }
    var typed by remember { mutableIntStateOf(0) }
    val pills = remember { PillScene() }
    var sceneReady by remember { mutableStateOf(false) }


    // 灯先暗，暗下来以后药丸才飞出、光才亮起
    LaunchedEffect(Unit) {
        MatrixAudio.ensureInitialized(context)
        dim.animateTo(1f, tween(300))
        snapshotFlow { sceneReady }.first { it }
        pills.enter(reduceMotion)
        if (state.phase == MatrixPillState.Phase.Entering) {
            launch { delay(if (reduceMotion) 0 else 400); glow.animateTo(1f, tween(800)) }
            delay(1_050)
            if (state.phase == MatrixPillState.Phase.Entering) state.phase = MatrixPillState.Phase.Idle
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { state.phase }.collect { phase ->
            when (phase) {
                MatrixPillState.Phase.Leaving -> {
                    pills.leave()
                    launch { glow.animateTo(0f, tween(300)) }
                    delay(300)
                    dim.animateTo(0f, tween(450))
                    delay(100)
                    Log.i(MatrixLauncher.TAG, "药丸：蓝")
                    state.phase = MatrixPillState.Phase.Hidden
                    onBlue()
                }
                MatrixPillState.Phase.Red -> {
                    Log.i(MatrixLauncher.TAG, "药丸：红")
                    pills.chooseRed()
                    if (reduceMotion) {
                        typed = WAKE_UP.length
                        MatrixAudio.playWakeUp(context)
                        delay(1_800)
                    } else {
                        delay(500)
                        MatrixAudio.playWakeUp(context)
                        for (i in 1..WAKE_UP.length) {
                            delay(70)
                            typed = i
                        }
                        delay(250)
                        rain.animateTo(1f, tween(600, easing = LinearEasing))
                        delay(850)
                    }
                    onRed()
                    // 留一会儿再收起：窗口这时正在被收起，免得先闪回正文
                    delay(1_200)
                    state.phase = MatrixPillState.Phase.Hidden
                }
                else -> Unit
            }
        }
    }

    // 每帧驱动药丸（所有运动在这里按时间算，不叠别的动画）
    LaunchedEffect(sceneReady) {
        if (!sceneReady) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else (now - last) / 1e9f
                last = now
                pills.glow = glow.value
                pills.update(min(dt, 0.05f))
            }
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .zIndex(15f)
            .pointerInput(pills) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                val active =
                                    state.phase == MatrixPillState.Phase.Entering ||
                                        state.phase == MatrixPillState.Phase.Idle
                                val pos = event.changes.firstOrNull()?.position
                                pills.hovered = pos?.let {
                                    resolvePillHoverSide(it.x, it.y, size.width, size.height, active)
                                }
                            }
                            PointerEventType.Exit -> pills.hovered = null
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        val redChosen = state.phase == MatrixPillState.Phase.Red
        // 暗场：点药丸以外的地方等同选蓝色；保留在 2D 裁剪平面内以维持 32dp 窗口圆角并避免 zOffset 抢占 PillHit 命中
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = dim.value))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type == PointerEventType.Scroll) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.chooseBlue() },
        )
        if (!reduceMotion && rain.value > 0f) CodeRain(Modifier.fillMaxSize().alpha(rain.value))
        if (redChosen && typed > 0) {
            Text(
                WAKE_UP.take(typed),
                modifier = Modifier.align(Alignment.Center).offset(y = 110.dp),
                style = TextStyle(color = MatrixGreen, fontSize = 30.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            )
        }
        // 3D 药丸
        SpatialView(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pills) {
                    detectSpatialTapGesture(context, TargetEntity.any()) { tap ->
                        when (tap.targetEntity?.getName()) {
                            "pill.red" -> {
                                Log.i(MatrixLauncher.TAG, "3D 命中：红药丸（tap）")
                                state.chooseRed()
                            }
                            "pill.blue" -> {
                                Log.i(MatrixLauncher.TAG, "3D 命中：蓝药丸（tap）")
                                state.chooseBlue()
                            }
                        }
                    }
                }
                .pointerInput(pills) {
                    detectSpatialDragGesture(
                        context,
                        TargetEntity.any(),
                        onDragStart = { _, v ->
                            when (v.targetEntity?.getName()) {
                                "pill.red" -> {
                                    Log.i(MatrixLauncher.TAG, "3D 命中：红药丸（drag）")
                                    state.chooseRed()
                                }
                                "pill.blue" -> {
                                    Log.i(MatrixLauncher.TAG, "3D 命中：蓝药丸（drag）")
                                    state.chooseBlue()
                                }
                            }
                        },
                        onDragEnd = {},
                        onDragCancel = {},
                        onDrag = {},
                    )
                },
        ) { content, _ ->
            // 本视图左上后角在视图空间（米，原点在视图中心）里的坐标 = 半宽、半高
            val corner = content.convertPosition(Vector3(0f, 0f, 0f), ViewCoordinateSpace.Local, content.localSpatialCoordinateSpace)
            val halfW = abs(corner.x).takeIf { it > 0.01f } ?: 0.45f
            val halfH = abs(corner.y).takeIf { it > 0.01f } ?: 0.3f
            pills.build(halfW, halfH)
            Log.i(MatrixLauncher.TAG, "药丸舞台：${halfW * 2} × ${halfH * 2}")
            content.addEntity(pills.root)
            sceneReady = true
        }
        // 点击区：按位置判断（同 AVP）——药丸所在的横带里左半边蓝、右半边红，横带外的正文等同选蓝。
        // 不按药丸的精确位置摆：窗口里实体的显示比例和 convertPosition 量出的米数对不上（模拟器实测约 1.5 倍），
        // 半边判断与此无关。也是旁白与 pico-cli interact 的入口
        PillHit("蓝色药丸", left = true, enabled = !redChosen) { state.chooseBlue() }
        PillHit("红色药丸", left = false, enabled = !redChosen) { state.chooseRed() }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PillHit(label: String, left: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
            .fillMaxWidth(0.5f)
            .fillMaxHeight(0.82f)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    )
}

/** 选红色后在暗下来的正文上下的 2D 代码雨，接上沉浸空间里的雨。每列速度不同，头部亮、尾迹渐暗。 */
@Composable
private fun CodeRain(modifier: Modifier) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (true) withFrameNanos { t = (it - start) / 1e9f }
    }
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL) }
    }
    val glyphs = remember { "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉﾊﾋﾌﾍﾎ0123456789:.=*+-<>" }
    Canvas(modifier) {
        val step = 22.dp.toPx()
        paint.textSize = 18.dp.toPx()
        val trail = 16
        val columns = (size.width / step).toInt() + 1
        drawIntoCanvas { canvas ->
            for (col in 0 until columns) {
                val h = hash(col)
                val speed = (260 + h % 260) * density
                val span = size.height + trail * step
                val head = ((t * speed + h % 997) % span)
                for (k in 0 until trail) {
                    val y = head - k * step
                    if (y < -step || y > size.height + step) continue
                    val pick = hash(col * 31 + (y / step).toInt() + (t * 9).toInt() * (if (k == 0) 7 else 1))
                    val alpha = if (k == 0) 1f else 0.85f * (1f - k.toFloat() / trail)
                    paint.color = if (k == 0) android.graphics.Color.argb((alpha * 255).toInt(), 217, 255, 224)
                    else android.graphics.Color.argb((alpha * 255).toInt(), 89, 255, 115)
                    canvas.nativeCanvas.drawText(glyphs[pick % glyphs.length].toString(), col * step + step / 4, y, paint)
                }
            }
        }
    }
}

private fun hash(x: Int): Int {
    var v = x.toLong() * -7046029254386353131L
    v = v xor (v ushr 29)
    return ((v % 1_000_003L + 1_000_003L) % 1_000_003L).toInt()
}

// MARK: - 实体与每帧动画

/**
 * 两颗药丸与每帧动画（移植自 AVP `PillStageScene`）。所有运动都在 [update] 里按时间算。
 * 视图空间：原点在 SpatialView 中心，x 向右、y 向上、z 朝向用户，单位米。
 */
private class PillScene {
    enum class Phase { Waiting, Entering, Idle, Leaving, Red }

    val root = Entity().apply { setName("MatrixPills") }
    private val blue = Entity().apply { setName("pill.blue") }
    private val red = Entity().apply { setName("pill.red") }
    /** 每颗药丸投在暗正文上的一圈同色柔光：贴着窗口平面的加法混合方片，跟着药丸的 x 走。 */
    private val bluePool = Entity().apply { setName("pool.blue") }
    private val redPool = Entity().apply { setName("pool.red") }
    /** 光的整体亮度 0…1（由 Compose 的动画每帧给）。 */
    var glow = 0f
    var hovered: PillSide? = null
    private var blueHover = 0f
    private var redHover = 0f
    private var phase = Phase.Waiting
    private var phaseTime = 0f
    private var clock = 0f
    private var reduceMotion = false

    private var center = P3(0f, 0f, 0f)
    private var start = P3(0f, 0f, 0f)
    private var blueTarget = P3(0f, 0f, 0f)
    private var redTarget = P3(0f, 0f, 0f)
    /** 离窗口平面多远（米）。 */
    private val lift = 0.15f

    fun build(halfW: Float, halfH: Float) {
        val width = halfW * 2
        center = P3(0f, 0f, 0f)
        val d = min(0.13f, width * 0.2f)
        blueTarget = center + P3(-d, 0f, lift)
        redTarget = center + P3(d, 0f, lift)
        // 从底部工具栏左侧「显示」附近飞出
        start = P3(center.x - min(0.08f, width * 0.1f), -halfH + 0.03f, 0.02f)
        val mesh = runCatching { PillModel.mesh() }.onFailure { Log.e(MatrixLauncher.TAG, "药丸网格创建失败", it) }.getOrNull()
        for ((pool, color) in listOf(bluePool to PillPalette.blueGlow, redPool to PillPalette.redGlow)) {
            runCatching {
                val plane = MeshResource.createPlane(0.42f, 0.3f, 0f)
                pool.components.set(ModelComponent(plane, PillModel.poolMaterial(color)))
                pool.components.set(OpacityControllerComponent(0f))
                root.addChild(pool)
            }.onFailure { Log.w(MatrixLauncher.TAG, "光池创建失败：${it.message}") }
        }
        val boxW = min(0.14f, d * 1.7f).coerceAtLeast(0.08f)
        for ((pill, color) in listOf(blue to PillPalette.blue, red to PillPalette.red)) {
            if (mesh != null) pill.components.set(ModelComponent(mesh, PillModel.material(color)))
            pill.components.set(InteractableComponent())
            pill.components.set(HoverEffectComponent())
            runCatching {
                pill.components.set(
                    CollisionComponent(
                        collisionShape = listOf(ShapeResource.createBox(Vector3(boxW, 0.09f, 0.08f))),
                        physicsMaterial = PhysicsMaterialResource(),
                    ),
                )
            }.onFailure { Log.w(MatrixLauncher.TAG, "药丸碰撞体创建失败：${it.message}") }
            pill.components.set(OpacityControllerComponent(0f))
            root.addChild(pill)
        }
    }

    fun enter(reduce: Boolean) { reduceMotion = reduce; set(Phase.Entering) }
    fun leave() { hovered = null; set(Phase.Leaving) }
    fun chooseRed() { hovered = null; set(Phase.Red) }

    private fun set(next: Phase) { phase = next; phaseTime = 0f }

    fun update(dt: Float) {
        clock += dt
        phaseTime += dt
        blueHover = stepPillHover(blueHover, phase == Phase.Idle && hovered == PillSide.Blue, dt, reduceMotion)
        redHover = stepPillHover(redHover, phase == Phase.Idle && hovered == PillSide.Red, dt, reduceMotion)
        updatePools()
        when (phase) {
            Phase.Waiting -> Unit
            Phase.Entering -> {
                // 蓝的先出、红的晚约 0.12 秒，约 0.9 秒到位
                val tb = phaseTime / 0.9f
                val tr = (phaseTime - 0.12f) / 0.9f
                place(blue, -1f, blueTarget, tb, blueHover)
                place(red, 1f, redTarget, tr, redHover)
                if (tr >= 1f) set(Phase.Idle)
            }
            Phase.Idle -> {
                place(blue, -1f, blueTarget, 1f, blueHover)
                place(red, 1f, redTarget, 1f, redHover)
            }
            Phase.Leaving -> {
                val f = 1f - phaseTime / 0.6f
                place(blue, -1f, blueTarget, f, blueHover, returning = true)
                place(red, 1f, redTarget, f, redHover, returning = true)
            }
            Phase.Red -> {
                // 蓝的沉回正文、淡出；红的移到中间、向你靠近一点
                val q = smooth(phaseTime / 0.5f)
                val sink = P3(blueTarget.x, center.y - 0.01f, center.z + 0.01f)
                setTransform(blue, lerp(blueTarget, sink, q) + bob(0f), rest(-1f), (1f - 0.6f * q) * hoverScale(blueHover))
                blue.opacity(1f - q)
                val r = smooth(phaseTime / 0.8f)
                val front = center + P3(0f, 0.005f, lift + 0.05f + hoverLift(redHover))
                setTransform(red, lerp(redTarget, front, r) + bob(1.7f), Quat.slerp(rest(1f), rest(0f), r), hoverScale(redHover))
                red.opacity(1f)
            }
        }
    }

    /** 光池：在药丸正下方的窗口平面上，稍偏下；蓝的在选红后随蓝药丸一起淡出，红的跟着红药丸移到中间。 */
    private fun updatePools() {
        fun x(e: Entity) = e.components.get<TransformComponent>()?.position?.x ?: 0f
        fun op(e: Entity) = e.components.get<OpacityControllerComponent>()?.opacity ?: 0f
        setTransform(bluePool, P3(x(blue), center.y - 0.02f, center.z + 0.002f), Quat.identity(), 1f + 0.20f * blueHover)
        setTransform(redPool, P3(x(red), center.y - 0.02f, center.z + 0.002f), Quat.identity(), 1f + 0.20f * redHover)
        bluePool.opacity(glow * op(blue))
        redPool.opacity(glow * op(red))
    }

    /** 按飞行进度（0 在按钮处，1 到位）放一颗药丸：向前拱起的弧线，先小后大，绕长轴转、转速渐停。 */
    private fun place(pill: Entity, side: Float, target: P3, flight: Float, hover: Float, returning: Boolean = false) {
        val p = flight.coerceIn(0f, 1f)
        val phaseOffset = if (side < 0) 0f else 1.7f
        val s = hoverScale(hover)
        val liftZ = hoverLift(hover)
        if (reduceMotion) {
            setTransform(pill, target, rest(side), s)
            pill.opacity(p)
            return
        }
        val e = if (returning) p * p * p else 1f - (1f - p).pow(3)
        val control = P3(start.x + (target.x - start.x) * 0.35f, target.y + 0.05f, target.z + 0.08f)
        val a = lerp(start, control, e); val b = lerp(control, target, e)
        val pos = lerp(a, b, e) + bob(phaseOffset) * e + P3(0f, 0f, liftZ)
        val spin = 3f * PI.toFloat() * side * (1f - (1f - p).pow(3))
        val rot = rest(side).times(Quat(Vector3(1f, 0f, 0f), spin - 3f * PI.toFloat() * side))
        setTransform(pill, pos, rot, (0.2f + 0.8f * backOut(p)) * s)
        pill.opacity(min(1f, p / 0.15f))
    }

    private fun hoverScale(hover: Float): Float = 1f + (if (reduceMotion) 0.06f else 0.16f) * hover
    private fun hoverLift(hover: Float): Float = if (reduceMotion) 0f else 0.018f * hover

    /** 静置时的姿态：像摊在掌心，略朝用户倾、左右对称地相向转一点。 */
    private fun rest(side: Float): Quat =
        Quat(Vector3(0f, 1f, 0f), -0.22f * side)
            .times(Quat(Vector3(0f, 0f, 1f), 0.1f * side))
            .times(Quat(Vector3(1f, 0f, 0f), -0.55f))

    /** 呼吸式浮动：约 3 mm、4 秒一周。 */
    private fun bob(phase: Float) = if (reduceMotion) P3.ZERO else P3(0f, 0.003f * sin(clock * 2f * PI.toFloat() / 4f + phase), 0f)

    private fun setTransform(e: Entity, p: P3, q: Quat, s: Float) {
        val t = e.components.get<TransformComponent>() ?: TransformComponent().also { e.components.set(it) }
        t.position = Vector3(p.x, p.y, p.z)
        t.quaternion = q
        t.scaleVector = Vector3(s, s, s)
    }

    private fun Entity.opacity(v: Float) {
        val o = v.coerceIn(0f, 1f)
        components.get<OpacityControllerComponent>()?.opacity = o
        // 完全透明时直接不画
        enabled = o > 0.01f
    }

    private fun lerp(a: P3, b: P3, t: Float) = a + (b - a) * t
    private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    /** 到位时略微「过头」再回来，有重量感。 */
    private fun backOut(t: Float): Float { val c = 1.4f; val x = t - 1; return 1 + (c + 1) * x * x * x + c * x * x }
}

/**
 * 电影里那种椭圆软胶囊：单层、轻微半透明、带一点同色自发光（同 AVP `PillModel`）。
 * 网格自己生成（超椭球，长轴沿 x），面数高，边缘平滑；两端的退化三角形去掉（SDK 对退化三角形零容忍）。
 */
private object PillModel {
    /** 长 8 cm、宽 3.6 cm、厚 2.8 cm。 */
    private val SIZE = P3(0.08f, 0.036f, 0.028f)
    /** 每次演出新建（不缓存：窗口里的 SpatialView 销毁时会把网格一起释放）。 */
    fun mesh(): MeshResource = superEllipsoid(SIZE * 0.5f, 0.82f, 48, 64)

    fun material(color: Color4): PhysicallyBasedMaterial = PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(color)
        setRoughness(0.12f)
        setMetallic(0f)
        setEmissiveColor(Color4(color.red * 0.35f, color.green * 0.35f, color.blue * 0.35f, 1f))
        setOpacity(0.9f)
        // 不写深度：淡出中的药丸若写深度，会把身后（加法混合的）光挡成一块黑影（模拟器截图）
        setDepthWrite(false)
    }

    /** 光池材质：径向渐变（中心有色、边缘黑），加法混合，黑的部分等于没有。 */
    fun poolMaterial(color: Color): UnlitMaterial {
        val size = 128
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(android.graphics.Color.BLACK)
        val argb = color.toArgb()
        fun scaled(k: Float) = android.graphics.Color.rgb(
            (android.graphics.Color.red(argb) * k).toInt(), (android.graphics.Color.green(argb) * k).toInt(), (android.graphics.Color.blue(argb) * k).toInt(),
        )
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(
                size / 2f, size / 2f, size / 2f,
                intArrayOf(scaled(0.42f), scaled(0.12f), android.graphics.Color.BLACK), floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        return UnlitMaterial.create(BlendingMode.ADD).apply {
            setBaseColorTexture(com.pico.spatial.core.ecs.resource.TextureResource(bmp))
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setApplyToneMapping(false)
        }
    }

    private fun superEllipsoid(r: P3, e: Float, rings: Int, segments: Int): MeshResource {
        fun spe(c: Float, p: Float): Float = if (c == 0f) 0f else (if (c < 0) -1f else 1f) * abs(c).pow(p)
        val positions = ArrayList<Vector3>()
        val normals = ArrayList<Vector3>()
        val pts = ArrayList<P3>()
        for (i in 0..rings) {
            val u = i.toFloat() / rings * PI.toFloat()
            val cu = -cos(u); val su = sin(u)
            for (j in 0..segments) {
                val v = j.toFloat() / segments * 2f * PI.toFloat()
                val cv = cos(v); val sv = sin(v)
                val p = P3(r.x * spe(cu, e), r.y * spe(su, e) * cv, r.z * spe(su, e) * sv)
                pts += p
                positions += Vector3(p.x, p.y, p.z)
                val n = P3(spe(cu, 2 - e) / r.x, spe(su, 2 - e) * cv / r.y, spe(su, 2 - e) * sv / r.z)
                val nn = if (n.length() > 0) n.normalized() else P3(if (cu < 0) -1f else 1f, 0f, 0f)
                normals += Vector3(nn.x, nn.y, nn.z)
            }
        }
        val indices = ArrayList<Int>()
        val row = segments + 1
        for (i in 0 until rings) for (j in 0 until segments) {
            val a = i * row + j; val b = (i + 1) * row + j; val c = (i + 1) * row + j + 1; val d = i * row + j + 1
            for (tri in arrayOf(intArrayOf(a, b, c), intArrayOf(a, c, d))) {
                val p0 = pts[tri[0]]; val p1 = pts[tri[1]]; val p2 = pts[tri[2]]
                val face = (p1 - p0).cross(p2 - p0)
                if (face.length() < 1e-9f) continue
                // 凸体：面法线应朝外（与重心同向），否则翻转绕序
                if (face.dot(p0 + p1 + p2) < 0) { indices += tri[0]; indices += tri[2]; indices += tri[1] } else tri.forEach { indices += it }
            }
        }
        val model = MeshModel(positions = positions, triangleIndices = indices, normals = normals)
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model = model, name = "matrix.pill")
    }
}

internal enum class PillSide { Blue, Red }

/** 按与 [PillHit] 一致的居中 `82%` 纵向命中带，将舞台坐标映射为左蓝 / 右红药丸悬停侧。 */
internal fun resolvePillHoverSide(x: Float, y: Float, width: Int, height: Int, enabled: Boolean): PillSide? {
    if (!enabled || width <= 0 || height <= 0 || !x.isFinite() || !y.isFinite()) return null
    if (x < 0f || x > width.toFloat()) return null
    val top = height * 0.09f
    val bottom = height * 0.91f
    if (y < top || y > bottom) return null
    return if (x < width * 0.5f) PillSide.Blue else PillSide.Red
}

/** 每帧推进药丸悬停强度（`0..1`），常规模式指数阻尼平滑过渡，减弱动态效果时直接切换。 */
internal fun stepPillHover(current: Float, active: Boolean, dt: Float, reduceMotion: Boolean): Float {
    val target = if (active) 1f else 0f
    if (reduceMotion) return target
    val clampedDt = dt.coerceIn(0f, 0.05f)
    val k = 1f - exp(-14f * clampedDt)
    val next = current + (target - current) * k
    return if (abs(next - target) < 0.001f) target else next.coerceIn(0f, 1f)
}
