package com.example.ui.viewport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import com.example.model.BUILD_PLATE_MM
import com.example.model.LayerPreviewData
import com.example.model.SegmentKind
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.ForgeSurface
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.TechCyan
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Colour used for each toolpath type in the 2D and 3D previews. */
fun toolpathColor(kind: SegmentKind): Color = when (kind) {
    SegmentKind.OUTER_WALL -> HotendOrange
    SegmentKind.INNER_WALL -> AmberWarn
    SegmentKind.INFILL -> TechCyan
    SegmentKind.SOLID_INFILL -> Color(0xFFB57BFF)
    SegmentKind.SUPPORT -> EmeraldReady
}

/**
 * Orbitable 3D view of sliced layers up to [upToIndex] (inclusive) on the 220 mm bed.
 * Lower layers show walls and supports only (dimmed) to stay fast; the top visible layer is
 * drawn in full. Drag to orbit, pinch to zoom, double-tap to reset.
 */
@Composable
fun ToolpathPreview3D(
    layers: List<LayerPreviewData>,
    upToIndex: Int,
    modifier: Modifier = Modifier
) {
    var yawDeg by remember { mutableFloatStateOf(35f) }
    var pitchDeg by remember { mutableFloatStateOf(30f) }
    var zoom by remember { mutableFloatStateOf(1f) }

    // Frame the model rather than the whole bed.
    val frame = remember(layers) {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var maxZ = 0f
        for (l in layers) {
            maxZ = max(maxZ, l.zHeightMm)
            for (s in l.segments) {
                minX = min(minX, min(s.x0, s.x1)); maxX = max(maxX, max(s.x0, s.x1))
                minY = min(minY, min(s.y0, s.y1)); maxY = max(maxY, max(s.y0, s.y1))
            }
        }
        if (minX > maxX) floatArrayOf(0f, 0f, 0f, 60f)
        else floatArrayOf((minX + maxX) / 2f, (minY + maxY) / 2f, maxZ / 2f, max(max(maxX - minX, maxY - minY), maxZ).coerceAtLeast(20f))
    }

    Canvas(
        modifier = modifier
            .background(ForgeSurface)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    if (gestureZoom != 1f) {
                        zoom = (zoom * gestureZoom).coerceIn(0.3f, 6f)
                    } else {
                        yawDeg = (yawDeg - pan.x * 0.4f) % 360f
                        pitchDeg = (pitchDeg + pan.y * 0.35f).coerceIn(-5f, 89f)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { yawDeg = 35f; pitchDeg = 30f; zoom = 1f })
            }
    ) {
        val w = size.width
        val h = size.height
        if (w < 2f || h < 2f) return@Canvas
        val (fx, fy, fz, extent) = frame
        val scale = min(w, h) * 0.62f / extent * zoom
        val yaw = (yawDeg * PI / 180).toFloat()
        val pitch = (pitchDeg * PI / 180).toFloat()
        val cy = cos(yaw); val sy = sin(yaw)
        val cp = cos(pitch); val sp = sin(pitch)
        val ox = w / 2f
        val oy = h / 2f

        fun project(x: Float, y: Float, z: Float): Offset {
            val dx = x - fx; val dy = y - fy; val dz = z - fz
            val rx = dx * cy - dy * sy
            val ry = dx * sy + dy * cy
            val sz = ry * sp + dz * cp // screen up
            return Offset(ox + rx * scale, oy - sz * scale)
        }

        // Bed grid every 20 mm.
        val half = BUILD_PLATE_MM / 2f
        val grid = Color(0xFF223042)
        var g = -half
        while (g <= half + 0.1f) {
            drawLine(grid, project(g, -half, 0f), project(g, half, 0f), strokeWidth = 1f)
            drawLine(grid, project(-half, g, 0f), project(half, g, 0f), strokeWidth = 1f)
            g += 20f
        }
        drawLine(TechCyan.copy(alpha = 0.5f), project(0f, 0f, 0f), project(20f, 0f, 0f), strokeWidth = 2f)
        drawLine(EmeraldReady.copy(alpha = 0.5f), project(0f, 0f, 0f), project(0f, 20f, 0f), strokeWidth = 2f)

        if (layers.isEmpty()) return@Canvas
        val top = upToIndex.coerceIn(0, layers.lastIndex)

        // Keep the draw budget bounded on phones by skipping some lower layers.
        val budget = 40_000
        var lowerSegs = 0
        for (i in 0 until top) lowerSegs += layers[i].segments.count { it.kind != SegmentKind.INFILL && it.kind != SegmentKind.SOLID_INFILL }
        val stride = max(1, (lowerSegs + budget - 1) / budget)

        for (i in 0 until top step stride) {
            val l = layers[i]
            val shade = 0.25f + 0.45f * (i.toFloat() / max(1, top))
            for (s in l.segments) {
                if (s.kind == SegmentKind.INFILL || s.kind == SegmentKind.SOLID_INFILL) continue
                drawLine(
                    toolpathColor(s.kind).copy(alpha = shade),
                    project(s.x0, s.y0, l.zHeightMm), project(s.x1, s.y1, l.zHeightMm),
                    strokeWidth = 1.2f
                )
            }
        }
        val current = layers[top]
        for (s in current.segments) {
            drawLine(
                toolpathColor(s.kind),
                project(s.x0, s.y0, current.zHeightMm), project(s.x1, s.y1, current.zHeightMm),
                strokeWidth = if (s.kind == SegmentKind.OUTER_WALL) 2.4f else 1.6f,
                cap = StrokeCap.Round
            )
        }
    }
}
