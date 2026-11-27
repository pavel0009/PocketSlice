package com.pavel.pocketslice.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import kotlin.math.cos
import kotlin.math.sin

/**
 * Touch controls modelled on Bambu Studio's mouse controls:
 *  - one finger drag: orbit   (left mouse)
 *  - two finger drag: pan     (right / middle mouse)
 *  - pinch: zoom              (wheel)
 *  - tap: select object, double tap: reset view
 *  - long-press then drag: move the selected object on the plate
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PlateSurfaceView(
    context: Context,
    val renderer: PlateRenderer,
    private val onSelect: (Long?) -> Unit,
    private val onMove: (Long, Float, Float) -> Unit,
    private val onRotating: (Char?, Float) -> Unit = { _, _ -> },
    private val onRotateCommit: (Char, Float) -> Unit = { _, _ -> },
    private val onLabel: (String?) -> Unit = {},
    private val onLayFlat: (Long, FloatArray) -> Unit = { _, _ -> },
    private val onDragStart: () -> Unit = {},
    /** Select without toggling (long-press drag, lay-flat tap). */
    private val onGrab: (Long) -> Unit = {},
    /** Support painting: triangles of an object under the brush. */
    private val onPaint: (Long, IntArray) -> Unit = { _, _ -> },
) : GLSurfaceView(context) {

    private var painting = false

    // gizmo drag state
    private var rotAxis: Char? = null
    private var rotSign = 1f
    private var rotLast = 0f
    private var rotTotal = 0f
    private val ringTolerance = 44f * resources.displayMetrics.density   // generous: easy to grab with a thumb

    // move-gizmo drag state ('X' / 'Y' = along an arrow, 'F' = free drag of the object)
    private var moveAxis: Char? = null
    private var moveStartBed = FloatArray(2)
    private var moveStartObj = FloatArray(2)
    private var moveId = 0L

    private var movingId: Long? = null
    private var moveOffsetX = 0f
    private var moveOffsetY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var pointers = 0
    /** Set once a second finger touches; single-finger orbit stays off until every finger lifts. */
    private var multiTouch = false
    /** How far the current touch sequence has travelled (to tell a tap from a drag). */
    private var travelled = 0f
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    /** Ignore single-frame jumps larger than this (finger swaps, palm touches). */
    private val maxStep get() = width.coerceAtLeast(1) * 0.25f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            renderer.distance = (renderer.distance / d.scaleFactor).coerceIn(30f, 2500f)
            requestRender()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (renderer.mode == PlateRenderer.Mode.PREPARE && renderer.layFlatMode) {
                val hit = renderer.pickFace(e.x, e.y)
                if (hit != null) {
                    onGrab(hit.first)
                    onLayFlat(hit.first, hit.second)
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    return true
                }
            }
            if (renderer.mode == PlateRenderer.Mode.PREPARE) {
                val hit = renderer.pick(e.x, e.y)
                onSelect(hit?.id)
            }
            return true
        }

        // Reset the view only on a clean double tap: one finger, no dragging in between.
        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP && !multiTouch && travelled < touchSlop * 2) {
                renderer.resetView(); requestRender()
            }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (renderer.mode != PlateRenderer.Mode.PREPARE || rotAxis != null) return
            val hit = renderer.pick(e.x, e.y) ?: return
            val p = renderer.screenToBed(e.x, e.y) ?: return
            onDragStart()
            movingId = hit.id
            moveOffsetX = hit.x - p[0]
            moveOffsetY = hit.y - p[1]
            onGrab(hit.id)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (handlePaint(e)) return true
        if (handleGizmo(e)) return true
        scale.onTouchEvent(e)
        gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; pointers = 1; multiTouch = false; travelled = 0f }
            MotionEvent.ACTION_POINTER_DOWN -> {
                pointers = e.pointerCount
                multiTouch = true
                movingId = null
                lastX = avgX(e); lastY = avgY(e)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // The lifting finger is still in the event: average only the ones that stay down,
                // otherwise the next move sees a big jump and the view snaps.
                pointers = e.pointerCount - 1
                lastX = avgX(e, skip = e.actionIndex); lastY = avgY(e, skip = e.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> {
                val x = avgX(e); val y = avgY(e)
                var dx = x - lastX; var dy = y - lastY
                lastX = x; lastY = y
                travelled += kotlin.math.abs(dx) + kotlin.math.abs(dy)
                if (kotlin.math.abs(dx) > maxStep || kotlin.math.abs(dy) > maxStep) { dx = 0f; dy = 0f }
                val id = movingId
                if (id != null && e.pointerCount == 1) {
                    renderer.screenToBed(e.x, e.y)?.let { onMove(id, it[0] + moveOffsetX, it[1] + moveOffsetY) }
                } else if (e.pointerCount >= 2) {
                    pan(dx, dy)
                } else if (!scale.isInProgress && !multiTouch) {
                    renderer.yaw -= dx * 0.4f
                    renderer.pitch = (renderer.pitch + dy * 0.3f).coerceIn(-85f, 89f)
                }
                requestRender()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { movingId = null; pointers = 0; multiTouch = false }
        }
        return true
    }

    /**
     * Support painting: one finger on the model paints, starting a stroke (one undo step);
     * touching empty space or using two fingers still moves the camera.
     */
    private fun handlePaint(e: MotionEvent): Boolean {
        if (!renderer.paintMode || renderer.mode != PlateRenderer.Mode.PREPARE) { painting = false; return false }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (renderer.pickTriangle(e.x, e.y) == null) return false
                painting = true
                onDragStart()
                dab(e.x, e.y)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!painting) return false
                if (e.pointerCount > 1) { painting = false; return false }
                for (h in 0 until e.historySize) dab(e.getHistoricalX(h), e.getHistoricalY(h))
                dab(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> { if (painting) { painting = false } ; return false }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val was = painting; painting = false; return was }
        }
        return painting
    }

    /** Paints every triangle whose centre is within the brush radius of the point under the finger. */
    private fun dab(x: Float, y: Float) {
        val (obj, tri, p) = renderer.pickTriangle(x, y) ?: return
        val r = renderer.brushMm / obj.scale.coerceAtLeast(0.01f)
        val r2 = r * r
        val c = renderer.centroids(obj.mesh)
        val hits = ArrayList<Int>()
        hits += tri
        var i = 0
        while (i < c.size) {
            val dx = c[i] - p[0]; val dy = c[i + 1] - p[1]; val dz = c[i + 2] - p[2]
            if (dx * dx + dy * dy + dz * dz <= r2) hits += i / 3
            i += 3
        }
        onPaint(obj.id, hits.toIntArray())
        requestRender()
    }

    /** Dragging along a rotation ring rotates the selected object live; lifting the finger applies it. */
    private fun handleGizmo(e: MotionEvent): Boolean {
        if (renderer.gizmoMode == PlateRenderer.GizmoMode.MOVE || moveAxis != null) return handleMoveGizmo(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val axis = renderer.pickRing(e.x, e.y, ringTolerance) ?: return false
                rotAxis = axis
                rotSign = renderer.axisSign(axis)
                rotLast = renderer.screenAngle(e.x, e.y)
                rotTotal = 0f
                renderer.dragAxis = axis
                renderer.dragAngle = 0f
                onRotating(axis, 0f)
                parent?.requestDisallowInterceptTouchEvent(true)
                requestRender()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val axis = rotAxis ?: return false
                val a = renderer.screenAngle(e.x, e.y)
                var d = a - rotLast
                if (d > 180f) d -= 360f
                if (d < -180f) d += 360f
                rotLast = a
                rotTotal += d * rotSign
                val snapped = Math.round(rotTotal / 5f) * 5f      // 5° steps
                if (snapped != renderer.dragAngle) {
                    renderer.dragAngle = snapped
                    onRotating(axis, snapped)
                    requestRender()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val axis = rotAxis ?: return false
                val angle = renderer.dragAngle
                rotAxis = null
                onRotating(null, 0f)
                if (angle % 360f != 0f) onRotateCommit(axis, angle)
                renderer.dragAxis = null
                renderer.dragAngle = 0f
                requestRender()
                return true
            }
            else -> return rotAxis != null
        }
    }

    /** Move mode: drag an arrow to move along X or Y, or drag the selected object itself freely. */
    private fun handleMoveGizmo(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!renderer.gizmoEnabled || renderer.mode != PlateRenderer.Mode.PREPARE) return false
                val obj = renderer.selectedObject() ?: return false
                val axis = renderer.pickArrow(e.x, e.y, ringTolerance)
                    ?: if (renderer.pick(e.x, e.y)?.id == obj.id) 'F' else null
                    ?: return false
                val bed = renderer.screenToBed(e.x, e.y) ?: return false
                moveAxis = axis
                moveId = obj.id
                onDragStart()
                moveStartBed = bed
                moveStartObj = floatArrayOf(obj.x, obj.y)
                renderer.dragAxis = axis
                onLabel("X %.1f · Y %.1f".format(obj.x, obj.y))
                parent?.requestDisallowInterceptTouchEvent(true)
                requestRender()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val axis = moveAxis ?: return false
                val bed = renderer.screenToBed(e.x, e.y) ?: return true
                val dx = if (axis == 'Y') 0f else bed[0] - moveStartBed[0]
                val dy = if (axis == 'X') 0f else bed[1] - moveStartBed[1]
                val nx = Math.round((moveStartObj[0] + dx) * 10f) / 10f
                val ny = Math.round((moveStartObj[1] + dy) * 10f) / 10f
                onMove(moveId, nx, ny)
                onLabel("X %.1f · Y %.1f".format(nx, ny))
                requestRender()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (moveAxis == null) return false
                moveAxis = null
                renderer.dragAxis = null
                onLabel(null)
                requestRender()
                return true
            }
            else -> return moveAxis != null
        }
    }

    private fun pan(dx: Float, dy: Float) {
        val k = renderer.distance / height * 1.2f
        val y = Math.toRadians(renderer.yaw.toDouble())
        // screen right = (-sin yaw, cos yaw); screen up projected on the bed = (-cos yaw, -sin yaw)
        val rx = -sin(y).toFloat(); val ry = cos(y).toFloat()
        val ux = -cos(y).toFloat(); val uy = -sin(y).toFloat()
        renderer.targetX += (-dx * rx + dy * ux) * k
        renderer.targetY += (-dx * ry + dy * uy) * k
    }

    private fun avgX(e: MotionEvent, skip: Int = -1): Float {
        var s = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { s += e.getX(i); n++ }
        return if (n == 0) e.x else s / n
    }
    private fun avgY(e: MotionEvent, skip: Int = -1): Float {
        var s = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { s += e.getY(i); n++ }
        return if (n == 0) e.y else s / n
    }
}
