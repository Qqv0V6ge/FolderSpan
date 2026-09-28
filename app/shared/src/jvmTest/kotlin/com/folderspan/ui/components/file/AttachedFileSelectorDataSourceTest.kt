package com.folderspan.ui.components.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.Local
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.webui.WebUiAttachedHost
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiMode
import com.folderspan.service.webui.webUiEndpoint
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class AttachedFileSelectorDataSourceTest {
    @Test
    fun rootsAndFilesUseTheSelectedEndpointAndNeverFallBackAfterFailure(): Unit = runBlocking {
        val calls = mutableListOf<Pair<FileEndpointRef, String>>()
        var failure: Throwable? = null
        val unexpected = Proxy.newProxyInstance(WebUiAttachedHost::class.java.classLoader,
            arrayOf(WebUiAttachedHost::class.java)) { _, method, _ -> error("Unexpected host call: ${method.name}") } as WebUiAttachedHost
        val host = object : WebUiAttachedHost by unexpected {
            override suspend fun fileRoots(endpoint: FileEndpointRef): Result<List<PathInfo>> {
                calls += endpoint to "roots"
                return Result.success(listOf(PathInfo("/runtime-only", 10, 20)))
            }

            override suspend fun list(
                protocol: String,
                sourceId: String,
                path: String,
                onBatch: suspend (List<FileSimpleInfo>) -> Unit,
            ): Result<List<FileSimpleInfo>> {
                calls += FileEndpointRef(FileProtocol.valueOf(protocol), sourceId) to path
                return failure?.let { Result.failure(it) } ?: Result.success(listOf(
                    FileSimpleInfo.pathFileSimpleInfo("$path/from-runtime.txt"),
                ))
            }
        }
        WebUiAttachment.mode = WebUiMode.Attached
        WebUiAttachment.host = host
        try {
            val network = Network(name = "selector", pathSeparator = "/", protocol = NetworkProtocol.SFTP.name,
                host = "unreachable.invalid", username = "", password = "")
            for (desk in listOf(Local(), network)) {
                calls.clear()
                val source = createFileSelectorDataSource(desk)
                assertEquals("/runtime-only", source.loadRootPaths().getOrThrow().single().path)
                assertEquals("/selected/from-runtime.txt", source.loadFiles("/selected").getOrThrow().single().path)
                assertEquals(listOf(desk.webUiEndpoint() to "roots", desk.webUiEndpoint() to "/selected"), calls)
                failure = IllegalStateException("endpoint unavailable")
                assertSame(failure, source.loadFiles("/selected").exceptionOrNull())
                failure = null
                WebUiAttachment.host = null
                assertIs<IllegalStateException>(source.loadRootPaths().exceptionOrNull())
                assertIs<IllegalStateException>(source.loadFiles("/selected").exceptionOrNull())
                WebUiAttachment.host = host
            }
        } finally {
            WebUiAttachment.reset()
        }
    }
}
