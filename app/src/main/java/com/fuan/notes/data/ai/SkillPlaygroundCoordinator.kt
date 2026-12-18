package com.fuan.notes.data.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.ai.BuiltInSkills
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SkillTraceCollector
import com.fuan.notes.core.ai.SkillTraceReport
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.SpatialSkillCodec
import com.fuan.notes.core.ai.SpatialSkillSandbox

/** 技能工坊 5 步向导与「我的技能」附页路由。 */
enum class PlaygroundStep(val number: Int, val shortLabel: String) {
    CHOOSE_SCENE(1, "选场景"),
    DESCRIBE(2, "写想法"),
    REVIEW(3, "审工具"),
    TRIAL(4, "试跑"),
    SAVE(5, "保存"),
    LIBRARY(0, "我的技能"),
    ;

    companion object {
        val wizardSteps: List<PlaygroundStep> = listOf(CHOOSE_SCENE, DESCRIBE, REVIEW, TRIAL, SAVE)
    }
}

/** 主窗当前激活页向技能工坊注册的实时试跑对象。 */
data class PlaygroundTargetHandle(
    val windowKey: String,
    val scene: SkillScene,
    val path: String,
    val title: String,
    val runSkill: suspend (SpatialSkill, SkillTraceCollector) -> SkillTraceReport,
    val undoLastTrial: () -> Boolean = { false },
)

/** 从日常 AI 结果「✨ 存为技能」传入工坊的提炼上下文。 */
data class PendingSkillCapture(
    val scene: SkillScene,
    val utterance: String,
    val usedTools: List<String>,
    val outcomeSnippet: String,
)

/**
 * 独立窗口「AI 技能工坊（Skill Playground）」的进程级协调器：
 * 1. 维护主窗跨窗可试跑对象注册表与切换/锁定状态；
 * 2. 管理 5 步向导进度、草稿、单步撤销、最新试跑记录与「存为技能」提炼请求；
 * 3. 协调全空间星图 Stage 的「接力往返」试跑协议（发起暂存 → 进星图试跑 → 退出自动回填至第 4 步）。
 */
object SkillPlaygroundCoordinator {
    private val targets = mutableStateMapOf<String, PlaygroundTargetHandle>()
    private val focusOrder = ArrayList<String>()

    var lockedTargetKey by mutableStateOf<String?>(null)
        private set

    var currentStep by mutableStateOf(PlaygroundStep.CHOOSE_SCENE)
        private set
    private var lastWizardStep: PlaygroundStep = PlaygroundStep.CHOOSE_SCENE

    var ideaPrompt by mutableStateOf("")
        private set

    var draft by mutableStateOf(defaultDraft(SkillScene.NOTE))
        private set
    var previousDraft by mutableStateOf<SpatialSkill?>(null)
        private set
    var lastChangeSummary by mutableStateOf<String?>(null)
        private set
    var lastTrace by mutableStateOf<SkillTraceReport?>(null)
        private set
    var lastTrialTargetKey by mutableStateOf<String?>(null)
        private set
    var editingOriginalId by mutableStateOf<String?>(null)
        private set
    var pendingCapture by mutableStateOf<PendingSkillCapture?>(null)
        private set

    @Volatile
    var pendingStarTrial: SpatialSkill? = null
        private set

    var starTrialRunning by mutableStateOf(false)
        private set

    val canUndoAdjustment: Boolean
        get() = previousDraft != null

    val canUndoLastTrial: Boolean
        get() = lastTrialTargetKey != null && targets[lastTrialTargetKey] != null

    fun defaultDraft(scene: SkillScene): SpatialSkill {
        val sample = BuiltInSkills.forScene(scene).firstOrNull()
        return SpatialSkill(
            id = "",
            name = "新建${scene.label}技能",
            scene = scene,
            tools = SpatialSkillSandbox.readOnlyFallbackFor(scene),
            body = sample?.body ?: "读取当前内容并给出简洁有用的结果。",
            pinned = true,
            enabled = true,
            builtIn = false,
            path = null,
        )
    }

    fun registerTarget(handle: PlaygroundTargetHandle) {
        targets[handle.windowKey] = handle
        focusOrder.remove(handle.windowKey)
        focusOrder.add(handle.windowKey)
    }

    fun markFocused(windowKey: String) {
        if (windowKey in targets) {
            focusOrder.remove(windowKey)
            focusOrder.add(windowKey)
        }
    }

    fun unregisterTarget(windowKey: String) {
        targets.remove(windowKey)
        focusOrder.remove(windowKey)
        if (lockedTargetKey == windowKey) {
            lockedTargetKey = null
        }
        if (lastTrialTargetKey == windowKey) {
            lastTrialTargetKey = null
        }
    }

    fun toggleLock(targetKey: String?) {
        lockedTargetKey = if (lockedTargetKey == targetKey) null else targetKey
    }

    fun selectTarget(windowKey: String) {
        if (windowKey in targets) {
            lockedTargetKey = windowKey
        }
    }

    /** 按最近聚焦倒序返回全部匹配指定场景的已打开窗口。 */
    fun targetsFor(scene: SkillScene): List<PlaygroundTargetHandle> {
        if (scene == SkillScene.STAR_MAP) return emptyList()
        val ordered = ArrayList<PlaygroundTargetHandle>()
        for (i in focusOrder.lastIndex downTo 0) {
            val h = targets[focusOrder[i]] ?: continue
            if (h.scene == scene && ordered.none { it.windowKey == h.windowKey }) {
                ordered += h
            }
        }
        for (h in targets.values) {
            if (h.scene == scene && ordered.none { it.windowKey == h.windowKey }) {
                ordered += h
            }
        }
        return ordered
    }

    /** 解析当前选定试跑对象（已锁定时优先返回锁定窗口，否则返回最近聚焦窗口）。 */
    fun currentTarget(): PlaygroundTargetHandle? {
        val locked = lockedTargetKey?.let { targets[it] }
        if (locked != null) return locked
        for (i in focusOrder.lastIndex downTo 0) {
            val hit = targets[focusOrder[i]]
            if (hit != null) return hit
        }
        return targets.values.firstOrNull()
    }

    /** 解析匹配当前技能场景的试跑对象（若锁定的窗口恰好匹配则优先，否则自动选用最近聚焦的同场景窗口）。 */
    fun resolveTarget(scene: SkillScene): PlaygroundTargetHandle? {
        if (scene == SkillScene.STAR_MAP) return null
        val locked = lockedTargetKey?.let { targets[it] }?.takeIf { it.scene == scene }
        if (locked != null) return locked
        return targetsFor(scene).firstOrNull()
    }

    fun navigateTo(step: PlaygroundStep) {
        if (step != PlaygroundStep.LIBRARY) {
            lastWizardStep = step
        }
        currentStep = step
    }

    fun toggleLibrary() {
        currentStep = if (currentStep == PlaygroundStep.LIBRARY) {
            lastWizardStep
        } else {
            if (currentStep != PlaygroundStep.LIBRARY) lastWizardStep = currentStep
            PlaygroundStep.LIBRARY
        }
    }

    fun updateIdea(text: String) {
        ideaPrompt = text
    }

    fun prepareNew(scene: SkillScene = currentTarget()?.scene ?: SkillScene.NOTE) {
        editingOriginalId = null
        previousDraft = null
        lastChangeSummary = null
        lastTrace = null
        lastTrialTargetKey = null
        pendingCapture = null
        ideaPrompt = ""
        draft = defaultDraft(scene)
        lastWizardStep = PlaygroundStep.CHOOSE_SCENE
        currentStep = PlaygroundStep.CHOOSE_SCENE
    }

    fun prepareEdit(skill: SpatialSkill) {
        editingOriginalId = skill.id
        previousDraft = null
        lastChangeSummary = null
        lastTrace = null
        lastTrialTargetKey = null
        pendingCapture = null
        ideaPrompt = skill.body
        draft = skill.copy(tools = skill.sanitizedTools())
        lastWizardStep = PlaygroundStep.REVIEW
        currentStep = PlaygroundStep.REVIEW
    }

    fun prepareCopyOf(skill: SpatialSkill) {
        editingOriginalId = null
        previousDraft = null
        lastChangeSummary = "已基于「${skill.name}」创建可调优副本"
        lastTrace = null
        lastTrialTargetKey = null
        pendingCapture = null
        val copyName = "${skill.name}·自定义"
        ideaPrompt = skill.body
        draft = skill.copy(
            id = SpatialSkillCodec.slugify(copyName),
            name = copyName,
            builtIn = false,
            path = null,
            pinned = true,
            enabled = true,
            tools = skill.sanitizedTools(),
        )
        lastWizardStep = PlaygroundStep.REVIEW
        currentStep = PlaygroundStep.REVIEW
    }

    fun prepareCapture(
        scene: SkillScene,
        utterance: String,
        usedTools: List<String>,
        outcomeSnippet: String,
    ) {
        editingOriginalId = null
        previousDraft = null
        lastTrace = null
        lastTrialTargetKey = null
        lastChangeSummary = "正在从刚才顺手的对话生成技能…"
        val safeTools = SpatialSkillSandbox.sanitize(scene, usedTools).allowed
        ideaPrompt = utterance.trim()
        draft = SpatialSkill(
            id = SpatialSkillCodec.slugify(utterance.take(18)),
            name = utterance.take(10).trim().ifEmpty { "新建${scene.label}技能" },
            scene = scene,
            tools = safeTools,
            body = utterance.trim(),
            pinned = true,
            enabled = true,
            builtIn = false,
            path = null,
        )
        pendingCapture = PendingSkillCapture(scene, utterance, safeTools, outcomeSnippet)
        lastWizardStep = PlaygroundStep.REVIEW
        currentStep = PlaygroundStep.REVIEW
    }

    fun consumePendingCapture(): PendingSkillCapture? {
        val c = pendingCapture
        pendingCapture = null
        return c
    }

    fun updateDraft(next: SpatialSkill, changeSummary: String? = null) {
        val sanitized = next.copy(tools = next.sanitizedTools())
        if (sanitized == draft) return
        previousDraft = draft
        draft = sanitized
        if (!changeSummary.isNullOrBlank()) {
            lastChangeSummary = changeSummary
        }
    }

    fun updateTrace(report: SkillTraceReport, trialTargetKey: String? = null) {
        lastTrace = report
        lastTrialTargetKey = trialTargetKey
    }

    fun undoLastTrial(): Boolean {
        val key = lastTrialTargetKey ?: return false
        val target = targets[key] ?: return false
        val ok = target.undoLastTrial()
        if (ok) {
            lastTrialTargetKey = null
        }
        return ok
    }

    fun undoLastAdjustment(): Boolean {
        val prev = previousDraft ?: return false
        draft = prev
        previousDraft = null
        lastChangeSummary = "已撤销上次调整"
        return true
    }

    fun markSaved(saved: SpatialSkill) {
        editingOriginalId = saved.id
        draft = saved
    }

    fun scheduleStarTrial(skill: SpatialSkill) {
        pendingStarTrial = skill.copy(tools = skill.sanitizedTools())
        starTrialRunning = true
    }

    fun consumePendingStarTrial(): SpatialSkill? {
        val s = pendingStarTrial
        pendingStarTrial = null
        return s
    }

    fun recordStarTrialTrace(report: SkillTraceReport) {
        lastTrace = report
        lastTrialTargetKey = null
        starTrialRunning = false
        lastWizardStep = PlaygroundStep.TRIAL
        currentStep = PlaygroundStep.TRIAL
    }

    fun cancelStarTrial() {
        pendingStarTrial = null
        starTrialRunning = false
    }

    fun clearForVaultSwitch() {
        targets.clear()
        focusOrder.clear()
        lockedTargetKey = null
        pendingStarTrial = null
        starTrialRunning = false
        prepareNew(SkillScene.NOTE)
    }
}
