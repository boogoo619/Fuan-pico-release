package com.fuan.notes.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.ai.SpatialSkill
import com.fuan.notes.core.settings.NewWindowSide
import com.fuan.notes.core.settings.StartupMode
import com.fuan.notes.core.sync.OssConfig
import com.fuan.notes.core.sync.OssProviderPreset
import com.fuan.notes.data.SoundPrefs
import com.fuan.notes.data.StartupPrefs
import com.fuan.notes.data.VaultEntry
import com.fuan.notes.data.WindowPlacementPrefs
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.ui.common.DialogButtonRow
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.onSecondaryClick
import com.fuan.notes.ui.note.WindowChromePalette
import com.fuan.notes.ui.skills.DeleteSkillDialog
import com.fuan.notes.ui.skills.SettingsSkillsFooter
import com.fuan.notes.ui.skills.SettingsSkillsTabContent
import com.fuan.notes.ui.skills.SkillExportSheet
import com.fuan.notes.ui.skills.SkillFilter
import com.fuan.notes.ui.skills.SkillImportSheet
import com.fuan.notes.ui.skills.openPlaygroundFromOutside
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.ChipsDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.HorizontalDivider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.ScrollIndicator
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.SideNavigation
import com.pico.spatial.ui.design.SideNavigationItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.TitleAlignment
import com.pico.spatial.ui.design.TitleBar
import com.pico.spatial.ui.design.ToggleableChip
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import com.pico.spatial.ui.design.icons.outlined.Cloud
import com.pico.spatial.ui.design.icons.outlined.Delete
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Eye
import com.pico.spatial.ui.design.icons.outlined.EyeSlash
import com.pico.spatial.ui.design.icons.outlined.Folder2
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.BasicSheet
import com.pico.spatial.ui.design.windows.Sheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 设置面板（docs/features/settings.md · 方案 A）：
 * - 宽窗使用 `BasicSheet` + 左侧 `SideNavigation` 双栏（默认打开「通用」）；
 * - 窄窗折叠为顶部 4 项 `SegmentControl` + 单栏；
 * - 支持「通用 / 仓库 / 云同步（多厂商 S3/OSS）/ AI 服务（5 项子切换）」。
 */
@Composable
fun SettingsSheet(
    state: ShellState,
    windowWidth: Dp = 1280.dp,
    windowHeight: Dp = 720.dp,
    initialTab: SettingsTab = SettingsTab.GENERAL,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    remember { StartupPrefs.init(context); WindowPlacementPrefs.init(context); SoundPrefs.init(context); AiServices.init(context) }
    val metrics = SettingsLayoutMetrics.resolve(windowWidth, windowHeight)
    val aiUiVisible = AiServices.isUiVisible
    val visibleTabs = SettingsLayoutMetrics.visibleTabs(aiUiVisible)

    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    LaunchedEffect(aiUiVisible, selectedTab) {
        if (!aiUiVisible && selectedTab == SettingsTab.SKILLS) selectedTab = SettingsTab.AI
    }
    var showCreateVault by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<VaultEntry?>(null) }
    var vaultMessage by remember { mutableStateOf<String?>(null) }
    var skillFilter by remember { mutableStateOf(SkillFilter.ALL) }
    var skillFeedback by remember { mutableStateOf<String?>(null) }
    var exportSkillTarget by remember { mutableStateOf<SpatialSkill?>(null) }
    var showImportSkillSheet by remember { mutableStateOf(false) }
    var deleteSkillTarget by remember { mutableStateOf<SpatialSkill?>(null) }

    val aiController = rememberAiSettingsController()
    val navigator = com.pico.spatial.ui.platform.containers.LocalSpatialNavigator.current
    val repo = Fuan.repository

    val scope = rememberCoroutineScope()
    val currentVaultId = Fuan.vaults?.currentId
    val existingOss = Fuan.currentOssConfig
    var syncDraft by remember(currentVaultId, existingOss) { mutableStateOf(existingOss ?: OssConfig()) }
    var syncFeedback by remember(currentVaultId, existingOss) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var syncTesting by remember(currentVaultId) { mutableStateOf(false) }
    var selectedPreset by remember(currentVaultId, existingOss) {
        mutableStateOf(existingOss?.let(OssProviderPreset::detect))
    }

    val busy = Fuan.vaultBusy || Fuan.syncing || syncTesting
    val currentVaultName = Fuan.vaults?.current?.name ?: "默认仓库"

    BasicSheet(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(Modifier.size(metrics.sheetWidth, metrics.sheetHeight)) {
            if (metrics.isTwoPane) {
                Row(Modifier.fillMaxSize()) {
                    SettingsSidebar(
                        visibleTabs = visibleTabs,
                        selectedTab = selectedTab,
                        onSelect = { selectedTab = it },
                        sidebarWidth = metrics.sidebarWidth,
                        currentVaultName = currentVaultName,
                        syncing = Fuan.syncing,
                    )
                    VerticalDivider(modifier = Modifier.fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        SettingsRightHeader(
                            selectedTab = selectedTab,
                            busy = busy,
                            onCreateVault = { showCreateVault = true },
                            onDismiss = onDismiss,
                        )
                        SettingsRightBodyAndFooter(
                            selectedTab = selectedTab,
                            aiUiVisible = aiUiVisible,
                            useTwoColumnFields = metrics.useTwoColumnFields,
                            busy = busy,
                            vaultMessage = vaultMessage,
                            onVaultMessage = { vaultMessage = it },
                            onDeleteVault = {
                                vaultMessage = null
                                deleteTarget = it
                            },
                            syncDraft = syncDraft,
                            onSyncDraftChange = {
                                syncDraft = it
                                syncFeedback = null
                            },
                            selectedPreset = selectedPreset,
                            onSelectPreset = { preset ->
                                selectedPreset = preset
                                syncDraft = syncDraft.copy(
                                    endpoint = preset.endpointExample,
                                    region = preset.defaultRegion,
                                    forcePathStyle = preset.forcePathStyle,
                                )
                                syncFeedback = null
                            },
                            existingOss = existingOss,
                            syncTesting = syncTesting,
                            syncFeedback = syncFeedback,
                            onTestSync = {
                                syncTesting = true
                                syncFeedback = null
                                scope.launch {
                                    runCatching { Fuan.testOssConnection(syncDraft) }
                                        .onSuccess { syncFeedback = true to it }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            syncFeedback = false to (it.message ?: "测试连接失败")
                                        }
                                    syncTesting = false
                                }
                            },
                            onSaveSync = {
                                scope.launch {
                                    runCatching { Fuan.saveOssConfig(syncDraft) }
                                        .onSuccess { syncFeedback = true to "已保存同步配置" }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            syncFeedback = false to (it.message ?: "保存失败")
                                        }
                                }
                            },
                            onDisconnectSync = {
                                scope.launch {
                                    runCatching { Fuan.disconnectOss() }
                                        .onSuccess { syncFeedback = true to "已断开连接" }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            syncFeedback = false to (it.message ?: "断开失败")
                                        }
                                }
                            },
                            aiController = aiController,
                            repo = repo,
                            skillFilter = skillFilter,
                            onSkillFilterChange = { skillFilter = it },
                            skillFeedback = skillFeedback,
                            onExportSkill = { exportSkillTarget = it },
                            onOpenPlaygroundForSkill = { sk, copyMode ->
                                openPlaygroundFromOutside(navigator, sk, copyMode)
                                onDismiss()
                            },
                            onRequestDeleteSkill = { deleteSkillTarget = it },
                            onImportSkill = { showImportSkillSheet = true },
                            onOpenPlayground = {
                                openPlaygroundFromOutside(navigator, skill = null, copyMode = false)
                                onDismiss()
                            },
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("设置", style = PicoTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (selectedTab == SettingsTab.VAULTS) {
                                Button(
                                    onClick = { showCreateVault = true },
                                    enabled = !busy,
                                    size = ButtonDefaults.Small,
                                    leadingIcon = { Icon(PicoIcons.Outlined.Plus, null, Modifier.size(16.dp)) },
                                    modifier = Modifier.semantics { contentDescription = "新建仓库" },
                                ) { Text("新建仓库") }
                                Spacer(Modifier.width(8.dp))
                            }
                            IconButton(
                                onClick = onDismiss,
                                size = IconButtonDefaults.Small,
                                modifier = Modifier.semantics { contentDescription = "关闭设置" },
                            ) {
                                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                        SegmentControl(modifier = Modifier.fillMaxWidth()) {
                            visibleTabs.forEach { tab ->
                                SegmentItem(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    modifier = Modifier.weight(1f).semantics { contentDescription = tab.label },
                                    title = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    SettingsRightBodyAndFooter(
                        selectedTab = selectedTab,
                        aiUiVisible = aiUiVisible,
                        useTwoColumnFields = false,
                        busy = busy,
                        vaultMessage = vaultMessage,
                        onVaultMessage = { vaultMessage = it },
                        onDeleteVault = {
                            vaultMessage = null
                            deleteTarget = it
                        },
                        syncDraft = syncDraft,
                        onSyncDraftChange = {
                            syncDraft = it
                            syncFeedback = null
                        },
                        selectedPreset = selectedPreset,
                        onSelectPreset = { preset ->
                            selectedPreset = preset
                            syncDraft = syncDraft.copy(
                                endpoint = preset.endpointExample,
                                region = preset.defaultRegion,
                                forcePathStyle = preset.forcePathStyle,
                            )
                            syncFeedback = null
                        },
                        existingOss = existingOss,
                        syncTesting = syncTesting,
                        syncFeedback = syncFeedback,
                        onTestSync = {
                            syncTesting = true
                            syncFeedback = null
                            scope.launch {
                                runCatching { Fuan.testOssConnection(syncDraft) }
                                    .onSuccess { syncFeedback = true to it }
                                    .onFailure {
                                        if (it is CancellationException) throw it
                                        syncFeedback = false to (it.message ?: "测试连接失败")
                                    }
                                syncTesting = false
                            }
                        },
                        onSaveSync = {
                            scope.launch {
                                runCatching { Fuan.saveOssConfig(syncDraft) }
                                    .onSuccess { syncFeedback = true to "已保存同步配置" }
                                    .onFailure {
                                        if (it is CancellationException) throw it
                                        syncFeedback = false to (it.message ?: "保存失败")
                                    }
                            }
                        },
                        onDisconnectSync = {
                            scope.launch {
                                runCatching { Fuan.disconnectOss() }
                                    .onSuccess { syncFeedback = true to "已断开连接" }
                                    .onFailure {
                                        if (it is CancellationException) throw it
                                        syncFeedback = false to (it.message ?: "断开失败")
                                    }
                            }
                        },
                        aiController = aiController,
                        repo = repo,
                        skillFilter = skillFilter,
                        onSkillFilterChange = { skillFilter = it },
                        skillFeedback = skillFeedback,
                        onExportSkill = { exportSkillTarget = it },
                        onOpenPlaygroundForSkill = { sk, copyMode ->
                            openPlaygroundFromOutside(navigator, sk, copyMode)
                            onDismiss()
                        },
                        onRequestDeleteSkill = { deleteSkillTarget = it },
                        onImportSkill = { showImportSkillSheet = true },
                        onOpenPlayground = {
                            openPlaygroundFromOutside(navigator, skill = null, copyMode = false)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }

    val skillSheetPalette = WindowChromePalette.of(state.display.theme)
    exportSkillTarget?.let { target ->
        if (repo != null) {
            SkillExportSheet(
                skill = target,
                repo = repo,
                palette = skillSheetPalette,
                onDismiss = { exportSkillTarget = null },
                onToast = { skillFeedback = it },
            )
        }
    }
    if (showImportSkillSheet && repo != null) {
        SkillImportSheet(
            repo = repo,
            palette = skillSheetPalette,
            onImported = { imported ->
                showImportSkillSheet = false
                skillFeedback = "已安全导入技能「${imported.name}」"
            },
            onDismiss = { showImportSkillSheet = false },
        )
    }
    deleteSkillTarget?.let { target ->
        if (repo != null) {
            DeleteSkillDialog(
                skill = target,
                onDismiss = { deleteSkillTarget = null },
                onConfirm = {
                    scope.launch {
                        repo.deleteSkill(target.id)
                        skillFeedback = "已删除技能「${target.name}」"
                        deleteSkillTarget = null
                    }
                },
            )
        }
    }

    if (showCreateVault) {
        CreateVaultDialog(
            onCreated = { name ->
                showCreateVault = false
                vaultMessage = "已新建并切换到「$name」。"
            },
            onDismiss = { showCreateVault = false },
        )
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
private fun SettingsSidebar(
    visibleTabs: List<SettingsTab>,
    selectedTab: SettingsTab,
    onSelect: (SettingsTab) -> Unit,
    sidebarWidth: Dp,
    currentVaultName: String,
    syncing: Boolean,
) {
    SideNavigation(
        modifier = Modifier.width(sidebarWidth).fillMaxHeight(),
        header = {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 20.dp, bottom = 16.dp)) {
                Text("设置", maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Text(
                    "当前：$currentVaultName",
                    style = PicoTheme.typography.labelMedium,
                    color = PicoTheme.colorScheme.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            visibleTabs.forEach { tab ->
                val icon = when (tab) {
                    SettingsTab.GENERAL -> FuanIcons.Gear
                    SettingsTab.VAULTS -> PicoIcons.Outlined.Folder2
                    SettingsTab.SYNC -> PicoIcons.Outlined.Cloud
                    SettingsTab.AI -> FuanIcons.Sparkles
                    SettingsTab.SKILLS -> FuanIcons.SidebarRight
                }
                SideNavigationItem(
                    selected = selectedTab == tab,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = tab.label }
                        .clickable { onSelect(tab) },
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    leading = {
                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    },
                    trailing = if (tab == SettingsTab.SYNC && syncing) {
                        {
                            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp))
                            }
                        }
                    } else null,
                ) {
                    Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SettingsRightHeader(
    selectedTab: SettingsTab,
    busy: Boolean,
    onCreateVault: () -> Unit,
    onDismiss: () -> Unit,
) {
    TitleBar(
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
        titleAlignment = TitleAlignment.Center,
        title = {
            Text(selectedTab.label, fontWeight = FontWeight.Bold, maxLines = 1)
        },
        trailingActions = {
            if (selectedTab == SettingsTab.VAULTS) {
                Button(
                    onClick = onCreateVault,
                    enabled = !busy,
                    size = ButtonDefaults.Small,
                    leadingIcon = { Icon(PicoIcons.Outlined.Plus, null, Modifier.size(16.dp)) },
                    modifier = Modifier.semantics { contentDescription = "新建仓库" },
                ) { Text("新建仓库") }
            }
            IconButton(
                onClick = onDismiss,
                size = IconButtonDefaults.Small,
                modifier = Modifier.semantics { contentDescription = "关闭设置" },
            ) {
                Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        },
    )
    HorizontalDivider()
}

@Composable
private fun ColumnScope.SettingsRightBodyAndFooter(
    selectedTab: SettingsTab,
    aiUiVisible: Boolean,
    useTwoColumnFields: Boolean,
    busy: Boolean,
    vaultMessage: String?,
    onVaultMessage: (String?) -> Unit,
    onDeleteVault: (VaultEntry) -> Unit,
    syncDraft: OssConfig,
    onSyncDraftChange: (OssConfig) -> Unit,
    selectedPreset: OssProviderPreset?,
    onSelectPreset: (OssProviderPreset) -> Unit,
    existingOss: OssConfig?,
    syncTesting: Boolean,
    syncFeedback: Pair<Boolean, String>?,
    onTestSync: () -> Unit,
    onSaveSync: () -> Unit,
    onDisconnectSync: () -> Unit,
    aiController: AiSettingsController,
    repo: com.fuan.notes.data.VaultRepository?,
    skillFilter: SkillFilter,
    onSkillFilterChange: (SkillFilter) -> Unit,
    skillFeedback: String?,
    onExportSkill: (SpatialSkill) -> Unit,
    onOpenPlaygroundForSkill: (SpatialSkill, Boolean) -> Unit,
    onRequestDeleteSkill: (SpatialSkill) -> Unit,
    onImportSkill: () -> Unit,
    onOpenPlayground: () -> Unit,
) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        key(selectedTab) {
            val scroll = rememberScrollState()
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (selectedTab) {
                    SettingsTab.GENERAL -> GeneralTabContent(aiUiVisible = aiUiVisible)
                    SettingsTab.VAULTS -> VaultsTabContent(
                        busy = busy,
                        vaultMessage = vaultMessage,
                        onVaultMessage = onVaultMessage,
                        onDelete = onDeleteVault,
                    )
                    SettingsTab.SYNC -> SyncTabContent(
                        draft = syncDraft,
                        onDraftChange = onSyncDraftChange,
                        selectedPreset = selectedPreset,
                        onSelectPreset = onSelectPreset,
                        existing = existingOss,
                        busy = busy,
                        useTwoColumnFields = useTwoColumnFields,
                    )
                    SettingsTab.AI -> AiServicesBody(
                        controller = aiController,
                        useTwoColumnFields = useTwoColumnFields,
                    )
                    SettingsTab.SKILLS -> if (repo != null) {
                        SettingsSkillsTabContent(
                            repo = repo,
                            filter = skillFilter,
                            onFilterChange = onSkillFilterChange,
                            feedback = skillFeedback,
                            onExportSkill = onExportSkill,
                            onOpenPlaygroundForSkill = onOpenPlaygroundForSkill,
                            onRequestDelete = onRequestDeleteSkill,
                        )
                    }
                }
            }
            ScrollIndicator(state = scroll, orientation = Orientation.Vertical)
        }
    }
    HorizontalDivider()
    when (selectedTab) {
        SettingsTab.GENERAL -> SettingsFooterScopeNote("以上偏好仅保存在这台设备上，不进仓库、不参与云同步。")
        SettingsTab.VAULTS -> SettingsFooterScopeNote("仓库列表与本机缓存仅保存在这台设备上；删除仓库不会删除云端对象。")
        SettingsTab.SYNC -> SyncTabFooter(
            existing = existingOss,
            busy = busy,
            testing = syncTesting,
            feedback = syncFeedback,
            onTest = onTestSync,
            onSave = onSaveSync,
            onDisconnect = onDisconnectSync,
        )
        SettingsTab.AI -> AiServicesFooter(
            controller = aiController,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        )
        SettingsTab.SKILLS -> SettingsSkillsFooter(
            onImport = onImportSkill,
            onOpenPlayground = onOpenPlayground,
        )
    }
}

@Composable
private fun SettingsFooterScopeNote(note: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(note, style = PicoTheme.typography.bodySmall, color = PicoTheme.colorScheme.labelTertiary)
    }
}

@Composable
private fun GeneralTabContent(aiUiVisible: Boolean) {
    val context = LocalContext.current
    SettingsGroupCard("启动") {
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

    SettingsGroupCard("窗口") {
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

    SettingsGroupCard("声音", padding = PaddingValues(0.dp)) {
        ListItem(
            headlineContent = { Text("提示音") },
            supportingContent = {
                Text(
                    if (aiUiVisible) "勾选待办、星图引路光、画布 AI 与矩阵模式提示音"
                    else "勾选待办与矩阵模式提示音",
                )
            },
            trailingContent = {
                Box(Modifier.padding(end = 12.dp)) {
                    Switch(
                        checked = SoundPrefs.enabled,
                        onCheckedChange = { SoundPrefs.set(context, it) },
                        modifier = Modifier.semantics { contentDescription = "提示音" },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultsTabContent(
    busy: Boolean,
    vaultMessage: String?,
    onVaultMessage: (String?) -> Unit,
    onDelete: (VaultEntry) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val catalog = Fuan.vaults
    var error by remember { mutableStateOf<String?>(null) }

    if (busy) {
        Text(
            "同步或仓库操作进行中，切换与删除已暂时禁用。",
            style = PicoTheme.typography.bodySmall,
            color = PicoTheme.colorScheme.labelSecondary,
        )
    }
    error?.let { Text(it, color = PicoTheme.colorScheme.error) }
    vaultMessage?.let { Text(it, color = PicoTheme.colorScheme.labelSecondary) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        catalog?.entries?.forEach { v ->
            key(v.id) {
                val current = v.id == catalog.currentId
                val ossCfg = Fuan.ossConfigs[v.id]
                val canDelete = !busy && catalog.entries.size > 1 && !current
                var showMenu by remember(canDelete) { mutableStateOf(false) }
                val rowModifier = when {
                    busy || current -> Modifier
                    canDelete -> Modifier
                        .onSecondaryClick { showMenu = true }
                        .combinedClickable(
                            onClick = {
                                scope.launch {
                                    error = null
                                    onVaultMessage(null)
                                    runCatching { Fuan.switchVault(v.id) }.onFailure {
                                        if (it is CancellationException) throw it
                                        error = it.message ?: "切换失败"
                                    }
                                }
                            },
                            onLongClickLabel = "打开仓库操作菜单",
                            onLongClick = { showMenu = true },
                        )
                    else -> Modifier.clickable {
                        scope.launch {
                            error = null
                            onVaultMessage(null)
                            runCatching { Fuan.switchVault(v.id) }.onFailure {
                                if (it is CancellationException) throw it
                                error = it.message ?: "切换失败"
                            }
                        }
                    }
                }
                Box {
                    ListItem(
                        modifier = rowModifier.semantics { contentDescription = v.name },
                        headlineContent = {
                            Text(
                                v.name,
                                color = if (!busy || current) PicoTheme.colorScheme.labelPrimary else PicoTheme.colorScheme.labelQuaternary,
                            )
                        },
                        supportingContent = {
                            Text(
                                ossCfg?.let { "已配置 ${it.providerDisplayName} · ${it.label}" } ?: "仅本地",
                            )
                        },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                if (current) {
                                    Icon(
                                        FuanIcons.Check,
                                        contentDescription = "当前仓库",
                                        modifier = Modifier.size(18.dp),
                                        tint = PicoTheme.colorScheme.interaction,
                                    )
                                }
                                if (canDelete) {
                                    IconButton(
                                        onClick = { showMenu = true },
                                        size = IconButtonDefaults.Small,
                                        modifier = Modifier.semantics { contentDescription = "仓库操作 ${v.name}" },
                                    ) {
                                        Icon(PicoIcons.Outlined.Ellipsis, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        },
                    )
                    if (showMenu && canDelete) {
                        DeleteVaultMenu(
                            dismiss = { showMenu = false },
                            onDelete = {
                                error = null
                                onDelete(v)
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncTabContent(
    draft: OssConfig,
    onDraftChange: (OssConfig) -> Unit,
    selectedPreset: OssProviderPreset?,
    onSelectPreset: (OssProviderPreset) -> Unit,
    existing: OssConfig?,
    busy: Boolean,
    useTwoColumnFields: Boolean,
) {
    val currentVaultName = Fuan.vaults?.current?.name ?: "当前仓库"
    var secretVisible by remember { mutableStateOf(false) }

    SettingsGroupCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (existing != null) "已连接 · ${existing.providerDisplayName}" else "未配置对象存储同步",
                    style = PicoTheme.typography.labelLarge,
                    color = if (existing != null) FuanColors.SuccessLight else PicoTheme.colorScheme.labelPrimary,
                    modifier = if (existing != null) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                )
                Text(
                    Fuan.currentSyncStatus.ifEmpty {
                        if (existing != null) "当前仓库「$currentVaultName」：${existing.label}（${existing.endpoint}）"
                        else "当前仓库「$currentVaultName」尚未配置同步。选择下方预设或填写兼容 S3 SigV4 的服务参数。"
                    },
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "常用对象存储快捷预设（点选后可自由修改）",
            style = PicoTheme.typography.titleSmall,
            color = PicoTheme.colorScheme.labelSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OssProviderPreset.entries.forEach { preset ->
                ToggleableChip(
                    label = { Text(preset.label) },
                    isToggleOn = selectedPreset == preset,
                    onClick = { if (!busy) onSelectPreset(preset) },
                    enabled = !busy,
                    chipSize = ChipsDefaults.Small,
                    modifier = Modifier.semantics { contentDescription = "对象存储预设：${preset.label}" },
                )
            }
        }
        selectedPreset?.let {
            Text(it.hint, style = PicoTheme.typography.bodySmall, color = PicoTheme.colorScheme.labelTertiary)
        }
    }

    SettingsGroupCard {
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "Endpoint（HTTPS 主机名，可选 :端口）",
                    value = draft.endpoint,
                    placeholder = "oss-cn-hangzhou.aliyuncs.com",
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(endpoint = v)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "Region",
                    value = draft.region,
                    placeholder = "cn-hangzhou / auto",
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(region = v)) },
                )
            },
        )
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "Bucket",
                    value = draft.bucket,
                    placeholder = "my-fuan-vault",
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(bucket = v)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "远端前缀（桶根目录可留空）",
                    value = draft.prefix,
                    placeholder = "notes/fuan",
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(prefix = v)) },
                )
            },
        )
        SettingsFieldPair(
            twoColumns = useTwoColumnFields,
            first = { mod ->
                SettingsField(
                    label = "AccessKey ID",
                    value = draft.accessKeyId,
                    placeholder = "",
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(accessKeyId = v)) },
                )
            },
            second = { mod ->
                SettingsField(
                    label = "AccessKey Secret",
                    value = draft.accessKeySecret,
                    placeholder = "",
                    secret = true,
                    secretVisible = secretVisible,
                    onToggleSecret = { secretVisible = !secretVisible },
                    enabled = !busy,
                    modifier = mod,
                    onChange = { v -> onDraftChange(draft.copy(accessKeySecret = v)) },
                )
            },
        )
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("路径风格访问（Path-Style）", style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelPrimary)
                Text(
                    "Cloudflare R2、MinIO 等兼容服务通常需开启；阿里云 OSS / AWS S3 / 腾讯云 COS 默认关闭。",
                    style = PicoTheme.typography.bodySmall,
                    color = PicoTheme.colorScheme.labelTertiary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = draft.forcePathStyle,
                onCheckedChange = { onDraftChange(draft.copy(forcePathStyle = it)) },
                enabled = !busy,
                modifier = Modifier.semantics { contentDescription = "路径风格访问" },
            )
        }
    }

    Text(
        "兼容标准 S3 SigV4 协议，填写 Remotely Save 使用的同一组配置即可互通。仅支持未开启端到端加密的仓库；跳过隐藏路径、下划线路径和超过 100 MB 的文件。",
        style = PicoTheme.typography.bodySmall,
        color = PicoTheme.colorScheme.labelTertiary,
    )
}

@Composable
private fun SyncTabFooter(
    existing: OssConfig?,
    busy: Boolean,
    testing: Boolean,
    feedback: Pair<Boolean, String>?,
    onTest: () -> Unit,
    onSave: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            feedback?.let { (ok, text) ->
                Text(
                    text,
                    style = PicoTheme.typography.bodySmall,
                    color = if (ok) FuanColors.SuccessLight else PicoTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (ok) Modifier.vibrantEffect(Vibrant.None) else Modifier,
                )
            }
            Text(
                "凭据经 Keystore 加密仅保存在本设备，按当前仓库隔离。",
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )
        }
        if (existing != null) {
            Button(
                onClick = onDisconnect,
                enabled = !busy,
                size = ButtonDefaults.Small,
                modifier = Modifier.semantics { contentDescription = "断开连接" },
            ) { Text("断开连接", color = PicoTheme.colorScheme.error) }
        }
        Button(
            onClick = onTest,
            enabled = !busy,
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = "测试对象存储连接" },
        ) {
            if (testing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp))
                    Text("测试中…")
                }
            } else {
                Text("测试连接")
            }
        }
        Button(
            onClick = onSave,
            enabled = !busy,
            size = ButtonDefaults.Small,
            modifier = Modifier.semantics { contentDescription = "保存同步配置" },
        ) { Text("保存同步配置") }
    }
}

@Composable
internal fun SettingsGroupCard(
    title: String? = null,
    padding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        title?.let {
            Text(it, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelSecondary)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PicoTheme.colorScheme.fillTertiary)
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsFieldPair(
    twoColumns: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (twoColumns) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun SettingsField(
    label: String,
    value: String,
    placeholder: String,
    secret: Boolean = false,
    secretVisible: Boolean = false,
    onToggleSecret: (() -> Unit)? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onChange: (String) -> Unit,
) {
    Column(modifier) {
        Text(label, style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelSecondary)
        Spacer(Modifier.height(4.dp))
        TextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            placeholder = { Text(placeholder) },
            singleLine = true,
            visualTransformation = if (secret && !secretVisible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
            ),
            trailingContent = if (secret && onToggleSecret != null) {
                {
                    IconButton(
                        onClick = onToggleSecret,
                        size = IconButtonDefaults.Small,
                        modifier = Modifier.semantics { contentDescription = if (secretVisible) "隐藏 $label" else "显示 $label" },
                    ) {
                        Icon(
                            if (secretVisible) PicoIcons.Outlined.EyeSlash else PicoIcons.Outlined.Eye,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else null,
        )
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
                Text("「${entry.name}」的本机笔记、画布、附件和云同步配置将永久删除。云端对象存储文件会保留。")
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
private fun CreateVaultDialog(onCreated: (String) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val submitCreate: () -> Unit = {
        if (!Fuan.vaultBusy && !Fuan.syncing) {
            val trimmed = name.trim()
            scope.launch {
                runCatching { Fuan.createVault(trimmed) }
                    .onSuccess { onCreated(trimmed) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        error = it.message ?: "新建失败"
                    }
            }
        }
    }
    Sheet(
        onDismissRequest = onDismiss,
        title = { Text("新建仓库") },
        bottom = {
            DialogButtonRow {
                Button(
                    onClick = onDismiss,
                    enabled = !Fuan.vaultBusy && !Fuan.syncing,
                    modifier = Modifier.weight(1f),
                ) { Text("取消") }
                Button(
                    onClick = submitCreate,
                    enabled = !Fuan.vaultBusy && !Fuan.syncing,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "创建" },
                ) { Text("创建") }
            }
        },
    ) {
        Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = name,
                onValueChange = { name = it; error = null },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            (ev.key == Key.Enter || ev.key == Key.NumPadEnter) && !ev.isShiftPressed && !ev.isAltPressed -> {
                                submitCreate()
                                true
                            }
                            ev.key == Key.Escape -> {
                                onDismiss()
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = "仓库名称" },
                placeholder = { Text("仓库名称") },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { e -> { Text(e) } },
            )
        }
    }
}

/** 侧栏底部的纯图标「同步」按钮：只在当前仓库配置了对象存储时出现；同步中显示进度并禁用。 */
@Composable
fun SyncButton(state: ShellState, contentColor: Color = PicoTheme.colorScheme.labelPrimary) {
    if (!Fuan.canSync) return
    val syncing = Fuan.syncing
    IconButton(
        onClick = {
            Fuan.launchSync { outcome ->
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
