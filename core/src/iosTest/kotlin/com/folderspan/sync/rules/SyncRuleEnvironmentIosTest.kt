package com.folderspan.sync.rules

import com.folderspan.test.runSuspendTest
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.utils.IosSecurityScopeStore
import platform.Foundation.NSBundle
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncRuleEnvironmentIosTest {
    @Test
    fun photoLibraryIsUnresolvedWhileReadableSandboxDirectoriesAreAvailable() = runSuspendTest {
        val environment = syncRuleEnvironment()
        assertEquals("ios", environment.os)
        assertEquals(NSHomeDirectory(), environment.directories["home"])
        assertEquals(NSTemporaryDirectory(), environment.directories["temporary"])
        assertFalse("photos" in environment.directories)
        fun resolver(choices: Map<String, RuleLocation>) =
            RuleResolver(emptyList(), environment.os, choices, emptyMap(), environment.directories, "preview")
        val missing = resolver(emptyMap())
        assertNull(missing.resolve("\$photos"))
        assertEquals(setOf("photos"), missing.missing)
        val folder = RuleLocation(SyncEndpointType.Local, "", NSTemporaryDirectory())
        assertEquals(folder, resolver(mapOf("photos" to folder)).resolve("\$photos")?.root)
        assertTrue(checkRuleDirectory(NSTemporaryDirectory(), write = true))
        assertFalse(checkRuleDirectory("ph://asset", write = false))
        assertFalse(checkRuleDirectory("/System", write = false))
    }

    @Test
    fun externalDirectoryRequiresRegistrationAndLiveSystemAccess() = runSuspendTest {
        val path = NSBundle.mainBundle.bundlePath
        val url = NSURL.fileURLWithPath(path)
        assertFalse(checkRuleDirectory(path, write = false))
        val granted = url.startAccessingSecurityScopedResource()
        if (granted) url.stopAccessingSecurityScopedResource()
        IosSecurityScopeStore.register(url)
        try {
            assertEquals(granted, checkRuleDirectory(path, write = false))
            assertFalse(checkRuleDirectory("$path/missing-folder", write = false))
            assertFalse(checkRuleDirectory("$path/..", write = false))
        } finally {
            IosSecurityScopeStore.unregister(listOf(path))
        }
        assertFalse(checkRuleDirectory(path, write = false))
    }
}
