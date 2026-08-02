package com.folderspan.pro.domain.usecase

import com.folderspan.db.FolderSpanDatabase
import com.folderspan.pro.domain.model.*
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DevicePermissionState
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.device.DeviceSettingsState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.SyncTaskStore
import com.folderspan.ui.state.main.WebRtcRoomState
import com.folderspan.service.webrtc.signaling.isSecureWebRtcSignalingUrl
import com.folderspan.utils.SymmetricCrypto
import com.folderspan.utils.executeAsListAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject

class DefaultConfigurationSnapshots(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    },
) : KoinComponent {
    private val database by inject<FolderSpanDatabase>()
    private val deviceCertificateState by inject<DeviceCertificateState>()
    private val syncTaskStore by inject<SyncTaskStore>()

    val providers: List<ConfigurationSnapshotProvider> by lazy {
        listOf(
            DeviceConfigurationSnapshotProvider(database, json),
            RoleConfigurationSnapshotProvider(database, deviceCertificateState, json),
            NetworkDrivesConfigurationSnapshotProvider(database, json),
            WebRtcRoomsConfigurationSnapshotProvider(database, json),
            SyncTasksConfigurationSnapshotProvider(syncTaskStore, json),
        )
    }
}

class DeviceConfigurationSnapshotProvider(
    private val database: FolderSpanDatabase,
    private val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
) : ConfigurationSnapshotProvider, KoinComponent {
    override val key: String = ProConfigurationSnapshotKeys.DEVICES

    override suspend fun read(): JsonElement = withContext(Dispatchers.Default) {
        json.encodeToJsonElement(
            DeviceConfigurationSnapshot(
                devices = database.deviceQueries.queryAll().executeAsListAwait().map { item ->
                    DeviceSnapshotItem(
                        id = item.id,
                        name = item.name,
                        host = item.host.orEmpty(),
                        port = item.port ?: 0L,
                        type = item.type,
                        hasRemarks = item.hasRemarks ?: false,
                    )
                },
                // Connection approvals, assigned roles, receive-share approvals, and local
                // destinations are local security decisions. They must never leave the
                // device through configuration sync.
                connections = emptyList(),
                receiveShares = emptyList(),
            ),
        )
    }

    override suspend fun apply(value: JsonElement) {
        val snapshot = runCatching { json.decodeFromJsonElement<DeviceConfigurationSnapshot>(value) }.getOrNull() ?: return
        withContext(Dispatchers.Default) {
            database.transaction {
                database.deviceQueries.queryAll().executeAsList().forEach { item ->
                    database.deviceQueries.deleteById(item.id)
                }
                snapshot.devices.forEach { item ->
                    database.deviceQueries.insert(
                        id = item.id,
                        name = item.name,
                        host = item.host,
                        port = item.port,
                        type = item.type,
                    )
                    database.deviceQueries.updateHasRemarksById(item.hasRemarks, item.id)
                }
            }
        }
        optionalKoin<DeviceSettingsState>()?.refresh()
    }
}

class RoleConfigurationSnapshotProvider(
    private val database: FolderSpanDatabase,
    private val deviceCertificateState: DeviceCertificateState,
    private val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
) : ConfigurationSnapshotProvider, KoinComponent {
    override val key: String = ProConfigurationSnapshotKeys.ROLES

    override suspend fun read(): JsonElement = withContext(Dispatchers.Default) {
        json.encodeToJsonElement(
            RoleConfigurationSnapshot(
                roles = database.deviceRoleQueries.selectAll().executeAsListAwait().map { item ->
                    RoleSnapshotItem(
                        id = item.id,
                        name = item.name,
                        comment = item.comment,
                        sortOrder = item.sortOrder,
                    )
                },
                permissions = database.devicePermissionQueries.select().executeAsListAwait().map { item ->
                    DevicePermissionSnapshotItem(
                        id = item.id,
                        path = item.path,
                        useAll = item.useAll,
                        read = item.read,
                        write = item.write,
                        remove = item.remove,
                        rename = item.rename,
                        sortOrder = item.sortOrder,
                        comment = item.comment,
                    )
                },
                rolePermissions = database.deviceRoleDevicePermissionQueries.queryAll().executeAsListAwait().map { item ->
                    RolePermissionLinkSnapshotItem(
                        deviceRoleId = item.deviceRoleId,
                        devicePermissionId = item.devicePermissionId,
                    )
                },
            ),
        )
    }

    override suspend fun apply(value: JsonElement) {
        val snapshot = runCatching { json.decodeFromJsonElement<RoleConfigurationSnapshot>(value) }.getOrNull() ?: return
        if (snapshot.roles.isEmpty() && snapshot.permissions.isEmpty() && snapshot.rolePermissions.isEmpty()) return
        deviceCertificateState.withRoleConfigurationChange {
            withContext(Dispatchers.Default) {
                database.transaction {
                    database.deviceRoleDevicePermissionQueries.deleteAll()
                    database.deviceRoleQueries.deleteAll()
                    database.devicePermissionQueries.deleteAll()
                    snapshot.roles.forEach { item ->
                        database.deviceRoleQueries.insertWithId(
                            id = item.id,
                            name = item.name,
                            comment = item.comment,
                            sortOrder = item.sortOrder,
                        )
                    }
                    snapshot.permissions.forEach { item ->
                        database.devicePermissionQueries.insertWithId(
                            id = item.id,
                            path = item.path,
                            useAll = item.useAll,
                            read = item.read,
                            write = item.write,
                            remove = item.remove,
                            rename = item.rename,
                            sortOrder = item.sortOrder,
                            comment = item.comment,
                        )
                    }
                    snapshot.rolePermissions.forEach { item ->
                        database.deviceRoleDevicePermissionQueries.insert(
                            deviceRoleId = item.deviceRoleId,
                            devicePermissionId = item.devicePermissionId,
                        )
                    }
                }
            }
        }
        optionalKoin<DeviceRoleState>()?.refresh()
        optionalKoin<DevicePermissionState>()?.refresh()
    }
}

class NetworkDrivesConfigurationSnapshotProvider(
    private val database: FolderSpanDatabase,
    private val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
    private val codec: NetworkConfigurationSnapshotCodec = NetworkConfigurationSnapshotCodec(),
) : AccountProtectedConfigurationSnapshotProvider, KoinComponent {
    override val key: String = ProConfigurationSnapshotKeys.NETWORKS

    override suspend fun read(): JsonElement = withContext(Dispatchers.Default) {
        val networks = database.networkDriveQueries.selectAll().executeAsListAwait().mapNotNull { item ->
            runCatching {
                EncryptedNetworkSnapshotItem(
                    name = item.name,
                    protocol = item.protocol,
                    host = item.host,
                    username = item.username,
                    encryptedPassword = item.password,
                    pathSeparator = item.pathSeparator,
                    pinned = item.pinned != 0L,
                    encryptedExtras = item.extras,
                )
            }.getOrNull()
        }
        json.encodeToJsonElement(codec.encode(networks))
    }

    override suspend fun apply(value: JsonElement) {
        val snapshot = runCatching { json.decodeFromJsonElement<NetworkConfigurationSnapshot>(value) }.getOrNull() ?: return
        val networks = codec.decode(snapshot)
        withContext(Dispatchers.Default) {
            database.transaction {
                database.networkDriveQueries.deleteAll()
                networks.forEach { item ->
                    database.networkDriveQueries.insert(
                        name = item.name,
                        protocol = item.protocol,
                        host = item.host,
                        username = item.username,
                        password = item.encryptedPassword,
                        pathSeparator = item.pathSeparator,
                        pinned = if (item.pinned) 1L else 0L,
                        extras = item.encryptedExtras,
                    )
                }
            }
        }
        optionalKoin<NetworkState>()?.reloadPersisted()
    }

    override suspend fun readForAccountSync(): JsonElement = withContext(Dispatchers.Default) {
        val snapshot = PortableNetworkConfigurationSnapshot(
            networks = database.networkDriveQueries.selectAll().executeAsListAwait().map { item ->
                PortableNetworkSnapshotItem(
                    name = item.name,
                    protocol = item.protocol,
                    host = item.host,
                    username = item.username,
                    password = decryptLocalString(item.password),
                    pathSeparator = item.pathSeparator,
                    pinned = item.pinned != 0L,
                    extras = if (item.extras.isEmpty()) {
                        ""
                    } else {
                        Base64.encode(SymmetricCrypto.decrypt(item.extras))
                    },
                )
            },
        )
        json.encodeToJsonElement(snapshot)
    }

    override suspend fun applyFromAccountSync(value: JsonElement): Boolean {
        val snapshot = runCatching {
            json.decodeFromJsonElement<PortableNetworkConfigurationSnapshot>(value)
        }.getOrNull()?.takeIf { it.version == ACCOUNT_SYNC_SNAPSHOT_VERSION } ?: return false
        val encrypted = runCatching {
            snapshot.networks.map { item ->
                EncryptedNetworkSnapshotItem(
                    name = item.name,
                    protocol = item.protocol,
                    host = item.host,
                    username = item.username,
                    encryptedPassword = encryptLocalString(item.password),
                    pathSeparator = item.pathSeparator,
                    pinned = item.pinned,
                    encryptedExtras = if (item.extras.isBlank()) {
                        ByteArray(0)
                    } else {
                        SymmetricCrypto.encrypt(Base64.decode(item.extras))
                    },
                )
            }
        }.getOrNull() ?: return false
        apply(json.encodeToJsonElement(codec.encode(encrypted)))
        return true
    }
}

class WebRtcRoomsConfigurationSnapshotProvider(
    private val database: FolderSpanDatabase,
    private val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
) : AccountProtectedConfigurationSnapshotProvider, KoinComponent {
    override val key: String = ProConfigurationSnapshotKeys.WEB_RTC_ROOMS

    override suspend fun read(): JsonElement = withContext(Dispatchers.Default) {
        json.encodeToJsonElement(
            WebRtcRoomConfigurationSnapshot(
                rooms = database.webRtcRoomQueries.selectAll().executeAsListAwait()
                    .filter { item -> isSecureWebRtcSignalingUrl(item.wssUrl) }
                    .map { item ->
                        WebRtcRoomSnapshotItem(
                            name = item.name,
                            wssUrl = item.wssUrl,
                            roomId = item.roomId,
                            stunUrl = item.stunUrl,
                            turnUrl = item.turnUrl,
                            turnUsername = item.turnUsername,
                            encryptedTurnPassword = item.turnPassword,
                            source = com.folderspan.data.main.webrtc.WebRtcRoomSource.valueOf(item.source),
                            pinned = item.pinned != 0L,
                            sortOrder = item.sortOrder,
                            createdAt = item.createdAt,
                            updatedAt = item.updatedAt,
                        )
                    },
            ),
        )
    }

    override suspend fun apply(value: JsonElement) {
        val snapshot = runCatching { json.decodeFromJsonElement<WebRtcRoomConfigurationSnapshot>(value) }.getOrNull() ?: return
        withContext(Dispatchers.Default) {
            database.transaction {
                database.webRtcRoomQueries.selectAll().executeAsList().forEach { item ->
                    database.webRtcRoomQueries.deleteById(item.id)
                }
                snapshot.rooms
                    .filter { item -> isSecureWebRtcSignalingUrl(item.wssUrl) }
                    .forEachIndexed { index, item ->
                        database.webRtcRoomQueries.insert(
                            name = item.name,
                            wssUrl = item.wssUrl,
                            roomId = item.roomId,
                            stunUrl = item.stunUrl,
                            turnUrl = item.turnUrl,
                            turnUsername = item.turnUsername,
                            turnPassword = item.encryptedTurnPassword,
                            source = item.source.name,
                            pinned = if (item.pinned) 1L else 0L,
                            sortOrder = item.sortOrder.takeIf { it > 0L } ?: index.toLong(),
                            createdAt = item.createdAt,
                            updatedAt = item.updatedAt,
                        )
                    }
            }
        }
        optionalKoin<WebRtcRoomState>()?.refreshRooms()
    }

    override suspend fun readForAccountSync(): JsonElement = withContext(Dispatchers.Default) {
        val snapshot = PortableWebRtcRoomConfigurationSnapshot(
            rooms = database.webRtcRoomQueries.selectAll().executeAsListAwait()
                .filter { item -> isSecureWebRtcSignalingUrl(item.wssUrl) }
                .map { item ->
                    PortableWebRtcRoomSnapshotItem(
                        name = item.name,
                        wssUrl = item.wssUrl,
                        roomId = item.roomId,
                        stunUrl = item.stunUrl,
                        turnUrl = item.turnUrl,
                        turnUsername = item.turnUsername,
                        turnPassword = decryptLocalString(item.turnPassword),
                        source = com.folderspan.data.main.webrtc.WebRtcRoomSource.valueOf(item.source),
                        pinned = item.pinned != 0L,
                        sortOrder = item.sortOrder,
                        createdAt = item.createdAt,
                        updatedAt = item.updatedAt,
                    )
                },
        )
        json.encodeToJsonElement(snapshot)
    }

    override suspend fun applyFromAccountSync(value: JsonElement): Boolean {
        val snapshot = runCatching {
            json.decodeFromJsonElement<PortableWebRtcRoomConfigurationSnapshot>(value)
        }.getOrNull()?.takeIf { it.version == ACCOUNT_SYNC_SNAPSHOT_VERSION } ?: return false
        val localSnapshot = runCatching {
            WebRtcRoomConfigurationSnapshot(
                rooms = snapshot.rooms
                    .filter { item -> isSecureWebRtcSignalingUrl(item.wssUrl) }
                    .map { item ->
                        WebRtcRoomSnapshotItem(
                            name = item.name,
                            wssUrl = item.wssUrl,
                            roomId = item.roomId,
                            stunUrl = item.stunUrl,
                            turnUrl = item.turnUrl,
                            turnUsername = item.turnUsername,
                            encryptedTurnPassword = encryptLocalString(item.turnPassword),
                            source = item.source,
                            pinned = item.pinned,
                            sortOrder = item.sortOrder,
                            createdAt = item.createdAt,
                            updatedAt = item.updatedAt,
                        )
                    },
            )
        }.getOrNull() ?: return false
        apply(json.encodeToJsonElement(localSnapshot))
        return true
    }
}

class SyncTasksConfigurationSnapshotProvider(
    private val store: SyncTaskStore,
    private val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
) : ConfigurationSnapshotProvider, KoinComponent {
    override val key: String = ProConfigurationSnapshotKeys.SYNC_TASKS

    override suspend fun read(): JsonElement = withContext(Dispatchers.Default) {
        json.encodeToJsonElement(
            SyncTasksConfigurationSnapshot(
                tasks = store.loadTasks().map { task ->
                    task.copy(
                        lastRunAt = 0,
                        nextRunAt = 0,
                        lastStatus = com.folderspan.ui.state.main.SyncRunStatus.Idle,
                        lastMessage = "",
                    )
                },
            ),
        )
    }

    override suspend fun apply(value: JsonElement) {
        val snapshot = runCatching { json.decodeFromJsonElement<SyncTasksConfigurationSnapshot>(value) }.getOrNull() ?: return
        withContext(Dispatchers.Default) {
            store.loadTasks().forEach { task ->
                store.deleteTask(task.id)
            }
            snapshot.tasks.forEach { task ->
                store.saveTask(
                    task.copy(
                        lastRunAt = 0,
                        nextRunAt = 0,
                        lastStatus = com.folderspan.ui.state.main.SyncRunStatus.Idle,
                        lastMessage = "",
                    ),
                )
            }
        }
        optionalKoin<SyncState>()?.reloadTasksFromStore()
    }
}

private inline fun <reified T : Any> KoinComponent.optionalKoin(): T? =
    runCatching { get<T>() }.getOrNull()

private fun decryptLocalString(value: String): String =
    if (value.isBlank()) "" else SymmetricCrypto.decrypt(value)

private fun encryptLocalString(value: String): String =
    if (value.isBlank()) "" else SymmetricCrypto.encrypt(value)

private const val ACCOUNT_SYNC_SNAPSHOT_VERSION = 2
