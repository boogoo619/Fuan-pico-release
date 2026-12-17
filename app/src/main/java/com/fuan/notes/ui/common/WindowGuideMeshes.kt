package com.fuan.notes.ui.common

import com.fuan.notes.ui.starfield.StarFieldProcedural
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 窗口级「四重微型星仪」引路光的程序化 3D 几何工厂：
 * - 语音（正圆球）、大模型（切角八面菱晶）、决策与读取（观测圆环）、执笔与工具（倒角立方体）；
 * - 全部网格均在单位尺度（外接视觉半径约 `1.0f`）生成并严格过滤退化三角形，由调用方 `.toGlobal()` 持有并在 `finally` 关闭。
 */
internal object WindowGuideMeshes {
    private const val DEGEN_EPS_SQ = 1e-12f

    /** 语音模型：光滑正圆球（半径 1.0）。 */
    fun createSpeechSphereMesh(): MeshResource =
        StarFieldProcedural.createSphereMesh(
            rings = 20,
            segments = 32,
            name = "window.guide.speech.sphere",
            radius = 1f,
        )

    /**
     * 大语言模型：26 面切角八面菱晶（8 个六边形主晶面 + 12 个棱边倒角 + 6 个八边形顶冠，平直着色以捕捉棱面流光）。
     */
    fun createLlmOctahedronMesh(): MeshResource {
        val acc = SafeMeshAccumulator()
        val scale = 1.15f
        val e = 0.065f
        val t = 0.17f
        val u = (1f - t) * scale
        val v = (t - e) * scale
        val w = e * scale
        val signs = floatArrayOf(-1f, 1f)

        // 8 个六边形主晶面
        for (sx in signs) for (sy in signs) for (sz in signs) {
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(sx * u, sy * v, sz * w),
                    Vector3(sx * v, sy * u, sz * w),
                    Vector3(sx * w, sy * u, sz * v),
                    Vector3(sx * w, sy * v, sz * u),
                    Vector3(sx * v, sy * w, sz * u),
                    Vector3(sx * u, sy * w, sz * v),
                ),
            )
        }

        // 12 个棱边倒角矩形（XY / YZ / ZX 各 4 条）
        for (sa in signs) for (sb in signs) {
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(sa * u, sb * v, w),
                    Vector3(sa * v, sb * u, w),
                    Vector3(sa * v, sb * u, -w),
                    Vector3(sa * u, sb * v, -w),
                ),
            )
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(w, sa * u, sb * v),
                    Vector3(w, sa * v, sb * u),
                    Vector3(-w, sa * v, sb * u),
                    Vector3(-w, sa * u, sb * v),
                ),
            )
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(sb * v, w, sa * u),
                    Vector3(sb * u, w, sa * v),
                    Vector3(sb * u, -w, sa * v),
                    Vector3(sb * v, -w, sa * u),
                ),
            )
        }

        // 6 个八边形顶冠（±X / ±Y / ±Z）
        for (s in signs) {
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(s * u, v, w), Vector3(s * u, w, v),
                    Vector3(s * u, -w, v), Vector3(s * u, -v, w),
                    Vector3(s * u, -v, -w), Vector3(s * u, -w, -v),
                    Vector3(s * u, w, -v), Vector3(s * u, v, -w),
                ),
            )
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(v, s * u, w), Vector3(w, s * u, v),
                    Vector3(-w, s * u, v), Vector3(-v, s * u, w),
                    Vector3(-v, s * u, -w), Vector3(-w, s * u, -v),
                    Vector3(w, s * u, -v), Vector3(v, s * u, -w),
                ),
            )
            acc.addConvexFlatPolygon(
                listOf(
                    Vector3(v, w, s * u), Vector3(w, v, s * u),
                    Vector3(-w, v, s * u), Vector3(-v, w, s * u),
                    Vector3(-v, -w, s * u), Vector3(-w, -v, s * u),
                    Vector3(w, -v, s * u), Vector3(v, -w, s * u),
                ),
            )
        }

        return acc.build("window.guide.llm.octahedron")
    }

    /**
     * 决策与读取：位于 XY 平面（轴向 `+Z`）的厚润观测圆环（主半径 `0.84`、管半径 `0.25`，光滑法线）。
     */
    fun createJudgeTorusMesh(
        majorRadius: Float = 0.84f,
        minorRadius: Float = 0.25f,
        majorSegments: Int = 36,
        minorSegments: Int = 18,
    ): MeshResource {
        val acc = SafeMeshAccumulator()
        val stride = minorSegments + 1
        val twoPi = (2.0 * PI).toFloat()
        for (i in 0..majorSegments) {
            val theta = i.toFloat() / majorSegments * twoPi
            val cosT = cos(theta)
            val sinT = sin(theta)
            for (j in 0..minorSegments) {
                val phi = j.toFloat() / minorSegments * twoPi
                val cosP = cos(phi)
                val sinP = sin(phi)
                val nx = cosP * cosT
                val ny = cosP * sinT
                val nz = sinP
                val ring = majorRadius + minorRadius * cosP
                acc.addVertex(
                    Vector3(ring * cosT, ring * sinT, minorRadius * sinP),
                    Vector3(nx, ny, nz),
                )
            }
        }
        for (i in 0 until majorSegments) {
            for (j in 0 until minorSegments) {
                val a = i * stride + j
                val b = (i + 1) * stride + j
                val c = (i + 1) * stride + j + 1
                val d = i * stride + j + 1
                acc.addOrientedTriangle(a, b, c)
                acc.addOrientedTriangle(a, c, d)
            }
        }
        return acc.build("window.guide.judge.torus")
    }

    /**
     * 书写与工具：26 面精确凸倒角立方体（6 个正方形主面 + 12 个 45° 棱边倒角 + 8 个等边三角角面，平直着色）。
     */
    fun createToolCubeMesh(): MeshResource {
        val acc = SafeMeshAccumulator()
        val h = 0.78f
        val a = 0.60f
        val signs = floatArrayOf(-1f, 1f)

        // 6 个正方形主面
        for (s in signs) {
            acc.addConvexFlatPolygon(
                listOf(Vector3(s * h, a, a), Vector3(s * h, -a, a), Vector3(s * h, -a, -a), Vector3(s * h, a, -a)),
            )
            acc.addConvexFlatPolygon(
                listOf(Vector3(a, s * h, a), Vector3(-a, s * h, a), Vector3(-a, s * h, -a), Vector3(a, s * h, -a)),
            )
            acc.addConvexFlatPolygon(
                listOf(Vector3(a, a, s * h), Vector3(-a, a, s * h), Vector3(-a, -a, s * h), Vector3(a, -a, s * h)),
            )
        }

        // 12 个 45° 棱边倒角矩形
        for (sa in signs) for (sb in signs) {
            acc.addConvexFlatPolygon(
                listOf(Vector3(sa * h, sb * a, a), Vector3(sa * a, sb * h, a), Vector3(sa * a, sb * h, -a), Vector3(sa * h, sb * a, -a)),
            )
            acc.addConvexFlatPolygon(
                listOf(Vector3(a, sa * h, sb * a), Vector3(a, sa * a, sb * h), Vector3(-a, sa * a, sb * h), Vector3(-a, sa * h, sb * a)),
            )
            acc.addConvexFlatPolygon(
                listOf(Vector3(sb * a, a, sa * h), Vector3(sb * h, a, sa * a), Vector3(sb * h, -a, sa * a), Vector3(sb * a, -a, sa * h)),
            )
        }

        // 8 个等边三角角面
        for (sx in signs) for (sy in signs) for (sz in signs) {
            acc.addConvexFlatPolygon(
                listOf(Vector3(sx * h, sy * a, sz * a), Vector3(sx * a, sy * h, sz * a), Vector3(sx * a, sy * a, sz * h)),
            )
        }

        return acc.build("window.guide.tool.cube")
    }

    private class SafeMeshAccumulator {
        private val positions = ArrayList<Vector3>()
        private val normals = ArrayList<Vector3>()
        private val indices = ArrayList<Int>()

        fun addVertex(pos: Vector3, normal: Vector3): Int {
            positions += pos
            normals += normal
            return positions.lastIndex
        }

        /** 按质心平面极角自动排序凸多边形顶点，并按严格朝外法线做扇形三角化（平直着色）。 */
        fun addConvexFlatPolygon(rawVerts: List<Vector3>) {
            if (rawVerts.size < 3) return
            var cx = 0f; var cy = 0f; var cz = 0f
            for (v in rawVerts) {
                cx += v.x; cy += v.y; cz += v.z
            }
            val inv = 1f / rawVerts.size
            val center = Vector3(cx * inv, cy * inv, cz * inv)
            val normal = computeOutwardNormal(rawVerts, center) ?: return
            val tangent = anyPerpUnit(normal)
            val bitangent = cross(normal, tangent)
            val ordered = rawVerts.sortedBy { p ->
                val dx = p.x - center.x
                val dy = p.y - center.y
                val dz = p.z - center.z
                val u = dx * tangent.x + dy * tangent.y + dz * tangent.z
                val v = dx * bitangent.x + dy * bitangent.y + dz * bitangent.z
                atan2(v, u)
            }
            val baseIndex = positions.size
            for (p in ordered) {
                addVertex(p, normal)
            }
            for (i in 1 until ordered.size - 1) {
                addFlatTriangleIndices(baseIndex, baseIndex + i, baseIndex + i + 1, normal)
            }
        }

        fun addOrientedTriangle(i0: Int, i1: Int, i2: Int) {
            if (i0 == i1 || i1 == i2 || i0 == i2) return
            val p0 = positions[i0]; val p1 = positions[i1]; val p2 = positions[i2]
            if (!isFinite(p0) || !isFinite(p1) || !isFinite(p2)) return
            val n0 = normals[i0]; val n1 = normals[i1]; val n2 = normals[i2]
            val avgNx = n0.x + n1.x + n2.x
            val avgNy = n0.y + n1.y + n2.y
            val avgNz = n0.z + n1.z + n2.z
            val e1 = sub(p1, p0); val e2 = sub(p2, p0)
            val c = cross(e1, e2)
            if (c.x * c.x + c.y * c.y + c.z * c.z < DEGEN_EPS_SQ) return
            val d = c.x * avgNx + c.y * avgNy + c.z * avgNz
            if (d >= 0f) {
                indices += i0; indices += i1; indices += i2
            } else {
                indices += i0; indices += i2; indices += i1
            }
        }

        private fun addFlatTriangleIndices(i0: Int, i1: Int, i2: Int, normal: Vector3) {
            val p0 = positions[i0]; val p1 = positions[i1]; val p2 = positions[i2]
            if (!isFinite(p0) || !isFinite(p1) || !isFinite(p2)) return
            val c = cross(sub(p1, p0), sub(p2, p0))
            if (c.x * c.x + c.y * c.y + c.z * c.z < DEGEN_EPS_SQ) return
            val d = c.x * normal.x + c.y * normal.y + c.z * normal.z
            if (d >= 0f) {
                indices += i0; indices += i1; indices += i2
            } else {
                indices += i0; indices += i2; indices += i1
            }
        }

        fun build(name: String): MeshResource {
            val model = MeshModel(positions = positions, triangleIndices = indices, normals = normals)
            MeshModel.validateOrThrow(model)
            return MeshResource.createWithMeshModel(model = model, name = name)
        }

        private fun computeOutwardNormal(verts: List<Vector3>, center: Vector3): Vector3? {
            val p0 = verts[0]
            for (i in 1 until verts.size) {
                val e1 = sub(verts[i], p0)
                for (j in i + 1 until verts.size) {
                    val c = cross(e1, sub(verts[j], p0))
                    val len2 = c.x * c.x + c.y * c.y + c.z * c.z
                    if (len2 >= DEGEN_EPS_SQ) {
                        val inv = 1f / sqrt(len2)
                        val dotCenter = c.x * center.x + c.y * center.y + c.z * center.z
                        val sign = if (dotCenter >= 0f) inv else -inv
                        return Vector3(c.x * sign, c.y * sign, c.z * sign)
                    }
                }
            }
            return null
        }

        private fun anyPerpUnit(n: Vector3): Vector3 {
            val ref = if (kotlin.math.abs(n.y) < 0.9f) Vector3(0f, 1f, 0f) else Vector3(1f, 0f, 0f)
            val c = cross(ref, n)
            val len = sqrt(c.x * c.x + c.y * c.y + c.z * c.z).coerceAtLeast(1e-6f)
            return Vector3(c.x / len, c.y / len, c.z / len)
        }

        private fun sub(a: Vector3, b: Vector3) = Vector3(a.x - b.x, a.y - b.y, a.z - b.z)

        private fun cross(a: Vector3, b: Vector3) = Vector3(
            a.y * b.z - a.z * b.y,
            a.z * b.x - a.x * b.z,
            a.x * b.y - a.y * b.x,
        )

        private fun isFinite(v: Vector3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    }
}
