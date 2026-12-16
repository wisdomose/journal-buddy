package com.wisdomose.journalbuddy

import com.wisdomose.journalbuddy.data.api.Http
import com.wisdomose.journalbuddy.data.api.PasskeyChallengeCookieJar
import com.wisdomose.journalbuddy.data.auth.AuthError
import com.wisdomose.journalbuddy.data.auth.AuthRepository
import com.wisdomose.journalbuddy.data.auth.AuthResult
import com.wisdomose.journalbuddy.data.session.SessionGate
import com.wisdomose.journalbuddy.data.session.TokenStore
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The app's side of the auth contract, against a fake server speaking Better Auth's responses. */
class AuthHttpTest {
    private class FakeSession : TokenStore, SessionGate {
        var stored: String? = null
        var ended = false
        override suspend fun token() = stored
        override suspend fun save(token: String) { stored = token }
        override suspend fun clear() { stored = null }
        override suspend fun takePasskeyOffer() = true
        override fun tokenBlocking() = stored
        override fun markEnded() { stored = null; ended = true }
    }

    private val server = MockWebServer()
    private val session = FakeSession()
    private lateinit var auth: AuthRepository

    @Before fun setUp() {
        server.start()
        val http = Http(server.url("/").toString(), session)
        auth = AuthRepository(http.betterAuth, http.me, http.emailLinks, session)
    }

    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String, vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json")
            .apply { headers.forEach { addHeader(it.first, it.second) } }.build()

    @Test fun `sign-in keeps the set-auth-token header and sends the site origin`() = runBlocking {
        server.enqueue(json(200, """{"token":"abc","user":{}}""", "set-auth-token" to "abc.sig"))
        assertEquals(AuthResult.Ok(Unit), auth.signIn(" you@example.com ", "correct horse battery"))
        assertEquals("abc.sig", session.stored)
        val request = server.takeRequest()
        assertEquals("/api/auth/sign-in/email", request.url.encodedPath)
        assertEquals(server.url("/").toString().trimEnd('/'), request.headers["Origin"])
        assertTrue(request.body!!.utf8().contains("\"email\":\"you@example.com\""))
    }

    @Test fun `bearer goes on API calls, and a 401 from api-v1 ends the session`() = runBlocking {
        session.stored = "abc.sig"
        server.enqueue(json(401, """{"type":"about:blank","status":401,"code":"unauthorized"}"""))
        val result = auth.me()
        assertEquals(AuthResult.Failed(AuthError.Unauthorized), result)
        val request = server.takeRequest()
        assertEquals("Bearer abc.sig", request.headers["Authorization"])
        assertNull(request.headers["Origin"]) // only Better Auth's routes need it
        assertTrue(session.ended)
    }

    @Test fun `rate limiting and offline are told apart from wrong passwords`() = runBlocking {
        server.enqueue(json(429, """{"message":"Too many requests"}""", "X-Retry-After" to "287"))
        assertEquals(AuthResult.Failed(AuthError.RateLimited(287)), auth.signIn("a@b.co", "x"))
        server.enqueue(json(401, """{"code":"INVALID_EMAIL_OR_PASSWORD","message":"Invalid email or password"}"""))
        assertEquals(AuthResult.Failed(AuthError.WrongPassword), auth.signIn("a@b.co", "x"))
        server.close()
        assertEquals(AuthResult.Failed(AuthError.Offline), auth.signIn("a@b.co", "x"))
    }

    @Test fun `passkey challenge cookie is carried from options to verify, and nothing else is kept`() = runBlocking {
        session.stored = "abc.sig"
        server.enqueue(
            json(200, """{"challenge":"c1","rp":{"id":"journal.wisdomose.com","name":"Journal Buddy"}}""",
                "Set-Cookie" to "__Secure-better-auth-passkey=tok.sig; Path=/; HttpOnly; Max-Age=300",
                "Set-Cookie" to "__Secure-better-auth.session_token=should-not-keep; Path=/; HttpOnly"),
        )
        server.enqueue(json(200, """{"id":"p1","name":"Pixel 8"}"""))
        val options = auth.passkeyRegistrationOptions()
        assertTrue((options as AuthResult.Ok).value.contains("\"challenge\":\"c1\""))
        assertEquals(AuthResult.Ok(Unit), auth.passkeyVerifyRegistration("""{"id":"cred","response":{}}""", "Pixel 8"))
        server.takeRequest()
        val verify = server.takeRequest()
        assertEquals("/api/auth/passkey/verify-registration", verify.url.encodedPath)
        assertEquals("__Secure-better-auth-passkey=tok.sig", verify.headers["Cookie"])
        assertEquals("Bearer abc.sig", verify.headers["Authorization"])
        assertTrue(verify.body!!.utf8().contains("\"response\":{\"id\":\"cred\""))
    }

    @Test fun `the cookie jar only ever offers the challenge cookie to passkey routes`() {
        val jar = PasskeyChallengeCookieJar()
        val url = "https://journal.wisdomose.com/api/auth/passkey/generate-authenticate-options".toHttpUrl()
        jar.saveFromResponse(url, listOfNotNull(Cookie.parse(url, "__Secure-better-auth-passkey=v; Path=/; Max-Age=300")))
        assertEquals(1, jar.loadForRequest("https://journal.wisdomose.com/api/auth/passkey/verify-authentication".toHttpUrl()).size)
        assertEquals(0, jar.loadForRequest("https://journal.wisdomose.com/api/v1/me".toHttpUrl()).size)
    }

    @Test fun `an email link status this build doesn't know reads as expired, not a crash`() = runBlocking {
        server.enqueue(json(200, """{"status":"revoked"}"""))
        val result = auth.checkLink(com.wisdomose.journalbuddy.links.EmailLinkKind.Reset, "you@example.com", "123456")
        assertEquals(AuthResult.Ok(com.wisdomose.journalbuddy.data.auth.LinkStatus.Expired), result)
        assertEquals("/api/v1/auth/email-links/check", server.takeRequest().url.encodedPath)
    }
}
