package com.example.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.StudioPreferences
import com.example.model.AiPartResult
import com.example.model.BooleanMode
import com.example.model.BuiltSceneMesh
import com.example.model.ConsoleEntry
import com.example.model.DesignDrawerMode
import com.example.model.ParametricKind
import com.example.model.PartGeometry
import com.example.model.PrimitiveKind
import com.example.model.PrinterConfig
import com.example.model.PrinterRunState
import com.example.model.PrinterTelemetry
import com.example.model.ScenePart
import com.example.model.SliceResult
import com.example.model.SliceSettings
import com.example.model.StudioTab
import com.example.services.AiPartRepository
import com.example.services.FirebaseAiPartRepository
import com.example.services.GeometryEngine
import com.example.services.LanPrinterNetworkService
import com.example.services.PrinterActionResult
import com.example.services.PrinterNetworkClient
import com.example.services.PrintForgeSlicerService
import com.example.services.SlicerEngine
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
    val builtMesh: BuiltSceneMesh = GeometryEngine.buildSceneMesh(defaultStarterParts()),
    val isComputingCsg: Boolean = false,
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
    private val slicerService: SlicerEngine = PrintForgeSlicerService()
    private val printerService: PrinterNetworkClient = LanPrinterNetworkService()
    private val aiRepository: AiPartRepository = FirebaseAiPartRepository()

    private val _uiState = MutableStateFlow(
        StudioUiState(selectedPartId = "starter-l-bracket")
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private var telemetryPollJob: Job? = null
    private var meshRebuildJob: Job? = null
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        viewModelScope.launch {
            val savedPrinter = preferences.printerConfigFlow.first()
            val savedSlice = preferences.sliceSettingsFlow.first()
            _uiState.update {
                it.copy(
                    printerConfig = savedPrinter,
                    sliceSettings = savedSlice
                )
            }
        }
    }

    private fun scheduleMeshRebuild(parts: List<ScenePart>) {
        meshRebuildJob?.cancel()
        meshRebuildJob = viewModelScope.launch {
            _uiState.update { it.copy(isComputingCsg = true) }
            val built = withContext(Dispatchers.Default) {
                GeometryEngine.buildSceneMesh(parts)
            }
            _uiState.update {
                it.copy(
                    builtMesh = built,
                    isComputingCsg = false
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
            val newGeom: PartGeometry = when (kind) {
                ParametricKind.L_BRACKET -> state.lBracketSpec
                ParametricKind.PROJECT_BOX -> state.projectBoxSpec
                ParametricKind.PIPE_ADAPTER -> state.pipeAdapterSpec
                ParametricKind.SPACER_SHIM -> state.spacerShimSpec
            }
            val colorHex = when (kind) {
                ParametricKind.L_BRACKET -> 0xFFFF6B2B
                ParametricKind.PROJECT_BOX -> 0xFF38BDF8
                ParametricKind.PIPE_ADAPTER -> 0xFF22C55E
                ParametricKind.SPACER_SHIM -> 0xFFF59E0B
            }
            val updatedPart = ScenePart(
                name = kind.label,
                geometry = newGeom,
                mode = BooleanMode.SOLID,
                tintHex = colorHex
            )
            nextParts = listOf(updatedPart)
            state.copy(
                activeParametricKind = kind,
                parts = nextParts,
                selectedPartId = updatedPart.id,
                sliceOutdated = state.sliceResult != null
            )
        }
        scheduleMeshRebuild(nextParts)
    }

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
        val selected = state.selectedPart
        val updatedParts = if (selected != null && selected.geometry::class == geometry::class) {
            state.parts.map { if (it.id == selected.id) it.copy(geometry = geometry) else it }
        } else {
            val part = ScenePart(name = kind.label, geometry = geometry, tintHex = tintHex)
            listOf(part)
        }
        val nextId = if (selected != null && selected.geometry::class == geometry::class) selected.id else updatedParts.first().id
        return state.copy(
            activeParametricKind = kind,
            parts = updatedParts,
            selectedPartId = nextId,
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
        rotationZDeg: Float? = null
    ) {
        var nextParts: List<ScenePart>? = null
        _uiState.update { state ->
            val targetId = state.selectedPart?.id ?: return@update state
            val updated = state.parts.map { part ->
                if (part.id == targetId) {
                    part.copy(
                        offsetX = (offsetX ?: part.offsetX).coerceIn(-95f, 95f),
                        offsetY = (offsetY ?: part.offsetY).coerceIn(-95f, 95f),
                        offsetZ = (offsetZ ?: part.offsetZ).coerceIn(0f, 160f),
                        rotationZDeg = rotationZDeg ?: part.rotationZDeg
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
                val generated = aiRepository.generatePartFromPrompt(prompt)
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

    // --- Validated Binary STL Export ---

    fun buildValidatedStlPayload(): StlExportPayload? {
        val state = _uiState.value
        if (state.builtMesh.triangles.none { !it.isHole }) return null
        val baseName = (state.selectedPart?.name ?: "PrintForge_Part")
        return StlExporter.generateValidatedBinaryStl(state.builtMesh, baseName)
    }

    // --- Slice Tab (Planar CoreXY Slicer + Layer Preview) ---

    fun updateSliceSettings(transform: (SliceSettings) -> SliceSettings) {
        val next = transform(_uiState.value.sliceSettings)
        _uiState.update { it.copy(sliceSettings = next, sliceOutdated = it.sliceResult != null) }
        viewModelScope.launch { preferences.saveSliceSettings(next) }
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
        viewModelScope.launch {
            _uiState.update { it.copy(isSlicing = true) }
            val jobName = (state.selectedPart?.name ?: "PrintForge_Job")
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .take(28) + ".gcode"
            val result = withContext(Dispatchers.Default) {
                slicerService.slice(state.builtMesh, state.sliceSettings, jobName)
            }
            val midLayer = (result.layerPreviews.size / 2).coerceAtLeast(0)
            _uiState.update {
                it.copy(
                    isSlicing = false,
                    sliceResult = result,
                    selectedPreviewLayerIndex = midLayer,
                    sliceOutdated = false,
                    statusBanner = "Sliced ${result.layerCount} planar layers (${result.totalLines} G-Code lines)"
                )
            }
        }
    }

    // --- Printer LAN Control Tab ---

    fun updatePrinterConfig(transform: (PrinterConfig) -> PrinterConfig) {
        val next = transform(_uiState.value.printerConfig)
        _uiState.update { it.copy(printerConfig = next) }
        viewModelScope.launch { preferences.savePrinterConfig(next) }
    }

    fun connectOrDisconnectPrinter() {
        if (_uiState.value.telemetry.isConnected) {
            disconnectPrinter()
        } else {
            connectPrinter()
        }
    }

    private fun connectPrinter() {
        val cfg = _uiState.value.printerConfig
        viewModelScope.launch {
            appendLog("SYS", "Connecting to ${cfg.ip}:${cfg.port}...")
            _uiState.update {
                it.copy(
                    telemetry = it.telemetry.copy(
                        runState = PrinterRunState.CONNECTING,
                        statusNote = "Connecting to ${cfg.ip}:${cfg.port}..."
                    )
                )
            }
            when (val res = printerService.connect(cfg)) {
                is PrinterActionResult.Success -> {
                    val snap = res.snapshot
                    appendLog("RX", res.message)
                    _uiState.update { state ->
                        state.copy(
                            telemetry = state.telemetry.copy(
                                isConnected = true,
                                runState = PrinterRunState.IDLE,
                                machineName = snap?.machineName ?: state.telemetry.machineName,
                                nozzleTempC = snap?.nozzleTempC ?: state.telemetry.nozzleTempC,
                                nozzleTargetC = snap?.nozzleTargetC ?: state.telemetry.nozzleTargetC,
                                bedTempC = snap?.bedTempC ?: state.telemetry.bedTempC,
                                bedTargetC = snap?.bedTargetC ?: state.telemetry.bedTargetC,
                                statusNote = res.message
                            ),
                            statusBanner = "Printer connected on LAN"
                        )
                    }
                    startTelemetryPolling()
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { state ->
                        state.copy(
                            telemetry = state.telemetry.copy(
                                isConnected = false,
                                runState = PrinterRunState.ERROR,
                                statusNote = res.reason
                            )
                        )
                    }
                }
            }
        }
    }

    private fun disconnectPrinter() {
        telemetryPollJob?.cancel()
        telemetryPollJob = null
        viewModelScope.launch {
            val res = printerService.disconnect()
            val msg = when (res) {
                is PrinterActionResult.Success -> res.message
                is PrinterActionResult.Failure -> res.reason
            }
            appendLog("SYS", msg)
            _uiState.update { state ->
                state.copy(
                    telemetry = state.telemetry.copy(
                        isConnected = false,
                        runState = PrinterRunState.DISCONNECTED,
                        uploadProgress = null,
                        statusNote = msg
                    )
                )
            }
        }
    }

    private fun startTelemetryPolling() {
        telemetryPollJob?.cancel()
        telemetryPollJob = viewModelScope.launch {
            while (isActive && _uiState.value.telemetry.isConnected) {
                delay(3000)
                when (val res = printerService.pollStatus()) {
                    is PrinterActionResult.Success -> {
                        val snap = res.snapshot
                        if (snap != null) {
                            _uiState.update { state ->
                                state.copy(
                                    telemetry = state.telemetry.copy(
                                        nozzleTempC = snap.nozzleTempC ?: state.telemetry.nozzleTempC,
                                        nozzleTargetC = snap.nozzleTargetC ?: state.telemetry.nozzleTargetC,
                                        bedTempC = snap.bedTempC ?: state.telemetry.bedTempC,
                                        bedTargetC = snap.bedTargetC ?: state.telemetry.bedTargetC,
                                        progressPercent = snap.progressPercent ?: state.telemetry.progressPercent
                                    )
                                )
                            }
                        }
                    }
                    is PrinterActionResult.Failure -> {
                        appendLog("ERR", res.reason)
                    }
                }
            }
        }
    }

    fun sendHomeCommand() {
        runPrinterCommand("TX", "~G28 Home All") { printerService.homeAll() }
    }

    fun togglePrinterLed() {
        val nextLed = !_uiState.value.telemetry.ledEnabled
        viewModelScope.launch {
            appendLog("TX", if (nextLed) "~M146 LED ON" else "~M146 LED OFF")
            when (val res = printerService.setLed(nextLed)) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            telemetry = it.telemetry.copy(
                                ledEnabled = nextLed,
                                statusNote = res.message
                            )
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.reason)) }
                }
            }
        }
    }

    fun togglePauseResumePrint() {
        val isPaused = _uiState.value.telemetry.runState == PrinterRunState.PAUSED
        viewModelScope.launch {
            appendLog("TX", if (isPaused) "~M24 Resume" else "~M25 Pause")
            val res = if (isPaused) printerService.resumePrint() else printerService.pausePrint()
            when (res) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            telemetry = it.telemetry.copy(
                                runState = if (isPaused) PrinterRunState.PRINTING else PrinterRunState.PAUSED,
                                statusNote = res.message
                            )
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.reason)) }
                }
            }
        }
    }

    fun stopPrintJob() {
        viewModelScope.launch {
            appendLog("TX", "~M26 Emergency Stop")
            when (val res = printerService.stopPrint()) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            telemetry = it.telemetry.copy(
                                runState = PrinterRunState.IDLE,
                                progressPercent = 0,
                                statusNote = res.message
                            )
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.reason)) }
                }
            }
        }
    }

    fun sendAndPrintSlicedGcode() {
        val slice = _uiState.value.sliceResult
        if (slice == null) {
            showBanner("Slice your part in the Slice tab to generate G-Code first.")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSendingJob = true,
                    telemetry = it.telemetry.copy(uploadProgress = 0.05f)
                )
            }
            appendLog("TX", "Uploading ${slice.jobName} (${slice.gcode.length / 1024} KB)...")
            val res = printerService.sendAndPrintGcode(slice.jobName, slice.gcode) { progress ->
                _uiState.update { state ->
                    state.copy(telemetry = state.telemetry.copy(uploadProgress = progress))
                }
            }
            when (res) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update {
                        it.copy(
                            isSendingJob = false,
                            telemetry = it.telemetry.copy(
                                runState = PrinterRunState.PRINTING,
                                uploadProgress = null,
                                statusNote = res.message
                            ),
                            statusBanner = "Print job started on printer"
                        )
                    }
                }
                is PrinterActionResult.Failure -> {
                    appendLog("ERR", res.reason)
                    _uiState.update {
                        it.copy(
                            isSendingJob = false,
                            telemetry = it.telemetry.copy(
                                uploadProgress = null,
                                statusNote = res.reason
                            )
                        )
                    }
                }
            }
        }
    }

    private fun runPrinterCommand(dir: String, label: String, block: suspend () -> PrinterActionResult) {
        viewModelScope.launch {
            appendLog(dir, label)
            when (val res = block()) {
                is PrinterActionResult.Success -> {
                    appendLog("RX", res.message)
                    _uiState.update { it.copy(telemetry = it.telemetry.copy(statusNote = res.message)) }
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
        super.onCleared()
    }
}
