package com.folderspan.ui.state.file

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ExternalFileReceiveCoordinatorTest {
    @AfterTest
    fun cleanup() {
        ExternalReceiveResourceRegistry.clearForTest()
    }

    @Test
    fun producerAndConsumersReleaseResourceExactlyOnce() {
        var releases = 0
        val batch = batch(release = { releases++ })
        ExternalReceiveResourceRegistry.register(batch)
        val first = assertNotNull(ExternalReceiveResourceRegistry.acquire(batch.id, "preview"))
        val second = assertNotNull(ExternalReceiveResourceRegistry.acquire(batch.id, "copy"))
        ExternalReceiveResourceRegistry.releaseProducer(batch.id)
        assertEquals(2, ExternalReceiveResourceRegistry.referenceCount(batch.id))
        ExternalReceiveResourceRegistry.release(first)
        assertEquals(0, releases)
        ExternalReceiveResourceRegistry.release(first)
        assertEquals(0, releases)
        ExternalReceiveResourceRegistry.release(second)
        assertEquals(1, releases)
        assertNull(ExternalReceiveResourceRegistry.batch(batch.id))
    }

    @Test
    fun coordinatorKeepsOrderDeduplicatesAndReleasesPreviousDesk() {
        var firstReleases = 0
        val coordinator = ExternalFileReceiveCoordinator()
        val first = batch(
            entries = listOf(
                entry("one", "/tmp/one", "one.bin"),
                entry("one", "/tmp/duplicate", "duplicate.bin"),
                entry("two", "/tmp/two", ""),
                entry("missing", "", "missing.bin"),
            ),
            release = { firstReleases++ },
        )
        val result = coordinator.submit(first)
        assertEquals(2, result.acceptedCount)
        assertEquals(1, result.duplicateCount)
        assertEquals(1, result.unreadableCount)
        assertEquals(listOf("one.bin", "external-file-3"), coordinator.currentBatch.value?.entries?.map { it.displayName })

        coordinator.submit(batch(id = "second"))
        assertEquals(1, firstReleases)
        coordinator.releaseCurrent()
    }

    private fun batch(
        id: String = "batch",
        entries: List<ExternalReceiveEntry> = listOf(entry("one", "/tmp/one", "one.bin")),
        release: () -> Unit = {},
    ) = ExternalReceiveBatch(id, entries, ExternalReceiveSourceType.DesktopExternalPath, release)

    private fun entry(identity: String, path: String, name: String) = ExternalReceiveEntry(
        sourceIdentity = identity,
        path = path,
        displayName = name,
        size = 1L,
        sourceType = ExternalReceiveSourceType.DesktopExternalPath,
    )
}
