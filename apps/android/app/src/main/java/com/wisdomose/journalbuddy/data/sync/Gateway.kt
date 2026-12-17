package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.apis.FxRatesApi
import com.wisdomose.journalbuddy.api.apis.MeApi
import com.wisdomose.journalbuddy.api.apis.ReviewsApi
import com.wisdomose.journalbuddy.api.apis.ScreenshotsApi
import com.wisdomose.journalbuddy.api.apis.SyncApi
import com.wisdomose.journalbuddy.api.apis.TradesApi
import com.wisdomose.journalbuddy.api.models.DailyReviewConflictDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FxRateDto
import com.wisdomose.journalbuddy.api.models.MeDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.ScreenshotDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadRequestDto
import com.wisdomose.journalbuddy.api.models.SyncDto
import com.wisdomose.journalbuddy.api.models.TradeConflictDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.UpdateScreenshotDto
import com.wisdomose.journalbuddy.data.api.JbJson
import kotlinx.serialization.KSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import retrofit2.Response
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** How a call to the server ended, as the outbox and the sync need to know it. */
sealed interface Outcome<out T> {
    data class Ok<T>(val value: T) : Outcome<T>

    /** 409 `version_conflict`: the server changed it meanwhile; [current] is the server's copy. */
    data class Conflict(val current: Any?) : Outcome<Nothing>

    /**
     * Try again later: no connection, a 5xx, a 429, or 503 `fx_rate_unavailable` (the server has no rate
     * for the trade's date yet). [connection] is true when the phone couldn't reach the server at all,
     * so nothing else in the outbox will get through either. [retryAfterMillis] is set only on a 429:
     * how long the server asked the phone to wait before calling again.
     */
    data class Retry(val reason: String, val connection: Boolean = false, val retryAfterMillis: Long? = null) : Outcome<Nothing> {
        /** Nothing else gets through either: the phone is offline, or the server asked it to wait. */
        val stopsRun: Boolean get() = connection || retryAfterMillis != null
    }

    /** The server refused it for good (400, 404, 409 other than a version conflict, 413). */
    data class Refused(val status: Int, val code: String?) : Outcome<Nothing>

    /** 401: the session ended. The outbox waits for the next sign-in. */
    data object SignedOut : Outcome<Nothing>
}

/** The server calls the outbox and the sync make; [RetrofitGateway] on the phone, a fake in tests. */
interface Gateway {
    suspend fun putTrade(id: String, body: PutTradeDto, ifMatch: Long?): Outcome<TradeDto>
    suspend fun deleteTrade(id: String, ifMatch: Long?): Outcome<Unit>
    /** The server's copy of one trade: what a sync page skipped while the phone had a write for it. */
    suspend fun getTrade(id: String): Outcome<TradeDto>
    suspend fun getReview(date: String): Outcome<DailyReviewDto>
    suspend fun uploadUrl(tradeId: String, request: ScreenshotUploadRequestDto): Outcome<ScreenshotUploadDto>
    /**
     * PUT of the file's bytes to a presigned URL, with exactly the Content-Type that was signed. A 403
     * (an expired or rejected URL) comes back as `Refused(403)`: the outbox asks for a fresh URL once.
     */
    suspend fun putBytes(url: String, file: File, contentType: String): Outcome<Unit>
    suspend fun confirmScreenshot(tradeId: String, id: String): Outcome<ScreenshotDto>
    suspend fun updateScreenshot(tradeId: String, id: String, label: String?, position: Long?): Outcome<ScreenshotDto>
    suspend fun deleteScreenshot(tradeId: String, id: String): Outcome<Unit>
    suspend fun putReview(date: String, body: PutDailyReviewDto, ifMatch: Long?): Outcome<DailyReviewDto>
    suspend fun sync(since: String?): Outcome<SyncDto>
    suspend fun fxRates(from: String, to: String): Outcome<List<FxRateDto>>
    suspend fun me(): Outcome<MeDto>
}

class RetrofitGateway(
    private val trades: TradesApi,
    private val screenshots: ScreenshotsApi,
    private val reviews: ReviewsApi,
    private val syncApi: SyncApi,
    private val fx: FxRatesApi,
    private val meApi: MeApi,
    /** A client without the API's interceptors: a presigned URL carries its own signature. */
    private val storage: OkHttpClient,
) : Gateway {
    override suspend fun putTrade(id: String, body: PutTradeDto, ifMatch: Long?) =
        call(TradeConflictDto.serializer(), { it.current }) { trades.tradesPut(id, body, ifMatch?.toString()) }

    override suspend fun deleteTrade(id: String, ifMatch: Long?) =
        call(TradeConflictDto.serializer(), { it.current }) { trades.tradesDelete(id, ifMatch?.toString()) }

    override suspend fun getTrade(id: String) = call { trades.tradesGet(id) }

    override suspend fun getReview(date: String) = call { reviews.reviewsGet(date) }

    override suspend fun uploadUrl(tradeId: String, request: ScreenshotUploadRequestDto) =
        call { screenshots.screenshotsUploadUrl(tradeId, request) }

    override suspend fun putBytes(url: String, file: File, contentType: String): Outcome<Unit> = try {
        // asRequestBody sends the media type as given: no charset is added to a file body, so the
        // header matches the signed Content-Type byte for byte, and the length is the file's.
        val request = Request.Builder().url(url).put(file.asRequestBody(contentType.toMediaType())).build()
        storage.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> Outcome.Ok(Unit)
                response.code == 429 -> Outcome.Retry("storage 429", retryAfterMillis = retryAfterMillis(response.header("Retry-After")) ?: DEFAULT_RETRY_AFTER_MILLIS)
                response.code >= 500 -> Outcome.Retry("storage ${response.code}")
                else -> Outcome.Refused(response.code, null)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Outcome.Retry(e.message ?: "io", connection = true)
    }

    override suspend fun confirmScreenshot(tradeId: String, id: String) = call { screenshots.screenshotsConfirm(tradeId, id) }

    override suspend fun updateScreenshot(tradeId: String, id: String, label: String?, position: Long?) =
        call { screenshots.screenshotsUpdate(tradeId, id, UpdateScreenshotDto(timeframeLabel = label, position = position)) }

    override suspend fun deleteScreenshot(tradeId: String, id: String) = call { screenshots.screenshotsDelete(tradeId, id) }

    override suspend fun putReview(date: String, body: PutDailyReviewDto, ifMatch: Long?) =
        call(DailyReviewConflictDto.serializer(), { it.current }) { reviews.reviewsPut(date, body, ifMatch?.toString()) }

    override suspend fun sync(since: String?) = call { syncApi.syncChanges(since, 500L) }

    override suspend fun fxRates(from: String, to: String): Outcome<List<FxRateDto>> =
        when (val r = call { fx.fxRatesList(from, to) }) {
            is Outcome.Ok -> Outcome.Ok(r.value.rates)
            is Outcome.Conflict -> Outcome.Refused(409, null)
            is Outcome.Retry -> r
            is Outcome.Refused -> r
            Outcome.SignedOut -> Outcome.SignedOut
        }

    override suspend fun me() = call { meApi.meMe() }

    private suspend fun <T> call(block: suspend () -> Response<T>): Outcome<T> =
        call<T, ProblemDto>(null, { null }, block)

    private suspend fun <T, C> call(conflict: KSerializer<C>?, current: (C) -> Any?, block: suspend () -> Response<T>): Outcome<T> = try {
        val response = block()
        if (response.isSuccessful) {
            @Suppress("UNCHECKED_CAST")
            Outcome.Ok(response.body() ?: Unit as T)
        } else {
            val text = response.errorBody()?.string().orEmpty()
            val code = runCatching { JbJson.decodeFromString(ProblemDto.serializer(), text).code }.getOrNull()
            val retryAfter = if (response.code() == 429) retryAfterMillis(response.headers()["Retry-After"]) else null
            classify(response.code(), code, retryAfter) {
                conflict?.let { s -> runCatching { current(JbJson.decodeFromString(s, text)) }.getOrNull() }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Outcome.Retry(e.message ?: "io", connection = true)
    }

    companion object {
        /** The rule [Outcome] documents, kept apart so it is tested without a server. */
        fun <T> classify(status: Int, code: String?, retryAfterMillis: Long? = null, current: () -> Any?): Outcome<T> = when {
            status == 401 -> Outcome.SignedOut
            status == 409 && code == "version_conflict" -> Outcome.Conflict(current())
            status == 429 -> Outcome.Retry(code ?: "http 429", retryAfterMillis = retryAfterMillis ?: DEFAULT_RETRY_AFTER_MILLIS)
            status >= 500 -> Outcome.Retry(code ?: "http $status")
            else -> Outcome.Refused(status, code)
        }

        /** A 429 without a usable Retry-After waits this long. */
        const val DEFAULT_RETRY_AFTER_MILLIS = 60_000L
        /** A Retry-After longer than this is capped, so one odd header can't stall the outbox for days. */
        const val MAX_RETRY_AFTER_MILLIS = 60 * 60_000L

        /** Retry-After as seconds or as an HTTP date (RFC 9110 §10.2.3); null when absent or unreadable. */
        fun retryAfterMillis(header: String?, now: java.time.Instant = java.time.Instant.now()): Long? {
            val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val millis = value.toLongOrNull()?.let { it * 1000 }
                ?: runCatching { java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now.toEpochMilli() }.getOrNull()
                ?: return null
            return millis.coerceIn(0, MAX_RETRY_AFTER_MILLIS)
        }
    }
}
