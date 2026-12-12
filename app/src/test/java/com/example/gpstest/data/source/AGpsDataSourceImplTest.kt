package com.example.gpstest.data.source

import android.content.Context
import android.location.LocationManager
import com.example.gpstest.domain.model.DataStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AGpsDataSourceImplTest {
    private val context = mockk<Context>()
    private val manager = mockk<LocationManager>()
    private val source = AGpsDataSourceImpl(context)

    @Test
    fun `GPS API returning true is only submission and leaves hardware status unknown`() =
        runTest {
            every { context.getSystemService(LocationManager::class.java) } returns manager
            every { manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) } returns true

            assertTrue(source.injectTime(1234L).isSuccess)
            assertEquals(DataStatus.UNKNOWN, source.checkStatus().timeStatus)
        }

    @Test
    fun rejectedCommandDoesNotCountAsSubmitted() =
        runTest {
            every { context.getSystemService(LocationManager::class.java) } returns manager
            every { manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) } returns false

            assertTrue(source.injectTime(1234L).isFailure)
            assertEquals(DataStatus.UNKNOWN, source.checkStatus().timeStatus)
        }

    @Test
    fun `GPS API throwing results in a dispatch failure`() =
        runTest {
            every { context.getSystemService(LocationManager::class.java) } returns manager
            every { manager.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) } throws SecurityException("denied")

            assertTrue(source.injectTime(1234L).exceptionOrNull() is SecurityException)
        }
}
