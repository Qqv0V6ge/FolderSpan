package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.http.clipboard.sanitizeClipboardDownloadFileName
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class DownloadConflictMode {
    @SerialName("keep_both") KeepBoth,
    @SerialName("ask") Ask,
    @SerialName("overwrite") Overwrite,
}

@Serializable
internal data class UrlDownloadDestination(
    val runtimeId: String,
    val directory: TaskRuntimeEndpointRef,
    val fileName: String,
    val pathNamespace: String? = null,
    val destinationLabel: String = "",
    val conflictMode: DownloadConflictMode = DownloadConflictMode.KeepBoth,
) {
    init {
        require(runtimeId.isNotBlank())
        require(directory.path.isNotBlank())
        require(directory.protocol != FileProtocol.Share)
        require(directory.protocol == FileProtocol.Local || directory.protocolId.isNotBlank())
        require(sanitizeClipboardDownloadFileName(fileName) == fileName)
    }

    fun matchesDirectory(candidate: CopyFileSnapshot): Boolean {
        val endpoint = candidate.endpoint
        if (!candidate.isDirectory || !matchesEndpoint(endpoint)) return false
        val expectedId = directory.storageReference?.id?.takeIf(String::isNotBlank)
        return if (expectedId != null) {
            expectedId == candidate.location.storageReference?.id
        } else {
            endpoint.pathKey(directory.path) == candidate.pathKey
        }
    }

    fun matchesEndpoint(candidate: CopyEndpointIdentity): Boolean =
        directory.protocol == candidate.endpoint.protocol &&
            directory.protocolId == candidate.endpoint.sourceId &&
            (pathNamespace == candidate.pathNamespace ||
                pathNamespace == null && directory.protocol != FileProtocol.Network)

    companion object {
        fun capture(
            runtimeId: String,
            target: CopyDestination,
            fileName: String,
            conflictMode: DownloadConflictMode = DownloadConflictMode.KeepBoth,
        ): UrlDownloadDestination {
            require(target.unavailableReason == null && target.directory.isDirectory)
            return UrlDownloadDestination(
                runtimeId, target.directory.location, fileName, target.directory.endpoint.pathNamespace,
                destinationLabel = target.connectionName.filterNot { it.isISOControl() }.take(140),
                conflictMode = conflictMode,
            )
        }
    }
}

@Serializable
enum class UrlDownloadPhase {
    Download,
    Delivery,
}

@Serializable
enum class UrlDownloadStatus {
    WaitingToStart,
    Queued,
    Running,
    Paused,
    NeedsSource,
    NeedsNetwork,
    NeedsRestart,
    NeedsDestination,
    Publishing,
    NeedsVerification,
    Failed,
    Completed,
    Cancelled,
}

internal enum class UrlDownloadAction {
    Start,
    Dispatch,
    Pause,
    Resume,
    WaitForSource,
    WaitForNetwork,
    RequireRestart,
    ConfirmRestart,
    WaitForDestination,
    WaitForNameConflict,
    SourceVerified,
    BeginPublication,
    PublicationUncertain,
    PublicationConfirmed,
    PublicationAbsent,
    PublicationConflict,
    Fail,
    Cancel,
}

@Serializable
internal data class UrlDownloadPublicationReceipt(
    val finalName: String,
    val temporaryName: String,
    val fileIdentity: String?,
    val size: Long,
    val sha256: String,
    val replacedIdentity: String? = null,
) {
    init {
        require(sanitizeClipboardDownloadFileName(finalName) == finalName)
        require(temporaryName.startsWith(".folderspan-download-"))
        require(sanitizeClipboardDownloadFileName(temporaryName.drop(1)) == temporaryName.drop(1))
        require(temporaryName != finalName && size >= 0)
        require(sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' })
    }
}

@Serializable
internal data class UrlDownloadRecord(
    val id: Long,
    val destination: UrlDownloadDestination,
    val status: UrlDownloadStatus,
    val phase: UrlDownloadPhase = UrlDownloadPhase.Download,
    val version: Int = 1,
    val sourceRevision: String? = null,
    val publication: UrlDownloadPublicationReceipt? = null,
    val stagingDiscarded: Boolean = false,
    val nameConflict: Boolean = false,
) {
    init {
        require(version == 1) { "Unsupported URL download record version" }
        require(id > 0)
        when (status) {
            UrlDownloadStatus.WaitingToStart, UrlDownloadStatus.NeedsSource, UrlDownloadStatus.NeedsNetwork,
            UrlDownloadStatus.NeedsRestart ->
                require(phase == UrlDownloadPhase.Download)
            UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.Publishing,
            UrlDownloadStatus.NeedsVerification, UrlDownloadStatus.Completed ->
                require(phase == UrlDownloadPhase.Delivery)
            else -> Unit
        }
    }

    fun transition(action: UrlDownloadAction): UrlDownloadRecord? {
        val nextStatus = when (action) {
            UrlDownloadAction.Start -> when (status) {
                UrlDownloadStatus.WaitingToStart -> UrlDownloadStatus.Queued
                else -> return null
            }
            UrlDownloadAction.Dispatch -> when (status) {
                UrlDownloadStatus.Queued -> UrlDownloadStatus.Running
                else -> return null
            }
            UrlDownloadAction.Pause -> when (status) {
                UrlDownloadStatus.Queued, UrlDownloadStatus.Running -> UrlDownloadStatus.Paused
                else -> return null
            }
            UrlDownloadAction.Resume -> {
                if (nameConflict) return null
                when (status) {
                    UrlDownloadStatus.Paused, UrlDownloadStatus.NeedsSource, UrlDownloadStatus.NeedsNetwork,
                    UrlDownloadStatus.NeedsDestination, UrlDownloadStatus.Failed -> UrlDownloadStatus.Queued
                    else -> return null
                }
            }
            UrlDownloadAction.WaitForSource ->
                if (phase == UrlDownloadPhase.Download &&
                    (status == UrlDownloadStatus.Queued || status == UrlDownloadStatus.Running)
                ) UrlDownloadStatus.NeedsSource else return null
            UrlDownloadAction.WaitForNetwork ->
                if (isRunning(UrlDownloadPhase.Download)) UrlDownloadStatus.NeedsNetwork else return null
            UrlDownloadAction.RequireRestart ->
                if (isRunning(UrlDownloadPhase.Download)) UrlDownloadStatus.NeedsRestart else return null
            UrlDownloadAction.ConfirmRestart ->
                if (status == UrlDownloadStatus.NeedsRestart) UrlDownloadStatus.Queued else return null
            UrlDownloadAction.WaitForDestination, UrlDownloadAction.WaitForNameConflict ->
                if (isRunning(UrlDownloadPhase.Delivery)) UrlDownloadStatus.NeedsDestination else return null
            UrlDownloadAction.SourceVerified -> {
                if (!isRunning(UrlDownloadPhase.Download)) return null
                return copy(phase = UrlDownloadPhase.Delivery, status = UrlDownloadStatus.Queued)
            }
            UrlDownloadAction.BeginPublication ->
                if (isRunning(UrlDownloadPhase.Delivery)) UrlDownloadStatus.Publishing else return null
            UrlDownloadAction.PublicationUncertain ->
                if (status == UrlDownloadStatus.Publishing) UrlDownloadStatus.NeedsVerification else return null
            UrlDownloadAction.PublicationConfirmed -> when (status) {
                UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification -> UrlDownloadStatus.Completed
                else -> return null
            }
            UrlDownloadAction.PublicationAbsent -> when (status) {
                UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification -> UrlDownloadStatus.Queued
                else -> return null
            }
            UrlDownloadAction.PublicationConflict -> when (status) {
                UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification -> UrlDownloadStatus.NeedsDestination
                else -> return null
            }
            UrlDownloadAction.Fail ->
                if (status == UrlDownloadStatus.Running) UrlDownloadStatus.Failed else return null
            UrlDownloadAction.Cancel -> when (status) {
                UrlDownloadStatus.Publishing, UrlDownloadStatus.NeedsVerification,
                UrlDownloadStatus.Completed, UrlDownloadStatus.Cancelled -> return null
                else -> UrlDownloadStatus.Cancelled
            }
        }
        return copy(
            status = nextStatus,
            nameConflict = action == UrlDownloadAction.WaitForNameConflict ||
                action == UrlDownloadAction.PublicationConflict,
            publication = when (action) {
                UrlDownloadAction.PublicationConflict -> null
                else -> publication
            },
        )
    }

    fun afterRestart(): UrlDownloadRecord = when (status) {
        UrlDownloadStatus.Queued, UrlDownloadStatus.Running -> copy(status = UrlDownloadStatus.Paused)
        UrlDownloadStatus.Publishing -> copy(status = UrlDownloadStatus.NeedsVerification)
        else -> this
    }

    private fun isRunning(phase: UrlDownloadPhase): Boolean =
        this.phase == phase && status == UrlDownloadStatus.Running
}
