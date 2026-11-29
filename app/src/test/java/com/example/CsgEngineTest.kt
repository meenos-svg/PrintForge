package com.example

import com.example.model.BooleanMode
import com.example.model.PartGeometry
import com.example.model.ScenePart
import com.example.model.Vec3
import com.example.services.CsgEngine
import com.example.services.CsgEngine.RawTriangle
import com.example.services.CsgEngine.TaggedTriangle
import com.example.services.GeometryEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsgEngineTest {

    private fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float): List<RawTriangle> {
        val v = listOf(
            Vec3(x0, y0, z0), Vec3(x1, y0, z0), Vec3(x1, y1, z0), Vec3(x0, y1, z0),
            Vec3(x0, y0, z1), Vec3(x1, y0, z1), Vec3(x1, y1, z1), Vec3(x0, y1, z1)
        )
        val quads = listOf(
            listOf(0, 3, 2, 1), listOf(4, 5, 6, 7), listOf(0, 1, 5, 4),
            listOf(1, 2, 6, 5), listOf(2, 3, 7, 6), listOf(3, 0, 4, 7)
        )
        return quads.flatMap { (a, b, c, d) ->
            listOf(RawTriangle(v[a], v[b], v[c]), RawTriangle(v[a], v[c], v[d]))
        }
    }

    private fun volumeMm3(tris: List<RawTriangle>): Double =
        tris.sumOf { it.v0.dot(it.v1.cross(it.v2)).toDouble() } / 6.0

    @Test
    fun unionOfOverlappingBoxesIsWatertightAndNotDoubleCounted() {
        val a = box(0f, 0f, 0f, 20f, 20f, 10f).map { TaggedTriangle(it, 0) }
        val b = box(10f, 10f, 0f, 30f, 30f, 10f).map { TaggedTriangle(it, 1) }
        val merged = CsgEngine.union(a, b)
        val raw = merged.map { it.tri }

        assertEquals(7000.0, volumeMm3(raw), 0.5)
        assertTrue(CsgEngine.validateManifold(raw).isWatertight)
        assertEquals(setOf(0, 1), merged.map { it.tag }.toSet())
    }

    @Test
    fun subtractCutsThroughHole() {
        val result = CsgEngine.subtract(box(0f, 0f, 0f, 20f, 20f, 10f), box(5f, 5f, -1f, 15f, 15f, 11f))
        assertEquals(3000.0, volumeMm3(result), 0.5)
        assertTrue(CsgEngine.validateManifold(result).isWatertight)
    }

    @Test
    fun everyParametricGeneratorIsWatertight() {
        val geometries = listOf(
            PartGeometry.LBracket(),
            PartGeometry.ProjectBox(),
            PartGeometry.PipeAdapter(),
            PartGeometry.SpacerShim(),
            PartGeometry.PrimitiveBox(20f, 20f, 20f),
            PartGeometry.PrimitiveCylinder(20f, 20f),
            PartGeometry.PrimitiveHex(20f, 20f)
        )
        for (g in geometries) {
            val mesh = GeometryEngine.buildSceneMesh(
                listOf(ScenePart(name = "p", geometry = g, mode = BooleanMode.SOLID, tintHex = 0xFFFF6B2B))
            )
            assertTrue("$g -> ${mesh.manifold.summary}", mesh.manifold.isWatertight)
        }
    }

    @Test
    fun lBracketScrewHolesRemoveOnlyTheBoreVolume() {
        fun vol(d: Float) = GeometryEngine.buildSceneMesh(
            listOf(
                ScenePart(
                    name = "lb",
                    geometry = PartGeometry.LBracket(screwHoleDiameterMm = d),
                    mode = BooleanMode.SOLID,
                    tintHex = 0xFFFF6B2B
                )
            )
        ).solidVolumeCm3
        val removed = vol(0f) - vol(5f)
        // Two 5 mm bores through 6 mm walls remove roughly 0.2 cm3, not most of the part.
        assertTrue("removed=$removed", removed in 0.1..0.4)
    }

    @Test
    fun overlappingSolidPartsMergeAndHoleCutsThem() {
        val parts = listOf(
            ScenePart(name = "a", geometry = PartGeometry.PrimitiveBox(40f, 40f, 10f), mode = BooleanMode.SOLID, tintHex = 0xFFFF6B2B),
            ScenePart(name = "b", geometry = PartGeometry.PrimitiveCylinder(20f, 30f), mode = BooleanMode.SOLID, offsetX = 15f, tintHex = 0xFF38BDF8),
            ScenePart(name = "h", geometry = PartGeometry.PrimitiveCylinder(6f, 50f), mode = BooleanMode.HOLE, offsetX = -10f, tintHex = 0xFFF43F5E)
        )
        val mesh = GeometryEngine.buildSceneMesh(parts)
        assertTrue(mesh.manifold.summary, mesh.manifold.isWatertight)
    }
}
