package com.folderspan.service.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteStorageHttpSecurityTest {
    @Test
    fun s3AndWebDavProductionClientsApplyRedirectPolicy() {
        val root = projectRoot()
        val s3Source = Files.readString(
            root.resolve("core/src/commonMain/kotlin/com/folderspan/service/network/KtorS3NetworkClient.kt")
        )
        val webDavSource = Files.readString(
            root.resolve("core/src/commonMain/kotlin/com/folderspan/service/network/WebDavNetworkClient.kt")
        )

        assertEquals(1, s3Source.countOccurrences("applyRemoteStorageHttpSecurity()"))
        assertEquals(1, webDavSource.countOccurrences("applyRemoteStorageHttpSecurity()"))
    }

    @Test
    fun remoteStorageClientDoesNotFollowServerSelectedRedirect() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            requestedHosts += request.url.host
            respond(
                content = ByteReadChannel(byteArrayOf()),
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "https://127.0.0.1/internal"),
            )
        }
        val client = HttpClient(engine) {
            applyRemoteStorageHttpSecurity()
        }

        client.use { httpClient ->
            val response = httpClient.get("https://storage.example/file")

            assertEquals(HttpStatusCode.Found, response.status)
        }
        assertEquals(listOf("storage.example"), requestedHosts)
    }

    @Test
    fun remoteStorageClientPreservesNormalSuccessfulRequests() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            requestedHosts += request.url.host
            respond(
                content = ByteReadChannel("ok"),
                status = HttpStatusCode.OK,
            )
        }
        val client = HttpClient(engine) {
            applyRemoteStorageHttpSecurity()
        }

        client.use { httpClient ->
            val response = httpClient.get("https://storage.example/file")

            assertEquals(HttpStatusCode.OK, response.status)
        }
        assertEquals(listOf("storage.example"), requestedHosts)
    }

    private fun String.countOccurrences(value: String): Int =
        windowed(value.length).count { item -> item == value }

    private fun projectRoot(): Path {
        var current: Path? = Path.of("").toAbsolutePath()
        while (current != null) {
            if (Files.exists(current.resolve("settings.gradle.kts"))) return current
            current = current.parent
        }
        error("Could not locate project root")
    }
}
