package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ForgeOutline
import com.example.ui.theme.ForgeSurfaceHigh
import com.example.ui.theme.ForgeSurfaceHighest
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@Composable
fun ParameterSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    accentColor: Color = HotendOrange,
    testTagName: String = ""
) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        var text by remember {
            mutableStateOf(if (value % 1f == 0f) value.toInt().toString() else String.format(java.util.Locale.US, "%.2f", value))
        }
        val parsed = text.replace(',', '.').toFloatOrNull()
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = String.format(java.util.Locale.US, "Allowed: %s – %s", trimNum(valueRange.start), trimNum(valueRange.endInclusive)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsed != null,
                    onClick = {
                        parsed?.let { onValueChange(it.coerceIn(valueRange.start, valueRange.endInclusive)) }
                        editing = false
                    }
                ) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Tap the value to type an exact number (clamped to the slider's range).
            Surface(
                color = ForgeSurfaceHighest,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .border(1.dp, ForgeOutline, RoundedCornerShape(6.dp))
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { editing = true }
            ) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = accentColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = ForgeSurfaceHighest
            ),
            modifier = if (testTagName.isNotEmpty()) {
                Modifier.fillMaxWidth().testTag(testTagName)
            } else {
                Modifier.fillMaxWidth()
            }
        )
    }
}

private fun trimNum(v: Float): String =
    if (v % 1f == 0f) v.toInt().toString() else String.format(java.util.Locale.US, "%.2f", v)

@Composable
fun ThermalArcGauge(
    title: String,
    currentTempC: Float,
    targetTempC: Float,
    maxTempC: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val fraction = (currentTempC / maxTempC).coerceIn(0f, 1f)
    val targetFraction = (targetTempC / maxTempC).coerceIn(0f, 1f)

    Surface(
        color = ForgeSurfaceHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .border(1.dp, ForgeOutline, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(118.dp)
            ) {
                Canvas(modifier = Modifier.size(118.dp)) {
                    val strokeW = 10.dp.toPx()
                    val pad = strokeW / 2f + 4.dp.toPx()
                    val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                    val topLeft = Offset(pad, pad)

                    // Background track (240 deg sweep from 150 deg)
                    drawArc(
                        color = ForgeSurfaceHighest,
                        startAngle = 150f,
                        sweepAngle = 240f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    )

                    // Target indicator faint arc
                    if (targetFraction > 0.01f) {
                        drawArc(
                            color = accentColor.copy(alpha = 0.24f),
                            startAngle = 150f,
                            sweepAngle = 240f * targetFraction,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                    }

                    // Active live temperature arc
                    if (fraction > 0.01f) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(accentColor.copy(alpha = 0.65f), accentColor, accentColor)
                            ),
                            startAngle = 150f,
                            sweepAngle = 240f * fraction,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = String.format(Locale.US, "%.0f°", currentTempC),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = String.format(Locale.US, "TGT %.0f°C", targetTempC),
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor
                    )
                }
            }
        }
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        color = ForgeSurfaceHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, ForgeOutline, RoundedCornerShape(16.dp))
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

fun formatDuration(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}
