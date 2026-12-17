package com.fuan.notes.app

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * 统一调试系统属性门控：仅在 Debuggable 构建中允许读取 `debug.fuan.*`，
 * Release 包直接短路返回空串，绝不触发 `Runtime.exec` 或调试后门。
 */
object DebugProps {
    fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun get(context: Context, key: String): String {
        if (!isDebuggable(context)) return ""
        return runCatching {
            val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
            try {
                process.inputStream.bufferedReader().use { it.readText().trim() }
                    .also { process.waitFor() }
            } finally {
                process.destroy()
            }
        }.getOrDefault("")
    }
}
