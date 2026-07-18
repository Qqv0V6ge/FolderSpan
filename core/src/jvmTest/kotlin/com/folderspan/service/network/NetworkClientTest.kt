package com.folderspan.service.network

import com.folderspan.exception.NetworkUnsupportedException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NetworkClientTest {
    @Test
    fun copyFileDefaultsToExplicitUnsupportedFailure() = runBlocking {
        val client: NetworkClient = UnsupportedNetworkClient("测试协议不可用")

        val result = client.copyFile("/source.txt", "/target.txt")

        assertTrue(result.isFailure)
        val failure = assertIs<NetworkUnsupportedException>(result.exceptionOrNull())
        assertContains(failure.message.orEmpty(), "不支持远端单文件复制")
    }
}
