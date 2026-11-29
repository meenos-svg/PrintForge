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
    HEX("Hex")
}

enum class BooleanMode(val label: String) {
    SOLID("Solid"),
    HOLE("Hole")
}

enum class BedOriginMode(val label: String) {
    CORNER("Corner (0..220)"),
    CENTER("Center (-110..110)")
}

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
    val manifold: ManifoldReport = ManifoldReport()
)

data class SliceSettings(
    val layerHeightMm: Float = 0.20f,
    val infillPercent: Int = 20,
    val nozzleTempC: Int = 215,
    val bedTempC: Int = 60,
    val supportsEnabled: Boolean = false,
    val bedOriginMode: BedOriginMode = BedOriginMode.CORNER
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
    val bedOriginMode: BedOriginMode = BedOriginMode.CORNER,
    val generatedAtMs: Long = System.currentTimeMillis()
)

data class PrinterConfig(
    val ip: String = "192.168.1.100",
    val port: Int = 8899,
    val serialNumber: String = "",
    val checkCode: String = ""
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
    val nozzleTempC: Float = 24.0f,
    val nozzleTargetC: Float = 0.0f,
    val bedTempC: Float = 23.0f,
    val bedTargetC: Float = 0.0f,
    val ledEnabled: Boolean = false,
    val progressPercent: Int = 0,
    val uploadProgress: Float? = null,
    val statusNote: String = "Enter printer LAN IP and tap Connect.",
    val logs: List<ConsoleEntry> = emptyList()
)

data class AiPartResult(
    val title: String,
    val description: String,
    val generatedParts: List<ScenePart>,
    val rawJson: String,
    val isPlaceholder: Boolean = false
)
