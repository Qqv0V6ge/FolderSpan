package com.folderspan.service.http.server

import io.github.skeptick.libres.LibresSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class HttpServerStartErrorTest {
    @AfterTest
    fun resetLanguage() {
        LibresSettings.languageCode = "en"
    }

    @Test
    fun `returns fixed port occupied message`() {
        LibresSettings.languageCode = "zhHans"
        val result = portInUseMessage(1204)

        assertEquals("端口 1204 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。", result)
    }

    @Test
    fun `returns generic message with detail when no bind hint`() {
        LibresSettings.languageCode = "zhHans"
        val error = RuntimeException("network init timeout")

        val result = error.toServerStartFailureMessage(1204)

        assertContains(result, "服务启动失败")
        assertContains(result, "network init timeout")
    }

    @Test
    fun `returns port occupied message for bind failure`() {
        LibresSettings.languageCode = "zhHans"
        val error = RuntimeException("java.net.BindException: Address already in use")

        val result = error.toServerStartFailureMessage(1204)

        assertEquals("端口 1204 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。", result)
    }

    @Test
    fun `renders server start messages in English`() {
        LibresSettings.languageCode = "en"

        assertEquals(
            "Port 1204 is already in use. Change the port in Settings and try again, or close the app using it.",
            portInUseMessage(1204),
        )
        assertEquals(
            "The service failed to start: network init timeout",
            RuntimeException("network init timeout").toServerStartFailureMessage(1204),
        )
    }
}
