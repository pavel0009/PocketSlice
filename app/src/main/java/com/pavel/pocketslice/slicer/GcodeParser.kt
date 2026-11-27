package com.pavel.pocketslice.slicer

import java.io.File
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Feature types, coloured like Bambu Studio's preview "Line type" legend. */
enum class Feature(val label: String, val color: Int) {
    OUTER_WALL("Outer wall", 0xFFFF7F00.toInt()),
    INNER_WALL("Inner wall", 0xFFFFE64D.toInt()),
    OVERHANG_WALL("Overhang wall", 0xFF1919FF.toInt()),
    SPARSE_INFILL("Sparse infill", 0xFFB03029.toInt()),
    INTERNAL_SOLID("Internal solid infill", 0xFF9654CC.toInt()),
    TOP_SURFACE("Top surface", 0xFFF04040.toInt()),
    BOTTOM_SURFACE("Bottom surface", 0xFF6699FF.toInt()),
    BRIDGE("Bridge", 0xFF4D80BA.toInt()),
    GAP_FILL("Gap infill", 0xFFFFFFFF.toInt()),
    SKIRT_BRIM("Skirt / brim", 0xFF00876E.toInt()),
    SUPPORT("Support", 0xFF3E8E5A.toInt()),            // muted so the model stays readable behind it
    SUPPORT_INTERFACE("Support interface", 0xFF2C6E8A.toInt()),
    PRIME_TOWER("Prime tower", 0xFFB3D9B3.toInt()),
    OTHER("Other", 0xFF999999.toInt()),
    TRAVEL("Travel", 0xFF38485A.toInt());

    companion object {
        fun parse(name: String): Feature {
            val n = name.trim().lowercase()
            return when {
                n.startsWith("outer wall") || n.contains("perimeter") && n.contains("external") -> OUTER_WALL
                n.startsWith("overhang") -> OVERHANG_WALL
                n.startsWith("inner wall") || n == "perimeter" -> INNER_WALL
                n.startsWith("sparse infill") || n == "internal infill" -> SPARSE_INFILL
                n.startsWith("internal solid") || n == "solid infill" -> INTERNAL_SOLID
                n.startsWith("top surface") || n.startsWith("top solid") || n == "ironing" -> TOP_SURFACE
                n.startsWith("bottom surface") -> BOTTOM_SURFACE
                n.contains("bridge") -> BRIDGE
                n.startsWith("gap") -> GAP_FILL
                n.startsWith("skirt") || n.startsWith("brim") -> SKIRT_BRIM
                n.startsWith("support interface") || n.startsWith("support transition") -> SUPPORT_INTERFACE
                n.startsWith("support") -> SUPPORT
                n.contains("prime tower") || n.contains("wipe tower") -> PRIME_TOWER
                else -> OTHER
            }
        }
    }
}

/**
 * Parsed toolpaths. Segment i occupies seg[i*6 .. i*6+5] (x1 y1 z1 x2 y2 z2),
 * feature[i] is the Feature ordinal. Layer L spans segments layerStart[L] until layerStart[L+1].
 */
class GcodeToolpaths(
    val seg: FloatArray,
    val feature: ByteArray,
    val layerStart: IntArray,
    val layerZ: FloatArray,
    val stats: SliceStats,
    /** Filament (0-based, from T<n>) that printed segment i. */
    val tool: ByteArray = ByteArray(feature.size),
) {
    /** Number of different filaments that extrude something. */
    val toolCount: Int by lazy {
        val used = BooleanArray(16)
        for (i in tool.indices) if (feature[i].toInt() != Feature.TRAVEL.ordinal) used[tool[i].toInt().coerceIn(0, 15)] = true
        used.count { it }
    }
    val layerCount get() = layerZ.size
    val segmentCount get() = feature.size
}

data class SliceStats(
    val printTime: String? = null,
    val filamentGrams: String? = null,
    val filamentMeters: String? = null,
    val layers: Int = 0,
)

object GcodeParser {

    fun parse(file: File, includeTravel: Boolean = false): GcodeToolpaths {
        var seg = FloatArray(1 shl 18)
        var feat = ByteArray(1 shl 15)
        var tools = ByteArray(1 shl 15)
        var tool: Byte = 0
        var n = 0
        val layerStart = ArrayList<Int>()
        val layerZ = ArrayList<Float>()

        var x = 0f; var y = 0f; var z = 0f; var e = 0f
        var absXYZ = true; var absE = false
        var feature = Feature.OTHER
        var printTime: String? = null
        var grams: String? = null
        var meters: String? = null
        var lastLayerZ = -1f

        fun ensure() {
            if ((n + 1) * 6 > seg.size) seg = seg.copyOf(seg.size * 2)
            if (n + 1 > feat.size) feat = feat.copyOf(feat.size * 2)
            if (n + 1 > tools.size) tools = tools.copyOf(tools.size * 2)
        }

        fun startLayer(atZ: Float) {
            if (layerStart.isNotEmpty() && layerStart.last() == n) {
                layerZ[layerZ.size - 1] = atZ   // empty layer: just update its Z
            } else {
                layerStart.add(n); layerZ.add(atZ)
            }
            lastLayerZ = atZ
        }

        fun add(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, f: Feature) {
            ensure()
            val o = n * 6
            seg[o] = x1; seg[o + 1] = y1; seg[o + 2] = z1
            seg[o + 3] = x2; seg[o + 4] = y2; seg[o + 5] = z2
            feat[n] = f.ordinal.toByte()
            tools[n] = tool
            n++
        }

        file.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line[0] == ';') {
                    val c = line.substring(1).trim()
                    when {
                        c.startsWith("FEATURE:") -> feature = Feature.parse(c.substringAfter(':'))
                        c.startsWith("TYPE:") -> feature = Feature.parse(c.substringAfter(':'))
                        c.startsWith("Z_HEIGHT:") -> c.substringAfter(':').trim().toFloatOrNull()?.let { startLayer(it) }
                        c == "LAYER_CHANGE" -> startLayer(z)
                        c.startsWith("model printing time:") || c.startsWith("estimated printing time") -> {
                            printTime = c.substringAfter(if (c.contains("total estimated time:")) "total estimated time:" else ":")
                                .substringBefore(';').substringAfter('=').trim()
                        }
                        c.startsWith("total filament weight") -> grams = c.substringAfter(':').trim()
                        c.startsWith("total filament length") -> meters = c.substringAfter(':').trim()
                            .split(',').firstOrNull()?.toFloatOrNull()?.let { "%.2f".format(it / 1000f) }
                        c.startsWith("filament used [g]") -> grams = c.substringAfter('=').trim()
                    }
                    continue
                }
                val code = line.substringBefore(';').trim()
                if (code.isEmpty()) continue
                val parts = code.split(' ', '\t').filter { it.isNotEmpty() }
                val cmd = parts[0].uppercase()
                // tool change: T0..T15 (T255 / T1000 etc. are firmware specials, not filaments)
                if (cmd.length in 2..3 && cmd[0] == 'T') {
                    cmd.substring(1).toIntOrNull()?.let { if (it in 0..15) tool = it.toByte() }
                    continue
                }
                when (cmd) {
                    "G90" -> absXYZ = true
                    "G91" -> absXYZ = false
                    "M82" -> absE = true
                    "M83" -> absE = false
                    "G92" -> for (p in parts.drop(1)) {
                        val v = p.substring(1).toFloatOrNull() ?: continue
                        when (p[0].uppercaseChar()) { 'X' -> x = v; 'Y' -> y = v; 'Z' -> z = v; 'E' -> e = v }
                    }
                    "G0", "G1", "G2", "G3" -> {
                        var nx = x; var ny = y; var nz = z
                        var de = 0f
                        var hasE = false
                        var i = 0f; var j = 0f
                        for (p in parts.drop(1)) {
                            if (p.length < 2) continue
                            val v = p.substring(1).toFloatOrNull() ?: continue
                            when (p[0].uppercaseChar()) {
                                'X' -> nx = if (absXYZ) v else x + v
                                'Y' -> ny = if (absXYZ) v else y + v
                                'Z' -> nz = if (absXYZ) v else z + v
                                'E' -> { hasE = true; de = if (absE) v - e else v; if (absE) e = v }
                                'I' -> i = v
                                'J' -> j = v
                            }
                        }
                        val extruding = hasE && de > 0f && (nx != x || ny != y)
                        if (lastLayerZ < 0f && extruding) startLayer(nz)
                        val f = if (extruding) feature else Feature.TRAVEL
                        if (extruding || includeTravel) {
                            if ((cmd == "G2" || cmd == "G3") && (i != 0f || j != 0f)) {
                                // linearise the arc
                                val cx = x + i; val cy = y + j
                                val r = hypot(i, j)
                                val a0 = atan2(y - cy, x - cx)
                                var a1 = atan2(ny - cy, nx - cx)
                                val cw = cmd == "G2"
                                if (cw && a1 >= a0) a1 -= (2 * Math.PI).toFloat()
                                if (!cw && a1 <= a0) a1 += (2 * Math.PI).toFloat()
                                val steps = ceil(kotlin.math.abs(a1 - a0) * r / 1.0f).toInt().coerceIn(2, 64)
                                var px = x; var py = y; var pz = z
                                for (s in 1..steps) {
                                    val a = a0 + (a1 - a0) * s / steps
                                    val qx = if (s == steps) nx else cx + r * cos(a)
                                    val qy = if (s == steps) ny else cy + r * sin(a)
                                    val qz = z + (nz - z) * s / steps
                                    add(px, py, pz, qx, qy, qz, f)
                                    px = qx; py = qy; pz = qz
                                }
                            } else {
                                add(x, y, z, nx, ny, nz, f)
                            }
                        }
                        x = nx; y = ny; z = nz
                    }
                }
            }
        }
        if (layerStart.isEmpty()) { layerStart.add(0); layerZ.add(0f) }
        layerStart.add(n)
        return GcodeToolpaths(
            seg = seg.copyOf(n * 6),
            feature = feat.copyOf(n),
            tool = tools.copyOf(n),
            layerStart = layerStart.toIntArray(),
            layerZ = layerZ.toFloatArray(),
            stats = SliceStats(printTime, grams, meters, layerZ.size),
        )
    }
}
