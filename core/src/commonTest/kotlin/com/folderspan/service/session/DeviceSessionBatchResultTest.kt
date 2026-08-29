package com.folderspan.service.session

import com.folderspan.exception.AuthorityException
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.toResult
import com.folderspan.service.data.toSerializableResult
import com.folderspan.utils.ProtoBufCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DeviceSessionBatchResultTest {
    @Test
    fun batchBooleanResultsRoundTripThroughSerializableWireValues() {
        val operationResult = Result.success(
            listOf(
                Result.success(true),
                Result.failure<Boolean>(AuthorityException("没有权限")),
                Result.success(false),
            )
        )

        val wirePayload = ProtoBufCodec.encode(
            operationResult.toSerializableBooleanBatchResult().toSerializableResult()
        )
        val restored = ProtoBufCodec.decode<SerializableResult>(wirePayload)
            .toResult<List<SerializableResult>>()
            .toBooleanBatchResult()
            .getOrThrow()

        assertEquals(3, restored.size)
        assertTrue(restored[0].getOrThrow())
        assertIs<AuthorityException>(restored[1].exceptionOrNull())
        assertEquals("没有权限", restored[1].exceptionOrNull()?.message)
        assertEquals(false, restored[2].getOrThrow())
    }

    @Test
    fun outerBatchFailureRemainsAnOuterFailure() {
        val restored = Result.failure<List<Result<Boolean>>>(IllegalStateException("批量请求失败"))
            .toSerializableBooleanBatchResult()

        assertTrue(restored.isFailure)
        assertEquals("批量请求失败", restored.exceptionOrNull()?.message)
    }
}
