package com.fuan.notes.data.stereo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.StereoComfortMath
import com.fuan.notes.core.stereo.StereoComfortPlan
import com.fuan.notes.core.stereo.StereoDisplayMath
import com.fuan.notes.core.stereo.StereoPhotoCodec
import com.fuan.notes.core.stereo.StereoPhotoMetadata
import com.fuan.notes.core.stereo.StereoToneMode
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt

data class DecodedStereoBitmaps(
    val left: Bitmap,
    val right: Bitmap,
    val metadata: StereoPhotoMetadata,
)

data class ComposedStereoDisplay(
    val bitmap: Bitmap,
    val appliedShiftPercent: Float,
    val comfortPlan: StereoComfortPlan?,
)

/**
 * 立体展示位图合成器与 MPF 双目解码器：
 * - 非破坏式施加水平会聚裁剪、sRGB OETF 逆伽马补偿与圆角柔边预乘羽化；
 * - 按单眼长边上限降采样，控住 CPU 耗时与显存水位。
 */
object StereoDisplayComposer {

    fun decodeStereoBitmaps(
        file: File,
        maxEyeLongSide: Int = StereoDisplayMath.DEFAULT_MAX_DISPLAY_EYE_SIDE,
    ): DecodedStereoBitmaps? {
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
        val decoded = StereoPhotoCodec.decode(raw) ?: return null

        val sampleSize = computeInSampleSize(decoded.leftJpeg, maxEyeLongSide)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val left = runCatching {
            BitmapFactory.decodeByteArray(decoded.leftJpeg, 0, decoded.leftJpeg.size, opts)
        }.getOrNull() ?: return null

        val right = runCatching {
            BitmapFactory.decodeByteArray(decoded.rightJpeg, 0, decoded.rightJpeg.size, opts)
        }.getOrNull()

        if (right == null) {
            left.recycle()
            return null
        }

        return DecodedStereoBitmaps(
            left = left,
            right = right,
            metadata = decoded.metadata,
        )
    }

    fun composeStereoDisplayBitmap(
        left: Bitmap,
        right: Bitmap,
        convergence: ConvergencePreset,
        toneMode: StereoToneMode,
        swapEyes: Boolean,
        softEdge: Boolean = false,
        maxEyeLongSide: Int = StereoDisplayMath.DEFAULT_MAX_DISPLAY_EYE_SIDE,
    ): Bitmap = composeStereoDisplayResult(
        left = left,
        right = right,
        convergence = convergence,
        toneMode = toneMode,
        swapEyes = swapEyes,
        softEdge = softEdge,
        metadata = null,
        maxEyeLongSide = maxEyeLongSide,
    ).bitmap

    fun composeStereoDisplayResult(
        left: Bitmap,
        right: Bitmap,
        convergence: ConvergencePreset,
        toneMode: StereoToneMode,
        swapEyes: Boolean,
        softEdge: Boolean = false,
        metadata: StereoPhotoMetadata? = null,
        maxEyeLongSide: Int = StereoDisplayMath.DEFAULT_MAX_DISPLAY_EYE_SIDE,
    ): ComposedStereoDisplay {
        val baseW = minOf(left.width, right.width).coerceAtLeast(2)
        val baseH = minOf(left.height, right.height).coerceAtLeast(2)
        val (targetW, targetH) = StereoDisplayMath.computeDisplayEyeSize(baseW, baseH, maxEyeLongSide)

        val scaledLeft = if (left.width != targetW || left.height != targetH) {
            Bitmap.createScaledBitmap(left, targetW, targetH, true)
        } else {
            left
        }
        val scaledRight = if (right.width != targetW || right.height != targetH) {
            Bitmap.createScaledBitmap(right, targetW, targetH, true)
        } else {
            right
        }

        try {
            val comfortPlan = if (convergence == ConvergencePreset.AUTO) {
                val eyeL = if (swapEyes) scaledRight else scaledLeft
                val eyeR = if (swapEyes) scaledLeft else scaledRight
                val profile = estimateBitmapDisparityProfile(eyeL, eyeR)
                StereoComfortMath.resolveAutoComfortPlan(profile, metadata)
            } else {
                null
            }
            val shiftPercent = comfortPlan?.appliedShiftPercent
                ?: convergence.shiftPercent.coerceAtLeast(0f)

            val bitmap = composeInternal(
                left = scaledLeft,
                right = scaledRight,
                w = targetW,
                h = targetH,
                shiftPercent = shiftPercent,
                toneMode = toneMode,
                swapEyes = swapEyes,
                softEdge = softEdge,
            )
            return ComposedStereoDisplay(
                bitmap = bitmap,
                appliedShiftPercent = shiftPercent,
                comfortPlan = comfortPlan,
            )
        } finally {
            if (scaledLeft !== left) scaledLeft.recycle()
            if (scaledRight !== right) scaledRight.recycle()
        }
    }

    private fun estimateBitmapDisparityProfile(left: Bitmap, right: Bitmap) = runCatching {
        val sw = minOf(left.width, 240).coerceAtLeast(48)
        val sh = (left.height.toFloat() * sw / left.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(48)
        val lSmall = if (left.width == sw && left.height == sh) left else Bitmap.createScaledBitmap(left, sw, sh, true)
        val rSmall = if (right.width == sw && right.height == sh) right else Bitmap.createScaledBitmap(right, sw, sh, true)
        try {
            val lPx = IntArray(sw * sh)
            val rPx = IntArray(sw * sh)
            lSmall.getPixels(lPx, 0, sw, 0, 0, sw, sh)
            rSmall.getPixels(rPx, 0, sw, 0, 0, sw, sh)
            StereoComfortMath.estimateDisparityProfile(
                leftLuma = StereoComfortMath.rgbToLuma(lPx),
                rightLuma = StereoComfortMath.rgbToLuma(rPx),
                width = sw,
                height = sh,
            )
        } finally {
            if (lSmall !== left) lSmall.recycle()
            if (rSmall !== right) rSmall.recycle()
        }
    }.getOrNull()

    private fun composeInternal(
        left: Bitmap,
        right: Bitmap,
        w: Int,
        h: Int,
        shiftPercent: Float,
        toneMode: StereoToneMode,
        swapEyes: Boolean,
        softEdge: Boolean,
    ): Bitmap {
        val crops = StereoDisplayMath.computeConvergenceCrops(w, h, shiftPercent)
        val eyeW = crops.eyeWidth

        val firstBmp = if (swapEyes) right else left
        val firstSrcX = if (swapEyes) crops.rightStartX else crops.leftStartX
        val secondBmp = if (swapEyes) left else right
        val secondSrcX = if (swapEyes) crops.leftStartX else crops.rightStartX

        val out = Bitmap.createBitmap(eyeW * 2, h, Bitmap.Config.ARGB_8888)
        if (!softEdge && toneMode == StereoToneMode.RAW) {
            val canvas = Canvas(out)
            canvas.drawBitmap(firstBmp, Rect(firstSrcX, 0, firstSrcX + eyeW, h), Rect(0, 0, eyeW, h), null)
            canvas.drawBitmap(secondBmp, Rect(secondSrcX, 0, secondSrcX + eyeW, h), Rect(eyeW, 0, eyeW * 2, h), null)
            return out
        }

        val lut = if (toneMode == StereoToneMode.RAW) null else StereoDisplayMath.buildToneLut(toneMode)
        val stripH = 64
        val buf = IntArray(eyeW * stripH)

        if (!softEdge) {
            fun copyEyeWithLut(src: Bitmap, srcX: Int, dstX: Int) {
                var y = 0
                while (y < h) {
                    val rows = minOf(stripH, h - y)
                    src.getPixels(buf, 0, eyeW, srcX, y, eyeW, rows)
                    if (lut != null) {
                        val count = eyeW * rows
                        for (i in 0 until count) {
                            val px = buf[i]
                            val r = lut[(px ushr 16) and 0xFF]
                            val g = lut[(px ushr 8) and 0xFF]
                            val b = lut[px and 0xFF]
                            buf[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                    out.setPixels(buf, 0, eyeW, dstX, y, eyeW, rows)
                    y += rows
                }
            }
            copyEyeWithLut(firstBmp, firstSrcX, 0)
            copyEyeWithLut(secondBmp, secondSrcX, eyeW)
            return out
        }

        // softEdge 路径直接写入预乘 RGBA 字节流，规避 Bitmap.setPixels 对 RGB 的二次预乘导致黑边；
        // 中心安全区跳过柔焦采样与浮点距离计算，边缘仅从轻量柔焦金字塔网格做无分配双线性插值
        val totalW = eyeW * 2
        val outRgba = ByteArray(totalW * h * 4)
        val lutBytes = lut?.let { ByteArray(256) { i -> it[i].toByte() } }
        val opaqueByte = 0xFF.toByte()

        val blurGridW = (eyeW / 4).coerceAtLeast(32)
        val blurGridH = (h / 4).coerceAtLeast(24)
        val maxGx = blurGridW - 1
        val maxGy = blurGridH - 1
        val gridX0 = IntArray(eyeW)
        val gridX1 = IntArray(eyeW)
        val gridWx = FloatArray(eyeW)
        for (x in 0 until eyeW) {
            val fx = (((x + 0.5f) / eyeW) * blurGridW - 0.5f).coerceIn(0f, maxGx.toFloat())
            val gx0 = fx.toInt()
            gridX0[x] = gx0
            gridX1[x] = minOf(gx0 + 1, maxGx)
            gridWx[x] = fx - gx0
        }

        val eyeAspect = eyeW.toFloat() / h.toFloat()

        fun copySoftEyeToBuffer(src: Bitmap, srcX: Int, dstX: Int) {
            val blurGrid = buildSoftBlurGrid(src, srcX, eyeW, h, blurGridW, blurGridH)
            val gridPx = blurGrid.pixels
            var y = 0
            while (y < h) {
                val rows = minOf(stripH, h - y)
                src.getPixels(buf, 0, eyeW, srcX, y, eyeW, rows)
                for (row in 0 until rows) {
                    val absY = y + row
                    val ny = (absY + 0.5f) / h
                    val srcRowBase = row * eyeW
                    val outRowBase = (absY * totalW + dstX) * 4

                    val fy = (ny * blurGridH - 0.5f).coerceIn(0f, maxGy.toFloat())
                    val gy0 = fy.toInt()
                    val gy1 = minOf(gy0 + 1, maxGy)
                    val wy = fy - gy0
                    val invWy = 1f - wy
                    val gRow0 = gy0 * blurGridW
                    val gRow1 = gy1 * blurGridW

                    val (fastStart, fastEnd) = StereoDisplayMath.safeInteriorXBounds(absY, eyeW, h)

                    fun writeSoftPixel(x: Int) {
                        val px = buf[srcRowBase + x]
                        val sr = (px ushr 16) and 0xFF
                        val sg = (px ushr 8) and 0xFF
                        val sb = px and 0xFF
                        val nx = (x + 0.5f) / eyeW
                        val p = StereoDisplayMath.roundedRectEdgeProgress(nx, ny, aspect = eyeAspect)
                        val r: Int
                        val g: Int
                        val b: Int
                        val a: Int
                        if (p <= 0f) {
                            r = lut?.get(sr) ?: sr
                            g = lut?.get(sg) ?: sg
                            b = lut?.get(sb) ?: sb
                            a = 0xFF
                        } else {
                            val gx0 = gridX0[x]
                            val gx1 = gridX1[x]
                            val wx = gridWx[x]
                            val invWx = 1f - wx
                            val w00 = invWx * invWy
                            val w10 = wx * invWy
                            val w01 = invWx * wy
                            val w11 = wx * wy
                            val p00 = gridPx[gRow0 + gx0]
                            val p10 = gridPx[gRow0 + gx1]
                            val p01 = gridPx[gRow1 + gx0]
                            val p11 = gridPx[gRow1 + gx1]
                            val br = ((p00 ushr 16) and 0xFF) * w00 + ((p10 ushr 16) and 0xFF) * w10 +
                                ((p01 ushr 16) and 0xFF) * w01 + ((p11 ushr 16) and 0xFF) * w11
                            val bg = ((p00 ushr 8) and 0xFF) * w00 + ((p10 ushr 8) and 0xFF) * w10 +
                                ((p01 ushr 8) and 0xFF) * w01 + ((p11 ushr 8) and 0xFF) * w11
                            val bb = (p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                                (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11

                            val blurMix = StereoDisplayMath.edgeBlurMix(p)
                            val opacity = StereoDisplayMath.edgeOpacity(p)
                            val mr = sr + (br - sr) * blurMix
                            val mg = sg + (bg - sg) * blurMix
                            val mb = sb + (bb - sb) * blurMix
                            r = StereoDisplayMath.premultiplyChannelWithLut(mr, opacity, lut)
                            g = StereoDisplayMath.premultiplyChannelWithLut(mg, opacity, lut)
                            b = StereoDisplayMath.premultiplyChannelWithLut(mb, opacity, lut)
                            a = (opacity * 255f).roundToInt().coerceIn(0, 255)
                        }
                        val byteOff = outRowBase + x * 4
                        outRgba[byteOff] = r.toByte()
                        outRgba[byteOff + 1] = g.toByte()
                        outRgba[byteOff + 2] = b.toByte()
                        outRgba[byteOff + 3] = a.toByte()
                    }

                    for (x in 0 until fastStart) writeSoftPixel(x)

                    if (fastStart < fastEnd) {
                        if (lutBytes != null) {
                            for (x in fastStart until fastEnd) {
                                val px = buf[srcRowBase + x]
                                val byteOff = outRowBase + x * 4
                                outRgba[byteOff] = lutBytes[(px ushr 16) and 0xFF]
                                outRgba[byteOff + 1] = lutBytes[(px ushr 8) and 0xFF]
                                outRgba[byteOff + 2] = lutBytes[px and 0xFF]
                                outRgba[byteOff + 3] = opaqueByte
                            }
                        } else {
                            for (x in fastStart until fastEnd) {
                                val px = buf[srcRowBase + x]
                                val byteOff = outRowBase + x * 4
                                outRgba[byteOff] = (px ushr 16).toByte()
                                outRgba[byteOff + 1] = (px ushr 8).toByte()
                                outRgba[byteOff + 2] = px.toByte()
                                outRgba[byteOff + 3] = opaqueByte
                            }
                        }
                    }

                    for (x in fastEnd until eyeW) writeSoftPixel(x)
                }
                y += rows
            }
        }

        copySoftEyeToBuffer(firstBmp, firstSrcX, 0)
        copySoftEyeToBuffer(secondBmp, secondSrcX, eyeW)
        out.copyPixelsFromBuffer(ByteBuffer.wrap(outRgba))
        return out
    }

    private class SoftBlurGrid(val pixels: IntArray)

    private fun buildSoftBlurGrid(
        src: Bitmap,
        srcX: Int,
        eyeW: Int,
        h: Int,
        mid1W: Int,
        mid1H: Int,
    ): SoftBlurGrid {
        val mid1 = Bitmap.createBitmap(mid1W, mid1H, Bitmap.Config.ARGB_8888)
        var mid2: Bitmap? = null
        var tiny: Bitmap? = null
        var up1: Bitmap? = null
        try {
            val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
            Canvas(mid1).drawBitmap(
                src,
                Rect(srcX, 0, srcX + eyeW, h),
                Rect(0, 0, mid1W, mid1H),
                filterPaint,
            )

            val mid2W = (eyeW / 12).coerceIn(48, 128)
            val mid2H = (h / 12).coerceIn(36, 96)
            mid2 = Bitmap.createScaledBitmap(mid1, mid2W, mid2H, true)

            val blurW = (eyeW / 28).coerceIn(24, 56)
            val blurH = (h / 28).coerceIn(18, 42)
            tiny = Bitmap.createScaledBitmap(mid2, blurW, blurH, true)

            up1 = Bitmap.createScaledBitmap(tiny, mid1W, mid1H, true)
            val pixels = IntArray(mid1W * mid1H)
            up1.getPixels(pixels, 0, mid1W, 0, 0, mid1W, mid1H)
            return SoftBlurGrid(pixels)
        } finally {
            if (up1 != null && up1 !== tiny && up1 !== mid2 && up1 !== mid1) up1.recycle()
            if (tiny != null && tiny !== mid2 && tiny !== mid1) tiny.recycle()
            if (mid2 != null && mid2 !== mid1) mid2.recycle()
            mid1.recycle()
        }
    }

    private fun computeInSampleSize(jpegBytes: ByteArray, maxEyeLongSide: Int): Int {
        if (maxEyeLongSide <= 0) return 1
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        val longSide = maxOf(bounds.outWidth, bounds.outHeight)
        if (longSide <= 0) return 1
        var sample = 1
        while (longSide / (sample * 2) >= maxEyeLongSide) {
            sample *= 2
        }
        return sample
    }
}
