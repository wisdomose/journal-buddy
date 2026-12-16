package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CompareDto
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.ComparisonPageDto
import com.wisdomose.journalbuddy.api.models.CreateComparisonDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface CompareApi {
    /**
     * GET api/v1/compare
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: bad_items: not 2–4 distinct setup:<id> or variant:<id>
     *  - 401: No session, or it has ended
     *  - 404: A setup or variant that isn't the user's
     *
     * @param items 2 to 4 of setup:&lt;id&gt; (all its variants) or variant:&lt;id&gt;, comma-separated
     * @param from First trading day, inclusive (optional)
     * @param to Last trading day, inclusive (optional)
     * @return [CompareDto]
     */
    @GET("api/v1/compare")
    suspend fun compareCompare(@Query("items") items: kotlin.String, @Query("from") from: kotlin.String? = null, @Query("to") to: kotlin.String? = null): Response<CompareDto>

    /**
     * POST api/v1/comparisons
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createComparisonDto 
     * @return [ComparisonDto]
     */
    @POST("api/v1/comparisons")
    suspend fun compareCreate(@Body createComparisonDto: CreateComparisonDto): Response<ComparisonDto>

    /**
     * DELETE api/v1/comparisons/{id}
     * 
     * 
     * Responses:
     *  - 204: Deleted
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [Unit]
     */
    @DELETE("api/v1/comparisons/{id}")
    suspend fun compareDelete(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * GET api/v1/comparisons
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @return [ComparisonPageDto]
     */
    @GET("api/v1/comparisons")
    suspend fun compareList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null): Response<ComparisonPageDto>

}
