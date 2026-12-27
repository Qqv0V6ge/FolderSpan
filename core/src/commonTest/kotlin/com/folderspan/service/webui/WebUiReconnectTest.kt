package com.folderspan.service.webui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class WebUiReconnectTest {
    @Test
    fun disconnectUsesBoundedBackoffAndStopsWhenTheRuntimeReturns() = runTest {
        val times = mutableListOf<Long>()
        retryWebUiConnection {
            times.add(currentTime)
            times.size == 8
        }
        assertEquals(listOf(0L, 500L, 1500L, 3500L, 7500L, 15500L, 25500L, 35500L), times)
    }

    @Test
    fun exitCancelsPendingLogin() = runTest {
        var attempts = 0
        val job = launch { retryWebUiConnection { attempts++; false } }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(1, attempts)
    }
}
