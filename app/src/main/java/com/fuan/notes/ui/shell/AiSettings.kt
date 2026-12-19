package com.fuan.notes.ui.shell

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.AiServiceMode
import com.fuan.notes.core.ai.JudgeProviderPreset
import com.fuan.notes.core.ai.LlmProviderPreset
import com.fuan.notes.core.ai.Model3dPreset
import com.fuan.notes.core.ai.SpeechProviderPreset
import com.fuan.notes.core.ai.TripoRegion
import com.fuan.notes.core.ai.VisionProviderPreset
import com.fuan.notes.core.ai.VoiceEndMode
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.CloudAiConsent
import com.fuan.notes.data.ai.VoicePrefs
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.ChipsDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TitleAlignment
import com.pico.spatial.ui.design.TitleBar
import com.pico.spatial.ui.design.ToggleableChip
import com.pico.spatial.ui.design.windows.BasicSheet
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/**
 * 设置 → AI 服务（docs/features/settings.md / star-map-ai.md）：
 * - 关闭模式：隐藏全应用全部 AI 入口、不发出任何 AI 网络请求，且完整保留本地已保存的自定义配置与 Key；
 * - 浮案云服务：内置语音识别、大模型、快速判断、视觉模型 4 项并支持一键测全链路，同页附带 Tripo 自备 3D 模型生成配置区；
 * - 自定义 API 模式：顶部 5 项子切换（语音 / 大模型 / 快速判断 / 视觉 / 3D 生成），每项均支持自定义接入点、模型与 Key，
 *   切换子项保留未保存草稿，由底部固定「保存」栏统一写入 Keystore 加密存储。
 */
private val CLOUD_HOSTED_SERVICES = listOf(AiService.SPEECH, AiService.LLM, AiService.JUDGE, AiService.VISION)

@Stable
internal class AiSettingsController(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    var draft by mutableStateOf(AiServices.config)
    var selectedSubTab by mutableStateOf(AiService.SPEECH)
    val results = mutableStateMapOf<AiService, String>()
    val testing = mutableStateMapOf<AiService, Boolean>()
    var message by mutableStateOf<Pair<Boolean, String>?>(null)
    var speechAdvancedOpen by mutableStateOf(false)
    val secretVisible = mutableStateMapOf<AiService, Boolean>()

    fun updateDraft(next: AiConfig) {
        draft = next
        message = null
    }

    fun switchMode(mode: AiServiceMode) {
        if (draft.mode == mode) return
        val next = draft.copy(mode = mode)
        draft = next
        message = null
        results.clear()
        scope.launch {
            runCatching { AiServices.save(context, next) }
                .onSuccess { saved -> draft = saved }
                .onFailure { message = false to "保存失败" }
        }
    }

    fun test(service: AiService) {
        testing[service] = true
        results.remove(service)
        scope.launch {
            // 先存再测，测完不覆盖用户在测试期间继续编辑的其他草稿字段
            val saved = runCatching { AiServices.save(context, draft) }.getOrNull()
            if (saved == null) {
                results[service] = "失败：保存失败"
            } else {
                draft = saved
                if (saved.isCloud && service != AiService.MODEL_3D) {
                    CloudAiConsent.markAccepted(context)
                }
                results[service] = AiServices.test(service, saved).line
            }
            testing[service] = false
        }
    }

    fun testAllCloud() {
        if (CLOUD_HOSTED_SERVICES.any { testing[it] == true }) return
        CLOUD_HOSTED_SERVICES.forEach {
            testing[it] = true
            results.remove(it)
        }
        scope.launch {
            val saved = runCatching { AiServices.save(context, draft) }.getOrNull()
            if (saved == null) {
                CLOUD_HOSTED_SERVICES.forEach {
                    results[it] = "失败：保存失败"
                    testing[it] = false
                }
                return@launch
            }
            draft = saved
            if (saved.isCloud) {
                CloudAiConsent.markAccepted(context)
            }
            CLOUD_HOSTED_SERVICES.map { service ->
                async {
                    val outcome = AiServices.test(service, saved).line
                    results[service] = outcome
                    testing[service] = false
                }
            }.awaitAll()
        }
    }

    fun save() {
        scope.launch {
            runCatching { AiServices.save(context, draft) }
                .onSuccess { saved ->
                    draft = saved
                    message = true to "已保存"
                }
                .onFailure { message = false to "保存失败" }
        }
    }

    fun toggleSecret(service: AiService) {
        secretVisible[service] = !(secretVisible[service] ?: false)
    }

    fun isSecretVisible(service: AiService): Boolean = secretVisible[service] == true
}

@Composable
internal fun rememberAiSettingsController(): AiSettingsController {
    val context = LocalContext.current
    remember { AiServices.init(context); VoicePrefs.init(context) }
    val scope = rememberCoroutineScope()
    return remember(context, scope) { AiSettingsController(context, scope) }
}

/** 独立 AI 设置浮层（供看图浮窗等非主窗场景直达复用，带自适应尺寸与吸底保存栏）。 */
@Composable
internal fun AiServicesSheet(
    windowWidth: Dp = 1040.dp,
    windowHeight: Dp = 740.dp,
    onDismiss: () -> Unit,
) {
    val controller = rememberAiSettingsController()
    val metrics = StandaloneAiSheetMetrics.resolve(windowWidth, windowHeight)
    val scroll = rememberScrollState()

    BasicSheet(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Column(Modifier.size(metrics.sheetWidth, metrics.sheetHeight)) {
            TitleBar(
                modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
                titleAlignment = TitleAlignment.Center,
                title = { Text("AI 服务", fontWeight = FontWeight.Bold, maxLines = 1) },
                trailingActions = {
                    IconButton(
                        onClick = onDismiss,
                        size = IconButtonDefaults.Small,
                        modifier = Modifier.semantics { contentDescription = "关闭 AI 服务设置" },
                    ) {
                        Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
            )
            HorizontalDivider()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AiServicesBody(
                        controller = controller,
                        useTwoColumnFields = metrics.useTwoColumnFields,
                    )
                }
                ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
            }
            HorizontalDivider()
            AiServicesFooter(
                controller = controller,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
internal fun AiServicesBody(
    controller: AiSettingsController,
    useTwoColumnFields: Boolean,
) {
    val context = LocalContext.current
    val draft = controller.draft

    SegmentControl(modifier = Modifier.fillMaxWidth()) {
        AiServiceMode.entries.forEach { mode ->
            SegmentItem(
                selected = draft.mode == mode,
                onClick = { controller.switchMode(mode) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "AI 服务模式：${mode.label}" },
                title = { Text(mode.label, maxLines = 1) },
            )
        }
    }
    Text(
        when {
            draft.isOff -> "已关闭所有 AI 功能，浮案将以纯粹的本地笔记模式运行，不展示任何 AI 入口，也不会发出 AI 网络请求。"
            draft.isCloud -> AiDefaults.CLOUD_DISCLOSURE
            else -> AiDefaults.DISCLOSURE
        },
        style = PicoTheme.typography.bodySmall,
        color = PicoTheme.colorScheme.labelSecondary,
    )

    when {
        draft.isOff -> {
            SettingsGroupCard("纯净笔记模式") {
                Text(
                    "已隐藏底栏语音、右侧 AI 侧栏、AI 读图、星图助手、沙盘 3D 模型生成与 AI 技能等全部入口；切回「浮案云服务」或「自定义 API」即可重新开启。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
                Text(
                    "已保存的自定义 API 配置与 Key 仍保留在本地，随时切回即可恢复。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
        }
        draft.isCloud -> {
        SettingsGroupCard("浮案云服务") {
            Text(
                "已内置语音识别、大模型（DeepSeek Flash）、快速判断（Jev）与视觉读图 4 项服务，无需填写 API Key，开箱即可在星图、画布、笔记与看图中直接调用。",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
            )
            val anyTesting = CLOUD_HOSTED_SERVICES.any { controller.testing[it] == true }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { if (!anyTesting) controller.testAllCloud() },
                    size = ButtonDefaults.Small,
                    modifier = Modifier.semantics { contentDescription = "测试全部连接" },
                ) { Text("测试全部连接") }
                if (anyTesting) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                }
            }
            CLOUD_HOSTED_SERVICES.forEachIndexed { idx, service ->
                if (idx > 0) HorizontalDivider()
                CloudServiceStatusRow(
                    service = service,
                    busy = controller.testing[service] == true,
                    result = controller.results[service],
                )
            }
        }
        Model3dCustomSection(controller, showCloudUnavailableNotice = true)
        SettingsGroupCard("语音偏好") {
            VoiceEndModePicker(VoicePrefs.endMode) { VoicePrefs.set(context, it) }
        }
        }
        else -> {
        SegmentControl(modifier = Modifier.fillMaxWidth()) {
            AiService.entries.forEach { service ->
                val configured = draft.isConfigured(service)
                SegmentItem(
                    selected = controller.selectedSubTab == service,
                    onClick = {
                        controller.selectedSubTab = service
                        controller.message = null
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "AI 服务项：${service.title}" },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (configured) FuanColors.SuccessLight else PicoTheme.colorScheme.labelQuaternary)
                                    .then(if (configured) Modifier.vibrantEffect(Vibrant.None) else Modifier),
                            )
                            Text(
                                subTabLabel(service, compact = !useTwoColumnFields),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            }
        }

        when (controller.selectedSubTab) {
            AiService.SPEECH -> SpeechCustomSection(controller, useTwoColumnFields)
            AiService.LLM -> LlmCustomSection(controller, useTwoColumnFields)
            AiService.JUDGE -> JudgeCustomSection(controller, useTwoColumnFields)
            AiService.VISION -> VisionCustomSection(controller, useTwoColumnFields)
            AiService.MODEL_3D -> Model3dCustomSection(controller, showCloudUnavailableNotice = false)
        }
        }
    }
}

@Composable
internal fun AiServicesFooter(
    controller: AiSettingsController,
    modifier: Modifier = Modifier,
) {
    val draft = controller.draft
    if (draft.isOff) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                controller.message?.let { (ok, text) ->
                    Text(
                        text,
                        style = PicoTheme.typography.bodySmall,
                        color = if (ok) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                        modifier = if (ok) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                    )
                }
                Text(
                    "本开关仅保存在这台设备上；已保存的自定义 Key 不会被清除。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
        }
        return
    }
    if (draft.isCloud) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                controller.message?.let { (ok, text) ->
                    Text(
                        text,
                        style = PicoTheme.typography.bodySmall,
                        color = if (ok) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                        modifier = if (ok) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                    )
                }
                Text(
                    "匿名设备令牌、语音偏好与自备 Tripo Key（如有）仅保存在这台设备上，服务端不留存正文、音频或图片内容。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
            Button(
                onClick = { controller.save() },
                size = ButtonDefaults.Small,
                modifier = Modifier.semantics { contentDescription = "保存 AI 服务" },
            ) { Text("保存") }
        }
        return
    }
    val coreReady = AiService.CORE.all { draft.isConfigured(it) }
    val visionReady = draft.isVisionReady
    val model3dReady = draft.isModel3dReady
    val summary = when {
        !draft.hasAnyConfiguredService -> "当前未配置任何服务，应用界面将隐藏所有 AI 入口；填好任意一项并保存后自动显示。"
        coreReady && visionReady && model3dReady -> "全部五项服务均已配置（语音、大模型、Jev、视觉模型、3D 生成）。"
        coreReady && visionReady -> "前四项服务已就绪；如需用自有 Key 生成 3D 模型，可补填 3D 生成（Tripo）。"
        coreReady -> "核心三项（语音、大模型、Jev）已就绪；视觉模型与 3D 模型生成按需选配。"
        else -> "星图 AI 需配齐语音、大模型与快速判断；纯文本指令需大模型；照片读图需视觉；文生 3D 需 Tripo。"
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            controller.message?.let { (ok, text) ->
                Text(
                    text,
                    style = PicoTheme.typography.bodySmall,
                    color = if (ok) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                    modifier = if (ok) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                )
            }
            Text(
                summary,
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "API Key 经系统 Keystore 加密仅保存在本设备，不进仓库与云同步。",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
        }
        Button(
            onClick = { controller.save() },
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = "保存 AI 服务" },
        ) { Text("保存") }
    }
}

private fun subTabLabel(service: AiService, compact: Boolean): String = when (service) {
    AiService.SPEECH -> "语音"
    AiService.LLM -> "大模型"
    AiService.JUDGE -> if (compact) "判断" else "快速判断"
    AiService.VISION -> "视觉"
    AiService.MODEL_3D -> if (compact) "3D" else "3D 生成"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeechCustomSection(controller: AiSettingsController, useTwoColumnFields: Boolean) {
    val context = LocalContext.current
    val draft = controller.draft
    val matched = SpeechProviderPreset.match(draft.speechEndpoint)

    SettingsGroupCard(AiService.SPEECH.title) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpeechProviderPreset.entries.forEach { preset ->
                ToggleableChip(
                    label = { Text(preset.label) },
                    isToggleOn = matched == preset,
                    onClick = {
                        controller.updateDraft(
                            draft.copy(
                                speechEndpoint = preset.wsEndpoint,
                                speechModel = preset.model,
                                speechFallbackEndpoint = preset.fallbackEndpoint,
                            ),
                        )
                        if (preset == SpeechProviderPreset.CUSTOM) controller.speechAdvancedOpen = true
                    },
                    chipSize = ChipsDefaults.Small,
                )
            }
        }
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "WebSocket 接入点 (wss://…)",
                    value = draft.speechEndpoint,
                    placeholder = AiDefaults.SPEECH_ENDPOINT,
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(speechEndpoint = it)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "模型名",
                    value = draft.speechModel,
                    placeholder = AiDefaults.SPEECH_MODEL,
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(speechModel = it)) },
                )
            },
        )
        SettingsField(
            label = "API Key",
            value = draft.speechKey,
            placeholder = "sk-…",
            secret = true,
            secretVisible = controller.isSecretVisible(AiService.SPEECH),
            onToggleSecret = { controller.toggleSecret(AiService.SPEECH) },
            onChange = { controller.updateDraft(draft.copy(speechKey = it)) },
        )
        Row(
            Modifier.clickable { controller.speechAdvancedOpen = !controller.speechAdvancedOpen }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                if (controller.speechAdvancedOpen) "收起高级 HTTP 兜底端点" else "高级：HTTP 兜底识别端点（可选）",
                style = PicoTheme.typography.labelMedium,
                color = PicoTheme.colorScheme.interaction,
            )
        }
        if (controller.speechAdvancedOpen) {
            SettingsField(
                label = "HTTP 兜底识别端点",
                value = draft.speechFallbackEndpoint,
                placeholder = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
                onChange = { controller.updateDraft(draft.copy(speechFallbackEndpoint = it)) },
            )
        }
        TestRow(AiService.SPEECH, controller.testing[AiService.SPEECH] == true, controller.results[AiService.SPEECH]) {
            controller.test(AiService.SPEECH)
        }
        HorizontalDivider()
        VoiceEndModePicker(VoicePrefs.endMode) { VoicePrefs.set(context, it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LlmCustomSection(controller: AiSettingsController, useTwoColumnFields: Boolean) {
    val draft = controller.draft
    val matched = LlmProviderPreset.match(draft.llmBaseUrl)

    SettingsGroupCard(AiService.LLM.title) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LlmProviderPreset.entries.forEach { preset ->
                ToggleableChip(
                    label = { Text(preset.label) },
                    isToggleOn = matched == preset,
                    onClick = {
                        controller.updateDraft(
                            draft.copy(
                                llmBaseUrl = preset.baseUrl,
                                llmModel = preset.model,
                            ),
                        )
                    },
                    chipSize = ChipsDefaults.Small,
                )
            }
        }
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "地址",
                    value = draft.llmBaseUrl,
                    placeholder = "https://api.openai.com/v1",
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(llmBaseUrl = it)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "模型名",
                    value = draft.llmModel,
                    placeholder = "gpt-4.1-mini / deepseek-chat",
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(llmModel = it)) },
                )
            },
        )
        SettingsField(
            label = "API Key",
            value = draft.llmKey,
            placeholder = "sk-…",
            secret = true,
            secretVisible = controller.isSecretVisible(AiService.LLM),
            onToggleSecret = { controller.toggleSecret(AiService.LLM) },
            onChange = { controller.updateDraft(draft.copy(llmKey = it)) },
        )
        Text(
            "支持任意 OpenAI Chat Completions 兼容接口（OpenAI、DeepSeek、通义、豆包、Kimi、OpenRouter 或自建代理 / vLLM / Ollama 网关）。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
        TestRow(AiService.LLM, controller.testing[AiService.LLM] == true, controller.results[AiService.LLM]) {
            controller.test(AiService.LLM)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JudgeCustomSection(controller: AiSettingsController, useTwoColumnFields: Boolean) {
    val draft = controller.draft
    val matched = JudgeProviderPreset.match(draft.judgeEndpoint)

    SettingsGroupCard(AiService.JUDGE.title) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            JudgeProviderPreset.entries.forEach { preset ->
                ToggleableChip(
                    label = { Text(preset.label) },
                    isToggleOn = matched == preset,
                    onClick = {
                        controller.updateDraft(
                            draft.copy(
                                judgeEndpoint = preset.endpoint,
                                judgeModel = preset.model,
                            ),
                        )
                    },
                    chipSize = ChipsDefaults.Small,
                )
            }
        }
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "接入点地址",
                    value = draft.judgeEndpoint,
                    placeholder = AiDefaults.JUDGE_ENDPOINT,
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(judgeEndpoint = it)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "模型名",
                    value = draft.judgeModel,
                    placeholder = AiDefaults.JUDGE_MODEL,
                    modifier = mod,
                    onChange = { controller.updateDraft(draft.copy(judgeModel = it)) },
                )
            },
        )
        SettingsField(
            label = "Jev API Key",
            value = draft.judgeKey,
            placeholder = "sk-… 或自建网关令牌",
            secret = true,
            secretVisible = controller.isSecretVisible(AiService.JUDGE),
            onToggleSecret = { controller.toggleSecret(AiService.JUDGE) },
            onChange = { controller.updateDraft(draft.copy(judgeKey = it)) },
        )
        Text(
            "用于星图关联度快速筛选，支持填写兼容协议的自建网关或代理端点。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
        TestRow(AiService.JUDGE, controller.testing[AiService.JUDGE] == true, controller.results[AiService.JUDGE]) {
            controller.test(AiService.JUDGE)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisionCustomSection(controller: AiSettingsController, useTwoColumnFields: Boolean) {
    val draft = controller.draft
    val matched = VisionProviderPreset.match(draft.visionBaseUrl)

    SettingsGroupCard(AiService.VISION.title) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("复用主大模型", style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelPrimary)
                Text(
                    "主大模型支持多模态读图时可直接开启，无需单独填 Key。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = draft.visionUseLlm,
                onCheckedChange = { controller.updateDraft(draft.copy(visionUseLlm = it)) },
                modifier = Modifier.semantics { contentDescription = "复用主大模型" },
            )
        }
        if (draft.visionUseLlm) {
            Text(
                "当前已复用主大模型：${draft.llmBaseUrl.ifBlank { "未填地址" }} · ${draft.llmModel.ifBlank { "未填模型" }}",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
            )
        } else {
            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VisionProviderPreset.entries.forEach { preset ->
                    ToggleableChip(
                        label = { Text(preset.label) },
                        isToggleOn = matched == preset,
                        onClick = {
                            controller.updateDraft(
                                draft.copy(
                                    visionBaseUrl = preset.baseUrl,
                                    visionModel = preset.model,
                                ),
                            )
                        },
                        chipSize = ChipsDefaults.Small,
                    )
                }
            }
            SettingsFieldPair(
                twoColumns = useTwoColumnFields,
                first = { mod ->
                    SettingsField(
                        label = "视觉模型地址",
                        value = draft.visionBaseUrl,
                        placeholder = AiDefaults.VISION_BASE_URL,
                        modifier = mod,
                        onChange = { controller.updateDraft(draft.copy(visionBaseUrl = it)) },
                    )
                },
                second = { mod ->
                    SettingsField(
                        label = "视觉模型名",
                        value = draft.visionModel,
                        placeholder = AiDefaults.VISION_MODEL,
                        modifier = mod,
                        onChange = { controller.updateDraft(draft.copy(visionModel = it)) },
                    )
                },
            )
            SettingsField(
                label = "视觉 API Key",
                value = draft.visionKey,
                placeholder = "sk-…",
                secret = true,
                secretVisible = controller.isSecretVisible(AiService.VISION),
                onToggleSecret = { controller.toggleSecret(AiService.VISION) },
                onChange = { controller.updateDraft(draft.copy(visionKey = it)) },
            )
        }
        Text(
            "OpenAI 兼容多模态接口，用于空间照片解读、OCR 与画布/笔记读图。默认通义千问 qwen3.5-omni-plus。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
        TestRow(AiService.VISION, controller.testing[AiService.VISION] == true, controller.results[AiService.VISION]) {
            controller.test(AiService.VISION)
        }
    }
}

@Composable
private fun Model3dCustomSection(
    controller: AiSettingsController,
    showCloudUnavailableNotice: Boolean,
) {
    val draft = controller.draft
    SettingsGroupCard(AiService.MODEL_3D.title) {
        if (showCloudUnavailableNotice) {
            Text(
                AiDefaults.MODEL3D_CLOUD_UNAVAILABLE_NOTICE,
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
            )
        }
        Text("服务区域", style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        SegmentControl(modifier = Modifier.fillMaxWidth()) {
            TripoRegion.entries.forEach { region ->
                SegmentItem(
                    selected = draft.model3dRegion == region,
                    onClick = { controller.updateDraft(draft.copy(model3dRegion = region)) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Tripo 服务区域：${region.label}" },
                    title = { Text(region.label, maxLines = 1) },
                )
            }
        }
        if (draft.model3dRegion == TripoRegion.CUSTOM) {
            SettingsField(
                label = "自定义接口地址",
                value = draft.model3dCustomBaseUrl,
                placeholder = "https://…/v3",
                onChange = { controller.updateDraft(draft.copy(model3dCustomBaseUrl = it)) },
            )
        }
        SettingsField(
            label = "Tripo API Key",
            value = draft.model3dKey,
            placeholder = "tsk_…",
            secret = true,
            secretVisible = controller.isSecretVisible(AiService.MODEL_3D),
            onToggleSecret = { controller.toggleSecret(AiService.MODEL_3D) },
            onChange = { controller.updateDraft(draft.copy(model3dKey = it)) },
        )
        Text("默认生成档位", style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        SegmentControl(modifier = Modifier.fillMaxWidth()) {
            Model3dPreset.entries.forEach { preset ->
                SegmentItem(
                    selected = draft.model3dPreset == preset,
                    onClick = { controller.updateDraft(draft.copy(model3dPreset = preset)) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "3D 生成档位：${preset.label}" },
                    title = { Text(preset.label, maxLines = 1) },
                )
            }
        }
        Text(
            "中国大陆（.com）与国际站（.ai）账号与点数相互独立。两种档位均输出约 3000 面低模 .glb（${draft.model3dPreset.hint}），测试连接免费查余额不扣点数。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
        TestRow(AiService.MODEL_3D, controller.testing[AiService.MODEL_3D] == true, controller.results[AiService.MODEL_3D]) {
            controller.test(AiService.MODEL_3D)
        }
    }
}

@Composable
private fun CloudServiceStatusRow(service: AiService, busy: Boolean, result: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            service.title,
            style = PicoTheme.typography.labelMedium,
            color = PicoTheme.colorScheme.labelPrimary,
            modifier = Modifier.weight(1f),
        )
        when {
            busy -> Text(
                "测试中…",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelSecondary,
            )
            result != null -> Text(
                result,
                style = PicoTheme.typography.bodySmall,
                color = if (result.startsWith("成功")) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                modifier = Modifier
                    .then(if (result.startsWith("成功")) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                    .semantics { contentDescription = "云服务测试结果 ${service.title}：$result" },
            )
            else -> Text(
                "已就绪",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
        }
    }
}

@Composable
private fun TestRow(service: AiService, busy: Boolean, result: String?, onTest: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = { if (!busy) onTest() },
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = "测试连接 ${service.title}" },
        ) { Text("测试连接") }
        Spacer(Modifier.width(12.dp))
        when {
            busy -> CircularProgressIndicator(modifier = Modifier.size(18.dp))
            result != null -> Text(
                result,
                style = PicoTheme.typography.bodySmall,
                color = if (result.startsWith("成功")) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                modifier = Modifier
                    .then(if (result.startsWith("成功")) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                    .semantics { contentDescription = "测试结果 ${service.title}：$result" },
            )
        }
    }
}

@Composable
private fun VoiceEndModePicker(current: VoiceEndMode, onSelect: (VoiceEndMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("结束录音方式", style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        SegmentControl(modifier = Modifier.fillMaxWidth()) {
            VoiceEndMode.entries.forEach { mode ->
                SegmentItem(
                    selected = mode == current,
                    onClick = { onSelect(mode) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "结束录音方式：${mode.label}" },
                    title = { Text(mode.label) },
                )
            }
        }
        Text(
            if (current == VoiceEndMode.AUTO) {
                "说完停顿自动提交，边想边说自动延长等待，也可随时点发送提前结束。"
            } else {
                "需点击发送按钮才结束录音；说「算了」「不用了」「当我没说」可直接取消。"
            },
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
    }
}
