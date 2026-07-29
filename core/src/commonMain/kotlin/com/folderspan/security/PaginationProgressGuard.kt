package com.folderspan.security

class PaginationProgressGuard<T>(
    private val maxCalls: Int = NetworkSecurityDefaults.networkWork.maxPaginationCalls,
    private val stateKey: (T) -> String = { value -> value.toString() },
    private val advances: (previous: T, next: T) -> Boolean = { previous, next -> previous != next },
) {
    private val seen = mutableSetOf<String>()
    private var previous: T? = null
    var calls: Int = 0
        private set

    fun record(next: T?): T {
        if (next == null) {
            throw SecurityBoundaryException("MISSING_CONTINUATION", "Continuation state is missing")
        }
        calls++
        if (calls > maxCalls) {
            throw SecurityBoundaryException("PAGINATION_CALLS", "Pagination call budget exceeded")
        }
        val key = stateKey(next)
        if (key.isBlank() || !seen.add(key)) {
            throw SecurityBoundaryException("REPEATED_CONTINUATION", "Continuation state repeated")
        }
        previous?.let { current ->
            if (!advances(current, next)) {
                throw SecurityBoundaryException("NON_ADVANCING_CONTINUATION", "Continuation state did not advance")
            }
        }
        previous = next
        return next
    }
}
