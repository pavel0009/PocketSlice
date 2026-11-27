package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.profiles.CustomFilament
import com.pavel.pocketslice.profiles.PresetRef
import com.pavel.pocketslice.ui.theme.BambuColors

// ------------------------------------------------------------------ helpers

/** "Bambu PLA Basic @BBL A1" → "Bambu PLA Basic" */
private fun shortName(n: String) = n.substringBefore(" @").trim()

/** Brand = first word of the preset name ("Bambu", "Generic", "PolyLite", ...). */
private fun brandOf(r: PresetRef) = if (r.isCustom) "My filaments" else shortName(r.name).substringBefore(' ')

/** Broad material family used by the filter chips. */
private fun familyOf(type: String): String {
    val t = type.uppercase()
    return when {
        t.startsWith("PLA") -> "PLA"
        t.startsWith("PETG") || t.startsWith("PET") || t.startsWith("PCTG") -> "PETG"
        t.startsWith("ABS") || t.startsWith("ASA") -> "ABS / ASA"
        t.startsWith("TPU") -> "TPU"
        t.startsWith("PA") || t.startsWith("PC") || t.startsWith("PP") || t.startsWith("PE") -> "PA / PC / other tech"
        t in setOf("PVA", "BVOH", "HIPS") || t.contains("SUPPORT") -> "Support"
        else -> "Other"
    }
}

private val familyOrder = listOf("PLA", "PETG", "ABS / ASA", "TPU", "PA / PC / other tech", "Support", "Other")

/** Tappable field showing the current filament; opens the picker. */
@Composable
fun FilamentField(state: UiState, vm: AppViewModel) {
    var open by remember { mutableStateOf(false) }
    val f = state.filament
    Row(
        Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
            .clickable { open = true }.padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ColorDot(state.filamentColor, 14)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("Filament", fontSize = 11.sp, color = BambuColors.TextDim)
            Text(f?.let { shortName(it.name) } ?: "Choose filament", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = BambuColors.TextDim)
    }
    if (open) FilamentPickerDialog(state, vm, onClose = { open = false })
}

// ------------------------------------------------------------------ picker

@Composable
fun FilamentPickerDialog(
    state: UiState, vm: AppViewModel,
    current: PresetRef? = state.filament,
    onPick: (PresetRef) -> Unit = { vm.selectFilament(it) },
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var family by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<PresetRef, CustomFilament?>?>(null) }

    val all = state.filaments
    val families = familyOrder.filter { fam -> all.any { familyOf(it.extra) == fam } }
    val q = query.trim()
    val shown = all.filter { r ->
        (family == null || familyOf(r.extra) == family) &&
            (q.isEmpty() || q.split(' ').all { w -> r.name.contains(w, true) || r.extra.contains(w, true) })
    }
    val groups = shown.groupBy(::brandOf).toList()
        .sortedWith(compareBy({ it.first != "My filaments" }, { it.first != "Bambu" }, { it.first != "Generic" }, { it.first }))

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
                Column(Modifier.weight(1f)) {
                    Text("Filament", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.machine?.name.orEmpty(), fontSize = 11.sp, color = BambuColors.TextDim, maxLines = 1)
                }
                TextButton(onClick = { current?.let { editing = it to null } }) {
                    Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Custom")
                }
            }
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search, e.g. \"petg hf\" or \"silk\"") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear") } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = family == null, onClick = { family = null }, label = { Text("All (${all.size})") })
                families.forEach { fam ->
                    FilterChip(selected = family == fam, onClick = { family = if (family == fam) null else fam },
                        label = { Text("$fam (${all.count { familyOf(it.extra) == fam }})") })
                }
            }
            if (shown.isEmpty()) {
                Text("No filament matches \"$query\".", color = BambuColors.TextDim, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
            }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 120.dp)) {
                groups.forEach { (brand, list) ->
                    item(key = "h_$brand") {
                        Text("$brand  ·  ${list.size}", fontSize = 12.sp, color = BambuColors.Green, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 4.dp))
                    }
                    items(list, key = { it.file }) { r ->
                        val sel = r.file == current?.file
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp)
                                .background(if (sel) BambuColors.GreenDark.copy(alpha = 0.3f) else BambuColors.Panel, RoundedCornerShape(8.dp))
                                .clickable { onPick(r); onClose() }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ColorDot(r.color.ifEmpty { "#888888" }, 14)
                            Spacer(Modifier.width(10.dp))
                            Text(shortName(r.name), fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.extra, fontSize = 11.sp, color = BambuColors.TextDim,
                                modifier = Modifier.border(1.dp, BambuColors.Divider, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            if (r.isCustom) {
                                val c = state.customFilaments.firstOrNull { it.ref.file == r.file }
                                IconButton(onClick = { if (c != null) editing = r to c }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Edit, "Edit", Modifier.size(16.dp), tint = BambuColors.TextDim)
                                }
                            }
                            if (sel) Icon(Icons.Default.CheckCircle, "Selected", tint = BambuColors.Green, modifier = Modifier.padding(start = 6.dp).size(18.dp))
                        }
                    }
                }
            }
        }
    }

    editing?.let { (base, existing) ->
        CustomFilamentEditor(state, vm, base, existing, onClose = { editing = null }, onSaved = { editing = null; onClose() })
    }
}

// ------------------------------------------------------------------ custom filament editor

private data class FieldDef(val key: String, val label: String, val unit: String, val alsoFirstLayer: Boolean = false)

private val fieldGroups = listOf(
    "Temperatures" to listOf(
        FieldDef("nozzle_temperature", "Nozzle", "°C"),
        FieldDef("nozzle_temperature_initial_layer", "Nozzle, first layer", "°C"),
        FieldDef("textured_plate_temp", "Bed: Textured PEI", "°C", alsoFirstLayer = true),
        FieldDef("hot_plate_temp", "Bed: Smooth PEI / High Temp", "°C", alsoFirstLayer = true),
        FieldDef("cool_plate_temp", "Bed: Cool Plate", "°C", alsoFirstLayer = true),
        FieldDef("supertack_plate_temp", "Bed: Cool Plate SuperTack", "°C", alsoFirstLayer = true),
        FieldDef("eng_plate_temp", "Bed: Engineering Plate", "°C", alsoFirstLayer = true),
    ),
    "Flow" to listOf(
        FieldDef("filament_max_volumetric_speed", "Max volumetric speed", "mm³/s"),
        FieldDef("filament_flow_ratio", "Flow ratio", ""),
        FieldDef("filament_retraction_length", "Retraction length (empty = printer default)", "mm"),
    ),
    "Cooling" to listOf(
        FieldDef("fan_min_speed", "Part fan min", "%"),
        FieldDef("fan_max_speed", "Part fan max", "%"),
    ),
    "Spool" to listOf(
        FieldDef("filament_cost", "Price per kg", ""),
        FieldDef("filament_density", "Density", "g/cm³"),
    ),
)

@Composable
private fun CustomFilamentEditor(
    state: UiState, vm: AppViewModel, base: PresetRef, existing: CustomFilament?,
    onClose: () -> Unit, onSaved: () -> Unit,
) {
    // A custom filament is always built on a system preset; editing one starts from its own base.
    val baseRef = existing?.let { PresetRef(it.baseName, it.baseFile, it.type) } ?: base
    var name by remember { mutableStateOf(existing?.name ?: (shortName(base.name) + " (custom)")) }
    var color by remember { mutableStateOf(existing?.color ?: state.filamentColor) }
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            fieldGroups.flatMap { it.second }.forEach { f ->
                put(f.key, existing?.overrides?.get(f.key) ?: vm.filamentValue(baseRef, f.key).orEmpty())
            }
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(BambuColors.Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
                Column(Modifier.weight(1f)) {
                    Text(if (existing != null) "Edit custom filament" else "New custom filament", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Based on ${shortName(baseRef.name)}", fontSize = 11.sp, color = BambuColors.TextDim, maxLines = 1)
                }
                Button(onClick = {
                    val baseValues = fieldGroups.flatMap { it.second }.associate { it.key to vm.filamentValue(baseRef, it.key).orEmpty() }
                    val overrides = LinkedHashMap<String, String>()
                    fieldGroups.flatMap { it.second }.forEach { f ->
                        val v = values[f.key].orEmpty().trim().replace(',', '.')
                        if (v.isNotEmpty() && v != baseValues[f.key]) {
                            overrides[f.key] = v
                            if (f.alsoFirstLayer) overrides[f.key + "_initial_layer"] = v
                        }
                    }
                    vm.saveCustomFilament(CustomFilament(
                        id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                        name = name.trim().ifEmpty { shortName(baseRef.name) + " (custom)" },
                        machine = existing?.machine ?: state.machine?.name.orEmpty(),
                        baseFile = baseRef.file, baseName = baseRef.name, type = baseRef.extra.ifEmpty { "PLA" },
                        color = color, overrides = overrides,
                    ))
                    onSaved()
                }, modifier = Modifier.padding(end = 6.dp)) { Text("Save") }
            }

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Panel("Name & colour") {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("#00AE42", "#FFFFFF", "#000000", "#C12E1F", "#F4EE2A", "#0A2989", "#5E43B7",
                            "#F99963", "#898989", "#9D432C", "#E8AFCF", "#00B1B7").forEach { c ->
                            ColorDot(c, 26, onClick = { color = c }, selected = c.equals(color, true))
                        }
                    }
                    Text("Type: ${baseRef.extra}", fontSize = 12.sp, color = BambuColors.TextDim, modifier = Modifier.padding(top = 6.dp))
                }
                fieldGroups.forEach { (title, fields) ->
                    Panel(title) {
                        fields.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                                Text(f.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                OutlinedTextField(values[f.key].orEmpty(), { values[f.key] = it }, singleLine = true,
                                    suffix = { if (f.unit.isNotEmpty()) Text(f.unit, fontSize = 12.sp) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.width(130.dp))
                            }
                        }
                    }
                }
                Text("Only values you change are saved; everything else comes from ${shortName(baseRef.name)}. " +
                    "Bed temperatures apply to the first layer too.", fontSize = 11.sp, color = BambuColors.TextDim)
                if (existing != null) TextButton(onClick = { confirmDelete = true }) {
                    Text("Delete this filament", color = BambuColors.Error)
                }
            }
        }
    }

    if (confirmDelete && existing != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.name}?") },
            confirmButton = { TextButton(onClick = { vm.deleteCustomFilament(existing.id); confirmDelete = false; onSaved() }) {
                Text("Delete", color = BambuColors.Error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Filament 2, 3, ... of a multi-colour plate: preset, colour, AMS slot, remove. */
@Composable
fun ExtraFilamentRow(state: UiState, vm: AppViewModel, index: Int, f: com.pavel.pocketslice.PlateFilament) {
    var pick by remember { mutableStateOf(false) }
    var colors by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(8.dp)).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).background(BambuColors.Panel, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                Text("$index", fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            ColorDot(f.color, 20, onClick = { colors = !colors })
            Spacer(Modifier.width(8.dp))
            Text(shortName(f.ref.name), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable { pick = true })
            IconButton(onClick = { vm.removeFilament(index) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, "Remove filament $index", tint = BambuColors.TextDim)
            }
        }
        if (colors) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("#00AE42", "#FFFFFF", "#000000", "#C12E1F", "#F4EE2A", "#0A2989", "#5E43B7",
                "#F99963", "#898989", "#9D432C", "#E8AFCF", "#00B1B7").forEach { c ->
                ColorDot(c, 26, onClick = { vm.setExtraColor(index, c); colors = false }, selected = c.equals(f.color, true))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("AMS", fontSize = 11.sp, color = BambuColors.TextDim)
            (0..3).forEach { sl ->
                FilterChip(selected = f.amsSlot == sl, onClick = { vm.setExtraSlot(index, sl) }, label = { Text("A${sl + 1}", fontSize = 11.sp) })
            }
            FilterChip(selected = f.amsSlot == null, onClick = { vm.setExtraSlot(index, null) }, label = { Text("Ext", fontSize = 11.sp) })
        }
    }
    if (pick) FilamentPickerDialog(state, vm, current = f.ref, onPick = { vm.setExtraFilament(index, it) }, onClose = { pick = false })
}
