package com.example.ui.viewport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BUILD_PLATE_MM
import com.example.model.BuiltSceneMesh
import com.example.model.Vec3
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.ForgeCharcoal
import com.example.ui.theme.ForgeOutline
import com.example.ui.theme.ForgeSurface
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.RubyHole
import com.example.ui.theme.TechCyan
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private data class ProjectedTri(
    val p0: Offset,
    val p1: Offset,
    val p2: Offset,
    val depth: Float,
    val fillColor: Color,
    val strokeColor: Color,
    val isHole: Boolean
)

/**
 * Interactive 220x220x220mm 3D CAD Build-Plate Viewport with touch orbit, pinch zoom,
 * real CSG subtracted geometry rendering, optional hole-cutter wireframe guides,
 * manifold status HUD, and camera presets.
 */
@Composable
fun BuildPlate3DViewport(
    mesh: BuiltSceneMesh,
    selectedPartId: String?,
    showHoleGuides: Boolean = true,
    modifier: Modifier = Modifier
) {
    var yawDeg by remember { mutableFloatStateOf(38f) }
    var pitchDeg by remember { mutableFloatStateOf(28f) }
    var zoom by remember { mutableFloatStateOf(1.15f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF17202E), ForgeCharcoal)
                )
            )
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    if (gestureZoom != 1f) {
                        zoom = (zoom * gestureZoom).coerceIn(0.45f, 3.2f)
                        panX = (panX + pan.x * 0.35f).coerceIn(-240f, 240f)
                        panY = (panY + pan.y * 0.35f).coerceIn(-200f, 200f)
                    } else {
                        yawDeg = (yawDeg - pan.x * 0.42f) % 360f
                        pitchDeg = (pitchDeg + pan.y * 0.36f).coerceIn(-12f, 86f)
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        yawDeg = 38f
                        pitchDeg = 28f
                        zoom = 1.15f
                        panX = 0f
                        panY = 0f
                    }
                )
            }
            .testTag("viewport_3d_canvas")
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val cx = w * 0.5f + panX
            val cy = h * 0.56f + panY
            val scale = (min(w, h) * 0.0033f) * zoom

            val yawRad = (yawDeg * PI / 180.0).toFloat()
            val pitchRad = (pitchDeg * PI / 180.0).toFloat()
            val cosY = cos(yawRad)
            val sinY = sin(yawRad)
            val cosP = cos(pitchRad)
            val sinP = sin(pitchRad)

            val cameraDist = 520f
            val targetZ = 32f

            fun toCamera(v: Vec3): Vec3 {
                val x = v.x
                val y = v.y
                val z = v.z - targetZ
                val rx = x * cosY - y * sinY
                val ry = x * sinY + y * cosY
                val camY = ry * cosP + z * sinP
                val camZ = -ry * sinP + z * cosP
                return Vec3(rx, camY, camZ)
            }

            fun project(v: Vec3): Pair<Offset, Float> {
                val c = toCamera(v)
                val depth = (cameraDist - c.y).coerceAtLeast(40f)
                val persp = cameraDist / depth
                val sx = cx + c.x * scale * persp
                val sy = cy - c.z * scale * persp
                return Offset(sx, sy) to depth
            }

            drawBuildPlate(project = ::project)
            drawBuildVolumeCage(project = ::project)
            drawOriginAxes(project = ::project)

            if (!mesh.bounds.isEmpty) {
                val b = mesh.bounds
                val s0 = project(Vec3(b.minX, b.minY, 0.2f)).first
                val s1 = project(Vec3(b.maxX, b.minY, 0.2f)).first
                val s2 = project(Vec3(b.maxX, b.maxY, 0.2f)).first
                val s3 = project(Vec3(b.minX, b.maxY, 0.2f)).first
                val shadowPath = Path().apply {
                    moveTo(s0.x, s0.y)
                    lineTo(s1.x, s1.y)
                    lineTo(s2.x, s2.y)
                    lineTo(s3.x, s3.y)
                    close()
                }
                drawPath(shadowPath, color = Color(0x45000000), style = Fill)
            }

            val keyLight = Vec3(0.45f, -0.55f, 0.72f).normalized()
            val rimLight = Vec3(-0.65f, 0.50f, 0.35f).normalized()
            val viewDirWorld = Vec3(sinY * cosP, cosY * cosP, sinP).normalized()

            // previewTriangles is a simplified copy for very detailed imports, so drawing stays smooth.
            val renderTriangles = if (showHoleGuides && mesh.holeGuideTriangles.isNotEmpty()) {
                mesh.previewTriangles + mesh.holeGuideTriangles
            } else {
                mesh.previewTriangles
            }

            val projectedList = ArrayList<ProjectedTri>(renderTriangles.size)

            for (tri in renderTriangles) {
                val facing = tri.normal.dot(viewDirWorld)
                if (!tri.isHole && facing < -0.18f) continue

                val (p0, d0) = project(tri.v0)
                val (p1, d1) = project(tri.v1)
                val (p2, d2) = project(tri.v2)
                val avgDepth = (d0 + d1 + d2) / 3f

                val keyDiff = max(0f, tri.normal.dot(keyLight))
                val rimDiff = max(0f, tri.normal.dot(rimLight))
                val intensity = (0.34f + keyDiff * 0.56f + rimDiff * 0.18f).coerceIn(0.24f, 1.12f)
                val isSelected = selectedPartId != null && tri.partId == selectedPartId

                val fillColor = if (tri.isHole) {
                    RubyHole.copy(alpha = if (isSelected) 0.18f else 0.08f)
                } else {
                    val base = tri.baseColor
                    Color(
                        red = (base.red * intensity).coerceIn(0f, 1f),
                        green = (base.green * intensity).coerceIn(0f, 1f),
                        blue = (base.blue * intensity).coerceIn(0f, 1f),
                        alpha = 0.96f
                    )
                }

                val strokeColor = when {
                    tri.isHole -> RubyHole.copy(alpha = if (isSelected) 0.75f else 0.42f)
                    isSelected -> Color(0x32FFFFFF)
                    else -> Color(0x1C000000)
                }

                projectedList.add(
                    ProjectedTri(p0, p1, p2, avgDepth, fillColor, strokeColor, tri.isHole)
                )
            }

            projectedList.sortByDescending { it.depth }

            val triPath = Path()
            val holeDash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
            for (pt in projectedList) {
                triPath.reset()
                triPath.moveTo(pt.p0.x, pt.p0.y)
                triPath.lineTo(pt.p1.x, pt.p1.y)
                triPath.lineTo(pt.p2.x, pt.p2.y)
                triPath.close()

                drawPath(triPath, color = pt.fillColor, style = Fill)
                drawPath(
                    triPath,
                    color = pt.strokeColor,
                    style = Stroke(
                        width = if (pt.isHole) 1.2f else 0.65f,
                        pathEffect = if (pt.isHole) holeDash else null
                    )
                )
            }
        }

        // Top-left live CAD telemetry & Manifold validation HUD
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = ForgeSurface.copy(alpha = 0.88f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val m = mesh.manifold
                    val badgeColor = when {
                        !m.fitsBuildVolume -> RubyHole
                        m.isWatertight -> EmeraldReady
                        else -> AmberWarn
                    }
                    Icon(
                        imageVector = if (m.isWatertight && m.fitsBuildVolume) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = buildString {
                            if (mesh.csgApplied) append("CSG • ")
                            append(if (m.isWatertight && m.fitsBuildVolume) "MANIFOLD OK" else m.summary.uppercase(Locale.US))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor
                    )
                }
            }

            if (!mesh.bounds.isEmpty) {
                Surface(
                    color = ForgeSurface.copy(alpha = 0.84f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.0f × %.0f × %.0f mm",
                                mesh.bounds.sizeX,
                                mesh.bounds.sizeY,
                                mesh.bounds.sizeZ
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.1f cm³  •  %d tris",
                                mesh.solidVolumeCm3,
                                mesh.triangleCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Top-right camera preset pills + reset button
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CameraPresetChip(label = "ISO", tag = "cam_preset_iso") {
                yawDeg = 38f; pitchDeg = 28f; zoom = 1.15f; panX = 0f; panY = 0f
            }
            CameraPresetChip(label = "TOP", tag = "cam_preset_top") {
                yawDeg = 0f; pitchDeg = 84f; zoom = 1.05f; panX = 0f; panY = 0f
            }
            CameraPresetChip(label = "FRT", tag = "cam_preset_front") {
                yawDeg = 0f; pitchDeg = 6f; zoom = 1.2f; panX = 0f; panY = 0f
            }
            Surface(
                color = ForgeSurface.copy(alpha = 0.88f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
                    .size(36.dp)
            ) {
                IconButton(
                    onClick = {
                        yawDeg = 38f; pitchDeg = 28f; zoom = 1.15f; panX = 0f; panY = 0f
                    },
                    modifier = Modifier.testTag("reset_camera_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_reset_camera),
                        tint = HotendOrange,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Bottom-right gesture hint
        Surface(
            color = ForgeSurface.copy(alpha = 0.72f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
        ) {
            Text(
                text = "220³ CoreXY • Drag Orbit • Pinch Zoom",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun CameraPresetChip(
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = ForgeSurface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
            .testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
        )
    }
}

private fun DrawScope.drawBuildPlate(project: (Vec3) -> Pair<Offset, Float>) {
    val half = BUILD_PLATE_MM / 2f
    val c0 = project(Vec3(-half, -half, 0f)).first
    val c1 = project(Vec3(half, -half, 0f)).first
    val c2 = project(Vec3(half, half, 0f)).first
    val c3 = project(Vec3(-half, half, 0f)).first

    val platePath = Path().apply {
        moveTo(c0.x, c0.y)
        lineTo(c1.x, c1.y)
        lineTo(c2.x, c2.y)
        lineTo(c3.x, c3.y)
        close()
    }
    drawPath(platePath, color = Color(0xFF141C27), style = Fill)

    var coord = -half
    while (coord <= half + 0.1f) {
        val isCenter = coord == 0f
        val isMajor = ((coord + half).toInt() % 50 == 0)
        val lineColor = when {
            isCenter -> TechCyan.copy(alpha = 0.32f)
            isMajor -> Color(0xFF334459)
            else -> Color(0xFF202B3A)
        }
        val strokeW = when {
            isCenter -> 1.6f
            isMajor -> 1.2f
            else -> 0.7f
        }

        val a = project(Vec3(coord, -half, 0f)).first
        val b = project(Vec3(coord, half, 0f)).first
        drawLine(lineColor, a, b, strokeWidth = strokeW)

        val d = project(Vec3(-half, coord, 0f)).first
        val e = project(Vec3(half, coord, 0f)).first
        drawLine(lineColor, d, e, strokeWidth = strokeW)
        coord += 10f
    }

    drawPath(platePath, color = TechCyan.copy(alpha = 0.55f), style = Stroke(width = 1.8f))
}

private fun DrawScope.drawBuildVolumeCage(project: (Vec3) -> Pair<Offset, Float>) {
    val half = BUILD_PLATE_MM / 2f
    val top = BUILD_PLATE_MM
    val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
    val cageColor = Color(0xFF2B394D).copy(alpha = 0.65f)

    val cornersBottom = listOf(
        Vec3(-half, -half, 0f),
        Vec3(half, -half, 0f),
        Vec3(half, half, 0f),
        Vec3(-half, half, 0f)
    )
    val cornersTop = cornersBottom.map { it.copy(z = top) }

    for (i in 0..3) {
        val b = project(cornersBottom[i]).first
        val t = project(cornersTop[i]).first
        drawLine(cageColor, b, t, strokeWidth = 1.0f, pathEffect = dash)
        val tNext = project(cornersTop[(i + 1) % 4]).first
        drawLine(cageColor, t, tNext, strokeWidth = 1.0f, pathEffect = dash)
    }
}

private fun DrawScope.drawOriginAxes(project: (Vec3) -> Pair<Offset, Float>) {
    val half = BUILD_PLATE_MM / 2f
    val origin = Vec3(-half, -half, 0.5f)
    val axisLen = 36f
    val pO = project(origin).first
    val pX = project(origin + Vec3(axisLen, 0f, 0f)).first
    val pY = project(origin + Vec3(0f, axisLen, 0f)).first
    val pZ = project(origin + Vec3(0f, 0f, axisLen)).first

    drawLine(RubyHole, pO, pX, strokeWidth = 3f, cap = StrokeCap.Round)
    drawLine(EmeraldReady, pO, pY, strokeWidth = 3f, cap = StrokeCap.Round)
    drawLine(TechCyan, pO, pZ, strokeWidth = 3f, cap = StrokeCap.Round)
}
