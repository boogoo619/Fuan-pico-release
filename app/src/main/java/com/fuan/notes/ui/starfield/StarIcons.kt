package com.fuan.notes.ui.starfield

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.fuan.notes.ui.common.FuanIcons
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.filled.Microphone
import com.pico.spatial.ui.design.icons.outlined.ArrowLongUp
import com.pico.spatial.ui.design.icons.outlined.Collapse as PicoCollapse
import com.pico.spatial.ui.design.icons.outlined.Edit as PicoEdit
import com.pico.spatial.ui.design.icons.outlined.Expand as PicoExpand
import com.pico.spatial.ui.design.icons.outlined.PlayerPlay
import com.pico.spatial.ui.design.icons.outlined.Undo as PicoUndo
import com.pico.spatial.ui.design.icons.outlined.ZoomIn as PicoZoomIn
import com.pico.spatial.ui.design.icons.outlined.ZoomOut as PicoZoomOut

/** 星图面板用到的图标（线条画法同 `FuanIcons`，星图自己的放在这里，不动共用文件）。 */
object StarIcons {
    private fun icon(name: String, fill: Boolean = false, build: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = build,
            ).build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy); arcTo(r, r, 0f, true, true, cx + r, cy); arcTo(r, r, 0f, true, true, cx - r, cy); close()
    }

    val Graph = icon("StarGraph") {
        circle(6f, 6f, 2.5f)
        circle(18f, 10f, 2.5f)
        circle(9f, 19f, 2.5f)
        moveTo(8.4f, 6.8f); lineTo(15.6f, 9.2f)
        moveTo(16.2f, 11.8f); lineTo(10.8f, 17.2f)
    }

    /** xmark：复用 FuanIcons.Close */
    val Close: ImageVector get() = FuanIcons.Close
    /** pin：锚定 */
    val Pin = icon("StarPin") { moveTo(9f, 3f); lineTo(15f, 3f); moveTo(10f, 3f); lineTo(10f, 10f); lineTo(7f, 14f); lineTo(17f, 14f); lineTo(14f, 10f); lineTo(14f, 3f); moveTo(12f, 14f); lineTo(12f, 21f) }
    val PinFill = icon("StarPinFill", fill = true) { moveTo(9f, 2.5f); lineTo(15f, 2.5f); lineTo(14.6f, 4f); lineTo(14.6f, 9.6f); lineTo(17.8f, 14.2f); lineTo(12.8f, 14.2f); lineTo(12.6f, 21.5f); lineTo(11.4f, 21.5f); lineTo(11.2f, 14.2f); lineTo(6.2f, 14.2f); lineTo(9.4f, 9.6f); lineTo(9.4f, 4f); close() }
    /** 展开 / 收起 -> 官方 PicoIcons */
    val Expand: ImageVector get() = PicoIcons.Outlined.PicoExpand
    val Collapse: ImageVector get() = PicoIcons.Outlined.PicoCollapse
    /** 编辑 -> 官方 PicoIcons */
    val Edit: ImageVector get() = PicoIcons.Outlined.PicoEdit
    /** 麦克风 -> 官方 PicoIcons */
    val Mic: ImageVector get() = PicoIcons.Filled.Microphone
    /** 发送 -> 官方 PicoIcons */
    val Send: ImageVector get() = PicoIcons.Outlined.ArrowLongUp
    /** 放回 / 还原 -> 官方 PicoIcons */
    val PutBack: ImageVector get() = PicoIcons.Outlined.PicoUndo
    /** scope：复位视角 */
    val Recenter = icon("StarRecenter") { circle(12f, 12f, 7f); circle(12f, 12f, 2.2f); moveTo(12f, 2f); lineTo(12f, 5f); moveTo(12f, 19f); lineTo(12f, 22f); moveTo(2f, 12f); lineTo(5f, 12f); moveTo(19f, 12f); lineTo(22f, 12f) }
    /** door：退出 */
    val Exit = icon("StarExit") { moveTo(10f, 4f); lineTo(5f, 4f); lineTo(5f, 20f); lineTo(10f, 20f); moveTo(14f, 8f); lineTo(18f, 12f); lineTo(14f, 16f); moveTo(18f, 12f); lineTo(9f, 12f) }
    val RotateLeft = icon("StarRotL") { moveTo(4f, 5f); lineTo(4f, 10f); lineTo(9f, 10f); moveTo(4.5f, 10f); arcTo(8f, 8f, 0f, true, true, 6.5f, 17.5f) }
    val RotateRight = icon("StarRotR") { moveTo(20f, 5f); lineTo(20f, 10f); lineTo(15f, 10f); moveTo(19.5f, 10f); arcTo(8f, 8f, 0f, true, false, 17.5f, 17.5f) }
    val ZoomIn: ImageVector get() = PicoIcons.Outlined.PicoZoomIn
    val ZoomOut: ImageVector get() = PicoIcons.Outlined.PicoZoomOut
    val ChevronDown = icon("StarChevronDown") { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }
    val ChevronUp = icon("StarChevronUp") { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }
    /** sparkles：新笔记预览 */
    val Sparkle = icon("StarSparkle") { moveTo(12f, 3f); lineTo(13.6f, 8.4f); lineTo(19f, 10f); lineTo(13.6f, 11.6f); lineTo(12f, 17f); lineTo(10.4f, 11.6f); lineTo(5f, 10f); lineTo(10.4f, 8.4f); close(); moveTo(18.5f, 15.5f); lineTo(19.2f, 17.8f); lineTo(21.5f, 18.5f); lineTo(19.2f, 19.2f); lineTo(18.5f, 21.5f); lineTo(17.8f, 19.2f); lineTo(15.5f, 18.5f); lineTo(17.8f, 17.8f); close() }
    /** tag：改标签预览 */
    val Tag = icon("StarTag") { moveTo(3.5f, 3.5f); lineTo(11f, 3.5f); lineTo(20.5f, 13f); lineTo(13f, 20.5f); lineTo(3.5f, 11f); close(); circle(8f, 8f, 1.5f) }
    /** 撤销标签 -> 官方 PicoIcons */
    val Undo: ImageVector get() = PicoIcons.Outlined.PicoUndo
    /** rectangle.3.group：画布（「已存为画布」小卡） */
    val Canvas = icon("StarCanvas") { moveTo(3.5f, 4f); lineTo(10.5f, 4f); lineTo(10.5f, 10f); lineTo(3.5f, 10f); close(); moveTo(13.5f, 4f); lineTo(20.5f, 4f); lineTo(20.5f, 10f); lineTo(13.5f, 10f); close(); moveTo(3.5f, 14f); lineTo(20.5f, 14f); lineTo(20.5f, 20f); lineTo(3.5f, 20f); close() }
    /** 剧本 -> 官方 PicoIcons */
    val Play: ImageVector get() = PicoIcons.Outlined.PlayerPlay
    /** 天体仪桌面微缩模式（星轨双环） */
    val ViewOrrery = icon("StarOrrery") {
        // 中心核
        moveTo(14f, 12f); lineTo(12f, 14f); lineTo(10f, 12f); lineTo(12f, 10f); close()
        // 外赤道环
        moveTo(3f, 12f); curveTo(3f, 8.2f, 7f, 6f, 12f, 6f); curveTo(17f, 6f, 21f, 8.2f, 21f, 12f)
        curveTo(21f, 15.8f, 17f, 18f, 12f, 18f); curveTo(7f, 18f, 3f, 15.8f, 3f, 12f); close()
    }
    /** 沉浸深潜模式（四角向外展开） */
    val ViewImmersive = icon("StarImmersive") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
    }
    /** 更多/星图控制台开关 */
    val DockMenu = icon("StarDockMenu") {
        moveTo(5f, 7f); lineTo(19f, 7f)
        moveTo(5f, 12f); lineTo(19f, 12f)
        moveTo(5f, 17f); lineTo(19f, 17f)
    }
}
