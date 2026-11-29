package com.example

import com.example.model.BooleanMode
import com.example.model.PartGeometry
import com.example.model.PartTilt
import com.example.model.ScenePart
import com.example.services.GeometryEngine
import com.example.services.StlExporter
import com.example.services.StlImportException
import com.example.services.StlImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ImportAndShapesTest {

    private fun solid(g: PartGeometry, tilt: PartTilt = PartTilt.UPRIGHT, z: Float = 0f) =
        ScenePart(name = "s", geometry = g, mode = BooleanMode.SOLID, tilt = tilt, offsetZ = z)

    private fun hole(g: PartGeometry, tilt: PartTilt = PartTilt.UPRIGHT, z: Float = 0f) =
        ScenePart(name = "h", geometry = g, mode = BooleanMode.HOLE, tilt = tilt, offsetZ = z)

    /** 12-triangle cube from (0,0,0) to (s,s,s) as binary STL, optionally inside-out. */
    private fun cubeStl(s: Float, insideOut: Boolean = false, offset: Float = 50f): ByteArray {
        val v = listOf(
            floatArrayOf(0f, 0f, 0f), floatArrayOf(s, 0f, 0f), floatArrayOf(s, s, 0f), floatArrayOf(0f, s, 0f),
            floatArrayOf(0f, 0f, s), floatArrayOf(s, 0f, s), floatArrayOf(s, s, s), floatArrayOf(0f, s, s)
        )
        val quads = listOf(listOf(0, 3, 2, 1), listOf(4, 5, 6, 7), listOf(0, 1, 5, 4), listOf(1, 2, 6, 5), listOf(2, 3, 7, 6), listOf(3, 0, 4, 7))
        val tris = quads.flatMap { (a, b, c, d) -> listOf(listOf(a, b, c), listOf(a, c, d)) }
            .map { if (insideOut) it.reversed() else it }
        val buf = ByteBuffer.allocate(84 + tris.size * 50).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(ByteArray(80)); buf.putInt(tris.size)
        for (t in tris) {
            repeat(3) { buf.putFloat(0f) }
            for (i in t) { buf.putFloat(v[i][0] + offset); buf.putFloat(v[i][1] + offset); buf.putFloat(v[i][2] + offset) }
            buf.putShort(0)
        }
        return buf.array()
    }

    @Test
    fun binaryStlIsCentredGroundedAndSlicesToRightVolume() {
        val mesh = StlImporter.parse(cubeStl(20f))
        assertEquals(12, mesh.triangleCount)
        assertEquals(20f, mesh.sizeZ, 1e-3f)
        val built = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.ImportedMesh("cube.stl", mesh))))
        assertEquals(8.0, built.solidVolumeCm3, 0.01)
        assertEquals(0f, built.bounds.minZ, 1e-3f)
        assertEquals(-10f, built.bounds.minX, 1e-3f)
        assertTrue(built.manifold.isWatertight)
    }

    @Test
    fun insideOutStlIsFlipped() {
        val mesh = StlImporter.parse(cubeStl(10f, insideOut = true))
        val built = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.ImportedMesh("bad.stl", mesh))))
        assertEquals(1.0, built.solidVolumeCm3, 0.01)
    }

    @Test
    fun asciiStlParses() {
        val ascii = """
            solid tri
              facet normal 0 0 1
                outer loop
                  vertex 0 0 0
                  vertex 10 0 0
                  vertex 0 10 0
                endloop
              endfacet
            endsolid tri
        """.trimIndent()
        val mesh = StlImporter.parse(ascii.toByteArray())
        assertEquals(1, mesh.triangleCount)
        assertEquals(10f, mesh.sizeX, 1e-4f)
    }

    @Test
    fun ourOwnExportRoundTrips() {
        val original = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.ProjectBox())))
        val stl = StlExporter.generateValidatedBinaryStl(original).bytes
        val reimported = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.ImportedMesh("box.stl", StlImporter.parse(stl)))))
        assertEquals(original.solidVolumeCm3, reimported.solidVolumeCm3, 0.05)
    }

    @Test
    fun garbageIsRejectedWithAMessage() {
        try {
            StlImporter.parse("hello this is not a model at all".toByteArray())
            fail()
        } catch (e: StlImportException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun scalingAnImportScalesTheVolume() {
        val mesh = StlImporter.parse(cubeStl(10f))
        val built = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.ImportedMesh("c.stl", mesh, scalePercent = 200f))))
        assertEquals(8.0, built.solidVolumeCm3, 0.01)
    }

    @Test
    fun sphereAndConeAreWatertightWithSensibleVolumes() {
        val sphere = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.PrimitiveSphere(30f))))
        assertTrue(sphere.manifold.summary, sphere.manifold.isWatertight)
        assertEquals(4.0 / 3.0 * Math.PI * 15 * 15 * 15 / 1000.0, sphere.solidVolumeCm3, 1.0)
        assertEquals(0f, sphere.bounds.minZ, 1e-3f)

        val cone = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.PrimitiveCone(40f, 0f, 30f))))
        assertTrue(cone.manifold.summary, cone.manifold.isWatertight)
        assertEquals(Math.PI * 20 * 20 * 30 / 3.0 / 1000.0, cone.solidVolumeCm3, 0.6)

        val frustum = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.PrimitiveCone(40f, 20f, 30f))))
        assertTrue(frustum.manifold.isWatertight)
    }

    @Test
    fun sidewaysCylinderHoleBoresHorizontallyThroughABlock() {
        val block = solid(PartGeometry.PrimitiveBox(40f, 40f, 20f))
        // 8 mm cylinder, 60 mm long, laid along Y and raised so its axis is at z = 10.
        val bore = hole(PartGeometry.PrimitiveCylinder(8f, 60f), tilt = PartTilt.SIDEWAYS_X, z = 6f)
        val plain = GeometryEngine.buildSceneMesh(listOf(block)).solidVolumeCm3
        val drilled = GeometryEngine.buildSceneMesh(listOf(block, bore))
        val removed = plain - drilled.solidVolumeCm3
        // π·4²·40 ≈ 2.0 cm³ (a bit less for the faceted cylinder).
        assertTrue("removed=$removed", removed in 1.7..2.1)
        assertTrue(drilled.manifold.isWatertight)
        assertEquals(0f, drilled.bounds.minZ, 1e-3f) // bore didn't cut the bottom
    }

    @Test
    fun sidewaysPartSitsOnTheBedCentred() {
        val m = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.PrimitiveCylinder(20f, 80f), tilt = PartTilt.SIDEWAYS_Y)))
        assertEquals(0f, m.bounds.minZ, 1e-3f)
        assertEquals(20f, m.bounds.maxZ, 0.2f)
        assertEquals(-40f, m.bounds.minX, 0.2f)
        assertEquals(40f, m.bounds.maxX, 0.2f)
    }

    @Test
    fun hugeImportSkipsCsgWithAWarningAndGetsALighterPreview() {
        // A finely faceted sphere export (~40k triangles) with a hole through it.
        val dense = GeometryEngine.buildSceneMesh(listOf(solid(PartGeometry.PrimitiveSphere(60f))))
        val stl = StlExporter.generateValidatedBinaryStl(dense).bytes
        val big = StlImporter.parse(stl)
        // Tile it to push past the CSG limit.
        val tiled = FloatArray(big.vertices.size * 40)
        for (k in 0 until 40) System.arraycopy(big.vertices, 0, tiled, k * big.vertices.size, big.vertices.size)
        val heavy = com.example.model.MeshData(tiled, big.sizeX, big.sizeY, big.sizeZ)
        val built = GeometryEngine.buildSceneMesh(
            listOf(solid(PartGeometry.ImportedMesh("big.stl", heavy)), hole(PartGeometry.PrimitiveCylinder(10f, 100f)))
        )
        assertTrue(built.warnings.any { it.contains("too many") })
        assertTrue(built.previewTriangles.size < built.triangles.size)
    }
}
