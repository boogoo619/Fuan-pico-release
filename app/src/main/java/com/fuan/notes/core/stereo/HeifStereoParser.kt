package com.fuan.notes.core.stereo

data class HeifStereoMeta(
    val majorBrand: String,
    val brands: List<String>,
    val pitmVersion: Int,
    val pitmItemIdOffset: Int,
    val pitmItemIdSize: Int,
    val primaryItemId: Int,
    val sterGroupId: Int,
    val leftItemId: Int,
    val rightItemId: Int,
    val entityIds: List<Int>,
    val picoExifJson: String?,
)

/**
 * 纯 Kotlin 零依赖 ISOBMFF/HEIF 立体照解析与 `pitm` 主项修补器。
 *
 * 针对 ISO/IEC 23008-12（含 PICO 系统相机实拍与系统相册 `.heic`）：
 * 经由 `meta -> grpl -> ster` 获取双目 `entityIds = [leftItemId, rightItemId]`，
 * 并支持修补 `meta -> pitm` 的 2B/4B `item_ID` 供 Android 原生 `ImageDecoder` 解出左右眼全图。
 */
object HeifStereoParser {

    private val SUPPORTED_BRANDS = setOf("heic", "heix", "mif1", "msf1", "hevc", "hevx")
    private val PICO_JSON_MARKER = "{\"depth\":".toByteArray(Charsets.US_ASCII)

    private data class BoxSlice(
        val type: String,
        val start: Int,
        val headerSize: Int,
        val size: Int,
    ) {
        val payloadStart: Int get() = start + headerSize
        val end: Int get() = start + size
    }

    private data class FtypInfo(
        val majorBrand: String,
        val brands: List<String>,
    )

    fun isHeifContainer(raw: ByteArray): Boolean = runCatching {
        if (raw.size < 16) return false
        val topBoxes = scanBoxes(raw, 0, raw.size)
        parseFtyp(raw, topBoxes) != null
    }.getOrDefault(false)

    fun parseStereoMeta(raw: ByteArray): HeifStereoMeta? = runCatching {
        if (raw.size < 24) return null
        val topBoxes = scanBoxes(raw, 0, raw.size)
        val ftyp = parseFtyp(raw, topBoxes) ?: return null

        val metaBox = topBoxes.firstOrNull { it.type == "meta" } ?: return null
        // `meta` is a FullBox: 4 bytes version+flags before child boxes
        if (metaBox.payloadStart + 4 > metaBox.end) return null
        val metaChildren = scanBoxes(raw, metaBox.payloadStart + 4, metaBox.end)

        val pitm = metaChildren.firstOrNull { it.type == "pitm" } ?: return null
        if (pitm.payloadStart + 6 > pitm.end) return null
        val pitmVersion = raw[pitm.payloadStart].toInt() and 0xFF
        val itemIdOffset = pitm.payloadStart + 4
        val itemIdSize = if (pitmVersion == 0) 2 else 4
        if (itemIdOffset + itemIdSize > pitm.end) return null
        val primaryItemId = if (itemIdSize == 2) readU16(raw, itemIdOffset) else readU32(raw, itemIdOffset)

        val grpl = metaChildren.firstOrNull { it.type == "grpl" } ?: return null
        val grplChildren = scanBoxes(raw, grpl.payloadStart, grpl.end)
        val ster = grplChildren.firstOrNull { it.type == "ster" } ?: return null
        // `EntityToGroupBox`: 4B version+flags, 4B group_id, 4B num_entities, num_entities * 4B entity_id
        if (ster.payloadStart + 12 > ster.end) return null
        val sterGroupId = readU32(raw, ster.payloadStart + 4)
        val entityCount = readU32(raw, ster.payloadStart + 8)
        if (entityCount < 2 || entityCount > 1024) return null
        val requiredEnd = ster.payloadStart.toLong() + 12L + entityCount.toLong() * 4L
        if (requiredEnd > ster.end.toLong()) return null
        val entityIds = List(entityCount) { idx ->
            readU32(raw, ster.payloadStart + 12 + idx * 4)
        }

        val picoJson = extractPicoExifJson(raw)
        HeifStereoMeta(
            majorBrand = ftyp.majorBrand,
            brands = ftyp.brands,
            pitmVersion = pitmVersion,
            pitmItemIdOffset = itemIdOffset,
            pitmItemIdSize = itemIdSize,
            primaryItemId = primaryItemId,
            sterGroupId = sterGroupId,
            leftItemId = entityIds[0],
            rightItemId = entityIds[1],
            entityIds = entityIds,
            picoExifJson = picoJson,
        )
    }.getOrNull()

    fun patchPitm(raw: ByteArray, meta: HeifStereoMeta, targetItemId: Int): ByteArray {
        val out = raw.copyOf()
        val off = meta.pitmItemIdOffset
        require(off >= 0 && (meta.pitmItemIdSize == 2 || meta.pitmItemIdSize == 4) && off + meta.pitmItemIdSize <= out.size) {
            "pitm offset out of bounds"
        }
        if (meta.pitmItemIdSize == 2) {
            out[off] = ((targetItemId ushr 8) and 0xFF).toByte()
            out[off + 1] = (targetItemId and 0xFF).toByte()
        } else {
            out[off] = ((targetItemId ushr 24) and 0xFF).toByte()
            out[off + 1] = ((targetItemId ushr 16) and 0xFF).toByte()
            out[off + 2] = ((targetItemId ushr 8) and 0xFF).toByte()
            out[off + 3] = (targetItemId and 0xFF).toByte()
        }
        return out
    }

    private fun parseFtyp(raw: ByteArray, topBoxes: List<BoxSlice>): FtypInfo? {
        val ftyp = topBoxes.firstOrNull { it.type == "ftyp" } ?: return null
        if (ftyp.end - ftyp.payloadStart < 8) return null
        val majorBrand = readAscii(raw, ftyp.payloadStart, 4)
        val brands = buildList {
            var p = ftyp.payloadStart + 8
            while (p + 4 <= ftyp.end) {
                add(readAscii(raw, p, 4))
                p += 4
            }
        }
        if (majorBrand !in SUPPORTED_BRANDS && brands.none { it in SUPPORTED_BRANDS }) return null
        return FtypInfo(majorBrand = majorBrand, brands = brands)
    }

    private fun scanBoxes(data: ByteArray, start: Int, end: Int): List<BoxSlice> {
        val out = mutableListOf<BoxSlice>()
        var pos = start
        while (pos + 8 <= end) {
            val size32 = readU32Long(data, pos)
            val type = readAscii(data, pos + 4, 4)
            var hdr = 8
            val sizeLong = when (size32) {
                1L -> {
                    if (pos + 16 > end) break
                    hdr = 16
                    readU64(data, pos + 8)
                }
                0L -> (end - pos).toLong()
                else -> size32
            }
            if (sizeLong < hdr || sizeLong > (end - pos).toLong()) break
            val sizeInt = sizeLong.toInt()
            out.add(BoxSlice(type = type, start = pos, headerSize = hdr, size = sizeInt))
            pos += sizeInt
        }
        return out
    }

    private fun extractPicoExifJson(raw: ByteArray): String? {
        val idx = indexOfBytes(raw, PICO_JSON_MARKER)
        if (idx < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        var pos = idx
        val limit = minOf(raw.size, idx + 1024)
        while (pos < limit) {
            val ch = raw[pos].toInt().toChar()
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return String(raw, idx, pos - idx + 1, Charsets.UTF_8)
                        }
                    }
                }
            }
            pos++
        }
        return null
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun readAscii(data: ByteArray, off: Int, len: Int): String =
        String(data, off, len, Charsets.ISO_8859_1)

    private fun readU16(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)

    private fun readU32(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 24) or
            ((data[off + 1].toInt() and 0xFF) shl 16) or
            ((data[off + 2].toInt() and 0xFF) shl 8) or
            (data[off + 3].toInt() and 0xFF)

    private fun readU32Long(data: ByteArray, off: Int): Long = readU32(data, off).toLong() and 0xFFFFFFFFL

    private fun readU64(data: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (data[off + i].toLong() and 0xFFL)
        }
        return v
    }
}
