package com.fuan.notes.core.stereo

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

data class StereoPhotoInfo(
    val metadata: StereoPhotoMetadata,
    val primarySize: Int,
    val rightOffset: Int,
    val rightSize: Int,
)

data class DecodedStereoJpeg(
    val leftJpeg: ByteArray,
    val rightJpeg: ByteArray,
    val metadata: StereoPhotoMetadata,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodedStereoJpeg) return false
        return leftJpeg.contentEquals(other.leftJpeg) &&
            rightJpeg.contentEquals(other.rightJpeg) &&
            metadata == other.metadata
    }

    override fun hashCode(): Int {
        var result = leftJpeg.contentHashCode()
        result = 31 * result + rightJpeg.contentHashCode()
        result = 31 * result + metadata.hashCode()
        return result
    }
}

/**
 * 标准单文件 JPEG + MPF (CIPA DC-007) + Fuan XMP 立体照片编解码器。
 *
 * - 主图为左眼完整标准 JPEG（任意 2D 查看器 / WebView / Obsidian / OSS 直接可用）；
 * - 主图 APP1 嵌入 Fuan XMP 光学与拍摄元数据；
 * - 主图 APP2 遵循 CIPA DC-007 写入 MPF 索引，文件尾部紧接右眼完整 JPEG。
 */
object StereoPhotoCodec {

    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
    private val MPF_HEADER = byteArrayOf('M'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0x00)
    private val MPF_ENDIAN_BE = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0x00, '*'.code.toByte())
    private val MPF_ENDIAN_LE = byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), '*'.code.toByte(), 0x00)

    private const val APP2_MPF_PAYLOAD_SIZE = 86 // "MPF\0"(4) + header(8) + IFD(42) + 2*MPEntry(32)
    private const val APP2_MPF_SEGMENT_LEN = 2 + APP2_MPF_PAYLOAD_SIZE // 88
    private const val APP2_MPF_TOTAL_BYTES = 2 + APP2_MPF_SEGMENT_LEN // 90

    private const val TAG_MPF_VERSION = 0xB000
    private const val TAG_NUMBER_OF_IMAGES = 0xB001
    private const val TAG_MP_ENTRY = 0xB002

    private const val TYPE_LONG = 4
    private const val TYPE_UNDEFINED = 7

    private const val ATTR_PRIMARY_IMAGE = 0x20030000
    private const val ATTR_RIGHT_DISPARITY = 0x00020002

    private const val DEFAULT_INSPECT_HEAD_BYTES = 128 * 1024

    fun encode(
        leftJpeg: ByteArray,
        rightJpeg: ByteArray,
        metadata: StereoPhotoMetadata,
    ): ByteArray {
        validateJpeg(leftJpeg, "leftJpeg")
        validateJpeg(rightJpeg, "rightJpeg")

        val app0Segments = ArrayList<ByteArray>()
        val otherAppSegments = ArrayList<ByteArray>()

        var pos = 2
        while (pos < leftJpeg.size) {
            if ((leftJpeg[pos].toInt() and 0xFF) != 0xFF) break
            var markerPos = pos
            while (markerPos < leftJpeg.size && (leftJpeg[markerPos].toInt() and 0xFF) == 0xFF) {
                markerPos++
            }
            if (markerPos >= leftJpeg.size) break
            val marker = leftJpeg[markerPos].toInt() and 0xFF
            if (marker !in 0xE0..0xEF) {
                // Keep remaining markers (DQT/SOF/DHT/SOS/.../EOI) verbatim from `pos`
                break
            }
            val lenPos = markerPos + 1
            require(lenPos + 2 <= leftJpeg.size) { "leftJpeg APP segment truncated" }
            val segLen = readU16BE(leftJpeg, lenPos)
            val segEnd = lenPos + segLen
            require(segLen >= 2 && segEnd <= leftJpeg.size) { "leftJpeg APP segment invalid length: $segLen" }

            val payloadStart = lenPos + 2
            val payloadLen = segEnd - payloadStart
            val segmentBytes = leftJpeg.copyOfRange(pos, segEnd)

            when {
                marker == 0xE0 -> app0Segments.add(segmentBytes)
                marker == 0xE1 && isFuanXmpPayload(leftJpeg, payloadStart, payloadLen) -> Unit // strip old Fuan XMP
                marker == 0xE2 && startsWith(leftJpeg, payloadStart, payloadLen, MPF_HEADER) -> Unit // strip old MPF
                else -> otherAppSegments.add(segmentBytes)
            }
            pos = segEnd
        }

        val tailOffset = pos
        val tailSize = leftJpeg.size - tailOffset

        val xmpBody = metadata.toXmpPacket().toByteArray(Charsets.UTF_8)
        val app1SegLen = 2 + XMP_HEADER.size + xmpBody.size
        require(app1SegLen <= 0xFFFF) { "Fuan XMP packet exceeds APP1 64KB limit ($app1SegLen bytes)" }
        val app1TotalBytes = 2 + app1SegLen

        val app0TotalBytes = app0Segments.sumOf { it.size }
        val otherAppTotalBytes = otherAppSegments.sumOf { it.size }

        val primaryTotalBytes = 2 + app0TotalBytes + app1TotalBytes + APP2_MPF_TOTAL_BYTES + otherAppTotalBytes + tailSize
        val mpEndianFileOffset = 2 + app0TotalBytes + app1TotalBytes + 2 + 2 + MPF_HEADER.size
        val entry1DataOffset = primaryTotalBytes - mpEndianFileOffset

        val out = ByteArrayOutputStream(primaryTotalBytes + rightJpeg.size)
        // SOI
        out.write(0xFF)
        out.write(0xD8)
        // APP0
        for (seg in app0Segments) out.write(seg)
        // APP1 Fuan XMP
        out.write(0xFF)
        out.write(0xE1)
        writeU16BE(out, app1SegLen)
        out.write(XMP_HEADER)
        out.write(xmpBody)
        // APP2 MPF (CIPA DC-007 Big-Endian)
        writeMpfApp2Segment(
            out = out,
            primarySize = primaryTotalBytes,
            rightSize = rightJpeg.size,
            rightRelativeOffset = entry1DataOffset,
        )
        // Remaining APP segments (EXIF, ICC, etc.)
        for (seg in otherAppSegments) out.write(seg)
        // Image data & EOI
        out.write(leftJpeg, tailOffset, tailSize)
        // Right eye appended JPEG
        out.write(rightJpeg)
        return out.toByteArray()
    }

    fun inspect(bytes: ByteArray): StereoPhotoInfo? = runCatching {
        if (bytes.size < 4) return null
        val header = parseHeader(bytes, bytes.size.toLong()) ?: return null
        if (header.rightOffset + header.rightSize > bytes.size) return null
        if ((bytes[header.rightOffset].toInt() and 0xFF) != 0xFF ||
            (bytes[header.rightOffset + 1].toInt() and 0xFF) != 0xD8
        ) {
            return null
        }
        StereoPhotoInfo(
            metadata = header.metadata,
            primarySize = header.primarySize,
            rightOffset = header.rightOffset,
            rightSize = header.rightSize,
        )
    }.getOrNull()

    fun inspectFile(file: File): StereoPhotoInfo? = runCatching {
        if (!file.isFile) return null
        val fileLen = file.length()
        if (fileLen < 4L) return null

        RandomAccessFile(file, "r").use { raf ->
            val headSize = minOf(fileLen, DEFAULT_INSPECT_HEAD_BYTES.toLong()).toInt()
            val head = ByteArray(headSize)
            raf.readFully(head)

            val header = parseHeader(head, fileLen) ?: return null
            if (header.rightOffset.toLong() + header.rightSize.toLong() > fileLen) return null

            raf.seek(header.rightOffset.toLong())
            val b0 = raf.read()
            val b1 = raf.read()
            if (b0 != 0xFF || b1 != 0xD8) return null

            StereoPhotoInfo(
                metadata = header.metadata,
                primarySize = header.primarySize,
                rightOffset = header.rightOffset,
                rightSize = header.rightSize,
            )
        }
    }.getOrNull()

    fun isStereoJpeg(bytes: ByteArray): Boolean = inspect(bytes) != null

    fun isStereoFile(file: File): Boolean = inspectFile(file) != null

    fun decode(bytes: ByteArray): DecodedStereoJpeg? {
        val info = inspect(bytes) ?: return null
        if (info.primarySize > bytes.size || info.rightOffset + info.rightSize > bytes.size) return null
        val left = bytes.copyOfRange(0, info.primarySize)
        val right = bytes.copyOfRange(info.rightOffset, info.rightOffset + info.rightSize)
        return DecodedStereoJpeg(leftJpeg = left, rightJpeg = right, metadata = info.metadata)
    }

    private data class ParsedMpf(
        val primarySize: Int,
        val rightOffset: Int,
        val rightSize: Int,
    )

    private data class ParsedHeader(
        val metadata: StereoPhotoMetadata,
        val primarySize: Int,
        val rightOffset: Int,
        val rightSize: Int,
    )

    private fun parseHeader(bytes: ByteArray, totalFileLen: Long): ParsedHeader? {
        if (bytes.size < 4) return null
        if ((bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) return null

        var xmpMeta: StereoPhotoMetadata? = null
        var mpf: ParsedMpf? = null

        var pos = 2
        while (pos < bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != 0xFF) break
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= bytes.size) break
            val marker = bytes[pos].toInt() and 0xFF
            pos++
            if (marker == 0x00) continue
            if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS
            if (marker == 0x01 || marker in 0xD0..0xD8) continue

            if (pos + 2 > bytes.size) break
            val segLen = readU16BE(bytes, pos)
            if (segLen < 2 || pos + segLen > bytes.size) break

            val payloadStart = pos + 2
            val payloadEnd = pos + segLen
            val payloadLen = payloadEnd - payloadStart

            if (marker == 0xE1 && xmpMeta == null && startsWith(bytes, payloadStart, payloadLen, XMP_HEADER)) {
                val xmlStart = payloadStart + XMP_HEADER.size
                val xmlLen = (payloadEnd - xmlStart).coerceAtLeast(0)
                if (xmlLen > 0) {
                    val xml = String(bytes, xmlStart, xmlLen, Charsets.UTF_8).trimEnd('\u0000')
                    StereoPhotoMetadata.fromXmpPacket(xml)?.let { xmpMeta = it }
                }
            } else if (marker == 0xE2 && mpf == null && startsWith(bytes, payloadStart, payloadLen, MPF_HEADER)) {
                mpf = parseMpfSegment(bytes, payloadStart + MPF_HEADER.size, payloadEnd, totalFileLen)
            }

            pos = payloadEnd
        }

        val resolvedMpf = mpf ?: return null
        val metadata = xmpMeta ?: StereoPhotoMetadata(
            source = StereoPhotoSource.PICO_SYSTEM,
            captureMode = StereoCaptureMode.SCENE,
            defaultConvergence = ConvergencePreset.RAW_INFINITY,
            width = 0,
            height = 0,
        )
        return ParsedHeader(
            metadata = metadata,
            primarySize = resolvedMpf.primarySize,
            rightOffset = resolvedMpf.rightOffset,
            rightSize = resolvedMpf.rightSize,
        )
    }

    private fun parseMpfSegment(
        bytes: ByteArray,
        mpEndianOffset: Int,
        payloadEnd: Int,
        totalFileLen: Long,
    ): ParsedMpf? {
        if (mpEndianOffset + 8 > payloadEnd) return null
        val bigEndian = when {
            startsWith(bytes, mpEndianOffset, payloadEnd - mpEndianOffset, MPF_ENDIAN_BE) -> true
            startsWith(bytes, mpEndianOffset, payloadEnd - mpEndianOffset, MPF_ENDIAN_LE) -> false
            else -> return null
        }

        val firstIfdRel = readU32Long(bytes, mpEndianOffset + 4, bigEndian)
        if (firstIfdRel < 8L) return null
        val ifdPosLong = mpEndianOffset.toLong() + firstIfdRel
        if (ifdPosLong + 2L > payloadEnd.toLong()) return null
        val ifdPos = ifdPosLong.toInt()

        val entryCount = readU16(bytes, ifdPos, bigEndian)
        val entriesStart = ifdPos + 2
        if (entriesStart.toLong() + entryCount.toLong() * 12L > payloadEnd.toLong()) return null

        var numberOfImages: Long = -1L
        var mpEntryOffsetRel: Long = -1L
        var mpEntryByteCount: Long = 0L

        for (i in 0 until entryCount) {
            val ePos = entriesStart + i * 12
            val tag = readU16(bytes, ePos, bigEndian)
            val count = readU32Long(bytes, ePos + 4, bigEndian)
            when (tag) {
                TAG_NUMBER_OF_IMAGES -> {
                    numberOfImages = readU32Long(bytes, ePos + 8, bigEndian)
                }
                TAG_MP_ENTRY -> {
                    mpEntryByteCount = count
                    mpEntryOffsetRel = readU32Long(bytes, ePos + 8, bigEndian)
                }
            }
        }

        if (numberOfImages < 2L || mpEntryOffsetRel < 8L || mpEntryByteCount < 32L) return null
        val mpEntryStartLong = mpEndianOffset.toLong() + mpEntryOffsetRel
        if (mpEntryStartLong + 32L > payloadEnd.toLong()) return null
        val mpEntryStart = mpEntryStartLong.toInt()

        val entry0Size = readU32Long(bytes, mpEntryStart + 4, bigEndian)
        val entry1Size = readU32Long(bytes, mpEntryStart + 16 + 4, bigEndian)
        val entry1RelOffset = readU32Long(bytes, mpEntryStart + 16 + 8, bigEndian)

        val rightOffsetLong = mpEndianOffset.toLong() + entry1RelOffset
        if (rightOffsetLong < 4L || entry1Size < 4L) return null
        if (rightOffsetLong + entry1Size > totalFileLen) return null
        if (rightOffsetLong > Int.MAX_VALUE || entry1Size > Int.MAX_VALUE) return null

        if (entry0Size < 4L || entry0Size > rightOffsetLong) return null

        return ParsedMpf(
            primarySize = entry0Size.toInt(),
            rightOffset = rightOffsetLong.toInt(),
            rightSize = entry1Size.toInt(),
        )
    }

    private fun writeMpfApp2Segment(
        out: ByteArrayOutputStream,
        primarySize: Int,
        rightSize: Int,
        rightRelativeOffset: Int,
    ) {
        out.write(0xFF)
        out.write(0xE2)
        writeU16BE(out, APP2_MPF_SEGMENT_LEN)
        out.write(MPF_HEADER)
        // MP Endian (Big-Endian) + Offset to First IFD (8)
        out.write(MPF_ENDIAN_BE)
        writeU32BE(out, 8)
        // MP Index IFD: count = 3, strictly sorted by tag
        writeU16BE(out, 3)
        // 0xB000 MPFVersion: UNDEFINED(7), count=4, "0100"
        writeU16BE(out, TAG_MPF_VERSION)
        writeU16BE(out, TYPE_UNDEFINED)
        writeU32BE(out, 4)
        out.write('0'.code)
        out.write('1'.code)
        out.write('0'.code)
        out.write('0'.code)
        // 0xB001 NumberOfImages: LONG(4), count=1, value=2
        writeU16BE(out, TAG_NUMBER_OF_IMAGES)
        writeU16BE(out, TYPE_LONG)
        writeU32BE(out, 1)
        writeU32BE(out, 2)
        // 0xB002 MPEntry: UNDEFINED(7), count=32, offset=50 (8 + 2 + 3*12 + 4)
        writeU16BE(out, TAG_MP_ENTRY)
        writeU16BE(out, TYPE_UNDEFINED)
        writeU32BE(out, 32)
        writeU32BE(out, 50)
        // NextIFDOffset = 0
        writeU32BE(out, 0)
        // MPEntry[0]: Primary (Left)
        writeU32BE(out, ATTR_PRIMARY_IMAGE)
        writeU32BE(out, primarySize)
        writeU32BE(out, 0)
        writeU16BE(out, 0)
        writeU16BE(out, 0)
        // MPEntry[1]: Multi-View Disparity Image (Right)
        writeU32BE(out, ATTR_RIGHT_DISPARITY)
        writeU32BE(out, rightSize)
        writeU32BE(out, rightRelativeOffset)
        writeU16BE(out, 0)
        writeU16BE(out, 0)
    }

    private fun validateJpeg(bytes: ByteArray, label: String) {
        require(bytes.size >= 4) { "$label is not a valid JPEG (size=${bytes.size})" }
        require((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            "$label missing JPEG SOI (FF D8)"
        }
        require(
            (bytes[bytes.size - 2].toInt() and 0xFF) == 0xFF &&
                (bytes[bytes.size - 1].toInt() and 0xFF) == 0xD9
        ) {
            "$label missing JPEG trailing EOI (FF D9)"
        }
    }

    private fun isFuanXmpPayload(bytes: ByteArray, payloadStart: Int, payloadLen: Int): Boolean {
        if (!startsWith(bytes, payloadStart, payloadLen, XMP_HEADER)) return false
        val xmlStart = payloadStart + XMP_HEADER.size
        val xmlLen = payloadLen - XMP_HEADER.size
        if (xmlLen <= 0) return false
        val xml = String(bytes, xmlStart, xmlLen, Charsets.UTF_8)
        return xml.contains(StereoPhotoMetadata.FUAN_NAMESPACE)
    }

    private fun startsWith(bytes: ByteArray, offset: Int, available: Int, prefix: ByteArray): Boolean {
        if (available < prefix.size || offset + prefix.size > bytes.size) return false
        for (i in prefix.indices) {
            if (bytes[offset + i] != prefix[i]) return false
        }
        return true
    }

    private fun readU16BE(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)

    private fun readU16(data: ByteArray, off: Int, bigEndian: Boolean): Int =
        if (bigEndian) {
            ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)
        } else {
            (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)
        }

    private fun readU32Long(data: ByteArray, off: Int, bigEndian: Boolean): Long =
        if (bigEndian) {
            ((data[off].toLong() and 0xFFL) shl 24) or
                ((data[off + 1].toLong() and 0xFFL) shl 16) or
                ((data[off + 2].toLong() and 0xFFL) shl 8) or
                (data[off + 3].toLong() and 0xFFL)
        } else {
            (data[off].toLong() and 0xFFL) or
                ((data[off + 1].toLong() and 0xFFL) shl 8) or
                ((data[off + 2].toLong() and 0xFFL) shl 16) or
                ((data[off + 3].toLong() and 0xFFL) shl 24)
        }

    private fun writeU16BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU32BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
