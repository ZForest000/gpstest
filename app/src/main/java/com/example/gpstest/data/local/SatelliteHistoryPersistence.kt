package com.example.gpstest.data.local

import com.example.gpstest.domain.model.AppSettings
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

internal sealed interface LegacySatelliteHistory {
    data class Decoded(
        val snapshots: List<SatelliteHistorySnapshot>,
        val markerWritten: Boolean,
    ) : LegacySatelliteHistory

    data object Corrupt : LegacySatelliteHistory
}

internal data class HistoryRetention(
    val cutoffTimestamp: Long,
    val maxSnapshots: Int,
)

internal interface LegacySatelliteHistoryStore {
    suspend fun readLegacyHistory(): LegacySatelliteHistory

    suspend fun markRoomMigrationComplete()

    suspend fun clearLegacyHistory()
}

internal interface SatelliteHistoryRoomStore {
    val snapshots: Flow<List<SatelliteHistorySnapshot>>

    suspend fun legacyImportCompleted(): Boolean

    suspend fun hasSnapshots(): Boolean

    suspend fun importLegacySnapshots(
        snapshots: List<SatelliteHistorySnapshot>,
        retention: HistoryRetention,
    )

    suspend fun markLegacyImportComplete()

    suspend fun saveSnapshot(
        snapshot: SatelliteHistorySnapshot,
        retention: HistoryRetention,
    )

    suspend fun deleteSnapshot(timestamp: Long)

    suspend fun clearHistory()
}

class SatelliteHistoryPersistence internal constructor(
    private val roomStore: SatelliteHistoryRoomStore,
    private val legacyStore: LegacySatelliteHistoryStore,
    private val settings: Flow<AppSettings>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val operationMutex = Mutex()
    private var migrationReady = false
    private var reportedCorruption = false

    val snapshots: Flow<List<SatelliteHistorySnapshot>> =
        flow {
            operationMutex.withLock { attemptMigration() }
            emitAll(roomStore.snapshots)
        }

    suspend fun save(snapshot: SatelliteHistorySnapshot) {
        operationMutex.withLock {
            attemptMigration()
            roomStore.saveSnapshot(snapshot, retention())
        }
    }

    suspend fun delete(timestamp: Long) {
        operationMutex.withLock {
            attemptMigration()
            roomStore.deleteSnapshot(timestamp)
        }
    }

    suspend fun clear() {
        operationMutex.withLock {
            // Explicit deletion is allowed even when the legacy JSON cannot be read.
            // The Room transaction also prevents a failed legacy clear from resurrecting rows.
            roomStore.clearHistory()
            legacyStore.clearLegacyHistory()
            migrationReady = true
        }
    }

    // Called under operationMutex. Bad legacy JSON does not disable current Room history.
    private suspend fun attemptMigration() {
        if (migrationReady) return

        if (!roomStore.legacyImportCompleted()) {
            when (val legacy = legacyStore.readLegacyHistory()) {
                LegacySatelliteHistory.Corrupt -> {
                    if (!reportedCorruption) {
                        Timber.w("Legacy satellite history is invalid; preserved for retry")
                        reportedCorruption = true
                    }
                    return
                }
                is LegacySatelliteHistory.Decoded -> {
                    val shouldImport =
                        legacy.snapshots.isNotEmpty() && (!legacy.markerWritten || !roomStore.hasSnapshots())

                    if (shouldImport) {
                        roomStore.importLegacySnapshots(legacy.snapshots, retention())
                    } else {
                        roomStore.markLegacyImportComplete()
                    }
                }
            }
        }
        // Room 事务中的标记才是导入依据。旧存储的回写失败不能遮蔽已提交的记录；
        // 下次访问只重试标记同步，不再次导入。
        try {
            legacyStore.markRoomMigrationComplete()
            migrationReady = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not mirror the Room migration marker; retrying on next access")
        }
    }

    private suspend fun retention(): HistoryRetention {
        val appSettings = settings.first()
        return HistoryRetention(
            cutoffTimestamp = clock() - appSettings.retentionDays * MS_PER_DAY,
            maxSnapshots = appSettings.maxSnapshots,
        )
    }

    private companion object {
        const val MS_PER_DAY = 24L * 60 * 60 * 1000
    }
}
