package com.folderspan.security

fun interface SecurityTokenSource {
    fun nextToken(): String
}

data class PendingActionOwner(
    val principalId: String,
    val sessionId: String,
) {
    init {
        require(principalId.isNotBlank())
        require(sessionId.isNotBlank())
    }
}

data class OwnerBoundPendingAction<A>(
    val requestId: String,
    val owner: PendingActionOwner,
    val action: A,
    val token: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
)

class OwnerBoundPendingActionRegistry<A>(
    private val tokenSource: SecurityTokenSource = SecurityTokenSource { secureRandomToken() },
    private val nowMs: () -> Long,
    private val maxPending: Int = NetworkSecurityDefaults.networkWork.maxPendingActions,
) {
    private val records = linkedMapOf<String, OwnerBoundPendingAction<A>>()

    init {
        require(maxPending > 0)
    }

    fun issue(
        requestId: String,
        owner: PendingActionOwner,
        action: A,
        lifetimeMs: Long,
    ): OwnerBoundPendingAction<A> {
        require(requestId.isNotBlank())
        require(lifetimeMs > 0L)
        purgeExpired()
        if (records.containsKey(requestId)) {
            throw SecurityBoundaryException("DUPLICATE_REQUEST_ID", "Pending action request ID is already active")
        }
        if (records.size >= maxPending) {
            val oldest = records.minByOrNull { entry -> entry.value.createdAtMs }?.key
            if (oldest != null) records.remove(oldest)
        }
        val token = tokenSource.nextToken()
        if (token.length < MIN_TOKEN_CHARACTERS || records.values.any { record -> constantTimeEquals(record.token, token) }) {
            throw SecurityBoundaryException("WEAK_ACTION_TOKEN", "Action token source returned an invalid token")
        }
        val now = nowMs()
        if (Long.MAX_VALUE - now < lifetimeMs) {
            throw SecurityBoundaryException("INVALID_ACTION_EXPIRY", "Pending action expiry overflow")
        }
        val record = OwnerBoundPendingAction(
            requestId = requestId,
            owner = owner,
            action = action,
            token = token,
            createdAtMs = now,
            expiresAtMs = now + lifetimeMs,
        )
        records[requestId] = record
        return record
    }

    fun consume(
        requestId: String,
        owner: PendingActionOwner,
        action: A,
        token: String,
    ): OwnerBoundPendingAction<A>? {
        purgeExpired()
        val record = records[requestId] ?: return null
        if (record.owner != owner || record.action != action || !constantTimeEquals(record.token, token)) {
            return null
        }
        records.remove(requestId)
        return record
    }

    fun removeOwner(owner: PendingActionOwner): Int {
        val before = records.size
        records.entries.removeAll { entry -> entry.value.owner == owner }
        return before - records.size
    }

    fun purgeExpired(): Int {
        val now = nowMs()
        val before = records.size
        records.entries.removeAll { entry -> entry.value.expiresAtMs <= now }
        return before - records.size
    }

    internal fun constantTimeEquals(left: String, right: String): Boolean {
        val leftBytes = left.encodeToByteArray()
        val rightBytes = right.encodeToByteArray()
        var difference = leftBytes.size xor rightBytes.size
        val iterations = maxOf(leftBytes.size, rightBytes.size)
        repeat(iterations) { index ->
            val leftByte = if (index < leftBytes.size) leftBytes[index].toInt() else 0
            val rightByte = if (index < rightBytes.size) rightBytes[index].toInt() else 0
            difference = difference or (leftByte xor rightByte)
        }
        return difference == 0
    }

    companion object {
        private const val MIN_TOKEN_CHARACTERS = 22
    }
}
