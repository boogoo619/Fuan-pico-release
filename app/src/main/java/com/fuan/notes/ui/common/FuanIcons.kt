package com.fuan.notes.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.filled.Gear as PicoGear
import com.pico.spatial.ui.design.icons.filled.PlayerContrastRatio
import com.pico.spatial.ui.design.icons.outlined.ArrowEllipse
import com.pico.spatial.ui.design.icons.outlined.ArrowOutsideUp
import com.pico.spatial.ui.design.icons.outlined.Check as PicoCheck
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.design.icons.outlined.Edit
import com.pico.spatial.ui.design.icons.outlined.Grid
import com.pico.spatial.ui.design.icons.outlined.Undo as PicoUndo

/**
 * PicoIcons 没有的图标（侧栏、关闭、齿轮、同步、星光等），按 PICO 线性图标的风格自绘：
 * 24 单位画布、1.8 线宽、圆头圆角。颜色由 `Icon` 的 tint 决定。
 * 对应 AVP 用的 SF Symbols，名字注在每个图标旁边。
 */
object FuanIcons {

    private fun icon(name: String, fill: Boolean = false, build: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = build,
            )
            .build()

    private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float) {
        moveTo(l + rad, t); lineTo(r - rad, t); arcTo(rad, rad, 0f, false, true, r, t + rad)
        lineTo(r, b - rad); arcTo(rad, rad, 0f, false, true, r - rad, b)
        lineTo(l + rad, b); arcTo(rad, rad, 0f, false, true, l, b - rad)
        lineTo(l, t + rad); arcTo(rad, rad, 0f, false, true, l + rad, t); close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy); arcTo(r, r, 0f, true, true, cx + r, cy); arcTo(r, r, 0f, true, true, cx - r, cy); close()
    }

    /** sidebar.left / sidebar.right (AI 右栏内嵌微星标) */
    val Sidebar = icon("Sidebar") { roundRect(3f, 5f, 21f, 19f, 3f); moveTo(9f, 5f); lineTo(9f, 19f); moveTo(5.5f, 8.5f); lineTo(6.5f, 8.5f); moveTo(5.5f, 11f); lineTo(6.5f, 11f) }
    val SidebarRight: ImageVector = ImageVector.Builder(name = "SidebarRight", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            roundRect(3f, 5f, 21f, 19f, 3f)
            moveTo(14.8f, 5f)
            lineTo(14.8f, 19f)
        }
        .path(fill = SolidColor(Color.Black)) {
            val cx = 17.9f
            val cy = 12f
            val r = 2.0f
            val w = 0.62f
            moveTo(cx, cy - r)
            lineTo(cx + w, cy - w)
            lineTo(cx + r, cy)
            lineTo(cx + w, cy + w)
            lineTo(cx, cy + r)
            lineTo(cx - w, cy + w)
            lineTo(cx - r, cy)
            lineTo(cx - w, cy - w)
            close()
        }
        .build()

    /** chevron.left / chevron.right */
    val ChevronLeft = icon("ChevronLeft") { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
    val ChevronRight = icon("ChevronRight") { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }

    /** xmark */
    val Close = icon("Close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }

    /** rectangle.split.3x1：并排对照 */
    val Compare = icon("Compare") { roundRect(2.5f, 6f, 21.5f, 18f, 2.5f); moveTo(8.8f, 6f); lineTo(8.8f, 18f); moveTo(15.2f, 6f); lineTo(15.2f, 18f) }

    /** gearshape -> 官方 PicoIcons.Filled.Gear */
    val Gear: ImageVector get() = PicoIcons.Filled.PicoGear

    /** arrow.triangle.2.circlepath -> 官方 PicoIcons.Outlined.ArrowEllipse */
    val Sync: ImageVector get() = PicoIcons.Outlined.ArrowEllipse

    /** sparkles：在星图中定位 */
    val Sparkles = icon("Sparkles") {
        moveTo(10f, 3.5f); lineTo(11.6f, 8.4f); lineTo(16.5f, 10f); lineTo(11.6f, 11.6f); lineTo(10f, 16.5f); lineTo(8.4f, 11.6f); lineTo(3.5f, 10f); lineTo(8.4f, 8.4f); close()
        moveTo(18f, 14.5f); lineTo(18.8f, 16.7f); lineTo(21f, 17.5f); lineTo(18.8f, 18.3f); lineTo(18f, 20.5f); lineTo(17.2f, 18.3f); lineTo(15f, 17.5f); lineTo(17.2f, 16.7f); close()
    }

    /** arrow.uturn.backward -> 官方 PicoIcons.Outlined.Undo / forward */
    val Undo: ImageVector get() = PicoIcons.Outlined.PicoUndo
    val Redo = icon("Redo") { moveTo(15f, 5f); lineTo(19.5f, 9.5f); lineTo(15f, 14f); moveTo(19.5f, 9.5f); lineTo(9.5f, 9.5f); arcTo(5f, 5f, 0f, false, false, 9.5f, 19.5f); lineTo(13f, 19.5f) }

    /** macwindow.badge.plus：在新窗口打开 / 移到新窗口 */
    val NewWindow = icon("NewWindow") { roundRect(3f, 5f, 17f, 17f, 2.5f); moveTo(3f, 9f); lineTo(17f, 9f); moveTo(19.5f, 14f); lineTo(19.5f, 21f); moveTo(16f, 17.5f); lineTo(23f, 17.5f) }

    /** square.on.square：同篇第二视图 */
    val Duplicate = icon("Duplicate") { roundRect(8f, 8f, 20f, 20f, 2.5f); moveTo(16f, 5.5f); lineTo(16f, 5.5f); moveTo(4f, 15.5f); lineTo(4f, 6.5f); arcTo(2.5f, 2.5f, 0f, false, true, 6.5f, 4f); lineTo(15.5f, 4f) }

    /** plus.square：在新标签页打开 */
    val NewTab = icon("NewTab") { roundRect(4f, 4f, 20f, 20f, 3f); moveTo(12f, 8f); lineTo(12f, 16f); moveTo(8f, 12f); lineTo(16f, 12f) }

    /** square.grid.3x3 -> 官方 PicoIcons.Outlined.Grid */
    val CanvasGrid: ImageVector get() = PicoIcons.Outlined.Grid

    /** circle.lefthalf.filled -> 官方 PicoIcons.Filled.PlayerContrastRatio */
    val Appearance: ImageVector get() = PicoIcons.Filled.PlayerContrastRatio

    /** square.and.pencil -> 官方 Edit；checkmark -> 官方 Check */
    val Compose: ImageVector get() = PicoIcons.Outlined.Edit
    val Check: ImageVector get() = PicoIcons.Outlined.PicoCheck

    /** chevron.backward：侧栏「上一级」 */
    val Back = ChevronLeft

    // —— 画布 ——

    /** note：便签（折角方块） */
    val Sticky = icon("Sticky") { moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 14f); lineTo(14f, 20f); lineTo(4f, 20f); close(); moveTo(20f, 14f); lineTo(14f, 14f); lineTo(14f, 20f) }

    /** 两个错开的对勾：选择模式（逐个勾选多个，AVP `CanvasMultiSelectIcon`） */
    val MultiSelect = icon("MultiSelect") { moveTo(2.5f, 11f); lineTo(6.5f, 15f); lineTo(14f, 6.5f); moveTo(9.5f, 14.5f); lineTo(12.5f, 17.5f); lineTo(21.5f, 7.5f) }

    /** arrow.up.right：连线 */
    val Connect = icon("Connect") { moveTo(6f, 18f); lineTo(18f, 6f); moveTo(9f, 6f); lineTo(18f, 6f); lineTo(18f, 15f) }

    /** 一小一大两个 A：字号（中文系统里系统的字号符号会变成汉字，AVP 也是自己画） */
    val FontSize = icon("FontSize") { moveTo(2.5f, 19f); lineTo(6f, 10f); lineTo(9.5f, 19f); moveTo(3.8f, 15.8f); lineTo(8.2f, 15.8f); moveTo(10.5f, 19f); lineTo(15.5f, 5f); lineTo(20.5f, 19f); moveTo(12.3f, 14.5f); lineTo(18.7f, 14.5f) }

    /** paintpalette：颜色 */
    val Palette = icon("Palette") {
        moveTo(12f, 3.5f); arcTo(8.5f, 8.5f, 0f, false, false, 12f, 20.5f); lineTo(13f, 20.5f); arcTo(1.8f, 1.8f, 0f, false, false, 13.6f, 17f)
        arcTo(1.8f, 1.8f, 0f, false, true, 15f, 14f); lineTo(17f, 14f); arcTo(3.5f, 3.5f, 0f, false, false, 20.5f, 10.5f); arcTo(7.5f, 7f, 0f, false, false, 12f, 3.5f); close()
        circle(8f, 10f, 1f); circle(11.5f, 7.5f, 1f); circle(15.5f, 8.5f, 1f)
    }

    /** square.3.layers.3d.top.filled / bottom：移到最前、移到最后 */
    val BringFront = icon("BringFront") { roundRect(4f, 4f, 15f, 15f, 2f); moveTo(18f, 9f); lineTo(20f, 9f); lineTo(20f, 20f); lineTo(9f, 20f); lineTo(9f, 18f) }
    val SendBack = icon("SendBack") { roundRect(9f, 9f, 20f, 20f, 2f); moveTo(6f, 15f); lineTo(4f, 15f); lineTo(4f, 4f); lineTo(15f, 4f); lineTo(15f, 6f) }

    /** arrow.up.left.and.arrow.down.right：尺寸 */
    val Resize = icon("Resize") { moveTo(5f, 5f); lineTo(19f, 19f); moveTo(5f, 11f); lineTo(5f, 5f); lineTo(11f, 5f); moveTo(13f, 19f); lineTo(19f, 19f); lineTo(19f, 13f) }

    /** text.bubble：连线标注 */
    val TextBubble = icon("TextBubble") { roundRect(3f, 4f, 21f, 16f, 3f); moveTo(8f, 16f); lineTo(8f, 20f); lineTo(12f, 16f); moveTo(7f, 8.5f); lineTo(17f, 8.5f); moveTo(7f, 11.5f); lineTo(13f, 11.5f) }

    /** arrow.right / minus / arrow.left.and.right：箭头三种样式 */
    val ArrowEnd = icon("ArrowEnd") { moveTo(4f, 12f); lineTo(20f, 12f); moveTo(14f, 6f); lineTo(20f, 12f); lineTo(14f, 18f) }
    val ArrowNone = icon("ArrowNone") { moveTo(4f, 12f); lineTo(20f, 12f) }
    val ArrowBoth = icon("ArrowBoth") { moveTo(4f, 12f); lineTo(20f, 12f); moveTo(15f, 7f); lineTo(20f, 12f); lineTo(15f, 17f); moveTo(9f, 7f); lineTo(4f, 12f); lineTo(9f, 17f) }

    /** rectangle.dashed：成组 */
    val Group = icon("Group") {
        // 虚线框：四条边各断成两段
        moveTo(3f, 5f); lineTo(3f, 9f); moveTo(3f, 15f); lineTo(3f, 19f); lineTo(7f, 19f); moveTo(10f, 19f); lineTo(14f, 19f); moveTo(17f, 19f); lineTo(21f, 19f); lineTo(21f, 15f)
        moveTo(21f, 9f); lineTo(21f, 5f); lineTo(17f, 5f); moveTo(14f, 5f); lineTo(10f, 5f); moveTo(7f, 5f); lineTo(3f, 5f); moveTo(3f, 11.5f); lineTo(3f, 12.5f); moveTo(21f, 11.5f); lineTo(21f, 12.5f)
    }

    /** arrow.up.forward.square -> 官方 PicoIcons.Outlined.ArrowOutsideUp */
    val OpenAside: ImageVector get() = PicoIcons.Outlined.ArrowOutsideUp

    /** doc.on.clipboard：粘贴 */
    val Paste = icon("Paste") { roundRect(5f, 5f, 19f, 21f, 2.5f); roundRect(9f, 3f, 15f, 7f, 1.5f); moveTo(9f, 12f); lineTo(15f, 12f); moveTo(9f, 16f); lineTo(13f, 16f) }

    /** arrow.up.left.and.down.right.magnifyingglass：适应全部 */
    val FitAll = icon("FitAll") { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f); moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f); moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f); moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f); roundRect(8.5f, 8.5f, 15.5f, 15.5f, 1.5f) }

    /** cube -> 官方 PicoIcons.Outlined.Cube */
    val Stage: ImageVector get() = PicoIcons.Outlined.Cube

    /** camera：拍照（经典线性相机轮廓 + 中央圆形镜头） */
    val Camera = icon("Camera") {
        // 机身外框 + 顶部梯形取景器凸台（闭合）
        moveTo(5.5f, 7.5f)
        lineTo(7.5f, 7.5f)
        lineTo(9.2f, 4.8f)
        lineTo(14.8f, 4.8f)
        lineTo(16.5f, 7.5f)
        lineTo(18.5f, 7.5f)
        arcTo(2.5f, 2.5f, 0f, false, true, 21f, 10f)
        lineTo(21f, 17f)
        arcTo(2.5f, 2.5f, 0f, false, true, 18.5f, 19.5f)
        lineTo(5.5f, 19.5f)
        arcTo(2.5f, 2.5f, 0f, false, true, 3f, 17f)
        lineTo(3f, 10f)
        arcTo(2.5f, 2.5f, 0f, false, true, 5.5f, 7.5f)
        close()
        // 中央圆形镜头（与上下机身边缘保持均衡净空）
        circle(12f, 13.5f, 3.2f)
    }

    /** 实心圆点：颜色菜单里的色点（tint 给颜色） */
    val Dot = icon("Dot", fill = true) { circle(12f, 12f, 7f) }

    /** circle.slash：颜色「无」 */
    val NoColor = icon("NoColor") { circle(12f, 12f, 7.5f); moveTo(6.7f, 17.3f); lineTo(17.3f, 6.7f) }

    /** circle：绘制圆形 */
    val DrawCircle = icon("DrawCircle") { circle(12f, 12f, 7.5f) }

    /** eraser：经典 45° 斜放双段橡皮擦轮廓与擦痕 */
    val Eraser = icon("Eraser") {
        // 斜向橡皮主体轮廓
        moveTo(15.2f, 4.3f)
        lineTo(19.7f, 8.8f)
        arcTo(1.6f, 1.6f, 0f, false, true, 19.7f, 11.1f)
        lineTo(11.3f, 19.5f)
        lineTo(6.5f, 19.5f)
        lineTo(4.3f, 17.3f)
        arcTo(1.6f, 1.6f, 0f, false, true, 4.3f, 15.0f)
        lineTo(12.9f, 4.3f)
        arcTo(1.6f, 1.6f, 0f, false, true, 15.2f, 4.3f)
        close()
        // 中段分界线
        moveTo(8.5f, 10.7f); lineTo(14.0f, 16.2f)
        // 底部擦痕短线
        moveTo(11.3f, 19.5f); lineTo(20.0f, 19.5f)
    }

    /** 正文显示「排版」：层次分明的标题行 + 两行正文 */
    val FormattedView = icon("FormattedView") {
        roundRect(4f, 3.5f, 20f, 20.5f, 2.5f)
        moveTo(7.5f, 8.5f); lineTo(13.5f, 8.5f)
        moveTo(7.5f, 12.5f); lineTo(16.5f, 12.5f)
        moveTo(7.5f, 16.5f); lineTo(15f, 16.5f)
    }

    /** 正文显示「源码」：</> 代码标记 */
    val SourceCode = icon("SourceCode") {
        moveTo(8.5f, 7.5f); lineTo(3.5f, 12f); lineTo(8.5f, 16.5f)
        moveTo(15.5f, 7.5f); lineTo(20.5f, 12f); lineTo(15.5f, 16.5f)
        moveTo(13.5f, 6f); lineTo(10.5f, 18f)
    }

    /** 矩阵模式彩蛋「白兔」（Follow the white rabbit）：极简几何双耳兔头 */
    val WhiteRabbit = icon("WhiteRabbit") {
        // 左耳
        moveTo(9.5f, 11.2f)
        curveTo(8.2f, 7.8f, 7.6f, 3.4f, 9.2f, 2.8f)
        curveTo(10.8f, 2.3f, 11.4f, 6.8f, 11.3f, 10.6f)
        // 右耳
        moveTo(12.7f, 10.6f)
        curveTo(12.6f, 6.8f, 13.2f, 2.3f, 14.8f, 2.8f)
        curveTo(16.4f, 3.4f, 15.8f, 7.8f, 14.5f, 11.2f)
        // 圆润头部轮廓
        moveTo(9.5f, 11.2f)
        curveTo(6.2f, 12.2f, 5.5f, 16.2f, 7.6f, 18.8f)
        curveTo(9.2f, 20.6f, 14.8f, 20.6f, 16.4f, 18.8f)
        curveTo(18.5f, 16.2f, 17.8f, 12.2f, 14.5f, 11.2f)
        // 眉心微连与双眼 / 小鼻点
        moveTo(11.3f, 10.6f); lineTo(12.7f, 10.6f)
        moveTo(9.5f, 14.8f); lineTo(9.5f, 15.1f)
        moveTo(14.5f, 14.8f); lineTo(14.5f, 15.1f)
        moveTo(11.4f, 17.1f); lineTo(12f, 17.6f); lineTo(12.6f, 17.1f)
    }

    /** 抓手平移（四向十字平移箭头） */
    val HandPan = icon("HandPan") {
        moveTo(12f, 3f); lineTo(12f, 21f)
        moveTo(3f, 12f); lineTo(21f, 12f)
        moveTo(9.5f, 5.5f); lineTo(12f, 3f); lineTo(14.5f, 5.5f)
        moveTo(9.5f, 18.5f); lineTo(12f, 21f); lineTo(14.5f, 18.5f)
        moveTo(5.5f, 9.5f); lineTo(3f, 12f); lineTo(5.5f, 14.5f)
        moveTo(18.5f, 9.5f); lineTo(21f, 12f); lineTo(18.5f, 14.5f)
    }

    /** doc.text、photo、folder、magnifyingglass 等用 PicoIcons 自带的。 */
}
