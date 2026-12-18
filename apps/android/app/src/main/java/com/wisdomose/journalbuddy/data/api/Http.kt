package com.wisdomose.journalbuddy.data.api

import com.wisdomose.journalbuddy.api.apis.AccountsApi
import com.wisdomose.journalbuddy.api.apis.AnalyticsApi
import com.wisdomose.journalbuddy.api.apis.AuthApi
import com.wisdomose.journalbuddy.api.apis.CalendarApi
import com.wisdomose.journalbuddy.api.apis.CompareApi
import com.wisdomose.journalbuddy.api.apis.DashboardApi
import com.wisdomose.journalbuddy.api.apis.FoldersApi
import com.wisdomose.journalbuddy.api.apis.FxRatesApi
import com.wisdomose.journalbuddy.api.apis.MeApi
import com.wisdomose.journalbuddy.api.apis.PlaybookApi
import com.wisdomose.journalbuddy.api.apis.ReportsApi
import com.wisdomose.journalbuddy.api.apis.ReviewsApi
import com.wisdomose.journalbuddy.api.apis.ScreenshotsApi
import com.wisdomose.journalbuddy.api.apis.SearchApi
import com.wisdomose.journalbuddy.api.apis.SettingsApi
import com.wisdomose.journalbuddy.api.apis.SyncApi
import com.wisdomose.journalbuddy.api.apis.TradesApi
import com.wisdomose.journalbuddy.data.session.SessionGate
import kotlinx.serialization.json.Json
import android.util.Log
import com.wisdomose.journalbuddy.BuildConfig
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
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

/**
 * Debug and test builds: each API call's start, result and time in logcat (tag `JbHttp`), with how many
 * calls were running and queued when it started, to find calls that hang. Method and path only: never
 * headers, query strings or bodies.
 */
class CallTimer(private val dispatcher: () -> Dispatcher) : EventListener() {
    private var startedAt = 0L
    private var status = 0

    private fun Call.label() = "${request().method} ${request().url.encodedPath}"
    private fun elapsedMs() = (System.nanoTime() - startedAt) / 1_000_000

    override fun callStart(call: Call) {
        startedAt = System.nanoTime()
        val d = dispatcher()
        Log.i(TAG, "start ${call.label()} (running ${d.runningCallsCount()}, queued ${d.queuedCallsCount()})")
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        status = response.code
    }

    override fun callEnd(call: Call) {
        Log.i(TAG, "end ${call.label()} $status ${elapsedMs()}ms")
    }

    override fun callFailed(call: Call, ioe: IOException) {
        Log.w(TAG, "failed ${call.label()} ${elapsedMs()}ms: ${ioe.javaClass.simpleName} ${ioe.message}")
    }

    override fun canceled(call: Call) {
        Log.w(TAG, "canceled ${call.label()} ${elapsedMs()}ms")
    }

    companion object {
        const val TAG = "JbHttp"
    }
}

class Http(baseUrl: String, session: SessionGate, logCalls: Boolean = BuildConfig.DEBUG) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // A whole call, queueing for a connection included, never waits longer than this: a stuck call
        // would otherwise hold the sync lock and stop every sync after it.
        .callTimeout(60, TimeUnit.SECONDS)
        .apply { if (logCalls) eventListenerFactory { CallTimer { client.dispatcher } } }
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
    val trades: TradesApi = retrofit.create(TradesApi::class.java)
    val screenshots: ScreenshotsApi = retrofit.create(ScreenshotsApi::class.java)
    val reviews: ReviewsApi = retrofit.create(ReviewsApi::class.java)
    val sync: SyncApi = retrofit.create(SyncApi::class.java)
    val fxRates: FxRatesApi = retrofit.create(FxRatesApi::class.java)
    val accounts: AccountsApi = retrofit.create(AccountsApi::class.java)
    val settings: SettingsApi = retrofit.create(SettingsApi::class.java)
    val dashboard: DashboardApi = retrofit.create(DashboardApi::class.java)
    val calendar: CalendarApi = retrofit.create(CalendarApi::class.java)
    val analytics: AnalyticsApi = retrofit.create(AnalyticsApi::class.java)
    val playbook: PlaybookApi = retrofit.create(PlaybookApi::class.java)
    val compare: CompareApi = retrofit.create(CompareApi::class.java)
    val folders: FoldersApi = retrofit.create(FoldersApi::class.java)
    val search: SearchApi = retrofit.create(SearchApi::class.java)
    val reports: ReportsApi = retrofit.create(ReportsApi::class.java)
    val playbookPatches: PlaybookPatches = retrofit.create(PlaybookPatches::class.java)

    /**
     * For presigned storage URLs (screenshot uploads to R2): none of the API's interceptors, because a
     * presigned URL is signed by its query string and refuses a request that also carries Authorization.
     */
    val storage: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()
}
