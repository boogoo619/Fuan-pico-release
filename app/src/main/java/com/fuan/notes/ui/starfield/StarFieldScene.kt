package com.fuan.notes.ui.starfield

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.GuideLightTuning
import com.fuan.notes.core.ai.GuideVec
import com.fuan.notes.core.ai.GuideWaveField
import com.fuan.notes.core.ai.GuideWaveSweep
import com.fuan.notes.core.ai.StarGroup
import com.fuan.notes.core.starfield.DEG
import com.fuan.notes.core.starfield.StarAngularBox
import com.fuan.notes.core.starfield.StarFieldArrangement
import com.fuan.notes.core.starfield.StarFieldFilter
import com.fuan.notes.core.starfield.StarFieldFilterMath
import com.fuan.notes.core.starfield.StarFieldFlight
import com.fuan.notes.core.starfield.StarFieldFront
import com.fuan.notes.core.starfield.StarFieldHash
import com.fuan.notes.core.starfield.StarFieldIgnition
import com.fuan.notes.core.starfield.StarFieldLayout
import com.fuan.notes.core.starfield.StarFieldLimits
import com.fuan.notes.core.starfield.StarFieldLook
import com.fuan.notes.core.starfield.StarFieldOverlay
import com.fuan.notes.core.starfield.StarFieldPoseMath
import com.fuan.notes.core.starfield.StarFieldTwinkle
import com.fuan.notes.core.starfield.StarFieldWrite
import com.fuan.notes.core.starfield.StarFrontDrag
import com.fuan.notes.core.starfield.StarFrontGroups
import com.fuan.notes.core.starfield.StarFrontShield
import com.fuan.notes.core.starfield.StarHitSizing
import com.fuan.notes.core.starfield.StarLinkAvoidance
import com.fuan.notes.core.starfield.StarMagnitude
import com.fuan.notes.core.starfield.StarOrb
import com.fuan.notes.core.starfield.StarPinchHit
import com.fuan.notes.core.starfield.StarPinchTarget
import com.fuan.notes.core.starfield.StarViewPose
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.starfield.angleBetween
import com.fuan.notes.data.StarFieldData
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/** 一块挂在空间里的面板（标题、组名、「放回」等）：基于真实 dt 的平滑缓动显隐。 */
class StarPanelSlot(val entity: Entity) {
    var text by mutableStateOf("")
    var memberCount by mutableStateOf(0)
    val alpha = mutableFloatStateOf(0f)
    var owner: Any? = null
    var opacity = 0f
    var target = 0f
    var hideAt: Double? = null
    var byGaze = false

    fun step(dt: Float, fadeInSec: Float = 0.28f, fadeOutSec: Float = 0.22f) {
        val inStep = if (fadeInSec <= 0f) 1f else dt / fadeInSec
        val outStep = if (fadeOutSec <= 0f) 1f else dt / fadeOutSec
        if (opacity < target) opacity = min(target, opacity + inStep)
        else if (opacity > target) opacity = max(target, opacity - outStep)
        val eased = opacity * opacity * (3f - 2f * opacity)
        if (alpha.floatValue != eased) alpha.floatValue = eased
        val on = eased > 0.002f
        if (entity.enabled != on) entity.enabled = on
    }

    fun release() {
        owner = null
        target = 0f
        opacity = 0f
        alpha.floatValue = 0f
        entity.enabled = false
        hideAt = null
    }
}

/** 场景用到的所有面板池（数量在组合时定死，见 `StarFieldStage`）。 */
class StarScenePanels(
    val titles: List<StarPanelSlot>,
    val groupNames: List<StarPanelSlot>,
    val gatherNames: List<StarPanelSlot>,
    val putBacks: List<StarPanelSlot>,
    val metersPerDp: Float,
) {
    val ptScale: Float get() = (1f / 1360f) / metersPerDp
}

/**
 * 记忆星域的 3D 渲染场景树与每帧调度：
 * - 蓝黑天球上的稀薄尘带与远景恒星；
 * - 笔记星四级精细光核（FAINT/THIRD 为锐利针点，较亮星仅有轻柔辉光）；
 * - 流星唤落曲面光迹与滞空余烬星屑 + 仅在面前（< 2.5 m）按 32 槽位池激活的 3D 悬浮晶球；
 * - 克制星座细丝（闲时零连线，悬停/聚焦文件夹/选中或单条天穹牵引丝才淡现）。
 */
class StarFieldScene(
    private val texture: TextureResource,
    private val panels: StarScenePanels,
    private val domeMesh: MeshResource,
    private val domeTexture: TextureResource,
    private val starSurfaceTex: TextureResource,
    private val starNormalTex: TextureResource,
) {
    val origin = Entity().apply { setName("starfield.origin") }
    private val sky = Entity().apply { setName("starfield.sky") }
    val sea = Entity().apply { setName("starfield.sea") }

    // —— 共享全局资源（全部 .toGlobal()，在 dispose() 中统一关闭） ——
    private val material = StarFieldAtlas.material(texture).apply { toGlobal() }
    private val domeMaterial = UnlitMaterial.create(BlendingMode.ADD).apply {
        setBaseColorTexture(domeTexture)
        setBaseColor(Color4(0f, 0f, 0f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setDepthWrite(false)
        setApplyToneMapping(false)
        toGlobal()
    }
    private val skyStarMaterial = StarFieldAtlas.material(texture).apply {
        setBaseColor(Color4(0f, 0f, 0f, 1f))
        toGlobal()
    }

    private val orbSphereMesh: MeshResource = StarFieldProcedural.createSphereMesh(18, 28, "starfield.orbSphere").apply { toGlobal() }
    private val coreSphereMesh: MeshResource = StarFieldProcedural.createSphereMesh(10, 16, "starfield.coreSphere").apply { toGlobal() }

    private val coreMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(Color4(0.97f, 0.99f, 1f, 1f))
        setDepthWrite(true)
        setApplyToneMapping(false)
        toGlobal()
    }

    // 9 文件夹色 × 2 档半透明光泽晶球 PBR 材质（NORMAL / HERO，严格 setDepthWrite(false)）
    private val shellMaterials: List<List<PhysicallyBasedMaterial>> = StarFieldAtlas.folderColors.map { rawC ->
        val c = starlightTint(rawC)
        listOf(
            // NORMAL
            PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColorTexture(starSurfaceTex)
                setNormalTexture(starNormalTex)
                setNormalScale(0.22f)
                setBaseColor(Color4(c.x * 0.34f, c.y * 0.34f, c.z * 0.34f, 1f))
                setEmissiveColor(Color4(c.x * 0.09f, c.y * 0.09f, c.z * 0.09f, 1f))
                setRoughness(0.16f)
                setMetallic(0.04f)
                setOpacity(0.36f)
                setDepthWrite(false)
                toGlobal()
            },
            // HERO（选中 / 悬停晶球）
            PhysicallyBasedMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColorTexture(starSurfaceTex)
                setNormalTexture(starNormalTex)
                setNormalScale(0.24f)
                setBaseColor(Color4(c.x * 0.45f, c.y * 0.45f, c.z * 0.45f, 1f))
                setEmissiveColor(Color4(c.x * 0.08f, c.y * 0.08f, c.z * 0.08f, 1f))
                setRoughness(0.12f)
                setMetallic(0.04f)
                setOpacity(0.29f)
                setDepthWrite(false)
                toGlobal()
            },
        )
    }

    // —— 柔和月光场景照明 ——
    private val keyLightEntity = Entity().apply {
        setName("starfield.light.key")
        components.set(PointLightComponent(Color4(0.92f, 0.96f, 1f, 1f), 1200f, 8f))
    }
    private val rimCoolEntity = Entity().apply {
        setName("starfield.light.rimCool")
        components.set(DirectionalLightComponent(Color4(0.58f, 0.75f, 0.96f, 1f), 720f, false))
    }
    private val rimFillEntity = Entity().apply {
        setName("starfield.light.rimFill")
        components.set(DirectionalLightComponent(Color4(0.76f, 0.82f, 0.94f, 1f), 420f, false))
    }

    // —— 数据 ——
    var data: StarFieldData? = null; private set
    private val graph get() = data?.graph
    var positions: MutableList<V3> = ArrayList(); private set
    var home: MutableList<V3> = ArrayList(); private set
    private var colorIndex: List<Int> = emptyList()
    private var magnitudes: List<StarMagnitude> = emptyList()
    private var baseAngularRadius: List<Float> = emptyList()
    private var orbRadii: List<Float> = emptyList()
    private var recent: List<Boolean> = emptyList()

    // —— 视角与状态 ——
    var isUserInteracting = false
    var activeFilter: StarFieldFilter? = null
        set(v) {
            if (field != v) {
                field = v
                refreshOverlay()
                constellationLinksDirty = true
            }
        }
    var focusedFolder: String?
        get() = (activeFilter as? StarFieldFilter.Folder)?.folder
        set(v) {
            activeFilter = v?.let { StarFieldFilter.Folder(it) }
        }
    var selected by mutableStateOf<Int?>(null)
        private set
    private var neighbors: List<Int> = emptyList()
    var aiRelevance: Map<String, Float>? = null; private set
    var aiGathered: Set<String>? = null; private set
    var reduceMotion = false

    private val base: StarFieldOverlay.Base
        get() {
            val g = graph ?: return StarFieldOverlay.Base()
            var visible = GuideWaveSweep.visibleRelevance(aiRelevance, revealed, waveGating)
            if (waveGating && visible?.isEmpty() == true) visible = null
            val focusedIndices = activeFilter?.let { filter ->
                StarFieldFilterMath.matchingIndices(g, filter).takeIf { it.isNotEmpty() }
            }
            return StarFieldOverlay.Base(
                relevance = visible?.mapNotNull { (k, v) -> g.indexOf[k]?.let { it to v } }?.toMap(),
                gathered = aiGathered?.mapNotNull { g.indexOf[it] }?.toSet(),
                focusedFolder = focusedIndices,
            )
        }

    // —— AI 动效 ——
    var waves: GuideWaveField? = null
    private var waveSearching = false
    private val revealed = HashSet<String>()
    private val quivers = HashMap<Int, Double>()
    private val waveGating: Boolean get() = !reduceMotion && (waveSearching || waves?.isEmpty == false)
    var skyDimTarget = 1f
    private var skyDim = 1f
    private var backgroundLight = 1f
    private val pulses = HashMap<Int, Double>()
    val pendingBirths = HashSet<String>()
    private val births = HashMap<String, Double>()

    fun setWaveSearching(on: Boolean) {
        if (on == waveSearching) return
        if (on) revealed.clear()
        val was = waveGating
        waveSearching = on
        if (was != waveGating) refreshOverlay()
    }

    /** 此刻最远的笔记星到 origin 的三维距离（米），3D 球面光波扫过全星系后再往外一点淡尽。 */
    fun farthestFrom(origin: V3): Float {
        val o = GuideVec(origin.x, origin.y, origin.z)
        return positions.maxOfOrNull { val p = rootPoint(it); GuideWaveSweep.distance3D(GuideVec(p.x, p.y, p.z), o) } ?: 12.5f
    }

    fun pulse(paths: List<String>, now: Double) {
        val g = graph ?: return
        for (p in paths) g.indexOf[p]?.let { pulses[it] = now }
        dirty = true
    }

    private fun sweepWaves(now: Double) {
        val field = waves ?: return
        if (field.isEmpty) return
        val wasGating = waveGating
        var lit = false
        val g = graph ?: return
        val d = positions.map {
            val p = rootPoint(it)
            GuideVec(p.x, p.y, p.z)
        }
        for (r in field.rings) {
            val radius = field.radius(r, now)
            val o = r.origin
            val dists = d.map { GuideWaveSweep.distance3D(it, o) }
            for (i in GuideWaveSweep.crossed(r.swept, radius, dists)) {
                quivers[i] = now
                val path = g.nodes[i].path
                if (revealed.add(path) && aiRelevance?.containsKey(path) == true) lit = true
            }
            r.swept = radius
        }
        field.prune(now)
        if (lit || wasGating != waveGating) refreshOverlay()
    }

    // —— 流星唤落与悬浮晶球状态 ——
    private data class Pull(
        val target: V3,
        val from: V3,
        val start: Double,
        val returning: Boolean,
        var landed: Boolean = false,
        val startsNear: Boolean = false,
    )
    private data class LandingEmber(
        val from: V3,
        val to: V3,
        val landedAt: Double,
        val start: Double,
        val duration: Double,
        val tint: V3,
        val headHalfWidth: Float,
    )
    private class MeteorSpark(
        var pos: V3,
        var vel: V3,
        val birth: Double,
        val life: Double,
        val half: Float,
        val tint: V3,
    )

    private val pulls = HashMap<String, Pull>()
    private val landingEmbers = HashMap<String, LandingEmber>()
    private val meteorSparks = ArrayList<MeteorSpark>(MAX_METEOR_SPARKS)
    private var hadMeteorSparks = false
    private val sparkCarry = HashMap<String, Float>()
    private val sparkRng = Random(20261219)
    private var pulledAmount = HashMap<Int, Float>()
    private var orbAmount = HashMap<Int, Float>()
    private var hitsNeedResize = false
    private var recedeCur = 0f
    private var recedeTarget = 0f
    var dragging: Set<String> = emptySet()
        set(v) { if (v != field) { field = v; dirty = true } }
    val frontGroups = StarFrontGroups()
    val titleAngles = HashMap<String, Float>()
    var head = V3(0f, 1.2f, 0f); private set
    var headForward = V3.FORWARD; private set

    private val brightCur = ArrayList<Float>()
    private val brightTarget = ArrayList<Float>()
    private val tierCur = ArrayList<Float>()
    private val tierTarget = ArrayList<Float>()
    private val ringCur = ArrayList<Float>()
    private val ringTarget = ArrayList<Float>()
    private val growCur = ArrayList<Float>()
    private val growTarget = ArrayList<Float>()
    private var titleWanted: Set<Int> = emptySet()

    // —— 32 槽位近景悬浮 3D 晶球池（仅用于面前 < 2.5 m 的唤落星） ——
    private class OrbSlot(
        val holder: Entity,
        val core: Entity,
        val shell: Entity,
        val shellOpacity: OpacityControllerComponent,
        var materialKey: Int = -1,
        var assignedStar: Int? = null,
    )

    private val orbPool = ArrayList<OrbSlot>(ORB_POOL)
    private var stars: StarQuadBatch? = null
    private var starsEntity: Entity? = null

    private var constellationLinkBatch: StarCurvedLinkBatch? = null
    private var constellationLinkEntity: Entity? = null
    private var constellationLinksDirty = true
    private var activeLinkBatches: Array<StarCurvedLinkBatch?> = arrayOfNulls(2)
    private var activeLinkEntities: Array<Entity?> = arrayOfNulls(2)
    private var activeLinkCapacity = 0
    private var linkPulseBatch: StarQuadBatch? = null
    private var linkPulseEntity: Entity? = null
    private var linkPulseCapacity = 0

    private val meteorBatch = StarMeteorBatch("starfield.meteors", MAX_ACTIVE_METEORS, BATCH_EXTENT)
    private val meteorEntity = Entity().apply {
        setName("starfield.meteors")
        components.set(SortAsUIElementComponent(LAYER_METEORS))
        components.set(ModelComponent(meteorBatch.mesh.mesh, material))
    }
    private val meteorSparkBatch = StarQuadBatch("starfield.meteorSparks", MAX_METEOR_SPARKS, BATCH_EXTENT)
    private val meteorSparkEntity = Entity().apply {
        setName("starfield.meteorSparks")
        components.set(SortAsUIElementComponent(LAYER_METEORS))
        components.set(ModelComponent(meteorSparkBatch.mesh.mesh, material))
    }

    private data class Links(val slot: Int, val start: Double, val from: Int, val to: List<Int>)
    private var links: Links? = null
    private var retracting: Triple<Links, Double, Float>? = null
    private var hits: List<Pair<Entity, Entity>> = emptyList()
    private val hitIndex = HashMap<Long, Int>()
    private val walls = ArrayList<Entity>()
    private val groupHits = ArrayList<Entity>()
    private val groupHitIndex = HashMap<Long, Int>()

    var cardPaths: Set<String> = emptySet()
        set(v) { if (v != field) { field = v; dirty = true } }
    var gazedCardPath: String? = null
        set(v) { if (v != field) { field = v; dirty = true } }
    /** 路一实时指针悬停星（手柄/射线指哪亮哪）；优先级高于头朝向。 */
    var hoveredStar: Int? = null
        set(v) {
            if (v != field) {
                field = v
                dirty = true
                constellationLinksDirty = true
            }
        }
    var drawGazeGlow = false
    var gazeOnPanel = false

    private var twinkle = StarFieldTwinkle(0, emptyList())
    private var enterTime: Double? = null
    private var igniteDelays: List<Double> = emptyList()
    private class Flight(var from: List<V3>, var to: List<V3>, val delays: List<Double>, val start: Double, val next: StarFieldData)
    private var flight: Flight? = null

    private var skyStart: Double? = null
    private var lastSkyWrite = -1.0
    private var lastSkyK = -1f
    private var lastSkyStarK = -1f
    private var skyBatch: StarQuadBatch? = null
    private class SkyTwinkle(val quad: Int, val color: V3, val phase: Float)
    private val skyTwinkles = ArrayList<SkyTwinkle>()

    private var lastTime: Double? = null
    private var dirty = true
    private var lastEye: V3? = null
    private var lastWrittenEye: V3? = null
    var gazeStar: Int? = null; private set

    private val titleSlots = HashMap<Int, StarPanelSlot>()
    private var groupNameData: List<StarFieldLayout.GroupLabel> = emptyList()
    private val gatherSlots = HashMap<Int, StarPanelSlot>()
    private val groupPutBackSlots = HashMap<Int, StarPanelSlot>()
    private val starPutBack: StarPanelSlot? = panels.putBacks.lastOrNull()

    var onPutBackGroup: (Int) -> Unit = {}
    var onPutBackStar: (String) -> Unit = {}

    var seaPose = StarViewPose()
        set(v) {
            field = v
            sea.placePose(v)
        }

    init {
        origin.addChild(keyLightEntity)
        rimCoolEntity.place(V3.ZERO, yaw = 0.65f, pitch = -0.55f)
        rimFillEntity.place(V3.ZERO, yaw = -2.45f, pitch = 0.42f)
        origin.addChild(rimCoolEntity)
        origin.addChild(rimFillEntity)

        origin.addChild(sky)
        origin.addChild(sea)
        origin.addChild(meteorEntity)
        origin.addChild(meteorSparkEntity)
        for (q in 0 until MAX_METEOR_SPARKS) meteorSparkBatch.hide(q)
        meteorSparkBatch.upload()

        initOrbPool()
        addWalls()
        panels.titles.forEach { origin.addChild(it.entity); it.release() }
        panels.groupNames.forEach { origin.addChild(it.entity); it.release() }
        panels.gatherNames.forEach { origin.addChild(it.entity); it.release() }
        panels.putBacks.forEach { origin.addChild(it.entity); it.release() }
        repeat(panels.gatherNames.size) { k ->
            val hit = Entity().apply {
                setName("starfield.group:$k")
                components.set(InteractableComponent())
                components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(1f, 1f, 1f))), PhysicsMaterialResource()))
                enabled = false
            }
            origin.addChild(hit)
            groupHits += hit
        }
    }

    private fun initOrbPool() {
        val defaultMat = shellMaterials.last()[0]
        repeat(ORB_POOL) { slotIdx ->
            val holder = Entity().apply {
                setName("starfield.orb.$slotIdx")
                enabled = false
            }
            val core = Entity().apply {
                setName("starfield.orbCore.$slotIdx")
                components.set(SortAsUIElementComponent(LAYER_ORB_CORES))
                components.set(ModelComponent(coreSphereMesh, coreMaterial))
            }
            val shellOp = OpacityControllerComponent(0f)
            val shell = Entity().apply {
                setName("starfield.orbShell.$slotIdx")
                components.set(SortAsUIElementComponent(LAYER_ORB_SHELLS))
                components.set(ModelComponent(orbSphereMesh, defaultMat))
                components.set(shellOp)
            }
            holder.addChild(core)
            holder.addChild(shell)
            sea.addChild(holder)
            orbPool += OrbSlot(holder, core, shell, shellOp)
        }
    }

    private fun addWalls() {
        val r = WALL_DISTANCE
        val thin = 0.5f
        val specs = listOf(
            V3(0f, 0f, -r) to Vector3(2 * r, 2 * r, thin), V3(0f, 0f, r) to Vector3(2 * r, 2 * r, thin),
            V3(-r, 0f, 0f) to Vector3(thin, 2 * r, 2 * r), V3(r, 0f, 0f) to Vector3(thin, 2 * r, 2 * r),
            V3(0f, r, 0f) to Vector3(2 * r, thin, 2 * r), V3(0f, -r, 0f) to Vector3(2 * r, thin, 2 * r),
        )
        for ((p, size) in specs) {
            val w = Entity().apply {
                setName(WALL_NAME)
                components.set(InteractableComponent())
                components.set(CollisionComponent(listOf(ShapeResource.createBox(size)), PhysicsMaterialResource()))
            }
            w.place(p)
            origin.addChild(w)
            walls += w
        }
    }

    fun targetKind(entity: Entity?, cardHandleOf: (Entity) -> String?): StarPinchHit? {
        var e = entity
        while (e != null) {
            hitIndex[e.id]?.let { return StarPinchHit.Star(it) }
            groupHitIndex[e.id]?.let { slot -> frontGroups.groups.getOrNull(slot)?.let { return StarPinchHit.Group(it.id) } }
            cardHandleOf(e)?.let { return StarPinchHit.CardHandle(it) }
            if (e.getName() == WALL_NAME) return StarPinchHit.Wall
            e = e.getParent()
        }
        return null
    }

    fun frontPath(i: Int): String? {
        val g = graph ?: return null
        if (i !in g.nodes.indices) return null
        val p = g.nodes[i].path
        return if (pulls[p]?.returning == false) p else null
    }

    fun isFrontOrb(index: Int): Boolean = frontPath(index) != null

    val pulledPaths: Set<String> get() = pulls.filter { !it.value.returning }.keys

    // —— 低密度远景恒星环绕视线带分布 ——

    fun buildSky(center: V3) {
        val dome = Entity().apply {
            setName("starfield.skyDome")
            components.set(SortAsUIElementComponent(LAYER_SKY_DOME))
            components.set(ModelComponent(domeMesh, domeMaterial))
        }
        sky.addChild(dome)

        val rnd = Random(20261216)
        val spectralColors = arrayOf(
            V3(0.57f, 0.71f, 0.92f),
            V3(0.68f, 0.78f, 0.95f),
            V3(0.88f, 0.92f, 1f),
            V3(0.74f, 0.73f, 0.89f),
        )
        val normal = StarFieldProcedural.DUST_NORMAL
        val along = normal.cross(V3.FORWARD).normalized()
        val across = along.cross(normal)
        val batch = StarQuadBatch("starfield.sky", SKY_STAR_COUNT, BACKGROUND_RADIUS * 1.2f)
        for (i in 0 until SKY_STAR_COUNT) {
            val lon = rnd.nextFloat() * 2f * PI
            val dir = if (i < SKY_STAR_COUNT / 3) {
                // 沿尘带分布，中心密、两侧疏。
                val lat = (rnd.nextFloat() + rnd.nextFloat() + rnd.nextFloat() - 1.5f) * 0.28f
                (along * cos(lon) + across * sin(lon)) * cos(lat) + normal * sin(lat)
            } else {
                val y = rnd.nextFloat() * 2f - 1f
                val horizontal = sqrt(1f - y * y)
                V3(horizontal * cos(lon), y, horizontal * sin(lon))
            }
            // 限制远星光核的角大小和亮度，避免与最小的可点笔记星混淆。
            val roll = rnd.nextFloat()
            val magnitude = roll * roll * roll
            val half = BACKGROUND_RADIUS * tan((0.105f + 0.085f * magnitude) * DEG)
            val color = spectralColors[rnd.nextInt(spectralColors.size)] * (0.22f + 0.58f * magnitude)
            val rgba = StarFieldAtlas.pack(color.x, color.y, color.z)
            batch.quad(i, dir * BACKGROUND_RADIUS, half, StarFieldAtlas.Cell.DOT, rgba, V3.ZERO)
            if (roll > 0.91f) {
                skyTwinkles += SkyTwinkle(i, color, rnd.nextFloat() * 2f * PI)
            }
        }
        skyBatch = batch
        batch.upload()
        val starsEnt = Entity().apply {
            setName("starfield.skyMesh")
            components.set(SortAsUIElementComponent(LAYER_SKY_STARS))
            components.set(ModelComponent(batch.mesh.mesh, skyStarMaterial))
        }
        sky.addChild(starsEnt)
        sky.place(center)
    }

    private fun updateSkyTwinkle(now: Double) {
        val mesh = skyBatch?.mesh ?: return
        for (star in skyTwinkles) {
            val k = 0.86f + 0.14f * sin((now * 1.2 + star.phase).toFloat())
            val c = star.color
            val rgba = StarFieldAtlas.pack(c.x * k, c.y * k, c.z * k)
            val first = star.quad * 4
            for (v in first until first + 4) mesh.color(v, rgba)
        }
        mesh.uploadAttributes()
    }

    fun startSky(now: Double) { if (skyStart == null) skyStart = now }

    // —— 构建星系 ——

    fun build(d: StarFieldData, keepSelection: String?, animateEntry: Boolean, now: Double) {
        val g = d.graph
        val n = g.count
        val old = data?.graph?.indexOf ?: emptyMap()
        val oldBright = brightCur.toList()
        val oldTier = tierCur.toList()
        val oldRing = ringCur.toList()

        data = d
        home = d.positions.toMutableList()
        positions = d.positions.toMutableList()
        colorIndex = StarFieldLook.colorIndices(g)
        magnitudes = StarFieldLook.magnitudes(g)
        val maxLinks = g.nodes.maxOfOrNull { it.linkCount } ?: 0
        baseAngularRadius = g.nodes.indices.map { StarFieldLook.angularRadius(magnitudes[it], g.nodes[it].linkCount, maxLinks) }
        orbRadii = g.nodes.indices.map { StarFieldLook.orbRadius(g.nodes[it].linkCount, maxLinks, magnitudes[it]) }
        val today = System.currentTimeMillis()
        recent = g.nodes.map { StarFieldLook.isRecent(it, today) }

        fun fill(list: ArrayList<Float>, v: Float) { list.clear(); repeat(n) { list.add(v) } }
        fill(brightCur, 1f); fill(brightTarget, 1f)
        fill(tierCur, StarFieldLook.Tier.REST.scale); fill(tierTarget, StarFieldLook.Tier.REST.scale)
        fill(ringCur, 0f); fill(ringTarget, 0f)
        fill(growCur, 1f); fill(growTarget, 1f)
        g.nodes.forEachIndexed { i, node ->
            if (pendingBirths.remove(node.path) && node.path !in old) births[node.path] = now
            val j = old[node.path] ?: return@forEachIndexed
            if (j < oldBright.size) { brightCur[i] = oldBright[j]; tierCur[i] = oldTier[j]; ringCur[i] = oldRing[j] }
        }

        // 重置 3D 晶球池分配
        for (slot in orbPool) {
            slot.holder.enabled = false
            slot.assignedStar = null
        }

        // 重建星芒与光晕面片批次
        starsEntity?.let { sea.removeChild(it); it.destroy(true) }
        val batch = StarQuadBatch("starfield.stars", max(1, n * QUADS_PER_STAR), BATCH_EXTENT)
        stars = batch
        starsEntity = Entity().apply {
            setName("starfield.stars")
            components.set(SortAsUIElementComponent(LAYER_STARS))
            components.set(ModelComponent(batch.mesh.mesh, material))
        }.also(sea::addChild)

        // 重建克制星座细丝批次（闲时零连线，悬停/聚焦/天穹牵引丝时才绘）
        constellationLinkEntity?.let { sea.removeChild(it); it.destroy(true) }
        val constCap = max(2, min(CONSTELLATION_LINK_CAP, g.links.size) + 2)
        val constBatch = StarCurvedLinkBatch("starfield.constellationLinks", constCap, BATCH_EXTENT)
        constellationLinkBatch = constBatch
        constellationLinkEntity = Entity().apply {
            setName("starfield.constellationLinks")
            components.set(SortAsUIElementComponent(LAYER_CONSTELLATION_LINES))
            components.set(ModelComponent(constBatch.mesh.mesh, material))
        }.also(sea::addChild)
        constellationLinksDirty = true

        // 重建选中连线与能量脉冲批次
        val maxDegree = max(1, g.neighbors.maxOfOrNull { it.size } ?: 1)
        if (maxDegree > activeLinkCapacity) {
            activeLinkCapacity = maxDegree
            for (k in 0..1) {
                activeLinkEntities[k]?.let { sea.removeChild(it); it.destroy(true) }
                val m = StarCurvedLinkBatch("starfield.activeLinks$k", activeLinkCapacity, BATCH_EXTENT)
                activeLinkBatches[k] = m
                activeLinkEntities[k] = Entity().apply {
                    setName("starfield.activeLinks$k")
                    components.set(SortAsUIElementComponent(LAYER_ACTIVE_LINKS))
                    components.set(ModelComponent(m.mesh.mesh, material))
                }.also(sea::addChild)
            }
            linkPulseEntity?.let { sea.removeChild(it); it.destroy(true) }
            linkPulseCapacity = maxDegree * PULSES_PER_LINK
            val lp = StarQuadBatch("starfield.linkPulses", linkPulseCapacity, BATCH_EXTENT)
            linkPulseBatch = lp
            linkPulseEntity = Entity().apply {
                setName("starfield.linkPulses")
                components.set(SortAsUIElementComponent(LAYER_LINK_PULSES))
                components.set(ModelComponent(lp.mesh.mesh, material))
            }.also(sea::addChild)
        }
        for (k in 0..1) activeLinkBatches[k]?.clear()
        clearLinkPulses()
        links = null
        retracting = null

        buildHits()
        twinkle = StarFieldTwinkle(n, StarFieldTwinkle.adjacency(positions, g.neighbors))

        titleSlots.values.forEach { it.release() }
        titleSlots.clear()
        setGroupNames(d.labels)

        selected = null
        neighbors = emptyList()
        if (animateEntry) {
            enterTime = now
            igniteDelays = if (reduceMotion) List(n) { StarFieldIgnition.SPARK_START }
            else StarFieldIgnition.delays(g.nodes.map { it.created }, positions)
        }
        val keep = keepSelection?.let { g.indexOf[it] }
        if (keep != null) select(keep, now) else refreshOverlay()
        for (k in pulls.keys.toList()) pulls[k]?.landed = false
        seaDiameterCache = null
        dirty = true
    }

    private fun buildHits() {
        hits.forEach { (holder, _) -> sea.removeChild(holder); holder.destroy(true) }
        hitIndex.clear()
        hits = positions.mapIndexed { i, p ->
            val holder = Entity().apply { setName("starfield.holder.$i") }
            val hit = Entity().apply {
                setName("$HIT_PREFIX$i")
                components.set(InteractableComponent())
                components.set(CollisionComponent(listOf(ShapeResource.createSphere(1f)), PhysicsMaterialResource()))
            }
            holder.addChild(hit)
            holder.place(p)
            sea.addChild(holder)
            hitIndex[hit.id] = i
            holder to hit
        }
        resizeHits()
    }

    fun resizeHits(eye: V3? = null) {
        if (hits.isEmpty()) return
        val e = eye ?: lastEye ?: seaPose.local(head)
        val layers = positions.indices.map { if (frontPath(it) == null) 0 else 1 }
        val sizes = StarHitSizing.sizes(positions, e, layers)
        for ((k, s) in sizes.withIndex()) {
            val hit = hits[k].second
            hit.tc().scaleVector = Vector3(s.hitRadius, s.hitRadius, s.hitRadius)
        }
    }

    // —— 选中 ——

    fun select(index: Int?, now: Double) {
        val g = graph ?: return
        if (index == selected) return
        links?.let { old ->
            val grow = min(((now - old.start) / LINK_GROW).toFloat(), 1f)
            retracting?.let { activeLinkBatches[it.first.slot]?.clear() }
            retracting = Triple(old, now, max(grow, 0f))
            links = null
        }
        selected = index
        neighbors = index?.let { g.neighbors[it] } ?: emptyList()
        if (index != null && neighbors.isNotEmpty()) {
            val slot = if (retracting?.first?.slot == 0) 1 else 0
            var start = if (reduceMotion) now - LINK_GROW else now
            enterTime?.let { start = max(start, it + StarFieldIgnition.labelsStart) }
            links = Links(slot, start, index, neighbors)
        } else {
            clearLinkPulses()
        }
        constellationLinksDirty = true
        refreshOverlay()
    }

    fun refreshOverlay() {
        val g = graph ?: return
        val a = StarFieldOverlay.appearance(g.count, selected, neighbors, base)
        for (i in a.indices) {
            brightTarget[i] = a[i].brightness
            tierTarget[i] = a[i].tier.scale
            ringTarget[i] = if (a[i].ring) 1f else 0f
            growTarget[i] = a[i].grow
        }
        titleWanted = a.indices.filter { a[it].title }.toSet()
        dirty = true
    }

    val selectedPath: String? get() = selected?.let { graph?.nodes?.get(it)?.path }

    // —— AI 底层 ——

    fun setRelevance(map: Map<String, Float>?) {
        aiRelevance = map
        refreshOverlay()
        constellationLinksDirty = true
    }

    fun setGathered(paths: Set<String>?) {
        aiGathered = paths
        recedeTarget = if (paths == null) 0f else 1f
        refreshOverlay()
        constellationLinksDirty = true
    }

    fun rootPoint(local: V3): V3 = seaPose.apply(local)

    fun rootPosition(path: String): V3? {
        val i = graph?.indexOf?.get(path) ?: return null
        return positions.getOrNull(i)?.let(::rootPoint)
    }

    fun homePosition(path: String): V3? = graph?.indexOf?.get(path)?.let { home.getOrNull(it) }

    fun pull(targets: List<Pair<String, V3>>, delays: List<Double>, now: Double) {
        targets.forEachIndexed { k, (path, target) ->
            val from = rootPosition(path) ?: return@forEachIndexed
            val near = pulls[path]?.returning == false && from.distance(head) <= StarOrb.NEAR
            landingEmbers.remove(path)
            sparkCarry.remove(path)
            pulls[path] = Pull(target, from, now + delays.getOrElse(k) { 0.0 }, returning = false, startsNear = near)
        }
        constellationLinksDirty = true
        dirty = true
    }

    fun release(paths: List<String>? = null, delays: List<Double> = emptyList(), now: Double) {
        val list = paths ?: pulls.keys.sorted()
        list.forEachIndexed { k, path ->
            if (pulls[path] == null) return@forEachIndexed
            val from = rootPosition(path) ?: return@forEachIndexed
            landingEmbers.remove(path)
            sparkCarry.remove(path)
            pulls[path] = Pull(from, from, now + delays.getOrElse(k) { 0.0 }, returning = true)
        }
        constellationLinksDirty = true
        dirty = true
    }

    fun setTarget(path: String, target: V3, now: Double, resizeHits: Boolean = true) {
        if (pulls[path] == null) return
        landingEmbers.remove(path)
        pulls[path] = Pull(target, target, now - StarFieldFront.METEOR_DURATION, returning = false, landed = true)
        if (resizeHits) hitsNeedResize = true
        constellationLinksDirty = true
        dirty = true
    }

    fun frontTarget(path: String): V3? = pulls[path]?.takeIf { !it.returning }?.target

    fun frontGroupBoxes(head: V3, excluding: Set<String> = emptySet()): List<StarAngularBox> {
        val groups = frontGroups.groups.mapNotNull { g ->
            val left = g.members.filter { it !in excluding }
            if (left.isEmpty()) null else g.center to left.size
        }
        return StarFieldFront.frontBoxes(groups, emptyList(), head)
    }

    fun frontStarBoxes(head: V3, excluding: Set<String> = emptySet()): List<StarAngularBox> =
        StarFieldFront.frontBoxes(emptyList(), (pulledPaths - excluding).sorted().mapNotNull { rootPosition(it) }, head)

    fun frontBoxes(head: V3, excluding: Set<String> = emptySet()) = frontGroupBoxes(head, excluding) + frontStarBoxes(head, excluding)

    fun moveGroup(id: Int, center: V3, now: Double, resizeHits: Boolean = true) {
        val delta = frontGroups.setCenter(id, center)
        if (delta.length() <= 0f) return
        val g = frontGroups.group(id) ?: return
        for (path in g.members) frontTarget(path)?.let { setTarget(path, it + delta, now, resizeHits) }
    }

    fun showFrontGroups(groups: List<StarGroup>, plan: StarFieldFront.GatherPlan) {
        hideFrontGroups()
        frontGroups.register(groups, plan)
        frontGroups.groups.forEachIndexed { k, g ->
            panels.gatherNames.getOrNull(k)?.let { s -> s.owner = g.id; s.text = g.label; s.target = 1f; gatherSlots[g.id] = s }
            panels.putBacks.getOrNull(k)?.takeIf { it !== starPutBack }?.let { s -> s.owner = g.id; s.text = g.label; s.target = 1f; groupPutBackSlots[g.id] = s }
        }
        dirty = true
    }

    fun leaveFrontGroups(paths: List<String>) {
        for (id in frontGroups.remove(paths)) retireGroupUI(id)
        for (p in paths) titleAngles.remove(p)
    }

    fun hideFrontGroups() {
        for (id in gatherSlots.keys.toList()) retireGroupUI(id)
        frontGroups.removeAll()
    }

    private fun retireGroupUI(id: Int) {
        gatherSlots.remove(id)?.let { it.target = 0f; it.owner = null }
        groupPutBackSlots.remove(id)?.let { it.target = 0f; it.owner = null }
    }

    private fun sizeFactor(i: Int, scale: Float): Float {
        val a = pulledAmount[i] ?: return 1f
        return 1f + (1f / max(scale, 1e-3f) - 1f) * a
    }

    // —— 面前的东西优先 ——

    var cardShieldBoxes: (V3) -> List<StarAngularBox> = { emptyList() }
    var cardHandleThings: () -> List<Pair<StarPinchTarget, V3>> = { emptyList() }
    var shield = StarFrontShield(emptyList(), V3.ZERO); private set
    private var shielded: Set<Int> = emptySet()
    private var lastShieldUpdate = -1.0

    private fun visiblePutBackBoxes(head: V3): List<StarAngularBox> = panels.putBacks.mapNotNull { slot ->
        if (!slot.entity.enabled || slot.opacity <= 0.1f) return@mapNotNull null
        val t = slot.entity.tc()
        val w = StarPanelSizes.PutBackW.value * panels.metersPerDp * t.scaleVector.x
        val h = StarPanelSizes.PutBackH.value * panels.metersPerDp * t.scaleVector.y
        StarFieldFront.box(t.position.v3(), w, h, head)
    }

    fun updateShield(now: Double, force: Boolean = false) {
        if (!force && now - lastShieldUpdate < SHIELD_INTERVAL) return
        lastShieldUpdate = now
        val putBackBoxes = visiblePutBackBoxes(head)
        val boxes = frontBoxes(head) + cardShieldBoxes(head) + putBackBoxes
        shield = StarFrontShield(boxes, head)
        val next = HashSet<Int>()
        if (!shield.isEmpty) for ((i, p) in positions.withIndex()) {
            if (frontPath(i) == null && shield.covers(rootPoint(p))) next += i
        }
        if (next == shielded) return
        for (i in (shielded - next) + (next - shielded)) hits.getOrNull(i)?.first?.enabled = i !in next
        shielded = next
    }

    fun frontThings(): List<Pair<StarPinchTarget, V3>> {
        val out = ArrayList<Pair<StarPinchTarget, V3>>()
        graph?.let { g ->
            for (path in pulledPaths.sorted()) {
                val i = g.indexOf[path] ?: continue
                val p = rootPosition(path) ?: continue
                out += StarPinchTarget.FrontStar(i, path) to p
            }
        }
        for (g in frontGroups.groups) out += StarPinchTarget.FrontGroup(g.id) to g.labelPosition
        return out + cardHandleThings()
    }

    fun pick(originPoint: V3, direction: V3, limit: Float = GAZE_PICK_LIMIT, skipShielded: Boolean = true): Int? {
        var best: Pair<Int, Float>? = null
        val dir = direction.normalized()
        for ((i, p) in positions.withIndex()) {
            if (skipShielded && i in shielded) continue
            val v = rootPoint(p) - originPoint
            val d = v.length()
            if (d <= 0.05f) continue
            val angle = angleBetween(v, dir)
            if (angle <= limit && angle < (best?.second ?: Float.MAX_VALUE)) best = i to angle
        }
        return best?.first
    }

    // —— 排布切换 ——

    fun fly(next: StarFieldData, now: Double) {
        val current = data ?: return
        if (current.graph.nodes.map { it.path } != next.graph.nodes.map { it.path }) return
        flight = Flight(home.toList(), next.positions, StarFieldFlight.delays(next.positions), now, next)
        retireGroupNames()
        constellationLinksDirty = true
        dirty = true
    }

    val isFlying get() = flight != null
    val targetArrangement: StarFieldArrangement? get() = flight?.next?.arrangement ?: data?.arrangement

    fun rebase(pose: StarViewPose) {
        val old = seaPose
        if (old == pose) return
        seaPose = pose
        val map = { p: V3 -> StarFieldPoseMath.rebase(p, old, pose) }
        home = home.map(map).toMutableList()
        positions = positions.map(map).toMutableList()
        flight?.let { f -> f.from = f.from.map(map); f.to = f.to.map(map) }
        for ((k, h) in hits.withIndex()) h.first.place(positions[k])
        seaDiameterCache = null
        constellationLinksDirty = true
        dirty = true
    }

    private fun finishFlight() {
        val f = flight ?: return
        home = f.to.toMutableList()
        positions = f.to.toMutableList()
        data = f.next
        flight = null
        for ((k, h) in hits.withIndex()) h.first.place(positions[k])
        resizeHits()
        twinkle = StarFieldTwinkle(home.size, StarFieldTwinkle.adjacency(home, f.next.graph.neighbors))
        setGroupNames(f.next.labels)
        seaDiameterCache = null
        constellationLinksDirty = true
        dirty = true
    }

    // —— 每帧 ——

    fun tick(now: Double, headPos: V3, forward: V3, gazeOrigin: V3?, gazeDir: V3?) {
        val dt = (lastTime?.let { (now - it).coerceIn(0.0, 0.1) } ?: 0.0).toFloat()
        lastTime = now
        head = headPos
        headForward = forward
        keyLightEntity.place(headPos + V3(0f, 0.55f, 0f))
        val entered = enterTime?.let { now - it } ?: 10.0

        val pose = seaPose
        val eyeLocal = pose.local(headPos)
        lastEye = eyeLocal

        // 听用户说话时星空整体柔和压暗
        if (skyDim != skyDimTarget) {
            val k = if (reduceMotion) 1f else min(dt / 0.3f, 1f)
            skyDim += (skyDimTarget - skyDim) * k
            if (abs(skyDim - skyDimTarget) < 0.003f) skyDim = skyDimTarget
            dirty = true
        }
        val adapt = skyStart?.let { s ->
            if (reduceMotion) 1f else min(((now - s) / StarFieldIgnition.DARK_ADAPT).toFloat(), 1f)
        } ?: 0f
        val readingBackground = cardPaths.isNotEmpty() || aiGathered != null
        val focusedBackground = selected != null || aiRelevance != null || activeFilter != null
        val lightTarget = when {
            readingBackground -> 0.28f
            focusedBackground -> 0.43f
            else -> 0.72f
        }
        backgroundLight += (lightTarget - backgroundLight) * if (reduceMotion) 1f else min(dt / 0.22f, 1f)
        val sceneLight = adapt * skyDim
        val skyK = sceneLight * backgroundLight * DOME_EXPOSURE
        val starStateDim = when {
            readingBackground -> DISTANT_STAR_READING_DIM
            focusedBackground -> DISTANT_STAR_FOCUS_DIM
            else -> 1f
        }
        val skyStarK = sceneLight * starStateDim * DISTANT_STAR_EXPOSURE
        if (abs(skyK - lastSkyK) > 0.002f || abs(skyStarK - lastSkyStarK) > 0.002f) {
            domeMaterial.setBaseColor(Color4(skyK, skyK, skyK, 1f))
            skyStarMaterial.setBaseColor(Color4(skyStarK, skyStarK, skyStarK, 1f))
            lastSkyK = skyK
            lastSkyStarK = skyStarK
        }
        if (!reduceMotion && now - lastSkyWrite >= 1.0 / 12.0) {
            updateSkyTwinkle(now)
            lastSkyWrite = now
        }

        val g = graph ?: return
        val batch = stars ?: return
        val n = g.count

        var moved = false
        flight?.let { f ->
            val t = now - f.start
            if (t >= StarFieldFlight.total) finishFlight()
            else if (reduceMotion) { if (t >= StarFieldFlight.total / 2) home = f.to.toMutableList() }
            else for (i in 0 until n) home[i] = StarFieldFlight.point(f.from[i], f.to[i], StarFieldFlight.progress(t, f.delays[i]))
            moved = true
        }
        if (recedeCur != recedeTarget) {
            val k = if (reduceMotion) 1f else min(dt / 0.25f, 1f)
            recedeCur += (recedeTarget - recedeCur) * k
            if (abs(recedeCur - recedeTarget) < 0.002f) recedeCur = recedeTarget
            moved = true
        }

        val bloom = if (enterTime != null && entered < StarFieldIgnition.BLOOM_DURATION + 0.05) {
            StarFieldIgnition.radialBloom(entered, reduceMotion)
        } else 1f

        val pullFade = HashMap<Int, Float>()
        val activeFlares = HashMap<Int, Float>()
        val inFlightStars = HashSet<Int>()
        if (moved || pulls.isNotEmpty() || pulledAmount.isNotEmpty() || landingEmbers.isNotEmpty() || meteorSparks.isNotEmpty()) {
            val recede = 1f + RECEDE_AMOUNT * recedeCur
            val gathered = aiGathered?.mapNotNull { g.indexOf[it] }?.toSet() ?: emptySet()
            for (i in 0 until n) {
                positions[i] = if (i in gathered) home[i] else home[i] * (recede * bloom)
            }
            pulledAmount = HashMap()
            orbAmount = HashMap()
            val finished = ArrayList<String>()
            for ((path, p) in pulls) {
                val i = g.indexOf[path] ?: run { finished += path; null } ?: continue
                val homeRoot = rootPoint(positions[i])
                val dur = if (p.returning) StarFieldFront.RETURN_DURATION else StarFieldFront.METEOR_DURATION
                val t = ((now - p.start) / dur).coerceIn(0.0, 1.0).toFloat()
                val to = if (p.returning) homeRoot else p.target
                val at = if (reduceMotion) {
                    pullFade[i] = abs(1 - 2 * t)
                    if (t < 0.5f) p.from else to
                } else {
                    StarFieldFront.meteorArc(p.from, to, headPos, t, p.returning)
                }
                val e = t * t * (3 - 2 * t)
                pulledAmount[i] = if (p.returning) 1 - e else e
                // 星核、外壳与光晕共用同一位置，聚拢后保持投影间距，轻微上下浮动。
                val offset = if (p.landed && !reduceMotion && path !in dragging) {
                    val phase = StarFieldHash.unit(path, 37) * 2f * PI
                    ORB_FLOAT_AMP * sin(now.toFloat() * 1.35f + phase)
                } else 0f
                positions[i] = pose.local(at + V3(0f, offset, 0f))
                val orb = StarOrb.amount(now - p.start, dur, p.returning, at.distance(headPos), reduceMotion, p.startsNear)
                if (orb > 0f) orbAmount[i] = orb
                if (!p.landed && !reduceMotion && now >= p.start) {
                    inFlightStars += i
                    val flare = StarFieldFront.meteorIgnitionFlare(t, p.returning)
                    if (flare > 1.01f) activeFlares[i] = flare
                }
                if (!p.returning && !p.landed && now - p.start >= dur) {
                    p.landed = true
                    hitsNeedResize = true
                    if (!reduceMotion && !p.startsNear) {
                        val tint = starlightTint(StarFieldAtlas.folderColors[colorIndex[i]])
                        landingEmbers[path] = LandingEmber(p.from, p.target, now, p.start, dur, tint, 0.009f)
                    }
                }
                if (p.returning && t >= 1f) finished += path
            }
            for (path in finished) {
                pulls.remove(path)
                sparkCarry.remove(path)
            }
            if (finished.isNotEmpty()) hitsNeedResize = true
            for ((k, h) in hits.withIndex()) h.first.place(positions[k])
            if (hitsNeedResize) { hitsNeedResize = false; resizeHits(eyeLocal) }
            constellationLinksDirty = true
            moved = true
        }

        // 流星曲面尾迹与余烬星屑更新
        updateMeteorsAndSparks(now, dt, headPos, g, recedeCur)

        // 状态过渡（帧率无关 dt 指数追踪）
        var animating = moved || pulls.isNotEmpty() || landingEmbers.isNotEmpty() || meteorSparks.isNotEmpty()
        val a = if (reduceMotion) 1f else min(dt / STATE_TAU, 1f)
        fun approach(cur: ArrayList<Float>, target: ArrayList<Float>, i: Int, eps: Float) {
            if (cur[i] == target[i]) return
            cur[i] += (target[i] - cur[i]) * a
            if (abs(cur[i] - target[i]) < eps) cur[i] = target[i]
            animating = true
        }
        for (i in 0 until n) {
            approach(brightCur, brightTarget, i, 0.003f)
            approach(tierCur, tierTarget, i, 0.0005f)
            approach(growCur, growTarget, i, 0.002f)
            approach(ringCur, ringTarget, i, 0.003f)
        }

        val hadTwinkle = twinkle.active.isNotEmpty()
        twinkle.step(now, StarFieldOverlay.allowsTwinkle(selected, base) && !reduceMotion && entered > StarFieldIgnition.total && flight == null)
        val tw = twinkle.factors(now)
        if (hadTwinkle || tw.isNotEmpty()) animating = true
        val igniting = entered < StarFieldIgnition.total + 0.1
        if (igniting) animating = true

        val extra = HashMap<Int, Float>()
        val extraScale = HashMap<Int, Float>()
        for ((i, f) in pullFade) extra[i] = (extra[i] ?: 1f) * f
        sweepWaves(now)
        if (waves?.isEmpty == false) animating = true
        for ((i, start) in quivers.entries.toList()) {
            val dtQ = now - start
            if (dtQ >= GuideLightTuning.QUIVER_DURATION) { quivers.remove(i); animating = true; continue }
            extra[i] = (extra[i] ?: 1f) * GuideWaveSweep.quiver(dtQ)
            val swell = 1f + 0.24f * sin((PI * dtQ / GuideLightTuning.QUIVER_DURATION).toFloat())
            extraScale[i] = swell
            animating = true
        }
        for ((i, start) in pulses.entries.toList()) {
            val t = (now - start) / PULSE_DURATION
            if (t >= 1) { pulses.remove(i); animating = true; continue }
            extra[i] = (extra[i] ?: 1f) * (1 + PULSE_AMOUNT * sin(PI * t).toFloat())
            animating = true
        }
        for ((path, start) in births.entries.toList()) {
            val i = g.indexOf[path] ?: run { births.remove(path); null } ?: continue
            val t = ((now - start) / StarFieldWrite.BIRTH_FADE).toFloat()
            if (t >= 1) births.remove(path)
            extra[i] = (extra[i] ?: 1f) * if (reduceMotion) (if (t >= 0) 1f else 0f) else smooth(t)
            animating = true
        }
        for (path in dragging) g.indexOf[path]?.let { extra[it] = (extra[it] ?: 1f) * StarFrontDrag.BRIGHTEN }
        var fade = skyDim
        if (reduceMotion) flight?.let { f -> fade *= abs(((now - f.start) / StarFieldFlight.total).toFloat() - 0.5f) * 2 }

        updateGaze(gazeOrigin, gazeDir)
        val effectiveHover = if (drawGazeGlow) gazeStar else hoveredStar
        val eyeMoved = lastWrittenEye?.let { it.distance(eyeLocal) > REFACE_THRESHOLD / max(pose.scale, 1e-3f) } ?: true

        // —— 更新克制 4 级光学面片与 32 槽位悬浮 3D 晶球池 ——
        val needUpdateStars = animating || dirty || eyeMoved || !reduceMotion
        if (needUpdateStars) {
            val gazedCard = gazedCardPath?.let { g.indexOf[it] }
            val orbCandidates = ArrayList<Triple<Int, Float, Float>>() // (index, dist, orbFade)

            for (i in 0 until n) {
                val delay = igniteDelays.getOrElse(i) { 0.0 }
                val ignite = if (igniting) StarFieldIgnition.progress(entered, delay) else 1f
                val igniteScale = if (igniting && !reduceMotion) StarFieldIgnition.scale(entered, delay) else 1f
                val mag = magnitudes[i]
                val flare = activeFlares[i] ?: 1f
                val inFlight = i in inFlightStars
                val b = (brightCur[i] * (tw[i] ?: 1f) * ignite * fade * (extra[i] ?: 1f) * flare).coerceAtLeast(0f)

                val p = positions[i]
                val d = max(p.distance(eyeLocal), 0.05f)
                val worldDist = rootPoint(p).distance(headPos)
                val pullAmt = pulledAmount[i] ?: 0f
                val orb = orbAmount[i] ?: 0f
                val hoverBoost = if (effectiveHover == i) 1.15f else 1f
                val mult = tierCur[i] * growCur[i] * sizeFactor(i, pose.scale) * igniteScale * (extraScale[i] ?: 1f) * hoverBoost

                val skyRad = (d * baseAngularRadius[i] * mult).coerceIn(d * StarFieldLook.clampLo, d * StarFieldLook.clampHi)
                val orbR = orbRadii[i] * tierCur[i] * growCur[i] * sizeFactor(i, pose.scale) * hoverBoost
                val nearBlend = max(pullAmt, if (worldDist < ORB_NEAR_THRESHOLD) 1f - smooth((worldDist - 1.2f) / 1.3f) else 0f).coerceIn(0f, 1f)
                val rd = skyRad + (orbR - skyRad) * nearBlend

                // 冷白发光中心外保留群落的星色
                val tint = starlightTint(StarFieldAtlas.folderColors[colorIndex[i]])
                val q = i * QUADS_PER_STAR

                // 1) 核心针点 DOT（所有星等）
                val dotB = (b * mag.restBrightness * BRIGHTNESS_SCALE).coerceIn(0f, 1.4f)
                if (dotB > 0.003f) {
                    batch.quad(
                        q,
                        p,
                        rd * (1f + 1.6f * orb),
                        if (orb > 0.2f) StarFieldAtlas.Cell.ORB_CORE else StarFieldAtlas.Cell.DOT,
                        StarFieldAtlas.pack(tint.x * dotB, tint.y * dotB, tint.z * dotB),
                        eyeLocal,
                    )
                } else {
                    batch.hide(q)
                }

                // 2) 柔光晕 HALO（仅 SECOND / FIRST 或流星头；THIRD/FAINT 零光晕）
                if ((mag.hasHalo || inFlight || orb > 0.2f) && b > 0.02f) {
                    val (haloScale, haloAlpha) = when {
                        orb > 0.2f -> 1.14f to 0.85f
                        inFlight -> 2.0f to 0.16f
                        mag == StarMagnitude.FIRST -> 3.50f to 0.16f
                        else -> 2.65f to 0.10f
                    }
                    val hb = (b * haloAlpha * BRIGHTNESS_SCALE).coerceIn(0f, 1f)
                    batch.quad(
                        q + 1,
                        p,
                        rd * haloScale,
                        if (orb > 0.2f) StarFieldAtlas.Cell.ORB_RIM else StarFieldAtlas.Cell.HALO,
                        StarFieldAtlas.pack(tint.x * hb, tint.y * hb, tint.z * hb),
                        eyeLocal,
                    )
                } else {
                    batch.hide(q + 1)
                }

                // 3) 极细 4 芒衍射星辉 CORE（仅 <=12 颗 FIRST 主星 / 悬停 / 选中 / 流星头）
                val showGlint = (mag.hasGlint || i == selected || effectiveHover == i || inFlight) && b > 0.04f
                if (showGlint) {
                    val glintAlpha = if (inFlight) 0.54f else 0.86f
                    val cb = (b * glintAlpha * BRIGHTNESS_SCALE).coerceIn(0f, 1f)
                    batch.quad(
                        q + 2,
                        p,
                        rd * 2.5f,
                        StarFieldAtlas.Cell.CORE,
                        StarFieldAtlas.pack(cb, cb * 0.99f, cb * 0.96f),
                        eyeLocal,
                    )
                } else {
                    batch.hide(q + 2)
                }

                // 4) 蓝白选中细环 / 卡片细环 RING
                val ringB = max(
                    ringCur[i] * ignite * fade * (extra[i] ?: 1f) * RING_BRIGHTNESS,
                    if (g.nodes[i].path in cardPaths) CARD_RING_BRIGHTNESS * ignite else 0f,
                )
                if (ringB > 0.005f) {
                    batch.quad(
                        q + 3,
                        p,
                        rd * RING_SIZE,
                        StarFieldAtlas.Cell.RING,
                        StarFieldAtlas.pack(ringB * 0.70f, ringB * 0.84f, ringB),
                        eyeLocal,
                    )
                } else {
                    batch.hide(q + 3)
                }

                // 5) 蓝白注视 / 悬停光圈 GAZE
                val glow = i != selected && (gazedCard == i || (effectiveHover == i && !gazeOnPanel))
                if (glow) {
                    val gr = max(rd * 2.15f, gazeGlowRadius(i, d))
                    batch.quad(
                        q + 4,
                        p,
                        gr,
                        StarFieldAtlas.Cell.GAZE,
                        StarFieldAtlas.pack(GAZE_BRIGHTNESS * 0.70f, GAZE_BRIGHTNESS * 0.85f, GAZE_BRIGHTNESS),
                        eyeLocal,
                    )
                } else {
                    batch.hide(q + 4)
                }

                // 收集面前晶球池候选（< 2.5 m 且由流星唤落或正在面前）
                if ((orb > 0.02f || pullAmt > 0.35f) && worldDist < ORB_NEAR_THRESHOLD && b > 0.02f) {
                    val orbVis = max(orb, ((pullAmt - 0.35f) / 0.65f).coerceIn(0f, 1f)) * b.coerceIn(0f, 1f)
                    if (orbVis > 0.02f) orbCandidates += Triple(i, worldDist, orbVis)
                }
            }
            batch.upload()
            updateOrbPool(orbCandidates, now, pose, effectiveHover)
            lastWrittenEye = eyeLocal
            dirty = false
        }

        // —— 克制星座细丝 + 单条天穹牵引丝 ——
        if (constellationLinksDirty || eyeMoved || moved || igniting) {
            writeConstellationLinks(g, eyeLocal, adapt * fade, effectiveHover)
            constellationLinksDirty = false
        }

        // —— 选中弧线生长与银蓝脉冲 ——
        links?.let { l ->
            val gr = ((now - l.start) / LINK_GROW).coerceIn(0.0, 1.0).toFloat()
            val sg = smooth(gr)
            if (gr < 1f || moved || animating || eyeMoved || l.start > now - LINK_GROW - 0.2) {
                writeActiveLinks(l, sg, eyeLocal)
            }
            writeLinkPulses(l, sg, now, eyeLocal)
        } ?: run {
            clearLinkPulses()
        }

        retracting?.let { (l, start, grow) ->
            val t = ((now - start) / LINK_RETRACT).toFloat()
            if (t >= 1f || reduceMotion) { activeLinkBatches[l.slot]?.clear(); retracting = null }
            else writeActiveLinks(l, grow * (1f - smooth(t)), eyeLocal)
        }

        updateShield(now)
        updateLabels(now, dt, headPos, pose, entered, effectiveHover)
    }

    private fun updateOrbPool(
        candidates: List<Triple<Int, Float, Float>>,
        now: Double,
        pose: StarViewPose,
        effectiveHover: Int?,
    ) {
        if (candidates.isEmpty()) {
            for (slot in orbPool) {
                if (slot.holder.enabled) slot.holder.enabled = false
                slot.assignedStar = null
            }
            return
        }
        val ordered = candidates.sortedWith(
            compareByDescending<Triple<Int, Float, Float>> { it.first == selected }
                .thenBy { it.second },
        ).take(ORB_POOL)

        val wantedMap = HashMap<Int, Float>(ordered.size)
        for ((idx, _, vis) in ordered) wantedMap[idx] = vis

        val freeSlots = ArrayList<OrbSlot>()
        val activeSlots = ArrayList<Pair<OrbSlot, Int>>()
        for (slot in orbPool) {
            val s = slot.assignedStar
            if (s != null && s in wantedMap) {
                activeSlots += slot to s
                wantedMap.remove(s)
            } else {
                slot.assignedStar = null
                slot.holder.enabled = false
                freeSlots += slot
            }
        }
        for ((idx, _) in ordered) {
            if (idx !in wantedMap) continue
            val slot = freeSlots.removeLastOrNull() ?: break
            slot.assignedStar = idx
            activeSlots += slot to idx
        }

        val visLookup = ordered.associate { it.first to it.third }
        for ((slot, i) in activeSlots) {
            val orbVis = visLookup[i] ?: 0f
            val p = positions[i]
            val hoverBoost = if (effectiveHover == i) 1.15f else 1f
            val r = orbRadii[i] * tierCur[i] * growCur[i] * sizeFactor(i, pose.scale) * hoverBoost

            if (!slot.holder.enabled) slot.holder.enabled = true
            slot.holder.place(p)

            val coreR = r * (if (recent[i]) 0.27f else 0.21f)
            slot.core.tc().scaleVector = Vector3(coreR, coreR, coreR)

            val hero = if (i == selected || effectiveHover == i) 1 else 0
            val matKey = colorIndex[i] * 2 + hero
            if (slot.materialKey != matKey) {
                slot.materialKey = matKey
                slot.shell.components.get<ModelComponent>()?.materials?.set(0, shellMaterials[colorIndex[i]][hero])
            }
            val spinYaw = if (reduceMotion) 0f else now.toFloat() * 0.14f
            slot.shell.place(V3.ZERO, yaw = spinYaw, pitch = 0f, scale = r)
            slot.shellOpacity.opacity = orbVis.coerceIn(0f, 1f)
        }
    }

    private fun updateMeteorsAndSparks(
        now: Double,
        dt: Float,
        headPos: V3,
        g: com.fuan.notes.core.starfield.StarFieldGraph,
        recedeCurValue: Float,
    ) {
        val recede = 1f + RECEDE_AMOUNT * recedeCurValue
        meteorBatch.beginWrite()

        if (!reduceMotion) {
            for ((path, p) in pulls) {
                if (p.landed || now < p.start) continue
                val i = g.indexOf[path] ?: continue
                val dur = if (p.returning) StarFieldFront.RETURN_DURATION else StarFieldFront.METEOR_DURATION
                val elapsed = (now - p.start).toFloat()
                val tHead = (elapsed / dur.toFloat()).coerceIn(0f, 1f)
                val tTail = ((elapsed - StarMeteorBatch.TRAIL_WINDOW_SEC) / dur.toFloat()).coerceIn(0f, 1f)
                val tailStrength = StarFieldFront.meteorTailStrength(tHead, p.returning)
                val to = if (p.returning) rootPoint(home[i] * recede) else p.target
                val tint = starlightTint(StarFieldAtlas.folderColors[colorIndex[i]])
                val headHalfW = if (p.returning) 0.0065f else 0.0095f

                if (tHead > StarFieldFront.IGNITION_FRACTION && tailStrength > 0.002f) {
                    meteorBatch.addTrail(
                        from = p.from,
                        to = to,
                        head = headPos,
                        tTail = tTail,
                        tHead = tHead,
                        returning = p.returning,
                        tailStrength = tailStrength,
                        tint = tint,
                        headHalfWidth = headHalfW,
                        eye = headPos,
                    )

                    // 沿流星轨迹撒落微弱星屑火花（总量严格上限 240）
                    if (!p.returning && tHead < 0.94f && dt > 0f) {
                        val posNow = StarFieldFront.meteorArc(p.from, to, headPos, tHead, false)
                        val prevT = max(StarFieldFront.IGNITION_FRACTION, tHead - 0.02f)
                        val posPrev = StarFieldFront.meteorArc(p.from, to, headPos, prevT, false)
                        val velDir = (posNow - posPrev).let { if (it.lengthSquared() > 1e-8f) it.normalized() else V3(0f, -1f, 0f) }

                        val rate = 38f * tailStrength
                        val carry = (sparkCarry[path] ?: 0f) + rate * dt
                        var emitCount = carry.toInt()
                        sparkCarry[path] = carry - emitCount
                        while (emitCount > 0) {
                            emitCount--
                            if (meteorSparks.size >= MAX_METEOR_SPARKS) meteorSparks.removeAt(0)
                            val jitter = V3(
                                (sparkRng.nextFloat() - 0.5f) * 0.024f,
                                (sparkRng.nextFloat() - 0.5f) * 0.024f,
                                (sparkRng.nextFloat() - 0.5f) * 0.024f,
                            )
                            val vel = velDir * (-0.06f - sparkRng.nextFloat() * 0.06f) + V3(
                                (sparkRng.nextFloat() - 0.5f) * 0.08f,
                                -0.05f - sparkRng.nextFloat() * 0.09f,
                                (sparkRng.nextFloat() - 0.5f) * 0.08f,
                            )
                            meteorSparks += MeteorSpark(
                                pos = posNow + jitter,
                                vel = vel,
                                birth = now,
                                life = 0.42 + sparkRng.nextDouble() * 0.36,
                                half = 0.0028f + sparkRng.nextFloat() * 0.0026f,
                                tint = tint,
                            )
                        }
                    }
                }
            }

            // 着陆余烬保留 0.55 s 柔缓淡消，避免尾迹瞬间截断
            val emberIt = landingEmbers.entries.iterator()
            while (emberIt.hasNext()) {
                val (_, ember) = emberIt.next()
                val age = now - ember.landedAt
                if (age >= EMBER_FADE_SEC) {
                    emberIt.remove()
                    continue
                }
                val u = (age / EMBER_FADE_SEC).toFloat().coerceIn(0f, 1f)
                val fadeK = (1f - u).let { it * it }
                val baseTail = ((ember.duration.toFloat() - StarMeteorBatch.TRAIL_WINDOW_SEC) / ember.duration.toFloat()).coerceIn(0f, 0.99f)
                val tTail = baseTail + (1f - baseTail) * u
                meteorBatch.addTrail(
                    from = ember.from,
                    to = ember.to,
                    head = headPos,
                    tTail = tTail,
                    tHead = 1f,
                    returning = false,
                    tailStrength = 0.22f * fadeK,
                    tint = ember.tint,
                    headHalfWidth = ember.headHalfWidth * (1f - 0.35f * u),
                    eye = headPos,
                )
            }
        } else {
            landingEmbers.clear()
            meteorSparks.clear()
        }
        meteorBatch.commit()

        // 更新并上传星屑火花批次
        if (meteorSparks.isNotEmpty() || hadMeteorSparks) {
            val drag = if (dt > 0f) exp(-1.6f * dt) else 1f
            var writeIdx = 0
            val it = meteorSparks.iterator()
            while (it.hasNext()) {
                val s = it.next()
                val age = now - s.birth
                if (age >= s.life || reduceMotion) {
                    it.remove()
                    continue
                }
                if (dt > 0f) {
                    s.vel = s.vel * drag + V3(0f, -0.14f * dt, 0f)
                    s.pos = s.pos + s.vel * dt
                }
                val t = (age / s.life).toFloat().coerceIn(0f, 1f)
                val env = (1f - t).pow(1.4f) * (t / 0.12f).coerceIn(0f, 1f)
                val c = V3(
                    0.85f * (1f - t) + s.tint.x * t,
                    0.90f * (1f - t) + s.tint.y * t,
                    1.00f * (1f - t) + s.tint.z * t,
                )
                val b = 0.72f * env
                meteorSparkBatch.quad(
                    writeIdx++,
                    s.pos,
                    s.half * (1f - 0.45f * t),
                    StarFieldAtlas.Cell.DOT,
                    StarFieldAtlas.pack(c.x * b, c.y * b, c.z * b),
                    headPos,
                )
            }
            for (q in writeIdx until MAX_METEOR_SPARKS) meteorSparkBatch.hide(q)
            meteorSparkBatch.upload()
            hadMeteorSparks = writeIdx > 0
        }
    }

    private fun writeConstellationLinks(
        g: com.fuan.notes.core.starfield.StarFieldGraph,
        eyeLocal: V3,
        fade: Float,
        effectiveHover: Int?,
    ) {
        val batch = constellationLinkBatch ?: return
        val filter = activeFilter
        val showHover = effectiveHover != null && effectiveHover != selected && effectiveHover in g.nodes.indices
        val tetherIdx = selected?.takeIf { frontPath(it) != null }

        // 静谧默认观星态：零连线！
        if (filter == null && !showHover && tetherIdx == null) {
            batch.clear()
            return
        }

        val scale = max(seaPose.scale, 0.25f)
        val avoidR = StarLinkAvoidance.WORLD_AVOID_RADIUS / scale
        val fadeInner = StarLinkAvoidance.WORLD_FADE_INNER / scale
        val fadeOuter = StarLinkAvoidance.WORLD_FADE_OUTER / scale
        val halfW = (CONSTELLATION_HALF_WIDTH / scale).coerceIn(0.0012f, 0.0048f)
        batch.beginWrite()

        val drawnPairs = HashSet<Long>()
        fun pairKey(a: Int, b: Int): Long = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()

        // 1) 三态筛选星座聚焦（0.16 alpha，子集内部连线）
        if (filter != null) {
            val matched = StarFieldFilterMath.matchingIndices(g, filter)
            if (matched.isNotEmpty()) {
                val b = 0.16f * fade
                for (l in g.links) {
                    if (l.a in matched && l.b in matched) {
                        val pa = positions.getOrNull(l.a) ?: continue
                        val pb = positions.getOrNull(l.b) ?: continue
                        val ca = starlightTint(StarFieldAtlas.folderColors[colorIndex[l.a]])
                        val cb = starlightTint(StarFieldAtlas.folderColors[colorIndex[l.b]])
                        batch.addArc(
                            pa, pb, ca, cb, b, halfW, eyeLocal, grow = 1f,
                            avoidRadius = avoidR, fadeInner = fadeInner, fadeOuter = fadeOuter,
                        )
                        drawnPairs += pairKey(l.a, l.b)
                    }
                }
            }
        }

        // 2) 悬停星体直连细丝（0.18 alpha）
        if (showHover) {
            val hIdx = effectiveHover!!
            val pa = positions.getOrNull(hIdx)
            if (pa != null) {
                val ca = starlightTint(StarFieldAtlas.folderColors[colorIndex[hIdx]])
                val b = 0.18f * fade
                for (j in g.neighbors[hIdx]) {
                    if (!drawnPairs.add(pairKey(hIdx, j))) continue
                    val pb = positions.getOrNull(j) ?: continue
                    val cb = starlightTint(StarFieldAtlas.folderColors[colorIndex[j]])
                    batch.addArc(
                        pa, pb, ca, cb, b, halfW, eyeLocal, grow = 1f,
                        avoidRadius = avoidR, fadeInner = fadeInner, fadeOuter = fadeOuter,
                    )
                }
            }
        }

        // 3) 选中面前晶球时，向上方原始天穹星位延伸一条极淡牵引丝（0.14 alpha，到 65% 处柔和淡出）
        if (tetherIdx != null) {
            val orbPos = positions.getOrNull(tetherIdx)
            val skyOrigin = home.getOrNull(tetherIdx)?.let { it * (1f + RECEDE_AMOUNT * recedeCur) }
            if (orbPos != null && skyOrigin != null && orbPos.distance(skyOrigin) > 0.2f) {
                val c = starlightTint(StarFieldAtlas.folderColors[colorIndex[tetherIdx]])
                val silver = V3(0.74f, 0.86f, 1.0f)
                batch.addArc(
                    from = orbPos,
                    to = skyOrigin,
                    cFrom = c,
                    cTo = silver,
                    brightness = 0.14f * fade,
                    halfWidth = halfW * 0.9f,
                    eye = eyeLocal,
                    grow = 0.65f,
                    fadeAt = 0.65f,
                    avoidRadius = avoidR,
                    fadeInner = fadeInner,
                    fadeOuter = fadeOuter,
                )
            }
        }

        batch.commit()
    }

    private fun writeActiveLinks(l: Links, grow: Float, eyeLocal: V3) {
        val batch = activeLinkBatches[l.slot] ?: return
        val from = positions.getOrNull(l.from) ?: return
        val cFrom = linkTint(StarFieldAtlas.folderColors[colorIndex[l.from]])
        val scale = max(seaPose.scale, 0.25f)
        val avoidR = StarLinkAvoidance.WORLD_AVOID_RADIUS / scale
        val fadeInner = StarLinkAvoidance.WORLD_FADE_INNER / scale
        val fadeOuter = StarLinkAvoidance.WORLD_FADE_OUTER / scale
        val halfW = (ACTIVE_LINK_HALF_WIDTH / scale).coerceIn(0.0018f, 0.0068f)
        batch.beginWrite()
        for (j in l.to) {
            val to = positions.getOrNull(j) ?: continue
            val cTo = linkTint(StarFieldAtlas.folderColors[colorIndex[j]])
            batch.addArc(
                from, to, cFrom, cTo, ACTIVE_LINK_BRIGHTNESS, halfW, eyeLocal, grow,
                avoidRadius = avoidR, fadeInner = fadeInner, fadeOuter = fadeOuter,
            )
        }
        batch.commit()
    }

    private fun writeLinkPulses(l: Links, grow: Float, now: Double, eyeLocal: V3) {
        val batch = linkPulseBatch ?: return
        if (reduceMotion || grow < 0.25f || l.to.isEmpty()) {
            clearLinkPulses()
            return
        }
        val from = positions.getOrNull(l.from) ?: return
        val cFrom = linkTint(StarFieldAtlas.folderColors[colorIndex[l.from]])
        val scale = max(seaPose.scale, 0.25f)
        val avoidR = StarLinkAvoidance.WORLD_AVOID_RADIUS / scale
        val fadeInner = StarLinkAvoidance.WORLD_FADE_INNER / scale
        val fadeOuter = StarLinkAvoidance.WORLD_FADE_OUTER / scale
        val half = (PULSE_HALF / scale).coerceIn(0.004f, 0.016f)
        var q = 0
        for ((idx, j) in l.to.withIndex()) {
            val to = positions.getOrNull(j) ?: continue
            val cTo = linkTint(StarFieldAtlas.folderColors[colorIndex[j]])
            val ctrl = StarLinkAvoidance.controlPoint(from, to, eyeLocal, avoidR)
            for (k in 0 until PULSES_PER_LINK) {
                if (q >= linkPulseCapacity) break
                val phase = ((now * 0.55 + idx * 0.17 + k.toFloat() / PULSES_PER_LINK) % 1.0).toFloat()
                if (phase > grow) {
                    batch.hide(q)
                } else {
                    val pos = StarLinkAvoidance.bezier(from, ctrl, to, phase)
                    val eyeFade = StarLinkAvoidance.eyeFade(pos, eyeLocal, fadeInner, fadeOuter)
                    val env = sin(PI * (phase / max(grow, 0.01f)))
                    val b = env * 0.58f * eyeFade
                    if (eyeFade < 0.01f || b < 0.01f) {
                        batch.hide(q)
                    } else {
                        val c = cFrom + (cTo - cFrom) * phase
                        val col = StarFieldAtlas.pack(
                            min(1f, c.x * b),
                            min(1f, c.y * b),
                            min(1f, c.z * b),
                        )
                        batch.quad(q, pos, half * (0.7f + 0.35f * env), StarFieldAtlas.Cell.DOT, col, eyeLocal)
                    }
                }
                q++
            }
        }
        while (q < linkPulseCapacity) { batch.hide(q); q++ }
        batch.upload()
    }

    private fun clearLinkPulses() {
        val batch = linkPulseBatch ?: return
        for (q in 0 until linkPulseCapacity) batch.hide(q)
        batch.upload()
    }

    private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun starlightTint(folderColor: V3): V3 =
        V3(0.93f, 0.96f, 1f) * 0.38f + folderColor * 0.62f

    private fun linkTint(folderColor: V3): V3 =
        V3(0.76f, 0.87f, 1f) * 0.58f + folderColor * 0.42f

    private fun gazeGlowRadius(i: Int, d: Float): Float {
        val hit = hits.getOrNull(i)?.second?.tc()?.scaleVector?.x ?: (d * tan(1.8f * DEG))
        val angle = (atan(hit / d) * StarHitSizing.GLOW_RATIO).coerceIn(StarHitSizing.GLOW_MIN, StarHitSizing.GLOW_MAX)
        return d * tan(angle) * 2.1f
    }

    private fun updateGaze(gazeOrigin: V3?, gazeDir: V3?) {
        if (!drawGazeGlow || gazeOrigin == null || gazeDir == null || gazeDir.lengthSquared() <= 1e-8f || gazeOnPanel) {
            if (gazeStar != null) { gazeStar = null; dirty = true; constellationLinksDirty = true }
            return
        }
        val next = pick(gazeOrigin, gazeDir, limit = GAZE_PICK_LIMIT, skipShielded = true)
        if (next != gazeStar) {
            dirty = true
            constellationLinksDirty = true
        }
        gazeStar = next
    }

    // —— 标签 ——

    private fun setGroupNames(list: List<StarFieldLayout.GroupLabel>) {
        groupNameData = list.take(panels.groupNames.size)
        panels.groupNames.forEachIndexed { k, s ->
            val l = groupNameData.getOrNull(k)
            if (l != null) {
                s.text = l.text
                s.memberCount = l.members.size
                s.owner = k
            } else {
                s.owner = null
                s.target = 0f
            }
        }
    }

    private fun retireGroupNames() {
        groupNameData = emptyList()
        panels.groupNames.forEach { it.owner = null; it.target = 0f }
    }

    private fun titleSlot(i: Int): StarPanelSlot? {
        titleSlots[i]?.let { return it }
        val g = graph ?: return null
        val free = panels.titles.firstOrNull { it.owner == null && it.opacity <= 0f } ?: return null
        free.owner = i
        free.text = g.nodes[i].title
        free.opacity = 0f
        titleSlots[i] = free
        return free
    }

    private fun updateLabels(now: Double, dt: Float, headPos: V3, pose: StarViewPose, entered: Double, effectiveHover: Int?) {
        val g = graph ?: return
        val labelsOn = entered >= StarFieldIgnition.labelsStart
        val want = linkedSetOf<Int>()
        if (labelsOn) {
            selected?.let { want += it }
            if (!gazeOnPanel) effectiveHover?.let { want += it }
            for ((path, pull) in pulls) if (!pull.returning) g.indexOf[path]?.let { want += it }
            if (aiGathered == null) want += titleWanted
        }
        // 优先保留当前阅读与注视的星名，免得密集的相邻标题穿过卡片或压在一起。
        val occupied = if (want.isEmpty()) mutableListOf() else cardShieldBoxes(headPos).toMutableList()
        val titleCapacity = panels.titles.size
        var visibleTitles = 0
        want.removeAll { i ->
            if (visibleTitles >= titleCapacity) return@removeAll true
            val p = pose.apply(positions[i])
            val d = max(p.distance(headPos), 0.3f)
            val node = g.nodes[i]
            val delta = titleAngles[node.path] ?: -TITLE_DROP
            val at = p + V3.UP * (d * tan(delta * DEG))
            val w = min(estimateWidth(node.title, 19f), StarPanelSizes.TitleW.value / 1360f)
            val box = StarFieldFront.box(at, w * d, 0.021f * d, headPos)
            val hidden = occupied.any { it.overlaps(box, 0.2f * DEG) }
            if (!hidden) {
                occupied.add(box)
                visibleTitles++
            }
            hidden
        }
        for (i in want) if (!titleSlots.containsKey(i)) titleSlot(i)

        var titleAnchor: Triple<V3, Float, Float>? = null
        val ps = panels.ptScale
        val it = titleSlots.entries.iterator()
        while (it.hasNext()) {
            val (i, s) = it.next()
            if (i in want) {
                s.target = 1f
                s.hideAt = null
                s.byGaze = i !in titleWanted && frontPath(i) == null
            } else if (s.target > 0) {
                if (s.hideAt == null) s.hideAt = now + if (s.byGaze) 0.25 else 0.0
                if (now >= s.hideAt!!) s.target = 0f
            }
            if (reduceMotion) s.step(1f, 0f, 0f) else s.step(dt, 0.28f, 0.22f)
            if (s.opacity <= 0f && s.target <= 0f) { s.owner = null; it.remove(); continue }
            val p = pose.apply(positions[i])
            val d = max(p.distance(headPos), 0.3f)
            val rise = (1f - s.opacity) * 0.4f
            val angle = titleAngles[g.nodes[i].path] ?: -TITLE_DROP
            val at = p + V3(0f, d * tan((angle - rise) * DEG), 0f)
            val (yaw, pitch) = facing(at, headPos)
            s.entity.place(at, yaw, pitch, d * ps)
            if (i == selected) titleAnchor = Triple(at, d, estimateWidth(s.text, 18f) * d)
        }
        updateStarPutBack(titleAnchor, headPos, dt)

        // 分组名：没有选中且没有聚拢/AI高亮时显示；推送到星穹后方以保持相同视角大小而不遮挡高空星射线
        val groupsOn = labelsOn && selected == null && flight == null && aiGathered == null && aiRelevance == null
        val timeMatched = (activeFilter as? StarFieldFilter.TimeCursor)?.let { StarFieldFilterMath.matchingIndices(g, it) }
        panels.groupNames.forEachIndexed { k, s ->
            val l = groupNameData.getOrNull(k)
            val focusMatch = when (val f = activeFilter) {
                null -> true
                is StarFieldFilter.Folder -> l?.text == f.folder.ifEmpty { "根目录" }
                is StarFieldFilter.Tag -> l?.text == (if (f.tagGroup == StarFieldLayout.UNTAGGED) "无标签" else f.tagGroup)
                is StarFieldFilter.TimeCursor -> l != null && timeMatched != null && l.members.any { it in timeMatched }
            }
            s.target = if (groupsOn && l != null && s.owner != null && focusMatch) 1f else 0f
            if (reduceMotion) s.step(1f, 0f, 0f) else s.step(dt, 0.32f, 0.24f)
            if (s.opacity <= 0f || l == null) return@forEachIndexed
            val p = pose.apply(l.position)
            val d = max(p.distance(headPos), 0.3f)
            val dir = (p - headPos).let { if (it.lengthSquared() > 1e-6f) it.normalized() else V3.FORWARD }
            val dFar = max(d + 1.5f, 13.5f)
            val pFar = headPos + dir * dFar
            val (yaw, pitch) = facing(pFar, headPos)
            s.entity.place(pFar, yaw, pitch, dFar * ps)
        }

        // 聚拢的组名 + 命中体 + 「放回」（置于组名正上方且与 GroupH 零重叠并略前移）
        frontGroups.groups.forEachIndexed { k, grp ->
            val name = gatherSlots[grp.id] ?: return@forEachIndexed
            val pos = grp.labelPosition
            val d = max(pos.distance(headPos), 0.3f)
            if (reduceMotion) name.step(1f, 0f, 0f) else name.step(dt, 0.28f, 0.22f)
            name.entity.place(pos, grp.yaw, 0f, d * ps)
            val w = estimateWidth(grp.label, 20f) + 0.016f
            val hgt = 0.045f
            groupHits.getOrNull(k)?.let { hit ->
                hit.enabled = name.opacity > 0.5f
                val forwardHitPos = pos + V3(sin(grp.yaw), 0f, cos(grp.yaw)) * 0.008f
                hit.placeScaled(forwardHitPos, grp.yaw, w * d, hgt * d, 0.01f)
                groupHitIndex[hit.id] = k
            }
            groupPutBackSlots[grp.id]?.let { b ->
                if (reduceMotion) b.step(1f, 0f, 0f) else b.step(dt, 0.28f, 0.22f)
                val upOffset = ((StarPanelSizes.GroupH.value + StarPanelSizes.PutBackH.value) * 0.5f + 8f) / 1360f * d
                val toUser = V3(sin(grp.yaw), 0f, cos(grp.yaw))
                b.entity.place(pos + V3(0f, upOffset, 0f) + toUser * 0.02f, grp.yaw, 0f, d * ps)
            }
        }
        for (k in frontGroups.groups.size until groupHits.size) groupHits[k].enabled = false
        panels.gatherNames.forEach { if (it.owner == null) it.step(if (reduceMotion) 1f else dt, 0.28f, 0.22f) }
        panels.putBacks.forEach { if (it.owner == null && it !== starPutBack) it.step(if (reduceMotion) 1f else dt, 0.28f, 0.22f) }
    }

    private fun updateStarPutBack(anchor: Triple<V3, Float, Float>?, headPos: V3, dt: Float) {
        val b = starPutBack ?: return
        val path = selectedPath
        val show = anchor != null && path != null && pulls[path]?.let { !it.returning && it.landed } == true
        b.target = if (show) 1f else 0f
        if (show) { b.owner = path; b.text = "" } else if (b.opacity <= 0f) b.owner = null
        if (reduceMotion) b.step(1f, 0f, 0f) else b.step(dt, 0.28f, 0.22f)
        if (b.opacity <= 0f || anchor == null) return
        val (pos, d, _) = anchor
        val toHead = (headPos - pos).let { if (it.lengthSquared() > 1e-6f) it.normalized() else V3(0f, 0f, 1f) }
        val downOffset = ((StarPanelSizes.TitleH.value + StarPanelSizes.PutBackH.value) * 0.5f + 10f) / 1360f * d
        val at = pos + V3(0f, -downOffset, 0f) + toHead * 0.02f
        val (yaw, pitch) = facing(at, headPos)
        b.entity.place(at, yaw, pitch, d * panels.ptScale)
    }

    fun putBackSelectedStar() {
        val p = selectedPath ?: return
        if (pulls[p] != null) onPutBackStar(p)
    }

    // —— 极限 ——

    private var seaDiameterCache: Float? = null

    fun scaleRange(): ClosedFloatingPointRange<Float> {
        val diameter = seaDiameterCache ?: StarFieldLimits.seaDiameter(home).also { seaDiameterCache = it }
        val biggest = StarFieldLook.ORB_RADIUS_MAX * 2f
        val farthest = home.maxOfOrNull { it.length() } ?: 7.2f
        return StarFieldLimits.scaleRange(diameter, biggest, farthest)
    }

    val shellRadius: Float get() = if (home.isEmpty()) 6.0f else home.map { it.length() }.sorted()[home.size / 2]

    fun folderColor(path: String): V3? = graph?.indexOf?.get(path)?.let { starlightTint(StarFieldAtlas.folderColors[colorIndex[it]]) }

    val starCount get() = graph?.count ?: 0

    val ptScale: Float get() = panels.ptScale

    fun dispose() {
        origin.getParent()?.removeChild(origin)
        origin.destroy(true)
        listOf(
            material, domeMaterial, skyStarMaterial, coreMaterial,
            domeTexture, starSurfaceTex, starNormalTex,
            domeMesh, orbSphereMesh, coreSphereMesh,
        ).forEach { runCatching { it.close() } }
        shellMaterials.flatten().forEach { runCatching { it.close() } }
    }

    companion object {
        const val TAG = "FuanStar"
        const val QUADS_PER_STAR = 5
        const val ORB_POOL = 32
        const val ORB_NEAR_THRESHOLD = 2.5f
        const val ORB_FLOAT_AMP = 0.004f
        const val MAX_ACTIVE_METEORS = 48
        const val MAX_METEOR_SPARKS = 240
        const val EMBER_FADE_SEC = 0.55
        const val SKY_STAR_COUNT = 2048
        private const val DOME_EXPOSURE = 0.88f
        private const val DISTANT_STAR_EXPOSURE = 0.65f
        private const val DISTANT_STAR_FOCUS_DIM = 0.86f
        private const val DISTANT_STAR_READING_DIM = 0.72f
        const val PULSES_PER_LINK = 3
        const val CONSTELLATION_LINK_CAP = 320
        const val PULSE_DURATION = 0.6
        const val PULSE_AMOUNT = 0.55f
        const val BATCH_EXTENT = 2000f
        const val BACKGROUND_RADIUS = 35f
        const val WALL_DISTANCE = 60f
        const val WALL_NAME = "starfield.wall"
        const val HIT_PREFIX = "starfield.hit."
        const val BRIGHTNESS_SCALE = 0.92f
        const val REFACE_THRESHOLD = 0.01f
        const val CONSTELLATION_HALF_WIDTH = 0.0020f
        const val ACTIVE_LINK_HALF_WIDTH = 0.0034f
        const val ACTIVE_LINK_BRIGHTNESS = 0.42f
        const val PULSE_HALF = 0.009f
        const val LINK_GROW = 0.6
        const val LINK_RETRACT = 0.4
        const val STATE_TAU = 0.12f
        const val RECEDE_AMOUNT = 0.14f
        const val RING_SIZE = 1.75f
        const val RING_BRIGHTNESS = 0.72f
        const val CARD_RING_BRIGHTNESS = 0.50f
        const val GAZE_BRIGHTNESS = 0.88f
        const val TITLE_DROP = 2.25f
        const val GAZE_PICK_LIMIT = 2.6f * DEG
        const val PUT_BACK_GAP = 0.012f
        const val SHIELD_INTERVAL = 0.1
        const val PI = Math.PI.toFloat()

        // 严格分层渲染顺序：杜绝透明 Compose 面板写深度产生黑框（Pitfall #16），同时保持层级清晰
        const val LAYER_SKY_DOME = -900f
        const val LAYER_SKY_STARS = -850f
        const val LAYER_CONSTELLATION_LINES = -550f
        const val LAYER_METEORS = -470f
        const val LAYER_STARS = -450f
        const val LAYER_ACTIVE_LINKS = -445f
        const val LAYER_LINK_PULSES = -442f
        const val LAYER_WAVE = -440f
        const val LAYER_ORB_CORES = -320f
        const val LAYER_ORB_SHELLS = -310f
        const val IN_FRONT_OF_PANELS = 20f

        fun estimateWidth(text: String, sizeDp: Float): Float {
            val units = text.sumOf { if (it.code < 128) 0.55 else 1.0 }.toFloat()
            return (units * sizeDp + 16f) / 1360f
        }
    }
}
