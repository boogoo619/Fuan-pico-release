package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex

/** AI 技能工坊生成或修订后的结果。 */
data class SkillAuthorOutput(
    val skill: SpatialSkill,
    val changeSummary: String,
    val filteredTools: List<String> = emptyList(),
)

/** AI 对技能分享副本做脱敏泛化后的结果（绝不改写用户本地原版）。 */
data class DesensitizeResult(
    val skill: SpatialSkill,
    val replacements: List<Pair<String, String>>,
)

/**
 * 技能工坊 Meta-Agent：
 * 1. [generateOrRefine]：根据自然语言（及可选的上一轮真实 Trace）生成或修订声明式技能；
 * 2. [captureFromInteraction]：把用户刚刚跑顺的日常指令与实际工具链提炼成可复用技能；
 * 3. [desensitizeForShare]：外发前对命中仓库私人词的副本做自动脱敏泛化。
 */
class SkillAuthorModel(
    private val model: ChatModel,
) {
    suspend fun generateOrRefine(
        request: String,
        current: SpatialSkill?,
        scene: SkillScene,
        lastTrace: SkillTraceReport?,
        index: VaultIndex,
    ): SkillAuthorOutput {
        val cleanReq = request.trim()
        require(cleanReq.isNotEmpty()) { "请先描述你想创建的技能或修改意见" }

        val folders = index.children("").first.take(12)
        val systemPrompt = buildAuthorSystemPrompt(scene)
        val userPayload = linkedMapOf<String, Any?>(
            "mode" to if (current == null) "create" else "refine",
            "scene" to scene.raw,
            "request" to cleanReq,
            "vault_folders" to folders,
            "current_skill" to current?.let {
                jobj(
                    "name" to it.name,
                    "scene" to it.scene.raw,
                    "tools" to it.sanitizedTools(),
                    "body" to it.body,
                )
            },
            "last_trace" to lastTrace?.let { t ->
                jobj(
                    "succeeded" to t.succeeded,
                    "total_duration_ms" to t.totalDurationMs,
                    "outcome" to t.outcomeSummary,
                    "blocked_tools" to t.blockedTools,
                    "steps" to t.steps.map { s ->
                        jobj(
                            "step" to s.index,
                            "tool" to s.toolName,
                            "summary" to s.summary,
                            "duration_ms" to s.durationMs,
                            "blocked" to s.blocked,
                        )
                    },
                )
            },
        )

        val turn = model.complete(
            listOf(
                jobj("role" to "system", "content" to systemPrompt),
                jobj("role" to "user", "content" to AiJson.write(userPayload)),
            ),
            emptyList(),
        )
        return parseAuthorResponse(
            content = turn.content,
            fallbackScene = scene,
            fallbackId = current?.id ?: SpatialSkillCodec.slugify(cleanReq.take(24)),
            existing = current,
        )
    }

    suspend fun captureFromInteraction(
        scene: SkillScene,
        utterance: String,
        usedTools: List<String>,
        outcomeSnippet: String,
        index: VaultIndex,
    ): SkillAuthorOutput {
        val cleanUtterance = utterance.trim()
        require(cleanUtterance.isNotEmpty()) { "没有可提炼的指令记录" }
        val systemPrompt = buildAuthorSystemPrompt(scene) +
            "\n补充要求：你正在把用户刚刚顺手跑通的一次对话提炼成通用可复用技能。" +
            "尽量只保留本次实际用过的工具（used_tools），并自动泛化掉过于临时的口头代词或私人称呼。"
        val payload = linkedMapOf<String, Any?>(
            "mode" to "capture_from_run",
            "scene" to scene.raw,
            "utterance" to cleanUtterance,
            "used_tools" to usedTools.distinct(),
            "outcome_snippet" to outcomeSnippet.take(300),
            "vault_folders" to index.children("").first.take(10),
        )
        val turn = model.complete(
            listOf(
                jobj("role" to "system", "content" to systemPrompt),
                jobj("role" to "user", "content" to AiJson.write(payload)),
            ),
            emptyList(),
        )
        return parseAuthorResponse(
            content = turn.content,
            fallbackScene = scene,
            fallbackId = SpatialSkillCodec.slugify(cleanUtterance.take(20)),
            existing = null,
        )
    }

    suspend fun desensitizeForShare(
        skill: SpatialSkill,
        hits: List<SkillPrivacyScanner.PrivacyHit>,
    ): DesensitizeResult {
        if (hits.isEmpty()) return DesensitizeResult(skill, emptyList())
        val systemPrompt = """你是浮案技能隐私脱敏助手。在不改变技能核心执行逻辑与语言流畅度的前提下，把标题和指令正文里命中的本仓库私人目录名、私人笔记标题、人名或具体双链替换为通用占位表述（如「目标文件夹」「指定主题」「协作者」）。
只返回一个 JSON 对象：
{"name":"脱敏后技能名","body":"脱敏后正文","replacements":[{"from":"原词","to":"替换后词"}]}"""
        val payload = jobj(
            "name" to skill.name,
            "scene" to skill.scene.raw,
            "body" to skill.body,
            "privacy_hits" to hits.map { jobj("text" to it.text, "kind" to it.kind) },
        )
        val turn = model.complete(
            listOf(
                jobj("role" to "system", "content" to systemPrompt),
                jobj("role" to "user", "content" to AiJson.write(payload)),
            ),
            emptyList(),
        )
        val raw = parseJsonObject(turn.content) ?: throw AgentError.BadResponse("脱敏结果格式")
        val nextName = raw["name"].str?.trim()?.takeIf { it.isNotEmpty() } ?: skill.name
        val nextBody = raw["body"].str?.trim()?.takeIf { it.isNotEmpty() } ?: skill.body
        val reps = raw["replacements"].list.orEmpty().mapNotNull { item ->
            val from = item["from"].str?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val to = item["to"].str?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            from to to
        }
        return DesensitizeResult(
            skill = skill.copy(name = nextName, body = nextBody),
            replacements = reps,
        )
    }

    private fun parseAuthorResponse(
        content: String?,
        fallbackScene: SkillScene,
        fallbackId: String,
        existing: SpatialSkill?,
    ): SkillAuthorOutput {
        val text = content?.trim()?.takeIf { it.isNotEmpty() } ?: throw AgentError.BadResponse("技能生成为空")
        val json = parseJsonObject(text)
        if (json != null) {
            val scene = SkillScene.fromRaw(json["scene"].str) ?: fallbackScene
            val name = json["name"].str?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.name ?: "自定义技能"
            val body = json["body"].str?.trim()?.takeIf { it.isNotEmpty() } ?: throw AgentError.BadResponse("技能指令为空")
            val rawTools = json["tools"].strings.orEmpty()
            val sanitized = SpatialSkillSandbox.sanitize(scene, rawTools)
            val summary = json["change_summary"].str?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (existing == null) "已生成「$name」技能草稿" else "已按要求微调「$name」"
            val skill = SpatialSkill(
                id = existing?.id ?: SpatialSkillCodec.slugify(name),
                name = name,
                scene = scene,
                tools = sanitized.allowed,
                body = body,
                pinned = existing?.pinned ?: true,
                enabled = existing?.enabled ?: true,
                builtIn = false,
                path = existing?.path,
            )
            return SkillAuthorOutput(skill, summary, sanitized.filtered)
        }
        val parsedMd = SpatialSkillCodec.parse(text, fallbackId = fallbackId, path = existing?.path)
            ?: throw AgentError.BadResponse("技能响应格式")
        val skill = parsedMd.skill.copy(
            id = existing?.id ?: parsedMd.skill.id,
            pinned = existing?.pinned ?: parsedMd.skill.pinned,
            enabled = existing?.enabled ?: parsedMd.skill.enabled,
            path = existing?.path ?: parsedMd.skill.path,
        )
        return SkillAuthorOutput(
            skill = skill,
            changeSummary = if (existing == null) "已生成「${skill.name}」技能草稿" else "已按要求微调「${skill.name}」",
            filteredTools = parsedMd.filteredTools,
        )
    }

    private fun parseJsonObject(text: String?): JObject? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return AiJson.parseOrNull(cleaned).obj
    }

    private fun buildAuthorSystemPrompt(scene: SkillScene): String {
        val catalog = SpatialSkillSandbox.legalToolsFor(scene).joinToString("、") { t ->
            val desc = SpatialSkillSandbox.describeTool(t)
            "$t(${desc.label})"
        }
        return """你是浮案「空间 AI 技能工坊」的设计助手。你要把用户的需求编排为一份简洁、可靠、可直接执行的声明式技能。
当前锁定场景：${scene.label}（scene="${scene.raw}"）。
本场景唯一合法的工具白名单：$catalog

硬性规则：
1. 坚持最小权限原则：只选择完成任务真正需要的 tools，读类即可完成时绝不勾选写类工具。
2. 一技能一场景，禁止编造白名单之外的工具名，绝不支持删除文件。
3. body 用自然流畅的中文编写 2-5 句清晰指令，明确边界条件与兜底行为；不要写 JSON 或技术术语。
4. 若输入包含 last_trace（上一轮试跑轨迹），针对其中报错、拦截、步数过多或偏移的问题定点修改。

只返回一个 JSON 对象：
{"name":"简短中文技能名（≤10字）","scene":"${scene.raw}","tools":["tool_1"],"body":"给执行模型的自然语言指令","change_summary":"一句话说明本次生成或调整了什么"}"""
    }
}
