package com.folderspan.service.webui

import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class WebUiRemoteClientLanguageTest {
    @Test
    fun missingRuntimeAddressUsesTheCurrentLanguage() = runTest {
        val previousLanguage = LibresSettings.languageCode
        val previousTarget = WebUiAttachment.target
        try {
            WebUiAttachment.target = null
            val client = WebUiRemoteClient(this)
            for ((language, expected) in listOf("en" to "Open this page at the runtime’s HTTPS address.", "zhHans" to "请从运行服务的 HTTPS 地址打开此页面。")) {
                LibresSettings.languageCode = language
                assertEquals(expected, client.login("unused").exceptionOrNull()?.message)
            }
        } finally {
            WebUiAttachment.target = previousTarget
            LibresSettings.languageCode = previousLanguage
        }
    }
}
