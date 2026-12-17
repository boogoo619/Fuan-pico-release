package com.fuan.notes.data.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 麦克风薄壳（visionOS `MicrophoneCapture`）：AudioRecord 采集 → 16 kHz 单声道 16 位小端 PCM，每 100 ms 一块（3,200 字节），
 * 给 [com.fuan.notes.core.ai.VoiceAgentRunner]。停顿判断、音量、识别都在 core 里。
 * 需要 `RECORD_AUDIO` 运行时权限（AndroidManifest 已声明）；没授权时 [open] 抛 [SecurityException]，语音按钮按「麦克风不可用」处理。
 */
object MicrophoneCapture {
    const val PERMISSION = Manifest.permission.RECORD_AUDIO
    const val SAMPLE_RATE = 16_000
    const val CHUNK_BYTES = 3_200
    private const val REQUEST_CODE = 4405

    fun granted(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** 弹系统的权限框（从 Context 往上找 Activity；找不到就什么都不做，由界面提示去系统设置打开）。 */
    fun requestPermission(context: Context) {
        var c: Context? = context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        (c as? Activity)?.requestPermissions(arrayOf(PERMISSION), REQUEST_CODE)
    }

    /** 开始录音；收集方停止收集（或语音按钮停止）时自动停下并释放麦克风。 */
    @SuppressLint("MissingPermission")
    fun open(context: Context): Flow<ByteArray> {
        if (!granted(context)) throw SecurityException("没有麦克风权限")
        return callbackFlow {
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK_BYTES * 4),
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                close(IllegalStateException("麦克风打不开"))
                return@callbackFlow
            }
            val stopped = AtomicBoolean(false)
            val released = AtomicBoolean(false)
            try {
                rec.startRecording()
            } catch (e: Exception) {
                if (released.compareAndSet(false, true)) {
                    runCatching { rec.release() }
                }
                close(e)
                return@callbackFlow
            }
            val reader = launch(Dispatchers.IO) {
                val buf = ByteArray(CHUNK_BYTES)
                var readError: Int? = null
                try {
                    while (isActive && !stopped.get()) {
                        var off = 0
                        while (off < CHUNK_BYTES && isActive && !stopped.get()) {
                            val n = rec.read(buf, off, CHUNK_BYTES - off)
                            if (n < 0) {
                                if (!stopped.getAndSet(true)) {
                                    readError = n
                                }
                                break
                            }
                            off += n
                        }
                        if (off == CHUNK_BYTES) trySend(buf.copyOf())
                    }
                } finally {
                    if (released.compareAndSet(false, true)) {
                        runCatching { rec.stop() }
                        runCatching { rec.release() }
                    }
                    readError?.let { code ->
                        close(IllegalStateException("AudioRecord read error: $code"))
                    }
                }
            }
            awaitClose {
                stopped.set(true)
                if (!released.get()) {
                    runCatching { rec.stop() }   // 让阻塞的 read 返回，读线程收尾时释放
                }
                reader.cancel()
            }
        }.flowOn(Dispatchers.IO)
    }
}
