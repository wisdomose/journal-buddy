package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.HealthDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface HealthApi {
    /**
     * GET api/v1/healthz
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 503: Postgres or Redis is unreachable
     *
     * @return [HealthDto]
     */
    @GET("api/v1/healthz")
    suspend fun healthCheck(): Response<HealthDto>

}
