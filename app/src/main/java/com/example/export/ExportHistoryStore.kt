package com.example.export

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.studioDataStore by preferencesDataStore(name = "rigforge_studio_prefs")

class StudioPreferencesStore(private val context: Context) {

    private val KEY_HF_TOKEN = stringPreferencesKey("hf_token")
    private val KEY_CUSTOM_SPACE = stringPreferencesKey("custom_hf_space")
    private val KEY_ENGINE_ID = stringPreferencesKey("selected_engine_id")
    private val KEY_EXPORT_HISTORY = stringPreferencesKey("export_history_json")

    val hfTokenFlow: Flow<String> = context.studioDataStore.data.map { it[KEY_HF_TOKEN].orEmpty() }
    val customSpaceFlow: Flow<String> = context.studioDataStore.data.map { it[KEY_CUSTOM_SPACE].orEmpty() }
    val selectedEngineFlow: Flow<String> = context.studioDataStore.data.map { it[KEY_ENGINE_ID] ?: "autorig_humanoid" }
    val exportHistoryFlow: Flow<List<ExportedVideoRecord>> = context.studioDataStore.data.map { prefs ->
        parseHistory(prefs[KEY_EXPORT_HISTORY].orEmpty())
    }

    suspend fun saveCloudSettings(hfToken: String, customSpace: String) {
        context.studioDataStore.edit {
            it[KEY_HF_TOKEN] = hfToken.trim()
            it[KEY_CUSTOM_SPACE] = customSpace.trim()
        }
    }

    suspend fun saveSelectedEngine(engineId: String) {
        context.studioDataStore.edit { it[KEY_ENGINE_ID] = engineId }
    }

    suspend fun addExportRecord(record: ExportedVideoRecord) {
        context.studioDataStore.edit { prefs ->
            val current = parseHistory(prefs[KEY_EXPORT_HISTORY].orEmpty()).toMutableList()
            current.add(0, record)
            prefs[KEY_EXPORT_HISTORY] = serializeHistory(current.take(15))
        }
    }

    suspend fun markSavedToGallery(recordId: String) {
        context.studioDataStore.edit { prefs ->
            val updated = parseHistory(prefs[KEY_EXPORT_HISTORY].orEmpty()).map {
                if (it.id == recordId) it.copy(savedToGallery = true) else it
            }
            prefs[KEY_EXPORT_HISTORY] = serializeHistory(updated)
        }
    }

    private fun parseHistory(json: String): List<ExportedVideoRecord> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ExportedVideoRecord(
                    id = o.getString("id"),
                    fileName = o.getString("fileName"),
                    filePath = o.getString("filePath"),
                    moveLabel = o.getString("moveLabel"),
                    resolutionLabel = o.getString("resolutionLabel"),
                    durationSec = o.getDouble("durationSec").toFloat(),
                    fileSizeBytes = o.getLong("fileSizeBytes"),
                    createdAtMs = o.getLong("createdAtMs"),
                    savedToGallery = o.optBoolean("savedToGallery", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeHistory(items: List<ExportedVideoRecord>): String {
        val arr = JSONArray()
        items.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("fileName", r.fileName)
                put("filePath", r.filePath)
                put("moveLabel", r.moveLabel)
                put("resolutionLabel", r.resolutionLabel)
                put("durationSec", r.durationSec.toDouble())
                put("fileSizeBytes", r.fileSizeBytes)
                put("createdAtMs", r.createdAtMs)
                put("savedToGallery", r.savedToGallery)
            })
        }
        return arr.toString()
    }
}
