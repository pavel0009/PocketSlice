package com.pavel.pocketslice.profiles

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PresetRef(val name: String, val file: String, val extra: String = "", val color: String = "")

data class MachinePreset(
    val name: String,
    val file: String,
    val model: String,
    val nozzle: String,
    val bedWidth: Float,
    val bedDepth: Float,
    val maxHeight: Float,
    val defaultProcess: String?,
    val defaultFilament: String?,
    val processes: List<PresetRef>,
    val filaments: List<PresetRef>,
)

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

    val machines: List<MachinePreset> by lazy { loadIndex() }

    private fun loadIndex(): List<MachinePreset> {
        val root = JSONObject(readAsset("profiles/index.json"))
        val arr = root.getJSONArray("machines")
        return (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            val area = m.optJSONArray("printable_area")
            var w = 256f
            var d = 256f
            if (area != null) {
                // ["0x0","256x0","256x256","0x256"]
                val pts = (0 until area.length()).map { j ->
                    area.getString(j).split("x").map { it.toFloat() }
                }
                w = pts.maxOf { it[0] } - pts.minOf { it[0] }
                d = pts.maxOf { it[1] } - pts.minOf { it[1] }
            }
            MachinePreset(
                name = m.getString("name"),
                file = m.getString("file"),
                model = m.optString("printer_model"),
                nozzle = m.optString("nozzle", "0.4"),
                bedWidth = w,
                bedDepth = d,
                maxHeight = m.optString("printable_height", "250").toFloatOrNull() ?: 250f,
                defaultProcess = m.optString("default_print_profile").ifEmpty { null },
                defaultFilament = m.optString("default_filament_profile").ifEmpty { null },
                processes = refs(m.getJSONArray("processes"), "layer_height"),
                filaments = refs(m.getJSONArray("filaments"), "type"),
            )
        }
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
