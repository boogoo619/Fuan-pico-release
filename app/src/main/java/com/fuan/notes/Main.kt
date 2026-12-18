package com.fuan.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fuan.notes.app.DebugProps
import com.fuan.notes.app.Fuan
import com.fuan.notes.core.canvas.TabletopMath
import com.fuan.notes.core.settings.NewWindowSide
import com.fuan.notes.core.vault.FileKind
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.WindowPlacementPrefs
import com.fuan.notes.ui.camera.CameraStage
import com.fuan.notes.ui.photo.PhotoStandaloneWindow
import com.fuan.notes.ui.shell.ShellWindow
import com.fuan.notes.ui.skills.SkillPlaygroundWindow
import com.fuan.notes.ui.starfield.StarFieldDebugHook
import com.fuan.notes.ui.starfield.StarFieldStage
import com.fuan.notes.ui.tabletop.TabletopVolumeWindow
import com.fuan.notes.ui.matrix.MatrixDebugHook
import com.fuan.notes.ui.matrix.MatrixLauncher
import com.fuan.notes.ui.matrix.MatrixStage
import com.fuan.notes.ui.matrix.MatrixWindowHook
import com.pico.spatial.ui.foundation.dsl.Immersion
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.PlacementContext
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.VolumeAlignment
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.WorldScale
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.resize.CaptionBarType
import com.pico.spatial.ui.platform.resize.ContainerResizeRestriction
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.resize.VolumeBasePanelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 应用入口：每个窗口共用同一套外壳（标签页 + 侧栏 + 底栏），
 * 画布也是标签页的一种，不再有单独的画布窗口。
 */
fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        Fuan.init(context)

        // 启动时的窗口：根据设置决定打开起始页或恢复上次关闭的页面（默认起始页 + 侧栏打开）
        DefaultWindowContainer {
            ShellWindow(initialPath = null, sidebarInitiallyOpen = true, isPrimaryWindow = true)
            // 矩阵模式：进入时收起本窗口；调试开关 debug.fuan.matrix* 见 MatrixLauncher.kt
            MatrixDebugHook()
            // 星图调试开关 debug.fuan.star*（见 StarFieldStage.kt）
            StarFieldDebugHook()
            // 桌面沙盘调试开关 debug.fuan.tabletop
            TabletopDebugHook()
        }

        // 之后新开的窗口（在新窗口打开、移到新窗口）：按本设备设置出现在当前窗口左侧或右侧
        WindowContainer(
            id = Fuan.NOTE_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 1280.dp, height = 720.dp),
            defaultCaptionBarType = CaptionBarType.AutomaticHide,
            placement = { resolveNewWindowPlacement() },
        ) {
            ShellWindow(initialPath = bundle?.getString(Fuan.ARG_PATH), sidebarInitiallyOpen = false, isPrimaryWindow = false)
            MatrixWindowHook()
        }

        // 独立看图浮窗：从灯箱「在独立窗口打开」拆出，按本设备设置浮于当前激活窗口左侧或右侧
        WindowContainer(
            id = Fuan.PHOTO_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 1040.dp, height = 740.dp),
            defaultCaptionBarType = CaptionBarType.AutomaticHide,
            placement = { resolveNewWindowPlacement() },
        ) {
            PhotoStandaloneWindow(
                initialPath = bundle?.getString(Fuan.ARG_PATH),
                initialPlaylist = bundle?.getStringArrayList(Fuan.ARG_PLAYLIST),
            )
            MatrixWindowHook()
        }

        // 独立「技能实验室（Skill Playground）」窗口：面向极客与创作者的跨窗 AI 调试台
        WindowContainer(
            id = Fuan.SKILL_PLAYGROUND_WINDOW,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 860.dp, height = 620.dp),
            defaultCaptionBarType = CaptionBarType.AutomaticHide,
            placement = { resolveNewWindowPlacement() },
        ) {
            SkillPlaygroundWindow()
            MatrixWindowHook()
        }

        // 桌面沙盘 Volumetric 窗口：底面 XZ 平行桌面，与垂直白板共享同一份 .canvas 文档与撤销栈；按本设备设置置于当前聚焦窗口左侧或右侧
        WindowContainer(
            id = Fuan.TABLETOP_WINDOW,
            form = Form.Volumetric,
            defaultSize = WindowContainerSize(
                width = TabletopMath.VOLUME_WIDTH_M,
                height = TabletopMath.VOLUME_HEIGHT_M,
                depth = TabletopMath.VOLUME_DEPTH_M,
                unit = LengthUnit.Meters,
            ),
            resizeType = ContainerResizeType.ContentMinSize,
            // 应用侧显式不锁比例（PICO OS 6 系统层目前对 Form.Volumetric 窗口仍强制等比例缩放，该属性按 SDK 6.3 规范仅对 Form.Planar 生效）
            defaultResizeRestriction = ContainerResizeRestriction.NonUniformResizable,
            volumeAlignment = VolumeAlignment.Gravity,
            defaultVolumeBasePanelType = VolumeBasePanelType.None,
            defaultCaptionBarType = CaptionBarType.AutomaticHide,
            enableMaterialBackground = false,
            worldScale = WorldScale.Fixed,
            placement = { resolveNewWindowPlacement() },
        ) {
            val canvasPath = bundle?.getString(Fuan.ARG_PATH).orEmpty()
            val navigator = LocalSpatialNavigator.current
            val lengthConverter = LocalPhysicalLengthConverter.current
            val minW = remember(lengthConverter) {
                lengthConverter.lengthToDp(TabletopMath.MIN_VOLUME_WIDTH_M, LengthUnit.Meters)
            }
            val minH = remember(lengthConverter) {
                lengthConverter.lengthToDp(TabletopMath.MIN_VOLUME_HEIGHT_M, LengthUnit.Meters)
            }
            val minD = remember(lengthConverter) {
                lengthConverter.lengthToDp(TabletopMath.MIN_VOLUME_DEPTH_M, LengthUnit.Meters)
            }
            Box(
                Modifier
                    .windowConstraints(minWidth = minW, minHeight = minH, minDepth = minD)
                    .fillMaxSize(),
            ) {
                TabletopVolumeWindow(
                    path = canvasPath,
                    onOpenNote = { notePath -> Fuan.openNoteWindow(navigator, notePath) },
                    onOpenPhoto = { photoPath -> Fuan.openPhotoWindow(navigator, photoPath) },
                    onClose = { navigator.closeWindowContainer() },
                )
            }
        }

        // 星图（docs/features/star-map.md，2026-12 重写）：Full Space 的 Stage，以 Progressive 样式打开；
        // 默认沉浸度 100 = 深空背景，用户可用系统沉浸度调回现实房间
        Stage(id = Fuan.STAR_STAGE, immersion = Immersion(100, 0, 100)) {
            StarFieldStage(selectPath = bundle?.getString(Fuan.ARG_PATH))
        }

        // 矩阵模式（彩蛋，docs/features/matrix-mode.md）：完全沉浸的 Stage
        Stage(id = MatrixLauncher.STAGE, immersion = Immersion(100, 100, 100)) {
            MatrixStage(path = bundle?.getString(MatrixLauncher.ARG_PATH))
        }

        // 空间双目相机取景场（docs/features/spatial-camera-capture.md）：纯透视全空间 Stage
        Stage(id = Fuan.CAMERA_STAGE, immersion = Immersion(0, 0, 0)) {
            CameraStage()
        }
    }

private fun PlacementContext.resolveNewWindowPlacement(): Placement {
    val anchor = containers.firstOrNull { it.state.isFocused }
        ?: containers.firstOrNull()
        ?: return Placement.none()
    return when (WindowPlacementPrefs.side) {
        NewWindowSide.LEFT -> Placement.left(anchor)
        NewWindowSide.RIGHT -> Placement.right(anchor)
    }
}

private object TabletopDebug {
    var consumed = false
}

/**
 * 桌面沙盘自动拉起调试开关：`debug.fuan.tabletop`
 * - `"1"`：打开仓库中的第一张 `.canvas`（若无则新建 `"桌面沙盘.canvas"`）；
 * - `"<relpath>.canvas"`（或名称）：打开对应画布（不存在时新建）。
 */
@Composable
private fun TabletopDebugHook() {
    val context = LocalContext.current
    if (!DebugProps.isDebuggable(context)) return
    val navigator = LocalSpatialNavigator.current
    LaunchedEffect(Unit) {
        if (TabletopDebug.consumed) return@LaunchedEffect
        TabletopDebug.consumed = true
        val prop = withContext(Dispatchers.IO) { DebugProps.get(context, "debug.fuan.tabletop") }
        if (prop.isEmpty()) return@LaunchedEffect
        snapshotFlow { Fuan.repository }.first { it != null && it.loaded }
        val repo = Fuan.repository ?: return@LaunchedEffect
        val targetPath = if (prop == "1" || prop.equals("true", ignoreCase = true)) {
            repo.index.filesOf(FileKind.CANVAS).firstOrNull()?.path
                ?: repo.createCanvas("", "桌面沙盘")
        } else {
            val normalized = if (prop.endsWith(".canvas", ignoreCase = true)) prop else "$prop.canvas"
            if (repo.index.files[normalized] != null) {
                normalized
            } else {
                repo.index.filesOf(FileKind.CANVAS).firstOrNull {
                    it.path.equals(normalized, ignoreCase = true) ||
                        VaultPaths.fileName(it.path).equals(normalized, ignoreCase = true)
                }?.path ?: run {
                    val folder = VaultPaths.parent(normalized)
                    val title = VaultPaths.title(normalized).ifBlank { "桌面沙盘" }
                    repo.createCanvas(folder, title)
                }
            }
        }
        delay(1_500)
        Fuan.openTabletopWindow(navigator, targetPath)
    }
}
