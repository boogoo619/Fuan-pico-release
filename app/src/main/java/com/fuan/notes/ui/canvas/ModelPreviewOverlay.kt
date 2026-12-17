package com.fuan.notes.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.ui.common.FuanIcons
import com.fuan.notes.ui.common.rememberReduceMotion
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.shell.ShellMetrics
import com.fuan.notes.ui.tabletop.ModelLoadResult
import com.fuan.notes.ui.tabletop.TabletopModelLoader
import com.fuan.notes.ui.theme.FuanColors
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.CheckBoxDefaults
import com.pico.spatial.ui.design.Checkbox
import com.pico.spatial.ui.design.CheckboxContentSize
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Cube
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.layout.requiredDepth
import com.pico.spatial.ui.foundation.layout.zOffset
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs

private val PreviewScrimColor = FuanColors.PreviewScrim
private val PreviewCardColor = FuanColors.DarkFloatingSurface.copy(alpha = 0.94f)
private val PreviewStageColor = FuanColors.DarkStageBase

private sealed interface ModelPreviewLoadState {
    data object Loading : ModelPreviewLoadState
    data object Ready : ModelPreviewLoadState
    data class Error(val message: String) : ModelPreviewLoadState
}

/**
 * 2D 无限画布中的极简窗内单模型 3D 预览弹窗：
 * - 外层暗色遮罩留在 `Z = 0`（`zIndex(30f) + clip(WindowRadius)`），居中预览卡片通过 `zOffset(64.dp)` 前浮于画布之上；
 * - 内嵌单个 `SpatialView` 并复用 [TabletopModelLoader] 居中加载 `.glb` / `.usdz`；
 * - 支持单指水平拖动旋转，底部提供「自动旋转」复选框。
 */
@Composable
fun ModelPreviewOverlay(
    repo: VaultRepository,
    dialog: PageDialog.PreviewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val reduceMotion = rememberReduceMotion()
    val windowShape = RoundedCornerShape(ShellMetrics.WindowRadius)
    val cardShape = RoundedCornerShape(24.dp)
    val extLabel = VaultPaths.extension(dialog.modelPath).uppercase().ifBlank { "3D" }

    var yawDeg by remember(dialog.modelPath) { mutableFloatStateOf(20f) }
    var previewScale by remember(dialog.modelPath) { mutableFloatStateOf(1f) }
    var autoRotate by remember(dialog.modelPath) { mutableStateOf(!reduceMotion) }
    var dragging by remember(dialog.modelPath) { mutableStateOf(false) }
    var loadState by remember(dialog.modelPath) { mutableStateOf<ModelPreviewLoadState>(ModelPreviewLoadState.Loading) }
    var disposed by remember(dialog.modelPath) { mutableStateOf(false) }
    var rootEntity by remember(dialog.modelPath) { mutableStateOf<Entity?>(null) }
    var yawEntity by remember(dialog.modelPath) { mutableStateOf<Entity?>(null) }

    DisposableEffect(dialog.modelPath) {
        disposed = false
        onDispose {
            disposed = true
            runCatching { rootEntity?.destroy(true) }
            rootEntity = null
            yawEntity = null
        }
    }

    LaunchedEffect(dialog.modelPath) {
        runCatching { focus.requestFocus() }
    }

    LaunchedEffect(autoRotate, dragging, loadState) {
        if (!autoRotate || dragging || loadState != ModelPreviewLoadState.Ready) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { frameNs ->
                if (lastNs != 0L) {
                    val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    yawDeg = (yawDeg + dt * 24f) % 360f
                }
                lastNs = frameNs
            }
        }
    }

    LaunchedEffect(yawDeg, previewScale, yawEntity) {
        val node = yawEntity ?: return@LaunchedEffect
        if (!node.valid) return@LaunchedEffect
        val q = axisAngleY(yawDeg)
        val scaleVec = Vector3(previewScale, previewScale, previewScale)
        val tc = node.components.get<TransformComponent>()
        if (tc != null) {
            tc.quaternion = q
            tc.scaleVector = scaleVec
        } else {
            node.components.set(TransformComponent(Vector3.ZERO, q, scaleVec))
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(30f)
            .clip(windowShape)
            .background(PreviewScrimColor, windowShape)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Escape -> {
                        onDismiss()
                        true
                    }
                    Key.DirectionLeft -> {
                        autoRotate = false
                        yawDeg = (yawDeg - 15f) % 360f
                        true
                    }
                    Key.DirectionRight -> {
                        autoRotate = false
                        yawDeg = (yawDeg + 15f) % 360f
                        true
                    }
                    Key.Spacebar -> {
                        autoRotate = !autoRotate
                        true
                    }
                    Key.Equals, Key.Plus, Key.NumPadAdd -> {
                        previewScale = (previewScale * 1.18f).coerceIn(0.5f, 2.5f)
                        true
                    }
                    Key.Minus, Key.NumPadSubtract -> {
                        previewScale = (previewScale / 1.18f).coerceIn(0.5f, 2.5f)
                        true
                    }
                    Key.Zero -> {
                        previewScale = 1f
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Scroll) {
                            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (abs(dy) > 1e-4f) {
                                previewScale = (previewScale * kotlin.math.exp(-dy * 0.12f)).coerceIn(0.5f, 2.5f)
                            }
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val cardWidth = (maxWidth - 48.dp).coerceIn(320.dp, 560.dp)
        val cardHeight = (maxHeight - 48.dp).coerceIn(320.dp, 480.dp)

        Column(
            modifier = Modifier
                .size(cardWidth, cardHeight)
                .zOffset { 64.dp.toPx() }
                .clip(cardShape)
                .background(PreviewCardColor, cardShape)
                .border(1.dp, Color.White.copy(alpha = 0.14f), cardShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(18.dp)
                .vibrantEffect(Vibrant.None),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    PicoIcons.Outlined.Cube,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    dialog.displayName,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    extLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.12f), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                IconButton(
                    onClick = onDismiss,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.White.copy(alpha = 0.10f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.semantics { contentDescription = "关闭模型预览" },
                ) {
                    Icon(FuanIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                }
            }

            // 3D 预览舞台
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(PreviewStageColor, RoundedCornerShape(16.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                SpatialView(
                    modifier = Modifier
                        .fillMaxSize()
                        .requiredDepth(220.dp)
                        .pointerInput(dialog.modelPath) {
                            detectSpatialDragGesture(
                                context = context,
                                targetedToEntity = null,
                                onDragStart = { _, _ -> dragging = true },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                                onDrag = { value ->
                                    yawDeg += value.dragAmount.x * 0.35f
                                },
                            )
                        },
                    initial = { content, _ ->
                        val root = Entity().apply { setName("canvas.model.preview.root") }
                        val pitchNode = Entity().apply {
                            setName("canvas.model.preview.pitch")
                            components.set(TransformComponent(Vector3.ZERO, axisAngleX(10f), Vector3.ONE))
                        }
                        val yawNode = Entity().apply {
                            setName("canvas.model.preview.yaw")
                            components.set(TransformComponent(Vector3.ZERO, axisAngleY(yawDeg), Vector3.ONE))
                        }
                        pitchNode.addChild(yawNode)
                        root.addChild(pitchNode)
                        content.addEntity(root)
                        rootEntity = root
                        yawEntity = yawNode

                        val file = repo.files.file(dialog.modelPath)
                        when (
                            val res = TabletopModelLoader.loadModel(
                                file = file,
                                userScale = 1.0f,
                                targetMaxExtentM = 0.16f,
                                entityName = "canvas.model.preview.mesh",
                                isDisposed = { disposed },
                            )
                        ) {
                            is ModelLoadResult.Success -> {
                                if (disposed || !yawNode.valid) {
                                    runCatching { res.entity.destroy(true) }
                                    return@SpatialView
                                }
                                res.entity.components.set(
                                    TransformComponent(
                                        Vector3(0f, -res.boundsSize.y * 0.5f, 0f),
                                        Quat.identity(),
                                        Vector3.ONE,
                                    ),
                                )
                                yawNode.addChild(res.entity)
                                loadState = ModelPreviewLoadState.Ready
                            }
                            is ModelLoadResult.Failure -> {
                                loadState = ModelPreviewLoadState.Error(res.reason)
                            }
                        }
                    },
                )

                when (val state = loadState) {
                    ModelPreviewLoadState.Loading -> {
                        Text(
                            "正在加载模型…",
                            fontSize = 14.sp,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    is ModelPreviewLoadState.Error -> {
                        Text(
                            state.message,
                            fontSize = 14.sp,
                            color = FuanColors.DangerTextDark,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    ModelPreviewLoadState.Ready -> Unit
                }
            }

            // 底栏：自动旋转开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Checkbox) { autoRotate = !autoRotate }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .semantics { contentDescription = "自动旋转" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = autoRotate,
                        onCheckedChange = { autoRotate = it },
                        contentSize = CheckboxContentSize.Small,
                        colors = CheckBoxDefaults.checkboxColors(
                            backgroundColor = PicoTheme.colorScheme.interaction,
                            contentColor = Color.White,
                            borderColor = Color.White.copy(alpha = 0.55f),
                        ),
                    )
                    Text(
                        "自动旋转",
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.9f),
                    )
                }
            }
        }
    }
}

private fun axisAngleX(deg: Float): Quat {
    if (abs(deg) < 1e-5f) return Quat.identity()
    val rad = (deg * (PI / 180.0)).toFloat()
    return Quat(Vector3(1f, 0f, 0f), rad)
}

private fun axisAngleY(deg: Float): Quat {
    if (abs(deg) < 1e-5f) return Quat.identity()
    val rad = (deg * (PI / 180.0)).toFloat()
    return Quat(Vector3(0f, 1f, 0f), rad)
}
