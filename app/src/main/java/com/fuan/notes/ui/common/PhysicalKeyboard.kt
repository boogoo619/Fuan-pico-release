package com.fuan.notes.ui.common

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * 纯判断函数：识别真正外接的全字母实体键盘（蓝牙 / USB / 2.4G），
 * 排除系统虚拟键盘以及手柄、鼠标、音量键等非全字母输入设备。
 */
internal fun isPhysicalAlphabeticKeyboard(
    isVirtual: Boolean,
    isExternal: Boolean,
    keyboardType: Int,
): Boolean = !isVirtual && isExternal && keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC

/** 检查当前系统是否已连接至少一台外接全字母实体键盘（免额外权限）。 */
internal fun hasPhysicalKeyboard(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(InputManager::class.java) ?: return false
    manager.inputDeviceIds.any { id ->
        val device = manager.getInputDevice(id) ?: return@any false
        isPhysicalAlphabeticKeyboard(
            isVirtual = device.isVirtual,
            isExternal = device.isExternal,
            keyboardType = device.keyboardType,
        )
    }
}.getOrDefault(false)

/** 实时监听外接实体键盘的连接与断开。 */
@Composable
internal fun rememberHasPhysicalKeyboard(): Boolean {
    val context = LocalContext.current
    var connected by remember(context) { mutableStateOf(hasPhysicalKeyboard(context)) }
    DisposableEffect(context) {
        val manager = runCatching { context.getSystemService(InputManager::class.java) }.getOrNull()
        val refresh = { connected = hasPhysicalKeyboard(context) }
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refresh()
            override fun onInputDeviceRemoved(deviceId: Int) = refresh()
            override fun onInputDeviceChanged(deviceId: Int) = refresh()
        }
        if (manager != null) {
            runCatching { manager.registerInputDeviceListener(listener, Handler(Looper.getMainLooper())) }
        }
        onDispose {
            if (manager != null) {
                runCatching { manager.unregisterInputDeviceListener(listener) }
            }
        }
    }
    return connected
}
