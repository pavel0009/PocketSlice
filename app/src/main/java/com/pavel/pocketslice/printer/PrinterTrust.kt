package com.pavel.pocketslice.printer

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Bambu printers use a self-signed certificate. Instead of trusting anything,
 * we pin the certificate the first time we see it for a given serial number
 * (trust on first use) and refuse to talk if it ever changes.
 */
class PrinterTrust(context: Context, private val serial: String) {

    private val prefs = context.getSharedPreferences("printer_pins", Context.MODE_PRIVATE)

    val pinnedFingerprint: String? get() = prefs.getString(serial, null)

    fun forget() = prefs.edit().remove(serial).apply()

    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("client auth not supported")

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("no certificate")
            val fp = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                .joinToString(":") { "%02X".format(it) }
            val pinned = pinnedFingerprint
            when {
                pinned == null -> prefs.edit().putString(serial, fp).apply()
                pinned != fp -> throw CertificateException(
                    "Printer certificate changed. If you reset or replaced the printer, forget it in Device settings and reconnect.")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** One SSLContext per printer, shared by FTPS, MQTT and the camera stream. */
    val sslContext: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), SecureRandom())
    }

    val socketFactory: SSLSocketFactory get() = sslContext.socketFactory
}
