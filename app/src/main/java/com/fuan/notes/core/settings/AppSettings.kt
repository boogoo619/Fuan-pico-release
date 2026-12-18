package com.fuan.notes.core.settings

import com.fuan.notes.core.json.Json
import kotlin.math.roundToInt

/**
 * 编辑器排版：全部字号由正文字号按比例推出（标题、代码、frontmatter、行高），
 * 调一个数就能整体缩放。数值与 AVP `EditorTypography` 一致（10–24、步长 2、缺省 16）。单位 sp。
 */
data class EditorTypography(val body: Int) {
    val lineHeight: Float get() = body * 1.65f
    val title: Float get() = body * 1.7f
    val code: Float get() = body * 0.9f
    val frontmatter: Float get() = body * 0.8f

    /** 阅读态的标题倍数，与 AVP 正文 CSS 一致（h1–h6：1.9 / 1.55 / 1.3 / 1.16 / 1.08 / 1）。 */
    fun readerHeading(level: Int): Float = body * when (level) {
        1 -> 1.9f
        2 -> 1.55f
        3 -> 1.3f
        4 -> 1.16f
        5 -> 1.08f
        else -> 1f
    }

    /** 源码态的标题倍数（AVP `EditorTypography.heading`）。 */
    fun heading(level: Int): Float = body * when (level) {
        1 -> 1.5f
        2 -> 1.3f
        3 -> 1.15f
        else -> 1.05f
    }

    companion object {
        const val MIN = 10
        const val MAX = 24
        const val STEP = 2
        const val DEFAULT = 16

        fun clamp(size: Int): Int = (((size - MIN).toFloat() / STEP).roundToInt() * STEP + MIN).coerceIn(MIN, MAX)
    }
}

/** 笔记的页面主题（`rawValue` 写入 settings.json，与 AVP `NoteTheme` 相同）。 */
enum class NoteTheme(val raw: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark"), SEPIA("sepia"), GLASS("glass");

    /** 外壳里「跟随系统」按毛玻璃显示（AVP `prototypeMaterial`）。 */
    val material: NoteTheme get() = if (this == SYSTEM) GLASS else this

    /** 映射为窗口统一的三档外观（`system` → 毛玻璃，`sepia` → 浅色）。 */
    fun toCanvasTheme(): CanvasTheme = when (material) {
        GLASS -> CanvasTheme.GLASS
        DARK -> CanvasTheme.DARK
        else -> CanvasTheme.LIGHT
    }

    /** 与 [CanvasTheme.label] 同源的显示文案。 */
    val appearanceLabel: String get() = toCanvasTheme().label

    companion object {
        fun of(raw: String?): NoteTheme = entries.firstOrNull { it.raw == raw } ?: SYSTEM
    }
}

/** 窗口统一三档外观（PICO 笔记/画布共用「毛玻璃 · 浅色 · 深色」名称与顺序的唯一数据源；`raw` 与 AVP `CanvasTheme` 相同）。 */
enum class CanvasTheme(val raw: String, val label: String) {
    GLASS("glass", "毛玻璃"), LIGHT("light", "浅色"), DARK("dark", "深色");

    fun toNoteTheme(): NoteTheme = when (this) {
        GLASS -> NoteTheme.GLASS
        LIGHT -> NoteTheme.LIGHT
        DARK -> NoteTheme.DARK
    }

    companion object {
        fun of(raw: String?): CanvasTheme = entries.firstOrNull { it.raw == raw } ?: GLASS
    }
}

/** 笔记页面宽度（`raw` 写入 settings.json，见 `docs/features/note-reading-editing.md`「页面宽度与页边距」）。 */
enum class NotePageWidth(val raw: String, val label: String) {
    STANDARD("standard", "标准"),
    WIDE("wide", "宽幅");

    companion object {
        fun of(raw: String?): NotePageWidth = entries.firstOrNull { it.raw == raw } ?: STANDARD
    }
}

/**
 * 应用设置，存于仓库的 `.fuan/settings.json`，格式与 AVP 相同：
 * `{"version":1,"bodyFontSize":16,"theme":"system","sourceMode":false,"pageWidth":"standard","canvasTheme":"glass","canvasDotGrid":true}`。
 * 未知字段忽略，缺失或损坏时用默认值。
 */
data class AppSettings(
    val bodyFontSize: Int = EditorTypography.DEFAULT,
    val theme: NoteTheme = NoteTheme.SYSTEM,
    /** 正文显示「源码」而不是「排版」。 */
    val sourceMode: Boolean = false,
    val pageWidth: NotePageWidth = NotePageWidth.STANDARD,
    val canvasTheme: CanvasTheme = CanvasTheme.GLASS,
    val canvasDotGrid: Boolean = true,
    /** 被用户在设置中关闭的内置技能 id 集合。 */
    val disabledBuiltInSkills: Set<String> = emptySet(),
) {

    val typography: EditorTypography get() = EditorTypography(bodyFontSize)

    fun withBodyFontSize(size: Int) = copy(bodyFontSize = EditorTypography.clamp(size))

    fun encode(): String {
        val base = LinkedHashMap<String, Any?>(8).apply {
            put("version", 1)
            put("bodyFontSize", bodyFontSize)
            put("theme", theme.raw)
            put("sourceMode", sourceMode)
            put("pageWidth", pageWidth.raw)
            put("canvasTheme", canvasTheme.raw)
            put("canvasDotGrid", canvasDotGrid)
            if (disabledBuiltInSkills.isNotEmpty()) {
                put("disabledBuiltInSkills", disabledBuiltInSkills.sorted())
            }
        }
        return Json.write(base) + "\n"
    }

    companion object {
        const val FILE = ".fuan/settings.json"

        fun decode(text: String?): AppSettings {
            val obj = text?.let { runCatching { Json.parse(it) }.getOrNull() } as? Map<*, *> ?: return AppSettings()
            val size = (obj["bodyFontSize"] as? Number)?.toInt()?.let(EditorTypography::clamp) ?: EditorTypography.DEFAULT
            val disabled = (obj["disabledBuiltInSkills"] as? List<*>)
                ?.filterIsInstance<String>()
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
            return AppSettings(
                bodyFontSize = size,
                theme = NoteTheme.of(obj["theme"] as? String),
                sourceMode = obj["sourceMode"] as? Boolean ?: false,
                pageWidth = NotePageWidth.of(obj["pageWidth"] as? String),
                canvasTheme = CanvasTheme.of(obj["canvasTheme"] as? String),
                canvasDotGrid = obj["canvasDotGrid"] as? Boolean ?: true,
                disabledBuiltInSkills = disabled,
            )
        }
    }
}
