package com.folderspan.ui.state.file

import androidx.compose.runtime.snapshots.Snapshot
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.createSettings
import com.folderspan.utils.DataEncryptionKey
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.*
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkEntry
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.main.network.SftpDriveExtras
import org.apache.sshd.common.config.keys.PublicKeyEntry
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import java.security.KeyPairGenerator
import com.folderspan.data.main.share.DeviceBackedShareSession
import com.folderspan.data.main.share.Share
import com.folderspan.service.data.*
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiRuntimeAddress
import com.folderspan.service.file.DeviceDownloadPublication
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLPath
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okio.FileSystem
import okio.Path.Companion.toPath
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.network.*
import com.folderspan.service.path.DevicePathClient
import com.folderspan.testing.grantTestAdministratorAccess
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceSharePathGrant
import com.folderspan.ui.state.device.DeviceSharePathScope
import com.folderspan.ui.state.main.*
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.*

class CopyDestinationMixedJvmTest {
    private class Provider : StorageProvider by UnsupportedNetworkClient("fixture") {
        override val capabilities = StorageCapabilities.ReadWrite
        var failUploads = false
        var beforeRead: suspend () -> Unit = {}
        val contents = ConcurrentHashMap<String, ByteArray>()
        override suspend fun effectiveCapabilities() = Result.success(capabilities)
        override suspend fun list(path: String, requestId: String?, batchId: String?) = Result.success(contents.filterKeys { it.substringBeforeLast('/', "/") == path }.map { (path, bytes) ->
            NetworkFileEntry(path.substringAfterLast('/'), path, false, bytes.size.toLong(), updatedDate = 1, isSymbolicLinkKnown = true)
        })
        override suspend fun list(path: StoragePath, requestId: String?, batchId: String?) = list(path.path, requestId, batchId)
        override suspend fun stat(path: StoragePath): Result<NetworkFileEntry> = when {
            path.path == "/" || path.path == "/backup" -> Result.success(NetworkFileEntry(path.path, path.path, true, isSymbolicLinkKnown = true))
            contents.containsKey(path.path) -> Result.success(NetworkFileEntry(path.path.substringAfterLast('/'), path.path, false, contents.getValue(path.path).size.toLong(), updatedDate = 1, isSymbolicLinkKnown = true))
            else -> Result.failure(StorageEntryNotFoundException())
        }
        override suspend fun createFolder(path: String) = Result.success(true)
        override suspend fun createFolder(path: StoragePath) = createFolder(path.path)
        override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> { contents.remove(path); return Result.success(true) }
        override suspend fun delete(path: StoragePath, isDirectory: Boolean) = delete(path.path, isDirectory)
        override suspend fun upload(localPath: String, remotePath: String, size: Long, onProgress: (Long, Long) -> Unit): Result<Boolean> {
            if (failUploads) return Result.failure(IllegalStateException("injected write failure"))
            beforeRead()
            contents[remotePath] = Files.readAllBytes(Path.of(localPath))
            onProgress(size, size)
            return Result.success(true)
        }
        override suspend fun upload(localPath: String, remotePath: StoragePath, size: Long, onProgress: (Long, Long) -> Unit) = upload(localPath, remotePath.path, size, onProgress)
        override suspend fun uploadFromSource(remotePath: String, size: Long, onProgress: (Long, Long) -> Unit, readChunk: suspend () -> ByteArray?): Result<Boolean> {
            if (failUploads) return Result.failure(IllegalStateException("injected write failure"))
            beforeRead()
            val output = java.io.ByteArrayOutputStream()
            while (true) output.write(readChunk() ?: break)
            contents[remotePath] = output.toByteArray(); onProgress(size, size)
            return Result.success(true)
        }
        override suspend fun uploadFromSource(remotePath: StoragePath, size: Long, onProgress: (Long, Long) -> Unit, readChunk: suspend () -> ByteArray?) = uploadFromSource(remotePath.path, size, onProgress, readChunk)
    }

    private class Client(private val service: DeviceFileService, private val token: String, private val supportsWriteCheck: Boolean = true,
        private val dropPublicationAck: Boolean = false, private val beforeWrite: () -> Unit = {}) : DeviceFileClient {
        override suspend fun supportsDownloadPublication() = service.supportsDownloadPublication()
        override suspend fun createDownloadStage(request: DeviceDownloadPublication) = service.createDownloadStage(token, request)
        override suspend fun verifyDownloadPublication(request: DeviceDownloadPublication) = service.verifyDownloadPublication(token, request)
        override suspend fun discardDownloadStage(request: DeviceDownloadPublication) = service.discardDownloadStage(token, request)
        override suspend fun publishDownload(request: DeviceDownloadPublication): Result<Boolean> {
            val result = service.publishDownload(token, request)
            return if (dropPublicationAck && result.getOrNull() == true) {
                Result.failure(java.io.IOException("commit acknowledgement lost"))
            } else result
        }
        override suspend fun checkDirectoryWriteAccess(path: String): Result<Boolean> = if (supportsWriteCheck) service.checkDirectoryWriteAccess(token, path)
            else Result.failure(UnsupportedOperationException("legacy endpoint"))
        override suspend fun renames(renameInfos: List<RenameInfo>) = service.renames(token, RenameRequest(renameInfos))
        override suspend fun createFolders(paths: List<String>) = service.createFolders(token, CreateFolderRequest(paths))
        override suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> { beforeWrite(); return service.createFiles(token, CreateFileRequest(paths)) }
        override suspend fun deletes(paths: List<String>) = service.deletes(token, DeleteRequest(paths))
        override suspend fun writeBytes(fileSize: Long, blockIndex: Long, blockLength: Long, path: String, byteArray: ByteArray, startOffset: Long): Result<Boolean> {
            beforeWrite()
            return service.writeBytes(token, WriteBytesRequest(fileSize, blockIndex, blockLength, path, byteArray, blockStartOffset = startOffset))
        }
        override suspend fun readBytes(path: String, startOffset: Long, endOffset: Long) = service.readBytes(token, ReadBytesRequest(path, startOffset, endOffset))
        override suspend fun getFileByPath(path: String) = service.getFileByPath(token, GetFileByPathRequest(path))
        override suspend fun getFileByPathAndName(path: String, name: String) = getFileByPath("$path/$name")
        override suspend fun getFileInfoByPath(path: String): Result<FileInfo> = unused()
        override suspend fun getFileInfoByPathAndName(path: String, name: String): Result<FileInfo> = unused()
        override suspend fun readFileLines(path: String): Result<List<String>> = unused()
        override suspend fun appendToFile(path: String, content: String): Result<Boolean> = unused()
        override suspend fun copyPath(srcPath: String, destPath: String, onProgress: (suspend (CopyPathProgress) -> Unit)?, requestId: String?): Result<Boolean> = unused()
        override suspend fun controlCopy(requestId: String, action: CopyPathControlAction): Result<Boolean> = unused()
        private fun <T> unused(): Result<T> = Result.failure(UnsupportedOperationException("unused fixture operation"))
    }

    private class Paths(private val root: Path) : DevicePathClient {
        override suspend fun getRootPaths(requestId: String?, batchId: String?) = Result.success(listOf(PathInfo(root.toString(), 0, 0)))
        override suspend fun listPath(request: ListRequest, requestId: String?, batchId: String?) =
            PathUtils.getFileAndFolder(FileAccessPermission.Allowed, request.path).map { files ->
                files.map { it.copy(protocol = FileProtocol.Device, protocolId = "device") }
            }
        override fun traversePath(path: String, requestId: String?, batchId: String?) = flowOf(Result.success(emptyList<FileSimpleInfo>()))
        override suspend fun exists(path: String) = Result.success(Files.exists(Path.of(path)))
        override suspend fun createDirectory(path: String) = runCatching { Files.createDirectories(Path.of(path)); true }
        override suspend fun deleteDirectory(path: String) = runCatching { Files.deleteIfExists(Path.of(path)) }
    }

    private class Fixture(val state: FileState, val tasks: TaskState, val root: Path, val provider: Provider, val certificate: DeviceCertificateState, val writeAttempts: java.util.concurrent.atomic.AtomicInteger) {
        suspend fun request(includeShare: Boolean = false): CopyDestinationRequest {
            val files = mutableListOf(FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow())
            if (includeShare) files += FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("shared/from-share.txt").toString()).getOrThrow().copy(protocol = FileProtocol.Share, protocolId = "share")
            return state.createCopyDestinationRequest(files).also { request ->
                for ((protocol, path) in listOf(FileProtocol.Local to root.resolve("local").toString(), FileProtocol.Device to root.resolve("device").toString(), FileProtocol.Network to "/backup")) {
                    val endpoint = request.discovery.loads.value.single { it.endpoint.endpoint.protocol == protocol }.endpoint
                    val selected = FileSimpleInfo.pathFileSimpleInfo(path).copy(protocol = protocol, protocolId = endpoint.endpoint.sourceId)
                    assertEquals(CopyDestinationSelectionResult.Added, request.state.select(request.resolveDirectory(endpoint, selected)))
                }
            }
        }
        suspend fun submitReplacing(request: CopyDestinationRequest): CopyBatchAdmissionResult = coroutineScope {
            val submission = async { request.submit() }
            withTimeout(20_000) { while (!request.operationState.isWarningOperationDialog.value) delay(10) }
            request.operationState.files.indices.forEach { i ->
                request.operationState.files[i] = request.operationState.files[i].copy(type = FileOperationType.Replace)
            }
            request.operationState.updateWarningOperationDialog(false)
            submission.await()
        }
        suspend fun await(result: CopyBatchAdmissionResult) {
            withTimeout(30_000) { while (result.accepted.flatMap { it.taskKeys }.any { tasks.getTask(it)?.status in listOf(StatusEnum.LOADING, StatusEnum.PAUSE) }) delay(20) }
        }
    }

    @Test fun localFilesCopyWithoutConsentAndSavedRemoteTargetsAreNotProbed() = runBlocking {
        fixture(softwareConsent = false) {
            com.folderspan.utils.SettingsUtils.dismissSoftwareConsentRequest()
            val source = FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow()
            val request = state.createCopyDestinationRequest(listOf(source))
            try {
                assertEquals(listOf(FileProtocol.Local), request.discovery.loads.value.map { it.endpoint.endpoint.protocol })
                val target = root.resolve("local/copied.txt")
                val task = Task(taskType = TaskType.Copy, key = 87654, status = StatusEnum.LOADING)
                tasks.addOrUpdate(task)
                assertTrue(state.copyTo(task, source, FileSimpleInfo.pathFileSimpleInfo(target.toString())).getOrThrow())
                assertEquals("local content", Files.readString(target))
                assertFalse(com.folderspan.utils.SettingsUtils.softwareConsentRequested.value)
                val denied = state.copyTo(Task(taskType = TaskType.Copy, status = StatusEnum.LOADING), source,
                    FileSimpleInfo.pathFileSimpleInfo("/backup/denied.txt").copy(protocol = FileProtocol.Network, protocolId = "network"))
                assertTrue(denied.isFailure)
                assertTrue(provider.contents.isEmpty())
                assertTrue(com.folderspan.utils.SettingsUtils.softwareConsentRequested.value)
            } finally { request.close() }
        }
    }

    @Test fun discoveryObservesDeviceAndNetworkChangesUntilClosed() = runBlocking {
        fixture {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val discovery = CopyDestinationDiscovery("live", scope)
            suspend fun waitFor(condition: () -> Boolean) {
                Snapshot.sendApplyNotifications()
                withTimeout(10_000) { while (!condition()) delay(10) }
            }
            try {
                discovery.observe(state.deviceState, state.networkState)
                val original = state.deviceState.devices.single()
                waitFor { discovery.loads.value.any { it.endpoint.endpoint.sourceId == original.id && !it.loading } }
                val added = original.copy(id = "new-device", name = "New device")
                state.deviceState.devices.add(added)
                waitFor { discovery.loads.value.any { it.connectionName == "New device" } }
                state.deviceState.devices.remove(original)
                waitFor { discovery.loads.value.none { it.endpoint.endpoint.sourceId == original.id } }
                state.deviceState.devices[0] = added.copy(name = "Renamed device")
                waitFor { discovery.loads.value.any { it.connectionName == "Renamed device" } }
                val entry = state.networkState.entries.single()
                state.networkState.entries.clear()
                waitFor { discovery.loads.value.none { it.endpoint.endpoint.protocol == FileProtocol.Network } }
                state.networkState.entries.add(entry)
                waitFor { discovery.loads.value.any { it.endpoint.endpoint.protocol == FileProtocol.Network } }
                discovery.close()
                val closed = discovery.loads.value
                state.deviceState.devices.clear()
                Snapshot.sendApplyNotifications()
                delay(50)
                assertEquals(closed, discovery.loads.value)
            } finally { discovery.close(); scope.cancel() }
        }
    }

    @Test fun appendedDeviceSourceKeepsItsAuthorityAfterTheOriginalSourceIsRemoved() = runBlocking {
        fixture {
            val source = Files.writeString(root.resolve("from-device.txt"), "device source")
            val request = request()
            request.state.selected.value.filter { it.directory.endpoint.endpoint.protocol != FileProtocol.Local }
                .forEach { request.state.remove(it.directory) }
            val endpoint = request.discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Device }.endpoint
            val file = FileUtils.getFile(FileAccessPermission.Allowed, source.toString()).getOrThrow()
                .copy(protocol = FileProtocol.Device, protocolId = "device")
            request.addSources(endpoint, listOf(file))
            request.removeSource(request.state.sources.first())
            assertEquals(endpoint, request.state.sources.single().endpoint)
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            assertEquals("device source", Files.readString(root.resolve("local/from-device.txt")))
            assertFalse(Files.exists(root.resolve("local/input.txt")))
            assertEquals("device source", Files.readString(source))
        }
    }

    @Test fun discoveryListsOneHomePerResourceAndNeverLoadsNativeShareTargets() = runBlocking {
        fixture {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val discovery = CopyDestinationDiscovery("home-resources", scope)
            try {
                val devices = org.koin.core.context.GlobalContext.get().get<DeviceState>()
                val networks = org.koin.core.context.GlobalContext.get().get<NetworkState>()
                discovery.refresh(devices, networks)
                withTimeout(20_000) { while (discovery.loads.value.any { it.loading }) delay(20) }
                val loads = discovery.loads.value
                assertEquals(listOf(FileProtocol.Local, FileProtocol.Device, FileProtocol.Network), loads.map { it.endpoint.endpoint.protocol })
                assertTrue(loads.all { it.error == null }, loads.toString())
                assertTrue(loads.all { it.destinations.size == 1 })
                assertEquals(PathUtils.getHomePath(), loads[0].destinations.single().directory.file.path)
                assertEquals(root.toString(), loads[1].destinations.single().directory.file.path)
                assertEquals("/", loads[2].destinations.single().directory.file.path)
                assertTrue(loads.all { it.destinations.single().name == it.connectionName })
            } finally { discovery.close(); scope.cancel() }
        }
    }

    @Test fun deviceDeliveryRetriesWithoutFetchingSourceAndReconcilesLostCommit() = runBlocking {
        fixture(dropPublicationAck = true) {
            val device = state.deviceState.devices.single()
            val original = root.resolve("device/payload.zip")
            Files.writeString(original, "keep the original")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val discovery = CopyDestinationDiscovery("picker", scope)
            val storage = root.resolve("managed-downloads").toString().toPath()
            val store = UrlDownloadRecordStore(FileSystem.SYSTEM, storage, UrlDownloadSourceStore(null))
            val data = "download payload".encodeToByteArray()
            val sourceRequests = java.util.concurrent.atomic.AtomicInteger()
            val engine = ClipboardUrlDownloadEngine(clientProvider = {
                HttpClient(MockEngine { request ->
                    sourceRequests.incrementAndGet()
                    if (request.headers[HttpHeaders.Range] == null) {
                        withContext(Dispatchers.Main) { state.deviceState.devices.clear() }
                    }
                    respond(
                        ByteReadChannel(data),
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("application/octet-stream"),
                            HttpHeaders.ContentLength to listOf(data.size.toString()),
                        ),
                    )
                }) { expectSuccess = false; followRedirects = false }
            })
            val delivery = NativeUrlDownloadDelivery(state)
            val queue = UrlDownloadQueue(store, tasks) {
                if (it.record.phase == UrlDownloadPhase.Download) it.fetchSource(engine) else delivery.deliver(it)
            }
            try {
                discovery.refresh(state.deviceState, state.networkState)
                val endpoint = discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Device }.endpoint
                val captured = discovery.resolveWritableDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo(original.parent.toString()))
                val manager = NativeUrlDownloadManager(state, queue, delivery)
                manager.enqueue("https://example.test/source.zip", "payload.zip", captured, startImmediately = true, requestId = "fixture")
                val waiting = withTimeout(15_000) {
                    manager.tasks.first { list -> list.singleOrNull()?.status == UrlDownloadStatus.NeedsDestination }.single()
                }
                assertEquals(UrlDownloadPhase.Delivery, waiting.phase)
                assertFalse(Files.exists(original.resolveSibling("payload (1).zip")))
                withContext(Dispatchers.Main) { state.deviceState.devices.add(device) }
                assertTrue(manager.startOrResume(waiting.id, waiting.status, keepBoth = false))
                val uncertain = withTimeout(15_000) {
                    manager.tasks.first { list -> list.singleOrNull()?.status == UrlDownloadStatus.NeedsVerification }.single()
                }

                assertEquals(2, sourceRequests.get())
                assertEquals("keep the original", Files.readString(original))
                assertContentEquals(data, Files.readAllBytes(original.resolveSibling("payload (1).zip")))
                queue.stop()

                val restartedHost = DeviceFileService(certificate) { "device" }
                withContext(Dispatchers.Main) {
                    state.deviceState.devices.clear()
                    state.deviceState.devices.add(device.copy(fileClient = Client(restartedHost, "device-token")))
                }
                val reopened = UrlDownloadRecordStore(FileSystem.SYSTEM, storage, UrlDownloadSourceStore(null))
                val restored = reopened.restore().single()
                assertEquals(uncertain.id, restored.id.toString())
                assertEquals(UrlDownloadStatus.NeedsVerification, restored.status)
                assertNotNull(restored.publication?.fileIdentity)
                val published = original.resolveSibling("payload (1).zip")
                val parked = root.resolve("parked.bin")
                Files.move(published, parked)
                Files.write(published, data)
                assertEquals(UrlDownloadAction.PublicationUncertain, delivery.verify(restored))
                Files.delete(published)
                Files.move(parked, published)
                assertEquals(UrlDownloadAction.PublicationConfirmed, delivery.verify(restored))
                assertEquals(UrlDownloadStatus.Completed,
                    reopened.transition(restored.id, UrlDownloadAction.PublicationConfirmed)?.status)
                assertEquals(2, sourceRequests.get())
                assertEquals(setOf("payload.zip", "payload (1).zip"),
                    Files.list(original.parent).use { it.map { path -> path.fileName.toString() }.toList().toSet() })
            } finally {
                discovery.close()
                scope.cancel()
                queue.stop()
            }
        }
    }

    @Test
    fun cancellingDeviceDeliveryDiscardsOnlyTheRecordedStageIdentity(): Unit = runBlocking {
        for (replaceStage in listOf(false, true)) fixture {
            val device = state.deviceState.devices.single()
            val client = checkNotNull(device.fileClient)
            val writing = CompletableDeferred<Path>()
            val interrupted = object : DeviceFileClient by client {
                override suspend fun writeStream(
                    path: String, fileSize: Long, startOffset: Long, chunks: kotlinx.coroutines.flow.Flow<ByteArray>,
                ): Result<Boolean> {
                    writing.complete(Path.of(path))
                    awaitCancellation()
                }
            }
            withContext(Dispatchers.Main) { state.deviceState.devices[0] = device.copy(fileClient = interrupted) }
            val discovery = CopyDestinationDiscovery("picker", CoroutineScope(coroutineContext))
            val storage = root.resolve("cancelled-downloads").toString().toPath()
            val store = UrlDownloadRecordStore(FileSystem.SYSTEM, storage, UrlDownloadSourceStore(null))
            val data = "download payload".encodeToByteArray()
            val engine = ClipboardUrlDownloadEngine(clientProvider = {
                HttpClient(MockEngine {
                    respond(ByteReadChannel(data), headers = headersOf(
                        HttpHeaders.ContentLength to listOf(data.size.toString()),
                        HttpHeaders.ContentType to listOf("application/octet-stream"),
                    ))
                }) { expectSuccess = false; followRedirects = false }
            })
            val delivery = NativeUrlDownloadDelivery(state)
            val cleanupAttempted = CompletableDeferred<Unit>()
            val queue = UrlDownloadQueue(store, tasks, discardStaging = { record ->
                try {
                    delivery.discard(record)
                } finally {
                    cleanupAttempted.complete(Unit)
                }
            }) {
                if (it.record.phase == UrlDownloadPhase.Download) it.fetchSource(engine) else delivery.deliver(it)
            }
            try {
                val final = Files.writeString(root.resolve("device/payload.zip"), "existing destination")
                discovery.refresh(state.deviceState, state.networkState)
                val endpoint = discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Device }.endpoint
                val target = discovery.resolveWritableDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo(final.parent.toString()))
                val manager = NativeUrlDownloadManager(state, queue, delivery)
                manager.enqueue("https://example.test/source.zip", final.fileName.toString(), target, startImmediately = true, requestId = "fixture")
                val stage = withTimeout(15_000) { writing.await() }
                val record = queue.tasks.value.single()
                assertNotNull(record.publication?.fileIdentity)
                assertEquals(stage.fileName.toString(), record.publication.temporaryName)
                if (replaceStage) {
                    // Keep the old inode alive so the replacement necessarily has a different identity.
                    Files.move(stage, root.resolve("moved-stage"))
                    Files.writeString(stage, "foreign stage")
                } else {
                    withContext(Dispatchers.Main) { state.deviceState.devices.clear() }
                }
                assertTrue(manager.cancel(record.id.toString()))
                withTimeout(15_000) { cleanupAttempted.await() }
                if (replaceStage) {
                    val canceled = withTimeout(15_000) {
                        while (queue.find(record.id)?.stagingDiscarded != true) kotlinx.coroutines.delay(10)
                        checkNotNull(queue.find(record.id))
                    }
                    assertEquals(UrlDownloadStatus.Cancelled, canceled.status)
                    assertEquals("foreign stage", Files.readString(stage))
                } else {
                    queue.stop()
                    assertTrue(Files.exists(stage))
                    assertFalse(checkNotNull(store.find(record.id)).stagingDiscarded)

                    val restartedHost = DeviceFileService(certificate) { "device" }
                    withContext(Dispatchers.Main) {
                        state.deviceState.devices.add(device.copy(fileClient = Client(restartedHost, "device-token")))
                    }
                    val restoredTasks = TaskState(
                        TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore(),
                        TempTaskCleanupStore(root.resolve("restarted-cleanup").toString()),
                    )
                    val reopened = UrlDownloadRecordStore(FileSystem.SYSTEM, storage, UrlDownloadSourceStore(null))
                    val restored = UrlDownloadQueue(reopened, restoredTasks, discardStaging = delivery::discard) {
                        error("A canceled download cannot be restarted to clean its stage")
                    }
                    try {
                        restored.restore()
                        val canceled = withTimeout(15_000) {
                            while (restored.find(record.id)?.stagingDiscarded != true) kotlinx.coroutines.delay(10)
                            checkNotNull(restored.find(record.id))
                        }
                        assertEquals(UrlDownloadStatus.Cancelled, canceled.status)
                        assertFalse(Files.exists(stage))
                    } finally {
                        restored.stop()
                        restoredTasks.stop()
                    }
                }
                assertEquals("existing destination", Files.readString(final))
                assertTrue(checkNotNull(store.find(record.id)).stagingDiscarded)
            } finally {
                discovery.close()
                queue.stop()
            }
        }
    }

    @Test fun webDavDeliveryReusesStagingAndReconcilesLostMoveResponse(): Unit = runBlocking {
        val original = "previous file".encodeToByteArray()
        val data = "downloaded from source".encodeToByteArray()
        val files = ConcurrentHashMap<String, ByteArray>().apply { put("/backup/payload.zip", original) }
        val putCount = java.util.concurrent.atomic.AtomicInteger()
        val sourceCount = java.util.concurrent.atomic.AtomicInteger()
        val moveCount = java.util.concurrent.atomic.AtomicInteger()
        fun entry(path: String, directory: Boolean, size: Int = 0): String {
            val resource = if (directory) "<d:resourcetype><d:collection/></d:resourcetype>" else ""
            return "<d:response><d:href>" + path.encodeURLPath() + "</d:href><d:propstat><d:prop>" +
                "<d:getcontentlength>" + size + "</d:getcontentlength>" + resource + "</d:prop></d:propstat></d:response>"
        }
        val web = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath.decodeURLPart()
            when (request.method.value) {
                "PROPFIND" -> {
                    val body = if (path == "/") entry("/", true) + entry("/backup/", true) else
                        entry("/backup/", true) + files.entries.joinToString("") { (name, bytes) -> entry(name, false, bytes.size) }
                    respond("<d:multistatus xmlns:d=\"DAV:\">" + body + "</d:multistatus>",
                        HttpStatusCode.MultiStatus)
                }
                "PUT" -> {
                    assertEquals("*", request.headers[HttpHeaders.IfNoneMatch])
                    val bytes = coroutineScope {
                        val channel = ByteChannel(autoFlush = true)
                        val reader = async { channel.toByteArray() }
                        (request.body as OutgoingContent.WriteChannelContent).writeTo(channel)
                        channel.flushAndClose()
                        reader.await()
                    }
                    assertNull(files.putIfAbsent(path, bytes))
                    putCount.incrementAndGet()
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
                "GET" -> {
                    val bytes = files[path] ?: return@MockEngine respond("", HttpStatusCode.NotFound)
                    respond(ByteReadChannel(bytes), headers = headersOf(HttpHeaders.ContentLength, bytes.size.toString()))
                }
                "MOVE" -> {
                    assertEquals("F", request.headers["Overwrite"])
                    val target = Url(requireNotNull(request.headers[HttpHeaders.Destination])).encodedPath.decodeURLPart()
                    assertNull(files.putIfAbsent(target, files.remove(path) ?: error("Missing stage")))
                    moveCount.incrementAndGet()
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
                else -> error("Unexpected WebDAV method " + request.method.value)
            }
        }) {
            expectSuccess = false
            followRedirects = false
        }
        try {
            fixture(webDav = web) {
                val discovery = CopyDestinationDiscovery("picker", CoroutineScope(coroutineContext))
                val store = UrlDownloadRecordStore(FileSystem.SYSTEM, root.resolve("download-journal").toString().toPath(), UrlDownloadSourceStore(null))
                val delivery = NativeUrlDownloadDelivery(state)
                val engine = ClipboardUrlDownloadEngine(clientProvider = {
                    HttpClient(MockEngine {
                        sourceCount.incrementAndGet()
                        respond(ByteReadChannel(data), headers = headersOf(
                            HttpHeaders.ContentLength to listOf(data.size.toString()),
                            HttpHeaders.ContentType to listOf("application/octet-stream"),
                        ))
                    }) { expectSuccess = false }
                })
                val queue = UrlDownloadQueue(store, tasks) {
                    if (it.record.phase == UrlDownloadPhase.Download) it.fetchSource(engine) else delivery.deliver(it)
                }
                try {
                    discovery.refresh(state.deviceState, state.networkState)
                    val endpoint = discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Network }.endpoint
                    val rootDestination = withTimeout(15_000) {
                        discovery.loads.first { loads -> loads.any { it.endpoint == endpoint && !it.loading } }
                            .single { it.endpoint == endpoint }.destinations.single()
                    }
                    assertNull(rootDestination.unavailableReason)
                    assertEquals("/", rootDestination.directory.file.path)
                    val target = discovery.resolveWritableDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo("/backup"))
                    val manager = NativeUrlDownloadManager(state, queue, delivery)
                    manager.enqueue("https://example.test/file.zip", "payload.zip", target, startImmediately = true, requestId = "fixture")
                    val waiting = withTimeout(15_000) {
                        manager.tasks.first { it.singleOrNull()?.status == UrlDownloadStatus.NeedsDestination }.single()
                    }
                    assertEquals(UrlDownloadPhase.Delivery, waiting.phase)
                    assertEquals(1, putCount.get())
                    assertEquals(0, moveCount.get())
                    val originalSourceCount = sourceCount.get()
                    assertTrue(originalSourceCount > 0)
                    assertTrue(manager.startOrResume(waiting.id, waiting.status, keepBoth = false))
                    val uncertain = withTimeout(15_000) {
                        manager.tasks.first { it.singleOrNull()?.status == UrlDownloadStatus.NeedsVerification }.single()
                    }
                    val record = queue.tasks.value.single()
                    assertEquals(UrlDownloadAction.PublicationConfirmed, delivery.verify(record))
                    assertEquals(1, moveCount.get())
                    assertEquals(1, putCount.get())
                    assertEquals(originalSourceCount, sourceCount.get())
                    assertEquals("payload (1).zip", uncertain.fileName)
                    assertContentEquals(original, files["/backup/payload.zip"])
                    assertContentEquals(data, files["/backup/payload (1).zip"])
                    assertEquals(2, files.size)
                } finally {
                    discovery.close()
                    queue.stop()
                }
            }
        } finally {
            web.close()
        }
    }

    @Test
    fun dropboxDeliveryResumesTheSameUploadAfterAnInterruptedAppend() = runBlocking {
        val original = "previous file".encodeToByteArray()
        val downloaded = "dropbox payload requiring resume".encodeToByteArray()
        val contents = ConcurrentHashMap<String, Pair<String, ByteArray>>().apply {
            put("/payload.zip", "id:existing" to original)
        }
        val uploaded = java.io.ByteArrayOutputStream()
        val started = java.util.concurrent.atomic.AtomicInteger()
        val sourceRequests = java.util.concurrent.atomic.AtomicInteger()
        val writes = mutableListOf<Long>()
        val stageNames = mutableListOf<String>()
        fun metadata(path: String, file: Pair<String, ByteArray>) = buildJsonObject {
            put(".tag", "file")
            put("id", file.first)
            put("name", path.substringAfterLast('/'))
            put("path_display", path)
            put("size", file.second.size)
        }

        val dropbox = HttpClient(MockEngine { request ->
            fun argument() = Json.parseToJsonElement(requireNotNull(request.headers["Dropbox-API-Arg"])).jsonObject
            suspend fun jsonBody() = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            when (request.url.encodedPath.substringAfterLast('/')) {
                "list_folder" -> respond(contents.entries.joinToString(",", """{"entries":[""", """],"has_more":false}""") {
                    metadata(it.key, it.value).toString()
                })
                "get_metadata" -> {
                    val id = jsonBody().getValue("path").jsonPrimitive.content
                    val entry = contents.entries.single { it.value.first == id }
                    respond(metadata(entry.key, entry.value).toString())
                }
                "start" -> {
                    started.incrementAndGet()
                    respond("""{"session_id":"fixture-session"}""")
                }
                "append_v2" -> {
                    val cursor = argument().getValue("cursor").jsonObject
                    assertEquals(JsonPrimitive("fixture-session"), cursor["session_id"])
                    val offset = cursor.getValue("offset").jsonPrimitive.long
                    val chunk = request.body.toByteArray()
                    if (chunk.isEmpty()) {
                        assertEquals(0L, offset)
                        respond("""{"error":{".tag":"incorrect_offset","correct_offset":3}}""", HttpStatusCode.Conflict)
                    } else {
                        assertEquals(uploaded.size().toLong(), offset)
                        writes += offset
                        if (offset == 0L) {
                            uploaded.write(chunk, 0, 3)
                            respond("", HttpStatusCode.ServiceUnavailable)
                        } else {
                            uploaded.write(chunk)
                            respond("")
                        }
                    }
                }
                "finish" -> {
                    val commit = argument().getValue("commit").jsonObject
                    assertEquals(JsonPrimitive("add"), commit["mode"])
                    assertEquals(JsonPrimitive(true), commit["strict_conflict"])
                    val name = commit.getValue("path").jsonPrimitive.content
                    stageNames += name
                    val record = "id:staged" to uploaded.toByteArray()
                    assertNull(contents.putIfAbsent(name, record))
                    respond(metadata(name, record).toString())
                }
                "download" -> {
                    val id = argument().getValue("path").jsonPrimitive.content
                    val bytes = contents.values.single { it.first == id }.second
                    respond(ByteReadChannel(bytes), headers = headersOf(HttpHeaders.ContentLength, bytes.size.toString()))
                }
                "move_v2" -> {
                    val values: JsonObject = jsonBody()
                    assertEquals(JsonPrimitive(false), values["autorename"])
                    val from = values.getValue("from_path").jsonPrimitive.content
                    val to = values.getValue("to_path").jsonPrimitive.content
                    val entry = contents.entries.single { it.value.first == from }
                    assertNull(contents.putIfAbsent(to, entry.value))
                    contents.remove(entry.key)
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
                else -> error("Unexpected Dropbox operation")
            }
        }) { expectSuccess = false; followRedirects = false }
        try {
            fixture(dropbox = dropbox) {
                val discovery = CopyDestinationDiscovery("picker", CoroutineScope(coroutineContext))
                val store = UrlDownloadRecordStore(
                    FileSystem.SYSTEM, root.resolve("dropbox-downloads").toString().toPath(), UrlDownloadSourceStore(null),
                )
                val delivery = NativeUrlDownloadDelivery(state)
                val engine = ClipboardUrlDownloadEngine(clientProvider = {
                    HttpClient(MockEngine {
                        sourceRequests.incrementAndGet()
                        respond(ByteReadChannel(downloaded), headers = headersOf(
                            HttpHeaders.ContentLength to listOf(downloaded.size.toString()),
                            HttpHeaders.ContentType to listOf("application/octet-stream"),
                        ))
                    }) { expectSuccess = false }
                })
                val queue = UrlDownloadQueue(store, tasks) {
                    if (it.record.phase == UrlDownloadPhase.Download) it.fetchSource(engine) else delivery.deliver(it)
                }
                try {
                    discovery.refresh(state.deviceState, state.networkState)
                    val endpoint = discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Network }.endpoint
                    val destination = discovery.resolveWritableDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo("/"))
                    val manager = NativeUrlDownloadManager(state, queue, delivery)
                    manager.enqueue("https://example.test/file.zip", "payload.zip", destination, startImmediately = true, requestId = "fixture")
                    val waiting = withTimeout(15_000) {
                        manager.tasks.first { it.singleOrNull()?.status == UrlDownloadStatus.NeedsDestination }.single()
                    }
                    val requests = sourceRequests.get()
                    val stage = checkNotNull(queue.tasks.value.single().publication).temporaryName
                    assertEquals(listOf(0L), writes)
                    assertEquals(1, started.get())
                    assertTrue(manager.startOrResume(waiting.id, waiting.status, keepBoth = false))
                    val uncertain = withTimeout(15_000) {
                        manager.tasks.first { it.singleOrNull()?.status == UrlDownloadStatus.NeedsVerification }.single()
                    }
                    val record = queue.tasks.value.single()
                    assertEquals("id:staged", record.publication?.fileIdentity)
                    val saved = contents.getValue("/payload (1).zip")
                    contents["/payload (1).zip"] = "id:other" to saved.second
                    assertEquals(UrlDownloadAction.PublicationUncertain, delivery.verify(record))
                    contents["/payload (1).zip"] = saved
                    assertTrue(manager.startOrResume(uncertain.id, uncertain.status, keepBoth = false))
                    val finished = withTimeout(15_000) {
                        manager.historyRevision.first { it > 0 }
                        checkNotNull(manager.task(uncertain.id))
                    }
                    assertEquals("payload (1).zip", finished.fileName)
                    assertEquals(listOf("/$stage"), stageNames)
                    assertEquals(1, started.get())
                    assertEquals(listOf(0L, 3L), writes)
                    assertEquals(requests, sourceRequests.get())
                    assertContentEquals(original, contents.getValue("/payload.zip").second)
                    assertContentEquals(downloaded, contents.getValue("/payload (1).zip").second)
                    assertEquals(2, contents.size)
                } finally {
                    discovery.close()
                    queue.stop()
                }
            }
        } finally {
            dropbox.close()
        }
    }

    @Test fun downloadTargetsRevalidateOriginalDirectoryAndPermissionAcrossDiscoverySessions() = runBlocking {
        fixture {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val original = CopyDestinationDiscovery("initial-picker", scope)
            val reopened = CopyDestinationDiscovery("reopened-picker", scope)
            try {
                original.refresh(state.deviceState, state.networkState)
                val paths = mapOf(
                    FileProtocol.Local to root.resolve("local").toString(),
                    FileProtocol.Device to root.resolve("device").toString(),
                    FileProtocol.Network to "/backup",
                )
                val saved = paths.mapValues { (protocol, path) ->
                    val endpoint = original.loads.value.single { it.endpoint.endpoint.protocol == protocol }.endpoint
                    val found = original.resolveWritableDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo(path))
                    UrlDownloadDestination.capture("native-runtime", found, "payload.zip")
                }
                original.close()
                reopened.refresh(state.deviceState, state.networkState)
                for ((protocol, target) in saved) {
                    val verified = reopened.resolveDownloadDestination("native-runtime", target)
                    assertEquals(paths[protocol], verified.directory.location.path)
                }

                val deviceTarget = saved.getValue(FileProtocol.Device)
                certificate.setDeviceSharePathScope(
                    "device-token",
                    DeviceSharePathScope(listOf(DeviceSharePathGrant(root.resolve("local").toString(), true))),
                )
                assertFailsWith<Exception> { reopened.resolveDownloadDestination("native-runtime", deviceTarget) }
                state.networkState.entries.clear()
                reopened.refresh(state.deviceState, state.networkState)
                assertFailsWith<IllegalStateException> {
                    reopened.resolveDownloadDestination("native-runtime", saved.getValue(FileProtocol.Network))
                }
                assertFailsWith<IllegalStateException> {
                    reopened.resolveDownloadDestination("another-runtime", saved.getValue(FileProtocol.Local))
                }
                assertEquals(paths[FileProtocol.Device], deviceTarget.directory.path)
                assertTrue(tasks.tasks.isEmpty())
            } finally {
                original.close()
                reopened.close()
                scope.cancel()
            }
        }
    }

    @Test fun olderDeviceWithoutWritePreflightStillDiscoversAndCopiesThroughTheExistingQueue() = runBlocking {
        fixture(supportsWriteCheck = false) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val discovery = CopyDestinationDiscovery("legacy", scope)
            try {
                discovery.refresh(state.deviceState, state.networkState)
                withTimeout(20_000) { while (discovery.loads.value.any { it.loading }) delay(20) }
                val device = discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Device }.destinations.single()
                assertNull(device.unavailableReason)
                val captured = discovery.resolveWritableDirectory(device.directory.endpoint, device.directory.file)
                val saved = UrlDownloadDestination.capture("native-runtime", captured, "payload.zip")
                assertTrue(saved.matchesDirectory(discovery.resolveDownloadDestination("native-runtime", saved).directory))
                val request = request(includeShare = true)
                val result = request.submit()
                assertTrue(result.fullyAccepted, result.error)
                request.close(); await(result)
                assertEquals("local content", Files.readString(root.resolve("device/input.txt")))
                assertEquals("shared content", Files.readString(root.resolve("device/from-share.txt")))
            } finally { discovery.close(); scope.cancel() }
        }
    }

    @Test fun legacyDeviceStillRejectsActualWriteDenialAndPreservesAnExistingFile() = runBlocking {
        fixture(supportsWriteCheck = false, revokeBeforeWrite = true) {
            val existing = Files.writeString(root.resolve("device/input.txt"), "keep original")
            val request = request()
            val result = submitReplacing(request)
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val deviceTask = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Device }.taskKeys.single()
            assertEquals(StatusEnum.FAILURE, tasks.getTask(deviceTask)?.status)
            assertTrue(writeAttempts.get() > 0, "The write must reach the authoritative device service")
            val failure = tasks.getTask(deviceTask)!!.result.toString()
            assertTrue(listOf(strings.AppStrings.message_task_permission_denied, strings.AppStrings.ui_no_permission_to_write_to_that_path).any { it in failure }, failure)
            assertEquals("keep original", Files.readString(existing))
        }
    }

    @Test fun legacyDeviceCannotDeleteAnExistingDirectoryBeforeReplacingItWithAFile() = runBlocking {
        fixture(supportsWriteCheck = false) {
            val existing = Files.createDirectory(root.resolve("device/input.txt"))
            Files.writeString(existing.resolve("keep.txt"), "keep original")
            val request = request()
            val result = submitReplacing(request)
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val deviceTask = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Device }.taskKeys.single()
            assertEquals(StatusEnum.FAILURE, tasks.getTask(deviceTask)?.status)
            val failure = tasks.getTask(deviceTask)!!.result.toString()
            assertTrue(strings.AppStrings.copy_destination_replace_type_requires_check in failure, failure)
            assertEquals(0, writeAttempts.get())
            assertTrue(Files.isDirectory(existing))
            assertEquals("keep original", Files.readString(existing.resolve("keep.txt")))
        }
    }

    @Test fun localAndReadonlyNativeShareSourcesReachMixedOrdinaryTargetsAfterClosing() = runBlocking {
        fixture {
            val request = request(includeShare = true)
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            assertEquals(3, result.accepted.size)
            assertEquals(6, result.accepted.sumOf { it.taskKeys.size })
            request.close(); await(result)
            for (directory in listOf("local", "device")) {
                assertEquals("local content", Files.readString(root.resolve("$directory/input.txt")))
                assertEquals("shared content", Files.readString(root.resolve("$directory/from-share.txt")))
            }
            assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
            assertEquals("shared content", provider.contents.getValue("/backup/from-share.txt").decodeToString())
            result.accepted.flatMap { it.taskKeys }.forEach { key -> tasks.getTask(key)?.let { assertEquals(StatusEnum.SUCCESS, it.status, it.result.toString()); assertEquals(TaskType.Copy, it.taskType) } }
        }
    }

    @Test fun readonlyShareAndLocalFilesReachLocalDeviceAndRealSftpThroughTheOrdinaryQueue() = runBlocking {
        fixture {
            val remote = Files.createDirectory(root.resolve("sftp-server"))
            Files.createDirectory(remote.resolve("backup"))
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val server = SshServer.setUpDefaultServer().apply {
                host = "127.0.0.1"
                port = 0
                keyPairProvider = KeyPairProvider.wrap(keyPair)
                passwordAuthenticator = PasswordAuthenticator { user, password, _ -> user == "fixture" && password == "fixture-password" }
                subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
                fileSystemFactory = VirtualFileSystemFactory(remote)
            }
            var network: Network? = null
            try {
                server.start()
                val endpoint = Network("Real SFTP", "/", "SFTP", "127.0.0.1:${server.port}", "fixture", "fixture-password",
                    extras = NetworkDriveExtras(sftp = SftpDriveExtras(knownHosts = "[127.0.0.1]:${server.port} ${PublicKeyEntry.toString(keyPair.public)}")))
                network = endpoint
                state.networkState.entries.clear()
                state.networkState.entries.add(NetworkEntry(1, endpoint, true))
                val request = request(includeShare = true)
                val result = request.submit()
                assertTrue(result.fullyAccepted, result.error)
                assertEquals(3, result.accepted.size)
                request.close(); await(result)
                for (directory in listOf(root.resolve("local"), root.resolve("device"), remote.resolve("backup"))) {
                    assertEquals("local content", Files.readString(directory.resolve("input.txt")))
                    assertEquals("shared content", Files.readString(directory.resolve("from-share.txt")))
                }
                result.accepted.flatMap { it.taskKeys }.forEach { key -> tasks.getTask(key)?.let { assertEquals(StatusEnum.SUCCESS, it.status, it.result.toString()); assertEquals(0, it.failureCount()) } }

                val remoteFile = endpoint.getList("/backup").getOrThrow().single { it.name == "input.txt" }
                val download = state.createCopyDestinationRequest(listOf(remoteFile))
                try {
                    val local = download.discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Local }.endpoint
                    val target = Files.createDirectory(root.resolve("round-trip"))
                    val folder = FileSimpleInfo.pathFileSimpleInfo(target.toString())
                    assertEquals(CopyDestinationSelectionResult.Added, download.state.select(download.resolveDirectory(local, folder)))
                    val copied = download.submit()
                    assertTrue(copied.fullyAccepted, copied.error)
                    await(copied)
                    assertEquals("local content", Files.readString(target.resolve("input.txt")))
                } finally { download.close() }
            } finally { network?.close(); server.stop(true) }
        }
    }

    @Test fun revokingOneDevicesWriteGrantRejectsTheWholeBatchBeforeAnyTaskStarts() = runBlocking {
        fixture {
            val request = request()
            certificate.setDeviceSharePathScope("device-token", DeviceSharePathScope(listOf(DeviceSharePathGrant(root.toString(), true))))
            val result = request.submit()
            assertFalse(result.fullyAccepted)
            assertTrue(result.accepted.isEmpty())
            assertTrue(tasks.tasks.isEmpty())
            assertFalse(Files.exists(root.resolve("local/input.txt")))
            assertTrue(provider.contents.isEmpty())
            request.close()
        }
    }

    @Test fun oneTargetFailureDoesNotRevokeSuccessfulCopiesAndCanRetryIndependently() = runBlocking {
        fixture {
            provider.failUploads = true
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            assertEquals("local content", Files.readString(root.resolve("local/input.txt")))
            assertEquals("local content", Files.readString(root.resolve("device/input.txt")))
            val failure = result.accepted.flatMap { it.taskKeys }.mapNotNull(tasks::getTask).single { it.status == StatusEnum.FAILURE }
            assertTrue(failure.key in result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys)
            provider.failUploads = false
            state.continueTask(failure)
            await(result)
            assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
        }
    }

    @Test fun sourceBytesChangingDuringATransferAreNotReportedAsTheCapturedVersion() = runBlocking {
        fixture {
            val source = root.resolve("input.txt")
            val originalTime = Files.getLastModifiedTime(source)
            provider.beforeRead = {
                Files.writeString(source, "other content")
                Files.setLastModifiedTime(source, originalTime)
            }
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            assertEquals(StatusEnum.FAILURE, tasks.getTask(key)?.status)
            assertEquals("local content", Files.readString(root.resolve("local/input.txt")))
            assertEquals("local content", Files.readString(root.resolve("device/input.txt")))
        }
    }

    @Test fun restartingTheFileRuntimeRecoversTheStoredSourceAndExactConnection() = runBlocking {
        fixture {
            provider.failUploads = true
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            val failure = tasks.getTask(key)!!
            val persisted = tasks.loadCopyValidation(key)!!
            assertFalse(persisted.decodeToString().contains("fixture-password"))
            assertFalse(persisted.decodeToString().contains("device-token"))
            provider.failUploads = false
            val restarted = FileState().also { it.mainScope.cancel() }
            restarted.continueTask(failure)
            await(result)
            assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
            assertEquals("local content", Files.readString(root.resolve("local/input.txt")))
        }
    }

    @Test fun recoveryUsesTheSameRuntimeOriginAndRejectsAnotherRuntime() = runBlocking {
        val original = WebUiAttachment.target
        try {
            WebUiAttachment.target = WebUiRuntimeAddress.parse("https://runtime.example.test")
            fixture {
                provider.failUploads = true
                val request = request()
                val result = request.submit()
                assertTrue(result.fullyAccepted, result.error)
                request.close(); await(result)
                val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
                provider.failUploads = false
                WebUiAttachment.target = WebUiRuntimeAddress.parse("https://other.example.test")
                FileState().also { it.mainScope.cancel() }.continueTask(tasks.getTask(key)!!)
                await(result)
                assertEquals(StatusEnum.FAILURE, tasks.getTask(key)?.status)
                assertTrue(provider.contents.isEmpty())
                WebUiAttachment.target = WebUiRuntimeAddress.parse("https://runtime.example.test")
                FileState().also { it.mainScope.cancel() }.continueTask(tasks.getTask(key)!!)
                await(result)
                assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
            }
        } finally { WebUiAttachment.target = original }
    }

    @Test fun restartRecoveryRejectsChangedCredentialsRatherThanMatchingTheSameConnectionName() = runBlocking {
        fixture {
            provider.failUploads = true
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            val replacement = Provider()
            val old = state.networkState.entries.single().network
            val rebound = object : Network(old.name, "/", old.protocol, old.host, old.username, "another-password") { override val client = replacement; override val taskState = tasks }
            state.networkState.entries.clear()
            state.networkState.entries.add(NetworkEntry(1, rebound, true))
            val restarted = FileState().also { it.mainScope.cancel() }
            restarted.continueTask(tasks.getTask(key)!!)
            await(result)
            assertEquals(StatusEnum.FAILURE, tasks.getTask(key)?.status)
            assertTrue(replacement.contents.isEmpty())
        }
    }

    @Test fun restartRecoveryRejectsDifferentBytesEvenWhenSourceSizeAndTimestampAreUnchanged() = runBlocking {
        fixture {
            provider.failUploads = true
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close(); await(result)
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            val source = root.resolve("input.txt")
            val timestamp = Files.getLastModifiedTime(source)
            Files.writeString(source, "other content")
            Files.setLastModifiedTime(source, timestamp)
            provider.failUploads = false
            val restarted = FileState().also { it.mainScope.cancel() }
            restarted.continueTask(tasks.getTask(key)!!)
            await(result)
            assertEquals(StatusEnum.FAILURE, tasks.getTask(key)?.status)
            assertTrue(provider.contents.isEmpty())
        }
    }

    @Test fun removingOneConnectionRejectsTheWholeBatchWithoutChangingItsTargetIdentity() = runBlocking {
        fixture {
            val request = request()
            val captured = request.state.selected.value.last().directory
            state.networkState.entries.clear()
            val result = request.submit()
            assertFalse(result.fullyAccepted)
            assertTrue(result.accepted.isEmpty())
            assertTrue(tasks.tasks.isEmpty())
            assertEquals(captured, request.state.selected.value.last().directory)
            assertFalse(Files.exists(root.resolve("local/input.txt")))
            request.close()
        }
    }

    @Test fun aPausedBackgroundCopyCanResumeAfterItsWindowCloses() = runBlocking {
        fixture {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            provider.beforeRead = { entered.complete(Unit); release.await() }
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close()
            withTimeout(10_000) { entered.await() }
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            val task = tasks.getTask(key)!!
            tasks.requestPause(task)
            assertEquals(StatusEnum.PAUSE, tasks.getTask(key)?.status)
            tasks.requestResume(task)
            release.complete(Unit)
            await(result)
            assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
        }
    }

    @Test fun cancellingOneBackgroundTargetLeavesOtherCopiesDelivered() = runBlocking {
        fixture {
            val entered = CompletableDeferred<Unit>()
            provider.beforeRead = { entered.complete(Unit); awaitCancellation() }
            val request = request()
            val result = request.submit()
            assertTrue(result.fullyAccepted, result.error)
            request.close()
            withTimeout(10_000) { entered.await() }
            val key = result.accepted.single { it.destination.directory.endpoint.endpoint.protocol == FileProtocol.Network }.taskKeys.single()
            tasks.requestCancel(tasks.getTask(key)!!)
            await(result)
            assertTrue(provider.contents.isEmpty())
            assertEquals("local content", Files.readString(root.resolve("local/input.txt")))
            assertEquals("local content", Files.readString(root.resolve("device/input.txt")))
            provider.beforeRead = {}
            val another = state.createCopyDestinationRequest(listOf(FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow()))
            val endpoint = another.discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Network }.endpoint
            another.state.select(another.resolveDirectory(endpoint, FileSimpleInfo.pathFileSimpleInfo("/backup")))
            val retried = another.submit()
            assertTrue(retried.fullyAccepted, retried.error)
            another.close(); await(retried)
            assertEquals("local content", provider.contents.getValue("/backup/input.txt").decodeToString())
        }
    }

    private suspend fun fixture(
        supportsWriteCheck: Boolean = true,
        revokeBeforeWrite: Boolean = false,
        softwareConsent: Boolean = true,
        dropPublicationAck: Boolean = false,
        webDav: HttpClient? = null,
        dropbox: HttpClient? = null,
        block: suspend Fixture.() -> Unit) {
        val root = Files.createTempDirectory("copy-mixed").toRealPath()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val database = createMcpHttpTestDatabase(driver)
        com.folderspan.utils.SettingsUtils.init(com.russhwolf.settings.MapSettings())
        com.folderspan.utils.SettingsUtils.setWelcomeAgreementAccepted(softwareConsent)
        DataEncryptionKey.init(createSettings())
        database.grantTestAdministratorAccess()
        val certificate = DeviceCertificateState(database)
        certificate.setTokenPermission("device-token", 1L)
        certificate.setTokenPermission("share-token", 1L)
        val shared = Files.createDirectory(root.resolve("shared"))
        Files.writeString(shared.resolve("from-share.txt"), "shared content")
        certificate.setDeviceSharePathScope("share-token", DeviceSharePathScope(listOf(DeviceSharePathGrant(shared.toString(), true))))
        val service = DeviceFileService(certificate) { "device" }
        val paths = Paths(root)
        val shareClient = Client(service, "share-token")
        val session = object : DeviceBackedShareSession {
            override var isActive = true
            override val devicePathClient: DevicePathClient = paths
            override val deviceFileClient: DeviceFileClient = shareClient
            override suspend fun listRoots() = Result.success(listOf(FileUtils.getFile(FileAccessPermission.Allowed, shared.toString()).getOrThrow()))
            override suspend fun list(path: String) = paths.listPath(ListRequest(path), null, null)
            override suspend fun readBytes(path: String, startOffset: Long, endOffset: Long) = shareClient.readBytes(path, startOffset, endOffset)
            override suspend fun readStream(path: String, startOffset: Long, endOffset: Long, onChunk: suspend (ByteArray) -> Unit) = shareClient.readStream(path, startOffset, endOffset, onChunk)
            override fun disconnect(): Boolean { isActive = false; return true }
        }
        Files.writeString(root.resolve("input.txt"), "local content")
        Files.createDirectory(root.resolve("local")); Files.createDirectory(root.resolve("device"))
        val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore(), TempTaskCleanupStore(root.resolve("cleanup").toString()))
        val provider = Provider()
        val writeAttempts = java.util.concurrent.atomic.AtomicInteger()
        stopKoin()
        val application = startKoin { modules(module {
            single { database }; single { tasks }; single<ShareHistoryStore> { TempShareHistoryStore(root.resolve("share-history").toString()) }; single { NetworkState(database) }; single { DeviceState() }; single { MainState() }; single { FileRecentState() }
            single { FileState().also { it.mainScope.cancel() } }
        }) }
        try {
            val devices = application.koin.get<DeviceState>()
            devices.socketDevices.add(SocketDevice("device", "Device", "/", type = DeviceType.JVM, connectType = ConnectType.Connect).apply { sessionClient = com.folderspan.service.session.DeviceSessionClientManager() })
            devices.devices.add(Device("device", "Device", "/", mutableMapOf(), DeviceType.JVM, "device-token", pathClient = paths, fileClient = Client(service, "device-token", supportsWriteCheck, dropPublicationAck) {
                writeAttempts.incrementAndGet()
                if (revokeBeforeWrite) certificate.setDeviceSharePathScope("device-token", DeviceSharePathScope(listOf(DeviceSharePathGrant(root.toString(), true))))
            }))
            devices.shares.add(Share("share", "Read-only share", PathUtils.getPathSeparator(), session, type = DeviceType.JVM))
            val network = object : Network(
                "Network", "/", when {
                    dropbox != null -> "Dropbox"
                    webDav != null -> "WebDAV"
                    else -> "FTP"
                },
                if (webDav != null) "https://webdav.test" else "copy-fixture.invalid", "", "fixture",
            ) {
                override val client = when {
                    dropbox != null -> DropboxNetworkClient(connectionConfig(), StorageHttpApi({ "fixture-token" }, dropbox))
                    webDav != null -> WebDavNetworkClient(connectionConfig(), webDav)
                    else -> provider
                }
                override val taskState = tasks
            }
            application.koin.get<NetworkState>().entries.add(NetworkEntry(1, network, true))
            Fixture(application.koin.get(), tasks, root, provider, certificate, writeAttempts).block()
        } finally { tasks.stop(); stopKoin(); driver.close(); root.toFile().deleteRecursively() }
    }
}
