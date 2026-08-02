package com.folderspan.service.http.server.linkshare

import com.folderspan.security.NetworkSecurityDefaults
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

internal const val LINK_SHARE_PASSWORD_MAX_ATTEMPTS_PER_SOURCE = 6
internal const val LINK_SHARE_PASSWORD_ATTEMPT_WINDOW_MS = 60_000L

internal enum class LinkSharePasswordAttemptRejection {
    SOURCE_BUDGET,
    GLOBAL_BUDGET,
    TRACKING_CAPACITY,
}

internal sealed interface LinkSharePasswordAttemptDecision {
    data object Allowed : LinkSharePasswordAttemptDecision

    data class Rejected(
        val reason: LinkSharePasswordAttemptRejection,
        val retryAfterMs: Long,
    ) : LinkSharePasswordAttemptDecision
}

internal class LinkSharePasswordAttemptLimiter(
    private val maxAttemptsPerSource: Int = LINK_SHARE_PASSWORD_MAX_ATTEMPTS_PER_SOURCE,
    private val maxGlobalAttempts: Int =
        (NetworkSecurityDefaults.networkWork.maxPendingActions / 2).coerceAtLeast(1),
    private val maxTrackedSources: Int = NetworkSecurityDefaults.networkWork.maxPendingActions,
    private val windowMs: Long = LINK_SHARE_PASSWORD_ATTEMPT_WINDOW_MS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()
    private val sourceWindows = mutableMapOf<String, SourceAttemptWindow>()
    private var globalWindowStartedAtMs: Long? = null
    private var globalAttempts: Int = 0

    init {
        require(maxAttemptsPerSource > 0)
        require(maxGlobalAttempts > 0)
        require(maxTrackedSources > 0)
        require(windowMs > 0L)
    }

    suspend fun tryBeginAttempt(remoteHost: String?): LinkSharePasswordAttemptDecision {
        val source = normalizeSource(remoteHost)
        return mutex.withLock {
            val now = nowMs()
            purgeExpiredSourceWindows(now)
            resetExpiredGlobalWindow(now)

            val globalStartedAt = globalWindowStartedAtMs
            if (globalStartedAt != null && globalAttempts >= maxGlobalAttempts) {
                return@withLock LinkSharePasswordAttemptDecision.Rejected(
                    reason = LinkSharePasswordAttemptRejection.GLOBAL_BUDGET,
                    retryAfterMs = remainingWindowMs(globalStartedAt, now),
                )
            }

            val existing = sourceWindows[source]
            if (existing != null && existing.attempts >= maxAttemptsPerSource) {
                return@withLock LinkSharePasswordAttemptDecision.Rejected(
                    reason = LinkSharePasswordAttemptRejection.SOURCE_BUDGET,
                    retryAfterMs = remainingWindowMs(existing.startedAtMs, now),
                )
            }
            if (existing == null && sourceWindows.size >= maxTrackedSources) {
                val retryAfterMs = sourceWindows.values
                    .minOfOrNull { window -> remainingWindowMs(window.startedAtMs, now) }
                    ?: windowMs
                return@withLock LinkSharePasswordAttemptDecision.Rejected(
                    reason = LinkSharePasswordAttemptRejection.TRACKING_CAPACITY,
                    retryAfterMs = retryAfterMs,
                )
            }

            val sourceWindow = existing ?: SourceAttemptWindow(startedAtMs = now).also { window ->
                sourceWindows[source] = window
            }
            sourceWindow.attempts++
            if (globalWindowStartedAtMs == null) {
                globalWindowStartedAtMs = now
            }
            globalAttempts++
            LinkSharePasswordAttemptDecision.Allowed
        }
    }

    suspend fun recordSuccess(remoteHost: String?) {
        val source = normalizeSource(remoteHost)
        mutex.withLock {
            val removed = sourceWindows.remove(source)
            if (removed != null && globalAttempts > 0) {
                globalAttempts = (globalAttempts - removed.attempts).coerceAtLeast(0)
                if (globalAttempts == 0) {
                    globalWindowStartedAtMs = null
                }
            }
        }
    }

    private fun purgeExpiredSourceWindows(now: Long) {
        sourceWindows.entries.removeAll { entry ->
            hasWindowExpired(entry.value.startedAtMs, now)
        }
    }

    private fun resetExpiredGlobalWindow(now: Long) {
        val startedAt = globalWindowStartedAtMs ?: return
        if (hasWindowExpired(startedAt, now)) {
            globalWindowStartedAtMs = null
            globalAttempts = 0
        }
    }

    private fun hasWindowExpired(startedAt: Long, now: Long): Boolean {
        return now >= startedAt && now - startedAt >= windowMs
    }

    private fun remainingWindowMs(startedAt: Long, now: Long): Long {
        if (now < startedAt) return windowMs
        return (windowMs - (now - startedAt)).coerceAtLeast(1L)
    }

    private fun normalizeSource(remoteHost: String?): String {
        return remoteHost
            ?.trim()
            ?.lowercase()
            ?.take(MAX_SOURCE_LENGTH)
            ?.takeIf(String::isNotEmpty)
            ?: UNKNOWN_SOURCE
    }

    private data class SourceAttemptWindow(
        val startedAtMs: Long,
        var attempts: Int = 0,
    )

    private companion object {
        const val MAX_SOURCE_LENGTH = 128
        const val UNKNOWN_SOURCE = "<unknown>"
    }
}
