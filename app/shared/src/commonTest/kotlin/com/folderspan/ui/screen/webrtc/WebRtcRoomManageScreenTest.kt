package com.folderspan.ui.screen.webrtc

import com.folderspan.data.main.webrtc.WebRtcRoomSource
import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcRoomManageScreenTest : ChineseLocalizationTest() {

    @Test
    fun searchMatchesRoomId() {
        assertTrue(
            webRtcRoomMatchesSearch(
                name = "Office",
                wssUrl = "wss://example.test/ws",
                roomId = "room-id-123",
                source = WebRtcRoomSource.Other,
                keyword = "room-id"
            )
        )
    }

    @Test
    fun sourceFilterMatchesOtherAndOfficialRooms() {
        assertTrue(WebRtcRoomSourceFilter.Other.matches(WebRtcRoomSource.Other))
        assertFalse(WebRtcRoomSourceFilter.Other.matches(WebRtcRoomSource.Official))

        assertTrue(WebRtcRoomSourceFilter.Official.matches(WebRtcRoomSource.Official))
        assertFalse(WebRtcRoomSourceFilter.Official.matches(WebRtcRoomSource.Other))
    }

    @Test
    fun deleteConfirmationUsesSnackbarActionCopy() {
        assertEquals("删除", WebRtcRoomDeleteActionLabel)
        assertEquals("确认删除“Office”吗？", webRtcRoomDeleteConfirmMessage("Office"))
        assertEquals("确认删除已选 3 个房间吗？", webRtcRoomBatchDeleteConfirmMessage(3))
    }
}
