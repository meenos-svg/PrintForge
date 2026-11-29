package com.example

import com.example.model.BooleanMode
import com.example.model.PartGeometry
import com.example.model.ScenePart
import com.example.services.GeometryEngine
import com.example.services.StlExporter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun csgHoleSubtractionReducesVolumeAndExportsValidBinaryStl() {
        val solidCube = ScenePart(
            name = "Solid Block",
            geometry = PartGeometry.PrimitiveBox(widthMm = 40f, depthMm = 40f, heightMm = 20f),
            mode = BooleanMode.SOLID
        )
        val centerHole = ScenePart(
            name = "Center Bore",
            geometry = PartGeometry.PrimitiveCylinder(diameterMm = 16f, heightMm = 30f),
            mode = BooleanMode.HOLE,
            offsetZ = -5f
        )

        val plainMesh = GeometryEngine.buildSceneMesh(listOf(solidCube))
        val csgMesh = GeometryEngine.buildSceneMesh(listOf(solidCube, centerHole))

        assertTrue("CSG flag should be true when hole overlaps solid", csgMesh.csgApplied)
        assertTrue("Plain cube should be watertight manifold", plainMesh.manifold.isWatertight)
        assertTrue(
            "CSG subtracted volume (${csgMesh.solidVolumeCm3}) should be smaller than solid (${plainMesh.solidVolumeCm3})",
            csgMesh.solidVolumeCm3 < plainMesh.solidVolumeCm3 - 2.0
        )

        val stl = StlExporter.generateValidatedBinaryStl(csgMesh, "TestBlock")
        val expectedBytes = 84 + csgMesh.triangles.count { !it.isHole } * 50
        assertEquals(expectedBytes, stl.bytes.size)
        val triCount = ByteBuffer.wrap(stl.bytes, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(csgMesh.triangles.count { !it.isHole }, triCount)
    }

    @Test
    fun lBracketScrewHolesApplyCsg() {
        val bracketNoHoles = ScenePart(
            name = "Plain Bracket",
            geometry = PartGeometry.LBracket(screwHoleDiameterMm = 0f),
            mode = BooleanMode.SOLID
        )
        val bracketWithHoles = ScenePart(
            name = "Drilled Bracket",
            geometry = PartGeometry.LBracket(screwHoleDiameterMm = 6f),
            mode = BooleanMode.SOLID
        )

        val plainMesh = GeometryEngine.buildSceneMesh(listOf(bracketNoHoles))
        val drilledMesh = GeometryEngine.buildSceneMesh(listOf(bracketWithHoles))

        assertTrue("L-Bracket screw holes should apply CSG", drilledMesh.csgApplied)
        assertTrue(
            "Drilled bracket volume should be lower than plain bracket",
            drilledMesh.solidVolumeCm3 < plainMesh.solidVolumeCm3
        )
    }
}
