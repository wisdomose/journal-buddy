package com.wisdomose.journalbuddy.api.apis

import com.wisdomose.journalbuddy.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import com.wisdomose.journalbuddy.api.models.ProblemDto
import com.wisdomose.journalbuddy.api.models.PutSettingsDto
import com.wisdomose.journalbuddy.api.models.SettingsConflictDto
import com.wisdomose.journalbuddy.api.models.SettingsDto

interface SettingsApi {
    /**
     * GET api/v1/settings
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 401: No session, or it has ended
     *
     * @return [SettingsDto]
     */
    @GET("api/v1/settings")
    suspend fun settingsGet(): Response<SettingsDto>

    /**
     * PUT api/v1/settings
     * 
     * 
     * Responses:
     *  - 200: 
     *  - 400: 
     *  - 401: No session, or it has ended
     *  - 409: If-Match differs from the server's version; `current` is the server's copy
     *
     * @param putSettingsDto 
     * @param ifMatch The version last read; a different server version answers 409 with the server&#39;s copy (optional)
     * @return [SettingsDto]
     */
    @PUT("api/v1/settings")
    suspend fun settingsPut(@Body putSettingsDto: PutSettingsDto, @Header("If-Match") ifMatch: kotlin.String? = null): Response<SettingsDto>

}
