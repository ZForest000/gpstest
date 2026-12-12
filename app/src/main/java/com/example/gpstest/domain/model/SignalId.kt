package com.example.gpstest.domain.model

/** 统计与几何解算按颗；测量、缓存与信号趋势按频点和跟踪码。 */
data class SatelliteId(
    val constellationType: Int,
    val svid: Int,
)

data class SignalId(
    val constellationType: Int,
    val svid: Int,
    val carrierFrequencyHz: Float? = null,
    val signalCode: String? = null,
) {
    val satellite: SatelliteId get() = SatelliteId(constellationType, svid)
}

/** 同星优先使用参与定位的信号，其次选最强者；其余信号仍保留在列表和原始观测中。 */
fun List<GnssSatellite>.onePerSatellite(): List<GnssSatellite> =
    groupBy { it.satelliteId }.values.map { signals ->
        signals.maxWith(
            compareBy<GnssSatellite> { it.usedInFix }
                .thenBy { it.cn0DbHz }
                .thenBy { it.carrierFrequencyHz }
                .thenBy { it.signalCode },
        )
    }

/** 保持单频旧数据的键兼容；有频点或信号码时禁止跨信号共用趋势。 */
internal fun signalKey(
    constellationName: String,
    svid: Int,
    carrierFrequencyHz: Float?,
    signalCode: String?,
): String =
    buildString {
        append(constellationName).append('_').append(svid)
        carrierFrequencyHz?.let { append('_').append(it.toLong()) }
        signalCode?.let { append('_').append(it) }
    }
