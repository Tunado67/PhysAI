package com.github.aiedu.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.appDataStore by preferencesDataStore("aiedu_local_cache")

data class OfflineModelSettings(
    val modelPath: String = "",
    val enabled: Boolean = false
) {
    val hasModel: Boolean get() = modelPath.isNotBlank()
}

class PreferencesStore(private val context: Context) {
    private val graphKey = stringPreferencesKey("knowledge_graph_json")
    private val activeSessionKey = stringPreferencesKey("active_session_id")
    private val offlineModelPathKey = stringPreferencesKey("offline_model_path")
    private val offlineModelEnabledKey = booleanPreferencesKey("offline_model_enabled")

    val cachedGraph = context.appDataStore.data.map { it[graphKey].orEmpty() }
    val activeSessionId = context.appDataStore.data.map { it[activeSessionKey].orEmpty() }
    val offlineModelSettings = context.appDataStore.data.map { preferences ->
        OfflineModelSettings(
            modelPath = preferences[offlineModelPathKey].orEmpty(),
            enabled = preferences[offlineModelEnabledKey] ?: false
        )
    }

    suspend fun cacheGraph(json: String) {
        context.appDataStore.edit { it[graphKey] = json }
    }

    suspend fun setActiveSession(sessionId: String) {
        context.appDataStore.edit { it[activeSessionKey] = sessionId }
    }

    suspend fun saveOfflineModel(path: String) {
        context.appDataStore.edit {
            it[offlineModelPathKey] = path
            it[offlineModelEnabledKey] = false
        }
    }

    suspend fun setOfflineModelEnabled(enabled: Boolean) {
        context.appDataStore.edit { it[offlineModelEnabledKey] = enabled }
    }

    suspend fun clearOfflineModel() {
        context.appDataStore.edit {
            it.remove(offlineModelPathKey)
            it[offlineModelEnabledKey] = false
        }
    }
}
