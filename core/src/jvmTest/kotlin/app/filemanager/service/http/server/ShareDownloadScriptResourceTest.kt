package app.filemanager.service.http.server

import filemanager.shared.generated.resources.Res
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ExperimentalResourceApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareDownloadScriptResourceTest {

    @OptIn(ExperimentalResourceApi::class)
    @Test
    fun cmdDownloadScriptResourceIsAvailable() = runBlocking {
        val content = Res.readBytes("files/share-file/shell/script.bat").decodeToString()

        assertTrue(content.startsWith("@echo off"))
        assertContains(content, "where curl")
        assertContains(content, "call :ProcessFilesAndDirectories")
        assertContains(content, "curl -s -f -H \"X-API-Request: true\"")
        assertContains(content, "rem 声明全局变量")
        assertContains(content, "rem 解析目录 JSON 列表")
        assertFalse(content.contains("powershell -NoProfile"))
        assertContains(content, "#API_SERVER#")
        assertContains(content, "#ROOT_PATH#")
    }
}
