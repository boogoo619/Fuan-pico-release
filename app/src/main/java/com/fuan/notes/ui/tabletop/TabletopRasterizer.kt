package com.fuan.notes.ui.tabletop

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.Log
import com.fuan.notes.core.canvas.CanvasColors
import com.fuan.notes.core.canvas.CanvasContrast
import com.fuan.notes.core.canvas.CanvasFontSize
import com.fuan.notes.core.canvas.CanvasNode
import com.fuan.notes.core.canvas.CanvasTone
import com.fuan.notes.core.canvas.CanvasUse
import com.fuan.notes.core.markdown.InlineKind
import com.fuan.notes.core.markdown.InlineText
import com.fuan.notes.core.markdown.MarkdownRender
import com.fuan.notes.core.markdown.MdBlock
import com.fuan.notes.core.settings.CanvasTheme
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureResource
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 桌面沙盘离屏光栅化器（SPEC §6.2）：
 *
 * 将静息态便签、文本、笔记卡、图片、分组标题、连线标注、模型短标签、AI 占位标牌、错误占位牌及沙盘底板
 * 绘制为标准正立 `ARGB_8888` Android `Bitmap`（约 `2 px / dp`，最长边不超过 `1024 px`）。
 *
 * 纹理坐标约定：位图保持标准正立（顶部 `y = 0`），由 [TabletopMeshBuilder] 保证三维面片
 * `v = 1` 映射顶边、`v = 0` 映射底边（与 PICO Spatial SDK `RawMesh` / `MeshModel` 契约一致）。
 */
object TabletopRasterizer {

    private const val TAG = "TabletopRasterizer"

    const val PIXELS_PER_DP = 2.0f
    const val MAX_TEXTURE_SIDE = 1024
    const val MIN_TEXTURE_SIDE = 32

    private const val COLOR_INTERACTION_BLUE = FuanColors.PRIMARY_ACTION_ARGB
    private const val COLOR_STICKY_LINK = FuanColors.STICKY_LINK_ARGB
    private const val COLOR_HIGHLIGHT_BG = FuanColors.HIGHLIGHT_FILL_ARGB
    private const val COLOR_STEREO_BADGE_BG = FuanColors.MEDIA_BADGE_ARGB
    private const val COLOR_AI_ACCENT = FuanColors.AI_ACCENT_DARK_ARGB

    /**
     * 按画布 dp 尺寸计算离屏位图像素尺寸：约 `2 px / dp`，最长边钳制在 `1024 px` 并保持纵横比。
     */
    fun computeBitmapSize(
        widthDp: Double,
        heightDp: Double,
        pixelsPerDp: Float = PIXELS_PER_DP,
        maxSide: Int = MAX_TEXTURE_SIDE,
    ): Pair<Int, Int> {
        val w = max(1.0, if (widthDp.isFinite()) widthDp else 200.0)
        val h = max(1.0, if (heightDp.isFinite()) heightDp else 120.0)
        val desiredW = w * pixelsPerDp
        val desiredH = h * pixelsPerDp
        val longest = max(desiredW, desiredH)
        val scale = if (longest > maxSide) maxSide / longest else 1.0
        val outW = (desiredW * scale).roundToInt().coerceIn(MIN_TEXTURE_SIDE, maxSide)
        val outH = (desiredH * scale).roundToInt().coerceIn(MIN_TEXTURE_SIDE, maxSide)
        return outW to outH
    }

    private fun contentScaleFor(widthDp: Double, heightDp: Double, bmpW: Int, bmpH: Int): Float {
        val sx = bmpW.toFloat() / max(1f, widthDp.toFloat())
        val sy = bmpH.toFloat() / max(1f, heightDp.toFloat())
        return min(sx, sy)
    }

    // —— 便签 & 文本 ——

    fun rasterizeSticky(
        node: CanvasNode,
        tone: CanvasTone,
        selected: Boolean = false,
    ): Bitmap {
        val (w, h) = computeBitmapSize(node.width, node.height)
        val s = contentScaleFor(node.width, node.height, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val shadowPad = if (tone == CanvasTone.LIGHT) 4f * s else 2f * s
        val cardRect = RectF(shadowPad, shadowPad, w - shadowPad, h - shadowPad)
        val radius = 10f * s

        // 轻微阴影
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (tone == CanvasTone.LIGHT) 0x24000000 else 0x33000000
            style = Paint.Style.FILL
        }
        val shadowRect = RectF(cardRect).apply { offset(0f, 2f * s) }
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)

        // 便签底色
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CanvasContrast.stickyFill(node.color)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(cardRect, radius, radius, fillPaint)

        // 浅底描边或选中描边
        if (selected) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_INTERACTION_BLUE
                style = Paint.Style.STROKE
                strokeWidth = max(2f, 3f * s)
            }
            canvas.drawRoundRect(cardRect, radius, radius, strokePaint)
        } else if (tone == CanvasTone.LIGHT) {
            val baseBorder = CanvasContrast.displayColor(
                node.color ?: CanvasColors.defaultSticky,
                CanvasUse.GRAPHIC,
                tone,
            ) ?: 0xFF888888.toInt()
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(baseBorder, 0.5f)
                style = Paint.Style.STROKE
                strokeWidth = max(1f, 1f * s)
            }
            canvas.drawRoundRect(cardRect, radius, radius, strokePaint)
        }

        val pad = 16f * s
        val innerW = max(8, (cardRect.width() - pad * 2).toInt())
        val innerH = max(8f, cardRect.height() - pad * 2)
        val source = node.text.orEmpty()
        val fontSizePx = (node.fontSize.points.toFloat() * s).coerceAtLeast(10f)
        val inkColor = CanvasContrast.STICKY_INK
        val (styled, textColor) = if (source.isEmpty()) {
            SpannableStringBuilder("便签") to withAlpha(inkColor, 0.35f)
        } else {
            buildInlineSpannable(source, COLOR_STICKY_LINK) to inkColor
        }

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = fontSizePx
            typeface = Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(styled, 0, styled.length, tp, innerW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.15f)
            .build()

        canvas.save()
        canvas.clipRect(cardRect.left + pad * 0.5f, cardRect.top + pad * 0.5f, cardRect.right - pad * 0.5f, cardRect.bottom - pad * 0.5f)
        val dy = cardRect.top + pad + max(0f, (innerH - layout.height) * 0.5f)
        canvas.translate(cardRect.left + pad, dy)
        layout.draw(canvas)
        canvas.restore()

        return bmp
    }

    fun rasterizeLabel(
        node: CanvasNode,
        tone: CanvasTone,
        selected: Boolean = false,
    ): Bitmap {
        val (w, h) = computeBitmapSize(node.width, node.height)
        val s = contentScaleFor(node.width, node.height, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        if (selected) {
            val r = 10f * s
            val rect = RectF(2f * s, 2f * s, w - 2f * s, h - 2f * s)
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_INTERACTION_BLUE
                style = Paint.Style.STROKE
                strokeWidth = max(2f, 2.5f * s)
            }
            canvas.drawRoundRect(rect, r, r, stroke)
        }

        val pad = 6f * s
        val innerW = max(8, (w - pad * 2).toInt())
        val innerH = max(8f, h - pad * 2)
        val source = node.text.orEmpty()
        val fontSizePx = (node.fontSize.points.toFloat() * s).coerceAtLeast(10f)
        val baseInk = CanvasContrast.displayColor(node.color, CanvasUse.TEXT, tone) ?: CanvasContrast.ink(tone)
        val (styled, textColor) = if (source.isEmpty()) {
            SpannableStringBuilder("文本") to withAlpha(baseInk, 0.35f)
        } else {
            buildInlineSpannable(source, COLOR_INTERACTION_BLUE) to baseInk
        }

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = fontSizePx
            typeface = Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(styled, 0, styled.length, tp, innerW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.15f)
            .build()

        canvas.save()
        canvas.clipRect(pad * 0.5f, pad * 0.5f, w - pad * 0.5f, h - pad * 0.5f)
        val dy = pad + max(0f, (innerH - layout.height) * 0.5f)
        canvas.translate(pad, dy)
        layout.draw(canvas)
        canvas.restore()

        return bmp
    }

    // —— 笔记卡 ——

    fun rasterizeNoteCard(
        node: CanvasNode,
        tone: CanvasTone,
        noteText: String? = null,
        isMissing: Boolean = false,
        isOpened: Boolean = false,
        selected: Boolean = false,
    ): Bitmap {
        val (w, h) = computeBitmapSize(node.width, node.height)
        val s = contentScaleFor(node.width, node.height, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val shadowPad = if (tone == CanvasTone.LIGHT) 4f * s else 2f * s
        val cardRect = RectF(shadowPad, shadowPad, w - shadowPad, h - shadowPad)
        val radius = 14f * s

        if (tone == CanvasTone.LIGHT) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x20000000
                style = Paint.Style.FILL
            }
            val sr = RectF(cardRect).apply { offset(0f, 2f * s) }
            canvas.drawRoundRect(sr, radius, radius, shadowPaint)
        }

        // 笔记卡底色
        val cardFill = if (tone == CanvasTone.LIGHT) 0xFFFFFFFF.toInt() else 0xCC242429.toInt()
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardFill
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(cardRect, radius, radius, fillPaint)

        // 边框
        val frameColor = if (selected) {
            COLOR_INTERACTION_BLUE
        } else {
            CanvasContrast.displayColor(node.color, CanvasUse.GRAPHIC, tone)
                ?: withAlpha(CanvasContrast.ink(tone), if (tone == CanvasTone.LIGHT) 0.14f else 0.22f)
        }
        val borderWidth = if (selected || node.color != null) max(2f, 3f * s) else max(1f, 1.2f * s)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = frameColor
            style = Paint.Style.STROKE
            strokeWidth = borderWidth
        }
        canvas.drawRoundRect(cardRect, radius, radius, borderPaint)

        val clipPath = Path().apply { addRoundRect(cardRect, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)

        val pad = 18f * s
        val path = node.file.orEmpty()
        val title = VaultPaths.title(path).ifEmpty { "未命名笔记" }
        val ink = CanvasContrast.ink(tone)
        val secondary = withAlpha(ink, if (tone == CanvasTone.LIGHT) 0.65f else 0.72f)

        var pillWidth = 0f
        if (isOpened) {
            val pillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink
                textSize = 13f * s
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val label = "已打开"
            val tw = pillPaint.measureText(label)
            val ph = 22f * s
            val pw = tw + 16f * s
            pillWidth = pw + 8f * s
            val px = cardRect.right - pad - pw
            val py = cardRect.top + pad
            val pillRect = RectF(px, py, px + pw, py + ph)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(COLOR_INTERACTION_BLUE, 0.28f)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(pillRect, ph * 0.5f, ph * 0.5f, pillBg)
            val fm = pillPaint.fontMetrics
            val ty = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(label, px + 8f * s, ty, pillPaint)
        }

        val titleWidth = max(16, (cardRect.width() - pad * 2 - pillWidth).toInt())
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 22f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, titleWidth)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

        var cursorY = cardRect.top + pad
        canvas.save()
        canvas.translate(cardRect.left + pad, cursorY)
        titleLayout.draw(canvas)
        canvas.restore()
        cursorY += titleLayout.height + 8f * s

        val bodyWidth = max(16, (cardRect.width() - pad * 2).toInt())
        val remainingH = cardRect.bottom - pad - cursorY
        if (remainingH > 8f) {
            if (isMissing) {
                val warnPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = CanvasContrast.warning(tone)
                    textSize = 16f * s
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val warnLayout = StaticLayout.Builder.obtain("找不到文件", 0, 5, warnPaint, bodyWidth)
                    .setIncludePad(false)
                    .build()
                canvas.save()
                canvas.translate(cardRect.left + pad, cursorY)
                warnLayout.draw(canvas)
                canvas.restore()
                cursorY += warnLayout.height + 6f * s

                if (path.isNotEmpty() && cardRect.bottom - pad - cursorY > 6f) {
                    val pathPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = secondary
                        textSize = 13f * s
                    }
                    val pathLayout = StaticLayout.Builder.obtain(path, 0, path.length, pathPaint, bodyWidth)
                        .setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.MIDDLE)
                        .setIncludePad(false)
                        .build()
                    canvas.save()
                    canvas.translate(cardRect.left + pad, cursorY)
                    pathLayout.draw(canvas)
                    canvas.restore()
                }
            } else if (!noteText.isNullOrBlank()) {
                val excerpt = buildNotePreviewSpannable(noteText)
                val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondary
                    textSize = 16f * s
                }
                val bodyLayout = StaticLayout.Builder.obtain(excerpt, 0, excerpt.length, bodyPaint, bodyWidth)
                    .setMaxLines(max(1, (remainingH / (21f * s)).toInt()))
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .setLineSpacing(0f, 1.18f)
                    .build()
                canvas.save()
                canvas.clipRect(cardRect.left + pad, cursorY, cardRect.right - pad, cardRect.bottom - pad)
                canvas.translate(cardRect.left + pad, cursorY)
                bodyLayout.draw(canvas)
                canvas.restore()
            }
        }

        canvas.restore()
        return bmp
    }

    // —— 图片卡 ——

    fun rasterizeImageCard(
        node: CanvasNode,
        file: File?,
        tone: CanvasTone,
        isStereo: Boolean = false,
        selected: Boolean = false,
    ): Bitmap {
        val (w, h) = computeBitmapSize(node.width, node.height)
        val s = contentScaleFor(node.width, node.height, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val cardRect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = 8f * s
        val clipPath = Path().apply { addRoundRect(cardRect, radius, radius, Path.Direction.CW) }

        val decoded = if (file != null && file.isFile) decodeBitmapSafe(file, MAX_TEXTURE_SIDE) else null
        if (decoded != null) {
            try {
                canvas.save()
                canvas.clipPath(clipPath)
                // Fit 或填满卡片（保留宽高比居中适配，底色用中性微透底）
                val bgPaint = Paint().apply {
                    color = if (tone == CanvasTone.LIGHT) 0xFFF2F2F4.toInt() else 0xFF1F1F24.toInt()
                }
                canvas.drawRect(cardRect, bgPaint)

                val imgW = decoded.width.toFloat()
                val imgH = decoded.height.toFloat()
                val fitScale = min(w / max(1f, imgW), h / max(1f, imgH))
                val drawW = imgW * fitScale
                val drawH = imgH * fitScale
                val left = (w - drawW) * 0.5f
                val top = (h - drawH) * 0.5f
                val dst = RectF(left, top, left + drawW, top + drawH)
                val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(decoded, null, dst, imgPaint)

                if (isStereo) {
                    val badgeText = "立体"
                    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xF0FFFFFF.toInt()
                        textSize = 11f * s
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val tw = tp.measureText(badgeText)
                    val ph = 20f * s
                    val pw = tw + 14f * s
                    val margin = 8f * s
                    val br = RectF(w - margin - pw, margin, w - margin, margin + ph)
                    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_STEREO_BADGE_BG }
                    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0x38FFFFFF
                        style = Paint.Style.STROKE
                        strokeWidth = max(1f, 1f * s)
                    }
                    canvas.drawRoundRect(br, ph * 0.5f, ph * 0.5f, bg)
                    canvas.drawRoundRect(br, ph * 0.5f, ph * 0.5f, border)
                    val fm = tp.fontMetrics
                    canvas.drawText(badgeText, br.left + 7f * s, br.centerY() - (fm.ascent + fm.descent) * 0.5f, tp)
                }
                canvas.restore()
            } finally {
                decoded.recycle()
            }
        } else {
            // 缺失或损坏兜底
            canvas.save()
            canvas.clipPath(clipPath)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(CanvasContrast.ink(tone), 0.10f)
            }
            canvas.drawRoundRect(cardRect, radius, radius, bgPaint)
            drawMissingImageFallback(canvas, w.toFloat(), h.toFloat(), s, node.file.orEmpty(), tone)
            canvas.restore()
        }

        if (selected || tone == CanvasTone.LIGHT) {
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (selected) COLOR_INTERACTION_BLUE else withAlpha(CanvasContrast.ink(tone), 0.14f)
                style = Paint.Style.STROKE
                strokeWidth = if (selected) max(2f, 3f * s) else max(1f, 1f * s)
            }
            canvas.drawRoundRect(cardRect, radius, radius, border)
        }

        return bmp
    }

    private fun drawMissingImageFallback(
        canvas: Canvas,
        w: Float,
        h: Float,
        s: Float,
        path: String,
        tone: CanvasTone,
    ) {
        val secondary = withAlpha(CanvasContrast.ink(tone), if (tone == CanvasTone.LIGHT) 0.65f else 0.72f)
        val cx = w * 0.5f
        val cy = h * 0.38f
        val iconSize = min(w, h) * 0.18f
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondary
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, 2f * s)
        }
        val box = RectF(cx - iconSize * 0.6f, cy - iconSize * 0.45f, cx + iconSize * 0.6f, cy + iconSize * 0.45f)
        canvas.drawRoundRect(box, 4f * s, 4f * s, iconPaint)
        val mountain = Path().apply {
            moveTo(box.left + box.width() * 0.15f, box.bottom - box.height() * 0.2f)
            lineTo(box.left + box.width() * 0.42f, box.top + box.height() * 0.45f)
            lineTo(box.left + box.width() * 0.65f, box.bottom - box.height() * 0.28f)
            lineTo(box.left + box.width() * 0.80f, box.top + box.height() * 0.56f)
            lineTo(box.right - box.width() * 0.12f, box.bottom - box.height() * 0.2f)
        }
        canvas.drawPath(mountain, iconPaint)

        val warnPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CanvasContrast.warning(tone)
            textSize = 16f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val warnY = cy + iconSize * 0.85f
        canvas.drawText("找不到文件", cx, warnY, warnPaint)

        if (path.isNotEmpty()) {
            val pathPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = secondary
                textSize = 12f * s
            }
            val innerW = max(16, (w - 20f * s).toInt())
            val layout = StaticLayout.Builder.obtain(path, 0, path.length, pathPaint, innerW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.MIDDLE)
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.translate(10f * s, warnY + 8f * s)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    /**
     * 安全降采样解码图片，最长边不超过 [maxSide] 像素，并根据 EXIF 旋转。损坏或不可解码返回 null。
     */
    fun decodeBitmapSafe(file: File, maxSide: Int = MAX_TEXTURE_SIDE): Bitmap? = runCatching {
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        if (outW <= 0 || outH <= 0) return null

        var sample = 1
        while (outW / sample > maxSide || outH / sample > maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.path, opts) ?: return null
        val oriented = applyExifOrientationIfNeeded(file, raw)
        val argb = if (oriented.config == Bitmap.Config.ARGB_8888) {
            oriented
        } else {
            oriented.copy(Bitmap.Config.ARGB_8888, false).also {
                if (oriented !== raw) oriented.recycle()
                raw.recycle()
            }
        }
        val longest = max(argb.width, argb.height)
        if (longest > maxSide) {
            val scale = maxSide.toFloat() / longest.toFloat()
            val sw = max(1, (argb.width * scale).roundToInt())
            val sh = max(1, (argb.height * scale).roundToInt())
            Bitmap.createScaledBitmap(argb, sw, sh, true).also {
                if (it !== argb) argb.recycle()
            }
        } else {
            argb
        }
    }.onFailure {
        Log.w(TAG, "图片解码失败: ${file.path}", it)
    }.getOrNull()

    private fun applyExifOrientationIfNeeded(file: File, src: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return src
        }
        return runCatching {
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true).also {
                if (it !== src) src.recycle()
            }
        }.getOrDefault(src)
    }

    // —— 分组标题、连线标注、模型短标签、AI 占位标牌、错误占位牌 ——

    fun rasterizeGroupLabel(
        label: String,
        colorIntent: String?,
        tone: CanvasTone,
    ): Bitmap {
        val text = label.ifBlank { "分组" }
        val textColor = CanvasContrast.displayColor(colorIntent, CanvasUse.LARGE_TEXT, tone)
            ?: CanvasContrast.ink(tone)
        val bgColor = if (tone == CanvasTone.LIGHT) 0xE6FFFFFF.toInt() else 0xD9232328.toInt()
        val borderColor = CanvasContrast.displayColor(colorIntent, CanvasUse.GRAPHIC, tone)
            ?: withAlpha(CanvasContrast.ink(tone), 0.45f)
        return rasterizePillPlaque(
            text = text,
            textColor = textColor,
            bgColor = bgColor,
            borderColor = borderColor,
            fontSizePx = 38f,
            padH = 26f,
            padV = 14f,
            maxWidthPx = 512,
            bold = true,
        )
    }

    fun rasterizeEdgeLabel(
        label: String,
        tone: CanvasTone,
    ): Bitmap {
        val bgColor = if (tone == CanvasTone.LIGHT) 0xEBFFFFFF.toInt() else 0xE62C2C2E.toInt()
        val textColor = CanvasContrast.ink(tone)
        val borderColor = withAlpha(textColor, 0.18f)
        return rasterizePillPlaque(
            text = label,
            textColor = textColor,
            bgColor = bgColor,
            borderColor = borderColor,
            fontSizePx = 30f,
            padH = 20f,
            padV = 10f,
            maxWidthPx = 420,
            bold = false,
        )
    }

    fun rasterizeModelLabel(
        label: String,
        colorIntent: String?,
        tone: CanvasTone,
    ): Bitmap {
        val text = label.ifBlank { "模型" }
        val accent = CanvasContrast.displayColor(colorIntent, CanvasUse.GRAPHIC, tone)
            ?: CanvasContrast.ink(tone)
        val bgColor = if (tone == CanvasTone.LIGHT) 0xF0FFFFFF.toInt() else 0xD91D1F26.toInt()
        return rasterizePillPlaque(
            text = text,
            textColor = CanvasContrast.ink(tone),
            bgColor = bgColor,
            borderColor = withAlpha(accent, 0.65f),
            fontSizePx = 30f,
            padH = 20f,
            padV = 10f,
            maxWidthPx = 400,
            bold = true,
        )
    }

    fun rasterizeAiPlaceholderPlaque(
        prompt: String,
        tone: CanvasTone,
        status: String? = null,
        progress: Int? = null,
        error: String? = null,
    ): Bitmap {
        val w = 440
        val h = 156
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val isFailed = status == com.fuan.notes.core.canvas.TabletopModelSpec.STATUS_FAILED
        val isGenerating = status == com.fuan.notes.core.canvas.TabletopModelSpec.STATUS_GENERATING
        val accentColor = if (isFailed) FuanColors.DANGER_CONTROL_ARGB else COLOR_AI_ACCENT

        val rect = RectF(4f, 4f, w - 4f, h - 4f)
        val radius = 24f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (tone == CanvasTone.LIGHT) 0xF0F4F8FB.toInt() else 0xE018222D.toInt()
        }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(rect, radius, radius, bg)
        canvas.drawRoundRect(rect, radius, radius, border)

        val badgeTitle = when {
            isFailed -> "AI 3D 生成失败"
            isGenerating -> {
                val pct = (progress ?: 0).coerceIn(0, 100)
                if (pct > 0) "AI 3D 生成中 · $pct%" else "AI 3D 排队中…"
            }
            else -> "AI 3D 模型"
        }
        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(badgeTitle, w * 0.5f, 44f, badgePaint)

        val bodyText = when {
            isFailed && !error.isNullOrBlank() -> "${prompt.ifBlank { "AI 3D 模型" }}\n$error"
            else -> prompt.ifBlank { "选中后可重试生成" }
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CanvasContrast.ink(tone)
            textSize = if (isFailed && !error.isNullOrBlank()) 22f else 26f
        }
        val layout = StaticLayout.Builder.obtain(bodyText, 0, bodyText.length, bodyPaint, w - 44)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(22f, 62f)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    fun rasterizeErrorPlaque(
        title: String = "模型加载失败 / 文件不存在",
        detail: String = "",
        tone: CanvasTone,
    ): Bitmap {
        val w = 460
        val h = if (detail.isBlank()) 112 else 160
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val rect = RectF(4f, 4f, w - 4f, h - 4f)
        val radius = 22f
        val warnColor = CanvasContrast.warning(tone)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (tone == CanvasTone.LIGHT) 0xF5FFF6EE.toInt() else 0xE62A1F18.toInt()
        }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(warnColor, 0.85f)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(rect, radius, radius, bg)
        canvas.drawRoundRect(rect, radius, radius, border)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = warnColor
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val titleY = if (detail.isBlank()) h * 0.56f else 54f
        canvas.drawText(title, w * 0.5f, titleY, titlePaint)

        if (detail.isNotBlank()) {
            val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(CanvasContrast.ink(tone), 0.78f)
                textSize = 21f
            }
            val layout = StaticLayout.Builder.obtain(detail, 0, detail.length, detailPaint, w - 40)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.MIDDLE)
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.translate(20f, 74f)
            layout.draw(canvas)
            canvas.restore()
        }
        return bmp
    }

    private fun rasterizePillPlaque(
        text: String,
        textColor: Int,
        bgColor: Int,
        borderColor: Int,
        fontSizePx: Float,
        padH: Float,
        padV: Float,
        maxWidthPx: Int,
        bold: Boolean,
    ): Bitmap {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = fontSizePx
            typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
        }
        val rawW = ceil(tp.measureText(text)).toInt()
        val innerMaxW = max(32, maxWidthPx - (padH * 2).roundToInt())
        val layoutW = min(max(32, rawW), innerMaxW)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, layoutW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
        val lineW = if (layout.lineCount > 0) ceil(layout.getLineWidth(0)).toInt() else layoutW
        val w = (lineW + padH * 2).roundToInt().coerceIn(MIN_TEXTURE_SIDE, MAX_TEXTURE_SIDE)
        val h = (layout.height + padV * 2).roundToInt().coerceIn(MIN_TEXTURE_SIDE, MAX_TEXTURE_SIDE)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val rect = RectF(2f, 2f, w - 2f, h - 2f)
        val radius = min(rect.height() * 0.5f, 22f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(rect, radius, radius, bg)
        canvas.drawRoundRect(rect, radius, radius, border)

        canvas.save()
        canvas.translate((w - layout.width) * 0.5f, (h - layout.height) * 0.5f)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    // —— 桌面底盘纹理 ——

    /**
     * 沙盘底板纹理：支持毛玻璃 / 浅色 / 深色三档外观，含可选点阵网格与圆角外框。
     */
    fun rasterizeDeckBase(
        theme: CanvasTheme,
        widthPx: Int = 1024,
        heightPx: Int = 724,
        showDotGrid: Boolean = false,
    ): Bitmap {
        val w = widthPx.coerceIn(64, MAX_TEXTURE_SIDE)
        val h = heightPx.coerceIn(64, MAX_TEXTURE_SIDE)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val tone = CanvasContrast.tone(theme)
        val rect = RectF(2f, 2f, w - 2f, h - 2f)
        val corner = 32f
        val clip = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clip)

        val baseColor = when (theme) {
            CanvasTheme.LIGHT -> 0xF5FDFDFC.toInt()
            CanvasTheme.DARK -> 0xF21C1C1F.toInt()
            CanvasTheme.GLASS -> 0x9916181D.toInt()
        }
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor })

        // 点阵网格（可按设置开关控制）
        if (showDotGrid) {
            val dotColor = if (tone == CanvasTone.LIGHT) 0x261C1C1C else 0x33FFFFFF
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = dotColor
                style = Paint.Style.FILL
            }
            val step = 32f
            var y = step * 0.5f
            while (y < h) {
                var x = step * 0.5f
                while (x < w) {
                    canvas.drawCircle(x, y, 1.8f, dotPaint)
                    x += step
                }
                y += step
            }
        }
        canvas.restore()

        val borderColor = when (theme) {
            CanvasTheme.LIGHT -> 0x2E1C1C1C
            CanvasTheme.DARK -> 0x38FFFFFF
            CanvasTheme.GLASS -> 0x52FFFFFF
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(rect, corner, corner, borderPaint)
        return bmp
    }

    // —— Markdown 富文本转换 ——

    private fun buildInlineSpannable(text: String, linkColor: Int): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val lines = text.split('\n')
        for ((i, line) in lines.withIndex()) {
            if (i > 0) sb.append('\n')
            appendInlineLine(sb, MarkdownRender.inline(line), linkColor)
        }
        return sb
    }

    private fun appendInlineLine(
        sb: SpannableStringBuilder,
        inline: InlineText,
        linkColor: Int,
    ) {
        val base = sb.length
        sb.append(inline.text)
        for (s in inline.spans) {
            val start = base + s.start
            val end = base + s.end
            if (start < 0 || end > sb.length || start >= end) continue
            when (s.kind) {
                InlineKind.BOLD -> sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.ITALIC -> sb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.STRIKE -> sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.CODE -> sb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.HIGHLIGHT -> sb.setSpan(BackgroundColorSpan(COLOR_HIGHLIGHT_BG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.WIKILINK, InlineKind.WIKILINK_UNRESOLVED, InlineKind.LINK -> {
                    sb.setSpan(ForegroundColorSpan(linkColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                else -> Unit
            }
        }
    }

    private fun buildNotePreviewSpannable(text: String): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val source = text.replace("\r\n", "\n")
        for (block in MarkdownRender.blocks(source)) {
            when (block) {
                is MdBlock.Properties, is MdBlock.Frontmatter, is MdBlock.Code, is MdBlock.Image, is MdBlock.Rule -> continue
                else -> Unit
            }
            if (sb.isNotEmpty()) {
                sb.append('\n')
                val end = block.start - 1
                val start = if (end > 0) source.lastIndexOf('\n', end - 1) + 1 else 0
                if (end > start && end <= source.length && source.substring(start, end).isBlank()) {
                    sb.append('\n')
                }
            }
            when (block) {
                is MdBlock.Heading -> {
                    val start = sb.length
                    appendPreviewInline(sb, block.inline)
                    if (sb.length > start) {
                        sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(RelativeSizeSpan(1.12f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                is MdBlock.Paragraph -> appendPreviewInline(sb, block.inline)
                is MdBlock.Quote -> appendPreviewInline(sb, block.inline)
                is MdBlock.ListItem -> appendPreviewItem(sb, block.depth, block.checked, block.ordinal, block.inline)
                is MdBlock.QuoteTask -> appendPreviewItem(sb, block.depth, block.checked, null, block.inline)
                is MdBlock.Table -> {
                    val rows = listOf(block.header) + block.rows
                    for ((i, row) in rows.withIndex()) {
                        if (i > 0) sb.append('\n')
                        row.forEachIndexed { j, cell ->
                            if (j > 0) sb.append(" | ")
                            appendPreviewInline(sb, cell)
                        }
                    }
                }
                else -> Unit
            }
        }
        return sb
    }

    private fun appendPreviewItem(
        sb: SpannableStringBuilder,
        depth: Int,
        checked: Boolean?,
        ordinal: String?,
        inline: InlineText,
    ) {
        repeat(depth) { sb.append("  ") }
        sb.append(
            when (checked) {
                true -> "☑"
                false -> "☐"
                null -> ordinal ?: "•"
            },
        )
        sb.append(' ')
        appendPreviewInline(sb, inline)
    }

    private fun appendPreviewInline(sb: SpannableStringBuilder, inline: InlineText) {
        val start = sb.length
        sb.append(inline.text)
        for (span in inline.spans) {
            val s = start + span.start
            val e = start + span.end
            if (s < 0 || e > sb.length || s >= e) continue
            when (span.kind) {
                InlineKind.BOLD -> sb.setSpan(StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                InlineKind.CODE -> sb.setSpan(TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                else -> Unit
            }
        }
    }

    private fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (a shl 24) or (argb and 0x00FFFFFF)
    }
}

/**
 * 缓存中的纹理及其上传时的像素尺寸，确保缓存命中时也能保留精确宽高用于物理尺寸比例计算。
 */
data class TabletopTextureEntry(
    val texture: TextureResource,
    val widthPx: Int,
    val heightPx: Int,
)

/**
 * 沙盘贴图 LRU 缓存（SPEC §6.2）：
 *
 * - 所有上传的 [TextureResource] 均调用 `.toGlobal()` 避免被 `Entity.destroy(true)` 误关；
 * - **延迟安全淘汰**：通过 [acquireOrCreate] / [acquire] / [release] 追踪场景中活跃材质的纹理引用计数；
 *   当条目因 LRU 淘汰或 [invalidate] 移出缓存时，若仍被场景引用（`refCount > 0`），转入待释放队列；
 *   仅当引用归零后通过 [drainRetired]（例如下一帧解绑后）再调用 `close()`；窗口销毁时调用 [disposeAll] 关闭全部残留贴图。
 */
class TabletopTextureCache(
    val maxEntries: Int = 96,
) {
    private class Entry(
        val key: String,
        val texture: TextureResource,
        val widthPx: Int,
        val heightPx: Int,
    ) {
        fun toPublic(): TabletopTextureEntry = TabletopTextureEntry(texture, widthPx, heightPx)
    }

    private val lock = Any()
    private val refCounts = HashMap<String, Int>()
    private val retired = ArrayList<Entry>()
    private val readyToClose = ArrayList<TextureResource>()
    private var disposed = false

    private val lru = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean {
            if (size <= maxEntries || eldest == null) return false
            retireEntryLocked(eldest.value)
            return true
        }
    }

    fun get(key: String): TextureResource? = getEntry(key)?.texture

    fun getEntry(key: String): TabletopTextureEntry? = synchronized(lock) {
        if (disposed) return null
        lru[key]?.toPublic()
    }

    /**
     * 获取或创建（sRGB + `.toGlobal()`）贴图条目，**并原子递增该 [key] 的活跃引用计数**（返回精确 `widthPx`/`heightPx`）。
     * 命中缓存时同样返回原始位图宽高且不再调用 [createBitmap]。
     */
    fun acquireOrCreate(key: String, createBitmap: () -> Bitmap): TabletopTextureEntry =
        getOrCreateInternal(key, acquireRef = true, createBitmap = createBitmap)

    /**
     * 获取或创建（sRGB + `.toGlobal()`）贴图；位图上传后可由调用方回收。
     * 注意：此方法需在支持 Spatial SDK 资源创建的主线程或渲染线程上下文调用。
     */
    fun getOrCreate(key: String, createBitmap: () -> Bitmap): TextureResource =
        getOrCreateInternal(key, acquireRef = false, createBitmap = createBitmap).texture

    private fun getOrCreateInternal(
        key: String,
        acquireRef: Boolean,
        createBitmap: () -> Bitmap,
    ): TabletopTextureEntry {
        synchronized(lock) {
            check(!disposed) { "TabletopTextureCache already disposed" }
            lru[key]?.let { existing ->
                if (acquireRef) refCounts[key] = (refCounts[key] ?: 0) + 1
                return existing.toPublic()
            }
        }
        val bmp = createBitmap()
        val bmpW = bmp.width
        val bmpH = bmp.height
        val tex = try {
            val opt = TextureCreateOption().apply {
                colorSpace = TextureColorSpace.SRGB
            }
            TextureResource.create(bmp, opt).apply { toGlobal() }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
        synchronized(lock) {
            if (disposed) {
                runCatching { tex.close() }
                error("TabletopTextureCache disposed during upload")
            }
            lru[key]?.let { existing ->
                // 竞争条件下已由他人写入，直接关闭新创建的临时贴图
                runCatching { tex.close() }
                if (acquireRef) refCounts[key] = (refCounts[key] ?: 0) + 1
                return existing.toPublic()
            }
            val entry = Entry(key, tex, bmpW, bmpH)
            lru[key] = entry
            if (acquireRef) refCounts[key] = (refCounts[key] ?: 0) + 1
            return entry.toPublic()
        }
    }

    /** 登记活跃场景引用（例如绑定到某张卡片的 `UnlitMaterial` 时调用）。 */
    fun acquire(key: String) {
        synchronized(lock) {
            if (disposed) return
            refCounts[key] = (refCounts[key] ?: 0) + 1
        }
    }

    /** 释放活跃场景引用；若对应贴图已淘汰或失效且引用归零，移入 [readyToClose] 等待 [drainRetired]。 */
    fun release(key: String) {
        synchronized(lock) {
            val cur = refCounts[key] ?: return
            if (cur <= 1) {
                refCounts.remove(key)
                val it = retired.iterator()
                while (it.hasNext()) {
                    val e = it.next()
                    if (e.key == key) {
                        it.remove()
                        readyToClose += e.texture
                    }
                }
            } else {
                refCounts[key] = cur - 1
            }
        }
    }

    /** 将指定键移出 LRU 缓存并进入安全延迟释放流程。 */
    fun invalidate(key: String) {
        synchronized(lock) {
            lru.remove(key)?.let(::retireEntryLocked)
        }
    }

    /** 按谓词批量失效缓存条目。 */
    fun invalidateWhere(predicate: (String) -> Boolean) {
        synchronized(lock) {
            val keys = lru.keys.filter(predicate)
            for (k in keys) {
                lru.remove(k)?.let(::retireEntryLocked)
            }
        }
    }

    /** 在确认旧材质已完成切换/下一帧安全时机，关闭已无任何活跃引用的淘汰贴图。 */
    fun drainRetired() {
        val toClose: List<TextureResource> = synchronized(lock) {
            if (readyToClose.isEmpty()) return
            ArrayList(readyToClose).also { readyToClose.clear() }
        }
        for (tex in toClose) {
            runCatching { tex.close() }
        }
    }

    /** 关闭全部缓存与待释放贴图（窗口销毁时调用）。 */
    fun disposeAll() {
        val toClose: List<TextureResource> = synchronized(lock) {
            if (disposed) return
            disposed = true
            val list = ArrayList<TextureResource>(lru.size + retired.size + readyToClose.size)
            lru.values.forEach { list += it.texture }
            retired.forEach { list += it.texture }
            list += readyToClose
            lru.clear()
            retired.clear()
            readyToClose.clear()
            refCounts.clear()
            list
        }
        for (tex in toClose) {
            runCatching { tex.close() }
        }
    }

    private fun retireEntryLocked(entry: Entry) {
        val refs = refCounts[entry.key] ?: 0
        if (refs <= 0) {
            readyToClose += entry.texture
        } else {
            retired += entry
        }
    }

    val cachedCount: Int get() = synchronized(lock) { lru.size }
    val pendingRetireCount: Int get() = synchronized(lock) { retired.size + readyToClose.size }
}
