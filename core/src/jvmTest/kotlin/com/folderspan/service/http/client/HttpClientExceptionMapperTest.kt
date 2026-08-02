package com.folderspan.service.http.client

import com.folderspan.createSettings
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.service.data.toSerializableResult
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.*
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class HttpClientExceptionMapperTest {
    @BeforeTest
    fun setUp() {
        SettingsUtils.init(createSettings())
    }

    @Test
    fun forbiddenMapsToAuthorityException() {
        val exception = httpStatusException(HttpStatusCode.Forbidden, "没有权限")

        assertIs<AuthorityException>(exception)
        assertEquals("没有权限", exception.message)
    }

    @Test
    fun badRequestMapsToIllegalArgumentException() {
        val exception = httpStatusException(HttpStatusCode.BadRequest, "路径不能为空")

        assertIs<IllegalArgumentException>(exception)
        assertEquals("路径不能为空", exception.message)
    }

    @Test
    fun unauthorizedMapsToAuthorityException() {
        val exception = httpStatusException(HttpStatusCode.Unauthorized, "无效的认证令牌")

        assertIs<AuthorityException>(exception)
        assertEquals("无效的认证令牌", exception.message)
    }

    @Test
    fun notFoundMapsToEmptyDataException() {
        val exception = httpStatusException(HttpStatusCode.NotFound, "文件不存在")

        assertIs<EmptyDataException>(exception)
        assertEquals("文件不存在", exception.message)
    }

    @Test
    fun protobufFailureBodyRestoresAuthorityException() {
        val body = ProtoBufCodec.encode(
            SerializableResult.failure(AuthorityException("没有权限访问该路径"))
        )

        val exception = httpExceptionFromBody(HttpStatusCode.Forbidden, body)

        assertIs<AuthorityException>(exception)
        assertEquals("没有权限访问该路径", exception.message)
    }

    @Test
    fun protobufFailureBodyRestoresEmptyDataException() {
        val body = ProtoBufCodec.encode(
            SerializableResult.failure(EmptyDataException("文件不存在"))
        )

        val exception = httpExceptionFromBody(HttpStatusCode.NotFound, body)

        assertIs<EmptyDataException>(exception)
        assertEquals("文件不存在", exception.message)
    }

    @Test
    fun protobufFailureBodyRestoresParameterErrorException() {
        val body = ProtoBufCodec.encode(
            SerializableResult.failure(ParameterErrorException("读取参数无效"))
        )

        val exception = httpExceptionFromBody(HttpStatusCode.BadRequest, body)

        assertIs<ParameterErrorException>(exception)
        assertEquals("读取参数无效", exception.message)
    }

    @Test
    fun plainTextBodyFallsBackToStatusMapping() {
        val exception = httpExceptionFromBody(
            HttpStatusCode.BadRequest,
            "路径不能为空".encodeToByteArray()
        )

        assertIs<IllegalArgumentException>(exception)
        assertEquals("路径不能为空", exception.message)
    }

    @Test
    fun folderSpanBodyBytesAcceptsExactLimit() = runBlocking {
        val payload = byteArrayOf(1, 2, 3, 4)
        val client = HttpClient(
            MockEngine {
                respond(
                    content = ByteReadChannel(payload),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                )
            }
        )

        val response = client.get("http://localhost")

        assertContentEquals(payload, response.folderSpanBodyBytes(maxBytes = payload.size.toLong()))
        client.close()
    }

    @Test
    fun folderSpanBodyBytesRejectsDeclaredAndStreamedOneOverLimit() = runBlocking {
        suspend fun read(headers: Headers): Throwable? {
            val client = HttpClient(
                MockEngine {
                    respond(
                        content = ByteReadChannel(byteArrayOf(1, 2, 3, 4, 5)),
                        status = HttpStatusCode.OK,
                        headers = headers,
                    )
                }
            )
            return try {
                client.get("http://localhost").folderSpanBodyBytes(maxBytes = 4L)
                null
            } catch (error: Throwable) {
                error
            } finally {
                client.close()
            }
        }

        val declared = read(headersOf(HttpHeaders.ContentLength, "5"))
        val streamed = read(headersOf())

        assertEquals("RESPONSE_BYTES", assertIs<SecurityBoundaryException>(declared).code)
        assertEquals("RESPONSE_BYTES", assertIs<SecurityBoundaryException>(streamed).code)
    }

    @Test
    fun decodeHttpResultBodyReadsWrappedSuccess() {
        val body = ProtoBufCodec.encode(Result.success(true).toSerializableResult())

        val result = decodeHttpResultBody<Boolean>(body)

        assertTrue(result.isSuccess)
        assertEquals(true, result.getOrThrow())
    }

    @Test
    fun decodeHttpResultBodyKeepsLegacyDirectBodyCompatibility() {
        val body = ProtoBufCodec.encode(true)

        val result = decodeHttpResultBody<Boolean>(body)

        assertTrue(result.isSuccess)
        assertEquals(true, result.getOrThrow())
    }

    @Test
    fun decodeHttpResultBodyKeepsLegacyDirectListCompatibility() {
        val body = ProtoBufCodec.encode(listOf(SerializableResult.success(true)))

        val result = decodeHttpResultBody<List<SerializableResult>>(body)

        assertTrue(result.isSuccess)
        assertEquals(true, result.getOrThrow().single().toResult<Boolean>().getOrThrow())
    }
}
