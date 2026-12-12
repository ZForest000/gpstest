package com.example.gpstest.viewmodel

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.example.gpstest.data.source.GnssAcquisitionEvent
import com.example.gpstest.data.source.GnssAcquisitionSessionImpl
import com.example.gpstest.data.source.GnssMeasurementExtras
import com.example.gpstest.data.source.GnssPlatformSource
import com.example.gpstest.data.source.GnssSatelliteKey
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.DumpsysGnssData
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.repository.GnssRepositoryImpl
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** 只替换 Android 回调，实际穿过共享会话、仓库、记录器、定位和界面层。 */
@OptIn(ExperimentalCoroutinesApi::class)
class GnssPipelineReplayTest {
    private val satellite =
        GnssSatellite(
            3,
            Constellation.GPS,
            1,
            40f,
            0f,
            45f,
            true,
            true,
            true,
            1_575_420_000f,
            null,
            null,
            0L,
        )
    private val status = GnssAcquisitionEvent.SatelliteStatus(listOf(satellite))
    private val location = GnssAcquisitionEvent.Location(LocationInfo(0.0, 0.0, 0.0, 5f, 0f, 0f, 42L))
    private val initialTime = Instant.parse("2026-12-01T00:00:00Z")

    private fun measurement(index: Long) =
        GnssAcquisitionEvent.Measurements(
            GnssClockData(index * 1_000_000L, null, null, null, null, null, 0),
            mapOf(
                GnssSatelliteKey(1, 3, satellite.carrierFrequencyHz, "C") to
                    GnssMeasurementExtras(dopplerShiftHz = index.toDouble()),
            ),
            receivedAtUtc = initialTime.plusMillis(index),
        )

    @Test
    fun rawEpochsAreRecordedAndSolvedExactlyOnceRegardlessOfUiSamples() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            val events = MutableSharedFlow<GnssAcquisitionEvent>(extraBufferCapacity = 50)
            val source = mockk<GnssPlatformSource>()
            every { source.getAcquisitionEvents() } returns events
            every { source.getAntennaInfos() } returns emptyFlow()
            every { source.getNavigationMessages() } returns emptyFlow()
            every { source.getNmeaSentences() } returns emptyFlow()
            every { source.getGnssCapabilities() } returns null
            val repository = GnssRepositoryImpl(GnssAcquisitionSessionImpl(source, backgroundScope))
            val snapshots = MutableStateFlow<List<SatelliteHistorySnapshot>>(emptyList())
            val history = mockk<SatelliteHistoryRepository>(relaxed = true)
            every { history.historySnapshots } returns snapshots
            val vm =
                SatelliteViewModel(
                    mockk<Application>(relaxed = true),
                    repository,
                    history,
                    elapsedRealtime = { testScheduler.currentTime },
                    positioningDispatcher = dispatcher,
                )
            try {
                vm.onPermissionChanged(true)
                runCurrent()
                assertEquals(1, events.subscriptionCount.value)
                events.emit(status)
                events.emit(measurement(1))
                advanceTimeBy(300)
                val firstReadings = vm.signalHistory.value
                assertEquals(1, firstReadings.values.single().size)
                events.emit(location)
                events.emit(GnssAcquisitionEvent.Dumpsys(DumpsysGnssData(25f, 1, listOf("GPS"))))
                advanceTimeBy(300)

                fun recorded() = vm.getRinexEpochs().map { it.observations.single().dopplerHz }
                assertEquals(listOf(1.0), recorded())
                assertEquals(1L, vm.processedEpochCount.value)
                assertEquals(1, firstReadings.values.single().size)

                events.emit(measurement(2))
                advanceTimeBy(30)
                events.emit(measurement(3))
                runCurrent() // 仍在同一个 250 ms 采样周期内
                assertEquals(listOf(1.0, 2.0, 3.0), recorded())
                assertEquals((1L..3L).map(initialTime::plusMillis), vm.getRinexEpochs().map { it.timestamp })
                assertEquals(3L, vm.processedEpochCount.value)
                assertEquals(3L, vm.epochTiming.value.arrivalFallbacks)
                assertEquals(3, vm.rinexEpochCount.value)
                assertEquals(1, snapshots.subscriptionCount.value)
                repeat(20) { vm.saveSnapshotNow() }
                runCurrent()
                assertEquals(1, snapshots.subscriptionCount.value)

                val ttff = vm.ttffState.value
                assertTrue(ttff is TtffState.Completed)
                vm.onPermissionChanged(true) // onResume 不是重试
                runCurrent()
                assertEquals(ttff, vm.ttffState.value)
                assertEquals(3L, vm.processedEpochCount.value)
                vm.startListening() // 显式重试
                runCurrent()
                assertTrue(vm.ttffState.value is TtffState.Measuring)
                assertEquals(0L, vm.processedEpochCount.value)
                events.emit(location)
                advanceTimeBy(300)
                assertTrue(vm.ttffState.value is TtffState.Measuring)
                events.emit(location.copy(location = location.location.copy(timestamp = 43L)))
                advanceTimeBy(300)
                assertTrue(vm.ttffState.value is TtffState.Completed)
                assertEquals(listOf(1.0, 2.0, 3.0), recorded())
                vm.onPermissionChanged(false)
                runCurrent()
                assertEquals(0, events.subscriptionCount.value)
                assertEquals(SatelliteUiState.PermissionRequired, vm.uiState.value)
                vm.onPermissionChanged(true)
                runCurrent()
                assertEquals(1, events.subscriptionCount.value)
                events.emit(measurement(4)) // 第一帧卫星状态之前
                runCurrent()
                assertEquals(listOf(1.0, 2.0, 3.0, 4.0), recorded())
                assertEquals(1L, vm.processedEpochCount.value)
            } finally {
                vm.viewModelScope.cancel()
                runCurrent()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun signalTrendsUseTimeNotFrameCountAndKeepPreviousSnapshotsUnchanged() {
        val trends = SignalTrends()
        val secondBand = satellite.copy(carrierFrequencyHz = 1_176_450_000f, cn0DbHz = 25f)
        trends.append(listOf(satellite, secondBand), null, 0L)
        val old = trends.signalHistory.value
        repeat(120) { trends.append(listOf(satellite), null, (it + 1) * 250L) }
        assertEquals(121, trends.readingsFor(satellite).size)
        assertEquals(25f, trends.readingsFor(secondBand).single().cn0DbHz)
        assertTrue(old.values.all { it.size == 1 })
        trends.append(emptyList(), null, 60_000L)
        assertFalse(trends.readingsFor(satellite).isEmpty())
        assertTrue(trends.readingsFor(secondBand).isEmpty())
        trends.append(emptyList(), null, 90_000L)
        assertTrue(trends.signalHistory.value.isEmpty())
    }
}
