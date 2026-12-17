package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.session.SessionGate
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File

/** What the gateway makes of 429s and of a presigned URL's 403, against a fake server (issue #3). */
class RetrofitGatewayTest {
    private val server = MockWebServer()
    private lateinit var gateway: RetrofitGateway
    private val file = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }

    @Before fun setUp() {
        server.start()
        val session = object : SessionGate {
            override fun tokenBlocking() = "token"
            override fun markEnded() = Unit
        }
        val http = Http(server.url("/").toString(), session, logCalls = false)
        gateway = RetrofitGateway(http.trades, http.screenshots, http.reviews, http.sync, http.fxRates, http.me, http.storage)
    }

    @After fun tearDown() = server.close()

    private fun answer(code: Int, vararg headers: Pair<String, String>) = server.enqueue(
        MockResponse.Builder().code(code).body("""{"code":"too_many_requests","status":$code,"title":"x"}""")
            .addHeader("Content-Type", "application/json")
            .apply { headers.forEach { addHeader(it.first, it.second) } }.build(),
    )

    @Test fun `an API 429 carries its Retry-After`() = runBlocking {
        answer(429, "Retry-After" to "7")
        val outcome = gateway.sync(null) as Outcome.Retry
        assertEquals(7_000L, outcome.retryAfterMillis)
    }

    @Test fun `an API 429 without Retry-After waits the default`() = runBlocking {
        answer(429)
        assertEquals(RetrofitGateway.DEFAULT_RETRY_AFTER_MILLIS, (gateway.sync(null) as Outcome.Retry).retryAfterMillis)
    }

    @Test fun `a presigned URL's 403 is a refusal the outbox can act on`() = runBlocking {
        answer(403)
        assertEquals(Outcome.Refused(403, null), gateway.putBytes(server.url("/upload").toString(), file, "image/png"))
    }

    @Test fun `storage's 429 carries its Retry-After, its 5xx is a plain retry`() = runBlocking {
        answer(429, "Retry-After" to "3")
        assertEquals(3_000L, (gateway.putBytes(server.url("/upload").toString(), file, "image/png") as Outcome.Retry).retryAfterMillis)
        answer(503)
        assertEquals(Outcome.Retry("storage 503"), gateway.putBytes(server.url("/upload").toString(), file, "image/png"))
    }
}
