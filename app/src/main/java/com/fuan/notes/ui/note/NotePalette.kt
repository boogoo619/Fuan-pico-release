package com.fuan.notes.ui.note

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.fuan.notes.core.settings.NoteTheme
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.foundation.vibrant.withVibrant

/**
 * 笔记页面的配色。纸色与 AVP `NoteThemeStyle` 相同（白色 #FDFDFC、黑色 #1C1C1F；保留暖灰 #FBF8F3 供共享对比度单测兼容），
 * 链接与标签色取自 AVP 正文 CSS（浅底 #245DA6 / #166659，深底 #9BC7FF / #8ED7C9），次要色为文字色 62%。
 *
 * 毛玻璃：PICO 窗口自带系统玻璃材质，卡片不铺底。
 */
data class NotePalette(
    /** null 表示不铺底（毛玻璃）。 */
    val background: Color?,
    val text: Color,
    val secondary: Color,
    val marker: Color,
    val link: Color,
    val unresolved: Color,
    val tag: Color,
    val codeBackground: Color,
    val rule: Color,
    val isDark: Boolean,
    /** 笔记属性：胶囊文字与底色、摘要 / 展开区文字、「更多」是否加下划线。 */
    val chipText: Color = tag,
    val chipFill: Color = tag.copy(alpha = 0.13f),
    val propsText: Color = secondary,
    val propsMore: Color = link,
    val propsMoreUnderline: Boolean = false,
) {
    companion object {
        val MistWhite = FuanColors.MistWhite
        val WarmGray = FuanColors.WarmGray
        val InkBlack = FuanColors.InkBlack
        val GlassChipText = FuanColors.TagLight
        val GlassChipFill = Color.White.copy(alpha = 0.70f)

        private fun paper(bg: Color, dark: Boolean): NotePalette {
            val text = if (dark) FuanColors.LightInk else FuanColors.DarkInk
            return NotePalette(
                background = bg,
                text = text,
                secondary = text.copy(alpha = 0.62f),
                marker = text.copy(alpha = 0.35f),
                link = if (dark) FuanColors.LinkDark else FuanColors.LinkLight,
                unresolved = if (dark) FuanColors.UnresolvedDark else FuanColors.UnresolvedLight,
                tag = if (dark) FuanColors.TagDark else FuanColors.TagLight,
                codeBackground = text.copy(alpha = 0.07f),
                rule = text.copy(alpha = 0.15f),
                isDark = dark,
            )
        }

        @Composable
        fun of(theme: NoteTheme): NotePalette = forTheme(theme)

        /** 与 [of] 相同，不依赖 Compose（对比度测试用）。 */
        fun forTheme(theme: NoteTheme): NotePalette = when (theme.material) {
            NoteTheme.LIGHT -> paper(MistWhite, false)
            NoteTheme.SEPIA -> paper(WarmGray, false)
            NoteTheme.DARK -> paper(InkBlack, true)
            // 毛玻璃：PICO 窗口玻璃偏亮，正文用深色字。PICO 会给玻璃上的文字套 vibrant 混合，
            // 彩色的链接、标签会被混成灰色，所以正文区关掉 vibrant（见 glassText），颜色按纸张浅色处理
            // 笔记属性在亮玻璃上：胶囊为白色 70% 半透明底 + 标签色字，摘要用正文 85%，「更多」同摘要色加下划线
            //（note-reading-editing.md 平台差异「PICO 的笔记属性」；纸张的淡填充与 62% 次要色在亮玻璃上不到 4.5 : 1）
            else -> paper(MistWhite, false).let { p ->
                val props = p.text.copy(alpha = 0.85f)
                p.copy(
                    background = null,
                    codeBackground = Color.Black.copy(alpha = 0.06f),
                    chipText = GlassChipText,
                    chipFill = GlassChipFill,
                    propsText = props,
                    propsMore = props,
                    propsMoreUnderline = true,
                )
            }
        }
    }
}

/** 毛玻璃页面上关掉 vibrant 混合，链接与标签保留颜色（PICO 缺省会把玻璃上的文字混成灰阶）。 */
fun androidx.compose.ui.Modifier.glassText(palette: NotePalette): androidx.compose.ui.Modifier =
    if (palette.background == null) this.then(androidx.compose.ui.Modifier.vibrantEffect(Vibrant.None)) else this

/**
 * 单个窗口全部外围 Chrome（左侧独立 `Subwindow` 侧栏、顶部标签栏、底部三岛工具栏、全部底栏弹出浮层与起始页）的统一联动色板：
 * - 毛玻璃态（`isPaper == false`）：各外围表面均保持 `null`，完全透出 PICO OS 6 系统原生磨砂玻璃；
 * - 白色纸张（`NoteTheme.LIGHT`）：主正文 `#FDFDFC`，侧栏 `#F3F3F1`，悬浮弹层 `#F7F7F5` 配纯白卡片；
 *   顶部标签栏与底部三岛工具栏通过 [forAugmentBar] 保持系统毛玻璃态；
 * - 黑色纸张（`NoteTheme.DARK`）：主正文 `#1C1C1F`，侧栏与顶/底栏 `#161619`，悬浮弹层提亮一层 `#242429` 以在 3D 空间与黑底正文拉开前后层次。
 */
data class WindowChromePalette(
    /** null 表示毛玻璃态，透出 `Subwindow` 系统 `Material.Regular` 玻璃。 */
    val sidebarSurface: Color?,
    /** null 表示毛玻璃态，透出顶栏 `Augment` / 底栏三岛系统玻璃。 */
    val barSurface: Color?,
    val barBorder: Color,
    /** null 表示毛玻璃态，透出 `SpatialPopup` 系统 `Material.Thick` 玻璃。 */
    val popupSurface: Color?,
    val popupBorder: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val disabled: Color,
    val divider: Color,
    val accentLink: Color,
    val selectedRow: Color,
    val activePillFill: Color,
    val activePillContent: Color,
    val cardFill: Color,
    val controlFill: Color,
    val closeButtonFill: Color,
    val segmentTrack: Color,
    val segmentSelectedFill: Color,
    val segmentSelectedText: Color,
    val segmentUnselectedText: Color,
    val sliderTrack: Color,
    val sliderProgress: Color,
    val sliderThumb: Color,
    val sliderDot: Color,
    val fieldBackground: Color,
    val fieldFocused: Color,
    val tabActiveFill: Color,
    val tabActiveText: Color,
    val tabInactiveFill: Color,
    val tabInactiveText: Color,
    val tabCloseFill: Color,
    val tabCloseIcon: Color,
    val micIdleContainer: Color,
    val micIdleContent: Color,
    val micDisabledContainer: Color,
    val micDisabledContent: Color,
    val dimScrim: Color,
    val isDark: Boolean,
) {
    val isPaper: Boolean get() = barSurface != null

    /** 顶部标签栏与底部三岛工具栏是否切至纸张底面：仅黑色主题随窗口切深色，白色与毛玻璃主题保持系统毛玻璃态。 */
    val usesPaperAugmentBar: Boolean get() = isPaper && isDark

    /** 顶部标签栏与底部三岛工具栏自身使用的色板；向上弹出的面板仍由调用方保留窗口原 [WindowChromePalette]。 */
    @Composable
    fun forAugmentBar(): WindowChromePalette =
        if (usesPaperAugmentBar || !isPaper) this else of(NoteTheme.GLASS)

    companion object {
        val WhiteBar = FuanColors.WhiteBar
        val WhitePopup = FuanColors.WhitePopup
        val BlackBar = FuanColors.BlackBar
        val BlackPopup = FuanColors.BlackPopup

        private val DarkInk = FuanColors.DarkInk
        private val LightInk = FuanColors.LightInk
        private val MicDarkFill = Color(0xFF0E0E0E).withVibrant(Vibrant.None)
        private val MicLightFill = FuanColors.LightInk.withVibrant(Vibrant.None)

        @Composable
        fun of(theme: NoteTheme): WindowChromePalette {
            val mat = theme.material
            if (mat == NoteTheme.GLASS) {
                val c = PicoTheme.colorScheme
                return WindowChromePalette(
                    sidebarSurface = null,
                    barSurface = null,
                    barBorder = Color.Transparent,
                    popupSurface = null,
                    popupBorder = Color.Transparent,
                    primary = c.labelPrimary,
                    secondary = c.labelSecondary,
                    tertiary = c.labelTertiary,
                    disabled = c.labelQuaternary,
                    divider = c.dividerLine,
                    accentLink = FuanColors.LinkLight,
                    selectedRow = c.fillSecondary,
                    activePillFill = c.fillSecondary,
                    activePillContent = c.labelPrimary,
                    cardFill = c.fillLight,
                    controlFill = c.fillTertiary,
                    closeButtonFill = c.fillTertiary,
                    segmentTrack = c.fillTertiary,
                    segmentSelectedFill = c.fillSecondary,
                    segmentSelectedText = c.labelPrimary,
                    segmentUnselectedText = c.labelTertiary,
                    sliderTrack = c.fillTertiary,
                    sliderProgress = Color.White,
                    sliderThumb = Color.White,
                    sliderDot = c.labelQuaternary,
                    fieldBackground = c.fillTertiary,
                    fieldFocused = c.fillSecondary,
                    tabActiveFill = Color.White,
                    tabActiveText = Color.Black,
                    tabInactiveFill = Color.Black.copy(alpha = 0.12f),
                    tabInactiveText = c.labelPrimary,
                    tabCloseFill = Color.Black.copy(alpha = 0.10f),
                    tabCloseIcon = Color.Black,
                    micIdleContainer = MicDarkFill,
                    micIdleContent = c.labelPrimaryLight,
                    micDisabledContainer = Color(0x471E1E1E).withVibrant(Vibrant.None),
                    micDisabledContent = Color(0xB3FFFFFF).withVibrant(Vibrant.None),
                    dimScrim = Color.Black.copy(alpha = 0.28f),
                    isDark = false,
                )
            }
            return forPaperTheme(mat)
        }

        /** 非 Compose 纸张外围色板（白色 / 黑色，供对比度单测与 [of] 共用；旧 `SEPIA` 回落白色）。 */
        fun forPaperTheme(theme: NoteTheme): WindowChromePalette = when (theme.material) {
            NoteTheme.DARK -> WindowChromePalette(
                sidebarSurface = BlackBar,
                barSurface = BlackBar,
                barBorder = Color.White.copy(alpha = 0.11f),
                popupSurface = BlackPopup,
                popupBorder = Color.White.copy(alpha = 0.13f),
                primary = LightInk,
                secondary = LightInk.copy(alpha = 0.72f),
                tertiary = LightInk.copy(alpha = 0.56f),
                disabled = LightInk.copy(alpha = 0.34f),
                divider = Color.White.copy(alpha = 0.11f),
                accentLink = FuanColors.LinkDark,
                selectedRow = Color.White.copy(alpha = 0.13f),
                activePillFill = Color.White.copy(alpha = 0.18f),
                activePillContent = Color.White,
                cardFill = Color.White.copy(alpha = 0.08f),
                controlFill = Color.White.copy(alpha = 0.11f),
                closeButtonFill = Color.White.copy(alpha = 0.11f),
                segmentTrack = Color.White.copy(alpha = 0.08f),
                segmentSelectedFill = Color.White.copy(alpha = 0.16f),
                segmentSelectedText = Color.White,
                segmentUnselectedText = LightInk.copy(alpha = 0.72f),
                sliderTrack = Color.White.copy(alpha = 0.18f),
                sliderProgress = Color.White.copy(alpha = 0.85f),
                sliderThumb = Color.White,
                sliderDot = Color.White.copy(alpha = 0.34f),
                fieldBackground = Color.White.copy(alpha = 0.09f),
                fieldFocused = Color.White.copy(alpha = 0.16f),
                tabActiveFill = Color.White.copy(alpha = 0.20f),
                tabActiveText = Color.White,
                tabInactiveFill = Color.White.copy(alpha = 0.07f),
                tabInactiveText = LightInk.copy(alpha = 0.74f),
                tabCloseFill = Color.White.copy(alpha = 0.14f),
                tabCloseIcon = Color.White,
                micIdleContainer = MicLightFill,
                micIdleContent = BlackBar,
                micDisabledContainer = Color.White.copy(alpha = 0.16f).withVibrant(Vibrant.None),
                micDisabledContent = LightInk.copy(alpha = 0.45f).withVibrant(Vibrant.None),
                dimScrim = Color.Black.copy(alpha = 0.42f),
                isDark = true,
            )
            else -> WindowChromePalette(
                sidebarSurface = WhiteBar,
                barSurface = WhiteBar,
                barBorder = DarkInk.copy(alpha = 0.09f),
                popupSurface = WhitePopup,
                popupBorder = DarkInk.copy(alpha = 0.10f),
                primary = DarkInk,
                secondary = DarkInk.copy(alpha = 0.66f),
                tertiary = DarkInk.copy(alpha = 0.50f),
                disabled = DarkInk.copy(alpha = 0.32f),
                divider = DarkInk.copy(alpha = 0.10f),
                accentLink = Color(0xFF245DA6),
                selectedRow = DarkInk.copy(alpha = 0.08f),
                activePillFill = Color.White,
                activePillContent = DarkInk,
                cardFill = Color.White,
                controlFill = DarkInk.copy(alpha = 0.07f),
                closeButtonFill = DarkInk.copy(alpha = 0.08f),
                segmentTrack = DarkInk.copy(alpha = 0.07f),
                segmentSelectedFill = Color.White,
                segmentSelectedText = DarkInk,
                segmentUnselectedText = DarkInk.copy(alpha = 0.70f),
                sliderTrack = DarkInk.copy(alpha = 0.14f),
                sliderProgress = DarkInk.copy(alpha = 0.78f),
                sliderThumb = Color.White,
                sliderDot = DarkInk.copy(alpha = 0.30f),
                fieldBackground = DarkInk.copy(alpha = 0.06f),
                fieldFocused = Color.White,
                tabActiveFill = Color.White,
                tabActiveText = DarkInk,
                tabInactiveFill = DarkInk.copy(alpha = 0.07f),
                tabInactiveText = DarkInk.copy(alpha = 0.72f),
                tabCloseFill = DarkInk.copy(alpha = 0.10f),
                tabCloseIcon = DarkInk,
                micIdleContainer = MicDarkFill,
                micIdleContent = Color.White,
                micDisabledContainer = Color(0x471E1E1E).withVibrant(Vibrant.None),
                micDisabledContent = Color(0xB3FFFFFF).withVibrant(Vibrant.None),
                dimScrim = Color.Black.copy(alpha = 0.24f),
                isDark = false,
            )
        }
    }
}
