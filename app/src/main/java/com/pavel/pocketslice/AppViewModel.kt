package com.pavel.pocketslice

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pavel.pocketslice.billing.ProManager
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

enum class Tab { HOME, PREPARE, PREVIEW, DEVICE }

/** A model opened before. [source] = "" for files from the phone, or the site it was downloaded from (e.g. "MakerWorld"). */
data class RecentFile(val name: String, val uri: String, val source: String = "", val time: Long = 0L)

/** Support painting brush: what a stroke paints. */
enum class PaintTool(val value: Byte, val label: String) { ENFORCE(1, "Add support"), BLOCK(2, "Block support"), ERASE(0, "Erase") }

data class SplitOffer(val objectIds: List<Long>, val parts: Int, val name: String)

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

/** Filament 2, 3, ... on a multi-colour plate. Filament 1 is UiState.filament / filamentColor / printOptions.amsSlot. */
data class PlateFilament(val ref: PresetRef, val color: String, val amsSlot: Int? = null)

data class ProjectOffer(
    val settings: com.pavel.pocketslice.model.ProjectSettings,
    /** Plate object id → filament (1-based) the project assigns. */
    val extruders: Map<Long, Int>,
)

data class SupportPrompt(val areaMm2: Float, val objects: List<String>)

data class UiState(
    val tab: Tab = Tab.HOME,
    val machines: List<MachinePreset> = emptyList(),
    val machine: MachinePreset? = null,
    val process: PresetRef? = null,
    val filament: PresetRef? = null,
    val filamentColor: String = "#00AE42",
    val extraFilaments: List<PlateFilament> = emptyList(),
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
    val pro: ProManager.State = ProManager.State(),
    val upgradeReason: String? = null,      // non-null = show the "Get Pro" dialog
    val tourStep: Int? = null,              // walkthrough step on screen, null = no tour
    val customFilaments: List<com.pavel.pocketslice.profiles.CustomFilament> = emptyList(),
    val splitOffer: SplitOffer? = null,
    /** Asked before slicing: the model has parts in mid air / steep overhangs but supports are off. */
    val supportPrompt: SupportPrompt? = null,
    /** A Bambu / Orca project was opened that carries its own settings: offer to use them. */
    val projectOffer: ProjectOffer? = null,
    /** Settings taken from an opened project, on top of the chosen process preset (cleared when the preset changes). */
    val projectOverrides: Map<String, Any> = emptyMap(),
    val projectName: String? = null,
    /** Bumped on every import: Prepare closes an open tool (lay flat / rotate) so a tap can't tip the new model. */
    val importCount: Int = 0,
    val browserUrl: String? = null,         // model library page open in the in-app browser
    val paintTool: PaintTool = PaintTool.ENFORCE,
    val brushMm: Float = 4f,                // support-painting brush radius     // "this model has N separate parts, split it?"
    val pauseLayers: Set<Int> = emptySet(), // layer indices where the printer pauses (Preview)
) {
    val activePrinter: SavedPrinter? get() = printers.firstOrNull { it.id == activePrinterId }
    /** The user's own filaments for this printer first, then the system ones. */
    val filaments: List<PresetRef> get() =
        customFilaments.filter { it.machine == machine?.name }.map { it.ref } + machine?.filaments.orEmpty()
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

    val proManager = ProManager(app)

    init {
        proManager.start()
        viewModelScope.launch {
            proManager.state.collect { p ->
                _ui.update { it.copy(pro = p, upgradeReason = if (p.isPro) null else it.upgradeReason) }
                p.message?.let { m -> toast(m); proManager.clearMessage() }
            }
        }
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
                it.copy(vendors = profiles.vendorsWithCustom(), customFilaments = profiles.customFilaments, printers = printers, activePrinterId = active?.id, recent = loadRecent(),
                    engineAvailable = NativeSlicer.isAvailable, printer = printerCfg,
                    printOptions = it.printOptions.copy(bedType = savedBed, amsSlot = savedSlot,
                        sendOnly = prefs.getBoolean("send_only", false)),
                    arrangeOptions = com.pavel.pocketslice.model.Arranger.Options(
                        prefs.getFloat("arrange_spacing", 6f), prefs.getBoolean("arrange_rotate", true)))
            }
            selectMachine(startMachine)
            // first launch: show the walkthrough
            if (!prefs.getBoolean("tour_done", false)) _ui.update { it.copy(tourStep = 0, tab = Tab.HOME) }
        }
    }

    fun setTab(t: Tab) = _ui.update { it.copy(tab = t) }

    // ------------------------------------------------------------------ walkthrough

    fun startTour() = _ui.update { it.copy(tourStep = 0, tab = Tab.HOME) }
    fun nextTour() = _ui.update { s ->
        val n = (s.tourStep ?: 0) + 1
        if (n >= com.pavel.pocketslice.ui.tourStepCount) { prefs.edit().putBoolean("tour_done", true).apply(); s.copy(tourStep = null) }
        else s.copy(tourStep = n)
    }
    fun previousTour() = _ui.update { s -> s.copy(tourStep = ((s.tourStep ?: 0) - 1).coerceAtLeast(0)) }
    fun endTour() { prefs.edit().putBoolean("tour_done", true).apply(); _ui.update { it.copy(tourStep = null) } }

    // ------------------------------------------------------------------ Pro

    /** Runs [action] if Pro is unlocked, otherwise shows the upgrade dialog explaining [feature]. */
    fun withPro(feature: String, action: () -> Unit) {
        if (_ui.value.pro.isPro) action() else _ui.update { it.copy(upgradeReason = feature) }
    }
    fun showUpgrade(feature: String? = "") = _ui.update { it.copy(upgradeReason = feature ?: "") }
    fun dismissUpgrade() = _ui.update { it.copy(upgradeReason = null) }
    fun buyPro(activity: android.app.Activity) = proManager.buy(activity)
    fun restorePro() = proManager.refresh(userAsked = true)
    fun debugTogglePro() = proManager.debugToggle()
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
            s.copy(machine = m, machines = profiles.modelOf(m)?.machines ?: listOf(m), process = process, filament = filament, quick = QuickSettings(), slice = SliceState.Idle, projectOverrides = emptyMap(), projectName = null,
                objects = s.objects.map { it.copy(x = it.x.coerceAtMost(m.bedWidth), y = it.y.coerceAtMost(m.bedDepth)) })
        }
    }

    fun selectProcess(p: PresetRef) = _ui.update {
        it.copy(process = p, quick = QuickSettings(), slice = SliceState.Idle, projectOverrides = emptyMap(), projectName = null)
    }
    fun selectFilament(f: PresetRef) = _ui.update {
        it.copy(filament = f, slice = SliceState.Idle, filamentColor = f.color.ifEmpty { it.filamentColor })
    }
    fun setFilamentColor(c: String) = _ui.update { it.copy(filamentColor = c) }

    // ------------------------------------------------------------------ multi-colour (AMS)

    /** Add filament 2, 3, ... (up to 16). The new one starts as a copy of filament 1 in another colour. */
    fun addFilament() = withPro("Multi-colour printing") {
        val s = _ui.value
        val base = s.filament ?: return@withPro
        if (s.extraFilaments.size >= 15) { toast("16 filaments is the maximum"); return@withPro }
        val palette = listOf("#FFFFFF", "#000000", "#C12E1F", "#0A2989", "#F4EE2A", "#FF6A13", "#9D432C", "#8E9089")
        val used = (listOf(s.filamentColor) + s.extraFilaments.map { it.color }).map { it.uppercase() }.toSet()
        val color = palette.firstOrNull { it !in used } ?: "#FFFFFF"
        val nextSlot = s.printOptions.amsSlot?.let { taken ->
            (0..3).firstOrNull { sl -> sl != taken && s.extraFilaments.none { it.amsSlot == sl } }
        }
        _ui.update { it.copy(extraFilaments = it.extraFilaments + PlateFilament(base, color, nextSlot), slice = SliceState.Idle) }
    }

    /** Remove filament [index] (1-based, >= 2). Objects on it go back to filament 1; later ones shift down. */
    fun removeFilament(index: Int) {
        val k = index - 2
        _ui.update { s ->
            if (k !in s.extraFilaments.indices) return@update s
            s.copy(
                extraFilaments = s.extraFilaments.filterIndexed { i, _ -> i != k },
                objects = s.objects.map { o ->
                    when {
                        o.filament == index - 1 -> o.copy(filament = 0)
                        o.filament > index - 1 -> o.copy(filament = o.filament - 1)
                        else -> o
                    }
                },
                slice = SliceState.Idle,
            )
        }
    }

    fun setExtraFilament(index: Int, ref: PresetRef) = updateExtra(index) { it.copy(ref = ref, color = ref.color.ifEmpty { it.color }) }
    fun setExtraColor(index: Int, color: String) = updateExtra(index) { it.copy(color = color) }
    fun setExtraSlot(index: Int, slot: Int?) = updateExtra(index) { it.copy(amsSlot = slot) }

    private fun updateExtra(index: Int, f: (PlateFilament) -> PlateFilament) = _ui.update { s ->
        val k = index - 2
        if (k !in s.extraFilaments.indices) s
        else s.copy(extraFilaments = s.extraFilaments.mapIndexed { i, e -> if (i == k) f(e) else e }, slice = SliceState.Idle)
    }

    /** Print the selected object(s) with filament [index] (1-based). */
    fun setObjectFilament(index: Int) {
        val ids = selIds()
        if (ids.isEmpty()) { toast("Select an object first"); return }
        checkpoint()
        _ui.update { s ->
            s.copy(objects = s.objects.map { if (it.id in ids) it.copy(filament = (index - 1).coerceAtLeast(0)) else it },
                slice = SliceState.Idle)
        }
    }

    /**
     * Add a new filament and put the selected object(s) on it in one tap
     * (the "+" in the colour bar above the dock).
     */
    fun addFilamentForSelection() = withPro("Multi-colour printing") {
        val before = _ui.value.extraFilaments.size
        addFilament()
        if (_ui.value.extraFilaments.size > before && selIds().isNotEmpty()) setObjectFilament(before + 2)
    }

    /**
     * Use the spools loaded in the AMS as the plate's filaments: slot by slot, with the
     * matching preset and the spool's colour. Needs a connected Bambu printer.
     */
    fun loadFilamentsFromAms() = withPro("Multi-colour printing") {
        val s = _ui.value
        val trays = s.status.ams.filter { it.type.isNotEmpty() }.sortedBy { it.slot }
        if (trays.isEmpty()) {
            toast(if (mqtt == null) "Connect the printer on the Device tab first" else "No spools found in the AMS - tap Sync and try again")
            return@withPro
        }
        val candidates = s.machine?.filaments.orEmpty()
        fun match(t: com.pavel.pocketslice.printer.AmsTray) =
            candidates.firstOrNull { t.infoIdx.isNotEmpty() && profiles.valueOf(it, "filament_id") == t.infoIdx }
                ?: candidates.firstOrNull { it.name.startsWith("Bambu ${t.type} Basic @") }
                ?: candidates.firstOrNull { it.name.startsWith("Bambu ${t.type} @") }
                ?: candidates.firstOrNull { it.name.startsWith("Generic ${t.type}") }
                ?: s.filament
        fun color(t: com.pavel.pocketslice.printer.AmsTray) = t.color.take(6).takeIf { it.length == 6 }?.let { "#$it" } ?: "#FFFFFF"
        val first = trays.first()
        val extras = trays.drop(1).mapNotNull { t -> match(t)?.let { PlateFilament(it, color(t), t.slot) } }
        _ui.update {
            it.copy(filament = match(first) ?: it.filament, filamentColor = color(first),
                printOptions = it.printOptions.copy(amsSlot = first.slot),
                extraFilaments = extras,
                objects = it.objects.map { o -> if (o.filament > extras.size) o.copy(filament = 0) else o },
                slice = SliceState.Idle)
        }
        toast("Loaded ${trays.size} AMS spool(s) - tap a colour to put the selected object on it")
    }

    /** Where the prime tower will be (x, y, w, d, h) when objects use more than one filament, else null. */
    fun primeTowerBox(s: UiState): FloatArray? {
        val m = s.machine ?: return null
        if (s.extraFilaments.isEmpty() || s.objects.map { it.filament }.distinct().size < 2) return null
        val (x, y) = primeTowerSpot(s, m) ?: return null
        val h = s.objects.maxOfOrNull { it.sizeZ } ?: 0f
        return floatArrayOf(x, y, 35f, 35f, h)
    }

    /** Colours of filament 1..N, as shown on the plate. */
    fun plateColors(s: UiState = _ui.value): List<String> = listOf(s.filamentColor) + s.extraFilaments.map { it.color }

    /**
     * A free corner for the prime tower (needed when more than one filament is used),
     * so it doesn't land on a model. Returns null to keep the profile's position.
     */
    private fun primeTowerSpot(s: UiState, m: MachinePreset): Pair<Float, Float>? {
        val w = 40f; val d = 50f; val margin = 15f
        val boxes = s.objects.map { o -> val (bw, bd) = o.footprintBox(); floatArrayOf(o.x - bw / 2, o.y - bd / 2, o.x + bw / 2, o.y + bd / 2) }
        val candidates = listOf(
            m.bedWidth - w - margin to m.bedDepth - d - margin, margin to m.bedDepth - d - margin,
            m.bedWidth - w - margin to margin, margin to margin,
            m.bedWidth / 2 - w / 2 to m.bedDepth - d - margin,
        )
        return candidates.firstOrNull { (x, y) ->
            boxes.none { b -> x < b[2] + 8f && x + w > b[0] - 8f && y < b[3] + 8f && y + d > b[1] - 8f }
        }
    }

    // ------------------------------------------------------------------ custom printers

    fun machineValue(machineName: String, key: String): String? = profiles.machineValue(machineName, key)?.takeIf { it != "nil" }
    fun customMachineOf(m: MachinePreset) = profiles.customMachineOf(m)
    val systemMachines: List<MachinePreset> get() = profiles.systemMachines

    /** Saves a custom printer and returns its model (for the Add-printer wizard to continue with). */
    fun saveCustomMachine(c: com.pavel.pocketslice.profiles.CustomMachine): com.pavel.pocketslice.profiles.PrinterModel? {
        val oldName = profiles.customMachines.firstOrNull { it.id == c.id }?.name
        profiles.saveCustomMachine(c)
        // renamed: keep saved printers pointing at it
        if (oldName != null && oldName != c.name) {
            storePrinters(_ui.value.printers.map { if (it.machine == oldName) it.copy(machine = c.name, model = c.name) else it },
                _ui.value.activePrinterId)
        }
        _ui.update { it.copy(vendors = profiles.vendorsWithCustom()) }
        val m = profiles.machine(c.name) ?: return null
        // if it's the printer in use, reload it so the plate and slicing use the new bed size
        if (_ui.value.machine?.file == m.file) selectMachine(m)
        return profiles.modelOf(m)
    }

    fun deleteCustomMachine(id: String) {
        val file = com.pavel.pocketslice.profiles.CUSTOM_MACHINE_PREFIX + id
        profiles.deleteCustomMachine(id)
        _ui.update { it.copy(vendors = profiles.vendorsWithCustom()) }
        val s = _ui.value
        s.printers.filter { p -> profiles.machine(p.machine) == null }.forEach { deletePrinter(it.id) }
        if (s.machine?.file == file) profiles.systemMachines.firstOrNull()?.let(::selectMachine)
    }

    /** Any value of a filament preset, for the custom-filament editor ("nil" = not set). */
    fun filamentValue(ref: PresetRef, key: String): String? = profiles.valueOf(ref, key)?.takeIf { it != "nil" }

    fun saveCustomFilament(c: com.pavel.pocketslice.profiles.CustomFilament) {
        profiles.saveCustom(c)
        _ui.update { it.copy(customFilaments = profiles.customFilaments) }
        selectFilament(c.ref)
        setFilamentColor(c.color)
    }

    fun deleteCustomFilament(id: String) {
        val wasSelected = _ui.value.filament?.file == com.pavel.pocketslice.profiles.CUSTOM_PREFIX + id
        profiles.deleteCustom(id)
        _ui.update { it.copy(customFilaments = profiles.customFilaments) }
        if (wasSelected) _ui.value.machine?.let { m ->
            (m.filaments.firstOrNull { it.name == m.defaultFilament } ?: m.filaments.firstOrNull())?.let(::selectFilament)
        }
    }
    fun updateQuick(q: QuickSettings) = _ui.update { it.copy(quick = q, slice = SliceState.Idle) }

    /** Value shown in the quick panel: user override, else the preset's own value. */
    fun presetValue(key: String): String? {
        val p = _ui.value.process ?: return null
        // a value from an opened project shows as the default, so the panels match what will be sliced
        _ui.value.projectOverrides[key]?.let { v -> return if (v is org.json.JSONArray) v.optString(0) else v.toString() }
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
                        // a downloaded .zip from the history: unpack it like the first time
                        if (name.endsWith(".zip", true)) unzipModels(bytes).flatMap { (n, b) -> ModelLoader.load(n, b) }
                        else ModelLoader.load(name, bytes)
                    }
                }
                uris.forEach { rememberRecent(ctx, it) }
                addLoaded(loaded)
            } catch (e: OutOfMemoryError) {
                toast("This model is too big for the phone's memory - try the STL instead of the 3MF, or a simpler version")
            } catch (e: Exception) {
                toast("Import failed: ${e.message}")
            }
        }
    }

    /** Puts freshly loaded models on the plate (centred, then auto-arranged). */
    private fun addLoaded(loaded: List<com.pavel.pocketslice.model.LoadedObject>) {
                val m = _ui.value.machine ?: return
                checkpoint()
                val added = loaded.map {
                    it.mesh.centeredAroundOrigin().let { mesh ->
                        PlateObject(nextId++, it.name, mesh, m.bedWidth / 2, m.bedDepth / 2, scale = it.scale, original = mesh)
                    }
                }
                _ui.update { it.copy(objects = it.objects + added, selectedId = added.lastOrNull()?.id, importCount = it.importCount + 1,
                    selection = setOfNotNull(added.lastOrNull()?.id), slice = SliceState.Idle,
                    tab = Tab.PREPARE, browserUrl = null) }
                // Bambu Studio / OrcaSlicer project with its own settings → ask whether to use them
                loaded.firstNotNullOfOrNull { it.project }?.takeIf { p ->
                    p.changeCount > 0 || p.filaments.size > 1 || p.processPreset != null
                }?.let { p ->
                    val ex = added.zip(loaded).filter { it.second.extruder > 0 }.associate { it.first.id to it.second.extruder }
                    _ui.update { it.copy(projectOffer = ProjectOffer(p, ex)) }
                } ?: offerSplit(added)
                added.firstOrNull { maxOf(it.sizeX, it.sizeY) < 1f }?.let {
                    toast("${it.name} is smaller than 1 mm - the file may use other units. Use Scale to resize it.")
                } ?: added.firstOrNull { it.sizeX > m.bedWidth * 3 || it.sizeY > m.bedDepth * 3 }?.let {
                    toast("${it.name} is much bigger than the plate - the file may use other units. Use Scale to resize it.")
                }
                arrangeInternal()
    }

    // ------------------------------------------------------------------ model library (MakerWorld, Printables, Thingiverse)

    fun openModelSite(url: String) = _ui.update { it.copy(browserUrl = url) }
    fun closeModelSite() = _ui.update { it.copy(browserUrl = null) }

    /**
     * A file downloaded in the model browser: STL / 3MF go straight to the plate, ZIPs are unpacked.
     * [fetch] does the HTTP download (with the site's cookies) on a background thread.
     */
    fun importDownload(fileName: String, source: String = "", fetch: () -> ByteArray) {
        viewModelScope.launch {
            toast("Downloading $fileName…")
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val bytes = fetch()
                    runCatching { keepDownload(fileName, bytes, source) }
                    if (source == "MakerWorld" && fileName.contains("_stls", true))
                        toast("These are the designer's raw STL files. For the print-ready model and settings use \"Download 3MF\".")
                    val files = if (fileName.endsWith(".zip", true) || (bytes.size > 4 && bytes[0] == 'P'.code.toByte() &&
                            bytes[1] == 'K'.code.toByte() && !fileName.endsWith(".3mf", true))) unzipModels(bytes)
                        else listOf(fileName to bytes)
                    if (files.isEmpty()) throw IllegalStateException("no STL or 3MF file inside")
                    files.flatMap { (n, b) -> ModelLoader.load(n, b) }
                }
                addLoaded(loaded)
            } catch (e: OutOfMemoryError) {
                toast("$fileName is too big for the phone's memory")
            } catch (e: Exception) {
                toast("Couldn't import $fileName: ${e.message}")
            }
        }
    }

    private fun unzipModels(zip: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        java.util.zip.ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val n = e.name.substringAfterLast('/')
                if (!e.isDirectory && !n.startsWith(".") && (n.endsWith(".stl", true) || n.endsWith(".3mf", true) || n.endsWith(".obj", true)))
                    out += n to z.readBytes()
            }
        }
        return out.filter { !it.first.endsWith(".obj", true) }.take(30)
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

    /** Undo every tilt / lay flat: back to the orientation the file was opened with (Z spin reset too). */
    fun resetOrientation() {
        val ids = selIds()
        if (ids.isEmpty()) return
        checkpoint()
        mutateAll(ids) { o -> o.original?.let { orig -> o.copy(mesh = orig, rotZ = 0f, paint = if (o.mesh === orig) o.paint else null) } ?: o }
    }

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

    // ------------------------------------------------------------------ split into parts

    /** After import: if a model is really several bodies (e.g. a case's top and bottom), offer to split it. */
    private fun offerSplit(objs: List<PlateObject>) {
        viewModelScope.launch(Dispatchers.Default) {
            val multi = objs.mapNotNull { o -> o.mesh.splitBodies().size.takeIf { it > 1 }?.let { o to it } }
            if (multi.isEmpty()) return@launch
            _ui.update { it.copy(splitOffer = SplitOffer(multi.map { m -> m.first.id }, multi.sumOf { m -> m.second },
                multi.first().first.name)) }
        }
    }
    fun dismissSplitOffer() = _ui.update { it.copy(splitOffer = null) }
    fun acceptSplitOffer(layFlat: Boolean) {
        val o = _ui.value.splitOffer ?: return
        _ui.update { it.copy(splitOffer = null) }
        splitObjects(o.objectIds, layFlat)
    }

    /** Split the selected object(s) into separate objects, one per body. */
    fun splitSelected(layFlat: Boolean = true) = splitObjects(selIds().toList(), layFlat)

    private fun splitObjects(ids: List<Long>, layFlat: Boolean) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            val s = _ui.value
            val replaced = HashMap<Long, List<PlateObject>>()
            for (id in ids) {
                val o = s.objects.firstOrNull { it.id == id } ?: continue
                val bodies = o.mesh.splitBodies()
                if (bodies.size < 2) continue
                replaced[id] = bodies.mapIndexed { i, b ->
                    val asOpened = b.centeredAroundOrigin()
                    var mesh = asOpened
                    if (layFlat) { val n = mesh.bestFlatNormal(); mesh = mesh.layOn(n[0], n[1], n[2]) }
                    o.copy(id = nextId++, name = "${o.name} part ${i + 1}", mesh = mesh, paint = null, original = asOpened)
                }
            }
            if (replaced.isEmpty()) { toast("Nothing to split - the selected model is one solid part"); return@launch }
            checkpoint()
            _ui.update { st ->
                val objs = st.objects.flatMap { replaced[it.id] ?: listOf(it) }
                val newIds = replaced.values.flatten().map { it.id }.toSet()
                st.copy(objects = objs, selection = newIds, selectedId = newIds.firstOrNull(), slice = SliceState.Idle)
            }
            arrangeInternal()
            toast("Split into ${replaced.values.sumOf { it.size }} objects" + if (layFlat) ", laid flat and arranged" else " and arranged")
        }
    }

    // ------------------------------------------------------------------ support painting

    fun setPaintTool(t: PaintTool) = _ui.update { it.copy(paintTool = t) }
    fun setBrush(mm: Float) = _ui.update { it.copy(brushMm = mm.coerceIn(0.5f, 30f)) }

    /** One brush dab: sets the given triangles of an object to the current tool (the stroke's undo step comes from beginDrag). */
    fun paintTriangles(id: Long, tris: IntArray) {
        val v = _ui.value.paintTool.value
        mutate(id) { o ->
            val n = o.mesh.triangles.size / 9
            val p = o.paint?.takeIf { it.size == n }?.copyOf() ?: ByteArray(n)
            var changed = false
            for (t in tris) if (t in 0 until n && p[t] != v) { p[t] = v; changed = true }
            if (changed) o.copy(paint = p) else o
        }
    }

    fun clearPaint() {
        val ids = selIds().ifEmpty { _ui.value.objects.map { it.id }.toSet() }
        checkpoint()
        mutateAll(ids) { it.copy(paint = null) }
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

    // ------------------------------------------------------------------ project settings (.3mf from MakerWorld etc.)

    fun dismissProjectOffer() = _ui.update { it.copy(projectOffer = null) }

    /** Name of the same preset for this printer: "0.16mm Optimal @BBL X1C" → "0.16mm Optimal @BBL A1". */
    private fun sameFor(name: String?, list: List<PresetRef>): PresetRef? {
        if (name.isNullOrEmpty()) return null
        list.firstOrNull { it.name == name }?.let { return it }
        val base = name.substringBefore(" @").trim()
        return list.firstOrNull { it.name.substringBefore(" @").trim() == base }
    }

    /** Use the settings that came with the project: process preset + changes, plate, filaments and colours. */
    fun acceptProjectOffer() {
        val s = _ui.value
        val offer = s.projectOffer ?: return
        val p = offer.settings
        val m = s.machine ?: return
        val process = sameFor(p.processPreset, m.processes) ?: s.process
        val fil = p.filaments.map { (n, c) -> (sameFor(n, m.filaments) ?: s.filament) to c }
        val used = offer.extruders.values.toSet().ifEmpty { setOf(1) }
        val multi = used.size > 1 && fil.size > 1 && s.pro.isPro
        val bed = p.bedType?.let { b -> BedType.values().firstOrNull { it.config.equals(b, true) } }
        val overrides = LinkedHashMap<String, Any>(p.processChanges)
        for ((k, v) in p.objectChanges) overrides[k] = v
        _ui.update { st ->
            var n = st.copy(
                projectOffer = null,
                process = process ?: st.process,
                quick = QuickSettings(),
                projectOverrides = overrides,
                projectName = p.fileName.substringBeforeLast('.'),
                printOptions = if (bed != null) st.printOptions.copy(bedType = bed) else st.printOptions,
                slice = SliceState.Idle,
            )
            fil.firstOrNull()?.let { (ref, c) -> n = n.copy(filament = ref ?: n.filament, filamentColor = c) }
            if (multi) {
                // filament k of the project stays filament k on the plate
                n = n.copy(
                    extraFilaments = fil.drop(1).mapIndexedNotNull { i, (ref, c) ->
                        ref?.let { PlateFilament(it, c, if (i + 1 < 4) i + 1 else null) } },
                    objects = n.objects.map { o -> offer.extruders[o.id]?.let { e -> o.copy(filament = (e - 1).coerceIn(0, fil.size - 1)) } ?: o },
                )
            }
            n
        }
        val notes = buildList {
            if (process != null && p.processPreset != null && process.name != p.processPreset) add("using ${process.name} (made for another printer)")
            if (used.size > 1 && !s.pro.isPro) add("multi-colour needs Pro - printing in one colour")
        }
        toast("Project settings applied: ${overrides.size} change(s)" + if (notes.isEmpty()) "" else " · " + notes.joinToString(" · "))
    }

    fun clearProjectSettings() = _ui.update { it.copy(projectOverrides = emptyMap(), projectName = null, slice = SliceState.Idle) }

    /** Supports the user already said "no" to for this plate (object ids), so we ask only once. */
    private var supportDeclined: Set<Long> = emptySet()

    /** Slice button: first check whether the plate needs supports that are switched off. */
    fun slice() {
        val s = _ui.value
        val prompt = supportCheck(s)
        if (prompt != null) { _ui.update { it.copy(supportPrompt = prompt) }; return }
        sliceNow()
    }

    private fun supportCheck(s: UiState): SupportPrompt? {
        val process = s.process ?: return null
        val on = s.quick.supports ?: s.projectOverrides["enable_support"]?.let { it.toString().contains("1") }
            ?: (profiles.valueOf(process, "enable_support") == "1")
        if (on || s.quick.spiralVase == true) return null
        val unchecked = s.objects.filter { it.id !in supportDeclined && !it.hasPaint }
        if (unchecked.isEmpty()) return null
        val needs = unchecked.map { it to com.pavel.pocketslice.model.Mesh.overhangArea(it.mesh, it.scale) }
            .filter { it.second > 25f }
        if (needs.isEmpty()) return null
        return SupportPrompt(needs.sumOf { it.second.toDouble() }.toFloat(), needs.map { it.first.name })
    }

    /** Answer to the support prompt: "tree(auto)" / "normal(auto)" turn supports on, null slices without. */
    fun answerSupportPrompt(type: String?, plateOnly: Boolean = true) {
        val s = _ui.value
        _ui.update { it.copy(supportPrompt = null) }
        if (type != null) {
            // "On build plate only" by default, like most Bambu Studio users print:
            // supports grow from the plate and never stand on the model's own surface.
            _ui.update { it.copy(quick = it.quick.copy(supports = true, supportType = type, supportPlateOnly = plateOnly)) }
        } else {
            supportDeclined = supportDeclined + s.objects.map { it.id }
        }
        sliceNow()
    }

    /** "Let me paint them": close the prompt and open the support brush. */
    fun dismissSupportPrompt() = _ui.update { it.copy(supportPrompt = null) }

    private fun sliceNow() {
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
                val extra = mutableMapOf<String, Any>()
                extra.putAll(s.projectOverrides)          // project settings first, the user's quick settings win (applied later)
                extra["curr_bed_type"] = s.printOptions.bedType.config
                // Only filaments that some object uses go to the engine, so an unused slot doesn't add a prime tower.
                val all = listOf(filament to s.filamentColor) + s.extraFilaments.map { it.ref to it.color }
                val usedIdx = s.objects.map { it.filament.coerceIn(0, all.size - 1) }.distinct().sorted()
                val remap = usedIdx.withIndex().associate { (newI, oldI) -> oldI to newI }
                val filaments = usedIdx.map { all[it].first to all[it].second as String? }
                val objects = s.objects.map { it.copy(filament = remap[it.filament.coerceIn(0, all.size - 1)] ?: 0) }
                if (filaments.size > 1) primeTowerSpot(s, machine)?.let { (x, y) ->
                    extra["wipe_tower_x"] = org.json.JSONArray(listOf(x.toString()))
                    extra["wipe_tower_y"] = org.json.JSONArray(listOf(y.toString()))
                }
                lastUsedFilaments = usedIdx
                val r = engine.slice(objects, machine, process, filaments, s.quick, name, extra) { pct, msg ->
                    _ui.update { it.copy(slice = SliceState.Running(if (pct >= 0) pct else (it.slice as? SliceState.Running)?.percent ?: 0, msg)) }
                }
                _ui.update { it.copy(slice = SliceState.Done(r), tab = Tab.PREVIEW, pauseLayers = emptySet()) }
            } catch (e: Exception) {
                _ui.update { it.copy(slice = SliceState.Failed(e.message ?: e.toString())) }
            }
        }
    }

    /** Which plate filaments (0-based) the last slice used, in the order they appear in the file. */
    private var lastUsedFilaments: List<Int> = listOf(0)

    /** AMS slot per filament in the last sliced file; null entries = external spool. */
    private fun amsMapping(s: UiState): List<Int?> {
        val slots = listOf(s.printOptions.amsSlot) + s.extraFilaments.map { it.amsSlot }
        return lastUsedFilaments.map { slots.getOrNull(it) }
    }

    fun dismissSliceError() = _ui.update { it.copy(slice = SliceState.Idle) }

    // ------------------------------------------------------------------ pause at layer (Preview)

    /** Add or remove a pause before the given layer (0-based) and rebuild the file that goes to the printer. */
    fun togglePause(layer: Int) {
        val s = _ui.value
        val done = s.slice as? SliceState.Done ?: return
        val machine = s.machine ?: return
        val layers = if (layer in s.pauseLayers) s.pauseLayers - layer else s.pauseLayers + layer
        rebuildPauses(done, machine, layers)
    }

    fun clearPauses() {
        val s = _ui.value
        val done = s.slice as? SliceState.Done ?: return
        rebuildPauses(done, s.machine ?: return, emptySet())
    }

    private val pauseLock = kotlinx.coroutines.sync.Mutex()

    private fun rebuildPauses(done: SliceState.Done, machine: MachinePreset, layers: Set<Int>) {
        _ui.update { it.copy(pauseLayers = layers) }
        viewModelScope.launch(Dispatchers.IO) {
            pauseLock.withLock {
                // only the newest set of pauses matters if the user tapped quickly
                if (_ui.value.pauseLayers != layers) return@withLock
                try { engine.applyPauses(done.result, machine, layers) }
                catch (e: Exception) { toast("Couldn't add the pause: ${e.message}") }
            }
        }
    }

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
        (0 until a.length()).map { a.getJSONObject(it).let { o ->
            RecentFile(o.getString("name"), o.getString("uri"), o.optString("source"), o.optLong("time")) } }
    }.getOrDefault(emptyList())

    private fun rememberRecent(ctx: Context, uri: Uri) {
        if (uri.scheme != "content") return
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { return }   // not persistable (e.g. shared once) – don't list it
        val name = displayName(ctx, uri) ?: return
        addRecent(RecentFile(name, uri.toString(), "", System.currentTimeMillis()))
    }

    private fun addRecent(r: RecentFile) {
        val list = (listOf(r) + _ui.value.recent.filter { it.uri != r.uri && !(r.source.isNotEmpty() && it.source == r.source && it.name == r.name) })
            .take(20)
        saveRecent(list)
    }

    /** Downloaded models are kept in the app's storage so they can be opened again without the site. */
    private val downloadsDir get() = File(getApplication<Application>().filesDir, "downloads").apply { mkdirs() }

    private fun keepDownload(fileName: String, bytes: ByteArray, source: String) {
        val dir = File(downloadsDir, System.currentTimeMillis().toString()).apply { mkdirs() }
        val f = File(dir, fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        f.writeBytes(bytes)
        addRecent(RecentFile(fileName, Uri.fromFile(f).toString(), source, System.currentTimeMillis()))
    }

    private fun saveRecent(list: List<RecentFile>) {
        val a = org.json.JSONArray()
        list.forEach { a.put(org.json.JSONObject().put("name", it.name).put("uri", it.uri).put("source", it.source).put("time", it.time)) }
        prefs.edit().putString("recent", a.toString()).apply()
        _ui.update { it.copy(recent = list) }
        // delete downloads that dropped out of the history
        val keep = list.mapNotNull { r -> Uri.parse(r.uri).takeIf { it.scheme == "file" }?.path?.let { File(it).parentFile?.absolutePath } }.toSet()
        downloadsDir.listFiles()?.filter { it.absolutePath !in keep }?.forEach { it.deleteRecursively() }
    }

    fun openRecent(r: RecentFile) = importUris(listOf(Uri.parse(r.uri)))
    /** Send a downloaded model to another app (Drive, Telegram, email ...) or save it to the phone. */
    fun shareRecent(r: RecentFile) {
        val ctx = getApplication<Application>()
        val path = Uri.parse(r.uri).takeIf { it.scheme == "file" }?.path ?: run { toast("Only downloaded models can be shared from here"); return }
        val f = File(path)
        if (!f.exists()) { toast("The file is gone - download it again"); return }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, r.name)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(send, "Share ${r.name}")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun removeRecent(r: RecentFile) = saveRecent(_ui.value.recent.filter { it != r })
    fun clearRecent(downloadsOnly: Boolean) = saveRecent(if (downloadsOnly) _ui.value.recent.filter { it.source.isEmpty() } else emptyList())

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
                    val mapping = if (file == null && lastUsedFilaments.size > 1) amsMapping(s) else listOf(o.amsSlot)
                    val refused = m?.startPrintAwait(remote, remote.removeSuffix(".gcode.3mf"), o.bedLeveling,
                        o.flowCalibration, o.timelapse, mapping, o.bedType.mqtt) ?: "not connected to the printer"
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
