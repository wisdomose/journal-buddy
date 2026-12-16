package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.BreakdownDto
import com.wisdomose.journalbuddy.api.models.DistributionDto
import com.wisdomose.journalbuddy.api.models.MistakesDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.SummaryDto

interface AnalyticsApi {

    /**
    * enum for parameter by
    */
    @Serializable
    enum class ByAnalyticsBreakdown(val value: kotlin.String) {
            @SerialName(value = "session") session("session"),
            @SerialName(value = "setup") setup("setup"),
            @SerialName(value = "variant") variant("variant"),
            @SerialName(value = "instrument") instrument("instrument"),
            @SerialName(value = "weekday") weekday("weekday"),
            @SerialName(value = "hour") hour("hour"),
            @SerialName(value = "direction") direction("direction"),
    }


    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionAnalyticsBreakdown(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }

    /**
     * GET api/v1/analytics/breakdown
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param by 
     * @param accountId  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @return [BreakdownDto]
     */
    @GET("api/v1/analytics/breakdown")
    suspend fun analyticsBreakdown(@Query("by") by: ByAnalyticsBreakdown, @Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null): Response<BreakdownDto>


    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionAnalyticsDistribution(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }


    /**
    * enum for parameter width
    */
    @Serializable
    enum class WidthAnalyticsDistribution(val value: kotlin.String) {
            @SerialName(value = "0.25") _0Period25("0.25"),
            @SerialName(value = "0.5") _0Period5("0.5"),
            @SerialName(value = "1") _1("1"),
    }

    /**
     * GET api/v1/analytics/distribution
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param accountId  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @param width Width of each bin in R (optional, default to Width._1)
     * @return [DistributionDto]
     */
    @GET("api/v1/analytics/distribution")
    suspend fun analyticsDistribution(@Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null, @Query("width") width: WidthAnalyticsDistribution? = WidthAnalyticsDistribution._1): Response<DistributionDto>


    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionAnalyticsMistakes(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }

    /**
     * GET api/v1/analytics/mistakes
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param accountId  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @return [MistakesDto]
     */
    @GET("api/v1/analytics/mistakes")
    suspend fun analyticsMistakes(@Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null): Response<MistakesDto>


    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionAnalyticsSummary(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }

    /**
     * GET api/v1/analytics/summary
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param accountId  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @return [SummaryDto]
     */
    @GET("api/v1/analytics/summary")
    suspend fun analyticsSummary(@Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null): Response<SummaryDto>

}
