package com.fuan.notes.ui.starfield

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.CanvasNotice
import com.fuan.notes.core.ai.CanvasSpatial
import com.fuan.notes.core.ai.CanvasUndoJournal
import com.fuan.notes.core.ai.CanvasWrite
import com.fuan.notes.core.ai.CardSize
import com.fuan.notes.core.ai.HighlightItem
import com.fuan.notes.core.ai.NoteDraft
import com.fuan.notes.core.ai.SpatialPose
import com.fuan.notes.core.ai.StarGroup
import com.fuan.notes.core.ai.StarLayoutMode
import com.fuan.notes.core.ai.StarMapActions
import com.fuan.notes.core.ai.StarMapSnapshot
import com.fuan.notes.core.ai.StarMotionQueue
import com.fuan.notes.core.ai.StarRestoreRules
import com.fuan.notes.core.ai.StarRestoreScope
import com.fuan.notes.core.ai.TagChange
import com.fuan.notes.core.ai.TagChangeResult
import com.fuan.notes.core.ai.WritePreview
import com.fuan.notes.core.starfield.DEG
import com.fuan.notes.core.starfield.StarAngularBox
import com.fuan.notes.core.starfield.StarCardSwap
import com.fuan.notes.core.starfield.StarFieldArrangement
import com.fuan.notes.core.starfield.StarReview
import com.fuan.notes.core.starfield.StarFieldCache
import com.fuan.notes.core.starfield.StarFieldCardDeck
import com.fuan.notes.core.starfield.StarFieldCardFrame
import com.fuan.notes.core.starfield.StarFieldCardLayout
import com.fuan.notes.core.starfield.StarFieldCardSize
import com.fuan.notes.core.starfield.StarFieldFilter
import com.fuan.notes.core.starfield.StarFieldFilterMath
import com.fuan.notes.core.starfield.StarFieldFront
import com.fuan.notes.core.starfield.StarFieldGraph
import com.fuan.notes.core.starfield.StarFieldPoseMath
import com.fuan.notes.core.starfield.StarFieldWrite
import com.fuan.notes.core.starfield.StarGestureMath
import com.fuan.notes.core.starfield.StarPinchTarget
import com.fuan.notes.core.starfield.StarTagFloat
import com.fuan.notes.core.starfield.StarTagOption
import com.fuan.notes.core.starfield.StarViewPose
import com.fuan.notes.core.starfield.V2
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.starfield.openMakingRoom
import com.fuan.notes.data.StarFieldData
import com.fuan.notes.data.StarFieldStore
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.StarAiController
import com.pico.spatial.core.ecs.Entity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** 一张卡的实体：名片尺寸、阅读尺寸各一块面板，加横条命中体，并持有用于平滑插值过渡的渲染位置快照。 */
class StarCardSlot(val index: Int, val card: Entity, val reading: Entity, val handle: Entity) {
    var path by mutableStateOf<String?>(null)
    var size by mutableStateOf(StarFieldCardSize.CARD)
    var anchored by mutableStateOf(false)
    var handleGazed by mutableStateOf(false)
    var handleDragging by mutableStateOf(false)
    var generation by mutableIntStateOf(0)
    val alpha = mutableFloatStateOf(0f)
    var opacity = 0f
    var closing = false
    var swapStart: Double? = null
    var scale = 1f
    var dim = 1f
    var renderedCenter: V3? = null
    var renderedYaw: Float? = null
}

/**
 * 星图的操作中心：环绕星域视角、群落聚焦、唤星与选中、卡片、聚拢 / 聚焦 / 放回 / 归位、排布切换与 AI 工具桥。
 */
class StarFieldController(
    val repo: VaultRepository,
    val scene: StarFieldScene,
    val cardSlots: List<StarCardSlot>,
    private val scope: CoroutineScope,
    private val clock: () -> Double,
    private val requestExit: (editPath: String?) -> Unit,
) : StarMapActions {
    val deck = StarFieldCardDeck()
    var arrangement by mutableStateOf(StarFieldArrangement.FOLDER)
        private set
    var activeFilter by mutableStateOf<StarFieldFilter?>(null)
        private set
    val focusedFolder: String?
        get() = (activeFilter as? StarFieldFilter.Folder)?.folder
    var folderNames by mutableStateOf<List<String>>(emptyList())
        private set
    var tagOptions by mutableStateOf<List<StarTagOption>>(emptyList())
        private set
    var timeBounds by mutableStateOf<Pair<Long, Long>?>(null)
        private set
    var timeMinLabel by mutableStateOf("")
        private set
    var timeMaxLabel by mutableStateOf("")
        private set
    var timeCursorProgress by mutableStateOf<Float?>(null)
        private set
    var timeCursorLabel by mutableStateOf("")
        private set
    var reflectionText by mutableStateOf<String?>(null)
        private set
    var audio: StarFieldAudio? = null

    private val dataCache = HashMap<StarFieldArrangement, StarFieldData>()
    var entryYaw = 0f
    private var homeYaw = 0f
    var reduceMotion = false
        set(v) { field = v; scene.reduceMotion = v }
    val queue = StarMotionQueue()
    var ai: StarAiController? = null
    var previewCard: StarPreviewCard? = null
    var tagFloats: StarTagFloats? = null
    var canvasNotice: StarCanvasNotice? = null
    private var behindPreview: Set<String> = emptySet()
    private var dimmed: Set<String> = emptySet()
    private var lastPreviewFrame: StarFieldCardFrame? = null
    private var poseAnim: PoseAnimation? = null
    private var summonCardJob: Job? = null
    private var lastCardTickTime: Double? = null
    var message by mutableStateOf<String?>(null)
    var handTrackingSeen by mutableStateOf(false)
    var draggingCardPath by mutableStateOf<String?>(null)
    private val now get() = clock()

    val isAnimatingPose: Boolean get() = poseAnim != null
    val hasFrontOrHighlight: Boolean
        get() = scene.selected != null || activeFilter != null || scene.aiRelevance != null || scene.pulledPaths.isNotEmpty()

    val showQuickPrompts: Boolean
        get() = repo.index.notes.isNotEmpty() && ai?.isBusy != true && reflectionText == null && !previewShowing

    fun review(mode: StarReview) {
        if (!showQuickPrompts) return
        val graph = scene.data?.graph ?: return
        val index = graph.reviewTarget(mode, repo.index, scene.selectedPath, deck.anchoredPaths) ?: return
        summonAndSelect(index)
    }

    fun showReflection(text: String) { reflectionText = text }
    fun dismissReflection() { reflectionText = null }

    fun head() = scene.head
    fun forward() = scene.headForward

    // —— 进入 ——

    fun start(data: StarFieldData, head: V3, forward: V3, select: String?) {
        dataCache[data.arrangement] = data
        arrangement = data.arrangement
        clearFilter()
        refreshFilterMetadata(data.graph)
        entryYaw = headingYaw(forward)
        var yaw = entryYaw
        val target = select?.let { data.graph.indexOf[it] }
        if (target != null) yaw += StarFieldPoseMath.yawToFront(data.positions[target])
        homeYaw = yaw
        scene.seaPose = StarFieldPoseMath.canopyPose(head, yaw)
        scene.build(data, keepSelection = select, animateEntry = true, now = now)
        scene.onPutBackGroup = { id -> scope.launch { putBackGroup(id) } }
        scene.onPutBackStar = { path -> scope.launch { putBack(listOf(path)) } }
        scene.cardShieldBoxes = { h -> cardShieldBoxes(h) }
        scene.cardHandleThings = { cardHandleThings() }
        Log.i(TAG, "记忆星域就绪：${data.graph.count} 颗星、${data.graph.links.size} 条连线；排布 ${data.arrangement.label}")
    }

    fun headingYaw(f: V3): Float = if (f.x * f.x + f.z * f.z < 1e-8f) 0f else atan2(-f.x, -f.z)

    // —— 每帧 ——

    fun tick(now: Double) {
        poseAnim?.let { a ->
            val p = a.step(now)
            if (p != null) scene.seaPose = p
            if (a.done) poseAnim = null
        }
        tickCards(now)
    }

    // —— 主题星座 / 标签 / 时间三态筛选与旋正 ——

    fun focusFolder(folder: String?) {
        val next = if (folder == null || folder == focusedFolder) null else StarFieldFilter.Folder(folder)
        applyFilter(next)
    }

    fun focusTag(tagKey: String?) {
        val cur = (activeFilter as? StarFieldFilter.Tag)?.tagGroup
        val next = if (tagKey == null || tagKey == cur) null else StarFieldFilter.Tag(tagKey)
        applyFilter(next)
    }

    fun scrubTime(progress: Float?) {
        if (progress == null) {
            clearFilter()
            return
        }
        val p = progress.coerceIn(0f, 1f)
        timeCursorProgress = p
        val g = scene.data?.graph
        timeCursorLabel = if (g != null) StarFieldFilterMath.cursorLabel(g, p) else ""
        val next = StarFieldFilter.TimeCursor(p)
        activeFilter = next
        scene.activeFilter = next
        if (scene.selected != null) select(null)
        if (g != null) {
            StarFieldFilterMath.targetAzimuth(g, scene.positions, next)?.let { az ->
                rotateToAzimuth(az, duration = 0.22)
            }
        }
    }

    private fun applyFilter(next: StarFieldFilter?) {
        if (next == null) {
            clearFilter()
            return
        }
        timeCursorProgress = null
        timeCursorLabel = ""
        activeFilter = next
        scene.activeFilter = next
        select(null)
        val g = scene.data?.graph ?: return
        StarFieldFilterMath.targetAzimuth(g, scene.positions, next)?.let { az ->
            rotateToAzimuth(az, duration = 0.55)
        }
        audio?.playSelect(4)
    }

    private fun clearFilter() {
        activeFilter = null
        scene.activeFilter = null
        timeCursorProgress = null
        timeCursorLabel = ""
    }

    private fun rotateToAzimuth(azimuth: Float, duration: Double = 0.55) {
        val faceYaw = headingYaw(forward())
        val targetYaw = faceYaw - azimuth
        animatePose(scene.seaPose.copy(yaw = targetYaw), duration = duration)
    }

    private fun refreshFilterMetadata(graph: StarFieldGraph) {
        folderNames = StarFieldFilterMath.folderOptions(graph)
        tagOptions = StarFieldFilterMath.tagOptions(graph)
        val bounds = StarFieldFilterMath.timeBounds(graph)
        timeBounds = bounds
        if (bounds != null) {
            val spanDays = (bounds.second - bounds.first) / 86_400_000L
            timeMinLabel = StarFieldFilterMath.formatDate(bounds.first, spanDays)
            timeMaxLabel = StarFieldFilterMath.formatDate(bounds.second, spanDays)
        } else {
            val single = graph.nodes.firstOrNull()?.let { StarFieldFilterMath.formatDate(it.created, 0L) } ?: ""
            timeMinLabel = single
            timeMaxLabel = single
        }
        val cur = timeCursorProgress
        timeCursorLabel = if (cur != null) StarFieldFilterMath.cursorLabel(graph, cur) else ""
    }

    fun rotateToStar(index: Int) {
        val p = scene.positions.getOrNull(index) ?: return
        val faceYaw = headingYaw(forward())
        val targetYaw = faceYaw + StarFieldPoseMath.yawToFront(p)
        animatePose(scene.seaPose.copy(yaw = targetYaw), duration = 0.55)
    }

    // —— 选中与流星唤落 ——

    /** 点击星体：若在星域中则沿弧线飞至面前并伴随名片；若已在面前则直接选中切换名片。 */
    fun summonAndSelect(index: Int) {
        val g = scene.data?.graph ?: return
        if (index !in g.nodes.indices) return
        val path = g.nodes[index].path
        summonCardJob?.cancel()
        summonCardJob = null
        if (scene.frontPath(index) == null) {
            val h = head()
            val gatheredPaths = gathered.flatMap { it.paths }.toSet()
            val anchored = deck.anchoredPaths.toSet()
            val stale = (scene.pulledPaths - path - gatheredPaths - anchored).sorted()
            if (stale.isNotEmpty()) scene.release(stale, now = now)
            val target = StarFieldFront.focusPoint(h, forward(), obstacles(h, stale.toSet() + path))
            audio?.playMeteor()
            scene.select(index, now)
            scene.pull(listOf(path to target), listOf(0.0), now)
            if (reduceMotion) {
                showCurrent(path, besideOrb = target)
            } else {
                summonCardJob = scope.launch {
                    pause(0.45)
                    if (scene.selectedPath == path) showCurrent(path, besideOrb = target)
                }
            }
        } else {
            scene.select(index, now)
            audio?.playSelect(g.nodes[index].linkCount)
            showCurrent(path, besideOrb = scene.frontTarget(path) ?: scene.rootPosition(path))
        }
    }

    fun select(index: Int?, openCard: Boolean = true) {
        val g = scene.data?.graph ?: return
        summonCardJob?.cancel()
        summonCardJob = null
        scene.select(index, now)
        if (index == null) {
            deck.current?.let { closeCard(it) }
            val gatheredPaths = gathered.flatMap { it.paths }.toSet()
            val anchored = deck.anchoredPaths.toSet()
            val singleFront = (scene.pulledPaths - gatheredPaths - anchored).sorted()
            if (singleFront.isNotEmpty()) scene.release(singleFront, now = now)
        } else {
            val path = g.nodes[index].path
            audio?.playSelect(g.nodes[index].linkCount)
            if (openCard) showCurrent(path, besideOrb = scene.frontTarget(path))
        }
    }

    fun selectPath(path: String, openCard: Boolean = true) {
        val i = scene.data?.graph?.indexOf?.get(path) ?: return
        select(i, openCard)
    }

    // —— 卡片 ——

    private fun keepouts(exclude: Set<String> = emptySet()): List<StarAngularBox> {
        val h = head()
        val out = ArrayList<StarAngularBox>()
        // 名片会在飞行中打开，按落点留位，避免在展开卡片时突然换边。
        scene.selectedPath?.let { path ->
            val point = scene.frontTarget(path) ?: scene.rootPosition(path)
            if (point != null) out += StarFieldFront.keepout(h, point)
        }
        out += scene.frontStarBoxes(h, exclude)
        return out
    }

    private fun groupBoxes() = scene.frontGroupBoxes(head())

    fun showCurrent(path: String, besideOrb: V3? = null) {
        val h = head()
        when (val change = deck.showCurrent(path, StarFieldCardSize.CARD, h, forward(), keepouts(setOf(path)), groupBoxes(), besideOrb = besideOrb)) {
            is StarFieldCardDeck.CurrentChange.Replaced -> swapSlot(change.old, path)
            StarFieldCardDeck.CurrentChange.Opened -> bindSlot(path)
            StarFieldCardDeck.CurrentChange.AlreadyOpen -> Unit
        }
        scene.cardPaths = deck.paths.toSet()
    }

    fun openCard(path: String, size: StarFieldCardSize, besideOrb: V3? = null) {
        if (deck.contains(path)) { setSize(path, size); return }
        val h = head()
        val change = deck.showCurrent(path, size, h, forward(), keepouts(setOf(path)), groupBoxes(), besideOrb = besideOrb)
        when (change) {
            is StarFieldCardDeck.CurrentChange.Replaced -> swapSlot(change.old, path)
            StarFieldCardDeck.CurrentChange.Opened -> bindSlot(path)
            else -> Unit
        }
        if (size != StarFieldCardSize.CARD) setSize(path, size)
        scene.cardPaths = deck.paths.toSet()
    }

    fun setSize(path: String, size: StarFieldCardSize) {
        if (!deck.contains(path)) return
        deck.resize(path, size, head(), keepouts(setOf(path)) + groupBoxes())
        if (deck.isAnchored(path)) deck.card(path)?.let { anchorStarBeside(path, it.frame) }
        slotOf(path)?.size = size
    }

    fun toggleSize(path: String) {
        val c = deck.card(path) ?: return
        setSize(path, if (c.size == StarFieldCardSize.CARD) StarFieldCardSize.READING else StarFieldCardSize.CARD)
    }

    fun toggleAnchor(path: String) {
        val c = deck.card(path) ?: return
        if (c.anchored) {
            deck.unanchor(path)?.let { old -> releaseSlot(old) }
            slotOf(path)?.anchored = false
            releaseAnchoredStar(path)
        } else {
            deck.anchor(path)
            slotOf(path)?.anchored = true
            anchorStarBeside(path, c.frame)
        }
        scene.cardPaths = deck.paths.toSet()
    }

    fun closeCard(path: String) {
        val c = deck.card(path) ?: return
        deck.close(path)
        releaseSlot(path)
        if (c.anchored) releaseAnchoredStar(path)
        scene.cardPaths = deck.paths.toSet()
    }

    private fun anchorStarBeside(path: String, frame: StarFieldCardFrame) {
        val target = StarFieldCardLayout.besideStar(frame, head(), forward())
        scene.pull(listOf(path to target), listOf(0.0), now)
    }

    private fun releaseAnchoredStar(path: String) {
        if (path !in scene.pulledPaths) return
        if (scene.frontGroups.groupContaining(path) != null) return
        val front = scene.pulledPaths - deck.anchoredPaths.toSet()
        scene.release(listOf(path), now = now)
        if ((front - path).isEmpty() && (scene.aiGathered != null || scene.aiRelevance != null)) {
            scene.setGathered(null); scene.setRelevance(null); scene.hideFrontGroups()
        }
    }

    fun moveCard(path: String, center: V3) {
        val before = deck.card(path)?.frame ?: return
        deck.move(path, center, head())
        slotOf(path)?.let {
            it.renderedCenter = center
            it.renderedYaw = deck.card(path)?.frame?.yaw
        }
        if (deck.isAnchored(path)) {
            val delta = center - before.center
            scene.frontTarget(path)?.let { scene.setTarget(path, it + delta, now, resizeHits = false) }
        }
    }

    /** 卡片里点双链 = 在星图里选中那颗星并将星系柔和旋正到面前视野。 */
    fun followLink(target: String, from: String) {
        val path = repo.index.resolve(target, from) ?: run { message = "没有找到「$target」"; return }
        val i = scene.data?.graph?.indexOf?.get(path) ?: return
        select(i)
        rotateToStar(i)
    }

    fun edit(path: String) = requestExit(path)

    private fun slotOf(path: String) = cardSlots.firstOrNull { it.path == path && !it.closing }

    private fun bindSlot(path: String) {
        val slot = cardSlots.firstOrNull { it.path == null } ?: cardSlots.minByOrNull { if (it.closing) 0 else 1 } ?: return
        val frame = deck.card(path)?.frame
        slot.path = path
        slot.size = deck.card(path)?.size ?: StarFieldCardSize.CARD
        slot.anchored = deck.isAnchored(path)
        slot.closing = false
        slot.generation++
        slot.opacity = 0f
        slot.renderedCenter = frame?.center
        slot.renderedYaw = frame?.yaw
        slot.swapStart = now - StarCardSwap.DELAY
    }

    private fun swapSlot(old: String, path: String) {
        slotOf(old)?.let { it.closing = true; it.swapStart = null }
        bindSlot(path)
        slotOf(path)?.swapStart = now
    }

    private fun releaseSlot(path: String) {
        slotOf(path)?.let { it.closing = true; it.swapStart = null }
    }

    fun closeAllCards() {
        deck.closeAll()
        cardSlots.forEach {
            it.path = null; it.closing = false; it.opacity = 0f; it.alpha.floatValue = 0f
            it.handleGazed = false; it.handleDragging = false
            it.renderedCenter = null; it.renderedYaw = null
            it.card.enabled = false; it.reading.enabled = false; it.handle.enabled = false
        }
        scene.cardPaths = emptySet()
    }

    private fun tickCards(now: Double) {
        val dt = (lastCardTickTime?.let { (now - it).coerceIn(0.0, 0.1) } ?: 0.016).toFloat()
        lastCardTickTime = now
        val h = head()
        val dimFollow = if (reduceMotion) 1f else min(dt / 0.22f, 1f)
        val posFollow = if (reduceMotion) 1f else min(dt / 0.14f, 1f)

        for (slot in cardSlots) {
            val path = slot.path ?: continue
            val c = deck.card(path)
            if (slot.closing || c == null) {
                val outStep = if (reduceMotion) 1f else (dt / StarCardSwap.FADE_OUT.toFloat())
                slot.opacity = max(0f, slot.opacity - outStep)
                slot.alpha.floatValue = slot.opacity
                if (slot.opacity <= 0f) {
                    slot.path = null; slot.closing = false; slot.renderedCenter = null; slot.renderedYaw = null
                    slot.handleGazed = false; slot.handleDragging = false
                    slot.card.enabled = false; slot.reading.enabled = false; slot.handle.enabled = false
                }
                continue
            }
            val swap = slot.swapStart
            if (swap != null) {
                val look = StarCardSwap.appearance(now - swap, reduceMotion)
                slot.opacity = look.opacity
                slot.scale = look.scale
                if (look.done) slot.swapStart = null
            } else { slot.opacity = 1f; slot.scale = 1f }

            val dimGoal = StarFieldWrite.cardOpacity(path, dimmed, behindPreview)
            slot.dim += (dimGoal - slot.dim) * dimFollow
            if (abs(slot.dim - dimGoal) < 0.005f) slot.dim = dimGoal
            slot.alpha.floatValue = slot.opacity * slot.dim
            slot.size = c.size
            slot.anchored = c.anchored

            val f = c.frame
            val curC = slot.renderedCenter
            val curY = slot.renderedYaw
            val smoothC = if (curC == null) f.center else curC + (f.center - curC) * posFollow
            val smoothY = if (curY == null) f.yaw else curY + StarGestureMath.wrap(f.yaw - curY) * posFollow
            slot.renderedCenter = smoothC
            slot.renderedYaw = smoothY

            val reading = c.size == StarFieldCardSize.READING
            slot.card.enabled = !reading && slot.dim > 0f
            slot.reading.enabled = reading && slot.dim > 0f
            val panel = if (reading) slot.reading else slot.card
            val center = smoothC + V3(0f, -BAR_HEIGHT / 2, 0f)
            panel.place(center, smoothY, 0f, scene.ptScale * slot.scale)
            val smoothFrame = f.copy(center = smoothC, yaw = smoothY)
            val barCenter = smoothC + V3(0f, -f.height / 2 - BAR_HEIGHT / 2 + HANDLE_Y_NUDGE, 0f) + smoothFrame.normal * HANDLE_Z_OFFSET
            slot.handle.enabled = slot.alpha.floatValue > 0.5f
            slot.handle.placeScaled(barCenter, smoothY, HANDLE_WIDTH, HANDLE_HEIGHT, HANDLE_DEPTH)
        }
        val ray = gazeRayProvider() ?: (h to forward())
        val gazedHandle = hitCardHandle(ray.first, ray.second)
        for (slot in cardSlots) {
            slot.handleGazed = slot.handle.enabled && slot.path == gazedHandle
            slot.handleDragging = slot.handle.enabled && slot.path == draggingCardPath
        }
        scene.gazedCardPath = deck.gazed(ray.first, ray.second)
    }

    /** 卡片视线检测的射线（优先眼动射线，未就绪时由控制器以头位置与朝向兜底）。 */
    var gazeRayProvider: () -> Pair<V3, V3>? = { null }

    fun cardHandleOf(e: Entity): String? = cardSlots.firstOrNull { it.handle.id == e.id && !it.closing }?.path

    /** 用射线几何检测是否落在活跃卡片底部拖动手柄上（眼动通路与头射线统一口径）。 */
    fun hitCardHandle(origin: V3, direction: V3): String? {
        val active = cardSlots.mapNotNull { slot ->
            val p = slot.path ?: return@mapNotNull null
            val card = deck.card(p) ?: return@mapNotNull null
            if (slot.closing || !slot.handle.enabled) return@mapNotNull null
            p to StarFieldCardFrame(slot.handle.tc().position.v3(), slot.renderedYaw ?: card.frame.yaw, HANDLE_WIDTH, HANDLE_HEIGHT)
        }
        if (active.isEmpty()) return null
        return StarFieldCardLayout.hit(origin, direction, active.map { it.second })?.let { active[it].first }
    }

    var panelBoxes: (V3) -> List<StarAngularBox> = { emptyList() }

    private fun cardShieldBoxes(h: V3): List<StarAngularBox> = panelBoxes(h) +
        listOfNotNull(lastPreviewFrame?.takeIf { previewShowing }, canvasNotice?.frame?.takeIf { canvasNotice?.isShowing == true })
            .map { StarFieldCardLayout.box(it, h) } + deck.cards.map { c ->
        val f = c.frame
        StarFieldCardLayout.box(f.copy(center = f.center + V3(0f, -BAR_HEIGHT / 2, 0f), height = f.height + BAR_HEIGHT), h)
    }

    private fun cardHandleThings(): List<Pair<StarPinchTarget, V3>> = deck.cards.map { c ->
        StarPinchTarget.CardHandle(c.path) to (c.frame.center + V3(0f, -c.frame.height / 2 - BAR_HEIGHT / 2 + HANDLE_Y_NUDGE, 0f) + c.frame.normal * HANDLE_Z_OFFSET)
    }

    private fun cardBoxes(h: V3) = deck.cards.map { StarFieldCardLayout.box(it.frame, h) }

    // —— 面前的东西 ——

    private fun obstacles(h: V3, moving: Set<String> = emptySet()): List<StarAngularBox> {
        val out = ArrayList(cardBoxes(h))
        scene.selectedPath?.let { p -> scene.rootPosition(p)?.let { out += StarFieldFront.keepout(h, it) } }
        out += scene.frontBoxes(h, moving)
        return out
    }

    private val gathered get() = scene.frontGroups.starGroups

    private suspend fun pause(seconds: Double) = delay((seconds * 1000).toLong())

    suspend fun putBackGroup(id: Int) {
        val g = scene.frontGroups.group(id) ?: return
        putBack(g.members)
    }

    suspend fun putBack(wanted: List<String>) { onMain { queue.run { putBackNow(wanted) } } }

    private suspend fun putBackNow(wanted: List<String>) {
        val front = scene.pulledPaths - deck.anchoredPaths.toSet()
        val list = wanted.filter { it in scene.pulledPaths }
        if (list.isEmpty()) return
        audio?.playWhoosh()
        if (scene.selectedPath in list) {
            summonCardJob?.cancel()
            summonCardJob = null
            scene.select(null, now)
        }
        deck.current?.takeIf { it in list }?.let { closeCard(it) }
        scene.release(list, StarFieldFront.staggers(list.size), now)
        scene.leaveFrontGroups(list)
        val after = StarRestoreRules.after(front - list.toSet(), scene.frontGroups.allMembers.toSet())
        scene.setGathered(after.gathered)
        if (after.clearRelevance) scene.setRelevance(null)
        if (after.gathered == null) { scene.hideFrontGroups(); scene.titleAngles.clear() }
        pause(StarFieldFront.flightTotal(list.size) + 0.05)
    }

    private suspend fun restoreNow() {
        dismissReflection()
        summonCardJob?.cancel()
        summonCardJob = null
        val pulled = (scene.pulledPaths - deck.anchoredPaths.toSet()).sorted()
        if (pulled.isNotEmpty()) audio?.playWhoosh()
        deck.current?.let { closeCard(it) }
        scene.release(pulled, StarFieldFront.staggers(pulled.size), now)
        scene.setRelevance(null)
        scene.setGathered(null)
        scene.hideFrontGroups()
        scene.titleAngles.clear()
        clearFilter()
        scene.select(null, now)
        pause(if (pulled.isEmpty()) 0.4 else StarFieldFront.flightTotal(pulled.size) + 0.05)
    }

    // —— 排布、视图 ——

    suspend fun switchArrangement(mode: StarFieldArrangement) {
        if (scene.targetArrangement == mode) return
        val current = scene.data ?: return
        arrangement = mode
        clearFilter()
        val next = dataCache[mode] ?: StarFieldStore.load(current.graph, repo.files, mode).also { dataCache[mode] = it }
        refreshFilterMetadata(next.graph)
        val pose = StarFieldPoseMath.afterArrangementSwitch(scene.seaPose, head(), entryYaw)
        poseAnim = null
        scene.rebase(pose)
        homeYaw = entryYaw
        audio?.playWhoosh()
        scene.fly(next, now)
        pause(com.fuan.notes.core.starfield.StarFieldFlight.total + 0.1)
    }

    /** 复位：回到初始星域视角与进入朝向，以当前头的位置重新居中。 */
    fun resetViewNow() {
        clearFilter()
        animatePose(StarFieldPoseMath.canopyPose(head(), homeYaw), duration = 0.55)
        scene.resizeHits()
    }

    fun rotate(deltaDeg: Float) = animatePose(StarFieldPoseMath.rotated(scene.seaPose, head(), deltaDeg * DEG))

    fun zoom(k: Float) {
        val target = StarFieldPoseMath.scaled(scene.seaPose, head(), k, scene.scaleRange())
        animatePose(target)
    }

    fun cancelPoseAnim() { poseAnim = null }

    private fun animatePose(target: StarViewPose, duration: Double = 0.38) {
        if (reduceMotion) { scene.seaPose = target; scene.resizeHits(); return }
        poseAnim = PoseAnimation(scene.seaPose, target, now, duration) { scene.resizeHits() }
    }

    fun exit() {
        dismissReflection()
        requestExit(null)
    }

    // —— 会话内仓库结构变化 ——

    suspend fun refreshIfStructureChanged() {
        val current = scene.data ?: return
        val fresh = StarFieldStore.load(repo.index, repo.files, current.arrangement)
        if (fresh.graph.sameShape(current.graph)) return
        dataCache.clear()
        dataCache[fresh.arrangement] = fresh
        refreshFilterMetadata(fresh.graph)
        when (val f = activeFilter) {
            is StarFieldFilter.Folder -> if (f.folder !in folderNames) clearFilter()
            is StarFieldFilter.Tag -> if (tagOptions.none { it.key == f.tagGroup }) clearFilter()
            is StarFieldFilter.TimeCursor -> if (timeBounds == null) clearFilter()
            null -> Unit
        }
        scene.activeFilter = activeFilter
        val keep = scene.selectedPath
        scene.build(fresh, keep, animateEntry = false, now = now)
        deck.sync(fresh.graph.nodes.map { it.path }.toSet())
        cardSlots.forEach { s -> if (s.path != null && !deck.contains(s.path!!)) s.closing = true }
        scene.cardPaths = deck.paths.toSet()
    }

    // —— StarMapActions ——

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }
    private suspend fun queued(block: suspend () -> Unit) { onMain { queue.run(block) } }

    override suspend fun snapshot() = onMain {
        val h = head()
        val f = forward()
        val spatial = LinkedHashMap<String, SpatialPose>()
        for (p in deck.paths + scene.pulledPaths.sorted()) {
            if (p in spatial) continue
            val point = deck.card(p)?.frame?.center ?: scene.rootPosition(p) ?: continue
            spatial[p] = CanvasSpatial.pose(point, h, f)
        }
        StarMapSnapshot(
            selectedPath = scene.selectedPath,
            openCards = deck.paths,
            anchoredCards = deck.anchoredPaths,
            highlighted = (scene.aiRelevance ?: emptyMap()).mapValues { it.value.toDouble() },
            gathered = gathered,
            layout = StarLayoutMode.of(arrangement.raw) ?: StarLayoutMode.FOLDER,
            front = scene.pulledPaths.sorted(),
            spatial = spatial,
        )
    }

    override suspend fun highlight(items: List<HighlightItem>) = queued {
        scene.setRelevance(if (items.isEmpty()) null else items.groupBy { it.path }.mapValues { (_, v) -> v.maxOf { it.level }.toFloat() })
        pause(0.45)
    }

    override suspend fun focusStar(path: String) = queued {
        val i = scene.data?.graph?.indexOf?.get(path) ?: return@queued
        val h = head()
        val others = scene.pulledPaths - path - gathered.flatMap { it.paths }.toSet() - deck.anchoredPaths.toSet()
        val obstacles = cardBoxes(h) + scene.frontBoxes(h, others + path)
        val target = StarFieldFront.focusPoint(h, forward(), obstacles)
        if (others.isNotEmpty()) scene.release(others.sorted(), now = now)
        audio?.playMeteor()
        scene.select(i, now)
        scene.pull(listOf(path to target), listOf(0.0), now)
        pause(StarFieldFront.METEOR_DURATION + 0.05)
        showCurrent(path, besideOrb = target)
        pause(0.3)
    }

    override suspend fun gather(groups: List<StarGroup>) = queued {
        val g = scene.data?.graph ?: return@queued
        val list = groups.map { StarGroup(it.label, it.paths.filter { p -> g.indexOf.containsKey(p) }.distinct()) }.filter { it.paths.isNotEmpty() }
        if (list.isEmpty()) return@queued
        val h = head()
        val all = list.flatMap { it.paths }
        val stale = scene.pulledPaths - all.toSet() - deck.anchoredPaths.toSet()
        val plan = StarFieldFront.gather(list.map { it.paths.size }, h, forward(), obstacles(h, all.toSet() + stale))
        if (stale.isNotEmpty()) scene.release(stale.sorted(), now = now)
        val targets = ArrayList<Pair<String, V3>>()
        list.forEachIndexed { k, grp -> grp.paths.forEachIndexed { j, p -> targets += p to plan.stars[k][j] } }
        targets.sortBy { (p, t) -> scene.rootPosition(p)?.distance(t) ?: 0f }
        val delays = StarFieldFront.staggers(targets.size)
        audio?.playMeteor(0)
        scene.setGathered(all.toSet())
        scene.pull(targets, delays, now)
        if (!reduceMotion && targets.size > 1) {
            scope.launch {
                var prev = 0.0
                for (k in 1 until targets.size) {
                    val d = delays[k]
                    val delta = d - prev
                    if (delta > 0.0) pause(delta)
                    prev = d
                    if (scene.aiGathered == null) break
                    audio?.playMeteor(k)
                }
            }
        }
        scene.showFrontGroups(list, plan)
        scene.titleAngles.clear()
        for ((k, grp) in list.withIndex()) {
            val right = V3(cos(plan.yaws[k]), 0f, -sin(plan.yaws[k]))
            val pts = plan.stars[k].map { point ->
                val v = point - plan.centers[k]
                val perspective = StarFieldFront.GATHER_DISTANCE / point.distance(h)
                V2(v.dot(right) * perspective, v.y * perspective)
            }
            val widths = grp.paths.map { StarFieldScene.estimateWidth(g.nodes[g.indexOf.getValue(it)].title, 18f) * StarFieldFront.GATHER_DISTANCE }
            val gap = StarFieldFront.GATHER_DISTANCE * tan(StarFieldScene.TITLE_DROP * DEG)
            val offs = StarFieldFront.titleOffsets(pts, widths, 0.030f, gap)
            grp.paths.forEachIndexed { j, p -> scene.titleAngles[p] = (atan(offs[j] / StarFieldFront.GATHER_DISTANCE) * 180 / Math.PI).toFloat() }
        }
        pause(StarFieldFront.flightTotal(targets.size) + 0.05)
    }

    override suspend fun restore(scope: StarRestoreScope) = queued {
        when (scope) {
            StarRestoreScope.All -> restoreNow()
            is StarRestoreScope.Some -> {
                val labels = scope.groups.mapNotNull { StarRestoreRules.matchGroup(it, gathered.map { g -> g.label }) }
                putBackNow(StarRestoreRules.paths(scope.paths, labels, gathered))
            }
        }
    }

    override suspend fun setLayout(mode: StarLayoutMode) = queued { StarFieldArrangement.of(mode.raw)?.let { switchArrangement(it) } }

    override suspend fun resetView() = queued { resetViewNow(); pause(0.55) }

    override suspend fun openCard(path: String, size: CardSize) = queued {
        openCard(path, if (size == CardSize.READING) StarFieldCardSize.READING else StarFieldCardSize.CARD)
        pause(0.3)
    }

    override suspend fun anchorCard(path: String) = queued {
        openCard(path, StarFieldCardSize.CARD)
        if (!deck.isAnchored(path)) toggleAnchor(path)
        pause(StarFieldFront.FLIGHT_DURATION + 0.05)
    }

    override suspend fun selectStar(path: String) = queued {
        selectPath(path)
        pause(0.3)
    }

    override suspend fun confirm(preview: WritePreview): Boolean = onMain {
        val card = previewCard ?: return@onMain false
        val h = head()
        val frame = StarFieldWrite.previewFrame(h, forward(), keepouts() + groupBoxes())
        lastPreviewFrame = frame
        behindPreview = StarFieldWrite.behindPreview(deck.cards, frame, h)
        try {
            card.ask(StarPreviewModel.from(preview, repo.index), frame, scene.ptScale)
        } finally {
            behindPreview = emptySet()
        }
    }

    override suspend fun setTags(change: TagChange): TagChangeResult {
        val ai = ai ?: return TagChangeResult(emptyList(), change.paths)
        val r = ai.applyTags(change)
        val label = StarTagFloat.label(change.add, change.remove)
        queued {
            if (label.isEmpty() || r.changed.isEmpty()) return@queued
            tagFloats?.spawn(label, r.changed.mapNotNull { p -> scene.rootPosition(p) }, head(), now)
            pause(StarTagFloat.DURATION)
        }
        return r
    }

    override suspend fun createNote(draft: NoteDraft): String? {
        val ai = ai ?: return null
        val point = onMain {
            val sources = draft.sources.mapNotNull { scene.homePosition(it) }
            val heading = StarGestureMath.rotateY(forward(), -scene.seaPose.yaw)
            StarFieldFront.birthPoint(sources, heading)
        }
        val fallback = onMain { lastPreviewFrame ?: StarFieldWrite.previewFrame(head(), forward()) }
        queued {
            pause(StarFieldWrite.PREVIEW_CLOSE)
            dimmed = StarFieldWrite.blocking(deck.cards, scene.rootPoint(point), head())
            pause(StarFieldWrite.DIM_IN)
        }
        val path = onMain {
            scene.pendingBirths += draft.path
            val written = ai.createNote(draft)
            if (written == null) {
                scene.pendingBirths -= draft.path
                dimmed = emptySet()
                return@onMain null
            }
            val mode = arrangement
            val files = repo.files
            withContext(Dispatchers.IO) {
                runCatching {
                    val layouts = StarFieldStore.read(files).toMutableMap()
                    layouts[mode] = layouts[mode].orEmpty() + (written to point)
                    files.writeText(StarFieldCache.FILE, StarFieldCache.encode(layouts))
                }.onFailure { Log.w(TAG, "新星位置写缓存失败", it) }
            }
            refreshIfStructureChanged()
            written
        } ?: return null
        queued {
            for (k in 0 until 60) { if (scene.data?.graph?.indexOf?.containsKey(path) == true) break; pause(0.05) }
            pause(StarFieldWrite.BIRTH_FADE)
            scene.data?.graph?.indexOf?.get(path)?.let { scene.select(it, now) }
            audio?.playSelect(2)
            pause(StarFieldWrite.LINK_GROW + 0.1)
            dimmed = emptySet()
            pause(StarFieldWrite.UNDIM)
            openNewNoteCard(path, fallback)
            pause(StarFieldWrite.NEW_CARD)
        }
        return path
    }

    private fun openNewNoteCard(path: String, fallback: StarFieldCardFrame) {
        if (repo.index.notes[path] == null) return
        if (deck.current != null) { openCard(path, StarFieldCardSize.READING); return }
        deck.openMakingRoom(path, StarFieldCardSize.READING, head(), forward(), keepouts(setOf(path)) + groupBoxes(), fallback)
        bindSlot(path)
        scene.cardPaths = deck.paths.toSet()
    }

    fun undoTags() {
        val ai = ai ?: return
        scope.launch { ai.undoTags() }
    }

    override suspend fun canvasData(path: String): ByteArray? = onMain { repo.aiReadCanvas(path) }

    override suspend fun writeCanvas(write: CanvasWrite): Boolean = ai?.writeCanvas(write) ?: false

    override suspend fun canvasSaved(notice: CanvasNotice) = onMain {
        val card = canvasNotice ?: return@onMain
        val h = head()
        val keep = scene.selectedPath?.let { p -> scene.rootPosition(p)?.let { listOf(StarFieldFront.keepout(h, it)) } } ?: emptyList()
        card.show(notice, StarFieldWrite.noticeFrame(h, forward(), keep), scene.ptScale)
    }

    fun undoCanvas() {
        val ai = ai ?: return
        scope.launch {
            when (ai.undoCanvas()) {
                CanvasUndoJournal.UndoResult.Undone -> canvasNotice?.say("已撤销", now)
                is CanvasUndoJournal.UndoResult.Modified -> canvasNotice?.say("画布已被修改，没有撤销", now)
                CanvasUndoJournal.UndoResult.Nothing -> canvasNotice?.hide()
            }
        }
    }

    fun openCanvas(path: String) = requestExit(path)

    fun stopMotion() {
        summonCardJob?.cancel()
        summonCardJob = null
        queue.cancelAll()
        previewCard?.answer(false)
        behindPreview = emptySet()
        dimmed = emptySet()
    }

    val previewShowing: Boolean get() = previewCard?.isShowing == true

    companion object {
        const val TAG = "FuanStar"
        const val BAR_HEIGHT = 0.048f
        const val HANDLE_WIDTH = 0.18f
        const val HANDLE_HEIGHT = 0.046f
        const val HANDLE_Z_OFFSET = 0.020f
        const val HANDLE_DEPTH = 0.020f
        const val HANDLE_Y_NUDGE = -0.002f
    }
}

private class PoseAnimation(val from: StarViewPose, val to: StarViewPose, val start: Double, val duration: Double, val onDone: () -> Unit) {
    var done = false
    fun step(now: Double): StarViewPose? {
        val t = ((now - start) / duration).coerceIn(0.0, 1.0).toFloat()
        val e = t * t * (3 - 2 * t)
        if (t >= 1f && !done) { done = true; onDone() }
        return StarGestureMath.blend(from, to, e)
    }
}
