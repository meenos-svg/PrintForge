package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.BedOriginMode
import com.example.model.PrinterConfig
import com.example.model.SliceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "printforge_prefs")

class StudioPreferences(private val context: Context) {

    private object Keys {
        val PRINTER_IP = stringPreferencesKey("printer_ip")
        val PRINTER_PORT = intPreferencesKey("printer_port")
        val SERIAL_NUMBER = stringPreferencesKey("serial_number")
        val CHECK_CODE = stringPreferencesKey("check_code")

        val LAYER_HEIGHT = floatPreferencesKey("layer_height")
        val INFILL_PERCENT = intPreferencesKey("infill_percent")
        val NOZZLE_TEMP = intPreferencesKey("nozzle_temp")
        val BED_TEMP = intPreferencesKey("bed_temp")
        val SUPPORTS = booleanPreferencesKey("supports")
        val BED_ORIGIN_MODE = stringPreferencesKey("bed_origin_mode")
    }

    val printerConfigFlow: Flow<PrinterConfig> = context.studioDataStore.data.map { prefs ->
        PrinterConfig(
            ip = prefs[Keys.PRINTER_IP] ?: "192.168.1.100",
            port = prefs[Keys.PRINTER_PORT] ?: 8899,
            serialNumber = prefs[Keys.SERIAL_NUMBER] ?: "",
            checkCode = prefs[Keys.CHECK_CODE] ?: ""
        )
    }

    val sliceSettingsFlow: Flow<SliceSettings> = context.studioDataStore.data.map { prefs ->
        val originName = prefs[Keys.BED_ORIGIN_MODE]
        val originMode = BedOriginMode.entries.firstOrNull { it.name == originName } ?: BedOriginMode.CORNER
        SliceSettings(
            layerHeightMm = prefs[Keys.LAYER_HEIGHT] ?: 0.20f,
            infillPercent = prefs[Keys.INFILL_PERCENT] ?: 20,
            nozzleTempC = prefs[Keys.NOZZLE_TEMP] ?: 215,
            bedTempC = prefs[Keys.BED_TEMP] ?: 60,
            supportsEnabled = prefs[Keys.SUPPORTS] ?: false,
            bedOriginMode = originMode
        )
    }

    suspend fun savePrinterConfig(config: PrinterConfig) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.PRINTER_IP] = config.ip
            prefs[Keys.PRINTER_PORT] = config.port
            prefs[Keys.SERIAL_NUMBER] = config.serialNumber
            prefs[Keys.CHECK_CODE] = config.checkCode
        }
    }

    suspend fun saveSliceSettings(settings: SliceSettings) {
        context.studioDataStore.edit { prefs ->
            prefs[Keys.LAYER_HEIGHT] = settings.layerHeightMm
            prefs[Keys.INFILL_PERCENT] = settings.infillPercent
            prefs[Keys.NOZZLE_TEMP] = settings.nozzleTempC
            prefs[Keys.BED_TEMP] = settings.bedTempC
            prefs[Keys.SUPPORTS] = settings.supportsEnabled
            prefs[Keys.BED_ORIGIN_MODE] = settings.bedOriginMode.name
        }
    }
}
