package com.example

import com.example.model.PrinterConfig
import com.example.network.FlashForgeHttpClient
import com.example.network.PrinterActionResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks the request formats against the documented Flashforge 5M HTTP API. The client always
 * targets port 8898, so an interceptor redirects those calls to the local mock server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FlashForgeHttpClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: FlashForgeHttpClient
    private val cfg = PrinterConfig(ip = "10.0.0.42", serialNumber = "SNADVA5M123", checkCode = "12345678")

    private val detailJson = """
        {"code":0,"message":"Success","detail":{
          "name":"Adventurer 5M Pro","status":"printing","printProgress":0.45,
          "printLayer":50,"targetPrintLayer":200,"printFileName":"Bracket.gcode",
          "rightTemp":219.5,"rightTargetTemp":220,"platTemp":59.8,"platTargetTemp":60,
          "lightStatus":"open","cameraStreamUrl":"http://10.0.0.42:8080/?action=stream"}}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val redirected = req.url.newBuilder().host(server.hostName).port(server.port).build()
                chain.proceed(req.newBuilder().url(redirected).build())
            }
            .build()
        client = FlashForgeHttpClient(http)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun ok(body: String = """{"code":0,"message":"Success"}""") = MockResponse().setBody(body)

    private fun connect() {
        server.enqueue(ok(detailJson))
        val res = runBlocking { client.connect(cfg) }
        assertTrue(res is PrinterActionResult.Success)
        server.takeRequest()
    }

    private fun RecordedRequest.json() = JSONObject(body.readUtf8())

    @Test
    fun connectPostsCredentialsToDetailAndParsesStatus() {
        server.enqueue(ok(detailJson))
        val res = runBlocking { client.connect(cfg) } as PrinterActionResult.Success
        val req = server.takeRequest()
        assertEquals("/detail", req.path)
        assertEquals("POST", req.method)
        val body = req.json()
        assertEquals("SNADVA5M123", body.getString("serialNumber"))
        assertEquals("12345678", body.getString("checkCode"))

        val s = res.status!!
        assertEquals("printing", s.status)
        assertEquals(45, s.progressPercent)
        assertEquals(219.5f, s.nozzleTempC!!, 0.01f)
        assertEquals(60f, s.bedTargetC!!, 0.01f)
        assertEquals(50, s.printLayer)
        assertEquals(200, s.totalLayers)
        assertEquals(true, s.lightOn)
    }

    @Test
    fun controlCommandsUseCmdArgsPayload() {
        connect()
        server.enqueue(ok())
        runBlocking { client.pausePrint() }
        var p = server.takeRequest().also { assertEquals("/control", it.path) }.json().getJSONObject("payload")
        assertEquals("jobCtl_cmd", p.getString("cmd"))
        assertEquals("pause", p.getJSONObject("args").getString("action"))

        server.enqueue(ok())
        runBlocking { client.cancelPrint() }
        p = server.takeRequest().json().getJSONObject("payload")
        assertEquals("cancel", p.getJSONObject("args").getString("action"))

        server.enqueue(ok())
        runBlocking { client.setLight(false) }
        p = server.takeRequest().json().getJSONObject("payload")
        assertEquals("lightControl_cmd", p.getString("cmd"))
        assertEquals("close", p.getJSONObject("args").getString("status"))
    }

    @Test
    fun uploadIsMultipartWithAuthHeaders() {
        connect()
        server.enqueue(ok())
        var lastProgress = 0f
        val res = runBlocking {
            client.uploadAndPrint("My Part.gcode", "G28\nG1 X0\n".toByteArray(), printNow = true, levelBeforePrint = false) {
                lastProgress = it
            }
        }
        assertTrue(res is PrinterActionResult.Success)
        val req = server.takeRequest()
        assertEquals("/uploadGcode", req.path)
        assertEquals("SNADVA5M123", req.getHeader("serialNumber"))
        assertEquals("12345678", req.getHeader("checkCode"))
        assertEquals("1", req.getHeader("printNow"))
        assertEquals("0", req.getHeader("levelingBeforePrint"))
        assertEquals("10", req.getHeader("fileSize"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"gcodeFile\"; filename=\"My_Part.gcode\""))
        assertTrue(body.contains("G28\nG1 X0\n"))
        assertEquals(1f, lastProgress, 0.001f)
    }

    @Test
    fun printGcodeSendsFileNameAndBooleanLeveling() {
        connect()
        server.enqueue(ok())
        runBlocking { client.printStoredFile("Bracket.gcode", levelBeforePrint = true) }
        val body = server.takeRequest().also { assertEquals("/printGcode", it.path) }.json()
        assertEquals("Bracket.gcode", body.getString("fileName"))
        assertEquals(true, body.getBoolean("levelingBeforePrint"))
    }

    @Test
    fun wrongCheckCodeIsReportedAsUnauthorized() {
        server.enqueue(ok("""{"code":3,"message":"Unauthorized"}"""))
        val res = runBlocking { client.connect(cfg) }
        assertTrue(res is PrinterActionResult.Failure)
        assertTrue((res as PrinterActionResult.Failure).reason.contains("check code"))
    }

    @Test
    fun homeIsRefusedWhilePrinting() {
        connect()
        server.enqueue(ok(detailJson)) // status: printing
        val res = runBlocking { client.homeAxes() }
        assertTrue(res is PrinterActionResult.Failure)
        assertEquals(2, server.requestCount) // connect + status check, no upload
    }
}
