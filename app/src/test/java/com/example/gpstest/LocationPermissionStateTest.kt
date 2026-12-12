package com.example.gpstest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPermissionStateTest {
    @Test
    fun `precise location enables acquisition even after an earlier denial`() {
        val state = resolveLocationPermissionState(true, true, false, true)
        assertEquals(PermissionState.GRANTED, state)
        assertFalse(state.opensSettings)
    }

    @Test
    fun `approximate-only permission directs users to settings but does not enable acquisition`() {
        val state = resolveLocationPermissionState(false, true, false, false)
        assertEquals(PermissionState.APPROXIMATE_ONLY, state)
        assertTrue(state.opensSettings)
    }

    @Test
    fun `no rationale before asking is an ordinary denial`() {
        val state = resolveLocationPermissionState(false, false, false, false)
        assertEquals(PermissionState.DENIED, state)
        assertFalse(state.opensSettings)
    }

    @Test
    fun `permanent denial requires a completed unsuccessful request without rationale`() {
        val denied = resolveLocationPermissionState(false, false, true, true)
        val permanent = resolveLocationPermissionState(false, false, false, true)
        assertEquals(PermissionState.DENIED, denied)
        assertEquals(PermissionState.PERMANENTLY_DENIED, permanent)
        assertFalse(denied.opensSettings)
        assertTrue(permanent.opensSettings)
    }
}
