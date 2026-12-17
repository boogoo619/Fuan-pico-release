package com.fuan.notes.data.stereo

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.HeifStereoParser
import com.fuan.notes.core.stereo.StereoCaptureMode
import com.fuan.notes.core.stereo.StereoPhotoCodec
import com.fuan.notes.core.stereo.StereoPhotoMetadata
import com.fuan.notes.core.stereo.StereoPhotoSource
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * 基于 Android API 35 原生 [ImageDecoder] 的 HEIF/HEIC 立体照与单眼 HEIC 转码器：
 * 结合纯 Kotlin [HeifStereoParser] 修补 `pitm` 主项 ID，无任何第三方 native 依赖，
 * 将系统相册双目 `.heic` 统一转封为 浮案 单文件 JPEG + MPF。
 */
object HeifStereoDecoder {

    fun transcodeStereoHeicToMpf(raw: ByteArray, jpegQuality: Int = 92): ByteArray? {
        var leftBmp: Bitmap? = null
        var rightBmp: Bitmap? = null
        return try {
            val meta = HeifStereoParser.parseStereoMeta(raw) ?: return null
            val leftBytes = if (meta.primaryItemId == meta.leftItemId) {
                raw
            } else {
                HeifStereoParser.patchPitm(raw, meta, meta.leftItemId)
            }
            val rightBytes = if (meta.primaryItemId == meta.rightItemId) {
                raw
            } else {
                HeifStereoParser.patchPitm(raw, meta, meta.rightItemId)
            }

            leftBmp = decodeWithImageDecoder(leftBytes)
            rightBmp = decodeWithImageDecoder(rightBytes)
            if (leftBmp.width != rightBmp.width || leftBmp.height != rightBmp.height) {
                return null
            }

            val quality = jpegQuality.coerceIn(1, 100)
            val leftJpeg = compressJpegBytes(leftBmp, quality) ?: return null
            val rightJpeg = compressJpegBytes(rightBmp, quality) ?: return null

            val metadata = StereoPhotoMetadata(
                source = StereoPhotoSource.PICO_SYSTEM,
                captureMode = StereoCaptureMode.SCENE,
                defaultConvergence = ConvergencePreset.AUTO,
                width = leftBmp.width,
                height = leftBmp.height,
                capturedAtMs = System.currentTimeMillis(),
                picoSystemJson = meta.picoExifJson,
            )
            StereoPhotoCodec.encode(leftJpeg, rightJpeg, metadata)
        } catch (_: Throwable) {
            null
        } finally {
            leftBmp?.recycle()
            rightBmp?.recycle()
        }
    }

    fun transcodeMonoHeicToJpeg(raw: ByteArray, jpegQuality: Int = 92): ByteArray? {
        var bmp: Bitmap? = null
        return try {
            bmp = decodeWithImageDecoder(raw)
            compressJpegBytes(bmp, jpegQuality.coerceIn(1, 100))
        } catch (_: Throwable) {
            null
        } finally {
            bmp?.recycle()
        }
    }

    private fun decodeWithImageDecoder(bytes: ByteArray): Bitmap {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        return ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }

    private fun compressJpegBytes(bmp: Bitmap, quality: Int): ByteArray? {
        val out = ByteArrayOutputStream(256 * 1024)
        return if (bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
            out.toByteArray()
        } else {
            null
        }
    }
}
