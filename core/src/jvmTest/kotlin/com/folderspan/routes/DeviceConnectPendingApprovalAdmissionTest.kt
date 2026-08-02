package com.folderspan.routes

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceConnectPendingApprovalAdmissionTest {
    @Test
    fun globalCapacityRejectsOneOverLimitWithoutWaiting() = runTest {
        val admission = DeviceConnectPendingApprovalAdmission(
            maxPending = 2,
            maxPendingPerSource = 2,
        )

        assertTrue(admission.tryAcquire("192.0.2.1"))
        assertTrue(admission.tryAcquire("192.0.2.2"))
        assertFalse(admission.tryAcquire("192.0.2.3"))
    }

    @Test
    fun oneSourceCannotConsumeEveryGlobalSlot() = runTest {
        val admission = DeviceConnectPendingApprovalAdmission(
            maxPending = 4,
            maxPendingPerSource = 2,
        )

        assertTrue(admission.tryAcquire("192.0.2.1"))
        assertTrue(admission.tryAcquire("192.0.2.1"))
        assertFalse(admission.tryAcquire("192.0.2.1"))
        assertTrue(admission.tryAcquire("192.0.2.2"))
    }

    @Test
    fun releaseRestoresSourceAndGlobalCapacity() = runTest {
        val admission = DeviceConnectPendingApprovalAdmission(
            maxPending = 1,
            maxPendingPerSource = 1,
        )
        assertTrue(admission.tryAcquire("192.0.2.1"))
        assertFalse(admission.tryAcquire("192.0.2.2"))

        admission.release("192.0.2.1")

        assertTrue(admission.tryAcquire("192.0.2.2"))
        admission.release("192.0.2.1")
        assertFalse(admission.tryAcquire("192.0.2.3"))
    }

    @Test
    fun missingSourceUsesOneSharedFailClosedQuota() = runTest {
        val admission = DeviceConnectPendingApprovalAdmission(
            maxPending = 3,
            maxPendingPerSource = 1,
        )

        assertTrue(admission.tryAcquire(null))
        assertFalse(admission.tryAcquire(" "))
    }
}
