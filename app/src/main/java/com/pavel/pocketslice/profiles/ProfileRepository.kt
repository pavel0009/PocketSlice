package com.pavel.pocketslice.profiles

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PresetRef(val name: String, val file: String, val extra: String = "", val color: String = "")

/** One printable machine variant (printer model + nozzle), e.g. "Bambu Lab A1 0.4 nozzle". */
class MachinePreset(
    val name: String,
    val file: String,
    val listsFile: String,
    val vendor: String,          // profile folder: BBL, Creality, Voron, ...
    val vendorName: String,      // display: "Bambu Lab", "Creality", ...
    val model: String,           // printer_model, e.g. "Bambu Lab A1"
    val modelId: String,         // Bambu model id, e.g. "N2S" (empty for others)
    val nozzle: String,
    val bedWidth: Float,
    val bedDepth: Float,
    val bedOriginX: Float,
    val bedOriginY: Float,
    val maxHeight: Float,
    val defaultProcess: String?,
    val defaultFilament: String?,
    val gcodeFlavor: String,
    val extruders: Int,
    private val loadLists: (MachinePreset) -> Pair<List<PresetRef>, List<PresetRef>>,
) {
    private val lists by lazy { loadLists(this) }
    val processes: List<PresetRef> get() = lists.first
    val filaments: List<PresetRef> get() = lists.second
    val isBambu: Boolean get() = vendor == "BBL"
    override fun equals(other: Any?) = other is MachinePreset && other.name == name
    override fun hashCode() = name.hashCode()
    override fun toString() = name
}

data class PrinterModel(val vendor: String, val vendorName: String, val name: String, val modelId: String,
                        val machines: List<MachinePreset>, val cover: String = "")

data class PrinterVendor(val id: String, val name: String, val models: List<PrinterModel>)

/**
 * The handful of settings shown in the quick panel, like Bambu Studio's
 * "Process" sidebar. Everything else comes from the chosen system preset.
 * Each maps 1:1 to a Bambu Studio config key.
 */
data class QuickSettings(
    val layerHeight: String? = null,       // layer_height
    val wallLoops: String? = null,         // wall_loops
    val sparseInfill: String? = null,      // sparse_infill_density, e.g. "15%"
    val infillPattern: String? = null,     // sparse_infill_pattern
    val supports: Boolean? = null,         // enable_support
    val supportType: String? = null,       // support_type: normal(auto) / tree(auto)
    val brim: String? = null,              // brim_type: auto_brim / no_brim / outer_only
    val topLayers: String? = null,         // top_shell_layers
    val bottomLayers: String? = null,      // bottom_shell_layers
    val printSequence: String? = null,     // print_sequence: "by layer" / "by object"
    val supportAngle: String? = null,      // support_threshold_angle (degrees)
    val supportPlateOnly: Boolean? = null, // support_on_build_plate_only
    val seam: String? = null,              // seam_position: nearest / aligned / back / random
    val ironing: String? = null,           // ironing_type: no ironing / top / topmost / solid
    val spiralVase: Boolean? = null,       // spiral_mode
    val brimWidth: String? = null,         // brim_width (mm)
) {
    fun toOverrides(): Map<String, Any> = buildMap {
        layerHeight?.let { put("layer_height", it) }
        wallLoops?.let { put("wall_loops", it) }
        sparseInfill?.let { put("sparse_infill_density", it) }
        infillPattern?.let { put("sparse_infill_pattern", it) }
        supports?.let { put("enable_support", if (it) "1" else "0") }
        supportType?.let { put("support_type", it) }
        brim?.let { put("brim_type", it) }
        topLayers?.let { put("top_shell_layers", it) }
        bottomLayers?.let { put("bottom_shell_layers", it) }
        printSequence?.let { put("print_sequence", it) }
        supportAngle?.let { put("support_threshold_angle", it) }
        supportPlateOnly?.let { put("support_on_build_plate_only", if (it) "1" else "0") }
        seam?.let { put("seam_position", it) }
        ironing?.let { put("ironing_type", it) }
        spiralVase?.let { put("spiral_mode", if (it) "1" else "0") }
        brimWidth?.let { put("brim_width", it) }
    }
}

/** Loads the flattened Bambu Studio system presets shipped in assets/profiles. */
class ProfileRepository(private val context: Context) {

    val vendors: List<PrinterVendor> by lazy { loadIndex() }
    val machines: List<MachinePreset> by lazy { vendors.flatMap { v -> v.models.flatMap { it.machines } } }

    fun machine(name: String?): MachinePreset? = name?.let { n -> machines.firstOrNull { it.name == n } }
    fun modelOf(m: MachinePreset): PrinterModel? =
        vendors.firstOrNull { it.id == m.vendor }?.models?.firstOrNull { it.name == m.model }

    private fun loadIndex(): List<PrinterVendor> {
        val root = JSONObject(readAsset("profiles/index.json"))
        val vs = root.getJSONArray("vendors")
        return (0 until vs.length()).map { vi ->
            val v = vs.getJSONObject(vi)
            val vid = v.getString("id"); val vname = v.getString("name")
            val ms = v.getJSONArray("models")
            PrinterVendor(vid, vname, (0 until ms.length()).map { mi ->
                val mo = ms.getJSONObject(mi)
                val model = mo.getString("model"); val modelId = mo.optString("model_id")
                val arr = mo.getJSONArray("machines")
                PrinterModel(vid, vname, model, modelId, (0 until arr.length()).map { i ->
                    machineFrom(arr.getJSONObject(i), vid, vname, model, modelId)
                }.sortedBy { it.nozzle.toFloatOrNull() ?: 0f }, mo.optString("cover").let { if (it.isEmpty()) "" else "profiles/$it" })
            })
        }
    }

    private fun machineFrom(m: JSONObject, vid: String, vname: String, model: String, modelId: String): MachinePreset {
        val area = m.optJSONArray("printable_area")
        var w = 256f; var d = 256f; var ox = 0f; var oy = 0f
        if (area != null && area.length() > 0) {
            // ["0x0","256x0","256x256","0x256"]
            val pts = (0 until area.length()).mapNotNull { j ->
                area.getString(j).split("x").mapNotNull { it.trim().toFloatOrNull() }.takeIf { it.size == 2 }
            }
            if (pts.isNotEmpty()) {
                ox = pts.minOf { it[0] }; oy = pts.minOf { it[1] }
                w = pts.maxOf { it[0] } - ox; d = pts.maxOf { it[1] } - oy
            }
        }
        return MachinePreset(
            name = m.getString("name"),
            file = m.getString("file"),
            listsFile = m.getString("lists"),
            vendor = vid, vendorName = vname, model = model, modelId = modelId,
            nozzle = m.optString("nozzle", "0.4"),
            bedWidth = w, bedDepth = d, bedOriginX = ox, bedOriginY = oy,
            maxHeight = m.optString("printable_height", "250").toFloatOrNull() ?: 250f,
            defaultProcess = m.optString("default_print_profile").ifEmpty { null },
            defaultFilament = m.optString("default_filament_profile").ifEmpty { null },
            gcodeFlavor = m.optString("gcode_flavor", "marlin"),
            extruders = m.optInt("extruders", 1),
            loadLists = { mp ->
                val l = JSONObject(readAsset("profiles/${mp.listsFile}"))
                refs(l.getJSONArray("processes"), "layer_height") to refs(l.getJSONArray("filaments"), "type")
            },
        )
    }

    private fun refs(arr: JSONArray, extraKey: String) = (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        PresetRef(o.getString("name"), o.getString("file"), o.optString(extraKey), o.optString("color"))
    }

    private val cache = HashMap<String, JSONObject>()

    private fun cached(file: String): JSONObject = synchronized(cache) {
        cache.getOrPut(file) { JSONObject(readAsset("profiles/$file")) }
    }

    /** A fresh, mutable copy of a preset. */
    fun readPreset(file: String): JSONObject = JSONObject(cached(file).toString())

    /**
     * Writes machine / process / filament JSON files for the native engine,
     * with quick-setting overrides and colour applied to the process/filament file.
     * Returns the three file paths (machine, process, filament).
     */
    fun writeSliceConfigs(
        outDir: File,
        machine: MachinePreset,
        process: PresetRef,
        filament: PresetRef,
        quick: QuickSettings,
        filamentColor: String?,
        extra: Map<String, Any> = emptyMap(),
    ): Triple<File, File, File> {
        outDir.mkdirs()
        val m = readPreset(machine.file)
        val p = readPreset(process.file)
        val f = readPreset(filament.file)

        for ((k, v) in quick.toOverrides()) p.put(k, v)
        for ((k, v) in extra) p.put(k, v)
        filamentColor?.let { f.put("filament_colour", JSONArray(listOf(it))) }

        // Bambu Studio records which presets were used; the printer shows these.
        p.put("print_settings_id", process.name)
        f.put("filament_settings_id", JSONArray(listOf(filament.name)))
        m.put("printer_settings_id", machine.name)
        for (o in listOf(m, p, f)) o.put("from", "system")

        val mf = File(outDir, "machine.json").apply { writeText(m.toString()) }
        val pf = File(outDir, "process.json").apply { writeText(p.toString()) }
        val ff = File(outDir, "filament.json").apply { writeText(f.toString()) }
        return Triple(mf, pf, ff)
    }

    /** Current value of a key in a preset (for showing defaults in the quick panel). */
    fun valueOf(ref: PresetRef, key: String): String? {
        val o = cached(ref.file)
        if (!o.has(key)) return null
        val v = o.get(key)
        return if (v is JSONArray) v.optString(0) else v.toString()
    }

    private fun readAsset(path: String) =
        context.assets.open(path).bufferedReader().use { it.readText() }
}
