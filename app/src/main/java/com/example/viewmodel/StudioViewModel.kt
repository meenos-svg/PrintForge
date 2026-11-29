package com.example.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.StudioPreferences
import com.example.model.AiPartResult
import com.example.model.AiProvider
import com.example.model.AiSettings
import com.example.model.BooleanMode
import com.example.model.BuiltSceneMesh
import com.example.model.ConsoleEntry
import com.example.model.MAX_BED_TEMP_C
import com.example.model.MAX_NOZZLE_TEMP_C
import com.example.model.MaterialPreset
import com.example.model.NozzleSize
import com.example.model.DesignDrawerMode
import com.example.model.ParametricKind
import com.example.model.PartGeometry
import com.example.model.PrimitiveKind
import com.example.model.PartTilt
import com.example.services.StlImportException
import com.example.services.StlImporter
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.PrinterConfig
import com.example.model.PrinterRunState
import com.example.model.PrinterTelemetry
import com.example.model.ScenePart
import com.example.model.SliceResult
import com.example.model.SliceSettings
import com.example.model.StudioTab
import com.example.services.AiPartRepository
import com.example.services.FirebaseAiPartRepository
import com.example.services.GeminiApiKeyPartRepository
import com.example.services.OpenAiCompatiblePartRepository
import com.example.services.GeometryEngine
import com.example.network.FlashForgeHttpClient
import com.example.network.PrinterActionResult
import com.example.network.PrinterClient
import com.example.network.PrinterStatus
import com.example.slicer.AdventurerSlicer
import com.example.slicer.SliceException
import com.example.slicer.SlicerEngine
import com.example.services.StlExportPayload
import com.example.services.StlExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StudioUiState(
    val activeTab: StudioTab = StudioTab.DESIGN,
    // Design Tab
    val parts: List<ScenePart> = defaultStarterParts(),
    val selectedPartId: String? = null,
    // Built off the main thread in StudioViewModel.init; empty until then.
    val builtMesh: BuiltSceneMesh = GeometryEngine.buildSceneMesh(emptyList()),
    val isComputingCsg: Boolean = true,
    val showHoleGuides: Boolean = true,
    val isDrawerExpanded: Boolean = true,
    val drawerMode: DesignDrawerMode = DesignDrawerMode.PARAMETRIC,
    val activeParametricKind: ParametricKind = ParametricKind.L_BRACKET,
    val lBracketSpec: PartGeometry.LBracket = PartGeometry.LBracket(),
    val projectBoxSpec: PartGeometry.ProjectBox = PartGeometry.ProjectBox(),
    val pipeAdapterSpec: PartGeometry.PipeAdapter = PartGeometry.PipeAdapter(),
    val spacerShimSpec: PartGeometry.SpacerShim = PartGeometry.SpacerShim(),
    val pendingPrimitiveMode: BooleanMode = BooleanMode.SOLID,
    // AI Part Generator
    val aiPrompt: String = "",
    val isAiGenerating: Boolean = false,
    val aiLastResult: AiPartResult? = null,
    val aiError: String? = null,
    val aiSettings: AiSettings = AiSettings(),
    // Slice Tab
    val sliceSettings: SliceSettings = SliceSettings(),
    val isSlicing: Boolean = false,
    val sliceResult: SliceResult? = null,
    val selectedPreviewLayerIndex: Int = 0,
    val sliceOutdated: Boolean = false,
    // Printer Tab
    val printerConfig: PrinterConfig = PrinterConfig(),
    val telemetry: PrinterTelemetry = PrinterTelemetry(),
    val isSendingJob: Boolean = false,
    // Toast / Snackbar banner message
    val statusBanner: String? = null
) {
    val selectedPart: ScenePart?
        get() = parts.firstOrNull { it.id == selectedPartId } ?: parts.firstOrNull()
}

private fun defaultStarterParts(): List<ScenePart> = listOf(
    ScenePart(
        id = "starter-l-bracket",
        name = "L-Bracket 60×55",
        geometry = PartGeometry.LBracket(
            legAMm = 60f,
            legBMm = 55f,
            widthMm = 32f,
            thicknessMm = 6f,
            gussetMm = 16f,
            screwHoleDiameterMm = 5f
        ),
        mode = BooleanMode.SOLID,
        tintHex = 0xFFFF6B2B
    )
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val preferences = StudioPreferences(application.applicationContext)
    private val slicerService: SlicerEngine = AdventurerSlicer()
    private val printerService: PrinterClient = FlashForgeHttpClient()
    private val builtInAi: AiPartRepository = FirebaseAiPartRepository()

    private val _uiState = MutableStateFlow(
        StudioUiState(selectedPartId = "starter-l-bracket")
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private var telemetryPollJob: Job? = null
    private var meshRebuildJob: Job? = null
    private var sliceJob: Job? = null
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        scheduleMeshRebuild(_uiState.value.parts, debounce = false)
        viewModelScope.launch {
            val savedPrinter = preferences.printerConfigFlow.first()
            val savedSlice = preferences.sliceSettingsFlow.first()
            val savedAi = preferences.aiSettingsFlow.first()
            _uiState.update { it.copy(aiSettings = savedAi) }
            _uiState.update {
                it.copy(
                    printerConfig = savedPrinter,
                    sliceSettings = savedSlice
                )
            }
        }
    }

    private fun scheduleMeshRebuild(parts: List<ScenePart>, debounce: Boolean = true) {
        meshRebuildJob?.cancel()
        meshRebuildJob = viewModelScope.launch {
            _uiState.update { it.copy(isComputingCsg = true) }
            // CSG can't be interrupted once started, so wait for slider drags to settle
            // instead of queueing a rebuild for every intermediate value.
            if (debounce) delay(MESH_DEBOUNCE_MS)
            val built = withContext(Dispatchers.Default) {
                GeometryEngine.buildSceneMesh(parts)
            }
            _uiState.update {
                val newWarnings = built.warnings - it.builtMesh.warnings.toSet()
                it.copy(
                    builtMesh = built,
                    isComputingCsg = false,
                    statusBanner = newWarnings.firstOrNull() ?: it.statusBanner
                )
            }
        }
    }

    fun selectTab(tab: StudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleDrawer() {
        _uiState.update { it.copy(isDrawerExpanded = !it.isDrawerExpanded) }
    }

    fun toggleHoleGuides() {
        _uiState.update { it.copy(showHoleGuides = !it.showHoleGuides) }
    }

    fun selectDrawerMode(mode: DesignDrawerMode) {
        _uiState.update { it.copy(drawerMode = mode, isDrawerExpanded = true) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
    }

    // --- Parametric Generators ---

    fun selectParametricKind(kind: ParametricKind) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val geometry = specFor(state, kind)
            val part = ScenePart(name = kind.label, geometry = geometry, tintHex = tintFor(kind))
            // Swap the generated part but keep any primitives and holes the user added.
            nextParts = state.parts.filterNot { it.geometry.isParametric() } + part
            state.copy(
                activeParametricKind = kind,
                parts = nextParts,
                selectedPartId = part.id,
                sliceOutdated = state.sliceResult != null
            )
        }
        scheduleMeshRebuild(nextParts)
    }

    private fun specFor(state: StudioUiState, kind: ParametricKind): PartGeometry = when (kind) {
        ParametricKind.L_BRACKET -> state.lBracketSpec
        ParametricKind.PROJECT_BOX -> state.projectBoxSpec
        ParametricKind.PIPE_ADAPTER -> state.pipeAdapterSpec
        ParametricKind.SPACER_SHIM -> state.spacerShimSpec
    }

    private fun tintFor(kind: ParametricKind): Long = when (kind) {
        ParametricKind.L_BRACKET -> 0xFFFF6B2B
        ParametricKind.PROJECT_BOX -> 0xFF38BDF8
        ParametricKind.PIPE_ADAPTER -> 0xFF22C55E
        ParametricKind.SPACER_SHIM -> 0xFFF59E0B
    }

    private fun PartGeometry.isParametric() = this is PartGeometry.LBracket || this is PartGeometry.ProjectBox ||
        this is PartGeometry.PipeAdapter || this is PartGeometry.SpacerShim

    fun updateLBracket(transform: (PartGeometry.LBracket) -> PartGeometry.LBracket) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val nextSpec = transform(state.lBracketSpec)
            val updated = applyParametricSpec(state.copy(lBracketSpec = nextSpec), ParametricKind.L_BRACKET, nextSpec, 0xFFFF6B2B)
            nextParts = updated.parts
            updated
        }
        scheduleMeshRebuild(nextParts)
    }

    fun updateProjectBox(transform: (PartGeometry.ProjectBox) -> PartGeometry.ProjectBox) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val nextSpec = transform(state.projectBoxSpec)
            val updated = applyParametricSpec(state.copy(projectBoxSpec = nextSpec), ParametricKind.PROJECT_BOX, nextSpec, 0xFF38BDF8)
            nextParts = updated.parts
            updated
        }
        scheduleMeshRebuild(nextParts)
    }

    fun updatePipeAdapter(transform: (PartGeometry.PipeAdapter) -> PartGeometry.PipeAdapter) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val nextSpec = transform(state.pipeAdapterSpec)
            val updated = applyParametricSpec(state.copy(pipeAdapterSpec = nextSpec), ParametricKind.PIPE_ADAPTER, nextSpec, 0xFF22C55E)
            nextParts = updated.parts
            updated
        }
        scheduleMeshRebuild(nextParts)
    }

    fun updateSpacerShim(transform: (PartGeometry.SpacerShim) -> PartGeometry.SpacerShim) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val raw = transform(state.spacerShimSpec)
            val clampedInner = raw.innerDiameterMm.coerceIn(3f, (raw.outerDiameterMm - 3f).coerceAtLeast(3f))
            val nextSpec = raw.copy(innerDiameterMm = clampedInner)
            val updated = applyParametricSpec(state.copy(spacerShimSpec = nextSpec), ParametricKind.SPACER_SHIM, nextSpec, 0xFFF59E0B)
            nextParts = updated.parts
            updated
        }
        scheduleMeshRebuild(nextParts)
    }

    private fun applyParametricSpec(
        state: StudioUiState,
        kind: ParametricKind,
        geometry: PartGeometry,
        tintHex: Long
    ): StudioUiState {
        // Edit the selected part if it is this kind, else the first part of this kind, else add
        // one (replacing a different generated part). Primitives and holes are never removed.
        val target = state.selectedPart?.takeIf { it.geometry::class == geometry::class }
            ?: state.parts.firstOrNull { it.geometry::class == geometry::class }
        val updatedParts: List<ScenePart>
        val targetId: String
        if (target != null) {
            updatedParts = state.parts.map { if (it.id == target.id) it.copy(geometry = geometry) else it }
            targetId = target.id
        } else {
            val part = ScenePart(name = kind.label, geometry = geometry, tintHex = tintHex)
            updatedParts = state.parts.filterNot { it.geometry.isParametric() } + part
            targetId = part.id
        }
        return state.copy(
            activeParametricKind = kind,
            parts = updatedParts,
            selectedPartId = targetId,
            sliceOutdated = state.sliceResult != null
        )
    }

    // --- Primitive Shapes & Real CSG Hole Subtraction ---

    fun setPendingPrimitiveMode(mode: BooleanMode) {
        _uiState.update { it.copy(pendingPrimitiveMode = mode) }
    }

    fun addPrimitive(kind: PrimitiveKind) {
        var nextParts: List<ScenePart> = emptyList()
        _uiState.update { state ->
            val count = state.parts.size
            val mode = state.pendingPrimitiveMode
            val offsetShift = if (mode == BooleanMode.HOLE) 0f else (((count % 4) * 16f) - if (count > 0) 8f else 0f)
            val geom: PartGeometry = when (kind) {
                PrimitiveKind.BOX -> PartGeometry.PrimitiveBox(
                    widthMm = if (mode == BooleanMode.HOLE) 20f else 40f,
                    depthMm = if (mode == BooleanMode.HOLE) 20f else 40f,
                    heightMm = if (mode == BooleanMode.HOLE) 60f else 30f
                )
                PrimitiveKind.CYLINDER -> PartGeometry.PrimitiveCylinder(
                    diameterMm = if (mode == BooleanMode.HOLE) 16f else 36f,
                    heightMm = if (mode == BooleanMode.HOLE) 60f else 40f
                )
                PrimitiveKind.HEX -> PartGeometry.PrimitiveHex(
                    acrossFlatsMm = if (mode == BooleanMode.HOLE) 18f else 38f,
                    heightMm = if (mode == BooleanMode.HOLE) 60f else 24f
                )
                PrimitiveKind.SPHERE -> PartGeometry.PrimitiveSphere(
                    diameterMm = if (mode == BooleanMode.HOLE) 20f else 36f
                )
                PrimitiveKind.CONE -> PartGeometry.PrimitiveCone(
                    bottomDiameterMm = if (mode == BooleanMode.HOLE) 16f else 40f,
                    topDiameterMm = if (mode == BooleanMode.HOLE) 16f else 0f,
                    heightMm = if (mode == BooleanMode.HOLE) 60f else 36f
                )
            }
            val part = ScenePart(
                name = "${kind.label} ${count + 1}",
                geometry = geom,
                mode = mode,
                offsetX = offsetShift.coerceIn(-70f, 70f),
                offsetY = (offsetShift * 0.5f).coerceIn(-70f, 70f),
                tintHex = when {
                    mode == BooleanMode.HOLE -> 0xFFF43F5E
                    kind == PrimitiveKind.BOX -> 0xFFFF6B2B
                    kind == PrimitiveKind.CYLINDER -> 0xFF38BDF8
                    kind == PrimitiveKind.SPHERE -> 0xFFA78BFA
                    kind == PrimitiveKind.CONE -> 0xFF22C55E
                    else -> 0xFFF59E0B
                }
            )
            nextParts = state.parts + part
            state.copy(
                parts = nextParts,
                selectedPartId = part.id,
                sliceOutdated = state.sliceResult != null,
                statusBanner = if (mode == BooleanMode.HOLE) {
                    "CSG Hole ${kind.label} subtracting from overlapping solids"
                } else {
                    "Added Solid ${kind.label} to build plate"
                }
            )
        }
        scheduleMeshRebuild(nextParts)
    }

    fun selectPart(partId: String) {
        _uiState.update { it.copy(selectedPartId = partId) }
    }

    fun toggleSelectedPartBooleanMode(mode: BooleanMode) {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val targetId = state.selectedPart?.id ?: return@update state
            val updated = state.parts.map { part ->
                if (part.id == targetId) part.copy(mode = mode) else part
            }
            nextParts = updated
            state.copy(
                parts = updated,
                sliceOutdated = state.sliceResult != null
            )
        }
        nextParts?.let { scheduleMeshRebuild(it) }
    }

    fun updateSelectedPartTransform(
        offsetX: Float? = null,
        offsetY: Float? = null,
        offsetZ: Float? = null,
        rotationZDeg: Float? = null,
        tilt: PartTilt? = null
    ) {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val targetId = state.selectedPart?.id ?: return@update state
            val updated = state.parts.map { part ->
                if (part.id == targetId) {
                    part.copy(
                        offsetX = (offsetX ?: part.offsetX).coerceIn(-110f, 110f),
                        offsetY = (offsetY ?: part.offsetY).coerceIn(-110f, 110f),
                        offsetZ = (offsetZ ?: part.offsetZ).coerceIn(0f, 200f),
                        rotationZDeg = rotationZDeg ?: part.rotationZDeg,
                        tilt = tilt ?: part.tilt
                    )
                } else {
                    part
                }
            }
            nextParts = updated
            state.copy(
                parts = updated,
                sliceOutdated = state.sliceResult != null
            )
        }
        nextParts?.let { scheduleMeshRebuild(it) }
    }

    fun updateSelectedPrimitiveGeometry(transform: (PartGeometry) -> PartGeometry) {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val targetId = state.selectedPart?.id ?: return@update state
            val updated = state.parts.map { part ->
                if (part.id == targetId) part.copy(geometry = transform(part.geometry)) else part
            }
            nextParts = updated
            state.copy(
                parts = updated,
                sliceOutdated = state.sliceResult != null
            )
        }
        nextParts?.let { scheduleMeshRebuild(it) }
    }

    fun duplicateSelectedPart() {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val target = state.selectedPart ?: return@update state
            val copy = target.copy(
                id = java.util.UUID.randomUUID().toString(),
                name = "${target.name} Copy",
                offsetX = (target.offsetX + 20f).coerceIn(-85f, 85f)
            )
            val updated = state.parts + copy
            nextParts = updated
            state.copy(
                parts = updated,
                selectedPartId = copy.id,
                sliceOutdated = state.sliceResult != null
            )
        }
        nextParts?.let { scheduleMeshRebuild(it) }
    }

    // --- Files made elsewhere ---

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    private fun readBytes(uri: Uri, maxBytes: Long): ByteArray {
        val resolver = getApplication<Application>().contentResolver
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L }
        }.getOrNull() ?: -1L
        if (size > maxBytes) throw StlImportException("That file is ${size / 1_048_576} MB; the limit is ${maxBytes / 1_048_576} MB.")
        return resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw StlImportException("Couldn't open that file.")
    }

    /** Adds an STL from the phone (e.g. downloaded from Printables/Thingiverse) to the plate. */
    fun importStl(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isComputingCsg = true) }
            try {
                val name = displayName(uri) ?: "model.stl"
                val mesh = withContext(Dispatchers.IO) { readBytes(uri, MAX_IMPORT_BYTES) }
                    .let { bytes -> withContext(Dispatchers.Default) { StlImporter.parse(bytes) } }
                // STL has no units: a model under 10 mm across was probably drawn in inches or metres.
                val tiny = maxOf(mesh.sizeX, mesh.sizeY, mesh.sizeZ) < 10f
                val part = ScenePart(
                    name = name.removeSuffix(".stl").removeSuffix(".STL").take(40),
                    geometry = PartGeometry.ImportedMesh(fileName = name, mesh = mesh),
                    mode = BooleanMode.SOLID,
                    tintHex = 0xFF94A3B8
                )
                var nextParts: List<ScenePart> = emptyList()
                _uiState.update { state ->
                    nextParts = state.parts + part
                    state.copy(
                        parts = nextParts,
                        selectedPartId = part.id,
                        sliceOutdated = state.sliceResult != null,
                        statusBanner = String.format(
                            Locale.US, "Imported %s • %,d triangles • %.0f × %.0f × %.0f mm%s",
                            name, mesh.triangleCount, mesh.sizeX, mesh.sizeY, mesh.sizeZ,
                            if (tiny) " • very small: if it was made in inches, tap ×25.4" else ""
                        )
                    )
                }
                scheduleMeshRebuild(nextParts, debounce = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: StlImportException) {
                _uiState.update { it.copy(isComputingCsg = false, statusBanner = e.message) }
            } catch (e: OutOfMemoryError) {
                _uiState.update { it.copy(isComputingCsg = false, statusBanner = "That model is too large for this phone's memory.") }
            } catch (e: Exception) {
                Log.e("StudioViewModel", "STL import failed", e)
                _uiState.update { it.copy(isComputingCsg = false, statusBanner = "Couldn't import that file: ${e.localizedMessage ?: e.javaClass.simpleName}") }
            }
        }
    }

    /** Uploads a G-code file sliced elsewhere (OrcaSlicer, Orca-Flashforge, ...) and starts it. */
    fun sendGcodeFile(uri: Uri) {
        val tel = _uiState.value.telemetry
        if (!tel.isConnected) {
            showBanner("Connect to the printer first.")
            return
        }
        if (tel.runState == PrinterRunState.PRINTING || tel.runState == PrinterRunState.PAUSED || tel.runState == PrinterRunState.HEATING) {
            showBanner("The printer is busy with another job. Cancel or wait for it to finish first.")
            return
        }
        val level = _uiState.value.printerConfig.levelBeforePrint
        viewModelScope.launch {
            val name = displayName(uri) ?: "job.gcode"
            if (!name.endsWith(".gcode", true) && !name.endsWith(".gco", true) && !name.endsWith(".g", true)) {
                showBanner("Pick a .gcode file. 3MF project files need slicing first.")
                return@launch
            }
            _uiState.update { it.copy(isSendingJob = true, telemetry = it.telemetry.copy(uploadProgress = 0f)) }
            val bytes = try {
                withContext(Dispatchers.IO) { readBytes(uri, MAX_GCODE_BYTES) }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSendingJob = false, telemetry = it.telemetry.copy(uploadProgress = null)) }
                showBanner(e.message ?: "Couldn't read that file.")
                return@launch
            }
            val head = String(bytes, 0, minOf(bytes.size, 64 * 1024), Charsets.US_ASCII)
            if (!Regex("(?m)^\\s*G[01] ").containsMatchIn(head) && !head.contains("\nG1 ") && !head.contains("\nG0 ")) {
                _uiState.update { it.copy(isSendingJob = false, telemetry = it.telemetry.copy(uploadProgress = null)) }
                showBanner("$name doesn't look like G-code.")
                return@launch
            }
            appendLog("TX", "POST /uploadGcode $name (${bytes.size / 1024} KB, printNow=1)")
            val res = printerService.uploadAndPrint(name, bytes, printNow = true, levelBeforePrint = level) { p ->
                _uiState.update { s -> s.copy(telemetry = s.telemetry.copy(uploadProgress = p)) }
            }
            when (res) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            isSendingJob = false,
                            telemetry = it.telemetry.copy(uploadProgress = null, statusNote = res.message, lastUploadedFile = name),
                            statusBanner = "Print started: $name"
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { it.copy(isSendingJob = false, telemetry = it.telemetry.copy(uploadProgress = null, statusNote = res.reason)) }
                }
            }
        }
    }

    fun deleteSelectedPart() {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val targetId = state.selectedPart?.id ?: return@update state
            val updated = state.parts.filterNot { it.id == targetId }
            nextParts = updated
            state.copy(
                parts = updated,
                selectedPartId = updated.lastOrNull()?.id,
                sliceOutdated = state.sliceResult != null
            )
        }
        nextParts?.let { scheduleMeshRebuild(it) }
    }

    // --- AI Part Generator (Firebase AI Logic) ---

    fun updateAiSettings(transform: (AiSettings) -> AiSettings) {
        val next = transform(_uiState.value.aiSettings)
        _uiState.update { it.copy(aiSettings = next, aiError = null) }
        viewModelScope.launch { preferences.saveAiSettings(next) }
    }

    /** Picks the provider chosen under "AI source". */
    private fun currentAiRepository(): AiPartRepository {
        val s = _uiState.value.aiSettings
        return when (s.provider) {
            AiProvider.BUILT_IN -> builtInAi
            AiProvider.GEMINI_KEY -> GeminiApiKeyPartRepository(s.geminiApiKey, s.geminiModel)
            AiProvider.OPENAI_COMPATIBLE -> OpenAiCompatiblePartRepository(s.openAiBaseUrl, s.openAiApiKey, s.openAiModel)
        }
    }

    fun updateAiPrompt(prompt: String) {
        _uiState.update { it.copy(aiPrompt = prompt, aiError = null) }
    }

    fun generateAiPart(overridePrompt: String? = null) {
        val prompt = (overridePrompt ?: _uiState.value.aiPrompt).trim()
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(aiError = "Describe a 3D part in millimeters (e.g., 70mm L-bracket).") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(aiPrompt = prompt, isAiGenerating = true, aiError = null) }
            try {
                val generated = currentAiRepository().generatePartFromPrompt(prompt)
                val mesh = withContext(Dispatchers.Default) {
                    GeometryEngine.buildSceneMesh(generated.generatedParts)
                }
                _uiState.update { state ->
                    state.copy(
                        isAiGenerating = false,
                        aiLastResult = generated,
                        parts = generated.generatedParts,
                        selectedPartId = generated.generatedParts.firstOrNull()?.id,
                        builtMesh = mesh,
                        sliceOutdated = state.sliceResult != null,
                        statusBanner = "Generated ${generated.title}"
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e("StudioViewModel", "Gemini generation timed out", e)
                _uiState.update {
                    it.copy(
                        isAiGenerating = false,
                        aiError = "Generation timed out after 60 seconds. Please try again."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("StudioViewModel", "Firebase AI Logic generation failed", e)
                _uiState.update {
                    it.copy(
                        isAiGenerating = false,
                        aiError = e.localizedMessage ?: "Part generation failed."
                    )
                }
            }
        }
    }

    // --- Exports (Storage Access Framework) ---

    /** Writes the current STL or G-code to a user-picked document on a background thread. */
    fun writeExport(uri: android.net.Uri, kind: ExportKind) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val (bytes, label) = when (kind) {
                        ExportKind.STL -> {
                            val p = buildValidatedStlPayload() ?: error("No solid parts to export")
                            p.bytes to "${p.filename} (${p.bytes.size / 1024} KB • ${if (p.manifoldReport.isWatertight) "watertight" else "has open edges"})"
                        }
                        ExportKind.GCODE -> {
                            val g = _uiState.value.sliceResult ?: error("Nothing sliced yet")
                            val b = g.gcode.toByteArray(Charsets.UTF_8)
                            b to "${g.jobName} (${b.size / 1024} KB)"
                        }
                    }
                    app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Couldn't open the file")
                    label
                }
            }
            showBanner(result.fold({ "Saved $it" }, { "Save failed: ${it.localizedMessage ?: "write error"}" }))
        }
    }

    // --- Validated Binary STL Export ---

    fun stlFileName(): String? {
        val state = _uiState.value
        if (state.builtMesh.triangles.none { !it.isHole }) return null
        return (state.selectedPart?.name ?: "PrintForge_Part").replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32) + ".stl"
    }

    fun buildValidatedStlPayload(): StlExportPayload? {
        val state = _uiState.value
        if (state.builtMesh.triangles.none { !it.isHole }) return null
        val baseName = (state.selectedPart?.name ?: "PrintForge_Part")
        return StlExporter.generateValidatedBinaryStl(state.builtMesh, baseName)
    }

    // --- Slice Tab (Adventurer 5M slicer + layer preview) ---

    fun updateSliceSettings(transform: (SliceSettings) -> SliceSettings) {
        val next = transform(_uiState.value.sliceSettings).let {
            it.copy(
                layerHeightMm = it.layerHeightMm.coerceIn(it.nozzle.minLayerMm, it.nozzle.maxLayerMm),
                nozzleTempC = it.nozzleTempC.coerceIn(150, MAX_NOZZLE_TEMP_C),
                bedTempC = it.bedTempC.coerceIn(0, MAX_BED_TEMP_C),
                wallCount = it.wallCount.coerceIn(1, 6),
                infillPercent = it.infillPercent.coerceIn(0, 100)
            )
        }
        _uiState.update { it.copy(sliceSettings = next, sliceOutdated = it.sliceResult != null) }
        viewModelScope.launch { preferences.saveSliceSettings(next) }
    }

    /** Switching nozzle resets the layer height to half the nozzle diameter. */
    fun selectNozzle(nozzle: NozzleSize) {
        updateSliceSettings { it.copy(nozzle = nozzle, layerHeightMm = nozzle.defaultLayerMm) }
    }

    /** Applying a material preset sets its nozzle and bed temperatures. */
    fun selectMaterial(material: MaterialPreset) {
        updateSliceSettings { it.copy(material = material, nozzleTempC = material.nozzleTempC, bedTempC = material.bedTempC) }
    }

    fun setPauseLayers(text: String) {
        updateSliceSettings { it.copy(pauseAtLayers = StudioPreferences.parseLayerList(text)) }
    }

    fun selectPreviewLayer(index: Int) {
        _uiState.update { state ->
            val maxIdx = (state.sliceResult?.layerPreviews?.lastIndex ?: 0).coerceAtLeast(0)
            state.copy(selectedPreviewLayerIndex = index.coerceIn(0, maxIdx))
        }
    }

    fun generateGcode() {
        val state = _uiState.value
        if (state.builtMesh.triangles.none { !it.isHole }) {
            showBanner("Add a solid part on the Design tab before slicing.")
            return
        }
        sliceJob?.cancel()
        sliceJob = viewModelScope.launch {
            _uiState.update { it.copy(isSlicing = true) }
            val jobName = (state.selectedPart?.name ?: "PrintForge_Job")
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .take(28) + ".gcode"
            try {
                val result = slicerService.slice(state.builtMesh, state.sliceSettings, jobName)
                val ignored = state.sliceSettings.pauseAtLayers - result.pauseLayers.toSet()
                _uiState.update {
                    it.copy(
                        isSlicing = false,
                        sliceResult = result,
                        selectedPreviewLayerIndex = result.layerPreviews.lastIndex.coerceAtLeast(0),
                        sliceOutdated = false,
                        statusBanner = buildString {
                            append("Sliced ${result.layerCount} layers (${result.totalLines} G-code lines)")
                            if (ignored.isNotEmpty()) append(" • ignored pause layers ${ignored.joinToString()} (valid: 2–${result.layerCount})")
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SliceException) {
                _uiState.update { it.copy(isSlicing = false, statusBanner = e.message) }
            } catch (e: Exception) {
                Log.e("StudioViewModel", "Slicing failed", e)
                _uiState.update { it.copy(isSlicing = false, statusBanner = "Slicing failed: ${e.localizedMessage ?: e.javaClass.simpleName}") }
            }
        }
    }

    // --- Printer Tab (Flashforge HTTP API, port 8898) ---

    fun updatePrinterConfig(transform: (PrinterConfig) -> PrinterConfig) {
        val next = transform(_uiState.value.printerConfig)
        _uiState.update { it.copy(printerConfig = next) }
        viewModelScope.launch { preferences.savePrinterConfig(next) }
    }

    fun connectOrDisconnectPrinter() {
        if (_uiState.value.telemetry.isConnected) disconnectPrinter() else connectPrinter()
    }

    private fun connectPrinter() {
        val cfg = _uiState.value.printerConfig
        viewModelScope.launch {
            appendLog("SYS", "Connecting to http://${cfg.ip.trim()}:${FlashForgeHttpClient.PORT} ...")
            _uiState.update {
                it.copy(telemetry = it.telemetry.copy(runState = PrinterRunState.CONNECTING, statusNote = "Connecting..."))
            }
            when (val res = printerService.connect(cfg)) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update { state ->
                        state.copy(
                            telemetry = applyStatus(state.telemetry.copy(isConnected = true, statusNote = res.message), res.status),
                            statusBanner = "Printer connected"
                        )
                    }
                    startTelemetryPolling()
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update {
                        it.copy(telemetry = it.telemetry.copy(isConnected = false, runState = PrinterRunState.ERROR, statusNote = res.reason))
                    }
                }
            }
        }
    }

    private fun disconnectPrinter(note: String = "Disconnected.", isError: Boolean = false) {
        telemetryPollJob?.cancel()
        telemetryPollJob = null
        printerService.disconnect()
        appendLog("SYS", note)
        _uiState.update { state ->
            state.copy(
                telemetry = state.telemetry.copy(
                    isConnected = false,
                    runState = if (isError) PrinterRunState.ERROR else PrinterRunState.DISCONNECTED,
                    uploadProgress = null,
                    statusNote = note
                )
            )
        }
    }

    private fun startTelemetryPolling() {
        telemetryPollJob?.cancel()
        telemetryPollJob = viewModelScope.launch {
            var failures = 0
            while (isActive && _uiState.value.telemetry.isConnected) {
                delay(POLL_INTERVAL_MS)
                when (val res = printerService.pollStatus()) {
                    is PrinterActionResult.Success -> {
                        failures = 0
                        _uiState.update { it.copy(telemetry = applyStatus(it.telemetry, res.status)) }
                    }
                    is PrinterActionResult.Failure -> {
                        failures++
                        appendLog("ERR", res.reason)
                        if (failures >= MAX_POLL_FAILURES) {
                            disconnectPrinter("Lost connection after $failures failed status checks: ${res.reason}", isError = true)
                        }
                    }
                }
            }
        }
    }

    private fun applyStatus(t: PrinterTelemetry, s: PrinterStatus?): PrinterTelemetry {
        if (s == null) return t
        return t.copy(
            runState = runStateFor(s.status),
            printerStatus = s.status,
            machineName = s.machineName,
            nozzleTempC = s.nozzleTempC ?: t.nozzleTempC,
            nozzleTargetC = s.nozzleTargetC ?: t.nozzleTargetC,
            bedTempC = s.bedTempC ?: t.bedTempC,
            bedTargetC = s.bedTargetC ?: t.bedTargetC,
            progressPercent = s.progressPercent,
            printLayer = s.printLayer,
            totalLayers = s.totalLayers,
            printFileName = s.printFileName,
            ledEnabled = s.lightOn ?: t.ledEnabled,
            cameraStreamUrl = s.cameraStreamUrl
        )
    }

    private fun runStateFor(status: String): PrinterRunState = when (status.lowercase(Locale.US)) {
        "printing", "working" -> PrinterRunState.PRINTING
        "heating" -> PrinterRunState.HEATING
        "paused", "pausing" -> PrinterRunState.PAUSED
        "error" -> PrinterRunState.ERROR
        else -> PrinterRunState.IDLE
    }

    fun sendHomeCommand() {
        runPrinterCommand("TX", "Home all axes (G28 job)") { printerService.homeAxes() }
    }

    fun togglePrinterLed() {
        val next = !_uiState.value.telemetry.ledEnabled
        runPrinterCommand("TX", if (next) "lightControl_cmd open" else "lightControl_cmd close") {
            printerService.setLight(next).also { res ->
                if (res is PrinterActionResult.Success) {
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(ledEnabled = next)) }
                }
            }
        }
    }

    fun togglePauseResumePrint() {
        val paused = _uiState.value.telemetry.runState == PrinterRunState.PAUSED
        runPrinterCommand("TX", if (paused) "jobCtl_cmd continue" else "jobCtl_cmd pause") {
            if (paused) printerService.resumePrint() else printerService.pausePrint()
        }
    }

    fun stopPrintJob() {
        runPrinterCommand("TX", "jobCtl_cmd cancel") { printerService.cancelPrint() }
    }

    fun sendAndPrintSlicedGcode() {
        val slice = _uiState.value.sliceResult
        if (slice == null) {
            showBanner("Slice your part in the Slice tab to generate G-code first.")
            return
        }
        if (!_uiState.value.telemetry.isConnected) {
            showBanner("Connect to the printer first.")
            return
        }
        if (_uiState.value.sliceOutdated) {
            showBanner("The model or settings changed since slicing — tap Generate G-Code again first.")
            return
        }
        val runState = _uiState.value.telemetry.runState
        if (runState == PrinterRunState.PRINTING || runState == PrinterRunState.PAUSED || runState == PrinterRunState.HEATING) {
            showBanner("The printer is busy with another job. Cancel or wait for it to finish first.")
            return
        }
        val level = _uiState.value.printerConfig.levelBeforePrint
        viewModelScope.launch {
            _uiState.update { it.copy(isSendingJob = true, telemetry = it.telemetry.copy(uploadProgress = 0f)) }
            appendLog("TX", "POST /uploadGcode ${slice.jobName} (${slice.gcode.length / 1024} KB, printNow=1)")
            val bytes = withContext(Dispatchers.Default) { slice.gcode.toByteArray(Charsets.UTF_8) }
            val res = printerService.uploadAndPrint(slice.jobName, bytes, printNow = true, levelBeforePrint = level) { p ->
                _uiState.update { state -> state.copy(telemetry = state.telemetry.copy(uploadProgress = p)) }
            }
            when (res) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            isSendingJob = false,
                            telemetry = it.telemetry.copy(uploadProgress = null, statusNote = res.message, lastUploadedFile = slice.jobName),
                            statusBanner = "Print started on printer"
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update {
                        it.copy(isSendingJob = false, telemetry = it.telemetry.copy(uploadProgress = null, statusNote = res.reason))
                    }
                }
            }
        }
    }

    /** Re-prints the last uploaded file from printer storage via /printGcode (no re-upload). */
    fun reprintLastUpload() {
        val file = _uiState.value.telemetry.lastUploadedFile ?: return
        val level = _uiState.value.printerConfig.levelBeforePrint
        runPrinterCommand("TX", "POST /printGcode $file") { printerService.printStoredFile(file, level) }
    }

    private fun runPrinterCommand(dir: String, label: String, block: suspend () -> PrinterActionResult) {
        viewModelScope.launch {
            appendLog(dir, label)
            when (val res = block()) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.message)) }
                    // Refresh right away so state changes (pause, light, ...) show without waiting.
                    (printerService.pollStatus() as? PrinterActionResult.Success)?.let { r ->
                        _uiState.update { it.copy(telemetry = applyStatus(it.telemetry, r.status)) }
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.reason)) }
                }
            }
        }
    }

    private fun appendLog(direction: String, message: String) {
        val entry = ConsoleEntry(
            timestamp = timeFormat.format(Date()),
            direction = direction,
            message = message
        )
        _uiState.update { state ->
            val nextLogs = (state.telemetry.logs + entry).takeLast(30)
            state.copy(telemetry = state.telemetry.copy(logs = nextLogs))
        }
    }

    override fun onCleared() {
        telemetryPollJob?.cancel()
        meshRebuildJob?.cancel()
        sliceJob?.cancel()
        printerService.disconnect()
        super.onCleared()
    }

    private companion object {
        const val POLL_INTERVAL_MS = 2_000L
        const val MESH_DEBOUNCE_MS = 120L
        const val MAX_IMPORT_BYTES = 150L * 1024 * 1024
        const val MAX_GCODE_BYTES = 300L * 1024 * 1024
        const val MAX_POLL_FAILURES = 3
    }
}

enum class ExportKind { STL, GCODE }
