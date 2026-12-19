package com.fuan.notes.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.fuan.notes.core.ai.AiDefaults
import com.fuan.notes.data.ai.CloudAiConsent
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.BasicSheet
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect

/**
 * 首次使用浮案云 AI 服务时的告知确认卡片内容（可滚动、无遮罩、不接管系统返回键）：
 * - 2D 窗口通过 [CloudAiConsentOverlay] 承载于模态 `BasicSheet` 内，可覆盖已打开的 `Sheet` 与灯箱；
 * - 3D 全空间 Stage（如星图）可直接放入 `StarGlass` 3D 面板并传入深空前景色，避免黑框与返回键冲突。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudAiConsentCard(
    modifier: Modifier = Modifier,
    onOpenAiSettings: (() -> Unit)? = null,
    primaryColor: Color = PicoTheme.colorScheme.labelPrimary,
    secondaryColor: Color = PicoTheme.colorScheme.labelSecondary,
    accentColor: Color = PicoTheme.colorScheme.interaction,
) {
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                FuanIcons.Sparkles,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = accentColor,
            )
            Text(
                "使用浮案云 AI 服务",
                style = PicoTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = primaryColor,
            )
        }
        Text(
            AiDefaults.CLOUD_DISCLOSURE,
            style = PicoTheme.typography.bodyMedium,
            color = primaryColor,
        )
        Text(
            "你也可以随时在「设置 → AI 服务」关闭 AI，或切换为自己的 API Key。",
            style = PicoTheme.typography.bodySmall,
            color = secondaryColor,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { CloudAiConsent.dismiss() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = primaryColor.copy(alpha = 0.08f),
                    contentColor = secondaryColor,
                ),
                modifier = Modifier.semantics { contentDescription = "暂不使用" },
            ) {
                Text("暂不使用", maxLines = 1)
            }
            if (onOpenAiSettings != null) {
                Button(
                    onClick = {
                        CloudAiConsent.dismiss()
                        onOpenAiSettings()
                    },
                    modifier = Modifier.semantics { contentDescription = "自定义 API" },
                ) {
                    Text("自定义 API", maxLines = 1)
                }
            }
            Button(
                onClick = { CloudAiConsent.approve(context) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = PicoTheme.colorScheme.labelPrimaryLight,
                ),
                modifier = Modifier
                    .vibrantEffect(Vibrant.None)
                    .semantics { contentDescription = "同意并继续" },
            ) {
                Text("同意并继续", maxLines = 1)
            }
        }
    }
}

/**
 * 2D 窗口级浮案云 AI 首次告知模态层：使用 SpatialUI 原生 [BasicSheet] 浮于普通内容、`Sheet` 与灯箱之上。
 */
@Composable
fun CloudAiConsentOverlay(
    onOpenAiSettings: (() -> Unit)? = null,
    handleBack: Boolean = true,
) {
    if (!CloudAiConsent.hasPendingRequest) return
    BasicSheet(
        onDismissRequest = { CloudAiConsent.dismiss() },
        properties = DialogProperties(
            dismissOnBackPress = handleBack,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        CloudAiConsentCard(
            modifier = Modifier
                .widthIn(min = 320.dp, max = 500.dp)
                .heightIn(max = 520.dp)
                .padding(24.dp),
            onOpenAiSettings = onOpenAiSettings,
        )
    }
}
