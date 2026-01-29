package app.filemanager.signaling

internal class RateLimiter(private val perSecond: Int) {
    private var windowStartMs: Long = nowMs()
    private var count: Int = 0

    fun tryConsume(nowMs: Long = nowMs()): Boolean {
        if (nowMs - windowStartMs >= 1000) {
            windowStartMs = nowMs
            count = 0
        }
        count += 1
        return count <= perSecond
    }
}

private fun nowMs(): Long = System.currentTimeMillis()
