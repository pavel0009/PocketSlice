package com.pavel.pocketslice

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.render.PlateRenderer
import com.pavel.pocketslice.ui.DeviceScreen
import com.pavel.pocketslice.ui.HomeScreen
import com.pavel.pocketslice.ui.tourTarget
import com.pavel.pocketslice.ui.PrepareScreen
import com.pavel.pocketslice.ui.PreviewScreen
import com.pavel.pocketslice.ui.theme.BambuColors
import com.pavel.pocketslice.ui.theme.PocketSliceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent { PocketSliceTheme { AppScreen(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Open with" / "Share to" support: models go to the plate, sliced files go to the printer. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // a link shared from MakerWorld / Printables / Thingiverse (or any page): open it in the model browser
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val link = Regex("https?://\\S+").find(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())?.value
            if (link != null) { vm.openModelSite(link); setIntent(Intent()); return }
        }
        val uri: Uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        val name = uri.lastPathSegment.orEmpty().lowercase()
        if (name.endsWith(".gcode.3mf") || name.endsWith(".gcode") || name.endsWith(".bgcode")) {
            vm.setTab(Tab.DEVICE); vm.sendExternal(uri)
        } else {
            vm.importUris(listOf(uri))
        }
        setIntent(Intent())
    }
}

@Composable
fun AppScreen(vm: AppViewModel) {
    val state by vm.ui.collectAsState()
    val renderer = remember { PlateRenderer() }
    val snack = remember { SnackbarHostState() }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importUris(uris)
    }
    val picker3mf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.sendExternal(it) }
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val done = state.slice as? SliceState.Done
        if (uri != null && done != null) scope.launch {
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openOutputStream(uri)?.use { out -> done.result.threeMf.inputStream().use { it.copyTo(out) } }
            }
            snack.showSnackbar("Exported")
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let { snack.showSnackbar(it); vm.clearMessage() }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(BambuColors.Background).safeDrawingPadding()) {
        val wide = maxWidth > 700.dp
        Column(Modifier.fillMaxSize()) {
            TopBar(state, vm, wide)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val openModel = {
                    // Any file: browsers save .3mf/.stl under many different types (or none), which greyed them out.
                    // The loader checks the content itself (STL / 3MF / ZIP) and says so if it isn't a model.
                    importer.launch(arrayOf("*/*"))
                }
                when (state.tab) {
                    Tab.HOME -> HomeScreen(state, vm, onOpenModel = openModel) {
                        vm.setTab(Tab.DEVICE); picker3mf.launch(arrayOf("*/*"))
                    }
                    Tab.PREPARE -> PrepareScreen(state, vm, renderer, wide) { openModel() }
                    Tab.PREVIEW -> PreviewScreen(state, vm, renderer) {
                        val done = state.slice as? SliceState.Done
                        exporter.launch(done?.result?.threeMf?.name ?: "plate.gcode")
                    }
                    Tab.DEVICE -> DeviceScreen(state, vm) { picker3mf.launch(arrayOf("*/*")) }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        SliceDialog(state, vm)
        com.pavel.pocketslice.ui.UpgradeDialog(state, vm)
        com.pavel.pocketslice.ui.TourOverlay(state, vm)
        com.pavel.pocketslice.ui.ModelBrowser(state, vm)
    }
}

/**
 * Phone: a slim segmented tab bar (Slice lives at the bottom of Prepare).
 * Tablet / landscape: Bambu Studio-style bar with the Slice button on the right.
 */
@Composable
private fun TopBar(state: UiState, vm: AppViewModel, wide: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(BambuColors.Panel).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (wide) {
            Text("PocketSlice", fontWeight = FontWeight.Bold, color = BambuColors.Green, fontSize = 15.sp)
            Spacer(Modifier.width(12.dp))
        }
        Row(
            Modifier.then(if (wide) Modifier.width(400.dp) else Modifier.weight(1f))
                .background(BambuColors.Background, RoundedCornerShape(8.dp)).padding(3.dp),
        ) {
            Tab.entries.forEach { t ->
                val sel = t == state.tab
                Box(
                    Modifier.weight(1f).height(32.dp)
                        .tourTarget("tab_${t.name}")
                        .background(if (sel) BambuColors.PanelRaised else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(6.dp))
                        .clickable { vm.setTab(t) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 13.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) BambuColors.Green else BambuColors.TextDim)
                }
            }
        }
        if (wide) {
            Spacer(Modifier.weight(1f))
            if (state.tab == Tab.PREPARE || state.tab == Tab.PREVIEW) {
                Button(onClick = vm::slice, shape = RoundedCornerShape(6.dp),
                    enabled = state.objects.isNotEmpty() && state.slice !is SliceState.Running) {
                    Text("Slice plate")
                }
            }
        }
    }
}

@Composable
private fun SliceDialog(state: UiState, vm: AppViewModel) {
    when (val s = state.slice) {
        is SliceState.Running -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Slicing") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth(), color = BambuColors.Green)
                    Spacer(Modifier.height(8.dp))
                    Text("${s.percent}%  ${s.message}", fontSize = 13.sp)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::cancelSlice) { Text("Cancel") } },
        )
        is SliceState.Failed -> AlertDialog(
            onDismissRequest = vm::dismissSliceError,
            title = { Text("Slicing failed") },
            text = { Text(s.message, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = vm::dismissSliceError) { Text("OK") } },
        )
        else -> {}
    }
}
