package com.folderspan.routes

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RawHttpBodyLimitsTest {
    @Test
    fun chunkedStreamingRouteUsesBufferedBodyBudget() {
        assertEquals(
            NetworkSecurityDefaults.networkWork.maxBufferedBodyBytes,
            rawHttpChunkedBodyLimitBytes("/api/files/stream-upload"),
        )
        assertEquals(
            NetworkSecurityDefaults.networkWork.maxPreAuthBodyBytes,
            rawHttpChunkedBodyLimitBytes("/api/devices/connect"),
        )
    }

    @Test
    fun checkedChunkedSizeAcceptsExactLimitAndRejectsOneOver() {
        val limit = NetworkSecurityDefaults.networkWork.maxBufferedBodyBytes

        assertEquals(limit, checkedRawHttpChunkedBodySize(limit - 1L, 1L, limit))
        assertFailsWith<SecurityBoundaryException> {
            checkedRawHttpChunkedBodySize(limit, 1L, limit)
        }
    }
}
