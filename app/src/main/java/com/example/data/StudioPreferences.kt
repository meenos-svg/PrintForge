package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AiProvider
import com.example.model.AiSettings
import com.example.model.MaterialPreset
import com.example.model.NozzleSize
import com.example.model.PrinterConfig
import com.example.model.SliceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local DataStore for printer LAN credentials, AI API keys and slicer settings. The file is excluded from
 * cloud backup and device transfer (see res/xml backup rules) so the check code and API keys stay on-device.
 */
private val Context.studioDataStore by preferencesDataStore(name = "printforge_prefs")

class StudioPreferences(private val context: Context) {

    private object Keys {
        val PRINTER_IP = stringPreferencesKey("printer_ip")
        val SERIAL_NUMBER = stringPreferencesKey("serial_number")
        val CHECK_CODE = stringPreferencesKey("check_code")
        val LEVEL_BEFORE_PRINT = booleanPreferencesKey("level_before_print")
        val CAMERA_ENABLED = booleanPreferencesKey("camera_enabled")

        val NOZZLE = stringPreferencesKey("nozzle")
        val MATERIAL = stringPreferencesKey("material")
        val LAYER_HEIGHT = floatPreferencesKey("layer_height")
        val INFILL_PERCENT = intPreferencesKey("infill_percent")
        val WALL_COUNT = intPreferencesKey("wall_count")
        val NOZZLE_TEMP = intPreferencesKey("nozzle_temp")
        val BED_TEMP = intPreferencesKey("bed_temp")
        val SUPPORTS = booleanPreferencesKey("supports")
        val RETRACT_LENGTH = floatPreferencesKey("retract_length")
        val RETRACT_SPEED = floatPreferencesKey("retract_speed")
        val PAUSE_LAYERS = stringPreferencesKey("pause_layers")

        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val GEMINI_KEY = stringPreferencesKey("ai_gemini_key")
        val GEMINI_MODEL = stringPreferencesKey("ai_gemini_model")
        val OPENAI_URL = stringPreferencesKey("ai_openai_url")
        val OPENAI_KEY = stringPreferencesKey("ai_openai_key")
        val OPENAI_MODEL = stringPreferencesKey("ai_openai_model")
    }

    val aiSettingsFlow: Flow<AiSettings> = context.studioDataStore.data.map { prefs ->
        val d = AiSettings()
        AiSettings(
            provider = AiProvider.entries.firstOrNull { it.name == prefs[Keys.AI_PROVIDER] } ?: d.provider,
            geminiApiKey = prefs[Keys.GEMINI_KEY] ?: "",
            geminiModel = prefs[Keys.GEMINI_MODEL] ?: d.geminiModel,
            openAiBaseUrl = prefs[Keys.OPENAI_URL] ?: d.openAiBaseUrl,
            openAiApiKey = prefs[Keys.OPENAI_KEY] ?: "",
            openAiModel = prefs[Keys.OPENAI_MODEL] ?: d.openAiModel
        )
    }

    suspend fun saveAiSettings(s: AiSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.AI_PROVIDER] = s.provider.name
            prefs[Keys.GEMINI_KEY] = s.geminiApiKey
            prefs[Keys.GEMINI_MODEL] = s.geminiModel
            prefs[Keys.OPENAI_URL] = s.openAiBaseUrl
            prefs[Keys.OPENAI_KEY] = s.openAiApiKey
            prefs[Keys.OPENAI_MODEL] = s.openAiModel
        }
    }

    val printerConfigFlow: Flow<PrinterConfig> = context.studioDataStore.data.map { prefs ->
        val defaults = PrinterConfig()
        PrinterConfig(
            ip = prefs[Keys.PRINTER_IP] ?: defaults.ip,
            serialNumber = prefs[Keys.SERIAL_NUMBER] ?: "",
            checkCode = prefs[Keys.CHECK_CODE] ?: "",
            levelBeforePrint = prefs[Keys.LEVEL_BEFORE_PRINT] ?: defaults.levelBeforePrint,
            cameraEnabled = prefs[Keys.CAMERA_ENABLED] ?: defaults.cameraEnabled
        )
    }

    val sliceSettingsFlow: Flow<SliceSettings> = context.studioDataStore.data.map { prefs ->
        val d = SliceSettings()
        val nozzle = NozzleSize.entries.firstOrNull { it.name == prefs[Keys.NOZZLE] } ?: d.nozzle
        SliceSettings(
            nozzle = nozzle,
            material = MaterialPreset.entries.firstOrNull { it.name == prefs[Keys.MATERIAL] } ?: d.material,
            layerHeightMm = (prefs[Keys.LAYER_HEIGHT] ?: d.layerHeightMm).coerceIn(nozzle.minLayerMm, nozzle.maxLayerMm),
            infillPercent = prefs[Keys.INFILL_PERCENT] ?: d.infillPercent,
            wallCount = prefs[Keys.WALL_COUNT] ?: d.wallCount,
            nozzleTempC = prefs[Keys.NOZZLE_TEMP] ?: d.nozzleTempC,
            bedTempC = prefs[Keys.BED_TEMP] ?: d.bedTempC,
            supportsEnabled = prefs[Keys.SUPPORTS] ?: d.supportsEnabled,
            retractLengthMm = prefs[Keys.RETRACT_LENGTH] ?: d.retractLengthMm,
            retractSpeedMmS = prefs[Keys.RETRACT_SPEED] ?: d.retractSpeedMmS,
            pauseAtLayers = parseLayerList(prefs[Keys.PAUSE_LAYERS].orEmpty())
        )
    }

    suspend fun savePrinterConfig(config: PrinterConfig) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.PRINTER_IP] = config.ip
            prefs[Keys.SERIAL_NUMBER] = config.serialNumber
            prefs[Keys.CHECK_CODE] = config.checkCode
            prefs[Keys.LEVEL_BEFORE_PRINT] = config.levelBeforePrint
            prefs[Keys.CAMERA_ENABLED] = config.cameraEnabled
        }
    }

    suspend fun saveSliceSettings(settings: SliceSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.NOZZLE] = settings.nozzle.name
            prefs[Keys.MATERIAL] = settings.material.name
            prefs[Keys.LAYER_HEIGHT] = settings.layerHeightMm
            prefs[Keys.INFILL_PERCENT] = settings.infillPercent
            prefs[Keys.WALL_COUNT] = settings.wallCount
            prefs[Keys.NOZZLE_TEMP] = settings.nozzleTempC
            prefs[Keys.BED_TEMP] = settings.bedTempC
            prefs[Keys.SUPPORTS] = settings.supportsEnabled
            prefs[Keys.RETRACT_LENGTH] = settings.retractLengthMm
            prefs[Keys.RETRACT_SPEED] = settings.retractSpeedMmS
            prefs[Keys.PAUSE_LAYERS] = settings.pauseAtLayers.joinToString(",")
        }
    }

    companion object {
        /** Parses "12, 40 55" style input into sorted, unique positive layer numbers. */
        fun parseLayerList(text: String): List<Int> =
            text.split(',', ' ', ';').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.distinct().sorted()
    }
}
