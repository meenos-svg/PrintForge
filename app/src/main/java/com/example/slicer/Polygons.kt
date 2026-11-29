package com.example.slicer

import com.example.model.Triangle3D
import java.util.BitSet
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** 2D point in bed millimetres (center origin). */
data class P2(val x: Float, val y: Float)

/** Closed polygon, implicitly joined last → first. Material is on the LEFT of travel direction. */
typealias Loop = List<P2>

data class Seg(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val length: Float get() = hypot(x1 - x0, y1 - y0)
    fun reversed() = Seg(x1, y1, x0, y0)
}

internal object Polygons {

    fun signedArea(loop: Loop): Double {
        var a = 0.0
        for (i in loop.indices) {
            val p = loop[i]
            val q = loop[(i + 1) % loop.size]
            a += p.x.toDouble() * q.y - q.x.toDouble() * p.y
        }
        return a / 2.0
    }

    fun perimeter(loop: Loop): Float {
        var len = 0f
        for (i in loop.indices) {
            val p = loop[i]
            val q = loop[(i + 1) % loop.size]
            len += hypot(q.x - p.x, q.y - p.y)
        }
        return len
    }

    /**
     * Intersects the mesh with the horizontal plane at [z] and returns closed loops. Each cut
     * segment is oriented from the triangle normal so that the solid is on its left; chaining
     * then yields CCW outer contours and CW holes without any nesting analysis.
     */
    fun sliceAt(triangles: List<Triangle3D>, z: Float): List<Loop> {
        val segs = ArrayList<Seg>()
        for (t in triangles) {
            val a0 = t.v0.z > z
            val a1 = t.v1.z > z
            val a2 = t.v2.z > z
            if (a0 == a1 && a1 == a2) continue
            val pts = ArrayList<P2>(2)
            fun edge(ax: Float, ay: Float, az: Float, aAbove: Boolean, bx: Float, by: Float, bz: Float, bAbove: Boolean) {
                if (aAbove == bAbove) return
                val k = (z - az) / (bz - az)
                pts.add(P2(ax + (bx - ax) * k, ay + (by - ay) * k))
            }
            edge(t.v0.x, t.v0.y, t.v0.z, a0, t.v1.x, t.v1.y, t.v1.z, a1)
            edge(t.v1.x, t.v1.y, t.v1.z, a1, t.v2.x, t.v2.y, t.v2.z, a2)
            edge(t.v2.x, t.v2.y, t.v2.z, a2, t.v0.x, t.v0.y, t.v0.z, a0)
            if (pts.size != 2) continue
            // Triangle normal from winding (not the cached one, which may be unnormalised).
            val ux = t.v1.x - t.v0.x; val uy = t.v1.y - t.v0.y; val uz = t.v1.z - t.v0.z
            val vx = t.v2.x - t.v0.x; val vy = t.v2.y - t.v0.y; val vz = t.v2.z - t.v0.z
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            // Desired direction t = rotate90(n) = (-ny, nx): solid ends up on the left.
            val p = pts[0]
            val q = pts[1]
            val dot = (q.x - p.x) * (-ny) + (q.y - p.y) * nx
            if (hypot(q.x - p.x, q.y - p.y) < 1e-5f) continue
            segs.add(if (dot >= 0f) Seg(p.x, p.y, q.x, q.y) else Seg(q.x, q.y, p.x, p.y))
        }
        return chain(segs)
    }

    /** Even-odd point-in-polygon test. */
    fun contains(loop: Loop, px: Float, py: Float): Boolean {
        var inside = false
        val n = loop.size
        var j = n - 1
        for (i in 0 until n) {
            val a = loop[i]; val b = loop[j]
            if ((a.y > py) != (b.y > py) && px < (b.x - a.x) * (py - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }

    private fun key(x: Float, y: Float): Long {
        val qx = (x * 1000f).roundToLong() and 0xFFFFFFFFL
        val qy = (y * 1000f).roundToLong() and 0xFFFFFFFFL
        return (qx shl 32) or qy
    }

    /** Joins oriented segments end-to-start into closed loops. */
    fun chain(segs: List<Seg>): List<Loop> {
        if (segs.isEmpty()) return emptyList()
        val byStart = HashMap<Long, MutableList<Int>>(segs.size * 2)
        segs.forEachIndexed { i, s -> byStart.getOrPut(key(s.x0, s.y0)) { ArrayList(1) }.add(i) }
        val used = BooleanArray(segs.size)
        val loops = ArrayList<Loop>()
        for (start in segs.indices) {
            if (used[start]) continue
            used[start] = true
            val pts = ArrayList<P2>()
            val first = segs[start]
            pts.add(P2(first.x0, first.y0))
            var cur = first
            val startKey = key(first.x0, first.y0)
            var closed = false
            while (true) {
                val endKey = key(cur.x1, cur.y1)
                if (endKey == startKey) { closed = true; break }
                // Exact match first; otherwise bridge a tiny mesh gap (CSG seams, float noise).
                val next = byStart[endKey]?.firstOrNull { !used[it] }
                    ?: nearestUnusedStart(segs, used, cur.x1, cur.y1, GAP_TOLERANCE_MM)
                        ?.takeIf { hypot(cur.x1 - first.x0, cur.y1 - first.y0) > GAP_TOLERANCE_MM }
                    ?: break
                used[next] = true
                pts.add(P2(cur.x1, cur.y1))
                cur = segs[next]
            }
            if (!closed) {
                // Tolerate tiny gaps from imperfect meshes; drop genuinely open fragments.
                val gap = hypot(cur.x1 - first.x0, cur.y1 - first.y0)
                if (gap > 0.5f) continue
                pts.add(P2(cur.x1, cur.y1))
            }
            val simplified = simplify(pts, 0.01f)
            if (simplified.size >= 3 && abs(signedArea(simplified)) > 0.01) loops.add(simplified)
        }
        return loops
    }

    private const val GAP_TOLERANCE_MM = 0.05f

    private fun nearestUnusedStart(segs: List<Seg>, used: BooleanArray, x: Float, y: Float, tol: Float): Int? {
        var best = -1
        var bestD = tol
        for (i in segs.indices) {
            if (used[i]) continue
            val d = hypot(segs[i].x0 - x, segs[i].y0 - y)
            if (d <= bestD) { bestD = d; best = i }
        }
        return if (best >= 0) best else null
    }

    /** Removes near-duplicate and near-collinear points (deviation below [tol] mm). */
    fun simplify(loop: List<P2>, tol: Float): List<P2> {
        val pts = loop.toMutableList()
        while (pts.size > 3) {
            var removed = false
            var i = 0
            while (i < pts.size && pts.size > 3) {
                val n = pts.size
                val prev = pts[(i - 1 + n) % n]
                val p = pts[i]
                val next = pts[(i + 1) % n]
                val dx = next.x - prev.x
                val dy = next.y - prev.y
                val len = hypot(dx, dy)
                val dev = if (len < 1e-6f) hypot(p.x - prev.x, p.y - prev.y)
                else abs((p.x - prev.x) * dy - (p.y - prev.y) * dx) / len
                if (dev < tol) {
                    pts.removeAt(i)
                    removed = true
                } else {
                    i++
                }
            }
            if (!removed) break
        }
        return pts
    }

    /**
     * Offsets a loop to its left (into the material) by [d] mm using mitred corners.
     * Returns null when the loop collapses (thin feature narrower than 2·d).
     */
    fun offsetInward(loop: Loop, d: Float): Loop? {
        val n = loop.size
        if (n < 3) return null
        val out = ArrayList<P2>(n + 8)
        for (i in 0 until n) {
            val prev = loop[(i - 1 + n) % n]
            val p = loop[i]
            val next = loop[(i + 1) % n]
            val e1x = p.x - prev.x; val e1y = p.y - prev.y
            val e2x = next.x - p.x; val e2y = next.y - p.y
            val l1 = hypot(e1x, e1y); val l2 = hypot(e2x, e2y)
            if (l1 < 1e-6f || l2 < 1e-6f) continue
            // Left normals.
            val n1x = -e1y / l1; val n1y = e1x / l1
            val n2x = -e2y / l2; val n2y = e2x / l2
            val cosA = n1x * n2x + n1y * n2y
            val denom = 1f + cosA
            if (denom < 0.25f) {
                // Very sharp corner: bevel instead of a long miter spike.
                out.add(P2(p.x + n1x * d, p.y + n1y * d))
                out.add(P2(p.x + n2x * d, p.y + n2y * d))
            } else {
                val mx = (n1x + n2x) / denom
                val my = (n1y + n2y) / denom
                out.add(P2(p.x + mx * d, p.y + my * d))
            }
        }
        if (out.size < 3) return null
        val a0 = signedArea(loop)
        val a1 = signedArea(out)
        // An inward offset must keep the orientation and shrink an outer loop / grow a hole loop.
        if (a0 * a1 <= 0.0) return null
        if (a0 > 0 && (a1 >= a0 || a1 < 0.05)) return null // outer contour must shrink
        if (a0 < 0 && a1 >= a0) return null // hole must grow (more negative)
        // Reject if the offset crosses itself badly (a collapsed narrow neck).
        if (hasBadSelfIntersection(out)) return null
        return out
    }

    private fun hasBadSelfIntersection(loop: Loop): Boolean {
        val n = loop.size
        if (n > 400) return false // too costly; area checks above catch gross failures
        for (i in 0 until n) {
            val a = loop[i]; val b = loop[(i + 1) % n]
            for (j in i + 2 until n) {
                if (i == 0 && j == n - 1) continue
                val c = loop[j]; val d = loop[(j + 1) % n]
                if (segmentsCross(a, b, c, d)) return true
            }
        }
        return false
    }

    private fun segmentsCross(a: P2, b: P2, c: P2, d: P2): Boolean {
        fun orient(p: P2, q: P2, r: P2) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
        val o1 = orient(a, b, c); val o2 = orient(a, b, d)
        val o3 = orient(c, d, a); val o4 = orient(c, d, b)
        return ((o1 > 1e-6f && o2 < -1e-6f) || (o1 < -1e-6f && o2 > 1e-6f)) &&
            ((o3 > 1e-6f && o4 < -1e-6f) || (o3 < -1e-6f && o4 > 1e-6f))
    }

    /**
     * Even-odd scanline fill of [loops] with parallel lines at [angleDeg], spaced [spacing] mm.
     * Returns (global scanline number, intervals) pairs so callers can thin out sparse lines on a
     * grid that stays aligned from layer to layer while keeping every solid line.
     */
    fun scanlines(loops: List<Loop>, spacing: Float, angleDeg: Float): List<Pair<Int, List<Seg>>> {
        if (loops.isEmpty() || spacing <= 0f) return emptyList()
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        // Rotate into the scan frame by -angle.
        val rotated = loops.map { l -> l.map { P2(it.x * c + it.y * s, -it.x * s + it.y * c) } }
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        for (l in rotated) for (p in l) { if (p.y < minY) minY = p.y; if (p.y > maxY) maxY = p.y }
        if (!minY.isFinite()) return emptyList()
        // Align scanlines to a global grid so lines line up between layers.
        val first = ceil(minY / spacing).toInt()
        val last = floor(maxY / spacing).toInt()
        val result = ArrayList<Pair<Int, List<Seg>>>(maxOf(0, last - first + 1))
        val xs = ArrayList<Float>()
        for (k in first..last) {
            val y = k * spacing
            xs.clear()
            for (l in rotated) {
                val n = l.size
                for (i in 0 until n) {
                    val a = l[i]; val b = l[(i + 1) % n]
                    if ((a.y > y) != (b.y > y)) {
                        xs.add(a.x + (y - a.y) * (b.x - a.x) / (b.y - a.y))
                    }
                }
            }
            xs.sort()
            val row = ArrayList<Seg>(xs.size / 2)
            var i = 0
            while (i + 1 < xs.size) {
                val x0 = xs[i]; val x1 = xs[i + 1]
                if (x1 - x0 > 1e-3f) {
                    // Rotate back by +angle.
                    row.add(Seg(x0 * c - y * s, x0 * s + y * c, x1 * c - y * s, x1 * s + y * c))
                }
                i += 2
            }
            result.add(k to row)
        }
        return result
    }
}

/** Coarse XY occupancy grid used for top/bottom surface detection and support placement. */
internal class OccupancyGrid(val minX: Float, val minY: Float, val cell: Float, val cols: Int, val rows: Int) {

    fun index(cx: Int, cy: Int) = cy * cols + cx

    fun cellOf(x: Float, y: Float): Int {
        val cx = ((x - minX) / cell).toInt()
        val cy = ((y - minY) / cell).toInt()
        if (cx < 0 || cy < 0 || cx >= cols || cy >= rows) return -1
        return index(cx, cy)
    }

    fun cellCenterX(cx: Int) = minX + (cx + 0.5f) * cell
    fun cellCenterY(cy: Int) = minY + (cy + 0.5f) * cell

    /** Even-odd rasterisation of [loops] sampled at cell centres. */
    fun rasterize(loops: List<Loop>): BitSet {
        val bits = BitSet(cols * rows)
        val xs = ArrayList<Float>()
        for (cy in 0 until rows) {
            val y = cellCenterY(cy)
            xs.clear()
            for (l in loops) {
                val n = l.size
                for (i in 0 until n) {
                    val a = l[i]; val b = l[(i + 1) % n]
                    if ((a.y > y) != (b.y > y)) xs.add(a.x + (y - a.y) * (b.x - a.x) / (b.y - a.y))
                }
            }
            if (xs.size < 2) continue
            xs.sort()
            var i = 0
            while (i + 1 < xs.size) {
                val c0 = ceil((xs[i] - minX) / cell - 0.5f).toInt().coerceAtLeast(0)
                val c1 = floor((xs[i + 1] - minX) / cell - 0.5f).toInt().coerceAtMost(cols - 1)
                if (c1 >= c0) bits.set(index(c0, cy), index(c1, cy) + 1)
                i += 2
            }
        }
        return bits
    }

    companion object {
        fun around(minX: Float, minY: Float, maxX: Float, maxY: Float, cell: Float): OccupancyGrid {
            val pad = cell * 2
            val x0 = minX - pad; val y0 = minY - pad
            val cols = ceil((maxX - x0 + pad) / cell).toInt().coerceAtLeast(1)
            val rows = ceil((maxY - y0 + pad) / cell).toInt().coerceAtLeast(1)
            return OccupancyGrid(x0, y0, cell, cols, rows)
        }
    }
}

internal fun dist(ax: Float, ay: Float, bx: Float, by: Float) = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))
