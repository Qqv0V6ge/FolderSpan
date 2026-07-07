package app.filemanager.ui.screen.webrtc

import app.filemanager.data.main.webrtc.WebRtcRoomSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcRoomEditScreenTest {

    @Test
    fun sourceOptionsHideOfficialWhenUserHasNotLoggedIn() {
        assertEquals(
            listOf(WebRtcRoomSource.Other),
            webRtcRoomSourceOptions(canUseOfficialGateway = false)
        )
    }

    @Test
    fun sourceOptionsShowOfficialWhenUserHasLoggedIn() {
        assertEquals(
            listOf(WebRtcRoomSource.Other, WebRtcRoomSource.Official),
            webRtcRoomSourceOptions(canUseOfficialGateway = true)
        )
    }

    @Test
    fun displayedConnectionFieldsRestoreOtherDraftAfterOfficialMode() {
        val fields = webRtcRoomDisplayedConnectionFields(
            source = WebRtcRoomSource.Other,
            otherWssUrl = "wss://custom.example/ws",
            otherRoomId = "custom-room-id",
            officialWssUrl = "wss://official.example/ws",
            officialRoomId = "official-room-id"
        )

        assertEquals("wss://custom.example/ws", fields.wssUrl)
        assertEquals("custom-room-id", fields.roomId)
    }

    @Test
    fun connectionFieldsAreHiddenForOfficialRooms() {
        assertTrue(webRtcRoomShowsConnectionFields(WebRtcRoomSource.Other))
        assertFalse(webRtcRoomShowsConnectionFields(WebRtcRoomSource.Official))
    }
}
