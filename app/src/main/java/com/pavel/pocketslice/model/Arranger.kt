package com.pavel.pocketslice.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Auto-arrange for the build plate, working on each object's real outline (like Bambu Studio),
 * not its bounding box - so L shapes, rings and frames can nest into each other.
 *
 * 1. Every object's footprint (all triangles projected onto the bed) is rasterised on a fine grid
 *    and grown by the spacing.
 * 2. Biggest parts go first. Each part tries every free spot (and 0/90/180/270 degrees when
 *    rotation is allowed) and takes the one that keeps the whole group most compact and centred.
 * 3. The finished group is centred on the plate.
 */
object Arranger {

    data class Options(val spacing: Float = 6f, val allowRotation: Boolean = true)

    data class Result(val placed: List<PlateObject>, val notFitting: Int)

    // ------------------------------------------------------------------ arrange

    /** A part's footprint at one rotation: per-row runs of occupied cells, and where the object origin is. */
    private class Shape(
        val rot: Float,
        val w: Int, val h: Int,                 // cells
        val runs: Array<IntArray>,              // runs[row] = [a0, b0, a1, b1, ...], half-open
        val grown: Array<IntArray>,             // same, grown by the spacing (rows -g .. h+g-1)
        val g: Int,                             // growth in cells
        val ox: Float, val oy: Float,           // object origin relative to cell (0,0), mm
        val area: Int,
    )

    private class Placed(val obj: PlateObject, val shape: Shape, val gx: Int, val gy: Int)

    fun arrange(objects: List<PlateObject>, bedW: Float, bedD: Float, opt: Options): Result {
        if (objects.isEmpty()) return Result(objects, 0)
        // 1 mm cells on normal beds, coarser on huge ones to stay fast
        val cs = max(1f, max(bedW, bedD) / 320f)
        val gw = floor(bedW / cs).toInt()
        val gh = floor(bedD / cs).toInt()
        val grow = max(0, ceil(opt.spacing / cs).toInt())

        val shapesPerObj = objects.associate { o ->
            val base = if (opt.allowRotation) worthwhileRotation(o) else o.rotZ
            val rots = if (opt.allowRotation) listOf(0f, 90f, 180f, 270f).map { norm(base + it) } else listOf(o.rotZ)
            o.id to rots.map { shape(o, it, cs, grow) }
        }
        val order = objects.sortedByDescending { o -> shapesPerObj.getValue(o.id).first().area }

        // occupancy as per-row prefix sums of raw (not grown) footprints
        val occ = Array(gh) { BooleanArray(gw) }
        val pre = Array(gh) { IntArray(gw + 1) }
        fun rebuildRow(r: Int) { val p = pre[r]; val o = occ[r]; for (x in 0 until gw) p[x + 1] = p[x] + if (o[x]) 1 else 0 }

        val placed = ArrayList<Placed>()
        var notFitting = 0
        // group bounds in cells
        var bx0 = Int.MAX_VALUE; var by0 = Int.MAX_VALUE; var bx1 = Int.MIN_VALUE; var by1 = Int.MIN_VALUE
        val cx = gw / 2.0; val cy = gh / 2.0

        for (o in order) {
            var best: Placed? = null
            var bestScore = Double.MAX_VALUE
            for (s in shapesPerObj.getValue(o.id)) {
                if (s.w > gw || s.h > gh) continue
                for (gy in 0..gh - s.h) for (gx in 0..gw - s.w) {
                    // score first (cheap), only check collisions if it could win
                    val nx0 = min(bx0, gx); val ny0 = min(by0, gy)
                    val nx1 = max(bx1, gx + s.w); val ny1 = max(by1, gy + s.h)
                    val ew = (nx1 - nx0).toDouble(); val eh = (ny1 - ny0).toDouble()
                    val px = gx + s.w / 2.0 - cx; val py = gy + s.h / 2.0 - cy
                    val score = max(ew, eh) * 1e6 + ew * eh + (px * px + py * py) * 1e-3
                    if (score >= bestScore) continue
                    if (!fits(s, gx, gy, gw, gh, pre)) continue
                    bestScore = score; best = Placed(o, s, gx, gy)
                }
            }
            val p = best
            if (p == null) { notFitting++; continue }
            placed += p
            val s = p.shape
            for (r in 0 until s.h) {
                val row = occ[p.gy + r]; val runs = s.runs[r]
                var k = 0
                while (k < runs.size) { for (x in runs[k] until runs[k + 1]) row[p.gx + x] = true; k += 2 }
                rebuildRow(p.gy + r)
            }
            bx0 = min(bx0, p.gx); by0 = min(by0, p.gy); bx1 = max(bx1, p.gx + s.w); by1 = max(by1, p.gy + s.h)
        }

        // centre the group on the plate
        val shiftX = if (placed.isEmpty()) 0 else (gw - (bx1 - bx0)) / 2 - bx0
        val shiftY = if (placed.isEmpty()) 0 else (gh - (by1 - by0)) / 2 - by0
        // the grid is a hair smaller than the bed; spread the remainder evenly
        val padX = (bedW - gw * cs) / 2; val padY = (bedD - gh * cs) / 2
        val byId = HashMap<Long, PlateObject>()
        for (p in placed) {
            val x = (p.gx + shiftX) * cs + padX + p.shape.ox
            val y = (p.gy + shiftY) * cs + padY + p.shape.oy
            byId[p.obj.id] = p.obj.copy(rotZ = p.shape.rot, x = x, y = y)
        }
        return Result(objects.map { byId[it.id] ?: it }, notFitting)
    }

    /** True when the grown shape at (gx, gy) touches nothing already placed (the grown part may hang off the bed edge). */
    private fun fits(s: Shape, gx: Int, gy: Int, gw: Int, gh: Int, pre: Array<IntArray>): Boolean {
        for (i in s.grown.indices) {
            val r = gy - s.g + i
            if (r < 0 || r >= gh) continue
            val p = pre[r]; val runs = s.grown[i]
            var k = 0
            while (k < runs.size) {
                val a = (gx - s.g + runs[k]).coerceIn(0, gw)
                val b = (gx - s.g + runs[k + 1]).coerceIn(0, gw)
                if (b > a && p[b] - p[a] != 0) return false
                k += 2
            }
        }
        return true
    }

    /** Rasterises the object's footprint at [rot] onto cells of [cs] mm. */
    private fun shape(o: PlateObject, rot: Float, cs: Float, grow: Int): Shape {
        val t = o.mesh.triangles
        val r = Math.toRadians(rot.toDouble())
        val c = cos(r).toFloat() * o.scale; val s = sin(r).toFloat() * o.scale
        val nv = t.size / 3
        if (nv == 0) return Shape(rot, 1, 1, arrayOf(intArrayOf(0, 1)), arrayOf(intArrayOf(0, 1)), 0, 0f, 0f, 1)
        val xs = FloatArray(nv); val ys = FloatArray(nv)
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in 0 until nv) {
            val x = t[i * 3]; val y = t[i * 3 + 1]
            xs[i] = x * c - y * s; ys[i] = x * s + y * c
            x0 = min(x0, xs[i]); x1 = max(x1, xs[i]); y0 = min(y0, ys[i]); y1 = max(y1, ys[i])
        }
        val w = max(1, ceil((x1 - x0) / cs).toInt())
        val h = max(1, ceil((y1 - y0) / cs).toInt())
        val m = Array(h) { BooleanArray(w) }
        fun mark(x: Float, y: Float) {
            val i = ((x - x0) / cs).toInt().coerceIn(0, w - 1); val j = ((y - y0) / cs).toInt().coerceIn(0, h - 1)
            m[j][i] = true
        }
        var k = 0
        while (k + 2 < nv) {
            val ax = xs[k]; val ay = ys[k]; val bx = xs[k + 1]; val by = ys[k + 1]; val qx = xs[k + 2]; val qy = ys[k + 2]
            k += 3
            // vertices and edge midpoints, so slivers thinner than a cell still count
            mark(ax, ay); mark(bx, by); mark(qx, qy)
            mark((ax + bx) / 2, (ay + by) / 2); mark((bx + qx) / 2, (by + qy) / 2); mark((qx + ax) / 2, (qy + ay) / 2)
            val d = (bx - ax) * (qy - ay) - (by - ay) * (qx - ax)
            if (abs(d) < 1e-9f) continue
            val i0 = ((min(ax, min(bx, qx)) - x0) / cs).toInt().coerceIn(0, w - 1)
            val i1 = ((max(ax, max(bx, qx)) - x0) / cs).toInt().coerceIn(0, w - 1)
            val j0 = ((min(ay, min(by, qy)) - y0) / cs).toInt().coerceIn(0, h - 1)
            val j1 = ((max(ay, max(by, qy)) - y0) / cs).toInt().coerceIn(0, h - 1)
            for (j in j0..j1) {
                val py = y0 + (j + 0.5f) * cs
                for (i in i0..i1) {
                    if (m[j][i]) continue
                    val px = x0 + (i + 0.5f) * cs
                    val e1 = (bx - ax) * (py - ay) - (by - ay) * (px - ax)
                    val e2 = (qx - bx) * (py - by) - (qy - by) * (px - bx)
                    val e3 = (ax - qx) * (py - qy) - (ay - qy) * (px - qx)
                    if ((e1 >= 0 && e2 >= 0 && e3 >= 0) || (e1 <= 0 && e2 <= 0 && e3 <= 0)) m[j][i] = true
                }
            }
        }
        var area = 0
        val runs = Array(h) { j -> rowRuns(m[j]).also { rr -> var q = 0; while (q < rr.size) { area += rr[q + 1] - rr[q]; q += 2 } } }
        // grow by the spacing: square dilation (rows ±grow, runs ±grow), merged
        val grown = Array(h + 2 * grow) { gi ->
            val acc = ArrayList<IntArray>()
            for (j in (gi - 2 * grow).coerceAtLeast(0)..gi.coerceAtMost(h - 1)) {
                val rr = runs[j]; var q = 0
                while (q < rr.size) { acc += intArrayOf(rr[q], rr[q + 1] + 2 * grow); q += 2 }
            }
            merge(acc)
        }
        return Shape(rot, w, h, runs, grown, grow, -x0, -y0, area)
    }

    private fun rowRuns(row: BooleanArray): IntArray {
        val out = ArrayList<Int>()
        var i = 0
        while (i < row.size) {
            if (!row[i]) { i++; continue }
            val a = i
            while (i < row.size && row[i]) i++
            out += a; out += i
        }
        return out.toIntArray()
    }

    private fun merge(runs: List<IntArray>): IntArray {
        if (runs.isEmpty()) return IntArray(0)
        val sorted = runs.sortedBy { it[0] }
        val out = ArrayList<Int>()
        var a = sorted[0][0]; var b = sorted[0][1]
        for (k in 1 until sorted.size) {
            val r = sorted[k]
            if (r[0] <= b) b = max(b, r[1]) else { out += a; out += b; a = r[0]; b = r[1] }
        }
        out += a; out += b
        return out.toIntArray()
    }

    private fun norm(d: Float) = ((d % 360f) + 360f) % 360f

    // ------------------------------------------------------------------ outlines

    // The convex hull of a mesh's XY outline, in mesh units (unscaled). Cached per mesh, because the
    // renderer asks for exact bounds every frame to colour off-plate objects.
    private val hullCache = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Mesh, List<FloatArray>>())

    private fun rawHull(m: Mesh): List<FloatArray> = hullCache.getOrPut(m) { computeHull(m) }

    private fun hull(o: PlateObject): List<FloatArray> {
        val h = rawHull(o.mesh)
        if (o.scale == 1f) return h
        return h.map { floatArrayOf(it[0] * o.scale, it[1] * o.scale) }
    }

    private fun computeHull(m: Mesh): List<FloatArray> {
        val t = m.triangles
        val n = t.size / 3
        val step = max(1, n / 20000)            // subsample huge meshes; the hull barely changes
        val pts = ArrayList<FloatArray>(n / step + 1)
        var i = 0
        while (i < n) { pts.add(floatArrayOf(t[i * 3], t[i * 3 + 1])); i += step }
        if (pts.size < 3) return pts
        pts.sortWith(compareBy<FloatArray> { it[0] }.thenBy { it[1] })
        fun cross(a: FloatArray, b: FloatArray, c: FloatArray) = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        val lower = ArrayList<FloatArray>(); val upper = ArrayList<FloatArray>()
        for (p in pts) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) lower.removeAt(lower.size - 1); lower.add(p) }
        for (p in pts.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) upper.removeAt(upper.size - 1); upper.add(p) }
        lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /**
     * Exact XY bounds of an object on the bed (min x, min y, max x, max y), from its rotated outline.
     * The renderer uses this for the "off the plate" colour, so it agrees with what arrange computed -
     * a rotated mesh bounding box is much bigger than the real outline at angles like 45 degrees.
     */
    fun worldBounds(o: PlateObject): FloatArray {
        val h = rawHull(o.mesh)
        if (h.isEmpty()) return floatArrayOf(o.x, o.y, o.x, o.y)
        val r = Math.toRadians(o.rotZ.toDouble())
        val c = cos(r).toFloat() * o.scale; val s = sin(r).toFloat() * o.scale
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (p in h) {
            val x = p[0] * c - p[1] * s; val y = p[0] * s + p[1] * c
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
        }
        return floatArrayOf(o.x + x0, o.y + y0, o.x + x1, o.y + y1)
    }

    /**
     * Like Bambu Studio, keep the object as the user placed it unless turning it really pays off.
     * Shapes such as an L or a triangle have an odd minimum-area angle (often ~45 degrees) that saves
     * almost nothing and looks wrong, so we only turn when the footprint shrinks by 15% or more.
     */
    fun worthwhileRotation(o: PlateObject): Float {
        val h = hull(o)
        if (h.size < 3) return o.rotZ
        val cur = footprintFromHull(h, o.rotZ).let { it.first * it.second }
        val best = bestRotation(o)
        val bestArea = footprintFromHull(h, best).let { it.first * it.second }
        return if (bestArea < cur * 0.85f) best else o.rotZ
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
        return norm(bestDeg)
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
}
