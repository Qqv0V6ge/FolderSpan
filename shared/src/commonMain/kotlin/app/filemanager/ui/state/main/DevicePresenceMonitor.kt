package app.filemanager.ui.state.main

import app.filemanager.extensions.isSame24Subnet
import app.filemanager.getSocketDevice
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.utils.serializer.SocketDeviceSerializer
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.time.Clock

class DevicePresenceMonitor(
    private val scope: CoroutineScope,
    private val client: HttpClient,
    private val config: Config = Config(),
    private val getProbeTargets: suspend () -> List<ProbeTarget>,
    private val onStale: suspend (Set<String>) -> Unit,
) {
    data class Config(
        val checkIntervalMs: Long = 10_000L,
        val staleAfterMs: Long = 30_000L,
        val probeConcurrency: Int = 16,
    )

    data class ProbeTarget(
        val id: String,
        val host: String,
        val port: Int,
    )

    private val lastSeenAtMutex = Mutex()
    private val lastSeenAtMs = mutableMapOf<String, Long>()
    private var monitorJob: Job? = null

    fun start() {
        monitorJob?.cancel()
        monitorJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(config.checkIntervalMs)
                prune()
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    suspend fun markSeen(deviceId: String, atMs: Long = Clock.System.now().toEpochMilliseconds()) {
        lastSeenAtMutex.withLock { lastSeenAtMs[deviceId] = atMs }
    }

    suspend fun forget(deviceId: String) {
        lastSeenAtMutex.withLock { lastSeenAtMs.remove(deviceId) }
    }

    private suspend fun prune() {
        val now = Clock.System.now().toEpochMilliseconds()
        val targets = getProbeTargets()
        if (targets.isEmpty()) return

        val results = coroutineScope {
            targets.chunked(config.probeConcurrency).flatMap { chunk ->
                chunk.map { target ->
                    async(Dispatchers.Default) { target to probeAlive(target.host, target.port) }
                }.awaitAll()
            }
        }

        val staleIds = mutableSetOf<String>()
        for ((target, alive) in results) {
            if (alive) {
                lastSeenAtMutex.withLock { lastSeenAtMs[target.id] = now }
                continue
            }

            val lastSeen = lastSeenAtMutex.withLock { lastSeenAtMs[target.id] }
            if (lastSeen == null) {
                lastSeenAtMutex.withLock { lastSeenAtMs[target.id] = now }
                continue
            }
            if (now - lastSeen >= config.staleAfterMs) {
                staleIds.add(target.id)
            }
        }

        if (staleIds.isEmpty()) return
        onStale(staleIds)
        lastSeenAtMutex.withLock { staleIds.forEach(lastSeenAtMs::remove) }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun probeAlive(host: String, port: Int): Boolean {
        if (host.isBlank()) return false

        val requestDevice = getSocketDevice().apply {
            if (!this.host.isSame24Subnet(host)) {
                val candidate = getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull { it.isSame24Subnet(host) }
                if (candidate != null) this.host = candidate
            }
        }

        return try {
            val response = client.post {
                url {
                    this.host = host
                    path("/ping")
                    this.port = port
                }
                contentType(ContentType.Application.ProtoBuf)
                setBody(ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), requestDevice))
            }
            if (!response.status.isSuccess()) return false

            val bytes = response.bodyAsBytes()
            if (bytes.isEmpty()) return false
            runCatching { ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), bytes) }.isSuccess
        } catch (_: Exception) {
            false
        }
    }
}
