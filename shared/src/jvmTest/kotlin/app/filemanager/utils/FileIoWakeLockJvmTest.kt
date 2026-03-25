package app.filemanager.utils

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FileIoWakeLockJvmTest {
    @Test
    fun macCommandBindsToCurrentPid() {
        val command = buildInhibitorCommand(
            osName = "mac os x",
            watchedPid = 1234L,
            reason = "copy:/a->/b",
        )

        assertEquals(listOf("caffeinate", "-dimsu", "-w", "1234"), command)
    }

    @Test
    fun windowsCommandWaitsForParentPid() {
        val command = buildInhibitorCommand(
            osName = "windows 11",
            watchedPid = 5678L,
            reason = "copy:/a->/b",
        )

        assertNotNull(command)
        assertEquals("powershell", command.first())
        assertContains(command.last(), "Wait-Process -Id 5678")
        assertContains(command.last(), "SetThreadExecutionState")
    }

    @Test
    fun linuxCommandPollsParentPidAndSanitizesReason() {
        val command = buildInhibitorCommand(
            osName = "linux",
            watchedPid = 9999L,
            reason = "copy:/a->/b\nsecond-line",
        )

        assertNotNull(command)
        assertContains(command, "--why=FileManager copy:/a->/b second-line")
        assertEquals("while kill -0 9999 2>/dev/null; do sleep 5; done", command.last())
    }

    @Test
    fun unsupportedOsReturnsNull() {
        val command = buildInhibitorCommand(
            osName = "solaris",
            watchedPid = 1L,
            reason = "copy",
        )

        assertNull(command)
    }
}
