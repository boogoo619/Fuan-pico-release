package com.fuan.notes.core.starfield

import com.fuan.notes.core.json.Json
import java.util.TreeMap

/**
 * 星图布局缓存 `.fuan/starmap.json`（star-map.md「布局与缓存」）。对应 AVP `StarFieldCache`。
 *
 * 每种排布方式各一份，存在同一个文件里：`{"layouts":{"folder":{"路径":[x,y,z],…},"tag":{…},"time":{…}},"version":4}`。
 * 只存路径与坐标。文件损坏、版本不符、某份里有非有限坐标 → 那一份（或整个文件）当作没有，重新布局；不报错。
 * 老版本没有 `layouts` 的缓存解出来是空的。
 */
object StarFieldCache {
    const val FILE = ".fuan/starmap.json"

    fun decode(text: String): Map<StarFieldArrangement, Map<String, V3>> {
        val root = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return emptyMap()
        if ((root["version"] as? Number)?.toLong() != StarFieldLayout.VERSION.toLong()) return emptyMap()
        val layouts = root["layouts"] as? Map<*, *> ?: return emptyMap()
        val out = HashMap<StarFieldArrangement, Map<String, V3>>()
        for (mode in StarFieldArrangement.entries) {
            val raw = layouts[mode.raw] as? Map<*, *> ?: continue
            val map = HashMap<String, V3>()
            var valid = true
            for ((path, value) in raw) {
                val xyz = (value as? List<*>)?.map { (it as? Number)?.toDouble() }
                if (path !is String || xyz == null || xyz.size != 3 || xyz.any { it == null || !it.isFinite() }) { valid = false; break }
                map[path] = V3(xyz[0]!!.toFloat(), xyz[1]!!.toFloat(), xyz[2]!!.toFloat())
            }
            if (valid && map.isNotEmpty()) out[mode] = map
        }
        return out
    }

    /** 键排序、坐标保留 4 位小数：同样的布局写出同样的字节（第二次进入不改写文件的前提）。 */
    fun encode(layouts: Map<StarFieldArrangement, Map<String, V3>>): String {
        val obj = TreeMap<String, Any>()
        for ((mode, map) in layouts) {
            val m = TreeMap<String, Any>()
            for ((path, p) in map) m[path] = listOf(round4(p.x), round4(p.y), round4(p.z))
            obj[mode.raw] = m
        }
        val root = TreeMap<String, Any>()
        root["layouts"] = obj
        root["version"] = StarFieldLayout.VERSION
        return Json.write(root)
    }

    private fun round4(v: Float): Double = Math.round(v.toDouble() * 10_000) / 10_000.0

    fun map(graph: StarFieldGraph, positions: List<V3>): Map<String, V3> =
        graph.nodes.indices.associate { graph.nodes[it].path to positions[it] }

    /** 重命名笔记或文件夹：缓存里的路径同步改名（文件夹改名时其下所有路径的前缀一起改），星不挪位。 */
    fun rename(layouts: Map<StarFieldArrangement, Map<String, V3>>, from: String, to: String): Map<StarFieldArrangement, Map<String, V3>> =
        layouts.mapValues { (_, map) ->
            map.entries.associate { (path, p) ->
                when {
                    path == from -> to to p
                    path.startsWith("$from/") -> (to + path.substring(from.length)) to p
                    else -> path to p
                }
            }
        }
}
