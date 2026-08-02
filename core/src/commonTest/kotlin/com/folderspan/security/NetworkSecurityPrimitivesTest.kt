package com.folderspan.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NetworkSecurityPrimitivesTest {
    @Test
    fun generatedLinkSharePasswordsUseAtLeast16AlphaNumericCharacters() {
        assertTrue(NetworkSecurityDefaults.LINK_SHARE_GENERATED_PASSWORD_LENGTH >= 16)
    }

    @Test
    fun bufferedChunkCountRejectsOneOverConfiguredLimit() {
        assertEquals(1, checkedBufferedChunkCount(currentCount = 0, maxCount = 2))
        assertEquals(2, checkedBufferedChunkCount(currentCount = 1, maxCount = 2))
        assertFailsWith<SecurityBoundaryException> {
            checkedBufferedChunkCount(currentCount = 2, maxCount = 2)
        }
    }

    @Test
    fun declaredTransferAndJsonBudgetsAcceptExactLimitAndRejectOneOver() {
        assertEquals(8L, requireDeclaredTransferBytes(bytes = 8L, maxBytes = 8L))
        assertEquals(
            8L,
            checkedTransferEndOffset(offset = 4L, chunkBytes = 4, maxBytes = 8L),
        )
        assertFailsWith<SecurityBoundaryException> {
            requireDeclaredTransferBytes(bytes = 9L, maxBytes = 8L)
        }
        assertFailsWith<SecurityBoundaryException> {
            checkedTransferEndOffset(offset = 4L, chunkBytes = 5, maxBytes = 8L)
        }

        """{"items":[1]}""".requireWithinNetworkJsonTextBudget(maxItems = 2, maxDepth = 2)
        assertFailsWith<SecurityBoundaryException> {
            """{"items":[1,2]}""".requireWithinNetworkJsonTextBudget(maxItems = 2, maxDepth = 2)
        }
        assertFailsWith<SecurityBoundaryException> {
            """[[[]]]""".requireWithinNetworkJsonTextBudget(maxItems = 4, maxDepth = 2)
        }
    }

    @Test
    fun relativePathParserCoversPlatformAndEncodingBoundaries() {
        val accepted = mapOf(
            "folder/file.txt" to listOf("folder", "file.txt"),
            "folder\\file.txt" to listOf("folder", "file.txt"),
            "目录/résumé 2026.txt" to listOf("目录", "résumé 2026.txt"),
            "space%20name/file.txt" to listOf("space name", "file.txt"),
        )
        accepted.forEach { (input, segments) ->
            assertEquals(segments, UntrustedRelativePath.parse(input).segments)
        }

        val rejected = listOf(
            "",
            "/etc/passwd",
            "\\\\server\\share",
            "C:\\Windows\\file",
            "folder//file",
            "folder\\\\file",
            "folder/./file",
            "folder/../file",
            "folder\\../file",
            "folder%2ffile",
            "folder%5Cfile",
            "%252e%252e/file",
            "folder/%00file",
            "folder/\u007ffile",
            "folder\\mixed/file",
            "folder/%",
        )
        rejected.forEach { input ->
            assertFailsWith<SecurityBoundaryException>("input=$input") {
                UntrustedRelativePath.parse(input)
            }
        }
    }

    @Test
    fun workBudgetAccountsForBytesItemsQueueConnectionsDurationAndCancellation() {
        var now = 100L
        var cancelled = false
        val budget = tinyNetworkBudget()
        val tracker = NetworkWorkBudgetTracker(
            budget = budget,
            startedAtMs = now,
            nowMs = { now },
            isCancelled = { cancelled },
        )

        tracker.consumeHeader(bytes = 4, lineBytes = 4)
        tracker.consumeBody(bytes = 4, preAuthentication = true, buffered = true)
        tracker.consumeResponse(4)
        tracker.consumeParsedItem()
        tracker.enqueueFrame()
        tracker.dequeueFrame()
        tracker.acquireConnection()
        tracker.releaseConnection()
        assertEquals(0, tracker.connections)

        assertFailsWith<SecurityBoundaryException> {
            repeat(budget.maxHeaderCount) { tracker.consumeHeader(1, 1) }
        }
        assertFailsWith<SecurityBoundaryException> {
            NetworkWorkBudgetTracker(budget, now, { now }).consumeBody(
                bytes = budget.maxPreAuthBodyBytes + 1,
                preAuthentication = true,
            )
        }
        assertFailsWith<SecurityBoundaryException> {
            val connectionTracker = NetworkWorkBudgetTracker(budget, now, { now })
            repeat(budget.maxConnections - budget.reservedControlConnections + 1) {
                connectionTracker.acquireConnection()
            }
        }

        now += budget.maxDurationMs + 1
        assertFailsWith<SecurityBoundaryException> { tracker.checkActive() }
        now = 100L
        cancelled = true
        assertFailsWith<SecurityBoundaryException> { tracker.checkActive() }
    }

    @Test
    fun traversalBudgetRejectsCyclesDepthItemsBytesDurationAndCancellation() {
        var now = 0L
        var cancelled = false
        val budget = TraversalBudget(
            maxEntries = 2,
            maxDepth = 1,
            maxVisitedIdentities = 2,
            maxAggregatePathBytes = 8,
            maxDurationMs = 10,
        )
        val tracker = TraversalBudgetTracker(budget, now, { now }, { cancelled })
        tracker.visit("one", UntrustedRelativePath.parse("a"), 0)
        assertFailsWith<SecurityBoundaryException> {
            tracker.visit("one", UntrustedRelativePath.parse("b"), 1)
        }
        assertFailsWith<SecurityBoundaryException> {
            tracker.visit("deep", UntrustedRelativePath.parse("b"), 2)
        }

        now = 11
        assertFailsWith<SecurityBoundaryException> {
            tracker.visit("late", UntrustedRelativePath.parse("b"), 1)
        }
        now = 0
        cancelled = true
        assertFailsWith<SecurityBoundaryException> {
            tracker.visit("cancelled", UntrustedRelativePath.parse("b"), 1)
        }
    }

    @Test
    fun paginationGuardRejectsMissingRepeatedNonAdvancingAndExcessCalls() {
        assertFailsWith<SecurityBoundaryException> {
            PaginationProgressGuard<String>().record(null)
        }

        val repeated = PaginationProgressGuard<String>()
        repeated.record("a")
        assertFailsWith<SecurityBoundaryException> { repeated.record("a") }

        val ordered = PaginationProgressGuard<Int>(
            maxCalls = 2,
            advances = { previous, next -> next > previous },
        )
        ordered.record(2)
        assertFailsWith<SecurityBoundaryException> { ordered.record(1) }

        val finite = PaginationProgressGuard<String>(maxCalls = 1)
        finite.record("first")
        assertFailsWith<SecurityBoundaryException> { finite.record("second") }
    }

    @Test
    fun targetSpecificEncodersRejectControlAndDelimiterInjection() {
        listOf("\r", "\n", "\u0000", "\u007f").forEach { delimiter ->
            assertFailsWith<SecurityBoundaryException> {
                HttpHeaderText.requireSafeValue("safe${delimiter}Injected: yes")
            }
            assertFailsWith<SecurityBoundaryException> {
                FtpCommandText.requireSafePath("safe${delimiter}DELE victim")
            }
        }
        listOf("Bad Header", "Bad:Header", "").forEach { name ->
            assertFailsWith<SecurityBoundaryException> { HttpHeaderText.requireSafeName(name) }
        }

        val payloads = listOf(
            "space name",
            "'\"`${'$'}()|&><",
            "line\r\nbreak",
            "目录\\folder/file",
        )
        payloads.forEach { payload ->
            ShellArtifactTarget.entries.forEach { target ->
                val encoded = ShellArtifactValueCodec.encode(target, payload)
                assertTrue(encoded.all { it.isLetterOrDigit() || it == '-' || it == '_' })
                assertEquals(payload, ShellArtifactValueCodec.decode(encoded))
            }
        }
    }

    @Test
    fun contentDispositionEncoderRejectsResponseSplittingAndEncodesUnicode() {
        listOf(
            "report.txt\r\nX-Injected: yes",
            "report.txt\nX-Injected: yes",
            "report.txt\u0000Injected",
        ).forEach { fileName ->
            assertFailsWith<SecurityBoundaryException> {
                HttpHeaderText.contentDispositionAttachment(fileName)
            }
        }

        val encoded = HttpHeaderText.contentDispositionAttachment("目录 \"报告\".txt")
        assertFalse(encoded.contains('\r'))
        assertFalse(encoded.contains('\n'))
        assertTrue(encoded.contains("filename*=UTF-8''"))
        assertTrue(encoded.contains("%E7%9B%AE%E5%BD%95"))
    }

    @Test
    fun pendingActionsAreOwnerBoundExpiringAndSingleUse() {
        var now = 1_000L
        var tokenIndex = 0
        val tokens = listOf(
            "AAAAAAAAAAAAAAAAAAAAAA",
            "BBBBBBBBBBBBBBBBBBBBBB",
            "CCCCCCCCCCCCCCCCCCCCCC",
        )
        val registry = OwnerBoundPendingActionRegistry<String>(
            tokenSource = SecurityTokenSource { tokens[tokenIndex++] },
            nowMs = { now },
            maxPending = 2,
        )
        val owner = PendingActionOwner("device-a", "session-a")
        val wrongOwner = PendingActionOwner("device-a", "session-b")
        val record = registry.issue("request-1", owner, "approve", lifetimeMs = 100)

        assertNull(registry.consume(record.requestId, wrongOwner, record.action, record.token))
        assertNull(registry.consume(record.requestId, owner, "reject", record.token))
        assertNull(registry.consume(record.requestId, owner, record.action, "forged-token-0000000000"))
        assertSame(record, registry.consume(record.requestId, owner, record.action, record.token))
        assertNull(registry.consume(record.requestId, owner, record.action, record.token))

        val expired = registry.issue("request-2", owner, "approve", lifetimeMs = 10)
        now = expired.expiresAtMs
        assertNull(registry.consume(expired.requestId, owner, expired.action, expired.token))
    }

    private fun tinyNetworkBudget() = NetworkWorkBudget(
        maxHeaderLineBytes = 8,
        maxHeaderBytes = 16,
        maxHeaderCount = 2,
        maxPreAuthBodyBytes = 8,
        maxBufferedBodyBytes = 8,
        maxRequestBodyBytes = 16,
        maxResponseBytes = 16,
        maxParsedItems = 2,
        maxConnections = 3,
        reservedControlConnections = 1,
        maxPeerSessions = 2,
        maxPendingActions = 2,
        maxRetainedEvents = 2,
        maxQueueFrames = 2,
        maxPaginationCalls = 2,
        handshakeDeadlineMs = 10,
        headerDeadlineMs = 10,
        idleReadDeadlineMs = 10,
        totalRequestDeadlineMs = 10,
        shutdownDeadlineMs = 10,
        maxDurationMs = 10,
    )
}
