package com.folderspan.notification

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityTokenSource
import com.folderspan.security.secureRandomToken

internal data class NotificationActionCredential(
    val requestId: String,
    val token: String,
)

internal class NotificationActionAuthorizer(
    private val nowMs: () -> Long,
    private val requestIdSource: SecurityTokenSource = SecurityTokenSource { secureRandomToken(16) },
    private val tokenSource: SecurityTokenSource = SecurityTokenSource { secureRandomToken() },
    private val maxPending: Int = NetworkSecurityDefaults.networkWork.maxPendingActions,
) {
    private val lock = Any()
    private val records = linkedMapOf<String, NotificationActionRecord>()

    init {
        require(maxPending > 0)
    }

    fun issue(
        notificationId: Int,
        actionId: String,
        payload: NotificationPayload,
        lifetimeMs: Long,
    ): NotificationActionCredential = synchronized(lock) {
        require(notificationId >= 0)
        require(actionId.isNotBlank())
        require(lifetimeMs > 0L)
        purgeExpiredLocked()
        if (records.size >= maxPending) {
            records.minByOrNull { entry -> entry.value.createdAtMs }?.key?.let(records::remove)
        }
        val requestId = generateUniqueRequestId()
        val token = tokenSource.nextToken()
        require(token.length >= MIN_TOKEN_CHARACTERS)
        val now = nowMs()
        require(Long.MAX_VALUE - now >= lifetimeMs)
        records[requestId] = NotificationActionRecord(
            notificationId = notificationId,
            actionId = actionId,
            payload = payload.toMap(),
            token = token,
            createdAtMs = now,
            expiresAtMs = now + lifetimeMs,
        )
        NotificationActionCredential(requestId, token)
    }

    fun consume(
        requestId: String,
        token: String,
        notificationId: Int,
        actionId: String,
        payload: NotificationPayload,
    ): Boolean = synchronized(lock) {
        purgeExpiredLocked()
        val record = records[requestId] ?: return@synchronized false
        if (
            record.notificationId != notificationId ||
            record.actionId != actionId ||
            record.payload != payload ||
            !constantTimeEquals(record.token, token)
        ) {
            return@synchronized false
        }
        records.remove(requestId)
        true
    }

    fun removeNotification(notificationId: Int): Int = synchronized(lock) {
        val before = records.size
        records.entries.removeAll { entry -> entry.value.notificationId == notificationId }
        before - records.size
    }

    private fun generateUniqueRequestId(): String {
        repeat(MAX_REQUEST_ID_ATTEMPTS) {
            val candidate = requestIdSource.nextToken()
            if (candidate.length >= MIN_REQUEST_ID_CHARACTERS && candidate !in records) return candidate
        }
        error("Unable to issue a unique notification action request ID")
    }

    private fun purgeExpiredLocked() {
        val now = nowMs()
        records.entries.removeAll { entry -> entry.value.expiresAtMs <= now }
    }

    private fun constantTimeEquals(left: String, right: String): Boolean {
        val leftBytes = left.encodeToByteArray()
        val rightBytes = right.encodeToByteArray()
        var difference = leftBytes.size xor rightBytes.size
        repeat(maxOf(leftBytes.size, rightBytes.size)) { index ->
            val leftByte = leftBytes.getOrNull(index)?.toInt() ?: 0
            val rightByte = rightBytes.getOrNull(index)?.toInt() ?: 0
            difference = difference or (leftByte xor rightByte)
        }
        return difference == 0
    }

    private companion object {
        const val MIN_REQUEST_ID_CHARACTERS = 16
        const val MIN_TOKEN_CHARACTERS = 22
        const val MAX_REQUEST_ID_ATTEMPTS = 8
    }
}

private data class NotificationActionRecord(
    val notificationId: Int,
    val actionId: String,
    val payload: NotificationPayload,
    val token: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
)
