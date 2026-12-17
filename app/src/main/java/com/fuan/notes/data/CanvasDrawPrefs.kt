package com.fuan.notes.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fuan.notes.core.canvas.CanvasDrawTool
import com.fuan.notes.core.canvas.StrokeSmoothing
import com.fuan.notes.core.canvas.StrokeWidthPreset

/**
 * 本设备跨窗口（2D 无限画布与 3D 桌面沙盘）共享的绘制偏好持久化存储。
 */
object CanvasDrawPrefs {
    private const val FILE = "fuan_device"
    private const val KEY_COLOR = "draw.color"
    private const val KEY_WIDTH = "draw.width"
    private const val KEY_SMOOTHING = "draw.smoothing"
    private const val KEY_LAST_TOOL = "draw.last_tool"

    var color by mutableStateOf<String?>(null)
        private set
    var width by mutableDoubleStateOf(StrokeWidthPreset.DEFAULT.width)
        private set
    var smoothing by mutableStateOf(StrokeSmoothing.DEFAULT)
        private set
    var lastTool by mutableStateOf(CanvasDrawTool.FREEHAND)
        private set

    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        color = prefs.getString(KEY_COLOR, null)?.takeIf { it.isNotBlank() }
        val savedW = prefs.getFloat(KEY_WIDTH, StrokeWidthPreset.DEFAULT.width.toFloat()).toDouble()
        width = if (savedW.isFinite() && savedW > 0.0) savedW else StrokeWidthPreset.DEFAULT.width
        smoothing = StrokeSmoothing.of(prefs.getString(KEY_SMOOTHING, null))
        val rawTool = CanvasDrawTool.of(prefs.getString(KEY_LAST_TOOL, null))
        lastTool = normalizeDrawTool(rawTool)
    }

    fun setColor(context: Context?, value: String?) {
        val next = value?.takeIf { it.isNotBlank() }
        color = next
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()?.apply {
            if (next == null) remove(KEY_COLOR) else putString(KEY_COLOR, next)
        }?.apply()
    }

    fun setWidth(context: Context?, value: Double) {
        val next = if (value.isFinite() && value > 0.0) value else StrokeWidthPreset.DEFAULT.width
        width = next
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putFloat(KEY_WIDTH, next.toFloat())
            ?.apply()
    }

    fun setSmoothing(context: Context?, value: StrokeSmoothing) {
        smoothing = value
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_SMOOTHING, value.raw)
            ?.apply()
    }

    fun setLastTool(context: Context?, value: CanvasDrawTool) {
        val next = normalizeDrawTool(value)
        lastTool = next
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_LAST_TOOL, next.raw)
            ?.apply()
    }

    internal fun resetForTest() {
        loaded = false
        color = null
        width = StrokeWidthPreset.DEFAULT.width
        smoothing = StrokeSmoothing.DEFAULT
        lastTool = CanvasDrawTool.FREEHAND
    }

    private fun normalizeDrawTool(tool: CanvasDrawTool?): CanvasDrawTool = when (tool) {
        CanvasDrawTool.FREEHAND, CanvasDrawTool.CIRCLE, CanvasDrawTool.ARROW -> tool
        else -> CanvasDrawTool.FREEHAND
    }
}
