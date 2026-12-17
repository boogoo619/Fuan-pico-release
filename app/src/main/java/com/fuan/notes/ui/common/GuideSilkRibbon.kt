package com.fuan.notes.ui.common

import android.graphics.Paint
import android.graphics.RuntimeShader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.fuan.notes.core.settings.CanvasTheme

/** 每层各有一条中线和一条会翻面的折边。沿折边移动的高光贯穿整个请求。 */
private const val SILK_SHADER = """
uniform float4 motion;   // phase, span, lift, highlight
uniform float2 offset;
layout(color) uniform half4 ground;
layout(color) uniform half4 mint;
layout(color) uniform half4 blue;
layout(color) uniform half4 lilac;
layout(color) uniform half4 thread;

// Premultiplied source over, including the feathered ends and the backing wash.
half4 over(half4 dst, half3 rgb, float a) {
    return dst * (1.0 - a) + half4(rgb * a, a);
}

half4 fold(half4 dst, float2 p, float lane, float weight) {
    float t = motion.x;
    float x = p.x / (106.0 * motion.y);
    float taper = max(0.0, 1.0 - x*x);
    float angle = x * (4.85 + lane * 0.55) - t + lane * 2.1;
    float bend = 12.5 * sin(angle) + 3.2 * sin(2.8*x + t*0.54 + lane);
    float twist = cos(angle * 0.8 + t * 0.28 + 0.55 * lane);
    float center = taper * motion.z * (bend + 2.6 * lane);
    float radius = taper * motion.z * (2.0 + 8.0 * abs(twist));
    float y = p.y - center;
    float edge = abs(y) - radius;
    float face = clamp(y / max(radius, 1.0), -1.0, 1.0) * twist;
    float rim = abs(y + radius * smoothstep(-0.28, 0.28, twist) * 2.0 - radius);
    float fade = smoothstep(0.0, 0.45, taper) * weight;

    float u = x + 0.15 * sin(t * 0.72 + lane) + 0.13 * lane;
    half3 dye = mix(mint.rgb, blue.rgb, smoothstep(-0.81, 0.12, u));
    dye = mix(dye, lilac.rgb, smoothstep(-0.12, 0.83, u));
    float sheen = 0.5 + 0.5 * cos(5.1*x - t*1.57 + lane);
    float gleam = sheen * sheen * sheen;
    float silk = 0.22 - 0.17 * face + 0.10 * sheen;
    half3 pigment = mix(dye, half3(1.0), silk + 0.28 * motion.w);
    float body = (1.0 - smoothstep(-0.8, 0.8, edge)) * (0.58 - 0.26 * face);
    float fringe = 1.0 - smoothstep(0.0, 1.75, abs(edge));
    float light = 1.0 - smoothstep(0.0, 2.0, rim);
    dst = over(dst, dye, 0.22 * fade * (1.0 - smoothstep(-1.0, 10.0, edge)));
    dst = over(dst, pigment, body * fade);
    dst = over(dst, mix(dye, thread.rgb, 0.60), fade * fringe * 0.86);
    return over(dst, half3(1.0), light * fade * (0.16 + 0.82 * gleam));
}

half4 main(float2 xy) {
    float2 p = xy - offset;
    float2 q = p / float2(136.0 * motion.y, 46.0 * (0.5 + motion.z * 0.5));
    float wash = 1.0 - smoothstep(0.0, 1.0, dot(q, q));
    half4 c = over(half4(0.0), ground.rgb, ground.a * wash);
    c = fold(c, p, -1.0, 0.64);
    c = fold(c, p, 1.0, 0.80);
    return fold(c, p, 0.0, 1.0);
}
"""

private class SilkPaint(theme: CanvasTheme) {
    val shader = RuntimeShader(SILK_SHADER).apply {
        val paper = theme == CanvasTheme.LIGHT
        val background = when (theme) {
            CanvasTheme.LIGHT -> 0xF5F7FBFF
            CanvasTheme.GLASS -> 0xA51E3952
            CanvasTheme.DARK -> 0xBA11192E
        }
        setColorUniform("ground", background.toInt())
        setColorUniform("mint", (if (paper) 0xFF009589 else 0xFF4CEBD8).toInt())
        setColorUniform("blue", (if (paper) 0xFF295ADD else 0xFF508DFF).toInt())
        setColorUniform("lilac", (if (paper) 0xFF9151CF else 0xFFC898FF).toInt())
        setColorUniform("thread", (if (paper) 0xFF173C84 else 0xFFE4F9FF).toInt())
    }
    val paint = Paint().also { it.shader = shader }
}

@Composable
internal fun GuideSilkRibbon(state: GuideSilkState, theme: CanvasTheme, modifier: Modifier) {
    val silk = remember(theme) { SilkPaint(theme) }
    Canvas(modifier) {
        val frame = state.frame
        if (frame.alpha <= 0f) return@Canvas
        silk.shader.setFloatUniform("motion", frame.phase, frame.width, frame.height, frame.highlight)
        silk.shader.setFloatUniform("offset", frame.x, frame.y)
        silk.paint.alpha = (frame.alpha * 255).toInt()
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val scale = minOf(size.width / 336f, size.height / 124f)
            canvas.save()
            canvas.translate(center.x, center.y)
            canvas.scale(scale, scale)
            canvas.drawRect(-168f, -62f, 168f, 62f, silk.paint)
            canvas.restore()
        }
    }
}
