package com.folderspan.ui.state.main

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EphemeralDiscoveryAdmissionTest {
    @Test
    fun rejectsNewIdsAtCapacityButKeepsKnownDevicesUsable() {
        val admission = EphemeralDiscoveryAdmission(maxEntries = 2)

        assertFalse(admission.admit("", alreadyPresent = false))
        assertFalse(admission.admit("a".repeat(256), alreadyPresent = false))
        assertFalse(admission.admit("界".repeat(86), alreadyPresent = false))
        assertTrue(admission.admit("device-a", alreadyPresent = false))
        assertTrue(admission.admit("device-b", alreadyPresent = false))
        assertTrue(admission.admit("device-a", alreadyPresent = true))
        assertFalse(admission.admit("device-c", alreadyPresent = false))
    }

    @Test
    fun staleEntriesReleaseCapacity() {
        val admission = EphemeralDiscoveryAdmission(maxEntries = 1)
        assertTrue(admission.admit("device-a", alreadyPresent = false))

        admission.forgetAll(setOf("device-a"))

        assertTrue(admission.admit("device-b", alreadyPresent = false))
    }

    @Test
    fun rotatingIdsExpireAtExactTtlAndReleaseBoundedCapacity() {
        var nowMs = 100L
        val admission = EphemeralDiscoveryAdmission(
            maxEntries = 2,
            ttlMs = 10L,
            nowMs = { nowMs },
        )
        assertTrue(admission.admit("device-a", alreadyPresent = false))
        assertTrue(admission.admit("device-b", alreadyPresent = false))

        nowMs = 109L
        assertTrue(admission.expireStale().isEmpty())
        assertFalse(admission.admit("device-c", alreadyPresent = false))

        nowMs = 110L
        assertEquals(setOf("device-a", "device-b"), admission.expireStale())
        assertTrue(admission.admit("device-c", alreadyPresent = false))
    }

    @Test
    fun rediscoveryRefreshesTtlWithoutGrowingAdmissionSet() {
        var nowMs = 1_000L
        val admission = EphemeralDiscoveryAdmission(
            maxEntries = 1,
            ttlMs = 10L,
            nowMs = { nowMs },
        )
        assertTrue(admission.admit("device-a", alreadyPresent = false))

        nowMs = 1_005L
        assertTrue(admission.admit("device-a", alreadyPresent = true))
        nowMs = 1_010L
        assertTrue(admission.expireStale().isEmpty())
        assertFalse(admission.admit("device-b", alreadyPresent = false))

        nowMs = 1_015L
        assertEquals(setOf("device-a"), admission.expireStale())
        assertTrue(admission.admit("device-b", alreadyPresent = false))
    }
}
