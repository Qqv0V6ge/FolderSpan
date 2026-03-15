package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginDebugWidgetTest {
    @Test
    fun normalizesHttpUrlAndExtractsOriginPermission() {
        val url = normalizeDebugWidgetHttpUrl("  http://LOCALHOST:3000/widget/index.html?mode=debug  ")

        assertEquals("http://localhost:3000/widget/index.html?mode=debug", url)
        assertEquals("http://localhost:3000/", resolveDebugWidgetOriginPermission(url.orEmpty()))
    }

    @Test
    fun rejectsNonHttpDebugWidgetUrl() {
        assertEquals(null, normalizeDebugWidgetHttpUrl(""))
        assertEquals(null, normalizeDebugWidgetHttpUrl("https://localhost:3000/widget"))
        assertEquals(null, normalizeDebugWidgetHttpUrl("localhost:3000/widget"))
    }

    @Test
    fun debugWidgetSessionAllowsSameOriginButHidesDetails() {
        val context = buildDebugWidgetSessionContext("http://127.0.0.1:5173/widget")

        assertFalse(context.allowOpenDetails)
        assertTrue(context.isUrlAllowed("http://127.0.0.1:5173/assets/app.js"))
        assertTrue(context.isUrlAllowed("http://127.0.0.1:5173/api/ping"))
        assertFalse(context.isUrlAllowed("http://127.0.0.1:8080/api/ping"))
    }
}
