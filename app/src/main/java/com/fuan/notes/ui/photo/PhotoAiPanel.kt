package com.fuan.notes.ui.photo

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.ai.VoiceAgentRunner
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.NewNotePreviewBody
import com.fuan.notes.ui.common.PhotoIntentContext
import com.fuan.notes.ui.common.PhotoIntentInputRow
import com.fuan.notes.ui.common.PhotoQuickIntentChips
import com.fuan.notes.ui.common.photoQuickIntents
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.page.PhotoLightboxOrigin
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.platform.Material

@Composable
private fun PhotoAiShell(
    title: String,
    subtitle: String?,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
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
            IconButton(
                onClick = onClose,
                size = IconButtonDefaults.iconButtonSize(44.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = palette.closeButtonFill,
                    contentColor = palette.primary,
                ),
                modifier = Modifier.semantics { contentDescription = "关闭 AI 读图面板" },
            ) {
                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
            }
        }
        HorizontalDivider(color = palette.divider)
        content()
    }
}

/**
 * 灯箱与独立看图浮窗共用的「AI 读图」面板：
 * - 无缓存时不自动跑，停在意图区（语音三态 + 输入框 + 情境快捷芯片）；
 * - 保留单图多轮结果胶囊切换，追问不覆盖原解读；
 * - 支持「复制」「整理为新笔记」（走统一预览确认）及按上下文「插入文字到笔记 / 插入图文到笔记 / 生成画布便签」。
 */
@Composable
internal fun PhotoAiInspectorContent(
    ai: PhotoAiController,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    onClose: () -> Unit,
    onOpenAiSettings: () -> Unit,
    noteContainsCurrentImage: Boolean = false,
    onInsertToNote: ((String) -> Unit)? = null,
    onInsertToCanvas: ((String) -> Unit)? = null,
    onOrganizeAsNewNote: ((PhotoAiTurn) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val fileName = ai.currentPath?.let(VaultPaths::fileName)
    val turns = ai.currentTurns
    val currentTurn = ai.currentTurn
    val quickIntents = remember(ai.currentIntentContext, ai.currentPreferDocument) {
        photoQuickIntents(ai.currentIntentContext, ai.currentPreferDocument)
    }

    PhotoAiShell(
        title = "AI 读图",
        subtitle = fileName,
        palette = palette,
        isSubwindow = isSubwindow,
        onClose = onClose,
        modifier = modifier,
    ) {
        PhotoIntentInputRow(
            value = ai.questionInput,
            onValueChange = { ai.questionInput = it },
            voiceState = ai.voiceState,
            voiceEndMode = ai.currentVoiceEndMode(),
            busy = ai.loading,
            placeholder = when (ai.currentOrigin) {
                PhotoLightboxOrigin.NOTE -> if (ai.isStandaloneWindow) "说或写下想提取或提问的内容…" else "说或写下要求（可直接修改当前笔记）…"
                PhotoLightboxOrigin.CANVAS -> if (ai.isStandaloneWindow) "说或写下想提取或提问的内容…" else "说或写下要求（可直接修改当前画布）…"
                PhotoLightboxOrigin.LIBRARY -> "说或写下想看什么或提取什么…"
            },
            palette = palette,
            onVoicePress = { ai.toggleVoice() },
            onSubmit = { ai.submitCustomIntent() },
        )

        PhotoQuickIntentChips(
            intents = quickIntents,
            enabled = !ai.loading && ai.voiceState == VoiceAgentRunner.State.IDLE,
            palette = palette,
            onSelect = { intent -> ai.submitQuickIntent(intent) },
        )

        if (turns.size > 1) {
            val listState = rememberLazyListState()
            val selectedIndex = turns.indexOfFirst { it.id == currentTurn?.id }
            LaunchedEffect(currentTurn?.id, turns.size) {
                if (selectedIndex >= 0) {
                    listState.animateScrollToItem(selectedIndex)
                }
            }
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(turns, key = { _, item -> item.id }) { idx, item ->
                    val active = item.id == currentTurn?.id
                    val bg = if (active) palette.activePillFill else palette.controlFill
                    val fg = if (active) palette.activePillContent else palette.secondary
                    Box(
                        Modifier
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(bg, CircleShape)
                            .spatialHoverEffect()
                            .clickable { ai.selectTurn(item.id) }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${idx + 1}. ${item.label}",
                            style = PicoTheme.typography.labelMedium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(108.dp),
                        )
                    }
                }
            }
        }

        when {
            ai.missingVisionConfig -> {
                Column(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "尚未配置视觉模型",
                        style = PicoTheme.typography.titleSmall,
                        color = palette.primary,
                    )
                    Text(
                        "配置通义千问 qwen3.5-omni-plus 或开启「复用主大模型」后，即可直接识别图片文字与画面要点。",
                        style = PicoTheme.typography.bodySmall,
                        color = palette.secondary,
                    )
                    Button(
                        onClick = onOpenAiSettings,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = FuanColors.PrimaryActionFill,
                            contentColor = FuanColors.OnPrimaryAction,
                        ),
                        modifier = Modifier
                            .vibrantEffect(Vibrant.None)
                            .semantics { contentDescription = "前往设置 AI 服务" },
                    ) {
                        Text("前往设置 → AI 服务")
                    }
                }
            }

            ai.loading -> {
                Box(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .heightIn(min = 140.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp))
                        Text(
                            ai.loadingMessage,
                            style = PicoTheme.typography.bodySmall,
                            color = palette.secondary,
                        )
                    }
                }
            }

            ai.errorMessage != null -> {
                Column(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        ai.errorMessage.orEmpty(),
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.error,
                    )
                    Button(
                        onClick = { ai.refreshCurrent() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.controlFill,
                            contentColor = palette.primary,
                        ),
                        modifier = Modifier.semantics { contentDescription = "重试读图" },
                    ) {
                        Text("重试")
                    }
                }
            }

            currentTurn != null -> {
                val vr = currentTurn.visionResult
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (vr != null) {
                        val cacheLabel = if (vr.cached) "命中缓存" else "原图精读"
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(palette.controlFill, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(cacheLabel, style = PicoTheme.typography.labelMedium, color = palette.secondary)
                        }
                        if (vr.sceneType.isNotBlank()) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(palette.cardFill, CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(vr.sceneType, style = PicoTheme.typography.labelMedium, color = palette.tertiary)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { ai.refreshCurrent() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.controlFill,
                            contentColor = palette.secondary,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.semantics { contentDescription = "重新识别" },
                    ) {
                        Text("重新识别", style = PicoTheme.typography.labelMedium)
                    }
                }

                val resultScroll = rememberScrollState()
                Box(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .heightIn(min = 100.dp, max = if (isSubwindow) 1000.dp else 320.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp)),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(resultScroll)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!currentTurn.question.isNullOrBlank()) {
                            Text(
                                "要求：${currentTurn.question}",
                                style = PicoTheme.typography.labelMedium,
                                color = palette.accentLink,
                            )
                        }
                        val displayText = currentTurn.displayText()
                        Text(
                            displayText.ifBlank { "未识别出有效文字或画面信息" },
                            style = PicoTheme.typography.bodySmall,
                            color = palette.primary,
                        )
                    }
                    ScrollIndicator(state = resultScroll, orientation = Orientation.Vertical)
                }

                ai.statusToast?.let { toast ->
                    Text(
                        toast,
                        style = PicoTheme.typography.bodySmall,
                        color = palette.accentLink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                HorizontalDivider(color = palette.divider)

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { ai.copyResult() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.controlFill,
                            contentColor = palette.primary,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.semantics { contentDescription = "复制读图结果" },
                    ) {
                        Text("复制")
                    }
                    if (onOrganizeAsNewNote != null) {
                        Button(
                            onClick = { onOrganizeAsNewNote(currentTurn) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FuanColors.PrimaryActionFill,
                                contentColor = FuanColors.OnPrimaryAction,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .vibrantEffect(Vibrant.None)
                                .semantics { contentDescription = "整理为新笔记" },
                        ) {
                            Text("整理为新笔记")
                        }
                    }
                    if (onInsertToNote != null) {
                        val noteBtnLabel = if (noteContainsCurrentImage) "插入文字到笔记" else "插入图文到笔记"
                        Button(
                            onClick = {
                                ai.buildMarkdownForNoteInsert(noteContainsCurrentImage)?.let(onInsertToNote)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.controlFill,
                                contentColor = palette.primary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.semantics { contentDescription = noteBtnLabel },
                        ) {
                            Text(noteBtnLabel)
                        }
                    }
                    if (onInsertToCanvas != null) {
                        Button(
                            onClick = { ai.buildTextForCanvasSticky()?.let(onInsertToCanvas) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.controlFill,
                                contentColor = palette.primary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.semantics { contentDescription = "生成画布便签" },
                        ) {
                            Text("生成画布便签")
                        }
                    }
                }
            }

            else -> {
                Column(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        when (ai.currentOrigin) {
                            PhotoLightboxOrigin.NOTE -> if (ai.isStandaloneWindow) {
                                "说出或输入你想从照片里提取或分析的内容，也可以直接点上方快捷操作。"
                            } else {
                                "说出或输入你想从照片里提取或整理的内容——可以直接修改当前笔记，也可以只在这里看结果。"
                            }
                            PhotoLightboxOrigin.CANVAS -> if (ai.isStandaloneWindow) {
                                "说出或输入你想从照片里提取或分析的内容，也可以直接点上方快捷操作。"
                            } else {
                                "说出或输入你想从照片里提取或整理的内容——可以直接拆到画布或分类，也可以只在这里看结果。"
                            }
                            PhotoLightboxOrigin.LIBRARY -> "说出或输入你想从照片里提取或分析的内容，也可以直接点上方快捷操作。"
                        },
                        style = PicoTheme.typography.bodySmall,
                        color = palette.secondary,
                    )
                }
                ai.statusToast?.let { toast ->
                    Text(
                        toast,
                        style = PicoTheme.typography.bodySmall,
                        color = palette.accentLink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 起始页/灯箱共用的「AI 读图 → 新建笔记预览」右侧面板：
 * 复用 [NewNotePreviewBody]，并支持在预览阶段点击「调整要求」回改意图重新生成。
 */
@Composable
internal fun StartPagePhotoAiPanel(
    controller: StartPagePhotoAiController,
    palette: WindowChromePalette,
    isSubwindow: Boolean,
    onClose: () -> Unit,
    onOpenedNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = controller.pendingDraft
    PhotoAiShell(
        title = when {
            controller.adjustIntentMode -> "调整整理要求"
            draft != null -> "新建笔记预览"
            else -> "AI 读图"
        },
        subtitle = when {
            controller.adjustIntentMode -> "修改要求后将重新整理笔记预览"
            draft != null -> "确认后写入仓库并立即打开"
            else -> "正在结合你的要求读取空间照片"
        },
        palette = palette,
        isSubwindow = isSubwindow,
        onClose = onClose,
        modifier = modifier,
    ) {
        when {
            controller.adjustIntentMode -> {
                val quickIntents = remember(controller.preferDocument) {
                    photoQuickIntents(PhotoIntentContext.START_PAGE, controller.preferDocument)
                }
                Column(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PhotoIntentInputRow(
                        value = controller.intentInput,
                        onValueChange = { controller.intentInput = it },
                        voiceState = controller.voiceState,
                        voiceEndMode = controller.currentVoiceEndMode(),
                        busy = false,
                        placeholder = "说或写下你希望如何整理这些照片…",
                        palette = palette,
                        onVoicePress = { controller.toggleVoice() },
                        onSubmit = { controller.submitAdjustedIntent() },
                        allowEmptySubmit = true,
                    )
                    PhotoQuickIntentChips(
                        intents = quickIntents,
                        enabled = controller.voiceState == VoiceAgentRunner.State.IDLE,
                        palette = palette,
                        onSelect = { intent -> controller.submitAdjustedIntent(intent.prompt) },
                    )
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = palette.divider)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { controller.cancelAdjustIntent() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.controlFill,
                                contentColor = palette.primary,
                            ),
                            modifier = Modifier.weight(1f).semantics { contentDescription = "返回预览" },
                        ) { Text("返回预览") }
                        Button(
                            onClick = { controller.submitAdjustedIntent() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FuanColors.PrimaryActionFill,
                                contentColor = FuanColors.OnPrimaryAction,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .vibrantEffect(Vibrant.None)
                                .semantics { contentDescription = "重新整理" },
                        ) { Text("重新整理") }
                    }
                }
            }

            controller.busy -> {
                Box(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .heightIn(min = 160.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Text(
                            controller.progressText ?: "正在整理…",
                            style = PicoTheme.typography.bodySmall,
                            color = palette.secondary,
                        )
                    }
                }
            }

            controller.errorMessage != null -> {
                Column(
                    Modifier
                        .weight(1f, fill = isSubwindow)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardFill, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        controller.errorMessage.orEmpty(),
                        style = PicoTheme.typography.bodySmall,
                        color = PicoTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onClose,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.controlFill,
                                contentColor = palette.primary,
                            ),
                        ) { Text("关闭") }
                        Button(
                            onClick = { controller.enterAdjustIntent() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.controlFill,
                                contentColor = palette.primary,
                            ),
                        ) { Text("调整要求") }
                        Button(
                            onClick = { controller.retry() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FuanColors.PrimaryActionFill,
                                contentColor = FuanColors.OnPrimaryAction,
                            ),
                            modifier = Modifier
                                .vibrantEffect(Vibrant.None)
                                .semantics { contentDescription = "重试" },
                        ) { Text("重试") }
                    }
                }
            }

            draft != null -> {
                NewNotePreviewBody(
                    draft = draft,
                    creating = controller.creating,
                    discardLabel = "放弃",
                    palette = palette,
                    onDiscard = { controller.discard() },
                    onCreate = { controller.confirmCreate(onOpenedNote) },
                    confirmLabel = "创建并打开",
                    contentSemanticsLabel = "整理后笔记正文",
                    secondaryAction = "调整要求" to { controller.enterAdjustIntent() },
                )
            }
        }
    }
}
