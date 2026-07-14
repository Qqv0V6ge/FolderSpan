package com.folderspan.editor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class FileEditorTaskCoordinatorTest {
    @Test
    fun interactiveReadCancelsPrefetch() = runTest {
        val coordinator = FileEditorTaskCoordinator(StandardTestDispatcher(testScheduler))
        val prefetchStarted = CompletableDeferred<Unit>()
        val prefetch = coordinator.launch(FileEditorTaskKind.Prefetch) {
            prefetchStarted.complete(Unit)
            awaitCancellation()
        }
        prefetchStarted.await()

        coordinator.launch(FileEditorTaskKind.InteractiveRead) { }.join()

        assertTrue(prefetch.isCancelled)
        coordinator.close()
    }

    @Test
    fun closeCancelsAllBackgroundKinds() = runTest {
        val coordinator = FileEditorTaskCoordinator(StandardTestDispatcher(testScheduler))
        val jobs = listOf(
            FileEditorTaskKind.Prefetch,
            FileEditorTaskKind.Search,
            FileEditorTaskKind.LineIndex,
            FileEditorTaskKind.Analysis,
        ).map { kind ->
            coordinator.launch(kind) { awaitCancellation() }
        }

        coordinator.close()

        jobs.forEach { job -> assertTrue(job.isCancelled) }
    }
}
