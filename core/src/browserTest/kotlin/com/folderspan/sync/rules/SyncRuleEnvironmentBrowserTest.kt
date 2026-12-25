package com.folderspan.sync.rules

import com.folderspan.data.file.PathInfo
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiHostInfo
import com.folderspan.service.webui.WebUiRuntimeAddress
import com.folderspan.test.runSuspendTest
import com.folderspan.utils.PathUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncRuleEnvironmentBrowserTest {
    @Test
    fun switchingHostChangesPlatformOverrideAndPathSeparatorWithoutInheritingDirectories() = runSuspendTest {
        WebUiAttachment.reset()
        try {
            val variables = listOf(SyncRuleVariable("library", defaultPath = "\$photos",
                overrides = mapOf("windows" to "\$documents/相册")))
            fun resolve(env: SyncRuleEnvironment): String? =
                RuleResolver(variables, env.os, emptyMap(), emptyMap(), env.directories, "preview".ruleDigest())
                    .resolve("\$library/\$os/\$deviceName")?.expand(
                        PathUtils.getPathSeparator(), mapOf("os" to env.os, "deviceName" to env.deviceName),
                    )?.path
            WebUiAttachment.target = WebUiRuntimeAddress.parse("https://windows.invalid")
            WebUiAttachment.sessionToken = "session"
            WebUiAttachment.hasSession = true
            WebUiAttachment.connected = true
            WebUiAttachment.applyHostInfo(WebUiHostInfo(
                separator = "\\", home = "D:\\共享", cache = "", app = "", roots = listOf(PathInfo("D:\\共享", 0, 0)),
                os = "windows", deviceId = "win", deviceName = "工作站", directories = mapOf("documents" to "D:\\共享"),
            ))
            assertEquals("D:\\共享\\相册\\windows\\工作站", resolve(syncRuleEnvironment()))
            WebUiAttachment.target = WebUiRuntimeAddress.parse("https://linux.invalid")
            assertNull(resolve(syncRuleEnvironment()))
            WebUiAttachment.applyHostInfo(WebUiHostInfo(
                separator = "/", home = "/share", cache = "", app = "", roots = listOf(PathInfo("/share", 0, 0)),
                os = "linux", deviceId = "linux", deviceName = "NAS", directories = mapOf("photos" to "/share/照片"),
            ))
            val linux = syncRuleEnvironment()
            assertEquals("/share/照片/linux/NAS", resolve(linux))
            assertFalse("documents" in linux.directories)
            assertFalse(checkRuleDirectory("/private", write = false))
        } finally {
            WebUiAttachment.reset()
        }
    }

    @Test
    fun environmentComesFromTheLiveAuthenticatedHost() = runSuspendTest {
        WebUiAttachment.reset()
        try {
            WebUiAttachment.target = WebUiRuntimeAddress.parse("https://host.invalid")
            WebUiAttachment.applyHostInfo(
                WebUiHostInfo(
                    separator = "/", home = "/scoped", cache = "/cache", app = "/scoped", roots = listOf(PathInfo("/scoped", 0, 0)),
                    deviceId = "host-id", os = "linux", directories = mapOf("photos" to "/scoped/照片"),
                ),
            )
            assertTrue(syncRuleEnvironment().directories.isEmpty())
            WebUiAttachment.sessionToken = "session"
            WebUiAttachment.hasSession = true
            WebUiAttachment.connected = true
            val environment = syncRuleEnvironment()
            assertEquals("linux", environment.os)
            assertEquals("host-id", environment.hostId)
            assertEquals(mapOf("photos" to "/scoped/照片"), environment.directories)
            WebUiAttachment.stale = true
            assertTrue(syncRuleEnvironment().directories.isEmpty())
            assertFalse(checkRuleDirectory("/scoped/照片", write = false))
        } finally {
            WebUiAttachment.reset()
        }
    }
}
