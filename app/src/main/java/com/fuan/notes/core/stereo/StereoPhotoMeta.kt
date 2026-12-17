package com.fuan.notes.core.stereo

enum class StereoPhotoSource(val wireValue: String) {
    FUAN_VST("fuan_vst"),
    PICO_SYSTEM("pico_system"),
    ;

    companion object {
        fun fromWire(v: String?): StereoPhotoSource =
            entries.firstOrNull { it.wireValue.equals(v?.trim(), ignoreCase = true) } ?: FUAN_VST
    }
}

enum class StereoCaptureMode(val wireValue: String) {
    SCENE("scene"),
    DOCUMENT("document"),
    ;

    companion object {
        fun fromWire(v: String?): StereoCaptureMode =
            entries.firstOrNull { it.wireValue.equals(v?.trim(), ignoreCase = true) } ?: SCENE
    }
}

/**
 * 立体会聚窗面预设：
 * 原始平行双目拍照的零视差平面位于无穷远（前景物体 `xR - xL < 0` 悬在窗前，易引发立体窗违规）；
 * 通过水平裁剪非重叠边缘（左眼去掉左侧、右眼去掉右侧 `shiftPercent`），将零视差窗面拉近到舒适观看距离。
 */
enum class ConvergencePreset(
    val shiftPercent: Float,
    val label: String,
    val wireValue: String,
) {
    AUTO(-1f, "智能窗", "auto"),
    STANDARD(3.5f, "标准窗", "standard"),
    NEAR_DESK(5.0f, "近景窗", "near"),
    RAW_INFINITY(0f, "原始∞", "raw"),
    ;

    fun next(): ConvergencePreset = when (this) {
        AUTO -> STANDARD
        STANDARD -> NEAR_DESK
        NEAR_DESK -> RAW_INFINITY
        RAW_INFINITY -> AUTO
    }

    companion object {
        fun fromWire(v: String?): ConvergencePreset =
            entries.firstOrNull { it.wireValue.equals(v?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

/**
 * StereoImage 色彩/伽马补偿模式：
 * 抵消 3D SpatialGraphicsModifierNode 合成路径对 sRGB 位图做多余线性化造成的整体偏暗与高对比度。
 */
enum class StereoToneMode(val label: String) {
    SRGB_LIFT("伽马修正"),
    MILD_LIFT("轻度提亮"),
    RAW("原色"),
    ;

    fun next(): StereoToneMode = when (this) {
        SRGB_LIFT -> MILD_LIFT
        MILD_LIFT -> RAW
        RAW -> SRGB_LIFT
    }
}

data class StereoPhotoMetadata(
    val source: StereoPhotoSource,
    val captureMode: StereoCaptureMode,
    val defaultConvergence: ConvergencePreset,
    val width: Int,
    val height: Int,
    val fx: Float = 0f,
    val fy: Float = 0f,
    val cx: Float = 0f,
    val cy: Float = 0f,
    val hFovDeg: Float = 0f,
    val vFovDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val avgLuma: Float = 0f,
    val timestampSec: Long = 0L,
    val timestampNanos: Long = 0L,
    val capturedAtMs: Long = 0L,
    val picoSystemJson: String? = null,
) {
    fun toXmpPacket(): String = buildString {
        append("<?xpacket begin=\"\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n")
        append(" <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        append("  <rdf:Description rdf:about=\"\"\n")
        append("    xmlns:fuan=\"").append(FUAN_NAMESPACE).append("\"\n")
        appendAttr("source", source.wireValue)
        appendAttr("captureMode", captureMode.wireValue)
        appendAttr("defaultConvergence", defaultConvergence.wireValue)
        appendAttr("width", width.toString())
        appendAttr("height", height.toString())
        appendAttr("fx", fx.toString())
        appendAttr("fy", fy.toString())
        appendAttr("cx", cx.toString())
        appendAttr("cy", cy.toString())
        appendAttr("hFovDeg", hFovDeg.toString())
        appendAttr("vFovDeg", vFovDeg.toString())
        appendAttr("rollDeg", rollDeg.toString())
        appendAttr("pitchDeg", pitchDeg.toString())
        appendAttr("avgLuma", avgLuma.toString())
        appendAttr("timestampSec", timestampSec.toString())
        appendAttr("timestampNanos", timestampNanos.toString())
        appendAttr("capturedAtMs", capturedAtMs.toString())
        if (picoSystemJson != null) {
            appendAttr("picoSystemJson", picoSystemJson)
        }
        append(" />\n")
        append(" </rdf:RDF>\n")
        append("</x:xmpmeta>\n")
        append("<?xpacket end=\"w\"?>")
    }

    private fun StringBuilder.appendAttr(name: String, value: String) {
        append("    fuan:").append(name).append("=\"").append(escapeXml(value)).append("\"\n")
    }

    companion object {
        const val FUAN_NAMESPACE = "http://fuan.notes/ns/stereo/1.0/"

        fun fromXmpPacket(xml: String): StereoPhotoMetadata? {
            if (!xml.contains(FUAN_NAMESPACE)) return null
            val fields = parseFuanFields(xml)
            if (fields.isEmpty()) return null
            val hasCoreField = "source" in fields || ("width" in fields && "height" in fields)
            if (!hasCoreField) return null

            return StereoPhotoMetadata(
                source = StereoPhotoSource.fromWire(fields["source"]),
                captureMode = StereoCaptureMode.fromWire(fields["captureMode"]),
                defaultConvergence = ConvergencePreset.fromWire(fields["defaultConvergence"]),
                width = fields["width"]?.toIntOrNull() ?: 0,
                height = fields["height"]?.toIntOrNull() ?: 0,
                fx = fields["fx"]?.toFloatOrNull() ?: 0f,
                fy = fields["fy"]?.toFloatOrNull() ?: 0f,
                cx = fields["cx"]?.toFloatOrNull() ?: 0f,
                cy = fields["cy"]?.toFloatOrNull() ?: 0f,
                hFovDeg = fields["hFovDeg"]?.toFloatOrNull() ?: 0f,
                vFovDeg = fields["vFovDeg"]?.toFloatOrNull() ?: 0f,
                rollDeg = fields["rollDeg"]?.toFloatOrNull() ?: 0f,
                pitchDeg = fields["pitchDeg"]?.toFloatOrNull() ?: 0f,
                avgLuma = fields["avgLuma"]?.toFloatOrNull() ?: 0f,
                timestampSec = fields["timestampSec"]?.toLongOrNull() ?: 0L,
                timestampNanos = fields["timestampNanos"]?.toLongOrNull() ?: 0L,
                capturedAtMs = fields["capturedAtMs"]?.toLongOrNull() ?: 0L,
                picoSystemJson = fields["picoSystemJson"],
            )
        }

        private fun parseFuanFields(xml: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val n = xml.length
            var i = 0
            while (i < n) {
                val lt = xml.indexOf('<', i)
                if (lt < 0) break
                if (xml.startsWith("<!--", lt)) {
                    val endComment = xml.indexOf("-->", lt + 4)
                    i = if (endComment < 0) n else endComment + 3
                    continue
                }
                if (xml.startsWith("<?", lt)) {
                    val endPi = xml.indexOf("?>", lt + 2)
                    i = if (endPi < 0) n else endPi + 2
                    continue
                }

                // Scan inside start tag / self-closing tag while respecting quoted attribute values
                var p = lt + 1
                if (p < n && xml[p] == '/') {
                    val gt = xml.indexOf('>', p)
                    i = if (gt < 0) n else gt + 1
                    continue
                }

                // Read tag name
                val nameStart = p
                while (p < n && !xml[p].isWhitespace() && xml[p] != '>' && xml[p] != '/') p++
                val tagName = xml.substring(nameStart, p)

                var selfClosing = false
                while (p < n) {
                    while (p < n && xml[p].isWhitespace()) p++
                    if (p >= n) break
                    if (xml[p] == '/') {
                        selfClosing = true
                        p++
                        if (p < n && xml[p] == '>') p++
                        break
                    }
                    if (xml[p] == '>') {
                        p++
                        break
                    }

                    val attrStart = p
                    while (p < n && !xml[p].isWhitespace() && xml[p] != '=' && xml[p] != '>' && xml[p] != '/') p++
                    val attrName = xml.substring(attrStart, p)
                    while (p < n && xml[p].isWhitespace()) p++
                    if (p < n && xml[p] == '=') {
                        p++
                        while (p < n && xml[p].isWhitespace()) p++
                        if (p < n && (xml[p] == '"' || xml[p] == '\'')) {
                            val quote = xml[p++]
                            val valStart = p
                            while (p < n && xml[p] != quote) p++
                            val rawVal = xml.substring(valStart, p)
                            if (p < n && xml[p] == quote) p++
                            if (attrName.startsWith("fuan:")) {
                                out[attrName.removePrefix("fuan:")] = unescapeXml(rawVal)
                            }
                        }
                    } else if (p < n && xml[p] != '>' && xml[p] != '/') {
                        p++
                    }
                }

                // Also support element-style <fuan:key>value</fuan:key>
                if (!selfClosing && tagName.startsWith("fuan:")) {
                    val key = tagName.removePrefix("fuan:")
                    val closeTag = "</$tagName>"
                    val closeIdx = xml.indexOf(closeTag, p)
                    if (closeIdx >= 0) {
                        val rawText = xml.substring(p, closeIdx)
                        out.putIfAbsent(key, unescapeXml(rawText))
                        i = closeIdx + closeTag.length
                        continue
                    }
                }
                i = p
            }
            return out
        }

        internal fun escapeXml(text: String): String = buildString(text.length) {
            for (c in text) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(c)
                }
            }
        }

        internal fun unescapeXml(text: String): String {
            if ('&' !in text) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '&') {
                    val semi = text.indexOf(';', i + 1)
                    if (semi > i + 1 && semi - i <= 12) {
                        val entity = text.substring(i + 1, semi)
                        val decoded: String? = when (entity) {
                            "amp" -> "&"
                            "lt" -> "<"
                            "gt" -> ">"
                            "quot" -> "\""
                            "apos" -> "'"
                            else -> if (entity.startsWith("#x", ignoreCase = true)) {
                                entity.substring(2).toIntOrNull(16)?.takeIf { it in 0..0x10FFFF }
                                    ?.let { String(Character.toChars(it)) }
                            } else if (entity.startsWith("#")) {
                                entity.substring(1).toIntOrNull(10)?.takeIf { it in 0..0x10FFFF }
                                    ?.let { String(Character.toChars(it)) }
                            } else {
                                null
                            }
                        }
                        if (decoded != null) {
                            out.append(decoded)
                            i = semi + 1
                            continue
                        }
                    }
                }
                out.append(c)
                i++
            }
            return out.toString()
        }
    }
}
