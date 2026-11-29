package com.example.slicer

import com.example.model.BUILD_PLATE_MM
import com.example.model.BuiltSceneMesh
import com.example.model.LayerPreviewData
import com.example.model.MAX_BED_TEMP_C
import com.example.model.MAX_NOZZLE_TEMP_C
import com.example.model.SegmentKind
import com.example.model.SliceResult
import com.example.model.SliceSettings
import com.example.model.ToolpathSegment2D
import com.example.model.Triangle3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.BitSet
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

interface SlicerEngine {
    suspend fun slice(mesh: BuiltSceneMesh, settings: SliceSettings, jobName: String): SliceResult
}

/** Thrown for problems the user can fix (part off the bed, nothing to print, ...). */
class SliceException(message: String) : Exception(message)

/**
 * Planar slicer for the Flashforge Adventurer 5M: 220 × 220 × 220 mm bed with the origin at the
 * bed centre (X/Y −110..110, Z 0..220), Klipper firmware, direct-drive extruder, 1.75 mm filament.
 *
 * Per layer it produces real perimeters (inward polygon offsets), ±45° rectilinear infill that
 * becomes 100 % solid on top/bottom surfaces, optional build-plate supports under overhangs,
 * retraction on travel moves, and optional M25 pauses for colour swaps.
 */
class AdventurerSlicer : SlicerEngine {

    override suspend fun slice(mesh: BuiltSceneMesh, settings: SliceSettings, jobName: String): SliceResult =
        withContext(Dispatchers.Default) {
            val ctx = currentCoroutineContext()
            sliceBlocking(mesh, settings, jobName) { ctx.ensureActive() }
        }

    internal fun sliceBlocking(
        mesh: BuiltSceneMesh,
        settings: SliceSettings,
        jobName: String,
        checkCancelled: () -> Unit = {}
    ): SliceResult {
        val tris = mesh.triangles.filter { !it.isHole }
        if (tris.isEmpty()) throw SliceException("Add a solid part on the Design tab before slicing.")
        val b = mesh.bounds
        val half = BUILD_PLATE_MM / 2f
        if (b.minX < -half - 0.01f || b.maxX > half + 0.01f || b.minY < -half - 0.01f || b.maxY > half + 0.01f) {
            throw SliceException(
                String.format(
                    Locale.US,
                    "Part spans X %.1f..%.1f, Y %.1f..%.1f mm — it must fit within ±110 mm of the bed centre.",
                    b.minX, b.maxX, b.minY, b.maxY
                )
            )
        }
        val modelHeight = b.maxZ - b.minZ
        if (modelHeight > BUILD_PLATE_MM + 0.01f) {
            throw SliceException(String.format(Locale.US, "Part is %.1f mm tall; the build height is 220 mm.", modelHeight))
        }

        // ---- Machine & material parameters ----
        val nozzle = settings.nozzle
        val mat = settings.material
        val w = nozzle.lineWidthMm
        val h = settings.layerHeightMm.coerceIn(nozzle.minLayerMm, nozzle.maxLayerMm)
        val h0 = max(h, nozzle.diameterMm * 0.5f).coerceAtMost(nozzle.maxLayerMm)
        val nozzleTemp = settings.nozzleTempC.coerceIn(150, MAX_NOZZLE_TEMP_C)
        val bedTemp = settings.bedTempC.coerceIn(0, MAX_BED_TEMP_C)
        val walls = settings.wallCount.coerceIn(1, 6)
        val topLayers = max(3, ceil(0.8f / h - 1e-3f).toInt())
        val bottomLayers = max(3, ceil(0.6f / h - 1e-3f).toInt())
        val filamentArea = (PI * 0.875 * 0.875).toFloat()

        fun ePerMm(width: Float, height: Float): Float =
            ((width - height) * height + (PI.toFloat() * height * height / 4f)) / filamentArea

        fun capSpeed(speed: Float, width: Float, height: Float): Float =
            min(speed, mat.maxFlowMm3s / (width * height)).coerceAtLeast(5f)

        // ---- Layer table ----
        // Computed (not accumulated) so float drift never adds an empty extra layer on top.
        val extraLayers = max(0, ceil((modelHeight - h0) / h - 0.01f).toInt())
        val layerTops = List(1 + extraLayers) { k -> h0 + k * h }
        val layerCount = layerTops.size
        fun thickness(i: Int) = if (i == 0) h0 else h
        fun sliceZ(i: Int) = b.minZ + layerTops[i] - thickness(i) / 2f

        // Bucket triangles by the layers they span so each cut only visits relevant triangles.
        val buckets = Array(layerCount) { ArrayList<Triangle3D>() }
        for (t in tris) {
            val tMin = min(t.v0.z, min(t.v1.z, t.v2.z))
            val tMax = max(t.v0.z, max(t.v1.z, t.v2.z))
            if (tMax - tMin < 1e-6f) continue
            var i0 = ((tMin - b.minZ - h0) / h).toInt().coerceIn(0, layerCount - 1)
            while (i0 > 0 && sliceZ(i0) > tMin) i0--
            var i = i0
            while (i < layerCount && sliceZ(i) <= tMax) {
                if (sliceZ(i) >= tMin) buckets[i].add(t)
                i++
            }
        }

        val contours = ArrayList<List<Loop>>(layerCount)
        for (i in 0 until layerCount) {
            if (i % 16 == 0) checkCancelled()
            contours.add(Polygons.sliceAt(buckets[i], sliceZ(i)))
        }

        // ---- Occupancy grid for top/bottom surfaces and supports ----
        val grid = OccupancyGrid.around(b.minX, b.minY, b.maxX, b.maxY, 0.5f)
        val occCache = HashMap<Int, BitSet>()
        fun occ(i: Int): BitSet {
            if (i < 0 || i >= layerCount) return EMPTY
            return occCache.getOrPut(i) { grid.rasterize(contours[i]) }
        }

        val cellCount = grid.cols * grid.rows
        val needsSupport = BitSet(cellCount)
        val lowestLayer = IntArray(cellCount) { Int.MAX_VALUE }
        if (settings.supportsEnabled) {
            for (i in 0 until layerCount) {
                if (i % 16 == 0) checkCancelled()
                val bits = grid.rasterize(contours[i])
                var c = bits.nextSetBit(0)
                while (c >= 0) {
                    if (lowestLayer[c] == Int.MAX_VALUE) lowestLayer[c] = i
                    c = bits.nextSetBit(c + 1)
                }
            }
            // A cell needs support if it first appears above the bed and no neighbour rises to it
            // at 45° or steeper (i.e. it is a real overhang, not a slope that supports itself).
            val step = ceil(grid.cell / h).toInt().coerceAtLeast(1)
            for (cy in 0 until grid.rows) for (cx in 0 until grid.cols) {
                val idx = grid.index(cx, cy)
                val lo = lowestLayer[idx]
                if (lo == Int.MAX_VALUE || lo < 2) continue
                var supported = false
                loop@ for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = cx + dx; val ny = cy + dy
                    if (nx < 0 || ny < 0 || nx >= grid.cols || ny >= grid.rows) continue
                    val nlo = lowestLayer[grid.index(nx, ny)]
                    if (nlo != Int.MAX_VALUE && nlo <= lo - step) { supported = true; break@loop }
                }
                if (!supported) needsSupport.set(idx)
            }
        }

        // ---- G-code ----
        val gw = GcodeWriter(settings.retractLengthMm.coerceIn(0f, 3f), settings.retractSpeedMmS.coerceIn(10f, 80f))
        val pauseLayers = settings.pauseAtLayers.filter { it in 2..layerCount }.distinct().sorted()
        val fanValue = (mat.fanPercent * 255 / 100).coerceIn(0, 255)

        writeStartGcode(gw, nozzleTemp, bedTemp, b.minY, ePerMm(w * 1.6f, 0.3f))

        val previewStep = max(1, ceil(layerCount / MAX_PREVIEW_LAYERS.toDouble()).toInt())
        val previews = ArrayList<LayerPreviewData>()
        val infillEvery = if (settings.infillPercent <= 0) Int.MAX_VALUE
        else max(1, (100f / settings.infillPercent.coerceIn(1, 100)).roundToInt())

        for (i in 0 until layerCount) {
            if (i % 4 == 0) checkCancelled()
            val first = i == 0
            val lh = thickness(i)
            val zTop = layerTops[i]
            val loops = contours[i]

            // Support segments for this layer.
            val supportSegs = if (settings.supportsEnabled && !needsSupport.isEmpty) {
                buildSupport(grid, needsSupport, lowestLayer, occ(i), i)
            } else emptyList()
            if (loops.isEmpty() && supportSegs.isEmpty()) continue

            if (i + 1 in pauseLayers) {
                gw.comment("Pause before layer ${i + 1} for filament / colour change")
                gw.retract()
                gw.raw("M25")
            }

            gw.raw(";LAYER_CHANGE")
            gw.raw(String.format(Locale.US, ";Z:%.3f", zTop))
            gw.raw(String.format(Locale.US, ";HEIGHT:%.3f", lh))
            gw.raw(";LAYER:$i")
            gw.retract()
            gw.moveZ(zTop)
            if (i == 1 && fanValue > 0) gw.raw("M106 S$fanValue")

            val eWall = ePerMm(w, lh)
            val sOuter = capSpeed(if (first) mat.firstLayerSpeed else mat.outerWallSpeed, w, lh)
            val sInner = capSpeed(if (first) mat.firstLayerSpeed else mat.innerWallSpeed, w, lh)
            val sInfill = capSpeed(if (first) mat.firstLayerSpeed else mat.infillSpeed, w, lh)
            val sSolid = capSpeed(if (first) mat.firstLayerSpeed else mat.innerWallSpeed, w, lh)
            val sSupport = capSpeed(if (first) mat.firstLayerSpeed else mat.infillSpeed * 0.8f, w, lh)

            val preview = if (i % previewStep == 0 || i == layerCount - 1) ArrayList<ToolpathSegment2D>() else null

            // 1) Supports first so walls are not disturbed afterwards.
            if (supportSegs.isNotEmpty()) {
                gw.raw(";TYPE:Support")
                for (s in orderSegments(supportSegs, gw.x, gw.y)) {
                    gw.travel(s.x0, s.y0)
                    gw.extrude(s.x1, s.y1, eWall, sSupport)
                    preview?.add(ToolpathSegment2D(s.x0, s.y0, s.x1, s.y1, SegmentKind.SUPPORT))
                }
            }

            // 2) Islands: inner walls → outer wall → infill.
            val islands = groupIslands(loops)
            val sparseMask = if (loops.isNotEmpty()) sparseMaskFor(i, ::occ, topLayers, bottomLayers) else EMPTY
            for (island in orderIslands(islands, gw.x, gw.y)) {
                val wallLoops = ArrayList<Pair<Int, List<Loop>>>()
                var alive = true
                for (k in 0 until walls) {
                    val d = w / 2f + k * w
                    val outer = Polygons.offsetInward(island.outer, d)
                    if (outer == null) { alive = false; break }
                    wallLoops.add(k to listOf(outer) + island.holes.mapNotNull { Polygons.offsetInward(it, d) })
                }
                if (wallLoops.isEmpty()) {
                    // Feature thinner than one line: trace the contour itself once.
                    wallLoops.add(0 to listOf(island.outer))
                }
                for ((k, ls) in wallLoops.asReversed()) {
                    gw.raw(if (k == 0) ";TYPE:Outer wall" else ";TYPE:Inner wall")
                    val kind = if (k == 0) SegmentKind.OUTER_WALL else SegmentKind.INNER_WALL
                    val speed = if (k == 0) sOuter else sInner
                    for (l in ls) printLoop(gw, l, eWall, speed, kind, preview)
                }
                if (!alive) continue
                val infillOuter = Polygons.offsetInward(island.outer, walls * w - 0.15f * w) ?: continue
                // If a hole can't be offset, fall back to the raw hole so infill never floods it.
                val infillLoops = listOf(infillOuter) +
                    island.holes.map { Polygons.offsetInward(it, walls * w - 0.15f * w) ?: it }
                val angle = if (i % 2 == 0) 45f else -45f
                val pieces = buildInfill(infillLoops, w, angle, infillEvery, grid, sparseMask)
                if (pieces.isEmpty()) continue
                var lastType: SegmentKind? = null
                for ((s, kind) in orderInfill(pieces, gw.x, gw.y)) {
                    if (kind != lastType) {
                        gw.raw(if (kind == SegmentKind.SOLID_INFILL) ";TYPE:Solid infill" else ";TYPE:Sparse infill")
                        lastType = kind
                    }
                    gw.travel(s.x0, s.y0)
                    gw.extrude(s.x1, s.y1, eWall, if (kind == SegmentKind.SOLID_INFILL) sSolid else sInfill)
                    preview?.add(ToolpathSegment2D(s.x0, s.y0, s.x1, s.y1, kind))
                }
            }

            if (preview != null) {
                previews.add(LayerPreviewData(layerIndex = i, zHeightMm = zTop, segments = preview))
            }
            // Free bitmaps that can no longer be referenced (window is i-bottom .. i+top).
            occCache.keys.removeAll { it < i - bottomLayers - 1 }
        }

        writeEndGcode(gw, b.maxZ - b.minZ)

        // ---- Totals & header ----
        val estSeconds = (gw.printSeconds * 1.12 + 150.0).roundToInt() // accel overhead + heat-up
        val lengthM = gw.filamentMm / 1000.0
        val grams = gw.filamentMm * filamentArea / 1000.0 * mat.densityGcm3
        val summary = String.format(
            Locale.US, "%s • %s mm nozzle • %.2f mm layers • %d walls • %d%% infill%s",
            mat.label, nozzle.label, h, walls, settings.infillPercent, if (settings.supportsEnabled) " • supports" else ""
        )
        val header = buildString {
            append("; generated by PrintForge Studio (AdventurerSlicer)\n")
            append("; printer: Flashforge Adventurer 5M, 220x220x220, origin at bed centre\n")
            append("; job: ").append(jobName).append('\n')
            append("; settings: ").append(summary).append('\n')
            append(String.format(Locale.US, "; nozzle_temperature = %d\n; bed_temperature = %d\n", nozzleTemp, bedTemp))
            append(String.format(Locale.US, "; retraction = %.2f mm @ %.0f mm/s\n", settings.retractLengthMm, settings.retractSpeedMmS))
            if (pauseLayers.isNotEmpty()) append("; pause (M25) before layers: ").append(pauseLayers.joinToString()).append('\n')
            append("; total layers count = ").append(layerCount).append('\n')
            append(String.format(Locale.US, "; filament used [mm] = %.2f\n", gw.filamentMm))
            append(String.format(Locale.US, "; filament used [g] = %.2f\n", grams))
            append("; estimated printing time (normal mode) = ").append(formatHms(estSeconds)).append('\n')
            append('\n')
        }
        val gcode = header + gw.toString()
        val allLines = gcode.lines()
        val previewLines = if (allLines.size <= 40) allLines
        else allLines.take(28) + listOf("... (${allLines.size - 38} lines omitted) ...") + allLines.takeLast(10)

        return SliceResult(
            jobName = jobName,
            gcode = gcode,
            previewLines = previewLines,
            layerPreviews = previews,
            estimatedSeconds = estSeconds,
            filamentWeightGrams = grams,
            filamentLengthMeters = lengthM,
            layerCount = layerCount,
            totalLines = allLines.size,
            settingsSummary = summary,
            pauseLayers = pauseLayers
        )
    }

    // ---------------------------------------------------------------------------------------

    private class Island(val outer: Loop, val holes: List<Loop>)

    /** Pairs each hole (clockwise loop) with the smallest outer loop that contains it. */
    private fun groupIslands(loops: List<Loop>): List<Island> {
        val outers = loops.filter { Polygons.signedArea(it) > 0 }.sortedBy { Polygons.signedArea(it) }
        val holesByOuter = HashMap<Int, MutableList<Loop>>()
        for (hole in loops.filter { Polygons.signedArea(it) < 0 }) {
            val p = hole[0]
            val parent = outers.indexOfFirst { Polygons.contains(it, p.x, p.y) }
            if (parent >= 0) holesByOuter.getOrPut(parent) { ArrayList() }.add(hole)
        }
        return outers.mapIndexed { idx, o -> Island(o, holesByOuter[idx].orEmpty()) }
    }

    private fun orderIslands(islands: List<Island>, sx: Float, sy: Float): List<Island> {
        val left = islands.toMutableList()
        val out = ArrayList<Island>(islands.size)
        var cx = sx; var cy = sy
        while (left.isNotEmpty()) {
            val best = left.minBy { isl -> isl.outer.minOf { dist(it.x, it.y, cx, cy) } }
            left.remove(best)
            out.add(best)
            val p = best.outer[0]
            cx = p.x; cy = p.y
        }
        return out
    }

    /** Prints a closed loop starting at the vertex nearest the nozzle (simple nearest seam). */
    private fun printLoop(
        gw: GcodeWriter, loop: Loop, ePerMm: Float, speed: Float, kind: SegmentKind,
        preview: MutableList<ToolpathSegment2D>?
    ) {
        if (loop.size < 2) return
        var start = 0
        var best = Float.MAX_VALUE
        for (k in loop.indices) {
            val d = dist(loop[k].x, loop[k].y, gw.x, gw.y)
            if (d < best) { best = d; start = k }
        }
        val p0 = loop[start]
        gw.travel(p0.x, p0.y)
        var prev = p0
        for (step in 1..loop.size) {
            val p = loop[(start + step) % loop.size]
            gw.extrude(p.x, p.y, ePerMm, speed)
            preview?.add(ToolpathSegment2D(prev.x, prev.y, p.x, p.y, kind))
            prev = p
        }
    }

    /**
     * A cell is "sparse" only if it is solid in this layer and in enough layers above and below;
     * anything else is part of a top or bottom skin and gets 100 % infill.
     */
    private fun sparseMaskFor(i: Int, occ: (Int) -> BitSet, top: Int, bottom: Int): BitSet {
        val m = occ(i).clone() as BitSet
        for (k in 1..top) { m.and(occ(i + k)); if (m.isEmpty) return m }
        for (k in 1..bottom) { m.and(occ(i - k)); if (m.isEmpty) return m }
        return m
    }

    private fun buildInfill(
        loops: List<Loop>, w: Float, angle: Float, sparseEvery: Int, grid: OccupancyGrid, sparseMask: BitSet
    ): List<Pair<Seg, SegmentKind>> {
        val out = ArrayList<Pair<Seg, SegmentKind>>()
        val sample = grid.cell * 0.5f
        for ((k, row) in Polygons.scanlines(loops, w, angle)) {
            val keepSparse = sparseEvery != Int.MAX_VALUE && Math.floorMod(k, sparseEvery) == 0
            for (seg in row) {
                val len = seg.length
                if (len < 0.3f) continue
                // Classify sample points along the line, then emit runs of equal class.
                val n = max(1, ceil(len / sample).toInt())
                val solid = BooleanArray(n) { isSolid(grid, sparseMask, seg, (it + 0.5f) / n) }
                var runStart = 0
                for (sIdx in 1..n) {
                    if (sIdx < n && solid[sIdx] == solid[runStart]) continue
                    val runSolid = solid[runStart]
                    if (runSolid || keepSparse) {
                        val t0 = runStart.toFloat() / n
                        val t1 = sIdx.toFloat() / n
                        val piece = Seg(
                            seg.x0 + (seg.x1 - seg.x0) * t0, seg.y0 + (seg.y1 - seg.y0) * t0,
                            seg.x0 + (seg.x1 - seg.x0) * t1, seg.y0 + (seg.y1 - seg.y0) * t1
                        )
                        if (piece.length >= 0.4f) {
                            out.add(piece to if (runSolid) SegmentKind.SOLID_INFILL else SegmentKind.INFILL)
                        }
                    }
                    runStart = sIdx
                }
            }
        }
        return out
    }

    private fun isSolid(grid: OccupancyGrid, sparseMask: BitSet, seg: Seg, t: Float): Boolean {
        val x = seg.x0 + (seg.x1 - seg.x0) * t
        val y = seg.y0 + (seg.y1 - seg.y0) * t
        val c = grid.cellOf(x, y)
        return c < 0 || !sparseMask.get(c)
    }

    /** Nearest-neighbour ordering with segment flipping to keep travel moves short. */
    private fun orderInfill(pieces: List<Pair<Seg, SegmentKind>>, sx: Float, sy: Float): List<Pair<Seg, SegmentKind>> {
        val used = BooleanArray(pieces.size)
        val out = ArrayList<Pair<Seg, SegmentKind>>(pieces.size)
        var cx = sx; var cy = sy
        repeat(pieces.size) {
            var bi = -1; var bd = Float.MAX_VALUE; var flip = false
            for (j in pieces.indices) {
                if (used[j]) continue
                val s = pieces[j].first
                val d0 = (s.x0 - cx) * (s.x0 - cx) + (s.y0 - cy) * (s.y0 - cy)
                if (d0 < bd) { bd = d0; bi = j; flip = false }
                val d1 = (s.x1 - cx) * (s.x1 - cx) + (s.y1 - cy) * (s.y1 - cy)
                if (d1 < bd) { bd = d1; bi = j; flip = true }
            }
            used[bi] = true
            val (s, kind) = pieces[bi]
            val oriented = if (flip) s.reversed() else s
            out.add(oriented to kind)
            cx = oriented.x1; cy = oriented.y1
        }
        return out
    }

    private fun orderSegments(segs: List<Seg>, sx: Float, sy: Float): List<Seg> =
        orderInfill(segs.map { it to SegmentKind.SUPPORT }, sx, sy).map { it.first }

    /**
     * Build-plate supports: straight lines every 2 mm along X through cells that sit under an
     * overhang, leaving a one-layer Z gap and a one-cell XY gap to the part so they snap off.
     */
    private fun buildSupport(
        grid: OccupancyGrid, needs: BitSet, lowest: IntArray, occHere: BitSet, layer: Int
    ): List<Seg> {
        val out = ArrayList<Seg>()
        val stride = max(1, (2.0f / grid.cell).roundToInt())
        for (cy in 0 until grid.rows step stride) {
            var runStart = -1
            for (cx in 0..grid.cols) {
                val ok = cx < grid.cols && run {
                    val idx = grid.index(cx, cy)
                    needs.get(idx) && layer <= lowest[idx] - 2 && !nearOccupied(grid, occHere, cx, cy)
                }
                if (ok && runStart < 0) runStart = cx
                if (!ok && runStart >= 0) {
                    if (cx - runStart >= 2) {
                        val y = grid.cellCenterY(cy)
                        out.add(Seg(grid.minX + runStart * grid.cell, y, grid.minX + cx * grid.cell, y))
                    }
                    runStart = -1
                }
            }
        }
        return out
    }

    private fun nearOccupied(grid: OccupancyGrid, occ: BitSet, cx: Int, cy: Int): Boolean {
        for (dy in -1..1) for (dx in -1..1) {
            val nx = cx + dx; val ny = cy + dy
            if (nx < 0 || ny < 0 || nx >= grid.cols || ny >= grid.rows) continue
            if (occ.get(grid.index(nx, ny))) return true
        }
        return false
    }

    private fun writeStartGcode(gw: GcodeWriter, nozzle: Int, bed: Int, partMinY: Float, primeEPerMm: Float) {
        gw.comment("---- Start G-code: Flashforge Adventurer 5M ----")
        gw.raw("M140 S$bed ; bed to temperature")
        gw.raw("M104 S${min(nozzle, 150)} ; warm nozzle without oozing")
        gw.raw("G90")
        gw.raw("M83 ; relative extrusion")
        gw.raw("G28")
        gw.raw("M190 S$bed")
        gw.raw("M109 S$nozzle")
        gw.addSeconds(150.0)
        gw.setPosition(0f, 0f, 10f)
        // Prime along the front edge, or the back edge if the part reaches the front.
        val primeY = if (partMinY > -104f) -108f else 108f
        val stepY = if (primeY < 0) 0.6f else -0.6f
        gw.moveZ(5f)
        gw.travel(-100f, primeY)
        gw.moveZ(0.3f)
        gw.extrude(100f, primeY, primeEPerMm, 25f)
        gw.extrude(100f, primeY + stepY, primeEPerMm, 25f)
        gw.extrude(-100f, primeY + stepY, primeEPerMm, 25f)
        gw.retract()
        gw.moveZ(1.0f)
        gw.raw("M107")
        gw.comment("---- End of start G-code ----")
    }

    private fun writeEndGcode(gw: GcodeWriter, modelHeight: Float) {
        gw.comment("---- End G-code ----")
        gw.retract()
        gw.raw("M104 S0")
        gw.raw("M140 S0")
        gw.raw("M107")
        gw.moveZ(min(modelHeight + 10f, BUILD_PLATE_MM))
        gw.travel(0f, 100f)
        gw.raw("M84")
    }

    companion object {
        private val EMPTY = BitSet(0)
        const val MAX_PREVIEW_LAYERS = 150

        fun formatHms(totalSeconds: Int): String {
            val hh = totalSeconds / 3600
            val mm = (totalSeconds % 3600) / 60
            val ss = totalSeconds % 60
            return if (hh > 0) "${hh}h ${mm}m ${ss}s" else "${mm}m ${ss}s"
        }
    }
}
