package com.example.gpstest.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.gpstest.domain.model.SatelliteHistoryEntry
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.historyDataStore: DataStore<Preferences> by preferencesDataStore(name = "satellite_history")

/** 旧版 DataStore JSON 的适配器；迁移决策由 SatelliteHistoryPersistence 协调。 */
internal class SatelliteHistoryDataStore(
    private val context: Context,
) : LegacySatelliteHistoryStore {
    override suspend fun readLegacyHistory(): LegacySatelliteHistory {
        val preferences = context.historyDataStore.data.first()
        return decodeLegacySatelliteHistory(
            jsonString = preferences[SNAPSHOTS_KEY],
            markerWritten = preferences[ROOM_MIGRATED_KEY] == true,
        )
    }

    override suspend fun markRoomMigrationComplete() {
        context.historyDataStore.edit { preferences ->
            preferences[ROOM_MIGRATED_KEY] = true
        }
    }

    override suspend fun clearLegacyHistory() {
        context.historyDataStore.edit { preferences ->
            preferences[SNAPSHOTS_KEY] = "[]"
            preferences[ROOM_MIGRATED_KEY] = true
        }
    }

    private companion object {
        val SNAPSHOTS_KEY = stringPreferencesKey("snapshots_history")
        val ROOM_MIGRATED_KEY = booleanPreferencesKey("room_history_migrated")
    }
}

private val legacyJson = Json { ignoreUnknownKeys = true }
private val snapshotSerializer = ListSerializer(SatelliteHistorySnapshot.serializer())
private val entrySerializer = ListSerializer(SatelliteHistoryEntry.serializer())

internal fun decodeLegacySatelliteHistory(
    jsonString: String?,
    markerWritten: Boolean,
): LegacySatelliteHistory =
    try {
        val snapshots = if (jsonString == null) emptyList() else legacyJson.decodeFromString(snapshotSerializer, jsonString)
        snapshots.forEach { snapshot ->
            // getEntries() intentionally masks decoding errors for presentation; do not use it to validate an import.
            val entries = Json.decodeFromString(entrySerializer, snapshot.entriesJson)
            require(entries.all { it.timestamp == snapshot.timestamp })
        }
        LegacySatelliteHistory.Decoded(snapshots, markerWritten)
    } catch (_: IllegalArgumentException) {
        LegacySatelliteHistory.Corrupt
    }
