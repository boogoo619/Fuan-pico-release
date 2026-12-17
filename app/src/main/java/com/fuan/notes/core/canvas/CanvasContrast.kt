package com.fuan.notes.core.canvas

import com.fuan.notes.core.settings.CanvasTheme
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// 画布配色自动适配（canvas.md「外观 · 配色自动适配」）。文件里只存用户选的「色相意图」，
// 显示时按底的深浅混黑或混白，直到满足 WCAG 2.x 对比度：文字 4.5，大字与图形 3。

/** sRGB 颜色，分量 0…1。 */
data class CanvasRgb(val r: Double, val g: Double, val b: Double) {

    val hex: String
        get() = String.format(Locale.ROOT, "#%02X%02X%02X", channel(r), channel(g), channel(b))

    /** 不透明 ARGB，给 Compose 的 `Color(argb)` 用。 */
    val argb: Int get() = (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)

    /** 相对亮度（WCAG 2.x）。 */
    val luminance: Double
        get() {
            fun lin(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
        }

    fun mixed(other: CanvasRgb, t: Double): CanvasRgb =
        CanvasRgb(r + (other.r - r) * t, g + (other.g - g) * t, b + (other.b - b) * t)

    private fun channel(c: Double) = roundHalfAway(c.coerceIn(0.0, 1.0) * 255).toInt()

    companion object {
        val WHITE = CanvasRgb(1.0, 1.0, 1.0)
        val BLACK = CanvasRgb(0.0, 0.0, 0.0)

        fun fromArgb(argb: Int) = CanvasRgb(((argb shr 16) and 0xFF) / 255.0, ((argb shr 8) and 0xFF) / 255.0, (argb and 0xFF) / 255.0)
    }
}

/** 底的深浅：毛玻璃和黑色是深，白色是浅。画布上的配色只看基调。 */
enum class CanvasTone {
    DARK, LIGHT;

    /**
     * 量对比度用的参考底色。深基调取毛玻璃在明亮房间里叠 50% 黑后的实测值 `#4A4A4C`：
     * 在它上面达标，在黑色和更暗的玻璃上只会更清楚。
     */
    val reference: CanvasRgb
        get() = when (this) {
            LIGHT -> CanvasColors.parseHex("#FDFDFC")!!
            DARK -> CanvasColors.parseHex("#4A4A4C")!!
        }
}

/** 颜色的用途，决定最低对比度。 */
enum class CanvasUse(val minimumContrast: Double) {
    /** 正文文字：文本对象的字、笔记卡标题与摘要、连线标注 */
    TEXT(4.5),
    /** 大字：组名、缩放后 ≥ 24 pt 的字 */
    LARGE_TEXT(3.0),
    /** 图形：连线、箭头、框线、色框 */
    GRAPHIC(3.0),
}

object CanvasContrast {

    fun tone(theme: CanvasTheme): CanvasTone = if (theme == CanvasTheme.LIGHT) CanvasTone.LIGHT else CanvasTone.DARK

    /**
     * PICO 2D 平面无限画布的基调：毛玻璃直接透出系统原生亮磨砂玻璃（无暗化叠层），与浅色纸张同走浅基调（深色前景）；
     * 仅深色外观走深基调。3D 桌面沙盘无系统亮玻璃背板，仍调用 [tone] 保持深色桌板基调。
     */
    fun planarTone(theme: CanvasTheme): CanvasTone =
        if (theme == CanvasTheme.DARK) CanvasTone.DARK else CanvasTone.LIGHT

    fun ratio(a: CanvasRgb, b: CanvasRgb): Double {
        val la = a.luminance
        val lb = b.luminance
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** ARGB 版本（忽略透明度）。 */
    fun ratio(a: Int, b: Int): Double = ratio(CanvasRgb.fromArgb(a), CanvasRgb.fromArgb(b))

    /** 用户选的颜色只当作色相：浅底上逐 1% 混黑、深底上逐 1% 混白，直到在参考底上达到这个用途的对比度。 */
    fun adapt(color: CanvasRgb, use: CanvasUse, tone: CanvasTone): CanvasRgb {
        val target = if (tone == CanvasTone.LIGHT) CanvasRgb.BLACK else CanvasRgb.WHITE
        val bg = tone.reference
        var step = 0
        var shown = color
        while (ratio(shown, bg) < use.minimumContrast && step < 100) {
            step++
            shown = color.mixed(target, step / 100.0)
        }
        return shown
    }

    /** 这个基调下、这个用途的显示值；[hexIntent] 是预设号或 `#rrggbb`。未设或认不出返回 null，调用方用主文字色。 */
    fun shown(hexIntent: String?, use: CanvasUse, tone: CanvasTone): CanvasRgb? =
        CanvasColors.rgb(hexIntent)?.let { adapt(it, use, tone) }

    /** 同 [shown]，返回不透明 ARGB。 */
    fun displayColor(hexIntent: String?, use: CanvasUse, tone: CanvasTone): Int? = shown(hexIntent, use, tone)?.argb

    // —— 中性色与几处固定配色（canvas.md「逐项配色」） ——

    /** 主文字色：深底白、浅底 `#1C1C1C`。没有颜色的东西都用它加透明度。 */
    fun ink(tone: CanvasTone): Int = if (tone == CanvasTone.LIGHT) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()

    /** 画布的纯色底；毛玻璃没有纯色底（窗口玻璃上叠 50% 黑），返回 null。 */
    fun solidBackground(theme: CanvasTheme): Int? = when (theme) {
        CanvasTheme.GLASS -> null
        CanvasTheme.LIGHT -> 0xFFFDFDFC.toInt()
        CanvasTheme.DARK -> 0xFF1C1C1F.toInt()
    }

    /** 毛玻璃上叠的黑的不透明度。 */
    const val GLASS_DIM = 0.5

    /** 便签底色：预设色与白混合 55%，三种外观下不变；认不出的颜色按默认黄。 */
    fun stickyFill(hexIntent: String?): Int =
        (CanvasColors.rgb(hexIntent) ?: CanvasColors.rgb(CanvasColors.defaultSticky)!!).mixed(CanvasRgb.WHITE, 0.55).argb

    /** 便签上的字：深灰，在所有便签底上 ≥ 9 : 1。 */
    const val STICKY_INK: Int = 0xFF1F1F1F.toInt()

    /** 「找不到文件」：深底系统橙，浅底加深到文字对比度。 */
    fun warning(tone: CanvasTone): Int {
        val orange = CanvasRgb(1.0, 0.62, 0.04)
        return if (tone == CanvasTone.LIGHT) adapt(orange, CanvasUse.TEXT, tone).argb else orange.argb
    }
}
