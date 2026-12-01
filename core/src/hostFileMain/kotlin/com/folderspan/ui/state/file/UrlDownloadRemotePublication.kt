package com.folderspan.ui.state.file

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.service.file.DeviceDownloadPublication
import com.folderspan.service.file.DeviceDownloadPublicationState
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.network.StoragePath
import com.folderspan.service.network.forPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use
import kotlin.uuid.Uuid

internal class UrlDownloadRemotePublication(private val fileState: FileState) {
    suspend fun deliver(execution: UrlDownloadExecution): UrlDownloadAction {
        val record = execution.record
        val (source, artifact) = checkNotNull(execution.rangeStore.artifact())
        var committing = false
        try {
            return withTarget(record) staging@{ target ->
                val entries = target.list()
                fun occupied(name: String) = entries.any { it.name.equals(name, ignoreCase = true) }
                val requestedName = record.destination.fileName
                val finalName = when (record.destination.conflictMode) {
                    DownloadConflictMode.KeepBoth -> availableDownloadName(requestedName, ::occupied)
                    DownloadConflictMode.Ask -> {
                        if (occupied(requestedName)) return@staging UrlDownloadAction.WaitForNameConflict
                        requestedName
                    }
                    DownloadConflictMode.Overwrite -> return@staging UrlDownloadAction.WaitForNameConflict
                }
                val previous = record.publication?.takeIf { it.sha256 == artifact.sha256 && it.size == artifact.size }
                val priorEntry = previous?.let { prior -> entries.singleOrNull { it.name == prior.temporaryName } }
                val reusable = previous != null && priorEntry != null && target.matches(priorEntry, previous)
                if (!reusable && priorEntry != null && previous.fileIdentity != null) {
                    check(target.discard(previous)) { "Previous staging could not be safely removed" }
                }
                val receipt = UrlDownloadPublicationReceipt(
                    finalName = finalName,
                    temporaryName = previous?.temporaryName?.takeIf { priorEntry == null || reusable }
                        ?: ".folderspan-download-" + Uuid.random().toString() + ".part",
                    fileIdentity = previous?.fileIdentity?.takeIf { reusable },
                    size = artifact.size,
                    sha256 = artifact.sha256,
                )
                if (!execution.rememberStaging(receipt)) return@staging UrlDownloadAction.Fail
                val stagedReceipt = if (reusable) receipt else target.stage(receipt, source, execution)
                withTarget(record) publish@{ recent ->
                    val staged = recent.list()
                        .singleOrNull { it.name == receipt.temporaryName }
                        ?: return@publish UrlDownloadAction.WaitForDestination
                    if (!recent.matches(staged, stagedReceipt)) {
                        return@publish UrlDownloadAction.WaitForDestination
                    }
                    val bound = stagedReceipt.copy(fileIdentity = stagedReceipt.fileIdentity ?: recent.identity(staged))
                    if (bound != stagedReceipt && !execution.rememberStaging(bound)) return@publish UrlDownloadAction.Fail
                    if (!execution.beginPublication(bound)) return@publish UrlDownloadAction.Fail
                    committing = true
                    if (!recent.publish(staged, bound)) {
                        return@publish UrlDownloadAction.PublicationUncertain
                    }
                    val observed = recent.inspect(bound, acknowledged = true)
                    if (observed == UrlDownloadAction.PublicationConfirmed) observed else UrlDownloadAction.PublicationUncertain
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return if (committing) UrlDownloadAction.PublicationUncertain else UrlDownloadAction.WaitForDestination
        }
    }

    suspend fun verify(record: UrlDownloadRecord): UrlDownloadAction =
        withTarget(record) { target ->
            val receipt = record.publication ?: return@withTarget UrlDownloadAction.PublicationUncertain
            target.inspect(receipt, acknowledged = false)
        }

    suspend fun discard(record: UrlDownloadRecord): Boolean {
        val receipt = record.publication ?: return true
        return withTarget(record) { it.discard(receipt) }
    }

    private suspend fun <T> withTarget(
        record: UrlDownloadRecord,
        action: suspend (RemoteDirectory) -> T,
    ): T = withVerifiedDownloadTarget(fileState, record.destination) { desk, verified ->
        val directory = verified.directory.file
        val target = when (desk) {
            is Network -> {
                check(desk.supportsUrlDownloadPublication())
                NetworkDirectory(desk, directory, record.id)
            }
            is Device -> {
                val client = desk.files.downloadTransferClient()
                check(client.supportsDownloadPublication())
                DeviceDirectory(desk, client, directory.path)
            }
            else -> error("Download destination is unavailable")
        }
        action(target)
    }
}

private interface RemoteDirectory {
    suspend fun list(): List<FileSimpleInfo>
    fun identity(file: FileSimpleInfo): String? = null
    suspend fun matches(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean
    suspend fun stage(
        receipt: UrlDownloadPublicationReceipt, source: Path, execution: UrlDownloadExecution,
    ): UrlDownloadPublicationReceipt
    suspend fun publish(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean
    suspend fun discard(receipt: UrlDownloadPublicationReceipt): Boolean

    suspend fun inspect(receipt: UrlDownloadPublicationReceipt, acknowledged: Boolean): UrlDownloadAction {
        val items = list()
        val final = items.singleOrNull { it.name == receipt.finalName }
        val stage = items.singleOrNull { it.name == receipt.temporaryName }
        val finalMatches = final != null && matches(final, receipt)
        if (finalMatches && (receipt.fileIdentity != null || stage == null || acknowledged)) {
            return UrlDownloadAction.PublicationConfirmed
        }
        if (!finalMatches && stage != null && matches(stage, receipt)) return UrlDownloadAction.PublicationAbsent
        return UrlDownloadAction.PublicationUncertain
    }
}

private class NetworkDirectory(
    private val network: Network,
    private val directory: FileSimpleInfo,
    private val taskKey: Long,
) : RemoteDirectory {
    override suspend fun list(): List<FileSimpleInfo> = network.getList(directory).getOrThrow()

    override fun identity(file: FileSimpleInfo): String? = file.storageReference?.id?.takeIf {
        // Ordinary vault aliases contain the current path and change when the file moves.
        it.isNotBlank() && !it.startsWith("fsp-ordinary:")
    }

    override suspend fun stage(
        receipt: UrlDownloadPublicationReceipt, source: Path, execution: UrlDownloadExecution,
    ): UrlDownloadPublicationReceipt {
        coroutineScope {
            val progress = Channel<Pair<Long, Long>>(Channel.CONFLATED)
            launch {
                for ((bytes, total) in progress) execution.reportProgress(bytes, total)
            }
            try {
                val file = FileSimpleInfo.pathFileSimpleInfo(source.toString()).copy(
                    name = source.name, isDirectory = false, size = receipt.size,
                )
                FileSystem.SYSTEM.openReadOnly(source).use { handle ->
                    check(network.stageUrlDownload(
                        taskKey, file, child(receipt.temporaryName),
                        readRange = { start, end ->
                            handle.source(start).buffer().use { it.readByteArray(end - start) }
                        },
                        onProgress = { bytes, total -> progress.trySend(bytes to total) },
                    ).getOrThrow())
                }
            } finally {
                progress.close()
            }
        }
        return receipt
    }

    override suspend fun matches(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean {
        if (file.isDirectory || file.isSymbolicLink || file.size != receipt.size ||
            receipt.fileIdentity != null && receipt.fileIdentity != identity(file)
        ) return false
        val size = receipt.size
        val hash = HashingSink.sha256(blackholeSink())
        val buffer = Buffer()
        var received = 0L
        hash.use { sink ->
            val result = network.readUrlDownload(taskKey, file) { chunk ->
                runCatching {
                    check(chunk.size <= size - received) { "Download verification exceeded the expected size" }
                    buffer.write(chunk)
                    sink.write(buffer, chunk.size.toLong())
                    received += chunk.size
                }
            }.getOrThrow()
            if (!result || received != size) return false
        }
        return hash.hash.hex() == receipt.sha256
    }

    override suspend fun publish(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean =
        network.move(file, child(receipt.finalName)).getOrThrow()

    override suspend fun discard(receipt: UrlDownloadPublicationReceipt): Boolean {
        val expected = receipt.fileIdentity ?: return false
        val matches = list().filter { it.name == receipt.temporaryName && identity(it) == expected }
        if (matches.isEmpty()) return true
        val stage = matches.singleOrNull() ?: return false
        if (stage.isDirectory || stage.isSymbolicLink) return false
        return network.delete(stage).getOrThrow()
    }

    private fun child(name: String): StoragePath {
        val path = directory.path.trimEnd('/') + "/" + name
        return StoragePath(path, directory.storageReference?.forPath(directory.path, path, directory = true))
    }
}

private class DeviceDirectory(
    private val device: Device,
    private val client: DeviceFileClient,
    private val directory: String,
) : RemoteDirectory {
    override suspend fun list(): List<FileSimpleInfo> = device.paths.getList(directory).getOrThrow()

    override suspend fun stage(
        receipt: UrlDownloadPublicationReceipt, source: Path, execution: UrlDownloadExecution,
    ): UrlDownloadPublicationReceipt {
        // Save the host identity even if the user stops the task during the create request.
        val bound = withContext(NonCancellable) {
            val identity = client.createDownloadStage(request(receipt)).getOrThrow()
            receipt.copy(fileIdentity = identity).also { created ->
                if (!execution.rememberStaging(created)) {
                    client.discardDownloadStage(request(created)).getOrThrow()
                    error("Download stage ownership could not be recorded")
                }
            }
        }
        if (receipt.size == 0L) return bound
        FileSystem.SYSTEM.source(source).buffer().use { reader ->
            val chunks = flow {
                var sent = 0L
                while (sent < receipt.size) {
                    val chunk = reader.readByteArray(minOf(64 * 1024L, receipt.size - sent))
                    emit(chunk)
                    sent += chunk.size
                    execution.reportProgress(sent, receipt.size)
                }
            }
            check(client.writeStream(child(receipt.temporaryName), receipt.size, 0L, chunks).getOrThrow())
        }
        return bound
    }

    override suspend fun matches(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean =
        !file.isDirectory && !file.isSymbolicLink && file.size == receipt.size &&
            inspect(receipt, acknowledged = false) == UrlDownloadAction.PublicationAbsent

    override suspend fun inspect(receipt: UrlDownloadPublicationReceipt, acknowledged: Boolean): UrlDownloadAction =
        when (client.verifyDownloadPublication(request(receipt)).getOrThrow()) {
            DeviceDownloadPublicationState.Published -> UrlDownloadAction.PublicationConfirmed
            DeviceDownloadPublicationState.Staged -> UrlDownloadAction.PublicationAbsent
            DeviceDownloadPublicationState.Uncertain -> UrlDownloadAction.PublicationUncertain
        }

    override suspend fun publish(file: FileSimpleInfo, receipt: UrlDownloadPublicationReceipt): Boolean =
        client.publishDownload(request(receipt)).getOrThrow()

    override suspend fun discard(receipt: UrlDownloadPublicationReceipt): Boolean =
        client.discardDownloadStage(request(receipt)).getOrThrow()

    private fun request(receipt: UrlDownloadPublicationReceipt) = DeviceDownloadPublication(
        directory, receipt.temporaryName, receipt.finalName, receipt.size, receipt.sha256, receipt.fileIdentity,
    )

    private fun child(name: String): String = directory.trimEnd('/', '\\') + device.pathSeparator + name
}
