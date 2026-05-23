package app.filemanager.ui.state.main

import app.filemanager.extensions.isSame24Subnet
import app.filemanager.getSocketDevice
import app.filemanager.service.data.DISCOVERY_PING_HEADER
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.client.createDiscoveryNoProxyHttpClient
import app.filemanager.service.http.client.createPinnedNoProxyHttpClient
import app.filemanager.service.http.client.httpsPortOrFallback
import app.filemanager.service.http.client.normalizedTlsFingerprint
import app.filemanager.service.http.server.SocketClientIPEnum
import app.filemanager.service.http.server.getAllIPAddresses
import app.filemanager.service.http.server.getLocalIpv4Set
import app.filemanager.utils.serializer.SocketDeviceSerializer
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf

@OptIn(ExperimentalSerializationApi::class)
/**
 * 探测目标设备是否在线（轻量 Ping）。
 *
 * @param client 复用的 HttpClient
 * @return 返回 true 表示目标可达且响应可解析，否则返回 false
 */
internal suspend fun SocketDevice.probeAlive(client: HttpClient): Boolean {
    val targetHost = host
    val targetPort = httpsPortOrFallback()
    if (targetHost.isBlank()) return false

    val selfDevice = getSocketDevice()
    val localIpSet = getLocalIpv4Set(listOf(selfDevice.host))
    if (id == selfDevice.id || targetHost in localIpSet) {
        // 跳过本机/本地地址，避免自检导致自 Ping。
        return false
    }

    val requestDevice = selfDevice.apply {
        if (!this.host.isSame24Subnet(targetHost)) {
            val candidate = getAllIPAddresses(SocketClientIPEnum.IPV4_UP).firstOrNull { item ->  item.isSame24Subnet(targetHost) }
            if (candidate != null) this.host = candidate
        }
    }

    val probeClient = normalizedTlsFingerprint()
        .takeIf { item -> item.isNotBlank() }
        ?.let { fingerprint ->
            createPinnedNoProxyHttpClient(fingerprint) {
                expectSuccess = false
                install(HttpTimeout) {
                    requestTimeoutMillis = 1000
                    connectTimeoutMillis = 1000
                    socketTimeoutMillis = 1000
                }
            }
        }
        ?: createDiscoveryNoProxyHttpClient {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 1000
                connectTimeoutMillis = 1000
                socketTimeoutMillis = 1000
            }
        }

    return try {
        val response = probeClient.post {
            url {
                protocol = URLProtocol.HTTPS
                host = targetHost
                path("/ping")
                port = targetPort
            }
            contentType(ContentType.Application.ProtoBuf)
            header(DISCOVERY_PING_HEADER, "true")
            setBody(ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), requestDevice))
        }

        if (!response.status.isSuccess()) return false
        val bytes = response.bodyAsBytes()
        if (bytes.isEmpty()) return false
        runCatching { ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), bytes) }.isSuccess
    } catch (_: Exception) {
        false
    } finally {
        runCatching { probeClient.close() }
    }
}
