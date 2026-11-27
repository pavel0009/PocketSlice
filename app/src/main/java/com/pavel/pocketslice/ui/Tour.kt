package com.pavel.pocketslice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.AppViewModel
import com.pavel.pocketslice.Tab
import com.pavel.pocketslice.UiState
import com.pavel.pocketslice.ui.theme.BambuColors

/** Screen positions of things the walkthrough points at, registered with [tourTarget]. */
object TourTargets {
    val rects = mutableStateMapOf<String, Rect>()
}

/** Marks a UI element so the walkthrough can highlight it. */
fun Modifier.tourTarget(key: String): Modifier =
    onGloballyPositioned { TourTargets.rects[key] = it.boundsInRoot() }

private data class TourStep(val tab: Tab, val target: String?, val title: String, val text: String)

private val steps = listOf(
    TourStep(Tab.HOME, null, "Welcome to PocketSlice",
        "Slice 3D models right on your phone and send them to your printer over Wi-Fi. This 1-minute tour shows you around."),
    TourStep(Tab.HOME, "printers", "1. Add your printer",
        "Pick your brand and model. You get its own print profiles and a step-by-step guide to connect it."),
    TourStep(Tab.PREPARE, "add", "2. Add a model",
        "Tap + to open an STL or 3MF file. Models from Onshape, Fusion 360, Printables or MakerWorld all work."),
    TourStep(Tab.PREPARE, "tools", "3. Edit on the plate",
        "Tap a model to select it, then use Move, Rotate, Scale and Lay flat. Long-press a model to drag it. Undo is at the top right."),
    TourStep(Tab.PREPARE, null, "4. Look around",
        "One finger rotates the view, two fingers move it, pinch to zoom. Double-tap to reset the camera."),
    TourStep(Tab.PREPARE, "drawer", "5. Filament & settings",
        "Tap a chip to change it: filament and AMS slot, plate type, or print quality. \"All\" opens every setting."),
    TourStep(Tab.PREPARE, "slice", "6. Slice",
        "When the plate looks right, tap Slice. The slicing runs on your phone with Bambu Studio's engine."),
    TourStep(Tab.PREPARE, "tab_PREVIEW", "7. Check and print",
        "Preview shows every layer and the print time. Tap Print plate to send it to your printer."),
    TourStep(Tab.PREPARE, "tab_DEVICE", "8. Watch your print",
        "Device shows progress, temperatures and controls for the printer. That's it, happy printing!"),
)

/** Dims the screen, cuts a highlight around the current target and explains it. */
@Composable
fun TourOverlay(state: UiState, vm: AppViewModel) {
    val index = state.tourStep ?: return
    val step = steps.getOrNull(index) ?: run { vm.endTour(); return }
    LaunchedEffect(index) { if (state.tab != step.tab) vm.setTab(step.tab) }

    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val pad = with(density) { 6.dp.toPx() }
    val target = step.target?.let { TourTargets.rects[it] }?.let {
        Rect(it.left - origin.x - pad, it.top - origin.y - pad, it.right - origin.x + pad, it.bottom - origin.y + pad)
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.boundsInRoot().topLeft }
            // swallow touches so the app underneath doesn't react during the tour
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        val green = BambuColors.Green
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            drawRect(Color(0xCC000000))
            if (target != null) {
                val r = CornerRadius(12.dp.toPx())
                drawRoundRect(Color.Transparent, target.topLeft, target.size, r, blendMode = BlendMode.Clear)
                drawRoundRect(green, target.topLeft, target.size, r, style = Stroke(2.dp.toPx()))
            }
        }

        // put the card below the target if it's in the top half, above it otherwise
        val hPx = with(density) { maxHeight.toPx() }
        val cardTop = when {
            target == null -> null
            target.center.y < hPx / 2 -> target.bottom + with(density) { 12.dp.toPx() }
            else -> null
        }
        val cardBottomGap = if (target != null && cardTop == null) hPx - target.top + with(density) { 12.dp.toPx() } else 0f

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .then(
                    when {
                        target == null -> Modifier.align(Alignment.Center)
                        cardTop != null -> Modifier.offset { IntOffset(0, cardTop.toInt()) }
                        else -> Modifier.align(Alignment.BottomCenter).padding(bottom = with(density) { cardBottomGap.toDp() })
                    }
                )
                .background(BambuColors.Panel, RoundedCornerShape(14.dp))
                .padding(16.dp),
        ) {
            Text(step.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            Text(step.text, fontSize = 14.sp, color = BambuColors.Text, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // progress dots
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    steps.indices.forEach { i ->
                        Box(Modifier.size(if (i == index) 8.dp else 6.dp)
                            .background(if (i == index) green else BambuColors.TextDim.copy(alpha = 0.5f), RoundedCornerShape(50)))
                    }
                }
                if (index < steps.lastIndex) TextButton(onClick = vm::endTour) { Text("Skip", color = BambuColors.TextDim) }
                if (index > 0) TextButton(onClick = vm::previousTour) { Text("Back") }
                Spacer(Modifier.width(4.dp))
                Button(onClick = vm::nextTour) { Text(if (index == steps.lastIndex) "Done" else "Next") }
            }
        }
    }
}

val tourStepCount: Int get() = steps.size
