package com.fuan.notes.data.stereo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import com.fuan.notes.app.DebugProps
import com.fuan.notes.core.stereo.ConvergencePreset
import com.fuan.notes.core.stereo.HeadLevelMath
import com.fuan.notes.core.stereo.StereoCaptureMode
import com.fuan.notes.core.stereo.StereoDisplayMath
import com.fuan.notes.core.stereo.StereoPhotoCodec
import com.fuan.notes.core.stereo.StereoPhotoMetadata
import com.fuan.notes.core.stereo.StereoPhotoSource
import com.fuan.notes.core.stereo.StereoToneMode
import com.fuan.notes.core.stereo.ViewfinderCropMath
import com.pico.spatial.ml.readback.readbackContentSuspend
import com.pico.spatial.ml.securemr.GlobalTensor
import com.pico.spatial.ml.securemr.Pipeline
import com.pico.spatial.ml.securemr.PipelineTensorPlaceholder
import com.pico.spatial.ml.securemr.SpatialMLInstance
import com.pico.spatial.ml.securemr.SpatialMLSession
import com.pico.spatial.ml.securemr.Tensor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * 连拍暂存立体照（内存友好型）：
 * 仅保留 1:1 WYSIWYG 裁切后的 JPEG 字节（quality=92）与轻量缩略图，避免连拍多张引发 OOM；
 * 用户点击「完成」提交时再经 [StereoCaptureEngine.encodeShotToMpf] 编码为标准单文件 JPEG + MPF 写入仓库。
 */
data class StagedStereoShot(
    val id: String,
    val leftJpeg: ByteArray,
    val rightJpeg: ByteArray,
    val thumbnail: Bitmap,
    val metadata: StereoPhotoMetadata,
) {
    val isLowLight: Boolean get() = metadata.avgLuma < LOW_LIGHT_LUMA_THRESHOLD

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StagedStereoShot) return false
        return id == other.id &&
            leftJpeg.contentEquals(other.leftJpeg) &&
            rightJpeg.contentEquals(other.rightJpeg) &&
            thumbnail == other.thumbnail &&
            metadata == other.metadata
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + leftJpeg.contentHashCode()
        result = 31 * result + rightJpeg.contentHashCode()
        result = 31 * result + thumbnail.hashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }

    companion object {
        const val LOW_LIGHT_LUMA_THRESHOLD = 52f
    }
}

/**
 * 生产版 SpatialML 双目采集引擎（锁定 1:1 无拉伸全画幅 `2464×2464` + 1:1 WYSIWYG 裁切）与模拟器 Mock 链路。
 *
 * 严格遵循 `docs/pitfalls/pico.md` #35：
 * - `SpatialMLSession.InitInfo(2464, 2464, 0, 0, 0, ContainerType.DISABLED)`（必须 1:1 避免底层非等比拉伸）；
 * - `Tensor.MultiDimensionalInitInfo(..., intArrayOf(2464, 2464))`（高在前）；
 * - `Pipeline.rectifiedVSTAccess(rightRgbLocal, leftRgbLocal, tsPlaceholder, camPlaceholder)`（右眼在前）；
 * - `RGB_TO_RGBA` 输出后强置 alpha=`0xFF`；复用同一 Session，不手动关闭原生句柄。
 */
class StereoCaptureEngine(private val appContext: Context) {

    private val mutex = Mutex()

    @Volatile
    private var instance: SpatialMLInstance? = null

    private var activeBundle: SessionBundle? = null
    private var lastTimestampKey: String = ""

    private class SessionBundle(
        val session: SpatialMLSession,
        val pipeline: Pipeline,
        val leftGlobal: GlobalTensor,
        val rightGlobal: GlobalTensor,
        val tsGlobal: GlobalTensor,
        val camGlobal: GlobalTensor,
        val bindings: Map<PipelineTensorPlaceholder, GlobalTensor>,
        var lastTask: Pipeline.RunTask? = null,
    )

    private suspend fun ensureBundle(): SessionBundle {
        activeBundle?.let { return it }

        val inst = instance ?: SpatialMLInstance.create(appContext).also { instance = it }
        val ready = withTimeoutOrNull(10_000L) {
            while (!inst.ready) delay(100L)
            true
        } == true
        if (!ready) {
            Log.w(TAG, "SpatialML 服务连接超时（10s 内未就绪）")
            error("立体相机初始化超时，请稍后重试")
        }

        val session = inst.createSession(
            SpatialMLSession.InitInfo(
                imageWidth = CAPTURE_WIDTH,
                imageHeight = CAPTURE_HEIGHT,
                containerWidth = 0,
                containerHeight = 0,
                containerDepth = 0,
                containerType = SpatialMLSession.ContainerType.DISABLED,
            )
        ) ?: run {
            Log.e(TAG, "SpatialML createSession 返回空，相机服务不可用")
            error("无法启动立体相机，请检查相机权限后重试")
        }

        val dims = intArrayOf(CAPTURE_HEIGHT, CAPTURE_WIDTH)
        val leftGlobal = session.newGlobalTensor(
            Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8A8_U, dims)
        )
        val rightGlobal = session.newGlobalTensor(
            Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8A8_U, dims)
        )
        val tsGlobal = session.newGlobalTensor(Tensor.TimeStampInitInfo())
        val camGlobal = session.newGlobalTensor(
            Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32, intArrayOf(3, 3))
        )

        lateinit var leftPlaceholder: PipelineTensorPlaceholder
        lateinit var rightPlaceholder: PipelineTensorPlaceholder
        lateinit var tsPlaceholder: PipelineTensorPlaceholder
        lateinit var camPlaceholder: PipelineTensorPlaceholder

        val pipeline = session.newPipeline().apply {
            leftPlaceholder = newPlaceholder(
                Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8A8_U, dims)
            )
            rightPlaceholder = newPlaceholder(
                Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8A8_U, dims)
            )
            tsPlaceholder = newPlaceholder(Tensor.TimeStampInitInfo())
            camPlaceholder = newPlaceholder(
                Tensor.MultiDimensionalInitInfo(Tensor.DataType.FLOAT32, intArrayOf(3, 3))
            )

            val leftRgbLocal = newLocalTensor(
                Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8_U, dims)
            )
            val rightRgbLocal = newLocalTensor(
                Tensor.MultiDimensionalInitInfo(Tensor.DataType.Image.R8G8B8_U, dims)
            )

            rectifiedVSTAccess(
                rightImageResult = rightRgbLocal,
                leftImageResult = leftRgbLocal,
                timestampResult = tsPlaceholder,
                cameraMatrixResult = camPlaceholder,
            )
            convertColor(Pipeline.ColorConversion.RGB_TO_RGBA, rightRgbLocal, rightPlaceholder)
            convertColor(Pipeline.ColorConversion.RGB_TO_RGBA, leftRgbLocal, leftPlaceholder)
        }

        val bindings = mapOf(
            leftPlaceholder to leftGlobal,
            rightPlaceholder to rightGlobal,
            tsPlaceholder to tsGlobal,
            camPlaceholder to camGlobal,
        )

        return SessionBundle(
            session = session,
            pipeline = pipeline,
            leftGlobal = leftGlobal,
            rightGlobal = rightGlobal,
            tsGlobal = tsGlobal,
            camGlobal = camGlobal,
            bindings = bindings,
        ).also {
            activeBundle = it
            lastTimestampKey = ""
        }
    }

    /** 预热会话并读取相机视场角 `(hFovDeg, vFovDeg)`；Mock 开启或首帧内参全 0 时以 `76.35f to 76.35f` 兜底。 */
    suspend fun warmUpAndReadIntrinsics(): Pair<Float, Float> {
        if (DebugProps.isDebuggable(appContext) && withContext(Dispatchers.IO) { isMockCaptureEnabled(appContext) }) {
            return DEFAULT_HFOV_DEG to DEFAULT_VFOV_DEG
        }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val bundle = ensureBundle()
                bundle.lastTask = bundle.pipeline.submit(bundle.bindings, null, bundle.lastTask)
                val ts = waitForFreshTimestamp(bundle, timeoutMs = 2_000L)
                if (ts != null) {
                    lastTimestampKey = ts.key
                }
                val k = readCameraMatrix(bundle.camGlobal)
                safeFovPair(k)
            }
        }
    }

    /**
     * 抓取一对同步双目画面并按 1:1 WYSIWYG 裁切为内存暂存条目（[StagedStereoShot]）。
     * 若 `debug.fuan.camera.mock` 开启，则在内存中绘制带真实视差的立体样本走通全链路。
     */
    suspend fun captureShot(
        mode: StereoCaptureMode,
        rollDeg: Float,
        pitchDeg: Float,
    ): StagedStereoShot {
        if (DebugProps.isDebuggable(appContext) && withContext(Dispatchers.IO) { isMockCaptureEnabled(appContext) }) {
            return withContext(Dispatchers.Default) {
                generateMockStereoShot(mode, rollDeg, pitchDeg)
            }
        }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val bundle = ensureBundle()
                bundle.lastTask = bundle.pipeline.submit(bundle.bindings, null, bundle.lastTask)

                val ts = waitForFreshTimestamp(bundle, timeoutMs = 2_200L)
                    ?: run {
                        Log.w(TAG, "双目采集超时：2200ms 内未获取到新的相机曝光帧")
                        error("未能获取相机画面，请检查相机权限后重试")
                    }
                lastTimestampKey = ts.key

                val expectedBytes = CAPTURE_WIDTH * CAPTURE_HEIGHT * 4
                val leftBytes = readRgbaBytes(bundle.leftGlobal, expectedBytes)
                val rightBytes = readRgbaBytes(bundle.rightGlobal, expectedBytes)
                val k = readCameraMatrix(bundle.camGlobal)
                val avgLuma = computeAvgLuma(leftBytes)

                val fullLeft = rgbaBytesToBitmap(leftBytes, CAPTURE_WIDTH, CAPTURE_HEIGHT)
                val fullRight = rgbaBytesToBitmap(rightBytes, CAPTURE_WIDTH, CAPTURE_HEIGHT)
                try {
                    buildStagedShot(
                        fullLeft = fullLeft,
                        fullRight = fullRight,
                        intrinsics = k,
                        mode = mode,
                        rollDeg = rollDeg,
                        pitchDeg = pitchDeg,
                        avgLuma = avgLuma,
                        timestampSec = ts.sec,
                        timestampNanos = ts.nanos,
                    )
                } finally {
                    fullLeft.recycle()
                    fullRight.recycle()
                }
            }
        }
    }

    /** 将暂存条目编码为标准单文件 JPEG + MPF（CIPA DC-007）+ XMP 元数据。 */
    fun encodeShotToMpf(shot: StagedStereoShot): ByteArray =
        StereoPhotoCodec.encode(shot.leftJpeg, shot.rightJpeg, shot.metadata)

    /** 解码暂存单张左眼图，供世界锁定预览卡「左眼 / 平面」视图使用。 */
    suspend fun decodeLeftBitmap(shot: StagedStereoShot): Bitmap? = withContext(Dispatchers.Default) {
        BitmapFactory.decodeByteArray(shot.leftJpeg, 0, shot.leftJpeg.size)
    }

    /** 为世界锁定预览卡合成立体展示结果（默认智能窗 AUTO 会聚 + sRGB 补偿 + 圆角柔边）。 */
    suspend fun composePreviewStereoResult(shot: StagedStereoShot): ComposedStereoDisplay? = withContext(Dispatchers.Default) {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val left = BitmapFactory.decodeByteArray(shot.leftJpeg, 0, shot.leftJpeg.size, opts) ?: return@withContext null
        val right = BitmapFactory.decodeByteArray(shot.rightJpeg, 0, shot.rightJpeg.size, opts)
        if (right == null) {
            left.recycle()
            return@withContext null
        }
        try {
            StereoDisplayComposer.composeStereoDisplayResult(
                left = left,
                right = right,
                convergence = ConvergencePreset.AUTO,
                toneMode = StereoToneMode.SRGB_LIFT,
                swapEyes = false,
                softEdge = true,
                metadata = shot.metadata,
                maxEyeLongSide = StereoDisplayMath.DEFAULT_MAX_DISPLAY_EYE_SIDE,
            )
        } finally {
            left.recycle()
            right.recycle()
        }
    }

    suspend fun composePreviewStereoBitmap(shot: StagedStereoShot): Bitmap? =
        composePreviewStereoResult(shot)?.bitmap

    private fun generateMockStereoShot(
        mode: StereoCaptureMode,
        rollDeg: Float,
        pitchDeg: Float,
    ): StagedStereoShot {
        val fx = (CAPTURE_WIDTH / (2.0 * tan(Math.toRadians(DEFAULT_HFOV_DEG / 2.0)))).toFloat()
        val fy = (CAPTURE_HEIGHT / (2.0 * tan(Math.toRadians(DEFAULT_VFOV_DEG / 2.0)))).toFloat()
        val intrinsics = CameraIntrinsics(
            fx = fx,
            fy = fy,
            cx = CAPTURE_WIDTH * 0.5f,
            cy = CAPTURE_HEIGHT * 0.5f,
        )
        val fullLeft = Bitmap.createBitmap(CAPTURE_WIDTH, CAPTURE_HEIGHT, Bitmap.Config.ARGB_8888)
        val fullRight = Bitmap.createBitmap(CAPTURE_WIDTH, CAPTURE_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            drawMockStereoEye(fullLeft, eyeShiftPx = 0f, mode = mode)
            // 模拟真实物理双目水平视差（前景负视差，背景微视差）
            drawMockStereoEye(fullRight, eyeShiftPx = -56f, mode = mode)
            val nowMs = System.currentTimeMillis()
            return buildStagedShot(
                fullLeft = fullLeft,
                fullRight = fullRight,
                intrinsics = intrinsics,
                mode = mode,
                rollDeg = rollDeg,
                pitchDeg = pitchDeg,
                avgLuma = 148f,
                timestampSec = nowMs / 1000L,
                timestampNanos = (nowMs % 1000L) * 1_000_000L,
            )
        } finally {
            fullLeft.recycle()
            fullRight.recycle()
        }
    }

    private fun drawMockStereoEye(target: Bitmap, eyeShiftPx: Float, mode: StereoCaptureMode) {
        val canvas = Canvas(target)
        val w = target.width.toFloat()
        val h = target.height.toFloat()

        // 远景背景（微视差 0.25x）
        canvas.drawColor(Color.rgb(24, 30, 42))
        val bgShift = eyeShiftPx * 0.25f
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 120, 175, 225)
            strokeWidth = 3f
        }
        val step = 160f
        var x = (bgShift % step)
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += step
        }
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += step
        }

        // 中景桌板（0.6x 视差）
        val midShift = eyeShiftPx * 0.6f
        val deskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(42, 52, 68)
        }
        canvas.drawRoundRect(
            RectF(w * 0.12f + midShift, h * 0.14f, w * 0.88f + midShift, h * 0.88f),
            44f,
            44f,
            deskPaint,
        )

        // 前景白纸文档卡片（1.0x 视差）
        val cardW = if (mode == StereoCaptureMode.DOCUMENT) 960f else 1320f
        val cardH = if (mode == StereoCaptureMode.DOCUMENT) 1280f else 980f
        val cardLeft = (w - cardW) * 0.5f + eyeShiftPx
        val cardTop = (h - cardH) * 0.5f
        val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 0, 0, 0)
        }
        canvas.drawRoundRect(
            RectF(cardRect.left + 12f, cardRect.top + 18f, cardRect.right + 12f, cardRect.bottom + 18f),
            36f,
            36f,
            shadowPaint,
        )
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(246, 244, 238)
        }
        canvas.drawRoundRect(cardRect, 36f, 36f, cardPaint)

        // 卡片标题与中英文测试文本 / 待办项
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(34, 150, 118)
        }
        canvas.drawRoundRect(
            RectF(cardLeft + 72f, cardTop + 88f, cardLeft + 260f, cardTop + 128f),
            20f,
            20f,
            accentPaint,
        )
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            isFakeBoldText = true
        }
        canvas.drawText("FUAN VST", cardLeft + 96f, cardTop + 117f, tagPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(26, 30, 38)
            textSize = 52f
            isFakeBoldText = true
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(55, 65, 81)
            textSize = 38f
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(107, 114, 128)
            textSize = 30f
        }
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        canvas.drawText("空间笔记拍摄测试 · $stamp", cardLeft + 72f, cardTop + 215f, titlePaint)
        canvas.drawText("Spatial Stereo Capture (${CAPTURE_WIDTH}x${CAPTURE_HEIGHT})", cardLeft + 72f, cardTop + 280f, subPaint)

        val todos = listOf(
            "[x] 双目时间同步抓拍与 1:1 WYSIWYG 裁切",
            "[ ] 整理白板重点：AGP 8.13.2 / Spatial BOM 6.3.4",
            "[ ] 确认标准会聚窗面（3.5%）与柔边羽化",
        )
        var lineY = cardTop + 375f
        for (line in todos) {
            canvas.drawText(line, cardLeft + 72f, lineY, bodyPaint)
            lineY += 72f
        }
    }

    private fun buildStagedShot(
        fullLeft: Bitmap,
        fullRight: Bitmap,
        intrinsics: CameraIntrinsics,
        mode: StereoCaptureMode,
        rollDeg: Float,
        pitchDeg: Float,
        avgLuma: Float,
        timestampSec: Long,
        timestampNanos: Long,
    ): StagedStereoShot {
        val crop = ViewfinderCropMath.computeWysiwygCropRect(
            imageWidth = CAPTURE_WIDTH,
            imageHeight = CAPTURE_HEIGHT,
            fx = intrinsics.fx,
            fy = intrinsics.fy,
            cx = intrinsics.cx,
            cy = intrinsics.cy,
            mode = mode,
        )
        val cropLeft = Bitmap.createBitmap(fullLeft, crop.left, crop.top, crop.width, crop.height)
        val cropRight = Bitmap.createBitmap(fullRight, crop.left, crop.top, crop.width, crop.height)
        try {
            val leftJpeg = encodeJpegBytes(cropLeft, JPEG_QUALITY)
            val rightJpeg = encodeJpegBytes(cropRight, JPEG_QUALITY)
            val thumbnail = buildThumbnail(cropLeft)

            val validK = intrinsics.fx.isFinite() && intrinsics.fy.isFinite() &&
                intrinsics.fx > 1f && intrinsics.fy > 1f
            val (hFovDeg, vFovDeg) = safeFovPair(intrinsics)
            val effFx = if (validK) intrinsics.fx else (CAPTURE_WIDTH / (2.0 * tan(Math.toRadians(DEFAULT_HFOV_DEG / 2.0)))).toFloat()
            val effFy = if (validK) intrinsics.fy else (CAPTURE_HEIGHT / (2.0 * tan(Math.toRadians(DEFAULT_VFOV_DEG / 2.0)))).toFloat()
            val effCx = if (validK && intrinsics.cx > 0f && intrinsics.cx < CAPTURE_WIDTH) intrinsics.cx else CAPTURE_WIDTH * 0.5f
            val effCy = if (validK && intrinsics.cy > 0f && intrinsics.cy < CAPTURE_HEIGHT) intrinsics.cy else CAPTURE_HEIGHT * 0.5f

            val metadata = StereoPhotoMetadata(
                source = StereoPhotoSource.FUAN_VST,
                captureMode = mode,
                defaultConvergence = ConvergencePreset.AUTO,
                width = crop.width,
                height = crop.height,
                fx = effFx,
                fy = effFy,
                cx = effCx - crop.left,
                cy = effCy - crop.top,
                hFovDeg = hFovDeg,
                vFovDeg = vFovDeg,
                rollDeg = rollDeg,
                pitchDeg = pitchDeg,
                avgLuma = avgLuma,
                timestampSec = timestampSec,
                timestampNanos = timestampNanos,
                capturedAtMs = System.currentTimeMillis(),
            )
            return StagedStereoShot(
                id = UUID.randomUUID().toString(),
                leftJpeg = leftJpeg,
                rightJpeg = rightJpeg,
                thumbnail = thumbnail,
                metadata = metadata,
            )
        } finally {
            cropLeft.recycle()
            cropRight.recycle()
        }
    }

    private fun buildThumbnail(src: Bitmap): Bitmap {
        val longSide = maxOf(src.width, src.height).coerceAtLeast(1)
        val scale = THUMBNAIL_MAX_SIDE.toFloat() / longSide.toFloat()
        val tw = (src.width * scale).roundToInt().coerceAtLeast(2)
        val th = (src.height * scale).roundToInt().coerceAtLeast(2)
        return Bitmap.createScaledBitmap(src, tw, th, true)
    }

    private fun encodeJpegBytes(bmp: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream(512 * 1024)
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    private fun safeFovPair(k: CameraIntrinsics): Pair<Float, Float> {
        if (!k.fx.isFinite() || !k.fy.isFinite() || k.fx <= 1f || k.fy <= 1f) {
            return DEFAULT_HFOV_DEG to DEFAULT_VFOV_DEG
        }
        return HeadLevelMath.computeFovFromIntrinsics(CAPTURE_WIDTH, CAPTURE_HEIGHT, k.fx, k.fy)
    }

    private data class TimestampData(val sec: Long, val nanos: Long) {
        val key: String get() = "$sec:$nanos"
        val isZero: Boolean get() = sec == 0L && nanos == 0L
    }

    private data class CameraIntrinsics(val fx: Float, val fy: Float, val cx: Float, val cy: Float)

    private suspend fun waitForFreshTimestamp(bundle: SessionBundle, timeoutMs: Long): TimestampData? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var latest: TimestampData? = null
        while (System.currentTimeMillis() < deadline) {
            val ts = readTimestamp(bundle.tsGlobal)
            latest = ts
            if (!ts.isZero && ts.key != lastTimestampKey) return ts
            delay(55L)
        }
        return latest?.takeIf { !it.isZero }
    }

    private suspend fun readTimestamp(tensor: GlobalTensor): TimestampData =
        tensor.readbackContentSuspend().use { content ->
            val buf = content.buffer.duplicate().order(ByteOrder.nativeOrder())
            buf.rewind()
            if (buf.remaining() < 16) return TimestampData(0L, 0L)
            val secHigh = buf.int
            val secLow = buf.int
            val nsecHigh = buf.int
            val nsecLow = buf.int
            val sec = (secHigh.toLong() shl 32) or (secLow.toLong() and 0xFFFFFFFFL)
            val nanos = (nsecHigh.toLong() shl 32) or (nsecLow.toLong() and 0xFFFFFFFFL)
            TimestampData(sec, nanos)
        }

    private suspend fun readCameraMatrix(tensor: GlobalTensor): CameraIntrinsics =
        tensor.readbackContentSuspend().use { content ->
            val buf = content.buffer.duplicate().order(ByteOrder.nativeOrder())
            buf.rewind()
            if (buf.remaining() < 36) return CameraIntrinsics(0f, 0f, 0f, 0f)
            val m = FloatArray(9) { buf.float }
            CameraIntrinsics(fx = m[0], fy = m[4], cx = m[2], cy = m[5])
        }

    private suspend fun readRgbaBytes(tensor: GlobalTensor, expectedBytes: Int): ByteArray =
        tensor.readbackContentSuspend().use { content ->
            val buf = content.buffer.duplicate()
            buf.rewind()
            if (buf.remaining() < expectedBytes) {
                Log.e(TAG, "RGBA 张量字节不足：期望 $expectedBytes，实际 ${buf.remaining()}")
                error("相机画面读取异常，请稍后重试")
            }
            val bytes = ByteArray(expectedBytes)
            buf.get(bytes)
            // 强制不透明 alpha，防止个别 ROM 返回 alpha = 0 导致图像全透明
            var i = 3
            val opaque = 0xFF.toByte()
            while (i < bytes.size) {
                bytes[i] = opaque
                i += 4
            }
            bytes
        }

    private fun computeAvgLuma(rgba: ByteArray): Float {
        if (rgba.size < 4) return 128f
        var sum = 0.0
        var count = 0
        val stride = 4 * 16
        var i = 0
        while (i + 2 < rgba.size) {
            val r = rgba[i].toInt() and 0xFF
            val g = rgba[i + 1].toInt() and 0xFF
            val b = rgba[i + 2].toInt() and 0xFF
            sum += 0.299 * r + 0.587 * g + 0.114 * b
            count++
            i += stride
        }
        return if (count > 0) (sum / count).toFloat() else 128f
    }

    private fun rgbaBytesToBitmap(rgba: ByteArray, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        return bmp
    }

    companion object {
        private const val TAG = "FuanCam"
        const val CAPTURE_WIDTH = 2464
        const val CAPTURE_HEIGHT = 2464
        const val DEFAULT_HFOV_DEG = 76.35f
        const val DEFAULT_VFOV_DEG = 76.35f
        private const val JPEG_QUALITY = 92
        private const val THUMBNAIL_MAX_SIDE = 240

        fun isMockCaptureEnabled(context: Context): Boolean {
            val raw = DebugProps.get(context, "debug.fuan.camera.mock")
            return raw.isNotEmpty() && raw != "0" && !raw.equals("false", ignoreCase = true)
        }
    }
}
