package com.pavel.pocketslice.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.pavel.pocketslice.model.Mesh
import com.pavel.pocketslice.model.PlateObject
import com.pavel.pocketslice.slicer.Feature
import com.pavel.pocketslice.slicer.GcodeToolpaths
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws the build plate, the objects on it (Prepare tab) or the sliced toolpaths (Preview tab).
 * All setters are thread-safe; GL work happens on the GL thread in onDrawFrame.
 */
/** Lay-flat markers cover this fraction of each flat face (centred), leaving the model visible around them. */
private const val FACE_MARK_SCALE = 0.6f

class PlateRenderer : GLSurfaceView.Renderer {

    enum class Mode { PREPARE, PREVIEW }

    // ---- camera (Z up, like Bambu Studio)
    @Volatile var yaw = -45f
    @Volatile var pitch = 35f
    @Volatile var distance = 450f
    @Volatile var targetX = 128f
    @Volatile var targetY = 128f
    @Volatile var targetZ = 0f

    @Volatile var mode = Mode.PREPARE
    @Volatile var selectedId: Long? = null
    @Volatile var selectedIds: Set<Long> = emptySet()
    @Volatile var objectColor = floatArrayOf(0.0f, 0.68f, 0.26f, 1f)
    /** Colour of filament 1..N (RGBA); objects are drawn in their filament's colour. */
    @Volatile var filamentColors: List<FloatArray> = emptyList()
    /** Preview: colour toolpaths by filament (multi-colour prints) instead of by line type. */
    @Volatile var colorByFilament = false
    /** Preview colours for filament 0..N-1 of the sliced file. */
    @Volatile var pathFilamentColors: List<FloatArray> = emptyList()
    /** Prepare: where the prime tower will go (x, y, width, depth, height), or null. */
    @Volatile var primeTower: FloatArray? = null
    private var towerGpu: GpuMesh? = null
    private var colorModeApplied: Any? = null

    // ---- rotation gizmo (Bambu Studio style rings: X red, Y green, Z blue)
    @Volatile var gizmoEnabled = false
    enum class GizmoMode { ROTATE, MOVE }
    @Volatile var gizmoMode = GizmoMode.ROTATE
    /** Lay-flat tool: tapping a face puts that face on the plate. */
    @Volatile var layFlatMode = false
    /** Axis being dragged and the live (not yet applied) angle in degrees. */
    @Volatile var dragAxis: Char? = null
    @Volatile var dragAngle = 0f
    private var gizmoVbo = 0
    private val eye = FloatArray(3)

    @Volatile private var bedW = 256f
    @Volatile private var bedD = 256f
    @Volatile private var bedDirty = true
    private var firstBed = true

    // objects
    private class GpuMesh(val vbo: Int, val vertexCount: Int)
    private val meshCache = HashMap<Mesh, GpuMesh>()

    /** Lay-flat overlay per mesh: the largest flat face first (drawn green), then the rest (white). */
    private class FaceOverlay(val vbo: Int, val vertexCount: Int, val bestCount: Int)
    private val faceCache = HashMap<Mesh, FaceOverlay>()
    @Volatile private var objects: List<PlateObject> = emptyList()

    // toolpaths
    @Volatile private var pendingPaths: GcodeToolpaths? = null
    @Volatile private var pathsChanged = false
    private var paths: GcodeToolpaths? = null
    private var pathVbo = 0
    @Volatile var maxLayer = Int.MAX_VALUE
    @Volatile var minLayer = 0
    /** Support painting: touches on the model paint instead of rotating the view. */
    @Volatile var paintMode = false
    /** Brush radius in mm. */
    @Volatile var brushMm = 4f
    /** Nozzle-path player: how many moves of the top layer to show (-1 = the whole layer). */
    @Volatile var moveLimit = -1
    @Volatile var hiddenFeatures: Set<Feature> = emptySet()
    private var hiddenApplied: Set<Feature>? = null

    private var meshProg = 0
    private var lineProg = 0
    private var bedVbo = 0
    private var bedLineCount = 0
    private var bedFillVbo = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val mvp = FloatArray(16)
    private var width = 1
    private var height = 1

    fun setBed(w: Float, d: Float) {
        if (w == bedW && d == bedD && !firstBed) return
        firstBed = false
        bedW = w; bedD = d; bedDirty = true
        targetX = w / 2; targetY = d / 2
        distance = max(w, d) * 1.8f
    }

    fun setObjects(list: List<PlateObject>) { objects = list }

    fun setToolpaths(p: GcodeToolpaths?) {
        if (p === pendingPaths) return
        pendingPaths = p; pathsChanged = true
        maxLayer = Int.MAX_VALUE; minLayer = 0
    }

    fun resetView() {
        yaw = -45f; pitch = 35f; distance = max(bedW, bedD) * 1.8f
        targetX = bedW / 2; targetY = bedD / 2; targetZ = 0f
    }

    // ------------------------------------------------------------------ GL lifecycle

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        meshProg = GlUtil.program(GlUtil.MESH_VS, GlUtil.MESH_FS)
        lineProg = GlUtil.program(GlUtil.LINE_VS, GlUtil.LINE_FS)
        meshCache.clear(); towerGpu = null
        faceCache.clear()
        bedDirty = true
        pathVbo = 0
        gizmoVbo = 0
        hiddenApplied = null
        if (paths != null) { pendingPaths = paths; pathsChanged = true }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h
        GLES30.glViewport(0, 0, w, h)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClearColor(0.118f, 0.122f, 0.133f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        updateCamera()
        if (bedDirty) buildBed()
        drawBed()
        when (mode) {
            Mode.PREPARE -> { drawObjects(); drawPrimeTower(); drawPaint(); drawLayFlatFaces(); drawGizmo() }
            Mode.PREVIEW -> drawToolpaths()
        }
    }

    private fun updateCamera() {
        val aspect = width.toFloat() / height
        Matrix.perspectiveM(proj, 0, 40f, aspect, 2f, 5000f)
        val p = Math.toRadians(pitch.toDouble())
        val y = Math.toRadians(yaw.toDouble())
        val ex = targetX + (distance * cos(p) * cos(y)).toFloat()
        val ey = targetY + (distance * cos(p) * sin(y)).toFloat()
        val ez = targetZ + (distance * sin(p)).toFloat()
        eye[0] = ex; eye[1] = ey; eye[2] = ez
        Matrix.setLookAtM(view, 0, ex, ey, ez, targetX, targetY, targetZ, 0f, 0f, 1f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
    }

    // ------------------------------------------------------------------ bed

    private fun buildBed() {
        GlUtil.deleteVbo(bedVbo); GlUtil.deleteVbo(bedFillVbo)
        val lines = ArrayList<Float>()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Float, a: Float) {
            lines.addAll(listOf(x1, y1, 0.02f, c, c, c, a, x2, y2, 0.02f, c, c, c, a))
        }
        var x = 0f
        while (x <= bedW + 0.01f) { line(x, 0f, x, bedD, if (x % 50f == 0f) 0.45f else 0.30f, 1f); x += 10f }
        var y = 0f
        while (y <= bedD + 0.01f) { line(0f, y, bedW, y, if (y % 50f == 0f) 0.45f else 0.30f, 1f); y += 10f }
        // outline in green
        val o = floatArrayOf(0f, 0f, bedW, 0f, bedW, bedD, 0f, bedD, 0f, 0f)
        for (i in 0 until 4) {
            lines.addAll(listOf(o[i * 2], o[i * 2 + 1], 0.03f, 0f, 0.68f, 0.26f, 1f,
                o[i * 2 + 2], o[i * 2 + 3], 0.03f, 0f, 0.68f, 0.26f, 1f))
        }
        bedVbo = GlUtil.vbo(lines.toFloatArray())
        bedLineCount = lines.size / 7
        val c = 0.2f
        val fill = floatArrayOf(
            0f, 0f, 0f, c, c, c, 1f, bedW, 0f, 0f, c, c, c, 1f, bedW, bedD, 0f, c, c, c, 1f,
            0f, 0f, 0f, c, c, c, 1f, bedW, bedD, 0f, c, c, c, 1f, 0f, bedD, 0f, c, c, c, 1f,
        )
        bedFillVbo = GlUtil.vbo(fill)
        bedDirty = false
    }

    private fun bindLineAttribs(vbo: Int) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 28, 12)
    }

    private fun drawBed() {
        GLES30.glUseProgram(lineProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProg, "uMvp"), 1, false, vp, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProg, "uTint"), 1f, 1f, 1f, 1f)
        bindLineAttribs(bedFillVbo)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
        bindLineAttribs(bedVbo)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, bedLineCount)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    // ------------------------------------------------------------------ objects

    private fun gpu(mesh: Mesh): GpuMesh = meshCache.getOrPut(mesh) {
        val t = mesh.triangles
        val out = FloatArray(t.size * 2)
        var o = 0
        var i = 0
        while (i < t.size) {
            val n = Mesh.faceNormal(t, i)
            for (v in 0..2) {
                out[o++] = t[i + v * 3]; out[o++] = t[i + v * 3 + 1]; out[o++] = t[i + v * 3 + 2]
                out[o++] = n[0]; out[o++] = n[1]; out[o++] = n[2]
            }
            i += 9
        }
        GpuMesh(GlUtil.vbo(out), t.size / 3)
    }

    private fun drawObjects() {
        val list = objects
        // drop GPU meshes no longer on the plate
        val live = list.map { it.mesh }.toSet()
        val keepTower = towerGpu
        meshCache.entries.filter { it.key !in live && it.value !== keepTower }.map { it.key }
            .forEach { GlUtil.deleteVbo(meshCache.remove(it)!!.vbo) }

        GLES30.glUseProgram(meshProg)
        val uMvp = GLES30.glGetUniformLocation(meshProg, "uMvp")
        val uModel = GLES30.glGetUniformLocation(meshProg, "uModel")
        val uColor = GLES30.glGetUniformLocation(meshProg, "uColor")
        for (obj in list) {
            val g = gpu(obj.mesh)
            val model = modelMatrix(obj)
            Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
            val outside = isOutside(obj)
            val c = when {
                outside -> floatArrayOf(0.9f, 0.35f, 0.3f, 1f)
                obj.id == selectedId || obj.id in selectedIds ->
                    // multi-colour plate: keep the filament's colour visible, just lighter
                    if (filamentColors.size > 1) filamentColors.getOrNull(obj.filament)?.let { b ->
                        floatArrayOf(b[0] + (1 - b[0]) * 0.4f, b[1] + (1 - b[1]) * 0.4f, b[2] + (1 - b[2]) * 0.4f, 1f)
                    } ?: floatArrayOf(0.35f, 0.85f, 0.5f, 1f)
                    else floatArrayOf(0.35f, 0.85f, 0.5f, 1f)
                else -> filamentColors.getOrNull(obj.filament) ?: objectColor
            }
            GLES30.glUniform4fv(uColor, 1, c, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, g.vbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, g.vertexCount)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** Translucent box where the slicer will put the prime tower (multi-colour plates). */
    private fun drawPrimeTower() {
        val t = primeTower ?: return
        val g = towerGpu ?: run {
            val c = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f, 1f, 1f, 0f, 1f, 1f)
            fun v(i: Int) = floatArrayOf(c[i * 3], c[i * 3 + 1], c[i * 3 + 2])
            val quads = listOf(intArrayOf(0, 3, 2, 1), intArrayOf(4, 5, 6, 7), intArrayOf(0, 1, 5, 4),
                intArrayOf(2, 3, 7, 6), intArrayOf(1, 2, 6, 5), intArrayOf(3, 0, 4, 7))
            val tris = ArrayList<Float>()
            for (q in quads) for (k in intArrayOf(0, 1, 2, 0, 2, 3)) tris.addAll(v(q[k]).toList())
            gpu(Mesh(tris.toFloatArray())).also { towerGpu = it }
        }
        val model = FloatArray(16)
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, t[0], t[1], 0f)
        Matrix.scaleM(model, 0, t[2], t[3], t[4].coerceAtLeast(1f))
        GLES30.glUseProgram(meshProg)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(meshProg, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(meshProg, "uModel"), 1, false, model, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(meshProg, "uColor"), 0.75f, 0.85f, 0.75f, 0.45f)
        GLES30.glDepthMask(false)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, g.vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, g.vertexCount)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDepthMask(true)
    }

    private fun faceOverlay(mesh: Mesh): FaceOverlay = faceCache.getOrPut(mesh) {
        val faces = mesh.flatFaces()
        val out = ArrayList<Float>()
        var best = 0
        for ((index, f) in faces.withIndex()) {
            val before = out.size
            roundedMarker(f, out)
            if (index == 0) best = (out.size - before) / 6
        }
        val data = out.toFloatArray()
        val verts = data.size / 6
        FaceOverlay(if (verts > 0) GlUtil.vbo(data) else 0, verts, best)
    }

    /**
     * A rounded-rectangle marker lying on a flat face: FACE_MARK_SCALE of the face's size,
     * centred on it, corners rounded. Triangles (pos + normal) are appended to [out].
     */
    private fun roundedMarker(f: Mesh.FlatFace, out: ArrayList<Float>) {
        val n = f.normal
        val t = f.triangles
        // in-plane axes: u along the face's longest edge, v = n x u
        var ux = 0f; var uy = 0f; var uz = 0f; var longest = -1f
        var i = 0
        while (i < t.size) {
            for (k in 0..2) {
                val a = i + k * 3; val b = i + ((k + 1) % 3) * 3
                val ex = t[b] - t[a]; val ey = t[b + 1] - t[a + 1]; val ez = t[b + 2] - t[a + 2]
                val l = ex * ex + ey * ey + ez * ez
                if (l > longest) { longest = l; ux = ex; uy = ey; uz = ez }
            }
            i += 9
        }
        val ul = kotlin.math.sqrt(longest)
        if (ul < 1e-6f) return
        ux /= ul; uy /= ul; uz /= ul
        val vx = n[1] * uz - n[2] * uy; val vy = n[2] * ux - n[0] * uz; val vz = n[0] * uy - n[1] * ux
        // face extent in (u, v)
        var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
        var d = 0f
        i = 0
        while (i < t.size) {
            val pu = t[i] * ux + t[i + 1] * uy + t[i + 2] * uz
            val pv = t[i] * vx + t[i + 1] * vy + t[i + 2] * vz
            u0 = minOf(u0, pu); u1 = maxOf(u1, pu); v0 = minOf(v0, pv); v1 = maxOf(v1, pv)
            d += t[i] * n[0] + t[i + 1] * n[1] + t[i + 2] * n[2]
            i += 3
        }
        d = d / (t.size / 3) + 0.05f          // plane offset, nudged outwards against z-fighting
        val cu = (u0 + u1) / 2; val cv = (v0 + v1) / 2
        val hw = (u1 - u0) / 2 * FACE_MARK_SCALE; val hh = (v1 - v0) / 2 * FACE_MARK_SCALE
        val r = minOf(hw, hh) * 0.35f        // corner radius
        fun point(pu: Float, pv: Float) = floatArrayOf(
            ux * pu + vx * pv + n[0] * d, uy * pu + vy * pv + n[1] * d, uz * pu + vz * pv + n[2] * d)
        // outline: 4 rounded corners, 8 segments each
        val ring = ArrayList<FloatArray>()
        val corners = listOf(
            Triple(cu + hw - r, cv + hh - r, 0.0), Triple(cu - hw + r, cv + hh - r, 90.0),
            Triple(cu - hw + r, cv - hh + r, 180.0), Triple(cu + hw - r, cv - hh + r, 270.0))
        for ((ccu, ccv, start) in corners) {
            for (sgm in 0..8) {
                val a = Math.toRadians(start + sgm * 90.0 / 8)
                ring.add(point(ccu + r * kotlin.math.cos(a).toFloat(), ccv + r * kotlin.math.sin(a).toFloat()))
            }
        }
        val c = point(cu, cv)
        for (k in ring.indices) {
            val p1 = ring[k]; val p2 = ring[(k + 1) % ring.size]
            for (p in listOf(c, p1, p2)) { out.add(p[0]); out.add(p[1]); out.add(p[2]); out.add(n[0]); out.add(n[1]); out.add(n[2]) }
        }
    }

    private fun drawLayFlatFaces() {
        if (!layFlatMode) return
        val live = objects.map { it.mesh }.toSet()
        faceCache.keys.filter { it !in live }.forEach { GlUtil.deleteVbo(faceCache.remove(it)!!.vbo) }
        GLES30.glUseProgram(meshProg)
        val uMvp = GLES30.glGetUniformLocation(meshProg, "uMvp")
        val uModel = GLES30.glGetUniformLocation(meshProg, "uModel")
        val uColor = GLES30.glGetUniformLocation(meshProg, "uColor")
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(-2f, -2f)
        GLES30.glDepthMask(false)
        for (obj in objects) {
            val ov = faceOverlay(obj.mesh)
            if (ov.vertexCount == 0) continue
            val model = modelMatrix(obj)
            Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ov.vbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
            // largest flat face: what "Auto" would pick
            GLES30.glUniform4f(uColor, 0.45f, 1.0f, 0.55f, 0.65f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, ov.bestCount)
            // other faces it can be laid on
            if (ov.vertexCount > ov.bestCount) {
                GLES30.glUniform4f(uColor, 1f, 1f, 1f, 0.35f)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, ov.bestCount, ov.vertexCount - ov.bestCount)
            }
        }
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    // ------------------------------------------------------------------ support painting

    private class PaintGpu(val vbo: Int, val enforce: Int, val block: Int)
    private val paintCache = java.util.IdentityHashMap<ByteArray, PaintGpu>()
    private val centroidCache = java.util.IdentityHashMap<Mesh, FloatArray>()

    /** Triangle centres of a mesh (x, y, z per triangle), cached for the brush. */
    fun centroids(mesh: Mesh): FloatArray = synchronized(centroidCache) {
        centroidCache.getOrPut(mesh) {
            val t = mesh.triangles; val n = t.size / 9
            FloatArray(n * 3).also { c ->
                for (i in 0 until n) for (k in 0 until 3) c[i * 3 + k] = (t[i * 9 + k] + t[i * 9 + 3 + k] + t[i * 9 + 6 + k]) / 3f
            }
        }
    }

    /** Painted triangles drawn over the model: green = add support, red = block support. */
    private fun drawPaint() {
        val live = objects.mapNotNull { it.paint }.toSet()
        paintCache.keys.filter { it !in live }.forEach { GlUtil.deleteVbo(paintCache.remove(it)!!.vbo) }
        val painted = objects.filter { it.paint != null }
        if (painted.isEmpty()) return
        GLES30.glUseProgram(meshProg)
        val uMvp = GLES30.glGetUniformLocation(meshProg, "uMvp")
        val uModel = GLES30.glGetUniformLocation(meshProg, "uModel")
        val uColor = GLES30.glGetUniformLocation(meshProg, "uColor")
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(-1.5f, -1.5f)
        for (obj in painted) {
            val p = obj.paint!!
            val g = paintCache.getOrPut(p) {
                val t = obj.mesh.triangles
                val data = ArrayList<Float>()
                var enforce = 0; var block = 0
                for (pass in 1..2) for (i in p.indices) {
                    if (p[i].toInt() != pass || i * 9 + 8 >= t.size) continue
                    val o = i * 9
                    val ax = t[o + 3] - t[o]; val ay = t[o + 4] - t[o + 1]; val az = t[o + 5] - t[o + 2]
                    val bx = t[o + 6] - t[o]; val by = t[o + 7] - t[o + 1]; val bz = t[o + 8] - t[o + 2]
                    var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
                    val l = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9f); nx /= l; ny /= l; nz /= l
                    for (v in 0 until 3) { data += t[o + v * 3]; data += t[o + v * 3 + 1]; data += t[o + v * 3 + 2]; data += nx; data += ny; data += nz }
                    if (pass == 1) enforce += 3 else block += 3
                }
                PaintGpu(if (data.isEmpty()) 0 else GlUtil.vbo(data.toFloatArray()), enforce, block)
            }
            if (g.vbo == 0) continue
            val model = modelMatrix(obj)
            Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, g.vbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
            if (g.enforce > 0) { GLES30.glUniform4f(uColor, 0.2f, 0.85f, 0.95f, 1f); GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, g.enforce) }
            if (g.block > 0) { GLES30.glUniform4f(uColor, 0.95f, 0.3f, 0.3f, 1f); GLES30.glDrawArrays(GLES30.GL_TRIANGLES, g.enforce, g.block) }
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** The object, triangle index and hit point (mesh coordinates) under a screen position. */
    fun pickTriangle(sx: Float, sy: Float): Triple<PlateObject, Int, FloatArray>? {
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, vp, 0)) return null
        val nx = 2f * sx / width - 1f
        val ny = 1f - 2f * sy / height
        val a = FloatArray(4); val b = FloatArray(4)
        Matrix.multiplyMV(a, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(b, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        for (i in 0..2) { a[i] /= a[3]; b[i] /= b[3] }
        var bestT = Float.MAX_VALUE
        var hit: Triple<PlateObject, Int, FloatArray>? = null
        for (obj in objects) {
            val mInv = FloatArray(16)
            if (!Matrix.invertM(mInv, 0, obj.transform(), 0)) continue
            val o = FloatArray(4); val f = FloatArray(4)
            Matrix.multiplyMV(o, 0, mInv, 0, floatArrayOf(a[0], a[1], a[2], 1f), 0)
            Matrix.multiplyMV(f, 0, mInv, 0, floatArrayOf(b[0], b[1], b[2], 1f), 0)
            val dx = f[0] - o[0]; val dy = f[1] - o[1]; val dz = f[2] - o[2]
            val t = obj.mesh.triangles
            var i = 0
            while (i + 8 < t.size) {
                val e1x = t[i + 3] - t[i]; val e1y = t[i + 4] - t[i + 1]; val e1z = t[i + 5] - t[i + 2]
                val e2x = t[i + 6] - t[i]; val e2y = t[i + 7] - t[i + 1]; val e2z = t[i + 8] - t[i + 2]
                val px = dy * e2z - dz * e2y; val py = dz * e2x - dx * e2z; val pz = dx * e2y - dy * e2x
                val det = e1x * px + e1y * py + e1z * pz
                if (kotlin.math.abs(det) > 1e-12f) {
                    val id = 1f / det
                    val sxx = o[0] - t[i]; val syy = o[1] - t[i + 1]; val szz = o[2] - t[i + 2]
                    val u = (sxx * px + syy * py + szz * pz) * id
                    if (u in 0f..1f) {
                        val qx = syy * e1z - szz * e1y; val qy = szz * e1x - sxx * e1z; val qz = sxx * e1y - syy * e1x
                        val v = (dx * qx + dy * qy + dz * qz) * id
                        if (v >= 0f && u + v <= 1f) {
                            val tt = (e2x * qx + e2y * qy + e2z * qz) * id
                            if (tt in 0f..bestT) {
                                bestT = tt
                                hit = Triple(obj, i / 9, floatArrayOf(o[0] + dx * tt, o[1] + dy * tt, o[2] + dz * tt))
                            }
                        }
                    }
                }
                i += 9
            }
        }
        return hit
    }

    /** Object transform, plus the live gizmo rotation around the object's centre while dragging. */
    private fun modelMatrix(obj: PlateObject): FloatArray {
        val base = obj.transform()
        val axis = dragAxis
        if (axis == null || obj.id != selectedId || dragAngle == 0f) return base
        val c = center(obj)
        val r = FloatArray(16)
        Matrix.setIdentityM(r, 0)
        Matrix.translateM(r, 0, c[0], c[1], c[2])
        when (axis) {
            'X' -> Matrix.rotateM(r, 0, dragAngle, 1f, 0f, 0f)
            'Y' -> Matrix.rotateM(r, 0, dragAngle, 0f, 1f, 0f)
            else -> Matrix.rotateM(r, 0, dragAngle, 0f, 0f, 1f)
        }
        Matrix.translateM(r, 0, -c[0], -c[1], -c[2])
        val out = FloatArray(16)
        Matrix.multiplyMM(out, 0, r, 0, base, 0)
        return out
    }

    private fun center(o: PlateObject) = floatArrayOf(o.x, o.y, -o.mesh.min[2] * o.scale)

    private fun ringRadius(o: PlateObject): Float {
        val r = kotlin.math.sqrt(o.sizeX * o.sizeX + o.sizeY * o.sizeY + o.sizeZ * o.sizeZ) / 2f
        return r * 1.15f + 3f
    }

    private fun ringPoint(axis: Char, c: FloatArray, r: Float, t: Double): FloatArray {
        val a = (r * cos(t)).toFloat(); val b = (r * sin(t)).toFloat()
        return when (axis) {
            'X' -> floatArrayOf(c[0], c[1] + a, c[2] + b)
            'Y' -> floatArrayOf(c[0] + a, c[1], c[2] + b)
            else -> floatArrayOf(c[0] + a, c[1] + b, c[2])
        }
    }

    private fun axisColor(axis: Char) = when (axis) {
        'X' -> floatArrayOf(0.93f, 0.27f, 0.27f)
        'Y' -> floatArrayOf(0.30f, 0.85f, 0.35f)
        else -> floatArrayOf(0.30f, 0.55f, 1.0f)
    }

    /** Move arrows: from the object's centre along +X / +Y, with arrow heads. */
    private fun arrowSegments(axis: Char, c: FloatArray, len: Float): List<FloatArray> {
        val h = len * 0.18f
        return if (axis == 'X') listOf(
            floatArrayOf(c[0], c[1], c[2], c[0] + len, c[1], c[2]),
            floatArrayOf(c[0] + len, c[1], c[2], c[0] + len - h, c[1] + h * 0.6f, c[2]),
            floatArrayOf(c[0] + len, c[1], c[2], c[0] + len - h, c[1] - h * 0.6f, c[2]),
            floatArrayOf(c[0], c[1], c[2], c[0] - len, c[1], c[2]),
        ) else listOf(
            floatArrayOf(c[0], c[1], c[2], c[0], c[1] + len, c[2]),
            floatArrayOf(c[0], c[1] + len, c[2], c[0] + h * 0.6f, c[1] + len - h, c[2]),
            floatArrayOf(c[0], c[1] + len, c[2], c[0] - h * 0.6f, c[1] + len - h, c[2]),
            floatArrayOf(c[0], c[1], c[2], c[0], c[1] - len, c[2]),
        )
    }

    private fun drawGizmo() {
        if (!gizmoEnabled) return
        val obj = objects.firstOrNull { it.id == selectedId } ?: return
        if (gizmoMode == GizmoMode.MOVE) { drawMoveGizmo(obj); return }
        val c = center(obj); val r = ringRadius(obj)
        val seg = 72
        val data = FloatArray(3 * seg * 2 * 7)
        var o = 0
        val active = dragAxis
        for (axis in charArrayOf('X', 'Y', 'Z')) {
            val col = when (axis) {
                'X' -> floatArrayOf(0.93f, 0.27f, 0.27f)
                'Y' -> floatArrayOf(0.30f, 0.85f, 0.35f)
                else -> floatArrayOf(0.30f, 0.55f, 1.0f)
            }
            val alpha = if (active == null || active == axis) 1f else 0.25f
            for (i in 0 until seg) {
                for (k in 0..1) {
                    val p = ringPoint(axis, c, r, 2 * Math.PI * (i + k) / seg)
                    data[o++] = p[0]; data[o++] = p[1]; data[o++] = p[2]
                    data[o++] = col[0]; data[o++] = col[1]; data[o++] = col[2]; data[o++] = alpha
                }
            }
        }
        drawGizmoLines(data)
    }

    private fun drawMoveGizmo(obj: PlateObject) {
        val c = center(obj).also { it[2] = 0.3f }   // arrows lie on the plate under the object
        val len = ringRadius(obj)
        val active = dragAxis
        val data = ArrayList<Float>()
        for (axis in charArrayOf('X', 'Y')) {
            val col = axisColor(axis)
            val alpha = if (active == null || active == axis || active == 'F') 1f else 0.25f
            for (sgm in arrowSegments(axis, c, len)) {
                data.addAll(listOf(sgm[0], sgm[1], sgm[2], col[0], col[1], col[2], alpha,
                    sgm[3], sgm[4], sgm[5], col[0], col[1], col[2], alpha))
            }
        }
        drawGizmoLines(data.toFloatArray())
    }

    private fun drawGizmoLines(data: FloatArray, width: Float = 8f) {
        if (gizmoVbo == 0) {
            val ids = IntArray(1); GLES30.glGenBuffers(1, ids, 0); gizmoVbo = ids[0]
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, gizmoVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, GlUtil.floatBuffer(data), GLES30.GL_DYNAMIC_DRAW)
        GLES30.glUseProgram(lineProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProg, "uMvp"), 1, false, vp, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProg, "uTint"), 1f, 1f, 1f, 1f)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 28, 12)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)   // rings always on top, like Bambu Studio
        GLES30.glLineWidth(width)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, data.size / 7)
        GLES30.glLineWidth(1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun project(p: FloatArray): FloatArray? {
        val v = floatArrayOf(p[0], p[1], p[2], 1f); val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, vp, 0, v, 0)
        if (out[3] <= 0f) return null
        return floatArrayOf((out[0] / out[3] + 1f) / 2f * width, (1f - out[1] / out[3]) / 2f * height)
    }

    /** Which ring (if any) is under the finger. */
    fun pickRing(sx: Float, sy: Float, tolerancePx: Float): Char? {
        if (!gizmoEnabled || mode != Mode.PREPARE || gizmoMode != GizmoMode.ROTATE) return null
        val obj = objects.firstOrNull { it.id == selectedId } ?: return null
        val c = center(obj); val r = ringRadius(obj)
        var best: Char? = null; var bestD = tolerancePx
        for (axis in charArrayOf('X', 'Y', 'Z')) {
            for (i in 0 until 72) {
                val s = project(ringPoint(axis, c, r, 2 * Math.PI * i / 72)) ?: continue
                val d = kotlin.math.hypot((s[0] - sx).toDouble(), (s[1] - sy).toDouble()).toFloat()
                if (d < bestD) { bestD = d; best = axis }
            }
        }
        return best
    }

    /** Which move arrow (if any) is under the finger. */
    fun pickArrow(sx: Float, sy: Float, tolerancePx: Float): Char? {
        if (!gizmoEnabled || mode != Mode.PREPARE || gizmoMode != GizmoMode.MOVE) return null
        val obj = objects.firstOrNull { it.id == selectedId } ?: return null
        val c = center(obj).also { it[2] = 0.3f }
        val len = ringRadius(obj)
        var best: Char? = null; var bestD = tolerancePx
        for (axis in charArrayOf('X', 'Y')) {
            for (sgm in arrowSegments(axis, c, len)) {
                val a = project(floatArrayOf(sgm[0], sgm[1], sgm[2])) ?: continue
                val b = project(floatArrayOf(sgm[3], sgm[4], sgm[5])) ?: continue
                val d = distToSegment(sx, sy, a[0], a[1], b[0], b[1])
                if (d < bestD) { bestD = d; best = axis }
            }
        }
        return best
    }

    private fun distToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        val qx = ax + t * dx; val qy = ay + t * dy
        return kotlin.math.hypot((px - qx).toDouble(), (py - qy).toDouble()).toFloat()
    }

    fun selectedObject(): PlateObject? = objects.firstOrNull { it.id == selectedId }

    /**
     * Ray-casts the touch into the scene and returns the object hit plus the normal of the
     * triangle under the finger, in the mesh's own (pre-transform) frame.
     */
    fun pickFace(sx: Float, sy: Float): Pair<Long, FloatArray>? {
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, vp, 0)) return null
        val nx = 2f * sx / width - 1f
        val ny = 1f - 2f * sy / height
        val a = FloatArray(4); val b = FloatArray(4)
        Matrix.multiplyMV(a, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(b, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        for (i in 0..2) { a[i] /= a[3]; b[i] /= b[3] }
        var bestT = Float.MAX_VALUE
        var hit: Pair<Long, FloatArray>? = null
        for (obj in objects) {
            val mInv = FloatArray(16)
            if (!Matrix.invertM(mInv, 0, obj.transform(), 0)) continue
            val o = FloatArray(4); val f = FloatArray(4)
            Matrix.multiplyMV(o, 0, mInv, 0, floatArrayOf(a[0], a[1], a[2], 1f), 0)
            Matrix.multiplyMV(f, 0, mInv, 0, floatArrayOf(b[0], b[1], b[2], 1f), 0)
            val dx = f[0] - o[0]; val dy = f[1] - o[1]; val dz = f[2] - o[2]
            val t = obj.mesh.triangles
            var i = 0
            while (i < t.size) {
                // Moller-Trumbore
                val e1x = t[i + 3] - t[i]; val e1y = t[i + 4] - t[i + 1]; val e1z = t[i + 5] - t[i + 2]
                val e2x = t[i + 6] - t[i]; val e2y = t[i + 7] - t[i + 1]; val e2z = t[i + 8] - t[i + 2]
                val px = dy * e2z - dz * e2y; val py = dz * e2x - dx * e2z; val pz = dx * e2y - dy * e2x
                val det = e1x * px + e1y * py + e1z * pz
                if (kotlin.math.abs(det) > 1e-12f) {
                    val id = 1f / det
                    val sxx = o[0] - t[i]; val syy = o[1] - t[i + 1]; val szz = o[2] - t[i + 2]
                    val u = (sxx * px + syy * py + szz * pz) * id
                    if (u in 0f..1f) {
                        val qx = syy * e1z - szz * e1y; val qy = szz * e1x - sxx * e1z; val qz = sxx * e1y - syy * e1x
                        val v = (dx * qx + dy * qy + dz * qz) * id
                        if (v >= 0f && u + v <= 1f) {
                            val tt = (e2x * qx + e2y * qy + e2z * qz) * id
                            if (tt in 0f..bestT) {
                                bestT = tt
                                hit = obj.id to floatArrayOf(e1y * e2z - e1z * e2y, e1z * e2x - e1x * e2z, e1x * e2y - e1y * e2x)
                            }
                        }
                    }
                }
                i += 9
            }
        }
        return hit
    }

    /** Screen-space angle (degrees) of a touch around the selected object's projected centre. */
    fun screenAngle(sx: Float, sy: Float): Float {
        val obj = objects.firstOrNull { it.id == selectedId } ?: return 0f
        val c = project(center(obj)) ?: return 0f
        return Math.toDegrees(kotlin.math.atan2((sy - c[1]).toDouble(), (sx - c[0]).toDouble())).toFloat()
    }

    /**
     * +1 / -1: converts clockwise-on-screen finger motion into a rotation about the world axis,
     * depending on whether that axis points towards or away from the camera.
     */
    fun axisSign(axis: Char): Float {
        val obj = objects.firstOrNull { it.id == selectedId } ?: return 1f
        val c = center(obj)
        val v = when (axis) { 'X' -> eye[0] - c[0]; 'Y' -> eye[1] - c[1]; else -> eye[2] - c[2] }
        // screen y points down, so a clockwise (visually) screen angle increase is a negative rotation
        // about an axis pointing at the viewer
        return if (v > 0) -1f else 1f
    }

    fun isOutside(o: PlateObject): Boolean {
        val r = o.footprintRadius()
        // conservative check using the rotated bounding box corners
        val hx = o.sizeX / 2; val hy = o.sizeY / 2
        val a = Math.toRadians(o.rotZ.toDouble())
        val ca = kotlin.math.abs(cos(a)).toFloat(); val sa = kotlin.math.abs(sin(a)).toFloat()
        val ex = hx * ca + hy * sa
        val ey = hx * sa + hy * ca
        return r > 0 && (o.x - ex < 0 || o.y - ey < 0 || o.x + ex > bedW || o.y + ey > bedD)
    }

    // ------------------------------------------------------------------ toolpaths

    private fun uploadToolpaths(p: GcodeToolpaths) {
        GlUtil.deleteVbo(pathVbo)
        val hidden = hiddenFeatures
        val n = p.segmentCount
        val data = FloatArray(n * 14)
        val colors = Feature.values().map { f ->
            val c = f.color
            floatArrayOf(((c shr 16) and 0xff) / 255f, ((c shr 8) and 0xff) / 255f, (c and 0xff) / 255f,
                if (f in hidden) 0f else 1f)
        }
        val byTool = colorByFilament && pathFilamentColors.isNotEmpty()
        val toolColors = pathFilamentColors
        val travel = Feature.TRAVEL.ordinal
        var o = 0
        for (i in 0 until n) {
            val fc = colors[p.feature[i].toInt()]
            val c = if (byTool && p.feature[i].toInt() != travel && fc[3] != 0f) {
                val t = toolColors[p.tool[i].toInt().coerceIn(0, toolColors.size - 1)]
                floatArrayOf(t[0], t[1], t[2], 1f)
            } else fc
            val hide = c[3] == 0f // hidden feature → zero-length line, draws nothing
            for (v0 in 0..1) {
                val v = if (hide) 0 else v0
                data[o++] = p.seg[i * 6 + v * 3]; data[o++] = p.seg[i * 6 + v * 3 + 1]; data[o++] = p.seg[i * 6 + v * 3 + 2]
                data[o++] = c[0]; data[o++] = c[1]; data[o++] = c[2]; data[o++] = c[3]
            }
        }
        pathVbo = GlUtil.vbo(data)
        hiddenApplied = hidden
        colorModeApplied = colorKey()
    }

    private fun colorKey(): Any = colorByFilament to pathFilamentColors.map { it.toList() }

    private fun drawToolpaths() {
        if (pathsChanged) {
            paths = pendingPaths; pathsChanged = false
            GlUtil.deleteVbo(pathVbo); pathVbo = 0
            hiddenApplied = null
        }
        val p = paths ?: return
        if (pathVbo == 0 || hiddenApplied != hiddenFeatures || colorModeApplied != colorKey()) uploadToolpaths(p)
        val top = maxLayer.coerceIn(0, p.layerCount - 1)
        val bottom = minLayer.coerceIn(0, top)
        val first = p.layerStart[bottom]
        val curStart = p.layerStart[top]
        val layerEnd = p.layerStart[top + 1]
        val end = if (moveLimit >= 0) (curStart + moveLimit).coerceIn(curStart, layerEnd) else layerEnd

        GLES30.glUseProgram(lineProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProg, "uMvp"), 1, false, vp, 0)
        val tint = GLES30.glGetUniformLocation(lineProg, "uTint")
        GLES30.glLineWidth(2f)
        bindLineAttribs(pathVbo)
        // layers below the current one slightly darker, current layer full brightness
        GLES30.glUniform4f(tint, 0.75f, 0.75f, 0.75f, 1f)
        if (curStart > first) GLES30.glDrawArrays(GLES30.GL_LINES, first * 2, (curStart - first) * 2)
        GLES30.glUniform4f(tint, 1f, 1f, 1f, 1f)
        if (end > curStart) GLES30.glDrawArrays(GLES30.GL_LINES, curStart * 2, (end - curStart) * 2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        // nozzle marker at the end of the last shown move
        if (moveLimit >= 0) {
            val i = (end - 1).coerceAtLeast(curStart)
            if (i < p.segmentCount) drawNozzle(p.seg[i * 6 + 3], p.seg[i * 6 + 4], p.seg[i * 6 + 5])
        }
    }

    /** A small hotend cone with its tip at (x, y, z), drawn on top of everything. */
    private fun drawNozzle(x: Float, y: Float, z: Float) {
        val out = ArrayList<Float>()
        fun line(a: FloatArray, b: FloatArray, c: FloatArray) {
            out += a[0]; out += a[1]; out += a[2]; out += c[0]; out += c[1]; out += c[2]; out += c[3]
            out += b[0]; out += b[1]; out += b[2]; out += c[0]; out += c[1]; out += c[2]; out += c[3]
        }
        val tipCol = floatArrayOf(1f, 0.35f, 0.2f, 1f)
        val bodyCol = floatArrayOf(1f, 0.85f, 0.4f, 1f)
        val tip = floatArrayOf(x, y, z)
        val r = 2.2f; val h = 4f; val top = 10f; val n = 12
        val ring = (0 until n).map { k ->
            val a = (2 * Math.PI * k / n).toFloat()
            floatArrayOf(x + r * kotlin.math.cos(a), y + r * kotlin.math.sin(a), z + h)
        }
        for (k in 0 until n) {
            line(ring[k], ring[(k + 1) % n], bodyCol)
            if (k % 3 == 0) {
                line(tip, ring[k], tipCol)
                line(ring[k], floatArrayOf(ring[k][0], ring[k][1], z + top), bodyCol)
            }
        }
        for (k in 0 until n) {
            val a = ring[k]; val b = ring[(k + 1) % n]
            line(floatArrayOf(a[0], a[1], z + top), floatArrayOf(b[0], b[1], z + top), bodyCol)
        }
        drawGizmoLines(out.toFloatArray(), 3f)
    }

    // ------------------------------------------------------------------ picking

    /** Returns the point on the bed plane (z = 0) under a screen coordinate. */
    fun screenToBed(sx: Float, sy: Float): FloatArray? {
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, vp, 0)) return null
        val nx = 2f * sx / width - 1f
        val ny = 1f - 2f * sy / height
        val near = floatArrayOf(nx, ny, -1f, 1f)
        val far = floatArrayOf(nx, ny, 1f, 1f)
        val a = FloatArray(4); val b = FloatArray(4)
        Matrix.multiplyMV(a, 0, inv, 0, near, 0)
        Matrix.multiplyMV(b, 0, inv, 0, far, 0)
        for (i in 0..2) { a[i] /= a[3]; b[i] /= b[3] }
        val dz = b[2] - a[2]
        if (kotlin.math.abs(dz) < 1e-6f) return null
        val t = -a[2] / dz
        if (t < 0) return null
        return floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
    }

    /** Picks the object whose footprint contains the bed point under the finger. */
    fun pick(sx: Float, sy: Float): PlateObject? {
        val p = screenToBed(sx, sy) ?: return null
        return objects.filter {
            val dx = p[0] - it.x; val dy = p[1] - it.y
            dx * dx + dy * dy <= it.footprintRadius() * it.footprintRadius()
        }.minByOrNull { (p[0] - it.x) * (p[0] - it.x) + (p[1] - it.y) * (p[1] - it.y) }
    }
}
