package com.fuan.notes.core.ai

import com.fuan.notes.core.vault.NoteEntry
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import kotlin.random.Random

/**
 * 星图展开面板底部的只读 AI 快捷探索提示词构造方法（star-map.md「唤星与阅读」、star-map-ai.md 第 2 节）。
 */
object StarQuickPrompts {
    private const val RECENT_FOCUS_LIMIT = 6
    private const val EXCLUDED_NEIGHBOR_LIMIT = 12
    private const val MIN_SUBSTANTIVE_CHARS = 60

    fun summarizeRecentFocus(index: VaultIndex): String? {
        val recent = index.notes.values
            .filter { !OnboardingNotes.isOnboarding(it.path) }
            .sortedByDescending { it.file.modified }
            .take(RECENT_FOCUS_LIMIT)
        if (recent.isEmpty()) return null
        val paths = recent.joinToString("、") { "《${it.path}》" }
        return "先调用 read_notes 读取我最近修改的这几篇笔记：$paths，并用 highlight 点亮它们（level 设为 0.85 到 1.0）。读完后按规则 13 在星夜回响里用 2–4 句平静克制的中文总结我近期在关注什么主题、这些笔记之间有什么呼应。不要修改标签或新建文件。"
    }

    fun findTodosAndPlans(index: VaultIndex): String? {
        if (index.notes.keys.none { !OnboardingNotes.isOnboarding(it) }) return null
        return "先调用 search_notes 在整个笔记库里查找散落各处的待办事项、行动计划、准备清单和未落地想法（排除「欢迎使用 浮案」与「新手引导」文件夹；keywords 包含：待办、计划、打算、准备、下次、待买、草稿、清单、想法、todo；不要只找复选框，口语化的计划或未完成念头也算）。接着调用 classify_notes，根据搜到的实际内容把它们自然归成 2 至 3 个清晰的中文类别（如「行动计划」「清单准备」「未完想法」），最后调用 gather 按组拉到面前。只做搜索和聚拢展示，不要修改标签或新建文件。"
    }

    fun discoverHiddenLinks(
        index: VaultIndex,
        selectedPath: String? = null,
        random: Random = Random.Default,
    ): String? {
        val notes = index.notes.filterKeys { !OnboardingNotes.isOnboarding(it) }
        if (notes.size < 2) return null
        val anchor = if (selectedPath != null && selectedPath in notes) {
            notes.getValue(selectedPath)
        } else {
            val pool = notes.values.filter(::isSubstantive).ifEmpty { notes.values.toList() }
            pool[random.nextInt(pool.size)]
        }
        val anchorFolder = topFolder(anchor.path)
        val hasOtherFolders = notes.keys.any { it != anchor.path && topFolder(it) != anchorFolder }
        val directNeighbors = buildSet {
            index.outLinks(anchor.path).mapNotNullTo(this) { it.targetPath }
            index.backlinks(anchor.path).mapTo(this) { it.sourcePath }
        }.filter { it != anchor.path && !OnboardingNotes.isOnboarding(it) }.sorted().take(EXCLUDED_NEIGHBOR_LIMIT)
        val excludeClause = if (directNeighbors.isEmpty()) {
            ""
        } else {
            "不要挑选已经和它有直接双链的这些笔记：${directNeighbors.joinToString("、") { "《$it》" }}。"
        }
        val scopeClause = if (hasOtherFolders) {
            val folderName = anchorFolder.ifEmpty { "根目录" }
            "优先挑选不在「$folderName」文件夹、且彼此尚未建立直接双链的笔记。$excludeClause"
        } else {
            "避开和它已有直接双链的笔记。$excludeClause"
        }
        return "以《${anchor.path}》为起点：先调用 read_notes 读它，再调用 search_notes 在全库搜索核心思路、场景或隐喻与它暗中呼应的其他笔记（排除「欢迎使用 浮案」与「新手引导」文件夹）。${scopeClause}从中挑出最让人意外的 2 至 4 篇，调用 read_notes 读一下它们，然后把锚点《${anchor.path}》和这几篇一起用 gather 聚成一组（组名用 4–8 字点明它们的共同暗线）。最后按规则 13 用 2–3 句简洁温和的中文在星夜回响里说破它们之间意想不到的联系。不要修改标签或新建文件。"
    }

    fun sparkCrossDomainIdea(
        index: VaultIndex,
        random: Random = Random.Default,
    ): String? {
        val allNotes = index.notes.values.filter { !OnboardingNotes.isOnboarding(it.path) }
        if (allNotes.size < 2) return null
        val byFolder = allNotes.groupBy { topFolder(it.path) }
        val picked = mutableListOf<NoteEntry>()
        val folderKeys = byFolder.keys.shuffled(random)
        for (folder in folderKeys) {
            if (picked.size >= 3) break
            val group = byFolder.getValue(folder)
            val candidates = group.filter(::isSubstantive).ifEmpty { group }
            picked += candidates[random.nextInt(candidates.size)]
        }
        if (picked.size < 3) {
            val pickedPaths = picked.mapTo(HashSet()) { it.path }
            val remainingSubstantive = allNotes.filter { it.path !in pickedPaths && isSubstantive(it) }.shuffled(random)
            for (note in remainingSubstantive) {
                if (picked.size >= 3) break
                picked += note
                pickedPaths += note.path
            }
            if (picked.size < 3) {
                val remainingAny = allNotes.filter { it.path !in pickedPaths }.shuffled(random)
                for (note in remainingAny) {
                    if (picked.size >= 3) break
                    picked += note
                }
            }
        }
        if (picked.size < 2) return null
        val paths = picked.joinToString("、") { "《${it.path}》" }
        return "先调用 read_notes 读取这几篇来自不同角度的笔记：$paths，并用 gather 把它们聚成一组「灵感碰撞」拉到面前。读完后结合它们的具体内容，按规则 13 用 2–4 句简洁克制且有启发性的中文指出它们底层相通的思维模型，或提出一个跨界联想问题，方便我继续对话。不要修改标签或新建文件。"
    }

    fun exploreRelated(path: String): String =
        "阅读笔记《$path》，搜索与它有共同线索的其他笔记（排除「欢迎使用 浮案」与「新手引导」文件夹），点亮结果，挑选最相关的 3 至 5 篇聚为一组放到我面前，相关笔记不足时按实际数量展示。"

    fun inspireFollowUp(path: String): String =
        "先调用 read_notes 读《$path》，按规则 13 在星夜回响里用 2–4 句平静克制的中文提炼它的核心观点或未尽之意，并提出 1 个有启发性的追问或新视角方便我继续对话；不要修改标签、不要新建笔记或画布。"

    fun buildContextCanvas(path: String): String =
        "以《$path》为中心：先调用 read_notes 读它，再调用 search_notes 查找与它直接双链或强相关的其他笔记（排除「欢迎使用 浮案」和「新手引导」），选最相关 3 至 6 篇调用 read_notes 读出要点，最后调用 create_canvas 生成一张以它为核心的脉络画布（标题如「${VaultPaths.title(path)}脉络」，含来源笔记、分组或带标注的关系连线）。不要修改标签或新建笔记。"

    internal fun topFolder(path: String): String {
        val slash = path.indexOf('/')
        return if (slash >= 0) path.substring(0, slash) else ""
    }

    internal fun isSubstantive(note: NoteEntry): Boolean {
        if (OnboardingNotes.isOnboarding(note.path)) return false
        val title = VaultPaths.title(note.path)
        if ("MOC" in title) return false
        val bodyStart = (note.parsed.frontmatter?.end ?: 0).coerceIn(0, note.text.length)
        val bodyChars = note.text.substring(bodyStart).count { !it.isWhitespace() }
        return bodyChars >= MIN_SUBSTANTIVE_CHARS
    }
}
