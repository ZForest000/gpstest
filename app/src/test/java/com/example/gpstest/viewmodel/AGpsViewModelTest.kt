package com.example.gpstest.viewmodel

import android.app.Application
import android.net.Uri
import com.example.gpstest.R
import com.example.gpstest.domain.model.AGpsSettings
import com.example.gpstest.domain.model.AGpsStatus
import com.example.gpstest.domain.model.DataStatus
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.repository.AGpsRepository
import com.example.gpstest.domain.repository.FileValidationResult
import com.example.gpstest.domain.repository.GnssRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * AGpsViewModel 状态机测试。覆盖下载注入、时间同步、清除、设置更新、验证的状态流转。
 *
 * 策略：
 * - Dispatchers.setMain(StandardTestDispatcher) 驯化 viewModelScope
 * - AGpsRepository 用 MockK relaxed mock
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AGpsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val application: Application = mockk(relaxed = true)
    private val repository: AGpsRepository = mockk(relaxed = true)

    // 默认 Flow 桩：避免 lazy 属性访问时崩
    private val statusFlow = MutableStateFlow(AGpsStatus())
    private val settingsFlow = MutableStateFlow(AGpsSettings())
    private val historyFlow = MutableStateFlow<List<com.example.gpstest.domain.model.AGpsInjectionRecord>>(emptyList())

    private lateinit var viewModel: AGpsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { repository.status } returns statusFlow
        every { repository.settings } returns settingsFlow
        every { repository.injectionHistory } returns historyFlow
        every { application.getString(R.string.agps_import_submitted) } returns "文件已导入，注入请求已提交"
        every { application.getString(R.string.agps_import_fail) } returns "导入失败"
        every { application.getString(R.string.agps_xtra_submitted) } returns
            "XTRA 注入请求已提交"
        every { application.getString(R.string.agps_download_fail) } returns "下载失败"
        every { application.getString(R.string.agps_time_submitted) } returns "时间注入请求已提交"
        every { application.getString(R.string.agps_time_sync_fail) } returns "时间同步失败"
        every { application.getString(R.string.agps_clear_submitted) } returns "辅助数据清除请求已提交"
        every { application.getString(R.string.agps_clear_fail) } returns "清除失败"
        every { application.getString(R.string.agps_file_validate_success) } returns "文件验证通过"
        every { application.getString(R.string.agps_source_validate_success) } returns "下载源验证通过"
        every { application.getString(R.string.agps_validation_fail) } returns "验证失败"
        viewModel = AGpsViewModel(application, repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // --- downloadAndInject 状态机 ---

    @Test
    fun `downloadAndInject emits a submission message when repository succeeds`() =
        runTest(testDispatcher) {
            coEvery { repository.downloadAndInject() } returns Result.success(Unit)

            viewModel.downloadAndInject()
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(!viewModel.messages.first().isError)
        }

    @Test
    fun `downloadAndInject emits an error message when repository fails`() =
        runTest(testDispatcher) {
            coEvery { repository.downloadAndInject() } returns
                Result.failure(Exception("network down"))

            viewModel.downloadAndInject()
            advanceUntilIdle()

            val state = viewModel.messages.first()
            assertTrue(state.isError)
            assertTrue(state.text.contains("network down"))
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
        }

    @Test
    fun `downloadAndInject falls back to default message when exception has no message`() =
        runTest(testDispatcher) {
            coEvery { repository.downloadAndInject() } returns Result.failure(Exception())

            viewModel.downloadAndInject()
            advanceUntilIdle()

            val state = viewModel.messages.first()
            assertEquals("下载失败", state.text)
        }

    // --- injectTime 状态机 ---

    @Test
    fun `injectTime emits a submission message on repository success`() =
        runTest(testDispatcher) {
            coEvery { repository.injectTime() } returns Result.success(Unit)

            viewModel.injectTime()
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(!viewModel.messages.first().isError)
        }

    @Test
    fun `injectTime emits an error message on repository failure`() =
        runTest(testDispatcher) {
            coEvery { repository.injectTime() } returns Result.failure(Exception("HAL busy"))

            viewModel.injectTime()
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(viewModel.messages.first().isError)
        }

    // --- clearApsData 状态机 ---

    @Test
    fun `clearApsData emits a submission message on repository success`() =
        runTest(testDispatcher) {
            coEvery { repository.clearApsData() } returns Result.success(Unit)

            viewModel.clearApsData()
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(!viewModel.messages.first().isError)
        }

    @Test
    fun `clearApsData emits an error message on repository failure`() =
        runTest(testDispatcher) {
            coEvery { repository.clearApsData() } returns Result.failure(Exception("denied"))

            viewModel.clearApsData()
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(viewModel.messages.first().isError)
        }

    // --- updateSettings ---

    @Test
    fun `updateSettings calls repository updateSettings`() =
        runTest(testDispatcher) {
            val settings = AGpsSettings(autoUpdateEnabled = true, updateIntervalHours = 12)

            viewModel.updateSettings(settings)
            advanceUntilIdle()

            coVerify { repository.updateSettings(settings) }
        }

    // --- importAndInject 状态机 ---

    @Test
    fun `importAndInject emits a submission message when repository succeeds`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "content://downloads/xtra.bin"
            coEvery { repository.importAndInject("content://downloads/xtra.bin") } returns
                Result.success(Unit)

            viewModel.importAndInject(uri)
            advanceUntilIdle()

            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            val message = viewModel.messages.first()
            assertTrue(!message.isError)
            assertEquals(
                "文件已导入，注入请求已提交",
                message.text,
            )
            coVerify { repository.importAndInject("content://downloads/xtra.bin") }
        }

    @Test
    fun `importAndInject emits an error message when repository fails`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "content://downloads/bad.bin"
            coEvery { repository.importAndInject("content://downloads/bad.bin") } returns
                Result.failure(Exception("invalid xtra"))

            viewModel.importAndInject(uri)
            advanceUntilIdle()

            val state = viewModel.messages.first()
            assertTrue(state.isError)
            assertTrue(state.text.contains("invalid xtra"))
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
        }

    @Test
    fun `importAndInject falls back to default message when exception has no message`() =
        runTest(testDispatcher) {
            val uri = mockk<Uri>()
            every { uri.toString() } returns "content://downloads/xtra.bin"
            coEvery { repository.importAndInject(any()) } returns Result.failure(Exception())

            viewModel.importAndInject(uri)
            advanceUntilIdle()

            val state = viewModel.messages.first()
            assertEquals("导入失败", state.text)
        }

    // --- clearInjectionHistory ---

    @Test
    fun `clearInjectionHistory calls repository clearInjectionHistory`() =
        runTest(testDispatcher) {
            coEvery { repository.clearInjectionHistory() } just Runs

            viewModel.clearInjectionHistory()
            advanceUntilIdle()

            coVerify(exactly = 1) { repository.clearInjectionHistory() }
        }

    // --- validateCurrentSource ---

    @Test
    fun `validateCurrentSource exposes valid result and completion message`() =
        runTest(testDispatcher) {
            val valid = FileValidationResult(isValid = true, fileSize = 2048)
            coEvery { repository.validateCurrentSource() } returns valid

            viewModel.validateCurrentSource()
            advanceUntilIdle()

            assertEquals(valid, viewModel.validationResult.value)
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(!viewModel.messages.first().isError)
        }

    @Test
    fun `validateCurrentSource exposes invalid result and error message`() =
        runTest(testDispatcher) {
            val invalid =
                FileValidationResult(
                    isValid = false,
                    fileSize = 0,
                    errorMessage = "数据损坏",
                    errorType = "INVALID_FORMAT",
                )
            coEvery { repository.validateCurrentSource() } returns invalid

            viewModel.validateCurrentSource()
            advanceUntilIdle()

            assertEquals(invalid, viewModel.validationResult.value)
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertTrue(viewModel.messages.first().isError)
        }

    // --- 纯逻辑方法 ---

    @Test
    fun `clearValidationResult resets validationResult to null`() {
        viewModel.clearValidationResult()
        assertNull(viewModel.validationResult.value)
    }

    // --- lazy Flow 传播（访问属性触发 lazy 收集）---

    @Test
    fun `settings StateFlow reflects repository settings changes`() =
        runTest(testDispatcher) {
            // 触发 lazy 初始化，开启 viewModelScope 收集
            val initial = viewModel.settings.value
            assertEquals(AGpsSettings(), initial)

            val newSettings = AGpsSettings(updateIntervalHours = 6)
            settingsFlow.value = newSettings
            advanceUntilIdle()

            assertEquals(newSettings, viewModel.settings.value)
        }

    @Test
    fun `status StateFlow reflects repository status changes`() =
        runTest(testDispatcher) {
            viewModel.onLocationPermissionChanged(true)
            val initial = viewModel.status.value
            assertEquals(AGpsStatus(), initial)

            val newStatus =
                AGpsStatus(
                    timeStatus = DataStatus.VALID,
                    ephemerisStatus = DataStatus.VALID,
                )
            statusFlow.value = newStatus
            advanceUntilIdle()

            assertEquals(newStatus, viewModel.status.value)
        }

    @Test
    fun `unexpected command exception reports failure and restores idle`() =
        runTest(testDispatcher) {
            coEvery { repository.clearApsData() } throws IllegalStateException("unexpected")

            viewModel.clearApsData()
            advanceUntilIdle()

            assertEquals(AGpsMessage("unexpected", isError = true), viewModel.messages.first())
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
        }

    @Test
    fun `repeated tap during a command does not dispatch twice`() =
        runTest(testDispatcher) {
            val finish = CompletableDeferred<Unit>()
            coEvery { repository.injectTime() } coAnswers {
                finish.await()
                Result.success(Unit)
            }

            viewModel.injectTime()
            runCurrent()
            viewModel.injectTime()
            runCurrent()
            assertEquals(AGpsUiState.Injecting, viewModel.uiState.value)
            coVerify(exactly = 1) { repository.injectTime() }

            finish.complete(Unit)
            advanceUntilIdle()
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
            assertEquals("时间注入请求已提交", viewModel.messages.first().text)
        }

    @Test
    fun `receiver observation ignores replayed data and releases the shared collector`() =
        runTest(testDispatcher) {
            val gnss = mockk<GnssRepository>()
            val snapshots = MutableSharedFlow<GnssData>(replay = 1)
            val old = mockk<GnssSatellite> { every { timeNanos } returns 99L }
            val fresh = mockk<GnssSatellite> { every { timeNanos } returns 101L }
            snapshots.emit(GnssData(listOf(old)))
            every { gnss.getGnssData() } returns snapshots
            coEvery { repository.observeReceiverData(any(), any()) } returns true
            every { application.getString(R.string.agps_receiver_observed) } returns "Receiver report"
            viewModel = AGpsViewModel(application, repository, gnss, nanoTime = { 100L })
            viewModel.onLocationPermissionChanged(true)

            viewModel.observeReceiverData()
            runCurrent()
            assertEquals(1, snapshots.subscriptionCount.value)
            coVerify(exactly = 0) { repository.observeReceiverData(any(), any()) }

            snapshots.emit(GnssData(listOf(fresh)))
            runCurrent()
            assertEquals(0, snapshots.subscriptionCount.value)
            assertEquals(AGpsMessage("Receiver report", isError = false), viewModel.messages.first())
            coVerify(exactly = 1) { repository.observeReceiverData(listOf(fresh), 101L) }
        }

    @Test
    fun `leaving the receiver observation screen cancels the collection`() =
        runTest(testDispatcher) {
            val gnss = mockk<GnssRepository>()
            val snapshots = MutableSharedFlow<GnssData>()
            every { gnss.getGnssData() } returns snapshots
            viewModel = AGpsViewModel(application, repository, gnss, nanoTime = { 100L })
            viewModel.onLocationPermissionChanged(true)

            viewModel.observeReceiverData()
            runCurrent()
            assertEquals(1, snapshots.subscriptionCount.value)

            viewModel.stopObservingReceiver()
            runCurrent()
            assertEquals(0, snapshots.subscriptionCount.value)
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
        }

    @Test
    fun `without precise permission receiver observation cannot subscribe`() =
        runTest(testDispatcher) {
            val gnss = mockk<GnssRepository>()
            viewModel = AGpsViewModel(application, repository, gnss)

            viewModel.observeReceiverData()
            runCurrent()

            verify(exactly = 0) { gnss.getGnssData() }
            coVerify(exactly = 0) { repository.observeReceiverData(any(), any()) }
            assertEquals(AGpsUiState.Idle, viewModel.uiState.value)
        }

    @Test
    fun `revoking precise permission cancels collection and removes receiver evidence`() =
        runTest(testDispatcher) {
            val gnss = mockk<GnssRepository>()
            val snapshots = MutableSharedFlow<GnssData>()
            every { gnss.getGnssData() } returns snapshots
            viewModel = AGpsViewModel(application, repository, gnss, nanoTime = { 100L })
            val previous = AGpsStatus(ephemerisStatus = DataStatus.VALID, receiverObservationTime = 42L)
            statusFlow.value = previous
            val observedStatus = viewModel.status
            viewModel.onLocationPermissionChanged(true)
            viewModel.observeReceiverData()
            runCurrent()
            assertEquals(1, snapshots.subscriptionCount.value)
            assertEquals(previous, observedStatus.value)

            viewModel.onLocationPermissionChanged(false)
            viewModel.observeReceiverData()
            runCurrent()

            assertEquals(0, snapshots.subscriptionCount.value)
            assertEquals(DataStatus.UNKNOWN, observedStatus.value.ephemerisStatus)
            assertNull(observedStatus.value.receiverObservationTime)
            coVerify(exactly = 1) { repository.clearReceiverObservation() }
            verify(exactly = 1) { gnss.getGnssData() }
        }
}
