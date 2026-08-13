package com.example.gpstest.domain.util

import com.example.gpstest.domain.model.CapabilityEvidence
import com.example.gpstest.domain.model.CapabilityKey
import com.example.gpstest.domain.model.CapabilityProbeRow
import com.example.gpstest.domain.model.CapabilityState
import com.example.gpstest.domain.model.GnssCapabilitiesInfo
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.ProbeDiagnostic
import com.example.gpstest.domain.model.ProbeOutcome
import com.example.gpstest.domain.model.toCapabilityState

/**
 * 能力声明 vs 实测评估器：根据设备声明能力与 30 秒观察窗内的会话证据，
 * 为 Measurements / Navigation Messages / Antenna Info 各生成一行对照结果。
 */
object CapabilityProbeEvaluator {
    const val DEFAULT_WINDOW_MS: Long = 30_000L

    fun evaluate(
        capabilities: GnssCapabilitiesInfo?,
        evidence: CapabilityEvidence,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): List<CapabilityProbeRow> =
        listOf(
            evaluateOne(
                key = CapabilityKey.MEASUREMENTS,
                declaredCode = capabilities?.hasMeasurements,
                seen = evidence.measurementsSeen,
                evidence = evidence,
                windowMs = windowMs,
            ),
            evaluateOne(
                key = CapabilityKey.NAVIGATION_MESSAGES,
                declaredCode = capabilities?.hasNavigationMessages,
                seen = evidence.navigationMessagesSeen,
                evidence = evidence,
                windowMs = windowMs,
            ),
            evaluateOne(
                key = CapabilityKey.ANTENNA_INFO,
                declaredCode = capabilities?.hasAntennaInfo,
                seen = evidence.antennaInfoSeen,
                evidence = evidence,
                windowMs = windowMs,
            ),
        )

    private fun evaluateOne(
        key: CapabilityKey,
        declaredCode: Int?,
        seen: Boolean,
        evidence: CapabilityEvidence,
        windowMs: Long,
    ): CapabilityProbeRow {
        val declared =
            when (declaredCode) {
                null -> CapabilityState.UNKNOWN
                else -> declaredCode.toCapabilityState()
            }

        if (!evidence.listeningStarted) {
            return CapabilityProbeRow(
                key = key,
                declared = declared,
                observed = ProbeOutcome.UNKNOWN,
                diagnostic = ProbeDiagnostic.NOT_LISTENING,
                remainingMs = null,
            )
        }

        if (seen) {
            val diagnostic =
                when (declared) {
                    CapabilityState.SUPPORTED -> ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVED
                    CapabilityState.UNSUPPORTED,
                    CapabilityState.UNKNOWN,
                    -> ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVED
                }
            return CapabilityProbeRow(
                key = key,
                declared = declared,
                observed = ProbeOutcome.OBSERVED,
                diagnostic = diagnostic,
                remainingMs = null,
            )
        }

        if (declared == CapabilityState.UNSUPPORTED) {
            return CapabilityProbeRow(
                key = key,
                declared = declared,
                observed = ProbeOutcome.NOT_APPLICABLE,
                diagnostic = ProbeDiagnostic.DECLARED_UNSUPPORTED,
                remainingMs = null,
            )
        }

        val elapsed = evidence.elapsedMs.coerceAtLeast(0L)
        if (elapsed < windowMs) {
            val diagnostic =
                when (declared) {
                    CapabilityState.SUPPORTED -> ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVING
                    CapabilityState.UNKNOWN -> ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVING
                    CapabilityState.UNSUPPORTED -> ProbeDiagnostic.DECLARED_UNSUPPORTED
                }
            return CapabilityProbeRow(
                key = key,
                declared = declared,
                observed = ProbeOutcome.OBSERVING,
                diagnostic = diagnostic,
                remainingMs = windowMs - elapsed,
            )
        }

        val diagnostic =
            when (declared) {
                CapabilityState.SUPPORTED -> ProbeDiagnostic.DECLARED_SUPPORTED_NOT_OBSERVED
                CapabilityState.UNKNOWN -> ProbeDiagnostic.DECLARED_UNKNOWN_NOT_OBSERVED
                CapabilityState.UNSUPPORTED -> ProbeDiagnostic.DECLARED_UNSUPPORTED
            }
        return CapabilityProbeRow(
            key = key,
            declared = declared,
            observed = ProbeOutcome.NOT_OBSERVED,
            diagnostic = diagnostic,
            remainingMs = null,
        )
    }
}

/** 单颗卫星是否携带任一原始测量字段（仅状态 cn0 不算证据）。 */
fun GnssSatellite.hasMeasurementEvidence(): Boolean =
    measurementState != null ||
        measurementCn0DbHz != null ||
        pseudorangeRateMetersPerSecond != null ||
        accumulatedDeltaRangeMeters != null

/** 卫星列表中是否任一颗携带原始测量字段。 */
fun List<GnssSatellite>.anyMeasurementEvidence(): Boolean = any { it.hasMeasurementEvidence() }
