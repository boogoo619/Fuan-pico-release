package com.fuan.notes.core.canvas

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 桌面沙盘模式（Tabletop Volume Canvas）的纯数学与几何算法（SPEC §6.1, §6.3）。
 *
 * 右手系约定：`+X` 向右、`+Y` 向上、`+Z` 朝向用户。
 * - `tableTiltRoot` 绕 `+X` 轴旋转 `+25°`，使底面法线从 `(0, +1, 0)` 转向 `(0, +0.906, +0.423)` 朝向用户。
 * - 立牌态 `upright` 卡片正面原朝向 `+Z`，绕 `+X` 轴旋转 `-15°` 实现向后微仰。
 */
object TabletopMath {

    // —— 物理尺寸与常量（米 / 度 / 画布单位） ——

    const val VOLUME_WIDTH_M = 0.80f
    const val VOLUME_HEIGHT_M = 0.57f
    const val VOLUME_DEPTH_M = 0.57f

    /** 历史兼容常量（对应 25° 绘图桌下中心近似高度）。 */
    const val TABLE_TILT_ROOT_Y_M = -0.12f

    /** 前沿铰链锚点：桌面正前沿在 Volume 容器内的固定高度与深度（紧贴底部 Toolbar 上方约 4.5 cm）。 */
    const val FRONT_EDGE_BOTTOM_CLEARANCE_M = 0.045f
    const val DECK_EDGE_INSET_M = 0.02f
    const val DECK_VISUAL_INSET_M = 0.008f
    const val MIN_VOLUME_WIDTH_M = 0.48f
    const val MIN_VOLUME_HEIGHT_M = 0.34f
    const val MIN_VOLUME_DEPTH_M = 0.34f

    const val FRONT_HINGE_Y_M = -VOLUME_HEIGHT_M * 0.5f + FRONT_EDGE_BOTTOM_CLEARANCE_M
    const val FRONT_HINGE_Z_M = VOLUME_DEPTH_M * 0.5f

    const val TILT_ANGLE_DEG = 25f
    const val UPRIGHT_LEAN_DEG = -15f

    const val MAX_ELEVATION_M = 0.42f
    const val BASE_METERS_PER_UNIT = 0.0005f

    const val HALF_DECK_X = VOLUME_WIDTH_M * 0.5f - DECK_EDGE_INSET_M
    const val HALF_DECK_Z = VOLUME_DEPTH_M * 0.5f - DECK_EDGE_INSET_M

    const val ELEVATION_ZERO_SNAP_M = 0.015f
    const val ELEVATION_TIER_SNAP_WINDOW_M = 0.015f
    val ELEVATION_SNAP_TIERS_M = floatArrayOf(0.08f, 0.16f, 0.24f)

    const val YAW_SNAP_STEP_DEG = 45f
    const val YAW_SNAP_WINDOW_DEG = 4f
    const val MODEL_SCALE_UNIT_SNAP_WINDOW = 0.05

    const val MIN_STROKE_SPACING = 4.0

    const val GROUP_CORNER_RADIUS_CANVAS = 16f
    const val GROUP_CORNER_SEGMENTS = 8

    data class Vec3(val x: Float, val y: Float, val z: Float)

    /** Volumetric 容器的实时三维物理尺寸（米），驱动底板、前沿铰链、裁剪域与调试外框线联动。 */
    data class VolumeBounds(
        val widthM: Float = VOLUME_WIDTH_M,
        val heightM: Float = VOLUME_HEIGHT_M,
        val depthM: Float = VOLUME_DEPTH_M,
    ) {
        val halfWidthM: Float get() = widthM * 0.5f
        val halfHeightM: Float get() = heightM * 0.5f
        val halfDepthM: Float get() = depthM * 0.5f
        val deckVisualWidthM: Float get() = (widthM - DECK_VISUAL_INSET_M).coerceAtLeast(0.16f)
        val deckVisualDepthM: Float get() = (depthM - DECK_VISUAL_INSET_M).coerceAtLeast(0.16f)
        val halfDeckX: Float get() = (halfWidthM - DECK_EDGE_INSET_M).coerceAtLeast(0.08f)
        val halfDeckZ: Float get() = (halfDepthM - DECK_EDGE_INSET_M).coerceAtLeast(0.08f)
        val frontHingeYM: Float get() = -halfHeightM + FRONT_EDGE_BOTTOM_CLEARANCE_M
        val frontHingeZM: Float get() = halfDepthM

        fun approxEquals(other: VolumeBounds, eps: Float = 0.002f): Boolean =
            abs(widthM - other.widthM) <= eps &&
                abs(heightM - other.heightM) <= eps &&
                abs(depthM - other.depthM) <= eps

        companion object {
            val DEFAULT = VolumeBounds(VOLUME_WIDTH_M, VOLUME_HEIGHT_M, VOLUME_DEPTH_M)
        }
    }

    data class SelectionCapsulePlacement(
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float,
        val localYawDeg: Float,
        val localPitchDeg: Float,
        val clampedToCeiling: Boolean,
    )

    data class FittedCircle(val centerX: Double, val centerY: Double, val radius: Double)

    data class ArrowGeometry(
        val shaft: List<Pair<Double, Double>>,
        val leftWing: Pair<Pair<Double, Double>, Pair<Double, Double>>,
        val rightWing: Pair<Pair<Double, Double>, Pair<Double, Double>>,
        val tip: Pair<Double, Double>,
        val headLeft: Pair<Double, Double>,
        val headRight: Pair<Double, Double>,
    )

    // —— 画布 ↔ 沙盘世界坐标换算（worldRoot 保持 scale = 1，使 elevation 恒为物理米） ——

    fun canvasToWorld(canvasX: Double, canvasY: Double, view: TabletopView): Pair<Float, Float> {
        val scale = BASE_METERS_PER_UNIT * view.zoom
        val worldX = ((canvasX - view.cx) * scale).toFloat()
        val worldZ = ((canvasY - view.cz) * scale).toFloat()
        return worldX to worldZ
    }

    fun worldToCanvas(worldX: Float, worldZ: Float, view: TabletopView): Pair<Double, Double> {
        val scale = BASE_METERS_PER_UNIT * view.zoom
        if (scale <= 0.0 || !scale.isFinite()) return view.cx to view.cz
        val canvasX = view.cx + worldX / scale
        val canvasY = view.cz + worldZ / scale
        return canvasX to canvasY
    }

    fun isInsideDeck(
        worldX: Float,
        worldZ: Float,
        halfDeckX: Float = HALF_DECK_X,
        halfDeckZ: Float = HALF_DECK_Z,
    ): Boolean = worldX.isFinite() && worldZ.isFinite() &&
        abs(worldX) <= halfDeckX && abs(worldZ) <= halfDeckZ

    /**
     * 围绕沙盘水平世界锚点 `(anchorWorldX, anchorWorldZ)` 执行同步缩放与平移，
     * 保持缩放瞬间锚点对应的画布内容不漂移，随后叠加 `panDxMeters`/`panDzMeters` 位移。
     * PICO 运行时固定正交对齐，输出 `yaw = 0.0`。
     */
    fun zoomViewAt(
        view: TabletopView,
        factor: Double,
        anchorWorldX: Float,
        anchorWorldZ: Float,
        panDxMeters: Float = 0f,
        panDzMeters: Float = 0f,
    ): TabletopView {
        if (!factor.isFinite() || factor <= 0.0) return view.copy(yaw = 0.0)
        val oldScale = BASE_METERS_PER_UNIT * view.zoom
        if (oldScale <= 0.0 || !oldScale.isFinite()) return view.copy(yaw = 0.0)
        val nextZoom = TabletopView.clampZoom(view.zoom * factor)
        val newScale = BASE_METERS_PER_UNIT * nextZoom
        val safeAnchorX = if (anchorWorldX.isFinite()) anchorWorldX.toDouble() else 0.0
        val safeAnchorZ = if (anchorWorldZ.isFinite()) anchorWorldZ.toDouble() else 0.0
        val safePanX = if (panDxMeters.isFinite()) panDxMeters.toDouble() else 0.0
        val safePanZ = if (panDzMeters.isFinite()) panDzMeters.toDouble() else 0.0
        // 将缩放前位于 anchor 下的画布坐标，映射到缩放+平移后的 (anchor + pan) 处
        val anchorCanvasX = view.cx + safeAnchorX / oldScale
        val anchorCanvasY = view.cz + safeAnchorZ / oldScale
        val nextCx = anchorCanvasX - (safeAnchorX + safePanX) / newScale
        val nextCz = anchorCanvasY - (safeAnchorZ + safePanZ) / newScale
        return view.copy(
            cx = if (nextCx.isFinite()) nextCx else view.cx,
            cz = if (nextCz.isFinite()) nextCz else view.cz,
            zoom = nextZoom,
            yaw = 0.0,
        )
    }

    /**
     * 动态地面点阵排布结果：`spacingCanvas` 为当前倍频档位下的画布步距，
     * `worldPositions` 为裁剪在圆角底盘内的地面世界点 `(wx, wz)`（米）。
     */
    data class DotGridLayout(
        val spacingCanvas: Double,
        val worldPositions: List<Pair<Float, Float>>,
    )

    private const val DOT_GRID_BASE_CANVAS_STEP = 50.0
    private const val DOT_GRID_MIN_WORLD_STEP_M = 0.018
    private const val DOT_GRID_MAX_WORLD_STEP_M = 0.060
    private const val DOT_GRID_INSET_M = 0.014f

    /**
     * 按当前视口 `view`（`cx`, `cz`, `zoom`）与容器尺寸 `bounds` 计算随画布内容同步变化的地面点阵世界坐标，
     * 通过 2 次幂步距自适应避免极大缩放下的顶点爆炸，并按圆角底盘内框裁剪。
     */
    fun computeDotGrid(
        view: TabletopView,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
    ): DotGridLayout {
        val scale = BASE_METERS_PER_UNIT * view.zoom
        if (scale <= 0.0 || !scale.isFinite()) {
            return DotGridLayout(spacingCanvas = DOT_GRID_BASE_CANVAS_STEP, worldPositions = emptyList())
        }
        var spacingCanvas = DOT_GRID_BASE_CANVAS_STEP
        var worldStep = spacingCanvas * scale
        var guard = 0
        while (worldStep < DOT_GRID_MIN_WORLD_STEP_M && guard < 12) {
            spacingCanvas *= 2.0
            worldStep = spacingCanvas * scale
            guard++
        }
        while (worldStep > DOT_GRID_MAX_WORLD_STEP_M && guard < 12) {
            spacingCanvas *= 0.5
            worldStep = spacingCanvas * scale
            guard++
        }

        val maxX = max(0f, bounds.halfDeckX - DOT_GRID_INSET_M)
        val maxZ = max(0f, bounds.halfDeckZ - DOT_GRID_INSET_M)
        if (maxX <= 0f || maxZ <= 0f) {
            return DotGridLayout(spacingCanvas = spacingCanvas, worldPositions = emptyList())
        }
        val cornerR = (bounds.deckVisualWidthM * (32f / 1024f)).coerceAtMost(min(maxX, maxZ))
        val innerX = max(0f, maxX - cornerR)
        val innerZ = max(0f, maxZ - cornerR)

        val minCanvasX = view.cx - maxX / scale
        val maxCanvasX = view.cx + maxX / scale
        val minCanvasY = view.cz - maxZ / scale
        val maxCanvasY = view.cz + maxZ / scale

        val startIx = floor(minCanvasX / spacingCanvas).toLong()
        val endIx = ceil(maxCanvasX / spacingCanvas).toLong()
        val startIy = floor(minCanvasY / spacingCanvas).toLong()
        val endIy = ceil(maxCanvasY / spacingCanvas).toLong()

        val points = ArrayList<Pair<Float, Float>>()
        for (iy in startIy..endIy) {
            val cy = iy * spacingCanvas
            val wz = ((cy - view.cz) * scale).toFloat()
            val az = abs(wz)
            if (!wz.isFinite() || az > maxZ) continue
            for (ix in startIx..endIx) {
                val cx = ix * spacingCanvas
                val wx = ((cx - view.cx) * scale).toFloat()
                val ax = abs(wx)
                if (!wx.isFinite() || ax > maxX) continue
                if (ax > innerX && az > innerZ && hypot((ax - innerX).toDouble(), (az - innerZ).toDouble()) > cornerR) {
                    continue
                }
                points.add(wx to wz)
            }
        }
        return DotGridLayout(spacingCanvas = spacingCanvas, worldPositions = points)
    }

    // —— 倾角与净空校验（右手系绕 +X / +Y 轴旋转） ——

    fun rotateAroundX(p: Vec3, angleDeg: Float): Vec3 {
        val rad = angleDeg * (PI / 180.0)
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return Vec3(p.x, p.y * c - p.z * s, p.y * s + p.z * c)
    }

    fun rotateAroundY(p: Vec3, angleDeg: Float): Vec3 {
        val rad = angleDeg * (PI / 180.0)
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return Vec3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c)
    }

    /** 桌面法线（`0°` 为 `(0, 1, 0)`；`+25°` 倾角转向 `(0, +0.906, +0.423)` 朝向用户）。 */
    fun tabletopNormal(tiltDeg: Float): Vec3 = rotateAroundX(Vec3(0f, 1f, 0f), tiltDeg)

    /** 立牌态卡片正面法线（`+Z` 绕 `+X` 旋转 `-15°`，法线微仰向上 `(0, +0.259, +0.966)`）。 */
    fun uprightCardNormal(leanDeg: Float = UPRIGHT_LEAN_DEG): Vec3 = rotateAroundX(Vec3(0f, 0f, 1f), leanDeg)

    /**
     * 前沿铰链模式下 `tableTiltRoot` 在 Volume 容器内的局部位置 `(0, y, z)`：
     * 使桌面正前沿 `(0, 0, +bounds.halfDepthM)` 在 `0°` 与 `+25°` 倾角下始终钉在
     * `(0, bounds.frontHingeYM, bounds.frontHingeZM)`。
     */
    fun tableTiltRootPosition(
        tiltDeg: Float,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
    ): Vec3 {
        val safeTilt = if (tiltDeg.isFinite()) tiltDeg else 0f
        val rad = safeTilt * (PI / 180.0)
        val halfDepth = bounds.halfDepthM
        val y = bounds.frontHingeYM + halfDepth * sin(rad).toFloat()
        val z = bounds.frontHingeZM - halfDepth * cos(rad).toFloat()
        return Vec3(0f, y, z)
    }

    fun tableTiltRootYM(
        tiltDeg: Float,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
    ): Float = tableTiltRootPosition(tiltDeg, bounds).y

    fun tableTiltRootZM(
        tiltDeg: Float,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
    ): Float = tableTiltRootPosition(tiltDeg, bounds).z

    /** 将 `worldRoot` 局部坐标变换到 Volume 容器坐标（用于底面与天花板净空检查）。 */
    fun worldPointInVolume(
        worldX: Float,
        elevationM: Float,
        worldZ: Float,
        worldYawDeg: Float = 0f,
        tiltDeg: Float = 0f,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
        rootYM: Float = tableTiltRootYM(tiltDeg, bounds),
        rootZM: Float = tableTiltRootZM(tiltDeg, bounds),
    ): Vec3 {
        val rotatedWorld = rotateAroundY(Vec3(worldX, elevationM, worldZ), worldYawDeg)
        val tilted = rotateAroundX(rotatedWorld, tiltDeg)
        return Vec3(tilted.x, tilted.y + rootYM, tilted.z + rootZM)
    }

    /** 检查变换后是否位于 Volume 纵向净空 `[-bounds.halfHeightM, +bounds.halfHeightM]` 内。 */
    fun isWithinVolumeClearance(
        worldX: Float,
        elevationM: Float,
        worldZ: Float,
        worldYawDeg: Float = 0f,
        tiltDeg: Float = 0f,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
        rootYM: Float = tableTiltRootYM(tiltDeg, bounds),
        halfHeightM: Float = bounds.halfHeightM,
        rootZM: Float = tableTiltRootZM(tiltDeg, bounds),
    ): Boolean {
        val p = worldPointInVolume(worldX, elevationM, worldZ, worldYawDeg, tiltDeg, bounds, rootYM, rootZM)
        return p.y >= -halfHeightM && p.y <= halfHeightM
    }

    /**
     * 计算选中对象上方就近操作胶囊（槽位 1 `AttachmentPanel`）在 `worldRoot` 空间的位置与朝向：
     * - 朝向严格反向补偿 `worldYawDeg` 与 `tiltDeg`，并保持 `-15°` 舒适微仰正对用户；
     * - 纵向净空在 Volume 顶部安全线（`bounds.halfHeightM - 0.02f`）内闭合求解，
     *   若触发顶界钳制则沿用户方向前移 `0.075 m`（并钳制在底盘范围内）避开高悬物体遮挡。
     */
    fun computeSelectionCapsulePlacement(
        anchorWorldX: Float,
        anchorWorldZ: Float,
        desiredWorldY: Float,
        worldYawDeg: Float,
        tiltDeg: Float,
        panelHeightReserveM: Float,
        bounds: VolumeBounds = VolumeBounds.DEFAULT,
        halfDeckX: Float = bounds.halfDeckX,
        halfDeckZ: Float = bounds.halfDeckZ,
    ): SelectionCapsulePlacement {
        val safeX = if (anchorWorldX.isFinite()) anchorWorldX else 0f
        val safeZ = if (anchorWorldZ.isFinite()) anchorWorldZ else 0f
        val safeDesiredY = if (desiredWorldY.isFinite()) desiredWorldY else 0.1f
        val safeYaw = if (worldYawDeg.isFinite()) worldYawDeg else 0f
        val safeTilt = if (tiltDeg.isFinite()) tiltDeg else 0f
        val safeReserve = if (panelHeightReserveM.isFinite()) panelHeightReserveM.coerceAtLeast(0f) else 0.05f

        val localYawDeg = normalizeYaw(-safeYaw)
        val localPitchDeg = -(safeTilt + 15f)

        val maxVolumeY = bounds.halfHeightM - 0.02f
        val rootYM = tableTiltRootYM(safeTilt, bounds)
        val rotated = rotateAroundY(Vec3(safeX, 0f, safeZ), safeYaw)
        val tiltRad = safeTilt * (PI / 180.0)
        val cosT = cos(tiltRad).toFloat().coerceAtLeast(0.1f)
        val sinT = sin(tiltRad).toFloat()

        val maxAllowedY = ((maxVolumeY - safeReserve - rootYM) + rotated.z * sinT) / cosT
        val clamped = safeDesiredY > maxAllowedY

        val finalX: Float
        val finalZ: Float
        val effectiveMaxY: Float
        if (clamped) {
            val shiftedTiltX = rotated.x.coerceIn(-halfDeckX, halfDeckX)
            val shiftedTiltZ = (rotated.z + 0.075f).coerceIn(-halfDeckZ, halfDeckZ)
            val backToWorld = rotateAroundY(Vec3(shiftedTiltX, 0f, shiftedTiltZ), -safeYaw)
            finalX = backToWorld.x
            finalZ = backToWorld.z
            val shiftedMaxY = ((maxVolumeY - safeReserve - rootYM) + shiftedTiltZ * sinT) / cosT
            effectiveMaxY = min(maxAllowedY, shiftedMaxY)
        } else {
            finalX = safeX
            finalZ = safeZ
            effectiveMaxY = maxAllowedY
        }

        val finalY = safeDesiredY.coerceAtMost(effectiveMaxY).coerceAtLeast(0.03f)
        return SelectionCapsulePlacement(
            worldX = finalX,
            worldY = finalY,
            worldZ = finalZ,
            localYawDeg = localYawDeg,
            localPitchDeg = localPitchDeg,
            clampedToCeiling = clamped,
        )
    }

    // —— 高度与旋转磁吸 ——

    /**
     * 高度磁吸（米）：
     * - `<= 0.015 m` 吸附归零 `0f`；
     * - `0.08 / 0.16 / 0.24 m` 在 `±0.015 m` 内软磁吸；
     * - 其余保留 `[0f, MAX_ELEVATION_M]` 连续高度。
     */
    fun snapElevation(meters: Float): Float {
        if (!meters.isFinite()) return 0f
        val clamped = meters.coerceIn(0f, MAX_ELEVATION_M)
        if (clamped <= ELEVATION_ZERO_SNAP_M) return 0f
        for (tier in ELEVATION_SNAP_TIERS_M) {
            if (abs(clamped - tier) <= ELEVATION_TIER_SNAP_WINDOW_M) return tier
        }
        return clamped
    }

    fun normalizeYaw(deg: Float): Float = TabletopView.normalizeYaw(deg.toDouble()).toFloat()

    /** 绕 Y 轴水平旋转磁吸：归一化到 `[-180, 180)`，在 `45°` 倍数 `±4°` 内软磁吸。 */
    fun snapYaw(deg: Float): Float {
        if (!deg.isFinite()) return 0f
        val n = normalizeYaw(deg)
        for (step in -180..180 step YAW_SNAP_STEP_DEG.toInt()) {
            if (abs(n - step.toFloat()) <= YAW_SNAP_WINDOW_DEG) {
                return normalizeYaw(step.toFloat())
            }
        }
        return n
    }

    /** 模型缩放比例软磁吸：钳制在 `[0.25, 3.0]`，并在 `1.0 ± 0.05`（`95%–105%`）内吸附到 `1.0`。 */
    fun snapModelScale(scale: Double): Double {
        val clamped = TabletopModelSpec.clampScale(scale)
        if (abs(clamped - 1.0) <= MODEL_SCALE_UNIT_SNAP_WINDOW) return 1.0
        return TabletopModelSpec.roundScale(clamped)
    }

    // —— 地面 Y = 0 射线求交与笔迹点抽稀 ——

    /**
     * 在 `worldRoot` 局部空间求射线与地面 `Y = 0` 的交点。
     * 拒绝掠射（`|dir.y| <= 1e-3f`）、反向（`t <= 0`）与非有限数值，并将交点钳制在底盘范围内。
     */
    fun intersectGroundPlane(
        origin: Vec3,
        dir: Vec3,
        halfDeckX: Float = HALF_DECK_X,
        halfDeckZ: Float = HALF_DECK_Z,
    ): Pair<Float, Float>? {
        if (!origin.x.isFinite() || !origin.y.isFinite() || !origin.z.isFinite()) return null
        if (!dir.x.isFinite() || !dir.y.isFinite() || !dir.z.isFinite()) return null
        if (abs(dir.y) <= 1e-3f) return null
        val t = -origin.y / dir.y
        if (!t.isFinite() || t <= 0f) return null
        val x = (origin.x + t * dir.x).coerceIn(-halfDeckX, halfDeckX)
        val z = (origin.z + t * dir.z).coerceIn(-halfDeckZ, halfDeckZ)
        return x to z
    }

    fun shouldAppendPoint(
        last: Pair<Double, Double>?,
        candidate: Pair<Double, Double>,
        minSpacing: Double = MIN_STROKE_SPACING,
    ): Boolean {
        if (!candidate.first.isFinite() || !candidate.second.isFinite()) return false
        if (last == null) return true
        return hypot(candidate.first - last.first, candidate.second - last.second) >= minSpacing
    }

    fun decimatePoints(
        points: List<Pair<Double, Double>>,
        minSpacing: Double = MIN_STROKE_SPACING,
    ): List<Pair<Double, Double>> {
        if (points.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Double, Double>>(points.size)
        for (p in points) {
            if (shouldAppendPoint(out.lastOrNull(), p, minSpacing)) {
                out += p
            }
        }
        return out
    }

    // —— 共用笔迹几何（2D CanvasSurface 与 3D TabletopMeshBuilder 共用） ——

    fun fitCircle(points: List<Pair<Double, Double>>): FittedCircle? {
        val valid = points.filter { it.first.isFinite() && it.second.isFinite() }
        if (valid.size < 2) return null
        // 新版 2 点格式：[center, edgePoint]，圆心恒定且半径即两点距离
        if (valid.size == 2) {
            val cx = valid[0].first
            val cy = valid[0].second
            val r = hypot(valid[1].first - cx, valid[1].second - cy)
            if (!r.isFinite() || r < 1.0) return null
            return FittedCircle(cx, cy, r)
        }
        // 兼容历史 >= 3 点拟合圆格式
        var sumX = 0.0
        var sumY = 0.0
        for ((x, y) in valid) {
            sumX += x
            sumY += y
        }
        val cx = sumX / valid.size
        val cy = sumY / valid.size
        var sumR = 0.0
        for ((x, y) in valid) {
            sumR += hypot(x - cx, y - cy)
        }
        val r = sumR / valid.size
        if (!r.isFinite() || r < 1.0) return null
        return FittedCircle(cx, cy, r)
    }

    fun circlePolygon(
        centerX: Double,
        centerY: Double,
        radius: Double,
        segments: Int = 56,
    ): List<Pair<Double, Double>> {
        if (!centerX.isFinite() || !centerY.isFinite() || !radius.isFinite() || radius <= 0.0 || segments < 3) {
            return emptyList()
        }
        return (0..segments).map { i ->
            val idx = if (i == segments) 0 else i
            val angle = 2.0 * PI * idx / segments
            (centerX + radius * cos(angle)) to (centerY + radius * sin(angle))
        }
    }

    fun arrowGeometry(points: List<Pair<Double, Double>>, width: Double): ArrowGeometry? {
        if (points.size < 2) return null
        if (points.any { !it.first.isFinite() || !it.second.isFinite() }) return null
        val tip = points.last()

        var totalLen = 0.0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            totalLen += hypot(b.first - a.first, b.second - a.second)
        }
        if (!totalLen.isFinite() || totalLen <= 1e-4) return null

        val safeWidth = if (width.isFinite() && width > 0.0) width else 4.0
        val desiredHead = max(24.0, safeWidth * 5.2)
        val minHead = min(10.0, totalLen * 0.85)
        val headLen = min(desiredHead, max(minHead, totalLen * 0.55))
        val wingHalfWidth = headLen * 0.48

        // 沿折线向回回溯一段弧长算切线方向，避免松手末尾 2 mm 抖动导致箭头朝向歪斜
        val lookbackDist = max(headLen * 0.75, 20.0)
        var refPt: Pair<Double, Double> = points.first()
        if (totalLen > lookbackDist) {
            var acc = 0.0
            for (i in points.lastIndex downTo 1) {
                val b = points[i]
                val a = points[i - 1]
                val segLen = hypot(b.first - a.first, b.second - a.second)
                if (acc + segLen >= lookbackDist && segLen > 1e-6) {
                    val remain = lookbackDist - acc
                    val t = (remain / segLen).coerceIn(0.0, 1.0)
                    refPt = (b.first + (a.first - b.first) * t) to (b.second + (a.second - b.second) * t)
                    break
                }
                acc += segLen
            }
        }
        if (hypot(tip.first - refPt.first, tip.second - refPt.second) <= 1e-4) {
            var fallback: Pair<Double, Double>? = null
            for (i in points.size - 2 downTo 0) {
                val candidate = points[i]
                if (hypot(tip.first - candidate.first, tip.second - candidate.second) > 1e-4) {
                    fallback = candidate
                    break
                }
            }
            refPt = fallback ?: return null
        }

        val dx = tip.first - refPt.first
        val dy = tip.second - refPt.second
        val segLen = hypot(dx, dy)
        if (!segLen.isFinite() || segLen <= 1e-4) return null
        val ux = dx / segLen
        val uy = dy / segLen
        val nx = -uy
        val ny = ux

        val baseX = tip.first - ux * headLen
        val baseY = tip.second - uy * headLen
        val headLeft = (baseX + nx * wingHalfWidth) to (baseY + ny * wingHalfWidth)
        val headRight = (baseX - nx * wingHalfWidth) to (baseY - ny * wingHalfWidth)

        // 线身在箭头底边内部收口（距 tip 回退 headLen * 0.72），防止线帽顶穿三角形尖端
        val trimDist = headLen * 0.72
        var neck: Pair<Double, Double> = points.first()
        var cutIdx = 0
        var accTrim = 0.0
        for (i in points.lastIndex downTo 1) {
            val b = points[i]
            val a = points[i - 1]
            val sLen = hypot(b.first - a.first, b.second - a.second)
            if (accTrim + sLen >= trimDist && sLen > 1e-6) {
                val remain = trimDist - accTrim
                val t = (remain / sLen).coerceIn(0.0, 1.0)
                neck = (b.first + (a.first - b.first) * t) to (b.second + (a.second - b.second) * t)
                cutIdx = i
                break
            }
            accTrim += sLen
        }
        val trimmedShaft = ArrayList<Pair<Double, Double>>(cutIdx + 2)
        for (i in 0 until cutIdx) {
            trimmedShaft += points[i]
        }
        val lastKept = trimmedShaft.lastOrNull()
        if (lastKept == null || hypot(neck.first - lastKept.first, neck.second - lastKept.second) > 1e-4) {
            trimmedShaft += neck
        }
        if (trimmedShaft.size < 2) {
            trimmedShaft.clear()
            trimmedShaft += points.first()
            trimmedShaft += neck
        }

        return ArrowGeometry(
            shaft = trimmedShaft,
            leftWing = headLeft to tip,
            rightWing = headRight to tip,
            tip = tip,
            headLeft = headLeft,
            headRight = headRight,
        )
    }

    fun pointToSegmentDistance(
        px: Double,
        py: Double,
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
    ): Double {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 0.0) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun pointToPolylineDistance(
        px: Double,
        py: Double,
        points: List<Pair<Double, Double>>,
    ): Double {
        if (points.isEmpty()) return Double.POSITIVE_INFINITY
        if (points.size == 1) return hypot(px - points[0].first, py - points[0].second)
        var best = Double.POSITIVE_INFINITY
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val d = pointToSegmentDistance(px, py, a.first, a.second, b.first, b.second)
            if (d < best) best = d
        }
        return best
    }

    private fun pointInTriangle(
        px: Double,
        py: Double,
        a: Pair<Double, Double>,
        b: Pair<Double, Double>,
        c: Pair<Double, Double>,
    ): Boolean {
        fun sign(p1: Pair<Double, Double>, p2: Pair<Double, Double>, p3: Pair<Double, Double>): Double =
            (p1.first - p3.first) * (p2.second - p3.second) - (p2.first - p3.first) * (p1.second - p3.second)
        val p = px to py
        val d1 = sign(p, a, b)
        val d2 = sign(p, b, c)
        val d3 = sign(p, c, a)
        val hasNeg = (d1 < 0.0) || (d2 < 0.0) || (d3 < 0.0)
        val hasPos = (d1 > 0.0) || (d2 > 0.0) || (d3 > 0.0)
        return !(hasNeg && hasPos)
    }

    /** 橡皮擦命中检测：按画布空间容差从最上层笔迹逆序查找命中笔迹的 id。 */
    fun hitTestStroke(
        strokes: List<TabletopStroke>,
        canvasX: Double,
        canvasY: Double,
        tolerance: Double,
    ): String? {
        if (!canvasX.isFinite() || !canvasY.isFinite()) return null
        val baseTol = max(0.0, tolerance)
        for (i in strokes.indices.reversed()) {
            val s = strokes[i]
            val halfWidth = (if (s.width.isFinite() && s.width > 0.0) s.width else 4.0) * 0.5
            val threshold = baseTol + halfWidth
            val dist = when (s.kind) {
                TabletopStrokeKind.FREEHAND -> pointToPolylineDistance(canvasX, canvasY, s.points)
                TabletopStrokeKind.CIRCLE -> {
                    val c = fitCircle(s.points)
                    if (c != null) abs(hypot(canvasX - c.centerX, canvasY - c.centerY) - c.radius)
                    else pointToPolylineDistance(canvasX, canvasY, s.points)
                }
                TabletopStrokeKind.ARROW -> {
                    val g = arrowGeometry(s.points, s.width)
                    if (g != null) {
                        if (pointInTriangle(canvasX, canvasY, g.tip, g.headLeft, g.headRight)) {
                            0.0
                        } else {
                            minOf(
                                pointToPolylineDistance(canvasX, canvasY, g.shaft),
                                pointToSegmentDistance(
                                    canvasX, canvasY,
                                    g.leftWing.first.first, g.leftWing.first.second,
                                    g.leftWing.second.first, g.leftWing.second.second,
                                ),
                                pointToSegmentDistance(
                                    canvasX, canvasY,
                                    g.rightWing.first.first, g.rightWing.first.second,
                                    g.rightWing.second.first, g.rightWing.second.second,
                                ),
                                pointToSegmentDistance(
                                    canvasX, canvasY,
                                    g.headLeft.first, g.headLeft.second,
                                    g.headRight.first, g.headRight.second,
                                ),
                            )
                        }
                    } else {
                        pointToPolylineDistance(canvasX, canvasY, s.points)
                    }
                }
            }
            if (dist <= threshold) return s.id
        }
        return null
    }

    // —— 圆角矩形轮廓与连续双环描边（分组框） ——

    /**
     * 生成 `XZ` 平面圆角矩形的顺时针闭合外轮廓点列。
     * `radius` 自动钳制在 `[0, min(w, h) * 0.5f]`；若半径过小则退化为 4 角点矩形。
     */
    fun roundedRectLoop(
        minX: Float,
        maxX: Float,
        minZ: Float,
        maxZ: Float,
        radius: Float,
        cornerSegments: Int = GROUP_CORNER_SEGMENTS,
    ): List<Pair<Float, Float>> {
        if (!minX.isFinite() || !maxX.isFinite() || !minZ.isFinite() || !maxZ.isFinite()) return emptyList()
        val w = maxX - minX
        val h = maxZ - minZ
        if (w <= 1e-5f || h <= 1e-5f) return emptyList()

        val r = if (radius.isFinite()) radius.coerceIn(0f, min(w, h) * 0.5f) else 0f
        if (r < 1e-4f || cornerSegments < 1) {
            return listOf(
                minX to minZ,
                maxX to minZ,
                maxX to maxZ,
                minX to maxZ,
            )
        }

        val corners = arrayOf(
            Triple(minX + r, minZ + r, PI to (1.5 * PI)),
            Triple(maxX - r, minZ + r, (1.5 * PI) to (2.0 * PI)),
            Triple(maxX - r, maxZ - r, 0.0 to (0.5 * PI)),
            Triple(minX + r, maxZ - r, (0.5 * PI) to PI),
        )
        val out = ArrayList<Pair<Float, Float>>(4 * (cornerSegments + 1))
        for ((cx, cz, range) in corners) {
            val (a0, a1) = range
            for (i in 0..cornerSegments) {
                val t = i.toDouble() / cornerSegments
                val a = a0 + (a1 - a0) * t
                val px = cx + r * cos(a).toFloat()
                val pz = cz + r * sin(a).toFloat()
                val last = out.lastOrNull()
                if (last == null || hypot((px - last.first).toDouble(), (pz - last.second).toDouble()) > 1e-5) {
                    out += px to pz
                }
            }
        }
        if (out.size >= 2) {
            val f = out.first()
            val l = out.last()
            if (hypot((f.first - l.first).toDouble(), (f.second - l.second).toDouble()) <= 1e-5) {
                out.removeAt(out.lastIndex)
            }
        }
        return out
    }

    /**
     * 生成圆角矩形边框的外环与内环点列（两者严格等长，供三角形带直接缝合，无拐角叠加）。
     * 当 `r < halfStroke` 时内环圆角塌缩到内矩形对应角点，防止内环翻折自交。
     */
    fun roundedRectBorderRings(
        minX: Float,
        maxX: Float,
        minZ: Float,
        maxZ: Float,
        radius: Float,
        halfStroke: Float,
        cornerSegments: Int = GROUP_CORNER_SEGMENTS,
    ): Pair<List<Pair<Float, Float>>, List<Pair<Float, Float>>> {
        if (!minX.isFinite() || !maxX.isFinite() || !minZ.isFinite() || !maxZ.isFinite()) {
            return emptyList<Pair<Float, Float>>() to emptyList()
        }
        val w = maxX - minX
        val h = maxZ - minZ
        if (w <= 1e-5f || h <= 1e-5f) return emptyList<Pair<Float, Float>>() to emptyList()

        val hw = if (halfStroke.isFinite()) halfStroke.coerceIn(0f, min(w, h) * 0.45f) else 0f
        if (hw <= 1e-6f) return emptyList<Pair<Float, Float>>() to emptyList()

        val r = if (radius.isFinite()) radius.coerceIn(0f, min(w, h) * 0.5f) else 0f
        if (r < 1e-4f || cornerSegments < 1) {
            val outer = listOf(
                (minX - hw) to (minZ - hw),
                (maxX + hw) to (minZ - hw),
                (maxX + hw) to (maxZ + hw),
                (minX - hw) to (maxZ + hw),
            )
            val inner = listOf(
                (minX + hw) to (minZ + hw),
                (maxX - hw) to (minZ + hw),
                (maxX - hw) to (maxZ - hw),
                (minX + hw) to (maxZ - hw),
            )
            return outer to inner
        }

        val innerCorners = arrayOf(
            (minX + hw) to (minZ + hw),
            (maxX - hw) to (minZ + hw),
            (maxX - hw) to (maxZ - hw),
            (minX + hw) to (maxZ - hw),
        )
        val corners = arrayOf(
            Triple(minX + r, minZ + r, PI to (1.5 * PI)),
            Triple(maxX - r, minZ + r, (1.5 * PI) to (2.0 * PI)),
            Triple(maxX - r, maxZ - r, 0.0 to (0.5 * PI)),
            Triple(minX + r, maxZ - r, (0.5 * PI) to PI),
        )
        val capacity = 4 * (cornerSegments + 1)
        val outer = ArrayList<Pair<Float, Float>>(capacity)
        val inner = ArrayList<Pair<Float, Float>>(capacity)
        val rOut = r + hw
        val rIn = r - hw

        for (cIdx in corners.indices) {
            val (cx, cz, range) = corners[cIdx]
            val (a0, a1) = range
            val collapsedInner = innerCorners[cIdx]
            for (i in 0..cornerSegments) {
                val t = i.toDouble() / cornerSegments
                val a = a0 + (a1 - a0) * t
                val ca = cos(a).toFloat()
                val sa = sin(a).toFloat()
                outer += (cx + rOut * ca) to (cz + rOut * sa)
                if (rIn >= 0f) {
                    inner += (cx + rIn * ca) to (cz + rIn * sa)
                } else {
                    inner += collapsedInner
                }
            }
        }
        return outer to inner
    }
}
