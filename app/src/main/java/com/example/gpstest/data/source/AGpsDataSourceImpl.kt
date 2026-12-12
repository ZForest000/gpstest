package com.example.gpstest.data.source

import android.content.Context
import android.location.LocationManager
import android.os.Bundle
import com.example.gpstest.domain.model.AGpsStatus
import java.io.IOException

class AGpsDataSourceImpl(
    private val context: Context,
) : AGpsDataSource {
    private val locationManager: LocationManager?
        get() = context.getSystemService(LocationManager::class.java)

    override suspend fun injectXtraFromUrl(url: String): Result<Unit> {
        if (url.isBlank()) return Result.failure(IOException("XTRA URL is empty"))
        return sendGpsCommand("force_xtra_injection", Bundle().apply { putString("url", url) })
    }

    override suspend fun injectTime(timeMillis: Long): Result<Unit> = sendGpsCommand("force_time_injection", null)

    override suspend fun clearApsData(): Result<Unit> {
        val commands = listOf("delete_aiding_data", "delete_xtra_data", "delete_all_data")
        val results = commands.map { sendGpsCommand(it, null) }
        return if (results.any { it.isSuccess }) {
            Result.success(Unit)
        } else {
            results.first()
        }
    }

    // The platform does not provide authoritative injected/cleared data status.
    override suspend fun checkStatus(): AGpsStatus = AGpsStatus()

    override fun isSupported(): Boolean = locationManager?.getProvider(LocationManager.GPS_PROVIDER) != null

    private fun sendGpsCommand(
        command: String,
        extras: Bundle?,
    ): Result<Unit> {
        val manager = locationManager ?: return Result.failure(IllegalStateException("LocationManager unavailable"))
        return try {
            // Android documents that sendExtraCommand always returns true. A normal
            // return confirms dispatch to the API, not that the GNSS HAL applied it.
            if (manager.sendExtraCommand(LocationManager.GPS_PROVIDER, command, extras)) {
                Result.success(Unit)
            } else {
                Result.failure(IOException("GNSS command rejected: $command"))
            }
        } catch (failure: RuntimeException) {
            Result.failure(failure)
        }
    }
}
