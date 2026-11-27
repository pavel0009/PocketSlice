package com.pavel.pocketslice.printer

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class AmsTray(val slot: Int, val type: String, val color: String, val remain: Int, val infoIdx: String = "")

data class PrinterStatus(
    val connected: Boolean = false,
    val gcodeState: String = "UNKNOWN",   // IDLE, PREPARE, RUNNING, PAUSE, FINISH, FAILED
    val stage: String = "",
    val percent: Int = 0,
    val remainingMinutes: Int = 0,
    val layer: Int = 0,
    val totalLayers: Int = 0,
    val nozzleTemp: Float = 0f,
    val nozzleTarget: Float = 0f,
    val bedTemp: Float = 0f,
    val bedTarget: Float = 0f,
    val fanPercent: Int = 0,
    val speedLevel: Int = 2,
    val jobName: String = "",
    val sdCard: Boolean = true,
    val wifiSignal: String = "",
    val ams: List<AmsTray> = emptyList(),
    val externalSpool: AmsTray? = null,
    val printError: Int = 0,
)

/**
 * MQTT connection to the printer (LAN, port 8883, user "bblp", password = access code).
 * Needs LAN-only + Developer Mode on current firmware for commands to be accepted.
 */
class BambuMqtt(
    private val host: String,
    private val serial: String,
    private val accessCode: String,
    private val trust: PrinterTrust,
    private val onStatus: (PrinterStatus) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var client: MqttClient? = null
    private val state = JSONObject()
    private val seq = AtomicInteger(1)
    private var status = PrinterStatus()
    @Volatile private var pendingStart: CompletableDeferred<String?>? = null

    val isConnected: Boolean get() = client?.isConnected == true

    private val reportTopic get() = "device/$serial/report"
    private val requestTopic get() = "device/$serial/request"

    fun connect() {
        val c = MqttClient("ssl://$host:8883", "pocketslice_" + UUID.randomUUID().toString().take(8), MemoryPersistence())
        val opts = MqttConnectOptions().apply {
            userName = "bblp"
            password = accessCode.toCharArray()
            socketFactory = trust.socketFactory
            isHttpsHostnameVerificationEnabled = false   // IP address + self-signed cert (pinned instead)
            isCleanSession = true
            keepAliveInterval = 30
            connectionTimeout = 10
            isAutomaticReconnect = true
        }
        c.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                if (!reconnect) return
                // clean session: subscriptions are gone after an automatic reconnect
                try { c.subscribe(reportTopic, 0) } catch (_: Exception) {}
                status = status.copy(connected = true); onStatus(status)
                requestFullStatus()
            }
            override fun connectionLost(cause: Throwable?) {
                status = status.copy(connected = false); onStatus(status)
                onError("Connection lost: ${cause?.message ?: "unknown"}")
            }
            override fun messageArrived(topic: String?, message: MqttMessage?) {
                message ?: return
                try { handleReport(JSONObject(String(message.payload))) } catch (_: Exception) {}
            }
            override fun deliveryComplete(token: IMqttDeliveryToken?) {}
        })
        c.connect(opts)
        c.subscribe(reportTopic, 0)
        client = c
        status = status.copy(connected = true); onStatus(status)
        requestFullStatus()
    }

    fun disconnect() {
        try { client?.disconnect() } catch (_: Exception) {}
        try { client?.close() } catch (_: Exception) {}
        client = null
    }

    /** The A1/P1 only send changed fields; "pushall" asks for everything. */
    fun requestFullStatus() = publish(JSONObject().put("pushing", JSONObject()
        .put("sequence_id", nextSeq()).put("command", "pushall")))

    /**
     * Starts printing a .gcode.3mf that was uploaded to the printer's storage root.
     * @param amsMapping one entry per filament in the file: null = external spool, 0..15 = AMS slot
     */
    fun startPrint(remoteName: String, jobName: String, bedLeveling: Boolean, flowCalibration: Boolean,
                   timelapse: Boolean, amsMapping: List<Int?>, bedType: String = "auto") {
        val useAms = amsMapping.any { it != null }
        // 254 = the external spool holder when other filaments come from the AMS
        val mapping = if (!useAms) listOf(0) else amsMapping.map { it ?: 254 }
        val p = JSONObject()
            .put("sequence_id", nextSeq())
            .put("command", "project_file")
            .put("param", "Metadata/plate_1.gcode")
            .put("project_id", "0").put("profile_id", "0").put("task_id", "0").put("subtask_id", "0")
            .put("subtask_name", jobName)
            .put("url", "file:///sdcard/$remoteName")
            .put("md5", "")
            .put("timelapse", timelapse)
            .put("bed_type", bedType)
            .put("bed_levelling", bedLeveling)
            .put("flow_cali", flowCalibration)
            .put("vibration_cali", false)
            .put("layer_inspect", false)
            .put("use_ams", useAms)
            .put("ams_mapping", JSONArray(mapping))
        publish(JSONObject().put("print", p))
    }

    /**
     * Like [startPrint] but waits for the printer's answer.
     * @return null if accepted (or no answer within the timeout but the printer started preparing),
     *         otherwise the refusal reason.
     */
    suspend fun startPrintAwait(remoteName: String, jobName: String, bedLeveling: Boolean, flowCalibration: Boolean,
                                timelapse: Boolean, amsMapping: List<Int?>, bedType: String, timeoutMs: Long = 10_000): String? {
        if (!isConnected) return "not connected to the printer"
        val d = CompletableDeferred<String?>()
        pendingStart = d
        startPrint(remoteName, jobName, bedLeveling, flowCalibration, timelapse, amsMapping, bedType)
        val r = withTimeoutOrNull(timeoutMs) { d.await() }
        pendingStart = null
        if (r != null) return r.ifEmpty { null }
        // No explicit reply: accept if the printer is now preparing/running this job.
        val st = status.gcodeState.uppercase()
        return if (st == "PREPARE" || st == "RUNNING" || st == "SLICING") null else "no answer from the printer"
    }

    fun pause() = printCommand("pause")
    fun resume() = printCommand("resume")
    fun stop() = printCommand("stop")

    /** 1 silent, 2 standard, 3 sport, 4 ludicrous */
    fun setSpeed(level: Int) = publish(JSONObject().put("print", JSONObject()
        .put("sequence_id", nextSeq()).put("command", "print_speed").put("param", level.toString())))

    fun gcodeLine(line: String) = publish(JSONObject().put("print", JSONObject()
        .put("sequence_id", nextSeq()).put("command", "gcode_line").put("param", "$line\n")))

    fun setNozzleTarget(t: Int) = gcodeLine("M104 S$t")
    fun setBedTarget(t: Int) = gcodeLine("M140 S$t")
    fun home() = gcodeLine("G28")

    private fun printCommand(cmd: String) = publish(JSONObject().put("print", JSONObject()
        .put("sequence_id", nextSeq()).put("command", cmd).put("param", "")))

    private fun publish(json: JSONObject) {
        val c = client ?: run { onError("Not connected"); return }
        try {
            android.util.Log.i("PocketSliceMqtt", "send: $json")
            c.publish(requestTopic, MqttMessage(json.toString().toByteArray()).apply { qos = 0 })
        } catch (e: Exception) {
            onError("Send failed: ${e.message}")
        }
    }

    private fun nextSeq() = seq.getAndIncrement().toString()

    // ------------------------------------------------------------------ status

    private fun handleReport(msg: JSONObject) {
        // The printer answers every command on the report topic. Surface rejections,
        // e.g. when LAN-only + Developer Mode is off and the firmware refuses control.
        for (section in listOf("print", "system", "info")) {
            val o = msg.optJSONObject(section) ?: continue
            val cmd = o.optString("command")
            val result = o.optString("result")
            if (cmd.isNotEmpty() && cmd != "push_status" && result.isNotEmpty()) {
                android.util.Log.i("PocketSliceMqtt", "reply: $o")
                val ok = result.equals("success", true) || result.equals("ok", true)
                val reason = o.optString("reason").ifEmpty { o.optString("err_code") }
                if (cmd == "project_file" && pendingStart != null) {
                    pendingStart?.complete(if (ok) "" else "$result $reason".trim())
                } else if (!ok) {
                    onError("Printer refused '$cmd': $result ${reason}".trim())
                }
            }
        }
        val print = msg.optJSONObject("print") ?: return
        merge(state, print)
        status = parse(state).copy(connected = true)
        onStatus(status)
    }

    private fun merge(target: JSONObject, delta: JSONObject) {
        val keys = delta.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = delta.get(k)
            val existing = target.opt(k)
            if (v is JSONObject && existing is JSONObject) merge(existing, v) else target.put(k, v)
        }
    }

    private fun parse(s: JSONObject): PrinterStatus {
        val trays = ArrayList<AmsTray>()
        s.optJSONObject("ams")?.optJSONArray("ams")?.let { units ->
            for (u in 0 until units.length()) {
                val tr = units.getJSONObject(u).optJSONArray("tray") ?: continue
                for (t in 0 until tr.length()) {
                    val o = tr.getJSONObject(t)
                    trays.add(AmsTray(
                        slot = u * 4 + (o.optString("id").toIntOrNull() ?: t),
                        type = o.optString("tray_type"),
                        color = o.optString("tray_color"),
                        remain = o.optInt("remain", -1),
                        infoIdx = o.optString("tray_info_idx"),
                    ))
                }
            }
        }
        val ext = s.optJSONObject("vt_tray")?.let {
            AmsTray(254, it.optString("tray_type"), it.optString("tray_color"), it.optInt("remain", -1), it.optString("tray_info_idx"))
        }
        return PrinterStatus(
            gcodeState = s.optString("gcode_state", "UNKNOWN"),
            stage = stageName(s.optInt("stg_cur", -1)),
            percent = s.optInt("mc_percent"),
            remainingMinutes = s.optInt("mc_remaining_time"),
            layer = s.optInt("layer_num"),
            totalLayers = s.optInt("total_layer_num"),
            nozzleTemp = s.optDouble("nozzle_temper", 0.0).toFloat(),
            nozzleTarget = s.optDouble("nozzle_target_temper", 0.0).toFloat(),
            bedTemp = s.optDouble("bed_temper", 0.0).toFloat(),
            bedTarget = s.optDouble("bed_target_temper", 0.0).toFloat(),
            fanPercent = ((s.optString("cooling_fan_speed").toIntOrNull() ?: 0) * 100 / 15),
            speedLevel = s.optInt("spd_lvl", 2),
            jobName = s.optString("subtask_name"),
            sdCard = s.optBoolean("sdcard", true),
            wifiSignal = s.optString("wifi_signal"),
            ams = trays,
            externalSpool = ext,
            printError = s.optInt("print_error"),
        )
    }

    private fun stageName(stg: Int) = when (stg) {
        -1, 255 -> ""
        0 -> "Printing"
        1 -> "Auto bed leveling"
        2 -> "Heatbed preheating"
        3 -> "Vibration compensation"
        4 -> "Changing filament"
        5 -> "M400 pause"
        6 -> "Paused: filament runout"
        7 -> "Heating hotend"
        8 -> "Calibrating extrusion"
        9 -> "Scanning bed surface"
        10 -> "Inspecting first layer"
        11 -> "Identifying build plate"
        12 -> "Calibrating micro lidar"
        13 -> "Homing toolhead"
        14 -> "Cleaning nozzle tip"
        17 -> "Paused by user"
        19 -> "Calibrating extrusion flow"
        20 -> "Paused: nozzle temperature"
        21 -> "Paused: bed temperature"
        else -> "Stage $stg"
    }
}
