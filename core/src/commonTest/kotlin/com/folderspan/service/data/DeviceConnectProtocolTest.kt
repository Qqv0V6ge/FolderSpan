package com.folderspan.service.data

import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceConnectProtocolTest {
    @Test
    fun currentProtocolRoundTripsExplicitAuthorizationFields() {
        SettingsUtils.init(createInMemorySettings())
        val request = DeviceConnectRequest(
            device = SocketDevice(
                id = "device",
                name = "Device",
                pathSeparator = "/",
                type = DeviceType.JVM,
            ),
            authorizationMode = DeviceConnectAuthorizationMode.STANDARD,
        )
        val response = DeviceConnectResponse(
            connectType = DeviceConnectType.APPROVED,
            token = "token",
            authorizationMode = DeviceConnectAuthorizationMode.STANDARD,
        )

        val decodedRequest = ProtoBufCodec.decode<DeviceConnectRequest>(ProtoBufCodec.encode(request))
        val decodedResponse = ProtoBufCodec.decode<DeviceConnectResponse>(ProtoBufCodec.encode(response))

        assertEquals(DeviceConnectAuthorizationMode.STANDARD, decodedRequest.authorizationMode)
        assertEquals("device", decodedRequest.device.id)
        assertEquals(DeviceConnectType.APPROVED, decodedResponse.connectType)
        assertEquals("token", decodedResponse.token)
        assertEquals(DeviceConnectAuthorizationMode.STANDARD, decodedResponse.authorizationMode)
    }
}
