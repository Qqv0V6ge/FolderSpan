package app.filemanager.ui.components.drawer

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppDrawerDeviceTest {

    @Test
    fun appDrawerDeviceNetworkActionsVisible_returnsFalseWhenNoIpAddressesAvailable() {
        assertFalse(appDrawerDeviceNetworkActionsVisible(emptyList()))
    }

    @Test
    fun appDrawerDeviceNetworkActionsVisible_returnsTrueWhenIpAddressesAvailable() {
        assertTrue(appDrawerDeviceNetworkActionsVisible(listOf("192.168.1.8")))
    }
}
