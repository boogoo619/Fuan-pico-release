package com.fuan.notes.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.core.ai.AiService
import com.fuan.notes.core.ai.AiServiceMode
import com.fuan.notes.core.ai.VoiceEndMode
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.ai.VoicePrefs
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/**
 * 设置 → AI 服务（docs/features/star-map-ai.md 第 1 节，visionOS `AIServiceSettings`）：语音识别（阿里云）、大模型（OpenAI 兼容）、
 * 快速判断（Jev）三项，每项「测试连接」一行结果。key 只存本设备的 Keystore 加密存储（[com.fuan.notes.data.ai.AiKeyStore]），
 * 不进仓库、`.fuan/`、OSS 同步与日志。样式与「阿里云 OSS」一页相同（Sheet 里的子页，官方 TextField / Button）。
 */
@Composable
internal fun AiServicesPage() {
    val context = LocalContext.current
    remember { AiServices.init(context); VoicePrefs.init(context) }
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(AiServices.config) }
    val results = remember { mutableStateMapOf<AiService, String>() }
    val testing = remember { mutableStateMapOf<AiService, Boolean>() }
    var message by remember { mutableStateOf<String?>(null) }

    fun switchMode(mode: AiServiceMode) {
        if (draft.mode == mode) return
        val next = draft.copy(mode = mode)
        draft = next
        message = null
        results.clear()
        scope.launch {
            runCatching { AiServices.save(context, next) }
                .onSuccess { saved -> draft = saved }
                .onFailure { message = "保存失败" }
        }
    }

    fun test(service: AiService) {
        testing[service] = true
        results.remove(service)
        scope.launch {
            // 先存、马上把输入框换成清理后的值（测试要等十几秒，这期间可能又在填下一项，测完不能再覆盖输入框）
            val saved = runCatching { AiServices.save(context, draft) }.getOrNull()
            if (saved == null) {
                results[service] = "失败：保存失败"
            } else {
                draft = saved
                results[service] = AiServices.test(service, saved).line
            }
            testing[service] = false
        }
    }

    fun testAllCloud() {
        if (AiService.entries.any { testing[it] == true }) return
        AiService.entries.forEach {
            testing[it] = true
            results.remove(it)
        }
        scope.launch {
            val saved = runCatching { AiServices.save(context, draft) }.getOrNull()
            if (saved == null) {
                AiService.entries.forEach {
                    results[it] = "失败：保存失败"
                    testing[it] = false
                }
                return@launch
            }
            draft = saved
            AiService.entries.map { service ->
                async {
                    val outcome = AiServices.test(service, saved).line
                    results[service] = outcome
                    testing[service] = false
                }
            }.awaitAll()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SegmentControl(modifier = Modifier.fillMaxWidth()) {
            AiServiceMode.entries.forEach { mode ->
                SegmentItem(
                    selected = draft.mode == mode,
                    onClick = { switchMode(mode) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "AI 服务模式：${mode.label}" },
                    title = { Text(mode.label) },
                )
            }
        }
        Text(
            if (draft.isCloud) AiDefaults.CLOUD_DISCLOSURE else AiDefaults.DISCLOSURE,
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )

        if (draft.isCloud) {
            Group("浮案云服务") {
                Text(
                    "已内置语音识别、大模型（DeepSeek Flash）、快速判断（Jev）与视觉读图服务，无需填写 API Key，开箱即可在星图、画布、笔记与看图 AI 中直接使用。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
                val anyTesting = AiService.entries.any { testing[it] == true }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { if (!anyTesting) testAllCloud() },
                        modifier = Modifier.semantics { contentDescription = "测试全部连接" },
                    ) { Text("测试全部连接") }
                    if (anyTesting) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    }
                }
                AiService.entries.forEach { service ->
                    CloudServiceStatusRow(
                        service = service,
                        busy = testing[service] == true,
                        result = results[service],
                    )
                }
            }
            Group("语音偏好") {
                VoiceEndModePicker(VoicePrefs.endMode) { VoicePrefs.set(context, it) }
            }
            message?.let { Text(it, color = PicoTheme.colorScheme.labelSecondary) }
        } else {
            Group(AiService.SPEECH.title) {
                AiField("DashScope API Key", draft.speechKey, "sk-…", secret = true) { draft = draft.copy(speechKey = it) }
                TestRow(AiService.SPEECH, testing[AiService.SPEECH] == true, results[AiService.SPEECH]) { test(AiService.SPEECH) }
                VoiceEndModePicker(VoicePrefs.endMode) { VoicePrefs.set(context, it) }
            }
            Group(AiService.LLM.title) {
                AiField("地址", draft.llmBaseUrl, AiDefaults.LLM_BASE_URL) { draft = draft.copy(llmBaseUrl = it) }
                AiField("模型名", draft.llmModel, AiDefaults.LLM_MODEL) { draft = draft.copy(llmModel = it) }
                AiField("API Key", draft.llmKey, "sk-…", secret = true) { draft = draft.copy(llmKey = it) }
                Text("OpenAI 兼容接口，可接 DeepSeek、通义、豆包、Kimi 等。默认 DeepSeek。", style = PicoTheme.typography.bodySmall, color = PicoTheme.colorScheme.labelTertiary)
                TestRow(AiService.LLM, testing[AiService.LLM] == true, results[AiService.LLM]) { test(AiService.LLM) }
            }
            Group(AiService.JUDGE.title) {
                AiField("Jev API Key", draft.judgeKey, "TypeSafe 分组的 key", secret = true) { draft = draft.copy(judgeKey = it) }
                TestRow(AiService.JUDGE, testing[AiService.JUDGE] == true, results[AiService.JUDGE]) { test(AiService.JUDGE) }
            }
            Group(AiService.VISION.title) {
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
                        onCheckedChange = { draft = draft.copy(visionUseLlm = it) },
                        modifier = Modifier.semantics { contentDescription = "复用主大模型" },
                    )
                }
                if (!draft.visionUseLlm) {
                    AiField("视觉模型地址", draft.visionBaseUrl, AiDefaults.VISION_BASE_URL) { draft = draft.copy(visionBaseUrl = it) }
                    AiField("视觉模型名", draft.visionModel, AiDefaults.VISION_MODEL) { draft = draft.copy(visionModel = it) }
                    AiField("视觉 API Key", draft.visionKey, "sk-…", secret = true) { draft = draft.copy(visionKey = it) }
                }
                Text(
                    "OpenAI 兼容多模态接口，用于空间照片解读、OCR 与画布/笔记读图。默认通义千问 qwen-vl-max。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
                TestRow(AiService.VISION, testing[AiService.VISION] == true, results[AiService.VISION]) { test(AiService.VISION) }
            }

            val coreReady = AiServices.isReady
            val visionReady = AiServices.config.isVisionReady
            Text(
                when {
                    coreReady && visionReady -> "四项服务均已配置（语音、大模型、Jev、视觉模型），星图、笔记、画布与看图 AI 均可使用。"
                    coreReady -> "核心三项（语音、大模型、Jev）已就绪；再配好视觉模型即可启用空间照片「AI 读图」。"
                    else -> "星图 AI 需配齐前三项（语音识别、大模型、快速判断）；纯文本指令需大模型；照片「AI 读图」需视觉模型。"
                },
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
            message?.let { Text(it, color = PicoTheme.colorScheme.labelSecondary) }
            Button(onClick = {
                scope.launch {
                    runCatching { AiServices.save(context, draft) }
                        .onSuccess { draft = it; message = "已保存" }
                        .onFailure { message = "保存失败" }
                }
            }, modifier = Modifier.semantics { contentDescription = "保存 AI 服务" }) { Text("保存") }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(title, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelSecondary, modifier = Modifier.padding(top = 8.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PicoTheme.colorScheme.fillTertiary).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun CloudServiceStatusRow(service: AiService, busy: Boolean, result: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
                color = if (result.startsWith("成功")) PicoTheme.colorScheme.labelSecondary else PicoTheme.colorScheme.error,
                modifier = Modifier.semantics { contentDescription = "云服务测试结果 ${service.title}：$result" },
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
        Button(onClick = { if (!busy) onTest() }, modifier = Modifier.semantics { contentDescription = "测试连接 ${service.title}" }) { Text("测试连接") }
        Spacer(Modifier.width(12.dp))
        when {
            busy -> CircularProgressIndicator(modifier = Modifier.size(18.dp))
            result != null -> Text(
                result,
                style = PicoTheme.typography.bodySmall,
                color = if (result.startsWith("成功")) PicoTheme.colorScheme.labelSecondary else PicoTheme.colorScheme.error,
                modifier = Modifier.semantics { contentDescription = "测试结果 ${service.title}：$result" },
            )
        }
    }
}

@Composable
private fun AiField(label: String, value: String, placeholder: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Column {
        Text(label, style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        Spacer(Modifier.height(4.dp))
        TextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            placeholder = { Text(placeholder) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
            ),
        )
    }
}

/** 设置首页「AI 服务」一行的小字：云服务模式 / 自定义模式（核心三项 + 视觉模型就绪度）。 */
internal fun aiServicesDetail(c: AiConfig = AiServices.config): String = when {
    c.isCloud -> "浮案云服务"
    c.isComplete && c.isVisionReady -> "已配置"
    c.isComplete -> "已配置 · 未配视觉"
    else -> "未配置 ${c.missing.size} 项"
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
