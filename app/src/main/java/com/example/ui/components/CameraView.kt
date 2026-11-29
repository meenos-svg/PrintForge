package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.example.network.MjpegStream
import com.example.ui.theme.ForgeSurface
import com.example.ui.theme.HotendOrange
import com.example.ui.theme.RubyHole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Live MJPEG camera view. Reconnects every few seconds if the stream drops, and stops
 * streaming as soon as it leaves the screen.
 */
@Composable
fun MjpegCameraView(url: String, modifier: Modifier = Modifier) {
    var frame by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var error by remember(url) { mutableStateOf<String?>(null) }

    LaunchedEffect(url) {
        while (true) {
            try {
                MjpegStream.frames(url).collect {
                    frame = it
                    error = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Camera unavailable"
            }
            delay(3_000)
        }
    }

    Box(modifier = modifier.background(ForgeSurface), contentAlignment = Alignment.Center) {
        val f = frame
        if (f != null) {
            Image(bitmap = f, contentDescription = "Printer camera", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else if (error == null) {
            CircularProgressIndicator(color = HotendOrange)
        }
        error?.let {
            Text(
                text = "Camera: $it\n$url",
                style = MaterialTheme.typography.labelSmall,
                color = RubyHole,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            )
        }
    }
}
