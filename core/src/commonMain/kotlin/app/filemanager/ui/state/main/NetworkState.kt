package app.filemanager.ui.state.main

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.NetworkEntry
import app.filemanager.data.main.network.NetworkShare
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf

class NetworkState(private val database: FileManagerDatabase) {
    private fun defaultPathSeparator(protocol: String): String {
        return if (protocol == "SMB") "\\" else "/"
    }

    private val _isNetworkAdd: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isNetworkAdd: StateFlow<Boolean> = _isNetworkAdd
    fun updateNetworkAdd(value: Boolean) {
        _isNetworkAdd.value = value
    }

    val entries = mutableStateListOf<NetworkEntry>()
    val networks: List<Network>
        get() = entries.map { item -> item.network }
    val connectedEntries = mutableStateListOf<NetworkEntry>()
    val connectedNetworks: List<Network>
        get() = connectedEntries.map { item -> item.network }

    private var hasLoaded = false
    private var nextSessionId = -1L

    private fun nextSessionId(): Long = nextSessionId--

    suspend fun loadPersisted() {
        if (hasLoaded) return
        hasLoaded = true
        reloadPersisted()
    }

    suspend fun reloadPersisted() {
        val saved = try {
            withContext(Dispatchers.Default) {
                database.networkDriveQueries.selectAll().executeAsListAwait()
            }
        } catch (e: Exception) {
            LogKit.w("加载网络磁盘失败: ${e.message}")
            return
        }
        entries.removeAll { item -> item.isPersisted }
        connectedEntries.removeAll { item -> item.isPersisted }
        if (saved.isEmpty()) return
        val newItems = saved.map { item ->
            val extras = decodeExtras(item.extras)
            val password = decodePassword(item.password)
            val network = if (item.protocol == NetworkShare.PROTOCOL) {
                NetworkShare(
                    name = item.name,
                    baseUrl = item.host,
                    password = password,
                    pathSeparator = item.pathSeparator.ifBlank { "/" },
                    username = item.username,
                    pinned = item.pinned != 0L,
                )
            } else {
                Network(
                    name = item.name,
                    pathSeparator = item.pathSeparator.ifBlank { defaultPathSeparator(item.protocol) },
                    protocol = item.protocol,
                    host = item.host,
                    username = item.username,
                    password = password,
                    pinned = item.pinned != 0L,
                    extras = extras
                )
            }
            NetworkEntry(
                id = item.id,
                network = network,
                isPersisted = true
            )
        }
        entries.addAll(newItems)
    }

    suspend fun addNetwork(network: Network, persist: Boolean) {
        val entry = if (persist) {
            val id = insertNetwork(network)
            if (id != null) {
                NetworkEntry(id = id, network = network, isPersisted = true)
            } else {
                NetworkEntry(id = nextSessionId(), network = network, isPersisted = false)
            }
        } else {
            NetworkEntry(id = nextSessionId(), network = network, isPersisted = false)
        }
        entries.add(entry)
        if (entry.isPersisted) {
            SyncSnapshotChangeNotifier.onNetworkConfigurationChanged()
        }
    }

    fun connectEntry(entry: NetworkEntry) {
        if (connectedEntries.any { item -> item.network == entry.network }) return
        connectedEntries.add(entry)
    }

    private fun updateConnectedEntry(oldEntry: NetworkEntry, newEntry: NetworkEntry) {
        val index = connectedEntries.indexOfFirst { item -> item.id == oldEntry.id }
        if (index >= 0) {
            connectedEntries[index] = newEntry
        }
    }

    private fun removeConnectedEntry(entry: NetworkEntry) {
        connectedEntries.removeAll { item -> item.id == entry.id }
    }

    suspend fun updatePersisted(entry: NetworkEntry, persist: Boolean) {
        val index = entries.indexOf(entry)
        if (index < 0) return
        if (entry.isPersisted == persist) return

        val updated = if (persist) {
            val id = insertNetwork(entry.network) ?: return
            entry.copy(id = id, isPersisted = true)
        } else {
            deleteNetwork(entry)
            entry.copy(id = nextSessionId(), isPersisted = false)
        }
        entries[index] = updated
        updateConnectedEntry(entry, updated)
        SyncSnapshotChangeNotifier.onNetworkConfigurationChanged()
    }

    suspend fun removeEntry(entry: NetworkEntry) {
        if (entry.isPersisted) {
            deleteNetwork(entry)
        }
        entries.remove(entry)
        removeConnectedEntry(entry)
        if (entry.isPersisted) {
            SyncSnapshotChangeNotifier.onNetworkConfigurationChanged()
        }
    }

    suspend fun updateEntry(entry: NetworkEntry, network: Network) {
        val index = entries.indexOf(entry)
        if (index < 0) return
        if (entry.isPersisted) {
            try {
                withContext(Dispatchers.Default) {
                    database.networkDriveQueries.updateById(
                        name = network.name,
                        protocol = network.protocol,
                        host = network.host,
                        username = network.username,
                        password = encodePassword(network.password),
                        pathSeparator = network.pathSeparator,
                        pinned = if (network.pinned) 1L else 0L,
                        extras = encodeExtras(network),
                        id = entry.id
                    ).awaitDatabaseReady()
                }
            } catch (e: Exception) {
                LogKit.w("更新网络磁盘失败: ${e.message}")
            }
        }
        val updated = entry.copy(network = network)
        entries[index] = updated
        updateConnectedEntry(entry, updated)
        if (entry.isPersisted) {
            SyncSnapshotChangeNotifier.onNetworkConfigurationChanged()
        }
    }

    private suspend fun insertNetwork(network: Network): Long? {
        return try {
            withContext(Dispatchers.Default) {
                database.networkDriveQueries.insert(
                    name = network.name,
                    protocol = network.protocol,
                    host = network.host,
                    username = network.username,
                    password = encodePassword(network.password),
                    pathSeparator = network.pathSeparator,
                    pinned = if (network.pinned) 1L else 0L,
                    extras = encodeExtras(network)
                ).awaitDatabaseReady()
                database.networkDriveQueries.lastInsertRowId().executeAsOneAwait()
            }
        } catch (e: Exception) {
            LogKit.w("保存网络磁盘失败: ${e.message}")
            null
        }
    }

    private suspend fun deleteNetwork(entry: NetworkEntry) {
        try {
            withContext(Dispatchers.Default) {
                database.networkDriveQueries.deleteById(entry.id).awaitDatabaseReady()
            }
        } catch (e: Exception) {
            LogKit.w("删除网络磁盘失败: ${e.message}")
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun encodeExtras(network: Network): ByteArray {
        val extras = network.extras
        return if (extras == NetworkDriveExtras()) {
            ByteArray(0)
        } else {
            val plain = ProtoBuf.encodeToByteArray(NetworkDriveExtras.serializer(), extras)
            SymmetricCrypto.encrypt(plain)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun decodeExtras(bytes: ByteArray): NetworkDriveExtras {
        if (bytes.isEmpty()) return NetworkDriveExtras()
        val decrypted = SymmetricCrypto.decrypt(bytes)
        return ProtoBuf.decodeFromByteArray(NetworkDriveExtras.serializer(), decrypted)
    }

    private fun encodePassword(password: String): String {
        if (password.isBlank()) return ""
        return SymmetricCrypto.encrypt(password)
    }

    private fun decodePassword(password: String): String {
        if (password.isBlank()) return ""
        return SymmetricCrypto.decrypt(password)
    }
}
