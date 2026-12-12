package com.example.gpstest.domain.repository

import com.example.gpstest.domain.model.AGpsInjectionRecord
import com.example.gpstest.domain.model.AGpsSettings
import com.example.gpstest.domain.model.AGpsStatus
import com.example.gpstest.domain.model.GnssSatellite
import kotlinx.coroutines.flow.Flow

/** A-GPS 请求、持久化历史和接收机观测的统一入口。 */
interface AGpsRepository {
    val status: Flow<AGpsStatus>
    val settings: Flow<AGpsSettings>
    val injectionHistory: Flow<List<AGpsInjectionRecord>>

    /** 成功只表示请求提交到 Android，无从确认设备是否应用。 */
    suspend fun downloadAndInject(): Result<Unit>

    /** 在同一事务内检查开关、执行后台请求并记录提交时刻。 */
    suspend fun runAutomaticUpdate(): Result<Unit>

    suspend fun injectTime(): Result<Unit>

    suspend fun clearApsData(): Result<Unit>

    /** 清除已过时的接收机观测，不按请求时间推算硬件状态。 */
    suspend fun refreshStatus()

    suspend fun clearReceiverObservation()

    suspend fun updateSettings(settings: AGpsSettings)

    /** 使用卫星回调的单调时钟，拒绝比最近操作或观测更早的样本。 */
    suspend fun observeReceiverData(
        satellites: List<GnssSatellite>,
        observedAtNanos: Long,
    ): Boolean

    suspend fun validateFile(fileUri: String): FileValidationResult

    suspend fun validateCurrentSource(): FileValidationResult

    suspend fun importAndInject(fileUri: String): Result<Unit>

    suspend fun clearInjectionHistory()
}

/** 请求已提交，随后持久化失败；自动任务不应因此立即重发硬件命令。 */
class AGpsRequestHistoryException(
    message: String,
    cause: Throwable,
) : Exception(message, cause)

/** 文件验证结果。@property errorType 分类：FILE_READ_ERROR / DOWNLOAD_ERROR / EMPTY_DATA 等。 */
data class FileValidationResult(
    val isValid: Boolean,
    val fileSize: Int,
    val errorMessage: String? = null,
    val errorType: String? = null,
    val details: String? = null,
) {
    val summary: String
        get() =
            when {
                isValid -> "✓ 文件有效 (${fileSize / 1024}KB)"
                errorMessage != null -> "✗ 验证失败: $errorMessage"
                else -> "✓ 文件有效 (${fileSize / 1024}KB)"
            }
}
