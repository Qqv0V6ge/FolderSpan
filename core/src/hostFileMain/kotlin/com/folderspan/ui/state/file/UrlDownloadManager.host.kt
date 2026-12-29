package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.http.clipboard.ClipboardBackgroundRangeFiles
import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.utils.PrivateFileStorage
import com.folderspan.service.mcp.auth.McpTokenRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import strings.AppStrings

internal actual fun createPlatformUrlDownloadManager(fileState: FileState): UrlDownloadManager? {
    val directory = PrivateFileStorage.getAppPath().toPath() / "url-downloads"
    val store = UrlDownloadRecordStore(FileSystem.SYSTEM, directory)
    val delivery = NativeUrlDownloadDelivery(fileState)
    val engine = ClipboardUrlDownloadEngine()
    val tokens by lazy { fileState.getKoin().get<McpTokenRepository>() }
    val queue = UrlDownloadQueue(store, fileState.taskState, dispatcher = Dispatchers.IO,
        discardStaging = delivery::discard,
        checkAccess = { record, name -> if (record.mcpLease != null) tokens.checkDownload(record, name) },
    ) { execution ->
        suspend fun run() = when (execution.record.phase) {
            UrlDownloadPhase.Download -> execution.fetchSource(engine,
                if (execution.record.mcpLease == null) platformBackgroundRangeFiles(execution) else null)
            UrlDownloadPhase.Delivery -> delivery.deliver(execution)
        }
        if (execution.record.mcpLease == null) run() else coroutineScope {
            val guard = launch {
                while (true) {
                    val revision = tokens.policyRevision.value
                    tokens.checkDownload(execution.record, execution.record.destination.fileName)
                    withTimeoutOrNull(1000) { tokens.policyRevision.first { it != revision } }
                }
            }
            try { run() } finally { guard.cancel() }
        }
    }
    return withPlatformDownloadExecution(NativeUrlDownloadManager(fileState, queue, delivery), queue)
}

internal expect fun withPlatformDownloadExecution(manager: UrlDownloadManager, queue: UrlDownloadQueue): UrlDownloadManager
internal expect fun platformBackgroundRangeFiles(execution: UrlDownloadExecution): ClipboardBackgroundRangeFiles?

internal class NativeUrlDownloadDelivery(private val fileState: FileState) : UrlDownloadDelivery {
    private val remote = UrlDownloadRemotePublication(fileState)

    override fun supports(desk: DiskBase): Boolean =
        desk is Local || desk is Device || desk is Network && desk.supportsUrlDownloadPublication()

    suspend fun discard(record: UrlDownloadRecord): Boolean {
        if (record.destination.directory.protocol != FileProtocol.Local) return remote.discard(record)
        val receipt = record.publication ?: return true
        return withVerifiedDownloadTarget(fileState, record.destination) { _, verified ->
            val directory = verified.directory.location.path.toPath()
            receipt.localPublication(directory).discardTemporaryFile()
            true
        }
    }

    override suspend fun deliver(execution: UrlDownloadExecution): UrlDownloadAction {
        val target = execution.record.destination
        if (target.directory.protocol != FileProtocol.Local) return remote.deliver(execution)
        val (path, artifact) = checkNotNull(execution.rangeStore.artifact())
        var stage: UrlDownloadLocalPublication? = null
        var publicationStarted = false
        try {
            val prepared = withVerifiedDownloadTarget(fileState, target) { desk, verified ->
                check(supports(desk))
                val directory = verified.directory.location.path.toPath()
                // Android shared storage can report the directory modification time as its creation time.
                val directoryIdentity = checkNotNull(StorageContentFileProtection.directoryIdentity(directory, includeCreationTime = false))
                val requestedFile = directory / target.fileName
                val occupied = FileSystem.SYSTEM.metadataOrNull(requestedFile) != null
                val replacedIdentity = if (occupied && target.conflictMode == DownloadConflictMode.Overwrite) {
                    StorageContentFileProtection.fileIdentity(requestedFile)
                } else null
                if (occupied && target.conflictMode != DownloadConflictMode.KeepBoth && replacedIdentity == null) {
                    return@withVerifiedDownloadTarget null
                }
                val name = if (target.conflictMode == DownloadConflictMode.KeepBoth) {
                    availableDownloadName(target.fileName) { FileSystem.SYSTEM.metadataOrNull(directory / it) != null }
                } else target.fileName
                execution.record.publication?.takeIf { it.fileIdentity != null }
                    ?.localPublication(directory)?.discardTemporaryFile()
                UrlDownloadLocalPublication.prepare(
                    path, artifact.size, artifact.sha256.decodeHex(), directory, name,
                    onStaged = { check(execution.rememberStaging(it.receipt(replacedIdentity))) },
                    onProgress = { execution.reportProgress(it, artifact.size) },
                ).also { stage = it }
                directoryIdentity to replacedIdentity
            } ?: return UrlDownloadAction.WaitForNameConflict
            val (directoryIdentity, replacedIdentity) = prepared
            val publication = checkNotNull(stage)
            return withVerifiedDownloadTarget(fileState, target) { desk, verified ->
                val directory = verified.directory.location.path.toPath()
                check(supports(desk) && directory == publication.destination.parent &&
                    StorageContentFileProtection.directoryIdentity(directory, includeCreationTime = false) == directoryIdentity)
                if (!execution.beginPublication(publication.receipt(replacedIdentity))) {
                    return@withVerifiedDownloadTarget UrlDownloadAction.Fail
                }
                publicationStarted = true
                if (!publication.publish(replacedIdentity)) {
                    publication.discardTemporaryFile()
                    UrlDownloadAction.PublicationConflict
                } else if (publication.hasCommitted()) {
                    runCatching { publication.discardTemporaryFile() }
                    UrlDownloadAction.PublicationConfirmed
                } else {
                    UrlDownloadAction.PublicationUncertain
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return if (publicationStarted) UrlDownloadAction.PublicationUncertain else UrlDownloadAction.WaitForDestination
        } finally {
            if (!publicationStarted) withContext(NonCancellable) {
                runCatching { stage?.discardTemporaryFile() }
            }
        }
    }

    override suspend fun verify(record: UrlDownloadRecord): UrlDownloadAction {
        if (record.destination.directory.protocol != FileProtocol.Local) return remote.verify(record)
        return withVerifiedDownloadTarget(fileState, record.destination) { desk, verified ->
            check(supports(desk))
            val receipt = record.publication ?: return@withVerifiedDownloadTarget UrlDownloadAction.PublicationUncertain
            val directory = verified.directory.location.path.toPath()
            val prepared = receipt.localPublication(directory)
            when {
                prepared.hasCommitted() -> {
                    runCatching { prepared.discardTemporaryFile() }
                    UrlDownloadAction.PublicationConfirmed
                }
                FileSystem.SYSTEM.metadataOrNull(prepared.destination) == null ||
                    receipt.replacedIdentity != null &&
                    StorageContentFileProtection.fileIdentity(prepared.destination) == receipt.replacedIdentity -> {
                    prepared.discardTemporaryFile()
                    UrlDownloadAction.PublicationAbsent
                }
                else -> UrlDownloadAction.PublicationUncertain
            }
        }
    }
}

private fun UrlDownloadPublicationReceipt.localPublication(directory: Path) = UrlDownloadLocalPublication(
    directory / temporaryName, directory / finalName, checkNotNull(fileIdentity), size, sha256.decodeHex(),
)

private fun UrlDownloadLocalPublication.receipt(replacedIdentity: String?) =
    UrlDownloadPublicationReceipt(destination.name, temporaryFile.name, fileIdentity, bytes, sha256.hex(), replacedIdentity)

internal fun availableDownloadName(fileName: String, exists: (String) -> Boolean): String {
    if (!exists(fileName)) return fileName
    val extension = fileName.substringAfterLast('.', "").takeIf { '.' in fileName && it.length <= 30 }
        ?.let { ".$it" }.orEmpty()
    val stem = fileName.removeSuffix(extension)
    repeat(999) { index ->
        val suffix = " (" + (index + 1) + ")" + extension
        val name = stem.take(180 - suffix.length) + suffix
        if (!exists(name)) return name
    }
    error(AppStrings.ui_target_unavailable)
}
