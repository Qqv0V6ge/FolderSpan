package app.filemanager.service.http.client

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.data.SerializableResult
import app.filemanager.utils.CryptoProtoBuf
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class HttpClientExceptionMapperTest {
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
        val body = CryptoProtoBuf.encode(
            SerializableResult.failure<Unit>(AuthorityException("没有权限访问该路径"))
        )

        val exception = httpExceptionFromBody(HttpStatusCode.Forbidden, body)

        assertIs<AuthorityException>(exception)
        assertEquals("没有权限访问该路径", exception.message)
    }

    @Test
    fun protobufFailureBodyRestoresEmptyDataException() {
        val body = CryptoProtoBuf.encode(
            SerializableResult.failure<Unit>(EmptyDataException("文件不存在"))
        )

        val exception = httpExceptionFromBody(HttpStatusCode.NotFound, body)

        assertIs<EmptyDataException>(exception)
        assertEquals("文件不存在", exception.message)
    }

    @Test
    fun protobufFailureBodyRestoresParameterErrorException() {
        val body = CryptoProtoBuf.encode(
            SerializableResult.failure<Unit>(ParameterErrorException("读取参数无效"))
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
}
