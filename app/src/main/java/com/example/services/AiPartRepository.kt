package com.example.services

import android.util.Log
import com.example.model.AiPartResult
import com.example.model.BooleanMode
import com.example.model.PartGeometry
import com.example.model.ScenePart
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "FirebaseAiPartRepo"

/**
 * Single AI Part Generator interface backed by Firebase AI Logic (Gemini).
 */
interface AiPartRepository {
    suspend fun generatePartFromPrompt(prompt: String): AiPartResult
}

/**
 * Generates structured 3D CAD JSON parameters using Firebase AI Logic (`gemini-3.8-flash`)
 * with strict `responseSchema` enforcement and App Check attestation (zero API keys).
 */
class FirebaseAiPartRepository : AiPartRepository {

    private val partItemSchema = Schema.obj(
        properties = mapOf(
            "name" to Schema.string(description = "Descriptive name of the 3D part"),
            "type" to Schema.enumeration(
                values = listOf(
                    "l_bracket",
                    "project_box",
                    "pipe_adapter",
                    "spacer_shim",
                    "box",
                    "cylinder",
                    "hex"
                ),
                description = "CAD geometry type"
            ),
            "booleanMode" to Schema.enumeration(
                values = listOf("SOLID", "HOLE"),
                description = "SOLID for additive material, HOLE for cutout or bore"
            ),
            "offsetX_mm" to Schema.double(description = "X position offset on 220mm bed (-90..90)"),
            "offsetY_mm" to Schema.double(description = "Y position offset on 220mm bed (-90..90)"),
            "offsetZ_mm" to Schema.double(description = "Z elevation offset above bed (0..160)"),
            "rotationZ_deg" to Schema.double(description = "Z-axis rotation in degrees"),
            "legA_mm" to Schema.double(description = "L-bracket horizontal leg length in mm (20..160)"),
            "legB_mm" to Schema.double(description = "L-bracket vertical leg height in mm (20..160)"),
            "width_mm" to Schema.double(description = "Part width in mm"),
            "depth_mm" to Schema.double(description = "Part depth in mm"),
            "height_mm" to Schema.double(description = "Part height in mm"),
            "thickness_mm" to Schema.double(description = "L-bracket wall thickness in mm (3..16)"),
            "gusset_mm" to Schema.double(description = "L-bracket triangular gusset size in mm (0..36)"),
            "wall_mm" to Schema.double(description = "Wall thickness in mm (1.5..8)"),
            "floor_mm" to Schema.double(description = "Project box floor thickness in mm (2..8)"),
            "odA_mm" to Schema.double(description = "Pipe adapter bottom outer diameter in mm (16..110)"),
            "odB_mm" to Schema.double(description = "Pipe adapter top outer diameter in mm (12..100)"),
            "outerDiameter_mm" to Schema.double(description = "Spacer/shim outer diameter in mm (10..120)"),
            "innerDiameter_mm" to Schema.double(description = "Spacer/shim inner bore diameter in mm (3..100)"),
            "diameter_mm" to Schema.double(description = "Cylinder diameter in mm (6..150)"),
            "acrossFlats_mm" to Schema.double(description = "Hex prism width across flats in mm (8..140)")
        ),
        optionalProperties = listOf(
            "offsetX_mm",
            "offsetY_mm",
            "offsetZ_mm",
            "rotationZ_deg",
            "legA_mm",
            "legB_mm",
            "width_mm",
            "depth_mm",
            "height_mm",
            "thickness_mm",
            "gusset_mm",
            "wall_mm",
            "floor_mm",
            "odA_mm",
            "odB_mm",
            "outerDiameter_mm",
            "innerDiameter_mm",
            "diameter_mm",
            "acrossFlats_mm"
        )
    )

    private val cadResponseSchema = Schema.obj(
        properties = mapOf(
            "partTitle" to Schema.string(description = "Concise title for the generated 3D part assembly"),
            "summary" to Schema.string(description = "One-sentence engineering summary with key mm dimensions"),
            "parts" to Schema.array(
                items = partItemSchema,
                description = "One or more 3D printable parts and optional boolean HOLE cutouts"
            )
        )
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = cadResponseSchema
                temperature = 0.25f
            },
            systemInstruction = content {
                text(AiPartJson.SYSTEM_PROMPT)
            }
        )
    }

    override suspend fun generatePartFromPrompt(prompt: String): AiPartResult {
        // Builds made outside AI Studio (e.g. the GitHub Actions APK) have no Firebase config.
        try {
            FirebaseApp.getInstance()
        } catch (e: IllegalStateException) {
            throw IllegalStateException(
                "The built-in AI needs this app's Firebase setup, which is only included in builds made in AI Studio. " +
                    "Add your own API key under 'AI source' to use the AI part generator in this build."
            )
        }
        return withTimeout(60_000L) {
            try {
                val response = model.generateContent(prompt)
                val jsonString = response.text
                    ?: throw IllegalStateException("Gemini returned an empty response.")

                AiPartJson.parseResult(jsonString)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Firebase AI Logic part generation failed", e)
                throw e
            }
        }
    }
}

/** Prompt, schema and parsing shared by every AI provider (Firebase, your own Gemini key, OpenAI-compatible). */
internal object AiPartJson {

    const val SYSTEM_PROMPT =
        "You are a 3D CAD parametric engineer designing parts for a 220x220x220mm FDM 3D printer build plate. " +
            "Convert natural language requests into accurate millimeter dimensions that fit comfortably inside the 220x220x220mm build volume. " +
            "Prefer l_bracket, project_box, pipe_adapter, or spacer_shim when they match the request; " +
            "combine primitive box, cylinder, and hex parts with SOLID/HOLE booleanMode for custom assemblies."

    private val numberFields = listOf(
        "offsetX_mm" to "X position offset on 220mm bed (-90..90)",
        "offsetY_mm" to "Y position offset on 220mm bed (-90..90)",
        "offsetZ_mm" to "Z elevation offset above bed (0..160)",
        "rotationZ_deg" to "Z-axis rotation in degrees",
        "legA_mm" to "L-bracket horizontal leg length in mm (20..160)",
        "legB_mm" to "L-bracket vertical leg height in mm (20..160)",
        "width_mm" to "Part width in mm",
        "depth_mm" to "Part depth in mm",
        "height_mm" to "Part height in mm",
        "thickness_mm" to "L-bracket wall thickness in mm (3..16)",
        "gusset_mm" to "L-bracket triangular gusset size in mm (0..36)",
        "wall_mm" to "Wall thickness in mm (1.5..8)",
        "floor_mm" to "Project box floor thickness in mm (2..8)",
        "odA_mm" to "Pipe adapter bottom outer diameter in mm (16..110)",
        "odB_mm" to "Pipe adapter top outer diameter in mm (12..100)",
        "outerDiameter_mm" to "Spacer/shim outer diameter in mm (10..120)",
        "innerDiameter_mm" to "Spacer/shim inner bore diameter in mm (3..100)",
        "diameter_mm" to "Cylinder diameter in mm (6..150)",
        "acrossFlats_mm" to "Hex prism width across flats in mm (8..140)"
    )
    private val partTypes = listOf("l_bracket", "project_box", "pipe_adapter", "spacer_shim", "box", "cylinder", "hex")

    /** Same structure as the Firebase schema, as Gemini REST `responseSchema` JSON. */
    fun geminiResponseSchema(): JSONObject {
        val props = JSONObject()
            .put("name", JSONObject().put("type", "STRING").put("description", "Descriptive name of the 3D part"))
            .put("type", JSONObject().put("type", "STRING").put("enum", org.json.JSONArray(partTypes)).put("description", "CAD geometry type"))
            .put(
                "booleanMode",
                JSONObject().put("type", "STRING").put("enum", org.json.JSONArray(listOf("SOLID", "HOLE")))
                    .put("description", "SOLID for additive material, HOLE for cutout or bore")
            )
        numberFields.forEach { (k, d) -> props.put(k, JSONObject().put("type", "NUMBER").put("description", d)) }
        val part = JSONObject().put("type", "OBJECT").put("properties", props)
            .put("required", org.json.JSONArray(listOf("name", "type", "booleanMode")))
        return JSONObject().put("type", "OBJECT").put(
            "properties",
            JSONObject()
                .put("partTitle", JSONObject().put("type", "STRING").put("description", "Concise title for the generated 3D part assembly"))
                .put("summary", JSONObject().put("type", "STRING").put("description", "One-sentence engineering summary with key mm dimensions"))
                .put("parts", JSONObject().put("type", "ARRAY").put("items", part))
        ).put("required", org.json.JSONArray(listOf("partTitle", "summary", "parts")))
    }

    /** Plain-text description of the JSON shape, for APIs that only support a generic JSON mode. */
    val jsonFormatInstructions: String by lazy {
        "Reply with ONLY a JSON object, no prose, shaped like: " +
            "{\"partTitle\": string, \"summary\": string, \"parts\": [ {\"name\": string, " +
            "\"type\": one of ${partTypes.joinToString("|")}, \"booleanMode\": \"SOLID\"|\"HOLE\", " +
            "optional numbers: ${numberFields.joinToString { "\"${it.first}\" (${it.second})" }} } ] }"
    }

    /** Parses model output (tolerating ```json fences) into scene parts. */
    fun parseResult(text: String): AiPartResult {
        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) throw IllegalStateException("The AI reply didn't contain JSON.")
        val json = JSONObject(cleaned.substring(start, end + 1))
        val title = json.optString("partTitle", "AI CAD Part").ifBlank { "AI CAD Part" }
        val summary = json.optString("summary", "Generated by AI.")
        val partsArray = json.optJSONArray("parts")
            ?: throw IllegalStateException("Model response missing 'parts' array.")

        val generatedParts = mutableListOf<ScenePart>()
        for (i in 0 until partsArray.length()) {
            val item = partsArray.optJSONObject(i) ?: continue
            generatedParts.add(parseScenePart(item, i))
        }
        if (generatedParts.isEmpty()) throw IllegalStateException("Model returned zero valid 3D parts.")

        return AiPartResult(
            title = title,
            description = summary,
            generatedParts = generatedParts,
            rawJson = json.toString(2),
            isPlaceholder = false
        )
    }

    fun parseScenePart(obj: JSONObject, index: Int): ScenePart {
        val type = obj.optString("type", "box").lowercase().trim()
        val mode = if (obj.optString("booleanMode", "SOLID").equals("HOLE", ignoreCase = true)) {
            BooleanMode.HOLE
        } else {
            BooleanMode.SOLID
        }
        val name = obj.optString("name", "Part ${index + 1}").ifBlank { "Part ${index + 1}" }
        val ox = obj.optDouble("offsetX_mm", 0.0).toFloat().coerceIn(-90f, 90f)
        val oy = obj.optDouble("offsetY_mm", 0.0).toFloat().coerceIn(-90f, 90f)
        val oz = obj.optDouble("offsetZ_mm", 0.0).toFloat().coerceIn(0f, 160f)
        val rotZ = obj.optDouble("rotationZ_deg", 0.0).toFloat()

        val (geometry, tintHex) = when (type) {
            "l_bracket" -> {
                val legA = obj.optDouble("legA_mm", 60.0).toFloat().coerceIn(20f, 160f)
                val legB = obj.optDouble("legB_mm", 55.0).toFloat().coerceIn(20f, 160f)
                val width = obj.optDouble("width_mm", 32.0).toFloat().coerceIn(12f, 100f)
                val thick = obj.optDouble("thickness_mm", 6.0).toFloat().coerceIn(3f, 16f)
                val gusset = obj.optDouble("gusset_mm", 14.0).toFloat().coerceIn(0f, 36f)
                PartGeometry.LBracket(legA, legB, width, thick, gusset) to 0xFFFF6B2B
            }
            "project_box" -> {
                val w = obj.optDouble("width_mm", 90.0).toFloat().coerceIn(30f, 180f)
                val d = obj.optDouble("depth_mm", 65.0).toFloat().coerceIn(30f, 180f)
                val h = obj.optDouble("height_mm", 38.0).toFloat().coerceIn(15f, 120f)
                val wall = obj.optDouble("wall_mm", 3.2).toFloat().coerceIn(2f, 8f)
                val floor = obj.optDouble("floor_mm", 3.0).toFloat().coerceIn(2f, 8f)
                PartGeometry.ProjectBox(w, d, h, wall, floor) to 0xFF38BDF8
            }
            "pipe_adapter" -> {
                val odA = obj.optDouble("odA_mm", 42.0).toFloat().coerceIn(16f, 110f)
                val odB = obj.optDouble("odB_mm", 28.0).toFloat().coerceIn(12f, 100f)
                val wall = obj.optDouble("wall_mm", 3.0).toFloat().coerceIn(1.5f, 7f)
                val h = obj.optDouble("height_mm", 64.0).toFloat().coerceIn(20f, 150f)
                PartGeometry.PipeAdapter(odA, odB, wall, h) to 0xFF22C55E
            }
            "spacer_shim" -> {
                val od = obj.optDouble("outerDiameter_mm", 36.0).toFloat().coerceIn(10f, 120f)
                val rawId = obj.optDouble("innerDiameter_mm", (od * 0.45f).toDouble()).toFloat()
                val id = rawId.coerceIn(3f, (od - 3f).coerceAtLeast(3f))
                val h = obj.optDouble("height_mm", 14.0).toFloat().coerceIn(1.5f, 80f)
                PartGeometry.SpacerShim(od, id, h) to 0xFFF59E0B
            }
            "cylinder" -> {
                val dia = obj.optDouble("diameter_mm", 34.0).toFloat().coerceIn(6f, 150f)
                val h = obj.optDouble("height_mm", 36.0).toFloat().coerceIn(4f, 160f)
                PartGeometry.PrimitiveCylinder(dia, h) to 0xFF38BDF8
            }
            "hex" -> {
                val af = obj.optDouble("acrossFlats_mm", 38.0).toFloat().coerceIn(8f, 140f)
                val h = obj.optDouble("height_mm", 22.0).toFloat().coerceIn(4f, 150f)
                PartGeometry.PrimitiveHex(af, h) to 0xFFF59E0B
            }
            else -> {
                val w = obj.optDouble("width_mm", 45.0).toFloat().coerceIn(8f, 160f)
                val d = obj.optDouble("depth_mm", 45.0).toFloat().coerceIn(8f, 160f)
                val h = obj.optDouble("height_mm", 30.0).toFloat().coerceIn(4f, 160f)
                PartGeometry.PrimitiveBox(w, d, h) to 0xFFFF6B2B
            }
        }

        return ScenePart(
            name = name,
            geometry = geometry,
            mode = mode,
            offsetX = ox,
            offsetY = oy,
            offsetZ = oz,
            rotationZDeg = rotZ,
            tintHex = if (mode == BooleanMode.HOLE) 0xFFF43F5E else tintHex
        )
    }
}
