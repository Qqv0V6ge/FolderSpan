package app.filemanager.data.main.network

import app.filemanager.data.main.Network
import app.filemanager.utils.LogKit
import app.filemanager.utils.NetworkHostUtils
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier
import org.apache.sshd.common.keyprovider.FileKeyPairProvider
import org.apache.sshd.sftp.client.SftpClient
import org.apache.sshd.sftp.client.SftpClientFactory
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText

internal class SftpNetworkClient(private val network: Network) : NetworkClient {
    private fun <T> withClient(block: (SftpClient) -> T): Result<T> {
        val client = SshClient.setUpDefaultClient()
        var session: org.apache.sshd.client.session.ClientSession? = null
        var sftp: SftpClient? = null
        var knownHostsPath: Path? = null
        var privateKeyPath: Path? = null
        val resolved = NetworkHostUtils.resolveHostPort(network.host, 22)
        val host = resolved.host
        val port = resolved.port ?: 22
        val sftpExtras = network.extras.sftp
        val authHint = if (sftpExtras.privateKey.isNotBlank()) "key" else "password"
        val knownHostsHint = if (sftpExtras.knownHosts.isNotBlank()) "known_hosts=provided" else "known_hosts=any"
        LogKit.i("SFTP 连接: $host:$port user=${network.username} auth=$authHint $knownHostsHint")
        return try {
            client.start()
            if (sftpExtras.knownHosts.isNotBlank()) {
                knownHostsPath = Files.createTempFile("known_hosts", ".tmp")
                knownHostsPath!!.writeText(sftpExtras.knownHosts)
                client.serverKeyVerifier = KnownHostsServerKeyVerifier(
                    AcceptAllServerKeyVerifier.INSTANCE,
                    knownHostsPath
                )
            } else {
                client.serverKeyVerifier = AcceptAllServerKeyVerifier.INSTANCE
            }
            session = client.connect(network.username, host, port)
                .verify(10_000)
                .session

            if (sftpExtras.privateKey.isNotBlank()) {
                privateKeyPath = Files.createTempFile("sftp_key", ".key")
                privateKeyPath!!.writeText(sftpExtras.privateKey)
                val provider = FileKeyPairProvider(privateKeyPath)
                provider.loadKeys(null).forEach { keyPair ->
                    session!!.addPublicKeyIdentity(keyPair)
                }
            } else {
                session!!.addPasswordIdentity(network.password)
            }

            session!!.auth().verify(10_000)
            sftp = SftpClientFactory.instance().createSftpClient(session)
            LogKit.i("SFTP 已连接: $host:$port")
            Result.success(block(sftp!!))
        } catch (e: Exception) {
            LogKit.w("SFTP 操作失败: ${e.message}", e)
            Result.failure(e)
        } finally {
            runCatching { sftp?.close() }
            runCatching { session?.close() }
            runCatching { client.stop() }
            runCatching { knownHostsPath?.toFile()?.delete() }
            runCatching { privateKeyPath?.toFile()?.delete() }
        }
    }

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> {
        return withClient { client ->
            val target = normalizePath(path)
            val entries = client.readDir(target)
                .filterNot { entry -> entry.filename == "." || entry.filename == ".." }
                .map { entry ->
                    val attrs = entry.attributes
                    val modified = attrs.modifyTime?.toMillis() ?: 0L
                    NetworkFileEntry(
                        name = entry.filename,
                        path = joinPath(target, entry.filename),
                        isDirectory = attrs.isDirectory,
                        size = if (attrs.isDirectory) (attrs.size - 40) / 20 else attrs.size,
                        createdDate = modified,
                        updatedDate = modified,
                        isHidden = entry.filename.startsWith(".")
                    )
                }
            LogKit.i("SFTP 列表: $target count=${entries.size}")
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
                FileOutputStream(localPath).use { output ->
                    input.copyTo(output)
                }
            }
            onProgress(size, size)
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
                FileInputStream(localPath).use { input ->
                    input.copyTo(output)
                }
            }
            onProgress(size, size)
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
}
