package app.filemanager.service.http.tls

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
    private const val ALIAS = "filemanager-device"
    private const val PASSWORD = "filemanager-device-tls"

    @Volatile
    private var cached: CachedIdentity? = null

    actual fun loadOrCreate(): DeviceTlsIdentityInfo {
        return loadOrCreateCached().info
    }

    internal fun createServerSslContext(): SSLContext {
        val identity = loadOrCreateCached()
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(identity.keyStore, PASSWORD.toCharArray())
        return SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, SecureRandom())
        }
    }

    internal fun createServerKeyStoreConfig(): DeviceTlsServerKeyStoreConfig {
        val identity = loadOrCreateCached()
        return DeviceTlsServerKeyStoreConfig(
            keyStore = identity.keyStore,
            keyAlias = ALIAS,
            password = PASSWORD
        )
    }

    private fun loadOrCreateCached(): CachedIdentity {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: loadOrCreateKeyStore().also { cached = it }
        }
    }

    private fun loadOrCreateKeyStore(): CachedIdentity {
        readFileIdentityPayloadOrNull()?.let { stored ->
            runCatching { decodeKeyStore(stored) }
                .getOrNull()
                ?.let { return it }
        }

        return generateAndPersistKeyStore()
    }

    private fun readFileIdentityPayloadOrNull(): ByteArray? {
        return runCatching {
            DeviceTlsIdentityFileStore.readIdentityPayload()
        }.getOrNull()
    }

    private fun generateAndPersistKeyStore(): CachedIdentity {
        val keyStore = generateKeyStore()
        val cert = keyStore.getCertificate(ALIAS) as X509Certificate
        val identity = CachedIdentity(keyStore, DeviceTlsIdentityInfo(cert.encoded.sha256Hex()))
        runCatching {
            DeviceTlsIdentityFileStore.writeIdentityPayload(encodeKeyStore(keyStore))
        }
        return identity
    }

    private fun decodeKeyStore(bytes: ByteArray): CachedIdentity {
        val keyStore = KeyStore.getInstance(STORE_TYPE)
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
        ensureBouncyCastleProvider()
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()
        val now = System.currentTimeMillis()
        val principal = X500Principal("CN=FileManager Device")
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .build(keyPair.private)
        val certificate = JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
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

        return KeyStore.getInstance(STORE_TYPE).apply {
            load(null, PASSWORD.toCharArray())
            setKeyEntry(ALIAS, keyPair.private, PASSWORD.toCharArray(), arrayOf(certificate))
        }
    }

    private fun ensureBouncyCastleProvider() {
        val existing = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        if (existing != null && existing.javaClass.name == BouncyCastleProvider::class.java.name) {
            return
        }
        runCatching { Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME) }
        runCatching {
            Security.insertProviderAt(BouncyCastleProvider(), 1)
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
    fun passwordChars(): CharArray = password.toCharArray()
}
