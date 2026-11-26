package com.pavel.pocketslice.printer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLSocket

data class DiscoveredPrinter(val ip: String, val serial: String, val name: String, val model: String, val mode: String)

/** Listens for the SSDP NOTIFY packets Bambu printers broadcast on UDP 2021 (like Bambu Studio does). */
fun discoverPrinters(context: Context): Flow<DiscoveredPrinter> = callbackFlow {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val lock = wifi.createMulticastLock("pocketslice-ssdp").apply { setReferenceCounted(false); acquire() }
    val socket = MulticastSocket(null).apply {
        reuseAddress = true
        bind(InetSocketAddress(2021))
        soTimeout = 1000
        try { joinGroup(InetAddress.getByName("239.255.255.250")) } catch (_: Exception) {}
    }
    val job = launch(Dispatchers.IO) {
        val buf = ByteArray(2048)
        while (isActive) {
            val pkt = DatagramPacket(buf, buf.size)
            try { socket.receive(pkt) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
            val text = String(pkt.data, 0, pkt.length)
            val headers = text.lines().mapNotNull { l ->
                val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
            }.toMap()
            val serial = headers["usn"] ?: continue
            if (headers["nt"]?.contains("bambu", true) != true && headers.keys.none { it.endsWith("bambu.com") }) continue
            trySend(DiscoveredPrinter(
                ip = headers["location"] ?: pkt.address.hostAddress.orEmpty(),
                serial = serial,
                name = headers["devname.bambu.com"] ?: serial,
                model = headers["devmodel.bambu.com"] ?: "",
                mode = headers["devconnect.bambu.com"] ?: "",
            ))
        }
    }
    awaitClose {
        job.cancel()
        socket.close()
        lock.release()
    }
}

/**
 * A1 / P1 camera: TLS on port 6000, an 80-byte auth packet, then a stream of
 * 16-byte headers each followed by one JPEG frame. Needs "LAN mode liveview" on.
 */
fun cameraFrames(host: String, accessCode: String, trust: PrinterTrust): Flow<Bitmap> = callbackFlow {
    val job = launch(Dispatchers.IO) {
        val plain = Socket().apply { connect(InetSocketAddress(host, 6000), 8000); soTimeout = 10000 }
        val s = trust.socketFactory.createSocket(plain, host, 6000, true) as SSLSocket
        s.startHandshake()
        val auth = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN)
        auth.putInt(0x40); auth.putInt(0x3000); auth.putInt(0); auth.putInt(0)
        auth.put("bblp".toByteArray().copyOf(32))
        auth.put(accessCode.toByteArray().copyOf(32))
        s.outputStream.write(auth.array()); s.outputStream.flush()

        val input = DataInputStream(s.inputStream.buffered())
        val header = ByteArray(16)
        try {
            while (isActive) {
                input.readFully(header)
                val size = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
                if (size <= 0 || size > 4_000_000) break
                val jpeg = ByteArray(size)
                input.readFully(jpeg)
                BitmapFactory.decodeByteArray(jpeg, 0, size)?.let { trySend(it) }
            }
        } finally {
            s.close()
        }
        channel.close()
    }
    awaitClose { job.cancel() }
}.flowOn(Dispatchers.IO)
