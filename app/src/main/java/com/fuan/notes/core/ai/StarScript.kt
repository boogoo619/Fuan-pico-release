package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// 剧本模式（docs/features/star-map-ai.md「剧本模式」，开发版专用，对应 visionOS `StarScript`）：
// 按写好的步骤跑「找回 / 整理 / 合成」，工具返回固定演示数据，步骤之间有 0.8–2 秒的模拟等待；
// 引路光与星图动效均走真实实现（调真实 StarMapActions 并向 AgentEventHub 发事件）。数据与 visionOS 一致（共用演示库）。

class StarScript(
    val kind: Kind,
    /** 这一段在演示什么（报告、日志用）：用户说的话。 */
    val utterance: List<String>,
    /** 开场前要先打开的卡片（模拟用户事先的操作，不算在剧本里）。 */
    val setupCards: List<String> = emptyList(),
    /** 开场先锚定的卡（合成做法：先锚定一篇，再选中另一篇）。 */
    val setupAnchors: List<String> = emptyList(),
    /** 开场选中的星（同时弹出它的当前卡）。 */
    val setupSelect: String? = null,
    val steps: List<Step>,
) {
    enum class Kind(val label: String) { FIND("找回"), ORGANIZE("整理"), COMPOSE("合成"), STATES("全部状态") }

    sealed class Step {
        /** 假装用户在说话：引路光「听」，音量按一条固定的起伏走。 */
        data class Speak(val seconds: Double) : Step()
        data class Phase(val phase: AgentPhase) : Step()
        /** 假等待（模拟大模型、Jev 的耗时）。 */
        data class Wait(val seconds: Double) : Step()
        /** 搜索：候选逐篇「回来」（间隔 spacing 秒），星按相关度一颗颗亮起；全部回来后定稿 highlight。 */
        data class Search(val scores: List<ScoredNote>, val spacing: Double) : Step()
        /** read_notes：被读的星轻轻亮一下。 */
        data class Read(val paths: List<String>) : Step()
        data class Focus(val path: String) : Step()
        data class Gather(val groups: List<StarGroup>) : Step()
        data class OpenCard(val path: String, val size: CardSize) : Step()
        /** 整片还原，或只放回几团 / 几颗。 */
        data class Restore(val scope: StarRestoreScope) : Step()
        data class SetTags(val paths: List<String>, val add: List<String>) : Step()
        /** 合成：预览卡 → 确认后写入、新星诞生。 */
        data class Compose(val sources: List<String>, val title: String, val body: String) : Step()
        /** 新的一句话（第二次请求：可撤销的标签改动按请求分组）。 */
        data object NewRequest : Step()
        /** 完成：引路光收拢、送向这些星（空 = 送向刚聚焦 / 聚拢 / 新建的星）。 */
        data class Finish(val toward: List<String>) : Step()
    }

    /** 剧本里用到、当前仓库里却没有的笔记（演示库以外的仓库跑剧本时跳过它们）。 */
    fun missingPaths(index: VaultIndex): List<String> {
        val all = mutableListOf<String>()
        all += setupCards + setupAnchors + listOfNotNull(setupSelect)
        for (s in steps) when (s) {
            is Step.Search -> all += s.scores.map { it.path }
            is Step.Read -> all += s.paths
            is Step.Focus -> all += s.path
            is Step.OpenCard -> all += s.path
            is Step.Gather -> all += s.groups.flatMap { it.paths }
            is Step.SetTags -> all += s.paths
            is Step.Compose -> all += s.sources
            is Step.Finish -> all += s.toward
            else -> Unit
        }
        return all.filter { !index.notes.containsKey(it) }.distinct()
    }

    companion object {
        private const val BETELGEUSE = "天文/恒星/参宿四.md"

        fun make(kind: Kind): StarScript = when (kind) {
            Kind.FIND -> FIND
            Kind.ORGANIZE -> ORGANIZE
            Kind.COMPOSE -> COMPOSE
            Kind.STATES -> STATES
        }

        private fun scores(vararg xs: Pair<String, Double>) = xs.map { ScoredNote(it.first, it.second) }

        /**
         * ① 找回：「有颗星前几年突然变暗、大家以为它要爆了，我记在哪了？」。
         * 参宿四 0.98 第一、红超巨星 0.90 第二，领先 0.08 ≥ 0.05 → 自动飞到面前。点亮 6 颗（≥ 0.7）。
         */
        val FIND_SCORES = scores(
            "天文/星等与亮度.md" to 0.12, "天文/基础/光年与秒差距.md" to 0.69, BETELGEUSE to 0.98,
            "天文/恒星/造父变星.md" to 0.07, "天文/恒星/大陵五.md" to 0.22, "天文/恒星/恒星的颜色与温度.md" to 0.60,
            "天文/恒星/恒星演化.md" to 0.76, "天文/恒星/超新星.md" to 0.71, "天文/星座/天蝎座.md" to 0.34,
            "天文/恒星/心宿二.md" to 0.49, "天文/恒星/红超巨星.md" to 0.90, "天文/恒星/赫罗图.md" to 0.20,
            "天文/星座/猎户座.md" to 0.80, "天文/天文入门 MOC.md" to 0.86, "天文/恒星/超新星观测史.md" to 0.47,
            "天文/恒星/天狼星.md" to 0.04, "天文/恒星/蟹状星云.md" to 0.05, "天文/星座/全天 88 星座速查.md" to 0.10,
            "天文/恒星/白矮星与中子星.md" to 0.07, "天文/恒星/双星与聚星.md" to 0.05,
        )

        val FIND = StarScript(
            Kind.FIND, listOf("有颗星前几年突然变暗、大家以为它要爆了，我记在哪了？"),
            steps = listOf(
                Step.Speak(3.4),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(1.4),
                Step.Search(FIND_SCORES, 0.055),
                Step.Wait(0.8),
                Step.Focus(BETELGEUSE),
                Step.Finish(listOf(BETELGEUSE)),
            ),
        )

        /**
         * ② 整理：3 个 search_notes 并行（合并取最高分）→ classify_notes(from_results) →
         * gather(from_result)，三堆 4 / 9 / 7 篇；第二句 3 个 set_tags（只加不删）；第三句「把装备那堆放回去」。
         */
        val ORGANIZE_SCORES = scores(
            "天文/观星/观星记录 2026-10-21 猎户座流星雨.md" to 0.46, "天文/星座/猎户座.md" to 0.97, "天文/流星雨/冬季流星雨.md" to 0.95,
            "天文/天文入门 MOC.md" to 0.89, "天文/冬季星空 MOC.md" to 0.97, "生活/健身/冬季健身计划.md" to 0.19,
            "天文/观星/观星记录 2024-12-28 密云水库.md" to 0.97, "天文/星座/金牛座与昴星团.md" to 0.96, "天文/星座/冬季大六边形.md" to 0.98,
            "生活/烹饪/小米粥与观星夜宵.md" to 0.78, "天文/星座/双子座.md" to 0.97, "旅行/观星地点/观星记录 2026-01-24 阿里.md" to 0.96,
            "天文/观星/观星记录 2025-12-14 双子座流星雨.md" to 0.96, BETELGEUSE to 0.85, "天文/观星/观星装备清单.md" to 0.95,
            "天文/星座/夏季星空.md" to 0.18, "天文/观星/冬季保暖清单.md" to 0.95, "天文/观星/红光手电.md" to 0.84,
            "摄影/星空/冬季拍摄失败记录.md" to 0.78, "摄影/星空/星空摄影器材.md" to 0.82, "天文/观星/观星记录 2026-02-14 崇礼雪夜.md" to 0.97,
            "天文/恒星/天狼星.md" to 0.96, "旅行/计划/旅行版装备清单.md" to 0.87, "天文/观星/观星地点选择.md" to 0.51,
            "杂项/待买清单 冬季.md" to 0.68, "摄影/星空/冬季拍摄清单.md" to 0.91, "天文/观星/观星记录 2026-10-03 崇礼.md" to 0.55,
            "天文/星座/大熊座与北斗七星.md" to 0.68, "日记/2026-11-29 周复盘.md" to 0.84, "天文/星座/全天 88 星座速查.md" to 0.88,
            "天文/星等与亮度.md" to 0.24, "天文/恒星/恒星的颜色与温度.md" to 0.37, "天文/星座/天蝎座.md" to 0.06,
            "天文/星座/夏季大三角.md" to 0.05,
        )

        val ORGANIZE_GROUPS = listOf(
            StarGroup("观测记录", listOf(
                "天文/观星/观星记录 2024-12-28 密云水库.md", "天文/观星/观星记录 2026-02-14 崇礼雪夜.md",
                "天文/观星/观星记录 2025-12-14 双子座流星雨.md", "旅行/观星地点/观星记录 2026-01-24 阿里.md",
            )),
            StarGroup("星空知识", listOf(
                "天文/星座/冬季大六边形.md", "天文/星座/猎户座.md", "天文/星座/双子座.md", "天文/星座/金牛座与昴星团.md",
                "天文/恒星/天狼星.md", BETELGEUSE, "天文/流星雨/冬季流星雨.md", "天文/星座/全天 88 星座速查.md",
                "天文/天文入门 MOC.md",
            )),
            StarGroup("装备准备", listOf(
                "天文/观星/冬季保暖清单.md", "天文/观星/观星装备清单.md", "摄影/星空/冬季拍摄清单.md", "旅行/计划/旅行版装备清单.md",
                "天文/观星/红光手电.md", "摄影/星空/星空摄影器材.md", "杂项/待买清单 冬季.md",
            )),
        )

        val ORGANIZE = StarScript(
            Kind.ORGANIZE, listOf("把跟冬季观星有关的笔记拉到面前，分成观测记录、星空知识、装备准备三堆", "给每堆打上对应的标签", "把装备那堆放回去"),
            steps = listOf(
                Step.Speak(4.6),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(1.5),
                Step.Search(ORGANIZE_SCORES, 0.035),
                Step.Wait(0.8),
                Step.Phase(AgentPhase.ORGANIZING), Step.Wait(1.8),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(1.2),
                Step.Gather(ORGANIZE_GROUPS),
                Step.Finish(emptyList()),
                Step.Wait(2.0),
                Step.NewRequest,
                Step.Speak(2.0),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(1.0),
            ) + ORGANIZE_GROUPS.map { Step.SetTags(it.paths, listOf(it.label)) } + listOf(
                Step.Finish(emptyList()),
                // 第三句：只把一团放回星海，其余两团留在面前
                Step.Wait(2.0),
                Step.NewRequest,
                Step.Speak(1.6),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(0.9),
                Step.Restore(StarRestoreScope.group("装备准备")),
                Step.Finish(emptyList()),
            ),
        )

        val COMPOSE_BODY = """
            ## 一、先选对地方

            - 郊外观星的第一件事不是带什么，而是去哪儿：用 [Light Pollution Map](https://www.lightpollutionmap.info) 看波特尔暗空分类，找第 3–5 级（乡村天空到郊区过渡）的区域。
            - 作为参照：城市里肉眼通常只能看到 2–3 等星，市中心只剩月亮、行星和少数亮星；真正的暗夜里能看到黄道光、对日照。
            - 出发前再确认当晚天气与月相，月亮越亮越吃亏。

            ## 二、必带装备

            - [ ] 双筒望远镜 10×50
            - [ ] 红光手电（保护暗适应）
            - [ ] 星图 App，提前切到夜间模式
            - [ ] 折叠椅
            - [ ] 保温壶 + 热水

            ## 三、保暖

            秋冬郊外夜里常常零下，**比你想象的冷得多**：

            1. 羽绒服
            2. 毛线帽、手套
            3. 暖宝宝若干

            ## 四、不要带

            - 白光头灯——会毁掉所有人的暗适应。

            ## 五、顺手能做的事

            - 家里的户外灯改成向下照射、暖色温。
            - 支持暗夜保护地的建设，把好天空留给自己也留给别人。

            ## 六、回来后

            - 给这次清单打个勾，写下缺了什么、多带了什么，下一次就轻便了。
        """.trimIndent()

        /**
         * ④ 合成：先锚定《观星装备清单》，再选中《光污染与暗夜保护》（弹出它的当前卡），说「把这两篇合成一篇第一次去郊外观星的准备指南」
         * （上下文 = 锚定的卡 + 当前卡）。
         */
        val COMPOSE = StarScript(
            Kind.COMPOSE, listOf("把这两篇合成一篇第一次去郊外观星的准备指南"),
            setupAnchors = listOf("天文/观星/观星装备清单.md"),
            setupSelect = "天文/观星/光污染与暗夜保护.md",
            steps = listOf(
                Step.Speak(3.2),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(1.1),
                Step.Read(listOf("天文/观星/观星装备清单.md", "天文/观星/光污染与暗夜保护.md")), Step.Wait(1.0),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(0.9),
                Step.Compose(listOf("天文/观星/观星装备清单.md", "天文/观星/光污染与暗夜保护.md"), "第一次去郊外观星：准备指南", COMPOSE_BODY),
                Step.Finish(emptyList()),
            ),
        )

        /**
         * 引路光全部状态：听 → 理解 → 搜索（光波）→ 阅读 → 整理 → 聚焦（舒展）→ 写标签（闪）
         * → 书写 → 完成；再分别演「没找到」「没听清」「出错」。写标签、书写只发阶段，不改文件、不出预览卡。
         */
        val STATES = StarScript(
            Kind.STATES, listOf("（引路光全部状态）"),
            steps = listOf(
                Step.Speak(3.5),
                Step.Phase(AgentPhase.UNDERSTANDING), Step.Wait(3.0),
                Step.Search(FIND_SCORES, 0.3),
                Step.Wait(1.2),
                Step.Read(listOf(BETELGEUSE, "天文/恒星/红超巨星.md")), Step.Wait(2.6),
                Step.Phase(AgentPhase.ORGANIZING), Step.Wait(3.0),
                Step.Focus(BETELGEUSE),
                Step.Wait(0.8),
                Step.Phase(AgentPhase.TAGGING), Step.Wait(1.5),
                Step.Phase(AgentPhase.WRITING), Step.Wait(3.0),
                Step.Finish(listOf(BETELGEUSE)),
                Step.Wait(2.0),
                Step.Restore(StarRestoreScope.All),
                Step.Speak(1.6), Step.Phase(AgentPhase.NOT_FOUND), Step.Wait(2.8),
                Step.Speak(1.6), Step.Phase(AgentPhase.DID_NOT_HEAR), Step.Wait(2.8),
                Step.Speak(1.6), Step.Phase(AgentPhase.FAILED), Step.Wait(2.8),
            ),
        )

        /** 说话时的音量起伏（固定的一条，像一句话里的几个词）。 */
        fun speechLevel(t: Double): Double {
            val syllable = 0.5 + 0.5 * sin(t * 2 * PI * 3.1)
            val phrase = max(0.0, sin(t * 2 * PI * 0.45 + 0.6))
            return min(1.0, 0.15 + 0.75 * syllable * phrase)
        }
    }
}

/**
 * 播剧本：一步一步调 StarMapActions、往事件流发事件，和真的 Agent 走同一条路（引路光、语音按钮「停止」都一样）。
 * 不在当前仓库里的笔记跳过；整篇剧本一颗星都对不上时只发「没有找到」。所在协程被取消（停止、退出星图）时立即停下：
 * 发「停止」、不再调后面的步骤，未确认的预览卡由星图收起（取消随后照常往外抛）。
 */
class StarScriptPlayer(
    private val actions: StarMapActions,
    private val events: AgentEventHub,
    private val index: VaultIndex,
    /** 假等待的倍率（单测用 0）。 */
    private val timeScale: Double = 1.0,
    /** 请求编号的起点（与 Agent 的编号错开，「撤销」按请求分组）。 */
    private val requestBase: Int = 1_000_000,
    private val opScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private suspend fun sleep(seconds: Double) {
        if (seconds <= 0 || timeScale <= 0) { currentCoroutineContext().ensureActive(); return }
        delay((seconds * timeScale * 1000).toLong())
    }

    private fun has(p: String) = index.notes.containsKey(p)

    private suspend fun look(op: suspend () -> Unit) = awaitCancellable(opScope, op)

    suspend fun play(script: StarScript): AgentOutcome {
        events.emit(AgentEvent.Busy(true))
        try {
            var request = requestBase
            events.emit(AgentEvent.RequestStarted(request))
            val missing = script.missingPaths(index)
            if (missing.isNotEmpty()) events.emit(AgentEvent.Notice("剧本里有 ${missing.size} 篇不在这个仓库，跳过"))
            var lastTargets = emptyList<String>()
            try {
                // 开场准备（模拟用户事先打开的卡片）
                for (p in script.setupCards) if (has(p)) look { actions.openCard(p, CardSize.CARD) }
                for (p in script.setupAnchors) if (has(p)) look { actions.anchorCard(p) }
                script.setupSelect?.takeIf(::has)?.let { p -> look { actions.selectStar(p) } }
                for (step in script.steps) {
                    currentCoroutineContext().ensureActive()
                    when (step) {
                        is StarScript.Step.Speak -> {
                            events.emit(AgentEvent.Phase(AgentPhase.LISTENING))
                            val t0 = System.nanoTime()
                            while ((System.nanoTime() - t0) / 1e9 < step.seconds * timeScale) {
                                events.emit(AgentEvent.AudioLevel(StarScript.speechLevel((System.nanoTime() - t0) / 1e9)))
                                sleep(0.1)
                            }
                            events.emit(AgentEvent.AudioLevel(0.0))
                        }
                        is StarScript.Step.Phase -> events.emit(AgentEvent.Phase(step.phase))
                        is StarScript.Step.Wait -> sleep(step.seconds)
                        is StarScript.Step.Search -> {
                            val list = step.scores.filter { has(it.path) }
                            events.emit(AgentEvent.ToolStarted(AgentToolName.SEARCH_NOTES))
                            events.emit(AgentEvent.Phase(AgentPhase.SEARCHING))
                            events.emit(AgentEvent.SearchStarted(list.map { it.path }))
                            sleep(0.6)
                            val back = mutableListOf<ScoredNote>()
                            for (s in list) {
                                sleep(step.spacing)
                                back += s
                                events.emit(AgentEvent.Relevance(s.path, s.relevance, RelevanceMapping.levels(back)))
                            }
                            events.emit(AgentEvent.SearchFinished(back.toList()))
                            val levels = RelevanceMapping.levels(back)
                            if (levels.isEmpty()) {
                                events.emit(AgentEvent.Phase(AgentPhase.NOT_FOUND))
                                events.emit(AgentEvent.Finished(AgentOutcome.NotFound))
                                return AgentOutcome.NotFound
                            }
                            look { actions.highlight(levels) }
                        }
                        is StarScript.Step.Read -> {
                            val ps = step.paths.filter(::has)
                            events.emit(AgentEvent.ToolStarted(AgentToolName.READ_NOTES))
                            events.emit(AgentEvent.Phase(AgentPhase.READING))
                            if (ps.isNotEmpty()) events.emit(AgentEvent.Reading(ps))
                        }
                        is StarScript.Step.Focus -> if (has(step.path)) {
                            events.emit(AgentEvent.ToolStarted(AgentToolName.FOCUS_STAR))
                            events.emit(AgentEvent.Phase(AgentPhase.MOVING))
                            look { actions.focusStar(step.path) }
                            lastTargets = listOf(step.path)
                        }
                        is StarScript.Step.Gather -> {
                            val gs = step.groups.map { StarGroup(it.label, it.paths.filter(::has)) }.filter { it.paths.isNotEmpty() }
                            if (gs.isNotEmpty()) {
                                events.emit(AgentEvent.ToolStarted(AgentToolName.GATHER))
                                events.emit(AgentEvent.Phase(AgentPhase.MOVING))
                                look { actions.gather(gs) }
                                lastTargets = gs.flatMap { it.paths }
                            }
                        }
                        is StarScript.Step.OpenCard -> if (has(step.path)) {
                            events.emit(AgentEvent.ToolStarted(AgentToolName.OPEN_CARD))
                            events.emit(AgentEvent.Phase(AgentPhase.MOVING))
                            look { actions.openCard(step.path, step.size) }
                        }
                        is StarScript.Step.Restore -> {
                            events.emit(AgentEvent.ToolStarted(AgentToolName.RESTORE))
                            look { actions.restore(step.scope) }
                        }
                        is StarScript.Step.SetTags -> {
                            val ps = step.paths.filter(::has)
                            if (ps.isNotEmpty()) {
                                events.emit(AgentEvent.ToolStarted(AgentToolName.SET_TAGS))
                                events.emit(AgentEvent.Phase(AgentPhase.TAGGING))
                                val result = actions.setTags(TagChange(ps, step.add, request = request))
                                if (result.skipped.isNotEmpty()) events.emit(AgentEvent.Notice("有几篇没能改"))
                            }
                        }
                        is StarScript.Step.Compose -> {
                            val src = step.sources.filter(::has)
                            if (src.isNotEmpty()) {
                                events.emit(AgentEvent.ToolStarted(AgentToolName.CREATE_NOTE_FROM))
                                events.emit(AgentEvent.Phase(AgentPhase.WRITING))
                                sleep(1.6)
                                val draft = NoteDraft.make(src, step.title, step.body, index)
                                val ok = awaitCancellable(opScope) { actions.confirm(WritePreview.NewNote(draft)) }
                                currentCoroutineContext().ensureActive()
                                if (ok) actions.createNote(draft)?.let { lastTargets = listOf(it) }
                            }
                        }
                        StarScript.Step.NewRequest -> {
                            request++
                            lastTargets = emptyList()
                            events.emit(AgentEvent.RequestStarted(request))
                        }
                        is StarScript.Step.Finish -> {
                            val to = if (step.toward.isEmpty()) lastTargets else step.toward.filter(::has)
                            events.emit(AgentEvent.Phase(AgentPhase.DONE))
                            events.emit(AgentEvent.Finished(AgentOutcome.Completed(to)))
                        }
                    }
                }
                return AgentOutcome.Completed(lastTargets)
            } catch (e: CancellationException) {
                events.emit(AgentEvent.Phase(AgentPhase.STOPPED))
                events.emit(AgentEvent.Finished(AgentOutcome.Stopped))
                throw e
            }
        } finally {
            events.emit(AgentEvent.Busy(false))
        }
    }
}
