package com.example

import com.example.model.BooleanMode
import com.example.model.MaterialPreset
import com.example.model.NozzleSize
import com.example.model.PartGeometry
import com.example.model.ScenePart
import com.example.model.SegmentKind
import com.example.model.SliceResult
import com.example.model.SliceSettings
import com.example.services.GeometryEngine
import com.example.slicer.AdventurerSlicer
import com.example.slicer.SliceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class SlicerTest {

    private val slicer = AdventurerSlicer()

    private fun part(g: PartGeometry, x: Float = 0f, z: Float = 0f, mode: BooleanMode = BooleanMode.SOLID) =
        ScenePart(name = "p", geometry = g, mode = mode, offsetX = x, offsetZ = z)

    private fun slice(parts: List<ScenePart>, settings: SliceSettings = SliceSettings()): SliceResult =
        slicer.sliceBlocking(GeometryEngine.buildSceneMesh(parts), settings, "test.gcode")

    private data class Move(val x: Float?, val y: Float?, val z: Float?, val e: Float?)

    private fun moves(gcode: String): List<Move> = gcode.lineSequence()
        .filter { it.startsWith("G0 ") || it.startsWith("G1 ") }
        .map { line ->
            fun v(c: Char) = Regex("$c(-?[0-9.]+)").find(line)?.groupValues?.get(1)?.toFloat()
            Move(v('X'), v('Y'), v('Z'), v('E'))
        }.toList()

    @Test
    fun everyLayerIsPrintedAndStaysOnTheCenterOriginBed() {
        val r = slice(listOf(part(PartGeometry.ProjectBox())))
        val layerTags = r.gcode.lineSequence().filter { it.startsWith(";LAYER:") }.map { it.substring(7).toInt() }.toList()
        assertEquals("no skipped layers", (0 until r.layerCount).toList(), layerTags)

        val m = moves(r.gcode)
        assertTrue(m.all { it.x == null || it.x in -110f..110f })
        assertTrue(m.all { it.y == null || it.y in -110f..110f })
        assertTrue("box is centred, so moves go negative", m.any { (it.x ?: 0f) < -40f })
        // Z only ever increases once printing starts.
        val zs = r.gcode.substringAfter(";LAYER:0").let { moves(it) }.mapNotNull { it.z }
        assertTrue(zs.zipWithNext().all { (a, b) -> b >= a - 1e-4f })
        assertTrue(r.filamentWeightGrams > 5.0)
    }

    @Test
    fun usesDirectDriveRetractionAndAd5mStartGcode() {
        val g = slice(listOf(part(PartGeometry.SpacerShim()))).gcode
        assertTrue(g.contains("G1 E-0.8 F2100")) // 0.8 mm @ 35 mm/s
        assertTrue(g.contains("M83"))
        assertTrue(g.contains("G28"))
        assertTrue(g.contains("M190 S60"))
        assertTrue(g.contains("M109 S210"))
        assertTrue(g.trimEnd().endsWith("M84"))
    }

    @Test
    fun insertsM25PauseBeforeRequestedLayersOnly() {
        val r = slice(listOf(part(PartGeometry.PrimitiveBox(20f, 20f, 10f))), SliceSettings(pauseAtLayers = listOf(1, 10, 9999)))
        assertEquals(listOf(10), r.pauseLayers)
        val lines = r.gcode.lines()
        val pauseIdx = lines.indexOf("M25")
        assertTrue(pauseIdx > 0)
        assertEquals(1, lines.count { it == "M25" })
        val nextLayer = lines.drop(pauseIdx).first { it.startsWith(";LAYER:") }
        assertEquals(";LAYER:9", nextLayer) // layer 10 (1-based) is index 9
    }

    @Test
    fun topAndBottomSurfacesAreSolidButTheMiddleIsSparse() {
        val r = slice(listOf(part(PartGeometry.PrimitiveBox(30f, 30f, 20f))), SliceSettings(infillPercent = 15))
        val first = r.layerPreviews.first()
        val last = r.layerPreviews.last()
        val middle = r.layerPreviews[r.layerPreviews.size / 2]
        assertTrue(first.segments.any { it.kind == SegmentKind.SOLID_INFILL })
        assertFalse(first.segments.any { it.kind == SegmentKind.INFILL })
        assertTrue(last.segments.any { it.kind == SegmentKind.SOLID_INFILL })
        assertTrue(middle.segments.any { it.kind == SegmentKind.INFILL })
        assertFalse(middle.segments.any { it.kind == SegmentKind.SOLID_INFILL })
        assertTrue(middle.segments.count { it.kind == SegmentKind.OUTER_WALL } >= 4)
        assertTrue(middle.segments.count { it.kind == SegmentKind.INNER_WALL } >= 4)
    }

    @Test
    fun supportsAppearOnlyUnderOverhangs() {
        val parts = listOf(
            part(PartGeometry.PrimitiveBox(10f, 10f, 20f)),
            part(PartGeometry.PrimitiveBox(40f, 10f, 5f), x = 15f, z = 20f)
        )
        val without = slice(parts)
        val with = slice(parts, SliceSettings(supportsEnabled = true))
        assertFalse(without.layerPreviews.any { l -> l.segments.any { it.kind == SegmentKind.SUPPORT } })
        val supportSegs = with.layerPreviews.flatMap { l -> l.segments.filter { it.kind == SegmentKind.SUPPORT } }
        assertTrue(supportSegs.isNotEmpty())
        // All support sits under the ledge (x ≈ 5..35), not under the column (x −5..5).
        assertTrue(supportSegs.all { minOf(it.x0, it.x1) > 5f })
    }

    @Test
    fun nozzleSizeChangesLineWidthAndClampsLayerHeight() {
        val box = listOf(part(PartGeometry.PrimitiveBox(20f, 20f, 4f)))
        val fine = slice(box, SliceSettings(nozzle = NozzleSize.N025, layerHeightMm = 0.5f))
        val coarse = slice(box, SliceSettings(nozzle = NozzleSize.N080, layerHeightMm = 0.05f))
        // 0.25 nozzle caps layers at 0.1875 mm; 0.8 nozzle floors them at 0.2 mm (first layer 0.4).
        assertTrue(fine.layerCount >= 21)
        assertTrue(coarse.layerCount in 18..20)
        fun outerWallX(r: SliceResult) = r.layerPreviews[1].segments.filter { it.kind == SegmentKind.OUTER_WALL }.maxOf { maxOf(it.x0, it.x1) }
        // Outer wall centreline sits half a line width inside the 10 mm edge.
        assertEquals(10f - 0.25f * 1.125f / 2f, outerWallX(fine), 0.02f)
        assertEquals(10f - 0.8f * 1.125f / 2f, outerWallX(coarse), 0.02f)
    }

    @Test
    fun materialPresetsAndTemperatureLimits() {
        val box = listOf(part(PartGeometry.PrimitiveBox(10f, 10f, 2f)))
        val abs = slice(box, SliceSettings(material = MaterialPreset.ABS, nozzleTempC = 400, bedTempC = 150)).gcode
        assertTrue(abs.contains("M109 S280"))
        assertTrue(abs.contains("M190 S100"))
        assertFalse("ABS runs with the fan off", abs.contains("M106"))
        val petg = slice(box, SliceSettings(material = MaterialPreset.PETG, nozzleTempC = 240, bedTempC = 75)).gcode
        assertTrue(petg.contains("M106 S102"))
    }

    @Test
    fun rejectsPartsOffTheBed() {
        try {
            slice(listOf(part(PartGeometry.PrimitiveBox(40f, 40f, 10f), x = 100f)))
            fail("expected SliceException")
        } catch (e: SliceException) {
            assertTrue(e.message!!.contains("110"))
        }
    }

    @Test
    fun extrusionMatchesPartVolumeRoughly() {
        // Solid 20 mm cube at 100 % infill: extruded plastic ≈ cube volume (8 cm³ ≈ 9.9 g of PLA).
        val r = slice(listOf(part(PartGeometry.PrimitiveBox(20f, 20f, 20f))), SliceSettings(infillPercent = 100))
        assertTrue("got ${r.filamentWeightGrams} g", abs(r.filamentWeightGrams - 9.9) < 2.0)
    }
}
