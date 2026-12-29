package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.DEFAULT_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileEndpointGateway
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.joinEndpointPath
import com.folderspan.service.mcp.file.validateEndpointLeafName
import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.utils.FileSensitivity
import com.folderspan.utils.SensitiveFileAccessPolicy
import korlibs.crypto.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Path.Companion.toPath
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val MAX_ENTRIES = 512
private const val MAX_BYTES = 32 * 1024 * 1024
private const val MAX_ZIP_BYTES = MAX_BYTES + 2 * 1024 * 1024

internal actual fun McpToolRegistry.archiveTools(fileFacade: () -> McpFileFacade): List<McpRegisteredTool> =
    listOf("archives_create", "archives_extract").map { action ->
        val create = action == "archives_create"
        val source = if (create) "sources" to arraySchema(locatorObjectSchema(), 1, MAX_ENTRIES) else "locator" to locatorObjectSchema()
        tool(
            "folderspan_$action",
            "Local ZIP only. Preview sources and target first, then run or cancel with planId and requestId. Check status with planId.",
            McpTokenScope.FilesArchive,
            objectSchema(
                mapOf(
                    "action" to enumSchema(listOf("preview", "run", "status", "cancel")),
                    source,
                    "target" to locatorObjectSchema(),
                    "planId" to stringSchema(64, 64),
                    "requestId" to stringSchema(1, 128),
                ),
                setOf("action"),
            ),
            extraScopes = setOf(McpTokenScope.FilesRead, McpTokenScope.FilesWrite),
        ) { args ->
            val principal = this
            withContext(Dispatchers.IO) {
                if (args.requiredString("action") != "preview") {
                    return@withContext principal.runArchive(action, args, archivePlans)
                }
                val inputs = if (create) args.locators("sources") else listOf(args.locator())
                val target = args.locator("target")
                if ((inputs + target).any { it.endpoint.protocol != FileProtocol.Local || !Paths.get(it.path).isAbsolute }) {
                    unsupportedZip()
                }
                val gateway = fileFacade().resolver.resolve(target.endpoint)
                if (!gateway.permissions.read || !gateway.permissions.write) deniedZip()
                val plan = prepareZip(principal, action, gateway, inputs, target)
                archivePlans.add(plan)
                plan.status(preview = true)
            }
        }
    }

private data class ZipItem(val name: String, val directory: Boolean, val size: Long)

private fun safeName(value: String): String {
    val name = value.removeSuffix("/")
    val parts = name.split('/')
    if (parts.size > 64 || value.length > 1024) unsupportedZip()
    for (part in parts) {
        validateEndpointLeafName(part)
        if (part.endsWith(' ') || part.endsWith('.') || ':' in part || part.any { it.isISOControl() }) deniedZip()
    }
    return name
}

// ZipInputStream does not expose central-directory file modes. Check them before trusting entry names.
private fun centralDirectory(bytes: ByteArray): List<ZipItem> {
    val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun u16(p: Int) = data.getShort(p).toInt() and 0xffff
    val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 65557)).firstOrNull {
        data.getInt(it) == 0x06054b50 && it + 22 + u16(it + 20) == bytes.size
    } ?: unsupportedZip()
    val count = u16(end + 10)
    var offset = data.getInt(end + 16)
    if (count !in 1..MAX_ENTRIES || u16(end + 8) != count || data.getInt(end + 4) != 0 ||
        offset !in 0..end || data.getInt(end + 12) != end - offset
    ) unsupportedZip()
    val names = mutableSetOf<String>()
    var total = 0L
    return List(count) {
        if (offset > end - 46 || data.getInt(offset) != 0x02014b50) unsupportedZip()
        val length = u16(offset + 28)
        val next = offset + 46 + length + u16(offset + 30) + u16(offset + 32)
        if (next > end || u16(offset + 8) and 1 != 0) unsupportedZip()
        val raw = bytes.decodeToString(offset + 46, offset + 46 + length, throwOnInvalidSequence = true)
        val path = safeName(raw)
        val directory = raw.endsWith('/')
        val attributes = data.getInt(offset + 38)
        val kind = attributes ushr 28
        if (attributes and 0x400 != 0 || kind != 0 && kind != (if (directory) 4 else 8)) deniedZip()
        if (!names.add(path.lowercase())) changedZip()
        val size = data.getInt(offset + 24).toLong()
        if (size < 0 || directory && size != 0L || size > MAX_BYTES - total) unsupportedZip()
        total += size
        offset = next
        ZipItem(path, directory, size)
    }.also { if (offset != end) unsupportedZip() }
}

private suspend fun unpack(bytes: ByteArray, receive: suspend (ZipItem, ByteArray) -> Unit): List<ZipItem> {
    val entries = centralDirectory(bytes)
    try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            for (item in entries) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: unsupportedZip()
                if (entry.name != item.name + (if (item.directory) "/" else "")) deniedZip()
                val content = ByteArray(item.size.toInt())
                var offset = 0
                while (offset < content.size) {
                    currentCoroutineContext().ensureActive()
                    val count = zip.read(content, offset, minOf(65536, content.size - offset))
                    if (count <= 0) unsupportedZip()
                    offset += count
                }
                if (zip.read() != -1) unsupportedZip()
                receive(item, content)
            }
            if (zip.nextEntry != null) unsupportedZip()
        }
    } catch (_: IOException) {
        unsupportedZip()
    }
    return entries
}

private suspend fun FileEndpointGateway.bytes(entry: FileEndpointEntry, check: suspend () -> Unit): ByteArray {
    if (entry.size !in 0L..MAX_ZIP_BYTES.toLong()) unsupportedZip()
    val data = ByteArray(entry.size.toInt())
    var offset = 0
    while (offset < data.size) {
        currentCoroutineContext().ensureActive()
        check()
        val size = minOf(DEFAULT_FILE_RANGE_BYTES, data.size - offset)
        val part = readRange(entry.path, offset.toLong(), size).getOrThrow()
        if (part.totalSize != entry.size || part.offset != offset.toLong() || part.bytes.size !in 1..size) changedZip()
        part.bytes.copyInto(data, offset)
        offset += part.bytes.size
    }
    if (info(entry.path).getOrThrow() != entry) changedZip()
    return data
}

private suspend fun McpToolRegistry.prepareZip(
    owner: McpTokenPrincipal,
    action: String,
    gateway: FileEndpointGateway,
    inputs: List<FileLocator>,
    target: FileLocator,
): McpArchivePlan {
    val create = action == "archives_create"
    val grants = mutableSetOf<Pair<String, FileLocator>>()
    suspend fun grant(permission: String, locator: FileLocator, mustAllow: Boolean = false) {
        val decision = owner.access(permission, locator)
        if (decision == McpAccessDecision.Deny || mustAllow && decision != McpAccessDecision.Allow) deniedZip()
        grants += permission to locator
    }
    val sources = linkedMapOf<ZipItem, FileEndpointEntry>()
    var total = 0L
    val names = mutableSetOf<String>()
    suspend fun source(locator: FileLocator, parent: String) {
        currentCoroutineContext().ensureActive()
        if (sources.size >= MAX_ENTRIES) unsupportedZip()
        grant("files.list", locator, true)
        grant("files.archive", locator)
        grant("files.read", locator, !create)
        val info = gateway.info(locator.path).getOrThrow()
        if (info.endpoint != locator.endpoint || info.path != locator.path || info.isSymbolicLink ||
            !info.isSymbolicLinkKnown || !info.permissions.read || info.sensitivity != FileSensitivity.None
        ) deniedZip()
        if (info.updatedAt <= 0 || !info.isDirectory && info.size < 0L) unsupportedZip()
        validateEndpointLeafName(info.name)
        val item = ZipItem(safeName(parent + info.name), info.isDirectory, if (info.isDirectory) 0L else info.size)
        if (item.size > (if (create) MAX_BYTES else MAX_ZIP_BYTES) - total) unsupportedZip()
        total += item.size
        if (!names.add(item.name.lowercase())) changedZip()
        sources[item] = info
        if (info.isDirectory) {
            if (!create) unsupportedZip()
            gateway.openDirectory(locator.path).use { directory ->
                while (true) {
                    val child = directory.next()?.getOrThrow() ?: break
                    validateEndpointLeafName(child.name)
                    if (child.endpoint != locator.endpoint ||
                        child.path != joinEndpointPath(locator.path, child.name, gateway.pathSeparator)
                    ) deniedZip()
                    source(locator.copy(path = child.path), item.name + "/")
                }
            }
        }
    }

    grant("files.list", target, true)
    grant("files.archive", target)
    grant("files.create", target)
    val destination = Paths.get(target.path)
    val base = if (create) destination.parent ?: unsupportedZip() else destination
    if (!Files.isDirectory(base, NOFOLLOW_LINKS) || base.toRealPath() != base) deniedZip()
    val identity = StorageContentFileProtection.directoryIdentity(base.toString().toPath()) ?: unsupportedZip()
    if (create && Files.exists(destination, NOFOLLOW_LINKS)) changedZip()
    inputs.forEach { source(it, "") }
    var digest: String? = null
    val entries = if (create) sources.keys.toList() else {
        val bytes = gateway.bytes(sources.values.single()) {
            if (tokens?.current(owner.lookupId, owner.generation) == null) deniedZip()
            grant("files.read", inputs.single(), true)
        }
        digest = bytes.sha256().hexLower
        unpack(bytes) { _, _ -> }
    }

    val directories = linkedSetOf<Path>()
    if (!create) {
        val files = entries.filterNot { it.directory }.map { it.name.lowercase() }.toSet()
        for (item in entries) {
            var path = destination
            var future = false
            for (part in item.name.split('/')) {
                path = path.resolve(part)
                val child = target.copy(path = path.toString())
                val relative = destination.relativize(path).joinToString("/")
                val directory = relative != item.name || item.directory
                if (directory && relative.lowercase() in files) changedZip()
                if (!future) {
                    grant("files.list", child, true)
                    grant("files.archive", child)
                    grant("files.create", child)
                } else {
                    // Missing parents cannot be canonicalized yet. Recheck every component before publication.
                    if (SensitiveFileAccessPolicy.classify(child.path).isProtected ||
                        owner.policy.rules.any { it.enabled && it.protocol == "Local" && it.directory == child.path }
                    ) deniedZip()
                }
                if (Files.exists(path, NOFOLLOW_LINKS)) {
                    if (!directory || !Files.isDirectory(path, NOFOLLOW_LINKS) || path.toRealPath() != path) changedZip()
                } else if (directory) {
                    directories.add(path)
                    future = true
                }
            }
        }
    }
    val preview = entries.mapIndexed { index, item ->
        buildJsonObject {
            put("index", index)
            put("name", item.name)
            put("directory", item.directory)
            put("size", item.size)
        }
    }
    val summary = inputs.joinToString("\n") { JsonPrimitive(it.path).toString() } +
        " → ${JsonPrimitive(target.path)}\n" + entries.joinToString("\n") { "${JsonPrimitive(it.name)} · ${it.size} B" }
    return McpArchivePlan(owner, action, grants, summary, preview) { current, plan ->
        suspend fun recheck() {
            plan.checkActive()
            if (tokens?.current(current.lookupId, current.generation) == null) deniedZip()
        }
        suspend fun destinationAccess(path: Path) {
            recheck()
            if (StorageContentFileProtection.directoryIdentity(base.toString().toPath()) != identity) changedZip()
            val locator = target.copy(path = path.toString())
            for (permission in listOf("files.archive", "files.list", "files.create")) {
                if (current.access(permission, locator) != McpAccessDecision.Allow) deniedZip()
            }
            if (Files.exists(path, NOFOLLOW_LINKS) || path.parent.toRealPath() != path.parent) changedZip()
        }
        suspend fun publish(path: Path, bytes: ByteArray) {
            destinationAccess(path)
            val temp = try {
                StorageContentFileProtection.createPrivateTempFile(path.parent.toString().toPath(), ".mcp-zip-")
            } catch (_: UnsupportedOperationException) {
                unsupportedZip()
            }
            val key = StorageContentFileProtection.fileIdentity(temp) ?: unsupportedZip()
            try {
                Files.newOutputStream(Paths.get(temp.toString()), WRITE, NOFOLLOW_LINKS).use { stream ->
                    var offset = 0
                    while (offset < bytes.size) {
                        plan.checkActive()
                        val size = minOf(DEFAULT_FILE_RANGE_BYTES, bytes.size - offset)
                        stream.write(bytes, offset, size)
                        offset += size
                    }
                }
                destinationAccess(path)
                if (StorageContentFileProtection.fileIdentity(temp) != key) changedZip()
                val published = try {
                    StorageContentFileProtection.linkWithoutReplacing(temp, path.toString().toPath())
                } catch (_: IOException) {
                    unsupportedZip()
                } catch (_: UnsupportedOperationException) {
                    unsupportedZip()
                }
                if (!published) changedZip()
            } finally {
                if (StorageContentFileProtection.fileIdentity(temp) == key) Files.deleteIfExists(Paths.get(temp.toString()))
            }
        }

        recheck()
        for (entry in sources.values) {
            if (gateway.info(entry.path).getOrThrow() != entry) changedZip()
        }
        if (create) {
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                for ((item, entry) in sources) {
                    recheck()
                    zip.putNextEntry(ZipEntry(item.name + if (item.directory) "/" else ""))
                    if (!item.directory) {
                        val content = gateway.bytes(entry) {
                            recheck()
                            current.requireAccess("files.read", FileLocator(entry.endpoint, entry.path))
                        }
                        zip.write(content)
                    }
                    zip.closeEntry()
                    plan.completed.value++
                }
            }
            if (output.size() > MAX_ZIP_BYTES) unsupportedZip()
            publish(destination, output.toByteArray())
        } else {
            val bytes = gateway.bytes(sources.values.single()) {
                recheck()
                current.requireAccess("files.read", inputs.single())
            }
            if (bytes.sha256().hexLower != digest) changedZip()
            entries.forEach { item ->
                val path = destination.resolve(item.name)
                if (!item.directory && Files.exists(path, NOFOLLOW_LINKS)) changedZip()
            }
            for (path in directories) {
                destinationAccess(path)
                Files.createDirectory(path)
            }
            unpack(bytes) { item, data ->
                recheck()
                if (!item.directory) publish(destination.resolve(item.name), data)
                plan.completed.value++
            }
        }
    }
}
