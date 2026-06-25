package app.filemanager.utils.serializer

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.DeviceTransportType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import app.filemanager.utils.SymmetricCrypto
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.*
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class SocketDeviceSerializer : KSerializer<SocketDevice> {
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("SocketDeviceCrypto") {
        element<String>("encryptedData")
    }

    @OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class)
    override fun serialize(encoder: Encoder, value: SocketDevice) {
        val map = mapOf(
            "id" to value.id,
            "name" to value.name,
            "pathSeparator" to value.pathSeparator,
            "host" to value.host,
            "port" to value.port.toString(),
            "type" to value.type.toString(),
            "connectType" to value.connectType.toString(),
            "transportType" to value.transportType.toString(),
            "httpsPort" to value.httpsPort.toString(),
            "tlsFingerprintSha256" to normalizeTlsFingerprintSha256(value.tlsFingerprintSha256)
        )

        // 使用 Protobuf 序列化为字节数组
        val protoBytes = ProtoBuf.encodeToByteArray(mapSerializer, map)

        encoder.encodeStructure(descriptor) {
            encodeStringElement(descriptor, 0, Base64.encode(SymmetricCrypto.encrypt(protoBytes)))
        }
    }

    @OptIn(ExperimentalSerializationApi::class, ExperimentalEncodingApi::class)
    override fun deserialize(decoder: Decoder): SocketDevice {
        var encryptedString = ""

        decoder.decodeStructure(descriptor) {
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    0 -> encryptedString = decodeStringElement(descriptor, 0)
                    CompositeDecoder.DECODE_DONE -> break
                    else -> error("Unexpected index: $index")
                }
            }
        }

        val map = ProtoBuf.decodeFromByteArray(mapSerializer, SymmetricCrypto.decrypt(Base64.decode(encryptedString)))
        return SocketDevice(
            id = map["id"].orEmpty(),
            name = map["name"].orEmpty(),
            pathSeparator = map["pathSeparator"].orEmpty(),
            host = map["host"].orEmpty(),
            port = map["port"]?.toIntOrNull() ?: 0,
            type = map["type"]?.let { item ->  enumValueOf<DeviceType>(item) } ?: DeviceType.JVM,
            connectType = map["connectType"]?.let { item ->  enumValueOf<ConnectType>(item) } ?: ConnectType.New,
            transportType = map["transportType"]?.let { item -> enumValueOf<DeviceTransportType>(item) }
                ?: DeviceTransportType.Http,
            httpsPort = map["httpsPort"]?.toIntOrNull()
                ?: map["port"]?.toIntOrNull()
                ?: 0,
            tlsFingerprintSha256 = normalizeTlsFingerprintSha256(map["tlsFingerprintSha256"].orEmpty())
        )
    }
}
