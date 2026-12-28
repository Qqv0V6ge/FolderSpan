package com.folderspan.ui.state.main

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.file.TempShareHistoryStore
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.getSocketDevice
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.notification.NotificationActionKeys
import com.folderspan.notification.notificationActionsFor
import com.folderspan.routes.RawHttpApiDispatcher
import com.folderspan.routes.dispatchDeviceShareApproval
import com.folderspan.service.bookmark.ScopedBookmarkRepository
import com.folderspan.service.http.server.LinkShareRawHttpServer
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.tls.DeviceTlsIdentity
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.message.*
import com.folderspan.service.session.*
import com.folderspan.ui.state.file.FileBookmarkState
import com.folderspan.ui.state.file.FileRecentState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsOneOrNullAwait
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.*

class ConversationEndToEndTest {
    @Test
    fun notificationPreviewIsSingleLineAndDoesNotSplitEmoji() {
        assertEquals("One two", textSharePreview("  One\r\n two  "))
        val prefix = "a".repeat(79)
        assertEquals(prefix + "…", textSharePreview(prefix + "🙂"))
        assertEquals("a".repeat(80), textSharePreview("a".repeat(80)))
    }

    @Test
    fun textNotificationPreviewsBeforeReviewAndOnlyAcceptancePersistsTheText() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val database = createMcpHttpTestDatabase(driver)
        val settings = MapSettings()
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        stopKoin()
        val app = startKoin {
            modules(module {
                single<SqlDriver> { driver }
                single { database }
                single { NotificationState() }
                single { DeviceState() }
            })
        }
        val devices = app.koin.get<DeviceState>()
        val sender = DeviceTextShares(devices, { "sender" }) { false }
        val dispatcher = RawHttpApiDispatcher(settings)
        val host = "127.0.0.1"
        val port = ServerSocket(0).use { it.localPort }
        val peer = getSocketDevice().withCopy(
            host = host, port = port, tlsFingerprintSha256 = DeviceTlsIdentity.loadOrCreate().fingerprintSha256,
        )
        devices.socketDevices.add(peer.withCopy(id = "sender", name = "Laptop"))
        var reads = 0
        val server = LinkShareRawHttpServer("https") { request ->
            if (request.path == TEXT_SHARE_READ) {
                val bytes = ByteArray(requireNotNull(request.body.contentLength).toInt())
                var offset = 0
                while (offset < bytes.size) {
                    val count = request.body.read(bytes, offset, bytes.size - offset)
                    check(count > 0)
                    offset += count
                }
                val offer = ProtoBufCodec.decode<TextShareOffer>(bytes)
                assertNull(sender.take(offer.copy(recipientId = "other")))
                val text = assertNotNull(sender.take(offer))
                assertNull(sender.take(offer))
                reads++
                LinkShareHttpResponse.bytes(bytes = ProtoBufCodec.encode(text))
            } else dispatcher.dispatchDeviceShareApproval(request)
        }
        try {
            server.start(port, host = host, tls = true)
            val body = "  原文\n" + "🙂".repeat(20_000)
            val offer = TextShareOffer("sender", peer.id, newDeviceMessageId(), 5)
            assertNull(devices.textShares.receive(offer, host) { false })
            assertNull(devices.textShares.receive(offer.copy(recipientId = "other"), host) { true })
            assertNull(devices.textShares.receive(offer, "192.0.2.5") { true })
            assertTrue(devices.textShares.incoming.value.isEmpty())
            var allowed = true
            val blocked = async { devices.textShares.receive(offer, host) { allowed } }
            val waitingForApproval = withTimeout(10_000) { devices.textShares.incoming.first { it.isNotEmpty() }.single() }
            allowed = false
            waitingForApproval.open()
            assertNull(blocked.await())
            assertTrue(devices.textShares.incoming.value.isEmpty())
            assertTrue(devices.notificationState.notifications.isEmpty())

            for ((attempt, accept) in listOf(false, true).withIndex()) {
                val sent = async { runCatching { sender.send(peer, body) } }
                val request = withTimeout(10_000) { devices.textShares.incoming.first { it.isNotEmpty() }.single() }
                val notice = withTimeout(10_000) {
                    while (devices.notificationState.findByRequestId(request.requestId) == null) delay(10)
                    assertNotNull(devices.notificationState.findByRequestId(request.requestId))
                }
                assertTrue(notice.shouldShowInBell() && notice.shouldShowInBanner())
                assertTrue(notice.displayOptions.sendSystemNotification)
                assertEquals(RequestNotificationFactory.KIND_TEXT_SHARE, notice.metadata[RequestNotificationFactory.META_NOTIFICATION_KIND])
                assertEquals(
                    listOf(NotificationActionKeys.ACTION_COPY, NotificationActionKeys.ACTION_VIEW, NotificationActionKeys.ACTION_REJECT),
                    notificationActionsFor(notice.metadata).map { it.id },
                )
                assertTrue(notice.displayMessage().contains("Laptop"))
                assertTrue(notice.displayMessage().endsWith(textSharePreview(body)))
                assertTrue(textSharePreview(body).endsWith("…") && textSharePreview(body).length <= 81)
                assertTrue(notice.metadata.values.none { it.contains("原文") })
                assertEquals(attempt, reads)
                assertNull(request.body.value)
                assertFalse(sent.isCompleted)
                request.open()
                request.open()
                withTimeout(10_000) { request.status.first { it == TextShareStatus.Ready } }
                assertEquals(body, request.body.value)
                assertEquals(attempt + 1, reads)
                assertTrue(devices.loadDeviceMessagePage("sender").isEmpty())
                val action = if (accept) TextShareAction.Copy else TextShareAction.Reject
                request.respond(action)
                request.respond(TextShareAction.View)
                val result = sent.await()
                val completed = withTimeout(10_000) { devices.textShares.completions.first() }
                assertEquals(action, completed.action)
                assertEquals(request.requestId, completed.requestId)
                assertEquals(if (accept) body else null, completed.textToCopy)
                assertTrue(devices.notificationState.notifications.isEmpty())
                assertNull(devices.notificationState.findByRequestId(request.requestId))
                assertNull(request.body.value)
                assertTrue(devices.textShares.incoming.value.isEmpty())
                if (accept) {
                    result.getOrThrow()
                    assertEquals(TextShareStatus.Received, request.status.value)
                } else {
                    assertTrue(result.isFailure)
                    assertEquals(TextShareStatus.Rejected, request.status.value)
                    assertEquals(DeviceMessageStatus.Failed, devices.loadDeviceMessagePage(peer.id).first().status)
                    assertTrue(devices.loadDeviceMessagePage("sender").isEmpty())
                }
            }
            assertEquals(2, reads)
            assertEquals(body, devices.loadDeviceMessagePage("sender").single().body)
            assertEquals(DeviceMessageStatus.Delivered, devices.loadDeviceMessagePage(peer.id).first().status)
            assertTrue(devices.deviceMessageLiveEndpoints.value.isEmpty())
            assertTrue(devices.shares.isEmpty() && devices.allowDeviceShareConnection.isEmpty())

            val rules = database.deviceReceiveShareQueries
            assertEquals(DeviceConnectType.WAITING, rules.selectById("sender").executeAsOneOrNullAwait()?.connectionType)
            rules.updateConnectionTypeAndPathById(DeviceConnectType.WAITING, "/files", "sender")
            val viewed = async { sender.send(peer, "open directly") }
            val preview = withTimeout(10_000) { devices.textShares.incoming.first { it.isNotEmpty() }.single() }
            preview.respond(TextShareAction.View)
            val open = withTimeout(10_000) { devices.textShares.completions.first() }
            assertEquals(TextShareAction.View, open.action)
            assertEquals("sender", open.deviceId)
            assertNull(open.textToCopy)
            assertEquals("open directly", devices.loadDeviceMessagePage("sender").first().body)
            assertTrue(devices.notificationState.notifications.isEmpty())
            viewed.await()
            val direct = async { sender.send(peer, "quick") }
            val quick = withTimeout(10_000) { devices.textShares.incoming.first { it.isNotEmpty() }.single() }
            quick.respond(TextShareAction.AutoSave)
            direct.await()
            assertEquals(4, reads)
            assertEquals(DeviceConnectType.AUTO_CONNECT, rules.selectById("sender").executeAsOneOrNullAwait()?.connectionType)
            assertEquals("/files", rules.selectById("sender").executeAsOneOrNullAwait()?.path)
            withTimeout(10_000) { sender.send(peer, "automatic") }
            assertEquals(5, reads)
            assertEquals("automatic", devices.loadDeviceMessagePage("sender").first().body)
            assertTrue(devices.textShares.incoming.value.isEmpty())
            rules.updateConnectionTypeAndPathById(DeviceConnectType.WAITING, "/files", "sender")
            val declined = async { runCatching { sender.send(peer, "declined") } }
            val pending = withTimeout(10_000) { devices.textShares.incoming.first { it.isNotEmpty() }.single() }
            pending.respond(TextShareAction.AlwaysReject)
            assertTrue(declined.await().isFailure)
            assertEquals(TextShareStatus.Rejected, pending.status.value)
            val refused = assertNotNull(rules.selectById("sender").executeAsOneOrNullAwait())
            assertEquals(DeviceConnectType.PERMANENTLY_BANNED, refused.connectionType)
            assertEquals("/files", refused.path)
            assertTrue(withTimeout(10_000) { runCatching { sender.send(peer, "blocked") } }.isFailure)
            assertEquals(5, reads)
            assertEquals(4, devices.loadDeviceMessagePage("sender").size)
            rules.updateConnectionTypeAndPathById(DeviceConnectType.AUTO_CONNECT, "/files", "sender")
            withTimeout(10_000) { sender.send(peer, "enabled in file settings") }
            assertEquals("enabled in file settings", devices.loadDeviceMessagePage("sender").first().body)
            assertEquals(6, reads)
        } finally {
            server.stop()
            devices.stop()
            stopKoin()
            driver.close()
        }
    }

    @Test
    fun textAndAttachmentOutcomesStayIndependentAcrossTwoSessionEndpoints() = runBlocking {
        val root = Files.createTempDirectory("conversation-end-to-end-").toFile()
        val target = root.resolve("received").also { check(it.mkdir()) }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val database = createMcpHttpTestDatabase(driver)
        val settings = MapSettings()
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val tasks = TaskState(
            TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore(),
            TempTaskCleanupStore(root.resolve("cleanup").path),
        )
        stopKoin()
        val app = startKoin {
            modules(module {
                single<SqlDriver> { driver }
                single { database }
                single { tasks }
                single { SettingsState(settings) }
                single { NetworkState(database) }
                single { DeviceState() }
                single { MainState() }
                single { FileRecentState() }
                single { FileBookmarkState(ScopedBookmarkRepository(database)) { get<FileState>().deskType.value } }
                single { NotificationState() }
                single<ShareHistoryStore> { TempShareHistoryStore(root.resolve("history").path) }
                single { FileState().also { it.mainScope.cancel() } }
            })
        }
        val devices = app.koin.get<DeviceState>()
        try {
            val clientId = DeviceMessageEndpointIdentity("server", DeviceMessageTransport.Session, "local-client")
            val serverId = DeviceMessageEndpointIdentity("client", DeviceMessageTransport.Session, "local-server")
            for ((id, mode) in mapOf("client" to DeviceConnectType.AUTO_CONNECT, "server" to DeviceConnectType.APPROVED)) {
                database.deviceQueries.insert(id, id, "", 0L, DeviceType.JVM)
                database.deviceReceiveShareQueries.insert(id, mode, target.path)
                // The production save path falls back to the user's home if either join row is missing.
                check(devices.resolveDeviceShareSavePath(id, null) == target.path)
            }
            val bytes = ByteArray(256 * 1024) { (it % 181).toByte() }
            val source = root.resolve("same.txt").apply { writeBytes(bytes) }
            val original = target.resolve(source.name).apply { writeText("keep me") }
            val file = FileUtils.getFile(FileAccessPermission.Allowed, source.path).getOrThrow()
                .withCopy(protocol = FileProtocol.Local, protocolId = "")
            val transfers = devices.conversationTransfers
            val registry = devices.deviceMessageEndpointRegistry

            suspend fun bind(peer: DeviceSessionPeer, id: DeviceMessageEndpointIdentity, server: Boolean): DeviceAttachmentSession {
                val session = DeviceAttachmentSession(
                    id, registry, peer.connection, this, DeviceSessionWindowPlan.fromMemory(), peer::rpc,
                ) { true }
                peer.attachments = session
                val messages = DeviceSessionMessageHandler(id, devices.incomingDeviceMessageCoordinator)
                peer.setRequestHandler { request ->
                    if (request.method in attachmentMethods) session.handle(request, server) else messages.handle(request)
                }
                peer.setStreamOpenHandler(messages)
                registry.register(DeviceMessageLiveEndpoint(id, SessionDeviceMessageClient(peer, id)) { true })
                return session
            }

            suspend fun find(peer: String, direction: DeviceMessageDirection): DeviceAttachment =
                devices.loadDeviceMessagePage(peer).single { it.direction == direction && it.attachment != null }.attachment!!

            withTimeout(30_000) {
                lateinit var disconnected: DeviceAttachment
                DeviceSessionPeerTestPair().use { client, server ->
                    val session = bind(client, clientId, false)
                    bind(server, serverId, true)
                    session.subscribe()
                    val body = "  original\nhttps://example.test/a?key=value  "
                    val sent = devices.sendDeviceMessage(clientId, body).getOrThrow()
                    assertEquals(DeviceMessageStatus.Delivered, sent.status)
                    val received = devices.loadDeviceMessagePage("client").single()
                    assertEquals(body, received.body)
                    assertEquals(sent.messageId, received.messageId)
                    assertEquals(DeviceMessageDirection.Incoming, received.direction)

                    transfers.send(serverId, listOf(file))
                    val pending = find("server", DeviceMessageDirection.Incoming)
                    assertEquals(DeviceAttachmentStatus.Waiting, pending.status)
                    assertNull(pending.localPath)
                    withContext(Dispatchers.Main) { transfers.view("server", pending) }
                    val viewed = find("server", DeviceMessageDirection.Incoming)
                    assertEquals(DeviceAttachmentStatus.Viewed, viewed.status)
                    assertEquals(DeviceAttachmentStatus.Viewed, find("client", DeviceMessageDirection.Outgoing).status)
                    assertNull(viewed.localPath)
                    withContext(Dispatchers.Main) { transfers.reject("server", viewed) }
                    assertEquals(DeviceAttachmentStatus.Rejected, find("client", DeviceMessageDirection.Outgoing).status)
                    assertEquals(listOf(source.name), target.list()!!.toList())

                    // 占用串行队列，让确认、暂停和恢复不依赖本机复制速度。
                    val gate = CompletableDeferred<Unit>()
                    val blocker = Task(taskType = TaskType.Copy, status = StatusEnum.LOADING)
                    tasks.addOrUpdate(blocker)
                    tasks.registerTaskHandler(blocker) { gate.await() }
                    transfers.send(clientId, listOf(file))
                    while (find("server", DeviceMessageDirection.Outgoing).status == DeviceAttachmentStatus.Waiting) delay(20)
                    val queued = find("client", DeviceMessageDirection.Incoming)
                    assertEquals(DeviceAttachmentStatus.Saving, queued.status)
                    assertEquals(listOf(source.name), target.list()!!.toList())
                    val task = checkNotNull(tasks.getTask(checkNotNull(queued.taskKey)))
                    tasks.requestPause(task)
                    while (find("server", DeviceMessageDirection.Outgoing).status != DeviceAttachmentStatus.Paused) delay(20)
                    assertEquals(DeviceAttachmentStatus.Paused, find("client", DeviceMessageDirection.Incoming).status)
                    tasks.requestResume(checkNotNull(tasks.getTask(task.key)))
                    gate.complete(Unit)
                    var receipt = find("server", DeviceMessageDirection.Outgoing)
                    while (receipt.status in setOf(DeviceAttachmentStatus.Paused, DeviceAttachmentStatus.Saving)) {
                        delay(20)
                        receipt = find("server", DeviceMessageDirection.Outgoing)
                    }
                    assertEquals(DeviceAttachmentStatus.Saved, receipt.status)
                    assertTrue(receipt.sequence >= 2)
                    assertEquals(bytes.size.toLong(), receipt.bytesTransferred)
                    assertEquals(source.path, receipt.localPath)
                    assertNull(receipt.taskKey)
                    val saved = find("client", DeviceMessageDirection.Incoming)
                    assertEquals(receipt.itemId, saved.itemId)
                    assertNotNull(saved.taskKey)
                    val copy = File(assertNotNull(saved.localPath))
                    assertEquals(target.canonicalFile, copy.canonicalFile.parentFile)
                    assertNotEquals(original, copy)
                    assertContentEquals(bytes, copy.readBytes())
                    assertEquals("keep me", original.readText())
                    assertEquals(DeviceAttachmentStatus.Rejected, find("client", DeviceMessageDirection.Outgoing).status)
                    assertEquals(body, devices.loadDeviceMessagePage("server").single { it.attachment == null }.body)

                    val secondGate = CompletableDeferred<Unit>()
                    val next = Task(taskType = TaskType.Copy, status = StatusEnum.LOADING)
                    tasks.addOrUpdate(next)
                    tasks.registerTaskHandler(next) { secondGate.await() }
                    val other = root.resolve("cancel.txt").apply { writeText("never write") }
                    transfers.send(clientId, listOf(FileUtils.getFile(FileAccessPermission.Allowed, other.path).getOrThrow()))
                    suspend fun cancelledItem(peer: String) = devices.loadDeviceMessagePage(peer)
                        .mapNotNull { it.attachment }.single { it.name == other.name }
                    while (cancelledItem("client").taskKey == null) delay(20)
                    tasks.requestCancel(checkNotNull(tasks.getTask(checkNotNull(cancelledItem("client").taskKey))))
                    while (cancelledItem("server").status != DeviceAttachmentStatus.Cancelled) delay(20)
                    secondGate.complete(Unit)
                    assertEquals(DeviceAttachmentStatus.Cancelled, cancelledItem("client").status)
                    assertFalse(target.resolve(other.name).exists())

                    val selected = listOf(transfers.localFile(saved))
                    transfers.send(serverId, selected, forwarded = saved)
                    disconnected = devices.loadDeviceMessagePage("server").mapNotNull { it.attachment }
                        .single { it.status == DeviceAttachmentStatus.Waiting }
                    assertNotEquals(saved.batchId, disconnected.batchId)
                    assertEquals(DeviceAttachmentStatus.Waiting, withContext(Dispatchers.Main) {
                        transfers.displayStatus("server", disconnected, false, registry.attachmentSessions.value.keys)
                    })
                    val modified = Files.getLastModifiedTime(copy.toPath())
                    copy.writeBytes(ByteArray(bytes.size))
                    Files.setLastModifiedTime(copy.toPath(), modified)
                    assertFailsWith<IllegalArgumentException> {
                        transfers.send(serverId, selected, forwarded = saved)
                    }
                    registry.unregister(clientId)
                    registry.unregister(serverId)
                }
                // 模拟接收方已完成保存但发送方断线、没有收到最终回执。
                val batch = newDeviceMessageId()
                val pending = DeviceAttachment(batch, newDeviceMessageId(), "pending.jpg", 18L)
                val failed = pending.copy(itemId = newDeviceMessageId(), name = "other.jpg")
                val store = devices.deviceMessageStore
                val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
                store.insertAttachments("server", DeviceMessageDirection.Outgoing, listOf(pending, failed), now)
                store.insertAttachments("client", DeviceMessageDirection.Incoming, listOf(pending, failed), now)
                val paused = pending.copy(status = DeviceAttachmentStatus.Paused, sequence = 2, bytesTransferred = 10)
                assertTrue(store.updateAttachment("server", DeviceMessageDirection.Outgoing, paused))
                val complete = pending.copy(status = DeviceAttachmentStatus.Saved, sequence = 4, bytesTransferred = 18)
                assertTrue(store.updateAttachment("client", DeviceMessageDirection.Incoming, complete))
                assertTrue(store.updateAttachment("client", DeviceMessageDirection.Incoming,
                    failed.copy(status = DeviceAttachmentStatus.Failed, sequence = 1)))
                val reconnect = clientId.copy(connectionId = "reconnected-client")
                val remote = serverId.copy(connectionId = "reconnected-server")
                DeviceSessionPeerTestPair().use { client, server ->
                    val session = bind(client, reconnect, false)
                    bind(server, remote, true)
                    session.subscribe()
                    while (store.reconcileAttachments("server").isNotEmpty()) delay(20)
                    val entries = store.page("server", 10).mapNotNull { it.attachment }.filter { it.batchId == batch }
                    assertEquals(setOf(DeviceAttachmentStatus.Failed, DeviceAttachmentStatus.Saved),
                        entries.map { it.status }.toSet())
                    assertEquals(2, entries.size)
                    withContext(Dispatchers.Main) {
                        val endpoints = registry.attachmentSessions.value.keys
                        assertEquals(DeviceAttachmentStatus.Unconfirmed,
                            transfers.displayStatus("server", disconnected, false, endpoints))
                        assertEquals(DeviceAttachmentStatus.Unconfirmed,
                            transfers.displayStatus("client", disconnected, true, endpoints))
                        assertEquals(DeviceAttachmentStatus.Saved,
                            transfers.displayStatus("server", complete, true, endpoints))
                    }
                    registry.unregister(reconnect)
                    registry.unregister(remote)
                }
            }
        } finally {
            devices.stop()
            tasks.stop()
            stopKoin()
            driver.close()
            root.deleteRecursively()
        }
        Unit
    }
}
