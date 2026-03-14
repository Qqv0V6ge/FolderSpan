package app.filemanager.service.http.server

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class HttpServerStartErrorTest {

    @Test
    fun `returns fixed port occupied message`() {
        val result = portInUseMessage(1204)

        assertEquals("端口 1204 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。", result)
    }

    @Test
    fun `returns generic message with detail when no bind hint`() {
        val error = RuntimeException("network init timeout")

        val result = error.toServerStartFailureMessage(1204)

        assertContains(result, "服务启动失败")
        assertContains(result, "network init timeout")
    }

    @Test
    fun `returns port occupied message for bind failure`() {
        val error = RuntimeException("java.net.BindException: Address already in use")

        val result = error.toServerStartFailureMessage(1204)

        assertEquals("端口 1204 已被占用，请在设置中更换端口后重试，或关闭占用端口的应用。", result)
    }
}
