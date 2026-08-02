package com.folderspan.utils.serializer

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
private data class SocketDevicePayload(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val pathSeparator: String,
    @ProtoNumber(4) val host: String,
    @ProtoNumber(5) val port: Int,
    @ProtoNumber(6) val type: DeviceType,
    @ProtoNumber(7) val connectType: ConnectType,
    @ProtoNumber(8) val transportType: DeviceTransportType,
    @ProtoNumber(9) val httpsPort: Int,
    @ProtoNumber(10) val tlsFingerprintSha256: String,
)

/**
 * HTTPS 设备元数据载荷。对端不会共享安装级凭据密钥，因此这里不能使用 `SymmetricCrypto`；
 * 传输机密性与完整性由强制启用的 HTTPS 提供。
 */
class SocketDeviceSerializer : KSerializer<SocketDevice> {
    private val payloadSerializer = SocketDevicePayload.serializer()

    override val descriptor: SerialDescriptor = payloadSerializer.descriptor

    override fun serialize(encoder: Encoder, value: SocketDevice) {
        encoder.encodeSerializableValue(
            payloadSerializer,
            SocketDevicePayload(
                id = value.id,
                name = value.name,
                pathSeparator = value.pathSeparator,
                host = value.host,
                port = value.port,
                type = value.type,
                connectType = value.connectType,
                transportType = value.transportType,
                httpsPort = value.httpsPort,
                tlsFingerprintSha256 = normalizeTlsFingerprintSha256(value.tlsFingerprintSha256),
            ),
        )
    }

    override fun deserialize(decoder: Decoder): SocketDevice {
        val payload = decoder.decodeSerializableValue(payloadSerializer)
        return SocketDevice(
            id = payload.id,
            name = payload.name,
            pathSeparator = payload.pathSeparator,
            host = payload.host,
            port = payload.port,
            type = payload.type,
            connectType = payload.connectType,
            transportType = payload.transportType,
            httpsPort = payload.httpsPort,
            tlsFingerprintSha256 = normalizeTlsFingerprintSha256(payload.tlsFingerprintSha256),
        )
    }
}
