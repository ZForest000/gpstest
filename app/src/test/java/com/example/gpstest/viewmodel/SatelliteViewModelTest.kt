package com.example.gpstest.viewmodel

import android.app.Application
import com.example.gpstest.domain.model.AntennaInfo
import com.example.gpstest.domain.model.CapabilityKey
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.MultipathIndicator
import com.example.gpstest.domain.model.NavigationMessageFrame
import com.example.gpstest.domain.model.ProbeOutcome
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.repository.GnssRepository
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * SatelliteViewModel 测试。覆盖分组、TTFF、信号历史环形缓冲、快照节流、权限与错误态。
 *
 * 策略：
 * - Dispatchers.setMain(StandardTestDispatcher) 驯化 viewModelScope（init 即调 loadHistory）
 * - GnssRepository 用 MockK，返回可推送的 SharedFlow 模拟数据流
 * - historyRepository 可空；测快照时用 mock
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SatelliteViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val application: Application = mockk(relaxed = true)

    private fun makeSatellite(
        svid: Int = 1,
        constellation: Constellation = Constellation.GPS,
        cn0DbHz: Float = 30f,
        usedInFix: Boolean = true,
        azimuthDegrees: Float = 0f,
        elevationDegrees: Float = 45f,
        measurementState: Int? = null,
        measurementCn0DbHz: Double? = null,
    ): GnssSatellite =
        GnssSatellite(
            svid = svid,
            constellation = constellation,
            rawConstellationType = constellation.constellationType,
            cn0DbHz = cn0DbHz,
            azimuthDegrees = azimuthDegrees,
            elevationDegrees = elevationDegrees,
            hasAlmanac = true,
            hasEphemeris = true,
            usedInFix = usedInFix,
            carrierFrequencyHz = null,
            carrierCycles = null,
            dopplerShiftHz = null,
            timeNanos = 0L,
            multipathIndicator = MultipathIndicator.NOT_DETECTED,
            measurementState = measurementState,
            measurementCn0DbHz = measurementCn0DbHz,
        )

    private fun makeAntennaInfo(): AntennaInfo =
        AntennaInfo(
            carrierFrequencyMHz = 1575.42,
            pcoXMm = 0.0,
            pcoYMm = 0.0,
            pcoZMm = 0.0,
            pcoXUncertaintyMm = 1.0,
            pcoYUncertaintyMm = 1.0,
            pcoZUncertaintyMm = 1.0,
            pcvSummary = null,
        )

    private fun makeFrame(): NavigationMessageFrame =
        NavigationMessageFrame(
            constellation = Constellation.GPS,
            svid = 1,
            type = 1,
            status = 0,
            messageId = 1,
            submessageId = 0,
            data = byteArrayOf(0x22.toByte()),
            timestampMs = 0L,
        )

    private fun makeLocation(): LocationInfo =
        LocationInfo(
            latitude = 39.9,
            longitude = 116.4,
            altitude = 50.0,
            accuracy = 5f,
            speed = 0f,
            bearing = 0f,
            timestamp = System.currentTimeMillis(),
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // --- startListening + 分组 ---

    @Test
    fun `startListening groups satellites into usedInFix visibleOnly searching`() =
        runTest(testDispatcher) {
            val sats =
                listOf(
                    makeSatellite(svid = 1, usedInFix = true, cn0DbHz = 35f),
                    makeSatellite(svid = 2, usedInFix = false, cn0DbHz = 30f), // visibleOnly
                    makeSatellite(svid = 3, usedInFix = false, cn0DbHz = 0f), // searching
                )
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(sats))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue("应为 Success，实际: $state", state is SatelliteUiState.Success)
            val success = state as SatelliteUiState.Success
            assertEquals(3, success.totalCount)
            assertEquals(1, success.usedInFix.size)
            assertEquals(1, success.visibleOnly.size)
            assertEquals(1, success.searching.size)
            assertEquals(1, success.usedInFix[0].svid)
        }

    @Test
    fun `startListening sets Error state when repository flow throws`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns
                kotlinx.coroutines.flow.flow {
                    throw RuntimeException("sensor unavailable")
                }
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue("应为 Error，实际: $state", state is SatelliteUiState.Error)
            assertTrue((state as SatelliteUiState.Error).message.contains("sensor unavailable"))
        }

    // --- TTFF ---

    @Test
    fun `DOP history keeps the most recent 60 valid samples`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 70)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())
            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            val satellites =
                listOf(
                    makeSatellite(svid = 1, azimuthDegrees = 20f, elevationDegrees = 25f),
                    makeSatellite(svid = 2, azimuthDegrees = 120f, elevationDegrees = 45f),
                    makeSatellite(svid = 3, azimuthDegrees = 220f, elevationDegrees = 35f),
                    makeSatellite(svid = 4, azimuthDegrees = 310f, elevationDegrees = 60f),
                )

            viewModel.startListening()
            advanceUntilIdle()
            repeat(61) { dataFlow.emit(GnssData(satellites)) }
            advanceUntilIdle()

            assertEquals(60, viewModel.dopHistory.value.size)
            assertTrue(viewModel.dopHistory.value.all { it.satelliteCount == 4 })
        }

    @Test
    fun `ttffState transitions to Completed on first non-null location`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            // 初始为 Measuring
            assertTrue(viewModel.ttffState.value is TtffState.Measuring)
            viewModel.startListening()
            advanceUntilIdle()

            dataFlow.emit(GnssData(satellites = listOf(makeSatellite()), location = makeLocation()))
            advanceUntilIdle()

            val ttff = viewModel.ttffState.value
            assertTrue("应为 Completed，实际: $ttff", ttff is TtffState.Completed)
            assertTrue((ttff as TtffState.Completed).ttffMs >= 0)
        }

    @Test
    fun `ttffState stays Completed on subsequent locations (idempotent)`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            dataFlow.emit(GnssData(listOf(makeSatellite()), location = makeLocation()))
            advanceUntilIdle()
            val firstTtff = (viewModel.ttffState.value as TtffState.Completed).ttffMs

            dataFlow.emit(GnssData(listOf(makeSatellite()), location = makeLocation()))
            advanceUntilIdle()

            // 不应重新测量
            assertEquals(firstTtff, (viewModel.ttffState.value as TtffState.Completed).ttffMs)
        }

    @Test
    fun `resetTtff returns ttffState to Measuring`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)

            viewModel.resetTtff()

            assertTrue(viewModel.ttffState.value is TtffState.Measuring)
        }

    // --- 信号历史环形缓冲 ---

    @Test
    fun `signal history retains the last 60 seconds per signal`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 100)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            var elapsed = 0L
            val viewModel = SatelliteViewModel(application, repository, historyRepository, elapsedRealtime = { elapsed })
            viewModel.startListening()
            advanceUntilIdle()

            // 同一颗卫星推送 61 帧
            val sat = makeSatellite(svid = 7, constellation = Constellation.GPS, cn0DbHz = 40f)
            repeat(61) {
                dataFlow.emit(GnssData(listOf(sat)))
                testScheduler.runCurrent()
                elapsed += 1_000L
            }
            advanceUntilIdle()

            val history = viewModel.getSignalHistoryForSatellite(sat)
            assertEquals("应恰好 60 条，实际: ${history.size}", 60, history.size)
        }

    @Test
    fun `signal history keyed by constellation name underscore svid`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            val sat = makeSatellite(svid = 5, constellation = Constellation.BEIDOU, cn0DbHz = 35f)
            dataFlow.emit(GnssData(listOf(sat)))
            advanceUntilIdle()

            // 键格式 "BEIDOU_5"，不同卫星不串扰
            assertTrue(viewModel.signalHistory.value.containsKey("BEIDOU_5"))
            assertEquals(1, viewModel.getSignalHistoryForSatellite(sat).size)
        }

    @Test
    fun `getSignalHistoryForSatellite returns empty list when no history`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            val history = viewModel.getSignalHistoryForSatellite(makeSatellite(svid = 99))

            assertTrue(history.isEmpty())
        }

    // --- setPermissionDenied ---

    @Test
    fun `setPermissionDenied sets uiState to PermissionRequired`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)

            viewModel.setPermissionDenied()

            assertEquals(SatelliteUiState.PermissionRequired, viewModel.uiState.value)
        }

    // --- historyRepository 为 null 时构造与运行不崩 ---

    @Test
    fun `ViewModel works with null historyRepository`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))

            val viewModel = SatelliteViewModel(application, repository, historyRepository = null)
            viewModel.startListening()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is SatelliteUiState.Success)
            // 无 historyRepository 时历史应为空
            assertTrue(viewModel.historySnapshots.value.isEmpty())
        }

    // --- historySnapshots 从 repository 流入 ---

    @Test
    fun `historySnapshots reflects historyRepository flow`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            val snapshot = SatelliteHistorySnapshot.fromSatellites(emptyList(), 1000L)
            every { historyRepository.historySnapshots } returns flowOf(listOf(snapshot))

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            advanceUntilIdle()

            assertEquals(1, viewModel.historySnapshots.value.size)
            assertEquals(snapshot, viewModel.historySnapshots.value[0])
        }

    // --- clearHistory ---

    @Test
    fun `clearHistory delegates to repository and empties state`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            val snapshot = SatelliteHistorySnapshot.fromSatellites(emptyList(), 1000L)
            every { historyRepository.historySnapshots } returns flowOf(listOf(snapshot))

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            advanceUntilIdle()

            viewModel.clearHistory()
            advanceUntilIdle()

            coVerify { historyRepository.clearHistory() }
            assertTrue(viewModel.historySnapshots.value.isEmpty())
        }

    // --- saveSnapshotNow ---

    @Test
    fun `saveSnapshotNow saves all satellites when in Success state`() =
        runTest(testDispatcher) {
            val sats = listOf(makeSatellite(svid = 1), makeSatellite(svid = 2))
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()
            dataFlow.emit(GnssData(sats))
            advanceUntilIdle()

            viewModel.saveSnapshotNow()
            advanceUntilIdle()

            coVerify { historyRepository.saveSnapshot(any()) }
        }

    @Test
    fun `saveSnapshotNow does nothing when not in Success state`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            // 初始为 Loading，无 Success 状态
            viewModel.saveSnapshotNow()
            advanceUntilIdle()

            coVerify(exactly = 0) { historyRepository.saveSnapshot(any()) }
        }

    // --- 能力实测证据（声明 vs 实测对照）---

    @Test
    fun `capabilityProbes show NOT_LISTENING before start and OBSERVING after`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            every { repository.getNavigationMessages() } returns emptyFlow()
            every { repository.getAntennaInfos() } returns flowOf(emptyList())
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            advanceUntilIdle()
            val before = viewModel.capabilityProbes.value
            assertEquals(3, before.size)
            assertTrue("监听前实测应为 UNKNOWN", before.all { it.observed == ProbeOutcome.UNKNOWN })

            viewModel.startListening()
            advanceUntilIdle()

            val probes = viewModel.capabilityProbes.value
            assertEquals(3, probes.size)
            assertTrue(probes.all { it.observed == ProbeOutcome.OBSERVING })
        }

    @Test
    fun `capabilityProbes marks MEASUREMENTS OBSERVED after measurement-bearing data`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            every { repository.getNavigationMessages() } returns emptyFlow()
            every { repository.getAntennaInfos() } returns flowOf(emptyList())
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            dataFlow.emit(GnssData(listOf(makeSatellite(measurementState = 1))))
            advanceUntilIdle()

            val measurements =
                viewModel.capabilityProbes.value.first { it.key == CapabilityKey.MEASUREMENTS }
            assertEquals(ProbeOutcome.OBSERVED, measurements.observed)
        }

    @Test
    fun `capabilityProbes marks ANTENNA_INFO OBSERVED on non-empty list`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            every { repository.getNavigationMessages() } returns emptyFlow()
            every { repository.getAntennaInfos() } returns flowOf(listOf(makeAntennaInfo()))
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            val antenna =
                viewModel.capabilityProbes.value.first { it.key == CapabilityKey.ANTENNA_INFO }
            assertEquals(ProbeOutcome.OBSERVED, antenna.observed)
        }

    @Test
    fun `capabilityProbes marks NAVIGATION_MESSAGES OBSERVED on first frame`() =
        runTest(testDispatcher) {
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            every { repository.getNavigationMessages() } returns flowOf(makeFrame())
            every { repository.getAntennaInfos() } returns flowOf(emptyList())
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()

            val nav =
                viewModel.capabilityProbes.value.first { it.key == CapabilityKey.NAVIGATION_MESSAGES }
            assertEquals(ProbeOutcome.OBSERVED, nav.observed)
        }

    @Test
    fun `capabilityProbes settle to NOT_OBSERVED after 30s window`() =
        runTest(testDispatcher) {
            var fakeElapsed = 0L
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns flowOf(GnssData(emptyList()))
            every { repository.getNavigationMessages() } returns emptyFlow()
            every { repository.getAntennaInfos() } returns flowOf(emptyList())
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel =
                SatelliteViewModel(
                    application,
                    repository,
                    historyRepository,
                    elapsedRealtime = { fakeElapsed },
                )
            viewModel.startListening()
            // 窗口已满后再推进 ticker，避免 ticker 在窗口内耗尽 31 拍提前退出
            fakeElapsed = 30_000L
            advanceUntilIdle()

            val probes = viewModel.capabilityProbes.value
            assertTrue(probes.all { it.observed == ProbeOutcome.NOT_OBSERVED })
            assertTrue(probes.all { it.remainingMs == null })
        }

    @Test
    fun `capabilityProbes reset evidence on restart`() =
        runTest(testDispatcher) {
            val dataFlow = MutableSharedFlow<GnssData>(extraBufferCapacity = 10)
            val repository: GnssRepository = mockk()
            every { repository.getMeasurementEpochs() } returns emptyFlow()
            every { repository.getGnssData() } returns dataFlow
            every { repository.getNavigationMessages() } returns emptyFlow()
            every { repository.getAntennaInfos() } returns flowOf(emptyList())
            val historyRepository: SatelliteHistoryRepository = mockk(relaxed = true)
            every { historyRepository.historySnapshots } returns flowOf(emptyList())

            val viewModel = SatelliteViewModel(application, repository, historyRepository)
            viewModel.startListening()
            advanceUntilIdle()
            dataFlow.emit(GnssData(listOf(makeSatellite(measurementState = 1))))
            advanceUntilIdle()

            val measurements =
                viewModel.capabilityProbes.value.first { it.key == CapabilityKey.MEASUREMENTS }
            assertEquals(ProbeOutcome.OBSERVED, measurements.observed)

            viewModel.startListening()
            advanceUntilIdle()

            val afterRestart =
                viewModel.capabilityProbes.value.first { it.key == CapabilityKey.MEASUREMENTS }
            assertEquals(ProbeOutcome.OBSERVING, afterRestart.observed)
        }
}
