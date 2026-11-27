package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Layers
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.PhotoSizeSelectSmall
import androidx.compose.material.icons.filled.Rotate90DegreesCcw
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.SliceState
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.profiles.QuickSettings
import com.pavel.pocketslice.render.PlateRenderer
import com.pavel.pocketslice.ui.theme.BambuColors

private val swatches = listOf(
    "#00AE42", "#FFFFFF", "#000000", "#C12E1F", "#F4EE2A", "#0A2989", "#5E43B7",
    "#F99963", "#898989", "#9D432C", "#E8AFCF", "#00B1B7",
)

@Composable
fun PrepareScreen(state: UiState, vm: AppViewModel, renderer: PlateRenderer, wide: Boolean, onImport: () -> Unit) {
    var sheetOpen by remember { mutableStateOf(false) }
    var transformOpen by remember { mutableStateOf(false) }
    var rotLabel by remember { mutableStateOf<String?>(null) }
    var transformTab by remember { mutableStateOf(0) }   // 0 rotate, 1 move, 2 scale, 3 lay flat
    val activeTool = if (transformOpen) transformTab else -1
    // a new model was opened: close lay flat / rotate / paint so the first tap only selects it
    androidx.compose.runtime.LaunchedEffect(state.importCount) { if (state.importCount > 0) transformOpen = false }
    val selectTool: (Int) -> Unit = { t ->
        if (transformOpen && transformTab == t) transformOpen = false
        else { transformTab = t; transformOpen = true }
    }
    val plate: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            val m = state.machine
            PlateView(
                renderer = renderer, mode = PlateRenderer.Mode.PREPARE,
                bedWidth = m?.bedWidth ?: 256f, bedDepth = m?.bedDepth ?: 256f,
                objects = state.objects, selectedId = state.selectedId, selectedIds = state.selection,
                objectColor = colorToInt(state.filamentColor),
                filamentColors = (listOf(state.filamentColor) + state.extraFilaments.map { it.color }).map { colorToInt(it) },
                primeTower = vm.primeTowerBox(state),
                toolpaths = null, minLayer = 0, maxLayer = Int.MAX_VALUE, hidden = emptySet(),
                onSelect = vm::select, onMove = vm::moveObject,
                modifier = Modifier.fillMaxSize(),
                gizmo = transformOpen && state.selectedId != null && transformTab <= 1,
                onRotating = { axis, deg -> rotLabel = axis?.let { "$it  ${if (deg > 0) "+" else ""}${deg.toInt()}°" } },
                onRotateCommit = { axis, deg -> vm.rotateSelected(axis, deg) },
                gizmoMode = if (transformTab == 1) PlateRenderer.GizmoMode.MOVE else PlateRenderer.GizmoMode.ROTATE,
                onLabel = { rotLabel = it },
                layFlat = transformOpen && transformTab == 3,
                onLayFlat = { id, n -> vm.layFlat(id, n) },
                onDragStart = vm::beginDrag,
                paintMode = transformOpen && transformTab == 5,
                brushMm = state.brushMm,
                onPaint = vm::paintTriangles,
                onGrab = vm::ensureSelected,
            )
            // top right: undo / redo, and the multi-select controls underneath (never over the plate centre)
            Column(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.background(BambuColors.Panel.copy(alpha = 0.9f), RoundedCornerShape(10.dp)).padding(4.dp)) {
                    ToolButton(Icons.AutoMirrored.Filled.Undo, "Undo", state.canUndo) { vm.undo() }
                    ToolButton(Icons.AutoMirrored.Filled.Redo, "Redo", state.canRedo) { vm.redo() }
                }
                if (state.multiSelect) {
                    Column(
                        Modifier.background(BambuColors.Panel.copy(alpha = 0.95f), RoundedCornerShape(10.dp))
                            .border(1.dp, BambuColors.Green, RoundedCornerShape(10.dp)).padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.size(30.dp).background(BambuColors.Green, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                            Text("${state.selection.size}", color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        }
                        ToolButton(Icons.Default.SelectAll, "Select all") { vm.selectAll() }
                        ToolButton(Icons.Default.Deselect, "Select none", state.selection.isNotEmpty()) { vm.selectNone() }
                        ToolButton(Icons.Default.Check, "Done") { vm.setMultiSelect(false) }
                    }
                }
            }
            PlateToolbar(state, vm, onImport, activeTool, selectTool, Modifier.align(Alignment.TopStart).padding(8.dp))
            rotLabel?.let { label ->
                // Rotation labels look like "Y -10°": colour the axis letter like its ring, value in white.
                val axisColor = when {
                    label.startsWith("X ") && label.endsWith("°") -> androidx.compose.ui.graphics.Color(0xFFFF5A5A)
                    label.startsWith("Y ") && label.endsWith("°") -> androidx.compose.ui.graphics.Color(0xFF5AE05A)
                    label.startsWith("Z ") && label.endsWith("°") -> androidx.compose.ui.graphics.Color(0xFF5A9BFF)
                    else -> null
                }
                val text = androidx.compose.ui.text.buildAnnotatedString {
                    if (axisColor != null) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = axisColor)); append(label.take(1)); pop()
                        append(label.drop(1))
                    } else append(label)
                }
                Text(text, fontSize = 22.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                        .background(androidx.compose.ui.graphics.Color(0xE6000000), RoundedCornerShape(8.dp))
                        .border(1.5.dp, axisColor ?: BambuColors.Green, RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp))
            }
            if (transformOpen && transformTab == 4) {
                ArrangePanel(state, vm, onClose = { transformOpen = false }, modifier = Modifier.align(Alignment.BottomCenter))
            } else if (transformOpen && transformTab == 5) {
                SupportPaintPanel(state, vm, onClose = { transformOpen = false }, modifier = Modifier.align(Alignment.BottomCenter))
            } else if (transformOpen) {
                TransformPanel(state, vm, transformTab, { transformTab = it }, onClose = { transformOpen = false },
                    modifier = Modifier.align(Alignment.BottomCenter))
            }
            if (state.objects.isEmpty()) {
                Text("Tap + to add an STL or 3MF", color = BambuColors.TextDim, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center))
            }
        }
    }
    state.projectOffer?.let { offer ->
        val p = offer.settings
        val colours = p.filaments.map { it.second }
        val usedSlots = offer.extruders.values.toSet()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = vm::dismissProjectOffer,
            title = { Text("Use the project's settings?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("\"${p.fileName}\" was saved with its own print settings by the designer.", fontSize = 13.sp)
                    p.processPreset?.let { Text("Process: $it", fontSize = 12.sp) }
                    p.printerPreset?.let { Text("Made for: $it", fontSize = 12.sp, color = BambuColors.TextDim) }
                    if (p.bedType != null) Text("Plate: ${p.bedType}", fontSize = 12.sp, color = BambuColors.TextDim)
                    if (colours.size > 1 && usedSlots.size > 1) Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Colours:", fontSize = 12.sp)
                        colours.forEachIndexed { k, c -> if ((k + 1) in usedSlots) ColorDot(c, 16) }
                        if (!state.pro.isPro) Text(" (Pro)", fontSize = 11.sp, color = BambuColors.Warning)
                    }
                    val all = p.processChanges.mapValues { (_, v) -> if (v is org.json.JSONArray) v.optString(0) else v.toString() } + p.objectChanges
                    if (all.isNotEmpty()) {
                        Text("${all.size} changed setting(s):", fontSize = 12.sp, color = BambuColors.TextDim)
                        all.entries.take(8).forEach { (k, v) -> Text("• ${k.replace('_', ' ')}: ${v.take(40)}", fontSize = 12.sp) }
                        if (all.size > 8) Text("… and ${all.size - 8} more", fontSize = 12.sp, color = BambuColors.TextDim)
                    }
                }
            },
            confirmButton = { Button(onClick = vm::acceptProjectOffer) { Text("Use project settings") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = vm::dismissProjectOffer) { Text("Keep mine") } },
        )
    }
    state.supportPrompt?.let { p ->
        var plateOnly by remember { mutableStateOf(true) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = vm::dismissSupportPrompt,
            title = { Text("Add supports?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text((if (p.objects.size == 1) "\"${p.objects[0]}\" has" else "${p.objects.size} models have") +
                        " parts that start in mid air or steep overhangs (about ${"%.0f".format(p.areaMm2 / 100f).let { if (it == "0") "<1" else it }} cm²). " +
                        "Supports are off, so these would print onto nothing and fail.", fontSize = 13.sp)
                    Text("Tree supports are easier to remove and use less filament; normal supports are sturdier " +
                        "under large flat overhangs.", fontSize = 12.sp, color = BambuColors.TextDim)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { plateOnly = !plateOnly }) {
                        androidx.compose.material3.Checkbox(checked = plateOnly, onCheckedChange = { plateOnly = it })
                        Column {
                            Text("Only from the build plate", fontSize = 13.sp)
                            Text("Supports never stand on the model (no marks on its surface). " +
                                "Turn off for overhangs that sit above other parts of the model.",
                                fontSize = 11.sp, color = BambuColors.TextDim)
                        }
                    }
                    Button(onClick = { vm.answerSupportPrompt("tree(auto)", plateOnly) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Tree supports (recommended)")
                    }
                    androidx.compose.material3.OutlinedButton(onClick = { vm.answerSupportPrompt("normal(auto)", plateOnly) },
                        modifier = Modifier.fillMaxWidth()) { Text("Normal supports") }
                    androidx.compose.material3.OutlinedButton(onClick = { vm.dismissSupportPrompt(); selectTool(5) },
                        modifier = Modifier.fillMaxWidth()) { Text("Paint them myself") }
                    androidx.compose.material3.TextButton(onClick = { vm.answerSupportPrompt(null) },
                        modifier = Modifier.fillMaxWidth()) { Text("Slice without supports", color = BambuColors.TextDim) }
                }
            },
            confirmButton = {},
        )
    }
    state.splitOffer?.let { offer ->
        var layFlat by remember { mutableStateOf(true) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = vm::dismissSplitOffer,
            title = { Text("Separate the parts?") },
            text = {
                Column {
                    Text("\"${offer.name}\" has ${offer.parts} separate parts (for example a case's top and bottom " +
                        "modelled together). Print them as separate objects next to each other?", fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)
                        .clickable { layFlat = !layFlat }) {
                        androidx.compose.material3.Checkbox(checked = layFlat, onCheckedChange = { layFlat = it })
                        Text("Lay each part on its flattest face", fontSize = 13.sp)
                    }
                }
            },
            confirmButton = { Button(onClick = { vm.acceptSplitOffer(layFlat) }) { Text("Split & arrange") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = vm::dismissSplitOffer) { Text("Keep as one") } },
        )
    }
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            SettingsSidebar(state, vm, Modifier.width(340.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
            plate(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        // Phone: the plate gets the whole screen; settings live in a pull-up sheet.
        Column(Modifier.fillMaxSize()) {
            plate(Modifier.weight(1f).fillMaxWidth())
            // While editing (move / rotate / scale / lay flat / arrange) give the 3D view the space.
            androidx.compose.animation.AnimatedVisibility(visible = !transformOpen) {
                PhoneBottomBar(state, vm, onOpenSettings = { sheetOpen = true })
            }
        }
        if (sheetOpen) {
            SettingsSheet(state, vm, onDismiss = { sheetOpen = false })
        }
    }
}

/**
 * Compact dock (design A): filament, plate and quality chips, a settings button and Slice.
 * Each chip opens a small picker, so the 3D plate keeps most of the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneBottomBar(state: UiState, vm: AppViewModel, onOpenSettings: () -> Unit) {
    var filamentSheet by remember { mutableStateOf(false) }
    var plateMenu by remember { mutableStateOf(false) }
    var qualityMenu by remember { mutableStateOf(false) }
    val canSlice = state.objects.isNotEmpty() && state.slice !is SliceState.Running
    val bambu = state.machine?.isBambu == true
    val slot = state.printOptions.amsSlot

    Column(
        Modifier.fillMaxWidth().background(BambuColors.Panel, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .tourTarget("drawer").padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        // colour bar: with an object selected, tap a colour to print it with that filament
        val sel = state.objects.filter { it.id in state.selection || it.id == state.selectedId }
        if (sel.isNotEmpty()) ColourBar(state, vm, sel, bambu)
        state.projectName?.let { name ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                .background(BambuColors.PanelRaised, RoundedCornerShape(10.dp)).padding(start = 10.dp)) {
                Text("Project settings: $name · ${state.projectOverrides.size} change(s)", fontSize = 12.sp,
                    color = BambuColors.Green, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = vm::clearProjectSettings) { Text("Clear", fontSize = 12.sp) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            // filament (+ AMS slot on Bambu printers)
            DockChip(Modifier.weight(1f), onClick = { filamentSheet = true }, leading = {
                Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                    (listOf(state.filamentColor) + state.extraFilaments.map { it.color }).take(4).forEach { ColorDot(it, 12) }
                }
            }) {
                if (state.extraFilaments.isNotEmpty()) {
                    Text("${state.extraFilaments.size + 1} filaments", fontSize = 13.sp, maxLines = 1)
                } else {
                    Text(state.filament?.name?.substringBefore(" @") ?: "Filament", fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (bambu) Text(if (slot == null) " · Ext" else " · AMS ${slot + 1}", fontSize = 12.sp, color = BambuColors.TextDim, maxLines = 1)
                }
            }
            // plate type
            Box {
                DockChip(Modifier, onClick = { plateMenu = true },
                    leading = { Icon(Icons.Default.GridView, null, Modifier.size(15.dp), tint = BambuColors.TextDim) }) {
                    Text(plateShort(state.printOptions.bedType), fontSize = 13.sp, maxLines = 1)
                }
                DropdownMenu(plateMenu, { plateMenu = false }) {
                    com.pavel.pocketslice.BedType.entries.forEach { b ->
                        DropdownMenuItem(text = { Text(b.label) }, onClick = { vm.setBedType(b); plateMenu = false },
                            trailingIcon = { if (b == state.printOptions.bedType) Icon(Icons.Default.Check, null, tint = BambuColors.Green) })
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            // print quality preset
            Box(Modifier.weight(1f)) {
                DockChip(Modifier.fillMaxWidth(), onClick = { qualityMenu = true },
                    leading = { Icon(Icons.Default.Layers, null, Modifier.size(15.dp), tint = BambuColors.TextDim) }) {
                    Text(state.process?.name?.substringBefore(" @") ?: "Quality", fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                DropdownMenu(qualityMenu, { qualityMenu = false }) {
                    state.machine?.processes.orEmpty().forEach { p ->
                        DropdownMenuItem(text = { Text(p.name.substringBefore(" @"), fontSize = 14.sp) },
                            onClick = { vm.selectProcess(p); qualityMenu = false },
                            trailingIcon = { if (p.name == state.process?.name) Icon(Icons.Default.Check, null, tint = BambuColors.Green) })
                    }
                }
            }
            // everything else
            DockChip(Modifier, onClick = onOpenSettings, arrow = false,
                leading = { Icon(Icons.Default.Tune, "All settings", Modifier.size(17.dp), tint = BambuColors.Text) }) {
                Text("All", fontSize = 13.sp)
            }
        }
        Button(
            onClick = vm::slice, enabled = canSlice, shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(vertical = 11.dp),
            modifier = Modifier.fillMaxWidth().tourTarget("slice"),
        ) {
            if (state.objects.isNotEmpty()) { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
            Text(if (state.objects.isEmpty()) "Add a model to slice" else "Slice plate", fontSize = 15.sp)
        }
    }

    if (filamentSheet) {
        ModalBottomSheet(onDismissRequest = { filamentSheet = false }, containerColor = BambuColors.Background,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Filament", fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                if (bambu) FilamentPlateBar(state, vm, showPlate = false)
                FilamentField(state, vm)
                Text("Colour", fontSize = 12.sp, color = BambuColors.TextDim)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    swatches.forEach { c -> ColorDot(c, 28, onClick = { vm.setFilamentColor(c) }, selected = c.equals(state.filamentColor, true)) }
                }
                // ---- multi-colour: filament 2..N and which filament each object uses
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Multi-colour", fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { vm.addFilament() }) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)); Text(" Add filament", fontSize = 13.sp)
                    }
                }
                if (state.extraFilaments.isEmpty()) {
                    Text("Add more filaments to print objects in different colours from the AMS. " +
                        "Then select an object and pick its filament.", fontSize = 11.sp, color = BambuColors.TextDim)
                } else {
                    state.extraFilaments.forEachIndexed { k, f -> ExtraFilamentRow(state, vm, k + 2, f) }
                    val sel = state.objects.filter { it.id in state.selection || it.id == state.selectedId }
                    Text(if (sel.isEmpty()) "Select an object on the plate to choose its filament"
                         else "Selected (${sel.size}) print with:", fontSize = 12.sp, color = BambuColors.TextDim)
                    if (sel.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val colors = listOf(state.filamentColor) + state.extraFilaments.map { it.color }
                        colors.forEachIndexed { k, c ->
                            val on = sel.all { it.filament == k }
                            Row(
                                Modifier.height(34.dp).background(if (on) BambuColors.GreenDark else BambuColors.PanelRaised, RoundedCornerShape(17.dp))
                                    .clickable { vm.setObjectFilament(k + 1) }.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) { ColorDot(c, 16); Text("${k + 1}", fontSize = 13.sp) }
                        }
                    }
                    Text("A prime tower is added to purge between colours. Slots A1-A4 tell the printer which AMS " +
                        "spool feeds each filament.", fontSize = 11.sp, color = BambuColors.TextDim)
                }
            }
        }
    }
}

/** Numbered colour circles for the selected object(s), plus "+" (new colour) and "AMS" (use the loaded spools). */
@Composable
private fun ColourBar(state: UiState, vm: AppViewModel, sel: List<com.pavel.pocketslice.model.PlateObject>, bambu: Boolean) {
    val colors = listOf(state.filamentColor) + state.extraFilaments.map { it.color }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (sel.size == 1) "Colour" else "Colour (${sel.size})", fontSize = 12.sp, color = BambuColors.TextDim)
        colors.forEachIndexed { k, c ->
            val on = sel.all { it.filament == k }
            val argb = colorToInt(c)
            val light = ((argb shr 16 and 0xff) * 299 + (argb shr 8 and 0xff) * 587 + (argb and 0xff) * 114) / 1000 > 150
            Box(
                Modifier.size(34.dp)
                    .border(if (on) 3.dp else 1.dp, if (on) Color.White else BambuColors.TextDim.copy(alpha = 0.5f), CircleShape)
                    .padding(if (on) 4.dp else 2.dp)
                    .background(Color(argb or (0xFF shl 24)), CircleShape)
                    .clickable { vm.setObjectFilament(k + 1) },
                contentAlignment = Alignment.Center,
            ) { Text("${k + 1}", fontSize = 12.sp, color = if (light) Color.Black else Color.White) }
        }
        Box(
            Modifier.size(34.dp).border(1.dp, BambuColors.TextDim, CircleShape).clickable { vm.addFilamentForSelection() },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Add, "New colour for the selection", tint = BambuColors.Text, modifier = Modifier.size(18.dp)) }
        if (bambu) Text("Use AMS", fontSize = 12.sp, color = BambuColors.Green,
            modifier = Modifier.clickable { vm.loadFilamentsFromAms() }.padding(horizontal = 6.dp, vertical = 8.dp))
    }
}

/** One rounded chip of the dock. */
@Composable
private fun DockChip(modifier: Modifier, onClick: () -> Unit, leading: @Composable () -> Unit, arrow: Boolean = true,
                     content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.height(40.dp).background(BambuColors.PanelRaised, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        content()
        if (arrow) Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp), tint = BambuColors.TextDim)
    }
}

private fun plateShort(b: com.pavel.pocketslice.BedType) = when (b) {
    com.pavel.pocketslice.BedType.TEXTURED_PEI -> "Textured PEI"
    com.pavel.pocketslice.BedType.SMOOTH_PEI -> "Smooth PEI"
    com.pavel.pocketslice.BedType.COOL -> "Cool"
    com.pavel.pocketslice.BedType.ENGINEERING -> "Engineering"
    com.pavel.pocketslice.BedType.SUPERTACK -> "SuperTack"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(state: UiState, vm: AppViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = BambuColors.Background,
    ) {
        SettingsSidebar(state, vm, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp))
    }
}

@Composable
private fun PlateToolbar(
    state: UiState, vm: AppViewModel, onImport: () -> Unit, activeTool: Int, onTool: (Int) -> Unit, modifier: Modifier,
) {
    // Collapsible, and only shows tools that make sense right now, so it covers as little of the plate as possible.
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    val has = state.objects.isNotEmpty()
    val sel = state.selectedId != null || state.selection.isNotEmpty()
    Column(
        modifier.tourTarget("tools").background(BambuColors.Panel.copy(alpha = 0.9f), RoundedCornerShape(10.dp)).padding(4.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.tourTarget("add")) { ToolButton(Icons.Default.Add, "Add") { onImport() } }
        if (expanded) {
            if (state.objects.size > 1) ToolButton(Icons.Default.SelectAll, "Select several objects", active = state.multiSelect) {
                vm.withPro("Select and edit several objects at once") { vm.setMultiSelect(!state.multiSelect) }
            }
            if (has) {
                ToolButton(Icons.Default.GridView, "Arrange", active = activeTool == 4) {
                    if (activeTool == 4) onTool(4) else vm.withPro("Auto arrange the plate") { onTool(4) }
                }
                ToolDivider()
                ToolButton(Icons.Default.OpenWith, "Move", active = activeTool == 1) { onTool(1) }
                ToolButton(Icons.Default.Rotate90DegreesCcw, "Rotate", active = activeTool == 0) { onTool(0) }
                ToolButton(Icons.Default.PhotoSizeSelectSmall, "Scale", active = activeTool == 2) { onTool(2) }
                ToolButton(Icons.Default.VerticalAlignBottom, "Lay flat on a face", active = activeTool == 3) { onTool(3) }
                ToolButton(Icons.Default.Brush, "Paint supports", active = activeTool == 5) { onTool(5) }
                ToolDivider()
                if (sel) {
                    ToolButton(Icons.Default.CallSplit, "Split into parts") { vm.splitSelected(layFlat = true) }
                    ToolButton(Icons.Default.ContentCopy, "Duplicate") { vm.duplicateSelected() }
                    ToolButton(Icons.Default.Delete, "Delete") { vm.deleteSelected() }
                }
                ToolButton(Icons.Default.DeleteSweep, "Clear plate") { vm.clearPlate() }
            }
        } else {
            // collapsed: keep the active tool and multi-select visible so you can still see what's on
            if (state.multiSelect) ToolButton(Icons.Default.SelectAll, "Select several objects", active = true) { vm.setMultiSelect(false) }
            when (activeTool) {
                0 -> ToolButton(Icons.Default.Rotate90DegreesCcw, "Rotate", active = true) { onTool(0) }
                1 -> ToolButton(Icons.Default.OpenWith, "Move", active = true) { onTool(1) }
                2 -> ToolButton(Icons.Default.PhotoSizeSelectSmall, "Scale", active = true) { onTool(2) }
                3 -> ToolButton(Icons.Default.VerticalAlignBottom, "Lay flat on a face", active = true) { onTool(3) }
                5 -> ToolButton(Icons.Default.Brush, "Paint supports", active = true) { onTool(5) }
                4 -> ToolButton(Icons.Default.GridView, "Arrange", active = true) { onTool(4) }
            }
        }
        if (has) ToolButton(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            if (expanded) "Hide tools" else "Show tools") { expanded = !expanded }
    }
}

@Composable
private fun ColumnScope.ToolDivider() {
    Box(Modifier.padding(vertical = 2.dp).size(width = 24.dp, height = 1.dp).background(BambuColors.Divider)
        .align(Alignment.CenterHorizontally))
}

@Composable
private fun ToolButton(icon: ImageVector, desc: String, enabled: Boolean = true, active: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.size(38.dp)
            .background(if (active) BambuColors.Green else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp)),
    ) {
        Icon(icon, desc, modifier = Modifier.size(20.dp),
            tint = when { active -> androidx.compose.ui.graphics.Color.White; enabled -> BambuColors.Text
                else -> BambuColors.TextDim.copy(alpha = 0.4f) })
    }
}

@Composable
private fun SettingsSidebar(state: UiState, vm: AppViewModel, modifier: Modifier) {
    Column(
        modifier.background(BambuColors.Background).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Panel("Printer") {
            PresetDropdown("Printer", state.machine, state.machines, { it.name }, vm::selectMachine)
            state.machine?.let {
                Text("Plate ${it.bedWidth.toInt()} × ${it.bedDepth.toInt()} × ${it.maxHeight.toInt()} mm · Textured PEI",
                    color = BambuColors.TextDim, fontSize = 12.sp)
            }
        }
        Panel("Filament & plate") {
            FilamentPlateBar(state, vm)
            Spacer(Modifier.height(8.dp))
            FilamentField(state, vm)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                swatches.forEach { c ->
                    ColorDot(c, 24, onClick = { vm.setFilamentColor(c) }, selected = c.equals(state.filamentColor, true))
                }
            }
        }
        Panel("Process") {
            PresetDropdown("Preset", state.process, state.machine?.processes.orEmpty(), { it.name }, vm::selectProcess)
            QuickSettingsEditor(state.quick, vm)
            AdvancedProcessSettings(state.quick, vm)
        }
        Panel("Objects (${state.objects.size})") {
            if (state.objects.isEmpty()) Text("No objects", color = BambuColors.TextDim, fontSize = 13.sp)
            state.objects.forEach { o ->
                val sel = o.id == state.selectedId || o.id in state.selection
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (sel) BambuColors.GreenDark.copy(alpha = 0.35f) else BambuColors.Panel, RoundedCornerShape(4.dp))
                        .clickable { vm.select(o.id) }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(o.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    Text("%.0f×%.0f×%.0f".format(o.sizeX, o.sizeY, o.sizeZ), color = BambuColors.TextDim, fontSize = 12.sp)
                }
            }
            state.objects.firstOrNull { it.id == state.selectedId }?.let { o ->
                Spacer(Modifier.height(6.dp))
                var scaleText by remember(o.id) { mutableStateOf("%.0f".format(o.scale * 100)) }
                SettingRow("Scale") {
                    SmallField(scaleText, {
                        scaleText = it
                        it.toFloatOrNull()?.let { p -> if (p > 0) vm.scaleSelected(p / 100f) }
                    }, "%")
                }
                Text("Long-press an object on the plate, then drag to move it.", color = BambuColors.TextDim, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun QuickSettingsEditor(q: QuickSettings, vm: AppViewModel) {
    fun d(key: String) = vm.presetValue(key).orEmpty()

    SettingRow("Layer height") {
        SmallField(q.layerHeight ?: d("layer_height"), { vm.updateQuick(q.copy(layerHeight = it)) }, "mm")
    }
    SettingRow("Wall loops") {
        SmallField(q.wallLoops ?: d("wall_loops"), { vm.updateQuick(q.copy(wallLoops = it)) })
    }
    SettingRow("Top / bottom layers") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SmallField(q.topLayers ?: d("top_shell_layers"), { vm.updateQuick(q.copy(topLayers = it)) }, width = 64)
            SmallField(q.bottomLayers ?: d("bottom_shell_layers"), { vm.updateQuick(q.copy(bottomLayers = it)) }, width = 64)
        }
    }
    SettingRow("Sparse infill density") {
        SmallField((q.sparseInfill ?: d("sparse_infill_density")).removeSuffix("%"),
            { vm.updateQuick(q.copy(sparseInfill = "$it%")) }, "%")
    }
    val patterns = listOf("grid", "gyroid", "cubic", "honeycomb", "line", "zig-zag", "triangles", "adaptivecubic", "lightning", "crosshatch")
    PresetDropdown("Sparse infill pattern", q.infillPattern ?: d("sparse_infill_pattern"), patterns, { it },
        { vm.updateQuick(q.copy(infillPattern = it)) })
    val supportOn = q.supports ?: (d("enable_support") == "1")
    SettingSwitch("Enable support", supportOn) { vm.updateQuick(q.copy(supports = it)) }
    if (supportOn) {
        PresetDropdown("Support type", q.supportType ?: d("support_type").ifEmpty { "normal(auto)" },
            listOf("normal(auto)", "tree(auto)", "normal(manual)", "tree(manual)"), { it },
            { vm.updateQuick(q.copy(supportType = it)) })
    }
    PresetDropdown("Brim", q.brim ?: d("brim_type").ifEmpty { "auto_brim" },
        listOf("auto_brim", "outer_only", "inner_only", "outer_and_inner", "no_brim"), { it.replace('_', ' ') },
        { vm.updateQuick(q.copy(brim = it)) })
}
