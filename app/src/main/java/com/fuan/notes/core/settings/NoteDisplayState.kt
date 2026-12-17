package com.fuan.notes.core.settings

/**
 * 单个窗口的显示与外观状态（当前窗口内的笔记、起始页、无限画布与外围 Chrome 共用）：
 * - 新窗口创建时从仓库 [AppSettings] 初始化；
 * - 调整时实时仅作用于当前窗口（不影响其他已开窗口），并通过 [applyTo] 写回 `.fuan/settings.json`
 *   （同步更新 `theme` 与 `canvasTheme`，保留画布专属 `canvasDotGrid`），供新窗口与下次启动自动恢复；
 * - 页面宽度提供「标准 ([NotePageWidth.STANDARD]) / 宽幅 ([NotePageWidth.WIDE])」二段切换；
 * - 窗口外观与 [CanvasTheme] 同源，提供「毛玻璃 / 浅色 / 深色」三档，
 *   旧配置中的 `sepia` 自动回落为浅色，`system` 映射为毛玻璃。
 */
data class NoteDisplayState(
    val bodyFontSize: Int = EditorTypography.DEFAULT,
    val theme: NoteTheme = NoteTheme.GLASS,
    val sourceMode: Boolean = false,
    val pageWidth: NotePageWidth = NotePageWidth.STANDARD,
) {
    val typography: EditorTypography get() = EditorTypography(bodyFontSize)
    val effectiveTheme: NoteTheme get() = resolve(theme)
    val canvasTheme: CanvasTheme get() = effectiveTheme.toCanvasTheme()
    val isGlass: Boolean get() = effectiveTheme == NoteTheme.GLASS

    /** 字号在离散滑块中的索引（0..7 对应 10..24 pt 步长 2 pt）。 */
    val fontStep: Int
        get() = ((bodyFontSize - EditorTypography.MIN) / EditorTypography.STEP).coerceIn(0, FONT_STEP_COUNT)

    fun withBodyFontSize(size: Int): NoteDisplayState = copy(bodyFontSize = EditorTypography.clamp(size))

    fun withFontStep(step: Int): NoteDisplayState =
        withBodyFontSize(EditorTypography.MIN + step.coerceIn(0, FONT_STEP_COUNT) * EditorTypography.STEP)

    fun withSourceMode(enabled: Boolean): NoteDisplayState = copy(sourceMode = enabled)

    fun withPageWidth(pageWidth: NotePageWidth): NoteDisplayState = copy(pageWidth = pageWidth)

    fun withTheme(theme: NoteTheme): NoteDisplayState = copy(theme = resolve(theme))

    /** 将当前窗口的显示与外观状态写回仓库 [AppSettings]（同步 `theme` 与 `canvasTheme`，保留 `canvasDotGrid` 不变），供新窗口与下次启动恢复。 */
    fun applyTo(settings: AppSettings): AppSettings = settings.copy(
        bodyFontSize = EditorTypography.clamp(bodyFontSize),
        theme = effectiveTheme,
        sourceMode = sourceMode,
        pageWidth = pageWidth,
        canvasTheme = canvasTheme,
    )

    companion object {
        const val FONT_STEP_COUNT: Int = (EditorTypography.MAX - EditorTypography.MIN) / EditorTypography.STEP

        val APPEARANCE_THEMES: List<NoteTheme> = CanvasTheme.entries.map { it.toNoteTheme() }
        val PAGE_WIDTHS: List<NotePageWidth> = listOf(NotePageWidth.STANDARD, NotePageWidth.WIDE)

        fun from(settings: AppSettings): NoteDisplayState = NoteDisplayState(
            bodyFontSize = EditorTypography.clamp(settings.bodyFontSize),
            theme = resolve(settings.theme),
            sourceMode = settings.sourceMode,
            pageWidth = settings.pageWidth,
        )

        private fun resolve(theme: NoteTheme): NoteTheme = when (theme.material) {
            NoteTheme.GLASS -> NoteTheme.GLASS
            NoteTheme.DARK -> NoteTheme.DARK
            else -> NoteTheme.LIGHT
        }
    }
}
