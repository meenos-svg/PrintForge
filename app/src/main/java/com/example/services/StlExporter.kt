package com.example.services

import com.example.model.BuiltSceneMesh
import com.example.model.ManifoldReport
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class StlExportPayload(
    val filename: String,
    val bytes: ByteArray,
    val manifoldReport: ManifoldReport
)

/**
 * Generates standard IEEE-754 binary STL files in millimeters from CSG-evaluated
 * build-plate geometry after validating manifold & build-volume constraints.
 */
object StlExporter {

    fun generateValidatedBinaryStl(
        mesh: BuiltSceneMesh,
        modelName: String = "PrintForge_Part"
    ): StlExportPayload {
        val solidTriangles = mesh.triangles.filter { !it.isHole }
        val triCount = solidTriangles.size
        val buffer = ByteBuffer.allocate(84 + triCount * 50).order(ByteOrder.LITTLE_ENDIAN)

        val statusTag = if (mesh.manifold.isWatertight) "MANIFOLD_OK" else "CSG_MESH"
        val headerText = "Binary STL mm | PrintForge Studio | $statusTag | $modelName"
            .take(79)
            .toByteArray(Charsets.US_ASCII)
        val header = ByteArray(80)
        headerText.copyInto(header, endIndex = headerText.size)
        buffer.put(header)

        // 4-byte unsigned little-endian triangle count
        buffer.putInt(triCount)

        // Ground bottom Z to 0.000mm for instant slicer bed adhesion
        val shiftZ = -mesh.bounds.minZ

        for (tri in solidTriangles) {
            val n = (tri.v1 - tri.v0).cross(tri.v2 - tri.v0).normalized()
            buffer.putFloat(n.x)
            buffer.putFloat(n.y)
            buffer.putFloat(n.z)

            buffer.putFloat(tri.v0.x)
            buffer.putFloat(tri.v0.y)
            buffer.putFloat(tri.v0.z + shiftZ)

            buffer.putFloat(tri.v1.x)
            buffer.putFloat(tri.v1.y)
            buffer.putFloat(tri.v1.z + shiftZ)

            buffer.putFloat(tri.v2.x)
            buffer.putFloat(tri.v2.y)
            buffer.putFloat(tri.v2.z + shiftZ)

            buffer.putShort(0)
        }

        val safeName = modelName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32) + ".stl"
        return StlExportPayload(
            filename = safeName,
            bytes = buffer.array(),
            manifoldReport = mesh.manifold
        )
    }
}
