package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths

/** 技能所属场景：一技能一场景，避免跨场嵌套复杂度。 */
enum class SkillScene(val raw: String, val label: String) {
    NOTE("note", "笔记"),
    CANVAS("canvas", "画布"),
    STAR_MAP("star_map", "星图");

    companion object {
        fun fromRaw(raw: String?): SkillScene? {
            val clean = raw?.trim()?.lowercase()?.replace('-', '_') ?: return null
            return entries.firstOrNull {
                it.raw == clean ||
                    (clean == "starmap" && it == STAR_MAP) ||
                    it.label == raw.trim()
            }
        }
    }
}

/** 由代码硬解析 `tools:` 白名单推导出的权限级别，不可被正文伪造。 */
enum class SkillPermissionLevel(val badgeText: String) {
    READ_ONLY("仅读取与查看"),
    WRITES_WITH_UNDO("可修改 · 可撤销"),
    CREATES_NOTE("可新建笔记 · 需确认"),
}

/** 单个工具的人话能力描述。 */
data class SkillToolDescriptor(
    val name: String,
    val label: String,
    val isWrite: Boolean,
    val needsConfirm: Boolean = false,
)

/**
 * 声明式空间 AI 技能（单文件 `.fuan/skills/<id>.md`）。
 *
 * 严格遵循一技能一场景与工具白名单沙箱约束：运行时发给大模型的工具与执行分发层均受 [sanitizedTools] 硬拦截。
 */
data class SpatialSkill(
    val id: String,
    val name: String,
    val scene: SkillScene,
    val tools: List<String>,
    val body: String,
    val pinned: Boolean = true,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val path: String? = null,
) {
    fun sanitizedTools(): List<String> = SpatialSkillSandbox.sanitize(scene, tools).allowed

    val toolDescriptors: List<SkillToolDescriptor>
        get() = sanitizedTools().map(SpatialSkillSandbox::describeTool)

    val permissionLevel: SkillPermissionLevel
        get() {
            val descriptors = toolDescriptors
            return when {
                descriptors.any { it.needsConfirm } -> SkillPermissionLevel.CREATES_NOTE
                descriptors.any { it.isWrite } -> SkillPermissionLevel.WRITES_WITH_UNDO
                else -> SkillPermissionLevel.READ_ONLY
            }
        }

    val permissionBadgeText: String
        get() = when (permissionLevel) {
            SkillPermissionLevel.READ_ONLY -> "仅读取与查看"
            SkillPermissionLevel.WRITES_WITH_UNDO -> when (scene) {
                SkillScene.NOTE -> "可修改当前页 · 可撤销"
                SkillScene.CANVAS -> "可整理画布与连线 · 可撤销"
                SkillScene.STAR_MAP -> "可建画布或加标签 · 可撤销"
            }
            SkillPermissionLevel.CREATES_NOTE -> "可新建笔记 · 需确认"
        }

    val impactHint: String
        get() = when (permissionLevel) {
            SkillPermissionLevel.READ_ONLY -> "当前仅读取与查看，不会改动原内容。"
            SkillPermissionLevel.WRITES_WITH_UNDO -> "允许修改当前内容，执行后随时可一步撤销。"
            SkillPermissionLevel.CREATES_NOTE -> "包含「新建笔记」，写入前会弹出预览由你确认。"
        }

    val permissionDetailSummary: String
        get() = toolDescriptors.joinToString("、") { it.label }
}

/** 解析外部/本地技能文本结果，包含越权工具过滤明细与自动只读降级标记。 */
data class SkillParseResult(
    val skill: SpatialSkill,
    val filteredTools: List<String>,
    val downgradedToReadOnly: Boolean,
    val extractedFromChat: Boolean,
)

/** 各场景工具沙箱真值：明确区分只读与写操作，永不放行删除文件等系统危险工具。 */
object SpatialSkillSandbox {
    private val noteReadTools = listOf("search_notes", "read_notes", "read_image")
    private val noteWriteTools = listOf("edit", "tags", "create_note", "rename")
    private val noteAllTools = (noteReadTools + noteWriteTools).toSet()

    private val canvasAllTools = AgentToolName.canvas.map { it.raw }.toSet()
    private val starMapAllTools = AgentToolName.starMap.map { it.raw }.toSet()

    data class SanitizeOutcome(
        val allowed: List<String>,
        val filtered: List<String>,
        val downgradedToReadOnly: Boolean,
    )

    fun legalToolsFor(scene: SkillScene): List<String> = when (scene) {
        SkillScene.NOTE -> noteReadTools + noteWriteTools
        SkillScene.CANVAS -> AgentToolName.canvas.map { it.raw }
        SkillScene.STAR_MAP -> AgentToolName.starMap.map { it.raw }
    }

    fun groupedLegalToolsFor(scene: SkillScene): Pair<List<SkillToolDescriptor>, List<SkillToolDescriptor>> =
        legalToolsFor(scene).map(::describeTool).partition { !it.isWrite }

    fun readOnlyFallbackFor(scene: SkillScene): List<String> = when (scene) {
        SkillScene.NOTE -> listOf("read_notes")
        SkillScene.CANVAS -> listOf("read_canvas")
        SkillScene.STAR_MAP -> listOf("search_notes", "read_notes")
    }

    fun sanitize(scene: SkillScene, rawTools: List<String>): SanitizeOutcome {
        val legal = when (scene) {
            SkillScene.NOTE -> noteAllTools
            SkillScene.CANVAS -> canvasAllTools
            SkillScene.STAR_MAP -> starMapAllTools
        }
        val allowed = LinkedHashSet<String>()
        val filtered = LinkedHashSet<String>()
        for (raw in rawTools) {
            val clean = raw.trim().lowercase()
            if (clean.isEmpty()) continue
            if (clean in legal) allowed += clean else filtered += raw.trim()
        }
        if (allowed.isEmpty()) {
            return SanitizeOutcome(
                allowed = readOnlyFallbackFor(scene),
                filtered = filtered.toList(),
                downgradedToReadOnly = true,
            )
        }
        return SanitizeOutcome(
            allowed = allowed.toList(),
            filtered = filtered.toList(),
            downgradedToReadOnly = false,
        )
    }

    fun describeTool(name: String): SkillToolDescriptor = when (name) {
        "search_notes" -> SkillToolDescriptor(name, "搜索笔记", isWrite = false)
        "read_notes" -> SkillToolDescriptor(name, "读取笔记", isWrite = false)
        "read_image" -> SkillToolDescriptor(name, "查看图片", isWrite = false)
        "classify_notes" -> SkillToolDescriptor(name, "归类判断", isWrite = false)
        "read_canvas" -> SkillToolDescriptor(name, "读取画布", isWrite = false)
        "highlight" -> SkillToolDescriptor(name, "点亮星辰", isWrite = false)
        "focus_star" -> SkillToolDescriptor(name, "唤星到面前", isWrite = false)
        "gather" -> SkillToolDescriptor(name, "聚拢星团", isWrite = false)
        "restore" -> SkillToolDescriptor(name, "星海归位", isWrite = false)
        "set_layout" -> SkillToolDescriptor(name, "切换星图排布", isWrite = false)
        "open_card" -> SkillToolDescriptor(name, "展开星图卡片", isWrite = false)
        "canvas_focus" -> SkillToolDescriptor(name, "画布聚焦缩放", isWrite = false)
        "edit" -> SkillToolDescriptor(name, "修改正文", isWrite = true)
        "tags", "set_tags" -> SkillToolDescriptor(name, "修改标签", isWrite = true)
        "rename" -> SkillToolDescriptor(name, "重命名笔记", isWrite = true)
        "rename_canvas" -> SkillToolDescriptor(name, "重命名画布", isWrite = true)
        "create_note", "create_note_from" -> SkillToolDescriptor(name, "新建笔记", isWrite = true, needsConfirm = true)
        "create_canvas" -> SkillToolDescriptor(name, "生成新画布", isWrite = true)
        "canvas_add" -> SkillToolDescriptor(name, "添加卡片与便签", isWrite = true)
        "canvas_connect" -> SkillToolDescriptor(name, "建立连线", isWrite = true)
        "canvas_organize" -> SkillToolDescriptor(name, "整理分组与排布", isWrite = true)
        else -> SkillToolDescriptor(name, name, isWrite = true)
    }

    /** 笔记场景下限制发送给模型的只读工具集（与结构化写动作分离）。 */
    fun noteReadToolsFor(allowedTools: Set<String>?): Set<String> =
        if (allowedTools == null) noteReadTools.toSet() else allowedTools.intersect(noteReadTools.toSet())

    fun noteWriteKindsFor(allowedTools: Set<String>?): Set<String> =
        if (allowedTools == null) noteWriteTools.toSet() else allowedTools.intersect(noteWriteTools.toSet())

    fun agentToolsFor(scene: SkillScene, allowedTools: List<String>): Set<AgentToolName> {
        val allowedSet = sanitize(scene, allowedTools).allowed.toSet()
        val sceneTools = when (scene) {
            SkillScene.STAR_MAP -> AgentToolName.starMap
            SkillScene.CANVAS -> AgentToolName.canvas
            SkillScene.NOTE -> emptyList()
        }
        return sceneTools.filterTo(LinkedHashSet()) { it.raw in allowedSet }
    }
}

/**
 * 标准 Frontmatter Markdown 编解码器（供人与 AI 共读、复制分享与 `.fuan/skills/` 持久化）。
 */
object SpatialSkillCodec {
    private val FRONTMATTER_BLOCK = Regex("(?s)^---\\s*\\r?\\n(.*?)\\r?\\n---\\s*(?:\\r?\\n(.*))?$")
    private val EMBEDDED_BLOCK = Regex("(?s)---\\s*\\r?\\n(.*?fuan-skill\\s*:.*?)\\r?\\n---\\s*\\r?\\n?(.*)$")

    fun encode(skill: SpatialSkill): String = buildString {
        val safeTools = skill.sanitizedTools()
        appendLine("---")
        appendLine("fuan-skill: 1")
        appendLine("name: ${escapeYamlScalar(skill.name.ifBlank { "未命名技能" })}")
        appendLine("scene: ${skill.scene.raw}")
        appendLine("tools:")
        for (tool in safeTools) {
            appendLine("  - $tool")
        }
        appendLine("pinned: ${skill.pinned}")
        appendLine("enabled: ${skill.enabled}")
        appendLine("---")
        appendLine()
        append(skill.body.trim())
        appendLine()
    }

    fun parse(
        raw: String,
        fallbackId: String = "custom-skill",
        path: String? = null,
    ): SkillParseResult? {
        val normalized = raw.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return null

        var extractedFromChat = false
        val strippedFence = stripCodeFences(normalized)
        val match = FRONTMATTER_BLOCK.matchEntire(strippedFence) ?: run {
            val embedded = EMBEDDED_BLOCK.find(normalized) ?: return null
            extractedFromChat = true
            embedded
        }

        val yamlText = match.groupValues[1]
        val bodyRaw = cleanTrailingChatNoise(match.groupValues.getOrElse(2) { "" }, extractedFromChat).trim()
        if (bodyRaw.isEmpty()) return null

        val fields = parseYamlFields(yamlText)
        if ("fuan-skill" !in fields && "scene" !in fields && "tools" !in fields) return null

        val scene = SkillScene.fromRaw(fields["scene"] as? String) ?: SkillScene.NOTE
        val name = (fields["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "导入的技能"
        @Suppress("UNCHECKED_CAST")
        val rawTools = (fields["tools"] as? List<String>) ?: emptyList()
        val sanitized = SpatialSkillSandbox.sanitize(scene, rawTools)
        val pinned = (fields["pinned"] as? String)?.toBooleanStrictOrNull() ?: true
        val enabled = (fields["enabled"] as? String)?.toBooleanStrictOrNull() ?: true
        val id = path?.let { VaultPaths.title(it) }?.takeIf { it.isNotBlank() }
            ?: fallbackId.takeIf { it.isNotBlank() }
            ?: slugify(name)

        return SkillParseResult(
            skill = SpatialSkill(
                id = id,
                name = name,
                scene = scene,
                tools = sanitized.allowed,
                body = bodyRaw,
                pinned = pinned,
                enabled = enabled,
                builtIn = false,
                path = path,
            ),
            filteredTools = sanitized.filtered,
            downgradedToReadOnly = sanitized.downgradedToReadOnly,
            extractedFromChat = extractedFromChat,
        )
    }

    private fun stripCodeFences(text: String): String {
        if (!text.startsWith("```")) return text
        val lines = text.lines()
        if (lines.size < 3) return text
        val end = lines.indexOfLast { it.trim() == "```" }
        return if (end > 0) lines.subList(1, end).joinToString("\n").trim() else text
    }

    private fun cleanTrailingChatNoise(body: String, fromChat: Boolean): String {
        if (!fromChat) return body
        val fenceEnd = body.indexOf("\n```")
        return if (fenceEnd >= 0) body.substring(0, fenceEnd) else body
    }

    private fun parseYamlFields(yaml: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        var currentListKey: String? = null
        val currentList = mutableListOf<String>()

        fun flushList() {
            val key = currentListKey ?: return
            out[key] = currentList.toList()
            currentList.clear()
            currentListKey = null
        }

        for (rawLine in yaml.lines()) {
            val stripped = rawLine.trim()
            if (stripped.isEmpty() || stripped.startsWith("#")) continue
            if (currentListKey != null && stripped.startsWith("-")) {
                val item = unquote(stripped.removePrefix("-").trim().substringBefore(" #").trim())
                if (item.isNotEmpty()) currentList += item
                continue
            }
            flushList()
            val colon = stripped.indexOf(':')
            if (colon <= 0) continue
            val key = stripped.substring(0, colon).trim().lowercase()
            val rawVal = stripped.substring(colon + 1).trim()
            val valuePart = stripInlineComment(rawVal)
            if (valuePart.isEmpty()) {
                currentListKey = key
            } else if (valuePart.startsWith("[") && valuePart.endsWith("]")) {
                out[key] = valuePart.substring(1, valuePart.length - 1)
                    .split(',')
                    .map { unquote(it.trim()) }
                    .filter { it.isNotEmpty() }
            } else {
                out[key] = unquote(valuePart)
            }
        }
        flushList()
        return out
    }

    private fun stripInlineComment(value: String): String {
        if (value.startsWith("\"") || value.startsWith("'")) return value
        val idx = value.indexOf(" #")
        return if (idx >= 0) value.substring(0, idx).trim() else value
    }

    private fun unquote(value: String): String {
        if (value.length >= 2) {
            if ((value.startsWith("\"") && value.endsWith("\"")) ||
                (value.startsWith("'") && value.endsWith("'"))
            ) {
                return value.substring(1, value.length - 1)
            }
        }
        return value
    }

    private fun escapeYamlScalar(value: String): String {
        val clean = value.replace("\n", " ").trim()
        return if (clean.any { it in ":[]{}#\"'" }) "\"${clean.replace("\"", "\\\"")}\"" else clean
    }

    fun slugify(name: String): String {
        val out = StringBuilder()
        var lastDash = false
        for (ch in name.trim()) {
            when {
                ch.isLetterOrDigit() || ch.code >= 0x4E00 -> {
                    out.append(ch.lowercaseChar())
                    lastDash = false
                }
                !lastDash && out.isNotEmpty() -> {
                    out.append('-')
                    lastDash = true
                }
            }
        }
        val clean = out.toString().trim('-').take(48)
        return clean.ifEmpty { "skill-${System.currentTimeMillis() % 100_000}" }
    }
}

/**
 * 分享前零延迟本地隐私扫描器：检测技能标题和正文是否意外混入当前仓库真实目录、笔记标题或 `[[双链]]`。
 */
object SkillPrivacyScanner {
    data class PrivacyHit(
        val text: String,
        val kind: String,
    )

    private val WIKILINK_REGEX = Regex("\\[\\[([^\\]|#]+)(?:[#|][^\\]]*)?]]")

    fun scan(skill: SpatialSkill, index: VaultIndex): List<PrivacyHit> {
        val content = "${skill.name}\n${skill.body}"
        val hits = ArrayList<PrivacyHit>()
        val seen = HashSet<String>()

        for (m in WIKILINK_REGEX.findAll(content)) {
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty() && seen.add(target)) {
                hits += PrivacyHit(target, "双链引用")
            }
        }

        val folders = index.folders
            .filter { it.isNotBlank() && !OnboardingNotes.isOnboarding(it) }
            .sortedByDescending { it.length }
        for (folder in folders) {
            val leaf = VaultPaths.fileName(folder)
            for (candidate in listOf(folder, leaf).distinct()) {
                if (candidate.length >= 2 && content.contains(candidate, ignoreCase = true) && seen.add(candidate)) {
                    hits += PrivacyHit(candidate, "文件夹")
                }
            }
        }

        val noteTitles = index.notes.values
            .filter { !OnboardingNotes.isOnboarding(it.path) }
            .map { it.title }
            .filter { it.length >= 2 }
            .distinct()
            .sortedByDescending { it.length }
        for (title in noteTitles) {
            if (content.contains(title, ignoreCase = true) && seen.add(title)) {
                hits += PrivacyHit(title, "笔记名")
            }
        }

        return hits
    }
}

/** 首批内置样板技能（只读不可删，支持开关隐藏与「复制来改」）。 */
object BuiltInSkills {
    const val STAR_RECENT_FOCUS = "builtin-star-recent-focus"
    const val STAR_TODOS_PLANS = "builtin-star-todos-plans"
    const val STAR_HIDDEN_LINKS = "builtin-star-hidden-links"
    const val STAR_CROSS_DOMAIN = "builtin-star-cross-domain"

    val all: List<SpatialSkill> = listOf(
        // 笔记内置样板
        SpatialSkill(
            id = "builtin-note-summarize",
            name = "总结这篇笔记的要点",
            scene = SkillScene.NOTE,
            tools = listOf("read_notes"),
            body = "阅读当前笔记（若已选中文字则仅看选区），提炼出简洁中文结论与至多 3 条要点，并在有依据时附带精确原文出处。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = "builtin-note-todos",
            name = "提炼待办与关键结论",
            scene = SkillScene.NOTE,
            tools = listOf("read_notes"),
            body = "提取这篇笔记中的待办事项、已拍板决定与仍需确认的问题，按「核心决定」「行动待办」分点清晰列出。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = "builtin-note-related",
            name = "查找相关的其他笔记",
            scene = SkillScene.NOTE,
            tools = listOf("search_notes", "read_notes"),
            body = "围绕当前笔记的核心主题在仓库中检索最相关的其他笔记，返回最多 3 篇高匹配候选及对应片段，供对照跳转。",
            pinned = true,
            builtIn = true,
        ),
        // 画布内置样板
        SpatialSkill(
            id = "builtin-canvas-organize",
            name = "按主题分类整理画布",
            scene = SkillScene.CANVAS,
            tools = listOf("read_canvas", "classify_notes", "canvas_organize"),
            body = "读取当前画布上的全部卡片与便签，按核心主题自动归成 2 至 4 个清晰的中文分组，调用 canvas_organize 就地成组并保留既有连线。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = "builtin-canvas-to-note",
            name = "将当前内容汇总写成笔记",
            scene = SkillScene.CANVAS,
            tools = listOf("read_canvas", "read_notes", "create_note_from"),
            body = "读取当前画布范围（若选中了分组或节点则仅看选区），展开其中的笔记与便签材料，整理成一篇结构清晰的 Markdown 笔记草稿供预览创建。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = "builtin-canvas-pull-related",
            name = "查找相关笔记加入画布",
            scene = SkillScene.CANVAS,
            tools = listOf("read_canvas", "search_notes", "classify_notes", "canvas_add"),
            body = "阅读当前画布主题后在仓库搜索最相关的笔记（画布为空时拉取最近修改的几篇笔记），自动归入合适分组或中心空位。",
            pinned = true,
            builtIn = true,
        ),
        // 星图内置样板（与 StarQuickPrompts 对应）
        SpatialSkill(
            id = STAR_RECENT_FOCUS,
            name = "总结近期关注",
            scene = SkillScene.STAR_MAP,
            tools = listOf("read_notes", "highlight"),
            body = "读取我最近修改的几篇笔记并点亮它们，在星夜回响中用 2 至 4 句平静克制的中文总结近期关注主题与笔记间的呼应。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = STAR_TODOS_PLANS,
            name = "找待办与计划",
            scene = SkillScene.STAR_MAP,
            tools = listOf("search_notes", "classify_notes", "gather"),
            body = "在全库查找散落各处的待办事项、行动计划、准备清单与未完想法，归类后用 gather 按组聚拢到面前。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = STAR_HIDDEN_LINKS,
            name = "发现隐藏联系",
            scene = SkillScene.STAR_MAP,
            tools = listOf("read_notes", "search_notes", "gather"),
            body = "以当前选中笔记（或随机一篇代表笔记）为起点，寻找尚未建立直接双链但思路暗中呼应的 2 至 4 篇笔记，聚拢并用 2 至 3 句点破共同暗线。",
            pinned = true,
            builtIn = true,
        ),
        SpatialSkill(
            id = STAR_CROSS_DOMAIN,
            name = "跨界灵感碰撞",
            scene = SkillScene.STAR_MAP,
            tools = listOf("read_notes", "gather"),
            body = "从不同文件夹挑出 2 至 3 篇看似无关的笔记拉到面前，在星夜回响里给出一句意想不到的结合灵感或可执行小实验。",
            pinned = true,
            builtIn = true,
        ),
    )

    fun forScene(scene: SkillScene): List<SpatialSkill> = all.filter { it.scene == scene }
}
