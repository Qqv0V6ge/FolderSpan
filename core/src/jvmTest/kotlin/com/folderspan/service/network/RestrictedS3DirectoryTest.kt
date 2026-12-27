package com.folderspan.service.network

import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.data.main.network.S3DriveExtras
import com.folderspan.data.main.network.StorageContentLocationReference
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestrictedS3DirectoryTest {
    private val aws = "https://s3.us-east-1.amazonaws.com"
    private val root = "/reports"
    private val path = "$root/text.txt"
    private val tag = "\"version-1\""

    private fun config(host: String = aws) = NetworkConnectionConfig(
        NetworkProtocol.S3.name, host, "example-account", "dummy-secret",
        extras = NetworkDriveExtras(s3 = S3DriveExtras(
            bucket = "sample-bucket", region = "us-east-1", endpoint = host, forcePathStyle = true,
        )),
    )

    private class Source(http: HttpClient, config: NetworkConnectionConfig) :
        Network("Demo", "/", config.protocol, config.host, config.username, config.password, extras = config.extras) {
        var transport: StorageProvider = KtorS3NetworkClient(config, http)
        override val client: StorageProvider get() = transport
    }

    private fun headers(length: Long, version: String = tag, range: String? = null): Headers = Headers.build {
        append(HttpHeaders.ContentLength, length.toString())
        append(HttpHeaders.ETag, version)
        range?.let { append(HttpHeaders.ContentRange, it) }
    }

    private fun page(contents: String = "", prefix: String = "reports/", more: Boolean = false) =
        """<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/"><Name>sample-bucket</Name><Prefix>$prefix</Prefix><IsTruncated>$more</IsTruncated>$contents</ListBucketResult>"""

    private fun item(key: String, size: Long = 4) =
        "<Contents><Key>$key</Key><Size>$size</Size><ETag>&quot;version-1&quot;</ETag></Contents>"

    private suspend fun failure(code: String, action: suspend () -> Any?) {
        val error = assertFailsWith<RestrictedNetworkException> { action() }
        assertEquals(code, error.code)
        assertEquals(code, error.message)
        assertNull(error.cause)
    }

    @Test
    fun requiresTheSameUnencryptedHttpsConnectionAndAnExactSafeDirectory() = runBlocking {
        var calls = 0
        HttpClient(MockEngine { calls++; error("unexpected request") }).use { http ->
            val encrypted = config().copy(extras = config().extras.copy(contentEncryption = StorageContentLocationReference()))
            for (bad in listOf(encrypted, config("http://s3.example"), config("https://example.com/api"),
                config("https://user@example.com"), config("https://example.com?token=private"))) {
                assertNull(Source(http, bad).restrictedDirectory(root))
            }
            val source = Source(http, config())
            for (bad in listOf("/", "/reports/*", "/reports/../other", "/reports/", "reports", "/.folderspan-vault")) {
                assertNull(source.restrictedDirectory(bad))
            }
            val directory = assertNotNull(source.restrictedDirectory(root))
            for (bad in listOf("/Reports/a", "/reports-other/a", "$root//a", "$root/../a", "$root/.", "$root/.folderspan-vault",
                "$root/%2Foutside", "$root/a\\b", "$root/\u202e.pdf", "$root/a ", "$root/a\u0000b")) {
                failure("permission_denied") { directory.stat(bad) }
                failure("permission_denied") { directory.create(bad, byteArrayOf()) }
            }
            failure("invalid_argument") { directory.read(path, -1, 1) }
            failure("invalid_argument") { directory.read(path, 0, 1024 * 1024 + 1) }
            failure("resource_exhausted") { directory.create(path, ByteArray(24577)) }
            source.transport = KtorS3NetworkClient(config(), http)
            assertFalse(directory.active)
            failure("not_connected") { directory.list(root) }
            val replacement = assertNotNull(source.restrictedDirectory(root))
            source.close()
            assertFalse(replacement.active)
            assertNull(source.restrictedDirectory(root))
            assertEquals(0, calls)
        }
    }

    @Test
    fun listAndDirectoryStatUseOnlyTheExactPrefixAndNeverFollowCursors() = runBlocking {
        var calls = 0
        val rows = item("reports/", 0) + item("reports/a&amp;B.txt") +
            "<CommonPrefixes><Prefix>reports/team/</Prefix></CommonPrefixes>"
        HttpClient(MockEngine { request ->
            calls++
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("reports/", request.url.parameters["prefix"])
            assertEquals("/", request.url.parameters["delimiter"])
            assertNull(request.url.parameters["continuation-token"])
            val probe = request.url.parameters["max-keys"] == "1"
            respond(page(if (probe) item("reports/a") else rows, more = probe))
        }).use { http ->
            val directory = assertNotNull(Source(http, config()).restrictedDirectory(root))
            val list = directory.list(root)
            assertEquals(listOf("$root/a&B.txt", "$root/team"), list.map { it.path })
            assertEquals(tag, list.first().version)
            assertTrue(list.last().isDirectory)
            assertTrue(directory.stat(root).isDirectory)
            assertEquals(2, calls)
        }
    }

    @Test
    fun rejectsMalformedOverlongAndOutOfScopePagesWithoutPartialResults() = runBlocking {
        var body = ""
        HttpClient(MockEngine { respond(body) }).use { http ->
            val directory = assertNotNull(Source(http, config()).restrictedDirectory(root))
            for (key in listOf("reports2/a", "reports/sub/a", "reports/.folderspan-vault", "reports/%2e%2e", "reports/../a")) {
                body = page(item("reports/safe") + item(key))
                failure("permission_denied") { directory.list(root) }
            }
            for (invalid in listOf(page(item("reports/a"), prefix = "other/"), "<Error>private</Error>",
                page(item("reports/a", -1)), page(item("reports/b")).dropLast(1))) {
                body = invalid
                failure("io_error") { directory.list(root) }
            }
            for (large in listOf(page(item("reports/a"), more = true), "x".repeat(48 * 1024 + 1),
                page((1..129).joinToString("") { item("reports/$it") }))) {
                body = large
                failure("resource_exhausted") { directory.list(root) }
            }
        }
    }

    @Test
    fun rangeReadUsesStrongConditionsAndRequiresTheExactResponse() = runBlocking {
        var responseTag = tag
        var responseRange = "bytes 1-2/4"
        var status = HttpStatusCode.PartialContent
        var headTag = tag
        var gets = 0
        HttpClient(MockEngine { request ->
            assertEquals("/sample-bucket/reports/text.txt", request.url.encodedPath)
            when (request.method) {
                HttpMethod.Head -> respond("", headers = headers(4, headTag))
                HttpMethod.Get -> {
                    gets++
                    assertEquals("bytes=1-2", request.headers[HttpHeaders.Range])
                    assertEquals(tag, request.headers[HttpHeaders.IfMatch])
                    assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("if-match"))
                    respond("bc", status, headers(2, responseTag, responseRange))
                }
                else -> error("unexpected method")
            }
        }).use { http ->
            val directory = assertNotNull(Source(http, config()).restrictedDirectory(root))
            val read = directory.read(path, 1, 2)
            assertEquals(tag, read.version)
            assertEquals(tag, directory.stat(path).version)
            assertEquals(4L, read.entry.size)
            assertContentEquals("bc".encodeToByteArray(), read.bytes)
            assertTrue(directory.read(path, 4, 1024).bytes.isEmpty())
            failure("invalid_argument") { directory.read(path, 5, 1) }
            headTag = "W/$tag"
            failure("unsupported") { directory.read(path, 1, 2) }
            assertEquals(1, gets)
            headTag = tag
            responseTag = "\"changed\""
            failure("conflict") { directory.read(path, 1, 2) }
            responseTag = tag
            responseRange = "bytes 1-2/8"
            failure("conflict") { directory.read(path, 1, 2) }
            status = HttpStatusCode.OK
            failure("io_error") { directory.read(path, 1, 2) }
            status = HttpStatusCode.PreconditionFailed
            failure("conflict") { directory.read(path, 1, 2) }
        }
    }

    @Test
    fun creationIsAConditionalSinglePutOnVerifiedEndpointsOnly() = runBlocking {
        var puts = 0
        var collision = false
        HttpClient(MockEngine { request ->
            when (request.method) {
                HttpMethod.Get -> {
                    assertEquals("reports/text.txt/", request.url.parameters["prefix"])
                    respond(page(if (collision) item("reports/text.txt/child") else "", prefix = "reports/text.txt/"))
                }
                HttpMethod.Put -> {
                    puts++
                    assertEquals("*", request.headers[HttpHeaders.IfNoneMatch])
                    assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("if-none-match"))
                    assertEquals("/sample-bucket/reports/text.txt", request.url.encodedPath)
                    if (puts == 1) respond("", headers = headersOf(HttpHeaders.ETag, tag))
                    else respond("private", HttpStatusCode.PreconditionFailed)
                }
                else -> error("unexpected method")
            }
        }).use { http ->
            for (host in listOf("https://storage.example", "$aws.example", "https://s3.eu-west-1.amazonaws.com", "$aws:9443")) {
                val readOnly = assertNotNull(Source(http, config(host)).restrictedDirectory(root))
                assertFalse(readOnly.canCreate)
                failure("unsupported") { readOnly.create(path, byteArrayOf()) }
            }
            val directory = assertNotNull(Source(http, config()).restrictedDirectory(root))
            assertTrue(directory.canCreate)
            assertEquals(24576L, directory.create(path, ByteArray(24576)).size)
            failure("conflict") { directory.create(path, byteArrayOf()) }
            collision = true
            failure("conflict") { directory.create(path, byteArrayOf()) }
            assertEquals(2, puts)
        }
    }

    @Test
    fun rejectsRedirectsSpecialObjectsAndTransportSecrets() = runBlocking {
        var calls = 0
        HttpClient(MockEngine { request ->
            calls++
            assertEquals("s3.us-east-1.amazonaws.com", request.url.host)
            when (calls) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example/private"))
                2 -> respond("", headers = headersOf("x-amz-meta-symlink", "reports/secret"))
                3 -> respond("private response", HttpStatusCode.Forbidden)
                else -> error("dummy-secret " + request.headers[HttpHeaders.Authorization])
            }
        }).use { http ->
            val directory = assertNotNull(Source(http, config()).restrictedDirectory(root))
            failure("unsupported") { directory.stat(path) }
            assertEquals(1, calls)
            failure("unsupported") { directory.stat(path) }
            failure("permission_denied") { directory.stat(path) }
            failure("io_error") { directory.stat(path) }
            assertEquals(4, calls)
        }
    }
}
