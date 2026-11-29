package com.example.model

import androidx.compose.ui.graphics.Color
import java.util.UUID

const val BUILD_PLATE_MM = 220f

enum class StudioTab(val label: String) {
    DESIGN("Design"),
    SLICE("Slice"),
    PRINTER("Printer")
}

enum class DesignDrawerMode(val label: String) {
    PARAMETRIC("Parametric"),
    PRIMITIVES("Primitives"),
    AI_GENERATOR("AI Part")
}

enum class ParametricKind(val label: String) {
    L_BRACKET("L-Bracket"),
    PROJECT_BOX("Project Box"),
    PIPE_ADAPTER("Pipe Adapter"),
    SPACER_SHIM("Spacer / Shim")
}

enum class PrimitiveKind(val label: String) {
    BOX("Box"),
    CYLINDER("Cylinder"),
    HEX("Hex"),
    SPHERE("Sphere"),
    CONE("Cone")
}

enum class BooleanMode(val label: String) {
    SOLID("Solid"),
    HOLE("Hole")
}

/** Flashforge Adventurer 5M "3S" quick-swap hotend nozzle sizes. */
enum class NozzleSize(val diameterMm: Float, val label: String) {
    N025(0.25f, "0.25"),
    N040(0.40f, "0.4"),
    N060(0.60f, "0.6"),
    N080(0.80f, "0.8");

    /** Extrusion line width used for walls, infill and supports. */
    val lineWidthMm: Float get() = diameterMm * 1.125f
    val minLayerMm: Float get() = diameterMm * 0.25f
    val maxLayerMm: Float get() = diameterMm * 0.75f
    val defaultLayerMm: Float get() = diameterMm * 0.5f
}

/**
 * Filament presets. Speeds are mm/s for a 0.4 mm nozzle; the slicer also caps every move by
 * [maxFlowMm3s] so larger nozzles slow down automatically.
 */
enum class MaterialPreset(
    val label: String,
    val nozzleTempC: Int,
    val bedTempC: Int,
    val fanPercent: Int,
    val densityGcm3: Double,
    val maxFlowMm3s: Float,
    val outerWallSpeed: Float,
    val innerWallSpeed: Float,
    val infillSpeed: Float,
    val firstLayerSpeed: Float
) {
    PLA("PLA", 210, 60, 100, 1.24, 18f, 60f, 120f, 150f, 30f),
    PETG("PETG", 240, 75, 40, 1.27, 12f, 50f, 80f, 100f, 25f),
    TPU("TPU", 225, 45, 70, 1.21, 3.6f, 20f, 25f, 25f, 15f),
    ABS("ABS", 255, 100, 0, 1.04, 15f, 50f, 90f, 120f, 25f)
}

const val MAX_NOZZLE_TEMP_C = 280
const val MAX_BED_TEMP_C = 100

sealed interface PartGeometry {
    data class LBracket(
        val legAMm: Float = 60f,
        val legBMm: Float = 55f,
        val widthMm: Float = 32f,
        val thicknessMm: Float = 6f,
        val gussetMm: Float = 16f,
        val screwHoleDiameterMm: Float = 5f // 0 = no screw holes, >0 = real CSG subtracted bores
    ) : PartGeometry

    data class ProjectBox(
        val widthMm: Float = 90f,
        val depthMm: Float = 65f,
        val heightMm: Float = 38f,
        val wallThicknessMm: Float = 3.2f,
        val floorThicknessMm: Float = 3.0f
    ) : PartGeometry

    data class PipeAdapter(
        val outerDiameterAMm: Float = 42f,
        val outerDiameterBMm: Float = 28f,
        val wallThicknessMm: Float = 3.0f,
        val heightMm: Float = 64f
    ) : PartGeometry

    data class SpacerShim(
        val outerDiameterMm: Float = 36f,
        val innerDiameterMm: Float = 16f,
        val heightMm: Float = 14f
    ) : PartGeometry

    data class PrimitiveBox(
        val widthMm: Float = 40f,
        val depthMm: Float = 40f,
        val heightMm: Float = 30f
    ) : PartGeometry

    data class PrimitiveCylinder(
        val diameterMm: Float = 36f,
        val heightMm: Float = 40f
    ) : PartGeometry

    data class PrimitiveHex(
        val acrossFlatsMm: Float = 38f,
        val heightMm: Float = 24f
    ) : PartGeometry

    data class PrimitiveSphere(
        val diameterMm: Float = 30f
    ) : PartGeometry

    data class PrimitiveCone(
        val bottomDiameterMm: Float = 36f,
        val topDiameterMm: Float = 0f,
        val heightMm: Float = 36f
    ) : PartGeometry

    /** A model loaded from an STL file, scaled uniformly by [scalePercent]. */
    data class ImportedMesh(
        val fileName: String,
        val mesh: MeshData,
        val scalePercent: Float = 100f
    ) : PartGeometry
}

/** Which way a part stands on the bed. Sideways turns e.g. a cylinder into a horizontal hole. */
enum class PartTilt(val label: String) {
    UPRIGHT("Upright"),
    SIDEWAYS_X("Sideways X"),
    SIDEWAYS_Y("Sideways Y")
}

/**
 * Triangles of an imported STL, 9 floats per triangle (x,y,z × 3), already centred on X/Y and
 * sitting on Z = 0. Compared by identity so big meshes aren't deep-compared on every UI update.
 */
class MeshData(val vertices: FloatArray, val sizeX: Float, val sizeY: Float, val sizeZ: Float) {
    val triangleCount: Int get() = vertices.size / 9
}

data class ScenePart(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val geometry: PartGeometry,
    val mode: BooleanMode = BooleanMode.SOLID,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val offsetZ: Float = 0f,
    val rotationZDeg: Float = 0f,
    val tilt: PartTilt = PartTilt.UPRIGHT,
    val tintHex: Long = 0xFFFF6B2B
)

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )
    fun length(): Float = kotlin.math.sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 0f, 1f)
    }
}

data class Triangle3D(
    val v0: Vec3,
    val v1: Vec3,
    val v2: Vec3,
    val normal: Vec3,
    val partId: String,
    val isHole: Boolean,
    val baseColor: Color
)

data class BoundingBox3D(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val minZ: Float,
    val maxZ: Float
) {
    val sizeX: Float get() = (maxX - minX).coerceAtLeast(0f)
    val sizeY: Float get() = (maxY - minY).coerceAtLeast(0f)
    val sizeZ: Float get() = (maxZ - minZ).coerceAtLeast(0f)
    val isEmpty: Boolean get() = sizeX <= 0f || sizeY <= 0f || sizeZ <= 0f
}

data class ManifoldReport(
    val isWatertight: Boolean = true,
    val fitsBuildVolume: Boolean = true,
    val triangleCount: Int = 0,
    val openBoundaryEdges: Int = 0,
    val nonManifoldEdges: Int = 0,
    val summary: String = "Watertight manifold"
)

data class BuiltSceneMesh(
    val triangles: List<Triangle3D>,
    val holeGuideTriangles: List<Triangle3D> = emptyList(),
    val bounds: BoundingBox3D,
    val solidVolumeCm3: Double,
    val triangleCount: Int,
    val csgApplied: Boolean = false,
    val manifold: ManifoldReport = ManifoldReport(),
    /** Lighter mesh for the on-screen viewport when the real one is very detailed. */
    val previewTriangles: List<Triangle3D> = triangles,
    val warnings: List<String> = emptyList()
)

data class SliceSettings(
    val nozzle: NozzleSize = NozzleSize.N040,
    val material: MaterialPreset = MaterialPreset.PLA,
    val layerHeightMm: Float = 0.20f,
    val infillPercent: Int = 15,
    val wallCount: Int = 2,
    val nozzleTempC: Int = MaterialPreset.PLA.nozzleTempC,
    val bedTempC: Int = MaterialPreset.PLA.bedTempC,
    val supportsEnabled: Boolean = false,
    val retractLengthMm: Float = 0.8f,
    val retractSpeedMmS: Float = 35f,
    /** 1-based layer numbers; an M25 pause is inserted before each one for a colour swap. */
    val pauseAtLayers: List<Int> = emptyList()
)

data class ToolpathSegment2D(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val kind: SegmentKind
)

enum class SegmentKind {
    OUTER_WALL,
    INNER_WALL,
    INFILL,
    SOLID_INFILL,
    SUPPORT
}

data class LayerPreviewData(
    val layerIndex: Int,
    val zHeightMm: Float,
    val segments: List<ToolpathSegment2D>
)

data class SliceResult(
    val jobName: String,
    val gcode: String,
    val previewLines: List<String>,
    val layerPreviews: List<LayerPreviewData>,
    val estimatedSeconds: Int,
    val filamentWeightGrams: Double,
    val filamentLengthMeters: Double,
    val layerCount: Int,
    val totalLines: Int,
    val settingsSummary: String = "",
    val pauseLayers: List<Int> = emptyList(),
    val generatedAtMs: Long = System.currentTimeMillis()
)

/** Flashforge Adventurer 5M LAN-mode credentials (HTTP API on port 8898). */
data class PrinterConfig(
    val ip: String = "192.168.1.100",
    val serialNumber: String = "",
    val checkCode: String = "",
    val levelBeforePrint: Boolean = true,
    val cameraEnabled: Boolean = false
)

enum class PrinterRunState(val label: String) {
    DISCONNECTED("Offline"),
    CONNECTING("Connecting"),
    IDLE("Ready"),
    HEATING("Heating"),
    PRINTING("Printing"),
    PAUSED("Paused"),
    ERROR("Error")
}

data class ConsoleEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String,
    val direction: String, // TX, RX, SYS, ERR
    val message: String
)

data class PrinterTelemetry(
    val isConnected: Boolean = false,
    val runState: PrinterRunState = PrinterRunState.DISCONNECTED,
    val machineName: String = "LAN 3D Printer",
    // Zero until the printer reports real readings (avoids showing made-up temperatures offline).
    val nozzleTempC: Float = 0f,
    val nozzleTargetC: Float = 0.0f,
    val bedTempC: Float = 0f,
    val bedTargetC: Float = 0.0f,
    val ledEnabled: Boolean = false,
    val progressPercent: Int = 0,
    val printLayer: Int = 0,
    val totalLayers: Int = 0,
    val printFileName: String = "",
    val printerStatus: String = "",
    val cameraStreamUrl: String = "",
    val lastUploadedFile: String? = null,
    val uploadProgress: Float? = null,
    val statusNote: String = "Enter the printer's IP, serial number and check code, then tap Connect.",
    val logs: List<ConsoleEntry> = emptyList()
)

/** Where AI part generation runs. */
enum class AiProvider(val label: String) {
    BUILT_IN("Built-in"),
    GEMINI_KEY("My Gemini key"),
    OPENAI_COMPATIBLE("OpenAI-compatible")
}

/** User-supplied AI settings. Keys are stored only on this device (excluded from backups). */
data class AiSettings(
    val provider: AiProvider = AiProvider.BUILT_IN,
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-3.8-flash",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiApiKey: String = "",
    val openAiModel: String = ""
)

data class AiPartResult(
    val title: String,
    val description: String,
    val generatedParts: List<ScenePart>,
    val rawJson: String,
    val isPlaceholder: Boolean = false
)
