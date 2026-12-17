package com.fuan.notes.ui.starfield

import android.graphics.Bitmap
import com.fuan.notes.core.starfield.PI_F
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.starfield.smoothstep
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 星图的程序化 3D 几何与贴图生成器：
 * - 全部多实体共享资源调用 `.toGlobal()`，并在 `StarFieldScene.dispose()` 统一关闭（Pitfall #17）；
 * - 写入三角形前严格校验非退化（叉积平方 >= 1e-12f）与有限坐标，防止 `INVALID_INSTANCE` 崩溃（Pitfall #19/#44）。
 */
object StarFieldProcedural {
    private const val DEGEN_EPS_SQ = 1e-12f

    private fun buildSafeMesh(
        positions: List<Vector3>,
        normals: List<Vector3>,
        tangents: List<Vector4>,
        uvs: List<Vector2>,
        rawTriangles: List<Int>,
        name: String,
    ): MeshResource {
        val cleanIndices = ArrayList<Int>(rawTriangles.size)
        var k = 0
        while (k + 2 < rawTriangles.size) {
            val i0 = rawTriangles[k]
            val i1 = rawTriangles[k + 1]
            val i2 = rawTriangles[k + 2]
            k += 3
            if (i0 == i1 || i1 == i2 || i0 == i2) continue
            val p0 = positions[i0]
            val p1 = positions[i1]
            val p2 = positions[i2]
            if (!isFinite(p0) || !isFinite(p1) || !isFinite(p2)) continue
            val ax = p1.x - p0.x; val ay = p1.y - p0.y; val az = p1.z - p0.z
            val bx = p2.x - p0.x; val by = p2.y - p0.y; val bz = p2.z - p0.z
            val cx = ay * bz - az * by
            val cy = az * bx - ax * bz
            val cz = ax * by - ay * bx
            if (cx * cx + cy * cy + cz * cz < DEGEN_EPS_SQ) continue
            cleanIndices += i0; cleanIndices += i1; cleanIndices += i2
        }
        val model = MeshModel(
            positions = positions,
            triangleIndices = cleanIndices,
            normals = normals,
            tangents = tangents,
            uv0 = uvs,
        )
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model = model, name = name)
    }

    private fun isFinite(v: Vector3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

    /**
     * 单位 UV 球体（半径 1.0 m，供缩放至各星核/晶球使用），无极点退化三角形。
     */
    fun createSphereMesh(rings: Int, segments: Int, name: String, radius: Float = 1f): MeshResource {
        val positions = ArrayList<Vector3>()
        val normals = ArrayList<Vector3>()
        val tangents = ArrayList<Vector4>()
        val uvs = ArrayList<Vector2>()
        for (r in 0..rings) {
            val v = r.toFloat() / rings
            val phi = v * PI_F
            val y = cos(phi)
            val sinPhi = sin(phi)
            for (s in 0..segments) {
                val u = s.toFloat() / segments
                val theta = u * 2f * PI_F
                val sinTh = sin(theta)
                val cosTh = cos(theta)
                val nx = sinPhi * cosTh
                val ny = y
                val nz = sinPhi * sinTh
                positions += Vector3(nx * radius, ny * radius, nz * radius)
                normals += Vector3(nx, ny, nz)
                tangents += Vector4(-sinTh, 0f, cosTh, 1f)
                // v = 0 对应图底边，v = 1 对应图顶边
                uvs += Vector2(u, 1f - v)
            }
        }
        return buildSafeMesh(positions, normals, tangents, uvs, sphereIndices(rings, segments).asList(), name)
    }

    private fun sphereIndices(rings: Int, segments: Int): IntArray {
        val indices = IntArray(6 * (rings - 1) * segments)
        var offset = 0
        val stride = segments + 1
        for (r in 0 until rings) {
            for (s in 0 until segments) {
                val a = r * stride + s
                val b = (r + 1) * stride + s
                val c = (r + 1) * stride + s + 1
                val d = r * stride + s + 1
                if (r != 0) {
                    indices[offset++] = a; indices[offset++] = d; indices[offset++] = b
                }
                if (r != rings - 1) {
                    indices[offset++] = b; indices[offset++] = d; indices[offset++] = c
                }
            }
        }
        check(offset == indices.size)
        return indices
    }

    /** 后台只计算天球数据。按方向采样三维噪声，接缝和两极共用相同的颜色。 */
    class SkyDome {
        private val rings = 192
        private val segments = 384
        private val radius = 42f
        private val indices = sphereIndices(rings, segments)
        private val directions = Array((rings + 1) * (segments + 1)) { i ->
            val ring = i / (segments + 1)
            val phi = PI_F * ring / rings
            val theta = 2f * PI_F * (i % (segments + 1) % segments) / segments
            val horizontal = if (ring == rings) 0f else sin(phi)
            V3(horizontal * cos(theta), cos(phi), horizontal * sin(theta))
        }
        private val colors = IntArray(directions.size) { dustColor(directions[it]) }

        // 尘带与远星共享倾角。顶点色构成暗蓝黑底色和稀薄的蓝灰尘带。
        private fun dustColor(d: V3): Int {
            val warp = fbm3(d.x * 3f, d.y * 3f, d.z * 3f) - 0.44f
            val latitude = d.dot(DUST_NORMAL) + warp * 0.36f
            val band = smoothstep(1f - abs(latitude) / 0.38f)
            val grain = fbm3(d.x * 9f, d.y * 9f, d.z * 9f)
            val lane = smoothstep(1f - abs(latitude + grain * 0.12f - 0.05f) / 0.10f)
            val dust = band * (0.18f + grain) * (1f - 0.58f * lane)
            return StarFieldAtlas.pack(
                0.055f + 0.27f * dust,
                0.080f + 0.46f * dust,
                0.145f + 0.80f * dust,
            )
        }

        fun createMesh(): MeshResource {
            val dome = StarDynMesh("starfield.dome", directions.size, indices, radius)
            directions.forEachIndexed { i, d ->
                dome.vertex(i, d.x * radius, d.y * radius, d.z * radius, 0f, 0f, colors[i])
            }
            dome.upload()
            return dome.mesh.apply { toGlobal() }
        }
    }

    // 银道坐标的三个正交轴，远星与尘带在同一个方向上聚集。
    val DUST_NORMAL = V3(0.514f, 0.823f, -0.242f).normalized()

    /** 消耗调用方在后台生成的像素图，创建全局纹理后回收 Bitmap。 */
    fun uploadTexture(bitmap: Bitmap, colorSpace: TextureColorSpace): TextureResource = try {
        TextureResource.create(
            bitmap,
            TextureCreateOption().apply { this.colorSpace = colorSpace },
        ).apply { toGlobal() }
    } finally {
        if (!bitmap.isRecycled) bitmap.recycle()
    }

    /** 中性 1 × 1 反照率图。天穹的颜色与尘埃由网格顶点生成。 */
    fun createDomeWhiteBitmap(): Bitmap =
        Bitmap.createBitmap(intArrayOf(android.graphics.Color.WHITE), 1, 1, Bitmap.Config.ARGB_8888)

    /** 后台生成程序化晶球柔和光泽表面贴图（256 × 256）。 */
    fun createStarSurfaceBitmap(): Bitmap {
        val n = 256
        val pixels = IntArray(n * n)
        for (y in 0 until n) {
            val v = y.toFloat() / n
            val phi = v * PI_F
            val sp = sin(phi)
            val cp = cos(phi)
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val th = u * 2f * PI_F
                val sx = sp * cos(th); val sy = cp; val sz = sp * sin(th)
                val swirl = fbm3(sx * 3.4f + 2f, sy * 4.2f, sz * 3.4f - 1f)
                val lum = (0.76f + 0.24f * swirl).coerceIn(0f, 1f)
                val b = (lum * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[y * n + x] = (0xFF shl 24) or (b shl 16) or (b shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
    }

    /** 后台生成程序化微凸起切线空间法线贴图（256 × 256）。 */
    fun createStarNormalBitmap(): Bitmap {
        val n = 256
        val height = FloatArray(n * n)
        for (y in 0 until n) {
            val v = y.toFloat() / n
            val phi = v * PI_F
            val sp = sin(phi)
            val cp = cos(phi)
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val th = u * 2f * PI_F
                height[y * n + x] = fbm3(sp * cos(th) * 5f, cp * 5f, sp * sin(th) * 5f)
            }
        }
        val pixels = IntArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val hL = height[y * n + ((x - 1 + n) % n)]
            val hR = height[y * n + ((x + 1) % n)]
            val hD = height[max(0, y - 1) * n + x]
            val hU = height[min(n - 1, y + 1) * n + x]
            val nx = ((hL - hR) * 1.4f).coerceIn(-0.6f, 0.6f)
            val ny = ((hD - hU) * 1.4f).coerceIn(-0.6f, 0.6f)
            val nz = sqrt(max(0f, 1f - nx * nx - ny * ny))
            val r = ((nx * 0.5f + 0.5f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = ((ny * 0.5f + 0.5f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = ((nz * 0.5f + 0.5f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            pixels[y * n + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
    }

    private fun hash3(ix: Int, iy: Int, iz: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + iz * 2147483647
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h ushr 8).toFloat() / (1 shl 24).toFloat()
    }

    private fun noise3(x: Float, y: Float, z: Float): Float {
        val ix = floor(x).toInt(); val iy = floor(y).toInt(); val iz = floor(z).toInt()
        val fx = x - ix; val fy = y - iy; val fz = z - iz
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val uz = fz * fz * (3f - 2f * fz)
        fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
        val c000 = hash3(ix, iy, iz); val c100 = hash3(ix + 1, iy, iz)
        val c010 = hash3(ix, iy + 1, iz); val c110 = hash3(ix + 1, iy + 1, iz)
        val c001 = hash3(ix, iy, iz + 1); val c101 = hash3(ix + 1, iy, iz + 1)
        val c011 = hash3(ix, iy + 1, iz + 1); val c111 = hash3(ix + 1, iy + 1, iz + 1)
        return lerp(
            lerp(lerp(c000, c100, ux), lerp(c010, c110, ux), uy),
            lerp(lerp(c001, c101, ux), lerp(c011, c111, ux), uy),
            uz,
        )
    }

    private fun fbm3(x: Float, y: Float, z: Float): Float {
        var v = 0f
        var amp = 0.5f
        var freq = 1f
        for (o in 0 until 3) {
            v += amp * noise3(x * freq, y * freq, z * freq)
            freq *= 2.05f
            amp *= 0.5f
        }
        return v
    }
}
