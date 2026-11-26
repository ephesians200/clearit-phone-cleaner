package com.prince.clearit.data.email

/**
 * When and how long to retry a Gmail call. Plain Kotlin, no Android types, so it is unit-tested directly.
 *
 * Why this exists: Gmail throttles per user. When a scan sends many requests at once it answers 429 or
 * 403 with reason "userRateLimitExceeded" / "rateLimitExceeded". Those are temporary and must be retried.
 * (An earlier version compared case-sensitively against "rateLimitExceeded", which never matches
 * "userRateLimitExceeded", so the first throttled response aborted the whole scan.)
 */
internal object GmailRetryPolicy {
    const val MAX_RETRIES = 6
    private const val BASE_MS = 1_000L
    private const val MAX_WAIT_MS = 20_000L

    /** Rate limiting, as opposed to other temporary failures. All of the team's workers should pause for these. */
    fun isThrottle(code: Int, body: String): Boolean =
        code == 429 ||
            (code == 403 && (body.contains("ratelimit", ignoreCase = true) || body.contains("rate limit", ignoreCase = true)))

    /** Temporary failures worth another try: throttling, request timeout and Google-side 5xx. */
    fun isRetryable(code: Int, body: String): Boolean =
        isThrottle(code, body) || code == 408 || code in 500..504

    /**
     * Wait before retry number [attempt] (0-based): 1s, 2s, 4s, 8s, 16s, then 20s. A Retry-After header from Google
     * wins when present. [jitter] is a random value in 0.0..1.0 that spreads parallel workers apart (-25%..+25%).
     */
    fun backoffMs(attempt: Int, retryAfterSec: Long?, jitter: Double): Long {
        val exp = BASE_MS shl attempt.coerceIn(0, 5)
        val base = if (retryAfterSec != null && retryAfterSec > 0) retryAfterSec * 1_000L else exp
        val spread = 0.75 + 0.5 * jitter.coerceIn(0.0, 1.0)
        return (base.coerceAtMost(MAX_WAIT_MS) * spread).toLong().coerceIn(BASE_MS / 2, MAX_WAIT_MS + MAX_WAIT_MS / 4)
    }
}
