package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.PrinterRunState
import com.example.network.FlashForgeHttpClient
import com.example.ui.components.MjpegCameraView
import com.example.ui.components.SectionCard
import com.example.ui.components.ThermalArcGauge
import com.example.ui.components.formatDuration
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.EmeraldContainer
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
import com.example.viewmodel.StudioUiState
import com.example.viewmodel.StudioViewModel
import java.util.Locale

@Composable
fun PrinterTabScreen(
    state: StudioUiState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier,
    onSendGcodeFileClick: () -> Unit = {}
) {
    val cfg = state.printerConfig
    val tel = state.telemetry
    val slice = state.sliceResult

    var confirmCancel by remember { mutableStateOf(false) }
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("Cancel the print?") },
            text = { Text("The current job on the printer will stop and can't be resumed.") },
            confirmButton = {
                TextButton(onClick = { confirmCancel = false; viewModel.stopPrintJob() }) {
                    Text("Cancel print", color = RubyHole)
                }
            },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep printing") } }
        )
    }

    val statusColor = when (tel.runState) {
        PrinterRunState.IDLE, PrinterRunState.PRINTING -> EmeraldReady
        PrinterRunState.CONNECTING, PrinterRunState.HEATING, PrinterRunState.PAUSED -> AmberWarn
        PrinterRunState.ERROR -> RubyHole
        PrinterRunState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ForgeCharcoal)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header + Status Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "PRINTER CONTROL",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (tel.printerStatus.isNotBlank()) "${tel.machineName} • ${tel.printerStatus}" else tel.machineName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                color = statusColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.border(1.dp, statusColor.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = tel.runState.label.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor
                    )
                }
            }
        }

        // Live Nozzle & Bed Temperature Gauges
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ThermalArcGauge(
                title = "Nozzle",
                currentTempC = tel.nozzleTempC,
                targetTempC = tel.nozzleTargetC,
                maxTempC = 300f,
                accentColor = HotendOrange,
                modifier = Modifier.weight(1f)
            )
            ThermalArcGauge(
                title = "Build Bed",
                currentTempC = tel.bedTempC,
                targetTempC = tel.bedTargetC,
                maxTempC = 120f,
                accentColor = TechCyan,
                modifier = Modifier.weight(1f)
            )
        }

        // Live job progress from /detail
        if (tel.isConnected && (tel.runState == PrinterRunState.PRINTING || tel.runState == PrinterRunState.PAUSED ||
                tel.runState == PrinterRunState.HEATING)
        ) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tel.printFileName.ifBlank { "Current job" },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${tel.progressPercent}%",
                            style = MaterialTheme.typography.titleSmall,
                            color = HotendOrange
                        )
                    }
                    LinearProgressIndicator(
                        progress = { tel.progressPercent / 100f },
                        color = HotendOrange,
                        trackColor = ForgeSurfaceHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    if (tel.totalLayers > 0) {
                        Text(
                            text = "Layer ${tel.printLayer} / ${tel.totalLayers}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Optional MJPEG camera (5M Pro / add-on camera)
        if (tel.isConnected && cfg.cameraEnabled) {
            val camUrl = tel.cameraStreamUrl.ifBlank { FlashForgeHttpClient.defaultCameraUrl(cfg.ip) }
            MjpegCameraView(
                url = camUrl,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, ForgeOutline, RoundedCornerShape(14.dp))
                    .testTag("printer_camera")
            )
        }

        // Hardware Controls: Home / LED / Pause / Stop
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Machine Controls",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MachineControlButton(
                        label = "Home",
                        icon = Icons.Rounded.Home,
                        accentColor = TechCyan,
                        active = false,
                        contentDesc = stringResource(R.string.cd_home_printer),
                        testTagName = "printer_control_home",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.sendHomeCommand() }
                    )
                    MachineControlButton(
                        label = if (tel.ledEnabled) "LED On" else "LED",
                        icon = Icons.Rounded.Lightbulb,
                        accentColor = AmberWarn,
                        active = tel.ledEnabled,
                        contentDesc = stringResource(R.string.cd_toggle_led),
                        testTagName = "printer_control_led",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.togglePrinterLed() }
                    )
                    MachineControlButton(
                        label = if (tel.runState == PrinterRunState.PAUSED) "Resume" else "Pause",
                        icon = if (tel.runState == PrinterRunState.PAUSED) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        accentColor = HotendOrange,
                        active = tel.runState == PrinterRunState.PAUSED,
                        contentDesc = stringResource(R.string.cd_pause_print),
                        testTagName = "printer_control_pause",
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.togglePauseResumePrint() }
                    )
                    MachineControlButton(
                        label = "Cancel",
                        icon = Icons.Rounded.Stop,
                        accentColor = RubyHole,
                        active = false,
                        contentDesc = stringResource(R.string.cd_stop_print),
                        testTagName = "printer_control_stop",
                        modifier = Modifier.weight(1f),
                        onClick = { confirmCancel = true }
                    )
                }
            }
        }

        // Send & Print G-Code Card
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Print Queue",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = slice?.jobName ?: "No G-Code sliced",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (slice != null) EmeraldReady else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (slice != null) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s  •  %.1f g  •  %d layers  •  %.1f KB",
                            formatDuration(slice.estimatedSeconds),
                            slice.filamentWeightGrams,
                            slice.layerCount,
                            slice.gcode.length / 1024f
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "Generate G-Code in the Slice tab, or print a .gcode file from your phone below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (tel.uploadProgress != null) {
                    LinearProgressIndicator(
                        progress = { tel.uploadProgress },
                        color = HotendOrange,
                        trackColor = ForgeSurfaceHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                }

                Button(
                    onClick = { viewModel.sendAndPrintSlicedGcode() },
                    enabled = !state.isSendingJob && slice != null,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(vertical = 15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HotendOrange,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("send_print_gcode_button")
                ) {
                    if (state.isSendingJob) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Uploading to Printer...", style = MaterialTheme.typography.titleSmall)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.RocketLaunch,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.send_and_print),
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }

                // G-code sliced in another app (OrcaSlicer, Orca-Flashforge, ...)
                OutlinedButton(
                    onClick = onSendGcodeFileClick,
                    enabled = tel.isConnected && !state.isSendingJob,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("send_gcode_file_button")
                ) {
                    Text("Print a .gcode file from this phone", style = MaterialTheme.typography.labelMedium)
                }

                tel.lastUploadedFile?.let { file ->
                    OutlinedButton(
                        onClick = { viewModel.reprintLastUpload() },
                        enabled = tel.isConnected && !state.isSendingJob,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reprint_button")
                    ) {
                        Text("Print $file again (already on printer)", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Wi-Fi LAN Connection Panel
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (tel.isConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = if (tel.isConnected) EmeraldReady else TechCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Wi-Fi LAN Connection",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = "HTTP :${FlashForgeHttpClient.PORT}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = cfg.ip,
                    onValueChange = { v -> viewModel.updatePrinterConfig { it.copy(ip = v.trim()) } },
                    label = { Text("Printer IP") },
                    placeholder = { Text("192.168.1.100") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    colors = printerFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("printer_ip_input")
                )

                // Serial Number & Check Code Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = cfg.serialNumber,
                        onValueChange = { v -> viewModel.updatePrinterConfig { it.copy(serialNumber = v) } },
                        label = { Text("Serial Number") },
                        placeholder = { Text("SN...") },
                        singleLine = true,
                        colors = printerFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .testTag("printer_serial_input")
                    )
                    OutlinedTextField(
                        value = cfg.checkCode,
                        onValueChange = { v -> viewModel.updatePrinterConfig { it.copy(checkCode = v) } },
                        label = { Text("Check Code") },
                        placeholder = { Text("8-digit") },
                        singleLine = true,
                        colors = printerFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("printer_checkcode_input")
                    )
                }

                Text(
                    text = "Find these on the printer: Settings → Network → LAN-only mode. Stored only on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SettingSwitchRow(
                    title = "Level bed before print",
                    checked = cfg.levelBeforePrint,
                    testTagName = "level_before_print_toggle",
                    onCheckedChange = { c -> viewModel.updatePrinterConfig { it.copy(levelBeforePrint = c) } }
                )
                SettingSwitchRow(
                    title = "Camera view (:${FlashForgeHttpClient.CAMERA_PORT}/?action=stream)",
                    checked = cfg.cameraEnabled,
                    testTagName = "camera_toggle",
                    onCheckedChange = { c -> viewModel.updatePrinterConfig { it.copy(cameraEnabled = c) } }
                )

                Text(
                    text = tel.statusNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tel.runState == PrinterRunState.ERROR) RubyHole else MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (tel.isConnected) {
                    OutlinedButton(
                        onClick = { viewModel.connectOrDisconnectPrinter() },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("printer_connect_button")
                    ) {
                        Text("Disconnect LAN Printer", style = MaterialTheme.typography.titleSmall, color = RubyHole)
                    }
                } else {
                    Button(
                        onClick = { viewModel.connectOrDisconnectPrinter() },
                        enabled = tel.runState != PrinterRunState.CONNECTING,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TechCyan,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("printer_connect_button")
                    ) {
                        if (tel.runState == PrinterRunState.CONNECTING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Connecting...", style = MaterialTheme.typography.titleSmall)
                        } else {
                            Text("Connect over Wi-Fi LAN", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }

        // LAN M-Code Console Log
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = TechCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "LAN Console",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ForgeSurface)
                        .border(1.dp, ForgeOutline, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    if (tel.logs.isEmpty()) {
                        Text(
                            text = "No requests yet. PrintForge talks to the printer's HTTP API on port 8898.",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            tel.logs.takeLast(8).forEach { entry ->
                                val tagColor = when (entry.direction) {
                                    "TX" -> HotendOrange
                                    "RX" -> EmeraldReady
                                    "ERR" -> RubyHole
                                    else -> TechCyan
                                }
                                Text(
                                    text = "[${entry.timestamp}] ${entry.direction}: ${entry.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = tagColor
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun MachineControlButton(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    active: Boolean,
    contentDesc: String,
    testTagName: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = when {
        active -> accentColor.copy(alpha = 0.22f)
        accentColor == RubyHole -> RubyContainer.copy(alpha = 0.7f)
        else -> ForgeSurface
    }
    Surface(
        onClick = onClick,
        color = bg,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .height(74.dp)
            .border(
                width = 1.dp,
                color = if (active) accentColor else accentColor.copy(alpha = 0.45f),
                shape = RoundedCornerShape(14.dp)
            )
            .testTag(testTagName)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(6.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    testTagName: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = HotendOrange),
            modifier = Modifier.testTag(testTagName)
        )
    }
}

@Composable
private fun printerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = HotendOrange,
    unfocusedBorderColor = ForgeOutline,
    focusedContainerColor = ForgeSurface,
    unfocusedContainerColor = ForgeSurface,
    focusedLabelColor = HotendOrange
)
