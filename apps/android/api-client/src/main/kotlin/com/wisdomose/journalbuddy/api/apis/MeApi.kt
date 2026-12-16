package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.DeleteMeDto
import com.wisdomose.journalbuddy.api.models.DeletionDto
import com.wisdomose.journalbuddy.api.models.MeDto
import com.wisdomose.journalbuddy.api.models.ProblemDto

interface MeApi {
    /**
     * DELETE api/v1/me
     * 
     * 
     * Responses:
     *  - 202: 
     *  - 401: No session, or it has ended
     *  - 403: wrong_password, or session_not_fresh: sign in again or send the password
     *
     * @param deleteMeDto 
     * @return [DeletionDto]
     */
    @HTTP(method = "DELETE", path = "api/v1/me", hasBody = true)
    suspend fun meDelete(@Body deleteMeDto: DeleteMeDto): Response<DeletionDto>

    /**
     * GET api/v1/me
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @return [MeDto]
     */
    @GET("api/v1/me")
    suspend fun meMe(): Response<MeDto>

}
