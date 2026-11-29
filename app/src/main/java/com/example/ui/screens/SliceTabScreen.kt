package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BUILD_PLATE_MM
import com.example.model.MaterialPreset
import com.example.model.NozzleSize
import com.example.model.MAX_BED_TEMP_C
import com.example.model.MAX_NOZZLE_TEMP_C
import com.example.ui.viewport.ToolpathPreview3D
import com.example.ui.viewport.toolpathColor
import com.example.model.LayerPreviewData
import com.example.model.SegmentKind
import com.example.model.StudioTab
import com.example.ui.components.ParameterSliderRow
import com.example.ui.components.SectionCard
import com.example.ui.components.formatDuration
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.ForgeCharcoal
import com.example.ui.theme.ForgeOutline
import com.example.ui.theme.ForgeSurface
import com.example.ui.theme.ForgeSurfaceHigh
import com.example.ui.theme.ForgeSurfaceHighest
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.HotendOrangeContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TechCyan
import com.example.viewmodel.StudioUiState
import com.example.viewmodel.StudioViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SliceTabScreen(
    state: StudioUiState,
    viewModel: StudioViewModel,
    onSaveGcodeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings = state.sliceSettings
    val result = state.sliceResult

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ForgeCharcoal)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Column {
            Text(
                text = "ADVENTURER 5M SLICER",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (!state.builtMesh.bounds.isEmpty) {
                    String.format(
                        Locale.US,
                        "%.0f × %.0f × %.0f mm • %.1f cm³ • %s mm nozzle • 1.75 mm",
                        state.builtMesh.bounds.sizeX,
                        state.builtMesh.bounds.sizeY,
                        state.builtMesh.bounds.sizeZ,
                        state.builtMesh.solidVolumeCm3,
                        settings.nozzle.label
                    )
                } else {
                    "No solid geometry on build plate"
                },
                style = MaterialTheme.typography.labelMedium,
                color = TechCyan
            )
        }

        // Print Time & Filament Weight Readout Hero Card
        Surface(
            color = ForgeSurfaceHigh,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = if (result != null && !state.sliceOutdated) EmeraldReady.copy(alpha = 0.55f) else ForgeOutline,
                    shape = RoundedCornerShape(18.dp)
                )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            result == null -> "READY TO SLICE"
                            state.sliceOutdated -> "MODEL/SETTINGS CHANGED — RE-SLICE"
                            else -> "G-CODE READY • ${result.settingsSummary.uppercase(Locale.US)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            result == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            state.sliceOutdated -> AmberWarn
                            else -> EmeraldReady
                        }
                    )
                    if (result != null) {
                        Text(
                            text = "${result.totalLines} lines",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SliceMetricTile(
                        icon = Icons.Rounded.Schedule,
                        label = "EST. TIME",
                        value = result?.let { formatDuration(it.estimatedSeconds) } ?: "--",
                        accent = HotendOrange,
                        modifier = Modifier.weight(1f)
                    )
                    SliceMetricTile(
                        icon = Icons.Rounded.Scale,
                        label = "FILAMENT",
                        value = result?.let { String.format(Locale.US, "%.1f g", it.filamentWeightGrams) } ?: "--",
                        subValue = result?.let { String.format(Locale.US, "%.2f m", it.filamentLengthMeters) },
                        accent = TechCyan,
                        modifier = Modifier.weight(1f)
                    )
                    SliceMetricTile(
                        icon = Icons.Rounded.Layers,
                        label = "LAYERS",
                        value = result?.layerCount?.toString() ?: "--",
                        accent = EmeraldReady,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Interactive 2D Planar Layer Toolpath Preview Card
        if (result != null && result.layerPreviews.isNotEmpty()) {
            val safeIdx = state.selectedPreviewLayerIndex.coerceIn(0, result.layerPreviews.lastIndex)
            val activeLayer = result.layerPreviews[safeIdx]
            var show3d by rememberSaveable { mutableStateOf(true) }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Layer Path Preview",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Layer %d / %d  •  Z = %.2f mm  •  %d paths",
                                    activeLayer.layerIndex + 1,
                                    result.layerCount,
                                    activeLayer.zHeightMm,
                                    activeLayer.segments.size
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = TechCyan
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(true to "3D", false to "2D").forEach { (is3d, lbl) ->
                                FilterChip(
                                    selected = show3d == is3d,
                                    onClick = { show3d = is3d },
                                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = HotendOrangeContainer,
                                        selectedLabelColor = HotendOrange
                                    ),
                                    modifier = Modifier.testTag("preview_mode_${lbl.lowercase()}")
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        LegendDot("Wall", toolpathColor(SegmentKind.OUTER_WALL))
                        LegendDot("Inner", toolpathColor(SegmentKind.INNER_WALL))
                        LegendDot("Infill", toolpathColor(SegmentKind.INFILL))
                        LegendDot("Solid", toolpathColor(SegmentKind.SOLID_INFILL))
                        if (settings.supportsEnabled) LegendDot("Supp", toolpathColor(SegmentKind.SUPPORT))
                    }

                    val previewModifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.18f)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, ForgeOutline, RoundedCornerShape(12.dp))
                    if (show3d) {
                        ToolpathPreview3D(
                            layers = result.layerPreviews,
                            upToIndex = safeIdx,
                            modifier = previewModifier.testTag("layer_preview_3d")
                        )
                    } else {
                        LayerToolpathCanvas(
                            layer = activeLayer,
                            modifier = previewModifier.testTag("layer_preview_canvas")
                        )
                    }
                    if (activeLayer.layerIndex + 1 in result.pauseLayers) {
                        Text(
                            text = "M25 pause before this layer (colour swap)",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarn
                        )
                    }

                    if (result.layerPreviews.size > 1) {
                        Slider(
                            value = safeIdx.toFloat(),
                            onValueChange = { v -> viewModel.selectPreviewLayer(v.roundToInt()) },
                            valueRange = 0f..result.layerPreviews.lastIndex.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = HotendOrange,
                                activeTrackColor = HotendOrange,
                                inactiveTrackColor = ForgeSurfaceHighest
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("layer_preview_slider")
                        )
                    }
                }
            }
        }

        // Quality & Structural Parameters Card
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Nozzle & Quality",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // 3S quick-swap nozzle size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NozzleSize.entries.forEach { n ->
                        FilterChip(
                            selected = settings.nozzle == n,
                            onClick = { viewModel.selectNozzle(n) },
                            label = { Text("Ø${n.label}", style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = HotendOrangeContainer,
                                selectedLabelColor = HotendOrange
                            ),
                            modifier = Modifier.testTag("nozzle_${n.name.lowercase()}")
                        )
                    }
                }

                // Layer height: 25–75 % of the nozzle diameter, 0.02 mm steps
                val lhMin = settings.nozzle.minLayerMm
                val lhMax = settings.nozzle.maxLayerMm
                ParameterSliderRow(
                    label = "Layer Height",
                    value = settings.layerHeightMm.coerceIn(lhMin, lhMax),
                    valueRange = lhMin..lhMax,
                    valueLabel = String.format(Locale.US, "%.2f mm", settings.layerHeightMm),
                    onValueChange = { v ->
                        val snapped = ((v * 50f).roundToInt() / 50f).coerceIn(lhMin, lhMax)
                        viewModel.updateSliceSettings { it.copy(layerHeightMm = snapped) }
                    },
                    testTagName = "slider_layer_height"
                )

                ParameterSliderRow(
                    label = "Walls",
                    value = settings.wallCount.toFloat(),
                    valueRange = 1f..4f,
                    steps = 2,
                    valueLabel = "${settings.wallCount}",
                    onValueChange = { v -> viewModel.updateSliceSettings { it.copy(wallCount = v.roundToInt()) } },
                    testTagName = "slider_walls"
                )

                // Infill %
                ParameterSliderRow(
                    label = "Infill (±45° lines, solid top/bottom)",
                    value = settings.infillPercent.toFloat(),
                    valueRange = 0f..100f,
                    steps = 19,
                    valueLabel = "${settings.infillPercent}%",
                    accentColor = TechCyan,
                    onValueChange = { v ->
                        viewModel.updateSliceSettings { it.copy(infillPercent = (v / 5f).roundToInt() * 5) }
                    },
                    testTagName = "slider_infill"
                )

                // Supports Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ForgeSurfaceHighest)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Generate Supports",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "From the build plate under overhangs steeper than 45°",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.supportsEnabled,
                        onCheckedChange = { checked ->
                            viewModel.updateSliceSettings { it.copy(supportsEnabled = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = HotendOrange
                        ),
                        modifier = Modifier.testTag("supports_toggle")
                    )
                }
            }
        }

        // Thermal Profile Card
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Thermostat,
                        contentDescription = null,
                        tint = HotendOrange,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Temperatures",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MaterialPreset.entries.forEach { m ->
                        FilterChip(
                            selected = settings.material == m,
                            onClick = { viewModel.selectMaterial(m) },
                            label = { Text(m.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = HotendOrangeContainer,
                                selectedLabelColor = HotendOrange
                            ),
                            modifier = Modifier.testTag("material_${m.name.lowercase()}")
                        )
                    }
                }

                ParameterSliderRow(
                    label = "Nozzle Temperature",
                    value = settings.nozzleTempC.toFloat(),
                    valueRange = 180f..MAX_NOZZLE_TEMP_C.toFloat(),
                    valueLabel = "${settings.nozzleTempC} °C",
                    accentColor = HotendOrange,
                    onValueChange = { v ->
                        viewModel.updateSliceSettings { it.copy(nozzleTempC = v.roundToInt()) }
                    },
                    testTagName = "slider_nozzle_temp"
                )

                ParameterSliderRow(
                    label = "Build Plate (Bed) Temp",
                    value = settings.bedTempC.toFloat(),
                    valueRange = 0f..MAX_BED_TEMP_C.toFloat(),
                    valueLabel = "${settings.bedTempC} °C",
                    accentColor = TechCyan,
                    onValueChange = { v ->
                        viewModel.updateSliceSettings { it.copy(bedTempC = v.roundToInt()) }
                    },
                    testTagName = "slider_bed_temp"
                )
            }
        }

        // Retraction & colour-change pauses
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Retraction & Pauses",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                ParameterSliderRow(
                    label = "Retraction Length (direct drive)",
                    value = settings.retractLengthMm,
                    valueRange = 0f..2f,
                    steps = 19,
                    valueLabel = String.format(Locale.US, "%.1f mm", settings.retractLengthMm),
                    onValueChange = { v ->
                        viewModel.updateSliceSettings { it.copy(retractLengthMm = (v * 10f).roundToInt() / 10f) }
                    },
                    testTagName = "slider_retract_length"
                )
                ParameterSliderRow(
                    label = "Retraction Speed",
                    value = settings.retractSpeedMmS,
                    valueRange = 20f..60f,
                    steps = 7,
                    valueLabel = String.format(Locale.US, "%.0f mm/s", settings.retractSpeedMmS),
                    onValueChange = { v ->
                        viewModel.updateSliceSettings { it.copy(retractSpeedMmS = (v / 5f).roundToInt() * 5f) }
                    },
                    testTagName = "slider_retract_speed"
                )
                // Keep the user's own text while typing; parsing re-sorts the list, which would
                // otherwise rewrite the field mid-entry.
                var pauseText by rememberSaveable { mutableStateOf(settings.pauseAtLayers.joinToString(", ")) }
                OutlinedTextField(
                    value = pauseText,
                    onValueChange = { v ->
                        pauseText = v.filter { it.isDigit() || it == ',' || it == ' ' }
                        viewModel.setPauseLayers(pauseText)
                    },
                    label = { Text("Pause at layers (M25 colour swap)") },
                    placeholder = { Text("e.g. 12, 40") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = HotendOrange,
                        unfocusedBorderColor = ForgeOutline,
                        focusedLabelColor = HotendOrange
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pause_layers_input")
                )
                Text(
                    text = "The printer pauses before each listed layer; swap filament and resume from the printer or the Printer tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Primary Generate G-Code Action Button
        Button(
            onClick = { viewModel.generateGcode() },
            enabled = !state.isSlicing,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = HotendOrange,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("generate_gcode_button")
        ) {
            if (state.isSlicing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text("Slicing...", style = MaterialTheme.typography.titleSmall)
            } else {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.generate_gcode),
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }

        // Generated G-Code Text Preview & Download/Print Actions
        if (result != null) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = result.jobName,
                            style = MaterialTheme.typography.titleSmall,
                            color = EmeraldReady
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onSaveGcodeClick,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("save_gcode_button")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save", style = MaterialTheme.typography.labelMedium)
                            }
                            Button(
                                onClick = { viewModel.selectTab(StudioTab.PRINTER) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = TechCyan)
                            ) {
                                Icon(Icons.Rounded.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Print", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeSurface)
                            .border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = result.previewLines.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun LayerToolpathCanvas(
    layer: LayerPreviewData,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.background(ForgeSurface)) {
        val pad = 16.dp.toPx()
        val availW = (size.width - pad * 2f).coerceAtLeast(1f)
        val availH = (size.height - pad * 2f).coerceAtLeast(1f)
        val bedPx = minOf(availW, availH)
        val left = (size.width - bedPx) / 2f
        val top = (size.height - bedPx) / 2f
        val pxPerMm = bedPx / BUILD_PLATE_MM
        val halfMm = BUILD_PLATE_MM / 2f

        fun toScreen(xMm: Float, yMm: Float): Offset {
            val sx = left + (xMm + halfMm) * pxPerMm
            val sy = top + (halfMm - yMm) * pxPerMm
            return Offset(sx, sy)
        }

        // Draw 220x220mm bed grid (every 20mm)
        var mm = -halfMm
        while (mm <= halfMm + 0.1f) {
            val isCenter = mm == 0f
            val gridColor = if (isCenter) TechCyan.copy(alpha = 0.25f) else Color(0xFF202C3C)
            val stroke = if (isCenter) 1.4f else 0.8f
            drawLine(gridColor, toScreen(mm, -halfMm), toScreen(mm, halfMm), strokeWidth = stroke)
            drawLine(gridColor, toScreen(-halfMm, mm), toScreen(halfMm, mm), strokeWidth = stroke)
            mm += 20f
        }

        // Infill & supports first, then walls on top.
        for (seg in layer.segments) {
            if (seg.kind == SegmentKind.OUTER_WALL || seg.kind == SegmentKind.INNER_WALL) continue
            drawLine(
                color = toolpathColor(seg.kind).copy(alpha = 0.85f),
                start = toScreen(seg.x0, seg.y0),
                end = toScreen(seg.x1, seg.y1),
                strokeWidth = 2.0f,
                cap = StrokeCap.Round
            )
        }
        for (seg in layer.segments) {
            if (seg.kind != SegmentKind.OUTER_WALL && seg.kind != SegmentKind.INNER_WALL) continue
            drawLine(
                color = toolpathColor(seg.kind),
                start = toScreen(seg.x0, seg.y0),
                end = toScreen(seg.x1, seg.y1),
                strokeWidth = if (seg.kind == SegmentKind.OUTER_WALL) 3.0f else 2.2f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SliceMetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
    subValue: String? = null
) {
    Surface(
        color = ForgeSurface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.border(1.dp, ForgeOutline, RoundedCornerShape(12.dp))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = JetBrainsMonoFontFamily,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subValue != null) {
                Text(
                    text = subValue,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
