package com.fuan.notes.ui.matrix

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 矩阵模式的极简防误触手势状态机（纯逻辑，零 SDK 依赖，可完整单测）：
 *
 * 1. **单手捏合互斥锁**：某只手 `pinch >= 0.45`（含松手后 `180 ms` 冷却）时，
 *    仅屏蔽该手自身的手掌姿态触发，不跨手误锁另一只手。
 * 2. **招牌记忆点 —— 「胸前立掌 · 尼奥子弹时间」**：
 *    - 胸前宽适交互盒 + 兼容 3D 视线/水平前向的 `~52°` 朝前锥角 + 食/中/无名三主指伸直与小指宽容 + 低速稳态蓄力 `0.35 s`（前 `0.08 s` 静默、后段光环蓄力前馈）；
 *    - 蓄力期采用更宽一档的滞回阈值，支持 `0.10 s` 短暂丢帧/抖动宽限与漏桶衰减；
 *    - 蓄满触发 [Event.FreezeEntered] 爆开空间冲击波；进入后锁存参考朝向，保持手姿不动时转头环顾仍稳态保持，放手 `0.22 s` 触发 [Event.FreezeReleased] 暴雨冲刷。
 * 3. **硬连线退场 —— 「左手翻掌浮现老式话筒」**：
 *    - `IDLE → RINGING`：左手掌心朝向用户双眼保持 `0.30 s`（与朝外的子弹时间 180° 正交互斥；日常摸头/扶头显绝不误触）浮现振铃话筒；
 *    - `RINGING → RAISING`：左手向左侧脸颊/耳部抬起 `≥ 5.5 cm` 即进入形态锁定，解除手指伸直与掌心朝眼约束，允许自然微握与转腕贴耳；
 *    - **双判据贴耳接通**：① 在前移至头显左镜腿侧前方的三维颊侧椭球区内停留 `0.18 s`（或深度停稳 `0.10 s`）；
 *      ② 若进入外围接近区（`≤ 23 cm`）且前 `200 ms` 朝耳区径向速度峰值 `≥ 0.20 m/s` 后左手移出头显相机 FOV（追踪丢失），
 *      冻结等待 `0.12 s` 确认后直接触发光学盲区弹道捕获；
 *    - **快捷触碰**：`RINGING / RAISING` 期间右手食指尖在 `0.25 s` 免疫期后从 `12.5 cm` 外武装伸入话筒胶囊体（半径 `6.5 cm`）立即摘机退场。
 */
internal class MatrixGestures {
    enum class Action { IDLE, CHARGING, FREEZE }

    enum class PhoneExitState {
        IDLE,
        RINGING,
        RAISING,
        ANSWERING,
    }

    enum class PhoneAnswerReason {
        TOUCH,
        EAR,
        EAR_BLIND_SPOT,
    }

    sealed interface Event {
        data class FreezeEntered(val origin: P3, val handSlot: Int = 1) : Event
        data class FreezeReleased(val handSlot: Int = 1, val origin: P3? = null) : Event
        data class PhoneAnswered(val reason: PhoneAnswerReason, val origin: P3) : Event
    }

    var action = Action.IDLE
        private set
    /** 子弹时间可见蓄力进度 0…1（静默防抖期之后才开始爬升）。 */
    var charge = 0f
        private set
    var chargeOrigin: P3? = null
        private set
    var ownerHand = -1
        private set
    var flashAt = Float.NEGATIVE_INFINITY
        private set

    /** 左手硬连线老式话筒的退出状态机与实时三维位姿。 */
    var phoneState = PhoneExitState.IDLE
        private set
    val phoneShown: Boolean
        get() = phoneState != PhoneExitState.IDLE
    var phonePosition: P3? = null
        private set
    /** 话筒主轴单位向量（从话筒嘴 `-Y` 指向听筒耳杯 `+Y`）。 */
    var phoneAxis: P3 = P3.UP
        private set
    /** 话筒听/话筒杯开口法线（`+Z`，指向人脸/耳侧）。 */
    var phoneFaceDir: P3 = P3(0f, 0f, 1f)
        private set
    /** 话筒接近左侧颊侧接听区的平滑进度 0…1（用于姿态旋转过渡、代码流加速与左耳声像拉近）。 */
    var phoneEarApproach = 0f
        private set
    var phoneShownAt = -10f
        private set

    private val history = Array(2) { ArrayDeque<Pair<Float, P3>>() }
    private val lastSeen = floatArrayOf(-10f, -10f)
    private val lastSpeeds = floatArrayOf(0f, 0f)
    private var lastSampleTime = Float.NEGATIVE_INFINITY
    private var chargeAccum = 0f
    private var chargeSlipSince: Float? = null
    private var freezeRefForward: P3? = null
    private var lastFreezeOrigin: P3? = null
    private var freezeReleaseSince: Float? = null
    private val pinchCooldownUntil = floatArrayOf(-10f, -10f)

    // 左手话筒状态机内部防抖与弹道缓存
    private var palmFlipSince: Float? = null
    private var phoneCancelSince: Float? = null
    private var earHoldSince: Float? = null
    private var blindSpotSince: Float? = null
    private var rightFingerArmed = false
    private var maxDistToEarSinceSummon = 0f
    private var lastLeftDistToEar = Float.MAX_VALUE
    private var lastLeftTravelGain = 0f
    private var lastLeftVTowardEar = 0f
    private var lastLeftPalmToHead = 0f
    private val earVelHistory = ArrayDeque<Pair<Float, Float>>()

    /** 供系统注视 + 捏合（SpatialTap / SpatialDrag）命中话筒实体时同步锁定状态。 */
    fun markPhoneAnsweredByGaze() {
        if (phoneState == PhoneExitState.RINGING || phoneState == PhoneExitState.RAISING) {
            phoneState = PhoneExitState.ANSWERING
            blindSpotSince = null
            earHoldSince = null
            phoneCancelSince = null
        }
    }

    fun expire(now: Float): List<Event> {
        val events = ArrayList<Event>(1)
        for (i in 0..1) {
            if (lastSeen[i] > -5f && now - lastSeen[i] >= 0.30f) {
                history[i].clear()
                lastSeen[i] = -10f
                lastSpeeds[i] = 0f
                if (ownerHand == i) {
                    val wasFrozen = action == Action.FREEZE
                    val releaseOrigin = lastFreezeOrigin
                    resetFreeze()
                    if (wasFrozen) events += Event.FreezeReleased(handSlot = i, origin = releaseOrigin)
                }
                if (i == 0 && phoneShown && phoneState != PhoneExitState.ANSWERING && blindSpotSince == null) {
                    resetPhone()
                }
            }
        }
        return events
    }

    fun sample(
        now: Float,
        left: MatrixHandSample?,
        right: MatrixHandSample?,
        eye: P3,
        headForward: P3,
        headRight: P3? = null,
        headUp: P3? = null,
    ): List<Event> {
        val events = ArrayList<Event>(2)
        events += expire(now)

        val hFwd = headForward.normalized().let { if (it.lengthSquared() < 1e-6f) P3(0f, 0f, -1f) else it }
        val flatFwd = P3(hFwd.x, 0f, hFwd.z).let {
            if (it.lengthSquared() < 1e-6f) P3(0f, 0f, -1f) else it.normalized()
        }
        val flatRight = flatFwd.cross(P3.UP).normalized()
        val hRight = (headRight?.takeIf { it.lengthSquared() > 1e-6f }?.normalized() ?: flatRight)
        val hUp = (headUp?.takeIf { it.lengthSquared() > 1e-6f }?.normalized()
            ?: hRight.cross(hFwd).let { if (it.lengthSquared() < 1e-6f) P3.UP else it.normalized() })

        val dtSample = if (lastSampleTime.isFinite()) (now - lastSampleTime).coerceIn(0f, 0.1f) else 0f
        lastSampleTime = now

        val hands = arrayOf(left, right)
        val speeds = FloatArray(2)
        val velocities = arrayOf(P3.ZERO, P3.ZERO)
        for (i in 0..1) {
            val h = hands[i]
            if (h == null) {
                lastSpeeds[i] = 0f
                continue
            }
            lastSeen[i] = now
            val q = history[i]
            q.addLast(now to h.palmCenter)
            while (q.size > 1 && now - q.first().first > 0.15f) q.removeFirst()
            val dt = now - q.first().first
            if (dt > 0.02f) {
                val vel = (h.palmCenter - q.first().second) * (1f / dt)
                velocities[i] = vel
                speeds[i] = vel.length()
            }
            lastSpeeds[i] = speeds[i]
        }

        // 第一层门控：单手捏合互斥锁（只锁定正在捏合的那只手）
        for (i in 0..1) {
            if ((hands[i]?.pinch ?: 0f) >= MatrixTuning.PINCH_LOCK_THRESHOLD) {
                pinchCooldownUntil[i] = max(pinchCooldownUntil[i], now + MatrixTuning.PINCH_COOLDOWN_S)
            }
        }

        // 第二层：尼奥子弹时间状态机（滞回 + 蓄力抖动宽限/漏桶 + 转头参考朝向保持）
        when (action) {
            Action.FREEZE -> {
                val h = hands.getOrNull(ownerHand)
                if (h != null) {
                    lastFreezeOrigin = h.palmCenter + h.palmNormal * 0.04f
                }
                val holds = h != null && qualifiesFreezeHold(h, eye, hFwd, flatFwd)
                if (holds) {
                    freezeReleaseSince = null
                } else {
                    val relStart = freezeReleaseSince ?: now.also { freezeReleaseSince = it }
                    if (now - relStart >= MatrixTuning.FREEZE_RELEASE_S) {
                        val releasedHand = ownerHand
                        val releaseOrigin = h?.palmCenter ?: lastFreezeOrigin
                        resetFreeze()
                        events += Event.FreezeReleased(handSlot = releasedHand, origin = releaseOrigin)
                    }
                }
            }
            Action.CHARGING -> {
                val h = hands.getOrNull(ownerHand)
                val hardCancel = isPinchLocked(ownerHand, now) ||
                    (ownerHand == 0 && phoneShown) ||
                    (h != null && isHardCancelDuringCharge(h, eye, hFwd, flatFwd))
                if (hardCancel) {
                    resetFreeze()
                } else if (h != null && qualifiesFreezeChargeHold(h, speeds[ownerHand], eye, hFwd, flatFwd, flatRight)) {
                    chargeSlipSince = null
                    chargeAccum += dtSample
                    chargeOrigin = h.palmCenter + h.palmNormal * 0.04f
                } else {
                    val slipStart = chargeSlipSince ?: now.also { chargeSlipSince = it }
                    if (now - slipStart > MatrixTuning.FREEZE_CHARGE_GRACE_S) {
                        chargeAccum = (chargeAccum - dtSample * MatrixTuning.FREEZE_CHARGE_DECAY_RATE).coerceAtLeast(0f)
                        if (chargeAccum <= 0f) {
                            resetFreeze()
                        }
                    }
                }
                if (action == Action.CHARGING) {
                    charge = if (chargeAccum <= MatrixTuning.FREEZE_SILENT_S) {
                        0f
                    } else {
                        ((chargeAccum - MatrixTuning.FREEZE_SILENT_S) /
                            (MatrixTuning.FREEZE_HOLD_S - MatrixTuning.FREEZE_SILENT_S)).coerceIn(0f, 1f)
                    }
                    if (chargeAccum >= MatrixTuning.FREEZE_HOLD_S) {
                        val origin = h?.let { it.palmCenter + it.palmNormal * 0.04f } ?: chargeOrigin ?: lastFreezeOrigin ?: eye
                        freezeRefForward = if (h != null && h.palmNormal.dot(hFwd) >= h.palmNormal.dot(flatFwd)) hFwd else flatFwd
                        action = Action.FREEZE
                        charge = 0f
                        chargeAccum = 0f
                        chargeSlipSince = null
                        lastFreezeOrigin = origin
                        chargeOrigin = null
                        flashAt = now
                        freezeReleaseSince = null
                        events += Event.FreezeEntered(origin = origin, handSlot = ownerHand)
                    }
                }
            }
            Action.IDLE -> {
                for (i in 0..1) {
                    if (isPinchLocked(i, now)) continue
                    val h = hands[i] ?: continue
                    // 左手已唤出话筒时不再用左手抢子弹时间
                    if (i == 0 && phoneShown) continue
                    if (qualifiesFreezeEnter(h, speeds[i], eye, hFwd, flatFwd, flatRight)) {
                        action = Action.CHARGING
                        ownerHand = i
                        chargeAccum = 0f
                        chargeSlipSince = null
                        charge = 0f
                        chargeOrigin = h.palmCenter + h.palmNormal * 0.04f
                        break
                    }
                }
            }
        }

        // 第三层：左手翻掌召唤老式硬连线话筒（模式 I：左手贴耳接听 + 右手触碰快捷退场）
        updatePalmPhone(
            now = now,
            left = left,
            right = right,
            leftVel = velocities[0],
            leftSpeed = speeds[0],
            eye = eye,
            hFwd = hFwd,
            hRight = hRight,
            hUp = hUp,
            flatFwd = flatFwd,
            flatRight = flatRight,
            events = events,
        )
        return events
    }

    private fun isPinchLocked(slot: Int, now: Float): Boolean =
        slot in 0..1 && now < pinchCooldownUntil[slot]

    private fun freezeFacing(h: MatrixHandSample, hFwd: P3, flatFwd: P3, refFwd: P3? = null): Float {
        var best = max(h.palmNormal.dot(hFwd), h.palmNormal.dot(flatFwd))
        if (refFwd != null) best = max(best, h.palmNormal.dot(refFwd))
        return best
    }

    private fun freezeRejectReason(
        h: MatrixHandSample,
        speed: Float,
        eye: P3,
        hFwd: P3,
        flatFwd: P3,
        flatRight: P3,
        forChargeHold: Boolean,
    ): String? {
        val curlCoreMin = if (forChargeHold) MatrixTuning.FREEZE_CURL_CORE_CHARGE else MatrixTuning.FREEZE_CURL_CORE_ENTER
        val curlMin = if (forChargeHold) MatrixTuning.FREEZE_CURL_MIN_CHARGE else MatrixTuning.FREEZE_CURL_MIN_ENTER
        val fingersMin = if (forChargeHold) MatrixTuning.FREEZE_FINGERS_UP_CHARGE else MatrixTuning.FREEZE_FINGERS_UP_ENTER
        val maxSpeed = if (forChargeHold) MatrixTuning.FREEZE_MAX_SPEED_CHARGE else MatrixTuning.FREEZE_MAX_SPEED_ENTER
        val facingMin = if (forChargeHold) MatrixTuning.FREEZE_FACING_CHARGE else MatrixTuning.FREEZE_FACING_ENTER
        val margin = if (forChargeHold) MatrixTuning.FREEZE_CHARGE_BOX_MARGIN else 0f

        if (h.pinch >= MatrixTuning.PINCH_LOCK_THRESHOLD) return "pinch"
        if (h.effectiveCoreCurl < curlCoreMin) return "coreCurl"
        if (h.minCurl < curlMin) return "minCurl"
        if (h.fingersUp < fingersMin) return "fingersUp"
        if (speed > maxSpeed) return "speed"
        if (freezeFacing(h, hFwd, flatFwd) < facingMin) return "facing"
        val rel = h.palmCenter - eye
        val ahead = rel.dot(flatFwd)
        if (ahead !in (MatrixTuning.FREEZE_MIN_AHEAD - margin)..(MatrixTuning.FREEZE_MAX_AHEAD + margin)) return "ahead"
        val lateral = abs(rel.dot(flatRight))
        if (lateral > MatrixTuning.FREEZE_MAX_LATERAL + margin) return "lateral"
        if (rel.y !in (MatrixTuning.FREEZE_MIN_Y - margin)..(MatrixTuning.FREEZE_MAX_Y + margin)) return "y"
        return null
    }

    private fun qualifiesFreezeEnter(
        h: MatrixHandSample,
        speed: Float,
        eye: P3,
        hFwd: P3,
        flatFwd: P3,
        flatRight: P3,
    ): Boolean = freezeRejectReason(h, speed, eye, hFwd, flatFwd, flatRight, forChargeHold = false) == null

    private fun qualifiesFreezeChargeHold(
        h: MatrixHandSample,
        speed: Float,
        eye: P3,
        hFwd: P3,
        flatFwd: P3,
        flatRight: P3,
    ): Boolean = freezeRejectReason(h, speed, eye, hFwd, flatFwd, flatRight, forChargeHold = true) == null

    private fun isHardCancelDuringCharge(
        h: MatrixHandSample,
        eye: P3,
        hFwd: P3,
        flatFwd: P3,
    ): Boolean {
        if (h.pinch >= MatrixTuning.PINCH_LOCK_THRESHOLD) return true
        if (freezeFacing(h, hFwd, flatFwd) < 0.05f) return true
        if (h.palmCenter.y - eye.y < -0.58f) return true
        return h.effectiveCoreCurl < 1.15f
    }

    private fun qualifiesFreezeHold(h: MatrixHandSample, eye: P3, hFwd: P3, flatFwd: P3): Boolean {
        if (h.effectiveCoreCurl < MatrixTuning.FREEZE_CURL_CORE_HOLD) return false
        if (freezeFacing(h, hFwd, flatFwd, freezeRefForward) < MatrixTuning.FREEZE_FACING_HOLD) return false
        val rel = h.palmCenter - eye
        val bestAhead = max(rel.dot(flatFwd), freezeRefForward?.let { rel.dot(it) } ?: -1f)
        return rel.y >= -0.55f && bestAhead >= 0.10f && rel.length() >= 0.12f
    }

    /** 输出当前时间停止手势特征与拦截原因（供 `debug.fuan.matrix.handlog` 真机排查）。 */
    fun diagnoseFreeze(
        now: Float,
        left: MatrixHandSample?,
        right: MatrixHandSample?,
        eye: P3,
        headForward: P3,
        headRight: P3? = null,
    ): String {
        val hFwd = headForward.normalized().let { if (it.lengthSquared() < 1e-6f) P3(0f, 0f, -1f) else it }
        val flatFwd = P3(hFwd.x, 0f, hFwd.z).let {
            if (it.lengthSquared() < 1e-6f) P3(0f, 0f, -1f) else it.normalized()
        }
        val flatRight = (headRight?.takeIf { it.lengthSquared() > 1e-6f }
            ?.let { P3(it.x, 0f, it.z).let { r -> if (r.lengthSquared() < 1e-6f) flatFwd.cross(P3.UP) else r } }
            ?: flatFwd.cross(P3.UP)).normalized()

        fun describe(slot: Int, label: String, h: MatrixHandSample?): String {
            if (h == null) return "$label:none"
            val speed = lastSpeeds[slot]
            val facing = freezeFacing(h, hFwd, flatFwd)
            val rel = h.palmCenter - eye
            val ahead = rel.dot(flatFwd)
            val lateral = abs(rel.dot(flatRight))
            val reason = when {
                isPinchLocked(slot, now) -> "pinchLocked"
                slot == 0 && phoneShown -> "phoneShown"
                else -> freezeRejectReason(
                    h = h,
                    speed = speed,
                    eye = eye,
                    hFwd = hFwd,
                    flatFwd = flatFwd,
                    flatRight = flatRight,
                    forChargeHold = action == Action.CHARGING && ownerHand == slot,
                ) ?: "ok"
            }
            return String.format(
                Locale.US,
                "%s:%s(core=%.2f,min=%.2f,up=%.2f,spd=%.2f,fac=%.2f,pin=%.2f,box=%.2f/%.2f/%.2f)",
                label, reason, h.effectiveCoreCurl, h.minCurl, h.fingersUp, speed, facing, h.pinch, ahead, lateral, rel.y,
            )
        }
        return String.format(
            Locale.US,
            "HandFreeze[state=%s,owner=%d,charge=%.2f] %s | %s",
            action, ownerHand, charge, describe(0, "L", left), describe(1, "R", right),
        )
    }

    private fun updatePalmPhone(
        now: Float,
        left: MatrixHandSample?,
        right: MatrixHandSample?,
        leftVel: P3,
        leftSpeed: Float,
        eye: P3,
        hFwd: P3,
        hRight: P3,
        hUp: P3,
        flatFwd: P3,
        flatRight: P3,
        events: MutableList<Event>,
    ) {
        if (phoneState == PhoneExitState.ANSWERING) return

        val blocked = action == Action.FREEZE || (action == Action.CHARGING && ownerHand == 0)
        if (blocked) {
            resetPhone()
            return
        }

        // 前移并略微外扩至头显左镜腿侧前方的颊侧接听区中心（不撞头显且处于相机可见边缘）
        val earTarget = eye - hRight * 0.135f - hUp * 0.045f + hFwd * 0.045f
        val headCenter = eye - hFwd * 0.055f - hUp * 0.030f

        if (phoneState == PhoneExitState.IDLE) {
            val qualifies = left != null && qualifiesLeftPalmUp(left, eye, flatFwd, flatRight)
            if (!qualifies) {
                palmFlipSince = null
                return
            }
            val s = palmFlipSince ?: now.also { palmFlipSince = it }
            if (now - s >= MatrixTuning.PHONE_HOLD_S) {
                palmFlipSince = null
                phoneState = PhoneExitState.RINGING
                phoneShownAt = now
                phoneCancelSince = null
                earHoldSince = null
                blindSpotSince = null
                rightFingerArmed = false
                earVelHistory.clear()
                val d0 = (left.palmCenter - earTarget).length()
                maxDistToEarSinceSummon = d0
                lastLeftDistToEar = d0
                lastLeftTravelGain = 0f
                lastLeftVTowardEar = 0f
                lastLeftPalmToHead = 1f
                updatePhonePose(left, eye, hFwd, hRight, hUp, approach = 0f)
            }
            return
        }

        // 已处于 RINGING 或 RAISING：左手可见时的正常追踪与状态流转
        if (left != null) {
            blindSpotSince = null
            val toEar = earTarget - left.palmCenter
            val distToEar = toEar.length()
            if (distToEar > maxDistToEarSinceSummon) maxDistToEarSinceSummon = distToEar
            val travelGain = (maxDistToEarSinceSummon - distToEar).coerceAtLeast(0f)
            val toEarDir = if (distToEar > 1e-4f) toEar * (1f / distToEar) else -hRight
            val vTowardEar = leftVel.dot(toEarDir)
            val palmToHead = left.palmNormal.dot((headCenter - left.palmCenter).normalized())

            earVelHistory.addLast(now to vTowardEar)
            while (earVelHistory.isNotEmpty() && now - earVelHistory.first().first > 0.22f) {
                earVelHistory.removeFirst()
            }
            lastLeftDistToEar = distToEar
            lastLeftTravelGain = travelGain
            lastLeftVTowardEar = vTowardEar
            lastLeftPalmToHead = palmToHead

            val approach = ((0.34f - distToEar) / (0.34f - 0.10f)).coerceIn(0f, 1f)
            phoneEarApproach = approach
            val pos = updatePhonePose(left, eye, hFwd, hRight, hUp, approach)

            val palmStillUp = qualifiesLeftPalmUp(left, eye, flatFwd, flatRight)
            val movingTowardEar = travelGain >= MatrixTuning.PHONE_RAISE_TRIGGER_GAIN &&
                (distToEar <= 0.28f || vTowardEar >= 0.16f) &&
                left.palmCenter.y >= eye.y - 0.34f &&
                palmToHead > 0.10f

            when (phoneState) {
                PhoneExitState.RINGING -> {
                    if (movingTowardEar) {
                        phoneState = PhoneExitState.RAISING
                        phoneCancelSince = null
                    } else if (!palmStillUp) {
                        val c = phoneCancelSince ?: now.also { phoneCancelSince = it }
                        if (now - c >= MatrixTuning.PHONE_CANCEL_S) {
                            resetPhone()
                            return
                        }
                    } else {
                        phoneCancelSince = null
                    }
                }
                PhoneExitState.RAISING -> {
                    val leftEarZone = distToEar > 0.33f || left.palmCenter.y < eye.y - 0.38f || palmToHead < -0.15f
                    if (leftEarZone) {
                        earHoldSince = null
                        if (palmStillUp) {
                            phoneState = PhoneExitState.RINGING
                            phoneCancelSince = null
                        } else {
                            val c = phoneCancelSince ?: now.also { phoneCancelSince = it }
                            if (now - c >= MatrixTuning.PHONE_CANCEL_S) {
                                resetPhone()
                                return
                            }
                        }
                    } else {
                        phoneCancelSince = null
                    }
                }
                else -> Unit
            }

            // 判据 A：三维颊侧椭球区稳态贴耳接通（允许在头显左镜腿前侧完成接听，不撞头显）
            val ellipsoidDist = earEllipsoidDist(left.palmCenter, earTarget, hRight, hUp, hFwd)
            val earpieceTip = pos + phoneAxis * MatrixTuning.PHONE_HALF_LENGTH
            val tipEllipsoidDist = earEllipsoidDist(earpieceTip, earTarget, hRight, hUp, hFwd)
            val bestEllipsoid = minOf(ellipsoidDist, tipEllipsoidDist)
            val inEarZone = now - phoneShownAt >= MatrixTuning.PHONE_GRACE_S &&
                travelGain >= MatrixTuning.PHONE_EAR_ANSWER_GAIN &&
                bestEllipsoid <= 1.0f &&
                palmToHead >= 0.15f

            if (inEarZone) {
                val holdStart = earHoldSince ?: now.also { earHoldSince = it }
                val requiredHold = if (bestEllipsoid <= 0.72f && leftSpeed <= 0.22f) {
                    MatrixTuning.PHONE_EAR_DEEP_HOLD_S
                } else {
                    MatrixTuning.PHONE_EAR_HOLD_S
                }
                if (now - holdStart >= requiredHold) {
                    phoneState = PhoneExitState.ANSWERING
                    phoneEarApproach = 1f
                    events += Event.PhoneAnswered(PhoneAnswerReason.EAR, pos)
                    return
                }
            } else {
                earHoldSince = null
            }

            // 模式 I 快捷路径：右手食指轻触话筒胶囊体（先于 12.5 cm 外武装，再伸入 6.5 cm 触发）
            if (right != null && now - phoneShownAt >= MatrixTuning.PHONE_GRACE_S) {
                val segA = pos - phoneAxis * MatrixTuning.PHONE_HALF_LENGTH
                val segB = pos + phoneAxis * MatrixTuning.PHONE_HALF_LENGTH
                val dist = pointToSegmentDistance(right.indexTip, segA, segB)
                if (dist > MatrixTuning.PHONE_TOUCH_ARM_RADIUS) rightFingerArmed = true
                if (rightFingerArmed && dist <= MatrixTuning.PHONE_TOUCH_RADIUS) {
                    rightFingerArmed = false
                    phoneState = PhoneExitState.ANSWERING
                    events += Event.PhoneAnswered(PhoneAnswerReason.TOUCH, pos)
                    return
                }
            }
            return
        }

        // 左手追踪丢失时的判据 B：头显侧方光学盲区弹道捕获
        val peakVToward = earVelHistory.maxOfOrNull { it.second } ?: lastLeftVTowardEar
        val blindSpotQualified = (phoneState == PhoneExitState.RAISING || lastLeftDistToEar <= 0.22f) &&
            now - phoneShownAt >= MatrixTuning.PHONE_GRACE_S &&
            lastLeftDistToEar <= MatrixTuning.PHONE_BLIND_SPOT_MAX_DIST &&
            lastLeftTravelGain >= MatrixTuning.PHONE_EAR_ANSWER_GAIN &&
            peakVToward >= MatrixTuning.PHONE_BLIND_SPOT_MIN_VEL &&
            lastLeftVTowardEar >= -0.10f &&
            lastLeftPalmToHead >= 0.12f

        if (blindSpotQualified) {
            phoneState = PhoneExitState.RAISING
            phoneEarApproach = max(phoneEarApproach, 0.92f)
            val start = blindSpotSince ?: now.also { blindSpotSince = it }
            if (now - start >= MatrixTuning.PHONE_BLIND_SPOT_CONFIRM_S) {
                phoneState = PhoneExitState.ANSWERING
                phoneEarApproach = 1f
                phonePosition = earTarget
                events += Event.PhoneAnswered(PhoneAnswerReason.EAR_BLIND_SPOT, earTarget)
            }
        } else {
            blindSpotSince = null
        }
    }

    private fun updatePhonePose(
        left: MatrixHandSample,
        eye: P3,
        hFwd: P3,
        hRight: P3,
        hUp: P3,
        approach: Float,
    ): P3 {
        val s = approach * approach * (3f - 2f * approach)
        val toEye = (eye - left.palmCenter).let { if (it.lengthSquared() < 1e-6f) -hFwd else it.normalized() }
        val posRing = left.palmCenter + P3(0f, 0.065f, 0f) + toEye * 0.020f
        val posRaise = left.palmCenter + hUp * 0.028f + left.palmNormal * 0.024f
        val pos = posRing + (posRaise - posRing) * s

        // 悬停预览姿（3/4 侧面展示经典拱背、双圆杯与垂坠螺旋线，且听筒已自然朝向左耳方向）
        val viewRight = P3.UP.cross(toEye).let { if (it.lengthSquared() < 1e-5f) hRight else it.normalized() }
        val viewUp = toEye.cross(viewRight).normalized()
        val axisRing = (viewUp * 0.78f - viewRight * 0.62f).normalized()
        val faceRing = (toEye * 0.68f + viewRight * 0.66f + viewUp * 0.30f).normalized()

        // 贴耳握持姿（听筒上倾朝左耳，话筒前下倾朝嘴角，双杯朝脸颊内侧）
        val axisRaise = (hUp * 0.80f - hFwd * 0.56f - hRight * 0.16f).normalized()
        val faceRaise = (hRight * 0.88f + hFwd * 0.38f + hUp * 0.24f).normalized()

        val axis = (axisRing + (axisRaise - axisRing) * s).normalized()
        val rawFace = (faceRing + (faceRaise - faceRing) * s).normalized()
        val orthoFace = (rawFace - axis * rawFace.dot(axis)).let {
            if (it.lengthSquared() < 1e-5f) toEye else it.normalized()
        }

        phonePosition = pos
        phoneAxis = axis
        phoneFaceDir = orthoFace
        return pos
    }

    private fun earEllipsoidDist(p: P3, center: P3, hRight: P3, hUp: P3, hFwd: P3): Float {
        val d = p - center
        val sx = d.dot(hRight) / 0.115f
        val sy = d.dot(hUp) / 0.125f
        val sz = d.dot(hFwd) / 0.140f
        return sqrt(sx * sx + sy * sy + sz * sz)
    }

    private fun pointToSegmentDistance(p: P3, a: P3, b: P3): Float {
        val ab = b - a
        val len2 = ab.lengthSquared()
        if (len2 < 1e-8f) return (p - a).length()
        val t = ((p - a).dot(ab) / len2).coerceIn(0f, 1f)
        val proj = a + ab * t
        return (p - proj).length()
    }

    private fun qualifiesLeftPalmUp(left: MatrixHandSample, eye: P3, flatFwd: P3, flatRight: P3): Boolean {
        if (left.minCurl < 1.48f) return false
        val toEye = eye - left.palmCenter
        val dist = toEye.length()
        if (dist !in 0.16f..0.72f) return false
        val facingEye = left.palmNormal.dot(toEye * (1f / dist))
        if (facingEye < 0.52f) return false
        val rel = left.palmCenter - eye
        if (rel.dot(flatFwd) < 0.14f) return false
        if (abs(rel.dot(flatRight)) > 0.42f) return false
        return rel.y in -0.68f..0.22f
    }

    private fun resetFreeze() {
        action = Action.IDLE
        charge = 0f
        chargeAccum = 0f
        chargeSlipSince = null
        freezeRefForward = null
        chargeOrigin = null
        lastFreezeOrigin = null
        ownerHand = -1
        freezeReleaseSince = null
    }

    private fun resetPhone() {
        phoneState = PhoneExitState.IDLE
        phonePosition = null
        phoneEarApproach = 0f
        palmFlipSince = null
        phoneCancelSince = null
        earHoldSince = null
        blindSpotSince = null
        rightFingerArmed = false
        earVelHistory.clear()
        lastLeftDistToEar = Float.MAX_VALUE
        lastLeftTravelGain = 0f
        lastLeftVTowardEar = 0f
    }
}

/**
 * 矩阵流动时钟（精修唤醒与解冻曲线）：
 * - **蓄力唤醒前馈**：立掌蓄力期间（`charge 0 → 1`），全场时间流速已经随蓄力平滑下潜至 `0.34×`，让用户抬手瞬间即感知「正在抽走空间时间」；
 * - **触发定格**：进入子弹时间后以丝滑阻尼刹停至 `0`（配合空间扩散波前由近及远逐层定格）；
 * - **解冻复苏**：放下手掌触发 [triggerReleaseBurst] 时不再突兀阶跃跳到 2.25×，而是经 `0.16 s` 解冻松脱平滑加速爬升至 `~1.75×` 重力倾泻峰值，再呼吸回落至 `1.0×` 常态。
 */
internal class MatrixMotionClock {
    var time = 0f
        private set
    var rate = 1f
        private set
    private var releaseAge = -1f

    val frozenAmount: Float get() = (1f - rate.coerceIn(0f, 1f)).coerceIn(0f, 1f)

    fun triggerReleaseBurst() {
        releaseAge = 0f
    }

    fun advance(dt: Float, frozen: Boolean, charge: Float = 0f) {
        val clampedDt = dt.coerceIn(0f, 0.1f)
        if (frozen) {
            releaseAge = -1f
            // 约 0.28s 内丝滑抽干残余时间流速，与空间微码波纹由近及远扫过房间同频呼应
            rate += (0f - rate) * (1f - exp(-10.5f * clampedDt))
            if (rate < 0.006f) rate = 0f
        } else if (releaseAge >= 0f) {
            releaseAge += clampedDt
            // 先由 0 解冻松脱加速冲上 ~1.78× 倾泻波峰（t ≈ 0.20s），随后优雅回落至 1.0×
            val u = releaseAge / 0.18f
            val surge = 0.88f * u * exp(1f - u) // 在 u = 1 (0.18s) 处取峰值 0.88
            val baseWake = 1f - exp(-7.5f * releaseAge)
            rate = baseWake + surge
            if (releaseAge > 1.25f && abs(rate - 1f) < 0.015f) {
                rate = 1f
                releaseAge = -1f
            }
        } else {
            val c = charge.coerceIn(0f, 1f)
            // 立掌蓄力中提前弯曲时间流速（1.0 → 0.34），若中途撤手则无感恢复 1.0
            val goal = 1f - 0.66f * (c * c)
            val response = if (c > 0.02f) 8.5f else 7.0f
            rate += (goal - rate) * (1f - exp(-response * clampedDt))
            if (abs(rate - goal) < 0.006f) rate = goal
        }
        time += clampedDt * rate
    }
}
