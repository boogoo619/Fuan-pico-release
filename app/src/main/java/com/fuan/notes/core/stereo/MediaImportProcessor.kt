package com.fuan.notes.core.stereo

data class ProcessedMedia(
    val bytes: ByteArray,
    val extension: String,
    val isStereo: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProcessedMedia) return false
        return bytes.contentEquals(other.bytes) &&
            extension == other.extension &&
            isStereo == other.isStereo
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + isStereo.hashCode()
        return result
    }
}

/**
 * 媒体导入统一前置处理器：
 * 1. 已是单文件立体 JPEG + MPF -> 原样保留，标记 `jpg` + `isStereo = true`；
 * 2. 系统立体 HEIC（`meta -> grpl -> ster`）-> 转封为单文件 JPEG + MPF；失败时尝试降级 2D JPEG；
 * 3. 普通 2D HEIC -> 转为普通 `.jpg`（确保 WebView / 画布 / 跨端兼容）；
 * 4. 其余普通 2D 图片 -> 原样保留，`jpeg` 规范化为 `jpg`。
 */
object MediaImportProcessor {

    fun process(
        rawBytes: ByteArray,
        originalExt: String,
        transcodeStereoHeic: (ByteArray) -> ByteArray?,
        transcodeMonoHeic: (ByteArray) -> ByteArray?,
    ): ProcessedMedia {
        if (StereoPhotoCodec.inspect(rawBytes) != null) {
            return ProcessedMedia(
                bytes = rawBytes,
                extension = "jpg",
                isStereo = true,
            )
        }

        if (HeifStereoParser.parseStereoMeta(rawBytes) != null) {
            val mpfBytes = runCatching { transcodeStereoHeic(rawBytes) }.getOrNull()
            if (mpfBytes != null && StereoPhotoCodec.inspect(mpfBytes) != null) {
                return ProcessedMedia(
                    bytes = mpfBytes,
                    extension = "jpg",
                    isStereo = true,
                )
            }
            val monoBytes = runCatching { transcodeMonoHeic(rawBytes) }.getOrNull()
            if (monoBytes != null && monoBytes.isNotEmpty()) {
                return ProcessedMedia(
                    bytes = monoBytes,
                    extension = "jpg",
                    isStereo = false,
                )
            }
            return ProcessedMedia(
                bytes = rawBytes,
                extension = normalizeExtension(originalExt),
                isStereo = false,
            )
        }

        if (HeifStereoParser.isHeifContainer(rawBytes)) {
            val monoBytes = runCatching { transcodeMonoHeic(rawBytes) }.getOrNull()
            if (monoBytes != null && monoBytes.isNotEmpty()) {
                return ProcessedMedia(
                    bytes = monoBytes,
                    extension = "jpg",
                    isStereo = false,
                )
            }
            return ProcessedMedia(
                bytes = rawBytes,
                extension = normalizeExtension(originalExt),
                isStereo = false,
            )
        }

        return ProcessedMedia(
            bytes = rawBytes,
            extension = normalizeExtension(originalExt),
            isStereo = false,
        )
    }

    private fun normalizeExtension(originalExt: String): String =
        if (originalExt.equals("jpeg", ignoreCase = true)) "jpg" else originalExt.lowercase()
}
