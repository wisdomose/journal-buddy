package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.CheckEmailLinkDto
import com.wisdomose.journalbuddy.api.models.EmailLinkStatusDto

interface AuthApi {
    /**
     * POST api/v1/auth/email-links/check
     * 
     * 
     * Responses:
     *  - 200: 
     *
     * @param checkEmailLinkDto 
     * @return [EmailLinkStatusDto]
     */
    @POST("api/v1/auth/email-links/check")
    suspend fun emailLinkCheck(@Body checkEmailLinkDto: CheckEmailLinkDto): Response<EmailLinkStatusDto>

}
