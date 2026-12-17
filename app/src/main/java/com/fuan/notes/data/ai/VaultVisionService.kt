package com.fuan.notes.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.fuan.notes.core.ai.AiConfig
import com.fuan.notes.core.ai.OpenAiVisionModel
import com.fuan.notes.core.ai.PreparedVisionImage
import com.fuan.notes.core.ai.VisionCache
import com.fuan.notes.core.ai.VisionImageLoader
import com.fuan.notes.core.ai.VisionImagePayload
import com.fuan.notes.core.ai.VisionReader
import com.fuan.notes.core.ai.VisionSha256
import com.fuan.notes.core.ai.VisionTuning
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.stereo.StereoDisplayCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Android 侧读图准备器：
 * - 在 `Dispatchers.IO` 使用 `BitmapFactory` 解码左眼主图；
 * - 长边超过 [VisionTuning.MAX_IMAGE_LONG_SIDE] 时等比缩放；
 * - 压缩为 JPEG（quality=88）+ Base64，及时 `recycle()` 位图，并计算文件流式 SHA-256。
 */
class AndroidVisionImageLoader(private val files: VaultFiles) : VisionImageLoader {
    override suspend fun load(resolvedPath: String): PreparedVisionImage? = withContext(Dispatchers.IO) {
        val file = files.file(resolvedPath)
        if (!file.isFile) return@withContext null
        val sha256 = VisionSha256.of(file) ?: return@withContext null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        var sample = 1
        val maxSide = VisionTuning.MAX_IMAGE_LONG_SIDE
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.path, decodeOpts) ?: return@withContext null
        var scaled: Bitmap? = null
        try {
            val w = decoded.width
            val h = decoded.height
            val longSide = maxOf(w, h)
            val finalBmp = if (longSide > maxSide) {
                val ratio = maxSide.toFloat() / longSide.toFloat()
                val targetW = (w * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (h * ratio).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    scaled = it
                }
            } else {
                decoded
            }
            val out = ByteArrayOutputStream(128 * 1024)
            if (!finalBmp.compress(Bitmap.CompressFormat.JPEG, VisionTuning.JPEG_QUALITY, out)) {
                return@withContext null
            }
            val jpegBytes = out.toByteArray()
            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            PreparedVisionImage(
                sha256 = sha256,
                payload = VisionImagePayload(
                    mimeType = "image/jpeg",
                    base64 = b64,
                    width = finalBmp.width,
                    height = finalBmp.height,
                ),
            )
        } finally {
            if (scaled != null && scaled !== decoded) {
                scaled?.recycle()
            }
            decoded.recycle()
        }
    }
}

object VaultVisionService {
    fun cacheFor(files: VaultFiles): VisionCache = VisionCache(File(files.fuanDir, "vision-cache"))

    fun cacheFor(repo: VaultRepository): VisionCache = cacheFor(repo.files)

    fun readerFor(
        repo: VaultRepository,
        configProvider: () -> AiConfig = { AiServices.config },
    ): VisionReader = VisionReader(
        indexProvider = { repo.index },
        loader = AndroidVisionImageLoader(repo.files),
        cache = cacheFor(repo),
        modelProvider = {
            val cfg = configProvider()
            if (cfg.isVisionReady) OpenAiVisionModel(cfg) else null
        },
        sha256Provider = { resolvedPath ->
            withContext(Dispatchers.IO) {
                VisionSha256.of(repo.files.file(resolvedPath))
            }
        },
        captureModeProvider = { resolvedPath ->
            withContext(Dispatchers.IO) {
                StereoDisplayCache.inspectCached(repo.files.file(resolvedPath))
                    ?.metadata
                    ?.captureMode
                    ?.wireValue
            }
        },
    )

    internal fun invalidateImageTree(files: VaultFiles, target: File, logicalPath: String) {
        val cache = cacheFor(files)
        if (target.isDirectory) {
            target.walkTopDown()
                .filter { it.isFile && FileKind.of(it.name) == FileKind.IMAGE }
                .forEach { cache.invalidateFile(it) }
        } else if (target.isFile && FileKind.of(logicalPath) == FileKind.IMAGE) {
            cache.invalidateFile(target)
        }
    }
}
