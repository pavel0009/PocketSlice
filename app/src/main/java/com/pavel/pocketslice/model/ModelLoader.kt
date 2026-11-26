package com.pavel.pocketslice.model

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

data class LoadedObject(val name: String, val mesh: Mesh)

/** Loads STL (binary + ASCII) and 3MF (incl. Bambu Studio projects with component objects). */
object ModelLoader {

    fun load(name: String, bytes: ByteArray): List<LoadedObject> {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".3mf") -> load3mf(bytes, name)
            lower.endsWith(".stl") -> listOf(LoadedObject(name.substringBeforeLast('.'), loadStl(bytes)))
            isZip(bytes) -> load3mf(bytes, name)
            else -> listOf(LoadedObject(name.substringBeforeLast('.'), loadStl(bytes)))
        }
    }

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    // ---------------------------------------------------------------- STL

    fun loadStl(bytes: ByteArray): Mesh {
        if (bytes.size >= 84) {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val count = bb.getInt(80).toLong() and 0xffffffffL
            if (84 + count * 50 == bytes.size.toLong()) return binaryStl(bb, count.toInt())
        }
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.US_ASCII).trimStart()
        if (head.startsWith("solid") && String(bytes, Charsets.US_ASCII).contains("facet")) {
            return asciiStl(String(bytes, Charsets.US_ASCII))
        }
        // Some exporters write a wrong triangle count; read as many as fit.
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return binaryStl(bb, ((bytes.size - 84) / 50).coerceAtLeast(0))
    }

    private fun binaryStl(bb: ByteBuffer, count: Int): Mesh {
        val out = FloatArray(count * 9)
        var p = 84
        var o = 0
        repeat(count) {
            p += 12 // skip normal
            for (k in 0 until 9) { out[o++] = bb.getFloat(p); p += 4 }
            p += 2
        }
        return Mesh(out)
    }

    private fun asciiStl(text: String): Mesh {
        val values = ArrayList<Float>()
        val re = Regex("""vertex\s+(\S+)\s+(\S+)\s+(\S+)""")
        for (m in re.findAll(text)) {
            values.add(m.groupValues[1].toFloat())
            values.add(m.groupValues[2].toFloat())
            values.add(m.groupValues[3].toFloat())
        }
        val n = values.size - values.size % 9
        return Mesh(FloatArray(n) { values[it] })
    }

    // ---------------------------------------------------------------- 3MF

    private class ObjDef(
        val name: String,
        val vertices: FloatArray?,
        val triangles: IntArray?,
        val components: List<Pair<String, Pair<String, FloatArray>>>, // (path, (id, transform))
    )

    private fun load3mf(bytes: ByteArray, fileName: String): List<LoadedObject> {
        val models = HashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory && e.name.endsWith(".model", ignoreCase = true)) {
                    models["/" + e.name.trimStart('/')] = zis.readBytes()
                }
            }
        }
        val rootPath = models.keys.firstOrNull { it.equals("/3D/3dmodel.model", true) }
            ?: models.keys.firstOrNull() ?: error("No model in 3MF")

        val objects = HashMap<String, ObjDef>() // key "path#id"
        var build: List<Pair<String, FloatArray>> = emptyList()
        var unitScale = 1f
        for ((path, data) in models) {
            val (defs, items) = parseModel(data.inputStream(), path) { u -> if (path == rootPath) unitScale = u }
            objects.putAll(defs)
            if (path == rootPath) build = items
        }

        fun collect(key: String, m: FloatArray, out: ArrayList<Float>, depth: Int = 0) {
            val def = objects[key] ?: return
            if (depth > 16) return
            if (def.vertices != null && def.triangles != null) {
                val v = def.vertices
                for (t in def.triangles) {
                    val x = v[t * 3]; val y = v[t * 3 + 1]; val z = v[t * 3 + 2]
                    out.add(m[0] * x + m[4] * y + m[8] * z + m[12])
                    out.add(m[1] * x + m[5] * y + m[9] * z + m[13])
                    out.add(m[2] * x + m[6] * y + m[10] * z + m[14])
                }
            }
            for ((cpath, ref) in def.components) {
                collect("$cpath#${ref.first}", mul(m, ref.second), out, depth + 1)
            }
        }

        val result = ArrayList<LoadedObject>()
        val items = build.ifEmpty { objects.keys.filter { it.startsWith(rootPath) }.map { it.substringAfter('#') to identity() } }
        for ((id, tr) in items) {
            val key = "$rootPath#$id"
            val out = ArrayList<Float>()
            collect(key, tr, out)
            if (out.isNotEmpty()) {
                // 3MF coordinates are in the file's unit (Onshape often writes metres); the app works in mm.
                if (unitScale != 1f) for (i in out.indices) out[i] = out[i] * unitScale
                val name = objects[key]?.name?.ifEmpty { null } ?: "${fileName.substringBeforeLast('.')}_$id"
                result.add(LoadedObject(name, Mesh(out.toFloatArray())))
            }
        }
        if (result.isEmpty()) error("3MF contains no printable meshes")
        return result
    }

    /** 3MF unit attribute → millimetres per unit. */
    private fun unitToMm(u: String?): Float = when (u?.trim()?.lowercase()) {
        "micron" -> 0.001f
        "centimeter" -> 10f
        "inch" -> 25.4f
        "foot" -> 304.8f
        "meter" -> 1000f
        else -> 1f   // "millimeter" (the default)
    }

    private fun parseModel(input: InputStream, path: String, onUnit: (Float) -> Unit = {}):
        Pair<Map<String, ObjDef>, List<Pair<String, FloatArray>>> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        val defs = HashMap<String, ObjDef>()
        val build = ArrayList<Pair<String, FloatArray>>()

        var curId: String? = null
        var curName = ""
        var verts = ArrayList<Float>()
        var tris = ArrayList<Int>()
        var comps = ArrayList<Pair<String, Pair<String, FloatArray>>>()
        var inBuild = false

        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                when (p.name.substringAfter(':')) {
                    "model" -> onUnit(unitToMm(p.getAttributeValue(null, "unit")))
                    "object" -> {
                        curId = p.getAttributeValue(null, "id")
                        curName = p.getAttributeValue(null, "name") ?: ""
                        verts = ArrayList(); tris = ArrayList(); comps = ArrayList()
                    }
                    "vertex" -> {
                        verts.add(p.getAttributeValue(null, "x").toFloat())
                        verts.add(p.getAttributeValue(null, "y").toFloat())
                        verts.add(p.getAttributeValue(null, "z").toFloat())
                    }
                    "triangle" -> {
                        tris.add(p.getAttributeValue(null, "v1").toInt())
                        tris.add(p.getAttributeValue(null, "v2").toInt())
                        tris.add(p.getAttributeValue(null, "v3").toInt())
                    }
                    "component" -> {
                        val cpath = attr(p, "path") ?: path
                        comps.add(("/" + cpath.trimStart('/')) to
                            (p.getAttributeValue(null, "objectid") to parseTransform(p.getAttributeValue(null, "transform"))))
                    }
                    "build" -> inBuild = true
                    "item" -> if (inBuild) {
                        build.add(p.getAttributeValue(null, "objectid") to parseTransform(p.getAttributeValue(null, "transform")))
                    }
                }
            } else if (p.eventType == XmlPullParser.END_TAG) {
                when (p.name.substringAfter(':')) {
                    "object" -> {
                        val id = curId ?: continue
                        defs["$path#$id"] = ObjDef(
                            curName,
                            if (verts.isEmpty()) null else verts.toFloatArray(),
                            if (tris.isEmpty()) null else tris.toIntArray(),
                            comps,
                        )
                        curId = null
                    }
                    "build" -> inBuild = false
                }
            }
        }
        return defs to build
    }

    /** Component paths use the production extension's "p:path" attribute. */
    private fun attr(p: XmlPullParser, local: String): String? {
        for (i in 0 until p.attributeCount) {
            if (p.getAttributeName(i).substringAfter(':') == local) return p.getAttributeValue(i)
        }
        return null
    }

    /** 3MF "m00 m01 m02 m10 m11 m12 m20 m21 m22 m30 m31 m32" → column-major 4x4. */
    private fun parseTransform(s: String?): FloatArray {
        if (s.isNullOrBlank()) return identity()
        val v = s.trim().split(Regex("\\s+")).map { it.toFloat() }
        if (v.size != 12) return identity()
        return floatArrayOf(
            v[0], v[1], v[2], 0f,
            v[3], v[4], v[5], 0f,
            v[6], v[7], v[8], 0f,
            v[9], v[10], v[11], 1f,
        )
    }

    private fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    private fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (c in 0..3) for (row in 0..3) {
            var s = 0f
            for (k in 0..3) s += a[k * 4 + row] * b[c * 4 + k]
            r[c * 4 + row] = s
        }
        return r
    }
}
