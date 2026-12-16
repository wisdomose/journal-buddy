package com.wisdomose.journalbuddy.data.api

import com.wisdomose.journalbuddy.api.apis.AuthApi
import com.wisdomose.journalbuddy.api.apis.MeApi
import com.wisdomose.journalbuddy.data.session.SessionGate
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

val JbJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

/**
 * Better Auth refuses POSTs that carry no Origin header (its CSRF check), so the app names the site's
 * own origin on every `/api/auth` call, as a browser on journal.wisdomose.com would.
 */
class OriginInterceptor(private val origin: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.encodedPath.startsWith("/api/auth/")) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Origin", origin).build())
    }
}

/** `Authorization: Bearer <token>` on every call; on a 401 from `/api/v1` the session has ended. */
class SessionInterceptor(private val session: SessionGate) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = session.tokenBlocking()
        val request = chain.request().let { r ->
            if (token == null) r else r.newBuilder().header("Authorization", "Bearer $token").build()
        }
        val response = chain.proceed(request)
        if (response.code == 401 && token != null && request.url.encodedPath.startsWith("/api/v1/")) {
            session.markEnded()
        }
        return response
    }
}

/**
 * Keeps only Better Auth's passkey challenge cookie, between asking for passkey options and sending the
 * signed result back: the server finds the challenge through it. Nothing else is stored; the session
 * travels as a bearer token, not a cookie.
 */
class PasskeyChallengeCookieJar : CookieJar {
    private val cookies = mutableMapOf<String, Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            if (!isChallengeCookie(cookie.name)) continue
            if (cookie.expiresAt <= System.currentTimeMillis()) this.cookies.remove(cookie.name)
            else this.cookies[cookie.name] = cookie
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!url.encodedPath.startsWith("/api/auth/passkey/")) return emptyList()
        val now = System.currentTimeMillis()
        cookies.values.removeAll { it.expiresAt <= now }
        return cookies.values.filter { it.matches(url) }
    }

    companion object {
        /** `better-auth-passkey`, with Better Auth's cookie prefix and `__Secure-` over HTTPS. */
        fun isChallengeCookie(name: String) = name.endsWith("better-auth-passkey")
    }
}

class Http(baseUrl: String, session: SessionGate) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .cookieJar(PasskeyChallengeCookieJar())
        .addInterceptor(OriginInterceptor(baseUrl.trimEnd('/')))
        .addInterceptor(SessionInterceptor(session))
        .build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl.trimEnd('/') + "/")
        .client(client)
        .addConverterFactory(JbJson.asConverterFactory("application/json".toMediaType()))
        .build()

    val betterAuth: BetterAuthService = retrofit.create(BetterAuthService::class.java)
    // /api/v1: the generated client's interfaces, one per tag.
    val me: MeApi = retrofit.create(MeApi::class.java)
    val emailLinks: AuthApi = retrofit.create(AuthApi::class.java)
}
