package com.example.gpstest.domain.ephemeris

import kotlin.math.abs

/**
 * 按实际 GPS 周和发射时刻寻找适用的 LNAV 记录。缓存文件的下载时间不能替代星历参考时间。
 * 当两条记录同样适用时优先选择当前接收机解码的电文。
 */
internal object GpsEphemerisSelection {
    private const val MAX_REFERENCE_AGE_SECONDS = 7_200.0
    private const val GPS_WEEK_ROLLOVER = 1_024L
    private const val WEEK_SECONDS = 604_800.0

    fun select(
        gpsSeconds: Double,
        live: List<GpsBroadcastEphemeris>,
        external: List<GpsBroadcastEphemeris>,
    ): GpsBroadcastEphemeris? {
        val gpsWeek = (gpsSeconds / WEEK_SECONDS).toLong()
        val liveCandidate = closest(live, gpsWeek, gpsSeconds, truncatedWeek = true)
        val externalCandidate = closest(external, gpsWeek, gpsSeconds, truncatedWeek = false)
        return when {
            liveCandidate == null -> externalCandidate?.ephemeris
            externalCandidate == null || liveCandidate.age <= externalCandidate.age -> liveCandidate.ephemeris
            else -> externalCandidate.ephemeris
        }
    }

    private fun closest(
        records: List<GpsBroadcastEphemeris>,
        gpsWeek: Long,
        gpsSeconds: Double,
        truncatedWeek: Boolean,
    ): Candidate? =
        records
            .asSequence()
            .mapNotNull { record ->
                if (record.weekNumber < 0 ||
                    !record.sqrtA.isFinite() ||
                    record.sqrtA <= 0.0 ||
                    !record.toeSeconds.isFinite() ||
                    record.toeSeconds < 0.0 ||
                    record.toeSeconds >= WEEK_SECONDS ||
                    !record.tocSeconds.isFinite() ||
                    record.tocSeconds < 0.0 ||
                    record.tocSeconds >= WEEK_SECONDS
                ) {
                    return@mapNotNull null
                }
                val rawWeek = record.weekNumber.toLong()
                val week =
                    if (truncatedWeek) {
                        // LNAV 的 10 位周号向观测所在的 1024 周周期展开，RINEX 则使用完整周号。
                        val offset = Math.floorDiv(gpsWeek - rawWeek + GPS_WEEK_ROLLOVER / 2, GPS_WEEK_ROLLOVER)
                        rawWeek + offset * GPS_WEEK_ROLLOVER
                    } else {
                        rawWeek
                    }
                val orbitReference = week * WEEK_SECONDS + record.toeSeconds
                val clockOffset = record.tocSeconds - record.toeSeconds
                val clockReference =
                    orbitReference +
                        when {
                            clockOffset > WEEK_SECONDS / 2 -> clockOffset - WEEK_SECONDS
                            clockOffset < -WEEK_SECONDS / 2 -> clockOffset + WEEK_SECONDS
                            else -> clockOffset
                        }
                val orbitAge = abs(gpsSeconds - orbitReference)
                val clockAge = abs(gpsSeconds - clockReference)
                // 没有可靠的逐条 fit interval 时，保守采用标准 4 小时拟合区间。
                if (orbitAge <= MAX_REFERENCE_AGE_SECONDS && clockAge <= MAX_REFERENCE_AGE_SECONDS) {
                    Candidate(record, orbitAge, orbitReference)
                } else {
                    null
                }
            }.minWithOrNull(compareBy<Candidate> { it.age }.thenByDescending { it.reference })

    private data class Candidate(
        val ephemeris: GpsBroadcastEphemeris,
        val age: Double,
        val reference: Double,
    )
}
