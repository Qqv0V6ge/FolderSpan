package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.controller.core.withWebRtcStreamWriteAuthorization
import com.folderspan.service.webrtc.controller.core.withWebRtcStreamSendAuthorization
import com.folderspan.test.runSuspendTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebRtcStreamSendAuthorizationTest {
    @Test
    fun authorizationIsRecheckedBeforeEveryChunkInvocation() = runSuspendTest {
        var currentGeneration = 7
        var tokenIsCurrent = true
        var tokenChecks = 0
        var sentChunks = 0
        val revalidateAuthorization: suspend () -> Result<Unit> = {
            tokenChecks += 1
            if (tokenIsCurrent) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("对端会话授权已失效"))
            }
        }

        withWebRtcStreamSendAuthorization(
            expectedGeneration = 7,
            currentGeneration = { currentGeneration },
            revalidateAuthorization = revalidateAuthorization,
        ) {
            sentChunks += 1
        }
        tokenIsCurrent = false

        val error = assertFailsWith<IllegalStateException> {
            withWebRtcStreamSendAuthorization(
                expectedGeneration = 7,
                currentGeneration = { currentGeneration },
                revalidateAuthorization = revalidateAuthorization,
            ) {
                sentChunks += 1
            }
        }

        assertEquals("对端会话授权已失效", error.message)
        assertEquals(3, tokenChecks)
        assertEquals(1, sentChunks)
    }

    @Test
    fun authorizationRevokedAfterInitialCheckStopsSendAtFinalCheck() = runSuspendTest {
        var authorizationIsCurrent = true
        var authorizationChecks = 0
        var sentChunks = 0
        val initialCheckCompleted = CompletableDeferred<Unit>()
        val continueAfterRevocation = CompletableDeferred<Unit>()

        val result = coroutineScope {
            val attempt = async {
                runCatching {
                    withWebRtcStreamSendAuthorization(
                        expectedGeneration = 5,
                        currentGeneration = { 5 },
                        revalidateAuthorization = {
                            authorizationChecks += 1
                            if (authorizationChecks == 1) {
                                val wasAuthorized = authorizationIsCurrent
                                initialCheckCompleted.complete(Unit)
                                continueAfterRevocation.await()
                                if (wasAuthorized) {
                                    Result.success(Unit)
                                } else {
                                    Result.failure(IllegalStateException("底层读取授权已撤销"))
                                }
                            } else if (authorizationIsCurrent) {
                                Result.success(Unit)
                            } else {
                                Result.failure(IllegalStateException("底层读取授权已撤销"))
                            }
                        },
                    ) {
                        sentChunks += 1
                    }
                }
            }
            initialCheckCompleted.await()
            authorizationIsCurrent = false
            continueAfterRevocation.complete(Unit)
            attempt.await()
        }

        assertTrue(result.isFailure)
        assertEquals("底层读取授权已撤销", result.exceptionOrNull()?.message)
        assertEquals(2, authorizationChecks)
        assertEquals(0, sentChunks)
    }

    @Test
    fun generationReplacementAfterInitialCheckStopsSend() = runSuspendTest {
        var currentGeneration = 17
        var authorizationChecks = 0
        var sentChunks = 0
        val initialCheckCompleted = CompletableDeferred<Unit>()
        val continueAfterReplacement = CompletableDeferred<Unit>()

        val result = coroutineScope {
            val attempt = async {
                runCatching {
                    withWebRtcStreamSendAuthorization(
                        expectedGeneration = 17,
                        currentGeneration = { currentGeneration },
                        revalidateAuthorization = {
                            authorizationChecks += 1
                            initialCheckCompleted.complete(Unit)
                            continueAfterReplacement.await()
                            Result.success(Unit)
                        },
                    ) {
                        sentChunks += 1
                    }
                }
            }
            initialCheckCompleted.await()
            currentGeneration = 18
            continueAfterReplacement.complete(Unit)
            attempt.await()
        }

        assertTrue(result.isFailure)
        assertEquals("连接已重置", result.exceptionOrNull()?.message)
        assertEquals(1, authorizationChecks)
        assertEquals(0, sentChunks)
    }

    @Test
    fun writeAuthorizationRevokedAfterInitialCheckStopsSink() = runSuspendTest {
        var authorizationIsCurrent = true
        var authorizationChecks = 0
        var writes = 0
        val initialCheckCompleted = CompletableDeferred<Unit>()
        val continueAfterRevocation = CompletableDeferred<Unit>()

        val result = coroutineScope {
            val attempt = async {
                withWebRtcStreamWriteAuthorization(
                    expectedGeneration = 23,
                    currentGeneration = { 23 },
                    revalidatePath = {
                        authorizationChecks += 1
                        if (authorizationChecks == 1) {
                            val wasAuthorized = authorizationIsCurrent
                            initialCheckCompleted.complete(Unit)
                            continueAfterRevocation.await()
                            if (wasAuthorized) {
                                Result.success("/authorized/source.bin")
                            } else {
                                Result.failure(IllegalStateException("底层写入授权已撤销"))
                            }
                        } else if (authorizationIsCurrent) {
                            Result.success("/authorized/source.bin")
                        } else {
                            Result.failure(IllegalStateException("底层写入授权已撤销"))
                        }
                    },
                ) {
                    writes += 1
                    Result.success(true)
                }
            }
            initialCheckCompleted.await()
            authorizationIsCurrent = false
            continueAfterRevocation.complete(Unit)
            attempt.await()
        }

        assertTrue(result.isFailure)
        assertEquals("底层写入授权已撤销", result.exceptionOrNull()?.message)
        assertEquals(2, authorizationChecks)
        assertEquals(0, writes)
    }

    @Test
    fun generationChangeDuringAuthorizationStopsTheChunk() = runSuspendTest {
        var currentGeneration = 11
        var tokenChecks = 0
        var sentChunks = 0

        val error = assertFailsWith<IllegalStateException> {
            withWebRtcStreamSendAuthorization(
                expectedGeneration = 11,
                currentGeneration = { currentGeneration },
                revalidateAuthorization = {
                    tokenChecks += 1
                    currentGeneration = 12
                    Result.success(Unit)
                },
            ) {
                sentChunks += 1
            }
        }

        assertEquals("连接已重置", error.message)
        assertEquals(1, tokenChecks)
        assertEquals(0, sentChunks)
    }

    @Test
    fun staleGenerationSkipsTokenWork() = runSuspendTest {
        var tokenChecks = 0
        var sentChunks = 0

        val error = assertFailsWith<IllegalStateException> {
            withWebRtcStreamSendAuthorization(
                expectedGeneration = 20,
                currentGeneration = { 21 },
                revalidateAuthorization = {
                    tokenChecks += 1
                    Result.success(Unit)
                },
            ) {
                sentChunks += 1
            }
        }

        assertEquals("连接已重置", error.message)
        assertEquals(0, tokenChecks)
        assertEquals(0, sentChunks)
    }
}
