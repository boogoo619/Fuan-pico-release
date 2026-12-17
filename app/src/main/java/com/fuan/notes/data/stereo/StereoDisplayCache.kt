package com.fuan.notes.data.stereo

import android.graphics.Bitmap
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.StereoDisplayMath
import com.fuan.notes.core.stereo.StereoPhotoCodec
import com.fuan.notes.core.stereo.StereoPhotoInfo
import com.fuan.notes.core.stereo.StereoToneMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class StereoDisplayCacheKey(
    val filePath: String,
    val lastModifiedMs: Long,
    val fileSizeBytes: Long,
    val convergence: ConvergencePreset,
    val toneMode: StereoToneMode,
    val swapEyes: Boolean,
    val softEdge: Boolean,
    val maxEyeLongSide: Int = StereoDisplayMath.DEFAULT_MAX_DISPLAY_EYE_SIDE,
)

private data class MetaCacheKey(
    val filePath: String,
    val lastModifiedMs: Long,
    val fileSizeBytes: Long,
)

/**
 * 进程级跨视图立体共享缓存：
 * - 展示位图 LRU（上限 4 项），淘汰时不强行 `recycle()` 可能仍被 Compose 持有的位图；
 * - 立体元信息轻缓存（上限 256 项），避免列表/画布重复扫描文件头；
 * - 底层采用纯 Java `LinkedHashMap` + `synchronized`，确保 JVM 单元测试下调用 `invalidatePath` 安全无崩溃。
 */
object StereoDisplayCache {

    private const val MAX_DISPLAY_CACHE_ENTRIES = 4
    private const val MAX_META_CACHE_ENTRIES = 256

    private val displayLock = Any()
    private val displayCache = object : LinkedHashMap<StereoDisplayCacheKey, ComposedStereoDisplay>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StereoDisplayCacheKey, ComposedStereoDisplay>?): Boolean =
            size > MAX_DISPLAY_CACHE_ENTRIES
    }

    private val metaLock = Any()
    private val metaCache = object : LinkedHashMap<MetaCacheKey, StereoPhotoInfo?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MetaCacheKey, StereoPhotoInfo?>?): Boolean =
            size > MAX_META_CACHE_ENTRIES
    }

    fun inspectCached(file: File): StereoPhotoInfo? {
        if (!file.isFile) return null
        val key = MetaCacheKey(
            filePath = file.absolutePath,
            lastModifiedMs = file.lastModified(),
            fileSizeBytes = file.length(),
        )
        synchronized(metaLock) {
            if (metaCache.containsKey(key)) {
                return metaCache[key]
            }
        }
        val info = StereoPhotoCodec.inspectFile(file)
        synchronized(metaLock) {
            metaCache[key] = info
        }
        return info
    }

    fun isStereoCached(file: File): Boolean = inspectCached(file) != null

    fun getCachedDisplayResult(key: StereoDisplayCacheKey): ComposedStereoDisplay? = synchronized(displayLock) {
        val entry = displayCache[key] ?: return null
        if (entry.bitmap.isRecycled) {
            displayCache.remove(key)
            null
        } else {
            entry
        }
    }

    fun getCachedDisplayBitmap(key: StereoDisplayCacheKey): Bitmap? =
        getCachedDisplayResult(key)?.bitmap

    suspend fun getOrComposeDisplayResult(file: File, key: StereoDisplayCacheKey): ComposedStereoDisplay? {
        getCachedDisplayResult(key)?.let { return it }
        val composed = withContext(Dispatchers.Default) {
            val decoded = StereoDisplayComposer.decodeStereoBitmaps(file, key.maxEyeLongSide)
                ?: return@withContext null
            try {
                StereoDisplayComposer.composeStereoDisplayResult(
                    left = decoded.left,
                    right = decoded.right,
                    convergence = key.convergence,
                    toneMode = key.toneMode,
                    swapEyes = key.swapEyes,
                    softEdge = key.softEdge,
                    metadata = decoded.metadata,
                    maxEyeLongSide = key.maxEyeLongSide,
                )
            } finally {
                decoded.left.recycle()
                decoded.right.recycle()
            }
        } ?: return null

        return synchronized(displayLock) {
            displayCache[key]?.takeIf { !it.bitmap.isRecycled } ?: composed.also { displayCache[key] = it }
        }
    }

    suspend fun getOrComposeDisplayBitmap(file: File, key: StereoDisplayCacheKey): Bitmap? =
        getOrComposeDisplayResult(file, key)?.bitmap

    fun prewarm(key: StereoDisplayCacheKey, left: Bitmap, right: Bitmap): Bitmap {
        getCachedDisplayResult(key)?.let { return it.bitmap }
        val composed = StereoDisplayComposer.composeStereoDisplayResult(
            left = left,
            right = right,
            convergence = key.convergence,
            toneMode = key.toneMode,
            swapEyes = key.swapEyes,
            softEdge = key.softEdge,
            metadata = null,
            maxEyeLongSide = key.maxEyeLongSide,
        )
        return synchronized(displayLock) {
            (displayCache[key]?.takeIf { !it.bitmap.isRecycled } ?: composed.also { displayCache[key] = it }).bitmap
        }
    }

    fun invalidatePath(absolutePath: String) {
        val normalized = absolutePath.trimEnd('/')
        val prefix = "$normalized/"
        synchronized(displayLock) {
            displayCache.keys.removeAll { it.filePath == normalized || it.filePath.startsWith(prefix) }
        }
        synchronized(metaLock) {
            metaCache.keys.removeAll { it.filePath == normalized || it.filePath.startsWith(prefix) }
        }
    }

    fun clearAll() {
        synchronized(displayLock) { displayCache.clear() }
        synchronized(metaLock) { metaCache.clear() }
    }
}
