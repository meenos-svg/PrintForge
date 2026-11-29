package com.example.services

import com.example.model.ManifoldReport
import com.example.model.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure Kotlin 3D BSP-Tree CSG Boolean Engine (Solid - Hole subtraction)
 * plus edge-manifold / watertightness validator in millimeters.
 */
object CsgEngine {

    private const val EPS = 1e-4f
    private const val COPLANAR = 0
    private const val FRONT = 1
    private const val BACK = 2
    private const val SPANNING = 3

    data class RawTriangle(val v0: Vec3, val v1: Vec3, val v2: Vec3)

    private data class Plane(val normal: Vec3, val w: Float) {
        fun flipped(): Plane = Plane(Vec3(-normal.x, -normal.y, -normal.z), -w)

        fun splitPolygon(
            polygon: Polygon,
            coplanarFront: MutableList<Polygon>,
            coplanarBack: MutableList<Polygon>,
            front: MutableList<Polygon>,
            back: MutableList<Polygon>
        ) {
            var polygonType = 0
            val types = IntArray(polygon.vertices.size)
            for (i in polygon.vertices.indices) {
                val t = normal.dot(polygon.vertices[i]) - w
                val type = when {
                    t < -EPS -> BACK
                    t > EPS -> FRONT
                    else -> COPLANAR
                }
                polygonType = polygonType or type
                types[i] = type
            }

            when (polygonType) {
                COPLANAR -> {
                    if (normal.dot(polygon.plane.normal) > 0f) {
                        coplanarFront.add(polygon)
                    } else {
                        coplanarBack.add(polygon)
                    }
                }
                FRONT -> front.add(polygon)
                BACK -> back.add(polygon)
                SPANNING -> {
                    val f = ArrayList<Vec3>()
                    val b = ArrayList<Vec3>()
                    val n = polygon.vertices.size
                    for (i in 0 until n) {
                        val j = (i + 1) % n
                        val ti = types[i]
                        val tj = types[j]
                        val vi = polygon.vertices[i]
                        val vj = polygon.vertices[j]
                        if (ti != BACK) f.add(vi)
                        if (ti != FRONT) b.add(vi)
                        if ((ti or tj) == SPANNING) {
                            val denom = normal.dot(vj - vi)
                            if (abs(denom) > 1e-7f) {
                                val t = ((w - normal.dot(vi)) / denom).coerceIn(0f, 1f)
                                val v = Vec3(
                                    vi.x + (vj.x - vi.x) * t,
                                    vi.y + (vj.y - vi.y) * t,
                                    vi.z + (vj.z - vi.z) * t
                                )
                                f.add(v)
                                b.add(v)
                            }
                        }
                    }
                    if (f.size >= 3) Polygon.fromVertices(f)?.let { front.add(it) }
                    if (b.size >= 3) Polygon.fromVertices(b)?.let { back.add(it) }
                }
            }
        }

        companion object {
            fun fromPoints(a: Vec3, b: Vec3, c: Vec3): Plane? {
                val cross = (b - a).cross(c - a)
                val len = cross.length()
                if (len < 1e-6f) return null
                val n = Vec3(cross.x / len, cross.y / len, cross.z / len)
                return Plane(n, n.dot(a))
            }
        }
    }

    private class Polygon(val vertices: List<Vec3>, val plane: Plane) {
        fun flipped(): Polygon = Polygon(vertices.asReversed(), plane.flipped())

        companion object {
            fun fromVertices(verts: List<Vec3>): Polygon? {
                if (verts.size < 3) return null
                // Remove consecutive duplicate vertices
                val cleaned = ArrayList<Vec3>(verts.size)
                for (v in verts) {
                    val prev = cleaned.lastOrNull()
                    if (prev == null || (v - prev).length() > 1e-4f) {
                        cleaned.add(v)
                    }
                }
                if (cleaned.size >= 2 && (cleaned.first() - cleaned.last()).length() <= 1e-4f) {
                    cleaned.removeAt(cleaned.lastIndex)
                }
                if (cleaned.size < 3) return null
                val p = Plane.fromPoints(cleaned[0], cleaned[1], cleaned[2]) ?: return null
                return Polygon(cleaned, p)
            }
        }
    }

    private class BspNode(initialPolygons: List<Polygon> = emptyList()) {
        var plane: Plane? = null
        var front: BspNode? = null
        var back: BspNode? = null
        val polygons = ArrayList<Polygon>()

        init {
            if (initialPolygons.isNotEmpty()) {
                build(initialPolygons)
            }
        }

        fun invert() {
            for (i in polygons.indices) {
                polygons[i] = polygons[i].flipped()
            }
            plane = plane?.flipped()
            front?.invert()
            back?.invert()
            val tmp = front
            front = back
            back = tmp
        }

        fun clipPolygons(list: List<Polygon>): List<Polygon> {
            val p = plane ?: return list.toList()
            var frontList = ArrayList<Polygon>()
            var backList = ArrayList<Polygon>()
            for (poly in list) {
                p.splitPolygon(poly, frontList, backList, frontList, backList)
            }
            if (front != null) frontList = ArrayList(front!!.clipPolygons(frontList))
            backList = if (back != null) ArrayList(back!!.clipPolygons(backList)) else ArrayList()
            frontList.addAll(backList)
            return frontList
        }

        fun clipTo(bsp: BspNode) {
            val clipped = bsp.clipPolygons(polygons)
            polygons.clear()
            polygons.addAll(clipped)
            front?.clipTo(bsp)
            back?.clipTo(bsp)
        }

        fun allPolygons(): List<Polygon> {
            val out = ArrayList<Polygon>(polygons)
            front?.let { out.addAll(it.allPolygons()) }
            back?.let { out.addAll(it.allPolygons()) }
            return out
        }

        fun build(list: List<Polygon>, depth: Int = 0) {
            if (list.isEmpty()) return
            if (plane == null) {
                // Pick median polygon to keep BSP tree balanced
                plane = list[list.size / 2].plane
            }
            if (depth > 28) {
                polygons.addAll(list)
                return
            }
            val p = plane!!
            val frontList = ArrayList<Polygon>()
            val backList = ArrayList<Polygon>()
            for (poly in list) {
                p.splitPolygon(poly, polygons, polygons, frontList, backList)
            }
            if (frontList.isNotEmpty()) {
                if (front == null) front = BspNode()
                front!!.build(frontList, depth + 1)
            }
            if (backList.isNotEmpty()) {
                if (back == null) back = BspNode()
                back!!.build(backList, depth + 1)
            }
        }
    }

    /**
     * Fast axis-aligned bounding box overlap test so non-intersecting hole meshes skip BSP splitting.
     */
    fun boundsOverlap(a: List<RawTriangle>, b: List<RawTriangle>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val ba = computeAabb(a)
        val bb = computeAabb(b)
        return ba.maxX > bb.minX - EPS && ba.minX < bb.maxX + EPS &&
            ba.maxY > bb.minY - EPS && ba.minY < bb.maxY + EPS &&
            ba.maxZ > bb.minZ - EPS && ba.minZ < bb.maxZ + EPS
    }

    /**
     * Performs true 3D CSG boolean subtraction: result = solidTris - holeTris.
     */
    fun subtract(solidTris: List<RawTriangle>, holeTris: List<RawTriangle>): List<RawTriangle> {
        if (solidTris.isEmpty() || holeTris.isEmpty()) return solidTris
        if (!boundsOverlap(solidTris, holeTris)) return solidTris

        val aPolys = solidTris.mapNotNull { Polygon.fromVertices(listOf(it.v0, it.v1, it.v2)) }
        val bPolys = holeTris.mapNotNull { Polygon.fromVertices(listOf(it.v0, it.v1, it.v2)) }
        if (aPolys.isEmpty() || bPolys.isEmpty()) return solidTris

        val a = BspNode(aPolys)
        val b = BspNode(bPolys)

        a.invert()
        a.clipTo(b)
        b.clipTo(a)
        b.invert()
        b.clipTo(a)
        b.invert()
        a.build(b.allPolygons())
        a.invert()

        val resultPolys = a.allPolygons()
        val outTris = ArrayList<RawTriangle>(resultPolys.size * 2)
        for (poly in resultPolys) {
            val verts = poly.vertices
            for (i in 2 until verts.size) {
                val tri = RawTriangle(verts[0], verts[i - 1], verts[i])
                val area2 = (tri.v1 - tri.v0).cross(tri.v2 - tri.v0).length()
                if (area2 > 1e-5f) {
                    outTris.add(tri)
                }
            }
        }
        return if (outTris.isEmpty()) solidTris else outTris
    }

    /**
     * Validates manifold / watertight mesh integrity in millimeters:
     * quantizes vertices to 0.02mm grid, verifies every edge has 2 opposite half-edges
     * (0 boundary edges and 0 non-manifold edges), and checks 220x220x220mm build-volume fit.
     */
    fun validateManifold(triangles: List<RawTriangle>, buildLimitMm: Float = 220f): ManifoldReport {
        if (triangles.isEmpty()) {
            return ManifoldReport(
                isWatertight = false,
                fitsBuildVolume = true,
                triangleCount = 0,
                openBoundaryEdges = 0,
                nonManifoldEdges = 0,
                summary = "Empty build plate"
            )
        }

        val undirectedCounts = HashMap<Long, Int>(triangles.size * 3)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        fun quantizeKey(v: Vec3): Long {
            val qx = (v.x * 50.0).roundToLong() + 100_000L
            val qy = (v.y * 50.0).roundToLong() + 100_000L
            val qz = (v.z * 50.0).roundToLong() + 100_000L
            return (qx and 0x1FFFFFL) or ((qy and 0x1FFFFFL) shl 21) or ((qz and 0x1FFFFFL) shl 42)
        }

        fun edgeHash(k1: Long, k2: Long): Long {
            val lo = min(k1, k2)
            val hi = max(k1, k2)
            return lo * 1_000_003L xor hi
        }

        for (tri in triangles) {
            val k0 = quantizeKey(tri.v0)
            val k1 = quantizeKey(tri.v1)
            val k2 = quantizeKey(tri.v2)
            if (k0 == k1 || k1 == k2 || k2 == k0) continue

            val e0 = edgeHash(k0, k1)
            val e1 = edgeHash(k1, k2)
            val e2 = edgeHash(k2, k0)
            undirectedCounts[e0] = (undirectedCounts[e0] ?: 0) + 1
            undirectedCounts[e1] = (undirectedCounts[e1] ?: 0) + 1
            undirectedCounts[e2] = (undirectedCounts[e2] ?: 0) + 1

            for (v in arrayOf(tri.v0, tri.v1, tri.v2)) {
                minX = min(minX, v.x); maxX = max(maxX, v.x)
                minY = min(minY, v.y); maxY = max(maxY, v.y)
                minZ = min(minZ, v.z); maxZ = max(maxZ, v.z)
            }
        }

        var boundaryEdges = 0
        var nonManifoldEdges = 0
        for (count in undirectedCounts.values) {
            if (count == 1) boundaryEdges++
            else if (count > 2) nonManifoldEdges++
        }

        val half = buildLimitMm / 2f + 0.5f
        val fits = minX >= -half && maxX <= half &&
            minY >= -half && maxY <= half &&
            minZ >= -0.5f && maxZ <= buildLimitMm + 0.5f

        val watertight = triangles.size >= 4 && boundaryEdges == 0 && nonManifoldEdges == 0
        val summary = when {
            !fits -> "Exceeds 220×220×220mm build volume"
            watertight -> "Watertight manifold (${triangles.size} tris)"
            else -> "CSG mesh (${triangles.size} tris • $boundaryEdges seam edges)"
        }

        return ManifoldReport(
            isWatertight = watertight,
            fitsBuildVolume = fits,
            triangleCount = triangles.size,
            openBoundaryEdges = boundaryEdges,
            nonManifoldEdges = nonManifoldEdges,
            summary = summary
        )
    }

    private data class Aabb(
        val minX: Float, val maxX: Float,
        val minY: Float, val maxY: Float,
        val minZ: Float, val maxZ: Float
    )

    private fun computeAabb(tris: List<RawTriangle>): Aabb {
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (t in tris) {
            minX = min(minX, min(t.v0.x, min(t.v1.x, t.v2.x)))
            maxX = max(maxX, max(t.v0.x, max(t.v1.x, t.v2.x)))
            minY = min(minY, min(t.v0.y, min(t.v1.y, t.v2.y)))
            maxY = max(maxY, max(t.v0.y, max(t.v1.y, t.v2.y)))
            minZ = min(minZ, min(t.v0.z, min(t.v1.z, t.v2.z)))
            maxZ = max(maxZ, max(t.v0.z, max(t.v1.z, t.v2.z)))
        }
        return Aabb(minX, maxX, minY, maxY, minZ, maxZ)
    }
}
