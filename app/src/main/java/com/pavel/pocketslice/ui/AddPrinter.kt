package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.printer.ConnType
import com.pavel.pocketslice.printer.SavedPrinter
import com.pavel.pocketslice.printer.SetupGuides
import com.pavel.pocketslice.profiles.PrinterModel
import com.pavel.pocketslice.profiles.PrinterVendor
import com.pavel.pocketslice.ui.theme.BambuColors

/**
 * Add / edit a printer: brand → model → nozzle + connection → setup guide and details.
 * When [editing] is set the wizard opens on the last step with its values.
 */
@Composable
fun AddPrinterDialog(state: UiState, vm: AppViewModel, editing: SavedPrinter?, onClose: () -> Unit) {
    val initModel = editing?.let { e -> state.vendors.firstOrNull { it.id == e.vendor }?.models?.firstOrNull { it.name == e.model } }
    var step by remember { mutableStateOf(if (initModel != null) 3 else 0) }
    var vendor by remember { mutableStateOf(state.vendors.firstOrNull { it.id == editing?.vendor }) }
    var model by remember { mutableStateOf(initModel) }
    var machineName by remember { mutableStateOf(editing?.machine ?: "") }
    var conn by remember { mutableStateOf(editing?.conn ?: ConnType.BAMBU_LAN) }
    var query by remember { mutableStateOf("") }

    var name by remember { mutableStateOf(editing?.name ?: "") }
    var host by remember { mutableStateOf(editing?.host ?: "") }
    var serial by remember { mutableStateOf(editing?.serial ?: "") }
    var code by remember { mutableStateOf(editing?.accessCode ?: "") }
    var apiKey by remember { mutableStateOf(editing?.apiKey ?: "") }
    var user by remember { mutableStateOf(editing?.user ?: "maker") }
    var password by remember { mutableStateOf(editing?.password ?: "") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    // custom printer editor: null = closed, Pair(open, existing)
    var customEdit by remember { mutableStateOf<Pair<Boolean, com.pavel.pocketslice.profiles.CustomMachine?>?>(null) }

    fun build(): SavedPrinter? {
        val m = model ?: return null
        return SavedPrinter(
            id = editing?.id ?: java.util.UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { m.name.removePrefix("Bambu Lab ").let { if (m.vendor == "BBL") "Bambu $it" else m.name } },
            machine = machineName.ifEmpty { m.machines.first().name },
            vendor = m.vendor, model = m.name, conn = conn,
            host = host.trim(), serial = serial.trim(), accessCode = code.trim(),
            apiKey = apiKey.trim(), user = user.trim(), password = password,
        )
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            // ---- header
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (step == 0 || (editing != null && step == 3)) onClose() else step-- }) {
                    Icon(if (step == 0) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack, "Back")
                }
                Column(Modifier.weight(1f)) {
                    Text(if (editing != null) "Edit printer" else "Add printer", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(listOf("Choose the brand", "Choose the model", "Nozzle and connection", "Set it up")[step],
                        fontSize = 12.sp, color = BambuColors.TextDim)
                }
                Text("${step + 1}/4", fontSize = 12.sp, color = BambuColors.TextDim, modifier = Modifier.padding(end = 12.dp))
            }

            when (step) {
                // ---- 1. brand
                0 -> {
                    OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search printers") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        modifier = Modifier.fillMaxWidth().padding(8.dp))
                    // a printer that isn't in the library
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
                            .background(BambuColors.GreenDark.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                            .border(1.dp, BambuColors.Green.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .clickable { customEdit = true to null }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("+ Custom printer", fontSize = 15.sp, color = BambuColors.Green, fontWeight = FontWeight.SemiBold)
                            Text("Not in the list? Set up any printer: bed size, firmware and G-code.", fontSize = 11.sp, color = BambuColors.TextDim)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = BambuColors.Green)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (query.isBlank()) {
                        ListOf(state.vendors, { it.name }, { "${it.models.size} models" },
                            image = { v -> v.models.firstOrNull { it.cover.isNotEmpty() }?.cover }) { vendor = it; step = 1 }
                    } else {
                        val hits = state.vendors.flatMap { it.models }.filter { it.name.contains(query.trim(), true) }
                        ListOf(hits, { it.name }, { "${it.machines.size} nozzle size(s)" }, image = { it.cover }) { m ->
                            vendor = state.vendors.first { it.id == m.vendor }; model = m
                            machineName = defaultMachine(m); conn = SetupGuides.connectionsFor(m.vendor, m.name, flavor(m)).first()
                            step = 2
                        }
                    }
                }
                // ---- 2. model
                1 -> ListOf(vendor?.models.orEmpty(), { it.name }, { m -> m.machines.joinToString(" · ") { it.nozzle + " mm" } },
                    image = { it.cover }) { m ->
                    model = m; machineName = defaultMachine(m)
                    conn = SetupGuides.connectionsFor(m.vendor, m.name, flavor(m)).first()
                    step = 2
                }
                // ---- 3. nozzle + connection
                2 -> model?.let { m ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Panel(m.name) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { PrinterImage(m.cover, 160.dp) }
                            Spacer(Modifier.height(8.dp))
                            Text("Nozzle", fontSize = 12.sp, color = BambuColors.TextDim)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                m.machines.forEach { mp ->
                                    FilterChip(selected = machineName == mp.name, onClick = { machineName = mp.name },
                                        label = { Text("${mp.nozzle} mm") })
                                }
                            }
                            val mp = m.machines.firstOrNull { it.name == machineName }
                            if (m.vendor == com.pavel.pocketslice.profiles.CUSTOM_VENDOR && mp != null) {
                                TextButton(onClick = { customEdit = true to vm.customMachineOf(mp) },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                    Text("Edit printer settings (bed, firmware, G-code)", fontSize = 12.sp)
                                }
                            }
                            if (mp != null) Text("Bed ${mp.bedWidth.toInt()} × ${mp.bedDepth.toInt()} × ${mp.maxHeight.toInt()} mm · " +
                                "${mp.gcodeFlavor} G-code", fontSize = 11.sp, color = BambuColors.TextDim)
                        }
                        Panel("How do you send prints to it?") {
                            val options = SetupGuides.connectionsFor(m.vendor, m.name, flavor(m))
                            options.forEachIndexed { i, c ->
                                Row(Modifier.fillMaxWidth().clickable { conn = c }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = conn == c, onClick = { conn = c })
                                    Column {
                                        Text(c.label, fontSize = 14.sp)
                                        if (i == 0 && options.size > 1) Text("Recommended", fontSize = 11.sp, color = BambuColors.Green)
                                    }
                                }
                            }
                        }
                        Button(onClick = { testResult = null; step = 3 }, modifier = Modifier.fillMaxWidth()) { Text("Next: setup guide") }
                    }
                }
                // ---- 4. guide + details
                else -> model?.let { m ->
                    val g = SetupGuides.guide(m.vendor, m.name, conn)
                    if (conn == ConnType.BAMBU_LAN) {
                        DisposableEffect(Unit) { vm.startDiscovery(); onDispose { vm.stopDiscovery() } }
                    }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Panel(g.title) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                                PrinterImage(m.cover, 64.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("${m.name}\n${conn.label}", fontSize = 13.sp, color = BambuColors.TextDim)
                            }
                            GuideSteps(g)
                        }

                        Panel("Printer details") {
                            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true,
                                placeholder = { Text(m.name) }, modifier = Modifier.fillMaxWidth())
                            when (conn) {
                                ConnType.BAMBU_LAN -> {
                                    val found = state.discovered
                                    if (found.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text("Found on your network: tap to fill in", fontSize = 12.sp, color = BambuColors.TextDim)
                                        found.forEach { p ->
                                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                                .background(BambuColors.PanelRaised, RoundedCornerShape(6.dp))
                                                .clickable { host = p.ip; serial = p.serial; if (name.isBlank()) name = p.name }
                                                .padding(8.dp)) {
                                                Column {
                                                    Text(p.name, fontSize = 14.sp)
                                                    Text("${p.ip} · ${p.serial}", fontSize = 11.sp, color = BambuColors.TextDim)
                                                }
                                            }
                                        }
                                    } else {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Searching your network for Bambu printers…", fontSize = 12.sp, color = BambuColors.TextDim)
                                        }
                                    }
                                    Field(host, { host = it }, "IP address", KeyboardType.Uri)
                                    Field(serial, { serial = it.uppercase() }, "Serial number")
                                    Field(code, { code = it }, "Access code", secret = true)
                                }
                                ConnType.MOONRAKER -> {
                                    Field(host, { host = it }, "IP address (port 7125 by default)", KeyboardType.Uri)
                                    Field(apiKey, { apiKey = it }, "API key (only if authorization is on)", secret = true)
                                }
                                ConnType.OCTOPRINT -> {
                                    Field(host, { host = it }, "OctoPrint address, e.g. 192.168.1.40", KeyboardType.Uri)
                                    Field(apiKey, { apiKey = it }, "API key", secret = true)
                                }
                                ConnType.PRUSALINK -> {
                                    Field(host, { host = it }, "Printer IP address", KeyboardType.Uri)
                                    Field(user, { user = it }, "Username")
                                    Field(password, { password = it }, "Password", secret = true)
                                    Field(apiKey, { apiKey = it }, "API key (older firmware, instead of password)", secret = true)
                                }
                                ConnType.FILE_ONLY -> {}
                            }
                            testResult?.let { (ok, msg) ->
                                Text((if (ok) "✓ " else "✗ ") + msg, fontSize = 12.sp,
                                    color = if (ok) BambuColors.Green else BambuColors.Error, modifier = Modifier.padding(top = 6.dp))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                if (conn != ConnType.FILE_ONLY) OutlinedButton(
                                    onClick = { build()?.let { p -> testing = true; testResult = null
                                        vm.testPrinter(p) { ok, msg -> testing = false; testResult = ok to msg } } },
                                    enabled = !testing && host.isNotBlank(), modifier = Modifier.weight(1f),
                                ) {
                                    if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    else Text("Test connection")
                                }
                                Button(
                                    onClick = { build()?.let { vm.upsertPrinter(it); onClose() } },
                                    enabled = conn == ConnType.FILE_ONLY || host.isNotBlank(),
                                    modifier = Modifier.weight(1f),
                                ) { Text("Save") }
                            }
                        }
                    }
                }
            }
        }
    }
    customEdit?.let { (_, existingCustom) ->
        CustomPrinterEditor(vm, existingCustom, onClose = { customEdit = null }) { pm ->
            customEdit = null
            model = pm
            machineName = pm.machines.first().name
            conn = SetupGuides.connectionsFor(pm.vendor, pm.name, flavor(pm)).first()
            if (name.isBlank()) name = pm.name
            step = 2
        }
    }
}

private fun flavor(m: PrinterModel) = m.machines.firstOrNull()?.gcodeFlavor ?: "marlin"
private fun defaultMachine(m: PrinterModel) = (m.machines.firstOrNull { it.nozzle == "0.4" } ?: m.machines.first()).name

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String,
                  type: KeyboardType = KeyboardType.Text, secret: Boolean = false) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun <T> ListOf(items: List<T>, title: (T) -> String, subtitle: (T) -> String,
                        image: ((T) -> String?)? = null, onPick: (T) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 120.dp),
    ) {
        items(items) { item ->
            Row(
                Modifier.fillMaxWidth().background(BambuColors.Panel, RoundedCornerShape(8.dp))
                    .clickable { onPick(item) }.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (image != null) { PrinterImage(image(item), 56.dp); Spacer(Modifier.width(12.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(title(item), fontSize = 15.sp)
                    Text(subtitle(item), fontSize = 11.sp, color = BambuColors.TextDim)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = BambuColors.TextDim)
            }
        }
    }
}
