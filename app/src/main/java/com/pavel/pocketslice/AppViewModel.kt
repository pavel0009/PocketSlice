package com.pavel.pocketslice

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pavel.pocketslice.model.ModelLoader
import com.pavel.pocketslice.model.PlateObject
import com.pavel.pocketslice.printer.BambuFtps
import com.pavel.pocketslice.printer.ConnType
import com.pavel.pocketslice.printer.HostClient
import com.pavel.pocketslice.printer.HostStatus
import com.pavel.pocketslice.printer.PrinterStore
import com.pavel.pocketslice.printer.SavedPrinter
import com.pavel.pocketslice.profiles.PrinterVendor
import com.pavel.pocketslice.printer.BambuMqtt
import com.pavel.pocketslice.printer.DiscoveredPrinter
import com.pavel.pocketslice.printer.PrinterStatus
import com.pavel.pocketslice.printer.PrinterTrust
import com.pavel.pocketslice.printer.discoverPrinters
import com.pavel.pocketslice.profiles.MachinePreset
import com.pavel.pocketslice.profiles.PresetRef
import com.pavel.pocketslice.profiles.ProfileRepository
import com.pavel.pocketslice.profiles.QuickSettings
import com.pavel.pocketslice.slicer.NativeSlicer
import com.pavel.pocketslice.slicer.SliceEngine
import com.pavel.pocketslice.slicer.SliceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

enum class Tab { HOME, PREPARE, PREVIEW, DEVICE }

data class RecentFile(val name: String, val uri: String)

sealed interface SliceState {
    data object Idle : SliceState
    data class Running(val percent: Int, val message: String) : SliceState
    data class Done(val result: SliceResult) : SliceState
    data class Failed(val message: String) : SliceState
}

data class PrinterConfig(val ip: String = "", val serial: String = "", val accessCode: String = "", val name: String = "")

data class UploadState(val active: Boolean = false, val sent: Long = 0, val total: Long = 0, val message: String = "")

/** Build plates the A1 / A1 mini accept, as Bambu Studio names them (config key curr_bed_type). */
enum class BedType(val config: String, val label: String, val mqtt: String) {
    TEXTURED_PEI("Textured PEI Plate", "Textured PEI", "textured_plate"),
    SMOOTH_PEI("High Temp Plate", "Smooth PEI / High Temp", "hot_plate"),
    COOL("Cool Plate", "Cool Plate", "cool_plate"),
    ENGINEERING("Engineering Plate", "Engineering Plate", "eng_plate"),
    SUPERTACK("Supertack Plate", "Cool Plate SuperTack", "supertack_plate"),
}

data class PrintOptions(
    val bedLeveling: Boolean = true,
    val flowCalibration: Boolean = false,
    val timelapse: Boolean = false,
    val amsSlot: Int? = 0,                  // AMS lite slot 1 by default; null = external spool
    val bedType: BedType = BedType.TEXTURED_PEI,
    val sendOnly: Boolean = false,          // upload only; start the job on the printer's screen
)

data class UiState(
    val tab: Tab = Tab.HOME,
    val machines: List<MachinePreset> = emptyList(),
    val machine: MachinePreset? = null,
    val process: PresetRef? = null,
    val filament: PresetRef? = null,
    val filamentColor: String = "#00AE42",
    val quick: QuickSettings = QuickSettings(),
    val objects: List<PlateObject> = emptyList(),
    val selectedId: Long? = null,           // primary selection (gizmos, fields)
    val selection: Set<Long> = emptySet(),  // every selected object, including selectedId
    val multiSelect: Boolean = false,       // tap adds/removes objects instead of replacing
    val slice: SliceState = SliceState.Idle,
    val engineAvailable: Boolean = false,
    val printer: PrinterConfig = PrinterConfig(),
    val status: PrinterStatus = PrinterStatus(),
    val discovered: List<DiscoveredPrinter> = emptyList(),
    val upload: UploadState = UploadState(),
    val printOptions: PrintOptions = PrintOptions(),
    val message: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val arrangeOptions: com.pavel.pocketslice.model.Arranger.Options = com.pavel.pocketslice.model.Arranger.Options(),
    val vendors: List<PrinterVendor> = emptyList(),
    val printers: List<SavedPrinter> = emptyList(),
    val activePrinterId: String? = null,
    val recent: List<RecentFile> = emptyList(),
    val hostStatus: HostStatus? = null,
) {
    val activePrinter: SavedPrinter? get() = printers.firstOrNull { it.id == activePrinterId }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("pocketslice", Context.MODE_PRIVATE)
    val profiles = ProfileRepository(app)
    private val engine = SliceEngine(app, profiles)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var nextId = 1L
    private var sliceJob: Job? = null
    private var mqtt: BambuMqtt? = null
    private var discoveryJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val machines = profiles.machines
            val savedMachine = prefs.getString("machine", null)
            val m = machines.firstOrNull { it.name == savedMachine }
                ?: machines.firstOrNull { it.name == "Bambu Lab A1 0.4 nozzle" } ?: machines.first()
            val printer = PrinterConfig(
                prefs.getString("ip", "")!!, prefs.getString("serial", "")!!,
                prefs.getString("code", "")!!, prefs.getString("pname", "")!!,
            )
            val savedBed = BedType.entries.firstOrNull { it.name == prefs.getString("bed", null) } ?: BedType.TEXTURED_PEI
            val savedSlot = prefs.getInt("slot", 0).let { if (it < 0) null else it }
            // Saved printers (Home). Migrate the single printer from older versions.
            var printers = PrinterStore.load(prefs)
            var activeId = PrinterStore.activeId(prefs)
            if (printers.isEmpty() && printer.ip.isNotBlank()) {
                val p = SavedPrinter(name = printer.name.ifEmpty { m.model }, machine = m.name, vendor = m.vendor,
                    model = m.model, conn = ConnType.BAMBU_LAN, host = printer.ip, serial = printer.serial,
                    accessCode = printer.accessCode)
                printers = listOf(p); activeId = p.id
                PrinterStore.save(prefs, printers, activeId)
            }
            val active = printers.firstOrNull { it.id == activeId } ?: printers.firstOrNull()
            val startMachine = active?.let { profiles.machine(it.machine) } ?: m
            val printerCfg = active?.let { a ->
                if (a.conn == ConnType.BAMBU_LAN) PrinterConfig(a.host, a.serial, a.accessCode, a.name) else PrinterConfig()
            } ?: printer
            _ui.update {
                it.copy(vendors = profiles.vendors, printers = printers, activePrinterId = active?.id, recent = loadRecent(),
                    engineAvailable = NativeSlicer.isAvailable, printer = printerCfg,
                    printOptions = it.printOptions.copy(bedType = savedBed, amsSlot = savedSlot,
                        sendOnly = prefs.getBoolean("send_only", false)),
                    arrangeOptions = com.pavel.pocketslice.model.Arranger.Options(
                        prefs.getFloat("arrange_spacing", 6f), prefs.getBoolean("arrange_rotate", true)))
            }
            selectMachine(startMachine)
        }
    }

    fun setTab(t: Tab) = _ui.update { it.copy(tab = t) }
    fun clearMessage() = _ui.update { it.copy(message = null) }
    private fun toast(m: String) = _ui.update { it.copy(message = m) }

    // ------------------------------------------------------------------ presets

    fun selectMachine(m: MachinePreset) {
        prefs.edit().putString("machine", m.name).apply()
        // Changing the nozzle of the active printer's model updates that printer too.
        _ui.value.activePrinter?.takeIf { it.model == m.model && it.machine != m.name }?.let { a ->
            storePrinters(_ui.value.printers.map { if (it.id == a.id) a.copy(machine = m.name) else it }, a.id)
        }
        val process = m.processes.firstOrNull { it.name == m.defaultProcess } ?: m.processes.firstOrNull()
        val filament = m.filaments.firstOrNull { it.name == m.defaultFilament } ?: m.filaments.firstOrNull()
        _ui.update { s ->
            s.copy(machine = m, machines = profiles.modelOf(m)?.machines ?: listOf(m), process = process, filament = filament, quick = QuickSettings(), slice = SliceState.Idle,
                objects = s.objects.map { it.copy(x = it.x.coerceAtMost(m.bedWidth), y = it.y.coerceAtMost(m.bedDepth)) })
        }
    }

    fun selectProcess(p: PresetRef) = _ui.update { it.copy(process = p, quick = QuickSettings(), slice = SliceState.Idle) }
    fun selectFilament(f: PresetRef) = _ui.update {
        it.copy(filament = f, slice = SliceState.Idle, filamentColor = f.color.ifEmpty { it.filamentColor })
    }
    fun setFilamentColor(c: String) = _ui.update { it.copy(filamentColor = c) }
    fun updateQuick(q: QuickSettings) = _ui.update { it.copy(quick = q, slice = SliceState.Idle) }

    /** Value shown in the quick panel: user override, else the preset's own value. */
    fun presetValue(key: String): String? {
        val p = _ui.value.process ?: return null
        return profiles.valueOf(p, key)
    }

    // ------------------------------------------------------------------ plate

    fun importUris(uris: List<Uri>) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    uris.flatMap { uri ->
                        val name = displayName(ctx, uri) ?: "model.stl"
                        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        ModelLoader.load(name, bytes)
                    }
                }
                val m = _ui.value.machine ?: return@launch
                checkpoint()
                val added = loaded.map {
                    PlateObject(nextId++, it.name, it.mesh.centeredAroundOrigin(), m.bedWidth / 2, m.bedDepth / 2)
                }
                _ui.update { it.copy(objects = it.objects + added, selectedId = added.lastOrNull()?.id,
                    selection = setOfNotNull(added.lastOrNull()?.id), slice = SliceState.Idle,
                    tab = Tab.PREPARE) }
                uris.forEach { rememberRecent(ctx, it) }
                added.firstOrNull { maxOf(it.sizeX, it.sizeY) < 1f }?.let {
                    toast("${it.name} is smaller than 1 mm - the file may use other units. Use Scale to resize it.")
                } ?: added.firstOrNull { it.sizeX > m.bedWidth * 3 || it.sizeY > m.bedDepth * 3 }?.let {
                    toast("${it.name} is much bigger than the plate - the file may use other units. Use Scale to resize it.")
                }
                arrangeInternal()
            } catch (e: Exception) {
                toast("Import failed: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------------ selection

    /** Tap: in multi-select mode toggles the object, otherwise selects just it (null clears). */
    fun select(id: Long?) = _ui.update { s ->
        when {
            s.multiSelect && id != null -> {
                val sel = if (id in s.selection) s.selection - id else s.selection + id
                s.copy(selection = sel, selectedId = if (id in sel) id else sel.lastOrNull())
            }
            s.multiSelect -> s   // tapping empty plate keeps a multi-selection
            else -> s.copy(selectedId = id, selection = setOfNotNull(id))
        }
    }

    /** Make sure an object is selected (long-press drag, lay-flat tap) without toggling it off. */
    fun ensureSelected(id: Long) = _ui.update { s ->
        if (id in s.selection) s.copy(selectedId = id)
        else if (s.multiSelect) s.copy(selection = s.selection + id, selectedId = id)
        else s.copy(selection = setOf(id), selectedId = id)
    }

    fun setMultiSelect(on: Boolean) = _ui.update {
        it.copy(multiSelect = on, selection = if (on) it.selection else setOfNotNull(it.selectedId))
    }
    fun selectAll() = _ui.update { s ->
        s.copy(multiSelect = true, selection = s.objects.map { it.id }.toSet(), selectedId = s.selectedId ?: s.objects.firstOrNull()?.id)
    }
    fun selectNone() = _ui.update { it.copy(selection = emptySet(), selectedId = null) }

    /** All selected object ids (falls back to the primary). */
    private fun selIds(s: UiState = _ui.value): Set<Long> =
        (s.selection + setOfNotNull(s.selectedId)).filter { id -> s.objects.any { it.id == id } }.toSet()

    private fun mutateAll(ids: Set<Long>, f: (PlateObject) -> PlateObject) = _ui.update { s ->
        s.copy(objects = s.objects.map { if (it.id in ids) f(it) else it }, slice = SliceState.Idle)
    }

    /** Dragging one selected object drags the whole selection with it. */
    fun moveObject(id: Long, x: Float, y: Float) {
        val s = _ui.value
        val o = s.objects.firstOrNull { it.id == id } ?: return
        val ids = selIds(s)
        if (id in ids && ids.size > 1) {
            val dx = x - o.x; val dy = y - o.y
            mutateAll(ids) { it.copy(x = it.x + dx, y = it.y + dy) }
        } else mutate(id) { it.copy(x = x, y = y) }
    }
    fun rotateSelected(deg: Float) = rotateSelected('Z', deg)

    /** Z spins the object on the plate; X / Y tip it over (baked into the mesh, then dropped onto the bed). */
    fun rotateSelected(axis: Char, deg: Float) {
        val ids = selIds()
        if (ids.isEmpty()) return
        checkpoint()
        if (axis.uppercaseChar() == 'Z') mutateAll(ids) { it.copy(rotZ = ((it.rotZ + deg) % 360f + 360f) % 360f) }
        else mutateAll(ids) {
            // The mesh lives in the object's frame (before its Z spin), so express the world X/Y axis there.
            val a = Math.toRadians(it.rotZ.toDouble())
            val c = kotlin.math.cos(a).toFloat(); val sn = kotlin.math.sin(a).toFloat()
            val (lx, ly) = if (axis.uppercaseChar() == 'X') c to -sn else sn to c
            it.copy(mesh = it.mesh.rotatedAround(lx, ly, 0f, deg))
        }
    }

    /** "Lay on face": rotate the object so the tapped face (normal in the mesh's own frame) sits on the plate. */
    fun layFlat(id: Long, normal: FloatArray) = checkpoint().let { mutate(id) { it.copy(mesh = it.mesh.layOn(normal[0], normal[1], normal[2])) } }

    /** Put the object on its largest flat face. */
    fun autoLayFlatSelected() {
        val ids = selIds()
        if (ids.isEmpty()) return
        checkpoint()
        viewModelScope.launch(Dispatchers.Default) {
            for (id in ids) {
                val obj = _ui.value.objects.firstOrNull { it.id == id } ?: continue
                val n = obj.mesh.bestFlatNormal()
                val m = obj.mesh.layOn(n[0], n[1], n[2])
                mutate(id) { it.copy(mesh = m) }
            }
        }
    }

    fun setSelectedRotationZ(deg: Float) = _ui.value.selectedId?.let { id -> checkpoint(); mutate(id) { it.copy(rotZ = ((deg % 360f) + 360f) % 360f) } }

    fun setSelectedPosition(x: Float?, y: Float?) = _ui.value.selectedId?.let { id ->
        checkpoint("pos$id")
        mutate(id) { it.copy(x = x ?: it.x, y = y ?: it.y) }
    }

    fun centerSelected() {
        val m = _ui.value.machine ?: return
        setSelectedPosition(m.bedWidth / 2, m.bedDepth / 2)
    }
    fun scaleSelected(s: Float) {
        val ids = selIds()
        if (ids.isEmpty()) return
        checkpoint("scale" + ids.sorted().joinToString())
        mutateAll(ids) { it.copy(scale = s.coerceIn(0.01f, 100f)) }
    }

    fun deleteSelected() {
        val ids = selIds()
        if (ids.isEmpty()) return
        checkpoint()
        _ui.update { s -> s.copy(objects = s.objects.filter { it.id !in ids }, selectedId = null, selection = emptySet(), slice = SliceState.Idle) }
    }
    fun clearPlate() { checkpoint(); _ui.update { it.copy(objects = emptyList(), selectedId = null, selection = emptySet(), slice = SliceState.Idle) } }

    fun duplicateSelected() {
        val s = _ui.value
        val ids = selIds(s)
        val originals = s.objects.filter { it.id in ids }
        if (originals.isEmpty()) return
        checkpoint()
        val copies = originals.map { o -> o.copy(id = nextId++, x = o.x + o.sizeX + 5f) }
        _ui.update { it.copy(objects = it.objects + copies, selectedId = copies.last().id,
            selection = copies.map { c -> c.id }.toSet(), slice = SliceState.Idle) }
        arrangeInternal()
    }

    private fun mutate(id: Long, f: (PlateObject) -> PlateObject) = _ui.update { s ->
        s.copy(objects = s.objects.map { if (it.id == id) f(it) else it }, slice = SliceState.Idle)
    }

    // ------------------------------------------------------------------ undo / redo

    private data class Snapshot(val objects: List<PlateObject>, val selectedId: Long?, val selection: Set<Long> = emptySet())
    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var lastKey: String? = null
    private var lastKeyTime = 0L

    /**
     * Remember the plate before a change. Rapid repeats of the same kind of edit (typing a
     * number, nudging) are merged into one undo step.
     */
    private fun checkpoint(key: String? = null) {
        val now = System.currentTimeMillis()
        if (key != null && key == lastKey && now - lastKeyTime < 1500) { lastKeyTime = now; return }
        lastKey = key; lastKeyTime = now
        val s = _ui.value
        undoStack.addLast(Snapshot(s.objects, s.selectedId, s.selection))
        while (undoStack.size > 60) undoStack.removeFirst()
        redoStack.clear()
        _ui.update { it.copy(canUndo = true, canRedo = false) }
    }

    /** Called when a drag on the plate starts (move gizmo, long-press drag, rotation ring). */
    fun beginDrag() = checkpoint()

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        val s = _ui.value
        redoStack.addLast(Snapshot(s.objects, s.selectedId, s.selection))
        lastKey = null
        restore(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        val s = _ui.value
        undoStack.addLast(Snapshot(s.objects, s.selectedId, s.selection))
        lastKey = null
        restore(next)
    }

    private fun restore(snap: Snapshot) = _ui.update {
        it.copy(objects = snap.objects, selectedId = snap.selectedId?.takeIf { id -> snap.objects.any { o -> o.id == id } },
            selection = snap.selection.filter { id -> snap.objects.any { o -> o.id == id } }.toSet(),
            slice = SliceState.Idle, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty())
    }

    fun setArrangeOptions(o: com.pavel.pocketslice.model.Arranger.Options) {
        prefs.edit().putFloat("arrange_spacing", o.spacing).putBoolean("arrange_rotate", o.allowRotation).apply()
        _ui.update { it.copy(arrangeOptions = o) }
    }

    /** Auto-arrange the plate (undoable). */
    fun arrange() { checkpoint(); arrangeInternal(report = true) }

    private fun arrangeInternal(report: Boolean = false) {
        val s = _ui.value
        val m = s.machine ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val r = com.pavel.pocketslice.model.Arranger.arrange(s.objects, m.bedWidth, m.bedDepth, s.arrangeOptions)
            val byId = r.placed.associateBy { it.id }
            _ui.update { st -> st.copy(objects = st.objects.map { byId[it.id] ?: it }, slice = SliceState.Idle) }
            if (r.notFitting > 0) toast("${r.notFitting} object(s) don't fit on the plate - scale them down or remove some")
            else if (report) toast("Arranged ${r.placed.size} object(s)")
        }
    }

    private fun PlateObject.footprintBox(): Pair<Float, Float> {
        val a = Math.toRadians(rotZ.toDouble())
        val c = kotlin.math.abs(kotlin.math.cos(a)).toFloat(); val sn = kotlin.math.abs(kotlin.math.sin(a)).toFloat()
        return (sizeX * c + sizeY * sn) to (sizeX * sn + sizeY * c)
    }

    // ------------------------------------------------------------------ slicing

    fun slice() {
        val s = _ui.value
        val machine = s.machine ?: return
        val process = s.process ?: return
        val filament = s.filament ?: return
        if (s.objects.isEmpty()) { toast("Add a model first"); return }
        if (!NativeSlicer.isAvailable) {
            _ui.update { it.copy(slice = SliceState.Failed(
                "This build has no slicing engine. Build libslic3r for Android (see native/README.md), " +
                    "or open an already sliced .gcode.3mf on the Device tab.")) }
            return
        }
        sliceJob?.cancel()
        sliceJob = viewModelScope.launch {
            _ui.update { it.copy(slice = SliceState.Running(0, "Starting")) }
            try {
                val name = s.objects.first().name + if (s.objects.size > 1) "_+${s.objects.size - 1}" else ""
                val extra = mapOf<String, Any>("curr_bed_type" to s.printOptions.bedType.config)
                val r = engine.slice(s.objects, machine, process, filament, s.quick, s.filamentColor, name, extra) { pct, msg ->
                    _ui.update { it.copy(slice = SliceState.Running(if (pct >= 0) pct else (it.slice as? SliceState.Running)?.percent ?: 0, msg)) }
                }
                _ui.update { it.copy(slice = SliceState.Done(r), tab = Tab.PREVIEW) }
            } catch (e: Exception) {
                _ui.update { it.copy(slice = SliceState.Failed(e.message ?: e.toString())) }
            }
        }
    }

    fun dismissSliceError() = _ui.update { it.copy(slice = SliceState.Idle) }

    fun cancelSlice() { engine.cancel(); sliceJob?.cancel(); _ui.update { it.copy(slice = SliceState.Idle) } }

    // ------------------------------------------------------------------ printer

    fun savePrinter(c: PrinterConfig) {
        prefs.edit().putString("ip", c.ip.trim()).putString("serial", c.serial.trim())
            .putString("code", c.accessCode.trim()).putString("pname", c.name).apply()
        _ui.update { it.copy(printer = c) }
        // Keep the active saved printer in step with the Device-tab form.
        val s = _ui.value
        val a = s.activePrinter
        val m = s.machine ?: return
        val updated = if (a != null && a.conn == ConnType.BAMBU_LAN)
            a.copy(host = c.ip.trim(), serial = c.serial.trim(), accessCode = c.accessCode.trim(), name = c.name.ifBlank { a.name })
        else if (a == null) SavedPrinter(name = c.name.ifBlank { m.model }, machine = m.name, vendor = m.vendor, model = m.model,
            conn = ConnType.BAMBU_LAN, host = c.ip.trim(), serial = c.serial.trim(), accessCode = c.accessCode.trim())
        else return
        storePrinters(s.printers.filter { it.id != updated.id } + updated, updated.id)
    }

    // ------------------------------------------------------------------ saved printers (Home)

    private fun storePrinters(list: List<SavedPrinter>, activeId: String?) {
        PrinterStore.save(prefs, list, activeId)
        _ui.update { it.copy(printers = list, activePrinterId = activeId) }
    }

    fun selectPrinter(id: String) {
        val s = _ui.value
        val p = s.printers.firstOrNull { it.id == id } ?: return
        if (id != s.activePrinterId) disconnect()
        storePrinters(s.printers, id)
        _ui.update {
            it.copy(hostStatus = null, upload = UploadState(),
                printer = if (p.conn == ConnType.BAMBU_LAN) PrinterConfig(p.host, p.serial, p.accessCode, p.name) else PrinterConfig())
        }
        profiles.machine(p.machine)?.let { if (it != _ui.value.machine) selectMachine(it) }
    }

    /** Add a new printer or update an existing one (matched by id), and make it active. */
    fun upsertPrinter(p: SavedPrinter) {
        val list = _ui.value.printers.let { l -> if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p }
        storePrinters(list, p.id)
        _ui.update { it.copy(activePrinterId = null) }   // force selectPrinter to reconnect
        selectPrinter(p.id)
    }

    fun deletePrinter(id: String) {
        val s = _ui.value
        val list = s.printers.filter { it.id != id }
        if (s.activePrinterId == id) disconnect()
        val newActive = if (s.activePrinterId == id) list.firstOrNull()?.id else s.activePrinterId
        storePrinters(list, newActive)
        newActive?.let { selectPrinter(it) }
    }

    /** Checks the connection details from the Add-printer form. Result: (ok, message). */
    fun testPrinter(p: SavedPrinter, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    when (p.conn) {
                        ConnType.BAMBU_LAN -> {
                            val ftp = BambuFtps(p.host.trim(), p.accessCode.trim(), PrinterTrust(getApplication(), p.serial.trim()))
                            try { ftp.connect() } finally { ftp.close() }
                            true to "Connected to the printer's storage"
                        }
                        ConnType.FILE_ONLY -> true to "No connection needed"
                        else -> true to HostClient.of(p).test()
                    }
                } catch (e: Exception) {
                    false to (e.message ?: e.toString())
                }
            }
            onResult(r.first, r.second)
        }
    }

    /** One status poll for Klipper / OctoPrint / PrusaLink printers (the Device tab calls this every few seconds). */
    suspend fun pollHost() {
        val p = _ui.value.activePrinter ?: return
        if (p.conn == ConnType.BAMBU_LAN || p.conn == ConnType.FILE_ONLY) return
        val st = withContext(Dispatchers.IO) {
            try { HostClient.of(p).status() } catch (e: Exception) { HostStatus(state = "offline", error = e.message) }
        }
        if (_ui.value.activePrinterId == p.id) _ui.update { it.copy(hostStatus = st) }
    }

    fun hostCommand(cmd: String) {
        val p = _ui.value.activePrinter ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val c = HostClient.of(p)
                when (cmd) { "pause" -> c.pause(); "resume" -> c.resume(); "cancel" -> c.cancel() }
                pollHost()
            } catch (e: Exception) { toast("${cmd.replaceFirstChar { it.uppercase() }} failed: ${e.message}") }
        }
    }

    private fun sendToHost(p: SavedPrinter, f: File) {
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(upload = UploadState(true, 0, f.length(), "Connecting")) }
            try {
                HostClient.of(p).upload(f, f.name, true) { sent, total ->
                    _ui.update { it.copy(upload = UploadState(true, sent, total, "Uploading")) }
                }
                _ui.update { it.copy(upload = UploadState(false, f.length(), f.length(), "Print started on ${p.name}"), tab = Tab.DEVICE) }
                pollHost()
            } catch (e: Exception) {
                _ui.update { it.copy(upload = UploadState(false, message = "Failed: ${e.message}")) }
            }
        }
    }

    // ------------------------------------------------------------------ recent files

    private fun loadRecent(): List<RecentFile> = runCatching {
        val a = org.json.JSONArray(prefs.getString("recent", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> RecentFile(o.getString("name"), o.getString("uri")) } }
    }.getOrDefault(emptyList())

    private fun rememberRecent(ctx: Context, uri: Uri) {
        if (uri.scheme != "content") return
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { return }   // not persistable (e.g. shared once) – don't list it
        val name = displayName(ctx, uri) ?: return
        val list = (listOf(RecentFile(name, uri.toString())) + _ui.value.recent.filter { it.uri != uri.toString() }).take(12)
        saveRecent(list)
    }

    private fun saveRecent(list: List<RecentFile>) {
        val a = org.json.JSONArray()
        list.forEach { a.put(org.json.JSONObject().put("name", it.name).put("uri", it.uri)) }
        prefs.edit().putString("recent", a.toString()).apply()
        _ui.update { it.copy(recent = list) }
    }

    fun openRecent(r: RecentFile) = importUris(listOf(Uri.parse(r.uri)))
    fun removeRecent(r: RecentFile) = saveRecent(_ui.value.recent.filter { it != r })

    fun startDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            try {
                discoverPrinters(getApplication()).collect { p ->
                    _ui.update { s -> s.copy(discovered = (s.discovered.filter { it.serial != p.serial } + p)) }
                }
            } catch (e: Exception) {
                toast("Discovery failed: ${e.message}")
            }
        }
    }

    fun stopDiscovery() { discoveryJob?.cancel(); discoveryJob = null }

    private fun trust(c: PrinterConfig) = PrinterTrust(getApplication(), c.serial)

    fun connect() {
        val c = _ui.value.printer
        if (c.ip.isBlank() || c.serial.isBlank() || c.accessCode.isBlank()) { toast("Enter IP, serial and access code"); return }
        disconnect()
        viewModelScope.launch(Dispatchers.IO) {
            val client = BambuMqtt(c.ip, c.serial, c.accessCode, trust(c),
                onStatus = { st -> onPrinterStatus(st) },
                onError = { toast(it) })
            try {
                client.connect()
                mqtt = client
                syncPending = true   // fill the filament slots on first status
            } catch (e: Exception) {
                toast("Connect failed: ${e.message}. Is LAN-only + Developer Mode on?")
            }
        }
    }

    fun disconnect() {
        mqtt?.let { m -> viewModelScope.launch(Dispatchers.IO) { m.disconnect() } }
        mqtt = null
        _ui.update { it.copy(status = PrinterStatus()) }
    }

    fun forgetCertificate() { trust(_ui.value.printer).forget(); toast("Printer certificate forgotten") }

    fun setPrintOptions(o: PrintOptions) {
        prefs.edit().putBoolean("send_only", o.sendOnly).apply()
        _ui.update { it.copy(printOptions = o) }
    }

    fun setBedType(b: BedType) {
        prefs.edit().putString("bed", b.name).apply()
        _ui.update { it.copy(printOptions = it.printOptions.copy(bedType = b), slice = SliceState.Idle) }
    }

    /**
     * Pick the AMS lite slot (or external spool = null) to print with. Like Bambu Studio's
     * filament sync: the colour comes from the printer and the filament preset is matched by
     * the spool's Bambu filament id (e.g. GFA00 = PLA Basic), falling back to its type.
     */
    fun selectAmsSlot(slot: Int?) {
        prefs.edit().putInt("slot", slot ?: -1).apply()
        _ui.update { it.copy(printOptions = it.printOptions.copy(amsSlot = slot), slice = SliceState.Idle) }
        viewModelScope.launch(Dispatchers.Default) { applyTray(slot) }
    }

    private fun applyTray(slot: Int?) {
        val s = _ui.value
        val tray = if (slot == null) s.status.externalSpool else s.status.ams.firstOrNull { it.slot == slot }
        if (tray == null || tray.type.isEmpty()) return
        val candidates = s.machine?.filaments.orEmpty()
        val match = candidates.firstOrNull { tray.infoIdx.isNotEmpty() && profiles.valueOf(it, "filament_id") == tray.infoIdx }
            ?: candidates.firstOrNull { it.name.startsWith("Bambu ${tray.type} Basic @") }
            ?: candidates.firstOrNull { it.name.startsWith("Bambu ${tray.type} @") }
            ?: candidates.firstOrNull { it.name.startsWith("Generic ${tray.type} @") }
            ?: candidates.firstOrNull { it.name.startsWith("Generic ${tray.type}") }
        val color = tray.color.take(6).takeIf { it.length == 6 }?.let { "#$it" }
        _ui.update {
            it.copy(filament = match ?: it.filament, filamentColor = color ?: it.filamentColor, slice = SliceState.Idle)
        }
    }

    private var syncPending = false

    /** Read the AMS lite / external spool from the printer (Bambu Studio's "Sync" button). */
    fun syncFromPrinter() {
        val m = mqtt
        if (m == null) { toast("Connect the printer on the Device tab first"); return }
        syncPending = true
        m.requestFullStatus()
    }

    private fun onPrinterStatus(st: PrinterStatus) {
        _ui.update { it.copy(status = st) }
        if (syncPending && (st.ams.isNotEmpty() || st.externalSpool != null)) {
            syncPending = false
            val slot = _ui.value.printOptions.amsSlot
            applyTray(if (slot != null && st.ams.none { it.slot == slot }) st.ams.firstOrNull()?.slot else slot)
            toast("Synced ${st.ams.size} AMS slot(s) from the printer")
        }
    }

    /** Upload the current sliced plate (or an external .gcode.3mf) and start printing. */
    fun sendToPrinter(file: File? = null, startPrint: Boolean = true) {
        val s = _ui.value
        val f = file ?: (s.slice as? SliceState.Done)?.result?.threeMf ?: run { toast("Slice the plate first"); return }
        val active = s.activePrinter
        when (active?.conn) {
            ConnType.FILE_ONLY -> { toast("${active.name} has no network connection - use Export in Preview"); return }
            ConnType.MOONRAKER, ConnType.OCTOPRINT, ConnType.PRUSALINK -> {
                if (f.name.endsWith(".3mf")) { toast("${active.name} needs plain G-code - slice with its own profile"); return }
                sendToHost(active, f); return
            }
            else -> {}
        }
        if (!f.name.endsWith(".3mf")) { toast("Bambu printers need a .gcode.3mf - slice with a Bambu Lab profile"); return }
        val c = s.printer
        if (c.ip.isBlank() || c.accessCode.isBlank()) { toast("Set up the printer on the Device tab"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val remote = f.name
            _ui.update { it.copy(upload = UploadState(true, 0, f.length(), "Connecting")) }
            val ftp = BambuFtps(c.ip, c.accessCode, trust(c))
            try {
                ftp.connect()
                ftp.upload(f, remote) { sent, total ->
                    _ui.update { it.copy(upload = UploadState(true, sent, total, "Uploading")) }
                }
                ftp.close()
                val o = s.printOptions
                val onScreen = "Uploaded \u2713  Start it on the printer: Print files \u2192 $remote"
                val msg = if (!startPrint || o.sendOnly) {
                    onScreen
                } else {
                    _ui.update { it.copy(upload = UploadState(true, f.length(), f.length(), "Starting print")) }
                    var m = mqtt
                    if (m == null || !m.isConnected) {
                        connect()
                        for (i in 0 until 20) { kotlinx.coroutines.delay(250); m = mqtt; if (m?.isConnected == true) break }
                    }
                    val refused = m?.startPrintAwait(remote, remote.removeSuffix(".gcode.3mf"), o.bedLeveling,
                        o.flowCalibration, o.timelapse, o.amsSlot, o.bedType.mqtt) ?: "not connected to the printer"
                    if (refused == null) "Print started"
                    else "$onScreen\n(Remote start was refused: $refused \u2014 enable LAN-only + Developer Mode to start from the phone.)"
                }
                _ui.update { it.copy(upload = UploadState(false, f.length(), f.length(), msg), tab = Tab.DEVICE) }
            } catch (e: Exception) {
                ftp.close()
                _ui.update { it.copy(upload = UploadState(false, message = "Failed: ${e.message}")) }
            }
        }
    }

    /** Send a .gcode.3mf picked from storage (e.g. exported from Bambu Studio on the PC). */
    fun sendExternal(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val name = (displayName(ctx, uri) ?: "print.gcode.3mf").replace(' ', '_')
            val bambu = _ui.value.activePrinter?.conn.let { it == null || it == ConnType.BAMBU_LAN }
            if (bambu && !name.endsWith(".3mf")) { toast("Pick a sliced .gcode.3mf file"); return@launch }
            if (!bambu && !(name.endsWith(".gcode") || name.endsWith(".bgcode"))) { toast("Pick a .gcode file"); return@launch }
            val f = File(ctx.cacheDir, name)
            ctx.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
            sendToPrinter(f)
        }
    }

    fun pause() = mqtt?.pause()
    fun resume() = mqtt?.resume()
    fun stop() = mqtt?.stop()
    fun setSpeed(level: Int) = mqtt?.setSpeed(level)
    fun setNozzle(t: Int) = mqtt?.setNozzleTarget(t)
    fun setBed(t: Int) = mqtt?.setBedTarget(t)
    fun home() = mqtt?.home()
    fun refreshStatus() = mqtt?.requestFullStatus()

    fun cameraTrust(): PrinterTrust? = _ui.value.printer.takeIf { it.serial.isNotBlank() }?.let { trust(it) }

    override fun onCleared() {
        mqtt?.disconnect()
        super.onCleared()
    }

    private fun displayName(ctx: Context, uri: Uri): String? =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
}
