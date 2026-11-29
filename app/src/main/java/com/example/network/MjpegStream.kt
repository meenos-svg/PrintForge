package com.example.network

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Reads an MJPEG (multipart/x-mixed-replace) camera stream such as
 * `http://<printer-ip>:8080/?action=stream` and emits each decoded JPEG frame.
 *
 * Frames are found by their JPEG start (FF D8) and end (FF D9) markers, so it works whatever
 * multipart boundary the camera server uses.
 */
object MjpegStream {

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private const val MAX_FRAME_BYTES = 4 * 1024 * 1024

    fun frames(url: String): Flow<ImageBitmap> = flow {
        val response = client.newCall(Request.Builder().url(url).build()).execute()
        try {
            if (!response.isSuccessful) throw IOException("Camera returned HTTP ${response.code}")
            val input = response.body?.byteStream() ?: throw IOException("Camera sent no data")
            val buf = ByteArray(16 * 1024)
            val frame = ByteArrayOutputStream(128 * 1024)
            var inFrame = false
            var prev = -1
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) throw IOException("Camera stream ended")
                for (i in 0 until n) {
                    val b = buf[i].toInt() and 0xFF
                    if (!inFrame) {
                        if (prev == 0xFF && b == 0xD8) {
                            inFrame = true
                            frame.reset()
                            frame.write(0xFF)
                            frame.write(0xD8)
                        }
                    } else {
                        frame.write(b)
                        if (prev == 0xFF && b == 0xD9) {
                            inFrame = false
                            val bytes = frame.toByteArray()
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { emit(it.asImageBitmap()) }
                        } else if (frame.size() > MAX_FRAME_BYTES) {
                            inFrame = false // corrupt stream; resync on the next start marker
                        }
                    }
                    prev = b
                }
            }
        } finally {
            response.close()
        }
    }.flowOn(Dispatchers.IO)
}
