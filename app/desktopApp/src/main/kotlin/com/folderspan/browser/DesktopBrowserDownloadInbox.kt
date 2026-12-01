package com.folderspan.browser

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

private const val ENDPOINT_FILE = "browser-download-endpoint"
private const val SECRET_BYTES = 32
internal const val MAX_BROWSER_LINK_LENGTH = 8_192
private const val MAX_RECENT_REQUESTS = 256
private const val MAX_QUEUED_LINKS = 16
private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
private val random = SecureRandom()
private val privateFilePermissions = PosixFilePermissions.fromString("rw-------")

internal data class BrowserDownloadRequest(val id: UUID, val url: String)

internal class DesktopBrowserDownloadInbox private constructor(
    private val socket: ServerSocket,
    private val secret: ByteArray,
    private val parseLink: (String) -> String?,
) : AutoCloseable {
    private val links = Channel<String>(MAX_QUEUED_LINKS)
    val requests: ReceiveChannel<String> get() = links
    private val recent = LinkedHashSet<UUID>()

    private fun listen() {
        while (!socket.isClosed) {
            val connection = runCatching { socket.accept() }.getOrNull() ?: break
            connection.use { runCatching { receive(it) } }
        }
    }

    private fun receive(connection: Socket) {
        connection.soTimeout = 1_000
        val input = DataInputStream(connection.getInputStream())
        val output = DataOutputStream(connection.getOutputStream())
        val challenge = ByteArray(SECRET_BYTES).also(input::readFully)
        output.write(proof(secret, challenge, 0))
        output.flush()
        val clientProof = ByteArray(SECRET_BYTES).also(input::readFully)
        if (!MessageDigest.isEqual(clientProof, proof(secret, challenge, 1))) return

        val id = UUID(input.readLong(), input.readLong())
        val url = input.readUTF().takeIf { it.length <= MAX_BROWSER_LINK_LENGTH }?.let(parseLink)
        val accepted = url != null && (id in recent || links.trySend(url).isSuccess)
        if (accepted && recent.add(id) && recent.size > MAX_RECENT_REQUESTS) {
            recent.remove(recent.first())
        }
        output.writeBoolean(accepted)
        output.flush()
    }

    override fun close() {
        socket.close()
        links.close()
    }

    companion object {
        fun start(directory: Path, parseLink: (String) -> String?): DesktopBrowserDownloadInbox? {
            val socket = ServerSocket()
            return runCatching {
                socket.bind(InetSocketAddress(loopback, 0))
                val secret = ByteArray(SECRET_BYTES).also(random::nextBytes)
                val inbox = DesktopBrowserDownloadInbox(socket, secret, parseLink)
                publishEndpoint(directory, socket.localPort, secret)
                thread(isDaemon = true, name = "folderspan-browser-download") { inbox.listen() }
                inbox
            }.getOrElse {
                socket.close()
                null
            }
        }

        fun send(directory: Path, request: BrowserDownloadRequest): Boolean = runCatching {
            require(request.url.length <= MAX_BROWSER_LINK_LENGTH)
            val (port, secret) = readEndpoint(directory) ?: return false
            Socket().use { socket ->
                socket.connect(InetSocketAddress(loopback, port), 250)
                socket.soTimeout = 1_000
                val output = DataOutputStream(socket.getOutputStream())
                val input = DataInputStream(socket.getInputStream())
                val challenge = ByteArray(SECRET_BYTES).also(random::nextBytes)
                output.write(challenge)
                output.flush()
                val serverProof = ByteArray(SECRET_BYTES).also(input::readFully)
                if (!MessageDigest.isEqual(serverProof, proof(secret, challenge, 0))) return false

                output.write(proof(secret, challenge, 1))
                output.writeLong(request.id.mostSignificantBits)
                output.writeLong(request.id.leastSignificantBits)
                output.writeUTF(request.url)
                output.flush()
                input.readBoolean()
            }
        }.getOrDefault(false)
    }
}

private fun proof(secret: ByteArray, challenge: ByteArray, role: Byte): ByteArray =
    Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(secret, "HmacSHA256"))
        update(role)
    }.doFinal(challenge)

private fun publishEndpoint(directory: Path, port: Int, secret: ByteArray) {
    Files.createDirectories(directory)
    val posix = Files.getFileStore(directory).supportsFileAttributeView("posix")
    val temporary = if (posix) {
        Files.createTempFile(directory, "browser-download-", null, PosixFilePermissions.asFileAttribute(privateFilePermissions))
    } else {
        Files.createTempFile(directory, "browser-download-", null)
    }
    try {
        if (!posix) {
            val acl = checkNotNull(Files.getFileAttributeView(temporary, AclFileAttributeView::class.java))
            acl.acl = listOf(
                AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(acl.owner)
                    .setPermissions(AclEntryPermission.values().toSet())
                    .build()
            )
        }
        Files.writeString(temporary, "$port\n${Base64.getEncoder().encodeToString(secret)}\n")
        Files.move(temporary, directory.resolve(ENDPOINT_FILE), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private fun readEndpoint(directory: Path): Pair<Int, ByteArray>? {
    val file = directory.resolve(ENDPOINT_FILE)
    if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 64) return null
    val acl = Files.getFileAttributeView(file, AclFileAttributeView::class.java, NOFOLLOW_LINKS)
    if (acl != null && acl.acl.any { it.type() == AclEntryType.ALLOW && it.principal() != acl.owner }) return null
    if (acl == null && Files.getPosixFilePermissions(file, NOFOLLOW_LINKS).any {
            it != PosixFilePermission.OWNER_READ && it != PosixFilePermission.OWNER_WRITE
        }) return null

    val lines = Files.readAllLines(file)
    if (lines.size != 2) return null
    val port = lines[0].toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null
    val secret = Base64.getDecoder().decode(lines[1]).takeIf { it.size == SECRET_BYTES } ?: return null
    return port to secret
}
