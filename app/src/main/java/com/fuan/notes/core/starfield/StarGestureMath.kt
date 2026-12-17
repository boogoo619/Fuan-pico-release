package com.fuan.notes.core.starfield

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// 星图「手势操作整个星空」的映射：纯水平单手拨转 + 惯性滑行（锁死俯仰防止晕动症），以及双手缩放/平移/水平偏航。

/**
 * 星空根节点的变换：位置 P、偏航 yaw（弧度，绕 +Y）、均匀缩放 s、俯仰 pitch（记忆星域下恒为 0）。
 * 世界点 X = P + rotateY(rotateX(L * s, pitch), yaw)。
 */
data class StarViewPose(
    val position: V3 = V3.ZERO,
    val yaw: Float = 0f,
    val scale: Float = 1f,
    val pitch: Float = 0f,
) {
    fun apply(local: V3): V3 = position + StarGestureMath.rotateY(StarGestureMath.rotateX(local * scale, pitch), yaw)

    /** 世界点 → 根节点本地坐标。 */
    fun local(world: V3): V3 = StarGestureMath.rotateX(StarGestureMath.rotateY(world - position, -yaw), -pitch) / scale
}

object StarGestureMath {
    data class Tuning(
        var scaleRange: ClosedFloatingPointRange<Float> = StarFieldLimits.SCALE_MIN..StarFieldLimits.SCALE_MAX,
        var scaleDeadZone: Float = 0.04f,
        var angleDeadZone: Float = 2 * DEG,
        var maxCenterDistance: Float = StarFieldLimits.CENTER_DISTANCE,
        var scaleExponent: Float = 1.2f,
        var rotationGain: Float = 0.85f,
    ) {
        fun centerLimit(scale: Float) = maxCenterDistance * max(scale, 1f)
    }

    /** 绕 +Y 转 a 弧度（右手系）：前方 (0,0,−1) 转正角后朝左。 */
    fun rotateY(v: V3, a: Float): V3 {
        if (a == 0f) return v
        val c = cos(a)
        val s = sin(a)
        return V3(v.x * c + v.z * s, v.y, -v.x * s + v.z * c)
    }

    /** 绕 +X 转 a 弧度（右手系）：+Z 转正角后向 −Y 倾斜。 */
    fun rotateX(v: V3, a: Float): V3 {
        if (a == 0f) return v
        val c = cos(a)
        val s = sin(a)
        return V3(v.x, v.y * c - v.z * s, v.y * s + v.z * c)
    }

    fun azimuth(p: V3, head: V3): Float = atan2(-(p.x - head.x), -(p.z - head.z))

    fun wrap(a: Float): Float {
        var x = a % (2 * PI_F)
        if (x > PI_F) x -= 2 * PI_F
        if (x < -PI_F) x += 2 * PI_F
        return x
    }

    fun deadZone(x: Float, dz: Float): Float = if (abs(x) <= dz) 0f else x - (if (x > 0) dz else -dz)

    /**
     * 双手：开始时两手中点 M0 下的那块星空，始终留在当前两手中点 M 下。缩放 s = clamp(s0·ratio^γ)；
     * 偏航 Δ = 两手连线水平方位变化 × 增益（只绕竖直轴）；俯仰恒锁为 0；位置 P = M + R(Δ)·(s/s0)·(P0 − M0)。
     */
    fun twoHands(
        start: StarViewPose,
        head: V3,
        a0: V3,
        b0: V3,
        a: V3,
        b: V3,
        rotationPivot: V3? = null,
        tuning: Tuning = Tuning(),
    ): StarViewPose {
        val m0 = (a0 + b0) / 2f
        val m = (a + b) / 2f
        val d0 = max(a0.distance(b0), 0.05f)
        val d = max(a.distance(b), 0.05f)
        val rawRatio = max(deadZone(d / d0 - 1, tuning.scaleDeadZone) + 1, 0.01f).pow(tuning.scaleExponent)
        val scale = (start.scale * rawRatio).coerceIn(tuning.scaleRange.start, tuning.scaleRange.endInclusive)
        val ratio = scale / start.scale
        val theta0 = atan2(-(b0 - a0).z, (b0 - a0).x)
        val theta = atan2(-(b - a).z, (b - a).x)
        val delta = deadZone(wrap(theta - theta0), tuning.angleDeadZone) * tuning.rotationGain
        val p = if (rotationPivot != null) {
            val scaled = m + (start.position - m0) * ratio
            rotationPivot + rotateY(scaled - rotationPivot, delta)
        } else {
            m + rotateY((start.position - m0) * ratio, delta)
        }
        return StarViewPose(clampCenter(p, head, tuning.centerLimit(scale)), start.yaw + delta, scale, 0f)
    }

    /** 手的位置按头部放大 k 倍：a' = H + k(a − H)。 */
    fun amplify(p: V3, head: V3, gain: Float): V3 = head + (p - head) * gain

    /** 从 origin 沿 dir（单位向量）到球面的距离：球内取正根；球外取近处交点；打不中返回 null。 */
    fun rayToSphere(origin: V3, dir: V3, center: V3, radius: Float): Float? {
        val oc = origin - center
        val b = oc.dot(dir)
        val cc = oc.dot(oc) - radius * radius
        val disc = b * b - cc
        if (disc < 0) return null
        val sq = sqrt(disc)
        val t1 = -b - sq
        val t2 = -b + sq
        if (t1 > 0) return t1
        if (t2 > 0) return t2
        return null
    }

    /** 双手增益 k = 星的深度 / 两手中点到头部的距离 × factor，夹在 [1, maxGain]。 */
    fun handGain(head: V3, midpoint: V3, pose: StarViewPose, shellRadius: Float, maxGain: Float, factor: Float = 1f): Float {
        val v = midpoint - head
        val handDistance = max(v.length(), 0.1f)
        val dir = if (v.length() > 1e-4f) v.normalized() else V3.FORWARD
        val depth = rayToSphere(head, dir, pose.position, pose.scale * shellRadius) ?: head.distance(pose.position)
        return (depth / handDistance * factor).coerceIn(1f, maxGain)
    }

    /** 两个位姿之间插值（位置线性、偏航走短的一边、俯仰恒为 0、缩放按对数）。 */
    fun blend(a: StarViewPose, b: StarViewPose, t: Float): StarViewPose = StarViewPose(
        a.position + (b.position - a.position) * t,
        a.yaw + wrap(b.yaw - a.yaw) * t,
        a.scale * (b.scale / max(a.scale, 1e-4f)).pow(t),
        0f,
    )

    fun clampCenter(p: V3, head: V3, max: Float): V3 {
        val rel = p - head
        val d = rel.length()
        return if (d > max) head + rel * (max / d) else p
    }
}

/**
 * 单手 / 单射线纯水平拨转环绕星域（带防误触死区与水平角速度估计，俯仰恒锁为 0）。
 */
class StarSingleHandOrbit(
    private var startPoint: V3,
    private val startPose: StarViewPose,
    private val forward: V3 = V3.FORWARD,
) {
    var active = false; private set
    var yawVelocity = 0f; private set
    private var lastYaw = startPose.yaw
    private var lastTime: Double? = null

    private val rightAxis: V3 = run {
        val f = V3(forward.x, 0f, forward.z).let { if (it.lengthSquared() > 1e-6f) it.normalized() else V3.FORWARD }
        f.cross(V3.UP).normalized()
    }

    fun update(point: V3, now: Double): StarViewPose? {
        if (!active) {
            if ((point - startPoint).length() <= DEAD_ZONE) return null
            active = true
            startPoint = point
            lastTime = now
            return null
        }
        val delta = point - startPoint
        val dx = delta.dot(rightAxis)
        // 向右拖动，把右侧的星域带向正前方（yaw 减小）
        val yawSign = -1f
        val nextYaw = startPose.yaw + dx * GAIN_YAW * yawSign
        val prevT = lastTime
        if (prevT != null && now > prevT) {
            val dt = (now - prevT).toFloat().coerceIn(0.004f, 0.08f)
            val instYaw = StarGestureMath.wrap(nextYaw - lastYaw) / dt
            yawVelocity += (instYaw.coerceIn(-MAX_VEL, MAX_VEL) - yawVelocity) * 0.45f
        }
        lastYaw = nextYaw
        lastTime = now
        return startPose.copy(yaw = nextYaw, pitch = 0f)
    }

    companion object {
        const val DEAD_ZONE = 0.018f
        const val GAIN_YAW = 4.6f
        const val MAX_VEL = 5.5f
    }
}

/**
 * 松手后的水平角动量惯性滑行（纯偏航指数阻尼衰减，减弱动态效果下关闭）。
 */
class StarAngularInertia {
    var yawVelocity = 0f; private set

    val isMoving: Boolean get() = abs(yawVelocity) > EPS

    fun launch(yawVel: Float, @Suppress("UNUSED_PARAMETER") pitchVel: Float = 0f) {
        yawVelocity = yawVel.coerceIn(-StarSingleHandOrbit.MAX_VEL, StarSingleHandOrbit.MAX_VEL)
    }

    fun stop() {
        yawVelocity = 0f
    }

    fun step(pose: StarViewPose, dt: Float, reduceMotion: Boolean): StarViewPose? {
        if (reduceMotion || !isMoving || dt <= 0f) {
            if (reduceMotion) stop()
            return null
        }
        val decay = exp(-DAMPING * dt)
        val nextYaw = pose.yaw + yawVelocity * dt
        yawVelocity *= decay
        if (abs(yawVelocity) <= EPS) yawVelocity = 0f
        return pose.copy(yaw = nextYaw, pitch = 0f)
    }

    companion object {
        const val DAMPING = 3.8f
        const val EPS = 0.004f
    }
}

/** One Euro 滤波（Casiez 等，CHI 2012）：慢动时强平滑去抖，快动时少平滑减延迟。逐分量、按时间戳（秒）。 */
class OneEuroFilter3(var minCutoff: Float = 1f, var beta: Float = 5f, var derivativeCutoff: Float = 1f) {
    private var last: V3? = null
    private var lastDerivative = V3.ZERO
    private var lastTime = 0.0

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1 / (2 * PI_F * cutoff)
        return 1 / (1 + tau / dt)
    }

    fun reset() { last = null; lastDerivative = V3.ZERO }

    fun filter(x: V3, time: Double): V3 {
        val prev = last
        if (prev == null || time <= lastTime) {
            last = x
            lastTime = time
            return x
        }
        val dt = (time - lastTime).toFloat()
        val dx = (x - prev) / dt
        val ad = alpha(derivativeCutoff, dt)
        lastDerivative = lastDerivative + (dx - lastDerivative) * ad
        val cutoff = minCutoff + beta * lastDerivative.length()
        val a = alpha(cutoff, dt)
        val y = prev + (x - prev) * a
        last = y
        lastTime = time
        return y
    }
}

enum class StarHandSide { LEFT, RIGHT }

/**
 * 双手操作星系的状态机（缩放 + 平移 + 绕竖直轴旋转）：单手留给选星与单手拨转，双手捏实立即接管。
 */
class StarGestureSession(var shellRadius: Float, val reduceMotion: () -> Boolean = { false }) {
    enum class Mode { IDLE, PENDING, TWO_HANDS, HOLDING }
    enum class Release { NONE, SELECT }

    val math = StarGestureMath.Tuning()
    var easeIn = 0.16
    val maxGain = 7.2f
    val gainFactor = 0.6f
    var dampingTau = 0.06

    var mode = Mode.IDLE; private set
    var maxHands = 0; private set
    var gain = 1f; private set

    private var snapPose = StarViewPose()
    private var snapHead = V3.ZERO
    private var snapHands: Map<StarHandSide, V3> = emptyMap()
    private var engageTime = 0.0
    private var lastOut: StarViewPose? = null
    private var lastTarget: StarViewPose? = null
    private var lastDamped: Pair<StarViewPose, Double>? = null

    fun update(time: Double, head: V3, hands: Map<StarHandSide, V3>, pose: StarViewPose): StarViewPose? {
        if (hands.isEmpty()) return null
        if (mode == Mode.IDLE) { mode = Mode.PENDING; maxHands = 0 }
        maxHands = max(maxHands, hands.size)
        when (mode) {
            Mode.IDLE, Mode.PENDING, Mode.HOLDING -> {
                if (hands.size >= 2) engage(time, head, hands, pose)
                return null
            }
            Mode.TWO_HANDS -> {
                val l = hands[StarHandSide.LEFT]
                val r = hands[StarHandSide.RIGHT]
                val l0 = snapHands[StarHandSide.LEFT]
                val r0 = snapHands[StarHandSide.RIGHT]
                if (l == null || r == null || l0 == null || r0 == null) { mode = Mode.HOLDING; return null }
                val k = gain
                val target = StarGestureMath.twoHands(
                    snapPose, snapHead,
                    StarGestureMath.amplify(l0, snapHead, k), StarGestureMath.amplify(r0, snapHead, k),
                    StarGestureMath.amplify(l, snapHead, k), StarGestureMath.amplify(r, snapHead, k),
                    rotationPivot = (l + r) / 2f, tuning = math,
                )
                return eased(target, time)
            }
        }
    }

    fun end(): Release {
        val was = mode
        mode = Mode.IDLE
        snapHands = emptyMap()
        if (was == Mode.IDLE) return Release.NONE
        return if (maxHands == 1) Release.SELECT else Release.NONE
    }

    private fun engage(time: Double, head: V3, hands: Map<StarHandSide, V3>, pose: StarViewPose) {
        mode = Mode.TWO_HANDS
        snapPose = pose
        snapHead = head
        snapHands = hands
        engageTime = time
        lastOut = pose
        lastTarget = pose
        lastDamped = pose to time
        val l = hands[StarHandSide.LEFT]
        val r = hands[StarHandSide.RIGHT]
        if (l != null && r != null) {
            gain = StarGestureMath.handGain(head, (l + r) / 2f, pose, shellRadius, maxGain, gainFactor)
        }
    }

    private fun eased(target: StarViewPose, time: Double): StarViewPose {
        val prevTarget = lastTarget
        val prevOut = lastOut
        lastTarget = target
        if (prevTarget == null || prevOut == null) { lastOut = target; return target }
        val reduce = reduceMotion()
        val ease = if (reduce) 0.0 else easeIn
        val x = if (ease > 0) ((time - engageTime) / ease).coerceIn(0.0, 1.0).toFloat() else 1f
        val e = x * x * (3 - 2 * x)
        val out = StarViewPose(
            prevOut.position + (target.position - prevTarget.position) * e,
            prevOut.yaw + StarGestureMath.wrap(target.yaw - prevTarget.yaw) * e,
            prevOut.scale * (target.scale / prevTarget.scale).pow(e),
            0f,
        )
        lastOut = out
        val tau = if (reduce) 0.0 else dampingTau
        val prev = lastDamped
        if (tau <= 0 || prev == null || time <= prev.second) { lastDamped = out to time; return out }
        val dt = time - prev.second
        val damped = StarGestureMath.blend(prev.first, out, (dt / (tau + dt)).toFloat())
        lastDamped = damped to time
        return damped
    }
}
