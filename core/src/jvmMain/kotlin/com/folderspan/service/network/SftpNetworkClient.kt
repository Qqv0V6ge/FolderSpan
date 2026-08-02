package com.folderspan.service.network

import strings.AppStrings

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.Network
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.NormalizedRemoteEndpoint
import com.folderspan.security.SftpCredentialReleaseGate
import com.folderspan.security.SftpTrustPolicy
import com.folderspan.utils.LogKit
import com.folderspan.utils.NetworkHostUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.config.hosts.KnownHostEntry
import org.apache.sshd.client.keyverifier.ServerKeyVerifier
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.common.NamedResource
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.util.security.SecurityUtils
import org.apache.sshd.sftp.client.SftpClient
import org.apache.sshd.sftp.client.SftpClientFactory
import org.apache.sshd.sftp.client.extensions.CopyFileExtension
import org.apache.sshd.sftp.common.SftpConstants
import org.apache.sshd.sftp.common.SftpException
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.ByteArrayInputStream
import java.security.KeyPair
import java.security.Security
import kotlin.time.Instant

internal class SftpNetworkClient(private val network: Network) : NetworkClient, ChunkReadableNetworkClient {
    private suspend fun <T> withClient(block: suspend (SftpClient) -> T): Result<T> = withContext(Dispatchers.IO) {
        ensureBouncyCastleProvider()
        var client: SshClient? = null
        var session: ClientSession? = null
        var sftp: SftpClient? = null
        val resolved = NetworkHostUtils.resolveHostPort(network.host, 22)
        val host = resolved.host
        val port = resolved.port ?: 22
        val sftpExtras = network.extras.sftp
        val credentialGate = SftpCredentialReleaseGate()
        val trustDecision = SftpTrustPolicy.evaluateEnrollment(
            endpoint = NormalizedRemoteEndpoint(host, port),
            knownHosts = sftpExtras.knownHosts,
            confirmedFingerprint = sftpExtras.confirmedHostKeyFingerprint,
            confirmedEndpoint = sftpExtras.confirmedHostKeyEndpoint,
        )
        if (!trustDecision.ready) {
            return@withContext Result.failure(
                IllegalStateException("SFTP host trust validation failed: ${trustDecision.failure}"),
            )
        }
        val authHint = if (sftpExtras.privateKey.isNotBlank()) "key" else "password"
        val knownHostsHint = if (sftpExtras.knownHosts.isNotBlank()) "known_hosts=provided" else "known_hosts=any"
        LogKit.i(AppStrings.ui_sftp_connection_arg0_arg1_user_arg2_auth_arg3_arg4.format(arg0 = (host).toString(), arg1 = (port).toString(), arg2 = (network.username).toString(), arg3 = (authHint).toString(), arg4 = (knownHostsHint).toString()))
        try {
            client = SshClient.setUpDefaultClient()
            client.start()
            val entries = loadKnownHostEntries(sftpExtras.knownHosts)
            if (entries.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("SFTP known_hosts is malformed"))
            }
            client.serverKeyVerifier = buildKnownHostsVerifier(entries, host, port)
            session = client.connect(network.username, host, port)
                .verify(10_000)
                .session
            credentialGate.markHostAuthenticated()
            credentialGate.releaseCredential {
                if (sftpExtras.privateKey.isNotBlank()) {
                    val keyPairs = loadPrivateKeyPairs(sftpExtras.privateKey, session)
                    keyPairs.forEach { keyPair ->
                        session!!.addPublicKeyIdentity(keyPair)
                    }
                } else {
                    session!!.addPasswordIdentity(network.password)
                }
                session!!.auth().verify(10_000)
            }

            sftp = SftpClientFactory.instance().createSftpClient(session)
            LogKit.i(AppStrings.ui_sftp_connected_arg0_arg1.format(arg0 = (host).toString(), arg1 = (port).toString()))
            Result.success(block(sftp!!))
        } catch (e: ExceptionInInitializerError) {
            LogKit.w(AppStrings.ui_sftp_initialization_failed_arg0.format(arg0 = (e.cause?.message ?: e.message).toString()), e)
            Result.failure(e)
        } catch (e: Exception) {
            LogKit.w(AppStrings.ui_sftp_operation_failed_arg0.format(arg0 = (e.message).toString()), e)
            Result.failure(e)
        } finally {
            runCatching { sftp?.close() }
            runCatching { session?.close() }
            runCatching { client?.stop() }
        }
    }

    private fun ensureBouncyCastleProvider() {
        if (PlatformType != DeviceType.Android) return
        val existing = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        if (existing != null && existing.javaClass.name == BouncyCastleProvider::class.java.name) {
            return
        }
        runCatching { Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME) }
        runCatching {
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }.onFailure { error ->
            LogKit.w(AppStrings.ui_sftp_injection_into_bouncycastle_failed_arg0.format(arg0 = (error.message).toString()), error)
        }
    }

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        return withClient { client ->
            val target = normalizePath(path)
            val entries = collectBoundedRemoteDirectoryEntries(client.readDir(target)) { entry ->
                if (entry.filename == "." || entry.filename == "..") {
                    null
                } else {
                    val safeName = requireSafeRemoteEntryName(entry.filename)
                    val attrs = entry.attributes
                    val modified = parseFileTime(attrs.modifyTime)
                    NetworkFileEntry(
                        name = safeName,
                        path = joinPath(target, safeName),
                        isDirectory = attrs.isDirectory,
                        size = if (attrs.isDirectory) -1L else attrs.size,
                        createdDate = modified,
                        updatedDate = modified,
                        isHidden = safeName.startsWith(".")
                    )
                }
            }
            LogKit.i(AppStrings.ui_sftp_list_arg0_count_arg1.format(arg0 = (target).toString(), arg1 = (entries.size).toString()))
            entries
        }
    }

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withClient { client ->
            client.read(normalizePath(remotePath)).use { input ->
                FileSystem.SYSTEM.sink(localPath.toPath()).buffer().use { sink ->
                    copyStreamWithProgress(input, sink.outputStream(), size, onProgress)
                }
            }
            true
        }
    }

    override suspend fun downloadByChunks(
        remotePath: String,
        size: Long,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean> {
        return withClient { client ->
            client.read(normalizePath(remotePath)).use { input ->
                relayStreamByChunks(input, size, onChunk).getOrElse { error ->
                    throw error
                }
            }
            true
        }
    }

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> {
        return withClient { client ->
            client.write(normalizePath(remotePath)).use { output ->
                FileSystem.SYSTEM.source(localPath.toPath()).buffer().use { source ->
                    copyStreamWithProgress(source.inputStream(), output, size, onProgress)
                }
            }
            true
        }
    }

    override suspend fun copyFile(sourcePath: String, targetPath: String): Result<Boolean> {
        return withClient { client ->
            copyFileWithSftpExtension(
                extension = client.getExtension(CopyFileExtension::class.java),
                sourcePath = normalizePath(sourcePath),
                targetPath = normalizePath(targetPath),
            )
            true
        }
    }

    override suspend fun rename(path: String, newPath: String): Result<Boolean> {
        return withClient { client ->
            client.rename(normalizePath(path), normalizePath(newPath))
            true
        }
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return withClient { client ->
            if (isDirectory) {
                client.rmdir(normalizePath(path))
            } else {
                client.remove(normalizePath(path))
            }
            true
        }
    }

    override suspend fun createFolder(path: String): Result<Boolean> {
        return withClient { client ->
            client.mkdir(normalizePath(path))
            true
        }
    }

    override suspend fun createFile(path: String): Result<Boolean> {
        return withClient { client ->
            client.write(normalizePath(path)).use { }
            true
        }
    }

    private fun normalizePath(path: String): String {
        if (path.isBlank()) return network.pathSeparator
        return path.replace("\\", "/")
    }

    private fun joinPath(base: String, name: String): String {
        val normalized = if (base.endsWith("/")) base else "$base/"
        return normalized + name
    }

    private fun loadKnownHostEntries(knownHosts: String): List<KnownHostEntry> {
        val content = knownHosts.trim()
        if (content.isBlank()) return emptyList()
        return runCatching {
            ByteArrayInputStream(content.toByteArray())
                .use { KnownHostEntry.readKnownHostEntries(it, true) }
        }.getOrDefault(emptyList())
    }

    private fun buildKnownHostsVerifier(
        entries: List<KnownHostEntry>,
        host: String,
        port: Int
    ): ServerKeyVerifier {
        return ServerKeyVerifier { session, _, key ->
            val matching = entries.filter { entry -> entry.isHostMatch(host, port) }
            if (matching.isEmpty()) {
                return@ServerKeyVerifier false
            }
            matching.any { entry ->
                val keyEntry = entry.keyEntry ?: return@any false
                val resolved = runCatching { keyEntry.resolvePublicKey(session, null) }.getOrNull()
                resolved != null && KeyUtils.compareKeys(resolved, key)
            }
        }
    }

    private fun loadPrivateKeyPairs(
        privateKey: String,
        session: ClientSession?
    ): Iterable<KeyPair> {
        val content = privateKey.trim()
        if (content.isBlank()) return emptyList()
        val resource = NamedResource.ofName("sftp-private-key")
        return ByteArrayInputStream(content.toByteArray())
            .use { SecurityUtils.loadKeyPairIdentities(session, resource, it, null) }
    }

    private fun parseFileTime(fileTime: Any?): Long {
        if (fileTime == null) return 0L
        val text = fileTime.toString().trim()
        if (text.isEmpty()) return 0L
        return runCatching { Instant.parse(text).toEpochMilliseconds() }.getOrDefault(0L)
    }
}

internal fun copyFileWithSftpExtension(
    extension: CopyFileExtension?,
    sourcePath: String,
    targetPath: String,
) {
    if (extension == null || !extension.isSupported) {
        throw NetworkUnsupportedException("SFTP 服务器不支持 copy-file 扩展，无法执行服务端复制")
    }
    try {
        extension.copyFile(sourcePath, targetPath, true)
    } catch (error: SftpException) {
        if (error.status == SftpConstants.SSH_FX_OP_UNSUPPORTED) {
            throw NetworkUnsupportedException(
                "SFTP 服务器拒绝 copy-file 扩展: ${error.message}"
            )
        }
        throw error
    }
}
