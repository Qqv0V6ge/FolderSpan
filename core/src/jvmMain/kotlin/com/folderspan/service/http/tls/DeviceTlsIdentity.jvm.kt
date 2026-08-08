package com.folderspan.service.http.tls

import strings.AppStrings

import com.folderspan.utils.LogKit
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.*
import java.security.cert.X509Certificate
import java.util.*
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.security.auth.x500.X500Principal

actual object DeviceTlsIdentity {
    private const val STORE_TYPE = "PKCS12"
    private const val ALIAS = "folderspan-device"
    private const val PASSWORD = "folderspan-device-tls"

    @Volatile
    private var cached: CachedIdentity? = null

    private val keyStoreProvider: Provider by lazy(::BouncyCastleProvider)

    actual fun loadOrCreate(): DeviceTlsIdentityInfo {
        return loadOrCreateCached().info
    }

    actual fun publicKeyPem(): String? = runCatching {
        val encoded = loadOrCreateCached().keyStore.getCertificate(ALIAS).publicKey.encoded
        "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".encodeToByteArray()).encodeToString(encoded) +
            "\n-----END PUBLIC KEY-----"
    }.getOrNull()

    actual fun signSha256WithRsa(payload: ByteArray): String? = runCatching {
        val privateKey = loadOrCreateCached().keyStore.getKey(ALIAS, PASSWORD.toCharArray()) as PrivateKey
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(payload)
        }.sign()
        Base64.getEncoder().encodeToString(signature)
    }.getOrNull()

    actual fun verifySha256WithRsa(
        publicKeyPem: String,
        payload: ByteArray,
        signature: String,
    ): Boolean = runCatching {
        val encodedPublicKey = Base64.getDecoder().decode(
            publicKeyPem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .filterNot(Char::isWhitespace)
        )
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(java.security.spec.X509EncodedKeySpec(encodedPublicKey))
        Signature.getInstance("SHA256withRSA").run {
            initVerify(publicKey)
            update(payload)
            verify(Base64.getDecoder().decode(signature))
        }
    }.getOrDefault(false)

    internal fun createServerSslContext(): SSLContext {
        val identity = loadOrCreateCached()
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(identity.keyStore, PASSWORD.toCharArray())
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, SecureRandom())
        }
    }

    private fun loadOrCreateCached(): CachedIdentity {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: loadOrCreateKeyStore().also { cached = it }
        }
    }

    private fun loadOrCreateKeyStore(): CachedIdentity {
        return loadOrCreateKeyStore(
            readIdentityPayload = DeviceTlsIdentityFileStore::readIdentityPayload,
            writeIdentityPayload = DeviceTlsIdentityFileStore::writeIdentityPayload
        )
    }

    internal fun loadOrCreateUncached(fileStore: JvmTlsIdentityFileStore): DeviceTlsIdentityInfo {
        return loadOrCreateKeyStore(
            readIdentityPayload = fileStore::readIdentityPayload,
            writeIdentityPayload = fileStore::writeIdentityPayload
        ).info
    }

    private fun loadOrCreateKeyStore(
        readIdentityPayload: () -> ByteArray?,
        writeIdentityPayload: (ByteArray) -> Unit
    ): CachedIdentity {
        val stored = try {
            readIdentityPayload()
        } catch (error: Exception) {
            LogKit.e(AppStrings.ui_failed_read_desktop_tls_identity_will_regenerated, error)
            null
        }
        if (stored != null) {
            try {
                return decodeKeyStore(stored)
            } catch (error: Exception) {
                LogKit.e(AppStrings.ui_failed_resolve_desktop_tls_identity_will_regenerated, error)
            }
        }

        return generateAndPersistKeyStore(writeIdentityPayload)
    }

    private fun generateAndPersistKeyStore(writeIdentityPayload: (ByteArray) -> Unit): CachedIdentity {
        val keyStore = generateKeyStore()
        val cert = keyStore.getCertificate(ALIAS) as X509Certificate
        val identity = CachedIdentity(keyStore, DeviceTlsIdentityInfo(cert.encoded.sha256Hex()))
        val encoded = try {
            encodeKeyStore(keyStore)
        } catch (error: Exception) {
            LogKit.e(AppStrings.ui_encoding_desktop_tls_identity_failed, error)
            throw IllegalStateException("无法编码 Desktop TLS 身份", error)
        }
        try {
            writeIdentityPayload(encoded)
        } catch (error: Exception) {
            LogKit.e(AppStrings.ui_persistent_desktop_tls_identity_failed, error)
            throw IllegalStateException("无法持久化 Desktop TLS 身份", error)
        }
        return identity
    }

    private fun decodeKeyStore(bytes: ByteArray): CachedIdentity {
        val keyStore = KeyStore.getInstance(STORE_TYPE, keyStoreProvider)
        keyStore.load(ByteArrayInputStream(bytes), PASSWORD.toCharArray())
        val cert = keyStore.getCertificate(ALIAS) as X509Certificate
        return CachedIdentity(keyStore, DeviceTlsIdentityInfo(cert.encoded.sha256Hex()))
    }

    private fun encodeKeyStore(keyStore: KeyStore): ByteArray {
        val out = ByteArrayOutputStream()
        keyStore.store(out, PASSWORD.toCharArray())
        return out.toByteArray()
    }

    private fun generateKeyStore(): KeyStore {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()
        val now = System.currentTimeMillis()
        val principal = X500Principal("CN=FolderSpan Device")
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(keyStoreProvider)
            .build(keyPair.private)
        val certificate = JcaX509CertificateConverter()
            .setProvider(keyStoreProvider)
            .getCertificate(
                JcaX509v3CertificateBuilder(
                    principal,
                    BigInteger(160, SecureRandom()).abs(),
                    Date(now - 24L * 60L * 60L * 1000L),
                    Date(now + 20L * 365L * 24L * 60L * 60L * 1000L),
                    principal,
                    keyPair.public
                ).build(signer)
            )

        return KeyStore.getInstance(STORE_TYPE, keyStoreProvider).apply {
            load(null, PASSWORD.toCharArray())
            setKeyEntry(ALIAS, keyPair.private, PASSWORD.toCharArray(), arrayOf(certificate))
        }
    }

    private fun ByteArray.sha256Hex(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(this)
        return digest.joinToString("") { byte -> "%02X".format(byte) }
    }

    private data class CachedIdentity(
        val keyStore: KeyStore,
        val info: DeviceTlsIdentityInfo
    )
}

internal data class DeviceTlsServerKeyStoreConfig(
    val keyStore: KeyStore,
    val keyAlias: String,
    private val password: String,
) {
}
