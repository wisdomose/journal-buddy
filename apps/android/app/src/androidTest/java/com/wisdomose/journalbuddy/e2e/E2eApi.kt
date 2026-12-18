package com.wisdomose.journalbuddy.e2e

import com.wisdomose.journalbuddy.BuildConfig
import com.wisdomose.journalbuddy.data.UuidV7
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Talks to the API the end-to-end run started from source (BuildConfig.BASE_URL, the runner as the
 * emulator sees it), to set up what a test starts from and to check what the app sent. Runs on the
 * test thread, never the main one.
 */
object E2eApi {
    private val base = BuildConfig.BASE_URL.trimEnd('/')
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON = "application/json".toMediaType()
    const val PASSWORD = "correct horse battery"

    class Response(val status: Int, val body: JsonElement, val headers: okhttp3.Headers) {
        val obj get() = body.jsonObject
        val array get() = body.jsonArray
    }

    /** Better Auth allows a few sign-ups per address; each test user signs up from its own made-up one. */
    private fun ip() = "198.51.${Random.nextInt(0, 255)}.${Random.nextInt(1, 255)}"

    fun email(prefix: String) = "$prefix-${UuidV7.new().takeLast(12)}@example.com"

    private fun send(method: String, path: String, body: JsonElement?, headers: Map<String, String>): Response {
        val request = Request.Builder().url(base + path).apply {
            headers.forEach { (k, v) -> header(k, v) }
            method(method, body?.toString()?.toRequestBody(JSON) ?: if (method == "GET" || method == "DELETE") null else "".toRequestBody(JSON))
        }.build()
        http.newCall(request).execute().use { res ->
            val text = res.body.string()
            val parsed = if (text.isBlank()) JsonNull else runCatching { json.parseToJsonElement(text) }.getOrElse { JsonPrimitive(text) }
            return Response(res.code, parsed, res.headers)
        }
    }

    private fun check(res: Response, what: String): Response {
        check(res.status in 200..299) { "$what: ${res.status} ${res.body}" }
        return res
    }

    /** The code the API "emailed" to [to], from its test mailbox (NODE_ENV=test only). */
    fun latestCode(to: String): String =
        check(send("GET", "/api/v1/test/mailbox/latest?to=${java.net.URLEncoder.encode(to, "UTF-8")}", null, emptyMap()), "mailbox")
            .obj["code"]!!.jsonPrimitive.content

    /** A verified user, made over HTTP; returns their bearer token. */
    fun signUp(email: String = email("e2e")): String {
        val ip = ip()
        val auth = mapOf("Origin" to base, "cf-connecting-ip" to ip)
        check(send("POST", "/api/auth/sign-up/email", buildJsonObject { put("email", email); put("password", PASSWORD); put("name", "Alex") }, auth), "sign-up")
        val verify = check(send("POST", "/api/auth/email-otp/verify-email", buildJsonObject { put("email", email); put("otp", latestCode(email)) }, auth), "verify")
        return verify.headers["set-auth-token"] ?: error("No set-auth-token")
    }

    class User(val token: String) {
        private fun h(extra: Map<String, String> = emptyMap()) = mapOf("Authorization" to "Bearer $token") + extra
        fun get(path: String) = check(send("GET", "/api/v1$path", null, h()), "GET $path")
        fun post(path: String, body: JsonElement) = check(send("POST", "/api/v1$path", body, h()), "POST $path")
        fun put(path: String, body: JsonElement, headers: Map<String, String> = emptyMap()) = check(send("PUT", "/api/v1$path", body, h(headers)), "PUT $path")

        fun account(name: String = "Main", balance: String = "40000"): String =
            post("/accounts", buildJsonObject { put("name", name); put("accountCurrency", "USD"); put("startingBalance", balance) }).obj["id"]!!.jsonPrimitive.content

        /** "London breakout": risk 0.5% a trade, two rules. */
        fun setup(name: String = "London breakout"): JsonObject = post(
            "/setups",
            buildJsonObject {
                put("name", name); put("riskMode", "pct"); put("riskValue", "0.5")
                put("rules", buildJsonArray {
                    add(buildJsonObject { put("kind", "entry"); put("text", "Mark the Asia range") })
                    add(buildJsonObject { put("kind", "entry"); put("text", "Enter on the retest") })
                })
            },
        ).obj

        /** A testing variant of [setupId], started from its main one; answers its id. */
        fun variant(setupId: String, name: String): String =
            post("/setups/$setupId/variants", buildJsonObject { put("name", name) }).obj["id"]!!.jsonPrimitive.content

        fun instrument(symbol: String): String =
            get("/instruments").array.first { it.jsonObject["symbol"]!!.jsonPrimitive.content == symbol }.jsonObject["id"]!!.jsonPrimitive.content

        /** An open EURUSD long, 1.20 lots, opened two hours ago by default with no setup (risk 0.5%). */
        fun openTrade(accountId: String, notes: String? = null, openedAgo: java.time.Duration = java.time.Duration.ofHours(2)): String {
            val id = UuidV7.new()
            put("/trades/$id", tradeBody(accountId, instrument("EURUSD"), notes, openedAgo))
            return id
        }

        fun tradeBody(accountId: String, instrumentId: String, notes: String? = null, openedAgo: java.time.Duration = java.time.Duration.ofHours(2)) = buildJsonObject {
            put("accountId", accountId); put("instrumentId", instrumentId); put("direction", "long")
            put("entryPrice", "1.08450"); put("stopPrice", "1.08290"); put("targetPrice", "1.08866")
            put("size", "1.20"); put("riskMode", "pct"); put("riskValue", "0.5")
            put("openedAt", Instant.now().minus(openedAgo).truncatedTo(ChronoUnit.SECONDS).toString())
            put("exits", JsonArray(emptyList()))
            if (notes != null) put("notes", notes)
            put("clientUpdatedAt", Instant.now().toString())
        }

        /**
         * A closed EURUSD long like [openTrade] (16 pips of risk), fully exited at [exitPrice] [closedAgo] ago.
         * 1.08770 is +2R, 1.08290 −1R.
         */
        fun closedTrade(
            accountId: String,
            exitPrice: String,
            openedAgo: java.time.Duration = java.time.Duration.ofMinutes(30),
            closedAgo: java.time.Duration = java.time.Duration.ofMinutes(10),
            setupId: String? = null,
            variantId: String? = null,
        ): String {
            val id = UuidV7.new()
            val open = tradeBody(accountId, instrument("EURUSD"), openedAgo = openedAgo)
            val playbook = buildJsonObject {
                if (setupId != null) put("setupId", setupId)
                if (variantId != null) put("variantId", variantId)
            }
            put("/trades/$id", JsonObject(open + playbook + ("exits" to buildJsonArray {
                add(buildJsonObject {
                    put("id", UuidV7.new()); put("price", exitPrice); put("size", "1.20")
                    put("at", Instant.now().minus(closedAgo).truncatedTo(ChronoUnit.SECONDS).toString())
                })
            })))
            return id
        }

        fun trades(): List<JsonObject> = get("/trades?limit=50").obj["items"]!!.jsonArray.map { it.jsonObject }
        fun trade(id: String): Response = get("/trades/$id")
    }
}
