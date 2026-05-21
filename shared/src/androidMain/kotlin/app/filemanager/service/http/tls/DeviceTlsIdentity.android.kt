package app.filemanager.service.http.tls

import app.filemanager.utils.LogKit
import org.bouncycastle.jce.X509Principal
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.x509.X509V3CertificateGenerator
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.*
import java.security.cert.X509Certificate
import java.util.*
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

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

    private fun loadOrCreateCached(): CachedIdentity {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: loadOrCreateKeyStore().also { cached = it }
        }
    }

    private fun loadOrCreateKeyStore(): CachedIdentity {
        DeviceTlsIdentityFileStore.readIdentityPayload()?.let { stored ->
            runCatching { decodeKeyStore(stored) }.getOrNull()?.let { return it }
        }

        val keyStore = generateKeyStore()
        DeviceTlsIdentityFileStore.writeIdentityPayload(encodeKeyStore(keyStore))
        val cert = keyStore.getCertificate(ALIAS) as X509Certificate
        return CachedIdentity(keyStore, DeviceTlsIdentityInfo(cert.encoded.sha256Hex()))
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
        val certificate = X509V3CertificateGenerator().apply {
            val principal = X509Principal("CN=FileManager Device")
            setSerialNumber(BigInteger(160, SecureRandom()).abs())
            setIssuerDN(principal)
            setSubjectDN(principal)
            setNotBefore(Date(now - 24L * 60L * 60L * 1000L))
            setNotAfter(Date(now + 20L * 365L * 24L * 60L * 60L * 1000L))
            setPublicKey(keyPair.public)
            setSignatureAlgorithm("SHA256withRSA")
        }.generate(keyPair.private, BouncyCastleProvider.PROVIDER_NAME) as X509Certificate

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
        }.onFailure { error ->
            LogKit.w("TLS 身份注入 BouncyCastle 失败: ${error.message}", error)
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
