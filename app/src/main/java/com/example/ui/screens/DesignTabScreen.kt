package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Hexagon
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AiProvider
import com.example.model.BooleanMode
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.example.model.DesignDrawerMode
import com.example.model.ParametricKind
import com.example.model.PartGeometry
import com.example.model.PrimitiveKind
import com.example.model.PartTilt
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.ChangeHistory
import androidx.compose.material.icons.rounded.UploadFile
import com.example.model.ScenePart
import com.example.ui.components.ParameterSliderRow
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
import com.example.ui.theme.RubyContainer
import com.example.ui.theme.RubyHole
import com.example.ui.theme.TechCyan
import com.example.ui.viewport.BuildPlate3DViewport
import com.example.viewmodel.StudioUiState
import com.example.viewmodel.StudioViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DesignTabScreen(
    state: StudioUiState,
    viewModel: StudioViewModel,
    onExportStlClick: () -> Unit,
    modifier: Modifier = Modifier,
    onImportStlClick: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ForgeCharcoal)
    ) {
        // Compact Industrial Studio Header Bar with Export STL
        Surface(
            color = ForgeSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(width = 1.dp, color = ForgeOutline.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(HotendOrangeContainer)
                            .border(1.dp, HotendOrange.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = null,
                            tint = HotendOrange,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "PRINTFORGE CAD",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${state.parts.size} part${if (state.parts.size == 1) "" else "s"} on plate",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Open an STL made by someone else (Printables, Thingiverse, a CAD app, ...)
                OutlinedButton(
                    onClick = onImportStlClick,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("import_stl_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "Open", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.width(6.dp))

                Button(
                    onClick = onExportStlClick,
                    enabled = state.builtMesh.triangles.any { !it.isHole },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HotendOrange,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("export_stl_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.export_stl),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        // Interactive 220x220x220mm 3D Viewport
        BuildPlate3DViewport(
            mesh = state.builtMesh,
            selectedPartId = state.selectedPart?.id,
            showHoleGuides = state.showHoleGuides,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        // Collapsible Bottom Tool Drawer
        DesignToolDrawer(
            state = state,
            viewModel = viewModel,
            onImportStlClick = onImportStlClick
        )
    }
}

@Composable
private fun DesignToolDrawer(
    state: StudioUiState,
    viewModel: StudioViewModel,
    onImportStlClick: () -> Unit
) {
    Surface(
        color = ForgeSurface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = ForgeOutline,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Drawer Handle + Mode Tabs Row
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.toggleDrawer() }
                    .padding(top = 8.dp, bottom = 6.dp, start = 14.dp, end = 14.dp)
                    .testTag("design_drawer_handle"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(ForgeOutline)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DrawerModePill(
                        label = DesignDrawerMode.PARAMETRIC.label,
                        icon = Icons.Rounded.Tune,
                        selected = state.drawerMode == DesignDrawerMode.PARAMETRIC,
                        testTagName = "drawer_mode_parametric",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.selectDrawerMode(DesignDrawerMode.PARAMETRIC) }
                    )
                    DrawerModePill(
                        label = DesignDrawerMode.PRIMITIVES.label,
                        icon = Icons.Rounded.Category,
                        selected = state.drawerMode == DesignDrawerMode.PRIMITIVES,
                        testTagName = "drawer_mode_primitives",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.selectDrawerMode(DesignDrawerMode.PRIMITIVES) }
                    )
                    DrawerModePill(
                        label = DesignDrawerMode.AI_GENERATOR.label,
                        icon = Icons.Rounded.AutoAwesome,
                        selected = state.drawerMode == DesignDrawerMode.AI_GENERATOR,
                        testTagName = "drawer_mode_ai",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.selectDrawerMode(DesignDrawerMode.AI_GENERATOR) }
                    )
                    IconButton(
                        onClick = { viewModel.toggleDrawer() },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("toggle_drawer_button")
                    ) {
                        Icon(
                            imageVector = if (state.isDrawerExpanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.cd_toggle_drawer),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = state.isDrawerExpanded,
                enter = expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                exit = shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 310.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (state.drawerMode) {
                        DesignDrawerMode.PARAMETRIC -> ParametricSection(state, viewModel)
                        DesignDrawerMode.PRIMITIVES -> PrimitivesSection(state, viewModel, onImportStlClick)
                        DesignDrawerMode.AI_GENERATOR -> AiPartGeneratorSection(state, viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerModePill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    testTagName: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (selected) HotendOrangeContainer else ForgeSurfaceHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .height(40.dp)
            .border(
                width = 1.dp,
                color = if (selected) HotendOrange else ForgeOutline,
                shape = RoundedCornerShape(10.dp)
            )
            .testTag(testTagName)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) HotendOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) HotendOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ParametricSection(
    state: StudioUiState,
    viewModel: StudioViewModel
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ParametricKind.entries.forEach { kind ->
            val selected = state.activeParametricKind == kind
            FilterChip(
                selected = selected,
                onClick = { viewModel.selectParametricKind(kind) },
                label = { Text(kind.label, style = MaterialTheme.typography.labelLarge) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = HotendOrange,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    containerColor = ForgeSurfaceHigh,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("parametric_chip_${kind.name.lowercase()}")
            )
        }
    }

    when (state.activeParametricKind) {
        ParametricKind.L_BRACKET -> {
            val s = state.lBracketSpec
            ParameterSliderRow(
                label = "Horizontal Leg A",
                value = s.legAMm,
                valueRange = 24f..160f,
                valueLabel = "${s.legAMm.toInt()} mm",
                onValueChange = { v -> viewModel.updateLBracket { it.copy(legAMm = v) } },
                testTagName = "slider_lbracket_leg_a"
            )
            ParameterSliderRow(
                label = "Vertical Leg B",
                value = s.legBMm,
                valueRange = 24f..160f,
                valueLabel = "${s.legBMm.toInt()} mm",
                onValueChange = { v -> viewModel.updateLBracket { it.copy(legBMm = v) } }
            )
            ParameterSliderRow(
                label = "Bracket Width",
                value = s.widthMm,
                valueRange = 14f..100f,
                valueLabel = "${s.widthMm.toInt()} mm",
                onValueChange = { v -> viewModel.updateLBracket { it.copy(widthMm = v) } }
            )
            ParameterSliderRow(
                label = "Wall Thickness",
                value = s.thicknessMm,
                valueRange = 3f..16f,
                valueLabel = String.format(Locale.US, "%.1f mm", s.thicknessMm),
                onValueChange = { v -> viewModel.updateLBracket { it.copy(thicknessMm = v) } }
            )
            ParameterSliderRow(
                label = "Gusset Rib",
                value = s.gussetMm,
                valueRange = 0f..36f,
                valueLabel = "${s.gussetMm.toInt()} mm",
                onValueChange = { v -> viewModel.updateLBracket { it.copy(gussetMm = v) } }
            )
            ParameterSliderRow(
                label = "CSG Screw Holes Ø",
                value = s.screwHoleDiameterMm,
                valueRange = 0f..10f,
                valueLabel = if (s.screwHoleDiameterMm < 2f) "Off" else String.format(Locale.US, "M%.0f (%.1fmm)", s.screwHoleDiameterMm, s.screwHoleDiameterMm),
                accentColor = RubyHole,
                onValueChange = { v ->
                    val snapped = if (v < 2f) 0f else v
                    viewModel.updateLBracket { it.copy(screwHoleDiameterMm = snapped) }
                },
                testTagName = "slider_lbracket_screw_holes"
            )
        }

        ParametricKind.PROJECT_BOX -> {
            val s = state.projectBoxSpec
            ParameterSliderRow(
                label = "Outer Width (X)",
                value = s.widthMm,
                valueRange = 35f..180f,
                valueLabel = "${s.widthMm.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateProjectBox { it.copy(widthMm = v) } }
            )
            ParameterSliderRow(
                label = "Outer Depth (Y)",
                value = s.depthMm,
                valueRange = 35f..180f,
                valueLabel = "${s.depthMm.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateProjectBox { it.copy(depthMm = v) } }
            )
            ParameterSliderRow(
                label = "Enclosure Height (Z)",
                value = s.heightMm,
                valueRange = 16f..120f,
                valueLabel = "${s.heightMm.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateProjectBox { it.copy(heightMm = v) } }
            )
            ParameterSliderRow(
                label = "Wall Thickness",
                value = s.wallThicknessMm,
                valueRange = 2f..8f,
                valueLabel = String.format(Locale.US, "%.1f mm", s.wallThicknessMm),
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateProjectBox { it.copy(wallThicknessMm = v) } }
            )
        }

        ParametricKind.PIPE_ADAPTER -> {
            val s = state.pipeAdapterSpec
            ParameterSliderRow(
                label = "Bottom Outer Ø (A)",
                value = s.outerDiameterAMm,
                valueRange = 16f..110f,
                valueLabel = "${s.outerDiameterAMm.toInt()} mm",
                accentColor = EmeraldReady,
                onValueChange = { v -> viewModel.updatePipeAdapter { it.copy(outerDiameterAMm = v) } }
            )
            ParameterSliderRow(
                label = "Top Outer Ø (B)",
                value = s.outerDiameterBMm,
                valueRange = 12f..100f,
                valueLabel = "${s.outerDiameterBMm.toInt()} mm",
                accentColor = EmeraldReady,
                onValueChange = { v -> viewModel.updatePipeAdapter { it.copy(outerDiameterBMm = v) } }
            )
            ParameterSliderRow(
                label = "Adapter Height",
                value = s.heightMm,
                valueRange = 24f..150f,
                valueLabel = "${s.heightMm.toInt()} mm",
                accentColor = EmeraldReady,
                onValueChange = { v -> viewModel.updatePipeAdapter { it.copy(heightMm = v) } }
            )
            ParameterSliderRow(
                label = "Wall Thickness",
                value = s.wallThicknessMm,
                valueRange = 1.6f..7f,
                valueLabel = String.format(Locale.US, "%.1f mm", s.wallThicknessMm),
                accentColor = EmeraldReady,
                onValueChange = { v -> viewModel.updatePipeAdapter { it.copy(wallThicknessMm = v) } }
            )
        }

        ParametricKind.SPACER_SHIM -> {
            val s = state.spacerShimSpec
            ParameterSliderRow(
                label = "Outer Diameter (OD)",
                value = s.outerDiameterMm,
                valueRange = 12f..120f,
                valueLabel = "${s.outerDiameterMm.toInt()} mm",
                accentColor = AmberWarn,
                onValueChange = { v -> viewModel.updateSpacerShim { it.copy(outerDiameterMm = v) } }
            )
            ParameterSliderRow(
                label = "Inner Bore Ø (ID)",
                value = s.innerDiameterMm,
                valueRange = 3f..(s.outerDiameterMm - 3f).coerceAtLeast(4f),
                valueLabel = "${s.innerDiameterMm.toInt()} mm",
                accentColor = AmberWarn,
                onValueChange = { v -> viewModel.updateSpacerShim { it.copy(innerDiameterMm = v) } }
            )
            ParameterSliderRow(
                label = "Spacer Thickness / Height",
                value = s.heightMm,
                valueRange = 1.5f..80f,
                valueLabel = String.format(Locale.US, "%.1f mm", s.heightMm),
                accentColor = AmberWarn,
                onValueChange = { v -> viewModel.updateSpacerShim { it.copy(heightMm = v) } }
            )
        }
    }
}

@Composable
private fun PrimitivesSection(
    state: StudioUiState,
    viewModel: StudioViewModel,
    onImportStlClick: () -> Unit
) {
    // Solid / Hole CSG Boolean Mode Toggle + Hole Guides visibility
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "New shapes as",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BooleanMode.entries.forEach { mode ->
                val isHole = mode == BooleanMode.HOLE
                val selected = state.pendingPrimitiveMode == mode
                FilterChip(
                    selected = selected,
                    // Only affects shapes added next; the selected part has its own toggle below.
                    onClick = { viewModel.setPendingPrimitiveMode(mode) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelLarge) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = if (isHole) RubyContainer else HotendOrangeContainer,
                        selectedLabelColor = if (isHole) RubyHole else HotendOrange,
                        containerColor = ForgeSurfaceHigh,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    modifier = Modifier.testTag("boolean_toggle_${mode.name.lowercase()}")
                )
            }
            FilterChip(
                selected = state.showHoleGuides,
                onClick = { viewModel.toggleHoleGuides() },
                label = { Text("Guides", style = MaterialTheme.typography.labelSmall) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ForgeSurfaceHighest,
                    selectedLabelColor = TechCyan
                ),
                modifier = Modifier.testTag("toggle_hole_guides")
            )
        }
    }

    // Spawn Primitive Cards: Box, Cylinder, Hex
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PrimitiveSpawnButton(
            label = "Box",
            icon = Icons.Rounded.ViewInAr,
            isHole = state.pendingPrimitiveMode == BooleanMode.HOLE,
            testTagName = "add_primitive_box",
            modifier = Modifier.weight(1f),
            onClick = { viewModel.addPrimitive(PrimitiveKind.BOX) }
        )
        PrimitiveSpawnButton(
            label = "Cylinder",
            icon = Icons.Rounded.RadioButtonUnchecked,
            isHole = state.pendingPrimitiveMode == BooleanMode.HOLE,
            testTagName = "add_primitive_cylinder",
            modifier = Modifier.weight(1f),
            onClick = { viewModel.addPrimitive(PrimitiveKind.CYLINDER) }
        )
        PrimitiveSpawnButton(
            label = "Hex",
            icon = Icons.Rounded.Hexagon,
            isHole = state.pendingPrimitiveMode == BooleanMode.HOLE,
            testTagName = "add_primitive_hex",
            modifier = Modifier.weight(1f),
            onClick = { viewModel.addPrimitive(PrimitiveKind.HEX) }
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PrimitiveSpawnButton(
            label = "Sphere",
            icon = Icons.Rounded.Circle,
            isHole = state.pendingPrimitiveMode == BooleanMode.HOLE,
            testTagName = "add_primitive_sphere",
            modifier = Modifier.weight(1f),
            onClick = { viewModel.addPrimitive(PrimitiveKind.SPHERE) }
        )
        PrimitiveSpawnButton(
            label = "Cone",
            icon = Icons.Rounded.ChangeHistory,
            isHole = state.pendingPrimitiveMode == BooleanMode.HOLE,
            testTagName = "add_primitive_cone",
            modifier = Modifier.weight(1f),
            onClick = { viewModel.addPrimitive(PrimitiveKind.CONE) }
        )
        PrimitiveSpawnButton(
            label = "STL file",
            icon = Icons.Rounded.UploadFile,
            isHole = false,
            testTagName = "add_stl_file",
            modifier = Modifier.weight(1f),
            onClick = onImportStlClick
        )
    }
    Text(
        text = "Tip: tap any value to type an exact size. Lay a cylinder Sideways and set it to Hole for a horizontal bore.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    // Active Parts Layer Strip
    if (state.parts.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Scene Parts (${state.parts.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(
                    onClick = { viewModel.duplicateSelectedPart() },
                    modifier = Modifier.size(36.dp).testTag("duplicate_part_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_duplicate_part),
                        tint = TechCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { viewModel.deleteSelectedPart() },
                    modifier = Modifier.size(36.dp).testTag("delete_part_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete_part),
                        tint = RubyHole,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.parts.forEach { part ->
                val isSelected = part.id == state.selectedPart?.id
                val isHole = part.mode == BooleanMode.HOLE
                FilterChip(
                    selected = isSelected,
                    onClick = { viewModel.selectPart(part.id) },
                    label = {
                        Text(
                            text = if (isHole) "◯ ${part.name} (Hole)" else part.name,
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = if (isHole) RubyContainer else HotendOrangeContainer,
                        selectedLabelColor = if (isHole) RubyHole else HotendOrange,
                        containerColor = ForgeSurfaceHigh,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }

        // Transform sliders for selected part
        val sel: ScenePart? = state.selectedPart
        if (sel != null) {
            ParameterSliderRow(
                label = "Position X",
                value = sel.offsetX,
                valueRange = -90f..90f,
                valueLabel = "${sel.offsetX.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateSelectedPartTransform(offsetX = v) }
            )
            ParameterSliderRow(
                label = "Position Y",
                value = sel.offsetY,
                valueRange = -90f..90f,
                valueLabel = "${sel.offsetY.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateSelectedPartTransform(offsetY = v) }
            )
            ParameterSliderRow(
                label = "Height Above Bed (Z)",
                value = sel.offsetZ,
                valueRange = 0f..160f,
                valueLabel = "${sel.offsetZ.toInt()} mm",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateSelectedPartTransform(offsetZ = v) }
            )
            ParameterSliderRow(
                label = "Rotation",
                value = ((sel.rotationZDeg % 360f) + 360f) % 360f,
                valueRange = 0f..359f,
                valueLabel = "${(((sel.rotationZDeg % 360f) + 360f) % 360f).toInt()}°",
                accentColor = TechCyan,
                onValueChange = { v -> viewModel.updateSelectedPartTransform(rotationZDeg = (v / 5f).roundToInt() * 5f) }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PartTilt.entries.forEach { t ->
                    FilterChip(
                        selected = sel.tilt == t,
                        onClick = { viewModel.updateSelectedPartTransform(tilt = t) },
                        label = { Text(t.label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HotendOrangeContainer,
                            selectedLabelColor = HotendOrange
                        ),
                        modifier = Modifier.testTag("tilt_${t.name.lowercase()}")
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Selected part is",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                BooleanMode.entries.forEach { mode ->
                    FilterChip(
                        selected = sel.mode == mode,
                        onClick = { viewModel.toggleSelectedPartBooleanMode(mode) },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (mode == BooleanMode.HOLE) RubyContainer else HotendOrangeContainer,
                            selectedLabelColor = if (mode == BooleanMode.HOLE) RubyHole else HotendOrange
                        ),
                        modifier = Modifier.testTag("selected_part_mode_${mode.name.lowercase()}")
                    )
                }
            }
            when (val g = sel.geometry) {
                is PartGeometry.PrimitiveBox -> {
                    ParameterSliderRow(
                        label = "Box Width (X)",
                        value = g.widthMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.widthMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(widthMm = v) } }
                    )
                    ParameterSliderRow(
                        label = "Box Depth (Y)",
                        value = g.depthMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.depthMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(depthMm = v) } }
                    )
                    ParameterSliderRow(
                        label = "Box Height",
                        value = g.heightMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.heightMm),
                        onValueChange = { v ->
                            viewModel.updateSelectedPrimitiveGeometry { g.copy(heightMm = v) }
                        }
                    )
                }
                is PartGeometry.PrimitiveCylinder -> {
                    ParameterSliderRow(
                        label = "Cylinder Diameter",
                        value = g.diameterMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.diameterMm),
                        onValueChange = { v ->
                            viewModel.updateSelectedPrimitiveGeometry { g.copy(diameterMm = v) }
                        }
                    )
                    ParameterSliderRow(
                        label = "Cylinder Height",
                        value = g.heightMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.heightMm),
                        onValueChange = { v ->
                            viewModel.updateSelectedPrimitiveGeometry { g.copy(heightMm = v) }
                        }
                    )
                }
                is PartGeometry.PrimitiveHex -> {
                    ParameterSliderRow(
                        label = "Hex Across Flats",
                        value = g.acrossFlatsMm,
                        valueRange = 8f..130f,
                        valueLabel = "${g.acrossFlatsMm.toInt()} mm",
                        onValueChange = { v ->
                            viewModel.updateSelectedPrimitiveGeometry { g.copy(acrossFlatsMm = v) }
                        }
                    )
                    ParameterSliderRow(
                        label = "Hex Height",
                        value = g.heightMm,
                        valueRange = 4f..140f,
                        valueLabel = "${g.heightMm.toInt()} mm",
                        onValueChange = { v ->
                            viewModel.updateSelectedPrimitiveGeometry { g.copy(heightMm = v) }
                        }
                    )
                }
                is PartGeometry.PrimitiveSphere -> {
                    ParameterSliderRow(
                        label = "Sphere Diameter",
                        value = g.diameterMm,
                        valueRange = 2f..200f,
                        valueLabel = mm(g.diameterMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(diameterMm = v) } }
                    )
                }
                is PartGeometry.PrimitiveCone -> {
                    ParameterSliderRow(
                        label = "Bottom Diameter",
                        value = g.bottomDiameterMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.bottomDiameterMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(bottomDiameterMm = v) } }
                    )
                    ParameterSliderRow(
                        label = "Top Diameter (0 = point)",
                        value = g.topDiameterMm,
                        valueRange = 0f..220f,
                        valueLabel = mm(g.topDiameterMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(topDiameterMm = v) } }
                    )
                    ParameterSliderRow(
                        label = "Cone Height",
                        value = g.heightMm,
                        valueRange = 1f..220f,
                        valueLabel = mm(g.heightMm),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(heightMm = v) } }
                    )
                }
                is PartGeometry.ImportedMesh -> {
                    val k = g.scalePercent / 100f
                    Text(
                        text = String.format(
                            Locale.US, "%s • %,d triangles • %.1f × %.1f × %.1f mm",
                            g.fileName, g.mesh.triangleCount, g.mesh.sizeX * k, g.mesh.sizeY * k, g.mesh.sizeZ * k
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ParameterSliderRow(
                        label = "Scale",
                        value = g.scalePercent,
                        valueRange = 1f..3000f,
                        valueLabel = String.format(Locale.US, "%.0f %%", g.scalePercent),
                        onValueChange = { v -> viewModel.updateSelectedPrimitiveGeometry { g.copy(scalePercent = v) } }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.updateSelectedPrimitiveGeometry { g.copy(scalePercent = 2540f) } },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Inches → mm", style = MaterialTheme.typography.labelMedium) }
                        OutlinedButton(
                            onClick = {
                                val largest = maxOf(g.mesh.sizeX, g.mesh.sizeY, g.mesh.sizeZ).coerceAtLeast(0.01f)
                                viewModel.updateSelectedPrimitiveGeometry { g.copy(scalePercent = (200f / largest * 100f).coerceAtMost(100_000f)) }
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Fit to bed", style = MaterialTheme.typography.labelMedium) }
                        OutlinedButton(
                            onClick = { viewModel.updateSelectedPrimitiveGeometry { g.copy(scalePercent = 100f) } },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("100 %", style = MaterialTheme.typography.labelMedium) }
                    }
                }
                else -> Unit
            }
        }
    }
}

private fun mm(v: Float): String =
    if (v % 1f == 0f || v >= 20f) "${v.roundToInt()} mm" else String.format(Locale.US, "%.1f mm", v)

@Composable
private fun PrimitiveSpawnButton(
    label: String,
    icon: ImageVector,
    isHole: Boolean,
    testTagName: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = if (isHole) RubyHole else HotendOrange
    Surface(
        onClick = onClick,
        color = ForgeSurfaceHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .height(54.dp)
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .testTag(testTagName)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "+ $label",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun AiPartGeneratorSection(
    state: StudioUiState,
    viewModel: StudioViewModel
) {
    var showRawJson by remember { mutableStateOf(false) }

    Surface(
        color = ForgeSurfaceHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, TechCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = TechCyan,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = when (state.aiSettings.provider) {
                    AiProvider.BUILT_IN -> stringResource(R.string.ai_firebase_logic_label)
                    AiProvider.GEMINI_KEY -> "Using your Gemini API key (${state.aiSettings.geminiModel.ifBlank { "default model" }})"
                    AiProvider.OPENAI_COMPATIBLE -> "Using ${state.aiSettings.openAiModel.ifBlank { "your model" }} at ${state.aiSettings.openAiBaseUrl}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    AiSourceSettings(state = state, viewModel = viewModel)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = state.aiPrompt,
            onValueChange = { viewModel.updateAiPrompt(it) },
            placeholder = {
                Text(
                    "e.g. Heavy 80mm L-bracket or 40 to 25mm pipe adapter",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = HotendOrange,
                unfocusedBorderColor = ForgeOutline,
                focusedContainerColor = ForgeSurfaceHigh,
                unfocusedContainerColor = ForgeSurfaceHigh
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .testTag("ai_prompt_input")
        )

        Button(
            onClick = { viewModel.generateAiPart() },
            enabled = !state.isAiGenerating,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = HotendOrange),
            modifier = Modifier.testTag("ai_generate_button")
        ) {
            if (state.isAiGenerating) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    if (state.aiError != null) {
        Text(
            text = state.aiError,
            style = MaterialTheme.typography.bodySmall,
            color = RubyHole
        )
    }

    val quickPrompts = listOf(
        "Heavy 75mm L-bracket",
        "Project box 100x70x40mm",
        "Pipe adapter 45 to 28mm",
        "Spacer 38mm OD 18mm ID 15mm",
        "Hex collar 44mm"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        quickPrompts.forEach { sample ->
            OutlinedButton(
                onClick = { viewModel.generateAiPart(sample) },
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = sample,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    val last = state.aiLastResult
    if (last != null) {
        Surface(
            color = ForgeSurfaceHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, ForgeOutline, RoundedCornerShape(12.dp))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = last.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = HotendOrange
                        )
                        Text(
                            text = last.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { showRawJson = !showRawJson },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (showRawJson) "Hide JSON" else "JSON",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                if (showRawJson) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ForgeSurfaceHighest)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = last.rawJson,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = TechCyan
                        )
                    }
                }
            }
        }
    }
}

/** "AI source" picker: built-in Firebase AI, your own Gemini API key, or any OpenAI-compatible API. */
@Composable
private fun AiSourceSettings(state: StudioUiState, viewModel: StudioViewModel) {
    val ai = state.aiSettings
    var expanded by rememberSaveable { mutableStateOf(ai.provider != AiProvider.BUILT_IN) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("AI source: ${ai.provider.label}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(if (expanded) "Hide" else "Change", style = MaterialTheme.typography.labelMedium, color = TechCyan)
        }
        if (!expanded) return@Column

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AiProvider.entries.forEach { p ->
                FilterChip(
                    selected = ai.provider == p,
                    onClick = { viewModel.updateAiSettings { it.copy(provider = p) } },
                    label = { Text(p.label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = HotendOrangeContainer,
                        selectedLabelColor = HotendOrange
                    ),
                    modifier = Modifier.testTag("ai_provider_${p.name.lowercase()}")
                )
            }
        }

        when (ai.provider) {
            AiProvider.BUILT_IN -> Text(
                text = "Uses the app's Firebase AI setup. That only exists in builds made in AI Studio; for the GitHub APK, pick your own key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AiProvider.GEMINI_KEY -> {
                SecretField(
                    value = ai.geminiApiKey,
                    label = "Gemini API key",
                    testTagName = "ai_gemini_key_input",
                    onValueChange = { v -> viewModel.updateAiSettings { it.copy(geminiApiKey = v.trim()) } }
                )
                AiTextField(
                    value = ai.geminiModel,
                    label = "Model",
                    placeholder = "gemini-3.8-flash",
                    testTagName = "ai_gemini_model_input",
                    onValueChange = { v -> viewModel.updateAiSettings { it.copy(geminiModel = v.trim()) } }
                )
                Text(
                    text = "Get a key at aistudio.google.com/apikey. It's stored only on this phone and sent only to Google.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AiProvider.OPENAI_COMPATIBLE -> {
                AiTextField(
                    value = ai.openAiBaseUrl,
                    label = "Base URL",
                    placeholder = "https://api.openai.com/v1",
                    keyboardType = KeyboardType.Uri,
                    testTagName = "ai_openai_url_input",
                    onValueChange = { v -> viewModel.updateAiSettings { it.copy(openAiBaseUrl = v.trim()) } }
                )
                SecretField(
                    value = ai.openAiApiKey,
                    label = "API key (optional for local servers)",
                    testTagName = "ai_openai_key_input",
                    onValueChange = { v -> viewModel.updateAiSettings { it.copy(openAiApiKey = v.trim()) } }
                )
                AiTextField(
                    value = ai.openAiModel,
                    label = "Model",
                    placeholder = "e.g. gpt-4o-mini, llama3.1",
                    testTagName = "ai_openai_model_input",
                    onValueChange = { v -> viewModel.updateAiSettings { it.copy(openAiModel = v.trim()) } }
                )
                Text(
                    text = "Works with OpenAI, OpenRouter, or a local Ollama / LM Studio server (e.g. http://192.168.1.50:11434/v1). " +
                        "The key is stored only on this phone and sent only to that URL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AiTextField(
    value: String,
    label: String,
    placeholder: String,
    testTagName: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HotendOrange,
            unfocusedBorderColor = ForgeOutline,
            focusedContainerColor = ForgeSurfaceHigh,
            unfocusedContainerColor = ForgeSurfaceHigh
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTagName)
    )
}

/** Masked text field for API keys, with a show/hide toggle. */
@Composable
private fun SecretField(value: String, label: String, testTagName: String, onValueChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "Hide key" else "Show key"
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HotendOrange,
            unfocusedBorderColor = ForgeOutline,
            focusedContainerColor = ForgeSurfaceHigh,
            unfocusedContainerColor = ForgeSurfaceHigh
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTagName)
    )
}
