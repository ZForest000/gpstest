package com.example.gpstest.domain.model

data class SignalReading(
    val timestamp: Long,
    val cn0DbHz: Float,
)
