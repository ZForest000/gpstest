package com.example.gpstest.domain.repository

import android.content.Context
import android.net.Uri
import com.example.gpstest.R
import com.example.gpstest.data.local.AGpsFileHandler
import com.example.gpstest.data.local.AGpsInjectionHistoryStore
import com.example.gpstest.data.local.AGpsSettingsStore
import com.example.gpstest.data.source.AGpsDataSource
import com.example.gpstest.data.source.AGpsDownloader
import com.example.gpstest.data.validator.XtraDataValidator
import com.example.gpstest.domain.model.AGpsInjectionRecord
import com.example.gpstest.domain.model.AGpsSettings
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.DataStatus
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.InjectionSource
import com.example.gpstest.domain.model.InjectionType
import com.example.gpstest.domain.model.MultipathIndicator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * AGpsRepositoryImpl 单元测试。覆盖多 URL 回退、注入验证阈值、历史记录上限、时间衰减状态机。
 *
 * 策略：依赖用 MockK 桩，注入真实 XtraDataValidator（显式参数，避开 BuildConfig.DEBUG 默认）。
 * isReturnDefaultValues=true 让裸 android.util.Log 静默返回默认值。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AGpsRepositoryImplTest {
    private val context: Context = mockk(relaxed = true)
    private val dataSource: AGpsDataSource = mockk(relaxed = true)
    private val downloader: AGpsDownloader = mockk(relaxed = true)
    private val fileHandler: AGpsFileHandler = mockk(relaxed = true)
    private val settingsStore: AGpsSettingsStore = mockk(relaxed = true)
    private val historyStore: AGpsInjectionHistoryStore = mockk(relaxed = true)

    // 有状态 mock：模拟 DataStore，使 addRecord 的 store-merge 在单测中可累积
    private val historyFlow = MutableStateFlow<List<AGpsInjectionRecord>>(emptyList())
    private var storedHistory: List<AGpsInjectionRecord>
        get() = historyFlow.value
        set(value) {
            historyFlow.value = value
        }
    private var nanoTime = 10_000_000_000L

    // strictMode=false 以跳过 MIME 校验，让 makeValidData() 通过；显式传参避开 BuildConfig.DEBUG
    private val validator =
        XtraDataValidator(
            minSizeBytes = 1024,
            maxSizeBytes = 2 * 1024 * 1024,
            strictMode = false,
        )

    private val defaultUrls =
        listOf(
            "https://xtrapath1.izatcloud.net/xtra3grc.bin",
            "https://xtrapath2.izatcloud.net/xtra3grc.bin",
            "https://xtrapath3.izatcloud.net/xtra3grc.bin",
        )

    @Before
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { context.getString(R.string.agps_file_read_fail) } returns "无法读取文件"
        every { context.getString(R.string.agps_validation_fail) } returns "验证失败"
        every { context.getString(R.string.agps_cache_write_fail) } returns "写入缓存失败"
        every { context.getString(R.string.agps_inject_fail) } returns "注入失败"
        storedHistory = emptyList()
        every { historyStore.history } returns historyFlow
        every { context.getString(R.string.agps_request_history_unsaved) } returns "Request history unsaved"
        coEvery { historyStore.replaceAll(any()) } coAnswers {
            storedHistory = firstArg()
        }
        coEvery { settingsStore.updateLastAutoUpdateTime(any()) } returns Unit
        coEvery { historyStore.clear() } coAnswers {
            storedHistory = emptyList()
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
    }

    private fun makeRepository(
        settings: AGpsSettings = AGpsSettings(downloadUrl = "https://user.example.com/xtra.bin"),
        schedule: (AGpsSettings) -> Unit = {},
    ): AGpsRepositoryImpl {
        every { settingsStore.settings } returns flowOf(settings)
        return AGpsRepositoryImpl(
            context,
            dataSource,
            downloader,
            fileHandler,
            settingsStore,
            historyStore,
            validator,
            scheduleUpdate = schedule,
            currentTimeMillis = { 1234L },
            nanoTime = { nanoTime },
        )
    }

    /** 有效二进制数据：字节数组循环填充 0-255，足够大小通过校验。 */
    private fun makeValidData(size: Int = 2048): ByteArray = ByteArray(size) { (it % 256).toByte() }

    private fun makeSatellite(
        svid: Int = 1,
        hasEphemeris: Boolean = true,
        hasAlmanac: Boolean = true,
        constellation: Constellation = Constellation.GPS,
    ): GnssSatellite =
        GnssSatellite(
            svid = svid,
            constellation = constellation,
            rawConstellationType = constellation.constellationType,
            cn0DbHz = 30f,
            azimuthDegrees = 0f,
            elevationDegrees = 45f,
            hasAlmanac = hasAlmanac,
            hasEphemeris = hasEphemeris,
            usedInFix = true,
            carrierFrequencyHz = null,
            carrierCycles = null,
            dopplerShiftHz = null,
            timeNanos = 0L,
            multipathIndicator = MultipathIndicator.NOT_DETECTED,
        )

    // --- downloadAndInject: 多 URL 回退 ---

    @Test
    fun `downloadAndInject returns success when user URL downloads and injects successfully`() =
        runTest {
            val repo = makeRepository()
            val validData = makeValidData()
            coEvery { downloader.download(any()) } returns Result.success(validData)
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            // 用户 URL 成功则不应尝试默认 URL 的注入
            coVerify(exactly = 1) { downloader.download(any()) }
            coVerify(exactly = 1) { dataSource.injectXtraFromUrl(any()) }
        }

    @Test
    fun `downloadAndInject falls back to default URL when user URL download fails`() =
        runTest {
            val userUrl = "https://user.example.com/xtra.bin"
            val repo = makeRepository(settings = AGpsSettings(downloadUrl = userUrl))
            every { downloader.getDefaultUrls() } returns defaultUrls
            // 用户 URL 失败，第一个默认 URL 成功
            coEvery { downloader.download(userUrl) } returns
                Result.failure(IOException("connection refused"))
            coEvery { downloader.download(defaultUrls[0]) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(defaultUrls[0]) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            coVerify { downloader.download(userUrl) }
            coVerify { downloader.download(defaultUrls[0]) }
            coVerify(exactly = 0) { downloader.download(defaultUrls[1]) }
        }

    @Test
    fun `downloadAndInject skips blank user URL and starts from default URLs`() =
        runTest {
            val repo = makeRepository(settings = AGpsSettings(downloadUrl = "   "))
            every { downloader.getDefaultUrls() } returns defaultUrls
            coEvery { downloader.download(defaultUrls[0]) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(defaultUrls[0]) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            // 空白 URL 应被过滤，第一个尝试的是默认 URL
            coVerify { downloader.download(defaultUrls[0]) }
        }

    @Test
    fun `downloadAndInject de-duplicates user URL equal to a default URL`() =
        runTest {
            val repo =
                makeRepository(
                    settings = AGpsSettings(downloadUrl = defaultUrls[0]),
                )
            every { downloader.getDefaultUrls() } returns defaultUrls
            coEvery { downloader.download(defaultUrls[0]) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(defaultUrls[0]) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            // 去重后 defaultUrls[0] 只尝试一次
            coVerify(exactly = 1) { downloader.download(defaultUrls[0]) }
            coVerify(exactly = 0) { downloader.download(defaultUrls[1]) }
        }

    @Test
    fun `downloadAndInject returns failure when all URLs fail download`() =
        runTest {
            val repo = makeRepository()
            every { downloader.getDefaultUrls() } returns defaultUrls
            coEvery { downloader.download(any()) } returns
                Result.failure(IOException("network error"))

            val result = repo.downloadAndInject()

            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()?.message.orEmpty()
            // 错误信息应包含失败原因
            assertTrue("应包含 network error，实际: $message", message.contains("network error"))
        }

    @Test
    fun `downloadAndInject continues to next URL when download returns empty data`() =
        runTest {
            val userUrl = "https://user.example.com/xtra.bin"
            val repo = makeRepository(settings = AGpsSettings(downloadUrl = userUrl))
            every { downloader.getDefaultUrls() } returns defaultUrls
            // 用户 URL 返回空数据（isFailure=false 但 data 为空）
            coEvery { downloader.download(userUrl) } returns Result.success(ByteArray(0))
            coEvery { downloader.download(defaultUrls[0]) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(defaultUrls[0]) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            coVerify { downloader.download(defaultUrls[0]) }
        }

    @Test
    fun `downloadAndInject continues to next URL when injection fails`() =
        runTest {
            val userUrl = "https://user.example.com/xtra.bin"
            val repo = makeRepository(settings = AGpsSettings(downloadUrl = userUrl))
            every { downloader.getDefaultUrls() } returns defaultUrls
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            // 用户 URL 注入失败，默认 URL[0] 注入成功
            coEvery { dataSource.injectXtraFromUrl(userUrl) } returns
                Result.failure(IOException("HAL rejected"))
            coEvery { dataSource.injectXtraFromUrl(defaultUrls[0]) } returns Result.success(Unit)

            val result = repo.downloadAndInject()

            assertTrue(result.isSuccess)
            coVerify { dataSource.injectXtraFromUrl(userUrl) }
            coVerify { dataSource.injectXtraFromUrl(defaultUrls[0]) }
        }

    @Test
    fun `downloadAndInject records success in injection history on success`() =
        runTest {
            val repo = makeRepository()
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)

            repo.downloadAndInject()

            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertTrue(history[0].success)
            assertEquals(InjectionType.XTRA, history[0].type)
            assertNull(history[0].errorMessage)
        }

    @Test
    fun `downloadAndInject records failure with error message when all methods fail`() =
        runTest {
            val repo = makeRepository()
            every { downloader.getDefaultUrls() } returns defaultUrls
            coEvery { downloader.download(any()) } returns
                Result.failure(IOException("timeout"))

            repo.downloadAndInject()

            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertFalse(history[0].success)
            assertNotNull(history[0].errorMessage)
        }

    // --- receiver observations are separate from command submission ---

    @Test
    fun `empty receiver observation leaves status unknown`() =
        runTest {
            val repo = makeRepository()

            assertFalse(repo.observeReceiverData(emptyList(), nanoTime - 1))
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
        }

    @Test
    fun `receiver observation distinguishes all some and no satellites reporting aid`() =
        runTest {
            val repo = makeRepository()
            val satellites =
                listOf(
                    makeSatellite(svid = 1, hasEphemeris = true, hasAlmanac = false),
                    makeSatellite(svid = 2, hasEphemeris = false, hasAlmanac = false),
                )

            assertTrue(repo.observeReceiverData(satellites, nanoTime - 2))
            assertEquals(DataStatus.PARTIAL, repo.status.first().ephemerisStatus)
            assertEquals(DataStatus.MISSING, repo.status.first().almanacStatus)
            assertEquals(DataStatus.UNKNOWN, repo.status.first().timeStatus)

            assertTrue(repo.observeReceiverData(listOf(makeSatellite()), nanoTime - 1))
            assertEquals(DataStatus.VALID, repo.status.first().ephemerisStatus)
            assertNotNull(repo.status.first().receiverObservationTime)
        }

    @Test
    fun `receiver observation cannot reuse a sample predating a submitted clear`() =
        runTest {
            val repo = makeRepository()
            val satellites = listOf(makeSatellite())
            assertTrue(repo.observeReceiverData(satellites, nanoTime - 1))
            coEvery { dataSource.clearApsData() } returns Result.success(Unit)
            repo.clearApsData()

            assertFalse(repo.observeReceiverData(satellites, nanoTime - 1))
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
            nanoTime += 1_000_000L
            assertTrue(repo.observeReceiverData(satellites, nanoTime))
            assertEquals(DataStatus.VALID, repo.status.first().ephemerisStatus)
            assertEquals(
                InjectionType.CLEAR,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
        }

    @Test
    fun `refresh expires old observed statuses instead of estimating from request time`() =
        runTest {
            val repo = makeRepository()
            assertTrue(repo.observeReceiverData(listOf(makeSatellite()), nanoTime - 1))

            nanoTime += 61_000_000_000L
            repo.refreshStatus()

            assertNull(repo.status.first().receiverObservationTime)
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
        }

    // --- addRecord: 历史记录上限 50 ---

    @Test
    fun `injection history is capped at 50 records`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            // 连续注入 60 次，触发 60 条记录
            repeat(60) { repo.injectTime() }

            val history = repo.injectionHistory.first()
            assertTrue("历史应限制在 50 条以内，实际: ${history.size}", history.size <= 50)
            assertEquals(50, history.size)
        }

    @Test
    fun `injection history newest record is at head`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            repo.injectTime()

            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertEquals(InjectionType.TIME, history[0].type)
        }

    // --- refreshStatus: 时间衰减 ---

    @Test
    fun `refreshStatus sets all statuses to UNKNOWN when never injected`() =
        runTest {
            val repo = makeRepository()

            repo.refreshStatus()

            val status = repo.status.first()
            assertEquals(DataStatus.UNKNOWN, status.timeStatus)
            assertEquals(DataStatus.UNKNOWN, status.ephemerisStatus)
            assertEquals(DataStatus.UNKNOWN, status.almanacStatus)
        }

    @Test
    fun `refresh does not classify a submitted XTRA request as receiver aid`() =
        runTest {
            val repo = makeRepository()
            // A successfully dispatched request is not a receiver observation.
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)
            repo.downloadAndInject()

            repo.refreshStatus()

            assertEquals(
                InjectionType.XTRA,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
            assertEquals(DataStatus.UNKNOWN, repo.status.first().almanacStatus)
        }

    @Test
    fun `refresh does not infer time injection status from a request`() =
        runTest {
            val repo = makeRepository()
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)
            repo.downloadAndInject()

            repo.refreshStatus()

            assertEquals(DataStatus.UNKNOWN, repo.status.first().timeStatus)
        }

    // --- clearApsData ---

    @Test
    fun `clearApsData resets all statuses to UNKNOWN on success`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.clearApsData() } returns Result.success(Unit)
            // Earlier request does not make hardware data valid.
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)
            repo.downloadAndInject()

            val result = repo.clearApsData()

            assertTrue(result.isSuccess)
            val status = repo.status.first()
            assertEquals(DataStatus.UNKNOWN, status.timeStatus)
            assertEquals(DataStatus.UNKNOWN, status.ephemerisStatus)
            assertEquals(DataStatus.UNKNOWN, status.almanacStatus)
            assertEquals(InjectionType.CLEAR, status.lastRequest?.type)
        }

    @Test
    fun `clearApsData leaves status unchanged on failure`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.clearApsData() } returns Result.failure(IOException("denied"))
            val before = repo.status.first()

            val result = repo.clearApsData()

            assertTrue(result.isFailure)
            val after = repo.status.first()
            assertEquals(before, after)
        }

    // --- injectTime ---

    @Test
    fun `injectTime records the submission but leaves device time unknown`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            val result = repo.injectTime()

            assertTrue(result.isSuccess)
            assertEquals(DataStatus.UNKNOWN, repo.status.first().timeStatus)
            assertEquals(
                InjectionType.TIME,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertTrue(history[0].success)
            assertEquals(InjectionType.TIME, history[0].type)
        }

    @Test
    fun `injectTime records failure and leaves time status unchanged on failure`() =
        runTest {
            val repo = makeRepository()
            val statusBefore = repo.status.first()
            coEvery { dataSource.injectTime(any()) } returns Result.failure(IOException("HAL busy"))

            val result = repo.injectTime()

            assertTrue(result.isFailure)
            assertEquals(statusBefore, repo.status.first())
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertFalse(history[0].success)
            assertNotNull(history[0].errorMessage)
        }

    // --- validateCurrentSource ---

    @Test
    fun `validateCurrentSource returns invalid with EMPTY_URL when download URL is blank`() =
        runTest {
            val repo = makeRepository(settings = AGpsSettings(downloadUrl = ""))

            val result = repo.validateCurrentSource()

            assertFalse(result.isValid)
            assertEquals("EMPTY_URL", result.errorType)
        }

    @Test
    fun `validateCurrentSource returns DOWNLOAD_ERROR when download fails`() =
        runTest {
            val repo = makeRepository()
            coEvery { downloader.download(any()) } returns Result.failure(IOException("404"))

            val result = repo.validateCurrentSource()

            assertFalse(result.isValid)
            assertEquals("DOWNLOAD_ERROR", result.errorType)
        }

    @Test
    fun `validateCurrentSource returns EMPTY_DATA when download returns empty bytes`() =
        runTest {
            val repo = makeRepository()
            coEvery { downloader.download(any()) } returns Result.success(ByteArray(0))

            val result = repo.validateCurrentSource()

            assertFalse(result.isValid)
            assertEquals("EMPTY_DATA", result.errorType)
        }

    @Test
    fun `validateCurrentSource returns valid when downloaded data passes validation`() =
        runTest {
            val repo = makeRepository()
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())

            val result = repo.validateCurrentSource()

            assertTrue(result.isValid)
            assertEquals(makeValidData().size, result.fileSize)
        }

    // --- importAndInject ---

    @Test
    fun `importAndInject succeeds when read validate cache and inject all succeed`() =
        runTest {
            val repo = makeRepository()
            val data = makeValidData()
            val cacheFile = File("/tmp/agps_import_xtra.bin")
            coEvery { fileHandler.readFile(any()) } returns Result.success(data)
            coEvery { fileHandler.writeCacheFile("agps_import_xtra.bin", data) } returns
                Result.success(cacheFile)
            coEvery { dataSource.injectXtraFromUrl("file://${cacheFile.absolutePath}") } returns
                Result.success(Unit)

            val result = repo.importAndInject("content://downloads/xtra.bin")

            assertTrue(result.isSuccess)
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertTrue(history[0].success)
            assertEquals(InjectionType.XTRA, history[0].type)
            assertEquals(InjectionSource.MANUAL, history[0].source)
            coVerify { historyStore.replaceAll(match { it.size == 1 && it[0].success }) }
        }

    @Test
    fun `importAndInject fails and records when file read fails`() =
        runTest {
            val repo = makeRepository()
            coEvery { fileHandler.readFile(any()) } returns
                Result.failure(IOException("cannot open"))

            val result = repo.importAndInject("content://downloads/missing.bin")

            assertTrue(result.isFailure)
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertFalse(history[0].success)
            assertEquals(InjectionSource.MANUAL, history[0].source)
            coVerify(exactly = 0) { fileHandler.writeCacheFile(any(), any()) }
            coVerify(exactly = 0) { dataSource.injectXtraFromUrl(any()) }
        }

    @Test
    fun `importAndInject fails and records when validation fails`() =
        runTest {
            val repo = makeRepository()
            coEvery { fileHandler.readFile(any()) } returns Result.success(ByteArray(10))

            val result = repo.importAndInject("content://downloads/tiny.bin")

            assertTrue(result.isFailure)
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertFalse(history[0].success)
            coVerify(exactly = 0) { dataSource.injectXtraFromUrl(any()) }
        }

    @Test
    fun `importAndInject fails and records when injection fails`() =
        runTest {
            val repo = makeRepository()
            val data = makeValidData()
            val cacheFile = File("/tmp/agps_import_xtra.bin")
            coEvery { fileHandler.readFile(any()) } returns Result.success(data)
            coEvery { fileHandler.writeCacheFile(any(), any()) } returns Result.success(cacheFile)
            coEvery { dataSource.injectXtraFromUrl(any()) } returns
                Result.failure(IOException("HAL rejected"))

            val result = repo.importAndInject("content://downloads/xtra.bin")

            assertTrue(result.isFailure)
            val history = repo.injectionHistory.first()
            assertEquals(1, history.size)
            assertFalse(history[0].success)
            assertNotNull(history[0].errorMessage)
        }

    // --- history store wiring ---

    @Test
    fun `history is directly available without hydration`() =
        runTest {
            val stored =
                listOf(
                    AGpsInjectionRecord(
                        id = "1",
                        type = InjectionType.XTRA,
                        source = InjectionSource.MANUAL,
                        timestamp = 100L,
                        success = true,
                    ),
                )
            storedHistory = stored
            val repo = makeRepository()

            assertEquals(stored, repo.injectionHistory.first())
        }

    @Test
    fun `clearInjectionHistory clears memory and store`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)
            repo.injectTime()
            assertEquals(1, repo.injectionHistory.first().size)

            repo.clearInjectionHistory()

            assertTrue(repo.injectionHistory.first().isEmpty())
            coVerify { historyStore.clear() }
        }

    @Test
    fun `addRecord write-through persists history via replaceAll`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            repo.injectTime()

            coVerify {
                historyStore.replaceAll(
                    match { list ->
                        list.size == 1 &&
                            list[0].type == InjectionType.TIME &&
                            list[0].success
                    },
                )
            }
        }

    @Test
    fun `addRecord keeps history previously present on disk`() =
        runTest {
            storedHistory =
                listOf(
                    AGpsInjectionRecord(
                        id = "prior",
                        type = InjectionType.XTRA,
                        source = InjectionSource.MANUAL,
                        timestamp = 100L,
                        success = true,
                    ),
                )
            val repo = makeRepository()
            // Before dispatch, a fresh repository already exposes the durable history.
            assertEquals(
                "prior",
                repo.injectionHistory
                    .first()
                    .single()
                    .id,
            )
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            repo.injectTime()

            val history = repo.injectionHistory.first()
            assertEquals(2, history.size)
            assertEquals(InjectionType.TIME, history[0].type)
            assertEquals("prior", history[1].id)
            assertEquals(2, storedHistory.size)
            assertEquals("prior", storedHistory[1].id)
        }

    @Test
    fun `addRecord preserves successful and failed records from earlier runs`() =
        runTest {
            storedHistory =
                listOf(
                    AGpsInjectionRecord(
                        id = "stored-1",
                        type = InjectionType.XTRA,
                        source = InjectionSource.AUTO_DOWNLOAD,
                        timestamp = 50L,
                        success = true,
                    ),
                    AGpsInjectionRecord(
                        id = "stored-2",
                        type = InjectionType.TIME,
                        source = InjectionSource.MANUAL,
                        timestamp = 40L,
                        success = false,
                        errorMessage = "old",
                    ),
                )
            val repo = makeRepository()
            // A new repository starts with the persisted history available.
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)

            repo.injectTime()

            val history = repo.injectionHistory.first()
            assertEquals(3, history.size)
            assertEquals(InjectionType.TIME, history[0].type)
            assertEquals("stored-1", history[1].id)
            assertEquals("stored-2", history[2].id)
            assertEquals(3, storedHistory.size)
        }

    @Test
    fun `automatic XTRA history and state finish before a competing clear is sent`() =
        runTest {
            val repo = makeRepository(AGpsSettings(autoUpdateEnabled = true))
            coEvery { downloader.download(any()) } returns Result.success(makeValidData())
            coEvery { dataSource.injectXtraFromUrl(any()) } returns Result.success(Unit)
            coEvery { dataSource.clearApsData() } returns Result.success(Unit)
            val firstWriteReached = CompletableDeferred<Unit>()
            val letFirstWriteContinue = CompletableDeferred<Unit>()
            coEvery { historyStore.replaceAll(any()) } coAnswers {
                val pending: List<AGpsInjectionRecord> = firstArg()
                if (pending.first().type == InjectionType.XTRA) {
                    firstWriteReached.complete(Unit)
                    letFirstWriteContinue.await()
                }
                storedHistory = pending
            }

            val automatic = async { repo.runAutomaticUpdate() }
            firstWriteReached.await()
            val clear = async { repo.clearApsData() }
            runCurrent()
            coVerify(exactly = 0) { dataSource.clearApsData() }
            assertFalse(clear.isCompleted)
            letFirstWriteContinue.complete(Unit)
            assertTrue(automatic.await().isSuccess)
            assertTrue(clear.await().isSuccess)

            assertEquals(listOf(InjectionType.CLEAR, InjectionType.XTRA), storedHistory.map { it.type })
            assertEquals(InjectionSource.AUTO_DOWNLOAD, storedHistory.last().source)
            assertEquals(
                InjectionType.CLEAR,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
            assertEquals(DataStatus.UNKNOWN, repo.status.first().ephemerisStatus)
            coVerify(exactly = 1) { settingsStore.updateLastAutoUpdateTime(any()) }
        }

    @Test
    fun `automatic update skips a disabled setting without dispatch or history`() =
        runTest {
            val repo = makeRepository(AGpsSettings(autoUpdateEnabled = false))

            assertTrue(repo.runAutomaticUpdate().isSuccess)

            assertTrue(storedHistory.isEmpty())
            coVerify(exactly = 0) { downloader.download(any()) }
            coVerify(exactly = 0) { settingsStore.updateLastAutoUpdateTime(any()) }
        }

    @Test
    fun `settings changes schedule after persistence in repository`() =
        runTest {
            val events = mutableListOf<String>()
            val repo = makeRepository(schedule = { events.add(if (it.autoUpdateEnabled) "schedule" else "cancel") })
            coEvery { settingsStore.updateSettings(any()) } coAnswers {
                events.add("persist")
                Unit
            }

            repo.updateSettings(AGpsSettings(autoUpdateEnabled = true, updateIntervalHours = 6))
            repo.updateSettings(AGpsSettings(autoUpdateEnabled = false))

            assertEquals(listOf("persist", "schedule", "persist", "cancel"), events)
        }

    @Test
    fun `storage failure after submission preserves unverified request without a retry result`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)
            coEvery { historyStore.replaceAll(any()) } throws IOException("disk full")

            val result = repo.injectTime()

            assertTrue(result.exceptionOrNull() is AGpsRequestHistoryException)
            assertEquals(
                InjectionType.TIME,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
            assertEquals(DataStatus.UNKNOWN, repo.status.first().timeStatus)
        }

    @Test
    fun `cancellation after submission does not drop durable command history`() =
        runTest {
            val repo = makeRepository()
            coEvery { dataSource.injectTime(any()) } returns Result.success(Unit)
            val reached = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            coEvery { historyStore.replaceAll(any()) } coAnswers {
                reached.complete(Unit)
                finish.await()
                storedHistory = firstArg()
            }
            val caller = launch { repo.injectTime() }

            reached.await()
            caller.cancel()
            finish.complete(Unit)
            caller.join()

            assertEquals(InjectionType.TIME, storedHistory.single().type)
            assertEquals(
                InjectionType.TIME,
                repo.status
                    .first()
                    .lastRequest
                    ?.type,
            )
        }
}
