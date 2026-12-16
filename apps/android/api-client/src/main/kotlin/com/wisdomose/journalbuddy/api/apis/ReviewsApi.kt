package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.DailyReviewConflictDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto

interface ReviewsApi {
    /**
     * GET api/v1/reviews/{date}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param date A trading day, YYYY-MM-DD
     * @return [DailyReviewDto]
     */
    @GET("api/v1/reviews/{date}")
    suspend fun reviewsGet(@Path("date") date: kotlin.String): Response<DailyReviewDto>

    /**
     * PUT api/v1/reviews/{date}
     * 
     * 
     * Responses:
     *  - 200: Updated
     *  - 201: Created
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param date 
     * @param putDailyReviewDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [DailyReviewDto]
     */
    @PUT("api/v1/reviews/{date}")
    suspend fun reviewsPut(@Path("date") date: kotlin.String, @Body putDailyReviewDto: PutDailyReviewDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<DailyReviewDto>

}
