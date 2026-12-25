package com.folderspan.service.session

import com.folderspan.data.main.device.DeviceType
import kotlin.test.Test
import kotlin.test.assertEquals

class BrowserDiscoveryTest {
    @Test
    fun browserDiscoveryMatchesEdition() {
        assertEquals(false, DeviceType.JS.usesTriggeredDeviceDiscovery())
    }
}
