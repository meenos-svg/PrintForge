package com.example.services

import androidx.compose.ui.graphics.Color
import com.example.model.BUILD_PLATE_MM
import com.example.model.BooleanMode
import com.example.model.BoundingBox3D
import com.example.model.BuiltSceneMesh
import com.example.model.ManifoldReport
import com.example.model.PartGeometry
import com.example.model.PartTilt
import com.example.model.ScenePart
import com.example.model.Triangle3D
import com.example.model.Vec3
import com.example.services.CsgEngine.RawTriangle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Procedural 3D CAD mesh generator with real BSP-Tree CSG subtraction for
 * Hole primitives and L-Bracket screw bores, plus manifold validation in millimeters.
 */
object GeometryEngine {

    fun buildSceneMesh(parts: List<ScenePart>): BuiltSceneMesh {
        if (parts.isEmpty()) {
            return BuiltSceneMesh(
                triangles = emptyList(),
                holeGuideTriangles = emptyList(),
                bounds = BoundingBox3D(0f, 0f, 0f, 0f, 0f, 0f),
                solidVolumeCm3 = 0.0,
                triangleCount = 0,
                csgApplied = false,
                manifold = ManifoldReport(isWatertight = false, summary = "Empty build plate")
            )
        }

        // 1. Transform all explicit HOLE parts into world-space cutter meshes
        val holeParts = parts.filter { it.mode == BooleanMode.HOLE }
        val holeMeshes = ArrayList<Pair<ScenePart, List<RawTriangle>>>(holeParts.size)
        val holeGuideTris = ArrayList<Triangle3D>()

        val warnings = ArrayList<String>()
        for (holePart in holeParts) {
            val worldRaw = buildTransformedRaw(holePart)
            if (worldRaw.size > CSG_TRIANGLE_LIMIT) {
                warnings.add("'${holePart.name}' is too detailed to use as a hole (${worldRaw.size} triangles) and was skipped.")
            } else {
                holeMeshes.add(holePart to worldRaw)
            }
            val holeColor = Color(0xFFF43F5E)
            for (raw in worldRaw) {
                val n = (raw.v1 - raw.v0).cross(raw.v2 - raw.v0).normalized()
                holeGuideTris.add(
                    Triangle3D(
                        v0 = raw.v0,
                        v1 = raw.v1,
                        v2 = raw.v2,
                        normal = n,
                        partId = holePart.id,
                        isHole = true,
                        baseColor = holeColor
                    )
                )
            }
        }

        // 2. Generate SOLID parts, apply built-in screw hole CSG + user HOLE CSG subtraction
        val solidParts = parts.filter { it.mode == BooleanMode.SOLID }
        val finalTriangles = ArrayList<Triangle3D>(solidParts.size * 96)
        val allSolidRawForValidation = ArrayList<RawTriangle>(solidParts.size * 96)

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var totalSignedVolMm3 = 0.0
        var csgWasApplied = false

        val solidGroups = ArrayList<List<CsgEngine.TaggedTriangle>>()

        for ((partIndex, solidPart) in solidParts.withIndex()) {
            var currentTris = buildTransformedRaw(solidPart)

            // Very detailed imported models are kept as-is: BSP CSG on them would take far too
            // long (or run out of memory) on a phone.
            if (currentTris.size > CSG_TRIANGLE_LIMIT) {
                val hitsHole = holeMeshes.any { (_, h) -> CsgEngine.boundsOverlap(currentTris, h) }
                val hitsSolid = solidGroups.any { CsgEngine.boundsOverlap(it.map { t -> t.tri }, currentTris) }
                if (hitsHole || hitsSolid) {
                    warnings.add(
                        "'${solidPart.name}' has ${currentTris.size} triangles, too many to cut holes or merge on a phone; " +
                            "holes/overlaps on it are ignored."
                    )
                }
                solidGroups.add(currentTris.map { CsgEngine.TaggedTriangle(it, partIndex) })
                continue
            }

            // Built-in parametric screw bores for L-Bracket via real CSG subtraction
            if (solidPart.geometry is PartGeometry.LBracket && solidPart.geometry.screwHoleDiameterMm >= 2.0f) {
                val screwCutters = buildLBracketScrewCutters(solidPart)
                for (cutter in screwCutters) {
                    currentTris = CsgEngine.subtract(currentTris, cutter)
                    csgWasApplied = true
                }
            }

            // Subtract every overlapping user-created HOLE primitive via real BSP-Tree CSG
            for ((_, holeRaw) in holeMeshes) {
                if (CsgEngine.boundsOverlap(currentTris, holeRaw)) {
                    currentTris = CsgEngine.subtract(currentTris, holeRaw)
                    csgWasApplied = true
                }
            }

            // 3. Merge this part into any already-placed solids it overlaps (CSG union) so the
            //    final mesh has no internal faces where parts intersect.
            val tagged = currentTris.map { CsgEngine.TaggedTriangle(it, partIndex) }
            val (overlapping, separate) = solidGroups.partition {
                CsgEngine.boundsOverlap(it.map { t -> t.tri }, currentTris)
            }
            var merged = tagged
            for (group in overlapping) {
                merged = CsgEngine.union(group, merged)
                csgWasApplied = true
            }
            solidGroups.clear()
            solidGroups.addAll(separate)
            solidGroups.add(merged)
        }

        for (group in solidGroups) {
            var groupSignedVol = 0.0
            for ((raw, tag) in group) {
                val sourcePart = solidParts[tag]
                val n = (raw.v1 - raw.v0).cross(raw.v2 - raw.v0).normalized()
                finalTriangles.add(
                    Triangle3D(
                        v0 = raw.v0,
                        v1 = raw.v1,
                        v2 = raw.v2,
                        normal = n,
                        partId = sourcePart.id,
                        isHole = false,
                        baseColor = Color(sourcePart.tintHex)
                    )
                )
                allSolidRawForValidation.add(raw)

                minX = min(minX, min(raw.v0.x, min(raw.v1.x, raw.v2.x)))
                maxX = max(maxX, max(raw.v0.x, max(raw.v1.x, raw.v2.x)))
                minY = min(minY, min(raw.v0.y, min(raw.v1.y, raw.v2.y)))
                maxY = max(maxY, max(raw.v0.y, max(raw.v1.y, raw.v2.y)))
                minZ = min(minZ, min(raw.v0.z, min(raw.v1.z, raw.v2.z)))
                maxZ = max(maxZ, max(raw.v0.z, max(raw.v1.z, raw.v2.z)))

                groupSignedVol += signedTetraVolume(raw.v0, raw.v1, raw.v2)
            }
            // Volume per merged group, so overlapping parts are no longer double-counted
            totalSignedVolMm3 += abs(groupSignedVol)
        }

        val bounds = if (minX.isFinite()) {
            BoundingBox3D(minX, maxX, minY, maxY, minZ, maxZ)
        } else {
            BoundingBox3D(0f, 0f, 0f, 0f, 0f, 0f)
        }

        val manifoldReport = CsgEngine.validateManifold(allSolidRawForValidation, BUILD_PLATE_MM)

        return BuiltSceneMesh(
            triangles = finalTriangles,
            holeGuideTriangles = holeGuideTris,
            bounds = bounds,
            solidVolumeCm3 = (totalSignedVolMm3 / 1000.0).coerceAtLeast(if (finalTriangles.isEmpty()) 0.0 else 0.1),
            triangleCount = finalTriangles.size,
            csgApplied = csgWasApplied,
            manifold = manifoldReport,
            previewTriangles = if (finalTriangles.size > PREVIEW_TRIANGLE_LIMIT) decimateForPreview(finalTriangles) else finalTriangles,
            warnings = warnings
        )
    }

    /** Max triangles in one part for CSG (holes / merging). Above this the part is used as-is. */
    const val CSG_TRIANGLE_LIMIT = 12_000

    /** Above this many triangles the viewport draws a simplified copy. */
    const val PREVIEW_TRIANGLE_LIMIT = 15_000

    /**
     * Vertex-clustering simplification for display only: snaps vertices to a grid sized so the
     * result lands near [PREVIEW_TRIANGLE_LIMIT] triangles, then drops collapsed triangles.
     * The slicer and STL export always use the full-detail mesh.
     */
    internal fun decimateForPreview(tris: List<Triangle3D>): List<Triangle3D> {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (t in tris) for (v in arrayOf(t.v0, t.v1, t.v2)) {
            minX = min(minX, v.x); maxX = max(maxX, v.x)
            minY = min(minY, v.y); maxY = max(maxY, v.y)
            minZ = min(minZ, v.z); maxZ = max(maxZ, v.z)
        }
        val extent = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(1f)
        var cell = extent / 96f
        var out: List<Triangle3D> = tris
        repeat(4) {
            val snapped = HashMap<Long, Vec3>()
            fun snap(v: Vec3): Pair<Long, Vec3> {
                val ix = ((v.x - minX) / cell).toLong()
                val iy = ((v.y - minY) / cell).toLong()
                val iz = ((v.z - minZ) / cell).toLong()
                val key = (ix shl 42) or (iy shl 21) or iz
                return key to snapped.getOrPut(key) {
                    Vec3(minX + (ix + 0.5f) * cell, minY + (iy + 0.5f) * cell, minZ + (iz + 0.5f) * cell)
                }
            }
            val seen = HashSet<Triple<Long, Long, Long>>()
            val result = ArrayList<Triangle3D>()
            for (t in tris) {
                val (k0, a) = snap(t.v0); val (k1, b) = snap(t.v1); val (k2, c) = snap(t.v2)
                if (k0 == k1 || k1 == k2 || k0 == k2) continue
                val sorted = listOf(k0, k1, k2).sorted()
                if (!seen.add(Triple(sorted[0], sorted[1], sorted[2]))) continue
                result.add(t.copy(v0 = a, v1 = b, v2 = c))
            }
            out = result
            if (result.size <= PREVIEW_TRIANGLE_LIMIT * 1.3f) return out
            cell *= 1.5f
        }
        return out
    }

    private fun signedTetraVolume(v0: Vec3, v1: Vec3, v2: Vec3): Double {
        val v321 = v2.x.toDouble() * v1.y * v0.z
        val v231 = v1.x.toDouble() * v2.y * v0.z
        val v312 = v2.x.toDouble() * v0.y * v1.z
        val v132 = v0.x.toDouble() * v2.y * v1.z
        val v213 = v1.x.toDouble() * v0.y * v2.z
        val v123 = v0.x.toDouble() * v1.y * v2.z
        return (-v321 + v231 + v312 - v132 - v213 + v123) / 6.0
    }

    private fun buildTransformedRaw(part: ScenePart): List<RawTriangle> {
        val local = generateLocalTriangles(part.geometry)
        val place = Placement(part, local)
        return local.map { place.apply(it) }
    }

    /**
     * Local part space → world: optional sideways tilt (re-centred on X/Y and set back on the
     * bed), then the Z rotation and the X/Y/Z offsets. Built from the part body so extra local
     * meshes (e.g. the L-bracket screw cutters) move exactly with it.
     */
    private class Placement(part: ScenePart, body: List<RawTriangle>) {
        private val tilt = part.tilt
        private val cosR: Float
        private val sinR: Float
        private val ox = part.offsetX
        private val oy = part.offsetY
        private val oz = part.offsetZ
        private var sx = 0f
        private var sy = 0f
        private var sz = 0f

        init {
            val rad = (part.rotationZDeg * PI / 180.0).toFloat()
            cosR = cos(rad)
            sinR = sin(rad)
            if (tilt != PartTilt.UPRIGHT && body.isNotEmpty()) {
                var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                var minZ = Float.MAX_VALUE
                for (t in body) for (v in arrayOf(t.v0, t.v1, t.v2)) {
                    val p = tilted(v)
                    minX = min(minX, p.x); maxX = max(maxX, p.x)
                    minY = min(minY, p.y); maxY = max(maxY, p.y)
                    minZ = min(minZ, p.z)
                }
                sx = -(minX + maxX) / 2f
                sy = -(minY + maxY) / 2f
                sz = -minZ
            }
        }

        // 90° rotations (proper rotations, so triangle winding stays outward-facing).
        private fun tilted(v: Vec3): Vec3 = when (tilt) {
            PartTilt.UPRIGHT -> v
            PartTilt.SIDEWAYS_X -> Vec3(v.x, -v.z, v.y)
            PartTilt.SIDEWAYS_Y -> Vec3(v.z, v.y, -v.x)
        }

        fun apply(v: Vec3): Vec3 {
            val t = tilted(v)
            val x = t.x + sx
            val y = t.y + sy
            val rx = x * cosR - y * sinR
            val ry = x * sinR + y * cosR
            return Vec3(rx + ox, ry + oy, t.z + sz + oz)
        }

        fun apply(t: RawTriangle) = RawTriangle(apply(t.v0), apply(t.v1), apply(t.v2))
    }

    /**
     * Builds two precision cylindrical screw hole cutters (horizontal leg + vertical leg)
     * in world coordinates for L-Bracket CSG subtraction.
     */
    private fun buildLBracketScrewCutters(part: ScenePart): List<List<RawTriangle>> {
        val spec = part.geometry as PartGeometry.LBracket
        val t = spec.thicknessMm.coerceIn(2f, min(spec.legAMm, spec.legBMm) * 0.45f)
        val r = (spec.screwHoleDiameterMm / 2f).coerceIn(1.2f, spec.widthMm * 0.34f)
        val halfX = spec.legAMm / 2f
        // Hole 1: Vertical bore through horizontal base leg near its outer end
        val baseHoleX = (halfX - max(r * 2.2f, spec.legAMm * 0.24f)).coerceAtLeast(-halfX + t + r + 2f)
        val baseCutterLocal = buildPrismZ(
            cx = baseHoleX,
            cy = 0f,
            radius = r,
            z0 = -2f,
            z1 = t + 3f,
            segments = 14
        )

        // Hole 2: Horizontal bore through vertical upright leg near top
        val uprightHoleZ = (spec.legBMm - max(r * 2.2f, spec.legBMm * 0.26f)).coerceAtLeast(t + r + 2f)
        val uprightCutterLocal = buildPrismX(
            cy = 0f,
            cz = uprightHoleZ,
            radius = r,
            x0 = -halfX - 2f,
            x1 = -halfX + t + 3f,
            segments = 14
        )

        val place = Placement(part, generateLocalTriangles(part.geometry))
        fun toWorld(tris: List<RawTriangle>): List<RawTriangle> = tris.map { place.apply(it) }

        return listOf(toWorld(baseCutterLocal), toWorld(uprightCutterLocal))
    }

    private fun generateLocalTriangles(geometry: PartGeometry): List<RawTriangle> = when (geometry) {
        is PartGeometry.LBracket -> buildLBracket(geometry)
        is PartGeometry.ProjectBox -> buildProjectBox(geometry)
        is PartGeometry.PipeAdapter -> buildPipeAdapter(geometry)
        is PartGeometry.SpacerShim -> buildHollowCylinder(
            outerRBottom = geometry.outerDiameterMm / 2f,
            outerRTop = geometry.outerDiameterMm / 2f,
            innerRBottom = (geometry.innerDiameterMm / 2f).coerceAtMost(geometry.outerDiameterMm / 2f - 1f),
            innerRTop = (geometry.innerDiameterMm / 2f).coerceAtMost(geometry.outerDiameterMm / 2f - 1f),
            zBottom = 0f,
            zTop = geometry.heightMm,
            segments = 24
        )
        is PartGeometry.PrimitiveBox -> buildBox(
            x0 = -geometry.widthMm / 2f,
            x1 = geometry.widthMm / 2f,
            y0 = -geometry.depthMm / 2f,
            y1 = geometry.depthMm / 2f,
            z0 = 0f,
            z1 = geometry.heightMm
        )
        is PartGeometry.PrimitiveCylinder -> buildPrismZ(
            cx = 0f,
            cy = 0f,
            radius = geometry.diameterMm / 2f,
            z0 = 0f,
            z1 = geometry.heightMm,
            segments = 20
        )
        is PartGeometry.PrimitiveSphere -> buildSphere(geometry.diameterMm / 2f)
        is PartGeometry.PrimitiveCone -> buildFrustum(
            rBottom = geometry.bottomDiameterMm / 2f,
            rTop = geometry.topDiameterMm / 2f,
            height = geometry.heightMm,
            segments = 32
        )
        is PartGeometry.ImportedMesh -> {
            val k = geometry.scalePercent / 100f
            val v = geometry.mesh.vertices
            List(v.size / 9) { i ->
                val o = i * 9
                RawTriangle(
                    Vec3(v[o] * k, v[o + 1] * k, v[o + 2] * k),
                    Vec3(v[o + 3] * k, v[o + 4] * k, v[o + 5] * k),
                    Vec3(v[o + 6] * k, v[o + 7] * k, v[o + 8] * k)
                )
            }
        }
        is PartGeometry.PrimitiveHex -> buildPrismZ(
            cx = 0f,
            cy = 0f,
            radius = (geometry.acrossFlatsMm / 2f) / cos(PI / 6.0).toFloat(),
            z0 = 0f,
            z1 = geometry.heightMm,
            segments = 6
        )
    }

    private fun buildLBracket(spec: PartGeometry.LBracket): List<RawTriangle> {
        val t = spec.thicknessMm.coerceIn(2f, min(spec.legAMm, spec.legBMm) * 0.45f)
        val halfX = spec.legAMm / 2f
        val halfY = spec.widthMm / 2f
        val components = ArrayList<List<RawTriangle>>(3)

        // Horizontal leg (Z: 0..t)
        components.add(buildBox(-halfX, halfX, -halfY, halfY, 0f, t))
        // Vertical upright leg (Z: t..legB)
        components.add(buildBox(-halfX, -halfX + t, -halfY, halfY, t, spec.legBMm))

        // Central triangular reinforcement gusset rib
        val g = spec.gussetMm.coerceIn(0f, min(spec.legAMm - t, spec.legBMm - t) * 0.72f)
        if (g >= 4f) {
            val ribHalfY = (t * 0.55f).coerceAtMost(halfY * 0.4f)
            val xStart = -halfX + t
            val zStart = t
            val p0 = Vec3(xStart, -ribHalfY, zStart)
            val p1 = Vec3(xStart + g, -ribHalfY, zStart)
            val p2 = Vec3(xStart, -ribHalfY, zStart + g)
            val q0 = Vec3(xStart, ribHalfY, zStart)
            val q1 = Vec3(xStart + g, ribHalfY, zStart)
            val q2 = Vec3(xStart, ribHalfY, zStart + g)

            val rib = ArrayList<RawTriangle>(8)
            rib.add(RawTriangle(p0, p1, p2))
            rib.add(RawTriangle(q0, q2, q1))
            addQuad(rib, p1, q1, q2, p2)
            addQuad(rib, p0, p2, q2, q0)
            addQuad(rib, p0, q0, q1, p1)
            components.add(rib)
        }
        return unionAll(components)
    }

    /**
     * Fuses the touching sub-solids of a parametric generator into one closed shell, so the
     * part has no internal faces and its STL is watertight.
     */
    private fun unionAll(components: List<List<RawTriangle>>): List<RawTriangle> {
        var merged = emptyList<CsgEngine.TaggedTriangle>()
        for (c in components) {
            merged = CsgEngine.union(merged, c.map { CsgEngine.TaggedTriangle(it, 0) })
        }
        return merged.map { it.tri }
    }

    private fun buildProjectBox(spec: PartGeometry.ProjectBox): List<RawTriangle> {
        val parts = ArrayList<List<RawTriangle>>(9)
        val hw = spec.widthMm / 2f
        val hd = spec.depthMm / 2f
        val w = spec.wallThicknessMm.coerceIn(1.5f, min(hw, hd) * 0.4f)
        val floor = spec.floorThicknessMm.coerceIn(1.5f, spec.heightMm * 0.4f)
        val h = spec.heightMm

        parts.add(buildBox(-hw, hw, -hd, hd, 0f, floor))
        parts.add(buildBox(-hw, hw, -hd, -hd + w, floor, h))
        parts.add(buildBox(-hw, hw, hd - w, hd, floor, h))
        parts.add(buildBox(-hw, -hw + w, -hd + w, hd - w, floor, h))
        parts.add(buildBox(hw - w, hw, -hd + w, hd - w, floor, h))

        val bossSize = (w * 1.4f).coerceAtMost(min(hw, hd) * 0.25f)
        val bossHeight = (floor + (h - floor) * 0.42f).coerceAtMost(h - 2f)
        if (bossHeight > floor + 2f) {
            val ix = hw - w
            val iy = hd - w
            parts.add(buildBox(-ix, -ix + bossSize, -iy, -iy + bossSize, floor, bossHeight))
            parts.add(buildBox(ix - bossSize, ix, -iy, -iy + bossSize, floor, bossHeight))
            parts.add(buildBox(-ix, -ix + bossSize, iy - bossSize, iy, floor, bossHeight))
            parts.add(buildBox(ix - bossSize, ix, iy - bossSize, iy, floor, bossHeight))
        }
        return unionAll(parts)
    }

    private fun buildPipeAdapter(spec: PartGeometry.PipeAdapter): List<RawTriangle> {
        val tris = ArrayList<RawTriangle>(260)
        val rOutA = spec.outerDiameterAMm / 2f
        val rOutB = spec.outerDiameterBMm / 2f
        val wall = spec.wallThicknessMm.coerceIn(1.2f, min(rOutA, rOutB) - 1.5f)
        val rInA = (rOutA - wall).coerceAtLeast(1.5f)
        val rInB = (rOutB - wall).coerceAtLeast(1.5f)

        val h = spec.heightMm
        val z1 = h * 0.35f
        val z2 = h * 0.65f
        val segs = 24

        tris.addAll(buildHollowSegment(rOutA, rOutA, rInA, rInA, 0f, z1, segs, capBottom = true, capTop = false))
        tris.addAll(buildHollowSegment(rOutA, rOutB, rInA, rInB, z1, z2, segs, capBottom = false, capTop = false))
        tris.addAll(buildHollowSegment(rOutB, rOutB, rInB, rInB, z2, h, segs, capBottom = false, capTop = true))
        return tris
    }

    private fun buildHollowCylinder(
        outerRBottom: Float,
        outerRTop: Float,
        innerRBottom: Float,
        innerRTop: Float,
        zBottom: Float,
        zTop: Float,
        segments: Int
    ): List<RawTriangle> = buildHollowSegment(
        outerRBottom, outerRTop, innerRBottom, innerRTop, zBottom, zTop, segments,
        capBottom = true, capTop = true
    )

    private fun buildHollowSegment(
        rOut0: Float,
        rOut1: Float,
        rIn0: Float,
        rIn1: Float,
        z0: Float,
        z1: Float,
        segments: Int,
        capBottom: Boolean,
        capTop: Boolean
    ): List<RawTriangle> {
        val tris = ArrayList<RawTriangle>(segments * 8)
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * ((i + 1) % segments) / segments).toFloat()
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)

            val ob0 = Vec3(rOut0 * c0, rOut0 * s0, z0)
            val ob1 = Vec3(rOut0 * c1, rOut0 * s1, z0)
            val ot0 = Vec3(rOut1 * c0, rOut1 * s0, z1)
            val ot1 = Vec3(rOut1 * c1, rOut1 * s1, z1)

            val ib0 = Vec3(rIn0 * c0, rIn0 * s0, z0)
            val ib1 = Vec3(rIn0 * c1, rIn0 * s1, z0)
            val it0 = Vec3(rIn1 * c0, rIn1 * s0, z1)
            val it1 = Vec3(rIn1 * c1, rIn1 * s1, z1)

            addQuad(tris, ob0, ob1, ot1, ot0)
            addQuad(tris, ib1, ib0, it0, it1)
            if (capTop) addQuad(tris, ot0, ot1, it1, it0)
            if (capBottom) addQuad(tris, ob1, ob0, ib0, ib1)
        }
        return tris
    }

    /** UV sphere resting on the bed (centre at z = r), outward winding. */
    private fun buildSphere(r: Float, segments: Int = 28, rings: Int = 16): List<RawTriangle> {
        val radius = r.coerceAtLeast(0.5f)
        fun pt(ring: Int, seg: Int): Vec3 {
            val phi = PI * ring / rings // 0 = top pole
            val theta = 2 * PI * seg / segments
            return Vec3(
                (radius * sin(phi) * cos(theta)).toFloat(),
                (radius * sin(phi) * sin(theta)).toFloat(),
                (radius + radius * cos(phi)).toFloat()
            )
        }
        val tris = ArrayList<RawTriangle>(segments * rings * 2)
        for (ring in 0 until rings) for (seg in 0 until segments) {
            val a = pt(ring, seg); val b = pt(ring + 1, seg)
            val c = pt(ring + 1, seg + 1); val d = pt(ring, seg + 1)
            if (ring != 0) tris.add(RawTriangle(a, b, d))
            if (ring != rings - 1) tris.add(RawTriangle(b, c, d))
        }
        return tris
    }

    /** Cone or truncated cone standing on the bed; a top radius of 0 makes a point. */
    private fun buildFrustum(rBottom: Float, rTop: Float, height: Float, segments: Int): List<RawTriangle> {
        val rb = rBottom.coerceAtLeast(0.5f)
        val rt = rTop.coerceAtLeast(0f)
        val h = height.coerceAtLeast(0.5f)
        val tris = ArrayList<RawTriangle>(segments * 4)
        val cBottom = Vec3(0f, 0f, 0f)
        val cTop = Vec3(0f, 0f, h)
        for (i in 0 until segments) {
            val a0 = 2 * PI * i / segments
            val a1 = 2 * PI * (i + 1) / segments
            val b0 = Vec3((rb * cos(a0)).toFloat(), (rb * sin(a0)).toFloat(), 0f)
            val b1 = Vec3((rb * cos(a1)).toFloat(), (rb * sin(a1)).toFloat(), 0f)
            tris.add(RawTriangle(cBottom, b1, b0))
            if (rt < 0.05f) {
                tris.add(RawTriangle(b0, b1, cTop))
            } else {
                val t0 = Vec3((rt * cos(a0)).toFloat(), (rt * sin(a0)).toFloat(), h)
                val t1 = Vec3((rt * cos(a1)).toFloat(), (rt * sin(a1)).toFloat(), h)
                tris.add(RawTriangle(b0, b1, t1))
                tris.add(RawTriangle(b0, t1, t0))
                tris.add(RawTriangle(cTop, t0, t1))
            }
        }
        return tris
    }

    private fun buildPrismZ(
        cx: Float,
        cy: Float,
        radius: Float,
        z0: Float,
        z1: Float,
        segments: Int
    ): List<RawTriangle> {
        val tris = ArrayList<RawTriangle>(segments * 4)
        val centerBottom = Vec3(cx, cy, z0)
        val centerTop = Vec3(cx, cy, z1)
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * ((i + 1) % segments) / segments).toFloat()
            val b0 = Vec3(cx + radius * cos(a0), cy + radius * sin(a0), z0)
            val b1 = Vec3(cx + radius * cos(a1), cy + radius * sin(a1), z0)
            val t0 = Vec3(cx + radius * cos(a0), cy + radius * sin(a0), z1)
            val t1 = Vec3(cx + radius * cos(a1), cy + radius * sin(a1), z1)

            addQuad(tris, b0, b1, t1, t0)
            tris.add(RawTriangle(centerTop, t0, t1))
            tris.add(RawTriangle(centerBottom, b1, b0))
        }
        return tris
    }

    private fun buildPrismX(
        cy: Float,
        cz: Float,
        radius: Float,
        x0: Float,
        x1: Float,
        segments: Int
    ): List<RawTriangle> {
        val tris = ArrayList<RawTriangle>(segments * 4)
        val cLeft = Vec3(x0, cy, cz)
        val cRight = Vec3(x1, cy, cz)
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * ((i + 1) % segments) / segments).toFloat()
            val l0 = Vec3(x0, cy + radius * cos(a0), cz + radius * sin(a0))
            val l1 = Vec3(x0, cy + radius * cos(a1), cz + radius * sin(a1))
            val r0 = Vec3(x1, cy + radius * cos(a0), cz + radius * sin(a0))
            val r1 = Vec3(x1, cy + radius * cos(a1), cz + radius * sin(a1))

            addQuad(tris, l0, l1, r1, r0)
            tris.add(RawTriangle(cRight, r0, r1))
            tris.add(RawTriangle(cLeft, l1, l0))
        }
        return tris
    }

    private fun buildBox(
        x0: Float,
        x1: Float,
        y0: Float,
        y1: Float,
        z0: Float,
        z1: Float
    ): List<RawTriangle> {
        val tris = ArrayList<RawTriangle>(12)
        val p000 = Vec3(x0, y0, z0)
        val p100 = Vec3(x1, y0, z0)
        val p110 = Vec3(x1, y1, z0)
        val p010 = Vec3(x0, y1, z0)
        val p001 = Vec3(x0, y0, z1)
        val p101 = Vec3(x1, y0, z1)
        val p111 = Vec3(x1, y1, z1)
        val p011 = Vec3(x0, y1, z1)

        addQuad(tris, p000, p010, p110, p100)
        addQuad(tris, p001, p101, p111, p011)
        addQuad(tris, p000, p100, p101, p001)
        addQuad(tris, p110, p010, p011, p111)
        addQuad(tris, p010, p000, p001, p011)
        addQuad(tris, p100, p110, p111, p101)
        return tris
    }

    private fun addQuad(list: MutableList<RawTriangle>, a: Vec3, b: Vec3, c: Vec3, d: Vec3) {
        list.add(RawTriangle(a, b, c))
        list.add(RawTriangle(a, c, d))
    }
}
