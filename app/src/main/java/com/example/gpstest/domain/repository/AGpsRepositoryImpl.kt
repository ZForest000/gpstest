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
import com.example.gpstest.domain.model.AGpsRequest
import com.example.gpstest.domain.model.AGpsSettings
import com.example.gpstest.domain.model.AGpsStatus
import com.example.gpstest.domain.model.DataStatus
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.InjectionSource
import com.example.gpstest.domain.model.InjectionType
import com.example.gpstest.service.AGpsUpdateWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.UUID

/** 串行管理前台和 WorkManager 的 A-GPS 请求、历史及接收机观测。 */
class AGpsRepositoryImpl(
    private val context: Context,
    private val dataSource: AGpsDataSource,
    private val downloader: AGpsDownloader,
    private val fileHandler: AGpsFileHandler,
    private val settingsStore: AGpsSettingsStore,
    private val historyStore: AGpsInjectionHistoryStore,
    private val validator: XtraDataValidator = XtraDataValidator(),
    private val scheduleUpdate: (AGpsSettings) -> Unit = { settings ->
        if (settings.autoUpdateEnabled) {
            AGpsUpdateWorker.schedule(context, settings.updateIntervalHours)
        } else {
            AGpsUpdateWorker.cancel(context)
        }
    },
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
    private val nanoTime: () -> Long = System::nanoTime,
) : AGpsRepository {
    companion object {
        private const val TAG = "AGpsRepository"
        private const val IMPORT_CACHE_FILE_NAME = "agps_import_xtra.bin"
        private const val MAX_HISTORY_RECORDS = 50
        private const val OBSERVATION_MAX_AGE_NANOS = 60_000_000_000L
    }

    private val operationMutex = Mutex()
    private val _status = MutableStateFlow(AGpsStatus())
    override val status: Flow<AGpsStatus> = _status.asStateFlow()
    override val settings: Flow<AGpsSettings> = settingsStore.settings
    override val injectionHistory: Flow<List<AGpsInjectionRecord>> = historyStore.history

    private var lastRequestNanos: Long? = null
    private var lastObservationNanos: Long? = null

    override suspend fun downloadAndInject(): Result<Unit> =
        operationMutex.withLock {
            submit(InjectionType.XTRA, InjectionSource.MANUAL) {
                submitDownloaded(settings.first())
            }
        }

    override suspend fun runAutomaticUpdate(): Result<Unit> =
        operationMutex.withLock {
            capture {
                val currentSettings = settings.first()
                if (currentSettings.autoUpdateEnabled) {
                    submit(
                        type = InjectionType.XTRA,
                        source = InjectionSource.AUTO_DOWNLOAD,
                        onSubmitted = { settingsStore.updateLastAutoUpdateTime(it) },
                    ) { submitDownloaded(currentSettings) }.getOrThrow()
                }
            }
        }

    private suspend fun submitDownloaded(settings: AGpsSettings): Result<Unit> {
        val urls =
            (listOf(settings.downloadUrl) + downloader.getDefaultUrls())
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
        val errors = mutableListOf<String>()
        for (url in urls) {
            val download = capture { downloader.download(url).getOrThrow() }
            val data = download.getOrNull()
            if (data == null || data.isEmpty()) {
                errors.add("Download($url): ${download.exceptionOrNull()?.message ?: "Empty data"}")
                continue
            }
            val request = capture { dataSource.injectXtraFromUrl(url).getOrThrow() }
            if (request.isSuccess) return request
            errors.add("Dispatch($url): ${request.exceptionOrNull()?.message ?: "Unknown error"}")
        }
        return Result.failure(IllegalStateException("All A-GPS request attempts failed: ${errors.joinToString("; ")}"))
    }

    override suspend fun injectTime(): Result<Unit> =
        operationMutex.withLock {
            submit(InjectionType.TIME, InjectionSource.MANUAL) { dataSource.injectTime(currentTimeMillis()) }
        }

    override suspend fun clearApsData(): Result<Unit> =
        operationMutex.withLock {
            submit(InjectionType.CLEAR, InjectionSource.MANUAL) { dataSource.clearApsData() }
        }

    override suspend fun importAndInject(fileUri: String): Result<Unit> =
        operationMutex.withLock {
            submit(InjectionType.XTRA, InjectionSource.MANUAL) {
                val read = fileHandler.readFile(Uri.parse(fileUri))
                val data =
                    read.getOrElse { cause ->
                        cause.rethrowCancellation()
                        return@submit Result.failure(readableError(cause, R.string.agps_file_read_fail))
                    }
                val validation = validator.validate(data, sourceUrl = fileUri)
                if (!validation.isValid) {
                    return@submit Result.failure(IllegalArgumentException(validation.details ?: context.getString(R.string.agps_validation_fail)))
                }
                val saved = fileHandler.writeCacheFile(IMPORT_CACHE_FILE_NAME, data)
                val file =
                    saved.getOrElse { cause ->
                        cause.rethrowCancellation()
                        return@submit Result.failure(readableError(cause, R.string.agps_cache_write_fail))
                    }
                dataSource.injectXtraFromUrl("file://${file.absolutePath}")
            }
        }

    // The device API is not reversible. After it returns, persist its outcome with
    // the same lock even if the initiating ViewModel or Worker is cancelled.
    private suspend fun submit(
        type: InjectionType,
        source: InjectionSource,
        onSubmitted: suspend (Long) -> Unit = {},
        operation: suspend () -> Result<Unit>,
    ): Result<Unit> {
        val result = capture { operation().getOrThrow() }
        val timestamp = currentTimeMillis()
        val requestNanos = nanoTime()
        return withContext(NonCancellable) {
            var persistenceFailure: Exception? = null
            try {
                val record =
                    AGpsInjectionRecord(
                        id = UUID.randomUUID().toString(),
                        type = type,
                        source = source,
                        timestamp = timestamp,
                        success = result.isSuccess,
                        errorMessage = result.exceptionOrNull()?.message,
                    )
                val existing = historyStore.history.first()
                historyStore.replaceAll((listOf(record) + existing).take(MAX_HISTORY_RECORDS))
                if (result.isSuccess) onSubmitted(timestamp)
            } catch (error: Exception) {
                Timber.tag(TAG).e(error, "A-GPS operation history could not be saved")
                persistenceFailure = error
            }
            if (result.isSuccess) {
                lastRequestNanos = requestNanos
                lastObservationNanos = null
                _status.value = AGpsStatus(lastRequest = AGpsRequest(type, timestamp))
            }
            val saveError = persistenceFailure
            when {
                result.isFailure -> result
                saveError != null ->
                    Result.failure(
                        AGpsRequestHistoryException(context.getString(R.string.agps_request_history_unsaved), saveError),
                    )
                else -> result
            }
        }
    }

    override suspend fun observeReceiverData(
        satellites: List<GnssSatellite>,
        observedAtNanos: Long,
    ): Boolean =
        operationMutex.withLock {
            val age = nanoTime() - observedAtNanos
            val afterRequest = lastRequestNanos?.let { observedAtNanos - it > 0L } ?: true
            val isNew = lastObservationNanos?.let { observedAtNanos - it > 0L } ?: true
            if (satellites.isEmpty() || age !in 0..OBSERVATION_MAX_AGE_NANOS || !afterRequest || !isNew) {
                return@withLock false
            }
            // A multi-frequency satellite only contributes once to coverage.
            val bySatellite = satellites.groupBy { it.rawConstellationType to it.svid }
            val total = bySatellite.size
            val ephemeris = bySatellite.values.count { rows -> rows.any(GnssSatellite::hasEphemeris) }
            val almanac = bySatellite.values.count { rows -> rows.any(GnssSatellite::hasAlmanac) }
            lastObservationNanos = observedAtNanos
            _status.update {
                it.copy(
                    ephemerisStatus = observedStatus(ephemeris, total),
                    almanacStatus = observedStatus(almanac, total),
                    receiverObservationTime = currentTimeMillis() - age / 1_000_000L,
                )
            }
            true
        }

    private fun observedStatus(
        count: Int,
        total: Int,
    ): DataStatus =
        when {
            count == 0 -> DataStatus.MISSING
            count == total -> DataStatus.VALID
            else -> DataStatus.PARTIAL
        }

    override suspend fun refreshStatus() {
        operationMutex.withLock {
            val age = lastObservationNanos?.let { nanoTime() - it }
            if (age != null && age !in 0..OBSERVATION_MAX_AGE_NANOS) {
                lastObservationNanos = null
                _status.update { it.withoutReceiverObservation() }
            }
        }
    }

    override suspend fun clearReceiverObservation() {
        operationMutex.withLock {
            lastObservationNanos = null
            _status.update(AGpsStatus::withoutReceiverObservation)
        }
    }

    override suspend fun updateSettings(settings: AGpsSettings) {
        operationMutex.withLock {
            settingsStore.updateSettings(settings)
            scheduleUpdate(settings)
        }
    }

    override suspend fun clearInjectionHistory() {
        operationMutex.withLock { historyStore.clear() }
    }

    private fun readableError(
        cause: Throwable,
        fallback: Int,
    ): Throwable = if (cause.message == null) IllegalStateException(context.getString(fallback), cause) else cause

    private fun Throwable.rethrowCancellation() {
        if (this is CancellationException) throw this
    }

    private suspend fun <T> capture(action: suspend () -> T): Result<T> =
        try {
            Result.success(action())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }

    override suspend fun validateFile(fileUri: String): FileValidationResult {
        Timber.tag(TAG).d("validateFile: $fileUri")

        val uri = Uri.parse(fileUri)
        val readResult = fileHandler.readFile(uri)

        if (readResult.isFailure) {
            val error =
                readResult.exceptionOrNull()?.message
                    ?: context.getString(R.string.agps_file_read_fail)
            Timber.tag(TAG).e("validateFile: Failed to read file: $error")
            return FileValidationResult(
                isValid = false,
                fileSize = 0,
                errorMessage = error,
                errorType = "FILE_READ_ERROR",
            )
        }

        val data = readResult.getOrThrow()
        Timber.tag(TAG).d("validateFile: File read succeeded, size: ${data.size} bytes")

        val validationResult = validator.validate(data, sourceUrl = fileUri)

        if (!validationResult.isValid) {
            Timber.tag(TAG).e("validateFile: Validation failed: ${validationResult.details}")
            return FileValidationResult(
                isValid = false,
                fileSize = data.size,
                errorMessage = validationResult.details,
                errorType = validationResult.errorType?.name ?: "UNKNOWN",
                details = validator.getSizeStatistics(data),
            )
        }

        Timber.tag(TAG).i("validateFile: File is valid | ${validator.getSizeStatistics(data)}")
        return FileValidationResult(
            isValid = true,
            fileSize = data.size,
            details = validator.getSizeStatistics(data),
        )
    }

    override suspend fun validateCurrentSource(): FileValidationResult {
        Timber.tag(TAG).d("validateCurrentSource: Starting...")
        val currentSettings = settings.first()
        val url = currentSettings.downloadUrl.trim()

        if (url.isEmpty()) {
            Timber.tag(TAG).e("validateCurrentSource: Download URL is empty")
            return FileValidationResult(
                isValid = false,
                fileSize = 0,
                errorMessage = "下载地址为空",
                errorType = "EMPTY_URL",
            )
        }

        Timber.tag(TAG).d("validateCurrentSource: Downloading from $url")
        val downloadResult = downloader.download(url)

        if (downloadResult.isFailure) {
            val error = downloadResult.exceptionOrNull()?.message ?: "下载失败"
            Timber.tag(TAG).e("validateCurrentSource: Download failed: $error")
            return FileValidationResult(
                isValid = false,
                fileSize = 0,
                errorMessage = error,
                errorType = "DOWNLOAD_ERROR",
            )
        }

        val data = downloadResult.getOrThrow()

        if (data.isEmpty()) {
            Timber.tag(TAG).e("validateCurrentSource: Downloaded data is empty")
            return FileValidationResult(
                isValid = false,
                fileSize = 0,
                errorMessage = "下载的数据为空",
                errorType = "EMPTY_DATA",
            )
        }

        Timber.tag(TAG).d("validateCurrentSource: Downloaded ${data.size} bytes, validating...")
        val validationResult = validator.validate(data, sourceUrl = url)

        if (!validationResult.isValid) {
            Timber.tag(TAG).e("validateCurrentSource: Validation failed: ${validationResult.details}")
            return FileValidationResult(
                isValid = false,
                fileSize = data.size,
                errorMessage = validationResult.details,
                errorType = validationResult.errorType?.name ?: "UNKNOWN",
                details = validator.getSizeStatistics(data),
            )
        }

        Timber.tag(TAG).i("validateCurrentSource: Source is valid | ${validator.getSizeStatistics(data)}")
        return FileValidationResult(
            isValid = true,
            fileSize = data.size,
            details = validator.getSizeStatistics(data),
        )
    }
}
