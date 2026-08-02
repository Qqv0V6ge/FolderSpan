package com.folderspan.service.http.server.linkshare

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LinkSharePasswordAttemptLimiterTest {
    @Test
    fun sourceBudgetRejectsOneOverLimitWithoutEvictingActiveSource() = runTest {
        val limiter = limiter(maxAttemptsPerSource = 2)

        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        val rejected = assertIs<LinkSharePasswordAttemptDecision.Rejected>(
            limiter.tryBeginAttempt("192.0.2.10")
        )

        assertEquals(LinkSharePasswordAttemptRejection.SOURCE_BUDGET, rejected.reason)
    }

    @Test
    fun distributedSourcesShareGlobalBudget() = runTest {
        val limiter = limiter(
            maxAttemptsPerSource = 4,
            maxGlobalAttempts = 3,
        )

        repeat(3) { index ->
            assertIs<LinkSharePasswordAttemptDecision.Allowed>(
                limiter.tryBeginAttempt("192.0.2.${index + 1}")
            )
        }
        val rejected = assertIs<LinkSharePasswordAttemptDecision.Rejected>(
            limiter.tryBeginAttempt("192.0.2.99")
        )

        assertEquals(LinkSharePasswordAttemptRejection.GLOBAL_BUDGET, rejected.reason)
    }

    @Test
    fun expiredWindowAllowsSourceToTryAgain() = runTest {
        var nowMs = 1_000L
        val limiter = limiter(
            maxAttemptsPerSource = 1,
            windowMs = 500L,
            nowMs = { nowMs },
        )
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        assertIs<LinkSharePasswordAttemptDecision.Rejected>(limiter.tryBeginAttempt("192.0.2.10"))

        nowMs += 500L

        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
    }

    @Test
    fun successfulAuthenticationClearsSourceBudget() = runTest {
        val limiter = limiter(
            maxAttemptsPerSource = 2,
            maxGlobalAttempts = 4,
        )
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))

        limiter.recordSuccess("192.0.2.10")

        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.10"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.11"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.12"))
    }

    @Test
    fun fullTrackingTableRejectsNewSourceWithoutEviction() = runTest {
        val limiter = limiter(
            maxAttemptsPerSource = 4,
            maxGlobalAttempts = 8,
            maxTrackedSources = 2,
        )
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.1"))
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.2"))

        val rejected = assertIs<LinkSharePasswordAttemptDecision.Rejected>(
            limiter.tryBeginAttempt("192.0.2.3")
        )

        assertEquals(LinkSharePasswordAttemptRejection.TRACKING_CAPACITY, rejected.reason)
        assertIs<LinkSharePasswordAttemptDecision.Allowed>(limiter.tryBeginAttempt("192.0.2.1"))
    }

    private fun limiter(
        maxAttemptsPerSource: Int = 2,
        maxGlobalAttempts: Int = 8,
        maxTrackedSources: Int = 8,
        windowMs: Long = 60_000L,
        nowMs: () -> Long = { 1_000L },
    ): LinkSharePasswordAttemptLimiter {
        return LinkSharePasswordAttemptLimiter(
            maxAttemptsPerSource = maxAttemptsPerSource,
            maxGlobalAttempts = maxGlobalAttempts,
            maxTrackedSources = maxTrackedSources,
            windowMs = windowMs,
            nowMs = nowMs,
        )
    }
}
