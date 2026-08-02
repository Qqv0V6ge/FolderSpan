package com.folderspan.service.file

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCopyControlRegistryTest {
    @Test
    fun pausedRegistrationExpiresAndReleasesCapacity() = runTest {
        val requestId = "pause-expiry-${testScheduler.currentTime}"
        val owner = "owner-pause-expiry"
        assertTrue(RemoteCopyControlRegistry.register(requestId, owner))
        try {
            assertTrue(
                RemoteCopyControlRegistry.update(
                    requestId,
                    owner,
                    RemoteCopyStatus.Paused,
                )
            )
            var pauseNotifications = 0

            val running = RemoteCopyControlRegistry.awaitRunning(
                requestId = requestId,
                ownerSession = owner,
                maxPauseDurationMs = 300L,
                onPaused = { pauseNotifications++ },
            )

            assertFalse(running)
            assertEquals(1, pauseNotifications)
            assertNull(RemoteCopyControlRegistry.status(requestId, owner))
        } finally {
            RemoteCopyControlRegistry.remove(requestId, owner)
        }
    }

    @Test
    fun ownerQuotaPreventsOneSessionFromExhaustingGlobalRegistry() = runTest {
        val owner = "owner-quota"
        val requestIds = (0 until REMOTE_COPY_MAX_PENDING_PER_OWNER)
            .map { index -> "owner-quota-$index" }
        try {
            requestIds.forEach { requestId ->
                assertTrue(RemoteCopyControlRegistry.register(requestId, owner))
            }

            assertFalse(RemoteCopyControlRegistry.register("owner-quota-overflow", owner))
        } finally {
            RemoteCopyControlRegistry.removeOwner(owner)
        }
    }
}
