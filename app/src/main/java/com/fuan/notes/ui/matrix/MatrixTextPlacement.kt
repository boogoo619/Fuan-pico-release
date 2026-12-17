package com.fuan.notes.ui.matrix

import kotlin.math.cos
import kotlin.math.sin

/**
 * 房间净空视锥测距器：将房间三角形精确裁剪到五面视锥内（零列表分配），
 * 供空中近景雨柱与记忆残响在布置前检测障碍距离，避免穿过墙体或桌面。
 */
internal object MatrixTextPlacement {
    private const val GAP = 0.06f
    private const val EYE_MARGIN = 0.05f
    private const val DROP = 0.05f
    private const val DEFAULT_DISTANCE = 1.2f
    private const val CONE_CELL = 0.022f
    private const val CONE_COLUMNS = 50f
    private const val CONE_TRACKING = 0.11f
    private const val CONE_LINE_SPACING = 1.5f
    private const val CONE_FLOAT = 0.038f
    private const val CONE_ROWS = 12.5f

    fun clearDistanceAll(
        rooms: List<RoomTriangles>,
        eye: P3,
        yaw: Float,
        distance: Float = DEFAULT_DISTANCE,
        elevationSlope: Float = 0f,
        scale: Float = 1f,
    ): Float {
        var nearest = distance
        for (room in rooms) {
            val d = clearDistance(room, eye, yaw, nearest, elevationSlope, scale)
            if (d < nearest) nearest = d
            if (nearest <= 0f) return 0f
        }
        return nearest
    }

    /** 单块网格净空测距（零对象分配 Sutherland-Hodgman 五平面多边形裁剪）。 */
    fun clearDistance(
        room: RoomTriangles,
        eye: P3,
        yaw: Float,
        distance: Float = DEFAULT_DISTANCE,
        elevationSlope: Float = 0f,
        scale: Float = 1f,
    ): Float {
        if (room.triangleCount == 0) return distance
        val size = CONE_CELL
        val nearestGlyph = (distance - CONE_FLOAT * scale).coerceAtLeast(0.01f)
        val horizontal = (size * (1f + CONE_TRACKING) * CONE_COLUMNS / 2f + size) * scale / nearestGlyph
        val vertical = ((CONE_ROWS + 1f) * size * CONE_LINE_SPACING + DROP) * scale / nearestGlyph
        val c = cos(yaw); val s = sin(yaw)

        // 栈上双缓冲多边形数组（最多 3 + 5 = 8 个顶点，每个顶点 x, y, z 三个 float）
        var polyA = FloatArray(30)
        var polyB = FloatArray(30)
        val pos = room.positions
        val idx = room.indices
        var nearest = distance + GAP

        for (face in 0 until room.triangleCount) {
            val base = face * 3
            var allBeyond = true
            for (k in 0..2) {
                val vi = idx[base + k] * 3
                val px = pos[vi] - eye.x
                val py = pos[vi + 1] - eye.y
                val pz = pos[vi + 2] - eye.z
                val depth = -s * px - c * pz
                if (depth < nearest) allBeyond = false
                polyA[k * 3] = c * px - s * pz
                polyA[k * 3 + 1] = py - elevationSlope * depth
                polyA[k * 3 + 2] = depth
            }
            if (allBeyond) continue

            var count = 3
            for (planeId in 0..4) {
                if (count == 0) break
                var allIn = true
                var noneIn = true
                for (v in 0 until count) {
                    val d = evalPlane(planeId, polyA[v * 3], polyA[v * 3 + 1], polyA[v * 3 + 2], horizontal, vertical)
                    if (d >= 0f) noneIn = false else allIn = false
                }
                if (noneIn) { count = 0; break }
                if (allIn) continue

                var outCount = 0
                var prevIdx = (count - 1) * 3
                var prevD = evalPlane(planeId, polyA[prevIdx], polyA[prevIdx + 1], polyA[prevIdx + 2], horizontal, vertical)
                for (v in 0 until count) {
                    val curIdx = v * 3
                    val curD = evalPlane(planeId, polyA[curIdx], polyA[curIdx + 1], polyA[curIdx + 2], horizontal, vertical)
                    if ((prevD < 0f) != (curD < 0f)) {
                        val t = prevD / (prevD - curD)
                        val o = outCount * 3
                        polyB[o] = polyA[prevIdx] + (polyA[curIdx] - polyA[prevIdx]) * t
                        polyB[o + 1] = polyA[prevIdx + 1] + (polyA[curIdx + 1] - polyA[prevIdx + 1]) * t
                        polyB[o + 2] = polyA[prevIdx + 2] + (polyA[curIdx + 2] - polyA[prevIdx + 2]) * t
                        outCount++
                    }
                    if (curD >= 0f) {
                        val o = outCount * 3
                        polyB[o] = polyA[curIdx]
                        polyB[o + 1] = polyA[curIdx + 1]
                        polyB[o + 2] = polyA[curIdx + 2]
                        outCount++
                    }
                    prevIdx = curIdx
                    prevD = curD
                }
                val swap = polyA; polyA = polyB; polyB = swap
                count = outCount
            }
            for (v in 0 until count) {
                val z = polyA[v * 3 + 2]
                if (z < nearest) nearest = z
            }
        }
        return (nearest - GAP).coerceIn(0f, distance)
    }

    private fun evalPlane(id: Int, x: Float, y: Float, z: Float, horizontal: Float, vertical: Float): Float = when (id) {
        0 -> z
        1 -> z * horizontal + EYE_MARGIN + x
        2 -> z * horizontal + EYE_MARGIN - x
        3 -> z * vertical + y
        else -> z * vertical - y
    }
}
