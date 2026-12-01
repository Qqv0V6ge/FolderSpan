package com.folderspan.ui.state.file

import com.folderspan.data.StatusEnum
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toPath

@OptIn(ExperimentalCoroutinesApi::class)
class UrlDownloadQueueTest {
    private val destination = UrlDownloadDestination(
        runtimeId = "test-desktop",
        directory = TaskRuntimeEndpointRef(path = "/downloads"),
        fileName = "report.zip",
    )

    @Test
    fun platformExecutionGateAlsoProtectsGenericTaskControlsAndPublicationVerification() = runTest {
        val directory = Files.createTempDirectory("url-download-platform-gate").toString().toPath()
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val repository = UrlDownloadRecordStore(FileSystem.SYSTEM, directory, UrlDownloadSourceStore(null))
        var permitted = false
        var starts = 0
        val queue = UrlDownloadQueue(repository, state, StandardTestDispatcher(testScheduler)) {
            starts++
            awaitCancellation()
        }
        var admissions = 0
        queue.executionPolicy = object : UrlDownloadExecutionPolicy {
            override suspend fun <T> run(action: suspend () -> T): T {
                admissions++
                check(permitted)
                return action()
            }
        }
        try {
            queue.restore()
            queue.enqueue(901, destination, UrlDownloadSource("https://example.test/report.zip"), false)
            assertEquals(0, admissions)
            assertEquals(UrlDownloadStatus.WaitingToStart, queue.tasks.value.single().status)
            val projection = assertNotNull(state.getTask(901))
            assertEquals(TaskType.Download, projection.taskType)
            assertEquals("901", projection.managedDownloadId)
            assertTrue(projection.values.values.none { "example.test" in it })
            assertFailsWith<IllegalStateException> { queue.control(901, UrlDownloadAction.Start) }
            assertEquals(UrlDownloadStatus.WaitingToStart, queue.tasks.value.single().status)
            assertEquals(0, starts)

            state.requestResume(assertNotNull(state.getTask(901)))
            runCurrent()
            assertEquals(UrlDownloadStatus.WaitingToStart, queue.tasks.value.single().status)
            assertEquals(2, admissions)

            permitted = true
            state.requestResume(assertNotNull(state.getTask(901)))
            runCurrent()
            assertEquals(1, starts)
            assertEquals(3, admissions)
            assertTrue(queue.executing.value)
            queue.pauseAll()
            runCurrent()
            assertFalse(queue.executing.value)
            assertEquals(UrlDownloadStatus.Paused, queue.tasks.value.single().status)
            assertFalse(queue.verify(901) { error("Not a publication task") })
            assertEquals(4, admissions)
        } finally {
            queue.stop()
            state.stop()
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    @Test
    fun perOriginBudgetAndControlsDoNotStopAnUnrelatedCopy() = runTest {
        val directory = Files.createTempDirectory("url-download-queue").toString().toPath()
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val started = mutableListOf<Long>()
        val repository = UrlDownloadRecordStore(FileSystem.SYSTEM, directory, UrlDownloadSourceStore(null))
        val queue = UrlDownloadQueue(repository, state, StandardTestDispatcher(testScheduler)) { execution ->
            started += execution.record.id
            execution.reportProgress(30, 60)
            awaitCancellation()
        }
        val copyStarted = CompletableDeferred<Unit>()
        val copyReleased = CompletableDeferred<Unit>()
        val copyExited = CompletableDeferred<Unit>()
        try {
            queue.restore()
            val copy = Task(TaskType.Copy, key = 19, status = StatusEnum.LOADING)
            state.addOrUpdate(copy)
            state.registerTaskHandler(copy) {
                copyStarted.complete(Unit)
                try {
                    copyReleased.await()
                } finally {
                    copyExited.complete(Unit)
                }
            }
            for (id in 1L..4L) {
                val host = if (id == 4L) "other.test" else "example.test"
                queue.enqueue(id, destination, UrlDownloadSource("https://$host/report.zip"), startImmediately = true)
            }
            runCurrent()
            withContext(Dispatchers.Default) { withTimeout(3_000) { copyStarted.await() } }
            assertEquals(listOf(1L, 2L, 4L), started)
            assertEquals("50", state.getTask(2)?.values?.get("progressCur"))

            state.requestPause(assertNotNull(state.getTask(1)))
            runCurrent()
            assertEquals(listOf(1L, 2L, 4L, 3L), started)
            assertEquals(StatusEnum.PAUSE, state.getTask(1)?.status)
            assertEquals(StatusEnum.LOADING, state.getTask(4)?.status)

            state.requestCancel(assertNotNull(state.getTask(2)))
            runCurrent()
            assertEquals(UrlDownloadStatus.Cancelled, queue.tasks.value.first { it.id == 2L }.status)
            assertEquals(StatusEnum.LOADING, state.getTask(3)?.status)
            queue.stop()
            assertTrue(!copyExited.isCompleted)
            assertTrue(repository.restore().filter { it.id != 2L }.all { it.status == UrlDownloadStatus.Paused })
        } finally {
            copyReleased.complete(Unit)
            queue.stop()
            state.stop()
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    @Test
    fun retryDelayDoesNotBlockAnotherDownload() = runTest {
        val directory = Files.createTempDirectory("url-download-queue").toString().toPath()
        val state = TaskState(runtimeStore = TestTaskRuntimePersistenceStore())
        val seen = mutableListOf<Long>()
        val repository = UrlDownloadRecordStore(FileSystem.SYSTEM, directory, UrlDownloadSourceStore(null))
        val queue = UrlDownloadQueue(repository, state, StandardTestDispatcher(testScheduler)) { execution ->
            if (execution.record.id == 1L) delay(1_000)
            seen += execution.record.id
            UrlDownloadAction.Fail
        }
        try {
            queue.restore()
            val source = UrlDownloadSource("https://example.test/report.zip")
            queue.enqueue(1, destination, source, startImmediately = true)
            queue.enqueue(2, destination, source, startImmediately = true)
            runCurrent()
            assertEquals(listOf(2L), seen)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(listOf(2L, 1L), seen)
        } finally {
            queue.stop()
            state.stop()
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }
}
