package app.filemanager.service.http.crypto

import app.filemanager.utils.ProtoBufCodec
import app.filemanager.utils.SymmetricCrypto
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

const val HTTP_ENCRYPTED_PAYLOAD_HEADER = "X-FileManager-Encrypted"
const val HTTP_ENCRYPTED_PAYLOAD_VERSION = "v1"
const val HTTP_ENCRYPTED_AUTHORIZATION_HEADER = "X-FileManager-Encrypted-Authorization"
const val HTTP_ENCRYPTED_WRITE_BYTES_REQUEST_HEADER = "X-FileManager-Encrypted-Write-Bytes-Request"
const val HTTP_PLAINTEXT_TRANSPORT_HEADER = "X-FileManager-Plain-Http"

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class HttpEncryptedPayload(
    @ProtoNumber(1) val encryptedBody: ByteArray,
)

fun encryptHttpBody(plainBody: ByteArray): ByteArray {
    return ProtoBufCodec.encode(HttpEncryptedPayload(SymmetricCrypto.encrypt(plainBody)))
}

fun decryptHttpBody(encryptedPayload: ByteArray): ByteArray {
    val payload = ProtoBufCodec.decode<HttpEncryptedPayload>(encryptedPayload)
    return SymmetricCrypto.decrypt(payload.encryptedBody)
}

@OptIn(ExperimentalEncodingApi::class)
fun encryptHttpHeaderValue(value: String): String {
    return Base64.encode(SymmetricCrypto.encrypt(value.encodeToByteArray()))
}

@OptIn(ExperimentalEncodingApi::class)
fun decryptHttpHeaderValue(value: String): String {
    return SymmetricCrypto.decrypt(Base64.decode(value)).decodeToString()
}
