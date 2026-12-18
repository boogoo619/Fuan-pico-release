package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.NoteAiResult
import com.fuan.notes.core.ai.NoteDraft
import com.fuan.notes.core.ai.SkillScene
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.WritePreview
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.ai.SkillPlaygroundCoordinator
import com.fuan.notes.ui.canvas.CanvasAiController
import com.fuan.notes.ui.canvas.stripTitle
import com.fuan.notes.ui.note.NoteAiController
import com.fuan.notes.ui.note.NoteAiInspectorItem
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.skills.openPlaygroundFromOutside
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Article
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator

/**
 * 纯展示右侧独立 `Subwindow`（及窄窗/并排对照降级浮层）统一外壳：
 * 绝不画聊天气泡、绝不内嵌聊天输入框，严格遵循 `WindowChromePalette` 三主题。
 */
@Composable
private fun AiInspectorShell(
    title: String,
    subtitle: String?,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surfaceModifier = if (isSubwindow) {
        val bg = palette.sidebarSurface?.let { c ->
            Modifier.background(c).vibrantEffect(Vibrant.None)
        } ?: Modifier
        Modifier
            .fillMaxSize()
            .then(bg)
            .padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 16.dp)
    } else {
        val shape = RoundedCornerShape(22.dp)
        val bg = palette.popupSurface?.let { c ->
            Modifier
                .clip(shape)
                .background(c, shape)
                .border(1.dp, palette.popupBorder, shape)
                .vibrantEffect(Vibrant.None)
        } ?: Modifier
            .clip(shape)
            .background(Color.Transparent, shape)
            .backgroundMaterial(style = Material.Thick)
        bg.padding(20.dp)
    }

    Column(
        modifier.then(surfaceModifier),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = PicoTheme.typography.titleLarge,
                    color = palette.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        style = PicoTheme.typography.bodySmall,
                        color = palette.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            headerAction?.invoke()
            IconButton(
                onClick = onClose,
                size = IconButtonDefaults.iconButtonSize(44.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = palette.closeButtonFill,
                    contentColor = palette.primary,
                ),
                modifier = Modifier.semantics { contentDescription = "关闭 AI 面板" },
            ) {
                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
            }
        }
        HorizontalDivider(color = palette.divider)
        content()
    }
}

/** 笔记页右侧纯展示面板：承载问答/总结、找笔记候选、新建笔记预览，以及主动打开时的空白引导态。 */
@Composable
internal fun NoteAiInspectorContent(
    ai: NoteAiController,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    hasPhysicalKeyboard: Boolean,
    hasNoteImages: Boolean = false,
    onOpenPhotoIntent: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val repo = Fuan.repository
    val pendingNewNote = ai.pendingNewNote
    val selected = ai.selectedInspectorItem
    var showAllSkills by remember { mutableStateOf(false) }
    val noteSkills = remember(repo?.skills, repo?.settings?.disabledBuiltInSkills) {
        repo?.allSkillsFor(SkillScene.NOTE).orEmpty().filter { it.enabled }
    }
    val customNoteSkills = remember(noteSkills) { noteSkills.filter { !it.builtIn && it.pinned } }
    val extraNoteSkills = remember(noteSkills) { noteSkills.filter { !it.builtIn && !it.pinned } }

    val subtitle = when {
        pendingNewNote != null -> "新建笔记预览"
        ai.inspectorItems.isNotEmpty() -> "本篇会话 · 保留最近 ${ai.inspectorItems.size} 轮"
        else -> null
    }

    AiInspectorShell(
        title = if (pendingNewNote != null) "新建笔记" else "AI 助手",
        subtitle = subtitle,
        palette = palette,
        isSubwindow = isSubwindow,
        onClose = onClose,
        modifier = modifier,
        headerAction = if (pendingNewNote == null) {
            {
                OpenPlaygroundMiniButton(palette = palette) {
                    openPlaygroundFromOutside(navigator)
                }
            }
        } else null,
    ) {
        if (pendingNewNote != null) {
            NewNotePreviewBody(
                draft = pendingNewNote,
                creating = ai.creatingNewNote,
                discardLabel = "放弃",
                palette = palette,
                onDiscard = { if (!ai.creatingNewNote) ai.discardNewNote() },
                onCreate = { if (!ai.creatingNewNote) ai.confirmCreateNote() },
            )
            return@AiInspectorShell
        }

        if (ai.inspectorItems.isEmpty()) {
            val emptyScroll = rememberScrollState()
            Box(Modifier.weight(1f, fill = isSubwindow).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(emptyScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(FuanIcons.Sparkles, contentDescription = null, modifier = Modifier.size(18.dp).vibrantEffect(Vibrant.None), tint = palette.accentLink)
                        Text(
                            "围绕这篇笔记提问、查找关联内容，或直接让 AI 协助修改。",
                            style = PicoTheme.typography.bodyMedium,
                            color = palette.secondary,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    val ready = !ai.busy
                    AiQuickPromptChip("总结这篇笔记的要点", enabled = ready, palette = palette) {
                        ai.runText(context, "总结这篇笔记的要点")
                    }
                    AiQuickPromptChip("提炼待办与关键结论", enabled = ready, palette = palette) {
                        ai.runText(context, "提炼这篇笔记中的待办事项和关键结论")
                    }
                    AiQuickPromptChip("查找相关的其他笔记", enabled = ready, palette = palette) {
                        ai.runText(context, "查找和这篇笔记主题相关的其他笔记")
                    }
                    if (hasNoteImages && onOpenPhotoIntent != null) {
                        AiQuickPromptChip("AI 读图整理本文照片", enabled = ready, palette = palette) {
                            onOpenPhotoIntent()
                        }
                    }
                    if (customNoteSkills.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("快捷技能", style = PicoTheme.typography.labelMedium, color = palette.tertiary)
                        val visibleCustom = if (showAllSkills) customNoteSkills + extraNoteSkills else customNoteSkills.take(4)
                        visibleCustom.forEach { sk ->
                            AiQuickPromptChip(
                                text = "★ ${sk.name}",
                                enabled = ready,
                                palette = palette,
                                isCustomSkill = true,
                            ) {
                                ai.launchSkill(context, sk)
                            }
                        }
                        if (!showAllSkills && (customNoteSkills.size > 4 || extraNoteSkills.isNotEmpty())) {
                            Text(
                                "展开全部 (${customNoteSkills.size + extraNoteSkills.size}) ▾",
                                style = PicoTheme.typography.labelMedium,
                                color = palette.accentLink,
                                modifier = Modifier
                                    .vibrantEffect(Vibrant.None)
                                    .clickable { showAllSkills = true }
                                    .padding(vertical = 4.dp),
                            )
                        }
                    }
                    if (ai.busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(FuanColors.aiAccent(palette.isDark)).vibrantEffect(Vibrant.None))
                            Text("正在思考…", style = PicoTheme.typography.bodySmall, color = palette.tertiary)
                        }
                    }
                }
                ScrollIndicator(state = emptyScroll, orientation = Orientation.Vertical)
            }
            AiEmptyFooterHint(hasPhysicalKeyboard = hasPhysicalKeyboard, palette = palette)
            return@AiInspectorShell
        }

        if (ai.inspectorItems.size > 1) {
            val pillListState = rememberLazyListState()
            val selectedIndex = ai.inspectorItems.indexOfFirst { it.id == selected?.id }
            LaunchedEffect(selected?.id, ai.inspectorItems.size) {
                if (selectedIndex >= 0) {
                    val info = pillListState.layoutInfo
                    val visible = info.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
                    val fullyVisible = visible != null &&
                        visible.offset >= info.viewportStartOffset &&
                        visible.offset + visible.size <= info.viewportEndOffset
                    if (!fullyVisible) {
                        pillListState.animateScrollToItem(selectedIndex)
                    }
                }
            }
            LazyRow(
                state = pillListState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(ai.inspectorItems, key = { _, item -> item.id }) { idx, item ->
                    val active = item.id == selected?.id
                    val bg = if (active) palette.activePillFill else palette.controlFill
                    val fg = if (active) palette.activePillContent else palette.secondary
                    Box(
                        Modifier
                            .heightIn(min = 38.dp)
                            .clip(CircleShape)
                            .background(bg, CircleShape)
                            .spatialHoverEffect()
                            .clickable { ai.selectedInspectorId = item.id }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${idx + 1}. ${item.utterance}",
                            style = PicoTheme.typography.labelMedium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(120.dp),
                        )
                    }
                }
            }
        }

        val bodyScrollState = rememberScrollState()
        LaunchedEffect(selected?.id) {
            bodyScrollState.scrollTo(0)
        }
        Box(Modifier.weight(1f, fill = isSubwindow).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(bodyScrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val lastRun = ai.lastSuccessfulRun
                if (lastRun != null) {
                    SaveAsSkillHeaderStrip(palette = palette) {
                        SkillPlaygroundCoordinator.prepareCapture(
                            scene = SkillScene.NOTE,
                            utterance = lastRun.utterance,
                            usedTools = lastRun.usedTools,
                            outcomeSnippet = lastRun.summary,
                        )
                        Fuan.openSkillPlayground(navigator)
                    }
                }
                if (selected != null) {
                    InspectorResultBody(selected, ai, palette)
                }
            }
            ScrollIndicator(state = bodyScrollState, orientation = Orientation.Vertical)
        }

        HorizontalDivider(color = palette.divider)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(FuanColors.aiAccent(palette.isDark)).vibrantEffect(Vibrant.None))
            Text(
                if (hasPhysicalKeyboard) "点按底栏麦克风追问 · Ctrl+J 或长按键入" else "点按底栏麦克风继续追问",
                style = PicoTheme.typography.bodySmall,
                color = palette.tertiary,
            )
        }
    }
}

@Composable
private fun InspectorResultBody(
    item: NoteAiInspectorItem,
    ai: NoteAiController,
    palette: WindowChromePalette,
) {
    when (val answer = item.result) {
        is NoteAiResult.Answer -> {
            if (!answer.scope.isNullOrBlank()) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(palette.controlFill, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(answer.scope, style = PicoTheme.typography.labelMedium, color = palette.secondary)
                }
            }
            Text(
                answer.conclusion,
                style = PicoTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.primary,
            )
            if (answer.points.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    answer.points.forEachIndexed { i, point ->
                        Text(
                            "${i + 1}. $point",
                            style = PicoTheme.typography.bodySmall,
                            color = palette.primary,
                        )
                    }
                }
            }
            if (answer.citations.isNotEmpty()) {
                Text("出处定位", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    answer.citations.forEach { citation ->
                        val title = VaultPaths.title(citation.path)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.cardFill, RoundedCornerShape(14.dp))
                                .spatialHoverEffect()
                                .clickable { ai.openCitation(citation) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(PicoIcons.Outlined.Article, null, Modifier.size(18.dp), tint = palette.accentLink)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(title, style = PicoTheme.typography.labelLarge, color = palette.accentLink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(citation.quote, maxLines = 2, overflow = TextOverflow.Ellipsis, style = PicoTheme.typography.bodySmall, color = palette.secondary)
                            }
                            Icon(FuanIcons.ChevronRight, null, Modifier.size(16.dp), tint = palette.tertiary)
                        }
                    }
                }
            }
        }
        is NoteAiResult.Search -> {
            Text(
                "检索：${answer.query}",
                style = PicoTheme.typography.bodySmall,
                color = palette.secondary,
            )
            if (answer.candidates.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("没有找到「${answer.query}」", style = PicoTheme.typography.bodyMedium, color = palette.primary)
                    Text("可以换一组关键词或加上标签/文件夹条件重试", style = PicoTheme.typography.bodySmall, color = palette.secondary)
                }
            } else {
                answer.candidates.forEachIndexed { i, candidate ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.cardFill, RoundedCornerShape(14.dp))
                            .spatialHoverEffect()
                            .clickable { ai.openCandidate(candidate) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(palette.controlFill, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${i + 1}", style = PicoTheme.typography.labelMedium, color = palette.primary)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(VaultPaths.title(candidate.path), style = PicoTheme.typography.titleSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (candidate.showFolder) {
                                Text(VaultPaths.parent(candidate.path).ifEmpty { "根目录" }, style = PicoTheme.typography.bodySmall, color = palette.tertiary, maxLines = 1)
                            }
                            if (candidate.snippet.isNotEmpty()) {
                                Text(candidate.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis, style = PicoTheme.typography.bodySmall, color = palette.secondary)
                            }
                        }
                    }
                }
            }
        }
        else -> Unit
    }
}

/** 无限画布右侧面板：空白引导态 + C4 新建笔记预览 & 批量去标签确认。 */
@Composable
internal fun CanvasAiInspectorContent(
    ai: CanvasAiController,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    hasPhysicalKeyboard: Boolean,
    hasCanvasImages: Boolean = false,
    onOpenPhotoIntent: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navigator = LocalSpatialNavigator.current
    val repo = Fuan.repository
    val confirm = ai.confirmRequest
    var showAllCanvasSkills by remember { mutableStateOf(false) }
    val canvasSkills = remember(repo?.skills, repo?.settings?.disabledBuiltInSkills) {
        repo?.allSkillsFor(SkillScene.CANVAS).orEmpty().filter { it.enabled }
    }
    val customCanvasSkills = remember(canvasSkills) { canvasSkills.filter { !it.builtIn && it.pinned } }
    val extraCanvasSkills = remember(canvasSkills) { canvasSkills.filter { !it.builtIn && !it.pinned } }

    if (confirm == null) {
        AiInspectorShell(
            title = "AI 助手",
            subtitle = null,
            palette = palette,
            isSubwindow = isSubwindow,
            onClose = onClose,
            modifier = modifier,
            headerAction = {
                OpenPlaygroundMiniButton(palette = palette) {
                    openPlaygroundFromOutside(navigator)
                }
            },
        ) {
            val hasContent = ai.hasCanvasContent
            Column(
                Modifier.weight(1f, fill = isSubwindow).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ai.lastSuccessfulRun?.let { lastRun ->
                    SaveAsSkillHeaderStrip(palette = palette) {
                        SkillPlaygroundCoordinator.prepareCapture(
                            scene = SkillScene.CANVAS,
                            utterance = lastRun.utterance,
                            usedTools = lastRun.usedTools,
                            outcomeSnippet = lastRun.summary,
                        )
                        Fuan.openSkillPlayground(navigator)
                    }
                }
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(FuanIcons.Sparkles, contentDescription = null, modifier = Modifier.size(18.dp), tint = palette.accentLink)
                    Text(
                        "自动整理画布分组、找笔记加入画布，或将内容汇总成新笔记。",
                        style = PicoTheme.typography.bodyMedium,
                        color = palette.secondary,
                    )
                }
                Spacer(Modifier.height(2.dp))
                AiQuickPromptChip(
                    "按主题分类整理画布",
                    enabled = hasContent && !ai.isBusy,
                    palette = palette,
                ) {
                    ai.inspectorOpen = false
                    ai.runText("按主题把画布里的内容分类整理")
                }
                AiQuickPromptChip(
                    "将当前内容汇总写成笔记",
                    enabled = hasContent && !ai.isBusy,
                    palette = palette,
                ) {
                    ai.runText("把当前画布的内容汇总写成一篇笔记")
                }
                AiQuickPromptChip(
                    if (hasContent) "查找相关笔记加入画布" else "把最近的笔记加入画布",
                    enabled = !ai.isBusy,
                    palette = palette,
                ) {
                    ai.inspectorOpen = false
                    ai.runText(if (hasContent) "查找和当前画布主题相关的笔记加入画布" else "把最近修改的几篇笔记加入画布")
                }
                if (hasCanvasImages && onOpenPhotoIntent != null) {
                    AiQuickPromptChip(
                        "AI 读图整理画布图片",
                        enabled = !ai.isBusy,
                        palette = palette,
                    ) {
                        ai.inspectorOpen = false
                        onOpenPhotoIntent()
                    }
                }
                if (customCanvasSkills.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("快捷技能", style = PicoTheme.typography.labelMedium, color = palette.tertiary)
                    val visibleCustom = if (showAllCanvasSkills) customCanvasSkills + extraCanvasSkills else customCanvasSkills.take(4)
                    visibleCustom.forEach { sk ->
                        AiQuickPromptChip(
                            text = "★ ${sk.name}",
                            enabled = !ai.isBusy,
                            palette = palette,
                            isCustomSkill = true,
                        ) {
                            ai.inspectorOpen = false
                            ai.launchSkill(sk)
                        }
                    }
                    if (!showAllCanvasSkills && (customCanvasSkills.size > 4 || extraCanvasSkills.isNotEmpty())) {
                        Text(
                            "展开全部 (${customCanvasSkills.size + extraCanvasSkills.size}) ▾",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.accentLink,
                            modifier = Modifier
                                .vibrantEffect(Vibrant.None)
                                .clickable { showAllCanvasSkills = true }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
                if (ai.isBusy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(FuanColors.aiAccent(palette.isDark)).vibrantEffect(Vibrant.None))
                        Text("正在处理…", style = PicoTheme.typography.bodySmall, color = palette.tertiary)
                    }
                }
            }
            AiEmptyFooterHint(hasPhysicalKeyboard = hasPhysicalKeyboard, palette = palette)
        }
        return
    }
    val (preview, _) = confirm
    when (preview) {
        is WritePreview.NewNote -> {
            AiInspectorShell(
                title = "新建笔记预览",
                subtitle = "确认后写入仓库并在来源旁落卡",
                palette = palette,
                isSubwindow = isSubwindow,
                onClose = onClose,
                modifier = modifier,
            ) {
                NewNotePreviewBody(
                    draft = preview.draft,
                    creating = false,
                    discardLabel = "取消",
                    palette = palette,
                    onDiscard = { ai.answerConfirm(false) },
                    onCreate = { ai.answerConfirm(true) },
                )
            }
        }
        is WritePreview.Tags -> {
            val tags = preview.change
            AiInspectorShell(
                title = "改 ${tags.paths.size} 篇笔记标签",
                subtitle = "请确认标签移除改动",
                palette = palette,
                isSubwindow = isSubwindow,
                onClose = onClose,
                modifier = modifier,
            ) {
                Column(
                    Modifier.weight(1f, fill = isSubwindow).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (tags.add.isNotEmpty()) {
                        Text("拟加上", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.add.forEach { t ->
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(FuanColors.aiTint(palette.isDark), CircleShape)
                                        .border(1.dp, FuanColors.aiBorder(palette.isDark), CircleShape)
                                        .vibrantEffect(Vibrant.None)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("+ #$t", style = PicoTheme.typography.labelMedium, color = FuanColors.aiTagText(palette.isDark))
                                }
                            }
                        }
                    }
                    if (tags.remove.isNotEmpty()) {
                        Text("拟去掉", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.remove.forEach { t ->
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(FuanColors.dangerTint(palette.isDark), CircleShape)
                                        .border(1.dp, FuanColors.dangerBorder(palette.isDark), CircleShape)
                                        .vibrantEffect(Vibrant.None)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        "#$t",
                                        style = PicoTheme.typography.labelMedium.copy(textDecoration = TextDecoration.LineThrough),
                                        color = FuanColors.dangerText(palette.isDark),
                                    )
                                }
                            }
                        }
                    }
                    Text("涉及笔记", style = PicoTheme.typography.labelLarge, color = palette.secondary)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.cardFill, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tags.paths.forEach { p ->
                            Text("• ${VaultPaths.title(p)}", style = PicoTheme.typography.bodySmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(color = palette.divider)
                InspectorConfirmButtons(
                    discardLabel = "取消",
                    confirmLabel = "确认",
                    confirmEnabled = true,
                    palette = palette,
                    onDiscard = { ai.answerConfirm(false) },
                    onConfirm = { ai.answerConfirm(true) },
                )
            }
        }
    }
}

@Composable
internal fun ColumnScope.NewNotePreviewBody(
    draft: NoteDraft,
    creating: Boolean,
    discardLabel: String,
    palette: WindowChromePalette,
    onDiscard: () -> Unit,
    onCreate: () -> Unit,
    confirmLabel: String = "创建",
    contentSemanticsLabel: String = "笔记正文",
    secondaryAction: Pair<String, () -> Unit>? = null,
) {
    val folder = VaultPaths.parent(draft.path)
    val location = "存放位置：" + (folder.ifEmpty { "仓库根目录" }) + " / " + draft.path.substringAfterLast('/')
    Text(
        draft.title,
        style = PicoTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = palette.primary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        location,
        style = PicoTheme.typography.bodySmall,
        color = palette.tertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Column(
        Modifier
            .weight(1f, fill = false)
            .heightIn(min = 120.dp, max = 460.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.cardFill, RoundedCornerShape(14.dp))
            .verticalScroll(rememberScrollState())
            .padding(14.dp)
            .semantics { contentDescription = contentSemanticsLabel },
    ) {
        Text(
            stripTitle(draft.content).trimEnd(),
            style = PicoTheme.typography.bodySmall,
            color = palette.primary,
        )
    }
    HorizontalDivider(color = palette.divider)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onDiscard,
            enabled = !creating,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.controlFill,
                contentColor = palette.primary,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).semantics { contentDescription = discardLabel },
        ) {
            Text(discardLabel, maxLines = 1)
        }
        if (secondaryAction != null) {
            val (secLabel, secClick) = secondaryAction
            Button(
                onClick = secClick,
                enabled = !creating,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.controlFill,
                    contentColor = palette.primary,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.semantics { contentDescription = secLabel },
            ) {
                Text(secLabel, maxLines = 1)
            }
        }
        Button(
            onClick = onCreate,
            enabled = !creating,
            colors = ButtonDefaults.buttonColors(
                containerColor = FuanColors.PrimaryActionFill,
                contentColor = FuanColors.OnPrimaryAction,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .weight(1f)
                .then(if (!creating) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                .semantics { contentDescription = confirmLabel },
        ) {
            Text(if (creating) "创建中…" else confirmLabel, maxLines = 1)
        }
    }
}

@Composable
private fun AiQuickPromptChip(
    text: String,
    enabled: Boolean,
    palette: WindowChromePalette,
    isCustomSkill: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (isCustomSkill) FuanColors.aiTint(palette.isDark) else palette.cardFill
    val borderMod = if (isCustomSkill) {
        Modifier.border(1.dp, FuanColors.aiBorder(palette.isDark), RoundedCornerShape(14.dp)).vibrantEffect(Vibrant.None)
    } else {
        Modifier
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg, RoundedCornerShape(14.dp))
            .then(borderMod)
            .then(if (enabled) Modifier.spatialHoverEffect().clickable(onClick = onClick) else Modifier.alpha(0.45f))
            .semantics { contentDescription = text }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text,
            style = PicoTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = when {
                !enabled -> palette.disabled
                isCustomSkill -> FuanColors.aiAccent(palette.isDark)
                else -> palette.primary
            },
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            FuanIcons.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (enabled) palette.tertiary else palette.disabled,
        )
    }
}

@Composable
private fun OpenPlaygroundMiniButton(
    palette: WindowChromePalette,
    onClick: () -> Unit,
) {
    val aiColor = FuanColors.aiAccent(palette.isDark)
    Box(
        Modifier
            .clip(CircleShape)
            .background(FuanColors.aiTint(palette.isDark), CircleShape)
            .border(1.dp, FuanColors.aiBorder(palette.isDark), CircleShape)
            .vibrantEffect(Vibrant.None)
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = "打开技能实验室" },
    ) {
        Text("＋ 实验室", style = PicoTheme.typography.labelMedium, color = aiColor, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SaveAsSkillHeaderStrip(
    palette: WindowChromePalette,
    onClick: () -> Unit,
) {
    val aiColor = FuanColors.aiAccent(palette.isDark)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(FuanColors.aiTint(palette.isDark), RoundedCornerShape(12.dp))
            .border(1.dp, FuanColors.aiBorder(palette.isDark), RoundedCornerShape(12.dp))
            .vibrantEffect(Vibrant.None)
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { contentDescription = "存为技能" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("✨ 刚跑出不错的效果？", style = PicoTheme.typography.bodySmall, color = palette.primary)
        Text("存为技能 →", style = PicoTheme.typography.labelMedium, color = aiColor, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AiEmptyFooterHint(
    hasPhysicalKeyboard: Boolean,
    palette: WindowChromePalette,
) {
    HorizontalDivider(color = palette.divider)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("随时向 AI 发起指令", style = PicoTheme.typography.labelMedium, color = palette.tertiary)
        Text("• 点按底栏中央麦克风，直接语音提问", style = PicoTheme.typography.bodySmall, color = palette.secondary)
        if (hasPhysicalKeyboard) {
            Text("• 长按中央麦克风，或按 Ctrl+J 键入指令", style = PicoTheme.typography.bodySmall, color = palette.secondary)
        }
    }
}

@Composable
private fun InspectorConfirmButtons(
    discardLabel: String,
    confirmLabel: String,
    confirmEnabled: Boolean,
    palette: WindowChromePalette,
    onDiscard: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onDiscard,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.controlFill,
                contentColor = palette.primary,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).semantics { contentDescription = discardLabel },
        ) {
            Text(discardLabel)
        }
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = FuanColors.PrimaryActionFill,
                contentColor = FuanColors.OnPrimaryAction,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier
                .weight(1f)
                .then(if (confirmEnabled) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                .semantics { contentDescription = confirmLabel },
        ) {
            Text(confirmLabel)
        }
    }
}
