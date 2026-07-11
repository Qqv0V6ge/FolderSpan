package app.filemanager.routes

import app.filemanager.exception.EmptyDataException
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.toResult
import app.filemanager.utils.FileUtils
import app.filemanager.utils.ProtoBufCodec
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RawHttpFileRoutesTest {
    @Test
    fun fileFailureMapsMissingFileMessagesToNotFound() {
        listOf("找不到文件", "文件不存在").forEach { message ->
            val response = fileFailure(
                Result.failure<Unit>(Exception(message))
            )

            assertEquals(404, response.statusCode, "message=$message")
            val body = response.body as RawHttpBody.Bytes
            val error = ProtoBufCodec.decode<SerializableResult>(body.bytes)
                .toResult<Unit>()
                .exceptionOrNull()

            assertIs<EmptyDataException>(error)
            assertEquals(message, error.message)
        }
    }

    @Test
    fun fileFailureMapsActualMissingFileReadToNotFound() {
        val missingPath = Files.createTempDirectory("raw-http-missing-file")
            .resolve("missing.txt")
            .absolutePathString()
        val response = fileFailure(runCatching { FileUtils.readFileLines(missingPath) })

        assertEquals(404, response.statusCode)
        val body = response.body as RawHttpBody.Bytes
        val error = ProtoBufCodec.decode<SerializableResult>(body.bytes)
            .toResult<Unit>()
            .exceptionOrNull()

        assertIs<EmptyDataException>(error)
    }
}
