package app.filemanager.service.http.tls

import app.filemanager.createSettings
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.openssl.EVP_PKEY_free
import platform.openssl.SSL_CTX
import platform.openssl.SSL_CTX_free
import platform.openssl.X509_free
import platform.openssl.fm_create_server_ctx
import platform.openssl.fm_generate_rsa_key
import platform.openssl.fm_generate_self_signed_cert
import platform.openssl.fm_openssl_init
import platform.openssl.fm_private_key_to_pem
import platform.openssl.fm_read_x509_pem
import platform.openssl.fm_x509_sha256_fingerprint
import platform.openssl.fm_x509_to_pem
import platform.posix.free

@OptIn(ExperimentalForeignApi::class)
actual object DeviceTlsIdentity {
    private const val CERT_PEM_KEY = "deviceTlsIdentity.certPem.v1"
    private const val PRIVATE_KEY_PEM_KEY = "deviceTlsIdentity.privateKeyPem.v1"

    private var cached: CachedIdentity? = null

    actual fun loadOrCreate(): DeviceTlsIdentityInfo {
        return loadOrCreateCached().info
    }

    internal fun createServerContext(): ServerContext {
        val identity = loadOrCreateCached()
        val ctx = fm_create_server_ctx(identity.certPem, identity.privateKeyPem)
            ?: error("无法创建 iOS TLS 服务上下文")
        return ServerContext(ctx)
    }

    private fun loadOrCreateCached(): CachedIdentity {
        cached?.let { return it }
        val identity = loadOrCreateIdentity()
        cached = identity
        return identity
    }

    private fun loadOrCreateIdentity(): CachedIdentity {
        val settings = createSettings()
        val certPem = settings.getString(CERT_PEM_KEY, "")
        val privateKeyPem = settings.getString(PRIVATE_KEY_PEM_KEY, "")
        if (certPem.isNotBlank() && privateKeyPem.isNotBlank()) {
            runCatching {
                val fingerprint = certificateFingerprint(certPem)
                return CachedIdentity(certPem, privateKeyPem, DeviceTlsIdentityInfo(fingerprint))
            }
        }

        fm_openssl_init()
        val key = fm_generate_rsa_key() ?: error("无法生成 iOS TLS 私钥")
        try {
            val cert = fm_generate_self_signed_cert(key) ?: error("无法生成 iOS TLS 证书")
            try {
                val generatedCertPem = fm_x509_to_pem(cert)?.let { pointer ->
                    try {
                        pointer.toKString()
                    } finally {
                        free(pointer)
                    }
                } ?: error("无法编码 iOS TLS 证书")
                val generatedPrivateKeyPem = fm_private_key_to_pem(key)?.let { pointer ->
                    try {
                        pointer.toKString()
                    } finally {
                        free(pointer)
                    }
                } ?: error("无法编码 iOS TLS 私钥")
                val fingerprint = certificateFingerprint(generatedCertPem)
                settings.putString(CERT_PEM_KEY, generatedCertPem)
                settings.putString(PRIVATE_KEY_PEM_KEY, generatedPrivateKeyPem)
                return CachedIdentity(
                    generatedCertPem,
                    generatedPrivateKeyPem,
                    DeviceTlsIdentityInfo(fingerprint)
                )
            } finally {
                X509_free(cert)
            }
        } finally {
            EVP_PKEY_free(key)
        }
    }

    private fun certificateFingerprint(certPem: String): String {
        val cert = fm_read_x509_pem(certPem)
            ?: error("无法读取 iOS TLS 证书")
        try {
            return memScoped {
                val digest = allocArray<UByteVar>(SHA256_DIGEST_BYTES)
                val digestLength = alloc<UIntVar>()
                val ok = fm_x509_sha256_fingerprint(cert, digest, digestLength.ptr) == 1
                if (!ok) error("无法计算 iOS TLS 证书指纹")
                val length = digestLength.value.toInt()
                (0 until length).joinToString("") { index ->
                    val value = digest[index].toInt() and 0xFF
                    value.toString(16).uppercase().padStart(2, '0')
                }
            }
        } finally {
            X509_free(cert)
        }
    }

    internal class ServerContext(private val raw: CPointer<SSL_CTX>) {
        val pointer: CPointer<SSL_CTX>
            get() = raw

        fun close() {
            SSL_CTX_free(raw)
        }
    }

    private data class CachedIdentity(
        val certPem: String,
        val privateKeyPem: String,
        val info: DeviceTlsIdentityInfo
    )
}

private const val SHA256_DIGEST_BYTES = 32
