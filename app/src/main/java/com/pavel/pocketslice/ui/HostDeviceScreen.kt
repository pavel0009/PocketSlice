package com.pavel.pocketslice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.Tab
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.printer.ConnType
import com.pavel.pocketslice.printer.SavedPrinter
import com.pavel.pocketslice.printer.SetupGuides
import com.pavel.pocketslice.ui.theme.BambuColors
import kotlinx.coroutines.delay

/** Device tab for Klipper / OctoPrint / PrusaLink printers, and for printers without a network link. */
@Composable
fun HostDeviceScreen(state: UiState, vm: AppViewModel, p: SavedPrinter, onPickFile: () -> Unit) {
    if (p.conn != ConnType.FILE_ONLY) {
        LaunchedEffect(p.id) { while (true) { vm.pollHost(); delay(3000) } }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Panel(p.name, trailing = { TextButton(onClick = { vm.setTab(Tab.HOME) }) { Text("Printers") } }) {
            Text("${p.model} · ${p.conn.label}" + if (p.host.isNotBlank()) " · ${p.host}" else "",
                fontSize = 12.sp, color = BambuColors.TextDim)
            Spacer(Modifier.height(6.dp))
            if (p.conn == ConnType.FILE_ONLY) {
                GuideSteps(SetupGuides.guide(p.vendor, p.model, p.conn))
                return@Panel
            }
            val st = state.hostStatus
            when {
                st == null -> Text("Connecting…", fontSize = 14.sp)
                st.state == "offline" -> {
                    Text("Can't reach the printer", color = BambuColors.Error, fontSize = 14.sp)
                    st.error?.let { Text(it, fontSize = 12.sp, color = BambuColors.TextDim) }
                    Text("Check the address and that the printer is on the same Wi-Fi. Tap ⓘ on Home for the setup guide.",
                        fontSize = 12.sp, color = BambuColors.TextDim)
                }
                else -> {
                    Text(st.state.replaceFirstChar { it.uppercase() }, fontSize = 15.sp, color = BambuColors.Green)
                    if (st.file.isNotEmpty()) Text(st.file, fontSize = 13.sp, color = BambuColors.TextDim)
                    if (st.active) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { st.progress / 100f }, modifier = Modifier.fillMaxWidth(),
                            color = BambuColors.Green)
                        Text("${st.progress}%" + if (st.remainingMinutes >= 0) " · ${st.remainingMinutes / 60}h ${st.remainingMinutes % 60}m left" else "",
                            fontSize = 12.sp, color = BambuColors.TextDim)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            if (st.state == "paused") Button(onClick = { vm.hostCommand("resume") }) { Text("Resume") }
                            else OutlinedButton(onClick = { vm.hostCommand("pause") }) { Text("Pause") }
                            OutlinedButton(onClick = { vm.hostCommand("cancel") }) { Text("Stop", color = BambuColors.Error) }
                        }
                    }
                    st.error?.takeIf { st.state == "error" }?.let { Text(it, fontSize = 12.sp, color = BambuColors.Error) }
                    Spacer(Modifier.height(6.dp))
                    Text("Nozzle ${st.nozzle.toInt()} / ${st.nozzleTarget.toInt()} °C   ·   Bed ${st.bed.toInt()} / ${st.bedTarget.toInt()} °C",
                        fontSize = 13.sp)
                }
            }
        }

        if (p.conn != ConnType.FILE_ONLY) Panel("Send print") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.sendToPrinter() }, enabled = !state.upload.active, modifier = Modifier.weight(1f)) {
                    Text("Print sliced plate")
                }
                OutlinedButton(onClick = onPickFile, enabled = !state.upload.active, modifier = Modifier.weight(1f)) {
                    Text("Send .gcode…")
                }
            }
            val u = state.upload
            if (u.active || u.message.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                if (u.active && u.total > 0) LinearProgressIndicator(progress = { u.sent.toFloat() / u.total },
                    modifier = Modifier.fillMaxWidth(), color = BambuColors.Green)
                Text(u.message + if (u.active && u.total > 0) "  ${u.sent / 1024} / ${u.total / 1024} KB" else "",
                    fontSize = 12.sp, color = if (u.message.startsWith("Failed")) BambuColors.Error else BambuColors.TextDim)
            }
        }
    }
}
