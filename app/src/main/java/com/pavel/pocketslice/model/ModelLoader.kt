package com.pavel.pocketslice.model

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

data class LoadedObject(
    val name: String,
    val mesh: Mesh,
    /** Filament (1-based) the project assigns to this object; 0 = not set. */
    val extruder: Int = 0,
    /** Settings that came inside the file (Bambu Studio / OrcaSlicer projects), shared by its objects. */
    val project: ProjectSettings? = null,
    /** Uniform scale the project put on this object (e.g. 1.0714 = 107.14 %); the mesh is at 100 %. */
    val scale: Float = 1f,
)

/**
 * Print settings saved in a Bambu Studio / OrcaSlicer .3mf project (Metadata/project_settings.config
 * and model_settings.config): which presets the designer used and what they changed.
 */
data class ProjectSettings(
    val fileName: String,
    val printerPreset: String?,
    val processPreset: String?,
    /** Process keys the designer changed from the system preset, with their values (String or JSONArray). */
    val processChanges: Map<String, Any>,
    /** Filament presets and colours (#RRGGBB), in slot order. */
    val filaments: List<Pair<String, String>>,
    /** Plate type, e.g. "Textured PEI Plate". */
    val bedType: String?,
    /** Settings set on a single object in the project (e.g. supports only for that model). */
    val objectChanges: Map<String, String>,
) {
    val changeCount get() = processChanges.size + objectChanges.size
}

/** Loads STL (binary + ASCII) and 3MF (incl. Bambu Studio projects with component objects). */
object ModelLoader {

    fun load(name: String, bytes: ByteArray): List<LoadedObject> {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".3mf") -> load3mf(bytes, name)
            lower.endsWith(".stl") -> listOf(LoadedObject(name.substringBeforeLast('.'), loadStl(bytes)))
            isZip(bytes) -> load3mf(bytes, name)
            looksLikeStl(bytes) -> listOf(LoadedObject(name.substringBeforeLast('.'), loadStl(bytes)))
            else -> error("$name is not an STL or 3MF model")
        }
    }

    /** Binary STL (size matches its triangle count) or ASCII STL ("solid ... facet"). */
    private fun looksLikeStl(b: ByteArray): Boolean {
        if (b.size >= 84) {
            val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(80).toLong() and 0xffffffffL
            if (84 + n * 50 == b.size.toLong()) return true
        }
        val head = String(b, 0, minOf(b.size, 1024), Charsets.US_ASCII).trimStart()
        return head.startsWith("solid") && head.contains("facet")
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
        val values = FloatList()
        val re = Regex("""vertex\s+(\S+)\s+(\S+)\s+(\S+)""")
        for (m in re.findAll(text)) {
            values.add(m.groupValues[1].toFloat())
            values.add(m.groupValues[2].toFloat())
            values.add(m.groupValues[3].toFloat())
        }
        val all = values.toArray()
        return Mesh(all.copyOf(all.size - all.size % 9))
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
        var projectJson: org.json.JSONObject? = null
        var modelSettings: Map<String, Map<String, String>>? = null
        ZipInputStream(bytes.inputStream()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory && e.name.endsWith(".model", ignoreCase = true)) {
                    models["/" + e.name.trimStart('/')] = zis.readBytes()
                } else if (e.name.endsWith("project_settings.config", true)) {
                    projectJson = runCatching { org.json.JSONObject(String(zis.readBytes())) }.getOrNull()
                } else if (e.name.endsWith("model_settings.config", true)) {
                    modelSettings = runCatching { parseModelSettings(zis.readBytes()) }.getOrNull()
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

        fun collect(key: String, m: FloatArray, out: FloatList, depth: Int = 0) {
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

        val objectMeta = modelSettings.orEmpty()
        val project = projectJson?.let { projectSettings(it, objectMeta, fileName) }
        val result = ArrayList<LoadedObject>()
        val items = build.ifEmpty { objects.keys.filter { it.startsWith(rootPath) }.map { it.substringAfter('#') to identity() } }
        for ((id, tr) in items) {
            val key = "$rootPath#$id"
            val out = FloatList()
            collect(key, tr, out)
            if (out.size > 0) {
                // 3MF coordinates are in the file's unit (Onshape often writes metres); the app works in mm.
                if (unitScale != 1f) out.scale(unitScale)
                val name = objects[key]?.name?.ifEmpty { null } ?: "${fileName.substringBeforeLast('.')}_$id"
                val meta = objectMeta[id].orEmpty()
                // Keep the project's uniform scale as the object's scale (shown as e.g. 107.14 % like Bambu Studio)
                // instead of baking it into the mesh.
                val s = uniformScale(tr)
                if (s != 1f) out.scale(1f / s)
                result.add(LoadedObject(name, Mesh(out.toArray()), meta["extruder"]?.toIntOrNull() ?: 0, project, s))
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
        var verts = FloatList()
        var tris = IntList()
        var comps = ArrayList<Pair<String, Pair<String, FloatArray>>>()
        var inBuild = false

        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                when (p.name.substringAfter(':')) {
                    "model" -> onUnit(unitToMm(p.getAttributeValue(null, "unit")))
                    "object" -> {
                        curId = p.getAttributeValue(null, "id")
                        curName = p.getAttributeValue(null, "name") ?: ""
                        verts = FloatList(); tris = IntList(); comps = ArrayList()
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
                            if (verts.size == 0) null else verts.toArray(),
                            if (tris.size == 0) null else tris.toArray(),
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

    // ---------------------------------------------------------------- project settings

    /** Keys that describe the preset itself, the plate or the app - never copied as "changes". */
    private val skipKeys = setOf(
        "name", "inherits", "from", "version", "print_settings_id", "printer_settings_id", "filament_settings_id",
        "compatible_printers", "compatible_printers_condition", "compatible_prints", "compatible_prints_condition",
        "wipe_tower_x", "wipe_tower_y", "different_settings_to_system", "print_compatible_printers",
        "curr_bed_type", "default_print_profile", "default_filament_profile",
    )

    private fun projectSettings(j: org.json.JSONObject, objects: Map<String, Map<String, String>>, fileName: String): ProjectSettings {
        // different_settings_to_system: [process keys, filament 1 keys, ..., printer keys], each "a;b;c"
        val diff = j.optJSONArray("different_settings_to_system")
        val processKeys = diff?.optString(0).orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() && it !in skipKeys }
        val changes = LinkedHashMap<String, Any>()
        for (k in processKeys) if (j.has(k)) changes[k] = j.get(k)
        val names = j.optJSONArray("filament_settings_id")
        val colours = j.optJSONArray("filament_colour")
        val filaments = (0 until (names?.length() ?: 0)).map { i ->
            names!!.optString(i) to (colours?.optString(i)?.takeIf { it.startsWith("#") }?.take(7) ?: "#FFFFFF")
        }
        // per-object settings: only when the whole project is one object, so it is the same as a global setting
        val objectChanges = if (objects.size == 1)
            objects.values.first().filterKeys { it !in skipKeys && it != "extruder" && it != "name" && !it.startsWith("source_") }
        else emptyMap()
        return ProjectSettings(
            fileName = fileName,
            printerPreset = j.optString("printer_settings_id").ifEmpty { null },
            processPreset = j.optString("print_settings_id").ifEmpty { null },
            processChanges = changes,
            filaments = filaments,
            bedType = j.optString("curr_bed_type").ifEmpty { null },
            objectChanges = objectChanges,
        )
    }

    /** Metadata/model_settings.config → object id → its metadata (name, extruder, per-object settings). */
    private fun parseModelSettings(bytes: ByteArray): Map<String, Map<String, String>> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(bytes.inputStream(), null)
        val out = HashMap<String, HashMap<String, String>>()
        var obj: HashMap<String, String>? = null
        var depth = 0   // 0 = directly in <object>, >0 = inside <part>/<volume>
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "object" -> { obj = HashMap(); out[p.getAttributeValue(null, "id") ?: ""] = obj; depth = 0 }
                    "part", "volume" -> depth++
                    "metadata" -> obj?.let { o ->
                        val k = p.getAttributeValue(null, "key") ?: return@let
                        val v = p.getAttributeValue(null, "value") ?: return@let
                        if (depth == 0) o[k] = v
                        else if (k == "extruder" && "extruder" !in o) o[k] = v   // object without its own: first part's
                    }
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "object" -> obj = null
                    "part", "volume" -> depth--
                }
            }
        }
        return out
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

    /** Scale factor of a transform whose 3 axes are scaled equally (rotation allowed); 1 otherwise. */
    private fun uniformScale(m: FloatArray): Float {
        fun len(c: Int) = kotlin.math.sqrt(m[c * 4] * m[c * 4] + m[c * 4 + 1] * m[c * 4 + 1] + m[c * 4 + 2] * m[c * 4 + 2])
        val a = len(0); val b = len(1); val c = len(2)
        if (a < 0.001f || a > 1000f) return 1f
        if (kotlin.math.abs(a - b) > a * 1e-3f || kotlin.math.abs(a - c) > a * 1e-3f) return 1f
        return if (kotlin.math.abs(a - 1f) < 1e-4f) 1f else a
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

/**
 * Growable primitive arrays: a 3MF with a million triangles needs ~35 MB this way instead of
 * several hundred MB of boxed Floats/Ints in ArrayLists (which ran phones out of memory).
 */
internal class FloatList(cap: Int = 1024) {
    private var a = FloatArray(cap)
    var size = 0; private set
    fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun scale(f: Float) { for (i in 0 until size) a[i] *= f }
    fun toArray(): FloatArray = a.copyOf(size)
}

internal class IntList(cap: Int = 1024) {
    private var a = IntArray(cap)
    var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    fun toArray(): IntArray = a.copyOf(size)
}
