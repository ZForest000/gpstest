package com.example.gpstest.data.source

import com.example.gpstest.domain.model.AGpsStatus

interface AGpsDataSource {
    /** Success indicates the request was submitted to the Android API, not verified by hardware. */
    suspend fun injectXtraFromUrl(url: String): Result<Unit>

    suspend fun injectTime(timeMillis: Long): Result<Unit>

    suspend fun clearApsData(): Result<Unit>

    suspend fun checkStatus(): AGpsStatus

    fun isSupported(): Boolean
}
