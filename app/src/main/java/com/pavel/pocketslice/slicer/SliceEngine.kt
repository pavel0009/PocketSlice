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
)

class SliceEngine(private val context: Context, private val profiles: ProfileRepository) {

    private val work get() = File(context.cacheDir, "slice").apply { mkdirs() }

    /** Directory the engine treats as Bambu Studio's "resources" folder. */
    private val resources get() = File(context.filesDir, "bbs_resources").apply { mkdirs() }

    suspend fun slice(
        objects: List<PlateObject>,
        machine: MachinePreset,
        process: PresetRef,
        filament: PresetRef,
        quick: QuickSettings,
        filamentColor: String?,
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

        val (m, p, f) = profiles.writeSliceConfigs(File(dir, "config"), machine, process, filament, quick, filamentColor, extra)
        val gcode = File(dir, "plate_1.gcode")

        onProgress(0, "Preparing")
        val err = NativeSlicer.slice(
            resources.absolutePath, dir.absolutePath, stls.toTypedArray(), transforms,
            m.absolutePath, p.absolutePath, f.absolutePath, gcode.absolutePath,
        ) { pct, msg -> onProgress(pct, msg) }
        if (err != null) throw SliceException(err)

        onProgress(95, "Building preview")
        val paths = GcodeParser.parse(gcode)
        checkToolpaths(paths, machine)

        val safeName = jobName.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(40).ifEmpty { "plate" }
        if (!machine.isBambu) {
            val out = File(dir, "$safeName.gcode")
            gcode.copyTo(out, overwrite = true)
            onProgress(100, "Done")
            return@withContext SliceResult(gcode, out, paths)
        }
        val threeMf = File(dir, "$safeName.gcode.3mf")
        val filamentPreset = profiles.readPreset(filament.file)
        GcodeThreeMf.write(
            gcode, threeMf,
            GcodeThreeMf.PlateInfo(
                printerModelId = machine.modelId.ifEmpty { if (machine.model.contains("mini")) "N1" else "N2S" },
                nozzle = machine.nozzle,
                predictionSeconds = GcodeThreeMf.parseDuration(paths.stats.printTime),
                weightGrams = paths.stats.filamentGrams,
                filamentType = filamentPreset.optJSONArray("filament_type")?.optString(0) ?: "PLA",
                filamentColor = filamentColor ?: "#FFFFFF",
                filamentMeters = paths.stats.filamentMeters,
            ),
        )
        onProgress(100, "Done")
        SliceResult(gcode, threeMf, paths)
    }

    fun cancel() = NativeSlicer.cancel()

    /**
     * Never hand the printer G-code that leaves the machine's reach. The A1's own start
     * G-code uses a margin around the bed (purge at X -48, wipe at Y 262), so allow 70 mm.
     */
    private fun checkToolpaths(p: GcodeToolpaths, m: MachinePreset) {
        val margin = 70f
        val ox = m.bedOriginX; val oy = m.bedOriginY
        for (i in 0 until p.segmentCount * 2) {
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
