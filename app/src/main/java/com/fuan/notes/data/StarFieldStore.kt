package com.fuan.notes.data

import android.util.Log
import com.fuan.notes.core.starfield.StarFieldArrangement
import com.fuan.notes.core.starfield.StarFieldCache
import com.fuan.notes.core.starfield.StarFieldGraph
import com.fuan.notes.core.starfield.StarFieldLayout
import com.fuan.notes.core.starfield.V3
import com.fuan.notes.core.vault.VaultFiles
import com.fuan.notes.core.vault.VaultIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一次星图会话用到的数据（某一种排布方式）。positions 是星空本地坐标（米，原点在进入时的眼睛）。 */
class StarFieldData(
    val graph: StarFieldGraph,
    val arrangement: StarFieldArrangement,
    val positions: List<V3>,
    val labels: List<StarFieldLayout.GroupLabel>,
)

/**
 * 星图布局的读取与缓存（star-map.md「布局与缓存」）：读 `.fuan/starmap.json` → 只为新增笔记算位置 → 有变化才写回。
 * 每种排布方式各一份，写回时只改这一份、保留其余。对应 AVP `StarFieldStore`。
 */
object StarFieldStore {
    private const val TAG = "FuanStar"

    suspend fun load(index: VaultIndex, files: VaultFiles, arrangement: StarFieldArrangement): StarFieldData =
        withContext(Dispatchers.Default) { compute(StarFieldGraph.build(index), files, arrangement) }

    suspend fun load(graph: StarFieldGraph, files: VaultFiles, arrangement: StarFieldArrangement): StarFieldData =
        withContext(Dispatchers.Default) { compute(graph, files, arrangement) }

    fun compute(graph: StarFieldGraph, files: VaultFiles, arrangement: StarFieldArrangement): StarFieldData {
        val layouts = read(files).toMutableMap()
        val cached = layouts[arrangement].orEmpty()
        val up = StarFieldLayout.update(graph, arrangement, cached)
        if (up.changed) {
            layouts[arrangement] = StarFieldCache.map(graph, up.positions)
            runCatching { files.writeText(StarFieldCache.FILE, StarFieldCache.encode(layouts)) }
                .onFailure { Log.e(TAG, "星图缓存写入失败", it) }
        }
        return StarFieldData(graph, arrangement, up.positions, StarFieldLayout.groupLabels(graph, up.positions, arrangement))
    }

    fun read(files: VaultFiles): Map<StarFieldArrangement, Map<String, V3>> =
        if (!files.exists(StarFieldCache.FILE)) emptyMap()
        else runCatching { StarFieldCache.decode(files.readText(StarFieldCache.FILE)) }.getOrDefault(emptyMap())

    /** 重命名笔记或文件夹后同步缓存里的路径，星不挪位。在 IO 线程调用。 */
    fun onRenamed(files: VaultFiles, oldPath: String, newPath: String) {
        if (!files.exists(StarFieldCache.FILE)) return
        runCatching {
            val layouts = read(files)
            if (layouts.isNotEmpty()) files.writeText(StarFieldCache.FILE, StarFieldCache.encode(StarFieldCache.rename(layouts, oldPath, newPath)))
        }.onFailure { Log.e(TAG, "星图缓存更新失败", it) }
    }
}
