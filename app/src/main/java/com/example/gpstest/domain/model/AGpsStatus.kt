package com.example.gpstest.domain.model

import kotlinx.serialization.Serializable

/** A-GPS 操作请求与接收机观测。前者不构成硬件成功的证据。 */
data class AGpsStatus(
    val timeStatus: DataStatus = DataStatus.UNKNOWN,
    val ephemerisStatus: DataStatus = DataStatus.UNKNOWN,
    val almanacStatus: DataStatus = DataStatus.UNKNOWN,
    val lastRequest: AGpsRequest? = null,
    val receiverObservationTime: Long? = null,
) {
    fun withoutReceiverObservation(): AGpsStatus =
        copy(
            timeStatus = DataStatus.UNKNOWN,
            ephemerisStatus = DataStatus.UNKNOWN,
            almanacStatus = DataStatus.UNKNOWN,
            receiverObservationTime = null,
        )
}

data class AGpsRequest(
    val type: InjectionType,
    val submittedAtMillis: Long,
)

/** 接收机观测摘要；不会用发送请求的时间推算有效性。 */
enum class DataStatus {
    VALID,
    EXPIRED,
    PARTIAL,
    MISSING,
    UNKNOWN,
}

/** 操作记录。success 是请求提交成功，保留旧 JSON 字段名以兼容历史。 */
@Serializable
data class AGpsInjectionRecord(
    val id: String,
    val type: InjectionType,
    val source: InjectionSource,
    val timestamp: Long,
    val success: Boolean,
    val errorMessage: String? = null,
)

/** 注入数据类型：TIME 时间同步、EPHEMERIS 星历、ALMANAC 历书、XTRA 预测数据。 */
@Serializable
enum class InjectionType {
    TIME,
    EPHEMERIS,
    ALMANAC,
    XTRA,
    CLEAR,
}

/** 注入触发来源：MANUAL 用户手动、AUTO_DOWNLOAD 自动下载、NETWORK 网络时间同步。 */
@Serializable
enum class InjectionSource {
    MANUAL,
    AUTO_DOWNLOAD,
    NETWORK,
}

/** A-GPS 自动更新设置。默认 24 小时间隔，使用 Qualcomm izatcloud.net XTRA 数据源。 */
data class AGpsSettings(
    val autoUpdateEnabled: Boolean = false,
    val updateIntervalHours: Int = 24,
    val lastAutoUpdateTime: Long? = null,
    val downloadUrl: String = DEFAULT_XTRA_URL,
) {
    companion object {
        // Qualcomm 官方 XTRA 数据服务器，适用于骁龙平台的 GPS 硬件
        const val DEFAULT_XTRA_URL = "https://xtrapath1.izatcloud.net/xtra3grc.bin"
    }
}
