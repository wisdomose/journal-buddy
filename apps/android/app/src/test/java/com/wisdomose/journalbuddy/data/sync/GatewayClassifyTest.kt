package com.wisdomose.journalbuddy.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** How a server answer becomes an outbox outcome (PLAN.md §9). */
class GatewayClassifyTest {
    private fun of(status: Int, code: String?) = RetrofitGateway.classify<Unit>(status, code) { "server copy" }

    @Test
    fun `a version conflict carries the server copy`() = assertEquals(Outcome.Conflict("server copy"), of(409, "version_conflict"))

    @Test
    fun `a missing FX rate is tried again later`() = assertEquals(Outcome.Retry("fx_rate_unavailable"), of(503, "fx_rate_unavailable"))

    @Test
    fun `rate limits and server faults are tried again`() {
        assertEquals(Outcome.Retry("rate_limited", retryAfterMillis = RetrofitGateway.DEFAULT_RETRY_AFTER_MILLIS), of(429, "rate_limited"))
        assertEquals(Outcome.Retry("http 502"), of(502, null))
    }

    @Test
    fun `a 429 carries the server's Retry-After`() {
        assertEquals(Outcome.Retry("too_many_requests", retryAfterMillis = 7_000), RetrofitGateway.classify<Unit>(429, "too_many_requests", 7_000) { null })
        assertTrue(Outcome.Retry("x", retryAfterMillis = 1).stopsRun)
        assertFalse(Outcome.Retry("x").stopsRun)
    }

    @Test
    fun `Retry-After is read as seconds or as an HTTP date, and capped`() {
        val now = Instant.parse("2026-12-15T10:00:00Z")
        assertEquals(120_000L, RetrofitGateway.retryAfterMillis("120", now))
        assertEquals(90_000L, RetrofitGateway.retryAfterMillis("Tue, 15 Dec 2026 10:01:30 GMT", now))
        assertEquals("a date already past is no wait", 0L, RetrofitGateway.retryAfterMillis("Tue, 15 Dec 2026 09:00:00 GMT", now))
        assertEquals(RetrofitGateway.MAX_RETRY_AFTER_MILLIS, RetrofitGateway.retryAfterMillis("999999", now))
        assertNull(RetrofitGateway.retryAfterMillis("soon", now))
        assertNull(RetrofitGateway.retryAfterMillis(null, now))
    }

    @Test
    fun `401 signs out`() = assertEquals(Outcome.SignedOut, of(401, "unauthorized"))

    @Test
    fun `anything else is refused for good`() {
        assertEquals(Outcome.Refused(422, "validation_failed"), of(422, "validation_failed"))
        assertEquals(Outcome.Refused(409, "duplicate"), of(409, "duplicate"))
    }
}
