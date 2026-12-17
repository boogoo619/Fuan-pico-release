package com.fuan.notes.ui.note

import android.net.Uri
import android.webkit.WebResourceResponse
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.core.vault.VaultIndex
import com.fuan.notes.core.vault.VaultPaths
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * 拦截 `fuan-image://<clientId>/<encodedTarget>`，通过 [VaultIndex.resolve] 安全读取当前仓库图片。
 *
 * `WebViewClient.shouldInterceptRequest` 运行在 WebView 后台线程，因此每次请求动态读取最新快照。
 */
class NoteImageProvider(
    private val indexProvider: () -> VaultIndex,
    private val files: VaultFiles,
    private val currentPathProvider: () -> String?,
) {
    fun intercept(uri: Uri): WebResourceResponse {
        if (uri.scheme != SCHEME) return notFoundResponse()
        val resolved = resolveImageFile(
            encodedPath = uri.encodedPath,
            index = indexProvider(),
            files = files,
            currentNotePath = currentPathProvider(),
        ) ?: return notFoundResponse()

        return try {
            val stream = FileInputStream(resolved.file)
            WebResourceResponse(
                resolved.mimeType,
                null,
                200,
                "OK",
                mapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Cache-Control" to "no-store",
                ),
                stream,
            )
        } catch (_: Exception) {
            notFoundResponse()
        }
    }

    internal data class ResolvedImage(
        val vaultPath: String,
        val file: File,
        val mimeType: String,
    )

    internal companion object {
        const val SCHEME = "fuan-image"

        private val MIME_TYPES = mapOf(
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "webp" to "image/webp",
            "gif" to "image/gif",
            "bmp" to "image/bmp",
            "heic" to "image/heic",
            "heif" to "image/heic",
            "svg" to "image/svg+xml",
        )

        fun mimeTypeFor(path: String): String? {
            val ext = VaultPaths.extension(path).lowercase()
            return MIME_TYPES[ext]
        }

        fun resolveImageFile(
            encodedPath: String?,
            index: VaultIndex,
            files: VaultFiles,
            currentNotePath: String?,
        ): ResolvedImage? {
            val raw = encodedPath?.trimStart('/').orEmpty()
            if (raw.isBlank()) return null

            val decoded = VaultPaths.urlDecode(raw).trim()
            if (decoded.isBlank() || decoded.contains('\u0000')) return null

            // 拒绝显式包含目录穿越段或隐藏路径的请求，避免绕过 VaultIndex 访问 .fuan 等私有目录
            val rawSegments = decoded.replace('\\', '/').split('/')
            if (rawSegments.any { it == ".." || it.startsWith(".") && it != "." }) {
                return null
            }

            val resolvedPath = index.resolve(decoded, currentNotePath) ?: return null
            if (resolvedPath.split('/').any { it.startsWith(".") }) return null

            val mime = mimeTypeFor(resolvedPath) ?: return null

            return runCatching {
                val rootCanonical = files.root.canonicalFile
                val targetCanonical = files.file(resolvedPath).canonicalFile
                val rootPrefix = rootCanonical.path.let {
                    if (it.endsWith(File.separator)) it else it + File.separator
                }
                if (!targetCanonical.isFile || !targetCanonical.path.startsWith(rootPrefix)) {
                    null
                } else {
                    ResolvedImage(resolvedPath, targetCanonical, mime)
                }
            }.getOrNull()
        }

        fun notFoundResponse(): WebResourceResponse = WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Not Found",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
        )
    }
}
