package com.folderspan.ui.screen.plugin

import com.folderspan.PluginWindowTarget
import com.folderspan.utils.WebInMemoryFileStore
import com.folderspan.webPluginWindowUrl
import kotlin.test.*
import kotlin.uuid.Uuid

class PluginFileWindowWebTest {
    @Test
    fun browserIdentitySurvivesRenameButNotFileOrDirectoryReplacement() {
        val store = WebInMemoryFileStore
        val root = "/plugin-identity-${Uuid.random()}"
        val moved = "$root-moved"
        val path = "$root/same.txt"
        store.ensureDirectory(root).getOrThrow()
        try {
            val directory = assertNotNull(store.objectIdentity(root))
            store.putFile(root, "same.txt", 37L, 123456L)
            val original = assertNotNull(store.objectIdentity(path))
            val before = store.get(path).getOrThrow()
            store.putFile(root, "same.txt", 37L, 123456L)
            val after = store.get(path).getOrThrow()
            assertEquals(before.size, after.size)
            assertEquals(before.updatedDate, after.updatedDate)
            val replacement = assertNotNull(store.objectIdentity(path))
            assertNotEquals(original, replacement)
            assertEquals(directory, store.objectIdentity(root))

            store.rename(root, "same.txt", "moved.txt").getOrThrow()
            assertNull(store.objectIdentity(path))
            assertEquals(replacement, store.objectIdentity("$root/moved.txt"))
            store.rename("/", root.removePrefix("/"), moved.removePrefix("/")).getOrThrow()
            assertEquals(directory, store.objectIdentity(moved))
            assertEquals(replacement, store.objectIdentity("$moved/moved.txt"))
            store.delete(moved).getOrThrow()
            store.ensureDirectory(root).getOrThrow()
            assertNotEquals(directory, assertNotNull(store.objectIdentity(root)))
        } finally {
            store.delete(root)
            store.delete(moved)
        }
    }

    @Test
    fun commandKeepsBrowserStoreWhileToolboxUsesStandaloneUrl() {
        val dispatcher = PluginWindowLaunchDispatcher
        val opened = mutableListOf<PluginWindowTarget>()
        val previous = dispatcher.openOverride
        val preview = PluginWindowTarget("org.example.reader", "preview")
        val toolbox = preview.copy(pageId = "main")
        val window = dispatcher.fileWindow
        assertNull(window.session.value)
        dispatcher.openOverride = { opened.add(it) }
        try {
            assertTrue(dispatcher.openFilePage(preview))
            val first = assertNotNull(window.session.value)
            assertTrue(dispatcher.openFilePage(preview))
            assertSame(first, window.session.value)
            assertFalse(dispatcher.openFilePage(toolbox))
            assertTrue(opened.isEmpty())

            assertTrue(openPluginWindow(toolbox.pluginId, toolbox.pageId))
            assertEquals(listOf(toolbox), opened)
            assertEquals("/?pluginWindow=1&pluginId=org.example.reader&pageId=main", webPluginWindowUrl(toolbox))
            assertSame(first, window.session.value)
            window.close(first)
            assertNull(window.session.value)
        } finally {
            window.closeIf { it == preview }
            dispatcher.openOverride = previous
        }
    }
}
