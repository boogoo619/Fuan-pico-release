package com.fuan.notes.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fuan.notes.core.ai.GuideLightForm
import com.fuan.notes.core.ai.GuideLightMachine
import com.fuan.notes.core.ai.GuideSilkAnimator
import com.fuan.notes.core.ai.GuideSilkFrame
import com.fuan.notes.core.ai.GuideVec
import com.fuan.notes.core.settings.CanvasTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.isActive

internal object GuideClock {
    private val t0 = System.nanoTime()
    fun now(): Double = (System.nanoTime() - t0) / 1e9
}

interface GuideLightDriver {
    val machine: GuideLightMachine
    val reduceMotion: Boolean
    val finishReach: GuideVec get() = GuideVec(0f, 0.4f, 0f)
}

internal val GuideWidth = 336.dp
internal val GuideHeight = 124.dp

/** 窗口与沉浸场景各用自己的时钟。只有绘制层订阅连续变化的帧。 */
internal class GuideSilkState {
    private val animator = GuideSilkAnimator()
    var visible by mutableStateOf(false)
        private set
    var frame by mutableStateOf(GuideSilkFrame())
        private set
    var phrase by mutableStateOf<String?>(null)
        private set
    var phraseAlpha by mutableFloatStateOf(0f)
        private set

    fun update(machine: GuideLightMachine, now: Double, reduceMotion: Boolean, reach: GuideVec?) {
        visible = machine.isVisible
        phrase = machine.phrase
        if (visible) frame = animator.frame(machine, now, reduceMotion, reach)
        phraseAlpha = machine.phraseOpacity(now)
    }
}

@Composable
fun WindowGuideLightHost(
    driver: GuideLightDriver,
    theme: CanvasTheme,
    semanticsLabel: String,
    modifier: Modifier = Modifier,
) {
    val machine = driver.machine
    val state = remember(machine) { GuideSilkState() }
    LaunchedEffect(driver) {
        while (isActive) {
            withFrameNanos {
                val now = GuideClock.now()
                machine.tick(now)
                val reach = if (machine.form == GuideLightForm.FINISH) driver.finishReach else null
                state.update(machine, now, driver.reduceMotion, reach)
            }
        }
    }
    // 保持主窗平面上的纯绘制叠层，给中岛和底栏手势留出空间。
    GuideSilkView(state, theme, semanticsLabel, modifier.padding(bottom = 40.dp))
}

@Composable
internal fun GuideSilkView(
    state: GuideSilkState,
    theme: CanvasTheme,
    semanticsLabel: String,
    modifier: Modifier = Modifier,
) {
    val phrase = state.phrase
    if (!state.visible && phrase == null) return
    Box(modifier.size(GuideWidth, GuideHeight).vibrantEffect(Vibrant.None)) {
        if (state.visible) {
            GuideSilkRibbon(state, theme, Modifier.fillMaxSize().semantics { contentDescription = semanticsLabel })
        }
        if (phrase != null) {
            val paper = theme == CanvasTheme.LIGHT
            val backing = when (theme) {
                CanvasTheme.GLASS -> Color(0xD51B3045)
                CanvasTheme.LIGHT -> Color(0xF2EDF3FC)
                CanvasTheme.DARK -> Color(0xE41C2639)
            }
            Text(
                phrase,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (paper) Color(0xFF243E63) else Color(0xFFF1F8FF),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = state.phraseAlpha }
                    .background(backing, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 5.dp)
                    .semantics { contentDescription = "引路光短语：$phrase" },
            )
        }
    }
}
