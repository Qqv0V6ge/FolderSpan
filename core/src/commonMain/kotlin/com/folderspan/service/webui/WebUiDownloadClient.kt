package com.folderspan.service.webui

import com.folderspan.service.network.NetworkConnectionConfig
import com.folderspan.service.network.StorageReference
import korlibs.crypto.sha256
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.EncodeDefault
import com.folderspan.ui.state.file.DownloadConflictMode
import com.folderspan.ui.state.file.McpDownloadLease
import com.folderspan.service.http.clipboard.DownloadConnectionResult
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class WebUiDownloadEndpoint(
    val kind: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val id: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val directoryId: String? = null,
)

@Serializable
internal data class WebUiDownloadTarget(
    val endpoint: WebUiDownloadEndpoint,
    val directory: String,
    @SerialName("file_name") val fileName: String,
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal class WebUiDownloadSource(
    val url: String,
    val cookie: String = "",
    val authorization: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val connections: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val headers: Map<String, String> = emptyMap(),
) {
    override fun toString() = "WebUiDownloadSource(<redacted>)"
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class WebUiDownloadAdmission(
    val requestId: String,
    val target: WebUiDownloadTarget,
    val source: WebUiDownloadSource,
    val startImmediately: Boolean,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val destinationHandle: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val destinationContent: WebUiDownloadContent? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val conflictMode: DownloadConflictMode? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val mcpLease: McpDownloadLease? = null,
)

@Serializable
internal data class WebUiDownloadContent(
    val handle: String,
    val config: NetworkConnectionConfig,
    val directoryReference: StorageReference?,
)

@Serializable
internal data class WebUiDownloadProgress(val state: String)

@Serializable
internal data class WebUiDownloadStatus(
    val id: String,
    val target: WebUiDownloadTarget,
    val progress: WebUiDownloadProgress,
    val destinationIssue: String? = null,
    val confirmedBytes: Long? = null,
    val totalBytes: Long? = null,
    val confirmedSegments: Int = 0,
    val mcpLeaseId: String? = null,
    val mcpLease: McpDownloadLease? = null,
)

@Serializable
internal data class DownloadLeaseUpdate(val leaseId: String, val owner: String, val generation: Long, val expiresAt: Long)

internal fun WebUiDownloadStatus.acknowledges(input: WebUiDownloadAdmission): Boolean {
    val expected = input.mcpLease ?: return mcpLeaseId == null && mcpLease == null
    val accepted = mcpLease ?: return false
    // An idempotent POST returns the original deadline. Only the lease endpoint may renew it.
    return accepted.expiresAt > 0 && mcpLeaseId == expected.leaseId &&
        accepted == expected.copy(expiresAt = accepted.expiresAt) &&
        target.endpoint == input.target.endpoint && target.directory == input.target.directory
}

@Serializable
internal data class WebUiDownloadPage(val tasks: List<WebUiDownloadStatus>, val nextAfter: String? = null)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class WebUiDownloadDestinationRequest(
    val keepBoth: Boolean,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val destinationHandle: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val destinationContent: WebUiDownloadContent? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val overwrite: Boolean = false,
)

@Serializable
private data class WebUiDownloadProbe(val status: Int, val size: Long? = null)

internal enum class WebUiDownloadAction(val path: String) {
    Start("start"),
    Resume("resume"),
    Pause("pause"),
    Cancel("cancel"),
    Restart("restart"),
    KeepBoth("destination"),
    Overwrite("destination"),
}

internal class WebUiDownloadClient private constructor(
    private val target: WebUiRuntimeAddress,
    internal val connection: WebUiManagementConnection,
    val destinations: List<String>,
    val hostLabel: String,
    val supportsRequestOptions: Boolean,
    val maximumConnections: Int,
    val supportsConflictModes: Boolean,
    val supportsSourceProbe: Boolean,
    val supportsCloudDestinations: Boolean,
    val supportsMcpLeases: Boolean,
) {
    val canSubmitSource: Boolean get() = target.protectsDeviceCredentials

    fun requireCurrent() {
        check(WebUiAttachment.target === target && WebUiPlatformClient.connection === connection &&
            WebUiAttachment.hasSession && !connection.closed.isCompleted) { "Runtime download session changed" }
    }

    fun supportsNetworkDestination(protocol: String): Boolean =
        "network" in destinations && (protocol == "WebDav" ||
            supportsCloudDestinations && protocol in setOf("GoogleDrive", "Dropbox"))

    suspend fun openNetworkDestination(config: NetworkConnectionConfig): String = networkMutex.withLock {
        requireCurrent()
        check(canSubmitSource) { "Download destinations require a protected Runtime connection" }
        require(supportsNetworkDestination(config.protocol) && config.extras.contentEncryption == null)
        if (networkSession !== connection) {
            networkHandles.clear()
            networkSession = connection
        }
        val key = WebUiPlatformClient.json.encodeToString(NetworkConnectionConfig.serializer(), config)
            .encodeToByteArray().sha256().hexLower
        networkHandles[key]?.let { return@withLock it }
        WebUiPlatformClient.post<WebUiNetworkOpen, WebUiHandle>(
            "/networks", WebUiNetworkOpen("url-download-network", config),
        ).id.also {
            requireCurrent()
            networkHandles[key] = it
        }
    }

    suspend fun list(): List<WebUiDownloadStatus> = buildList {
        var after = ""
        do {
            requireCurrent()
            val path = if (after.isEmpty()) ROOT else "$ROOT?after=$after"
            val page = WebUiPlatformClient.get<WebUiDownloadPage>(path)
            requireCurrent()
            val cursor = page.nextAfter
            check(page.tasks.size <= 32 && page.tasks.zipWithNext().all { (left, right) -> left.id < right.id } &&
                page.tasks.all { isDownloadId(it.id) && it.id > after } &&
                (cursor == null || cursor == page.tasks.lastOrNull()?.id)) { "Invalid Runtime download page" }
            addAll(page.tasks)
            after = cursor.orEmpty()
        } while (after.isNotEmpty())
    }

    suspend fun get(id: String): WebUiDownloadStatus {
        requireCurrent()
        return WebUiPlatformClient.get<WebUiDownloadStatus>(path(id)).also {
            requireCurrent()
            check(it.id == id && it.mcpLeaseId == it.mcpLease?.leaseId)
        }
    }

    suspend fun testConnection(source: WebUiDownloadSource): DownloadConnectionResult {
        requireCurrent()
        check(canSubmitSource && supportsSourceProbe)
        val response = WebUiPlatformClient.post<WebUiDownloadSource, WebUiDownloadProbe>("$ROOT/probe", source)
        requireCurrent()
        return DownloadConnectionResult(response.status, response.size)
    }

    suspend fun submit(input: WebUiDownloadAdmission): WebUiDownloadStatus {
        requireCurrent()
        check(canSubmitSource) { "Download links require a protected Runtime connection" }
        check(input.mcpLease == null || supportsMcpLeases)
        return WebUiPlatformClient.post<WebUiDownloadAdmission, WebUiDownloadStatus>(ROOT, input).also {
            requireCurrent()
            check(isDownloadId(it.id) && it.acknowledges(input))
        }
    }

    suspend fun refreshLease(id: String, lease: McpDownloadLease): Boolean {
        requireCurrent()
        check(supportsMcpLeases && canSubmitSource)
        val status = WebUiPlatformClient.post<DownloadLeaseUpdate, WebUiDownloadStatus>(
            path(id) + "/lease", DownloadLeaseUpdate(lease.leaseId, lease.owner, lease.generation, lease.expiresAt),
        )
        requireCurrent()
        return status.id == id && status.mcpLeaseId == lease.leaseId && status.mcpLease == lease
    }

    suspend fun updateSource(id: String, source: WebUiDownloadSource): WebUiDownloadStatus {
        requireCurrent()
        check(canSubmitSource) { "Download links require a protected Runtime connection" }
        return WebUiPlatformClient.post<WebUiDownloadSource, WebUiDownloadStatus>(path(id) + "/source", source)
            .also { requireCurrent(); check(it.id == id) }
    }

    suspend fun control(
        id: String,
        action: WebUiDownloadAction,
        destinationHandle: String? = null,
        destinationContent: WebUiDownloadContent? = null,
    ): WebUiDownloadStatus {
        requireCurrent()
        val path = path(id) + "/" + action.path
        val keepBoth = action == WebUiDownloadAction.KeepBoth
        val overwrite = action == WebUiDownloadAction.Overwrite
        val status = if (keepBoth || overwrite || destinationHandle != null || destinationContent != null) {
            WebUiPlatformClient.post<WebUiDownloadDestinationRequest, WebUiDownloadStatus>(
                path, WebUiDownloadDestinationRequest(keepBoth, destinationHandle, destinationContent, overwrite),
            )
        } else {
            val response = WebUiPlatformClient.exchange("POST", WEB_UI_PLATFORM_PATH + path)
            WebUiPlatformClient.json.decodeFromString<WebUiDownloadStatus>(response.body.decodeToString())
        }
        requireCurrent()
        check(status.id == id)
        return status
    }

    companion object {
        private val networkMutex = Mutex()
        private var networkSession: WebUiManagementConnection? = null
        private val networkHandles = mutableMapOf<String, String>()
        private const val ROOT = "/downloads"
        private fun isDownloadId(id: String): Boolean = id.length == 32 && id.all { it in 'a'..'f' || it in '0'..'9' }

        private fun path(id: String): String {
            require(isDownloadId(id))
            return "$ROOT/$id"
        }

        fun current(): WebUiDownloadClient? {
            val host = WebUiAttachment.hostInfo ?: return null
            val capability = host.downloadManager?.takeIf { it.version == 1 } ?: return null
            val target = WebUiAttachment.target ?: return null
            val connection = WebUiPlatformClient.connection ?: return null
            if (!WebUiAttachment.hasSession || connection.closed.isCompleted) return null
            val label = listOf(host.deviceName, target.origin).filter { it.isNotBlank() }.joinToString(" · ")
            return WebUiDownloadClient(
                target, connection, capability.destinations, label, capability.requestOptions,
                capability.maxConnections, capability.conflictModes, capability.sourceProbe,
                capability.cloudDestinations, capability.mcpLeaseVersion == 1,
            )
        }
    }
}
