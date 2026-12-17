package com.fuan.notes.ui.matrix

import com.fuan.notes.ui.common.StageLifecycleTimeouts
import kotlin.math.sqrt

/**
 * 矩阵模式的观感、性能预算与手感参数（参见 docs/features/matrix-mode.md）。
 *
 * 采用「按列稀疏活跃字符池 + 全局合批 + 预烘焙双层荧光加法混合 + withFrameNanos 满帧驱动」：
 * 依托不透明纯黑房间网格遮挡，只向 GPU 提交真正发光的字符（全屋上限 [ROOM_POOL_CAP]），
 * 近景特效、52 关节代码之手与子弹时间冲击波全程锁定头显 72/90 FPS 刷新。
 */
object MatrixTuning {
    // —— 整体与稀疏池预算 ——
    /** 方片边长占格子的比例：收敛外框，使小尺寸荧光字更为精致锐利。 */
    const val GLYPH_FILL = 0.88f
    /** 房间表面（墙 / 家具 / 地 / 顶）同时发光的活跃方片全局上限。 */
    const val ROOM_POOL_CAP = 18_000
    /** 满帧特效池（空中活跃雨滴 + 52 关节代码之手 + 子弹时间冲击波 + 老式话筒代码表皮）方片上限。 */
    const val FX_POOL_CAP = 5_200
    /** 全屋表面预采样槽位上限。 */
    const val MAX_SLOTS_TOTAL = 110_000

    // —— 墙面（竖直面：字高约 1.5 cm，列距保持疏朗呼吸感） ——
    const val WALL_CELL = 0.017f
    const val WALL_COL_PITCH_RATIO = 1.85f
    const val WALL_SPEED = 7.8f
    const val WALL_SPREAD = 1f
    const val WALL_TRAIL = 24f
    const val WALL_RAIN = 0.68f

    // —— 家具（字高约 1.4 cm） ——
    const val FURNITURE_CELL = 0.016f

    // —— 地面（字高约 1.4~1.8 cm，降低占空比保持稀疏星点感） ——
    const val FLOOR_CELL = 0.022f
    const val FLOOR_SHARE = 0.065f
    const val FLOOR_BRIGHTNESS = 0.72f

    // —— 天花板 ——
    const val CEILING_CELL = 0.025f
    const val CEILING_SHARE = 0.018f
    const val CEILING_BRIGHTNESS = 0.9f

    // —— 空中的串（字高约 1.58 cm） ——
    const val AIR_CELL = 0.018f
    const val AIR_DENSITY = 11f
    const val AIR_CLEARANCE = 0.65f
    const val AIR_RANGE = 5.5f
    const val AIR_SPEED = 14.5f
    const val AIR_TRAIL = 26f
    const val AIR_BRIGHTNESS = 0.95f

    // —— 房间几何 ——
    /** 方片沿法线离开黑色遮挡表面多远（米），避免深度冲突。 */
    const val SURFACE_OFFSET = 0.005f
    /** 法线的竖直分量超过这个值就算水平面。 */
    const val HORIZONTAL_THRESHOLD = 0.75f
    /** 竖直面「第 0 行」比房间最高处再高多少（米）。 */
    const val TOP_MARGIN = 0.4f
    /** 打开空间网格后等多久还没有网格，就先放虚拟房间（毫秒）。 */
    const val SCAN_WAIT_MS = 1_800L
    /** 同一批扫描网格增量合并的最小间隔（毫秒）。 */
    const val REBUILD_INTERVAL_MS = 2_800L
    /** 离用户（水平）超过这么远开始降低方片密度（米）。 */
    const val FAR_START = 2.4f

    // —— 进出与声呐显影 ——
    /** 进场：以用户为中心的球面数字声呐扫描波持续时长（秒）、波速（米/秒）与高亮带宽（米）。 */
    const val SONAR_DURATION = 1.9f
    const val SONAR_SPEED = 3.1f
    const val SONAR_BAND = 0.42f
    const val ENTRY_FADE = 0.55f
    const val EXIT_FADE = 0.95f
    /** 退出时等待笔记窗口还原的上限（毫秒）。 */
    const val RESTORE_WAIT_MS = 1_500L
    /** 系统切出（`ON_STOP`）时等待笔记窗口还原的上限（毫秒）。 */
    const val SYSTEM_EXIT_RESTORE_WAIT_MS = StageLifecycleTimeouts.SYSTEM_EXIT_RESTORE_WAIT_MS
    /** 调用 `closeStage()` 后等待 `onDispose` 销毁的上限（毫秒），超时触发 `Activity.finish()` 兜底。 */
    const val STAGE_CLOSE_WAIT_MS = StageLifecycleTimeouts.STAGE_CLOSE_WAIT_MS
    /** 重入前关闭残留后台矩阵实例的等待上限（毫秒）。 */
    const val STALE_CLOSE_WAIT_MS = StageLifecycleTimeouts.STALE_CLOSE_WAIT_MS
    /** `openStage` 返回 Allowed 后保持 `entering` 等待新 `MatrixStage` 挂载登记的上限（毫秒）。 */
    const val LAUNCH_MOUNT_WAIT_MS = StageLifecycleTimeouts.LAUNCH_MOUNT_WAIT_MS

    // —— 手势防误触、子弹时间与老式话筒退出 ——
    /** 单手捏合互斥阈值与松手冷却时间（秒）：仅屏蔽正在捏合的那只手，不再跨手全局锁死。 */
    const val PINCH_LOCK_THRESHOLD = 0.45f
    const val PINCH_COOLDOWN_S = 0.18f
    /** 尼奥子弹时间（胸前立掌）：进入、蓄力维持（滞回）与定格保持参数。 */
    const val FREEZE_FACING_ENTER = 0.62f
    const val FREEZE_FACING_CHARGE = 0.50f
    const val FREEZE_FACING_HOLD = 0.38f
    const val FREEZE_CURL_CORE_ENTER = 1.48f
    const val FREEZE_CURL_MIN_ENTER = 1.28f
    const val FREEZE_CURL_CORE_CHARGE = 1.38f
    const val FREEZE_CURL_MIN_CHARGE = 1.20f
    const val FREEZE_CURL_CORE_HOLD = 1.30f
    const val FREEZE_FINGERS_UP_ENTER = 0.42f
    const val FREEZE_FINGERS_UP_CHARGE = 0.30f
    const val FREEZE_MAX_SPEED_ENTER = 0.28f
    const val FREEZE_MAX_SPEED_CHARGE = 0.36f
    const val FREEZE_SILENT_S = 0.08f
    const val FREEZE_HOLD_S = 0.35f
    const val FREEZE_CHARGE_GRACE_S = 0.10f
    const val FREEZE_CHARGE_DECAY_RATE = 2.5f
    const val FREEZE_RELEASE_S = 0.22f
    /** 胸前黄金交互盒（相对眼睛：前伸距离、水平偏离、竖直偏移，米；蓄力维持期各向外放宽 MARGIN）。 */
    const val FREEZE_MIN_AHEAD = 0.16f
    const val FREEZE_MAX_AHEAD = 0.80f
    const val FREEZE_MAX_LATERAL = 0.45f
    const val FREEZE_MIN_Y = -0.52f
    const val FREEZE_MAX_Y = 0.28f
    const val FREEZE_CHARGE_BOX_MARGIN = 0.05f
    /** 子弹时间冲击波扩散速度（米/秒）与寿命（秒）。 */
    const val SHOCKWAVE_SPEED = 4.4f
    const val SHOCKWAVE_LIFE = 1.25f
    /** 左手翻掌召唤老式话筒：召唤保持（秒）、取消防抖（秒）与刚出现后的免疫期（秒）。 */
    const val PHONE_HOLD_S = 0.30f
    const val PHONE_CANCEL_S = 0.35f
    const val PHONE_GRACE_S = 0.25f
    /** 话筒主轴半长与右手食指胶囊触碰参数（米）。 */
    const val PHONE_HALF_LENGTH = 0.068f
    const val PHONE_TOUCH_ARM_RADIUS = 0.125f
    const val PHONE_TOUCH_RADIUS = 0.065f
    /** 左手举向左侧颊侧接听区（模式 I）与光学盲区弹道捕获参数。 */
    const val PHONE_RAISE_TRIGGER_GAIN = 0.055f
    const val PHONE_EAR_ANSWER_GAIN = 0.085f
    const val PHONE_EAR_HOLD_S = 0.18f
    const val PHONE_EAR_DEEP_HOLD_S = 0.10f
    const val PHONE_BLIND_SPOT_MAX_DIST = 0.23f
    const val PHONE_BLIND_SPOT_MIN_VEL = 0.20f
    const val PHONE_BLIND_SPOT_CONFIRM_S = 0.12f
    /** 经典老式座机双响振铃周期（秒，响 0.00..0.34s + 0.46..0.80s，歇 0.80..2.15s）。 */
    const val PHONE_RING_CYCLE_S = 2.15f
    /** 进来后多久一直没有手的数据，就显示兜底退出按钮（毫秒）。 */
    const val HANDS_WAIT_MS = 4_000L
}

/** 由种子得到的伪随机数（PCG / FNV 哈希），与 AVP 着色器同一算法。 */
internal object MatrixHash {
    fun pcg(v: Int): Int {
        val state = v * 747796405 + -1403630843 // 2891336453u
        val word = ((state ushr ((state ushr 28) + 4)) xor state) * 277803737
        return (word ushr 22) xor word
    }

    /** 0…1。 */
    fun rnd(v: Int): Float = (pcg(v).toLong() and 0xFFFF_FFFFL).toFloat() * (1f / 4294967295f)

    /** 布局用的 FNV 哈希（零数组分配）。 */
    fun hash(a: Int, b: Int, c: Int, d: Int): Int {
        var h = -2128831035
        h = (h xor a) * 16777619
        h = (h xor b) * 16777619
        h = (h xor c) * 16777619
        h = (h xor d) * 16777619
        return h
    }

    /** 由种子得到 0…1 的伪随机数（第 k 个）。 */
    fun unit(seed: Int, k: Int): Float {
        var h = seed + k * -1640531527 // 0x9E3779B9
        h = h xor (h ushr 16); h *= -2048144789 // 0x85EBCA6B
        h = h xor (h ushr 13); h *= -1028477387 // 0xC2B2AE35
        h = h xor (h ushr 16)
        return (h.toLong() and 0xFFFF_FFFFL).toFloat() / 4294967295f
    }
}

/** 布局与手势计算用的轻量三维向量（不依赖 SDK，后台线程可安全使用）。 */
data class P3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: P3) = P3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: P3) = P3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = P3(x * s, y * s, z * s)
    operator fun unaryMinus() = P3(-x, -y, -z)
    fun dot(o: P3) = x * o.x + y * o.y + z * o.z
    fun cross(o: P3) = P3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun lengthSquared() = x * x + y * y + z * z
    fun length() = sqrt(lengthSquared())
    fun normalized(): P3 {
        val l = length()
        return if (l < 1e-8f) this else this * (1f / l)
    }

    companion object {
        val ZERO = P3(0f, 0f, 0f)
        val UP = P3(0f, 1f, 0f)
    }
}
