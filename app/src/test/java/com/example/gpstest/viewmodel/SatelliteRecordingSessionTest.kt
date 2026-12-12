package com.example.gpstest.viewmodel

import com.example.gpstest.data.local.SettingsStore
import com.example.gpstest.domain.model.AppSettings
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.DopInfo
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssMeasurementEpoch
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SatelliteRecordingSessionTest {
    @Test
    fun `repeated saves keep one history subscription and publish repository updates`() =
        runTest {
            val repository = FakeRepository()
            val session = SatelliteRecordingSession(backgroundScope, repository, null) { currentTime }
            runCurrent()
            assertEquals(1, repository.historySnapshots.subscriptionCount.value)

            val satellites = mutableListOf(satellite())
            repeat(3) { session.save(state(satellites), ttffMs = 123L) }
            satellites.clear()
            runCurrent()

            assertEquals(1, repository.historySnapshots.subscriptionCount.value)
            assertEquals(listOf(123L, 123L, 123L), session.historySnapshots.value.map { it.ttffMs })
            assertEquals(listOf(1, 1, 1), session.historySnapshots.value.map { it.visibleCount })
        }

    @Test
    fun `automatic save uses the elapsed clock and resets for a new acquisition`() =
        runTest {
            val repository = FakeRepository()
            var elapsed = 0L
            val session = SatelliteRecordingSession(backgroundScope, repository, null) { elapsed }
            val state = state(listOf(satellite()))
            session.maybeSave(state, null)
            elapsed = AppSettings.DEFAULT_SNAPSHOT_INTERVAL_MS - 1
            session.maybeSave(state, null)
            runCurrent()
            assertEquals(1, repository.historySnapshots.value.size)

            elapsed++
            session.maybeSave(state, null)
            runCurrent()
            assertEquals(2, repository.historySnapshots.value.size)

            session.reset()
            session.maybeSave(state, null)
            runCurrent()
            assertEquals(3, repository.historySnapshots.value.size)
        }

    @Test
    fun `disabled autosave does not block manual capture and settings changes are observed`() =
        runTest {
            val repository = FakeRepository()
            val settings = MutableStateFlow(AppSettings(autoSaveEnabled = false))
            val store = mockk<SettingsStore>()
            every { store.settings } returns settings
            val session = SatelliteRecordingSession(backgroundScope, repository, store) { currentTime }
            val state = state(listOf(satellite()))
            session.maybeSave(state, null)
            runCurrent()
            session.maybeSave(state, null)
            session.save(state, null)
            runCurrent()
            assertEquals(1, repository.historySnapshots.value.size)

            settings.value = settings.value.copy(autoSaveEnabled = true)
            runCurrent()
            session.maybeSave(state, null)
            runCurrent()
            assertEquals(2, repository.historySnapshots.value.size)
        }

    @Test
    fun `RINEX capture survives start reset until explicitly cleared`() =
        runTest {
            val session = SatelliteRecordingSession(backgroundScope, null, null) { currentTime }
            val epoch = Instant.ofEpochSecond(1_700_000_000L)
            session.recordEpoch(GnssMeasurementEpoch(GnssData(listOf(satellite())), epoch, usedArrivalTime = true, clockReset = false))

            session.reset()
            assertEquals(1, session.rinexEpochCount.value)
            assertEquals(epoch, session.getRinexEpochs().single().timestamp)

            session.clearRinexSession()
            assertEquals(0, session.rinexEpochCount.value)
            assertTrue(session.getRinexEpochs().isEmpty())
        }

    @Test
    fun `retry after read failure restarts just one observer`() =
        runTest {
            val repository = mockk<SatelliteHistoryRepository>()
            val rows = MutableStateFlow(listOf(SatelliteHistorySnapshot.EMPTY))
            var reads = 0
            every { repository.historySnapshots } returns
                flow {
                    reads++
                    if (reads == 1) error("initial DB read failure")
                    rows.collect { emit(it) }
                }
            val session = SatelliteRecordingSession(backgroundScope, repository, null) { currentTime }
            runCurrent()

            assertTrue(session.historyError.value)
            session.retryHistory()
            session.retryHistory()
            runCurrent()

            assertFalse(session.historyError.value)
            assertEquals(2, reads)
            assertEquals(1, rows.subscriptionCount.value)
            assertEquals(rows.value, session.historySnapshots.value)
        }

    @Test
    fun `retry after a mutation failure reloads without resending the write`() =
        runTest {
            val repository = mockk<SatelliteHistoryRepository>()
            val rows = MutableStateFlow(listOf(SatelliteHistorySnapshot.EMPTY))
            every { repository.historySnapshots } returns rows
            coEvery { repository.clearHistory() } throws IllegalStateException("DB write interrupted")
            val session = SatelliteRecordingSession(backgroundScope, repository, null) { currentTime }
            runCurrent()
            session.clearHistory()
            runCurrent()
            assertTrue(session.historyError.value)
            assertEquals(rows.value, session.historySnapshots.value)

            session.retryHistory()
            runCurrent()

            assertFalse(session.historyError.value)
            assertEquals(1, rows.subscriptionCount.value)
            coVerify(exactly = 1) { repository.clearHistory() }
        }

    private fun state(satellites: List<GnssSatellite>) =
        SatelliteUiState.Success(
            usedInFix = satellites,
            visibleOnly = emptyList(),
            searching = emptyList(),
            totalCount = satellites.size,
        )

    private fun satellite() =
        GnssSatellite(
            svid = 3,
            constellation = Constellation.GPS,
            rawConstellationType = 1,
            cn0DbHz = 40f,
            azimuthDegrees = 10f,
            elevationDegrees = 45f,
            hasAlmanac = true,
            hasEphemeris = true,
            usedInFix = true,
            carrierFrequencyHz = 1_575_420_000f,
            carrierCycles = null,
            dopplerShiftHz = -1234.5,
            timeNanos = 0L,
        )

    private class FakeRepository : SatelliteHistoryRepository {
        override val historySnapshots = MutableStateFlow<List<SatelliteHistorySnapshot>>(emptyList())
        private var nextTimestamp = 1L

        override suspend fun saveSnapshot(
            satellites: List<GnssSatellite>,
            location: LocationInfo?,
            dopInfo: DopInfo?,
            ttffMs: Long?,
        ) {
            historySnapshots.value =
                historySnapshots.value +
                SatelliteHistorySnapshot.fromSatellites(satellites, nextTimestamp++, location, dopInfo, ttffMs)
        }

        override suspend fun deleteSnapshot(timestamp: Long) {
            historySnapshots.value = historySnapshots.value.filterNot { it.timestamp == timestamp }
        }

        override suspend fun clearHistory() {
            historySnapshots.value = emptyList()
        }
    }
}
