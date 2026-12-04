package vn.team03.bepnha

class AiRateLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxRequestsPerWindow: Int = 12,
    private val windowMs: Long = 60_000L,
    private val minIntervalMs: Long = 1_500L,
) {
    sealed interface Decision {
        data object Allowed : Decision
        data class Limited(val retryAfterSeconds: Int) : Decision
    }

    init {
        require(maxRequestsPerWindow > 0 && windowMs > 0 && minIntervalMs >= 0)
    }

    private val requests = ArrayDeque<Long>()
    private var lastRequest: Long? = null

    @Synchronized
    fun tryAcquire(): Decision {
        val now = clock().coerceAtLeast(lastRequest ?: Long.MIN_VALUE)
        while (requests.isNotEmpty() && now - requests.first() >= windowMs) requests.removeFirst()

        val cooldown = lastRequest?.let { minIntervalMs - (now - it) } ?: 0L
        val windowWait = if (requests.size >= maxRequestsPerWindow) windowMs - (now - requests.first()) else 0L
        val waitMs = maxOf(cooldown, windowWait)
        if (waitMs > 0) {
            val seconds = 1 + (waitMs - 1) / 1_000
            return Decision.Limited(seconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }

        requests.addLast(now)
        lastRequest = now
        return Decision.Allowed
    }
}
