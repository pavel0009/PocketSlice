package com.pavel.pocketslice.profiles

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PresetRef(val name: String, val file: String, val extra: String = "", val color: String = "") {
    val isCustom: Boolean get() = file.startsWith(CUSTOM_PREFIX)
}

const val CUSTOM_PREFIX = "custom:"
const val CUSTOM_MACHINE_PREFIX = "cmachine:"
const val CUSTOM_VENDOR = "Custom"

/**
 * A printer that isn't in the library: an existing machine preset ([baseName]) with its bed size,
 * firmware, G-code and retraction changed. It uses the base printer's filament and process presets.
 */
data class CustomMachine(
    val id: String,
    val name: String,
    val baseName: String,
    val width: Float,
    val depth: Float,
    val height: Float,
    val centerOrigin: Boolean,
    val flavor: String,               // marlin, klipper, reprapfirmware
    val startGcode: String?,          // null = base printer's
    val endGcode: String?,
    val retractLength: String?,
    val retractSpeed: String?,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("baseName", baseName)
        .put("width", width.toDouble()).put("depth", depth.toDouble()).put("height", height.toDouble())
        .put("centerOrigin", centerOrigin).put("flavor", flavor)
        .put("startGcode", startGcode ?: JSONObject.NULL).put("endGcode", endGcode ?: JSONObject.NULL)
        .put("retractLength", retractLength ?: JSONObject.NULL).put("retractSpeed", retractSpeed ?: JSONObject.NULL)

    companion object {
        private fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k).ifEmpty { null }
        fun fromJson(o: JSONObject) = CustomMachine(o.getString("id"), o.getString("name"), o.getString("baseName"),
            o.optDouble("width", 220.0).toFloat(), o.optDouble("depth", 220.0).toFloat(), o.optDouble("height", 250.0).toFloat(),
            o.optBoolean("centerOrigin"), o.optString("flavor", "marlin"),
            o.str("startGcode"), o.str("endGcode"), o.str("retractLength"), o.str("retractSpeed"))
    }
}

/**
 * A user's own filament: a system filament preset ([baseFile]) with some values changed.
 * Stored on the phone; [overrides] are Bambu Studio config keys (e.g. "nozzle_temperature" to "215").
 */
data class CustomFilament(
    val id: String,
    val name: String,
    val machine: String,          // machine preset it was made for
    val baseFile: String,
    val baseName: String,
    val type: String,
    val color: String,
    val overrides: Map<String, String>,
) {
    val ref: PresetRef get() = PresetRef(name, CUSTOM_PREFIX + id, type, color)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("machine", machine)
        .put("baseFile", baseFile).put("baseName", baseName).put("type", type).put("color", color)
        .put("overrides", JSONObject(overrides as Map<*, *>))

    companion object {
        fun fromJson(o: JSONObject): CustomFilament {
            val ov = o.optJSONObject("overrides") ?: JSONObject()
            return CustomFilament(o.getString("id"), o.getString("name"), o.optString("machine"), o.getString("baseFile"),
                o.optString("baseName"), o.optString("type", "PLA"), o.optString("color", "#888888"),
                ov.keys().asSequence().associateWith { ov.getString(it) })
        }
    }
}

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
    val systemMachines: List<MachinePreset> by lazy { vendors.flatMap { v -> v.models.flatMap { it.machines } } }
    /** Library printers plus the user's custom ones. */
    val machines: List<MachinePreset> get() = systemMachines + customMachinePresets

    fun machine(name: String?): MachinePreset? = name?.let { n -> machines.firstOrNull { it.name == n } }
    fun modelOf(m: MachinePreset): PrinterModel? =
        if (m.vendor == CUSTOM_VENDOR) PrinterModel(CUSTOM_VENDOR, "Custom printers", m.name, "", listOf(m))
        else vendors.firstOrNull { it.id == m.vendor }?.models?.firstOrNull { it.name == m.model }

    /** The library plus a "Custom printers" group when the user has made any. */
    fun vendorsWithCustom(): List<PrinterVendor> =
        if (customMachinePresets.isEmpty()) vendors
        else listOf(PrinterVendor(CUSTOM_VENDOR, "Custom printers", customMachinePresets.map { modelOf(it)!! })) + vendors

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

    /** A fresh, mutable copy of a preset (system or custom). */
    fun readPreset(file: String): JSONObject {
        if (file.startsWith(CUSTOM_MACHINE_PREFIX)) {
            val c = customMachines.firstOrNull { CUSTOM_MACHINE_PREFIX + it.id == file }
                ?: throw IllegalStateException("Custom printer not found")
            val base = systemMachines.firstOrNull { it.name == c.baseName }
                ?: throw IllegalStateException("Base printer ${c.baseName} is no longer in the library")
            val o = JSONObject(cached(base.file).toString())
            val x0 = if (c.centerOrigin) -c.width / 2 else 0f; val y0 = if (c.centerOrigin) -c.depth / 2 else 0f
            fun f(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()
            o.put("printable_area", JSONArray(listOf("${f(x0)}x${f(y0)}", "${f(x0 + c.width)}x${f(y0)}",
                "${f(x0 + c.width)}x${f(y0 + c.depth)}", "${f(x0)}x${f(y0 + c.depth)}")))
            o.put("printable_height", f(c.height))
            o.put("bed_exclude_area", JSONArray(listOf("0x0")))
            o.put("gcode_flavor", c.flavor)
            c.startGcode?.let { o.put("machine_start_gcode", it) }
            c.endGcode?.let { o.put("machine_end_gcode", it) }
            c.retractLength?.let { o.put("retraction_length", JSONArray(listOf(it))) }
            c.retractSpeed?.let { o.put("retraction_speed", JSONArray(listOf(it))) }
            o.put("name", c.name)
            return o
        }
        if (!file.startsWith(CUSTOM_PREFIX)) return JSONObject(cached(file).toString())
        val c = customFilaments.firstOrNull { CUSTOM_PREFIX + it.id == file }
            ?: throw IllegalStateException("Custom filament not found")
        val o = JSONObject(cached(c.baseFile).toString())
        for ((k, v) in c.overrides) {
            // filament settings are per-extruder arrays in Bambu Studio configs
            if (o.opt(k) is JSONArray || !o.has(k)) o.put(k, JSONArray(listOf(v))) else o.put(k, v)
        }
        o.put("name", c.name)
        return o
    }

    // ------------------------------------------------------------------ custom filaments

    private val prefs = context.getSharedPreferences("pocketslice", Context.MODE_PRIVATE)

    var customFilaments: List<CustomFilament> = loadCustom()
        private set

    private fun loadCustom(): List<CustomFilament> = runCatching {
        val a = JSONArray(prefs.getString("custom_filaments", "[]"))
        (0 until a.length()).map { CustomFilament.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun storeCustom(list: List<CustomFilament>) {
        customFilaments = list
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        prefs.edit().putString("custom_filaments", a.toString()).apply()
    }

    fun saveCustom(c: CustomFilament) =
        storeCustom(if (customFilaments.any { it.id == c.id }) customFilaments.map { if (it.id == c.id) c else it } else customFilaments + c)

    fun deleteCustom(id: String) = storeCustom(customFilaments.filter { it.id != id })

    // ------------------------------------------------------------------ custom printers

    var customMachines: List<CustomMachine> = runCatching {
        val a = JSONArray(prefs.getString("custom_machines", "[]"))
        (0 until a.length()).map { CustomMachine.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())
        private set

    private var customMachinePresets: List<MachinePreset> = emptyList()
        get() { if (field.size != customMachines.size) field = buildCustomPresets(); return field }

    private fun buildCustomPresets(): List<MachinePreset> = customMachines.mapNotNull { c ->
        val base = systemMachines.firstOrNull { it.name == c.baseName } ?: return@mapNotNull null
        MachinePreset(
            name = c.name, file = CUSTOM_MACHINE_PREFIX + c.id, listsFile = base.listsFile,
            vendor = CUSTOM_VENDOR, vendorName = "Custom printers", model = c.name, modelId = "",
            nozzle = base.nozzle, bedWidth = c.width, bedDepth = c.depth,
            bedOriginX = if (c.centerOrigin) -c.width / 2 else 0f, bedOriginY = if (c.centerOrigin) -c.depth / 2 else 0f,
            maxHeight = c.height, defaultProcess = base.defaultProcess, defaultFilament = base.defaultFilament,
            gcodeFlavor = c.flavor, extruders = 1,
            loadLists = { base.processes to base.filaments },
        )
    }

    fun saveCustomMachine(c: CustomMachine) {
        customMachines = if (customMachines.any { it.id == c.id }) customMachines.map { if (it.id == c.id) c else it } else customMachines + c
        val a = JSONArray(); customMachines.forEach { a.put(it.toJson()) }
        prefs.edit().putString("custom_machines", a.toString()).apply()
        customMachinePresets = buildCustomPresets()
    }

    fun deleteCustomMachine(id: String) {
        customMachines = customMachines.filter { it.id != id }
        val a = JSONArray(); customMachines.forEach { a.put(it.toJson()) }
        prefs.edit().putString("custom_machines", a.toString()).apply()
        customMachinePresets = buildCustomPresets()
    }

    fun customMachineOf(m: MachinePreset): CustomMachine? =
        customMachines.firstOrNull { CUSTOM_MACHINE_PREFIX + it.id == m.file }

    /** A value of a library machine preset (for pre-filling the custom printer form). */
    fun machineValue(machineName: String, key: String): String? {
        val m = systemMachines.firstOrNull { it.name == machineName } ?: return null
        val o = cached(m.file)
        if (!o.has(key)) return null
        val v = o.get(key)
        return if (v is JSONArray) v.optString(0) else v.toString()
    }

    /**
     * Writes machine / process / filament JSON files for the native engine,
     * with quick-setting overrides and colour applied to the process/filament file.
     * Returns the three file paths (machine, process, filament).
     */
    fun writeSliceConfigs(
        outDir: File,
        machine: MachinePreset,
        process: PresetRef,
        filaments: List<Pair<PresetRef, String?>>,
        quick: QuickSettings,
        extra: Map<String, Any> = emptyMap(),
    ): Triple<File, File, List<File>> {
        outDir.mkdirs()
        val m = readPreset(machine.file)
        val p = readPreset(process.file)

        for ((k, v) in extra) p.put(k, v)
        for ((k, v) in quick.toOverrides()) p.put(k, v)   // the user's own choices win over project settings

        // Bambu Studio records which presets were used; the printer shows these.
        p.put("print_settings_id", process.name)
        m.put("printer_settings_id", machine.name)
        for (o in listOf(m, p)) o.put("from", "system")

        val mf = File(outDir, "machine.json").apply { writeText(m.toString()) }
        val pf = File(outDir, "process.json").apply { writeText(p.toString()) }
        val ffs = filaments.mapIndexed { i, (ref, color) ->
            val f = readPreset(ref.file)
            color?.let { f.put("filament_colour", JSONArray(listOf(it))) }
            f.put("filament_settings_id", JSONArray(listOf(ref.name)))
            f.put("from", "system")
            File(outDir, "filament_$i.json").apply { writeText(f.toString()) }
        }
        return Triple(mf, pf, ffs)
    }

    /** Current value of a key in a preset (for showing defaults in the quick panel). */
    fun valueOf(ref: PresetRef, key: String): String? {
        val o = if (ref.isCustom) runCatching { readPreset(ref.file) }.getOrNull() ?: return null else cached(ref.file)
        if (!o.has(key)) return null
        val v = o.get(key)
        return if (v is JSONArray) v.optString(0) else v.toString()
    }

    private fun readAsset(path: String) =
        context.assets.open(path).bufferedReader().use { it.readText() }
}
