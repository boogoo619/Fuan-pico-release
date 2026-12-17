package com.fuan.notes.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 浮案（FUAN）PICO 端唯一色彩真值（方案 A：星海钴蓝一体系）。
 *
 * 严格分为四层：
 * 1. 中性载体（雾白 / 曜石黑 / 空间暗室与角标）；
 * 2. 唯一主操作与链接色（星海钴蓝 `#3377FF` + `#245DA6` / `#9BC7FF`）；
 * 3. 克制语义状态色（浅/亮玻璃 vs 深/透视双态配对，含冰青蓝 AI 原位 Diff、冷静玉青就绪、琥珀警告、珊瑚红危险）；
 * 4. 内容域与彩蛋豁免常量（Markdown 高亮、源码白兔微光）。
 *
 * 禁止在业务 UI 文件顶部另行硬编码 `Color(0xFF...)`；禁止在亮底裸用 `PicoTheme.colorScheme.passable`（`#B3FF66`）。
 */
object FuanColors {

    // —— 1. 中性载体（雾白 / 曜石黑 / 空间暗室） ——

    val MistWhite = Color(0xFFFDFDFC)
    val WarmGray = Color(0xFFFBF8F3)
    val WhiteBar = Color(0xFFF3F3F1)
    val WhitePopup = Color(0xFFF7F7F5)
    val DarkInk = Color(0xFF1C1C1C)

    val InkBlack = Color(0xFF1C1C1F)
    val BlackBar = Color(0xFF161619)
    val BlackPopup = Color(0xFF242429)
    val LightInk = Color(0xFFF2F2F3)

    val ElevatedTabLight = Color(0xFFEAEAEF)
    val ElevatedTabDark = Color(0xFF34343B)

    const val DARK_SCRIM_BASE_ARGB: Int = 0xFF121418.toInt()
    val DarkroomBackdrop = Color(0xF0121418)
    val PreviewScrim = Color(0xD9121418)
    const val MEDIA_BADGE_ARGB: Int = 0xC8121418.toInt()
    val MediaBadgeBg = Color(MEDIA_BADGE_ARGB)
    val CameraPreviewCardBg = Color(0xB8121418)
    val DarkStageBase = BlackBar
    val DarkFloatingSurface = BlackPopup

    // —— 2. 唯一主操作与链接色（Spatial Cobalt） ——

    const val PRIMARY_ACTION_ARGB: Int = 0xFF3377FF.toInt()
    val PrimaryActionFill = Color(PRIMARY_ACTION_ARGB)
    val OnPrimaryAction = Color.White

    val LinkLight = Color(0xFF245DA6)
    val LinkDark = Color(0xFF9BC7FF)
    const val STICKY_LINK_ARGB: Int = 0xFF1A4DBF.toInt()
    val StickyLink = Color(STICKY_LINK_ARGB)

    val UnresolvedLight = Color(0xFFB4561B)
    val UnresolvedDark = Color(0xFFF2A65A)

    /** 仅限 `#标签` 文本与属性胶囊，严禁挪作确认/操作按钮底色。 */
    val TagLight = Color(0xFF0C6658)
    val TagDark = Color(0xFF8ED7C9)

    // —— 3. 语义状态色（浅/玻璃 vs 深/透视双态配对） ——

    // AI 脉动 & 正文原位新增 Diff（冰青蓝 Glacier Cyan）
    val AiAccentLight = Color(0xFF086375)
    const val AI_ACCENT_DARK_ARGB: Int = 0xFF4CC9E0.toInt()
    val AiAccentDark = Color(AI_ACCENT_DARK_ARGB)
    val AiTintLight = AiAccentLight.copy(alpha = 0.12f)
    val AiTintDark = AiAccentDark.copy(alpha = 0.16f)
    val AiBorderLight = AiAccentLight.copy(alpha = 0.55f)
    val AiBorderDark = AiAccentDark.copy(alpha = 0.62f)
    val AiTagTextDark = Color(0xFF7CE0F2)

    fun aiAccent(isDark: Boolean): Color = if (isDark) AiAccentDark else AiAccentLight
    fun aiTint(isDark: Boolean): Color = if (isDark) AiTintDark else AiTintLight
    fun aiBorder(isDark: Boolean): Color = if (isDark) AiBorderDark else AiBorderLight
    fun aiTagText(isDark: Boolean): Color = if (isDark) AiTagTextDark else AiAccentLight

    // 成功 / 就绪 / 水平仪水平态（冷静玉青 Calm Jade）
    val SuccessLight = Color(0xFF0C6658)
    val SuccessDark = Color(0xFF3EC9A7)

    fun success(isDark: Boolean): Color = if (isDark) SuccessDark else SuccessLight

    // 警告 / 冲突（Amber）
    val WarningLight = Color(0xFF9A4806)
    val WarningDark = Color(0xFFF5B731)

    fun warning(isDark: Boolean): Color = if (isDark) WarningDark else WarningLight

    // 错误 / 危险 / 删除（Coral Red）
    const val DANGER_CONTROL_ARGB: Int = 0xFFFF4D4D.toInt()
    val DangerControl = Color(DANGER_CONTROL_ARGB)
    val DangerTextLight = Color(0xFFB42318)
    val DangerTextDark = Color(0xFFFF7872)
    val DangerAccentLight = Color(0xFFE04840)
    val DangerAccentDark = Color(0xFFFF5C57)
    val DangerTintLight = DangerAccentLight.copy(alpha = 0.12f)
    val DangerTintDark = DangerAccentDark.copy(alpha = 0.18f)
    val DangerBorderLight = DangerAccentLight.copy(alpha = 0.55f)
    val DangerBorderDark = DangerAccentDark.copy(alpha = 0.62f)
    val DangerSurfaceDark = Color(0xCC8F1D1D)

    fun dangerText(isDark: Boolean): Color = if (isDark) DangerTextDark else DangerTextLight
    fun dangerTint(isDark: Boolean): Color = if (isDark) DangerTintDark else DangerTintLight
    fun dangerBorder(isDark: Boolean): Color = if (isDark) DangerBorderDark else DangerBorderLight

    // —— 4. 内容域与彩蛋豁免 ——

    const val HIGHLIGHT_FILL_ARGB: Int = 0x66FFD54F
    val HighlightFill = Color(HIGHLIGHT_FILL_ARGB)
    val MatrixEggGreen = Color(0xFF18D97A)
}
