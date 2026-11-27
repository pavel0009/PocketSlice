package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.Tab
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.printer.SavedPrinter
import com.pavel.pocketslice.printer.SetupGuides
import com.pavel.pocketslice.ui.theme.BambuColors

/** Home: start a project, pick or add printers, reopen recent models. */
@Composable
fun HomeScreen(state: UiState, vm: AppViewModel, onOpenModel: () -> Unit, onSendFile: () -> Unit) {
    var wizard by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavedPrinter?>(null) }
    var guideFor by remember { mutableStateOf<SavedPrinter?>(null) }
    var deleting by remember { mutableStateOf<SavedPrinter?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Text("PocketSlice", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = BambuColors.Green)
            val active = state.activePrinter
            Text(if (active != null) "Printing to ${active.name}" else "Slice on your phone, print over Wi-Fi",
                fontSize = 13.sp, color = BambuColors.TextDim)
            TextButton(onClick = vm::startTour, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text("Show the quick tour", fontSize = 12.sp)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionCard(Icons.Default.Add, "New project", Modifier.weight(1f)) {
                vm.clearPlate(); vm.setTab(Tab.PREPARE)
            }
            ActionCard(Icons.Default.FolderOpen, "Open model", Modifier.weight(1f), onOpenModel)
            ActionCard(Icons.Default.Upload, "Send file", Modifier.weight(1f), onSendFile)
        }

        ModelSitesPanel(vm)

        Panel("My printers", modifier = Modifier.tourTarget("printers"), trailing = {
            TextButton(onClick = {
                if (state.printers.isEmpty()) { editing = null; wizard = true }
                else vm.withPro("Add more than one printer") { editing = null; wizard = true }
            }) {
                Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Add")
            }
        }) {
            if (state.printers.isEmpty()) {
                Text("Add your printer to get its profiles and a step-by-step connection guide. " +
                    "${state.vendors.sumOf { v -> v.models.size }} printers from ${state.vendors.size} brands are supported.",
                    fontSize = 13.sp, color = BambuColors.TextDim)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { editing = null; wizard = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add a printer")
                }
            }
            state.printers.forEach { p ->
                val cover = state.vendors.firstOrNull { it.id == p.vendor }?.models?.firstOrNull { it.name == p.model }?.cover
                PrinterCard(p, cover, p.id == state.activePrinterId,
                    onSelect = { vm.selectPrinter(p.id) },
                    onGuide = { guideFor = p },
                    onEdit = { editing = p; wizard = true },
                    onDelete = { deleting = p })
                Spacer(Modifier.height(6.dp))
            }
        }

        if (state.recent.isNotEmpty()) {
            var filter by remember { mutableStateOf(0) }   // 0 all, 1 from the phone, 2 downloaded from sites
            Panel("History") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("All", "My files", "Downloaded").forEachIndexed { i, l ->
                        androidx.compose.material3.FilterChip(selected = filter == i, onClick = { filter = i },
                            label = { Text(l, fontSize = 12.sp) })
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.clearRecent(downloadsOnly = filter == 2) }) { Text("Clear", fontSize = 12.sp) }
                }
                val shown = state.recent.filter { filter == 0 || (filter == 1) == it.source.isEmpty() }
                if (shown.isEmpty()) Text("Nothing here yet", fontSize = 12.sp, color = BambuColors.TextDim)
                shown.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openRecent(r) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val whenText = if (r.time > 0) android.text.format.DateUtils.getRelativeTimeSpanString(
                                r.time, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString() else ""
                            Text(listOf(if (r.source.isEmpty()) "From your phone" else "Downloaded from ${r.source}", whenText)
                                .filter { it.isNotEmpty() }.joinToString(" · "),
                                fontSize = 11.sp, color = if (r.source.isEmpty()) BambuColors.TextDim else BambuColors.Green)
                        }
                        if (r.source.isNotEmpty()) IconButton(onClick = { vm.shareRecent(r) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Share, "Share file", Modifier.size(16.dp), tint = BambuColors.TextDim)
                        }
                        IconButton(onClick = { vm.removeRecent(r) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp), tint = BambuColors.TextDim)
                        }
                    }
                }
            }
        }
    }

    if (wizard) AddPrinterDialog(state, vm, editing) { wizard = false; editing = null }

    guideFor?.let { p ->
        val g = SetupGuides.guide(p.vendor, p.model, p.conn)
        AlertDialog(
            onDismissRequest = { guideFor = null },
            title = { Text(g.title, fontSize = 17.sp) },
            text = { Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) { GuideSteps(g) } },
            confirmButton = { TextButton(onClick = { guideFor = null }) { Text("Close") } },
        )
    }

    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove ${p.name}?") },
            text = { Text("Its connection details are deleted from this phone.", fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { vm.deletePrinter(p.id); deleting = null }) { Text("Remove", color = BambuColors.Error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActionCard(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.background(BambuColors.Panel, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = BambuColors.Green, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp)
    }
}

@Composable
private fun PrinterCard(p: SavedPrinter, cover: String?, active: Boolean, onSelect: () -> Unit, onGuide: () -> Unit,
                        onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
            .border(if (active) 1.5.dp else 0.dp, if (active) BambuColors.Green else BambuColors.PanelRaised, RoundedCornerShape(8.dp))
            .clickable(onClick = onSelect).padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            if (active) Icon(Icons.Default.CheckCircle, "Active", tint = BambuColors.Green, modifier = Modifier.size(20.dp))
            else Box(Modifier.size(16.dp).border(1.5.dp, BambuColors.TextDim, RoundedCornerShape(50)))
        }
        Spacer(Modifier.width(8.dp))
        PrinterImage(cover, 48.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${p.model} · ${p.conn.short}" + if (p.host.isNotBlank()) " · ${p.host}" else "",
                fontSize = 11.sp, color = BambuColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onGuide, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Info, "Setup guide", Modifier.size(18.dp)) }
        IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Edit, "Edit", Modifier.size(18.dp)) }
        IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Delete, "Remove", Modifier.size(18.dp), tint = BambuColors.TextDim)
        }
    }
}

/** Numbered setup steps plus notes. */
@Composable
fun GuideSteps(g: SetupGuides.Guide) {
    g.steps.forEachIndexed { i, step ->
        Row(Modifier.padding(vertical = 4.dp)) {
            Box(Modifier.size(20.dp).background(BambuColors.Green, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                Text("${i + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BambuColors.Background)
            }
            Spacer(Modifier.width(8.dp))
            Text(step, fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
    }
    g.notes.forEach { n ->
        Text("ⓘ  $n", fontSize = 12.sp, color = BambuColors.TextDim, modifier = Modifier.padding(top = 6.dp))
    }
}
