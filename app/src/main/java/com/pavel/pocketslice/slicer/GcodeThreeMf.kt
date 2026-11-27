package com.pavel.pocketslice.slicer

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packages a plate's G-code into a Bambu ".gcode.3mf", the file Bambu Studio's
 * "Export plate sliced file" writes and the printer's project_file command expects.
 */
object GcodeThreeMf {

    data class PlateInfo(
        val printerModelId: String,     // e.g. "N2S" (A1) / "N1" (A1 mini)
        val nozzle: String,
        val predictionSeconds: Long?,
        val weightGrams: String?,
        val filamentType: String,
        val filamentColor: String,
        val filamentMeters: String?,
        /** Every filament on the plate when printing in several colours (AMS); empty = just the one above. */
        val filaments: List<FilamentUse> = emptyList(),
        val supportUsed: Boolean = false,
    )

    data class FilamentUse(val type: String, val color: String, val meters: String, val grams: String)

    fun write(gcode: File, out: File, info: PlateInfo, thumbnailPng: ByteArray? = null) {
        val md5 = md5Hex(gcode)
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            put("[Content_Types].xml", CONTENT_TYPES.toByteArray())
            put("_rels/.rels", RELS.toByteArray())
            put("3D/3dmodel.model", EMPTY_MODEL.toByteArray())
            zip.putNextEntry(ZipEntry("Metadata/plate_1.gcode"))
            gcode.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            put("Metadata/plate_1.gcode.md5", md5.toByteArray())
            if (thumbnailPng != null) put("Metadata/plate_1.png", thumbnailPng)
            put("Metadata/slice_info.config", sliceInfo(info).toByteArray())
        }
    }

    fun md5Hex(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02X".format(it) }
    }

    /** "1h 2m 3s" / "39m 38s" → seconds */
    fun parseDuration(s: String?): Long? {
        if (s == null) return null
        var total = 0L
        Regex("""(\d+)\s*([dhms])""").findAll(s).forEach {
            val v = it.groupValues[1].toLong()
            total += when (it.groupValues[2]) { "d" -> v * 86400; "h" -> v * 3600; "m" -> v * 60; else -> v }
        }
        return if (total > 0) total else null
    }

    private fun filamentLines(i: PlateInfo): String =
        if (i.filaments.isEmpty())
            """    <filament id="1" type="${i.filamentType}" color="${i.filamentColor}" used_m="${i.filamentMeters ?: "0"}" used_g="${i.weightGrams ?: "0"}"/>"""
        else i.filaments.mapIndexed { k, f ->
            """    <filament id="${k + 1}" type="${f.type}" color="${f.color}" used_m="${f.meters}" used_g="${f.grams}"/>"""
        }.joinToString("\n")

    private fun sliceInfo(i: PlateInfo) = """<?xml version="1.0" encoding="UTF-8"?>
<config>
  <header>
    <header_item key="X-BBL-Client-Type" value="slicer"/>
    <header_item key="X-BBL-Client-Version" value="02.00.00.00"/>
  </header>
  <plate>
    <metadata key="index" value="1"/>
    <metadata key="printer_model_id" value="${i.printerModelId}"/>
    <metadata key="nozzle_diameters" value="${i.nozzle}"/>
    <metadata key="prediction" value="${i.predictionSeconds ?: 0}"/>
    <metadata key="weight" value="${i.weightGrams ?: "0"}"/>
    <metadata key="outside" value="false"/>
    <metadata key="support_used" value="${i.supportUsed}"/>
${filamentLines(i)}
  </plate>
</config>
"""

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
 <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
 <Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>
 <Default Extension="png" ContentType="image/png"/>
 <Default Extension="gcode" ContentType="text/x.gcode"/>
</Types>
"""

    private const val RELS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
 <Relationship Target="/3D/3dmodel.model" Id="rel-1" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>
</Relationships>
"""

    private const val EMPTY_MODEL = """<?xml version="1.0" encoding="UTF-8"?>
<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
 <metadata name="Application">PocketSlice</metadata>
 <resources/>
 <build/>
</model>
"""
}
