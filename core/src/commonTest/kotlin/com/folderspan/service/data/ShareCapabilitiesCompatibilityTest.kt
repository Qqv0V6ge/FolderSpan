package com.folderspan.service.data

import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.utils.ProtoBufCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareCapabilitiesCompatibilityTest {
    @Test
    fun legacyConnectResponseDefaultsToReadOnly() {
        val legacyBytes = ProtoBufCodec.encode(Pair(DeviceConnectType.APPROVED, "token"))
        val decoded = ProtoBufCodec.decode<ShareConnectResponse>(legacyBytes)

        assertEquals(DeviceConnectType.APPROVED, decoded.connectType)
        assertEquals("token", decoded.token)
        assertEquals(ShareCapabilities.LegacyReadOnly, decoded.capabilities.normalized())
        assertTrue(decoded.capabilities.read)
        assertFalse(decoded.capabilities.upload)
        assertFalse(decoded.capabilities.rename)
        assertFalse(decoded.capabilities.delete)
    }

    @Test
    fun versionOneResponseRemainsReadableByLegacyPeers() {
        val response = ShareConnectResponse(
            connectType = DeviceConnectType.APPROVED,
            token = "token",
            capabilities = ShareCapabilities(
                version = SHARE_CAPABILITY_VERSION,
                read = true,
                upload = true,
                rename = true,
                delete = false,
            ),
        )

        val legacy = ProtoBufCodec.decode<Pair<DeviceConnectType, String>>(ProtoBufCodec.encode(response))

        assertEquals(DeviceConnectType.APPROVED, legacy.first)
        assertEquals("token", legacy.second)
    }
}
