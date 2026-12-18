package com.fuan.notes.core.ai

/**
 * 技能试跑轨迹（Tool Trace）的单步记录，用于独立「技能实验室」右栏调试与 AI 结合反馈精准修订。
 */
data class SkillTraceStep(
    val index: Int,
    val toolName: String,
    val summary: String,
    val durationMs: Long,
    val blocked: Boolean = false,
    val error: String? = null,
)

/** 一次技能试跑的完整执行报告。 */
data class SkillTraceReport(
    val skillId: String,
    val skillName: String,
    val scene: SkillScene,
    val targetLabel: String,
    val steps: List<SkillTraceStep>,
    val declaredTools: List<String>,
    val usedTools: Set<String>,
    val blockedTools: List<String>,
    val totalDurationMs: Long,
    val outcomeSummary: String,
    val succeeded: Boolean,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * 线程安全的 Trace 收集器，在单次技能试跑期间记录真实工具调用、白名单拦截与耗时。
 */
class SkillTraceCollector(
    val declaredTools: Set<String>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val startedAtMs = nowMs()
    private val lock = Any()
    private val steps = ArrayList<SkillTraceStep>()
    private val usedTools = LinkedHashSet<String>()
    private val blockedTools = LinkedHashSet<String>()

    fun currentTimeMs(): Long = nowMs()

    fun recordStep(
        toolName: String,
        summary: String,
        durationMs: Long,
        error: String? = null,
    ) {
        synchronized(lock) {
            usedTools += toolName
            steps += SkillTraceStep(
                index = steps.size + 1,
                toolName = toolName,
                summary = summary.ifBlank { SpatialSkillSandbox.describeTool(toolName).label },
                durationMs = durationMs.coerceAtLeast(0L),
                blocked = false,
                error = error,
            )
        }
    }

    fun recordBlocked(toolName: String, reason: String) {
        synchronized(lock) {
            blockedTools += toolName
            steps += SkillTraceStep(
                index = steps.size + 1,
                toolName = toolName,
                summary = reason,
                durationMs = 0L,
                blocked = true,
                error = reason,
            )
        }
    }

    fun usedToolsSnapshot(): List<String> = synchronized(lock) { usedTools.toList() }

    fun buildReport(
        skill: SpatialSkill,
        targetLabel: String,
        outcomeSummary: String,
        succeeded: Boolean,
    ): SkillTraceReport = synchronized(lock) {
        SkillTraceReport(
            skillId = skill.id,
            skillName = skill.name,
            scene = skill.scene,
            targetLabel = targetLabel,
            steps = steps.toList(),
            declaredTools = skill.sanitizedTools(),
            usedTools = usedTools.toSet(),
            blockedTools = blockedTools.toList(),
            totalDurationMs = (nowMs() - startedAtMs).coerceAtLeast(0L),
            outcomeSummary = outcomeSummary,
            succeeded = succeeded,
            timestampMs = nowMs(),
        )
    }
}
