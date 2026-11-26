package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

/** Compact summary of the chosen presets + the Slice button, like Bambu Handy. */
@Composable
private fun PhoneBottomBar(state: UiState, vm: AppViewModel, onOpenSettings: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(BambuColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilamentPlateBar(state, vm)
        Row(
            Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenSettings).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ColorDot(state.filamentColor, 14)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.machine?.name?.removePrefix("Bambu Lab ") ?: "Printer",
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        state.filament?.name?.substringBefore(" @"),
                        state.process?.name?.substringBefore(" @"),
                    ).joinToString("  ·  "),
                    fontSize = 11.sp, color = BambuColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Default.Tune, "Settings", tint = BambuColors.TextDim, modifier = Modifier.size(20.dp))
        }
        Button(
            onClick = vm::slice,
            enabled = state.objects.isNotEmpty() && state.slice !is SliceState.Running,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state.objects.isEmpty()) "Add a model to slice" else "Slice plate", fontSize = 14.sp)
        }
    }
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
        modifier.background(BambuColors.Panel.copy(alpha = 0.9f), RoundedCornerShape(10.dp)).padding(4.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ToolButton(Icons.Default.Add, "Add") { onImport() }
        if (expanded) {
            if (state.objects.size > 1) ToolButton(Icons.Default.SelectAll, "Select several objects", active = state.multiSelect) {
                vm.setMultiSelect(!state.multiSelect)
            }
            if (has) {
                ToolButton(Icons.Default.GridView, "Arrange", active = activeTool == 4) { onTool(4) }
                ToolDivider()
                ToolButton(Icons.Default.OpenWith, "Move", active = activeTool == 1) { onTool(1) }
                ToolButton(Icons.Default.Rotate90DegreesCcw, "Rotate", active = activeTool == 0) { onTool(0) }
                ToolButton(Icons.Default.PhotoSizeSelectSmall, "Scale", active = activeTool == 2) { onTool(2) }
                ToolButton(Icons.Default.VerticalAlignBottom, "Lay flat on a face", active = activeTool == 3) { onTool(3) }
                ToolDivider()
                if (sel) {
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
            PresetDropdown("Filament", state.filament, state.machine?.filaments.orEmpty(), { it.name }, vm::selectFilament,
                leading = { ColorDot(it.color.ifEmpty { "#888888" }, 12) })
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
