package com.example.network

import com.example.model.PrinterConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Live status parsed from `POST /detail`. */
data class PrinterStatus(
    val machineName: String,
    /** Raw firmware state: ready, busy, heating, printing, pausing, paused, completed, error, ... */
    val status: String,
    val nozzleTempC: Float?,
    val nozzleTargetC: Float?,
    val bedTempC: Float?,
    val bedTargetC: Float?,
    val progressPercent: Int,
    val printLayer: Int,
    val totalLayers: Int,
    val printFileName: String,
    val lightOn: Boolean?,
    val cameraStreamUrl: String
)

sealed interface PrinterActionResult {
    data class Success(val message: String, val status: PrinterStatus? = null) : PrinterActionResult
    data class Failure(val reason: String) : PrinterActionResult
}

interface PrinterClient {
    suspend fun connect(config: PrinterConfig): PrinterActionResult
    fun disconnect()
    suspend fun pollStatus(): PrinterActionResult
    suspend fun setLight(on: Boolean): PrinterActionResult
    suspend fun pausePrint(): PrinterActionResult
    suspend fun resumePrint(): PrinterActionResult
    suspend fun cancelPrint(): PrinterActionResult
    suspend fun homeAxes(): PrinterActionResult
    suspend fun uploadAndPrint(
        fileName: String,
        gcode: ByteArray,
        printNow: Boolean,
        levelBeforePrint: Boolean,
        onProgress: (Float) -> Unit
    ): PrinterActionResult
    suspend fun printStoredFile(fileName: String, levelBeforePrint: Boolean): PrinterActionResult
}

/**
 * Flashforge Adventurer 5M / 5M Pro LAN-mode client for the HTTP API on port 8898.
 *
 * Every call authenticates with the printer's serial number and check code (shown on the
 * printer under Settings → Network → LAN-only mode). The legacy TCP port 8899 and its
 * `~M601` control lock are deliberately not used.
 *
 * Endpoint reference: community docs at github.com/Parallel-7/flashforge-api-docs (HTTP REST API).
 */
class FlashForgeHttpClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()
) : PrinterClient {

    @Volatile
    private var config: PrinterConfig? = null

    private val uploadHttp: OkHttpClient by lazy {
        http.newBuilder()
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
    }

    override suspend fun connect(config: PrinterConfig): PrinterActionResult {
        val ip = config.ip.trim()
        if (ip.isEmpty()) return PrinterActionResult.Failure("Enter the printer's IP address.")
        if (config.serialNumber.isBlank() || config.checkCode.isBlank()) {
            return PrinterActionResult.Failure(
                "Serial number and check code are required (printer: Settings → Network → LAN-only mode)."
            )
        }
        this.config = config.copy(ip = ip, serialNumber = config.serialNumber.trim(), checkCode = config.checkCode.trim())
        val result = pollStatus()
        if (result is PrinterActionResult.Failure) this.config = null
        return when (result) {
            is PrinterActionResult.Success -> result.copy(message = "Connected to ${result.status?.machineName ?: ip} on $ip:$PORT")
            else -> result
        }
    }

    override fun disconnect() {
        config = null
    }

    override suspend fun pollStatus(): PrinterActionResult = call { cfg ->
        val json = postJson(cfg, "/detail", authBody(cfg))
        val d = json.optJSONObject("detail") ?: throw IOException("Printer reply had no 'detail' object")
        PrinterActionResult.Success("Status updated", parseDetail(d, cfg))
    }

    override suspend fun setLight(on: Boolean) =
        control("lightControl_cmd", JSONObject().put("status", if (on) "open" else "close"), if (on) "Light on" else "Light off")

    override suspend fun pausePrint() = jobControl("pause", "Print paused")

    override suspend fun resumePrint() = jobControl("continue", "Print resumed")

    override suspend fun cancelPrint() = jobControl("cancel", "Print cancelled")

    /**
     * The 5M HTTP API has no home command, so this uploads a one-line `G28` job and starts it.
     * Refused while a print is running.
     */
    override suspend fun homeAxes(): PrinterActionResult {
        val status = (pollStatus() as? PrinterActionResult.Success)?.status
            ?: return PrinterActionResult.Failure("Printer not reachable.")
        if (status.status.lowercase() !in IDLE_STATES) {
            return PrinterActionResult.Failure("Can't home while the printer is '${status.status}'.")
        }
        val res = uploadAndPrint(HOME_JOB_NAME, "G28\n".toByteArray(), printNow = true, levelBeforePrint = false) {}
        return if (res is PrinterActionResult.Success) PrinterActionResult.Success("Homing all axes (G28)") else res
    }

    override suspend fun uploadAndPrint(
        fileName: String,
        gcode: ByteArray,
        printNow: Boolean,
        levelBeforePrint: Boolean,
        onProgress: (Float) -> Unit
    ): PrinterActionResult = call { cfg ->
        val name = safeFileName(fileName)
        val filePart = ProgressBody(gcode, "application/octet-stream".toMediaType(), onProgress)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("gcodeFile", name, filePart)
            .build()
        val request = Request.Builder()
            .url(url(cfg, "/uploadGcode"))
            .headers(
                Headers.Builder()
                    .add("serialNumber", cfg.serialNumber)
                    .add("checkCode", cfg.checkCode)
                    .add("fileSize", gcode.size.toString())
                    .add("printNow", if (printNow) "1" else "0")
                    .add("levelingBeforePrint", if (levelBeforePrint) "1" else "0")
                    .build()
            )
            .post(body)
            .build()
        val json = execute(uploadHttp, request)
        checkCode(json)
        onProgress(1f)
        PrinterActionResult.Success(
            if (printNow) "Uploaded $name (${gcode.size / 1024} KB) and started printing"
            else "Uploaded $name (${gcode.size / 1024} KB)"
        )
    }

    override suspend fun printStoredFile(fileName: String, levelBeforePrint: Boolean): PrinterActionResult = call { cfg ->
        val body = authBody(cfg)
            .put("fileName", safeFileName(fileName))
            .put("levelingBeforePrint", levelBeforePrint)
        postJson(cfg, "/printGcode", body)
        PrinterActionResult.Success("Started ${safeFileName(fileName)}")
    }

    // ---------------------------------------------------------------------------------------

    private suspend fun jobControl(action: String, label: String) =
        control("jobCtl_cmd", JSONObject().put("jobID", "").put("action", action), label)

    private suspend fun control(cmd: String, args: JSONObject, label: String): PrinterActionResult = call { cfg ->
        val body = authBody(cfg).put("payload", JSONObject().put("cmd", cmd).put("args", args))
        postJson(cfg, "/control", body)
        PrinterActionResult.Success(label)
    }

    private suspend fun call(block: (PrinterConfig) -> PrinterActionResult): PrinterActionResult {
        val cfg = config ?: return PrinterActionResult.Failure("Not connected — tap Connect first.")
        return withContext(Dispatchers.IO) {
            try {
                block(cfg)
            } catch (e: PrinterApiException) {
                PrinterActionResult.Failure(e.message ?: "Printer rejected the request")
            } catch (e: IOException) {
                PrinterActionResult.Failure("Can't reach ${cfg.ip}:$PORT — ${e.message ?: e.javaClass.simpleName}")
            } catch (e: org.json.JSONException) {
                PrinterActionResult.Failure("Unexpected reply from printer: ${e.message}")
            }
        }
    }

    private fun authBody(cfg: PrinterConfig) = JSONObject()
        .put("serialNumber", cfg.serialNumber)
        .put("checkCode", cfg.checkCode)

    private fun url(cfg: PrinterConfig, path: String) = "http://${cfg.ip}:$PORT$path"

    private fun postJson(cfg: PrinterConfig, path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(url(cfg, path))
            .post(body.toString().toRequestBody(JSON))
            .build()
        val json = execute(http, request)
        checkCode(json)
        return json
    }

    private fun execute(client: OkHttpClient, request: Request): JSONObject {
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw PrinterApiException("HTTP ${resp.code} from printer")
            return JSONObject(text.ifBlank { "{}" })
        }
    }

    private fun checkCode(json: JSONObject) {
        val code = json.optInt("code", 0)
        if (code == 0) return
        val msg = json.optString("message").ifBlank { null }
        throw PrinterApiException(
            when (code) {
                2 -> "Invalid parameter${msg?.let { ": $it" } ?: ""}"
                3 -> "Unauthorized — check the serial number and check code."
                4 -> "Not found${msg?.let { ": $it" } ?: ""}"
                5 -> "Printer is busy — try again in a moment."
                else -> "Printer error $code${msg?.let { ": $it" } ?: ""}"
            }
        )
    }

    private fun parseDetail(d: JSONObject, cfg: PrinterConfig): PrinterStatus {
        fun temp(key: String): Float? = d.optDouble(key, Double.NaN).takeIf { !it.isNaN() }?.toFloat()
        val progress = d.optDouble("printProgress", 0.0)
        return PrinterStatus(
            machineName = d.optString("name").ifBlank { "Adventurer 5M (${cfg.ip})" },
            status = d.optString("status").ifBlank { "unknown" },
            // Single-nozzle 5M reports its hotend on the "right" channel.
            nozzleTempC = temp("rightTemp") ?: temp("leftTemp"),
            nozzleTargetC = temp("rightTargetTemp") ?: temp("leftTargetTemp"),
            bedTempC = temp("platTemp"),
            bedTargetC = temp("platTargetTemp"),
            progressPercent = (if (progress <= 1.0) progress * 100.0 else progress).toInt().coerceIn(0, 100),
            printLayer = d.optInt("printLayer", 0),
            totalLayers = d.optInt("targetPrintLayer", 0),
            printFileName = d.optString("printFileName"),
            lightOn = when (d.optString("lightStatus")) {
                "open" -> true
                "close" -> false
                else -> null
            },
            cameraStreamUrl = d.optString("cameraStreamUrl")
        )
    }

    private fun safeFileName(name: String): String {
        val base = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
        return if (base.endsWith(".gcode", ignoreCase = true)) base else "$base.gcode"
    }

    /** Request body that reports upload progress as bytes are written to the socket. */
    private class ProgressBody(
        private val bytes: ByteArray,
        private val type: MediaType,
        private val onProgress: (Float) -> Unit
    ) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = bytes.size.toLong()
        override fun writeTo(sink: BufferedSink) {
            var offset = 0
            val total = bytes.size.coerceAtLeast(1)
            while (offset < bytes.size) {
                val n = minOf(CHUNK, bytes.size - offset)
                sink.write(bytes, offset, n)
                offset += n
                onProgress(offset.toFloat() / total * 0.98f)
            }
        }
    }

    private class PrinterApiException(message: String) : Exception(message)

    companion object {
        const val PORT = 8898
        const val CAMERA_PORT = 8080
        private const val CHUNK = 16 * 1024
        private const val HOME_JOB_NAME = "printforge_home.gcode"
        private val JSON = "application/json".toMediaType()
        private val IDLE_STATES = setOf("ready", "completed", "cancel", "idle")

        /** Default MJPEG stream served by the 5M Pro / add-on camera. */
        fun defaultCameraUrl(ip: String) = "http://${ip.trim()}:$CAMERA_PORT/?action=stream"
    }
}
