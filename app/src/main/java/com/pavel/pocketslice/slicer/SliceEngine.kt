package com.pavel.pocketslice.slicer

import android.content.Context
import com.pavel.pocketslice.model.PlateObject
import com.pavel.pocketslice.profiles.MachinePreset
import com.pavel.pocketslice.profiles.PresetRef
import com.pavel.pocketslice.profiles.ProfileRepository
import com.pavel.pocketslice.profiles.QuickSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SliceResult(
    val gcode: File,
    /** The file that goes to the printer: .gcode.3mf for Bambu Lab, plain .gcode for everyone else. */
    val threeMf: File,
    val toolpaths: GcodeToolpaths,
    /** Bambu packaging info, kept so the file can be rebuilt (e.g. after adding pauses). */
    val info: GcodeThreeMf.PlateInfo? = null,
    /** Colour of each filament in the file (T0, T1, ...). */
    val filamentColors: List<String> = emptyList(),
)

class SliceEngine(private val context: Context, private val profiles: ProfileRepository) {

    private val work get() = File(context.cacheDir, "slice").apply { mkdirs() }

    /** Directory the engine treats as Bambu Studio's "resources" folder. */
    private val resources get() = File(context.filesDir, "bbs_resources").apply { mkdirs() }

    suspend fun slice(
        objects: List<PlateObject>,
        machine: MachinePreset,
        process: PresetRef,
        filaments: List<Pair<PresetRef, String?>>,
        quick: QuickSettings,
        jobName: String,
        extra: Map<String, Any> = emptyMap(),
        onProgress: (Int, String) -> Unit,
    ): SliceResult = withContext(Dispatchers.Default) {
        require(objects.isNotEmpty()) { "The plate is empty" }
        val dir = work
        dir.listFiles()?.forEach { it.deleteRecursively() }

        val stls = objects.mapIndexed { i, o ->
            File(dir, "object_$i.stl").also { o.mesh.writeBinaryStl(it) }.absolutePath
        }
        val transforms = FloatArray(objects.size * 16)
        objects.forEachIndexed { i, o -> o.transform().copyInto(transforms, i * 16) }
        // The plate view works in 0..width; some printers' beds start elsewhere (e.g. -5,-5).
        if (machine.bedOriginX != 0f || machine.bedOriginY != 0f) {
            for (i in objects.indices) { transforms[i * 16 + 12] += machine.bedOriginX; transforms[i * 16 + 13] += machine.bedOriginY }
        }

        // Painted support: triangle centroids in the STL's coordinates, matched by position in the engine.
        val paints = objects.mapIndexed { i, o ->
            if (!o.hasPaint) "" else File(dir, "paint_$i.bin").also { f ->
                val marks = o.paintedCentroids()
                val buf = java.nio.ByteBuffer.allocate(4 + marks.size * 13).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                buf.putInt(marks.size)
                for ((c, st) in marks) { buf.putFloat(c[0]); buf.putFloat(c[1]); buf.putFloat(c[2]); buf.put(st) }
                f.writeBytes(buf.array())
            }.absolutePath
        }
        val nf = filaments.size
        val extruders = IntArray(objects.size) { (objects[it].filament + 1).coerceIn(1, nf) }

        val (m, p, fs) = profiles.writeSliceConfigs(File(dir, "config"), machine, process, filaments, quick, extra)
        val gcode = File(dir, "plate_1.gcode")

        onProgress(0, "Preparing")
        val err = NativeSlicer.slice(
            resources.absolutePath, dir.absolutePath, stls.toTypedArray(), transforms,
            paints.toTypedArray(), extruders,
            m.absolutePath, p.absolutePath, fs.map { it.absolutePath }.toTypedArray(), gcode.absolutePath,
        ) { pct, msg -> onProgress(pct, msg) }
        if (err != null) throw SliceException(err)

        onProgress(95, "Building preview")
        val paths = GcodeParser.parse(gcode, includeTravel = true)
        checkToolpaths(paths, machine)

        val safeName = jobName.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(40).ifEmpty { "plate" }
        if (!machine.isBambu) {
            val out = File(dir, "$safeName.gcode")
            gcode.copyTo(out, overwrite = true)
            onProgress(100, "Done")
            return@withContext SliceResult(gcode, out, paths, filamentColors = filaments.map { it.second ?: "#FFFFFF" })
        }
        val threeMf = File(dir, "$safeName.gcode.3mf")
        val types = filaments.map { (ref, _) ->
            profiles.readPreset(ref.file).optJSONArray("filament_type")?.optString(0) ?: "PLA"
        }
        val colors = filaments.map { it.second ?: "#FFFFFF" }
        val uses = if (nf > 1) {
            val (meters, grams) = perFilamentUse(gcode, nf)
            List(nf) { k -> GcodeThreeMf.FilamentUse(types[k], colors[k], meters.getOrElse(k) { "0" }, grams.getOrElse(k) { "0" }) }
        } else emptyList()
        val info = GcodeThreeMf.PlateInfo(
                printerModelId = machine.modelId.ifEmpty { if (machine.model.contains("mini")) "N1" else "N2S" },
                nozzle = machine.nozzle,
                predictionSeconds = GcodeThreeMf.parseDuration(paths.stats.printTime),
                weightGrams = paths.stats.filamentGrams,
                filamentType = types[0],
                filamentColor = colors[0],
                filamentMeters = paths.stats.filamentMeters,
                filaments = uses,
                supportUsed = objects.any { it.hasPaint } || quick.supports == true,
            )
        GcodeThreeMf.write(gcode, threeMf, info)
        onProgress(100, "Done")
        SliceResult(gcode, threeMf, paths, info, colors)
    }

    fun cancel() = NativeSlicer.cancel()

    /**
     * Per-filament use from the G-code header/footer comments:
     * "; filament used [mm] = 1234.5, 678.9" and "; filament used [g] = 3.70, 2.04".
     */
    private fun perFilamentUse(gcode: File, n: Int): Pair<List<String>, List<String>> {
        var mm: List<String> = emptyList(); var g: List<String> = emptyList()
        gcode.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (!line.startsWith(";")) continue
                val c = line.trimStart(';', ' ')
                fun values() = c.substringAfter('=').split(',').map { it.trim() }
                when {
                    c.startsWith("filament used [mm]") -> mm = values().map { v -> v.toFloatOrNull()?.let { "%.2f".format(java.util.Locale.US, it / 1000f) } ?: "0" }
                    c.startsWith("filament used [g]") -> g = values()
                }
            }
        }
        return mm.take(n) to g.take(n)
    }

    /**
     * Rebuilds the printer file with a pause before each of [layers] (0-based, as in the preview).
     * Uses the printer profile's own pause command: M400 U1 on Bambu, M0/M601 on Marlin, PAUSE on Klipper.
     */
    fun applyPauses(r: SliceResult, machine: MachinePreset, layers: Set<Int>) {
        val pause = profiles.readPreset(machine.file).optString("machine_pause_gcode").trim().ifEmpty {
            when {
                machine.isBambu -> "M400 U1"
                machine.gcodeFlavor.equals("klipper", true) -> "PAUSE"
                else -> "M601"
            }
        }
        val targets = layers.mapNotNull { r.toolpaths.layerZ.getOrNull(it) }.sorted().toMutableList()
        val out = File(r.gcode.parentFile, "plate_out.gcode")
        out.bufferedWriter().use { w ->
            r.gcode.bufferedReader().useLines { lines ->
                for (line in lines) {
                    w.write(line); w.newLine()
                    // "; Z_HEIGHT: 2.4" opens a layer in Bambu Studio's G-code
                    if (targets.isNotEmpty()) {
                        val c = line.trimStart(';', ' ')
                        if (c.startsWith("Z_HEIGHT:")) {
                            val z = c.substringAfter(':').trim().toFloatOrNull()
                            if (z != null && kotlin.math.abs(z - targets.first()) < 0.002f) {
                                targets.removeAt(0)
                                w.write("; PAUSE_PRINT (PocketSlice) before Z=$z"); w.newLine()
                                if (!machine.isBambu && !machine.gcodeFlavor.equals("klipper", true)) {
                                    w.write("M117 Paused - press resume to continue"); w.newLine()
                                }
                                w.write(pause); w.newLine()
                            }
                        }
                    }
                }
            }
        }
        if (targets.isNotEmpty()) throw IllegalStateException("layer at Z=${targets.first()} not found in the G-code")
        if (machine.isBambu && r.info != null) GcodeThreeMf.write(out, r.threeMf, r.info)
        else out.copyTo(r.threeMf, overwrite = true)
    }

    /**
     * Never hand the printer G-code that leaves the machine's reach. The A1's own start
     * G-code uses a margin around the bed (purge at X -48, wipe at Y 262), so allow 70 mm.
     */
    private fun checkToolpaths(p: GcodeToolpaths, m: MachinePreset) {
        val margin = 70f
        val ox = m.bedOriginX; val oy = m.bedOriginY
        val travel = Feature.TRAVEL.ordinal.toByte()
        for (i in 0 until p.segmentCount * 2) {
            if (p.feature[i / 2] == travel) continue   // start/end G-code travels may leave the bed area on purpose
            val x = p.seg[i * 3]; val y = p.seg[i * 3 + 1]; val z = p.seg[i * 3 + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite() ||
                x < ox - margin || x > ox + m.bedWidth + margin || y < oy - margin || y > oy + m.bedDepth + margin ||
                z < -5f || z > m.maxHeight + 5f) {
                throw SliceException(
                    "Slicing produced toolpaths outside the printer (X=$x Y=$y Z=$z). Not safe to print - please slice again.")
            }
        }
    }
}

class SliceException(message: String) : Exception(message)
