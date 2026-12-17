package com.fuan.notes.ui.tabletop

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * 本地 `.glb` / `.usdz` 模型加载结果（SPEC §3 #4, §5 #2）。
 */
sealed interface ModelLoadResult {
    data class Success(
        val entity: Entity,
        val normalizedScale: Float,
        val baseOffsetY: Float,
        val boundsSize: Vector3,
        val collisionShapeCount: Int,
    ) : ModelLoadResult

    data class Failure(
        val reason: String,
        val cause: Throwable? = null,
    ) : ModelLoadResult
}

/**
 * 桌面沙盘本地三维模型异步加载器（`.glb` / `.usdz`）：
 *
 * - 校验文件存在性、非空与扩展名；
 * - 通过 `Entity.loadSuspend(file)` 异步加载，支持 `isDisposed` 与协程取消防泄漏（若宿主在加载途中销毁，
 *   立即在主线程安全 `destroy(true)` 孤立实体）；
 * - 测量 `getVisualBounds(null, true, false)`，校验包围盒非空且 `maxExtent > 1e-4f`，
 *   归一化缩放到沙盘适配尺寸（默认最大边 `0.18 m * scale`）并将模型底部对齐至 `Y = 0`；
 * - 自动生成碰撞体（`createCollisionShapes(true)`）或兜底盒装 `CollisionComponent`，并挂载
 *   `InteractableComponent` 与 `HoverEffectComponent`。
 */
object TabletopModelLoader {

    private const val TAG = "TabletopModelLoader"

    const val DEFAULT_TARGET_MAX_EXTENT_M = 0.18f
    private const val MIN_VALID_EXTENT_M = 1e-4f

    val SUPPORTED_EXTENSIONS = setOf("glb", "usdz")

    fun isSupportedModelFile(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in SUPPORTED_EXTENSIONS
    }

    suspend fun loadModel(
        file: File,
        userScale: Float = 1.0f,
        targetMaxExtentM: Float = DEFAULT_TARGET_MAX_EXTENT_M,
        entityName: String = "tabletop.model",
        isDisposed: () -> Boolean = { false },
    ): ModelLoadResult {
        if (isDisposed()) return ModelLoadResult.Failure("加载已取消")

        val preflightError = withContext(Dispatchers.IO) {
            when {
                !file.exists() || !file.isFile -> "文件不存在：${file.name}"
                file.length() <= 0L -> "模型文件为空：${file.name}"
                !isSupportedModelFile(file.name) -> "不支持的模型格式：${file.name}"
                else -> null
            }
        }
        if (preflightError != null) {
            return ModelLoadResult.Failure(preflightError)
        }
        if (isDisposed()) return ModelLoadResult.Failure("加载已取消")

        var loaded: Entity? = null
        try {
            loaded = Entity.loadSuspend(file)

            if (isDisposed() || !currentCoroutineContext().isActive) {
                destroySafely(loaded)
                return ModelLoadResult.Failure("加载已取消")
            }

            return withContext(Dispatchers.Main.immediate) {
                if (isDisposed() || !currentCoroutineContext().isActive) {
                    loaded.destroy(true)
                    return@withContext ModelLoadResult.Failure("加载已取消")
                }

                val bounds = loaded.getVisualBounds(null, true, false)
                val maxExtent = maxValidExtent(bounds)
                if (bounds.isEmpty() || maxExtent == null) {
                    Log.w(TAG, "模型包围盒无效或退化: ${file.path}, bounds=$bounds")
                    loaded.destroy(true)
                    return@withContext ModelLoadResult.Failure("模型包围盒无效或为空：${file.name}")
                }

                val safeUserScale = if (userScale.isFinite() && userScale > 0f) {
                    userScale.coerceIn(0.1f, 5.0f)
                } else {
                    1.0f
                }
                val safeTargetExtent = if (targetMaxExtentM.isFinite() && targetMaxExtentM > 0f) {
                    targetMaxExtentM
                } else {
                    DEFAULT_TARGET_MAX_EXTENT_M
                }
                val normScale = (safeTargetExtent / maxExtent) * safeUserScale

                val min = bounds.min
                val center = bounds.center
                val baseOffsetY = -(center.y - bounds.halfExtent.y)
                val offsetX = -center.x * normScale
                val offsetY = -min.y * normScale
                val offsetZ = -center.z * normScale

                val wrapper = Entity().apply {
                    setName(entityName)
                }
                val normHolder = Entity().apply {
                    setName("$entityName.norm")
                }

                loaded.removeFromParent()
                normHolder.addChild(loaded)
                normHolder.components.set(
                    TransformComponent().apply {
                        position = Vector3(offsetX, offsetY, offsetZ)
                        scaleVector = Vector3(normScale, normScale, normScale)
                    },
                )
                wrapper.addChild(normHolder)

                val shapeCount = runCatching { loaded.createCollisionShapes(true) }.getOrDefault(0)
                val scaledSize = Vector3(
                    max(0.02f, bounds.size.x * normScale),
                    max(0.02f, bounds.size.y * normScale),
                    max(0.02f, bounds.size.z * normScale),
                )

                if (shapeCount <= 0) {
                    val fallbackBox = ShapeResource.createBox(scaledSize)
                        .offsetByTranslation(Vector3(0f, scaledSize.y * 0.5f, 0f))
                    wrapper.components.set(
                        CollisionComponent(listOf(fallbackBox), PhysicsMaterialResource()),
                    )
                } else {
                    attachInteractionToColliders(loaded)
                }

                ensureInteractive(wrapper)

                ModelLoadResult.Success(
                    entity = wrapper,
                    normalizedScale = normScale,
                    baseOffsetY = baseOffsetY * normScale,
                    boundsSize = scaledSize,
                    collisionShapeCount = shapeCount,
                )
            }
        } catch (ce: CancellationException) {
            if (loaded != null) {
                destroySafely(loaded)
            }
            throw ce
        } catch (t: Throwable) {
            if (loaded != null) {
                destroySafely(loaded)
            }
            Log.w(TAG, "加载三维模型失败: ${file.path}", t)
            return ModelLoadResult.Failure("模型加载失败：${file.name}", t)
        }
    }

    private suspend fun destroySafely(entity: Entity) {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            runCatching { entity.destroy(true) }
        }
    }

    private fun maxValidExtent(bounds: BoundingBox): Float? {
        val sx = bounds.size.x
        val sy = bounds.size.y
        val sz = bounds.size.z
        val c = bounds.center
        val min = bounds.min
        if (!sx.isFinite() || !sy.isFinite() || !sz.isFinite()) return null
        if (!c.x.isFinite() || !c.y.isFinite() || !c.z.isFinite()) return null
        if (!min.x.isFinite() || !min.y.isFinite() || !min.z.isFinite()) return null
        val maxExtent = maxOf(sx, sy, sz)
        return if (maxExtent > MIN_VALID_EXTENT_M) maxExtent else null
    }

    private fun ensureInteractive(entity: Entity) {
        if (entity.components.get<InteractableComponent>() == null) {
            entity.components.set(InteractableComponent())
        }
        if (entity.components.get<HoverEffectComponent>() == null) {
            entity.components.set(HoverEffectComponent())
        }
    }

    private fun attachInteractionToColliders(root: Entity) {
        if (root.components.get<CollisionComponent>() != null) {
            ensureInteractive(root)
        }
        val children = runCatching { root.getChildren() }.getOrNull() ?: return
        for (child in children) {
            attachInteractionToColliders(child)
        }
    }
}

// —— AI 3D 模型生成扩展端口与占位实现（SPEC §4.2, §8 M2） ——

/**
 * AI 3D 模型生成请求。
 */
data class ModelGenerateRequest(
    val prompt: String,
    val outputDir: File,
    val preferredFormat: String = "glb",
)

/**
 * AI 3D 模型生成结果。
 */
sealed interface ModelGenerateResult {
    data class Generated(val modelFile: File) : ModelGenerateResult
    data class Placeholder(val message: String) : ModelGenerateResult
    data class Failed(val reason: String, val cause: Throwable? = null) : ModelGenerateResult
}

/**
 * 预留给未来 AI 生成 3D 模型服务（如 PICO SGS / 外部文生 3D 服务）的扩展端口。
 */
interface TabletopModelGeneratorPort {
    val isAvailable: Boolean
    suspend fun generate(request: ModelGenerateRequest): ModelGenerateResult
}

/**
 * 默认占位生成器：返回清晰的占位说明，供沙盘渲染半透明发光占位底座与 3D 提示标牌。
 */
class PlaceholderModelGenerator : TabletopModelGeneratorPort {
    override val isAvailable: Boolean = false

    override suspend fun generate(request: ModelGenerateRequest): ModelGenerateResult =
        ModelGenerateResult.Placeholder(
            message = "AI 3D 模型生成尚未接入服务，已为您创建「${request.prompt.ifBlank { "未命名模型" }}」占位体。",
        )
}
