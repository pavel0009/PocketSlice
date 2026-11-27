package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.profiles.CustomMachine
import com.pavel.pocketslice.profiles.MachinePreset
import com.pavel.pocketslice.profiles.PrinterModel
import com.pavel.pocketslice.ui.theme.BambuColors

/**
 * Create or edit a printer that isn't in the library. It starts from the closest existing printer
 * (so filament and process presets are tuned), then the bed size, firmware and G-code are changed.
 */
@Composable
fun CustomPrinterEditor(vm: AppViewModel, existing: CustomMachine?, onClose: () -> Unit, onSaved: (PrinterModel) -> Unit) {
    val machines = remember { vm.systemMachines.filter { !it.isBambu } + vm.systemMachines.filter { it.isBambu } }
    val default = machines.firstOrNull { it.name == existing?.baseName }
        ?: machines.firstOrNull { it.name.startsWith("Creality Ender-3 V2 0.4") } ?: machines.first()
    var base by remember { mutableStateOf(default) }
    var pickBase by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun bv(key: String) = vm.machineValue(base.name, key).orEmpty()
    fun num(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()

    var name by remember { mutableStateOf(existing?.name ?: "") }
    var w by remember { mutableStateOf(num(existing?.width ?: base.bedWidth)) }
    var d by remember { mutableStateOf(num(existing?.depth ?: base.bedDepth)) }
    var h by remember { mutableStateOf(num(existing?.height ?: base.maxHeight)) }
    var center by remember { mutableStateOf(existing?.centerOrigin ?: false) }
    var flavor by remember { mutableStateOf(existing?.flavor ?: base.gcodeFlavor) }
    var rLen by remember { mutableStateOf(existing?.retractLength ?: bv("retraction_length")) }
    var rSpeed by remember { mutableStateOf(existing?.retractSpeed ?: bv("retraction_speed")) }
    var start by remember { mutableStateOf(existing?.startGcode ?: bv("machine_start_gcode")) }
    var end by remember { mutableStateOf(existing?.endGcode ?: bv("machine_end_gcode")) }

    fun applyBase(m: MachinePreset) {
        base = m
        w = num(m.bedWidth); d = num(m.bedDepth); h = num(m.maxHeight); flavor = m.gcodeFlavor
        rLen = bv("retraction_length"); rSpeed = bv("retraction_speed")
        start = bv("machine_start_gcode"); end = bv("machine_end_gcode")
    }

    val valid = name.isNotBlank() && (w.toFloatOrNull() ?: 0f) > 10f && (d.toFloatOrNull() ?: 0f) > 10f && (h.toFloatOrNull() ?: 0f) > 10f
    val nameTaken = existing?.name != name.trim() && vm.systemMachines.any { it.name == name.trim() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
                Text(if (existing != null) "Edit custom printer" else "Custom printer", fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Button(enabled = valid && !nameTaken, modifier = Modifier.padding(end = 6.dp), onClick = {
                    val c = CustomMachine(
                        id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                        name = name.trim(), baseName = base.name,
                        width = w.toFloat(), depth = d.toFloat(), height = h.toFloat(), centerOrigin = center, flavor = flavor,
                        startGcode = start.takeIf { it != bv("machine_start_gcode") },
                        endGcode = end.takeIf { it != bv("machine_end_gcode") },
                        retractLength = rLen.trim().takeIf { it.isNotEmpty() && it != bv("retraction_length") },
                        retractSpeed = rSpeed.trim().takeIf { it.isNotEmpty() && it != bv("retraction_speed") },
                    )
                    vm.saveCustomMachine(c)?.let(onSaved)
                }) { Text(if (existing != null) "Save" else "Next") }
            }

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Panel("Printer") {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name, e.g. Prusa MK4 or My Ender") },
                        isError = nameTaken, modifier = Modifier.fillMaxWidth())
                    if (nameTaken) Text("That name is already used by a library printer.", fontSize = 11.sp, color = BambuColors.Error)
                    Spacer(Modifier.size(8.dp))
                    Text("Start from the most similar printer", fontSize = 12.sp, color = BambuColors.TextDim)
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp).background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
                            .clickable { pickBase = true }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(base.name, fontSize = 14.sp)
                            Text("Its filament and print presets are used. Pick one with the same nozzle size and a similar " +
                                "extruder (direct drive or Bowden).", fontSize = 11.sp, color = BambuColors.TextDim)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = BambuColors.TextDim)
                    }
                }

                Panel("Build volume") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField(w, { w = it }, "Width X", "mm", Modifier.weight(1f))
                        NumField(d, { d = it }, "Depth Y", "mm", Modifier.weight(1f))
                        NumField(h, { h = it }, "Height Z", "mm", Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { center = !center }) {
                        Checkbox(center, { center = it })
                        Text("Origin (0,0) is the bed centre (delta and some Klipper printers)", fontSize = 12.sp)
                    }
                }

                Panel("Firmware") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("marlin" to "Marlin", "klipper" to "Klipper", "reprapfirmware" to "RepRap").forEach { (k, label) ->
                            FilterChip(selected = flavor == k, onClick = { flavor = k }, label = { Text(label) })
                        }
                    }
                    Spacer(Modifier.size(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField(rLen, { rLen = it }, "Retraction", "mm", Modifier.weight(1f))
                        NumField(rSpeed, { rSpeed = it }, "Retract speed", "mm/s", Modifier.weight(1f))
                    }
                    Text("Bowden printers usually retract 4-6 mm, direct drive 0.5-2 mm.", fontSize = 11.sp, color = BambuColors.TextDim)
                }

                Panel("Start G-code") {
                    GcodeField(start) { start = it }
                    TextButton(onClick = { start = bv("machine_start_gcode") }, contentPadding = PaddingValues(0.dp)) {
                        Text("Reset to ${base.model}'s", fontSize = 12.sp)
                    }
                }
                Panel("End G-code") {
                    GcodeField(end) { end = it }
                    TextButton(onClick = { end = bv("machine_end_gcode") }, contentPadding = PaddingValues(0.dp)) {
                        Text("Reset to ${base.model}'s", fontSize = 12.sp)
                    }
                }
                Text("Tip: copy the start/end G-code from your printer's official slicer profile (Cura, PrusaSlicer, " +
                    "OrcaSlicer) if your printer needs something special. Placeholders like [bed_temperature_initial_layer] " +
                    "and [nozzle_temperature_initial_layer] are filled in when slicing.",
                    fontSize = 11.sp, color = BambuColors.TextDim)
                if (existing != null) TextButton(onClick = { confirmDelete = true }) {
                    Text("Delete this custom printer", color = BambuColors.Error)
                }
            }
        }
    }

    if (pickBase) BasePrinterPicker(machines, onPick = { applyBase(it); pickBase = false }, onClose = { pickBase = false })

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.name}?") },
            text = { Text("Printers using it are removed from My printers too.", fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { vm.deleteCustomMachine(existing.id); confirmDelete = false; onClose() }) {
                Text("Delete", color = BambuColors.Error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NumField(value: String, onChange: (String) -> Unit, label: String, unit: String, modifier: Modifier) {
    OutlinedTextField(value, { onChange(it.replace(',', '.')) }, singleLine = true, label = { Text(label, fontSize = 11.sp) },
        suffix = { Text(unit, fontSize = 11.sp) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier)
}

@Composable
private fun GcodeField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = BambuColors.Text))
}

@Composable
private fun BasePrinterPicker(machines: List<MachinePreset>, onPick: (MachinePreset) -> Unit, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
                Text("Most similar printer", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("Search, e.g. ender 0.4 or voron") },
                leadingIcon = { Icon(Icons.Default.Search, null) }, modifier = Modifier.fillMaxWidth().padding(8.dp))
            val shown = machines.filter { m -> q.isBlank() || q.trim().split(' ').all { m.name.contains(it, true) } }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), contentPadding = PaddingValues(bottom = 120.dp)) {
                items(shown, key = { it.name }) { m ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).background(BambuColors.Panel, RoundedCornerShape(8.dp))
                        .clickable { onPick(m) }.padding(10.dp)) {
                        Text(m.name, fontSize = 14.sp)
                        Text("${m.bedWidth.toInt()}×${m.bedDepth.toInt()}×${m.maxHeight.toInt()} mm · ${m.gcodeFlavor}",
                            fontSize = 11.sp, color = BambuColors.TextDim)
                    }
                }
            }
        }
    }
}
