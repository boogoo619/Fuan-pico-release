package com.fuan.notes.ui.skills

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.OpenAiChatModel
import com.fuan.notes.core.ai.SkillAuthorModel
import com.fuan.notes.core.ai.SkillParseResult
import com.fuan.notes.core.ai.SkillPermissionLevel
import com.fuan.notes.core.ai.SkillPrivacyScanner
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.ai.SpatialSkillCodec
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.ui.canvas.PickerWindow
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 技能分享导出浮层：
 * 1. 自动扫描标题/正文是否命中当前仓库真实文件夹、笔记名或 `[[双链]]`；
 * 2. 提供「AI 一键脱敏」仅泛化外发副本，支持随时还原，绝不修改本地原版；
 * 3. 提供「导出 .md 文件」与「复制分享文本」。
 */
@Composable
internal fun SkillExportSheet(
    skill: SpatialSkill,
    repo: VaultRepository,
    palette: WindowChromePalette,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hits = remember(skill, repo.index) { SkillPrivacyScanner.scan(skill, repo.index) }

    var shareCopy by remember(skill) { mutableStateOf(skill) }
    var desensitized by remember(skill) { mutableStateOf(false) }
    var replacements by remember(skill) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val encodedText = remember(shareCopy) { SpatialSkillCodec.encode(shareCopy) }
    val scroll = rememberScrollState()

    Sheet(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(
                "分享导出 · ${skill.name}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        bottom = {
            DialogButtonRow {
                Button(
                    onClick = {
                        val slug = skill.id.ifBlank { SpatialSkillCodec.slugify(skill.name) }
                        PickerWindow.exportMarkdown(context, "$slug.md", encodedText) { ok, msg ->
                            onToast(msg)
                            if (ok) onDismiss()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "导出 md 文件" },
                ) {
                    Text("导出 .md 文件", maxLines = 1)
                }
                Button(
                    onClick = {
                        copyTextToClipboard(context, "浮案技能 ${shareCopy.name}", encodedText)
                        onToast(
                            if (desensitized || hits.isEmpty()) "已复制技能文本，可直接粘贴发给好友"
                            else "已复制技能文本（建议脱敏后再公开发布）",
                        )
                        onDismiss()
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FuanColors.PrimaryActionFill,
                        contentColor = FuanColors.OnPrimaryAction,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .vibrantEffect(Vibrant.None)
                        .semantics { contentDescription = "复制分享文本" },
                ) {
                    Text("复制分享文本", maxLines = 1)
                }
            }
        },
    ) {
        Column(
            Modifier.width(520.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (hits.isEmpty()) {
                PrivacyStatusBanner(
                    isOk = true,
                    title = "未发现私人目录或笔记名，可放心分享",
                    detail = "你的本地原版保持不变。",
                    palette = palette,
                    action = null,
                )
            } else if (!desensitized) {
                val previewHits = hits.take(3).joinToString("、") { "「${it.text}」" }
                PrivacyStatusBanner(
                    isOk = false,
                    title = "检测到 ${hits.size} 处本仓库私人信息",
                    detail = "命中 $previewHits${if (hits.size > 3) " 等" else ""}，建议脱敏后再外发。",
                    palette = palette,
                    action = {
                        Button(
                            onClick = {
                                AiServices.init(context)
                                val cfg = AiServices.config
                                if (!cfg.isConfigured(AiService.LLM)) {
                                    errorText = "尚未配置大模型，请前往设置 → AI 服务配置后使用一键脱敏"
                                    return@Button
                                }
                                CloudAiConsent.runWithConsent(context) {
                                    busy = true
                                    errorText = null
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                SkillAuthorModel(OpenAiChatModel(cfg)).desensitizeForShare(skill, hits)
                                            }
                                        }.onSuccess { res ->
                                            shareCopy = res.skill
                                            replacements = res.replacements
                                            desensitized = true
                                        }.onFailure { e ->
                                            if (e is CancellationException) throw e
                                            errorText = e.message ?: "脱敏失败，你也可以直接复制后手动微调"
                                        }
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy,
                            size = ButtonDefaults.Small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FuanColors.PrimaryActionFill,
                                contentColor = FuanColors.OnPrimaryAction,
                            ),
                            modifier = Modifier.vibrantEffect(Vibrant.None).semantics { contentDescription = "AI 一键脱敏" },
                        ) {
                            if (busy) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (busy) "脱敏中…" else "AI 一键脱敏", maxLines = 1)
                        }
                    },
                )
            } else {
                val repText = if (replacements.isNotEmpty()) {
                    "已泛化：" + replacements.take(3).joinToString("，") { "${it.first} → ${it.second}" }
                } else {
                    "私人词已泛化，你本地原版技能保持不变。"
                }
                PrivacyStatusBanner(
                    isOk = true,
                    title = "已完成副本脱敏",
                    detail = repText,
                    palette = palette,
                    action = {
                        Button(
                            onClick = {
                                shareCopy = skill
                                replacements = emptyList()
                                desensitized = false
                            },
                            size = ButtonDefaults.Small,
                            modifier = Modifier.semantics { contentDescription = "还原原文" },
                        ) {
                            Text("还原原文", maxLines = 1)
                        }
                    },
                )
            }

            errorText?.let {
                Text(
                    it,
                    style = PicoTheme.typography.bodySmall,
                    color = FuanColors.dangerText(palette.isDark),
                    modifier = Modifier.vibrantEffect(Vibrant.None),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("即将分享的 Markdown 单文件副本", style = PicoTheme.typography.labelMedium, color = palette.secondary)
                Text("本地原版不受影响", style = PicoTheme.typography.labelSmall, color = palette.tertiary)
            }

            val codeShape = RoundedCornerShape(14.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 260.dp)
                    .clip(codeShape)
                    .background(palette.controlFill, codeShape)
                    .border(1.dp, palette.divider, codeShape),
            ) {
                Box(Modifier.fillMaxWidth().verticalScroll(scroll).padding(14.dp)) {
                    Text(
                        encodedText,
                        style = PicoTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = palette.primary,
                    )
                }
                ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
            }
        }
    }
}

/**
 * 外部技能导入确认：
 * 支持「从剪贴板识别」与「从 .md 文件导入」，平实列出保存后可调用的工具、
 * 自动忽略的不支持字段、完整执行说明预览与重名冲突处理。
 */
@Composable
internal fun SkillImportSheet(
    repo: VaultRepository,
    palette: WindowChromePalette,
    onImported: (SpatialSkill) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceMode by remember { mutableStateOf(0) } // 0=剪贴板, 1=文件
    var parsed by remember { mutableStateOf<SkillParseResult?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var overwriteExisting by remember { mutableStateOf(false) }
    var showRawFrontmatter by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    fun tryParseClipboard() {
        val clipText = readClipboardText(context).orEmpty()
        if (clipText.isBlank()) {
            parsed = null
            statusMessage = "剪贴板为空，请先复制一段浮案技能 Markdown 文本"
            return
        }
        val res = SpatialSkillCodec.parse(clipText)
        parsed = res
        statusMessage = if (res == null) {
            "剪贴板中未识别到有效的浮案技能（需包含 --- 与 fuan-skill / scene 字段）"
        } else if (res.extractedFromChat) {
            "已从剪贴板自动剥离聊天上下文，提取出 1 份技能"
        } else {
            "已识别剪贴板中的技能文本"
        }
    }

    LaunchedEffect(Unit) {
        tryParseClipboard()
    }

    val currentParsed = parsed
    val hasNameConflict = remember(currentParsed, repo.skills) {
        currentParsed != null && repo.skills.any {
            it.id.equals(currentParsed.skill.id, ignoreCase = true) ||
                it.name.equals(currentParsed.skill.name, ignoreCase = true)
        }
    }

    val scroll = rememberScrollState()

    Sheet(
        onDismissRequest = { if (!importing) onDismiss() },
        title = { Text("导入外部技能", maxLines = 1) },
        bottom = {
            DialogButtonRow {
                Button(
                    onClick = onDismiss,
                    enabled = !importing,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "取消" },
                ) {
                    Text("取消", maxLines = 1)
                }
                Button(
                    onClick = {
                        val target = currentParsed?.skill ?: return@Button
                        importing = true
                        scope.launch {
                            val saved = repo.importSkill(target, overwrite = hasNameConflict && overwriteExisting)
                            importing = false
                            onImported(saved)
                        }
                    },
                    enabled = currentParsed != null && !importing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FuanColors.PrimaryActionFill,
                        contentColor = FuanColors.OnPrimaryAction,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .vibrantEffect(Vibrant.None)
                        .semantics { contentDescription = "导入到仓库" },
                ) {
                    Text(if (importing) "导入中…" else "导入到仓库", maxLines = 1)
                }
            }
        },
    ) {
        Column(
            Modifier.width(540.dp).heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SegmentControl(modifier = Modifier.fillMaxWidth()) {
                SegmentItem(
                    selected = sourceMode == 0,
                    onClick = {
                        sourceMode = 0
                        tryParseClipboard()
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "从剪贴板识别" },
                    title = { Text("从剪贴板识别") },
                )
                SegmentItem(
                    selected = sourceMode == 1,
                    onClick = {
                        sourceMode = 1
                        PickerWindow.openMarkdownImport(context) { uri ->
                            scope.launch {
                                val text = withContext(Dispatchers.IO) {
                                    runCatching {
                                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                                    }.getOrNull()
                                }.orEmpty()
                                val res = SpatialSkillCodec.parse(text)
                                parsed = res
                                statusMessage = if (res == null) {
                                    "所选文件不是有效的浮案技能 Markdown"
                                } else {
                                    "已读取文件并完成解析"
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "从 .md 文件导入" },
                    title = { Text("选择 .md 文件") },
                )
            }

            if (sourceMode == 0) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        statusMessage ?: "",
                        style = PicoTheme.typography.bodySmall,
                        color = if (currentParsed != null) FuanColors.success(palette.isDark) else palette.secondary,
                        modifier = Modifier.weight(1f).vibrantEffect(Vibrant.None),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { tryParseClipboard() },
                        size = ButtonDefaults.Small,
                    ) { Text("重新读取") }
                }
            } else if (!statusMessage.isNullOrBlank()) {
                Text(
                    statusMessage!!,
                    style = PicoTheme.typography.bodySmall,
                    color = if (currentParsed != null) FuanColors.success(palette.isDark) else palette.secondary,
                    modifier = Modifier.vibrantEffect(Vibrant.None),
                )
            }

            if (currentParsed == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.controlFill)
                        .padding(16.dp),
                ) {
                    Text(
                        "支持从聊天或网页复制整段技能 Markdown 文本，也支持直接选择本地 .md 文件。确认可用工具后再保存到当前仓库。",
                        style = PicoTheme.typography.bodyMedium,
                        color = palette.secondary,
                    )
                }
                return@Column
            }

            Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val skill = currentParsed.skill
                    val descriptors = skill.toolDescriptors
                    val readLabels = descriptors.filter { !it.isWrite }.map { it.label }
                    val writeLabels = descriptors.filter { it.isWrite }.map { it.label }

                    // 1. 代码级权限清单
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.cardFill)
                            .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("保存后，该技能将可以调用以下工具", style = PicoTheme.typography.labelLarge, color = palette.primary)
                            Text("场景：${skill.scene.label}", style = PicoTheme.typography.labelMedium, color = FuanColors.aiAccent(palette.isDark), modifier = Modifier.vibrantEffect(Vibrant.None))
                        }
                        if (readLabels.isNotEmpty()) {
                            PermissionLine(
                                badge = "只读",
                                isWrite = false,
                                text = readLabels.joinToString("、"),
                                palette = palette,
                            )
                        }
                        if (writeLabels.isNotEmpty()) {
                            PermissionLine(
                                badge = if (skill.permissionLevel == SkillPermissionLevel.CREATES_NOTE) "需确认" else "可撤销写",
                                isWrite = true,
                                text = writeLabels.joinToString("、"),
                                palette = palette,
                            )
                        }
                    }

                    // 2. 沙箱越权/降级警示
                    if (currentParsed.filteredTools.isNotEmpty() || currentParsed.downgradedToReadOnly) {
                        val warnColor = FuanColors.warning(palette.isDark)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(warnColor.copy(alpha = 0.12f))
                                .border(1.dp, warnColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .vibrantEffect(Vibrant.None)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (currentParsed.filteredTools.isNotEmpty()) {
                                Text(
                                    "已自动忽略不支持的工具：${currentParsed.filteredTools.joinToString("、")}",
                                    style = PicoTheme.typography.labelMedium,
                                    color = warnColor,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (currentParsed.downgradedToReadOnly) {
                                Text(
                                    "原文件中没有可用工具，已默认设为仅读取。",
                                    style = PicoTheme.typography.bodySmall,
                                    color = palette.primary,
                                )
                            }
                        }
                    }

                    // 3. 指令原文预览（无黑盒）
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("技能名：${skill.name}", style = PicoTheme.typography.titleSmall, color = palette.primary)
                        Text(
                            if (showRawFrontmatter) "查看执行指令" else "查看源码",
                            style = PicoTheme.typography.labelMedium,
                            color = palette.accentLink,
                            modifier = Modifier.vibrantEffect(Vibrant.None).clickable { showRawFrontmatter = !showRawFrontmatter },
                        )
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.controlFill)
                            .padding(12.dp),
                    ) {
                        Text(
                            if (showRawFrontmatter) SpatialSkillCodec.encode(skill) else skill.body,
                            style = if (showRawFrontmatter) {
                                PicoTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            } else {
                                PicoTheme.typography.bodyMedium
                            },
                            color = palette.primary,
                        )
                    }

                    if (hasNameConflict) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("本地已存在同名技能", style = PicoTheme.typography.labelMedium, color = palette.secondary)
                            SegmentControl(modifier = Modifier.fillMaxWidth()) {
                                SegmentItem(
                                    selected = !overwriteExisting,
                                    onClick = { overwriteExisting = false },
                                    modifier = Modifier.weight(1f),
                                    title = { Text("保留两者（自动加序号）") },
                                )
                                SegmentItem(
                                    selected = overwriteExisting,
                                    onClick = { overwriteExisting = true },
                                    modifier = Modifier.weight(1f),
                                    title = { Text("覆盖已有") },
                                )
                            }
                        }
                    }
                }
                ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
            }
        }
    }
}

@Composable
private fun PrivacyStatusBanner(
    isOk: Boolean,
    title: String,
    detail: String,
    palette: WindowChromePalette,
    action: (@Composable () -> Unit)?,
) {
    val accent = if (isOk) FuanColors.success(palette.isDark) else FuanColors.warning(palette.isDark)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accent.copy(alpha = 0.12f), shape)
            .border(1.dp, accent.copy(alpha = 0.42f), shape)
            .vibrantEffect(Vibrant.None)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            if (isOk) FuanIcons.Check else FuanIcons.Sparkles,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = accent,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = PicoTheme.typography.labelLarge, color = accent, fontWeight = FontWeight.SemiBold)
            Text(detail, style = PicoTheme.typography.bodySmall, color = palette.primary)
        }
        action?.invoke()
    }
}

@Composable
private fun PermissionLine(
    badge: String,
    isWrite: Boolean,
    text: String,
    palette: WindowChromePalette,
) {
    val color = if (isWrite) FuanColors.warning(palette.isDark) else FuanColors.success(palette.isDark)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f), CircleShape)
                .vibrantEffect(Vibrant.None)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(badge, style = PicoTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
        }
        Text(text, style = PicoTheme.typography.bodySmall, color = palette.primary)
    }
}

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

internal fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()
}
