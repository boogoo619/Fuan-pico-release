package com.fuan.notes.data

import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.SpatialSkillCodec
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.core.vault.VaultPaths
import java.io.File

/**
 * 仓库级声明式技能存储（`.fuan/skills/` 目录下 `.md` 文件）。
 *
 * 所有自定义技能按单文件 Frontmatter Markdown 存放在 `.fuan/skills/`，并随 S3 / OSS 多端同步。
 */
object SkillStore {
    const val SKILLS_DIR = ".fuan/skills"

    fun pathForId(id: String): String = "$SKILLS_DIR/$id.md"

    fun loadAll(files: VaultFiles): List<SpatialSkill> {
        val dir = File(files.root, SKILLS_DIR)
        if (!dir.isDirectory) return emptyList()
        val items = dir.listFiles().orEmpty()
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.startsWith("_") && it.name.endsWith(".md", ignoreCase = true) }
            .mapNotNull { f ->
                val relPath = "$SKILLS_DIR/${f.name}"
                val raw = runCatching { files.readText(relPath) }.getOrNull() ?: return@mapNotNull null
                SpatialSkillCodec.parse(raw, fallbackId = VaultPaths.title(relPath), path = relPath)?.skill
            }
        return items.sortedWith(
            compareByDescending<SpatialSkill> { it.pinned }
                .thenBy { it.scene.ordinal }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
        )
    }

    fun save(files: VaultFiles, skill: SpatialSkill): SpatialSkill {
        val cleanId = sanitizeId(skill.id.ifBlank { SpatialSkillCodec.slugify(skill.name) })
        val relPath = pathForId(cleanId)
        val normalized = skill.copy(
            id = cleanId,
            name = skill.name.trim().ifEmpty { "未命名技能" },
            tools = skill.sanitizedTools(),
            builtIn = false,
            path = relPath,
        )
        files.writeText(relPath, SpatialSkillCodec.encode(normalized))
        return normalized
    }

    fun importSkill(files: VaultFiles, skill: SpatialSkill, overwrite: Boolean): SpatialSkill {
        val baseId = sanitizeId(skill.id.ifBlank { SpatialSkillCodec.slugify(skill.name) })
        val targetPath = if (overwrite) {
            pathForId(baseId)
        } else {
            files.uniquePath(SKILLS_DIR, baseId, "md")
        }
        val finalId = VaultPaths.title(targetPath)
        val existingNameConflict = !overwrite && targetPath != pathForId(baseId)
        val finalName = if (existingNameConflict && !skill.name.endsWith(")")) {
            val suffix = finalId.removePrefix(baseId).trim()
            if (suffix.isNotEmpty()) "${skill.name} $suffix" else skill.name
        } else {
            skill.name
        }
        val normalized = skill.copy(
            id = finalId,
            name = finalName.trim().ifEmpty { "导入的技能" },
            tools = skill.sanitizedTools(),
            builtIn = false,
            path = targetPath,
        )
        files.writeText(targetPath, SpatialSkillCodec.encode(normalized))
        return normalized
    }

    fun delete(files: VaultFiles, id: String): Boolean {
        val cleanId = sanitizeId(id)
        val target = files.file(pathForId(cleanId))
        return target.exists() && target.delete()
    }

    fun sanitizeId(raw: String): String {
        val leaf = VaultPaths.fileName(raw).removeSuffix(".md").trim()
        val invalid = VaultPaths.validateName(leaf)
        return if (invalid == null && leaf.isNotEmpty()) leaf else SpatialSkillCodec.slugify(leaf)
    }

    fun forScene(
        customSkills: List<SpatialSkill>,
        disabledBuiltInIds: Set<String>,
        scene: SkillScene,
    ): List<SpatialSkill> {
        val customs = customSkills.filter { it.scene == scene }
        val builtIns = com.fuan.notes.core.ai.BuiltInSkills.forScene(scene).map { b ->
            b.copy(enabled = b.id !in disabledBuiltInIds)
        }
        return customs + builtIns
    }
}
