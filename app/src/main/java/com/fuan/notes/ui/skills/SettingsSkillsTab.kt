package com.fuan.notes.ui.skills

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.BuiltInSkills
import com.fuan.notes.core.ai.SkillPermissionLevel
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.SkillPlaygroundCoordinator
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.launch

/** 设置 → 「AI 技能」筛选维度。 */
internal enum class SkillFilter(val label: String, val scene: SkillScene?) {
    ALL("全部", null),
    NOTE("笔记", SkillScene.NOTE),
    CANVAS("画布", SkillScene.CANVAS),
    STAR_MAP("星图", SkillScene.STAR_MAP),
}

@Composable
internal fun SettingsSkillsTabContent(
    repo: VaultRepository,
    filter: SkillFilter,
    onFilterChange: (SkillFilter) -> Unit,
    feedback: String?,
    onExportSkill: (SpatialSkill) -> Unit,
    onOpenPlaygroundForSkill: (SpatialSkill, copyMode: Boolean) -> Unit,
    onRequestDelete: (SpatialSkill) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val customSkills = remember(repo.skills, filter) {
        repo.skills.filter { filter.scene == null || it.scene == filter.scene }
    }
    val builtInSkills = remember(repo.settings.disabledBuiltInSkills, filter) {
        BuiltInSkills.all
            .filter { filter.scene == null || it.scene == filter.scene }
            .map { it.copy(enabled = it.id !in repo.settings.disabledBuiltInSkills) }
    }

    SegmentControl(modifier = Modifier.fillMaxWidth()) {
        SkillFilter.entries.forEach { item ->
            SegmentItem(
                selected = filter == item,
                onClick = { onFilterChange(item) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "筛选技能：${item.label}" },
                title = { Text(item.label, maxLines = 1) },
            )
        }
    }

    if (!feedback.isNullOrBlank()) {
        Text(
            feedback,
            style = PicoTheme.typography.bodySmall,
            color = FuanColors.success(false),
            modifier = Modifier.vibrantEffect(Vibrant.None),
        )
    }

    if (customSkills.isEmpty()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PicoTheme.colorScheme.fillTertiary)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("还没有自定义技能", style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelPrimary)
            Text(
                "点击下方「打开技能实验室」口述生成一个，或在内置样板右侧点「复制来改」，也能直接导入别人分享的 Markdown 技能。",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
            )
        }
    } else {
        Text(
            "我的技能（.fuan/skills/ · ${customSkills.size} 项）",
            style = PicoTheme.typography.titleSmall,
            color = PicoTheme.colorScheme.labelSecondary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            customSkills.forEach { skill ->
                key(skill.id) {
                    var menuOpen by remember { mutableStateOf(false) }
                    val permColor = if (skill.permissionLevel == SkillPermissionLevel.READ_ONLY) {
                        FuanColors.SuccessLight
                    } else {
                        FuanColors.WarningLight
                    }
                    Box {
                        ListItem(
                            headlineContent = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(permColor, CircleShape)
                                            .vibrantEffect(Vibrant.None),
                                    )
                                    Text(skill.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    SkillTagChip(skill.scene.label, isAccent = true)
                                    if (skill.pinned) {
                                        Text(
                                            "★ 已置顶",
                                            style = PicoTheme.typography.labelSmall,
                                            color = FuanColors.AiAccentLight,
                                            modifier = Modifier.vibrantEffect(Vibrant.None),
                                        )
                                    }
                                }
                            },
                            supportingContent = {
                                Text(
                                    skill.permissionDetailSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(end = 6.dp),
                                ) {
                                    Button(
                                        onClick = { onExportSkill(skill) },
                                        size = ButtonDefaults.Small,
                                    ) { Text("分享") }
                                    Button(
                                        onClick = { onOpenPlaygroundForSkill(skill, false) },
                                        size = ButtonDefaults.Small,
                                    ) { Text("编辑") }
                                    IconButton(
                                        onClick = { menuOpen = true },
                                        size = IconButtonDefaults.Small,
                                        modifier = Modifier.semantics { contentDescription = "更多操作 ${skill.name}" },
                                    ) {
                                        Icon(PicoIcons.Outlined.Ellipsis, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Switch(
                                        checked = skill.enabled,
                                        onCheckedChange = { enabled ->
                                            scope.launch { repo.setSkillEnabled(skill.id, enabled) }
                                        },
                                        modifier = Modifier.semantics { contentDescription = "启用 ${skill.name}" },
                                    )
                                }
                            },
                        )
                        if (menuOpen) {
                            Menu(onDismissRequest = { menuOpen = false }) {
                                MenuItem(
                                    title = { Text(if (skill.pinned) "取消置顶" else "置顶到快捷区") },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch { repo.setSkillPinned(skill.id, !skill.pinned) }
                                    },
                                )
                                MenuItem(
                                    title = { Text("复制一份") },
                                    onClick = {
                                        menuOpen = false
                                        onOpenPlaygroundForSkill(skill, true)
                                    },
                                )
                                MenuItem(
                                    title = { Text("删除技能", color = PicoTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(PicoIcons.Outlined.Delete, null, Modifier.size(18.dp), tint = PicoTheme.colorScheme.error)
                                    },
                                    onClick = {
                                        menuOpen = false
                                        onRequestDelete(skill)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Text(
        "内置样板（只读 · 可复制修改）",
        style = PicoTheme.typography.titleSmall,
        color = PicoTheme.colorScheme.labelSecondary,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        builtInSkills.forEach { skill ->
            key(skill.id) {
                ListItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (skill.permissionLevel == SkillPermissionLevel.READ_ONLY) FuanColors.SuccessLight else FuanColors.WarningLight,
                                        CircleShape,
                                    )
                                    .vibrantEffect(Vibrant.None),
                            )
                            Text(skill.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            SkillTagChip("内置", isAccent = false)
                            SkillTagChip(skill.scene.label, isAccent = true)
                        }
                    },
                    supportingContent = {
                        Text(skill.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Button(
                                onClick = { onOpenPlaygroundForSkill(skill, true) },
                                size = ButtonDefaults.Small,
                                modifier = Modifier.semantics { contentDescription = "复制来改 ${skill.name}" },
                            ) { Text("复制来改") }
                            Switch(
                                checked = skill.enabled,
                                onCheckedChange = { enabled ->
                                    repo.setBuiltInSkillEnabled(skill.id, enabled)
                                },
                                modifier = Modifier.semantics { contentDescription = "启用内置 ${skill.name}" },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun SettingsSkillsFooter(
    onImport: () -> Unit,
    onOpenPlayground: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "保存在当前仓库 .fuan/skills/，随 S3/OSS 云同步多端流转。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onImport,
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = "导入技能" },
        ) { Text("导入技能", maxLines = 1) }
        Button(
            onClick = onOpenPlayground,
            size = ButtonDefaults.Small,
            colors = ButtonDefaults.buttonColors(
                containerColor = FuanColors.PrimaryActionFill,
                contentColor = FuanColors.OnPrimaryAction,
            ),
            modifier = Modifier
                .vibrantEffect(Vibrant.None)
                .semantics { contentDescription = "打开技能实验室" },
        ) { Text("打开技能实验室", maxLines = 1) }
    }
}

@Composable
internal fun DeleteSkillDialog(
    skill: SpatialSkill,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除技能？") },
        content = { Text("将从本仓库 .fuan/skills/ 移除「${skill.name}」（此操作不会放入笔记回收站）。") },
        buttons = {
            DialogButtonRow {
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = onConfirm, modifier = Modifier.weight(1f)) {
                    Text("删除", color = PicoTheme.colorScheme.error)
                }
            }
        },
    )
}

@Composable
private fun SkillTagChip(label: String, isAccent: Boolean) {
    val bg = if (isAccent) FuanColors.AiAccentLight.copy(alpha = 0.12f) else PicoTheme.colorScheme.fillTertiary
    val fg = if (isAccent) FuanColors.AiAccentLight else PicoTheme.colorScheme.labelSecondary
    Box(
        Modifier
            .clip(CircleShape)
            .background(bg, CircleShape)
            .then(if (isAccent) Modifier.vibrantEffect(Vibrant.None) else Modifier)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(label, style = PicoTheme.typography.labelSmall, color = fg, fontWeight = FontWeight.Medium)
    }
}

internal fun openPlaygroundFromOutside(
    navigator: com.pico.spatial.ui.platform.containers.SpatialNavigator,
    skill: SpatialSkill? = null,
    copyMode: Boolean = false,
) {
    when {
        skill == null -> SkillPlaygroundCoordinator.prepareNew()
        copyMode -> SkillPlaygroundCoordinator.prepareCopyOf(skill)
        else -> SkillPlaygroundCoordinator.prepareEdit(skill)
    }
    Fuan.openSkillPlayground(navigator)
}
