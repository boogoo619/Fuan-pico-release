package com.fuan.notes.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.settings.NewWindowSide
import com.fuan.notes.core.settings.StartupMode
import com.fuan.notes.core.sync.OssConfig
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.StartupPrefs
import com.fuan.notes.data.VaultEntry
import com.fuan.notes.data.WindowPlacementPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.onSecondaryClick
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.Sheet
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 设置（AVP `SyncSettings`，docs/features/oss-sync.md）：仓库列表与新建、阿里云 OSS 配置、AI 服务。
 * 各配置子页用左上角返回。
 */
@Composable
fun SettingsSheet(state: ShellState, initialPage: Int = 0, onDismiss: () -> Unit) {
    var page by remember(initialPage) { mutableStateOf(initialPage) }
    var deleteTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var vaultMessage by remember { mutableStateOf<String?>(null) }
    val title = when (page) {
        1 -> "阿里云 OSS"
        2 -> "AI 服务"
        3 -> "新建仓库"
        else -> "设置"
    }
    val scroll = rememberScrollState()
    if (page != 0) {
        Sheet(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            leadingAction = {
                IconButton(onClick = { page = 0 }, size = IconButtonDefaults.Small, modifier = Modifier.semantics { contentDescription = "返回设置" }) {
                    Icon(FuanIcons.ChevronLeft, null, Modifier.size(20.dp))
                }
            },
        ) {
            Box(Modifier.width(560.dp).heightIn(max = 600.dp)) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
                    when (page) {
                        1 -> OssPage(state)
                        2 -> AiServicesPage()
                        3 -> CreateVaultPage(onCreated = { page = 0 })
                    }
                }
                ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
            }
        }
    } else {
        Sheet(
            onDismissRequest = onDismiss,
            title = { Text(title) },
        ) {
            Box(Modifier.width(560.dp).heightIn(max = 600.dp)) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
                    MainPage(
                        state,
                        vaultMessage = vaultMessage,
                        onOss = { page = 1 },
                        onAi = { page = 2 },
                        onCreate = { page = 3 },
                        onDelete = {
                            vaultMessage = null
                            deleteTarget = it
                        },
                    )
                }
                ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
            }
        }
    }
    deleteTarget?.let { target ->
        DeleteVaultDialog(target, dismiss = { deleteTarget = null }) { cleaned ->
            vaultMessage = if (cleaned) {
                "已删除「${target.name}」。"
            } else {
                "已移除「${target.name}」，剩余本机数据将在下次启动时继续清理。"
            }
            deleteTarget = null
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelSecondary, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PicoTheme.colorScheme.fillTertiary)) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Row(
    label: String,
    detail: String? = null,
    checked: Boolean = false,
    disclosure: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
    leading: (@Composable () -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val canDelete = enabled && onDelete != null
    var showMenu by remember(canDelete) { mutableStateOf(false) }
    val enabledClick = onClick?.takeIf { enabled }
    val interaction = when {
        enabledClick == null -> Modifier
        canDelete -> Modifier.spatialHoverEffect()
            .onSecondaryClick { showMenu = true }
            .combinedClickable(
                onClick = enabledClick,
                onLongClickLabel = "打开仓库操作菜单",
                onLongClick = { showMenu = true },
            )
        else -> Modifier.spatialHoverEffect().clickable(onClick = enabledClick)
    }
    Box {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .then(interaction)
                .semantics { contentDescription = label }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.let { it(); Spacer(Modifier.width(10.dp)) }
            Text(label, modifier = Modifier.weight(1f), color = if (enabled) PicoTheme.colorScheme.labelPrimary else PicoTheme.colorScheme.labelQuaternary)
            detail?.let { Text(it, color = PicoTheme.colorScheme.labelTertiary) }
            if (checked) { Spacer(Modifier.width(10.dp)); Icon(FuanIcons.Check, contentDescription = "当前仓库", modifier = Modifier.size(18.dp)) }
            if (disclosure) { Spacer(Modifier.width(8.dp)); Icon(FuanIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp), tint = PicoTheme.colorScheme.labelTertiary) }
        }
        if (showMenu && onDelete != null) {
            DeleteVaultMenu(dismiss = { showMenu = false }, onDelete = onDelete)
        }
    }
}

@Composable
private fun MainPage(
    state: ShellState,
    vaultMessage: String?,
    onOss: () -> Unit,
    onAi: () -> Unit,
    onCreate: () -> Unit,
    onDelete: (VaultEntry) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    remember { AiServices.init(context) }
    val catalog = Fuan.vaults
    val busy = Fuan.vaultBusy || Fuan.syncing
    var error by remember { mutableStateOf<String?>(null) }
    Section("仓库") {
        catalog?.entries?.forEach { v ->
            key(v.id) {
                val current = v.id == catalog.currentId
                Row(
                    label = v.name,
                    detail = if (v.id in Fuan.ossConfigs) "已配置 OSS" else "仅本地",
                    checked = current,
                    enabled = !busy,
                    onClick = if (current) null else ({
                        scope.launch {
                            error = null
                            runCatching { Fuan.switchVault(v.id) }.onFailure {
                                if (it is CancellationException) throw it
                                error = it.message ?: "切换失败"
                            }
                        }
                    }),
                    onDelete = if (catalog.entries.size > 1 && !current) ({
                        error = null
                        onDelete(v)
                    }) else null,
                )
            }
        }
        Row("新建仓库", enabled = !busy, onClick = onCreate, leading = { Icon(PicoIcons.Outlined.Plus, null, Modifier.size(18.dp)) })
    }
    error?.let { Text(it, color = PicoTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
    vaultMessage?.let { Text(it, color = PicoTheme.colorScheme.labelSecondary, modifier = Modifier.padding(top = 8.dp)) }
    Section("同步") {
        Row("阿里云 OSS", detail = if (Fuan.canSync) "已连接" else "未配置", disclosure = true, enabled = !busy, onClick = onOss)
    }
    // 星图与视觉 AI（star-map-ai.md / spatial-camera-capture.md）：key 只存本设备的加密存储
    Section("AI 服务") {
        Row("语音、大模型、快速判断、视觉模型", detail = aiServicesDetail(), disclosure = true, onClick = onAi)
    }
    // 本设备偏好：启动（默认打开起始页或上次关闭的页面）
    remember { StartupPrefs.init(context) }
    Section("启动") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("启动时打开", color = PicoTheme.colorScheme.labelPrimary)
            SegmentControl(modifier = Modifier.fillMaxWidth()) {
                StartupMode.entries.forEach { mode ->
                    SegmentItem(
                        selected = StartupPrefs.mode == mode,
                        onClick = { StartupPrefs.set(context, mode) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "启动时打开：${mode.label}" },
                        title = { Text(mode.label) },
                    )
                }
            }
            Text(
                if (StartupPrefs.mode == StartupMode.START_PAGE) {
                    "每次打开应用或切换仓库时显示起始页。"
                } else {
                    "打开应用或切换仓库时，恢复上次关闭主窗口前打开的标签页与侧栏状态。"
                },
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
        }
    }
    // 本设备偏好：新窗口出现位置（左侧或右侧，默认右侧）
    remember { WindowPlacementPrefs.init(context) }
    Section("窗口") {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("新窗口出现位置", color = PicoTheme.colorScheme.labelPrimary)
            SegmentControl(modifier = Modifier.fillMaxWidth()) {
                NewWindowSide.entries.forEach { side ->
                    SegmentItem(
                        selected = WindowPlacementPrefs.side == side,
                        onClick = { WindowPlacementPrefs.set(context, side) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "新窗口出现位置：${side.label}" },
                        title = { Text(side.label) },
                    )
                }
            }
            Text(
                "新建笔记窗口、看图浮窗与桌面沙盘时，自动放在当前窗口${WindowPlacementPrefs.side.label}。仅保存在这台设备上。",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
        }
    }
    // 本设备偏好（不写进仓库、不同步）：待办完成与星图引路光提示音
    remember { SoundPrefs.init(context) }
    Section("声音") {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("提示音", color = PicoTheme.colorScheme.labelPrimary)
                Text("勾选待办、星图引路光出现和完成时播放", color = PicoTheme.colorScheme.labelTertiary, style = PicoTheme.typography.bodySmall)
            }
            com.pico.spatial.ui.design.Switch(
                checked = SoundPrefs.enabled,
                onCheckedChange = { SoundPrefs.set(context, it) },
                modifier = Modifier.semantics { contentDescription = "提示音" },
            )
        }
    }
}

@Composable
private fun DeleteVaultMenu(dismiss: () -> Unit, onDelete: () -> Unit) {
    Menu(onDismissRequest = dismiss) {
        MenuItem(
            title = { Text("删除仓库", color = PicoTheme.colorScheme.error) },
            leadingIcon = {
                Icon(PicoIcons.Outlined.Delete, null, Modifier.size(18.dp), tint = PicoTheme.colorScheme.error)
            },
            onClick = {
                dismiss()
                onDelete()
            },
        )
    }
}

@Composable
private fun DeleteVaultDialog(entry: VaultEntry, dismiss: () -> Unit, onDeleted: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by remember(entry.id) { mutableStateOf(false) }
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!deleting) dismiss() },
        title = { Text("删除仓库？") },
        content = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("「${entry.name}」的本机笔记、画布、附件和 OSS 配置将永久删除。云端 OSS 文件会保留。")
                error?.let { Text(it, color = PicoTheme.colorScheme.error) }
            }
        },
        buttons = {
            DialogButtonRow {
                Button(onClick = dismiss, enabled = !deleting, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(
                    onClick = {
                        deleting = true
                        error = null
                        scope.launch {
                            runCatching { Fuan.deleteVault(entry.id) }
                                .onSuccess { onDeleted(it) }
                                .onFailure {
                                    if (it is CancellationException) throw it
                                    error = it.message ?: "删除失败"
                                }
                            deleting = false
                        }
                    },
                    enabled = !deleting && !Fuan.vaultBusy && !Fuan.syncing,
                    modifier = Modifier.weight(1f),
                ) { Text(if (deleting) "删除中…" else "删除仓库", color = PicoTheme.colorScheme.error) }
            }
        },
    )
}

@Composable
private fun CreateVaultPage(onCreated: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TextField(
            value = name,
            onValueChange = { name = it; error = null },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "仓库名称" },
            placeholder = { Text("仓库名称") },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { e -> { Text(e) } },
        )
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(
                onClick = {
                    scope.launch {
                        runCatching { Fuan.createVault(name.trim()) }
                            .onSuccess { onCreated() }
                            .onFailure {
                                if (it is CancellationException) throw it
                                error = it.message ?: "新建失败"
                            }
                    }
                },
                enabled = !Fuan.vaultBusy && !Fuan.syncing,
                modifier = Modifier.semantics { contentDescription = "创建" },
            ) { Text("创建") }
        }
    }
}

/** 阿里云 OSS：Endpoint、Region、Bucket、远端前缀、AccessKey；凭据按仓库加密保存。 */
@Composable
private fun OssPage(state: ShellState) {
    val scope = rememberCoroutineScope()
    val existing = Fuan.currentOssConfig
    val busy = Fuan.vaultBusy || Fuan.syncing
    var draft by remember(existing) { mutableStateOf(existing ?: OssConfig()) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            Fuan.currentSyncStatus.ifEmpty { if (existing != null) "已连接到 ${existing.bucket}" else "当前仓库还没有配置同步。" },
            color = PicoTheme.colorScheme.labelSecondary,
            modifier = Modifier.padding(top = 8.dp),
        )
        Field("Endpoint", draft.endpoint, "oss-cn-hangzhou.aliyuncs.com") { draft = draft.copy(endpoint = it) }
        Field("Region", draft.region, "oss-cn-hangzhou") { draft = draft.copy(region = it) }
        Field("Bucket", draft.bucket, "") { draft = draft.copy(bucket = it) }
        Field("远端前缀", draft.prefix, "桶根目录可留空") { draft = draft.copy(prefix = it) }
        Field("AccessKey ID", draft.accessKeyId, "") { draft = draft.copy(accessKeyId = it) }
        Field("AccessKey Secret", draft.accessKeySecret, "", secret = true) { draft = draft.copy(accessKeySecret = it) }
        Text(
            "填写 Remotely Save 使用的同一组配置即可互通。仅支持未开启端到端加密的仓库；跳过隐藏路径、下划线路径和超过 100 MB 的文件。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelTertiary,
        )
        message?.let { Text(it, color = PicoTheme.colorScheme.labelSecondary) }
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                scope.launch {
                    runCatching { Fuan.saveOssConfig(draft) }
                        .onSuccess { message = "已保存同步配置" }
                        .onFailure { message = it.message ?: "保存失败" }
                }
            }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "保存同步配置" }) { Text("保存同步配置") }
            if (existing != null) {
                Button(onClick = {
                    scope.launch { runCatching { Fuan.disconnectOss() }.onSuccess { message = "已断开连接" } }
                }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "断开连接" }) { Text("断开连接", color = PicoTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, placeholder: String, secret: Boolean = false, onChange: (String) -> Unit) {
    Column {
        Text(label, style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        Spacer(Modifier.height(4.dp))
        TextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            placeholder = { Text(placeholder) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri),
        )
    }
}

/** 侧栏底部的纯图标「同步」按钮：只在当前仓库配置了 OSS 时出现；同步中显示进度并禁用。 */
@Composable
fun SyncButton(state: ShellState, contentColor: Color = PicoTheme.colorScheme.labelPrimary) {
    if (!Fuan.canSync) return
    val scope = rememberCoroutineScope()
    val syncing = Fuan.syncing
    IconButton(
        onClick = {
            scope.launch {
                val outcome = Fuan.sync()
                state.notify(outcome.message, null, null)
            }
        },
        enabled = !syncing && !Fuan.vaultBusy,
        size = IconButtonDefaults.Small,
        colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = contentColor),
        modifier = Modifier.semantics { contentDescription = if (syncing) "同步中" else "同步" },
    ) {
        if (syncing) CircularProgressIndicator(modifier = Modifier.size(18.dp))
        else Icon(FuanIcons.Sync, contentDescription = null, modifier = Modifier.size(20.dp), tint = contentColor)
    }
}
