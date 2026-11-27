package com.pavel.pocketslice.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.pavel.pocketslice.model.PlateObject
import com.pavel.pocketslice.render.PlateRenderer
import com.pavel.pocketslice.render.PlateSurfaceView
import com.pavel.pocketslice.slicer.Feature
import com.pavel.pocketslice.slicer.GcodeToolpaths

/**
 * One GL view shared by Prepare and Preview, like Bambu Studio's 3D canvas.
 * The renderer instance is owned by the caller so camera state survives tab switches.
 */
@Composable
fun PlateView(
    renderer: PlateRenderer,
    mode: PlateRenderer.Mode,
    bedWidth: Float,
    bedDepth: Float,
    objects: List<PlateObject>,
    selectedId: Long?,
    selectedIds: Set<Long> = emptySet(),
    objectColor: Int,
    filamentColors: List<Int> = emptyList(),
    pathColors: List<Int> = emptyList(),
    colorByFilament: Boolean = false,
    primeTower: FloatArray? = null,
    toolpaths: GcodeToolpaths?,
    minLayer: Int,
    maxLayer: Int,
    hidden: Set<Feature>,
    onSelect: (Long?) -> Unit,
    onMove: (Long, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    gizmo: Boolean = false,
    onRotating: (Char?, Float) -> Unit = { _, _ -> },
    onRotateCommit: (Char, Float) -> Unit = { _, _ -> },
    gizmoMode: PlateRenderer.GizmoMode = PlateRenderer.GizmoMode.ROTATE,
    onLabel: (String?) -> Unit = {},
    layFlat: Boolean = false,
    onLayFlat: (Long, FloatArray) -> Unit = { _, _ -> },
    onDragStart: () -> Unit = {},
    onGrab: (Long) -> Unit = {},
    moveLimit: Int = -1,
    paintMode: Boolean = false,
    brushMm: Float = 4f,
    onPaint: (Long, IntArray) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val select by rememberUpdatedState(onSelect)
    val move by rememberUpdatedState(onMove)
    val rotating by rememberUpdatedState(onRotating)
    val commit by rememberUpdatedState(onRotateCommit)
    val label by rememberUpdatedState(onLabel)
    val lay by rememberUpdatedState(onLayFlat)
    val dragStart by rememberUpdatedState(onDragStart)
    val grab by rememberUpdatedState(onGrab)
    val paint by rememberUpdatedState(onPaint)
    val view = remember(renderer) {
        PlateSurfaceView(context, renderer, { select(it) }, { id, x, y -> move(id, x, y) },
            { a, d -> rotating(a, d) }, { a, d -> commit(a, d) }, { label(it) }, { id, n -> lay(id, n) }, { dragStart() }, { grab(it) }, { id, t -> paint(id, t) })
    }

    DisposableEffect(view) {
        view.onResume()
        onDispose { view.onPause() }
    }

    AndroidView(factory = { view }, modifier = modifier, update = { v ->
        val r = v.renderer
        r.mode = mode
        r.setBed(bedWidth, bedDepth)
        r.setObjects(objects)
        r.selectedId = selectedId
        r.selectedIds = selectedIds
        r.moveLimit = moveLimit
        r.paintMode = paintMode
        r.brushMm = brushMm
        r.gizmoEnabled = gizmo
        r.gizmoMode = gizmoMode
        r.layFlatMode = layFlat
        r.objectColor = floatArrayOf(
            ((objectColor shr 16) and 0xff) / 255f, ((objectColor shr 8) and 0xff) / 255f, (objectColor and 0xff) / 255f, 1f)
        r.filamentColors = filamentColors.map { c ->
            floatArrayOf(((c shr 16) and 0xff) / 255f, ((c shr 8) and 0xff) / 255f, (c and 0xff) / 255f, 1f)
        }
        r.pathFilamentColors = pathColors.map { c ->
            floatArrayOf(((c shr 16) and 0xff) / 255f, ((c shr 8) and 0xff) / 255f, (c and 0xff) / 255f, 1f)
        }
        r.colorByFilament = colorByFilament
        r.primeTower = primeTower
        r.setToolpaths(toolpaths)
        r.minLayer = minLayer
        r.maxLayer = maxLayer
        r.hiddenFeatures = hidden
        v.requestRender()
    })
}
