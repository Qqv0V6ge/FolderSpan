package app.filemanager.ui.screen.webrtc

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcRoomDevicesScreenTest {

    @Test
    fun busyProgressUsesIconButtonActionSlotSize() {
        assertEquals(48.dp, WebRtcRoomDeviceActionSlotSize)
    }
}
