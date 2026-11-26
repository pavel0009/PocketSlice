package com.pavel.pocketslice.printer

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Minimal implicit-TLS FTP client for Bambu printers (port 990, user "bblp",
 * password = LAN access code). Only what's needed to upload a print file.
 *
 * The A1 / P1 FTP server does not require TLS session reuse on the data connection
 * (FileZilla/WinSCP users are told to turn reuse off). X1-series printers run vsftpd
 * with require_ssl_reuse and are not supported by this minimal client yet.
 */
class BambuFtps(
    private val host: String,
    private val accessCode: String,
    private val trust: PrinterTrust,
    private val port: Int = 990,
) {
    private lateinit var ctrl: SSLSocket
    private lateinit var reader: BufferedReader
    private lateinit var out: OutputStream

    fun connect() {
        // Note: inside Socket().apply { } a bare `port` would mean Socket.getPort() (= 0 before connecting),
        // which is exactly the "port 0" bug - so resolve the address outside the apply block.
        val address = InetSocketAddress(host, port)
        val plain = Socket().apply { connect(address, 8000); soTimeout = 15000 }
        ctrl = trust.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        ctrl.useClientMode = true
        ctrl.startHandshake()
        reader = BufferedReader(InputStreamReader(ctrl.inputStream, Charsets.UTF_8))
        out = ctrl.outputStream
        expect(reply(), 220)
        expect(cmd("USER bblp"), 331)
        expect(cmd("PASS $accessCode"), 230, hint = "Wrong access code?")
        expect(cmd("PBSZ 0"), 200)
        expect(cmd("PROT P"), 200)
        expect(cmd("TYPE I"), 200)
    }

    /** Uploads [file] as [remoteName] in the printer's storage root (SD card on the A1). */
    fun upload(file: File, remoteName: String, onProgress: (Long, Long) -> Unit) {
        val dataPort = pasv()
        val plain = try {
            Socket().apply {
                connect(InetSocketAddress(host, dataPort), 8000)
                soTimeout = 30000
            }
        } catch (e: IOException) {
            throw IOException("FTP data connection to port $dataPort failed: ${e.message}", e)
        }
        val r = cmd("STOR $remoteName")
        if (r.code != 150 && r.code != 125) {
            plain.close(); throw IOException("Upload refused: ${r.text}")
        }
        val data = trust.socketFactory.createSocket(plain, host, dataPort, true) as SSLSocket
        data.useClientMode = true
        data.startHandshake()
        val total = file.length()
        var sent = 0L
        data.outputStream.use { os ->
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    sent += n
                    onProgress(sent, total)
                }
                os.flush()
            }
        }
        data.close()
        expect(reply(), 226, hint = "Is a microSD card inserted in the printer?")
    }

    fun delete(remoteName: String) { cmd("DELE $remoteName") }

    fun close() {
        try { cmd("QUIT") } catch (_: Exception) {}
        try { ctrl.close() } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------

    private data class Reply(val code: Int, val text: String)

    /** Asks the printer which port to use for the data connection (EPSV first, then PASV). */
    private fun pasv(): Int {
        val e = cmd("EPSV")
        if (e.code == 229) {
            // 229 Entering Extended Passive Mode (|||2024|)
            Regex("""\(\|\|\|(\d+)\|\)""").find(e.text)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it in 1..65535 }?.let { return it }
        }
        val r = cmd("PASV")
        if (r.code != 227) throw IOException("FTP: printer refused passive mode: EPSV → ${e.text} / PASV → ${r.text}")
        // 227 Entering Passive Mode (h1,h2,h3,h4,p1,p2). Ignore the advertised IP.
        val nums = Regex("""(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)""")
            .find(r.text)?.groupValues
        val port = nums?.let { it[5].toInt() * 256 + it[6].toInt() } ?: 0
        if (port !in 1..65535) throw IOException("FTP: unexpected passive-mode reply: ${r.text}")
        return port
    }

    private fun cmd(line: String): Reply {
        out.write("$line\r\n".toByteArray(Charsets.UTF_8))
        out.flush()
        return reply()
    }

    private fun reply(): Reply {
        val first = reader.readLine() ?: throw IOException("Printer closed the FTP connection")
        val code = first.take(3).toIntOrNull() ?: throw IOException("Bad FTP reply: $first")
        val sb = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            while (true) {
                val l = reader.readLine() ?: break
                sb.append('\n').append(l)
                if (l.startsWith("$code ")) break
            }
        }
        return Reply(code, sb.toString())
    }

    private fun expect(r: Reply, code: Int, hint: String? = null) {
        if (r.code != code) throw IOException("FTP: ${r.text}" + (hint?.let { " — $it" } ?: ""))
    }
}
