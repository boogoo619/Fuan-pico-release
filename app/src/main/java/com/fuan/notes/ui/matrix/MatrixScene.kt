package com.fuan.notes.ui.matrix

import android.graphics.Bitmap
import android.util.Log
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.mesh.MeshAnchor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * 矩阵模式的合批实体树（全部 ECS 操作在主线程调用）：
 *
 * ```
 * root（MatrixRoot）
 * ├── blackRoomEntity   全屋合并后的单块不透明纯黑遮挡网格（写深度，保证真实家具遮挡远处墙面代码与雨丝）
 * ├── roomGlyphEntity   全屋稀疏活跃荧光字符池（单网格 ≤ 18,000 方片，混入当前笔记 38 字，加法混合 + 背面剔除）
 * ├── fxGlyphEntity     72/90 FPS 满帧空间特效池（近景掌心挡雨分流主雨柱 + 远景雨 + 52 关节代码之手 + 子弹时间冲击波）
 * ├── echoEntity        72/90 FPS 满帧空中记忆残响池（笔记标题/双链/短句雨凝成句、呼吸、触碰碎裂与子弹时间齐现）
 * ├── phoneStageRoot    左手翻掌浮现的复古 WE-500 老式硬连线话筒（纯黑胶木内芯 + 螺旋电话线，表皮流码在 fxGlyphEntity）
 * │   ├── phoneHit      胶木听筒本体 + 胶囊/盒碰撞体 + 注视高亮（触碰、注视捏合或贴耳接听退场）
 * │   └── phoneCord     顺重力垂坠的 5.5 圈三维螺旋电话线（随手势轻摆）
 * ├── leftHandAudio     左手 3D 空间音源（ObjectAudioComponent，雨滴落手 / 子弹时间静止与滴答 / 恢复）
 * ├── rightHandAudio    右手 3D 空间音源（ObjectAudioComponent，雨滴落手 / 子弹时间静止与滴答 / 恢复）
 * └── exitButton        无手部追踪时的兜底「[ 退出矩阵 ]」按钮
 * ```
 */
class MatrixScene {
    val root = Entity().apply { setName("MatrixRoot") }

    /** 进入时的参考位置、地面高度与水平朝向。 */
    var viewer = P3(0f, 1.4f, 0f)
        private set
    var floorY = 0f
        private set
    var yaw = 0f
        private set

    // 全局共享材质与纹理（toGlobal 避免替换子实体时被引擎误关；首帧用 0.1ms 占位黑图，随后由后台编织好的笔记图集热替换）
    private var roomTexture: TextureResource = TextureResource(MatrixRoomAtlas.placeholderBitmap()).apply { toGlobal() }
    private val roomMaterial: UnlitMaterial = GlyphMesh.roomPhosphorMaterial(roomTexture).apply { toGlobal() }
    private val fxMaterial: UnlitMaterial = GlyphMesh.fxAdditiveMaterial(roomTexture).apply { toGlobal() }
    private val blackMaterial: UnlitMaterial = GlyphMesh.blackMaterial().apply { toGlobal() }

    // —— 全局合批网格 ——
    private var blackRoomEntity: Entity? = null
    val roomGlyphMesh = GlyphMesh(
        "matrix.room.pool",
        MatrixTuning.ROOM_POOL_CAP,
        GlyphMesh.bounds(P3(-25f, -5f, -25f), P3(25f, 10f, 25f)),
    )
    val fxGlyphMesh = GlyphMesh(
        "matrix.fx.pool",
        MatrixTuning.FX_POOL_CAP,
        GlyphMesh.bounds(P3(-20f, -5f, -20f), P3(20f, 10f, 20f)),
    )
    private val roomGlyphEntity = Entity().apply {
        setName("MatrixRoomPool")
        components.set(ModelComponent(roomGlyphMesh.mesh, roomMaterial))
    }
    private val fxGlyphEntity = Entity().apply {
        setName("MatrixFxPool")
        components.set(ModelComponent(fxGlyphMesh.mesh, fxMaterial))
    }

    /** 当前各网格块的三角网格，合并编译为 [roomField] 与单块 [blackRoomEntity]。 */
    private val chunks = LinkedHashMap<String, RoomTriangles>()
    @Volatile var roomField: RoomField? = null
        private set
    @Volatile var airField: AirField? = null
        private set
    var roomRevision = 0L
        private set

    // —— 近景笔记原文主雨柱与掌心挡雨分流物理池 ——
    internal val heroRain = MatrixHeroRain()

    // —— 空中「记忆残响」高清图集与粒子碎裂控制器 ——
    private var echoEntity: Entity? = null
    private var echoTexture: TextureResource? = null
    private var echoMaterial: UnlitMaterial? = null
    internal var echoMesh: GlyphMesh? = null
        private set
    internal var echoes: MatrixEchoController? = null
        private set

    // —— 左手老式硬连线话筒（退出仪式，无提示文字） ——
    val phoneStageRoot = Entity().apply { setName("MatrixPhoneRoot"); enabled = false }
    val phoneHit = Entity().apply { setName("MatrixPhoneHandset") }
    private val phoneCordEntity = Entity().apply { setName("MatrixPhoneCord") }
    private enum class PhoneVisualPhase { HIDDEN, LIVE, DISMISSING, ANSWERED }
    private var phonePhase = PhoneVisualPhase.HIDDEN
    private var phoneLiveSince = 0f
    private var phoneOutSince = 0f
    private var smoothPhonePos: P3? = null
    private var prevPhonePos: P3? = null
    private var smoothPhoneAxis = P3.UP
    private var smoothPhoneFace = P3(0f, 0f, 1f)
    private var cordSwayX = 0f
    private var cordSwayZ = 0f
    private var cordVelX = 0f
    private var cordVelZ = 0f

    // —— 手部 3D 空间音频（雨滴落手 / 子弹时间静止与滴答 / 时间恢复） ——
    private val handAudio = MatrixHandAudio()
    private var disposed = false

    lateinit var exitButton: Entity
        private set

    // —— 世界 → Stage 快速刚体基向量缓存（每帧仅调 4 次 JNI，供 52 个手追关节零开销转换） ——
    private var basisOrigin = P3.ZERO
    private var basisX = P3(1f, 0f, 0f)
    private var basisY = P3(0f, 1f, 0f)
    private var basisZ = P3(0f, 0f, 1f)
    private var basisReady = false

    fun build(
        exitPanel: AttachmentPanelComponent,
    ) {
        root.addChild(roomGlyphEntity)
        root.addChild(fxGlyphEntity)

        exitButton = Entity().apply { setName("MatrixExit"); components.set(exitPanel); enabled = false }
        root.addChild(exitButton)

        buildPalmPhone()
        root.addChild(phoneStageRoot)
        handAudio.attachTo(root)
        refreshWorldBasis()
    }

    private fun buildPalmPhone() {
        runCatching {
            val handsetMesh = MatrixPhoneModel.handsetMesh()
            // 纯黑无光照遮挡体：自身不可见，只挡住身后的代码与背面字符；不挂系统注视高亮，避免出现塑料质感的泛白描边
            phoneHit.components.set(ModelComponent(handsetMesh, MatrixPhoneModel.occluderMaterial()))
            phoneHit.components.set(InteractableComponent())
            phoneHit.components.set(
                CollisionComponent(
                    collisionShape = listOf(ShapeResource.createBox(Vector3(0.085f, 0.185f, 0.080f))),
                    physicsMaterial = PhysicsMaterialResource(),
                ),
            )
            phoneStageRoot.addChild(phoneHit)

            val cordMesh = MatrixPhoneModel.cordMesh()
            phoneCordEntity.components.set(ModelComponent(cordMesh, MatrixPhoneModel.occluderMaterial()))
            phoneStageRoot.addChild(phoneCordEntity)
        }.onFailure { Log.w(MatrixLauncher.TAG, "掌心老式话筒创建失败：${it.message}") }
    }

    /** 每帧在主线程刷新一次世界→Stage 基向量。 */
    fun refreshWorldBasis() {
        val o = root.convertPositionFrom(Vector3(0f, 0f, 0f), null)
        val px = root.convertPositionFrom(Vector3(1f, 0f, 0f), null)
        val py = root.convertPositionFrom(Vector3(0f, 1f, 0f), null)
        val pz = root.convertPositionFrom(Vector3(0f, 0f, 1f), null)
        basisOrigin = P3(o.x, o.y, o.z)
        basisX = P3(px.x - o.x, px.y - o.y, px.z - o.z)
        basisY = P3(py.x - o.x, py.y - o.y, py.z - o.z)
        basisZ = P3(pz.x - o.x, pz.y - o.y, pz.z - o.z)
        basisReady = true
    }

    /** 零 JNI 调用的世界坐标 → Stage 坐标转换（线程安全读快照）。 */
    fun worldToStage(v: Vector3): P3 {
        if (!basisReady) return stagePoint(v)
        val o = basisOrigin; val ex = basisX; val ey = basisY; val ez = basisZ
        return P3(
            o.x + ex.x * v.x + ey.x * v.y + ez.x * v.z,
            o.y + ex.y * v.x + ey.y * v.y + ez.y * v.z,
            o.z + ex.z * v.x + ey.z * v.y + ez.z * v.z,
        )
    }

    fun stagePoint(p: Vector3): P3 = root.convertPositionFrom(p, null).let { P3(it.x, it.y, it.z) }

    fun stageDirection(rotation: Quat, localDir: Vector3 = Vector3(0f, 0f, -1f)): P3 {
        val f = root.convertRotationFrom(rotation, null).rotateVector(localDir)
        return P3(f.x, f.y, f.z).normalized()
    }

    /** 记下进入时的头部位姿，初始化兜底退出锚点。 */
    fun placeUser(position: Vector3?, rotation: Quat?) {
        refreshWorldBasis()
        if (position != null && rotation != null) {
            val p = root.convertPositionFrom(position, null)
            val f = root.convertRotationFrom(rotation, null).rotateVector(Vector3(0f, 0f, -1f))
            yaw = if (f.x * f.x + f.z * f.z < 1e-6f) 0f else atan2(-f.x, -f.z)
            viewer = P3(p.x, p.y, p.z)
        } else {
            viewer = P3(0f, 1.4f, 0f)
            yaw = 0f
        }
        floorY = if (viewer.y in 0.4f..2.3f) 0f else viewer.y - 1.4f
        Log.i(MatrixLauncher.TAG, "用户：$viewer 朝向 ${Math.toDegrees(yaw.toDouble()).toInt()}° 地面 $floorY")
        place(exitButton, fromUser(P3(0f, viewer.y - floorY - 0.50f, -0.80f)), pitch = -0.50f)
    }

    /**
     * 更新左手老式硬连线话筒：
     * - 只维护纯黑遮挡体与电话线的位姿，形体与动画全部交给 [MatrixPhoneFx] 的表面代码；
     * - 浮现、取消与接通都**不做任何缩放**：浮现是代码雨落成形，取消是代码化雨坠落；
     * - 接通瞬间冻结话筒位姿，它成为「被线路带走」旋涡的汇点（[MatrixExitVortex]），之后手怎么动都不影响；
     * - 振铃微颤同时作用于遮挡体与代码表皮的同一组基向量，字符始终贴合曲面。
     */
    internal fun updatePalmPhone(
        state: MatrixGestures.PhoneExitState,
        position: P3?,
        axis: P3,
        faceDir: P3,
        earApproach: Float,
        ringAge: Float,
        realTime: Float,
        dt: Float,
    ): PhoneFxVisual? {
        val clampedDt = dt.coerceIn(0.001f, 0.08f)
        val ringing = (state == MatrixGestures.PhoneExitState.RINGING || state == MatrixGestures.PhoneExitState.RAISING) &&
            position != null
        when {
            state == MatrixGestures.PhoneExitState.ANSWERING -> {
                if (phonePhase == PhoneVisualPhase.LIVE || phonePhase == PhoneVisualPhase.DISMISSING) {
                    phonePhase = PhoneVisualPhase.ANSWERED
                    phoneOutSince = realTime
                }
            }
            ringing -> {
                if (phonePhase != PhoneVisualPhase.LIVE) {
                    if (phonePhase == PhoneVisualPhase.HIDDEN || smoothPhonePos == null) {
                        smoothPhonePos = position
                        prevPhonePos = null
                        smoothPhoneAxis = axis.normalized()
                        smoothPhoneFace = faceDir.normalized()
                        cordSwayX = 0f; cordSwayZ = 0f; cordVelX = 0f; cordVelZ = 0f
                    }
                    phonePhase = PhoneVisualPhase.LIVE
                    phoneLiveSince = realTime
                }
            }
            else -> {
                if (phonePhase == PhoneVisualPhase.LIVE) {
                    phonePhase = PhoneVisualPhase.DISMISSING
                    phoneOutSince = realTime
                }
            }
        }
        val outAge = realTime - phoneOutSince
        if (phonePhase == PhoneVisualPhase.DISMISSING && outAge > MatrixPhoneFx.DISMISS_DURATION) phonePhase = PhoneVisualPhase.HIDDEN
        if (phonePhase == PhoneVisualPhase.ANSWERED && outAge > MatrixPhoneFx.ANSWER_DURATION + 0.25f) phonePhase = PhoneVisualPhase.HIDDEN
        if (phonePhase == PhoneVisualPhase.HIDDEN) {
            phoneStageRoot.enabled = false
            smoothPhonePos = null
            prevPhonePos = null
            return null
        }

        val live = phonePhase == PhoneVisualPhase.LIVE
        if (live && position != null) {
            val cur = smoothPhonePos ?: position
            val kPos = 1f - exp(-22f * clampedDt)
            val kRot = 1f - exp(-14f * clampedDt)
            smoothPhoneAxis = (smoothPhoneAxis + (axis - smoothPhoneAxis) * kRot).normalized()
            val blendedFace = (smoothPhoneFace + (faceDir - smoothPhoneFace) * kRot).normalized()
            smoothPhoneFace = (blendedFace - smoothPhoneAxis * blendedFace.dot(smoothPhoneAxis)).let {
                if (it.lengthSquared() < 1e-5f) faceDir.normalized() else it.normalized()
            }
            smoothPhonePos = cur + (position - cur) * kPos
        }
        val pos = smoothPhonePos ?: return null
        val liveAge = realTime - phoneLiveSince

        val ringEnv = if (live) MatrixPhoneGeometry.ringEnvelope(ringAge) else 0f
        val ringPhase = if (ringAge >= 0f) ringAge % MatrixTuning.PHONE_RING_CYCLE_S else 0f

        // 正交基 + 20 Hz 电磁铃锤微颤（约 ±1.1°，同时作用于遮挡体与代码表皮）
        var ey = smoothPhoneAxis
        val ez = smoothPhoneFace
        var ex = ey.cross(ez).let { if (it.lengthSquared() < 1e-6f) P3(1f, 0f, 0f) else it.normalized() }
        val buzz = if (ringEnv > 0.01f) sin(realTime * 2f * PI.toFloat() * 20f) * ringEnv * 0.020f else 0f
        if (buzz != 0f) {
            val c = cos(buzz); val s = sin(buzz)
            val nex = ex * c + ey * s
            val ney = ey * c - ex * s
            ex = nex; ey = ney
        }
        val bobY = if (live) 0.0018f * sin(realTime * 2.1f) * (1f - earApproach) else 0f
        val drawPos = P3(pos.x, pos.y + bobY, pos.z) + ex * (buzz * 0.05f)
        val quat = MatrixPhoneModel.basisToQuat(ex, ey, ez)

        // 螺旋电话线顺世界重力垂坠，带弹簧阻尼惯性摆动；离场后不再受手牵动，自然回摆
        val prev = prevPhonePos
        val velX = if (live && prev != null) ((pos.x - prev.x) / clampedDt).coerceIn(-2.2f, 2.2f) else 0f
        val velZ = if (live && prev != null) ((pos.z - prev.z) / clampedDt).coerceIn(-2.2f, 2.2f) else 0f
        prevPhonePos = pos
        val targetSwayX = (velX * 0.24f + sin(realTime * 2.2f) * 0.035f).coerceIn(-0.42f, 0.42f)
        val targetSwayZ = (-velZ * 0.24f + cos(realTime * 1.9f) * 0.030f).coerceIn(-0.42f, 0.42f)
        cordVelX += ((targetSwayX - cordSwayX) * 32f - cordVelX * 7.5f) * clampedDt
        cordSwayX = (cordSwayX + cordVelX * clampedDt).coerceIn(-0.48f, 0.48f)
        cordVelZ += ((targetSwayZ - cordSwayZ) * 32f - cordVelZ * 7.5f) * clampedDt
        cordSwayZ = (cordSwayZ + cordVelZ * clampedDt).coerceIn(-0.48f, 0.48f)
        val sock = MatrixPhoneGeometry.CORD_SOCKET_LOCAL
        val cordSocketWorld = drawPos + ex * sock.x + ey * sock.y + ez * sock.z
        val cordQuat = Quat(Vector3(0f, 0f, 1f), cordSwayX).times(Quat(Vector3(1f, 0f, 0f), cordSwayZ))

        // 遮挡体只在代码基本凝成后出现；接通后保留到话筒自身开始收拢（它本身是纯黑的，出现与撤去都不可见）
        val occluderOn = when (phonePhase) {
            PhoneVisualPhase.LIVE -> liveAge > 0.26f
            PhoneVisualPhase.ANSWERED -> outAge < MatrixExitVortex.COLLAPSE_START + 0.04f
            PhoneVisualPhase.DISMISSING -> outAge < 0.16f
            PhoneVisualPhase.HIDDEN -> false
        }
        phoneStageRoot.enabled = true
        phoneHit.enabled = occluderOn
        phoneCordEntity.enabled = occluderOn
        placeLocal(phoneHit, drawPos, quat)
        placeLocal(phoneCordEntity, cordSocketWorld, cordQuat)

        val fxPhase = when (phonePhase) {
            PhoneVisualPhase.ANSWERED -> PhoneFxPhase.ANSWERED
            PhoneVisualPhase.DISMISSING -> PhoneFxPhase.DISMISSING
            else -> PhoneFxPhase.LIVE
        }
        val presence = when (fxPhase) {
            PhoneFxPhase.LIVE -> (liveAge / 0.35f).coerceIn(0f, 1f)
            PhoneFxPhase.ANSWERED -> (1f - (outAge - (MatrixExitVortex.COLLAPSE_START - 0.08f)) / 0.30f).coerceIn(0f, 1f)
            PhoneFxPhase.DISMISSING -> (1f - outAge / MatrixPhoneFx.DISMISS_DURATION).coerceIn(0f, 1f)
        }
        return PhoneFxVisual(
            phase = fxPhase,
            center = drawPos,
            ex = ex,
            ey = ey,
            ez = ez,
            liveAge = liveAge,
            outAge = if (fxPhase == PhoneFxPhase.LIVE) 0f else outAge,
            presence = presence,
            ringEnvelope = ringEnv,
            ringPhase = ringPhase,
            earApproach = if (live) earApproach else 0f,
            cordSocket = cordSocketWorld,
            cordSwayX = cordSwayX,
            cordSwayZ = cordSwayZ,
            floorY = floorY,
        )
    }

    fun fromUser(p: P3): P3 {
        val c = cos(yaw); val s = sin(yaw)
        return P3(viewer.x + p.x * c + p.z * s, floorY + p.y, viewer.z - p.x * s + p.z * c)
    }

    fun virtualRoom(): RoomTriangles {
        val src = VirtualRoom.triangles()
        val out = FloatArray(src.positions.size)
        for (i in 0 until src.positions.size / 3) {
            val q = fromUser(src.p(i))
            out[i * 3] = q.x; out[i * 3 + 1] = q.y; out[i * 3 + 2] = q.z
        }
        return RoomTriangles(out, src.indices, src.classes)
    }

    fun anchorPose(anchor: MeshAnchor): Pair<P3, FloatArray> {
        val t = anchor.transform
        val p = root.convertPositionFrom(t.position, null)
        val q = root.convertRotationFrom(t.quaternion, null)
        return P3(p.x, p.y, p.z) to floatArrayOf(q.x, q.y, q.z, q.w)
    }

    // —— 房间合批数据更新 ——

    fun chunkIds(): Set<String> = chunks.keys.toSet()
    fun allTriangles(): List<RoomTriangles> = chunks.values.toList()

    fun putChunk(id: String, triangles: RoomTriangles) {
        if (triangles.triangleCount > 0) chunks[id] = triangles else chunks.remove(id)
        roomRevision++
    }

    fun removeChunk(id: String): Boolean {
        val removed = chunks.remove(id) != null
        if (removed) roomRevision++
        return removed
    }

    internal fun updateAirField(air: AirField?) {
        airField = air
    }

    /** 应用后台编译好的全局房间场、空中雨场、合并黑色遮挡网格，并按真实桌地高度刷新近景主雨柱（主线程）。 */
    internal fun commitCompiledRoom(
        field: RoomField?,
        air: AirField?,
        mergedTriangles: RoomTriangles?,
        liveEye: P3,
        headForward: P3,
    ) {
        roomField = field
        airField = air
        blackRoomEntity?.let {
            root.removeChild(it)
            it.destroy(true)
        }
        blackRoomEntity = null
        if (mergedTriangles != null && mergedTriangles.triangleCount > 0) {
            blackMesh(mergedTriangles)?.let { mesh ->
                val e = Entity().apply {
                    setName("MatrixRoomBlackOccluder")
                    components.set(ModelComponent(mesh, blackMaterial))
                }
                root.addChild(e)
                blackRoomEntity = e
            }
        }
        heroRain.configureAroundUser(liveEye, headForward, floorY, allTriangles())
    }

    /**
     * 将当前笔记的三层视觉元素注入场景（主线程）：
     * 1. 热替换混入 38 个笔记字符的 [roomTexture]，使墙面、桌面、雨滴与代码之手立即流淌当前笔记文字；
     * 2. 构建/替换空中「记忆残响」独立高清图集网格与 [MatrixEchoController]；
     * 3. 将原文句序注入 [heroRain] 并在用户伸手可及处布置 14 道可掌心挡雨分流的主雨柱。
     */
    internal fun applyNoteContent(
        digest: MatrixNoteDigest,
        noteRoomBitmap: Bitmap,
        echoAtlas: MatrixEchoAtlas,
        liveEye: P3,
        headForward: P3,
    ) {
        val oldRoomTex = roomTexture
        val newRoomTex = TextureResource(noteRoomBitmap).apply { toGlobal() }
        roomMaterial.setBaseColorTexture(newRoomTex)
        fxMaterial.setBaseColorTexture(newRoomTex)
        roomTexture = newRoomTex
        runCatching { oldRoomTex.close() }

        echoEntity?.let {
            root.removeChild(it)
            it.destroy(true)
        }
        val oldEchoMat = echoMaterial
        val oldEchoTex = echoTexture
        val mesh = GlyphMesh(
            "matrix.echoes",
            MatrixEchoController.CAPACITY,
            GlyphMesh.bounds(P3(-20f, -5f, -20f), P3(20f, 10f, 20f)),
        )
        val tex = TextureResource(echoAtlas.bitmap).apply { toGlobal() }
        val mat = GlyphMesh.crispEchoMaterial(tex).apply { toGlobal() }
        val ent = Entity().apply {
            setName("MatrixMemoryEchoes")
            components.set(ModelComponent(mesh.mesh, mat))
        }
        root.addChild(ent)
        echoMesh = mesh
        echoTexture = tex
        echoMaterial = mat
        echoEntity = ent
        echoes = MatrixEchoController(digest, echoAtlas)
        runCatching { oldEchoMat?.close() }
        runCatching { oldEchoTex?.close() }

        heroRain.setNoteDigest(digest)
        heroRain.configureAroundUser(liveEye, headForward, floorY, allTriangles())
    }

    private fun blackMesh(t: RoomTriangles): MeshResource? {
        val positions = ArrayList<Vector3>(t.positions.size / 3)
        for (i in 0 until t.positions.size / 3) positions += Vector3(t.positions[i * 3], t.positions[i * 3 + 1], t.positions[i * 3 + 2])
        val indices = ArrayList<Int>(t.indices.size)
        for (f in 0 until t.triangleCount) {
            val a = t.indices[f * 3]; val b = t.indices[f * 3 + 1]; val c = t.indices[f * 3 + 2]
            if (a == b || b == c || a == c) continue
            if ((t.p(b) - t.p(a)).cross(t.p(c) - t.p(a)).lengthSquared() < 1e-12f) continue
            indices += a; indices += b; indices += c
        }
        if (indices.isEmpty()) return null
        return runCatching {
            val model = MeshModel(positions = positions, triangleIndices = indices)
            MeshModel.validateOrThrow(model)
            MeshResource.createWithMeshModel(model = model, name = "matrix.black.merged")
        }.getOrElse { e -> Log.w(MatrixLauncher.TAG, "房间遮挡网格跳过：${e.message}"); null }
    }

    internal fun attachHandAudioAssets(assets: MatrixHandAudioAssets) {
        if (disposed) {
            assets.close()
            return
        }
        handAudio.bindAssets(assets)
    }

    internal fun updateHandAudioPosition(handSlot: Int, position: P3) {
        handAudio.updateHandPosition(handSlot, position)
    }

    internal fun playHandRipple(handSlot: Int, position: P3, speedNorm: Float): Boolean =
        handAudio.playRipple(handSlot, position, speedNorm)

    internal fun playHandFreeze(handSlot: Int, position: P3): Boolean =
        handAudio.playFreeze(handSlot, position)

    internal fun startHandFreezeTickLoop(handSlot: Int, position: P3): Boolean =
        handAudio.startFreezeTickLoop(handSlot, position)

    internal fun playHandRelease(handSlot: Int, position: P3?): Boolean =
        handAudio.playRelease(handSlot, position)

    internal fun stopHandFreeze() {
        handAudio.stopFreeze()
    }

    internal fun stopHandAudio() {
        handAudio.stopAll()
    }

    fun dispose() {
        disposed = true
        handAudio.dispose()
        chunks.clear()
        roomField = null
        airField = null
        echoes = null
        echoMesh = null
        runCatching { root.destroy(true) }
        listOfNotNull(roomMaterial, fxMaterial, blackMaterial, roomTexture, echoMaterial, echoTexture).forEach {
            runCatching { it.close() }
        }
    }

    private fun place(e: Entity, p: P3, pitch: Float = 0f, heading: Float = yaw, scale: Float = 1f) {
        val t = e.components.get<TransformComponent>() ?: TransformComponent().also { e.components.set(it) }
        t.position = Vector3(p.x, p.y, p.z)
        t.quaternion = Quat(Vector3(0f, 1f, 0f), heading).times(Quat(Vector3(1f, 0f, 0f), pitch))
        t.scaleVector = Vector3(scale, scale, scale)
    }

    private fun placeLocal(e: Entity, p: P3, q: Quat, scale: Float = 1f) {
        val t = e.components.get<TransformComponent>() ?: TransformComponent().also { e.components.set(it) }
        t.position = Vector3(p.x, p.y, p.z)
        t.quaternion = q
        t.scaleVector = Vector3(scale, scale, scale)
    }
}

fun meshAnchorTriangles(anchor: MeshAnchor, pose: Pair<P3, FloatArray>): RoomTriangles {
    val (o, q) = pose
    val qx = q[0]; val qy = q[1]; val qz = q[2]; val qw = q[3]
    val verts = anchor.vertices
    val pos = FloatArray(verts.size * 3)
    verts.forEachIndexed { i, v ->
        val tx = 2f * (qy * v.z - qz * v.y); val ty = 2f * (qz * v.x - qx * v.z); val tz = 2f * (qx * v.y - qy * v.x)
        val rx = v.x + qw * tx + (qy * tz - qz * ty)
        val ry = v.y + qw * ty + (qz * tx - qx * tz)
        val rz = v.z + qw * tz + (qx * ty - qy * tx)
        pos[i * 3] = o.x + rx; pos[i * 3 + 1] = o.y + ry; pos[i * 3 + 2] = o.z + rz
    }
    val idx = anchor.indices.toIntArray()
    val sem = anchor.semantics
    val classes = Array(idx.size / 3) { f -> sem.getOrNull(idx[f * 3])?.toSurfaceClass() ?: SurfaceClass.AUTO }
    return RoomTriangles(pos, idx, classes)
}
