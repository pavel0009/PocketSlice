package com.pavel.pocketslice.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Auto-arrange for the build plate.
 *
 * 1. Optionally finds, per object, the Z rotation with the smallest footprint
 *    (minimum-area bounding rectangle of the convex hull, i.e. rotating calipers).
 * 2. Packs the footprints with MaxRects (best-short-side-fit), trying each part both ways
 *    round when rotation is allowed, biggest parts first.
 * 3. Centres the whole group on the plate, the way Bambu Studio's arrange does.
 */
object Arranger {

    data class Options(val spacing: Float = 6f, val allowRotation: Boolean = true)

    data class Result(val placed: List<PlateObject>, val notFitting: Int)

    private class Part(val obj: PlateObject, var rot: Float, var w: Float, var h: Float, var cx: Float, var cy: Float)

    fun arrange(objects: List<PlateObject>, bedW: Float, bedD: Float, opt: Options): Result {
        if (objects.isEmpty()) return Result(objects, 0)
        val parts = objects.map { o ->
            val rot = if (opt.allowRotation) bestRotation(o) else o.rotZ
            val (w, h, c) = footprint(o, rot)
            Part(o, rot, w, h, c.first, c.second)
        }.sortedByDescending { it.w * it.h }

        val packer = MaxRects(bedW, bedD)
        val sp = opt.spacing
        val placedRects = HashMap<Part, FloatArray>()   // x, y, w, h (with spacing)
        var notFitting = 0
        for (p in parts) {
            var r = packer.insert(p.w + sp, p.h + sp)
            var turned = false
            if (opt.allowRotation) {
                val r2 = packer.peek(p.h + sp, p.w + sp)
                if (r2 != null && (r == null || r2.score < r.score)) { r = r2; turned = true }
            }
            if (r == null) { notFitting++; continue }
            if (turned) {
                p.rot = (p.rot + 90f) % 360f
                val f = footprint(p.obj, p.rot)
                p.w = f.first; p.h = f.second; p.cx = f.third.first; p.cy = f.third.second
            }
            packer.commit(r)
            placedRects[p] = floatArrayOf(r.x, r.y, r.w, r.h)
        }

        // centre the packed group on the plate
        val rects = placedRects.values
        val minX = rects.minOfOrNull { it[0] } ?: 0f
        val minY = rects.minOfOrNull { it[1] } ?: 0f
        val maxX = rects.maxOfOrNull { it[0] + it[2] - sp } ?: 0f
        val maxY = rects.maxOfOrNull { it[1] + it[3] - sp } ?: 0f
        val ox = (bedW - (maxX - minX)) / 2 - minX
        val oy = (bedD - (maxY - minY)) / 2 - minY

        val byId = HashMap<Long, PlateObject>()
        for ((p, r) in placedRects) {
            // rect centre, minus where the rotated mesh's bbox centre sits relative to the object origin
            val rx = r[0] + (r[2] - sp) / 2 + ox
            val ry = r[1] + (r[3] - sp) / 2 + oy
            byId[p.obj.id] = p.obj.copy(rotZ = p.rot, x = rx - p.cx, y = ry - p.cy)
        }
        return Result(objects.map { byId[it.id] ?: it }, notFitting)
    }

    // ------------------------------------------------------------------ footprint

    private fun hull(o: PlateObject): List<FloatArray> {
        val t = o.mesh.triangles
        val n = t.size / 3
        val step = max(1, n / 20000)            // subsample huge meshes; the hull barely changes
        val pts = ArrayList<FloatArray>(n / step + 1)
        var i = 0
        while (i < n) { pts.add(floatArrayOf(t[i * 3] * o.scale, t[i * 3 + 1] * o.scale)); i += step }
        pts.sortWith(compareBy<FloatArray> { it[0] }.thenBy { it[1] })
        fun cross(a: FloatArray, b: FloatArray, c: FloatArray) = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        val lower = ArrayList<FloatArray>(); val upper = ArrayList<FloatArray>()
        for (p in pts) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) lower.removeAt(lower.size - 1); lower.add(p) }
        for (p in pts.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) upper.removeAt(upper.size - 1); upper.add(p) }
        lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /** Z rotation (degrees) giving the smallest bounding rectangle on the plate. */
    fun bestRotation(o: PlateObject): Float {
        val h = hull(o)
        if (h.size < 3) return o.rotZ
        var bestArea = Float.MAX_VALUE
        var bestDeg = o.rotZ
        for (i in h.indices) {
            val a = h[i]; val b = h[(i + 1) % h.size]
            val edge = atan2((b[1] - a[1]).toDouble(), (b[0] - a[0]).toDouble())
            val deg = (-Math.toDegrees(edge)).toFloat()
            val (w, d, _) = footprintFromHull(h, deg)
            val area = w * d
            if (area < bestArea - 1e-3f) { bestArea = area; bestDeg = deg }
        }
        // keep the long side along X (plates are square, but it reads nicer)
        val (w, d, _) = footprintFromHull(h, bestDeg)
        if (d > w) bestDeg += 90f
        return ((bestDeg % 360f) + 360f) % 360f
    }

    /** Width, depth and the bbox centre offset (relative to the object's origin) at a given Z rotation. */
    fun footprint(o: PlateObject, rotZ: Float) = footprintFromHull(hull(o), rotZ)

    private fun footprintFromHull(h: List<FloatArray>, deg: Float): Triple<Float, Float, Pair<Float, Float>> {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (p in h) {
            val x = p[0] * c - p[1] * s; val y = p[0] * s + p[1] * c
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
        }
        return Triple(x1 - x0, y1 - y0, ((x0 + x1) / 2) to ((y0 + y1) / 2))
    }

    // ------------------------------------------------------------------ MaxRects packer

    private class MaxRects(w: Float, h: Float) {
        class Fit(val x: Float, val y: Float, val w: Float, val h: Float, val score: Float)
        private val free = ArrayList<FloatArray>().apply { add(floatArrayOf(0f, 0f, w, h)) }

        fun peek(w: Float, h: Float): Fit? {
            var best: Fit? = null
            for (f in free) {
                if (w <= f[2] + 1e-3f && h <= f[3] + 1e-3f) {
                    val score = min(abs(f[2] - w), abs(f[3] - h))   // best short side fit
                    if (best == null || score < best.score) best = Fit(f[0], f[1], w, h, score)
                }
            }
            return best
        }

        fun insert(w: Float, h: Float): Fit? = peek(w, h)

        fun commit(r: Fit) {
            val next = ArrayList<FloatArray>()
            for (f in free) {
                if (r.x >= f[0] + f[2] || r.x + r.w <= f[0] || r.y >= f[1] + f[3] || r.y + r.h <= f[1]) { next.add(f); continue }
                if (r.x > f[0]) next.add(floatArrayOf(f[0], f[1], r.x - f[0], f[3]))
                if (r.x + r.w < f[0] + f[2]) next.add(floatArrayOf(r.x + r.w, f[1], f[0] + f[2] - r.x - r.w, f[3]))
                if (r.y > f[1]) next.add(floatArrayOf(f[0], f[1], f[2], r.y - f[1]))
                if (r.y + r.h < f[1] + f[3]) next.add(floatArrayOf(f[0], r.y + r.h, f[2], f[1] + f[3] - r.y - r.h))
            }
            // drop free rectangles contained in another
            free.clear()
            for (a in next) {
                val contained = next.any { b -> b !== a && a[0] >= b[0] && a[1] >= b[1] &&
                    a[0] + a[2] <= b[0] + b[2] && a[1] + a[3] <= b[1] + b[3] && !(a.contentEquals(b) && next.indexOf(a) < next.indexOf(b)) }
                if (!contained) free.add(a)
            }
        }
    }
}
