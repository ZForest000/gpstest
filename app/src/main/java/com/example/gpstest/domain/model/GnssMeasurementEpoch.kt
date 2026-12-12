package com.example.gpstest.domain.model

import java.time.Instant

/** 单次原始测量，不复用展示快照中的位置、旧时钟或其他频点。 */
data class GnssMeasurementEpoch(
    val data: GnssData,
    val timestampUtc: Instant,
    val usedArrivalTime: Boolean,
    val clockReset: Boolean,
)
