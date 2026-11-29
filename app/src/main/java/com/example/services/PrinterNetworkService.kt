package com.example.services

import com.example.model.PrinterConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

data class PrinterStatusSnapshot(
    val machineName: String? = null,
    val nozzleTempC: Float? = null,
    val nozzleTargetC: Float? = null,
    val bedTempC: Float? = null,
    val bedTargetC: Float? = null,
    val progressPercent: Int? = null,
    val rawResponse: String = ""
)

sealed interface PrinterActionResult {
    data class Success(val message: String, val snapshot: PrinterStatusSnapshot? = null) : PrinterActionResult
    data class Failure(val reason: String) : PrinterActionResult
}

/**
 * Modular Wi-Fi LAN printer client supporting FlashForge/Adventurer TCP M-Code (port 8899)
 * and HTTP LAN API (port 8898 with Serial Number & Check Code).
 */
interface PrinterNetworkClient {
    suspend fun connect(config: PrinterConfig): PrinterActionResult
    suspend fun disconnect(): PrinterActionResult
    suspend fun pollStatus(): PrinterActionResult
    suspend fun homeAll(): PrinterActionResult
    suspend fun setLed(enabled: Boolean): PrinterActionResult
    suspend fun pausePrint(): PrinterActionResult
    suspend fun resumePrint(): PrinterActionResult
    suspend fun stopPrint(): PrinterActionResult
    suspend fun sendAndPrintGcode(
        filename: String,
        gcode: String,
        onProgress: (Float) -> Unit
    ): PrinterActionResult
}

class LanPrinterNetworkService : PrinterNetworkClient {

    private val ioMutex = Mutex()
    private var activeConfig: PrinterConfig? = null
    private var socket: Socket? = null
    private var writer: OutputStreamWriter? = null
    private var reader: BufferedReader? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun connect(config: PrinterConfig): PrinterActionResult = withContext(Dispatchers.IO) {
        val cleanIp = config.ip.trim()
        if (cleanIp.isEmpty()) {
            return@withContext PrinterActionResult.Failure("Printer IP address is required.")
        }
        if (config.port !in 1..65535) {
            return@withContext PrinterActionResult.Failure("Port must be between 1 and 65535.")
        }

        ioMutex.withLock {
            closeSocketQuietly()
            activeConfig = config.copy(ip = cleanIp)

            if (config.port == 8898) {
                // FlashForge 5M / Adventurer HTTP LAN API (port 8898) using Serial Number + Check Code
                return@withLock tryHttpDetail(config.copy(ip = cleanIp))
            }

            // Standard FlashForge / Marlin TCP M-Code socket (default port 8899)
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanIp, config.port), 4000)
                sock.soTimeout = 4000
                socket = sock
                writer = OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8)
                reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))

                val handshake = sendTcpCommandLocked("~M601 S1")
                val info = sendTcpCommandLocked("~M115")
                val temps = sendTcpCommandLocked("~M105")
                val parsed = parseTemperatures(temps).copy(
                    machineName = parseMachineName(info) ?: "LAN Printer ($cleanIp)"
                )
                PrinterActionResult.Success(
                    message = "Connected to $cleanIp:${config.port} ($handshake)",
                    snapshot = parsed
                )
            } catch (e: Exception) {
                closeSocketQuietly()
                activeConfig = null
                PrinterActionResult.Failure(
                    "Unable to reach $cleanIp:${config.port} — ${e.localizedMessage ?: "connection refused / timed out"}"
                )
            }
        }
    }

    override suspend fun disconnect(): PrinterActionResult = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            try {
                if (socket?.isConnected == true) {
                    sendTcpCommandLocked("~M602")
                }
            } catch (_: Exception) {
                // Ignore disconnect flush failures
            }
            closeSocketQuietly()
            activeConfig = null
            PrinterActionResult.Success("Disconnected from LAN printer.")
        }
    }

    override suspend fun pollStatus(): PrinterActionResult = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val cfg = activeConfig ?: return@withLock PrinterActionResult.Failure("Not connected.")
            if (cfg.port == 8898) {
                return@withLock tryHttpDetail(cfg)
            }
            try {
                val m105 = sendTcpCommandLocked("~M105")
                val m27 = sendTcpCommandLocked("~M27")
                val snap = parseTemperatures(m105).copy(
                    progressPercent = parseProgress(m27),
                    rawResponse = "$m105 | $m27"
                )
                PrinterActionResult.Success("Telemetry updated", snap)
            } catch (e: Exception) {
                PrinterActionResult.Failure("Telemetry poll failed: ${e.localizedMessage ?: "socket error"}")
            }
        }
    }

    override suspend fun homeAll(): PrinterActionResult = sendSimpleControl(
        tcpCommand = "~G28",
        httpEndpoint = "/control",
        httpCmd = "home",
        label = "Home all axes (G28)"
    )

    override suspend fun setLed(enabled: Boolean): PrinterActionResult = sendSimpleControl(
        tcpCommand = if (enabled) "~M146 r255 g255 b255 F0" else "~M146 r0 g0 b0 F0",
        httpEndpoint = "/control",
        httpCmd = if (enabled) "lightControl_cmd:on" else "lightControl_cmd:off",
        label = if (enabled) "Chamber LED ON (M146)" else "Chamber LED OFF (M146)"
    )

    override suspend fun pausePrint(): PrinterActionResult = sendSimpleControl(
        tcpCommand = "~M25",
        httpEndpoint = "/control",
        httpCmd = "jobControl_cmd:pause",
        label = "Pause print (M25)"
    )

    override suspend fun resumePrint(): PrinterActionResult = sendSimpleControl(
        tcpCommand = "~M24",
        httpEndpoint = "/control",
        httpCmd = "jobControl_cmd:continue",
        label = "Resume print (M24)"
    )

    override suspend fun stopPrint(): PrinterActionResult = sendSimpleControl(
        tcpCommand = "~M26",
        httpEndpoint = "/control",
        httpCmd = "jobControl_cmd:cancel",
        label = "Stop print (M26)"
    )

    override suspend fun sendAndPrintGcode(
        filename: String,
        gcode: String,
        onProgress: (Float) -> Unit
    ): PrinterActionResult = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val cfg = activeConfig ?: return@withLock PrinterActionResult.Failure(
                "Connect to a LAN printer first before sending G-Code."
            )
            val safeName = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .let { if (it.endsWith(".gcode")) it else "$it.gcode" }
            val bytes = gcode.toByteArray(Charsets.UTF_8)

            if (cfg.port == 8898) {
                return@withLock tryHttpUploadAndPrint(cfg, safeName, bytes, onProgress)
            }

            try {
                val sock = socket ?: return@withLock PrinterActionResult.Failure("TCP socket closed.")
                val out = sock.getOutputStream()

                // FlashForge TCP file transfer handshake: ~M28 <size> 0:/user/<name>
                sendTcpCommandLocked("~M28 ${bytes.size} 0:/user/$safeName")
                val chunkSize = 4096
                var sent = 0
                while (sent < bytes.size) {
                    val len = minOf(chunkSize, bytes.size - sent)
                    out.write(bytes, sent, len)
                    out.flush()
                    sent += len
                    onProgress(sent.toFloat() / bytes.size.coerceAtLeast(1))
                }
                sendTcpCommandLocked("~M29")
                val startResp = sendTcpCommandLocked("~M23 0:/user/$safeName")
                onProgress(1f)
                PrinterActionResult.Success("Uploaded $safeName (${bytes.size / 1024} KB) and started print: $startResp")
            } catch (e: Exception) {
                PrinterActionResult.Failure("G-Code transfer failed: ${e.localizedMessage ?: "network error"}")
            }
        }
    }

    private suspend fun sendSimpleControl(
        tcpCommand: String,
        httpEndpoint: String,
        httpCmd: String,
        label: String
    ): PrinterActionResult = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val cfg = activeConfig ?: return@withLock PrinterActionResult.Failure(
                "Printer offline — connect via Wi-Fi LAN first."
            )
            if (cfg.port == 8898) {
                return@withLock tryHttpControl(cfg, httpEndpoint, httpCmd, label)
            }
            try {
                val response = sendTcpCommandLocked(tcpCommand)
                PrinterActionResult.Success("$label -> $response")
            } catch (e: Exception) {
                PrinterActionResult.Failure("$label failed: ${e.localizedMessage ?: "socket error"}")
            }
        }
    }

    private fun tryHttpDetail(cfg: PrinterConfig): PrinterActionResult {
        return try {
            val payload = JSONObject().apply {
                put("serialNumber", cfg.serialNumber)
                put("checkCode", cfg.checkCode)
            }.toString()
            val req = Request.Builder()
                .url("http://${cfg.ip}:${cfg.port}/detail")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return PrinterActionResult.Failure("HTTP ${resp.code} from ${cfg.ip}:${cfg.port}")
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                val detail = json?.optJSONObject("detail")
                val snapshot = PrinterStatusSnapshot(
                    machineName = detail?.optString("name")?.ifBlank { null } ?: "LAN Printer (${cfg.ip})",
                    nozzleTempC = detail?.optDouble("nozzleTemp")?.takeIf { !it.isNaN() }?.toFloat(),
                    nozzleTargetC = detail?.optDouble("nozzleTargetTemp")?.takeIf { !it.isNaN() }?.toFloat(),
                    bedTempC = detail?.optDouble("platTemp")?.takeIf { !it.isNaN() }?.toFloat(),
                    bedTargetC = detail?.optDouble("platTargetTemp")?.takeIf { !it.isNaN() }?.toFloat(),
                    progressPercent = detail?.optInt("printProgress", 0),
                    rawResponse = body.take(160)
                )
                PrinterActionResult.Success("Connected via HTTP LAN API (${cfg.ip}:${cfg.port})", snapshot)
            }
        } catch (e: Exception) {
            activeConfig = null
            PrinterActionResult.Failure(
                "HTTP LAN connection to ${cfg.ip}:${cfg.port} failed — ${e.localizedMessage ?: "unreachable"}"
            )
        }
    }

    private fun tryHttpControl(
        cfg: PrinterConfig,
        endpoint: String,
        command: String,
        label: String
    ): PrinterActionResult {
        return try {
            val payload = JSONObject().apply {
                put("serialNumber", cfg.serialNumber)
                put("checkCode", cfg.checkCode)
                put("payload", JSONObject().put("cmd", command))
            }.toString()
            val req = Request.Builder()
                .url("http://${cfg.ip}:${cfg.port}$endpoint")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PrinterActionResult.Success("$label sent (HTTP ${resp.code})")
                } else {
                    PrinterActionResult.Failure("$label rejected (HTTP ${resp.code})")
                }
            }
        } catch (e: Exception) {
            PrinterActionResult.Failure("$label failed: ${e.localizedMessage ?: "network error"}")
        }
    }

    private fun tryHttpUploadAndPrint(
        cfg: PrinterConfig,
        filename: String,
        bytes: ByteArray,
        onProgress: (Float) -> Unit
    ): PrinterActionResult {
        return try {
            onProgress(0.25f)
            val req = Request.Builder()
                .url("http://${cfg.ip}:${cfg.port}/uploadGcode")
                .addHeader("serialNumber", cfg.serialNumber)
                .addHeader("checkCode", cfg.checkCode)
                .addHeader("fileSize", bytes.size.toString())
                .addHeader("fileName", filename)
                .addHeader("printNow", "true")
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                onProgress(1f)
                if (resp.isSuccessful) {
                    PrinterActionResult.Success("Uploaded $filename and started print (HTTP ${resp.code})")
                } else {
                    PrinterActionResult.Failure("Upload rejected by printer (HTTP ${resp.code})")
                }
            }
        } catch (e: Exception) {
            PrinterActionResult.Failure("Upload failed: ${e.localizedMessage ?: "network error"}")
        }
    }

    private fun sendTcpCommandLocked(command: String): String {
        val w = writer ?: throw IllegalStateException("TCP stream unavailable")
        val r = reader ?: throw IllegalStateException("TCP reader unavailable")
        w.write("$command\r\n")
        w.flush()
        val lines = StringBuilder()
        var count = 0
        while (count < 8) {
            val line = r.readLine() ?: break
            if (lines.isNotEmpty()) lines.append(" ")
            lines.append(line.trim())
            count++
            if (line.contains("ok", ignoreCase = true)) break
        }
        return lines.toString().ifBlank { "ok" }
    }

    private fun parseTemperatures(raw: String): PrinterStatusSnapshot {
        // Parses standard Marlin / FlashForge M105 format: "T0:205 /215 B:60/60"
        val nozzleRegex = Regex("""T0?:(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)""")
        val bedRegex = Regex("""B:(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)""")
        val nMatch = nozzleRegex.find(raw)
        val bMatch = bedRegex.find(raw)
        return PrinterStatusSnapshot(
            nozzleTempC = nMatch?.groupValues?.getOrNull(1)?.toFloatOrNull(),
            nozzleTargetC = nMatch?.groupValues?.getOrNull(2)?.toFloatOrNull(),
            bedTempC = bMatch?.groupValues?.getOrNull(1)?.toFloatOrNull(),
            bedTargetC = bMatch?.groupValues?.getOrNull(2)?.toFloatOrNull(),
            rawResponse = raw
        )
    }

    private fun parseProgress(raw: String): Int? {
        val regex = Regex("""(\d+)\s*/\s*(\d+)""")
        val m = regex.find(raw) ?: return null
        val cur = m.groupValues[1].toFloatOrNull() ?: return null
        val tot = m.groupValues[2].toFloatOrNull()?.takeIf { it > 0f } ?: return null
        return ((cur / tot) * 100f).toInt().coerceIn(0, 100)
    }

    private fun parseMachineName(raw: String): String? {
        val regex = Regex("""Machine Name:\s*([^\r\n]+)""", RegexOption.IGNORE_CASE)
        return regex.find(raw)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun closeSocketQuietly() {
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        runCatching { socket?.close() }
        writer = null
        reader = null
        socket = null
    }
}
