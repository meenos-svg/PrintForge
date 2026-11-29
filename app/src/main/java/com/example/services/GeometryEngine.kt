package com.example.services

import androidx.compose.ui.graphics.Color
import com.example.model.BUILD_PLATE_MM
import com.example.model.BooleanMode
import com.example.model.BoundingBox3D
import com.example.model.BuiltSceneMesh
import com.example.model.ManifoldReport
import com.example.model.PartGeometry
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

        for (holePart in holeParts) {
            val worldRaw = buildTransformedRaw(holePart)
            holeMeshes.add(holePart to worldRaw)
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
            manifold = manifoldReport
        )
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
        val rad = (part.rotationZDeg * PI / 180.0).toFloat()
        val cosR = cos(rad)
        val sinR = sin(rad)
        return local.map { raw ->
            RawTriangle(
                v0 = transform(raw.v0, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ),
                v1 = transform(raw.v1, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ),
                v2 = transform(raw.v2, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ)
            )
        }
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
        val rad = (part.rotationZDeg * PI / 180.0).toFloat()
        val cosR = cos(rad)
        val sinR = sin(rad)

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

        fun toWorld(tris: List<RawTriangle>): List<RawTriangle> = tris.map {
            RawTriangle(
                transform(it.v0, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ),
                transform(it.v1, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ),
                transform(it.v2, cosR, sinR, part.offsetX, part.offsetY, part.offsetZ)
            )
        }

        return listOf(toWorld(baseCutterLocal), toWorld(uprightCutterLocal))
    }

    private fun transform(v: Vec3, cosR: Float, sinR: Float, ox: Float, oy: Float, oz: Float): Vec3 {
        val rx = v.x * cosR - v.y * sinR
        val ry = v.x * sinR + v.y * cosR
        return Vec3(rx + ox, ry + oy, v.z + oz)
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
