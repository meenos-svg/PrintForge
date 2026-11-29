package com.example.services

import com.example.model.MeshData
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** Problem with a file the user picked (not an app bug). */
class StlImportException(message: String) : Exception(message)

/**
 * Reads binary and ASCII STL files (e.g. downloads from Printables or Thingiverse) into a
 * [MeshData] that is centred on X/Y and sits on Z = 0. STL has no units; millimetres are assumed.
 */
object StlImporter {

    /** Phones run out of memory and time well before this; most printable models are far smaller. */
    const val MAX_TRIANGLES = 1_500_000

    fun parse(bytes: ByteArray): MeshData {
        if (bytes.size < 15) throw StlImportException("That file is empty or not an STL.")
        val raw = if (looksBinary(bytes)) parseBinary(bytes) else parseAscii(bytes)
        if (raw.isEmpty()) throw StlImportException("No triangles found in that file.")
        return normalise(raw)
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        if (bytes.size < 84) return false
        val count = ByteBuffer.wrap(bytes, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        // Exact size match is the reliable test; some exporters write "solid" into binary headers.
        if (84L + count * 50L == bytes.size.toLong()) return true
        val head = String(bytes, 0, min(bytes.size, 512), Charsets.US_ASCII).trimStart()
        return !(head.startsWith("solid") && head.contains("facet"))
    }

    private fun parseBinary(bytes: ByteArray): FloatArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val declared = buf.getInt(80).toLong() and 0xFFFFFFFFL
        val available = (bytes.size - 84) / 50L
        val count = min(declared, available)
        if (count <= 0) throw StlImportException("That STL has no triangles.")
        if (count > MAX_TRIANGLES) throw tooBig(count)
        val out = FloatArray((count * 9).toInt())
        var o = 0
        for (i in 0 until count.toInt()) {
            val base = 84 + i * 50 + 12 // skip the stored normal; winding is used instead
            for (k in 0 until 9) out[o++] = buf.getFloat(base + k * 4)
        }
        return out
    }

    private fun parseAscii(bytes: ByteArray): FloatArray {
        val text = String(bytes, Charsets.UTF_8)
        val values = ArrayList<Float>(1024)
        var idx = 0
        while (true) {
            val v = text.indexOf("vertex", idx)
            if (v < 0) break
            var p = v + 6
            repeat(3) {
                while (p < text.length && text[p].isWhitespace()) p++
                val start = p
                while (p < text.length && !text[p].isWhitespace()) p++
                values.add(
                    text.substring(start, p).toFloatOrNull()
                        ?: throw StlImportException("Couldn't read a vertex number in that STL.")
                )
            }
            idx = p
            if (values.size / 9 > MAX_TRIANGLES) throw tooBig(values.size / 9L)
        }
        if (values.size % 9 != 0) throw StlImportException("That STL is cut off or damaged.")
        return values.toFloatArray()
    }

    private fun tooBig(count: Long) =
        StlImportException("That model has $count triangles; the limit on a phone is $MAX_TRIANGLES. Try a lower-detail export.")

    /** Drops broken/degenerate triangles, fixes inside-out files, centres X/Y and grounds Z. */
    private fun normalise(v: FloatArray): MeshData {
        val kept = FloatArray(v.size)
        var n = 0
        var signedVolume = 0.0
        for (t in 0 until v.size / 9) {
            val o = t * 9
            var finite = true
            for (k in 0 until 9) if (!v[o + k].isFinite()) finite = false
            if (!finite) continue
            val ux = v[o + 3] - v[o]; val uy = v[o + 4] - v[o + 1]; val uz = v[o + 5] - v[o + 2]
            val wx = v[o + 6] - v[o]; val wy = v[o + 7] - v[o + 1]; val wz = v[o + 8] - v[o + 2]
            val cx = uy * wz - uz * wy; val cy = uz * wx - ux * wz; val cz = ux * wy - uy * wx
            if (cx * cx + cy * cy + cz * cz < 1e-14f) continue
            signedVolume += (v[o] * (v[o + 4] * v[o + 8] - v[o + 5] * v[o + 7]) -
                v[o + 1] * (v[o + 3] * v[o + 8] - v[o + 5] * v[o + 6]) +
                v[o + 2] * (v[o + 3] * v[o + 7] - v[o + 4] * v[o + 6])).toDouble()
            System.arraycopy(v, o, kept, n, 9)
            n += 9
        }
        if (n == 0) throw StlImportException("Every triangle in that file was broken or zero-size.")
        val out = kept.copyOf(n)

        // Inside-out files (negative volume) would slice as empty: flip every triangle.
        if (signedVolume < 0) {
            for (o in 0 until n step 9) {
                for (k in 0 until 3) {
                    val tmp = out[o + 3 + k]; out[o + 3 + k] = out[o + 6 + k]; out[o + 6 + k] = tmp
                }
            }
        }

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (o in 0 until n step 3) {
            minX = min(minX, out[o]); maxX = max(maxX, out[o])
            minY = min(minY, out[o + 1]); maxY = max(maxY, out[o + 1])
            minZ = min(minZ, out[o + 2]); maxZ = max(maxZ, out[o + 2])
        }
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        for (o in 0 until n step 3) {
            out[o] -= cx
            out[o + 1] -= cy
            out[o + 2] -= minZ
        }
        return MeshData(out, maxX - minX, maxY - minY, maxZ - minZ)
    }
}
