package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.SliceState
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.render.PlateRenderer
import com.pavel.pocketslice.slicer.Feature
import com.pavel.pocketslice.ui.theme.BambuColors

@Composable
fun PreviewScreen(state: UiState, vm: AppViewModel, renderer: PlateRenderer, onSave: () -> Unit) {
    val done = state.slice as? SliceState.Done
    if (done == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Slice the plate to see the preview", color = BambuColors.TextDim)
        }
        return
    }
    val paths = done.result.toolpaths
    val last = (paths.layerCount - 1).coerceAtLeast(0)
    var range by remember(paths) { mutableStateOf(0f..last.toFloat()) }
    var hidden by remember(paths) { mutableStateOf(setOf<Feature>()) }
    var legendOpen by remember { mutableStateOf(false) }
    val present = remember(paths) {
        val used = BooleanArray(Feature.values().size)
        for (b in paths.feature) used[b.toInt()] = true
        Feature.values().filter { used[it.ordinal] }
    }

    Box(Modifier.fillMaxSize()) {
        val m = state.machine
        PlateView(
            renderer = renderer, mode = PlateRenderer.Mode.PREVIEW,
            bedWidth = m?.bedWidth ?: 256f, bedDepth = m?.bedDepth ?: 256f,
            objects = state.objects, selectedId = null, objectColor = colorToInt(state.filamentColor),
            toolpaths = paths, minLayer = range.start.toInt(), maxLayer = range.endInclusive.toInt(),
            hidden = hidden, onSelect = {}, onMove = { _, _, _ -> },
            modifier = Modifier.fillMaxSize(),
        )

        // legend + stats (top-left), like Bambu Studio's preview panel; collapsed by default on phones
        Column(
            Modifier.align(Alignment.TopStart).padding(8.dp).widthIn(max = 230.dp)
                .background(BambuColors.Panel.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState()).padding(10.dp),
        ) {
            val st = paths.stats
            Row(
                Modifier.clickable { legendOpen = !legendOpen },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Line type", fontSize = 13.sp, color = BambuColors.TextDim)
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (legendOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    if (legendOpen) "Collapse" else "Expand",
                    tint = BambuColors.TextDim, modifier = Modifier.size(18.dp),
                )
                if (!legendOpen && hidden.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text("${hidden.size} hidden", fontSize = 11.sp, color = BambuColors.Warning)
                }
            }
            if (legendOpen) {
                present.forEach { f ->
                    val off = f in hidden
                    Row(
                        Modifier.fillMaxWidth().clickable { hidden = if (off) hidden - f else hidden + f }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(12.dp).background(if (off) Color.DarkGray else Color(f.color), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(6.dp))
                        Text(f.label, fontSize = 12.sp, color = if (off) BambuColors.TextDim else BambuColors.Text)
                    }
                }
                Spacer(Modifier.padding(top = 6.dp))
            }
            st.printTime?.let { Text("Time: $it", fontSize = 12.sp) }
            st.filamentGrams?.let { Text("Filament: $it g" + (st.filamentMeters?.let { m -> " · $m m" } ?: ""), fontSize = 12.sp) }
            Text("Layers: ${paths.layerCount}", fontSize = 12.sp)
        }

        // bottom: layer range + actions
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp)
                .background(BambuColors.Panel.copy(alpha = 0.92f), RoundedCornerShape(10.dp)).padding(10.dp),
        ) {
            val top = range.endInclusive.toInt()
            Text("Layer ${top + 1} / ${paths.layerCount}  ·  Z ${"%.2f".format(paths.layerZ.getOrElse(top) { 0f })} mm",
                fontSize = 12.sp, color = BambuColors.TextDim)
            RangeSlider(
                value = range, onValueChange = { range = it }, valueRange = 0f..last.toFloat().coerceAtLeast(1f),
                steps = 0,
                colors = SliderDefaults.colors(thumbColor = BambuColors.Green, activeTrackColor = BambuColors.Green),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSave, modifier = Modifier.weight(1f)) { Text(if (state.machine?.isBambu == false) "Export .gcode" else "Export .gcode.3mf") }
                Button(onClick = { vm.sendToPrinter() }, modifier = Modifier.weight(1f),
                    enabled = !state.upload.active) { Text(if (state.printOptions.sendOnly) "Send plate" else "Print plate") }
            }
        }
    }
}
