package com.fuan.notes.core.ai

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// 窗口级引路光（PICO 笔记页 & 画布页共用）：「四重微型星仪 · 主次协奏」纯逻辑编舞、配色与二阶弹簧物理引擎。
// 四枚异形刚体：语音（正圆球）、大模型（切角八面菱晶）、决策与读取（观测圆环）、执笔与工具（倒角立方体）。
// 全程严格等比缩放不变形，采用「钛银待命 × 单/双主角矿石釉色」配色；零 Android / PICO SDK 依赖。

/** 四个几何元件各自对应的 AI 职能角色。 */
enum class GuideElementRole(val index: Int) {
    /** 声 · 语音模型（正圆球）。 */
    SPEECH(0),
    /** 思 · 大语言模型（切角八面菱晶）。 */
    LLM(1),
    /** 鉴 · 决策与读取（观测圆环）。 */
    JUDGE_READ(2),
    /** 执 · 书写与工具（倒角立方体）。 */
    TOOL_WRITE(3),
}

object WindowGuideOrbTuning {
    const val ORB_COUNT = 4
    /** 基准半径（米）：6.0 mm，主角 1.15–1.25× 约 1.38–1.50 cm 直径，待命 ~0.52× 约 0.62 cm。 */
    const val BASE_RADIUS = 0.0060f
    /** 防止零缩放导致奇异矩阵或法线 NaN 的最小渲染缩放（米）。 */
    const val MIN_RENDER_SCALE = 0.0005f
    /** 包络缩放低于此阈值时直接隐藏实体。 */
    const val VISIBLE_THRESHOLD = 0.025f
    /** 二阶位置弹簧固有角频率（rad/s）与阻尼比（微欠阻尼磁吸手感）。 */
    const val POS_OMEGA = 13.5f
    const val POS_ZETA = 0.78f
    /** 二阶尺度弹簧固有角频率与阻尼比。 */
    const val SCALE_OMEGA = 15.0f
    const val SCALE_ZETA = 0.82f
    /** 二阶弹簧最大积分步长（秒），避免长帧发散。 */
    const val MAX_SPRING_SUBSTEP = 1.0 / 60.0
    /** 朝向的一阶平滑时间常数（秒）。 */
    const val ROT_TAU = 0.085
    /** 颜色与 PBR 材质参数的一阶平滑时间常数（秒）。 */
    const val MAT_TAU = 0.14
    /** holder 前凸 3.2 cm，局部 Z 不得低于 -1.8 cm，避免穿入主窗平面。 */
    const val MIN_Z = -0.018f
}

/** 单位四元数（纯逻辑数学表达，界面层直接转为 SDK `Quat`）。 */
data class GuideOrbQuat(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(o: GuideOrbQuat): GuideOrbQuat {
        val rx = w * o.x + x * o.w + y * o.z - z * o.y
        val ry = w * o.y - x * o.z + y * o.w + z * o.x
        val rz = w * o.z + x * o.y - y * o.x + z * o.w
        val rw = w * o.w - x * o.x - y * o.y - z * o.z
        val len = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
        if (len < 1e-6f) return IDENTITY
        val inv = 1f / len
        return GuideOrbQuat(rx * inv, ry * inv, rz * inv, rw * inv)
    }

    companion object {
        val IDENTITY = GuideOrbQuat(0f, 0f, 0f, 1f)

        /** 按单位旋转轴 [axis] 与弧度角 [angleRad] 构造四元数。 */
        fun fromAxisAngle(axis: GuideVec, angleRad: Float): GuideOrbQuat {
            val n = axis.normalized(GuideVec.UP)
            val half = angleRad * 0.5f
            val s = sin(half)
            val c = cos(half)
            val q = GuideOrbQuat(n.x * s, n.y * s, n.z * s, c)
            val len = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
            return if (len < 1e-6f) IDENTITY else GuideOrbQuat(q.x / len, q.y / len, q.z / len, q.w / len)
        }

        /** 计算把单位向量 [from] 旋到 [to] 的最短弧四元数。 */
        fun fromUnitVectors(from: GuideVec, to: GuideVec): GuideOrbQuat {
            val a = from.normalized(GuideVec(1f, 0f, 0f))
            val b = to.normalized(a)
            val d = a.x * b.x + a.y * b.y + a.z * b.z
            if (d > 0.9999f) return IDENTITY
            if (d < -0.9999f) {
                var axis = GuideVec(0f, -a.z, a.y)
                if (axis.length < 1e-4f) axis = GuideVec(a.z, 0f, -a.x)
                val n = axis.normalized(GuideVec.UP)
                return GuideOrbQuat(n.x, n.y, n.z, 0f)
            }
            val cx = a.y * b.z - a.z * b.y
            val cy = a.z * b.x - a.x * b.z
            val cz = a.x * b.y - a.y * b.x
            val cw = 1f + d
            val len = sqrt(cx * cx + cy * cy + cz * cz + cw * cw)
            if (len < 1e-6f) return IDENTITY
            val inv = 1f / len
            return GuideOrbQuat(cx * inv, cy * inv, cz * inv, cw * inv)
        }

        /** 最短路径归一化线性插值（NLERP）。 */
        fun nlerp(a: GuideOrbQuat, b: GuideOrbQuat, t: Float): GuideOrbQuat {
            val k = t.coerceIn(0f, 1f)
            val d = a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w
            val sign = if (d < 0f) -1f else 1f
            val rx = a.x + (b.x * sign - a.x) * k
            val ry = a.y + (b.y * sign - a.y) * k
            val rz = a.z + (b.z * sign - a.z) * k
            val rw = a.w + (b.w * sign - a.w) * k
            val len = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
            if (len < 1e-6f) return IDENTITY
            val inv = 1f / len
            return GuideOrbQuat(rx * inv, ry * inv, rz * inv, rw * inv)
        }
    }
}

/** 单枚星仪元件在一帧里的渲染姿态（严格等比 `scale`，颜色为线性 RGB）。 */
data class GuideOrbPose(
    val role: GuideElementRole,
    val position: GuideVec,
    val rotation: GuideOrbQuat,
    val scale: GuideVec,
    val color: GuideVec,
    val emissive: Float,
    val roughness: Float,
    val metallic: Float,
    val visible: Boolean,
)

/**
 * 「钛银待命 × 矿石釉色主角」三外观共用配色与 PBR 材质表（全部线性 RGB）。
 * 均采用中间明度与低饱和矿石色调（避开纯白纯黑与高饱和糖果色），配合局部影棚双点光塑造明暗立体感。
 */
object WindowGuideOrbPalette {
    /** 待命件统一色：哑光雾钛银。 */
    val STANDBY_COLOR: GuideVec = GuideLightPalette.linear(0x7E8796)
    /** 完成汇聚：暖星白金。 */
    val DONE_GOLD: GuideVec = GuideLightPalette.linear(0xE2C892)
    /** 没找到 / 没听清：雾灰蓝。 */
    val MUTE_SLATE: GuideVec = GuideLightPalette.linear(0x6E7B8F)
    /** 出错 / 步数上限：沉稳暗琥珀。 */
    val WARN_AMBER: GuideVec = GuideLightPalette.linear(0xB57845)

    private val ROLE_GLAZES: List<GuideVec> = listOf(
        GuideLightPalette.linear(0x3E9BA8), // 声：青瓷蓝绿
        GuideLightPalette.linear(0x5572C9), // 思：星靛蓝
        GuideLightPalette.linear(0xC69749), // 鉴：仪器香槟金
        GuideLightPalette.linear(0xC26B7A), // 执：暖陶玫瑰
    )

    const val STANDBY_ROUGHNESS = 0.42f
    const val STANDBY_METALLIC = 0.35f
    const val STANDBY_EMISSIVE = 0.035f

    const val ACTIVE_ROUGHNESS = 0.22f
    const val ACTIVE_METALLIC = 0.12f
    const val ACTIVE_EMISSIVE = 0.19f

    data class MaterialTarget(
        val color: GuideVec,
        val emissive: Float,
        val roughness: Float,
        val metallic: Float,
    )

    fun roleColor(role: GuideElementRole): GuideVec = ROLE_GLAZES[role.index]

    fun chord(phase: AgentPhase): List<GuideVec> {
        val acts = activationsFor(phase)
        return GuideElementRole.entries.map { role ->
            materialFor(phase, role, acts[role.index], 0f).color
        }
    }

    internal fun materialFor(
        phase: AgentPhase,
        role: GuideElementRole,
        activation: Float,
        extraEmissive: Float,
    ): MaterialTarget {
        val a = activation.coerceIn(0f, 1f)
        val extra = extraEmissive.coerceIn(0f, 0.28f)
        return when (phase) {
            AgentPhase.DONE -> {
                val base = mixVec(roleColor(role), DONE_GOLD, 0.75f)
                MaterialTarget(
                    color = base,
                    emissive = (0.24f + extra).coerceAtMost(0.48f),
                    roughness = 0.20f,
                    metallic = 0.18f,
                )
            }
            AgentPhase.NOT_FOUND, AgentPhase.DID_NOT_HEAR -> MaterialTarget(
                color = mixVec(STANDBY_COLOR, MUTE_SLATE, 0.85f),
                emissive = (0.08f + extra * 0.3f).coerceAtMost(0.20f),
                roughness = 0.44f,
                metallic = 0.22f,
            )
            AgentPhase.FAILED, AgentPhase.STEP_LIMIT -> MaterialTarget(
                color = mixVec(STANDBY_COLOR, WARN_AMBER, 0.85f),
                emissive = (0.11f + extra * 0.3f).coerceAtMost(0.24f),
                roughness = 0.40f,
                metallic = 0.22f,
            )
            else -> MaterialTarget(
                color = mixVec(STANDBY_COLOR, roleColor(role), a),
                emissive = (STANDBY_EMISSIVE + (ACTIVE_EMISSIVE - STANDBY_EMISSIVE) * a + extra).coerceAtMost(0.48f),
                roughness = STANDBY_ROUGHNESS + (ACTIVE_ROUGHNESS - STANDBY_ROUGHNESS) * a,
                metallic = STANDBY_METALLIC + (ACTIVE_METALLIC - STANDBY_METALLIC) * a,
            )
        }
    }

    internal fun activationsFor(phase: AgentPhase): FloatArray = when (phase) {
        AgentPhase.LISTENING -> floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f)
        AgentPhase.UNDERSTANDING -> floatArrayOf(0.0f, 1.0f, 0.0f, 0.0f)
        AgentPhase.SEARCHING -> floatArrayOf(0.0f, 0.52f, 1.0f, 0.0f)
        AgentPhase.READING -> floatArrayOf(0.0f, 0.60f, 1.0f, 0.0f)
        AgentPhase.WRITING -> floatArrayOf(0.0f, 0.55f, 0.0f, 1.0f)
        AgentPhase.ORGANIZING -> floatArrayOf(0.15f, 0.35f, 0.55f, 1.0f)
        AgentPhase.MOVING -> floatArrayOf(0.35f, 0.35f, 0.35f, 1.0f)
        AgentPhase.TAGGING -> floatArrayOf(0.15f, 0.15f, 0.15f, 1.0f)
        AgentPhase.DONE -> floatArrayOf(1.0f, 1.0f, 1.0f, 1.0f)
        else -> floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f)
    }

    private fun mixVec(a: GuideVec, b: GuideVec, t: Float): GuideVec {
        val k = t.coerceIn(0f, 1f)
        return GuideVec(
            a.x + (b.x - a.x) * k,
            a.y + (b.y - a.y) * k,
            a.z + (b.z - a.z) * k,
        )
    }
}

/** 4 枚异形星仪的二阶弹簧阻尼状态机与主次协奏编舞器。 */
class WindowGuideOrbAnimator {
    private data class Target(
        val position: GuideVec,
        val rotation: GuideOrbQuat,
        val scale: Float,
        val envelope: Float,
        val activation: Float,
        val extraEmissive: Float,
    )

    private class ElementState {
        var initialized = false
        var position = GuideVec.ZERO
        var posVel = GuideVec.ZERO
        var uniformScale = 1f
        var scaleVel = 0f
        var rotation = GuideOrbQuat.IDENTITY
        var color = WindowGuideOrbPalette.STANDBY_COLOR
        var emissive = WindowGuideOrbPalette.STANDBY_EMISSIVE
        var roughness = WindowGuideOrbPalette.STANDBY_ROUGHNESS
        var metallic = WindowGuideOrbPalette.STANDBY_METALLIC
    }

    private val states = Array(WindowGuideOrbTuning.ORB_COUNT) { ElementState() }
    private var lastVisibleMaterials: List<WindowGuideOrbPalette.MaterialTarget> =
        GuideElementRole.entries.map { role ->
            WindowGuideOrbPalette.materialFor(AgentPhase.LISTENING, role, if (role == GuideElementRole.SPEECH) 1f else 0f, 0f)
        }

    fun reset() {
        for (s in states) s.initialized = false
        lastVisibleMaterials = GuideElementRole.entries.map { role ->
            WindowGuideOrbPalette.materialFor(AgentPhase.LISTENING, role, if (role == GuideElementRole.SPEECH) 1f else 0f, 0f)
        }
    }

    fun step(
        dt: Double,
        machine: GuideLightMachine,
        now: Double,
        reach: GuideVec?,
        reduceMotion: Boolean,
    ): List<GuideOrbPose> {
        val form = machine.form
        if (form == GuideLightForm.HIDDEN) {
            for (s in states) s.initialized = false
            return GuideElementRole.entries.map { role ->
                val mat = lastVisibleMaterials[role.index]
                GuideOrbPose(
                    role = role,
                    position = GuideVec.ZERO,
                    rotation = GuideOrbQuat.IDENTITY,
                    scale = GuideVec(
                        WindowGuideOrbTuning.MIN_RENDER_SCALE,
                        WindowGuideOrbTuning.MIN_RENDER_SCALE,
                        WindowGuideOrbTuning.MIN_RENDER_SCALE,
                    ),
                    color = mat.color,
                    emissive = 0f,
                    roughness = mat.roughness,
                    metallic = mat.metallic,
                    visible = false,
                )
            }
        }

        val clampedDt = dt.coerceIn(0.0, 0.1)
        val rotK = if (reduceMotion) 1f else (1.0 - exp(-clampedDt / WindowGuideOrbTuning.ROT_TAU)).toFloat().coerceIn(0f, 1f)
        val matK = if (reduceMotion) 1f else (1.0 - exp(-clampedDt / WindowGuideOrbTuning.MAT_TAU)).toFloat().coerceIn(0f, 1f)

        val appearT = (now - machine.appearStart).coerceAtLeast(0.0)
        val t = (now - machine.formStart).coerceAtLeast(0.0)
        val spin = if (reduceMotion) 0.0 else 1.0
        val targets = computeTargets(
            form = form,
            t = t,
            appearT = appearT,
            spin = spin,
            machine = machine,
            reach = reach,
            reduceMotion = reduceMotion,
        )

        val currentMats = if (form == GuideLightForm.FADE) {
            lastVisibleMaterials
        } else {
            GuideElementRole.entries.map { role ->
                val tgt = targets[role.index]
                WindowGuideOrbPalette.materialFor(machine.phase, role, tgt.activation, tgt.extraEmissive)
            }.also { lastVisibleMaterials = it }
        }

        return GuideElementRole.entries.map { role ->
            val i = role.index
            val tgt = targets[i]
            val mat = currentMats[i]
            val st = states[i]

            if (!st.initialized) {
                st.initialized = true
                st.position = if (reduceMotion) tgt.position else tgt.position * 0.45f
                st.posVel = GuideVec.ZERO
                st.uniformScale = if (reduceMotion) tgt.scale else tgt.scale * 0.35f
                st.scaleVel = 0f
                st.rotation = tgt.rotation
                st.color = mat.color
                st.emissive = mat.emissive
                st.roughness = mat.roughness
                st.metallic = mat.metallic
            } else if (reduceMotion) {
                st.position = tgt.position
                st.posVel = GuideVec.ZERO
                st.uniformScale = tgt.scale
                st.scaleVel = 0f
                st.rotation = tgt.rotation
                st.color = mat.color
                st.emissive = mat.emissive
                st.roughness = mat.roughness
                st.metallic = mat.metallic
            } else {
                integrateSpring(st, tgt.position, tgt.scale, clampedDt)
                st.rotation = GuideOrbQuat.nlerp(st.rotation, tgt.rotation, rotK)
                st.color = lerp(st.color, mat.color, matK)
                st.emissive = st.emissive + (mat.emissive - st.emissive) * matK
                st.roughness = st.roughness + (mat.roughness - st.roughness) * matK
                st.metallic = st.metallic + (mat.metallic - st.metallic) * matK
            }

            val env = tgt.envelope.coerceIn(0f, 1.3f)
            val visible = env > WindowGuideOrbTuning.VISIBLE_THRESHOLD
            val radius = max(
                WindowGuideOrbTuning.BASE_RADIUS * st.uniformScale.coerceAtLeast(0.05f) * env,
                WindowGuideOrbTuning.MIN_RENDER_SCALE,
            )
            val safePos = GuideVec(
                safeFinite(st.position.x),
                safeFinite(st.position.y),
                safeFinite(st.position.z).coerceAtLeast(WindowGuideOrbTuning.MIN_Z),
            )
            GuideOrbPose(
                role = role,
                position = safePos,
                rotation = st.rotation,
                scale = GuideVec(radius, radius, radius),
                color = GuideVec(
                    st.color.x.coerceIn(0f, 1f),
                    st.color.y.coerceIn(0f, 1f),
                    st.color.z.coerceIn(0f, 1f),
                ),
                emissive = st.emissive.coerceIn(0f, 0.55f),
                roughness = st.roughness.coerceIn(0.08f, 0.85f),
                metallic = st.metallic.coerceIn(0f, 0.85f),
                visible = visible,
            )
        }
    }

    private fun integrateSpring(st: ElementState, targetPos: GuideVec, targetScale: Float, totalDt: Double) {
        if (totalDt <= 0.0) return
        val steps = ceil(totalDt / WindowGuideOrbTuning.MAX_SPRING_SUBSTEP).toInt().coerceAtLeast(1)
        val h = (totalDt / steps).toFloat()
        val kPos = WindowGuideOrbTuning.POS_OMEGA * WindowGuideOrbTuning.POS_OMEGA
        val cPos = 2f * WindowGuideOrbTuning.POS_ZETA * WindowGuideOrbTuning.POS_OMEGA
        val kScale = WindowGuideOrbTuning.SCALE_OMEGA * WindowGuideOrbTuning.SCALE_OMEGA
        val cScale = 2f * WindowGuideOrbTuning.SCALE_ZETA * WindowGuideOrbTuning.SCALE_OMEGA
        repeat(steps) {
            val ax = (targetPos.x - st.position.x) * kPos - st.posVel.x * cPos
            val ay = (targetPos.y - st.position.y) * kPos - st.posVel.y * cPos
            val az = (targetPos.z - st.position.z) * kPos - st.posVel.z * cPos
            st.posVel = GuideVec(st.posVel.x + ax * h, st.posVel.y + ay * h, st.posVel.z + az * h)
            st.position = st.position + st.posVel * h

            val as_ = (targetScale - st.uniformScale) * kScale - st.scaleVel * cScale
            st.scaleVel += as_ * h
            st.uniformScale = (st.uniformScale + st.scaleVel * h).coerceAtLeast(0.05f)
        }
    }

    private fun computeTargets(
        form: GuideLightForm,
        t: Double,
        appearT: Double,
        spin: Double,
        machine: GuideLightMachine,
        reach: GuideVec?,
        reduceMotion: Boolean,
    ): List<Target> {
        val reachDir = normalizeWindowReach(reach)
        val acts = WindowGuideOrbPalette.activationsFor(machine.phase)

        return GuideElementRole.entries.map { role ->
            val i = role.index
            val appearProgress = ((appearT - i * 0.032) / 0.22).coerceIn(0.0, 1.0)
            val appearEnv = if (reduceMotion) smooth(appearProgress) else backOut(appearProgress)
            val act = acts[i]

            when (form) {
                GuideLightForm.HIDDEN -> Target(GuideVec.ZERO, GuideOrbQuat.IDENTITY, 0.5f, 0f, 0f, 0f)

                GuideLightForm.BREATHE -> {
                    val audio = machine.audio.toFloat()
                    val settle = machine.listeningSettle
                    if (role == GuideElementRole.SPEECH) {
                        val idleWave = if (reduceMotion) 0f else sin(t * 2.2).toFloat()
                        val bob = 0.0014f * idleWave
                        val scale = 1.08f + 0.22f * audio * (1f - 0.75f * settle) + 0.025f * idleWave
                        Target(
                            position = GuideVec(0f, bob, 0.008f),
                            rotation = GuideOrbQuat.IDENTITY,
                            scale = scale.coerceIn(0.95f, 1.34f),
                            envelope = appearEnv,
                            activation = 1f,
                            extraEmissive = 0.10f * audio,
                        )
                    } else {
                        val basePos = when (role) {
                            GuideElementRole.LLM -> GuideVec(-0.021f, -0.002f, -0.002f)
                            GuideElementRole.JUDGE_READ -> GuideVec(0.021f, -0.002f, -0.002f)
                            else -> GuideVec(0f, 0.015f, -0.008f)
                        }
                        val contract = 1f - 0.35f * settle
                        val dir = basePos.normalized(GuideVec.UP)
                        val wavePhase = if (reduceMotion) 0.7f else (0.75f + 0.25f * sin(t * 5.2 + i * 1.3).toFloat())
                        val acousticPush = dir * (audio * (1f - 0.8f * settle) * 0.0065f * wavePhase)
                        val floatY = if (reduceMotion) 0f else 0.0012f * sin(t * 1.9 + i * 1.4).toFloat()
                        val pos = basePos * contract + acousticPush + GuideVec(0f, floatY, 0f)
                        val rot = rotX(0.32 * i) * rotY(spin * t * 0.55 + i * 0.8)
                        val s = 0.56f * (1f - 0.12f * settle) + 0.03f * audio
                        Target(pos, rot, s, appearEnv, 0f, 0.02f * audio)
                    }
                }

                GuideLightForm.SWIRL -> {
                    if (role == GuideElementRole.LLM) {
                        val pos = GuideVec(0f, if (reduceMotion) 0f else 0.0012f * sin(t * 2.1).toFloat(), 0.006f)
                        val rot = rotX(24.0 * PI / 180.0) * rotY(spin * t * 1.75)
                        val glowPulse = if (reduceMotion) 0f else 0.03f * (0.5f + 0.5f * sin(t * 2.5).toFloat())
                        Target(pos, rot, 1.18f, appearEnv, 1f, glowPulse)
                    } else {
                        val slot = when (role) {
                            GuideElementRole.SPEECH -> 0
                            GuideElementRole.JUDGE_READ -> 1
                            else -> 2
                        }
                        val ang = spin * t * 1.45 + slot * (2.0 * PI / 3.0)
                        val tilt = 30.0 * PI / 180.0
                        val precess = spin * t * 0.45
                        val r = 0.024f
                        val local = GuideVec((r * cos(ang)).toFloat(), (r * sin(ang)).toFloat(), 0f)
                        val pos = rotateVecY(rotateVecX(local, tilt), precess)
                        val rot = rotX(0.35 + slot * 0.4) * rotY(spin * t * 0.9 + slot)
                        Target(pos, rot, 0.56f, appearEnv, 0f, 0f)
                    }
                }

                GuideLightForm.WAVE -> {
                    when (role) {
                        GuideElementRole.JUDGE_READ -> {
                            val sweep = spin * t * 2.4
                            val nod = if (reduceMotion) 0.0 else (14.0 * PI / 180.0) * sin(sweep * 0.8)
                            val rot = rotY(sweep) * rotX(74.0 * PI / 180.0 + nod) * rotZ(spin * t * 1.6)
                            Target(GuideVec(0f, 0f, 0.004f), rot, 1.24f, appearEnv, 1f, 0.04f)
                        }
                        GuideElementRole.LLM -> {
                            val rot = rotX(18.0 * PI / 180.0) * rotY(-spin * t * 1.9)
                            Target(GuideVec(0f, 0.001f, 0.002f), rot, 0.76f, appearEnv, 0.52f, 0f)
                        }
                        else -> {
                            val side = if (role == GuideElementRole.SPEECH) -1f else 1f
                            val sweepCos = if (reduceMotion) 0f else cos(t * 2.4 + (if (side < 0f) PI else 0.0)).toFloat()
                            val ping = max(0f, sweepCos)
                            val pos = GuideVec(side * 0.025f, -0.005f + 0.0015f * ping, -0.006f)
                            val rot = rotX(0.25) * rotY(spin * t * 0.7)
                            Target(pos, rot, 0.50f + 0.04f * ping, appearEnv, 0f, 0.08f * ping)
                        }
                    }
                }

                GuideLightForm.INHALE -> {
                    when (role) {
                        GuideElementRole.JUDGE_READ -> {
                            val focus = if (reduceMotion) 0f else sin(t * 2.2).toFloat()
                            val rot = rotX(12.0 * PI / 180.0) * rotZ(spin * t * 1.1)
                            Target(GuideVec(0f, 0f, 0.008f), rot, 1.22f + 0.05f * focus, appearEnv, 1f, 0.03f)
                        }
                        GuideElementRole.LLM -> {
                            val rot = rotX(16.0 * PI / 180.0) * rotY(spin * t * 1.25)
                            Target(GuideVec(0f, 0f, -0.003f), rot, 0.80f, appearEnv, 0.60f, 0f)
                        }
                        else -> {
                            val side = if (role == GuideElementRole.SPEECH) -1f else 1f
                            val pos = GuideVec(side * 0.024f, -0.006f, -0.010f)
                            val rot = rotY(spin * t * 0.55)
                            Target(pos, rot, 0.50f, appearEnv, 0f, 0f)
                        }
                    }
                }

                GuideLightForm.STRETCH -> {
                    when (role) {
                        GuideElementRole.TOOL_WRITE -> {
                            val period = 0.55
                            val moveTime = 0.24
                            val stepIndex = floor(t / period)
                            val local = t - stepIndex * period
                            val stepPhase = smooth(local / moveTime)
                            val stepAngle = if (reduceMotion) 0.35 else (stepIndex + stepPhase) * (PI / 2.0)
                            val impact = if (reduceMotion || local < moveTime) {
                                0f
                            } else {
                                exp(-((local - moveTime) / 0.08)).toFloat()
                            }
                            val rot = rotX(30.0 * PI / 180.0) * rotZ(22.0 * PI / 180.0) * rotY(stepAngle)
                            Target(
                                position = GuideVec(0f, 0f, 0.007f),
                                rotation = rot,
                                scale = 1.15f + 0.08f * impact,
                                envelope = appearEnv,
                                activation = 1f,
                                extraEmissive = 0.07f * impact,
                            )
                        }
                        GuideElementRole.LLM -> {
                            val rot = rotX(20.0 * PI / 180.0) * rotY(spin * t * 1.45)
                            Target(GuideVec(-0.019f, 0.007f, -0.003f), rot, 0.78f, appearEnv, 0.55f, 0f)
                        }
                        GuideElementRole.SPEECH -> {
                            Target(GuideVec(0.022f, -0.005f, -0.008f), GuideOrbQuat.IDENTITY, 0.52f, appearEnv, 0f, 0f)
                        }
                        GuideElementRole.JUDGE_READ -> {
                            val rot = rotX(0.45) * rotY(spin * t * 0.65)
                            Target(GuideVec(0.014f, 0.012f, -0.011f), rot, 0.52f, appearEnv, 0f, 0f)
                        }
                    }
                }

                GuideLightForm.STRANDS -> {
                    val x = (i - 1.5f) * 0.0175f
                    val cycle = 1.25
                    val shifted = t - i * 0.22 + cycle * 4.0
                    val localPhase = (shifted % cycle) / 0.46
                    val inspect = if (reduceMotion || localPhase > 1.0) 0f else sin(PI * localPhase).toFloat()
                    val stepTurn = if (reduceMotion) 0.0 else floor(shifted / cycle) * (PI / 2.0) + smooth(localPhase.coerceIn(0.0, 1.0)) * (PI / 2.0)
                    val baseScale = when (role) {
                        GuideElementRole.TOOL_WRITE -> 1.04f
                        GuideElementRole.JUDGE_READ -> 0.86f
                        GuideElementRole.LLM -> 0.78f
                        GuideElementRole.SPEECH -> 0.68f
                    }
                    val z = -0.002f + (1f - abs(i - 1.5f) / 1.5f) * 0.009f + 0.003f * inspect
                    val rot = if (role == GuideElementRole.SPEECH) {
                        GuideOrbQuat.IDENTITY
                    } else {
                        rotX(18.0 * PI / 180.0) * rotY(stepTurn)
                    }
                    Target(
                        position = GuideVec(x, 0.0065f * inspect, z),
                        rotation = rot,
                        scale = baseScale + 0.08f * inspect,
                        envelope = appearEnv,
                        activation = act,
                        extraEmissive = 0.07f * inspect,
                    )
                }

                GuideLightForm.REACH -> {
                    val perp = GuideVec(-reachDir.y, reachDir.x, 0f).normalized(GuideVec(1f, 0f, 0f))
                    val relay = if (reduceMotion) 0f else sin(t * 4.0 - i * 0.8).toFloat()
                    val order = when (role) {
                        GuideElementRole.TOOL_WRITE -> 0
                        GuideElementRole.LLM -> 1
                        GuideElementRole.JUDGE_READ -> 2
                        GuideElementRole.SPEECH -> 3
                    }
                    val dist = (1.5f - order) * 0.0115f + (if (reduceMotion) 0f else 0.003f * relay)
                    val lat = when (order) {
                        0 -> 0f
                        1 -> -0.0055f
                        2 -> 0.0055f
                        else -> 0f
                    }
                    val z = 0.007f - order * 0.0045f
                    val pos = reachDir * dist + perp * lat + GuideVec(0f, 0f, z)
                    val s = when (order) {
                        0 -> 1.05f
                        1 -> 0.68f
                        2 -> 0.58f
                        else -> 0.50f
                    }
                    val q = if (role == GuideElementRole.SPEECH) {
                        GuideOrbQuat.IDENTITY
                    } else {
                        GuideOrbQuat.fromUnitVectors(GuideVec(0f, 1f, 0f), reachDir) * rotY(spin * t * 1.1)
                    }
                    Target(pos, q, s + 0.04f * max(0f, relay), appearEnv, act, 0.04f * max(0f, relay))
                }

                GuideLightForm.FLASH -> {
                    val p = (t / 0.42).coerceIn(0.0, 1.0)
                    val pulse = if (reduceMotion) 0f else sin(PI * p).toFloat()
                    if (role == GuideElementRole.TOOL_WRITE) {
                        val flip = if (reduceMotion) 0.0 else smooth(p) * PI
                        val rot = rotX(18.0 * PI / 180.0) * rotY(flip)
                        Target(GuideVec(0f, 0f, 0.008f), rot, 1.06f + 0.22f * pulse, appearEnv, 1f, 0.24f * pulse)
                    } else {
                        val arc = when (role) {
                            GuideElementRole.SPEECH -> GuideVec(-0.020f, -0.005f, -0.005f)
                            GuideElementRole.LLM -> GuideVec(0f, 0.013f, -0.008f)
                            else -> GuideVec(0.020f, -0.005f, -0.005f)
                        }
                        Target(arc * (1f + 0.12f * pulse), rotY(spin * t * 0.7), 0.54f, appearEnv, 0.15f, 0.05f * pulse)
                    }
                }

                GuideLightForm.FINISH -> {
                    val gatherIn = GuideLightTuning.GATHER_IN
                    val sendOut = GuideLightTuning.SEND_OUT
                    val tetra = arrayOf(
                        GuideVec(-0.0042f, 0.0042f, 0.0042f),
                        GuideVec(0.0042f, 0.0042f, -0.0042f),
                        GuideVec(-0.0042f, -0.0042f, -0.0042f),
                        GuideVec(0.0042f, -0.0042f, 0.0042f),
                    )
                    if (t < gatherIn) {
                        val k = smooth(t / gatherIn)
                        val flash = if (reduceMotion) 0f else sin(PI * t / gatherIn).toFloat()
                        val pos = tetra[i] * (1.8f - 1.0f * k)
                        val rot = rotX(20.0 * PI / 180.0) * rotY(spin * (k * 2.0 + i * 0.5))
                        Target(pos, rot, 0.95f - 0.19f * k, appearEnv, 1f, 0.22f * flash)
                    } else {
                        val rawP = (t - gatherIn) / sendOut
                        val stagger = if (reduceMotion) 0.0 else i * 0.045
                        val localSpan = (1.0 - 3.0 * 0.045).coerceAtLeast(0.5)
                        val pi = ((rawP - stagger) / localSpan).coerceIn(0.0, 1.0)
                        val env = min(appearEnv, 1f - smooth(pi))
                        val travel = if (reduceMotion) 0f else 0.082f * (1f - (1f - pi.toFloat()) * (1f - pi.toFloat()))
                        val pos = tetra[i] * (0.8f - 0.4f * pi.toFloat()) + reachDir * travel
                        val q = GuideOrbQuat.fromUnitVectors(GuideVec(0f, 1f, 0f), reachDir)
                        Target(pos, q, 0.76f, env, 1f, 0.14f * (1f - pi.toFloat()))
                    }
                }

                GuideLightForm.SWAY -> {
                    val swayX = if (reduceMotion) 0f else (0.011 * sin(2.0 * PI * t / 0.75) * exp(-t / 1.1)).toFloat()
                    val x = (i - 1.5f) * 0.0155f + swayX
                    val out = 1f - smooth((t - GuideLightTuning.HOLD) / GuideLightTuning.FADE_OUT)
                    val rot = rotZ(if (reduceMotion) 0.0 else 0.18 * sin(2.0 * PI * t / 0.75) * exp(-t / 1.1))
                    Target(GuideVec(x, -0.001f, 0f), rot, 0.76f, min(appearEnv, out), 0f, 0f)
                }

                GuideLightForm.DIM -> {
                    val x = (i - 1.5f) * 0.0150f
                    val out = 1f - smooth((t - GuideLightTuning.HOLD) / GuideLightTuning.FADE_OUT)
                    Target(GuideVec(x, -0.003f, 0f), rotX(0.22), 0.72f, min(appearEnv, out), 0f, 0f)
                }

                GuideLightForm.FADE -> {
                    val x = (i - 1.5f) * 0.0150f
                    val out = 1f - smooth(t / GuideLightTuning.STOP_FADE)
                    Target(GuideVec(x, -0.002f, 0f), GuideOrbQuat.IDENTITY, 0.74f, min(appearEnv, out), act, 0f)
                }
            }
        }
    }

    private fun rotX(rad: Double) = GuideOrbQuat.fromAxisAngle(GuideVec(1f, 0f, 0f), rad.toFloat())
    private fun rotY(rad: Double) = GuideOrbQuat.fromAxisAngle(GuideVec(0f, 1f, 0f), rad.toFloat())
    private fun rotZ(rad: Double) = GuideOrbQuat.fromAxisAngle(GuideVec(0f, 0f, 1f), rad.toFloat())

    private fun normalizeWindowReach(reach: GuideVec?): GuideVec {
        if (reach == null) return GuideVec.UP
        val planar = GuideVec(reach.x, reach.y, reach.z.coerceIn(-0.01f, 0.01f))
        return planar.normalized(GuideVec.UP)
    }

    private fun rotateVecX(v: GuideVec, rad: Double): GuideVec {
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return GuideVec(v.x, v.y * c - v.z * s, v.y * s + v.z * c)
    }

    private fun rotateVecY(v: GuideVec, rad: Double): GuideVec {
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return GuideVec(v.x * c + v.z * s, v.y, -v.x * s + v.z * c)
    }

    private fun lerp(a: GuideVec, b: GuideVec, t: Float): GuideVec =
        GuideVec(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)

    private fun smooth(x: Double): Float {
        val t = x.coerceIn(0.0, 1.0).toFloat()
        return t * t * (3f - 2f * t)
    }

    private fun backOut(x: Double): Float {
        val t = x.coerceIn(0.0, 1.0).toFloat()
        val c = 1.35f
        val u = t - 1f
        return (1f + (c + 1f) * u * u * u + c * u * u).coerceIn(0f, 1.25f)
    }

    private fun safeFinite(v: Float): Float = if (v.isFinite()) v else 0f
}
