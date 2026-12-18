package com.fuan.notes.ui.canvas

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Job

enum class PickerKind { PHOTOS, FILES, MODELS, MARKDOWN_IMPORT, MARKDOWN_EXPORT }

/** 选择器中因格式不支持而被拒绝的文件描述。 */
data class PickerRejection(
    val fileName: String,
    val reason: String,
)

/**
 * 在独立窗口里打开系统选择器（照片、文件、三维模型）。
 *
 * PICO 上一个任务就是一个窗口。直接 `startActivityForResult` 时选择器进的是 浮案 自己的任务，
 * 会撑满画布所在的窗口、没有关闭入口；而带 `NEW_TASK` 启动的选择器虽然是独立窗口，系统却会取消它的结果
 * （「Activity is launching as a new task, so cancelling activity result」）。
 * 所以这里先在独立任务里开一个只负责转发的 [PickerHostActivity]，选择器在它的任务里打开（普通大小的浮动面板），
 * 选完把结果交回调用处，画布窗口始终不动。
 */
object PickerWindow {
    private var pending: ((List<Uri>) -> Job?)? = null
    private var pendingRejected: ((List<PickerRejection>) -> Unit)? = null

    /** [onPicked] 返回读取文件的任务：选择器给的读取权限随转发窗口消失，窗口会等任务结束再关。 */
    fun open(context: Context, kind: PickerKind, onPicked: (List<Uri>) -> Job?) {
        openInternal(context, kind, onRejected = null, onPicked = onPicked)
    }

    private var pendingExportContent: String? = null
    private var pendingExportCallback: ((Boolean, String) -> Unit)? = null

    /** 打开三维模型选择器（仅允许 `.glb` 与 `.usdz`，显式拒绝非自包含的 `.gltf` 及其他扩展名）。 */
    fun openModels(
        context: Context,
        onRejected: (List<PickerRejection>) -> Unit = {},
        onPicked: (List<Uri>) -> Job?,
    ) {
        openInternal(context, PickerKind.MODELS, onRejected = onRejected, onPicked = onPicked)
    }

    /** 打开 Markdown 技能文件选择器。 */
    fun openMarkdownImport(context: Context, onPicked: (Uri) -> Job?) {
        openInternal(context, PickerKind.MARKDOWN_IMPORT, onRejected = null) { uris ->
            val first = uris.firstOrNull() ?: return@openInternal null
            onPicked(first)
        }
    }

    /** 打开系统保存对话框导出单个 `.md` 技能文件。 */
    fun exportMarkdown(
        context: Context,
        suggestedFileName: String,
        content: String,
        onDone: (Boolean, String) -> Unit,
    ) {
        pendingExportContent = content
        pendingExportCallback = onDone
        val safeName = suggestedFileName.trim().ifEmpty { "fuan-skill.md" }.let {
            if (it.endsWith(".md", ignoreCase = true)) it else "$it.md"
        }
        context.startActivity(
            Intent(context, PickerHostActivity::class.java)
                .putExtra(KIND, PickerKind.MARKDOWN_EXPORT.name)
                .putExtra(EXPORT_NAME, safeName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }

    internal fun deliverExport(context: Context, uri: Uri?) {
        val text = pendingExportContent
        val cb = pendingExportCallback
        pendingExportContent = null
        pendingExportCallback = null
        if (uri == null || text == null) {
            cb?.invoke(false, "已取消导出")
            return
        }
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("无法打开写入流")
        }.isSuccess
        cb?.invoke(ok, if (ok) "已导出技能文件" else "导出失败，请检查存储权限")
    }

    private fun openInternal(
        context: Context,
        kind: PickerKind,
        onRejected: ((List<PickerRejection>) -> Unit)?,
        onPicked: (List<Uri>) -> Job?,
    ) {
        pending = onPicked
        pendingRejected = onRejected
        context.startActivity(
            Intent(context, PickerHostActivity::class.java)
                .putExtra(KIND, kind.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }

    internal fun deliver(context: Context, kind: PickerKind, uris: List<Uri>): Job? {
        val callback = pending
        val rejectedCallback = pendingRejected
        pending = null
        pendingRejected = null
        if (uris.isEmpty()) return null

        if (kind != PickerKind.MODELS) {
            return callback?.invoke(uris)
        }

        val accepted = ArrayList<Uri>(uris.size)
        val rejected = ArrayList<PickerRejection>()
        for (uri in uris) {
            val name = resolveDisplayName(context, uri)
            val rejection = validateModelFileName(name)
            if (rejection == null) {
                accepted += uri
            } else {
                rejected += rejection
            }
        }
        if (rejected.isNotEmpty()) {
            rejectedCallback?.invoke(rejected)
        }
        return if (accepted.isEmpty()) null else callback?.invoke(accepted)
    }

    internal fun validateModelFileName(fileName: String?): PickerRejection? {
        val safeName = fileName?.trim().orEmpty().ifEmpty { "未命名文件" }
        val leaf = safeName.substringAfterLast('/')
        val dot = leaf.lastIndexOf('.')
        val ext = if (dot >= 0 && dot < leaf.lastIndex) leaf.substring(dot + 1).lowercase() else ""
        return when (ext) {
            "glb", "usdz" -> null
            "gltf" -> PickerRejection(
                fileName = leaf,
                reason = "不支持独立导入 .gltf（缺少外部 .bin/贴图依赖无法单独导入），请使用自包含的 .glb 或 .usdz：$leaf",
            )
            else -> PickerRejection(
                fileName = leaf,
                reason = if (ext.isEmpty()) {
                    "不支持无扩展名文件，请选择 .glb 或 .usdz 模型：$leaf"
                } else {
                    "不支持的模型格式 .$ext（仅支持 .glb 与 .usdz）：$leaf"
                },
            )
        }
    }

    internal fun resolveDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return queried ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: uri.toString()
    }

    internal const val KIND = "kind"
    internal const val EXPORT_NAME = "export_name"
}

/** 独立任务里的转发窗口：打开选择器、收结果、交回、关闭。 */
class PickerHostActivity : ComponentActivity() {
    private val photos = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { done(it) }
    private val files = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { done(it) }
    private val markdownImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        done(listOfNotNull(uri))
    }
    private val markdownExport = registerForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        PickerWindow.deliverExport(this, uri)
        finish()
    }

    private fun currentKind(): PickerKind =
        intent.getStringExtra(PickerWindow.KIND)?.let { raw ->
            PickerKind.entries.firstOrNull { it.name == raw }
        } ?: PickerKind.PHOTOS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // 重建后选择器还在原任务里，等它的结果
        when (currentKind()) {
            PickerKind.FILES -> files.launch(arrayOf("image/*"))
            PickerKind.MODELS -> files.launch(arrayOf("*/*"))
            PickerKind.PHOTOS -> photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            PickerKind.MARKDOWN_IMPORT -> markdownImport.launch(arrayOf("text/markdown", "text/plain", "*/*"))
            PickerKind.MARKDOWN_EXPORT -> markdownExport.launch(intent.getStringExtra(PickerWindow.EXPORT_NAME) ?: "fuan-skill.md")
        }
    }

    private fun done(uris: List<Uri>) {
        val job = PickerWindow.deliver(this, currentKind(), uris)
        if (job == null) finish() else job.invokeOnCompletion { runOnUiThread { finish() } }
    }
}
