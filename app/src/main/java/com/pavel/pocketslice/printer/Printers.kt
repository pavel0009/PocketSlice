package com.pavel.pocketslice.printer

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** How PocketSlice talks to a printer. */
enum class ConnType(val label: String, val short: String) {
    BAMBU_LAN("Bambu Lab LAN (access code)", "Bambu LAN"),
    MOONRAKER("Klipper / Moonraker", "Klipper"),
    OCTOPRINT("OctoPrint", "OctoPrint"),
    PRUSALINK("PrusaLink", "PrusaLink"),
    FILE_ONLY("No network: export file to SD / USB", "SD / USB"),
}

/** A printer the user added on the Home screen. */
data class SavedPrinter(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val machine: String,            // machine preset name, e.g. "Bambu Lab A1 0.4 nozzle"
    val vendor: String,             // profile vendor id, e.g. "BBL"
    val model: String,              // e.g. "Bambu Lab A1"
    val conn: ConnType,
    val host: String = "",          // IP or host[:port]
    val serial: String = "",        // Bambu
    val accessCode: String = "",    // Bambu
    val apiKey: String = "",        // OctoPrint / Moonraker / PrusaLink (old firmware)
    val user: String = "",          // PrusaLink digest user (usually "maker")
    val password: String = "",      // PrusaLink digest password
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("machine", machine).put("vendor", vendor).put("model", model)
        .put("conn", conn.name).put("host", host).put("serial", serial).put("accessCode", accessCode)
        .put("apiKey", apiKey).put("user", user).put("password", password)

    companion object {
        fun fromJson(o: JSONObject) = SavedPrinter(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name"),
            machine = o.optString("machine"),
            vendor = o.optString("vendor"),
            model = o.optString("model"),
            conn = runCatching { ConnType.valueOf(o.optString("conn")) }.getOrDefault(ConnType.FILE_ONLY),
            host = o.optString("host"), serial = o.optString("serial"), accessCode = o.optString("accessCode"),
            apiKey = o.optString("apiKey"), user = o.optString("user"), password = o.optString("password"),
        )
    }
}

object PrinterStore {
    private const val KEY = "printers"
    private const val ACTIVE = "active_printer"

    fun load(prefs: SharedPreferences): List<SavedPrinter> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { SavedPrinter.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun save(prefs: SharedPreferences, list: List<SavedPrinter>, activeId: String?) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        prefs.edit().putString(KEY, a.toString()).putString(ACTIVE, activeId).apply()
    }

    fun activeId(prefs: SharedPreferences): String? = prefs.getString(ACTIVE, null)
}
