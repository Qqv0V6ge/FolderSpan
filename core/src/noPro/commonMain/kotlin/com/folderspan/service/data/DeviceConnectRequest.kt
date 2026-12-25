package com.folderspan.service.data

import com.folderspan.service.account.AccountDeviceProof
import com.folderspan.service.http.tls.DeviceIdentityProof
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceConnectRequest(
    @ProtoNumber(1) val device: SocketDevice,
    @ProtoNumber(2) val shareNonce: String = "",
    @ProtoNumber(3) val authorizationMode: DeviceConnectAuthorizationMode,
    @ProtoNumber(4) val accountDeviceProof: AccountDeviceProof? = null,
    @ProtoNumber(5) val identityProof: DeviceIdentityProof? = null,
    @ProtoNumber(7) val downloadDeliveryOnly: Boolean = false,
)
