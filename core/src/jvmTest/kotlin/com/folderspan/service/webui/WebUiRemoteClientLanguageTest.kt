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
            for ((language, expected) in listOf("en" to "Choose a runtime address.", "zhHans" to "请选择 Runtime 地址。")) {
                LibresSettings.languageCode = language
                assertEquals(expected, client.login("unused").exceptionOrNull()?.message)
            }
        } finally {
            WebUiAttachment.target = previousTarget
            LibresSettings.languageCode = previousLanguage
        }
    }
}
