package com.pavel.pocketslice.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.PrinterConfig
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.printer.cameraFrames
import com.pavel.pocketslice.ui.theme.BambuColors
import kotlinx.coroutines.flow.catch

@Composable
fun DeviceScreen(state: UiState, vm: AppViewModel, onPickFile: () -> Unit) {
    val ap = state.activePrinter
    if (ap != null && ap.conn != com.pavel.pocketslice.printer.ConnType.BAMBU_LAN) {
        HostDeviceScreen(state, vm, ap, onPickFile)
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val st = state.status
        if (!st.connected) PrinterSetup(state, vm)

        if (st.connected) {
            Panel(state.printer.name.ifEmpty { "Printer" }, trailing = {
                TextButton(onClick = vm::disconnect) { Text("Disconnect") }
            }) {
                CameraView(state, vm)
                Spacer(Modifier.height(8.dp))
                Text(stateLabel(st.gcodeState) + if (st.stage.isNotEmpty()) " · ${st.stage}" else "",
                    fontSize = 15.sp, color = BambuColors.Green)
                if (st.jobName.isNotEmpty()) Text(st.jobName, fontSize = 13.sp, color = BambuColors.TextDim)
                if (st.gcodeState in listOf("RUNNING", "PAUSE", "PREPARE")) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth(),
                        color = BambuColors.Green)
                    Text("${st.percent}% · layer ${st.layer}/${st.totalLayers} · ${formatMinutes(st.remainingMinutes)}",
                        fontSize = 12.sp, color = BambuColors.TextDim)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        if (st.gcodeState == "PAUSE") Button(onClick = { vm.resume() }) { Text("Resume") }
                        else OutlinedButton(onClick = { vm.pause() }) { Text("Pause") }
                        OutlinedButton(onClick = { vm.stop() }) { Text("Stop", color = BambuColors.Error) }
                    }
                }
                if (!st.sdCard) Text("No microSD card detected. The printer needs one to receive files over LAN.",
                    color = BambuColors.Warning, fontSize = 12.sp)
            }

            Panel("Temperature & speed") {
                TempRow("Nozzle", st.nozzleTemp, st.nozzleTarget) { vm.setNozzle(it) }
                TempRow("Bed", st.bedTemp, st.bedTarget) { vm.setBed(it) }
                Text("Part fan ${st.fanPercent}%", fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1 to "Silent", 2 to "Standard", 3 to "Sport", 4 to "Ludicrous").forEach { (lvl, name) ->
                        FilterChip(selected = st.speedLevel == lvl, onClick = { vm.setSpeed(lvl) }, label = { Text(name, fontSize = 12.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedButton(onClick = { vm.home() }, enabled = st.gcodeState !in listOf("RUNNING", "PREPARE")) { Text("Home") }
                    OutlinedButton(onClick = { vm.refreshStatus() }) { Text("Refresh") }
                }
            }

            Panel("Filament & plate for the next print") {
                val opts = state.printOptions
                st.ams.forEach { t ->
                    SlotRow(opts.amsSlot == t.slot, "#" + t.color.take(6).ifEmpty { "444444" },
                        "AMS slot ${t.slot + 1}   ${t.type.ifEmpty { "empty" }}" + if (t.remain >= 0) "   ${t.remain}%" else "") {
                        vm.selectAmsSlot(t.slot)
                    }
                }
                SlotRow(opts.amsSlot == null, "#" + (st.externalSpool?.color?.take(6)?.ifEmpty { null } ?: "888888"),
                    "External spool   ${st.externalSpool?.type.orEmpty()}") { vm.selectAmsSlot(null) }
                Spacer(Modifier.height(6.dp))
                PlatePicker(opts.bedType, vm::setBedType)
            }
        }

        Panel("Send print") {
            val o = state.printOptions
            SettingSwitch("Bed leveling", o.bedLeveling) { vm.setPrintOptions(o.copy(bedLeveling = it)) }
            SettingSwitch("Flow dynamics calibration", o.flowCalibration) { vm.setPrintOptions(o.copy(flowCalibration = it)) }
            SettingSwitch("Timelapse", o.timelapse) { vm.setPrintOptions(o.copy(timelapse = it)) }
            SettingSwitch("Send only (start on printer screen)", o.sendOnly) { vm.setPrintOptions(o.copy(sendOnly = it)) }
            if (o.sendOnly) Text("Works without Developer Mode: the file is uploaded and you start it from the printer's Print files list.",
                fontSize = 11.sp, color = BambuColors.TextDim)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.sendToPrinter() }, enabled = !state.upload.active, modifier = Modifier.weight(1f)) {
                    Text(if (o.sendOnly) "Send sliced plate" else "Print sliced plate")
                }
                OutlinedButton(onClick = onPickFile, enabled = !state.upload.active, modifier = Modifier.weight(1f)) {
                    Text("Send .gcode.3mf…")
                }
            }
            val u = state.upload
            if (u.active || u.message.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                if (u.active && u.total > 0) {
                    LinearProgressIndicator(progress = { u.sent.toFloat() / u.total }, modifier = Modifier.fillMaxWidth(),
                        color = BambuColors.Green)
                }
                Text(u.message + if (u.active && u.total > 0) "  ${u.sent / 1024} / ${u.total / 1024} KB" else "",
                    fontSize = 12.sp, color = if (u.message.startsWith("Failed")) BambuColors.Error else BambuColors.TextDim)
            }
        }

        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        Panel("About") {
            Text("PocketSlice \u2014 free software under the GNU AGPL v3.0. Slicing engine: Bambu Studio libslic3r. " +
                "Printer profiles: Bambu Studio and OrcaSlicer (all AGPL-3.0). " +
                "Not affiliated with Bambu Lab.", fontSize = 11.sp, color = BambuColors.TextDim)
            TextButton(onClick = { uri.openUri(SOURCE_URL) }) { Text("Source code: github.com/pavel0009/PocketSlice", fontSize = 12.sp) }
            if (state.pro.isPro) Text("✓ PocketSlice Pro unlocked. Thank you!", fontSize = 12.sp, color = BambuColors.Green)
            else TextButton(onClick = { vm.showUpgrade(null) }) { Text("Get PocketSlice Pro", fontSize = 12.sp) }
        }
    }
}

@Composable
private fun PrinterSetup(state: UiState, vm: AppViewModel) {
    var ip by remember(state.printer) { mutableStateOf(state.printer.ip) }
    var serial by remember(state.printer) { mutableStateOf(state.printer.serial) }
    var code by remember(state.printer) { mutableStateOf(state.printer.accessCode) }
    var name by remember(state.printer) { mutableStateOf(state.printer.name) }

    LaunchedEffect(Unit) { vm.startDiscovery() }

    Panel("Connect printer (LAN)") {
        Text(
            "On the printer: Settings → Network → LAN Only Mode ON, then Developer Mode ON. " +
                "The access code is shown on the same screen; the serial is under Settings → Device.",
            fontSize = 12.sp, color = BambuColors.TextDim,
        )
        if (state.discovered.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Found on your network", fontSize = 12.sp, color = BambuColors.TextDim)
            state.discovered.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(6.dp))
                        .clickable { ip = p.ip; serial = p.serial; name = p.name }.padding(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontSize = 14.sp)
                        Text("${p.ip} · ${p.serial} · ${p.mode}", fontSize = 11.sp, color = BambuColors.TextDim)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        OutlinedTextField(ip, { ip = it }, label = { Text("IP address") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(serial, { serial = it.uppercase() }, label = { Text("Serial number") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { code = it }, label = { Text("Access code") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = {
                vm.savePrinter(PrinterConfig(ip, serial, code, name))
                vm.stopDiscovery()
                vm.connect()
            }) { Text("Connect") }
            TextButton(onClick = vm::forgetCertificate, enabled = serial.isNotBlank()) { Text("Forget certificate") }
        }
    }
}

@Composable
private fun CameraView(state: UiState, vm: AppViewModel) {
    val model = state.activePrinter?.model ?: state.machine?.model.orEmpty()
    if (model.isNotEmpty() && !com.pavel.pocketslice.printer.SetupGuides.hasInAppCamera(model)) {
        Text("Live camera for the $model isn't supported in the app yet.", fontSize = 12.sp, color = BambuColors.TextDim)
        return
    }
    if (!state.pro.isPro) {
        ProLockedRow("Live camera from the printer") { vm.showUpgrade("Live camera") }
        return
    }
    var on by remember { mutableStateOf(false) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val trust = remember(state.printer.serial) { vm.cameraTrust() }

    if (on && trust != null) {
        LaunchedEffect(state.printer.ip) {
            error = null
            cameraFrames(state.printer.ip, state.printer.accessCode, trust)
                .catch { error = "Camera: ${it.message}. Enable 'LAN mode liveview' on the printer." }
                .collect { frame = it }
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(BambuColors.Background, RoundedCornerShape(6.dp))
            .clickable { on = !on },
        contentAlignment = Alignment.Center,
    ) {
        val f = frame
        if (on && f != null) {
            Image(f.asImageBitmap(), "Printer camera", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            Text(error ?: if (on) "Connecting camera…" else "Tap to start camera", color = BambuColors.TextDim, fontSize = 13.sp)
        }
    }
}

@Composable
private fun TempRow(label: String, current: Float, target: Float, onSet: (Int) -> Unit) {
    var edit by remember { mutableStateOf("") }
    SettingRow("$label  ${current.toInt()}° / ${target.toInt()}°") {
        SmallField(edit, { edit = it.filter(Char::isDigit) }, "°C", width = 90)
        TextButton(onClick = { edit.toIntOrNull()?.let(onSet); edit = "" }) { Text("Set") }
    }
}

private fun stateLabel(s: String) = when (s) {
    "IDLE" -> "Idle"
    "PREPARE" -> "Preparing"
    "RUNNING" -> "Printing"
    "PAUSE" -> "Paused"
    "FINISH" -> "Finished"
    "FAILED" -> "Failed"
    else -> s.lowercase().replaceFirstChar { it.uppercase() }
}

const val SOURCE_URL = "https://github.com/pavel0009/PocketSlice"

/** The printer reports garbage (e.g. -2147483648) until it has an estimate. */
private fun formatMinutes(m: Int) = when {
    m < 0 || m > 60 * 24 * 30 -> "estimating time"
    m >= 60 -> "${m / 60}h ${m % 60}m left"
    else -> "${m}m left"
}


@Composable
private fun SlotRow(selected: Boolean, color: String, title: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .background(if (selected) BambuColors.GreenDark.copy(alpha = 0.35f) else BambuColors.Panel, RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) BambuColors.Green else BambuColors.Divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ColorDot(color, 22)
        Spacer(Modifier.width(10.dp))
        Text(title, fontSize = 13.sp, modifier = Modifier.weight(1f),
            fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else null)
        if (selected) Icon(Icons.Default.CheckCircle, "Selected", tint = BambuColors.Green, modifier = Modifier.size(20.dp))
    }
}
