package com.folderspan.service.http.server

import com.folderspan.shared.generated.resources.Res
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareDownloadScriptResourceTest {

    @Test
    fun streamSaverBrokerAcceptsOnlyItsSameOriginParentOrOpener() = runBlocking {
        val content = Res.readBytes("files/share-file/static/streamsaver/mitm.html").decodeToString()

        assertContains(content, "event.source !== trustedSource")
        assertContains(content, "origin !== location.origin")
        assertContains(content, "postMessage('StreamSaver::loadedPopup', location.origin)")
        assertFalse(content.contains("postMessage('StreamSaver::loadedPopup', '*')"))
    }

    @Test
    fun cmdDownloadScriptResourceIsAvailable() = runBlocking {
        val content = Res.readBytes("files/share-file/shell/script.bat").decodeToString()

        assertTrue(content.startsWith("@echo off"))
        assertContains(content, "where curl")
        assertContains(content, "call :ProcessFilesAndDirectories")
        assertContains(content, "curl -s -f -H \"X-API-Request: true\"")
        assertContains(content, "rem 声明全局变量")
        assertContains(content, "rem 解析目录 JSON 列表")
        assertFalse(content.contains("call :ValidateLeafName \"!CURRENT_NAME!\""))
        assertContains(content, "FOLDERSPAN_LEAF_NAME=!CURRENT_NAME!")
        assertContains(content, "[IO.FileAttributes]::ReparsePoint")
        assertContains(content, "StartsWith(\$prefix")
        assertContains(content, "#API_SERVER#")
        assertContains(content, "#ROOT_PATH#")
    }
}
