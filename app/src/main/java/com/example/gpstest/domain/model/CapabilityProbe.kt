package com.example.gpstest.domain.model

/**
 * 能力实测对照的三项核心能力键。
 */
enum class CapabilityKey {
    MEASUREMENTS,
    NAVIGATION_MESSAGES,
    ANTENNA_INFO,
}

/**
 * 实测结果：
 * - OBSERVED：观察窗内（或任意时刻）已见过有效数据
 * - NOT_OBSERVED：窗已满且未见数据
 * - OBSERVING：窗未满且未见数据
 * - NOT_APPLICABLE：声明不支持，实测不适用
 * - UNKNOWN：未开始监听 / 声明与证据均不足以判断
 */
enum class ProbeOutcome {
    OBSERVED,
    NOT_OBSERVED,
    OBSERVING,
    NOT_APPLICABLE,
    UNKNOWN,
}

/**
 * 映射到 strings.xml 的诊断原因，避免领域层硬编码中文。
 */
enum class ProbeDiagnostic {
    DECLARED_SUPPORTED_OBSERVED,
    DECLARED_SUPPORTED_OBSERVING,
    DECLARED_SUPPORTED_NOT_OBSERVED,
    DECLARED_UNSUPPORTED,
    DECLARED_UNKNOWN_OBSERVED,
    DECLARED_UNKNOWN_OBSERVING,
    DECLARED_UNKNOWN_NOT_OBSERVED,
    NOT_LISTENING,
}

/**
 * 单次监听会话内累计的实测证据（sticky：见过一次即保持）。
 */
data class CapabilityEvidence(
    val listeningStarted: Boolean,
    val elapsedMs: Long,
    val measurementsSeen: Boolean,
    val navigationMessagesSeen: Boolean,
    val antennaInfoSeen: Boolean,
)

/**
 * 单项能力的「声明 | 实测 | 诊断」对照行。
 */
data class CapabilityProbeRow(
    val key: CapabilityKey,
    val declared: CapabilityState,
    val observed: ProbeOutcome,
    val diagnostic: ProbeDiagnostic,
    /** 观察中时剩余毫秒；其它状态为 null */
    val remainingMs: Long? = null,
)
