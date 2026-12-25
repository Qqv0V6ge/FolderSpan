package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginApiException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class PluginInlineMediaTest {
    @Test fun bufferedPositionStaysWithinTheCurrentClip() {
        assertEquals(6000L, pluginBufferedPositionMs(2375, 3691, 6000))
        assertEquals(2375L, pluginBufferedPositionMs(2375, -1, 6000))
        assertEquals(6066L, pluginBufferedPositionMs(2375, 3691, null))
        assertEquals(Long.MAX_VALUE, pluginBufferedPositionMs(1, Long.MAX_VALUE, null))
    }

    @Test fun failedOpenKeepsItsCauseWhenACommandArrivesAfterCleanup() = runTest {
        val empty = JsonObject(emptyMap())
        val playback = InlinePlayback(empty, empty, false)
        playback.fail(PluginApiException("network_error", "private details"))
        playback.close()
        val failure = assertFailsWith<PluginApiException> {
            playback.command("startDownload", JsonNull, null, this, JsonArray(emptyList()))
        }
        assertEquals("network_error", failure.code)
        assertEquals(JsonPrimitive("network_error"), playback.snapshot()["error"]?.jsonObject?.get("message"))
    }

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
