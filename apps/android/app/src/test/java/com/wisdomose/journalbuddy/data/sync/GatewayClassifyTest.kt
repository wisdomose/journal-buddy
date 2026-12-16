package com.wisdomose.journalbuddy.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

/** How a server answer becomes an outbox outcome (PLAN.md §9). */
class GatewayClassifyTest {
    private fun of(status: Int, code: String?) = RetrofitGateway.classify<Unit>(status, code) { "server copy" }

    @Test
    fun `a version conflict carries the server copy`() = assertEquals(Outcome.Conflict("server copy"), of(409, "version_conflict"))

    @Test
    fun `a missing FX rate is tried again later`() = assertEquals(Outcome.Retry("fx_rate_unavailable"), of(503, "fx_rate_unavailable"))

    @Test
    fun `rate limits and server faults are tried again`() {
        assertEquals(Outcome.Retry("rate_limited"), of(429, "rate_limited"))
        assertEquals(Outcome.Retry("http 502"), of(502, null))
    }

    @Test
    fun `401 signs out`() = assertEquals(Outcome.SignedOut, of(401, "unauthorized"))

    @Test
    fun `anything else is refused for good`() {
        assertEquals(Outcome.Refused(422, "validation_failed"), of(422, "validation_failed"))
        assertEquals(Outcome.Refused(409, "duplicate"), of(409, "duplicate"))
    }
}
