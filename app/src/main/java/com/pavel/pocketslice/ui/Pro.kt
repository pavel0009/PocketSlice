package com.pavel.pocketslice.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.ui.theme.BambuColors

private val proFeatures = listOf(
    "Several printers, any brands",
    "Select and edit several objects at once",
    "Auto arrange the plate",
    "Advanced process settings",
    "Live camera and AMS filament sync",
)

/** A tappable "locked" row shown in place of a Pro feature. */
@Composable
fun ProLockedRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(BambuColors.PanelRaised, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Lock, null, tint = BambuColors.Green, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 13.sp)
            Text("PocketSlice Pro", fontSize = 11.sp, color = BambuColors.Green)
        }
    }
}

/** "Get Pro" dialog, shown whenever [UiState.upgradeReason] is set. */
@Composable
fun UpgradeDialog(state: UiState, vm: AppViewModel) {
    val reason = state.upgradeReason ?: return
    val activity = LocalContext.current as? Activity
    val p = state.pro
    AlertDialog(
        onDismissRequest = vm::dismissUpgrade,
        title = { Text("PocketSlice Pro", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (reason.isNotEmpty()) {
                    Text("\"$reason\" is part of Pro.", fontSize = 13.sp, color = BambuColors.TextDim)
                    Spacer(Modifier.height(10.dp))
                }
                Text("One payment, yours forever:", fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                proFeatures.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                        Icon(Icons.Default.Check, null, tint = BambuColors.Green, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(f, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Slicing and printing to your printer stay free. Pro also supports development of the app.",
                    fontSize = 11.sp, color = BambuColors.TextDim)
                TextButton(onClick = vm::restorePro, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("Already bought it? Restore purchase", fontSize = 12.sp)
                }
                if (vm.proManager.isDebug) TextButton(onClick = vm::debugTogglePro,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("Debug build: toggle Pro (now ${if (p.isPro) "on" else "off"})", fontSize = 12.sp, color = BambuColors.Warning)
                }
            }
        },
        confirmButton = {
            Button(onClick = { activity?.let { vm.buyPro(it) } }, enabled = !p.busy) {
                Text(if (p.price != null) "Unlock for ${p.price}" else "Unlock Pro")
            }
        },
        dismissButton = { TextButton(onClick = vm::dismissUpgrade) { Text("Not now") } },
    )
}
