package com.pavel.pocketslice.model

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Triangle soup: 9 floats per triangle (3 vertices × xyz). */
class Mesh(val triangles: FloatArray) {
    val triangleCount get() = triangles.size / 9

    val min = FloatArray(3) { Float.MAX_VALUE }
    val max = FloatArray(3) { -Float.MAX_VALUE }

    init {
        var i = 0
        while (i < triangles.size) {
            for (a in 0..2) {
                min[a] = min(min[a], triangles[i + a])
                max[a] = max(max[a], triangles[i + a])
            }
            i += 3
        }
    }

    /** Same as libslic3r's ModelObject::center_around_origin(): bbox centre moved to (0,0,0). */
    fun centeredAroundOrigin(): Mesh {
        val c = FloatArray(3) { (min[it] + max[it]) / 2f }
        val out = triangles.copyOf()
        for (i in out.indices) out[i] -= c[i % 3]
        return Mesh(out)
    }

    /** Rotated copy around a principal axis (degrees), re-centred so it can sit on the bed again. */
    fun rotated(axis: Char, degrees: Float): Mesh = when (axis.uppercaseChar()) {
        'X' -> rotatedAround(1f, 0f, 0f, degrees)
        'Y' -> rotatedAround(0f, 1f, 0f, degrees)
        else -> rotatedAround(0f, 0f, 1f, degrees)
    }

    /** Rotated copy around an arbitrary unit axis through the mesh centre (Rodrigues' formula). */
    fun rotatedAround(ux: Float, uy: Float, uz: Float, degrees: Float): Mesh {
        val r = Math.toRadians(degrees.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat(); val t = 1 - c
        val m00 = c + ux * ux * t;      val m01 = ux * uy * t - uz * s; val m02 = ux * uz * t + uy * s
        val m10 = uy * ux * t + uz * s; val m11 = c + uy * uy * t;      val m12 = uy * uz * t - ux * s
        val m20 = uz * ux * t - uy * s; val m21 = uz * uy * t + ux * s; val m22 = c + uz * uz * t
        val out = triangles.copyOf()
        var i = 0
        while (i < out.size) {
            val x = out[i]; val y = out[i + 1]; val z = out[i + 2]
            out[i] = m00 * x + m01 * y + m02 * z
            out[i + 1] = m10 * x + m11 * y + m12 * z
            out[i + 2] = m20 * x + m21 * y + m22 * z
            i += 3
        }
        return Mesh(out).centeredAroundOrigin()
    }

    /** Rotates the mesh so the face with (local) normal n points straight down onto the plate. */
    fun layOn(nx: Float, ny: Float, nz: Float): Mesh {
        val l = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
        if (l < 1e-9f) return this
        val x = nx / l; val y = ny / l; val z = nz / l
        // rotate n onto (0, 0, -1): axis = n x (0,0,-1) = (-y, x, 0), angle = acos(n . (0,0,-1)) = acos(-z)
        val ax = -y; val ay = x
        val al = kotlin.math.sqrt(ax * ax + ay * ay)
        if (al < 1e-6f) return if (z < 0) this else rotatedAround(1f, 0f, 0f, 180f)
        val deg = Math.toDegrees(kotlin.math.acos((-z).coerceIn(-1f, 1f).toDouble())).toFloat()
        return rotatedAround(ax / al, ay / al, 0f, deg)
    }

    /** A flat region of the mesh: its triangles (9 floats each) and its outward normal. */
    class FlatFace(val normal: FloatArray, val area: Float, val triangles: FloatArray)

    /**
     * Flat regions the object could be laid on: coplanar triangles grouped by normal
     * direction and plane offset, keeping only regions big enough to matter. Largest first.
     */
    fun flatFaces(maxFaces: Int = 24): List<FlatFace> {
        class G(var area: Float, val n: FloatArray, val tris: ArrayList<Int>)
        val groups = HashMap<Long, G>()
        var total = 0f
        var i = 0
        val t = triangles
        while (i < t.size) {
            val ux = t[i + 3] - t[i]; val uy = t[i + 4] - t[i + 1]; val uz = t[i + 5] - t[i + 2]
            val vx = t[i + 6] - t[i]; val vy = t[i + 7] - t[i + 1]; val vz = t[i + 8] - t[i + 2]
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            val len = kotlin.math.sqrt(cx * cx + cy * cy + cz * cz)
            if (len > 1e-12f) {
                val nx = cx / len; val ny = cy / len; val nz = cz / len
                val d = nx * t[i] + ny * t[i + 1] + nz * t[i + 2]          // plane offset
                val key = ((Math.round(nx * 40) + 64L) shl 48) or ((Math.round(ny * 40) + 64L) shl 40) or
                    ((Math.round(nz * 40) + 64L) shl 32) or ((Math.round(d * 5) + 1_000_000L) and 0xffffffffL)
                val g = groups.getOrPut(key) { G(0f, FloatArray(3), ArrayList()) }
                g.area += len / 2; total += len / 2
                g.n[0] += nx * len; g.n[1] += ny * len; g.n[2] += nz * len
                g.tris.add(i)
            }
            i += 9
        }
        val minArea = maxOf(total * 0.01f, 4f)
        return groups.values.filter { it.area >= minArea }.sortedByDescending { it.area }.take(maxFaces).map { g ->
            val l = kotlin.math.sqrt(g.n[0] * g.n[0] + g.n[1] * g.n[1] + g.n[2] * g.n[2])
            val n = floatArrayOf(g.n[0] / l, g.n[1] / l, g.n[2] / l)
            val out = FloatArray(g.tris.size * 9)
            var o = 0
            for (start in g.tris) for (k in 0 until 9) out[o++] = t[start + k]
            FlatFace(n, g.area, out)
        }
    }

    /** Normal of the largest flat area (faces grouped by direction): what "auto lay flat" puts down. */
    fun bestFlatNormal(): FloatArray {
        data class Acc(var area: Float, val n: FloatArray)
        val groups = HashMap<Long, Acc>()
        var i = 0
        while (i < triangles.size) {
            val t = triangles
            val ux = t[i + 3] - t[i]; val uy = t[i + 4] - t[i + 1]; val uz = t[i + 5] - t[i + 2]
            val vx = t[i + 6] - t[i]; val vy = t[i + 7] - t[i + 1]; val vz = t[i + 8] - t[i + 2]
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            val len = kotlin.math.sqrt(cx * cx + cy * cy + cz * cz)
            if (len > 1e-12f) {
                val nx = cx / len; val ny = cy / len; val nz = cz / len
                // ~2 degree buckets
                val key = (Math.round(nx * 30) + 64L) * 1_000_000L + (Math.round(ny * 30) + 64L) * 1_000L + (Math.round(nz * 30) + 64L)
                val a = groups.getOrPut(key) { Acc(0f, FloatArray(3)) }
                a.area += len / 2
                a.n[0] += nx * len; a.n[1] += ny * len; a.n[2] += nz * len
            }
            i += 9
        }
        val best = groups.values.maxByOrNull { it.area } ?: return floatArrayOf(0f, 0f, -1f)
        return best.n
    }

    /** Writes a binary STL (what the native slicer reads). */
    fun writeBinaryStl(file: File) {
        BufferedOutputStream(FileOutputStream(file)).use { os ->
            os.write(ByteArray(80))
            val bb = ByteBuffer.allocate(4 + triangleCount * 50).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(triangleCount)
            var i = 0
            while (i < triangles.size) {
                val n = faceNormal(triangles, i)
                bb.putFloat(n[0]); bb.putFloat(n[1]); bb.putFloat(n[2])
                for (k in 0 until 9) bb.putFloat(triangles[i + k])
                bb.putShort(0)
                i += 9
            }
            os.write(bb.array())
        }
    }

    companion object {
        fun faceNormal(t: FloatArray, i: Int): FloatArray {
            val ux = t[i + 3] - t[i]; val uy = t[i + 4] - t[i + 1]; val uz = t[i + 5] - t[i + 2]
            val vx = t[i + 6] - t[i]; val vy = t[i + 7] - t[i + 1]; val vz = t[i + 8] - t[i + 2]
            var nx = uy * vz - uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            val l = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 0f) { nx /= l; ny /= l; nz /= l }
            return floatArrayOf(nx, ny, nz)
        }
    }
}

/**
 * An object on the build plate. The mesh is centred around the origin;
 * placement is position (mm, bed coordinates), Z rotation (degrees) and uniform scale.
 * The engine receives the same transform, so what you see is what gets sliced.
 */
data class PlateObject(
    val id: Long,
    val name: String,
    val mesh: Mesh,
    val x: Float,
    val y: Float,
    val rotZ: Float = 0f,
    val scale: Float = 1f,
) {
    /** Column-major 4x4 transform: T(x, y, z) · Rz · S, with z putting the object on the bed. */
    fun transform(): FloatArray {
        val r = Math.toRadians(rotZ.toDouble())
        val c = cos(r).toFloat() * scale
        val s = sin(r).toFloat() * scale
        val z = -mesh.min[2] * scale
        return floatArrayOf(
            c, s, 0f, 0f,
            -s, c, 0f, 0f,
            0f, 0f, scale, 0f,
            x, y, z, 1f,
        )
    }

    /** XY footprint radius (used by the simple arrange). */
    fun footprintRadius(): Float {
        val dx = mesh.max[0] - mesh.min[0]
        val dy = mesh.max[1] - mesh.min[1]
        return kotlin.math.sqrt(dx * dx + dy * dy) / 2f * scale
    }

    val sizeX get() = (mesh.max[0] - mesh.min[0]) * scale
    val sizeY get() = (mesh.max[1] - mesh.min[1]) * scale
    val sizeZ get() = (mesh.max[2] - mesh.min[2]) * scale
}
