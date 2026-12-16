package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CalendarDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface CalendarApi {

    /**
    * enum for parameter session
    */
    @Serializable
    enum class SessionCalendarGet(val value: kotlin.String) {
            @SerialName(value = "asia") asia("asia"),
            @SerialName(value = "london") london("london"),
            @SerialName(value = "new_york") new_york("new_york"),
            @SerialName(value = "overlap") overlap("overlap"),
    }

    /**
     * GET api/v1/calendar
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 404: folderId is not one of the user's folders
     *
     * @param month The month, YYYY-MM
     * @param accountId  (optional)
     * @param setupId  (optional)
     * @param variantId  (optional)
     * @param instrumentId  (optional)
     * @param session  (optional)
     * @param from First trading day (user&#39;s time zone), inclusive (optional)
     * @param to Last trading day (user&#39;s time zone), inclusive (optional)
     * @param folderId Also apply this folder&#39;s saved filter (optional)
     * @return [CalendarDto]
     */
    @GET("api/v1/calendar")
    suspend fun calendarGet(@Query("month") month: kotlin.String, @Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("setupId") setupId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("variantId") variantId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("instrumentId") instrumentId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("session") session: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null, @Query("folderId") folderId: kotlin.String? = null): Response<CalendarDto>

}
