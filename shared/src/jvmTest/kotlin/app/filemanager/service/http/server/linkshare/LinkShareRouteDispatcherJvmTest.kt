package app.filemanager.service.http.server.linkshare

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.ShareTokenFingerprint
import app.filemanager.ui.state.main.NotificationState
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class LinkShareRouteDispatcherJvmTest {
    @Test
    fun browserHiddenFileAccessRedirectsToRoot() = runBlocking {
        withTestKoin {
            withHiddenSharedFile { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val response = dispatcher.dispatch(linkShareRequest(root, sessionToken, api = false))

                assertEquals(302, response.statusCode, response.bodyText())
                assertEquals("/", response.header("Location"))
            }
        }
    }

    @Test
    fun apiHiddenFileAccessRemainsForbidden() = runBlocking {
        withTestKoin {
            withHiddenSharedFile { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val response = dispatcher.dispatch(linkShareRequest(root, sessionToken, api = true))

                assertEquals(403, response.statusCode, response.bodyText())
                assertEquals("无权访问隐藏文件", response.bodyText())
            }
        }
    }

    @Test
    fun directHttpsCounterpartDoesNotRedirectBackToHttp() = runBlocking {
        withTestKoin {
            val state = FileShareState()
            val dispatcher = dispatcher(state).apply { configurePorts(httpPort = 1204, httpsPort = 1204) }
            val response = dispatcher.dispatch(
                LinkShareHttpRequest.from(
                    method = "GET",
                    rawUri = "/docs?download=1",
                    headers = linkShareHeadersOf("User-Agent" to USER_AGENT),
                    remoteHost = CLIENT_IP,
                    scheme = "https",
                    host = "127.0.0.1",
                    port = 1204,
                )
            )

            assertEquals(302, response.statusCode, response.bodyText())
            assertEquals("/", response.header("Location"))
        }
    }

    private suspend fun withTestKoin(block: suspend () -> Unit) {
        stopKoin()
        startKoin {
            modules(
                module {
                    single { NotificationState() }
                }
            )
        }
        try {
            block()
        } finally {
            stopKoin()
        }
    }

    private suspend fun withHiddenSharedFile(
        block: suspend (root: FileSimpleInfo, state: FileShareState, sessionToken: String) -> Unit,
    ) {
        val tempRoot = Files.createTempDirectory("link-share-hidden-root").toFile()
        try {
            tempRoot.resolve(HIDDEN_FILE_NAME).writeText("secret")
            val root = FileSimpleInfo(
                name = tempRoot.name,
                isDirectory = true,
                isHidden = false,
                path = tempRoot.absolutePath,
                mineType = "",
                size = 0L,
                createdDate = 0L,
                updatedDate = 0L,
            )
            val state = FileShareState()
            val session = state.issueLinkShareSession(
                clientId = CLIENT_ID,
                fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                allowHidden = false,
                files = listOf(root),
            )
            block(root, state, session.token)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun dispatcher(state: FileShareState): LinkShareRouteDispatcher {
        return LinkShareRouteDispatcher(
            fileShareState = state,
            platformFileResponder = object : LinkSharePlatformFileResponder {
                override suspend fun downloadLocalFile(
                    filePath: String,
                    request: LinkShareHttpRequest,
                ): LinkShareHttpResponse {
                    return LinkShareHttpResponse.bytes(statusCode = 500)
                }
            },
        )
    }

    private fun linkShareRequest(
        root: FileSimpleInfo,
        sessionToken: String,
        api: Boolean,
    ): LinkShareHttpRequest {
        val headers = buildList {
            add("User-Agent" to USER_AGENT)
            add("X-FileManager-Link-Session" to sessionToken)
            add("Cookie" to "FileManagerLinkShareClient=$CLIENT_ID; FileManagerLinkShareSession=$sessionToken")
            if (api) add("X-API-Request" to "true")
        }
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/${root.name}/$HIDDEN_FILE_NAME",
            headers = linkShareHeadersOf(*headers.toTypedArray()),
            remoteHost = CLIENT_IP,
        )
    }

    private fun LinkShareHttpResponse.bodyText(): String {
        return when (val responseBody = body) {
            is LinkShareHttpResponseBody.Bytes -> responseBody.bytes.decodeToString()
            LinkShareHttpResponseBody.Empty -> ""
            is LinkShareHttpResponseBody.Stream -> "<stream>"
        }
    }
}

private const val CLIENT_ID = "clienthidden"
private const val CLIENT_IP = "127.0.0.1"
private const val USER_AGENT = "Mozilla/5.0"
private const val HIDDEN_FILE_NAME = ".secret.txt"
