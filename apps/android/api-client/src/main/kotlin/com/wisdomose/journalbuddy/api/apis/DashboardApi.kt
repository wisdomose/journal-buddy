package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.DashboardDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface DashboardApi {

    /**
    * enum for parameter period
    */
    @Serializable
    enum class PeriodDashboardGet(val value: kotlin.String) {
            @SerialName(value = "week") week("week"),
            @SerialName(value = "month") month("month"),
    }

    /**
     * GET api/v1/dashboard
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param accountId The account(s) shown; all when left out (optional)
     * @param period The week (Monday to Sunday) or month containing &#x60;date&#x60; (optional, default to Period.week)
     * @param date A day in the period; default today (user&#39;s time zone) (optional)
     * @return [DashboardDto]
     */
    @GET("api/v1/dashboard")
    suspend fun dashboardGet(@Query("accountId") accountId: @JvmSuppressWildcards kotlin.collections.List<kotlin.String>? = null, @Query("period") period: PeriodDashboardGet? = PeriodDashboardGet.week, @Query("date") date: kotlin.String? = null): Response<DashboardDto>

}
