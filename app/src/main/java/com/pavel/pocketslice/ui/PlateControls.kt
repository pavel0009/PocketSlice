package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.BedType
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.profiles.QuickSettings
import com.pavel.pocketslice.ui.theme.BambuColors

// ------------------------------------------------------------------ filament slot + build plate

/**
 * Which spool to print with and on which plate, like Bambu Studio's filament list with the
 * "Sync" button. Slots come from the printer's AMS lite; slot 1 is the default.
 */
@Composable
fun FilamentPlateBar(state: UiState, vm: AppViewModel, modifier: Modifier = Modifier, showPlate: Boolean = true) {
    val opts = state.printOptions
    val ams = state.status.ams
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Filament", fontSize = 12.sp, color = BambuColors.TextDim, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.withPro("Sync filament colours and types from the AMS") { vm.syncFromPrinter() } }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Default.Sync, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Sync", fontSize = 12.sp)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ams.isEmpty()) {
                // Not synced yet: show the 4 AMS lite slots with slot 1 preselected
                (0..3).forEach { slot ->
                    SlotChip("${slot + 1}", if (slot == opts.amsSlot) state.filamentColor else "#3A3C40", "",
                        selected = opts.amsSlot == slot) { vm.selectAmsSlot(slot) }
                }
            } else {
                ams.forEach { t ->
                    SlotChip("${t.slot + 1}", "#" + t.color.take(6).ifEmpty { "3A3C40" }, t.type,
                        selected = opts.amsSlot == t.slot) { vm.selectAmsSlot(t.slot) }
                }
            }
            val ext = state.status.externalSpool
            SlotChip("Ext", ext?.color?.take(6)?.takeIf { it.length == 6 }?.let { "#$it" } ?: "#3A3C40",
                ext?.type.orEmpty(), selected = opts.amsSlot == null) { vm.selectAmsSlot(null) }
        }
        if (showPlate) PlatePicker(opts.bedType, vm::setBedType)
    }
}

@Composable
private fun SlotChip(label: String, color: String, type: String, selected: Boolean, onClick: () -> Unit) {
    val c = parseColor(color)
    val light = (c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f) > 0.6f
    Column(
        Modifier
            .background(if (selected) BambuColors.GreenDark.copy(alpha = 0.35f) else BambuColors.PanelRaised, RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) BambuColors.Green else BambuColors.Divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(26.dp).background(c, CircleShape).border(1.dp, BambuColors.Divider, CircleShape),
            contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (light) Color.Black else Color.White)
        }
        Text(type.ifEmpty { "—" }, fontSize = 10.sp, color = if (selected) BambuColors.Text else BambuColors.TextDim)
    }
}

@Composable
fun PlatePicker(selected: BedType, onSelect: (BedType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
                .clickable { open = true }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Plate", fontSize = 12.sp, color = BambuColors.TextDim)
            Spacer(Modifier.width(8.dp))
            Text(selected.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("change", fontSize = 11.sp, color = BambuColors.Green)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            BedType.entries.forEach { b ->
                DropdownMenuItem(text = { Text(b.label + if (b == selected) "  ✓" else "") },
                    onClick = { open = false; onSelect(b) })
            }
        }
    }
}

// ------------------------------------------------------------------ move / rotate / scale

/**
 * Compact, non-modal move / rotate / scale panel that sits over the bottom of the 3D view,
 * so the model stays visible. Rotation is also possible by dragging the rings on the model.
 */
@Composable
fun TransformPanel(
    state: UiState, vm: AppViewModel, tab: Int, onTab: (Int) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
) {
    val obj = state.objects.firstOrNull { it.id == state.selectedId }
    Column(
        modifier.fillMaxWidth().padding(8.dp)
            .background(BambuColors.Panel.copy(alpha = 0.95f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf("Rotate", "Move", "Scale", "Lay flat").forEachIndexed { i, t ->
                FilterChip(selected = tab == i, onClick = { onTab(i) }, label = { Text(t, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BambuColors.GreenDark),
                    modifier = Modifier.padding(end = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, "Close", tint = BambuColors.TextDim)
            }
        }
        if (obj == null) {
            Text("Tap an object on the plate to select it", fontSize = 12.sp, color = BambuColors.TextDim)
            return@Column
        }
        when (tab) {
            0 -> {
                var axis by remember { mutableStateOf('Z') }
                Text("Drag a ring on the model: red X, green Y, blue Z. Or tap a step:",
                    fontSize = 11.sp, color = BambuColors.TextDim)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf('X' to Color(0xFFEE4545), 'Y' to Color(0xFF4CD959), 'Z' to Color(0xFF4D8CFF)).forEach { (a, col) ->
                        Box(
                            Modifier.size(34.dp)
                                .background(if (axis == a) col else BambuColors.PanelRaised, RoundedCornerShape(8.dp))
                                .border(1.dp, col, RoundedCornerShape(8.dp))
                                .clickable { axis = a },
                            contentAlignment = Alignment.Center,
                        ) { Text("$a", fontWeight = FontWeight.Bold, color = if (axis == a) Color.Black else col) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(-90f, -45f, -15f, 15f, 45f, 90f).forEach { d ->
                            OutlinedButton(onClick = { vm.rotateSelected(axis, d) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(34.dp)) {
                                Text((if (d > 0) "+" else "") + d.toInt() + "°", fontSize = 12.sp)
                            }
                        }
                    }
                }
                Row {
                    TextButton(onClick = { vm.setSelectedRotationZ(0f) }) {
                        Text("Reset Z (now %.0f°)".format(obj.rotZ), fontSize = 12.sp)
                    }
                    if (obj.reoriented) TextButton(onClick = vm::resetOrientation) {
                        Text("Reset to original orientation", fontSize = 12.sp, color = BambuColors.Warning)
                    }
                }
            }
            1 -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("X", fontSize = 13.sp)
                    key(obj.id) { NumberField(obj.x, { v -> vm.setSelectedPosition(v, null) }, "mm", width = 110, decimals = 1) }
                    Text("Y", fontSize = 13.sp)
                    key(obj.id) { NumberField(obj.y, { v -> vm.setSelectedPosition(null, v) }, "mm", width = 110, decimals = 1) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = vm::centerSelected) {
                        Icon(Icons.Default.CenterFocusStrong, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp)); Text("Center", fontSize = 12.sp)
                    }
                    Text("or drag the model / the red & green arrows", fontSize = 11.sp, color = BambuColors.TextDim)
                }
            }
            3 -> {
                Text("Tap a highlighted face - the model turns so it lies on the plate.",
                    fontSize = 12.sp, color = BambuColors.Text)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(Color(0xFF73FF8C), RoundedCornerShape(3.dp)))
                    Text("  largest flat face    ", fontSize = 11.sp, color = BambuColors.TextDim)
                    Box(Modifier.size(12.dp).background(Color(0xBBFFFFFF), RoundedCornerShape(3.dp)))
                    Text("  other flat faces", fontSize = 11.sp, color = BambuColors.TextDim)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Button(onClick = vm::autoLayFlatSelected) { Text("Auto: largest flat face", fontSize = 12.sp) }
                    TextButton(onClick = { vm.rotateSelected('X', 180f) }) { Text("Flip upside down", fontSize = 12.sp) }
                }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    key(obj.id) { NumberField(obj.scale * 100f, { p -> vm.scaleSelected(p / 100f) }, "%", width = 110, valid = { it > 0f }) }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(50, 75, 100, 150, 200).forEach { p ->
                            OutlinedButton(onClick = { vm.scaleSelected(p / 100f) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(34.dp)) { Text("$p%", fontSize = 12.sp) }
                        }
                    }
                }
                // Drag to scale. Logarithmic, so 10%-50% gets as much room as 200%-1000%.
                val lnMin = kotlin.math.ln(0.1f); val lnMax = kotlin.math.ln(10f)
                androidx.compose.material3.Slider(
                    value = kotlin.math.ln(obj.scale.coerceIn(0.1f, 10f)),
                    onValueChange = { v ->
                        var sc = kotlin.math.exp(v)
                        sc = if (kotlin.math.abs(sc - 1f) < 0.04f) 1f else Math.round(sc * 100f) / 100f   // snap to 100%
                        vm.scaleSelected(sc)
                    },
                    valueRange = lnMin..lnMax,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = BambuColors.Green, activeTrackColor = BambuColors.Green,
                        inactiveTrackColor = BambuColors.PanelRaised),
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text("10%", fontSize = 10.sp, color = BambuColors.TextDim)
                    Spacer(Modifier.weight(1f))
                    Text("%.0f%%".format(obj.scale * 100), fontSize = 12.sp, color = Color.White,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("1000%", fontSize = 10.sp, color = BambuColors.TextDim)
                }
                val m = state.machine
                val tooBig = m != null && (obj.sizeX > m.bedWidth || obj.sizeY > m.bedDepth || obj.sizeZ > m.maxHeight)
                Text("%.1f × %.1f × %.1f mm".format(obj.sizeX, obj.sizeY, obj.sizeZ) + if (tooBig) "  · too big for the plate" else "",
                    fontSize = 11.sp, color = if (tooBig) BambuColors.Warning else BambuColors.TextDim)
            }
        }
    }
}

// ------------------------------------------------------------------ more process options

@Composable
fun AdvancedProcessSettings(q: QuickSettings, vm: AppViewModel) {
    fun d(key: String) = vm.presetValue(key).orEmpty()
    val isPro = vm.ui.collectAsState().value.pro.isPro
    if (!isPro) {
        Spacer(Modifier.height(6.dp))
        ProLockedRow("Advanced settings: print sequence, supports, seam, ironing, brim, vase mode") {
            vm.showUpgrade("Advanced process settings")
        }
        return
    }

    Spacer(Modifier.height(6.dp))
    Text("Print sequence", fontSize = 12.sp, color = BambuColors.TextDim)
    val seq = q.printSequence ?: d("print_sequence").ifEmpty { "by layer" }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("by layer" to "By layer", "by object" to "By object").forEach { (v, l) ->
            FilterChip(selected = seq == v, onClick = { vm.updateQuick(q.copy(printSequence = v)) }, label = { Text(l) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BambuColors.GreenDark))
        }
    }
    if (seq == "by object") {
        Text("Prints each object completely before the next. Objects need enough spacing for the toolhead.",
            fontSize = 11.sp, color = BambuColors.TextDim)
    }

    val supportOn = q.supports ?: (d("enable_support") == "1")
    if (supportOn) {
        SettingRow("Support overhang angle") {
            SmallField(q.supportAngle ?: d("support_threshold_angle"), { vm.updateQuick(q.copy(supportAngle = it)) }, "°")
        }
        SettingSwitch("Supports on build plate only", q.supportPlateOnly ?: (d("support_on_build_plate_only") == "1")) {
            vm.updateQuick(q.copy(supportPlateOnly = it))
        }
    }
    SettingRow("Brim width") {
        SmallField(q.brimWidth ?: d("brim_width"), { vm.updateQuick(q.copy(brimWidth = it)) }, "mm")
    }
    PresetDropdown("Seam position", q.seam ?: d("seam_position").ifEmpty { "aligned" },
        listOf("aligned", "nearest", "back", "random"), { it.replaceFirstChar { c -> c.uppercase() } },
        { vm.updateQuick(q.copy(seam = it)) })
    PresetDropdown("Ironing", q.ironing ?: d("ironing_type").ifEmpty { "no ironing" },
        listOf("no ironing", "top", "topmost", "solid"),
        { when (it) { "no ironing" -> "No ironing"; "top" -> "Top surfaces"; "topmost" -> "Topmost surface"; else -> "All solid layers" } },
        { vm.updateQuick(q.copy(ironing = it)) })
    SettingSwitch("Spiral vase", q.spiralVase ?: (d("spiral_mode") == "1")) { vm.updateQuick(q.copy(spiralVase = it)) }
}


/** Auto-arrange options, opened from the Arrange tool. */
@Composable
fun ArrangePanel(state: UiState, vm: AppViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val o = state.arrangeOptions
    Column(
        modifier.fillMaxWidth().padding(8.dp)
            .background(BambuColors.Panel.copy(alpha = 0.95f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Auto arrange", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, "Close", tint = BambuColors.TextDim)
            }
        }
        SettingSwitch("Allow rotation (fit more, tighter)", o.allowRotation) {
            vm.setArrangeOptions(o.copy(allowRotation = it))
        }
        SettingRow("Spacing between objects") {
            NumberField(o.spacing, { v -> vm.setArrangeOptions(o.copy(spacing = v)) }, "mm", decimals = 1, valid = { it in 0f..50f })
        }
        Text(
            if (o.allowRotation) "Objects are packed by their real outline (shapes can nest into each other), turned in 90° steps when that fits better, and centred on the plate."
            else "Objects keep their rotation; they are packed by their real outline and centred on the plate.",
            fontSize = 11.sp, color = BambuColors.TextDim,
        )
        androidx.compose.material3.Button(onClick = vm::arrange, enabled = state.objects.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()) { Text("Arrange plate") }
    }
}

/** Support painting: pick add / block / erase and the brush size, then paint on the model with one finger. */
@Composable
fun SupportPaintPanel(state: UiState, vm: AppViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(8.dp).background(BambuColors.Panel, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Paint supports", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Close") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(com.pavel.pocketslice.PaintTool.ENFORCE to Color(0xFF33D9F2), com.pavel.pocketslice.PaintTool.BLOCK to Color(0xFFF24D4D),
                com.pavel.pocketslice.PaintTool.ERASE to BambuColors.TextDim).forEach { (t, c) ->
                FilterChip(selected = state.paintTool == t, onClick = { vm.setPaintTool(t) },
                    leadingIcon = { Box(Modifier.size(10.dp).background(c, CircleShape)) },
                    label = { Text(t.label, fontSize = 12.sp) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Brush", fontSize = 12.sp, color = BambuColors.TextDim)
            androidx.compose.material3.Slider(value = state.brushMm, onValueChange = vm::setBrush, valueRange = 1f..20f,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            Text("%.0f mm".format(state.brushMm), fontSize = 12.sp, color = Color.White)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Paint on the model with one finger. Two fingers move the view. Blue areas always get support; " +
                "red areas never do.", fontSize = 11.sp, color = BambuColors.TextDim, modifier = Modifier.weight(1f))
            TextButton(onClick = vm::clearPaint) { Text("Clear", fontSize = 12.sp) }
        }
        if (state.objects.any { it.hasPaint } && state.quick.supports != true)
            Text("Painted support is used even when Supports are off (only where you painted).",
                fontSize = 11.sp, color = BambuColors.Warning)
    }
}
