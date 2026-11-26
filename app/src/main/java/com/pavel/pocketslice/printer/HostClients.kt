package com.pavel.pocketslice.printer

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/** Live state of a Klipper / OctoPrint / PrusaLink printer, normalized. */
data class HostStatus(
    val state: String = "",          // idle, printing, paused, complete, error, ...
    val file: String = "",
    val progress: Int = 0,
    val remainingMinutes: Int = -1,
    val nozzle: Float = 0f, val nozzleTarget: Float = 0f,
    val bed: Float = 0f, val bedTarget: Float = 0f,
    val error: String? = null,
) {
    val active get() = state == "printing" || state == "paused"
}

/** Upload + control for non-Bambu printers over HTTP. */
interface HostClient {
    /** Checks the connection; returns a human-readable description such as "Moonraker v0.9". */
    fun test(): String
    fun upload(file: File, remoteName: String, startPrint: Boolean, progress: (Long, Long) -> Unit)
    fun status(): HostStatus
    fun pause()
    fun resume()
    fun cancel()

    companion object {
        fun of(p: SavedPrinter): HostClient = when (p.conn) {
            ConnType.MOONRAKER -> MoonrakerClient(baseUrl(p.host, 7125), p.apiKey)
            ConnType.OCTOPRINT -> OctoPrintClient(baseUrl(p.host, 80), p.apiKey)
            ConnType.PRUSALINK -> PrusaLinkClient(baseUrl(p.host, 80), p.apiKey, p.user, p.password)
            else -> throw IllegalArgumentException("${p.conn.short} has no network client")
        }

        /** "192.168.1.5" → http://192.168.1.5:7125, "host:80" stays, full URLs stay. */
        fun baseUrl(host: String, defaultPort: Int): String {
            var h = host.trim().trimEnd('/')
            if (h.isEmpty()) throw IllegalArgumentException("Enter the printer's IP address")
            if (!h.startsWith("http://") && !h.startsWith("https://")) {
                val hasPort = h.substringAfterLast(']').contains(':')
                h = "http://" + if (hasPort || defaultPort == 80) h else "$h:$defaultPort"
            }
            return h
        }
    }
}

/** Minimal HTTP helper with optional Digest auth (PrusaLink) and streaming bodies. */
private open class Http(val base: String, val headers: Map<String, String>) {
    var digestUser: String? = null
    var digestPass: String? = null
    private var challenge: Map<String, String>? = null
    private var nc = 0

    fun request(
        method: String, path: String,
        contentType: String? = null, length: Long = -1,
        extra: Map<String, String> = emptyMap(),
        body: ((OutputStream) -> Unit)? = null,
    ): Pair<Int, String> {
        repeat(2) { attempt ->
            val c = (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 6000
                readTimeout = 60000
                headers.forEach { (k, v) -> if (v.isNotEmpty()) setRequestProperty(k, v) }
                extra.forEach { (k, v) -> setRequestProperty(k, v) }
                challenge?.let { setRequestProperty("Authorization", digestHeader(method, path, it)) }
                if (body != null) {
                    doOutput = true
                    contentType?.let { setRequestProperty("Content-Type", it) }
                    if (length >= 0) setFixedLengthStreamingMode(length) else setChunkedStreamingMode(64 * 1024)
                }
            }
            try {
                if (body != null) c.outputStream.use(body)
                val code = c.responseCode
                if (code == 401 && attempt == 0 && digestUser != null) {
                    val h = c.getHeaderField("WWW-Authenticate").orEmpty()
                    if (h.startsWith("Digest", true)) { challenge = parseChallenge(h); nc = 0; return@repeat }
                }
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                return code to text
            } finally {
                c.disconnect()
            }
        }
        return 401 to "Unauthorized"
    }

    /** For streaming uploads: make sure we hold a digest challenge before sending a big body. */
    fun primeAuth(path: String) { if (digestUser != null && challenge == null) request("GET", path) }

    fun ok(r: Pair<Int, String>, what: String): String {
        if (r.first in 200..299) return r.second
        val msg = when (r.first) {
            401, 403 -> "access denied – check the API key / password"
            404 -> "not found – is this the right address and printer type?"
            409 -> "the printer is busy or the file already exists"
            else -> r.second.take(200)
        }
        throw IOException("$what failed (HTTP ${r.first}): $msg")
    }

    private fun parseChallenge(h: String): Map<String, String> =
        Regex("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]*))").findAll(h.substringAfter(' '))
            .associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun digestHeader(method: String, uri: String, ch: Map<String, String>): String {
        val realm = ch["realm"].orEmpty(); val nonce = ch["nonce"].orEmpty()
        val ha1 = md5("$digestUser:$realm:$digestPass")
        val ha2 = md5("$method:$uri")
        val qop = ch["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        return if (qop != null) {
            val ncs = "%08x".format(++nc); val cnonce = UUID.randomUUID().toString().take(16)
            val resp = md5("$ha1:$nonce:$ncs:$cnonce:$qop:$ha2")
            "Digest username=\"$digestUser\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", qop=$qop, nc=$ncs, " +
                "cnonce=\"$cnonce\", response=\"$resp\"" + (ch["opaque"]?.let { ", opaque=\"$it\"" } ?: "")
        } else {
            "Digest username=\"$digestUser\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"${md5("$ha1:$nonce:$ha2")}\""
        }
    }
}

/** Streams a multipart/form-data body with a file part and simple fields. */
private fun multipart(file: File, remoteName: String, fields: Map<String, String>, progress: (Long, Long) -> Unit):
    Triple<String, Long, (OutputStream) -> Unit> {
    val boundary = "----PocketSlice" + UUID.randomUUID().toString().replace("-", "")
    val pre = buildString {
        fields.forEach { (k, v) -> append("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n") }
        append("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$remoteName\"\r\n")
        append("Content-Type: application/octet-stream\r\n\r\n")
    }.toByteArray()
    val post = "\r\n--$boundary--\r\n".toByteArray()
    val total = file.length()
    val writer: (OutputStream) -> Unit = { out ->
        out.write(pre)
        copyWithProgress(file, out, total, progress)
        out.write(post)
    }
    return Triple("multipart/form-data; boundary=$boundary", pre.size + total + post.size, writer)
}

private fun copyWithProgress(file: File, out: OutputStream, total: Long, progress: (Long, Long) -> Unit) {
    val buf = ByteArray(64 * 1024); var sent = 0L
    file.inputStream().use { inp ->
        while (true) {
            val n = inp.read(buf); if (n < 0) break
            out.write(buf, 0, n); sent += n; progress(sent, total)
        }
    }
}

private fun JSONObject.f(key: String) = optDouble(key, 0.0).toFloat()

// =============================================================== Moonraker

private class MoonrakerClient(base: String, apiKey: String) : HostClient {
    private val http = Http(base, mapOf("X-Api-Key" to apiKey))

    override fun test(): String {
        val o = JSONObject(http.ok(http.request("GET", "/server/info"), "Connect")).getJSONObject("result")
        return "Moonraker ${o.optString("moonraker_version")} · Klipper ${o.optString("klippy_state")}"
    }

    override fun upload(file: File, remoteName: String, startPrint: Boolean, progress: (Long, Long) -> Unit) {
        val (ct, len, body) = multipart(file, remoteName,
            mapOf("root" to "gcodes", "print" to startPrint.toString()), progress)
        http.ok(http.request("POST", "/server/files/upload", ct, len, body = body), "Upload")
    }

    override fun status(): HostStatus {
        val r = JSONObject(http.ok(http.request("GET",
            "/printer/objects/query?print_stats&virtual_sdcard&extruder&heater_bed&display_status"), "Status"))
        val st = r.getJSONObject("result").getJSONObject("status")
        val ps = st.optJSONObject("print_stats") ?: JSONObject()
        val vs = st.optJSONObject("virtual_sdcard") ?: JSONObject()
        val ex = st.optJSONObject("extruder") ?: JSONObject()
        val bed = st.optJSONObject("heater_bed") ?: JSONObject()
        val progress = vs.optDouble("progress", 0.0)
        val dur = ps.optDouble("print_duration", 0.0)
        val remaining = if (progress > 0.02) ((dur / progress - dur) / 60).toInt() else -1
        return HostStatus(
            state = when (val s = ps.optString("state")) { "standby" -> "idle"; "cancelled" -> "idle"; else -> s },
            file = ps.optString("filename"), progress = (progress * 100).toInt(), remainingMinutes = remaining,
            nozzle = ex.f("temperature"), nozzleTarget = ex.f("target"), bed = bed.f("temperature"), bedTarget = bed.f("target"),
            error = ps.optString("message").ifEmpty { null },
        )
    }

    override fun pause() { http.ok(http.request("POST", "/printer/print/pause"), "Pause") }
    override fun resume() { http.ok(http.request("POST", "/printer/print/resume"), "Resume") }
    override fun cancel() { http.ok(http.request("POST", "/printer/print/cancel"), "Cancel") }
}

// =============================================================== OctoPrint

private class OctoPrintClient(base: String, apiKey: String) : HostClient {
    private val http = Http(base, mapOf("X-Api-Key" to apiKey))

    override fun test(): String {
        val o = JSONObject(http.ok(http.request("GET", "/api/version"), "Connect"))
        return "OctoPrint ${o.optString("server")}"
    }

    override fun upload(file: File, remoteName: String, startPrint: Boolean, progress: (Long, Long) -> Unit) {
        val (ct, len, body) = multipart(file, remoteName,
            mapOf("select" to startPrint.toString(), "print" to startPrint.toString()), progress)
        http.ok(http.request("POST", "/api/files/local", ct, len, body = body), "Upload")
    }

    override fun status(): HostStatus {
        val job = JSONObject(http.ok(http.request("GET", "/api/job"), "Status"))
        val printerR = http.request("GET", "/api/printer")
        val temps = if (printerR.first == 200) JSONObject(printerR.second).optJSONObject("temperature") else null
        val t0 = temps?.optJSONObject("tool0") ?: JSONObject()
        val bed = temps?.optJSONObject("bed") ?: JSONObject()
        val pr = job.optJSONObject("progress") ?: JSONObject()
        val s = job.optString("state").lowercase()
        return HostStatus(
            state = when {
                s.startsWith("printing") -> "printing"
                s.startsWith("paus") -> "paused"
                s.startsWith("operational") -> "idle"
                s.startsWith("offline") || s.startsWith("error") -> "error"
                else -> s
            },
            file = job.optJSONObject("job")?.optJSONObject("file")?.optString("name").orEmpty(),
            progress = pr.optDouble("completion", 0.0).let { if (it.isNaN()) 0 else it.toInt() },
            remainingMinutes = pr.optInt("printTimeLeft", -60) / 60,
            nozzle = t0.f("actual"), nozzleTarget = t0.f("target"), bed = bed.f("actual"), bedTarget = bed.f("target"),
            error = job.optString("error").ifEmpty { null },
        )
    }

    private fun command(json: String, what: String) {
        val b = json.toByteArray()
        http.ok(http.request("POST", "/api/job", "application/json", b.size.toLong()) { it.write(b) }, what)
    }

    override fun pause() = command("""{"command":"pause","action":"pause"}""", "Pause")
    override fun resume() = command("""{"command":"pause","action":"resume"}""", "Resume")
    override fun cancel() = command("""{"command":"cancel"}""", "Cancel")
}

// =============================================================== PrusaLink

private class PrusaLinkClient(base: String, apiKey: String, user: String, password: String) : HostClient {
    private val http = Http(base, mapOf("X-Api-Key" to apiKey)).apply {
        if (password.isNotEmpty()) { digestUser = user.ifEmpty { "maker" }; digestPass = password }
    }
    private var jobId: Int = -1

    override fun test(): String {
        val o = JSONObject(http.ok(http.request("GET", "/api/version"), "Connect"))
        return "PrusaLink ${o.optString("server")} · ${o.optString("hostname")}"
    }

    override fun upload(file: File, remoteName: String, startPrint: Boolean, progress: (Long, Long) -> Unit) {
        val path = "/api/v1/files/usb/" + URLEncoder.encode(remoteName, "UTF-8").replace("+", "%20")
        http.primeAuth("/api/version")
        http.ok(http.request("PUT", path, "text/x.gcode", file.length(),
            mapOf("Print-After-Upload" to if (startPrint) "?1" else "?0", "Overwrite" to "?1")) { out ->
            copyWithProgress(file, out, file.length(), progress)
        }, "Upload")
    }

    override fun status(): HostStatus {
        val o = JSONObject(http.ok(http.request("GET", "/api/v1/status"), "Status"))
        val p = o.optJSONObject("printer") ?: JSONObject()
        val job = o.optJSONObject("job")
        jobId = job?.optInt("id", -1) ?: -1
        return HostStatus(
            state = when (p.optString("state").uppercase()) {
                "PRINTING" -> "printing"; "PAUSED" -> "paused"; "FINISHED" -> "complete"
                "ERROR", "ATTENTION" -> "error"; else -> "idle"
            },
            file = "",
            progress = job?.optDouble("progress", 0.0)?.toInt() ?: 0,
            remainingMinutes = job?.optInt("time_remaining", -60)?.div(60) ?: -1,
            nozzle = p.f("temp_nozzle"), nozzleTarget = p.f("target_nozzle"), bed = p.f("temp_bed"), bedTarget = p.f("target_bed"),
        )
    }

    private fun jobCall(method: String, suffix: String, what: String) {
        if (jobId < 0) status()
        if (jobId < 0) throw IOException("No active job")
        http.ok(http.request(method, "/api/v1/job/$jobId$suffix"), what)
    }

    override fun pause() = jobCall("PUT", "/pause", "Pause")
    override fun resume() = jobCall("PUT", "/resume", "Resume")
    override fun cancel() = jobCall("DELETE", "", "Cancel")
}
