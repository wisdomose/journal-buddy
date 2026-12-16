package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import okhttp3.ResponseBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CreateReportDto
import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.ReportPageDto

interface ReportsApi {
    /**
     * POST api/v1/reports
     * 
     * 
     * Responses:
     *  - 201: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *
     * @param createReportDto 
     * @return [ReportDetailDto]
     */
    @POST("api/v1/reports")
    suspend fun reportsCreate(@Body createReportDto: CreateReportDto): Response<ReportDetailDto>

    /**
     * GET api/v1/reports/{id}/export.csv
     * 
     * 
     * Responses:
     *  - 200: text/csv; charset=utf-8, a header row then one row per trade
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [ResponseBody]
     */
    @GET("api/v1/reports/{id}/export.csv")
    suspend fun reportsCsv(@Path("id") id: kotlin.String): Response<ResponseBody>

    /**
     * DELETE api/v1/reports/{id}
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
    @DELETE("api/v1/reports/{id}")
    suspend fun reportsDelete(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * GET api/v1/reports/{id}
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *  - 404: 
     *
     * @param id 
     * @return [ReportDetailDto]
     */
    @GET("api/v1/reports/{id}")
    suspend fun reportsGet(@Path("id") id: kotlin.String): Response<ReportDetailDto>

    /**
     * GET api/v1/reports
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @param limit  (optional, default to 50L)
     * @param cursor nextCursor from the previous page (optional)
     * @return [ReportPageDto]
     */
    @GET("api/v1/reports")
    suspend fun reportsList(@Query("limit") limit: kotlin.Long? = 50L, @Query("cursor") cursor: kotlin.String? = null): Response<ReportPageDto>

}
