package app.filemanager.utils

import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FileIoWakeLockTest {
    @Test
    fun withWakeLockReleasesAfterSuccess() {
        var releaseCount = 0

        val result = withWakeLock(
            acquire = {
                object : FileIoWakeLockHandle {
                    override fun release() {
                        releaseCount++
                    }
                }
            }
        ) {
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(1, releaseCount)
    }

    @Test
    fun withWakeLockReleasesAfterFailure() {
        var releaseCount = 0

        assertFailsWith<IllegalStateException> {
            withWakeLock(
                acquire = {
                    object : FileIoWakeLockHandle {
                        override fun release() {
                            releaseCount++
                        }
                    }
                }
            ) {
                error("boom")
            }
        }

        assertEquals(1, releaseCount)
    }

    @Test
    fun flowWithWakeLockReleasesWhenCollectorStopsEarly() = runBlocking {
        var releaseCount = 0

        flow {
            emit(1)
            emit(2)
        }.withWakeLock(
            acquire = {
                object : FileIoWakeLockHandle {
                    override fun release() {
                        releaseCount++
                    }
                }
            }
        ).take(1).collect { }

        assertEquals(1, releaseCount)
    }
}
