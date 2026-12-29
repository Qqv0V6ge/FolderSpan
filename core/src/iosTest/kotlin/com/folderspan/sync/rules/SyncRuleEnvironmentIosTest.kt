package com.folderspan.sync.rules

import com.folderspan.test.runSuspendTest
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncRuleEnvironmentIosTest {
    @Test
    fun photoLibraryIsUnresolvedWhileReadableSandboxDirectoriesAreAvailable() = runSuspendTest {
        val environment = syncRuleEnvironment()
        assertEquals("ios", environment.os)
        assertEquals(NSHomeDirectory(), environment.directories["home"])
        assertEquals(NSTemporaryDirectory(), environment.directories["temporary"])
        assertFalse("photos" in environment.directories)
        assertTrue(checkRuleDirectory(NSTemporaryDirectory(), write = true))
        assertFalse(checkRuleDirectory("/System", write = false))
    }
}
