package com.folderspan.ui.screen.plugin

import android.content.Intent
import com.folderspan.PluginWindowTarget
import java.net.URLEncoder
import java.util.WeakHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PluginWindowLauncherTest {
    private val installed = PluginWindowTarget("tools/sample", "main pane")
    private val project = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"

    @Test
    fun documentUriSeparatesPagePluginAndProjectIdentities() {
        val uri = documentUri(installed)
        assertEquals("folderspan-plugin://installed/tools%2Fsample/main%20pane", uri)
        assertEquals(uri, documentUri(installed.copy()))
        assertNotEquals(uri, documentUri(installed.copy(pluginId = "tools")))
        assertNotEquals(uri, documentUri(installed.copy(pageId = "second")))
        assertNotEquals(uri, documentUri(installed.copy(projectId = project)))
        assertNotEquals(
            documentUri(installed.copy(projectId = project)),
            documentUri(installed.copy(projectId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")),
        )
    }

    @Test
    fun documentFlagsRetainAndReuseTasks() {
        val documentFlags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_RETAIN_IN_RECENTS
        assertEquals(documentFlags, pluginDocumentFlags(fromActivity = true))
        assertEquals(documentFlags or Intent.FLAG_ACTIVITY_NEW_TASK, pluginDocumentFlags(fromActivity = false))
        assertEquals(0, pluginDocumentFlags(fromActivity = false) and Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }

    @Test
    fun closingTargetsDoesNotCloseOtherPluginTasks() {
        val development = installed.copy(projectId = project)
        val installedHost = Any()
        val developmentHost = Any()
        val secondDevelopmentHost = Any()
        val otherProjectHost = Any()
        val hosts = WeakHashMap(mapOf(
            installedHost to installed,
            developmentHost to development,
            secondDevelopmentHost to development.copy(pageId = "second"),
            otherProjectHost to development.copy(projectId = "other"),
        ))
        val finished = mutableSetOf<Any>()
        fun finish(host: Any) {
            finished.add(host)
            hosts.remove(host)
        }

        closeMatchingPluginHosts(hosts, { it == installed }, ::finish)
        assertEquals(setOf(installedHost), finished)
        closeMatchingPluginHosts(hosts, { it.projectId == project }, ::finish)
        assertEquals(setOf(installedHost, developmentHost, secondDevelopmentHost), finished)
        assertEquals(setOf(otherProjectHost), hosts.keys)
    }

    private fun documentUri(target: PluginWindowTarget): String = pluginDocumentUri(target) {
        // Android framework methods are stubs in the host JVM. These test inputs encode identically.
        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }
}
