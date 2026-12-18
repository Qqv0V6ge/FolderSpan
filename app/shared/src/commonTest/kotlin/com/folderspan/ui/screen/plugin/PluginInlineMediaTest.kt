package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginApiException
import kotlinx.serialization.json.*
import kotlin.test.*

class PluginInlineMediaTest {
    @Test fun optionalImageAndSubtitleFailuresKeepPlaybackStatusAndPrimaryError() {
        val empty = JsonObject(emptyMap())
        val playback = InlinePlayback(empty, empty, true)
        val denied = buildJsonObject { put("code", "permission_denied"); put("message", "permission_denied") }
        playback.pictureError = denied
        assertFalse(playback.failed)
        assertEquals(JsonPrimitive("idle"), playback.snapshot()["status"])
        assertEquals(denied, playback.snapshot()["error"])
        playback.pictureError = null
        playback.subtitleError = denied
        assertFalse(playback.failed)
        assertEquals(JsonPrimitive("idle"), playback.snapshot()["status"])
        playback.fail(PluginApiException("unsupported", "unused details"))
        assertTrue(playback.failed)
        assertEquals(JsonPrimitive("error"), playback.snapshot()["status"])
        assertEquals(JsonPrimitive("unsupported"), playback.snapshot().getValue("error").jsonObject["code"])
        playback.close()
    }
}
