package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.horizontalScroll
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
    // travel moves are parsed for the nozzle player but hidden until asked for (legend → Travel)
    var hidden by remember(paths) { mutableStateOf(setOf(Feature.TRAVEL)) }
    // nozzle player: null = show whole layers; otherwise how many moves of the top layer are printed so far
    var move by remember(paths) { mutableStateOf<Int?>(null) }
    var playing by remember(paths) { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1) }
    var legendOpen by remember { mutableStateOf(false) }
    val multi = paths.toolCount > 1
    var byFilament by remember(paths) { mutableStateOf(multi) }
    val pathColors = done.result.filamentColors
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
            pathColors = pathColors.map { colorToInt(it) }, colorByFilament = byFilament && pathColors.isNotEmpty(),
            toolpaths = paths, minLayer = range.start.toInt(), maxLayer = range.endInclusive.toInt(),
            hidden = hidden, onSelect = {}, onMove = { _, _, _ -> },
            modifier = Modifier.fillMaxSize(),
            moveLimit = move ?: -1,
        )

        // legend + stats (top-left), like Bambu Studio's preview panel; collapsed by default on phones
        Column(
            Modifier.align(Alignment.TopStart).padding(8.dp).widthIn(max = 230.dp)
                .background(BambuColors.Panel.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                .verticalScroll(rememberScrollState()).padding(10.dp),
        ) {
            val st = paths.stats
            if (multi) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    listOf(true to "Filament", false to "Line type").forEach { (v, label) ->
                        Text(label, fontSize = 12.sp, color = if (byFilament == v) Color.White else BambuColors.TextDim,
                            modifier = Modifier.background(if (byFilament == v) BambuColors.GreenDark else BambuColors.PanelRaised,
                                RoundedCornerShape(12.dp)).clickable { byFilament = v }.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
                if (byFilament) {
                    pathColors.forEachIndexed { k, c ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            ColorDot(c, 12); Spacer(Modifier.width(6.dp)); Text("Filament ${k + 1}", fontSize = 12.sp)
                        }
                    }
                    if (Feature.PRIME_TOWER in present)
                        Text("Prime tower included", fontSize = 11.sp, color = BambuColors.TextDim, modifier = Modifier.padding(top = 2.dp))
                    Spacer(Modifier.padding(top = 4.dp))
                }
            }
            if (Feature.SUPPORT in present || Feature.SUPPORT_INTERFACE in present) {
                val supportsHidden = Feature.SUPPORT in hidden
                Text(if (supportsHidden) "Show supports" else "Hide supports", fontSize = 12.sp,
                    color = if (supportsHidden) BambuColors.Warning else BambuColors.Green,
                    modifier = Modifier.padding(bottom = 6.dp).background(BambuColors.PanelRaised, RoundedCornerShape(12.dp))
                        .clickable {
                            val sup = setOf(Feature.SUPPORT, Feature.SUPPORT_INTERFACE)
                            hidden = if (supportsHidden) hidden - sup else hidden + sup
                        }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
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
        }

        // bottom: layer range + actions
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp)
                .background(BambuColors.Panel.copy(alpha = 0.92f), RoundedCornerShape(10.dp)).padding(10.dp),
        ) {
            // print summary: big and readable, like Bambu Studio's slice result
            val stats = paths.stats
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                StatBox("Print time", stats.printTime ?: "—", Modifier.weight(1.3f))
                StatBox("Filament", stats.filamentGrams?.let { "$it g" } ?: "—", Modifier.weight(1f))
                StatBox("Layers", "${paths.layerCount}", Modifier.weight(0.8f))
            }
            val top = range.endInclusive.toInt()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Layer ${top + 1} / ${paths.layerCount}  ·  Z ${"%.2f".format(paths.layerZ.getOrElse(top) { 0f })} mm",
                    fontSize = 12.sp, color = BambuColors.TextDim, modifier = Modifier.weight(1f))
                // pause before this layer prints, e.g. to drop in magnets or nuts, or to change colour
                val paused = top in state.pauseLayers
                androidx.compose.material3.TextButton(onClick = { vm.togglePause(top) },
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (paused) "✕ Remove pause" else "⏸ Pause here", fontSize = 12.sp,
                        color = if (paused) BambuColors.Warning else BambuColors.Green)
                }
            }
            if (state.pauseLayers.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pauses:", fontSize = 11.sp, color = BambuColors.TextDim)
                    state.pauseLayers.sorted().forEach { l ->
                        Text("⏸ layer ${l + 1} ✕", fontSize = 12.sp, color = Color.White,
                            modifier = Modifier.background(BambuColors.Warning.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                .clickable { vm.togglePause(l) }.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
                Text("The printer stops before printing these layers. Resume it from the printer screen or the Device tab.",
                    fontSize = 10.sp, color = BambuColors.TextDim, modifier = Modifier.padding(bottom = 4.dp))
            }
            // ---- nozzle path player: step through the moves of the top layer, like Bambu Studio's move slider
            val topLayer = range.endInclusive.toInt().coerceIn(0, last)
            val layerMoves = (paths.layerStart.getOrElse(topLayer + 1) { paths.segmentCount } - paths.layerStart[topLayer]).coerceAtLeast(0)
            androidx.compose.runtime.LaunchedEffect(playing, speed) {
                while (playing) {
                    kotlinx.coroutines.delay(16)
                    val t = range.endInclusive.toInt().coerceIn(0, last)
                    val n = (paths.layerStart.getOrElse(t + 1) { paths.segmentCount } - paths.layerStart[t]).coerceAtLeast(0)
                    val next = (move ?: 0) + speed
                    if (next < n) move = next
                    else if (t < last) { range = range.start..(t + 1).toFloat(); move = 0 }   // carry on with the next layer
                    else { move = n; playing = false }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = {
                    if (!playing && (move == null || move!! >= layerMoves)) move = 0
                    playing = !playing
                }, modifier = Modifier.size(36.dp)) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause" else "Play nozzle path",
                        tint = BambuColors.Green)
                }
                androidx.compose.material3.Slider(
                    value = (move ?: layerMoves).toFloat().coerceAtMost(layerMoves.toFloat()),
                    onValueChange = { playing = false; move = it.toInt() },
                    valueRange = 0f..layerMoves.toFloat().coerceAtLeast(1f),
                    colors = SliderDefaults.colors(thumbColor = Color(0xFFFFB347), activeTrackColor = Color(0xFFFFB347)),
                    modifier = Modifier.weight(1f).height(32.dp),
                )
                Text("${speed}×", fontSize = 12.sp, color = BambuColors.Green,
                    modifier = Modifier.clickable { speed = when (speed) { 1 -> 5; 5 -> 25; else -> 1 } }.padding(horizontal = 6.dp))
                if (move != null) Text("✕", fontSize = 14.sp, color = BambuColors.TextDim,
                    modifier = Modifier.clickable { playing = false; move = null }.padding(horizontal = 6.dp))
            }
            move?.let { mv ->
                val idx = (paths.layerStart[topLayer] + mv - 1).coerceIn(paths.layerStart[topLayer], (paths.segmentCount - 1).coerceAtLeast(0))
                val f = Feature.values().getOrNull(paths.feature.getOrElse(idx) { 0 }.toInt())
                Text("Nozzle: move ${mv.coerceAtMost(layerMoves)} / $layerMoves of layer ${topLayer + 1}" +
                    (f?.let { "  ·  ${it.label}" } ?: ""), fontSize = 11.sp, color = Color(0xFFFFB347))
            }
            RangeSlider(
                value = range, onValueChange = { range = it; if (move != null) { playing = false; move = 0 } }, valueRange = 0f..last.toFloat().coerceAtLeast(1f),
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

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = 2.dp)) {
        Text(label, fontSize = 11.sp, color = BambuColors.TextDim)
        Text(value, fontSize = 17.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
    }
}
