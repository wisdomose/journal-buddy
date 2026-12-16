package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.TradeConflictDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradePageDto

interface TradesApi {
    /**
     * DELETE api/v1/trades/{id}
     * 
     * 
     * Responses:
     *  - 204: Deleted
     *  - 401: No session, or it has ended
     *  - 404: 
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param id 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [Unit]
     */
    @DELETE("api/v1/trades/{id}")
    suspend fun tradesDelete(@Path("id") id: kotlin.String, @Header("If-Match") ifMatch: kotlin.String? = null): Response<Unit>

    /**
     * GET api/v1/trades/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [TradeDto]
     */
    @GET("api/v1/trades/{id}")
    suspend fun tradesGet(@Path("id") id: kotlin.String): Response<TradeDto>


    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionTradesList(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }


    /**
    * enum for parameter result
    */
    @Serializable
    enum class ResultTradesList(val value: kotlin.String) {
            @SerialName(value = "win") win("win"),
            @SerialName(value = "loss") loss("loss"),
            @SerialName(value = "breakeven") breakeven("breakeven"),
            @SerialName(value = "open") `open`("open"),
    }

    /**
     * GET api/v1/trades
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @param accountId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param tagId  (optional)
     * @param result  (optional)
     * @param ruleBroken  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @param q Full-text search over notes (English) (optional)
     * @return [TradePageDto]
     */
    @GET("api/v1/trades")
    suspend fun tradesList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null, @Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("tagId") tagId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("result") result: ResultTradesList? = null, @Query("ruleBroken") ruleBroken: kotlin.Boolean? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null, @Query("q") q: kotlin.String? = null): Response<TradePageDto>

    /**
     * PUT api/v1/trades/{id}
     * 
     * 
     * Responses:
     *  - 200: Updated, or a replay
     *  - 201: Created
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: The id belongs to someone else's trade
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *  - 503: fx_rate_unavailable: no exchange rate for the trade date yet; retry later
     *
     * @param id 
     * @param putTradeDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [TradeDto]
     */
    @PUT("api/v1/trades/{id}")
    suspend fun tradesPut(@Path("id") id: kotlin.String, @Body putTradeDto: PutTradeDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<TradeDto>

}
