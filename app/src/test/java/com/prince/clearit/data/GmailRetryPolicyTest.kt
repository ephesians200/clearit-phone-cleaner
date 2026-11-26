package com.prince.clearit.data

import com.prince.clearit.data.email.GmailRetryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailRetryPolicyTest {
    private val userRate = """{"error":{"code":403,"errors":[{"reason":"userRateLimitExceeded"}],"status":"PERMISSION_DENIED"}}"""
    private val rate = """{"error":{"code":403,"errors":[{"reason":"rateLimitExceeded"}]}}"""

    @Test fun userRateLimitIsRetried() {
        // The original check was case-sensitive and missed this exact reason, aborting the scan at ~540/1000.
        assertTrue(GmailRetryPolicy.isRetryable(403, userRate))
        assertTrue(GmailRetryPolicy.isThrottle(403, userRate))
    }

    @Test fun otherRateLimitShapesAreRetried() {
        assertTrue(GmailRetryPolicy.isRetryable(403, rate))
        assertTrue(GmailRetryPolicy.isRetryable(429, "Too many concurrent requests for user"))
        assertTrue(GmailRetryPolicy.isRetryable(503, ""))
        assertTrue(GmailRetryPolicy.isRetryable(408, ""))
    }

    @Test fun permanentErrorsAreNotRetried() {
        assertFalse(GmailRetryPolicy.isRetryable(401, ""))
        assertFalse(GmailRetryPolicy.isRetryable(404, ""))
        assertFalse(GmailRetryPolicy.isRetryable(403, """{"error":{"errors":[{"reason":"insufficientPermissions"}]}}"""))
        assertFalse(GmailRetryPolicy.isThrottle(503, ""))
    }

    @Test fun backoffGrowsAndIsCapped() {
        val waits = (0..7).map { GmailRetryPolicy.backoffMs(it, null, 0.5) }
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 20000L, 20000L, 20000L), waits)
    }

    @Test fun retryAfterWinsButIsCapped() {
        assertEquals(3000L, GmailRetryPolicy.backoffMs(0, 3, 0.5))
        assertEquals(20000L, GmailRetryPolicy.backoffMs(0, 600, 0.5))
    }

    @Test fun jitterStaysInBand() {
        assertEquals(750L, GmailRetryPolicy.backoffMs(0, null, 0.0))
        assertEquals(1250L, GmailRetryPolicy.backoffMs(0, null, 1.0))
    }
}
